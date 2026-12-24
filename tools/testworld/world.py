#!/usr/bin/env python3
"""Тестовый мир — крошечный согласованный мир двенадцати наборов в формате выпуска full (только стандартная
библиотека, Python 3.12).

    python3 -X utf8 -I tools/testworld/world.py [--small ШАБЛОН] [--wld-full ПАПКА] [--out ПАПКА] [--mini ПАПКА]

ШАБЛОН — папка выпуска small набора с {code} (по умолчанию tools/testworld/in/{code}/small — их качает fetch.sh;
или переменная TESTWORLD_SMALL): строки мира — строки small (входы сверяются по sha256_tsv с <код>/expected/<версия>-
small.json репозитория); «Мир» — его full (--wld-full, по умолчанию tools/testworld/in/wld/full, 4 МБ). Выход: ПАПКА/full/<код>/ — *.tsv.gz, manifest.json, DDL и загрузчик выпуска; ПАПКА/expected.json
— ожидания (люди, жребии, зёрна по долям, висячие ссылки, разрешимость связей); --mini — то же мини-миром для тестов
Java (<код>/<таблица>.tsv без gzip, period.json, expected/). Детерминирован: функция входов и seed."""
import gzip
import hashlib
import json
import shutil
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import draw as D                     # noqa: E402
from engine import Dataset           # noqa: E402
import people                        # noqa: E402
import links                         # noqa: E402
import sup_world                     # noqa: E402
import hld_world                     # noqa: E402

ROOT = HERE.parent.parent
ORDER = ['wld', 'air', 'sto', 'auc', 'mov', 'gam', 'spt', 'bnk', 'net', 'crp', 'sup', 'hld']
TW_SEED = 20261223
VERSION = 'testworld 0.1.0'


def tsv_bytes(cols, rows):
    out = ['\t'.join(cols)]
    out.extend('\t'.join(r) for r in rows)
    return ('\n'.join(out) + '\n').encode('utf-8')


def check_inputs(code, src):
    """Строки small — те же, что в выпуске: sha256_tsv каждой таблицы против ожиданий репозитория."""
    exp = ROOT / code / 'expected' / ('%s-data-v1-%s.json' % (code, 'full' if code == 'wld' else 'small'))
    e = json.loads(exp.read_text(encoding='utf-8'))
    bad = []
    for f in e['files']:
        p = Path(src) / f['name']
        h = hashlib.sha256()
        with gzip.open(p, 'rb') as fi:
            for chunk in iter(lambda: fi.read(1 << 20), b''):
                h.update(chunk)
        if h.hexdigest() != f['sha256_tsv']:
            bad.append(f['name'])
    if bad:
        raise SystemExit('%s: входы не те, что в выпуске (sha256_tsv): %s' % (code, ', '.join(bad)))
    return {f['table']: f['sha256_tsv'] for f in e['files']}


