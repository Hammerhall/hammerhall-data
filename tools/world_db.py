#!/usr/bin/env python3
"""Общая база мира world-db-v1: опись связей world/links.csv → статичный SQL world/world-links.sql и самопроверки
загруженной базы (только стандартная библиотека Python 3.12).

    python3 -X utf8 -I tools/world_db.py links             — проверка описи против DDL наборов, сводка
    python3 -X utf8 -I tools/world_db.py sql [--out ФАЙЛ]  — world-links.sql (по умолчанию world/world-links.sql)
    python3 -X utf8 -I tools/world_db.py sql --check       — файл в репозитории — как из описи (код 1 — устарел)
    python3 -X utf8 -I tools/world_db.py check --db БАЗА [--expected ПАПКА] [--summary ФАЙЛ] [--save ФАЙЛ]
                                               [--save-report ФАЙЛ]
                                                           — самопроверки загруженной базы (psql из PATH); ожидания
                                                             ПАПКА/pg-check.txt и ПАПКА/link_report.tsv — если есть

Опись — строка на связь «столбцы читателя → таблица соседа»: вид связи (fk_input, future_wld, semantic, verbatim,
truth_sup, ledger_hld) и что ставит база (world): fk — внешний ключ между схемами; bridge — дуга моста (полиморфный
ключ: цель — по признаку строки, when; значение → ключ цели — key_rule); mdm — единый клиент из истины «Фенсалира»;
check — контрольный запрос копии в world/pg-check.sql; task — ключа нет, связь — задача. Допуск сирот (orphans): 0 —
их не бывает; full — заложенные швы: в срезе — ровно столько, сколько в slice.json, в full — сколько есть. slice —
что делает со связью срез мира (touch — касание по ключу, check — только проверка, none — ключа нет).

world-links.sql — один файл, части — переменной psql part (prepare, коды наборов по графу, world); порядок вызовов —
загрузчик world/load-world.sh. Правило «сначала отчёт, потом ключ» — в функциях схемы meta: по каждой связи
анти-соединение (строк, найдено, сирот) → meta.link_report; сирот 0 — ключ проверенный, сколько допущено — NOT VALID,
больше — ошибка (загрузка падает).
"""
import argparse
import csv
import hashlib
import importlib.util
import io
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TOOL = "world_db.py 1.0.0"
LINKS = ROOT / "world" / "links.csv"
SQL_OUT = ROOT / "world" / "world-links.sql"
PG_CHECK = ROOT / "world" / "pg-check.sql"
COLUMNS = ["id", "from_dataset", "from_table", "from_columns", "to_dataset", "to_table", "to_columns", "kind",
           "key_rule", "when", "slice", "cardinality", "world", "object", "arc", "orphans", "note"]
KINDS = ["fk_input", "future_wld", "semantic", "verbatim", "truth_sup", "ledger_hld"]
WORLDS = ["fk", "bridge", "mdm", "check", "task"]
STATUSES = ["pending", "validated", "not_valid", "bridge", "mdm", "not_linked", "check", "task"]
MAX_NAME = 63
INT_TYPES = {"smallint", "integer", "bigint"}
# Записи бренда в sup.mdm_records — набор и таблица (истина «кто есть кто» и золотые записи — по набору записи)
MDM = [("sto", "customers"), ("bnk", "clients"), ("crp", "users"), ("gam", "players"), ("auc", "clients"),
       ("spt", "fans"), ("mov", "users"), ("air", "bookings")]

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")


def load_graph(root=ROOT):
    """tools/graph.py рядом (с -I каталог скрипта не в sys.path) — порядок наборов и версии по паспортам."""
    spec = importlib.util.spec_from_file_location("hh_graph", Path(__file__).resolve().parent / "graph.py")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    datasets, problems = mod.load(root)
    g = mod.Graph(datasets)
    problems += g.problems
    order = g.order()
    if problems or order is None:
        raise SystemExit("⛔ граф входов: " + "; ".join(problems or ["есть круг"]))
    return order, {d.code: d for d in datasets}


# ---------------------------------------------------------------------------------------------------- DDL наборов

class Table:
    def __init__(self, name):
        self.name = name
        self.columns = {}      # имя → тип (как в DDL)
        self.notnull = set()
        self.pk = []
        self.uniques = []      # [[столбцы]]
        self.index_first = set()  # первые столбцы индексов (PK, UNIQUE, CREATE INDEX без WHERE)

    def keys(self):
        return ([self.pk] if self.pk else []) + self.uniques


def parse_ddl(tables_sql, constraints_sql):
    """schema-tables.sql и schema-constraints.sql выпуска → {таблица: Table}. Разбор — по форме, которую пишет ядро
    (SchemaExport): «CREATE TABLE t (» … «);», «ALTER TABLE t ADD CONSTRAINT n PRIMARY KEY|UNIQUE (…)»,
    «CREATE INDEX n ON t (…)»."""
    tables, cur = {}, None
    for line in tables_sql.splitlines():
        m = re.match(r"CREATE TABLE ([a-z0-9_]+) \($", line)
        if m:
            cur = tables.setdefault(m.group(1), Table(m.group(1)))
            continue
        if cur is not None:
            if line.startswith(");"):
                cur = None
                continue
            m = re.match(r"\s+([a-z0-9_]+)\s+(.+?)(\s+NOT NULL)?,?$", line)
            if m:
                cur.columns[m.group(1)] = m.group(2)
                if m.group(3):
                    cur.notnull.add(m.group(1))
    for line in constraints_sql.splitlines():
        m = re.match(r"ALTER TABLE ([a-z0-9_]+) ADD CONSTRAINT [a-z0-9_]+ (PRIMARY KEY|UNIQUE) \(([^)]*)\);$", line)
        if m and m.group(1) in tables:
            t, cols = tables[m.group(1)], [c.strip() for c in m.group(3).split(",")]
            if m.group(2) == "PRIMARY KEY":
                t.pk = cols
            else:
                t.uniques.append(cols)
            t.index_first.add(cols[0])
            continue
        m = re.match(r"CREATE (?:UNIQUE )?INDEX [a-z0-9_]+ ON ([a-z0-9_]+) \(([^)]*)\);$", line)
        if m and m.group(1) in tables:
            first = m.group(2).split(",")[0].strip()
            if re.fullmatch(r"[a-z0-9_]+", first):
                tables[m.group(1)].index_first.add(first)
    return tables


def load_schemas(codes, root=ROOT):
    out = {}
    for c in codes:
        d = root / c / "schema"
        out[c] = parse_ddl((d / "schema-tables.sql").read_text(encoding="utf-8"),
                           (d / "schema-constraints.sql").read_text(encoding="utf-8"))
    return out


def base_type(t):
    """numeric(14,2) → numeric; 'double precision' — как есть."""
    return re.sub(r"\(.*\)$", "", t)


def comparable(a, b):
    """Типы ключа и столбца ссылки: целые между собой (int → bigint — допустимо), остальные — равные."""
    a, b = base_type(a), base_type(b)
    return a == b or (a in INT_TYPES and b in INT_TYPES)


# ---------------------------------------------------------------------------------------------------- имена

def pg_name(name):
    """Имя объекта Postgres: длиннее 63 байт — первые 54 байта, «_» и 8 знаков sha256 полного имени."""
    raw = name.encode("utf-8")
    if len(raw) <= MAX_NAME:
        return name
    return raw[:54].decode("utf-8", "ignore").rstrip("_") + "_" + hashlib.sha256(raw).hexdigest()[:8]


def fk_name(fd, ft, fcols, td, tt):
    return pg_name(f"x_{fd}_{ft}_{'_'.join(fcols)}__{td}_{tt}")


def index_name(schema, table, cols):
    return pg_name(f"xi_{schema}_{table}_{'_'.join(cols)}")


def bridge_name(fd, ft):
    return f"{fd}_{ft}"


def arc_columns(td, tt, tcols):
    return [f"{td}_{tt}_{c}" for c in tcols]


# ---------------------------------------------------------------------------------------------------- опись

class Link:
    def __init__(self, row, line):
        self.line = line
        for k in COLUMNS:
            setattr(self, k, row.get(k, "") or "")
        self.from_cols = self.from_columns.split()
        self.to_cols = self.to_columns.split()
        self.arcs = self.arc.split()

    def terms(self):
        """when → [(столбец, таблица справочника | None, столбец справочника | None, [значения])]; условия — через
        пробел (И): «merchant_id=1», «kind=c2b|refund», «merchant_id>merchants.mcc=7941» (значение в своём справочнике
        по ключу — PK таблицы), «dataset=sto-data-v1 source_table=orders»."""
        out = []
        for t in self.when.split():
            m = re.fullmatch(r"([a-z0-9_]+)(?:>([a-z0-9_]+)\.([a-z0-9_]+))?=([^=]+)", t)
            if not m:
                raise ValueError(f"when: «{t}» — нужно поле=v1|v2 или поле>таблица.поле=v1|v2")
            out.append((m.group(1), m.group(2), m.group(3), m.group(4).split("|")))
        return out

    def rule(self):
        """key_rule → (вид, аргумент): пусто или «=» — как есть; «strip:<префикс>»; «re:<regex>» (группы — по
        столбцам цели)."""
        r = self.key_rule
        if r in ("", "="):
            return ("as_is", None)
        if r.startswith("strip:") and len(r) > 6:
            return ("strip", r[6:])
        if r.startswith("re:") and len(r) > 3:
            return ("re", r[3:])
        raise ValueError(f"key_rule: «{r}» — пусто, =, strip:<префикс> или re:<regex>")


