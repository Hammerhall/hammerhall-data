"""Отбор строк одного набора из его выпуска small: настоящие строки (проверки CHECK, форматы, JSON — как в выпуске),
подмножество, замкнутое по внешним ключам набора вверх (родители строки — всегда в мире).

Строка мира — строка small как есть, кроме столбцов-ключей между наборами (их переписывает world.py) и полей-копий
человека (имя, пол, год — от записи-первоисточника). Порядок строк таблицы — порядок файла small (= порядок full)."""
import gzip
import io
import json
from pathlib import Path

from ddl import Schema

WHOLE_MAX = 300        # таблица small не длиннее — целиком (справочник)
CAP_CHILD = 20         # строк «своих» у таблицы-ребёнка
PER_PARENT = 2         # … на одного владельца
CAP_WORLD = 20         # строк ряда мира (равномерно по файлу)
MIN_ROWS = 3           # меньше — добрать равномерно по файлу (родители — замыканием)


def read_rows(path):
    """(номер строки с 0, поля) по файлу .tsv.gz; заголовок — отдельно (первым значением)."""
    with gzip.open(path, 'rb') as raw:
        f = io.TextIOWrapper(raw, encoding='utf-8', newline='\n')
        header = f.readline().rstrip('\n').split('\t')
        yield header
        for n, line in enumerate(f):
            yield n, line[:-1].split('\t') if line.endswith('\n') else line.split('\t')


class Tab:
    def __init__(self, ds, t):
        self.ds = ds
        self.name = t.name
        self.t = t
        self.cols = t.columns
        self.ci = {c: i for i, c in enumerate(t.columns)}
        self.pk = tuple(self.ci[c] for c in t.pk) if t.pk else None
        self.fks = [(tuple(self.ci[c] for c in cols), tt, tcols) for cols, tt, tcols in t.fks]
        self.kept = {}          # номер строки → поля
        self.indexes = {}       # столбцы (индексы) → {значения: номер строки}
        self.reason = {}        # номер строки → почему в мире (root, own, world, whole, touch, need)
        self.total = None
        self.changed = set()    # переписанные столбцы

    def path(self):
        return self.ds.src / (self.name + '.tsv.gz')

    def rows(self):
        it = read_rows(self.path())
        header = next(it)
        if header != self.cols:
            raise SystemExit('%s.%s: заголовок файла не совпал с DDL' % (self.ds.code, self.name))
        return it

    def add(self, n, fields, why):
        if n in self.kept:
            return False
        self.kept[n] = fields
        self.reason[n] = why
        for cols, idx in self.indexes.items():
            idx.setdefault(tuple(fields[c] for c in cols), n)
        return True

    def drop(self, n):
        fields = self.kept.pop(n)
        self.reason.pop(n, None)
        for cols, idx in self.indexes.items():
            k = tuple(fields[c] for c in cols)
            if idx.get(k) == n:
                del idx[k]
                for m, f in self.kept.items():
                    if tuple(f[c] for c in cols) == k:
                        idx[k] = m
                        break

    def index(self, cols):
        """{значения столбцов: номер строки} по строкам мира (строится один раз, дальше — при add)."""
        cols = tuple(cols)
        idx = self.indexes.get(cols)
        if idx is None:
            idx = {}
            for n, f in self.kept.items():
                idx.setdefault(tuple(f[c] for c in cols), n)
            self.indexes[cols] = idx
        return idx

    def col_index(self, names):
        return tuple(self.ci[c] for c in names)

    def has(self, cols, values):
        return tuple(values) in self.index(self.col_index(cols) if isinstance(cols[0], str) else cols)

    def sorted_rows(self):
        """Строки в порядке файла (= порядок full); переписан столбец первичного ключа — по ключу (как пишет ядро)."""
        rows = [self.kept[n] for n in sorted(self.kept)]
        if self.pk and self.changed & {self.cols[i] for i in self.pk}:
            ints = [self.t.types[self.cols[i]] in ('bigint', 'integer', 'smallint') for i in self.pk]
            rows.sort(key=lambda f: tuple(int(f[i]) if num and f[i] else f[i] for i, num in zip(self.pk, ints)))
        return rows

    def get(self, n, col):
        return self.kept[n][self.ci[col]]

    def set(self, n, col, value):
        f = self.kept[n]
        i = self.ci[col]
        if f[i] == value:
            return
        old = f[i]
        self.changed.add(col)
        for cols, idx in self.indexes.items():
            if i in cols:
                k = tuple(f[c] for c in cols)
                if idx.get(k) == n:
                    del idx[k]
        f[i] = value
        for cols, idx in self.indexes.items():
            if i in cols:
                idx.setdefault(tuple(f[c] for c in cols), n)
        return old