class World:
    def __init__(self, small, wld_full, verify=True):
        self.small = small
        self.wld_full = wld_full
        self.ds = {}
        self.inputs = {}
        self.verify = verify
        self.planted = []        # заложенные висячие ссылки
        self.inherited = []      # висят и в выпуске (не нашлись нигде)
        self.notes = []
        self.link_report = {}

    def inherit(self, link, desc, value, why='нет и в выпуске'):
        if (link, value) in getattr(self, '_inh', set()):
            return
        self._inh = getattr(self, '_inh', set()) | {(link, value)}
        self.inherited.append({'link': link, 'desc': desc, 'value': value, 'why': why})

    def src(self, code):
        return Path(self.wld_full) if code == 'wld' else Path(self.small.replace('{code}', code))

    def load(self, code):
        src = self.src(code)
        if self.verify:
            self.inputs[code] = check_inputs(code, src)
        d = Dataset(code, src)
        self.ds[code] = d
        return d

    def build(self):
        for code in ORDER:
            self.load(code)
        self.plan = people.Plan(self)
        self.plan.choose()
        import time
        for code in ORDER:
            t0 = time.time()
            print('набор', code, end=' ', flush=True)
            if code == 'sup':
                sup_world.build(self)
            elif code == 'hld':
                hld_world.build(self)
            else:
                people.select(self, code)
                links.resolve(self, code)
            d = self.ds[code]
            print('%.0f с, проходов замыкания %d, строк %d' % (time.time() - t0, d.passes,
                                                               sum(len(t.kept) for t in d.tabs.values())), flush=True)
            bad = d.check_closed()
            if bad:
                raise SystemExit('%s: ключи внутри набора висят: %s' % (code, bad[:5]))
        links.plant(self)


    # ---------------------------------------------------------------- запись

    def write(self, out, mini=None):
        out = Path(out)
        full = out / 'full'
        if full.exists():
            shutil.rmtree(full)
        full.mkdir(parents=True)
        sums = {}
        for code in ORDER:
            d = self.ds[code]
            folder = full / code
            folder.mkdir()
            files = []
            for name in d.schema.order:
                tab = d[name]
                data = tsv_bytes(tab.cols, tab.sorted_rows())
                packed = gzip.compress(data, compresslevel=6, mtime=0)
                (folder / (name + '.tsv.gz')).write_bytes(packed)
                files.append({'name': name + '.tsv.gz', 'table': name, 'rows': len(tab.kept), 'bytes': len(packed),
                              'sha256': hashlib.sha256(packed).hexdigest(),
                              'sha256_tsv': hashlib.sha256(data).hexdigest()})
                sums[(d.version, name + '.tsv.gz')] = files[-1]
            for t in ('schema-tables.sql', 'schema-constraints.sql', 'load-postgres.psql', 'LICENSE'):
                shutil.copyfile(d.src / t, folder / t)
            (folder / 'SOURCE.md').write_text(
                '# %s — тестовый мир\n\nКрошечный согласованный мир для тестов среза и общей базы: строки — строки '
                'выпуска `%s` (`%s`), замкнутые по ключам набора; ключи между наборами переписаны так, чтобы '
                'разрешаться в тестовом мире (кроме заложенных висячих — `expected.json`). Сборка — `%s`, seed %d. '
                'Это не выпуск набора.\n' % (d.version, d.version, d.manifest.get('profile', 'full'), VERSION, TW_SEED),
                encoding='utf-8')
            d.out_files = files
        for code in ORDER:
            d = self.ds[code]
            m = {k: v for k, v in d.manifest.items() if k != 'files'}
            m['profile'] = 'full'
            m['scale'] = '1.0'
            if 'inputs' in m:
                for inp in m['inputs']:
                    got = sums.get((inp.get('release'), inp.get('name')))
                    if got:
                        inp['sha256_tsv'] = got['sha256_tsv']
                        if 'rows' in inp:
                            inp['rows'] = got['rows']
            m['testworld'] = {'tool': VERSION, 'seed': TW_SEED,
                              'from': '%s %s' % (d.version, d.manifest.get('profile', 'full'))}
            m['files'] = d.out_files
            (full / code / 'manifest.json').write_text(json.dumps(m, ensure_ascii=False, indent=2) + '\n',
                                                       encoding='utf-8')
        exp = people.expectations(self)
        (out / 'expected.json').write_text(json.dumps(exp, ensure_ascii=False, indent=1) + '\n', encoding='utf-8')
        if mini:
            self.write_mini(Path(mini), exp)
        return exp

    def write_mini(self, mini, exp):
        if mini.exists():
            shutil.rmtree(mini)
        mini.mkdir(parents=True)
        for code in ORDER:
            d = self.ds[code]
            folder = mini / code
            folder.mkdir()
            for name in d.schema.order:
                tab = d[name]
                if tab.kept:
                    (folder / (name + '.tsv')).write_bytes(tsv_bytes(tab.cols, tab.sorted_rows()))
            period = d.manifest.get('period')
            if period:
                (folder / 'period.json').write_text(json.dumps(period, ensure_ascii=False) + '\n', encoding='utf-8')
        (mini / 'expected').mkdir()
        (mini / 'expected' / 'expected.json').write_text(json.dumps(exp, ensure_ascii=False, indent=1) + '\n',
                                                         encoding='utf-8')
        # по профилю — зёрна и их записи в виде slice_persons / slice_records (роль seed)
        for prof in people.PROFILES:
            folder = mini / 'expected' / prof
            folder.mkdir()
            seeds = [p for p in exp['persons'] if p['seed'][prof]]
            lines = ['person_id\tdraw\tweight\tbrands\trole']
            lines += ['%d\t%s\t%d\t%d\tseed' % (p['person_id'], p['draw'], p['weight'], p['brands']) for p in seeds]
            (folder / 'slice_persons.tsv').write_text('\n'.join(lines) + '\n', encoding='utf-8')
            lines = ['record_id\tdataset\tsource_table\tsource_key\tperson_id\trole']
            recs = sorted((r['record_id'], r, p['person_id']) for p in seeds for r in p['records'] if r['record_id'])
            lines += ['%d\t%s\t%s\t%s\t%d\tseed' % (rid, r['dataset'], r['source_table'], r['source_key'], pid)
                      for rid, r, pid in recs]
            (folder / 'slice_records.tsv').write_text('\n'.join(lines) + '\n', encoding='utf-8')


def main(argv):
    import faulthandler
    import signal
    if hasattr(signal, 'SIGUSR1'):
        faulthandler.register(signal.SIGUSR1)
    import os
    small = os.environ.get('TESTWORLD_SMALL', str(HERE / 'in' / '{code}' / 'small'))
    wld_full = os.environ.get('TESTWORLD_WLD', str(HERE / 'in' / 'wld' / 'full'))
    out = str(HERE / 'out')
    mini = None
    verify = True
    i = 1
    while i < len(argv):
        a = argv[i]
        if a == '--small':
            small = argv[i + 1]
            i += 1
        elif a == '--wld-full':
            wld_full = argv[i + 1]
            i += 1
        elif a == '--out':
            out = argv[i + 1]
            i += 1
        elif a == '--mini':
            mini = argv[i + 1]
            i += 1
        elif a == '--no-verify':
            verify = False
        else:
            print(__doc__)
            return 2
        i += 1
    w = World(small, wld_full, verify=verify)
    w.build()
    exp = w.write(out, mini)
    print('мир:', ', '.join('%s %d' % (c, sum(len(t.kept) for t in w.ds[c].tabs.values())) for c in ORDER))
    print('людей', len(exp['persons']), 'записей', sum(len(p['records']) for p in exp['persons']))
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