def read_links(path=LINKS):
    text = Path(path).read_text(encoding="utf-8")
    rows = list(csv.DictReader(io.StringIO(text)))
    header = next(csv.reader(io.StringIO(text)))
    return header, [Link(r, n) for n, r in enumerate(rows, 2)], text


def check_links(header, links, schemas, order):
    """Замечания к описи: формат, столбцы и ключи по DDL, порядок графа, мосты. Пусто — всё в порядке."""
    p = []
    if header != COLUMNS:
        p.append(f"links.csv: заголовок {','.join(header)} — нужен {','.join(COLUMNS)}")
        return p
    pos = {c: i for i, c in enumerate(order)}
    seen = {}
    bridges = {}
    for l in links:
        w = f"links.csv:{l.line} {l.id}"
        if not re.fullmatch(r"[a-z0-9_.>~+*-]+", l.id):
            p.append(f"{w}: id — латиница, цифры и . _ > ~ + * -")
        if l.id in seen:
            p.append(f"{w}: id — тот же, что в строке {seen[l.id]}")
        seen.setdefault(l.id, l.line)
        if l.kind not in KINDS:
            p.append(f"{w}: kind={l.kind} — нужен один из {', '.join(KINDS)}")
        if l.world not in WORLDS:
            p.append(f"{w}: world={l.world} — нужен один из {', '.join(WORLDS)}")
        if l.orphans not in ("0", "full", ""):
            p.append(f"{w}: orphans={l.orphans} — 0 или full")
        if l.slice not in ("touch", "check", "none"):
            p.append(f"{w}: slice={l.slice} — touch, check или none")
        if l.world in ("fk", "bridge") and l.slice == "none":
            p.append(f"{w}: у {l.world} ключ в данных — slice touch или check")
        if l.world in ("fk", "bridge") and l.orphans == "":
            p.append(f"{w}: у {l.world} нужен допуск сирот (orphans 0 или full)")
        if not l.note:
            p.append(f"{w}: нет note")
        if l.world not in ("fk", "bridge", "mdm"):
            continue
        # машинные строки: наборы, таблицы, столбцы — по DDL
        if l.from_dataset not in schemas or l.to_dataset not in schemas:
            p.append(f"{w}: набор {l.from_dataset} или {l.to_dataset} — не из двенадцати")
            continue
        ft = schemas[l.from_dataset].get(l.from_table)
        tt = schemas[l.to_dataset].get(l.to_table)
        if ft is None or tt is None:
            p.append(f"{w}: нет таблицы {l.from_dataset}.{l.from_table} или {l.to_dataset}.{l.to_table}")
            continue
        for c in l.from_cols:
            if c not in ft.columns:
                p.append(f"{w}: нет столбца {l.from_dataset}.{l.from_table}.{c}")
        for c in l.to_cols:
            if c not in tt.columns:
                p.append(f"{w}: нет столбца {l.to_dataset}.{l.to_table}.{c}")
        if l.world == "mdm":
            continue
        if sorted(l.to_cols) not in [sorted(k) for k in tt.keys()]:
            p.append(f"{w}: у {l.to_dataset}.{l.to_table} нет PK или UNIQUE на ({', '.join(l.to_cols)})")
        if pos.get(l.to_dataset, 99) >= pos.get(l.from_dataset, -1):
            p.append(f"{w}: цель {l.to_dataset} — не раньше {l.from_dataset} по графу (ключ смотрит назад)")
        if l.world == "fk":
            if l.when or l.key_rule or l.arc:
                p.append(f"{w}: у fk when, key_rule, arc пусты")
            if len(l.from_cols) != len(l.to_cols) or not l.from_cols:
                p.append(f"{w}: столбцов from и to — поровну, не ноль")
            else:
                for a, b in zip(l.from_cols, l.to_cols):
                    if a in ft.columns and b in tt.columns and not comparable(ft.columns[a], tt.columns[b]):
                        p.append(f"{w}: тип {a} {ft.columns[a]} не сравним с {b} {tt.columns[b]}")
            want = fk_name(l.from_dataset, l.from_table, l.from_cols, l.to_dataset, l.to_table)
            if l.object != want:
                p.append(f"{w}: object={l.object} — имя ключа {want}")
        else:  # bridge
            try:
                terms, (rk, rarg) = l.terms(), l.rule()
            except ValueError as e:
                p.append(f"{w}: {e}")
                continue
            if len(l.from_cols) != 1:
                p.append(f"{w}: у моста from_columns — один столбец (полиморфный ключ)")
                continue
            if not ft.pk:
                p.append(f"{w}: у {l.from_dataset}.{l.from_table} нет PK — ключ строки моста")
            src_t = base_type(ft.columns.get(l.from_cols[0], "text"))
            tgt_ts = [base_type(tt.columns.get(c, "text")) for c in l.to_cols]
            if rk == "re":
                try:
                    groups = re.compile(rarg).groups
                except re.error as e:
                    groups = -1
                    p.append(f"{w}: key_rule re: {e}")
                if groups != len(l.to_cols):
                    p.append(f"{w}: key_rule {l.key_rule} — групп {groups}, столбцов цели {len(l.to_cols)}")
                if not re.fullmatch(r"\^.*\$", rarg) or re.search(r"[^\\]\((?!\[0-9\]\{1,(?:9|18)\}\))", rarg):
                    p.append(f"{w}: key_rule {l.key_rule} — от ^ до $, группы — только ([0-9]{{1,9}}) или "
                             "([0-9]{1,18})")
            elif len(l.to_cols) != 1:
                p.append(f"{w}: цель из {len(l.to_cols)} столбцов — key_rule re: с группой на столбец")
            if rk in ("strip", "re") and src_t != "text":
                p.append(f"{w}: key_rule {l.key_rule} — у текстового столбца")
            if rk == "as_is" and l.to_cols and not (comparable(src_t, tgt_ts[0]) or
                                                     (src_t == "text" and tgt_ts[0] in INT_TYPES)):
                p.append(f"{w}: ключ {src_t} → {tgt_ts[0]} не разобрать")
            if rk == "re" and any(t not in INT_TYPES for t in tgt_ts):
                p.append(f"{w}: key_rule re: — только целые столбцы цели")
            for col, lt, lc, vals in terms:
                if col not in ft.columns:
                    p.append(f"{w}: when {col} — нет столбца в {l.from_dataset}.{l.from_table}")
                if lt:
                    vt = schemas[l.from_dataset].get(lt)
                    if vt is None or lc not in vt.columns or len(vt.pk) != 1:
                        p.append(f"{w}: when {col}>{lt}.{lc} — нет справочника с ключом из одного столбца или поля")
            b = bridge_name(l.from_dataset, l.from_table)
            if l.object != f"bridge.{b}":
                p.append(f"{w}: object={l.object} — мост bridge.{b}")
            if l.arcs != arc_columns(l.to_dataset, l.to_table, l.to_cols):
                p.append(f"{w}: arc={l.arc} — {' '.join(arc_columns(l.to_dataset, l.to_table, l.to_cols))}")
            bridges.setdefault(b, []).append(l)
    mdm_arcs = {(l.to_dataset, l.to_table) for ls in bridges.values() for l in ls
                if l.from_dataset == "sup" and l.from_table == "mdm_records"}
    for l in links:
        if l.world != "mdm":
            continue
        need = [(l.to_dataset, l.to_table)]
        if not (l.from_dataset == "sup" and l.from_table == "person_records"):
            need.append((l.from_dataset, l.from_table))
        for d, t in need:
            if (d, t) not in MDM or (d, t) not in mdm_arcs:
                p.append(f"links.csv:{l.line} {l.id}: mdm — нужна запись бренда {d}.{t} с дугой bridge.sup_mdm_records")
    for b, ls in bridges.items():
        arcs = [a for l in ls for a in l.arcs]
        if len(arcs) != len(set(arcs)):
            p.append(f"мост bridge.{b}: дуги повторяются")
        if len({l.from_columns for l in ls}) != 1:
            p.append(f"мост bridge.{b}: у дуг разные столбцы источника")
    return p


# ---------------------------------------------------------------------------------------------------- SQL

def lit(s):
    return "'" + str(s).replace("'", "''") + "'"


def arr(items):
    return "ARRAY[" + ", ".join(lit(i) for i in items) + "]::text[]" if items else "'{}'::text[]"