class Dataset:
    def __init__(self, code, src):
        self.code = code
        self.src = Path(src)
        self.schema = Schema(self.src)
        self.manifest = json.loads((self.src / 'manifest.json').read_text(encoding='utf-8'))
        self.version = self.manifest['version']
        self.tabs = {name: Tab(self, self.schema.tables[name]) for name in self.schema.order}
        for f in self.manifest['files']:
            if f.get('table') in self.tabs:
                self.tabs[f['table']].total = f['rows']
        self.roots = set()          # таблицы-корни людей
        self.log = []
        self.cut = set()            # (таблица, столбец) — FK, по которому замыкание не идёт: висящий — пустым
        self.generated = set()      # таблицы, построенные заново (не из small): замыкание к ним не идёт
        self.prefer_kept = {}       # таблица → столбцы FK: брать сначала строки, у которых этот родитель уже в мире
        self.passes = 0

    def __getitem__(self, name):
        return self.tabs[name]

    # ---------------------------------------------------------------- граф FK набора

    def parents(self, name):
        return [tt for _, tt, _ in self.tabs[name].fks if tt != name]

    def topo(self):
        """Таблицы: родители раньше детей; круги (lots ↔ bids) — разорваны порядком DDL."""
        order, state = [], {}

        def visit(t):
            if state.get(t) == 2:
                return
            if state.get(t) == 1:
                return
            state[t] = 1
            for p in self.parents(t):
                visit(p)
            state[t] = 2
            order.append(t)
        for t in self.schema.order:
            visit(t)
        return order

    def person_touching(self):
        """Таблицы, из которых по FK вверх достижим корень людей (сам корень — тоже)."""
        memo = {}

        def reach(t, path=()):
            if t in memo:
                return memo[t]
            if t in path:
                return False
            r = t in self.roots or any(reach(p, path + (t,)) for p in self.parents(t))
            memo[t] = r
            return r
        return {t for t in self.tabs if reach(t)}

    # ---------------------------------------------------------------- отбор

    def take_all(self, name, why='whole'):
        tab = self.tabs[name]
        for n, f in tab.rows():
            tab.add(n, f, why)

    def take_where(self, name, pred, why, limit=None):
        tab = self.tabs[name]
        got = 0
        for n, f in tab.rows():
            if pred(f):
                if tab.add(n, f, why):
                    got += 1
                if limit is not None and got >= limit:
                    break
        return got

    def take_keys(self, name, cols, keys, why):
        """Строки с ключом из множества keys (кортежи строк); вернуть, каких ключей в small нет."""
        tab = self.tabs[name]
        ci = tab.col_index(cols)
        keys = set(keys)
        have = tab.index(ci)
        want = {k for k in keys if k not in have}
        if not want:
            return set()
        for n, f in tab.rows():
            k = tuple(f[c] for c in ci)
            if k in want:
                tab.add(n, f, why[k] if isinstance(why, dict) else why)
                want.discard(k)
                if not want:
                    break
        return want

    def take_stride(self, name, count, why='world', pred=None):
        tab = self.tabs[name]
        total = tab.total or 0
        if total == 0 or count <= 0:
            return 0
        if pred is None:
            step = max(1, total // count)
            want = set(range(0, total, step)) if total > count else set(range(total))
            got = 0
            for n, f in tab.rows():
                if n in want:
                    got += tab.add(n, f, why)
            return got
        cand = [n for n, f in tab.rows() if pred(f)]
        if not cand:
            return 0
        step = max(1, len(cand) // count)
        want = set(cand[::step][:count])
        got = 0
        for n, f in tab.rows():
            if n in want:
                got += tab.add(n, f, why)
        return got

    def take_children(self, name, owner, cap=CAP_CHILD, per_parent=PER_PARENT, pred=None, why='own', partial=1):
        """Строки, чей владелец (FK owner) — в мире: не больше per_parent на владельца и cap всего. Сначала — строки,
        у которых и прочие родители уже в мире (не тянут чужих); с чужим родителем — не больше partial (касание)."""
        if isinstance(cap, tuple):
            cap, per_parent = cap
        tab = self.tabs[name]
        cols, tt, tcols = owner
        parent = self.tabs[tt]
        pidx = parent.index(parent.col_index(tcols))
        others = []
        for fcols, ftt, ftcols in tab.fks:
            # чужой человек — FK прямо на корень людей (голос за чужой отзыв, друг, жалоба на игрока)
            extra = tab.cols[fcols[0]] in self.prefer_kept.get(name, ())
            if (fcols, ftt) == (cols, tt) or (ftt not in self.roots and not extra):
                continue
            target = self.tabs[ftt]
            others.append((fcols, target.index(target.col_index(ftcols))))
        full, part = [], []
        for n, f in tab.rows():
            k = tuple(f[c] for c in cols)
            if '' in k or k not in pidx:
                continue
            if pred is not None and not pred(f):
                continue
            ok = True
            for fcols, idx in others:
                v = tuple(f[c] for c in fcols)
                if '' not in v and v not in idx:
                    ok = False
                    break
            (full if ok else part).append((n, k, f))
        per, got = {}, 0
        for group, limit in ((full, cap), (part, max(0, min(cap, partial) - 0))):
            taken = 0
            for n, k, f in group:
                if got >= cap or (group is part and taken >= limit):
                    break
                if per.get(k, 0) >= per_parent:
                    continue
                if tab.add(n, f, why):
                    per[k] = per.get(k, 0) + 1
                    got += 1
                    taken += 1
            if group is full and got >= partial:
                break
        return got

    def owner_fk(self, name, touching, whole):
        tab = self.tabs[name]
        first = None
        for cols, tt, tcols in tab.fks:
            if tt == name:
                continue
            if tt in touching and tt not in whole:
                return (cols, tt, tcols)
            if first is None and tt not in whole:
                first = (cols, tt, tcols)
        return first

    def select(self, roots=None, whole=(), closure_only=(), custom=None, caps=None, owners=None, skip=()):
        """Отбор по умолчанию: справочники целиком, корни, дети по владельцу, ряды мира — равномерно; затем замыкание.
        custom: {таблица: функция(ds)} — свой отбор таблицы; owners: {таблица: имя столбца FK-владельца}."""
        roots = roots or {}
        custom = custom or {}
        caps = caps or {}
        owners = owners or {}
        self.roots |= set(roots)
        touching = self.person_touching()
        whole = set(whole) | {t for t, tab in self.tabs.items()
                              if (tab.total or 0) <= WHOLE_MAX and t not in self.roots and t not in custom
                              and t not in closure_only and t not in skip and t not in touching}
        self.whole = whole
        for name in self.topo():
            tab = self.tabs[name]
            if name in skip:
                continue
            if name in whole:
                self.take_all(name)
            elif name in roots:
                r = roots[name]
                if callable(r):
                    r(self)
                else:
                    cols, keys = r
                    missing = self.take_keys(name, cols, keys, 'root')
                    if missing:
                        raise SystemExit('%s.%s: корней нет в small: %s' % (self.code, name, sorted(missing)[:5]))
            elif name in custom:
                custom[name](self)
            elif name in closure_only:
                pass
            else:
                cap = caps.get(name, CAP_CHILD)
                if name in owners:
                    col = owners[name]
                    own = next(fk for fk in tab.fks if tab.cols[fk[0][0]] == col)
                else:
                    own = self.owner_fk(name, touching, whole)
                got = 0
                if own is not None:
                    got = self.take_children(name, own, cap=cap)
                if own is None:
                    self.take_stride(name, caps.get(name, CAP_WORLD))
                elif got < MIN_ROWS and name not in touching:
                    self.take_stride(name, MIN_ROWS - got, why='world')
                elif got == 0:
                    self.take_stride(name, 1, why='fill')     # таблица людей без строк у корней — одна чужая
        return self.close()

    # ---------------------------------------------------------------- замыкание вверх

    def close(self):
        """Родители строк мира — в мир (по всем FK набора), до неподвижной точки. Вернуть число добавленных."""
        added = 0
        while True:
            self.passes += 1
            need = {}
            for name, tab in self.tabs.items():
                for cols, tt, tcols in tab.fks:
                    if (name, tab.cols[cols[0]]) in self.cut:
                        for n, f in list(tab.kept.items()):
                            k = tuple(f[c] for c in cols)
                            if '' not in k and k not in self.tabs[tt].index(self.tabs[tt].col_index(tcols)):
                                tab.set(n, tab.cols[cols[0]], '')
                                self.log.append('разрез %s.%s: %s → пусто' % (name, tab.cols[cols[0]], k))
                        continue
                    if tt in self.generated:
                        continue
                    target = self.tabs[tt]
                    tci = target.col_index(tcols)
                    idx = target.index(tci)
                    for f in tab.kept.values():
                        k = tuple(f[c] for c in cols)
                        if '' in k:
                            continue
                        if k not in idx:
                            need.setdefault((tt, tcols), {}).setdefault(k, 'touch:%s.%s' % (name, tab.cols[cols[0]]))
            if not need:
                return added
            if self.passes % 25 == 0:
                print('\n  замыкание %s, проход %d: %s' % (self.code, self.passes, ', '.join(
                    '%s %d' % (tt, len(k)) for (tt, _), k in sorted(need.items()))), flush=True)
            for (tt, tcols), keys in sorted(need.items()):
                before = len(self.tabs[tt].kept)
                missing = self.take_keys(tt, tcols, keys, keys)
                if missing:
                    raise SystemExit('%s.%s(%s): родителей нет в small: %s' % (
                        self.code, tt, ','.join(tcols), sorted(missing)[:5]))
                added += len(self.tabs[tt].kept) - before

    def check_closed(self):
        bad = []
        for name, tab in self.tabs.items():
            for cols, tt, tcols in tab.fks:
                target = self.tabs[tt]
                idx = target.index(target.col_index(tcols))
                for n, f in tab.kept.items():
                    k = tuple(f[c] for c in cols)
                    if '' not in k and k not in idx:
                        bad.append((name, n, tt, k))
        return bad