def dollar(q):
    assert "$q$" not in q
    return "$q$" + q + "$q$"


class Gen:
    def __init__(self, links, schemas, order, datasets, links_sha):
        self.links = links
        self.schemas = schemas
        self.order = order
        self.datasets = datasets
        self.links_sha = links_sha
        self.out = []

    def w(self, *lines):
        self.out.extend(lines)

    # --- условия и ключи моста
    def value_sql(self, typ, v):
        return v if base_type(typ) in INT_TYPES | {"numeric"} and re.fullmatch(r"-?[0-9]+", v) else lit(v)

    def where_sql(self, l):
        ft = self.schemas[l.from_dataset][l.from_table]
        conds = []
        for i, (col, lt, lc, vals) in enumerate(l.terms(), 1):
            if lt:
                alias, c, typ = f"v{i}", lc, self.schemas[l.from_dataset][lt].columns[lc]
            else:
                alias, c, typ = "s", col, ft.columns[col]
            if len(vals) > 1:
                conds.append(f"{alias}.{c} IN ({', '.join(self.value_sql(typ, v) for v in vals)})")
            else:
                conds.append(f"{alias}.{c} = {self.value_sql(typ, vals[0])}")
        conds.append(f"s.{l.from_cols[0]} IS NOT NULL")
        # правило ключа не подходит (нет префикса, regex не совпал) — значение не ссылка на эту цель, а не сирота
        # (как у инструмента среза, core.slice.KeyRule): строк «откуда» и сирот дуги — только среди подходящих
        kind, arg = l.rule()
        if kind == "strip":
            conds.append(f"left(s.{l.from_cols[0]}, {len(arg)}) = {lit(arg)} AND length(s.{l.from_cols[0]}) > {len(arg)}")
        elif kind == "re":
            conds.append(f"s.{l.from_cols[0]} ~ {lit(arg)}")
        return " AND ".join(conds)

    def arc_sql(self, l):
        """Подходит ли строка источника s дуге l — одним выражением, без соединений (when по справочнику — EXISTS)."""
        terms = l.terms()
        conds = self.where_sql(l)
        lookups = []
        for i, (col, lt, lc, vals) in enumerate(terms, 1):
            if lt:
                pk = self.schemas[l.from_dataset][lt].pk[0]
                lookups.append((f"v{i}", f"{l.from_dataset}.{lt}", pk, col))
        for alias, table, pk, col in reversed(lookups):
            conds = f"EXISTS (SELECT 1 FROM {table} {alias} WHERE {alias}.{pk} = s.{col} AND {conds})"
        return conds

    def from_sql(self, l):
        s = f"{l.from_dataset}.{l.from_table} s"
        for i, (col, lt, lc, vals) in enumerate(l.terms(), 1):
            if lt:
                pk = self.schemas[l.from_dataset][lt].pk[0]
                s += f" JOIN {l.from_dataset}.{lt} v{i} ON v{i}.{pk} = s.{col}"
        return s

    def match_sql(self, l):
        """Соединение строки источника s с целью t по правилу ключа: [(столбец цели, выражение от s)]."""
        ft = self.schemas[l.from_dataset][l.from_table]
        tt = self.schemas[l.to_dataset][l.to_table]
        src = f"s.{l.from_cols[0]}"
        src_t = base_type(ft.columns[l.from_cols[0]])
        kind, arg = l.rule()
        if kind == "re":
            return [(c, f"(regexp_match({src}, {lit(arg)}))[{i}]::bigint") for i, c in enumerate(l.to_cols, 1)]
        c = l.to_cols[0]
        tgt_t = base_type(tt.columns[c])
        if kind == "strip":
            n = len(arg)
            rest = f"substr({src}, {n + 1})"
            if tgt_t in INT_TYPES:
                return [(c, f"CASE WHEN left({src}, {n}) = {lit(arg)} AND {rest} ~ '^[0-9]{{1,18}}$' "
                            f"THEN {rest}::bigint END")]
            return [(c, f"CASE WHEN left({src}, {n}) = {lit(arg)} AND length({src}) > {n} THEN {rest} END")]
        if src_t == "text" and tgt_t in INT_TYPES:
            return [(c, f"CASE WHEN {src} ~ '^[0-9]{{1,18}}$' THEN {src}::bigint END")]
        return [(c, src)]

    # --- части
    def generate(self):
        w = self.w
        parts = ["prepare"] + self.order + ["world"]
        w("-- world-db-v1 — внешние ключи между схемами, мосты, единый клиент, срез и каталог общей базы мира.",
          "-- Сгенерировано tools/world_db.py из world/links.csv и DDL двенадцати наборов; руками не править.",
          "-- Части — переменной psql part, по порядку, каждая ровно раз (так вызывает world/load-world.sh):",
          "--   psql -X -v ON_ERROR_STOP=1 -d world -v part=prepare -f world-links.sql",
          "--   select meta.start('slice' | 'full' | 'profile', '<профиль>');  (и meta.register_slice — у среза)",
          "--   по набору в порядке графа (" + " ".join(self.order) + "): схема, три файла выпуска,",
          "--     select meta.register_release('<код>', manifest, manifest full);  затем -v part=<код>",
          "--   строки slice.slice_persons, slice.slice_records;  затем -v part=world;  ANALYZE",
          f"-- опись: links.csv, sha256 {self.links_sha}; {TOOL}",
          "\\set ON_ERROR_STOP 1",
          "\\if :{?part}",
          "\\else",
          "DO $$ BEGIN RAISE EXCEPTION 'world-links.sql: нужна часть — psql -v part=prepare | <код набора> | world'; END $$;",
          "\\endif",
          "SELECT " + ", ".join(f":'part' = {lit(p)} AS part_{p}" for p in parts)
          + ", :'part' IN (" + ", ".join(lit(p) for p in parts) + ") AS part_known \\gset",
          "\\if :part_known",
          "\\else",
          "\\echo 'world-links.sql: нет части' :'part' '— бывают prepare, " + ", ".join(self.order) + ", world'",
          "DO $$ BEGIN RAISE EXCEPTION 'world-links.sql: неизвестная часть'; END $$;",
          "\\endif",
          "SET client_min_messages = warning;",
          "")
        w("\\if :part_prepare", "BEGIN;")
        self.prepare()
        w("COMMIT;", "\\endif", "")
        for code in self.order:
            w(f"\\if :part_{code}", "BEGIN;")
            self.part_dataset(code)
            w("COMMIT;", "\\endif", "")
        w("\\if :part_world", "BEGIN;")
        self.part_world()
        w("COMMIT;", "\\endif")
        return "\n".join(self.out) + "\n"

    def prepare(self):
        w = self.w
        w("-- ======================================================================",
          "-- Схемы и каталог",
          "CREATE SCHEMA meta;",
          "COMMENT ON SCHEMA meta IS 'Каталог общей базы: выпуски наборов, таблицы, опись связей и отчёт по ним';",
          "CREATE SCHEMA bridge;",
          "COMMENT ON SCHEMA bridge IS 'Мосты полиморфных ссылок: строка на строку источника, столбец (дуга) на каждую "
          "цель со своим внешним ключом, заполнена ровно одна';",
          "CREATE SCHEMA mdm;",
          "COMMENT ON SCHEMA mdm IS 'Единый клиент: истина «кто есть кто» и золотые записи «Фенсалира» ↔ записи "
          "брендов, таблица на набор записи';",
          "CREATE SCHEMA slice;",
          "COMMENT ON SCHEMA slice IS 'Члены среза мира: люди и их записи (у базы из профилей и full — пусто)';",
          "")
        w("CREATE TABLE meta.settings (key text PRIMARY KEY, value text NOT NULL);",
          "COMMENT ON TABLE meta.settings IS 'Как собрана база: режим (slice — срез мира, full — полные выпуски, "
          "profile — профили наборов, терпимо), профиль, опись, инструмент';",
          f"INSERT INTO meta.settings VALUES ('links_sha256', {lit(self.links_sha)}), ('tool', {lit(TOOL)});",
          "",
          "CREATE TABLE meta.datasets (code text PRIMARY KEY, version text NOT NULL, title text NOT NULL, "
          "graph_order smallint NOT NULL UNIQUE, tables smallint NOT NULL);",
          "COMMENT ON TABLE meta.datasets IS 'Двенадцать наборов: схема = код, версия выпуска, место в графе входов, "
          "таблиц по DDL выпуска';")
        rows = []
        for i, c in enumerate(self.order, 1):
            d = self.datasets[c]
            rows.append(f"    ({lit(c)}, {lit(d.version)}, {lit(d.title)}, {i}, {len(self.schemas[c])})")
        w("INSERT INTO meta.datasets VALUES", ",\n".join(rows) + ";", "")
        w("CREATE TABLE meta.releases (code text PRIMARY KEY REFERENCES meta.datasets, version text NOT NULL, "
          "profile text NOT NULL, generator text, tables smallint NOT NULL, rows bigint NOT NULL);",
          "COMMENT ON TABLE meta.releases IS 'Загруженные выпуски: версия, профиль (world-small, small, full …), "
          "генератор, таблиц и строк — из manifest.json';",
          "CREATE TABLE meta.tables (schema_name text NOT NULL REFERENCES meta.datasets, table_name text NOT NULL, "
          "rows bigint NOT NULL, sha256_tsv text NOT NULL, full_rows bigint, full_sha256_tsv text, "
          "same_as_full boolean, PRIMARY KEY (schema_name, table_name));",
          "COMMENT ON TABLE meta.tables IS 'Таблицы наборов: строк и sha256_tsv загруженного (сверено с count(*)), "
          "то же у full; same_as_full — таблица как в full (терпимый режим ставит ключи только на такие)';",
          "")
        w("CREATE TABLE meta.links (id text PRIMARY KEY, from_dataset text NOT NULL, from_table text NOT NULL, "
          "from_columns text[] NOT NULL, to_dataset text NOT NULL, to_table text NOT NULL, "
          "to_columns text[] NOT NULL, kind text NOT NULL, key_rule text, \"when\" text, slice text NOT NULL, "
          "cardinality text, world text NOT NULL, object text, arc text[] NOT NULL, orphans text, "
          "note text NOT NULL);",
          "COMMENT ON TABLE meta.links IS 'Опись связей наборов (world/links.csv): откуда, куда, вид, правило "
          "разбора ключа, что ставит база, допуск сирот';")
        rows = []
        for l in self.links:
            vals = [lit(l.id), lit(l.from_dataset), lit(l.from_table), arr(l.from_cols), lit(l.to_dataset),
                    lit(l.to_table), arr(l.to_cols), lit(l.kind), lit(l.key_rule) if l.key_rule else "NULL",
                    lit(l.when) if l.when else "NULL", lit(l.slice), lit(l.cardinality) if l.cardinality else "NULL",
                    lit(l.world), lit(l.object) if l.object else "NULL", arr(l.arcs),
                    lit(l.orphans) if l.orphans else "NULL", lit(l.note)]
            rows.append("    (" + ", ".join(vals) + ")")
        w("INSERT INTO meta.links VALUES", ",\n".join(rows) + ";", "")
        w("CREATE TABLE meta.link_expected (link_id text PRIMARY KEY REFERENCES meta.links, orphans bigint NOT NULL);",
          "COMMENT ON TABLE meta.link_expected IS 'Сирот по связи в срезе — из slice.json (висят и в full: "
          "заложенное)';",
          "CREATE TABLE meta.link_report (link_id text PRIMARY KEY REFERENCES meta.links, status text NOT NULL "
          "CHECK (status IN (" + ", ".join(lit(s) for s in STATUSES) + ")), rows_from bigint, found bigint, "
          "orphans bigint, expected bigint, constraint_name text, detail text);",
          "COMMENT ON TABLE meta.link_report IS 'Отчёт по каждой связи описи: строк «откуда» с ключом, найдено, "
          "сирот, ждали; статус — validated (ключ проверенный), not_valid (NOT VALID: сироты — заложенные), bridge, "
          "mdm, not_linked (цель — не full, ключ не ставится), check, task';",
          "INSERT INTO meta.link_report (link_id, status) SELECT id, CASE world WHEN 'check' THEN 'check' "
          "WHEN 'task' THEN 'task' ELSE 'pending' END FROM meta.links;",
          "CREATE TABLE meta.link_orphans (link_id text NOT NULL REFERENCES meta.links, key text NOT NULL, "
          "PRIMARY KEY (link_id, key));",
          "COMMENT ON TABLE meta.link_orphans IS 'Ключи сирот по связи (если их меньше 10 000)';",
          "CREATE TABLE meta.bridge_report (bridge text PRIMARY KEY, source text NOT NULL, rows_total bigint NOT NULL, "
          "rows_in_arcs bigint NOT NULL, rows_no_arc bigint NOT NULL);",
          "COMMENT ON TABLE meta.bridge_report IS 'Мосты: строк источника с заполненной ссылкой, из них подошли хоть одной "
          "дуге (условию when и правилу ключа) и не подошли ни одной — ссылка не на цели этого моста; сироты дуг — в "
          "meta.link_report';",
          "CREATE TABLE meta.slice (doc jsonb NOT NULL);",
          "COMMENT ON TABLE meta.slice IS 'slice.json среза мира: доли, усиление, seed, входы, строки по таблицам, "
          "самопроверки';",
          "")
        w("CREATE TABLE slice.slice_persons (person_id bigint PRIMARY KEY, draw double precision NOT NULL, "
          "weight smallint NOT NULL, brands smallint NOT NULL, role text NOT NULL CHECK (role IN ('seed', 'touch')));",
          "COMMENT ON TABLE slice.slice_persons IS 'Люди среза: человек sup.persons, жребий, вес (4 — записи в двух "
          "брендах и больше), брендов, роль (seed — зерно, touch — только касанием)';",
          "CREATE TABLE slice.slice_records (record_id bigint PRIMARY KEY, dataset text, "
          "source_table text, source_key text NOT NULL, person_id bigint NOT NULL, "
          "role text NOT NULL CHECK (role IN ('seed', 'touch')), "
          "CONSTRAINT slice_records_dataset_check CHECK ((dataset IS NULL) = (source_table IS NULL)));",
          "COMMENT ON TABLE slice.slice_records IS 'Записи людей среза (sup.mdm_records): набор, таблица, ключ "
          "строки бренда, человек, роль; у профиля поддержки (source = support) набора и таблицы нет — NULL, как в "
          "sup.mdm_records';",
          "")
        w(FUNCTIONS)

    def part_dataset(self, code):
        w = self.w
        fks = [l for l in self.links if l.world == "fk" and l.from_dataset == code]
        w("-- ======================================================================",
          f"-- {code}: внешние ключи на соседей ({len(fks)}) и индексы под них")
        indexes = []
        for l in fks:
            ddl = (f"ALTER TABLE {l.from_dataset}.{l.from_table} ADD CONSTRAINT {l.object} FOREIGN KEY "
                   f"({', '.join(l.from_cols)}) REFERENCES {l.to_dataset}.{l.to_table} ({', '.join(l.to_cols)})")
            w(f"-- {l.id} · {l.kind} · {l.note}", f"SELECT meta.fk({lit(l.id)}, {lit(ddl)});")
            t = self.schemas[code][l.from_table]
            key = (l.from_table, tuple(l.from_cols))
            if l.from_cols[0] not in t.index_first and key not in indexes:
                indexes.append(key)
        for table, cols in indexes:
            w(f"CREATE INDEX {index_name(code, table, cols)} ON {code}.{table} ({', '.join(cols)});")

    def part_world(self):
        w = self.w
        bridges = {}
        for l in self.links:
            if l.world == "bridge":
                bridges.setdefault(l.object.split(".", 1)[1], []).append(l)
        w("-- ======================================================================",
          f"-- Мосты ({len(bridges)}): исключающие дуги — по столбцу на цель, заполнен ровно один")
        for b in sorted(bridges, key=lambda b: (self.order.index(bridges[b][0].from_dataset), b)):
            self.bridge(b, bridges[b])
        self.mdm()
        # Ключей slice → истина sup (sup.persons, sup.mdm_records) нет: в срезе истина «Фенсалира» — только у зёрен,
        # люди-касания приходят строкой бренда без своей жизни, их строк persons и mdm_records в срезе нет
        # (на world-small — 408 211 людей и 404 586 записей из 445 063 и 457 249). Вместо ключей — инварианты
        # world/pg-check.sql: у каждого зерна есть sup.persons, у каждой записи зерна — та же sup.mdm_records.
        w("", "-- ======================================================================",
          "-- Срез: люди среза и их записи (истина sup — только у зёрен; у касаний строк sup.persons нет)",
          "ALTER TABLE slice.slice_records ADD CONSTRAINT x_slice_slice_records_person_id__slice_slice_persons "
          "FOREIGN KEY (person_id) REFERENCES slice.slice_persons (person_id);",
          "CREATE INDEX xi_slice_slice_records_person_id ON slice.slice_records (person_id);",
          "", "SELECT meta.finish();")

    def bridge(self, b, ls):
        w = self.w
        first = ls[0]
        fd, ft_name, col = first.from_dataset, first.from_table, first.from_cols[0]
        ft = self.schemas[fd][ft_name]
        cols = [f"    {c} {ft.columns[c]} NOT NULL" for c in ft.pk]
        arcs = []
        for l in ls:
            tt = self.schemas[l.to_dataset][l.to_table]
            for a, c in zip(l.arcs, l.to_cols):
                cols.append(f"    {a} {tt.columns[c]}")
                arcs.append(a)
        w("", f"-- bridge.{b} — {fd}.{ft_name}.{col}: {len(ls)} целей",
          f"CREATE TABLE bridge.{b} (", ",\n".join(cols), ");",
          f"COMMENT ON TABLE bridge.{b} IS {lit(f'Мост {fd}.{ft_name}.{col}: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)')};")
        for c in ft.pk:
            w(f"COMMENT ON COLUMN bridge.{b}.{c} IS {lit(f'Ключ строки {fd}.{ft_name}')};")
        for l in ls:
            for a, c in zip(l.arcs, l.to_cols):
                w(f"COMMENT ON COLUMN bridge.{b}.{a} IS {lit(f'{l.to_dataset}.{l.to_table}.{c}: {l.note}')};")
        pk_s = ", ".join(f"s.{c}" for c in ft.pk)
        for l in ls:
            match = self.match_sql(l)
            on = " AND ".join(f"t.{c} = {e}" for c, e in match)
            where = self.where_sql(l)
            frm = self.from_sql(l)
            ins = (f"INSERT INTO bridge.{b} ({', '.join(ft.pk)}, {', '.join(l.arcs)}) "
                   f"SELECT {pk_s}, {', '.join('t.' + c for c, e in match)} FROM {frm} "
                   f"JOIN {l.to_dataset}.{l.to_table} t ON {on} WHERE {where}")
            cnt = f"SELECT count(*) FROM {frm} WHERE {where}"
            pk_eq = " AND ".join(f"x.{c} = s.{c}" for c in ft.pk)
            orph = (f"SELECT s.{col}::text FROM {frm} WHERE {where} AND NOT EXISTS (SELECT 1 FROM bridge.{b} x "
                    f"WHERE {pk_eq} AND x.{l.arcs[0]} IS NOT NULL)")
            w(f"-- {l.id} · {l.kind}" + (f" · when {l.when}" if l.when else "")
              + (f" · key_rule {l.key_rule}" if l.key_rule else ""),
              f"SELECT meta.bridge_arc({lit(l.id)},", f"  {dollar(cnt)},", f"  {dollar(ins)},", f"  {dollar(orph)});")
        # строка, которая не подошла ни одной дуге, не сирота, но и не пропадает молча: число — в meta.bridge_report
        no_arc = " AND ".join(f"({self.arc_sql(l)}) IS NOT TRUE" for l in ls)
        total = (f"SELECT count(*), count(*) FILTER (WHERE {no_arc}) FROM {fd}.{ft_name} s "
                 f"WHERE s.{col} IS NOT NULL")
        w("-- строк с заполненной ссылкой и из них — не подошли ни одной дуге",
          f"SELECT meta.bridge_rest({lit(b)}, {lit(f'{fd}.{ft_name}.{col}')}, {dollar(total)});")
        w(f"ALTER TABLE bridge.{b} ADD CONSTRAINT {pg_name(b + '_pkey')} PRIMARY KEY ({', '.join(ft.pk)});",
          f"ALTER TABLE bridge.{b} ADD CONSTRAINT {pg_name(f'x_bridge_{b}__{fd}_{ft_name}')} FOREIGN KEY "
          f"({', '.join(ft.pk)}) REFERENCES {fd}.{ft_name} ({', '.join(ft.pk)});")
        for l in ls:
            w(f"ALTER TABLE bridge.{b} ADD CONSTRAINT {fk_name('bridge', b, l.arcs, l.to_dataset, l.to_table)} "
              f"FOREIGN KEY ({', '.join(l.arcs)}) REFERENCES {l.to_dataset}.{l.to_table} ({', '.join(l.to_cols)});")
        one = [l.arcs[0] for l in ls]
        w(f"ALTER TABLE bridge.{b} ADD CONSTRAINT {pg_name(b + '_one_check')} CHECK (num_nonnulls({', '.join(one)}) = 1);")
        for l in ls:
            if len(l.arcs) > 1:
                w(f"ALTER TABLE bridge.{b} ADD CONSTRAINT {pg_name(b + '_' + l.arcs[0] + '_check')} CHECK ("
                  + " AND ".join(f"({l.arcs[0]} IS NULL) = ({a} IS NULL)" for a in l.arcs[1:]) + ");")
        for l in ls:
            w(f"CREATE INDEX {index_name('bridge', b, l.arcs)} ON bridge.{b} ({', '.join(l.arcs)}) "
              f"WHERE {l.arcs[0]} IS NOT NULL;")

    def mdm(self):
        w = self.w
        arcs = {(l.to_dataset, l.to_table): l for l in self.links
                if l.world == "bridge" and l.from_dataset == "sup" and l.from_table == "mdm_records"}
        if not arcs:
            return
        w("", "-- ======================================================================",
          "-- mdm: истина «кто есть кто» (sup.person_records) и золотые записи (sup.golden_members) ↔ запись бренда")
        for code, table in MDM:
            l = arcs.get((code, table))
            if l is None:
                continue
            tt = self.schemas[code][table]
            kc = l.arcs
            ktypes = [tt.columns[c] for c in l.to_cols]
            kdef = ", ".join(f"{a} {t} NOT NULL" for a, t in zip(kc, ktypes))
            w("", f"CREATE TABLE mdm.truth_{code} (record_id bigint NOT NULL, person_id bigint NOT NULL, {kdef}, "
                  "evidence text NOT NULL, evidence_key text);",
              f"COMMENT ON TABLE mdm.truth_{code} IS {lit(f'Истина: человек sup.persons ↔ запись {code}.{table} (через sup.mdm_records), с доказательством')};",
              f"INSERT INTO mdm.truth_{code} SELECT p.record_id, p.person_id, {', '.join('b.' + a for a in kc)}, "
              f"p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id "
              f"WHERE b.{kc[0]} IS NOT NULL;",
              f"ALTER TABLE mdm.truth_{code} ADD CONSTRAINT truth_{code}_pkey PRIMARY KEY (record_id);",
              f"ALTER TABLE mdm.truth_{code} ADD CONSTRAINT x_mdm_truth_{code}_record_id__sup_mdm_records "
              "FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);",
              f"ALTER TABLE mdm.truth_{code} ADD CONSTRAINT x_mdm_truth_{code}_person_id__sup_persons "
              "FOREIGN KEY (person_id) REFERENCES sup.persons (id);",
              f"ALTER TABLE mdm.truth_{code} ADD CONSTRAINT {fk_name('mdm', 'truth_' + code, kc, code, table)} "
              f"FOREIGN KEY ({', '.join(kc)}) REFERENCES {code}.{table} ({', '.join(l.to_cols)});",
              f"CREATE INDEX xi_mdm_truth_{code}_person_id ON mdm.truth_{code} (person_id);",
              f"CREATE INDEX {index_name('mdm', 'truth_' + code, kc)} ON mdm.truth_{code} ({', '.join(kc)});")
            w(f"CREATE TABLE mdm.golden_{code} (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, "
              f"golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, {kdef});",
              f"COMMENT ON TABLE mdm.golden_{code} IS {lit(f'Наблюдение: золотая запись sup.golden_customers ↔ запись {code}.{table} (sup.golden_members: с, по, как)')};",
              f"INSERT INTO mdm.golden_{code} SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, "
              f"{', '.join('b.' + a for a in kc)} FROM sup.golden_members g JOIN bridge.sup_mdm_records b "
              f"ON b.id = g.record_id WHERE b.{kc[0]} IS NOT NULL;",
              f"ALTER TABLE mdm.golden_{code} ADD CONSTRAINT golden_{code}_pkey PRIMARY KEY (record_id, valid_from);",
              f"ALTER TABLE mdm.golden_{code} ADD CONSTRAINT x_mdm_golden_{code}_record_id_valid_from__sup_golden_members "
              "FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);",
              f"ALTER TABLE mdm.golden_{code} ADD CONSTRAINT x_mdm_golden_{code}_golden_id__sup_golden_customers "
              "FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);",
              f"ALTER TABLE mdm.golden_{code} ADD CONSTRAINT {fk_name('mdm', 'golden_' + code, kc, code, table)} "
              f"FOREIGN KEY ({', '.join(kc)}) REFERENCES {code}.{table} ({', '.join(l.to_cols)});",
              f"CREATE INDEX xi_mdm_golden_{code}_golden_id ON mdm.golden_{code} (golden_id);",
              f"CREATE INDEX {index_name('mdm', 'golden_' + code, kc)} ON mdm.golden_{code} ({', '.join(kc)});")
        # отчёт по строкам описи world = mdm
        w("", "-- отчёт по строкам описи world = mdm: строк «откуда», найдено (у человека есть запись цели)")
        for l in self.links:
            if l.world != "mdm":
                continue
            rows_sql, found_sql = self.mdm_counts(l)
            w(f"-- {l.id} · {l.kind}", f"SELECT meta.count_link({lit(l.id)}, {dollar(rows_sql)}, {dollar(found_sql)});")

    def mdm_counts(self, l):
        """Строки описи world = mdm: (а) записи person_records с доказательством (when evidence=…) → запись цели;
        (б) пара записей двух брендов одного человека: from — запись бренда, to — запись другого бренда."""
        if l.from_dataset == "sup" and l.from_table == "person_records":
            ev = [v for c, lt, lc, vals in l.terms() if c == "evidence" for v in vals]
            evs = ", ".join(lit(e) for e in ev)
            return (f"SELECT count(*) FROM sup.person_records p WHERE p.evidence IN ({evs})",
                    f"SELECT count(*) FROM sup.person_records p JOIN mdm.truth_{l.to_dataset} t ON t.record_id = p.record_id "
                    f"WHERE p.evidence IN ({evs})")
        a, b = l.from_dataset, l.to_dataset
        return (f"SELECT count(*) FROM mdm.truth_{a}",
                f"SELECT count(*) FROM mdm.truth_{a} a WHERE EXISTS (SELECT 1 FROM mdm.truth_{b} b WHERE b.person_id = a.person_id)")


# Функции схемы meta — часть prepare (текст постоянный)
FUNCTIONS = r"""-- ======================================================================
-- Функции: режим, регистрация выпусков и среза, «сначала отчёт, потом ключ»
CREATE FUNCTION meta.mode() RETURNS text LANGUAGE sql STABLE AS $$ SELECT value FROM meta.settings WHERE key = 'mode' $$;
COMMENT ON FUNCTION meta.mode() IS 'Режим сборки базы: slice, full или profile';

CREATE FUNCTION meta.start(p_mode text, p_profile text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
  IF p_mode IS NULL OR p_mode NOT IN ('slice', 'full', 'profile') THEN
    RAISE EXCEPTION 'режим «%» — нужен slice (срез мира), full (полные выпуски) или profile (профили наборов, терпимо)', p_mode;
  END IF;
  IF meta.mode() IS NOT NULL THEN
    RAISE EXCEPTION 'режим уже задан: %', meta.mode();
  END IF;
  INSERT INTO meta.settings VALUES ('mode', p_mode), ('profile', coalesce(p_profile, p_mode));
END $$;
COMMENT ON FUNCTION meta.start(text, text) IS 'Начало сборки: режим и профиль (до первого набора)';

CREATE FUNCTION meta.register_slice(p_doc jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE v_unknown text;
BEGIN
  IF meta.mode() IS DISTINCT FROM 'slice' THEN
    RAISE EXCEPTION 'slice.json — только в режиме slice (сейчас — %)', coalesce(meta.mode(), 'не задан');
  END IF;
  IF jsonb_typeof(p_doc -> 'links') IS DISTINCT FROM 'object' THEN
    RAISE EXCEPTION 'slice.json: нет объекта links (id связи описи → rows, found, orphans)';
  END IF;
  SELECT string_agg(k, ', ' ORDER BY k) INTO v_unknown FROM jsonb_object_keys(p_doc -> 'links') k
   WHERE k NOT IN (SELECT id FROM meta.links);
  IF v_unknown IS NOT NULL THEN
    RAISE EXCEPTION 'slice.json: связей нет в описи: %', v_unknown;
  END IF;
  INSERT INTO meta.slice VALUES (p_doc);
  INSERT INTO meta.link_expected
  SELECT k, (v ->> 'orphans')::bigint FROM jsonb_each(p_doc -> 'links') e(k, v) WHERE v ? 'orphans';
END $$;
COMMENT ON FUNCTION meta.register_slice(jsonb) IS 'slice.json среза: документ — в meta.slice, сирот по связям — в meta.link_expected';

CREATE FUNCTION meta.register_release(p_code text, p_manifest jsonb, p_full jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
  d meta.datasets;
  r record;
  v_n bigint;
  v_bad text;
BEGIN
  IF meta.mode() IS NULL THEN
    RAISE EXCEPTION 'режим не задан — сначала select meta.start(…)';
  END IF;
  SELECT * INTO d FROM meta.datasets WHERE code = p_code;
  IF d.code IS NULL THEN
    RAISE EXCEPTION 'набор «%» — не из двенадцати', p_code;
  END IF;
  IF p_manifest ->> 'version' IS DISTINCT FROM d.version OR p_full ->> 'version' IS DISTINCT FROM d.version THEN
    RAISE EXCEPTION 'набор %: версии в manifest.json — % и % (full), ждали %', p_code, p_manifest ->> 'version',
      p_full ->> 'version', d.version;
  END IF;
  IF p_code = 'wld' AND coalesce(p_manifest ->> 'profile', 'full') <> 'full' THEN
    RAISE EXCEPTION 'wld — всегда full (читатели берут full во всех профилях), а загружен %', p_manifest ->> 'profile';
  END IF;
  INSERT INTO meta.tables (schema_name, table_name, rows, sha256_tsv)
  SELECT p_code, coalesce(f ->> 'table', regexp_replace(f ->> 'name', '\.tsv\.gz$', '')), (f ->> 'rows')::bigint,
         f ->> 'sha256_tsv'
    FROM jsonb_array_elements(p_manifest -> 'files') f;
  UPDATE meta.tables m SET full_rows = (f ->> 'rows')::bigint, full_sha256_tsv = f ->> 'sha256_tsv'
    FROM jsonb_array_elements(p_full -> 'files') f
   WHERE m.schema_name = p_code AND m.table_name = coalesce(f ->> 'table', regexp_replace(f ->> 'name', '\.tsv\.gz$', ''));
  UPDATE meta.tables SET same_as_full = (sha256_tsv = full_sha256_tsv) WHERE schema_name = p_code;
  SELECT string_agg(x, ', ' ORDER BY x) INTO v_bad FROM (
    SELECT c.relname::text x FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname = p_code AND c.relkind IN ('r', 'p')
       AND c.relname NOT IN (SELECT table_name FROM meta.tables WHERE schema_name = p_code)
    UNION ALL
    SELECT table_name || ' (нет в базе)' FROM meta.tables WHERE schema_name = p_code
       AND table_name NOT IN (SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                               WHERE n.nspname = p_code AND c.relkind IN ('r', 'p'))) z;
  IF v_bad IS NOT NULL THEN
    RAISE EXCEPTION 'набор %: таблицы схемы и manifest.json расходятся: %', p_code, v_bad;
  END IF;
  IF (SELECT count(*) FROM meta.tables WHERE schema_name = p_code) <> d.tables THEN
    RAISE EXCEPTION 'набор %: таблиц %, по DDL выпуска — %', p_code,
      (SELECT count(*) FROM meta.tables WHERE schema_name = p_code), d.tables;
  END IF;
  FOR r IN SELECT table_name, rows FROM meta.tables WHERE schema_name = p_code ORDER BY table_name LOOP
    EXECUTE format('SELECT count(*) FROM %I.%I', p_code, r.table_name) INTO v_n;
    IF v_n <> r.rows THEN
      RAISE EXCEPTION 'набор %: в %.% строк %, в manifest.json — %', p_code, p_code, r.table_name, v_n, r.rows;
    END IF;
  END LOOP;
  INSERT INTO meta.releases
  SELECT p_code, d.version, coalesce(p_manifest ->> 'profile', 'full'), p_manifest ->> 'generator',
         count(*), sum(rows) FROM meta.tables WHERE schema_name = p_code;
END $$;
COMMENT ON FUNCTION meta.register_release(text, jsonb, jsonb) IS 'Выпуск набора загружен: таблицы и строки — как в manifest.json (сверка count(*)), суммы full — для терпимого режима';

CREATE FUNCTION meta.target_linked(p_link text) RETURNS boolean LANGUAGE sql STABLE AS $$
  SELECT meta.mode() <> 'profile' OR EXISTS (
    SELECT 1 FROM meta.links l JOIN meta.tables t ON t.schema_name = l.to_dataset AND t.table_name = l.to_table
     WHERE l.id = p_link AND t.same_as_full)
$$;
COMMENT ON FUNCTION meta.target_linked(text) IS 'Ставить ли ключ связи: в режимах slice и full — всегда; в profile — только на таблицу, равную full (иначе номера совпадут с чужими людьми)';

CREATE FUNCTION meta.allowed(p_link text, p_orphans bigint) RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
  v_policy text;
  v_exp bigint;
  v_mode text := meta.mode();
BEGIN
  SELECT orphans INTO v_policy FROM meta.links WHERE id = p_link;
  SELECT orphans INTO v_exp FROM meta.link_expected WHERE link_id = p_link;
  IF v_mode = 'profile' THEN
    RETURN v_exp;
  END IF;
  IF v_policy = '0' AND p_orphans > 0 THEN
    RAISE EXCEPTION 'связь %: сирот % — по описи их не бывает (orphans = 0)', p_link, p_orphans;
  END IF;
  IF v_mode = 'slice' THEN
    IF v_policy = 'full' AND v_exp IS NULL THEN
      RAISE EXCEPTION 'связь %: сирот % — в slice.json числа нет (заложенные швы сверяются с ним)', p_link, p_orphans;
    END IF;
    IF coalesce(v_exp, 0) <> p_orphans THEN
      RAISE EXCEPTION 'связь %: сирот %, в slice.json — % (висеть должно столько же, сколько в full)', p_link,
        p_orphans, coalesce(v_exp, 0);
    END IF;
    RETURN coalesce(v_exp, 0);
  END IF;
  RETURN NULL;
END $$;
COMMENT ON FUNCTION meta.allowed(text, bigint) IS 'Допуск сирот связи по режиму: больше допуска — ошибка; итог — сколько ждали';

CREATE FUNCTION meta.not_linked(p_link text) RETURNS text LANGUAGE plpgsql AS $$
BEGIN
  UPDATE meta.link_report SET status = 'not_linked',
         detail = 'терпимый режим: ' || (SELECT l.to_dataset || '.' || l.to_table FROM meta.links l WHERE l.id = p_link)
                  || ' — не как в full, ключ не ставится'
   WHERE link_id = p_link;
  RETURN 'not_linked';
END $$;

CREATE FUNCTION meta.fk(p_link text, p_ddl text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
  l meta.links;
  v_on text;
  v_nn text;
  v_key text;
  v_rows bigint;
  v_orph bigint;
  v_exp bigint;
  v_status text;
BEGIN
  SELECT * INTO STRICT l FROM meta.links WHERE id = p_link AND world = 'fk';
  IF NOT meta.target_linked(p_link) THEN
    RETURN meta.not_linked(p_link);
  END IF;
  SELECT string_agg(format('t.%I = s.%I', tc, fc), ' AND ' ORDER BY i),
         string_agg(format('s.%I IS NOT NULL', fc), ' AND ' ORDER BY i),
         string_agg(format('s.%I::text', fc), ' || '' '' || ' ORDER BY i)
    INTO v_on, v_nn, v_key
    FROM unnest(l.to_columns, l.from_columns) WITH ORDINALITY u(tc, fc, i);
  EXECUTE format('SELECT count(*), count(*) FILTER (WHERE NOT EXISTS (SELECT 1 FROM %I.%I t WHERE %s)) FROM %I.%I s WHERE %s',
                 l.to_dataset, l.to_table, v_on, l.from_dataset, l.from_table, v_nn) INTO v_rows, v_orph;
  v_exp := meta.allowed(p_link, v_orph);
  IF v_orph > 0 AND v_orph < 10000 THEN
    EXECUTE format('INSERT INTO meta.link_orphans SELECT DISTINCT %L, %s FROM %I.%I s WHERE %s AND NOT EXISTS (SELECT 1 FROM %I.%I t WHERE %s)',
                   p_link, v_key, l.from_dataset, l.from_table, v_nn, l.to_dataset, l.to_table, v_on);
  END IF;
  IF v_orph = 0 THEN
    EXECUTE p_ddl;
    v_status := 'validated';
  ELSE
    EXECUTE p_ddl || ' NOT VALID';
    v_status := 'not_valid';
  END IF;
  UPDATE meta.link_report SET status = v_status, rows_from = v_rows, found = v_rows - v_orph, orphans = v_orph,
         expected = v_exp, constraint_name = l.object,
         detail = CASE WHEN v_orph > 0 THEN 'NOT VALID: старые строки с сиротами не проверяются, новые — да' END
   WHERE link_id = p_link;
  RETURN v_status;
END $$;
COMMENT ON FUNCTION meta.fk(text, text) IS 'Сначала отчёт, потом ключ: сирот 0 — FK проверенный; сколько допущено — NOT VALID; больше — ошибка';

CREATE FUNCTION meta.bridge_arc(p_link text, p_count text, p_insert text, p_orphans text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
  l meta.links;
  v_rows bigint;
  v_found bigint;
  v_orph bigint;
  v_exp bigint;
BEGIN
  SELECT * INTO STRICT l FROM meta.links WHERE id = p_link AND world = 'bridge';
  IF NOT meta.target_linked(p_link) THEN
    RETURN meta.not_linked(p_link);
  END IF;
  EXECUTE p_count INTO v_rows;
  EXECUTE p_insert;
  GET DIAGNOSTICS v_found = ROW_COUNT;
  v_orph := v_rows - v_found;
  v_exp := meta.allowed(p_link, v_orph);
  IF v_orph > 0 AND v_orph < 10000 THEN
    EXECUTE format('INSERT INTO meta.link_orphans SELECT DISTINCT %L, k FROM (%s) o(k)', p_link, p_orphans);
  END IF;
  UPDATE meta.link_report SET status = 'bridge', rows_from = v_rows, found = v_found, orphans = v_orph,
         expected = v_exp, constraint_name = l.object || '.' || array_to_string(l.arc, ', ')
   WHERE link_id = p_link;
  RETURN 'bridge';
END $$;
COMMENT ON FUNCTION meta.bridge_arc(text, text, text, text) IS 'Дуга моста: строк с ключом, вставка найденных, сироты — по допуску связи';

CREATE FUNCTION meta.bridge_rest(p_bridge text, p_source text, p_count text) RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
  v_total bigint;
  v_no_arc bigint;
BEGIN
  EXECUTE p_count INTO v_total, v_no_arc;
  INSERT INTO meta.bridge_report VALUES (p_bridge, p_source, v_total, v_total - v_no_arc, v_no_arc);
  RETURN v_no_arc;
END $$;
COMMENT ON FUNCTION meta.bridge_rest(text, text, text) IS 'Мост: строк с заполненной ссылкой и сколько из них не подошли ни одной дуге';

CREATE FUNCTION meta.count_link(p_link text, p_rows text, p_found text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
  v_rows bigint;
  v_found bigint;
BEGIN
  IF NOT meta.target_linked(p_link) THEN
    RETURN meta.not_linked(p_link);
  END IF;
  EXECUTE p_rows INTO v_rows;
  EXECUTE p_found INTO v_found;
  UPDATE meta.link_report SET status = 'mdm', rows_from = v_rows, found = v_found,
         constraint_name = (SELECT object FROM meta.links WHERE id = p_link)
   WHERE link_id = p_link;
  RETURN 'mdm';
END $$;
COMMENT ON FUNCTION meta.count_link(text, text, text) IS 'Связь через mdm: строк «откуда» и сколько из них с записью цели у того же человека';

CREATE FUNCTION meta.finish() RETURNS void LANGUAGE plpgsql AS $$
DECLARE v_left text;
BEGIN
  SELECT string_agg(link_id, ', ' ORDER BY link_id) INTO v_left FROM meta.link_report WHERE status = 'pending';
  IF v_left IS NOT NULL THEN
    RAISE EXCEPTION 'связи без итога (pending): %', v_left;
  END IF;
  IF (SELECT count(*) FROM meta.releases) <> (SELECT count(*) FROM meta.datasets) THEN
    RAISE EXCEPTION 'загружено наборов %, ждали %', (SELECT count(*) FROM meta.releases), (SELECT count(*) FROM meta.datasets);
  END IF;
END $$;
COMMENT ON FUNCTION meta.finish() IS 'Конец сборки: у каждой связи — итог, загружены все наборы';
"""


# ---------------------------------------------------------------------------------------------------- имена платформы

NAMES_LATIN = {"982945308d3682d1", "50bc66d8aae5ae90", "fd136cd6601aef10", "092cda390b474161", "8cfde6efdfc4ed5a",
               "0dbe5eed7bf15a42", "77f1d1c04d32a84a", "a6821122b64a72ba"}
NAMES_CYRILLIC = {"c037f15add3d1757", "0bad1136a07245ad", "c12fdda346bf0a11", "4aa04a3894d5c154", "74f67b3a9663985a",
                  "ae514376b4b4e65a", "33ec610cf8e982ea", "f1bba88bef55f16f", "45bc527702c7eb85", "b2d6128df55b4571",
                  "80ef7bcba2d74f24"}


def internal_names(text):
    """Число слов-внутренних имён платформы в тексте (отпечатки — как у core.check.PublicNames: латиница — и внутри
    слова, 4–8 букв; кириллица — слово целиком). Сами слова не печатаются."""
    hits = 0
    for token in re.findall(r"[^\W\d_]+", text.lower()):
        if hashlib.sha256(token.encode("utf-8")).hexdigest()[:16] in NAMES_CYRILLIC:
            hits += 1
            continue
        for a in range(len(token)):
            for b in range(a + 4, min(a + 8, len(token)) + 1):
                sub = token[a:b]
                if not re.fullmatch(r"[a-z]+", sub):
                    break
                if hashlib.sha256(sub.encode()).hexdigest()[:16] in NAMES_LATIN:
                    hits += 1
    return hits


# ---------------------------------------------------------------------------------------------------- команды

def build(root=ROOT, links_path=None):
    order, datasets = load_graph(root)
    schemas = load_schemas(order, root)
    header, links, text = read_links(links_path or root / "world" / "links.csv")
    problems = check_links(header, links, schemas, order)
    return order, datasets, schemas, links, text, problems


def cmd_links(args, root=ROOT, out=sys.stdout):
    order, datasets, schemas, links, text, problems = build(root)
    for p in problems:
        print("⛔ " + p, file=out)
    if internal_names(text):
        problems.append("names")
        print("⛔ links.csv: внутренние имена платформы", file=out)
    by = {}
    for l in links:
        by[(l.kind, l.world)] = by.get((l.kind, l.world), 0) + 1
    print(f"опись: {len(links)} связей; таблиц наборов по DDL — {sum(len(s) for s in schemas.values())}", file=out)
    for w in WORLDS:
        n = sum(v for (k, ww), v in by.items() if ww == w)
        detail = ", ".join(f"{k} {v}" for (k, ww), v in sorted(by.items()) if ww == w)
        print(f"  {w}: {n} ({detail})", file=out)
    bridges = sorted({l.object for l in links if l.world == "bridge"})
    print(f"  мостов {len(bridges)}: " + ", ".join(b.split('.', 1)[1] for b in bridges), file=out)
    return 1 if problems else 0


def cmd_sql(args, root=ROOT, out=sys.stdout):
    order, datasets, schemas, links, text, problems = build(root)
    if problems:
        for p in problems:
            print("⛔ " + p, file=out)
        return 1
    sql = Gen(links, schemas, order, datasets, hashlib.sha256(text.encode("utf-8")).hexdigest()).generate()
    if internal_names(sql):
        print("⛔ world-links.sql: внутренние имена платформы", file=out)
        return 1
    target = Path(args.out) if args.out else root / "world" / "world-links.sql"
    if args.check:
        have = target.read_text(encoding="utf-8") if target.exists() else None
        if have != sql:
            print(f"⛔ {target}: устарел — python3 -X utf8 -I tools/world_db.py sql", file=out)
            return 1
        print(f"✅ {target.name} — как из описи ({len(links)} связей)", file=out)
        return 0
    target.write_text(sql, encoding="utf-8", newline="\n")
    print(f"✅ {target}: {len(sql.splitlines())} строк, {len(links)} связей, "
          f"sha256 {hashlib.sha256(sql.encode('utf-8')).hexdigest()}", file=out)
    return 0


def psql(db, sql, psql_bin="psql"):
    # сеанс — UTC, как у dump-world.sh и pg-check-world.sh: вывод сверяется с ожиданиями, собранными на другой машине
    env = dict(os.environ, PGOPTIONS=(os.environ.get("PGOPTIONS", "") + " -c TimeZone=UTC -c DateStyle=ISO,YMD").strip())
    r = subprocess.run([psql_bin, "-X", "-q", "-v", "ON_ERROR_STOP=1", "-d", db, "-At", "-F", "\t"],
                       input=sql, capture_output=True, text=True, encoding="utf-8", env=env)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip())
    return [line.split("\t") for line in r.stdout.splitlines() if line != ""]


def cmd_check(args, root=ROOT, out=sys.stdout):
    """Самопроверки §7 по загруженной базе: (1) таблицы и строки, (3) отчёт связей, (4) world/pg-check.sql,
    (7) имена платформы в текстах базы."""
    order, datasets, schemas, links, text, problems = build(root)
    report = []

    def item(ok, line):
        report.append(("✅ " if ok else "⛔ ") + line)
        if not ok:
            problems.append(line)

    db = args.db
    mode = dict(psql(db, "SELECT key, value FROM meta.settings")).get("mode")
    # (1) таблицы наборов и строки
    want_tables = sum(len(s) for s in schemas.values())
    have = psql(db, "SELECT n.nspname, count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
                    "WHERE c.relkind IN ('r', 'p') AND n.nspname IN (" + ", ".join(lit(c) for c in order)
                + ") GROUP BY 1")
    n_tables = sum(int(n) for _, n in have)
    item(n_tables == want_tables, f"(1) таблиц наборов {n_tables}, по DDL выпусков — {want_tables}")
    rows = psql(db, "SELECT count(*), coalesce(sum(rows), 0), count(*) FILTER (WHERE same_as_full) FROM meta.tables")[0]
    item(int(rows[0]) == want_tables, f"(1) meta.tables: таблиц {rows[0]}, строк {rows[1]} (сверены с count(*) при "
                                      f"загрузке), как в full — {rows[2]}")
    # (3) отчёт связей
    rep = {r[0]: r for r in psql(db, "SELECT link_id, status, coalesce(rows_from::text, ''), coalesce(found::text, ''), "
                                     "coalesce(orphans::text, ''), coalesce(expected::text, '') FROM meta.link_report")}
    item(set(rep) == {l.id for l in links}, f"(3) отчёт связей: строк {len(rep)}, в описи — {len(links)}")
    by_status = {}
    for r in rep.values():
        by_status[r[1]] = by_status.get(r[1], 0) + 1
    report.append("    по статусам: " + ", ".join(f"{s} {by_status[s]}" for s in STATUSES if s in by_status))
    bad = []
    for l in links:
        r = rep.get(l.id)
        if r is None:
            continue
        st = r[1]
        if st == "pending":
            bad.append(f"{l.id}: pending")
        elif l.world == "fk" and l.kind in ("fk_input", "future_wld") and l.orphans == "0" and mode != "profile" \
                and st != "validated":
            bad.append(f"{l.id}: {st}, ждали validated")
        elif l.world == "bridge" and mode != "profile" and st != "bridge":
            bad.append(f"{l.id}: {st}, ждали bridge")
    item(not bad, "(3) статусы связей — как по описи и режиму" + (": " + "; ".join(bad[:20]) if bad else ""))
    report_lines = ["\t".join(rep[k][:5]) for k in sorted(rep)]
    if args.expected and (Path(args.expected) / "link_report.tsv").exists():
        exp = Path(args.expected) / "link_report.tsv"
        want = exp.read_text(encoding="utf-8").splitlines()
        diff = sorted(set(want) ^ set(report_lines))
        item(not diff, f"(3) отчёт связей (статус, строк, найдено, сирот) — как {exp}"
             + (": расходятся " + "; ".join(diff[:10]) if diff else ""))
    if args.save_report:
        Path(args.save_report).write_text("\n".join(report_lines) + "\n", encoding="utf-8", newline="\n")
    # (4) контрольные запросы базы
    if PG_CHECK.exists() or (root / "world" / "pg-check.sql").exists():
        lines = psql(db, (root / "world" / "pg-check.sql").read_text(encoding="utf-8"))
        text_lines = ["\t".join(x) for x in lines]
        broken = [t for t in text_lines if t.startswith("нарушений:")
                  and any(v.strip() != "0" for v in t.rsplit(" — ", 1)[-1].split(","))]
        item(not broken, f"(4) world/pg-check.sql: строк {len(text_lines)}, инвариантов с нарушениями — {len(broken)}"
             + (": " + "; ".join(broken[:10]) if broken else ""))
        if args.expected:
            exp = Path(args.expected) / "pg-check.txt"
            if exp.exists():
                want = exp.read_text(encoding="utf-8").splitlines()
                item(want == text_lines, f"(4) вывод — как {exp}")
        if args.save:
            Path(args.save).write_text("\n".join(text_lines) + "\n", encoding="utf-8", newline="\n")
    # (7) имена платформы в текстах базы
    texts = [root / "world" / n for n in ("links.csv", "world-links.sql", "pg-check.sql", "README.md")]
    hits = {p.name: internal_names(p.read_text(encoding="utf-8")) for p in texts if p.exists()}
    item(not any(hits.values()), "(7) внутренних имён платформы нет: " + ", ".join(hits))
    for line in report:
        print(line, file=out)
    print("ОБЩАЯ БАЗА В ПОРЯДКЕ" if not problems else "ОБЩАЯ БАЗА НЕ ПРОШЛА САМОПРОВЕРКИ", file=out)
    if args.summary:
        with open(args.summary, "a", encoding="utf-8") as f:
            f.write(f"### Общая база: самопроверки (режим {mode})\n\n```\n" + "\n".join(report) + "\n```\n")
    return 0 if not problems else 1


def main(argv, root=ROOT, out=sys.stdout):
    ap = argparse.ArgumentParser(prog="world_db.py", description=__doc__.split("\n\n")[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("links")
    s = sub.add_parser("sql")
    s.add_argument("--out")
    s.add_argument("--check", action="store_true")
    c = sub.add_parser("check")
    c.add_argument("--db", required=True)
    c.add_argument("--expected")
    c.add_argument("--summary")
    c.add_argument("--save", help="записать вывод world/pg-check.sql в файл (для ожиданий: pg-check.txt)")
    c.add_argument("--save-report", help="записать отчёт связей в файл (для ожиданий: link_report.tsv — id, статус, "
                                         "строк, найдено, сирот)")
    args = ap.parse_args(argv)
    return {"links": cmd_links, "sql": cmd_sql, "check": cmd_check}[args.cmd](args, root, out)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
