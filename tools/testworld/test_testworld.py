"""Тесты тестового мира (без сети):  python3 -X utf8 -m unittest discover -s tools/testworld -p 'test_*.py'

* жребий Python = Java (числа сняты с core.random.RandomStreams, JDK 25);
* разбор DDL — на схемах двенадцати наборов репозитория (<код>/schema/);
* мир, если собран (tools/testworld/out/): check.py — согласован; ожидания — те же правила, что у ядра;
* TESTWORLD_BUILD=1 — собрать мир дважды (нужны входы fetch.sh) и сравнить sha256_tsv всех таблиц: детерминизм."""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
sys.path.insert(0, str(HERE))

import draw as D            # noqa: E402
from ddl import Schema      # noqa: E402

# (seed, поток, ключ, текстовый ли ключ, unit из Java)
JAVA = [
    (20261207, 'sup.profile', 0, False, 0.17765992842823053),
    (20261207, 'sup.profile', 1, False, 0.41113912320574686),
    (20261207, 'sup.profile', -1, False, 0.9785429046874067),
    (20261207, 'sup.profile', 9223372036854775807, False, 0.049624362188936955),
    (20261207, 'sup.profile', 100000001, False, 0.02888291799851117),
    (20261207, 'sup.profile', 100000213, False, 0.11605959221422046),
    (20261207, 'sup.profile', 100001908, False, 1.358964691926534E-4),
    (20261207, 'sup.profile', 900000003, False, 0.9813768201564315),
    (20261207, 'slice.sto.visitors', 1, False, 0.6440039155612975),
    (0, 'sup.desk.profile', 30, False, 8.45018650221796E-4),
    (20250901, 'air.small', 'G4553X', True, 4.134111563636189E-4),
    (20250901, 'air.small', 'UAS102', True, 0.0023201961153815898),
]
CODES = ['wld', 'air', 'sto', 'auc', 'mov', 'gam', 'spt', 'bnk', 'net', 'crp', 'sup', 'hld']


class DrawTest(unittest.TestCase):
    def test_same_as_java(self):
        for seed, name, key, text, want in JAVA:
            got = D.unit_text(seed, name, key) if text else D.unit(seed, name, key)
            self.assertEqual(got, want, (seed, name, key))

    def test_record_id_and_seed_rule(self):
        self.assertEqual(D.record_id(D.SRC_STO, 213), 100000213)
        self.assertEqual(D.record_id(D.SRC_AIR, 1), 800000001)
        self.assertEqual(D.record_id(D.SRC_SUP, 3), 900000003)
        self.assertTrue(D.is_seed(0.019, 0.005, 4))
        self.assertFalse(D.is_seed(0.019, 0.005, 1))
        self.assertTrue(D.is_seed(0.9, 1.0, 1))

    def test_nested(self):
        # зёрна меньшей доли — подмножество зёрен большей (жребий общий)
        draws = [D.person_draw(D.record_id(D.SRC_STO, k)) for k in range(1, 2000)]
        small = {i for i, d in enumerate(draws) if D.is_seed(d, 0.005, 1)}
        medium = {i for i, d in enumerate(draws) if D.is_seed(d, 0.02, 1)}
        self.assertTrue(small <= medium)


class DdlTest(unittest.TestCase):
    def test_twelve_schemas(self):
        tables = fks = 0
        for code in CODES:
            s = Schema(ROOT / code / 'schema')
            for t in s.tables.values():
                self.assertTrue(t.pk, (code, t.name))
                for cols, tt, tcols in t.fks:
                    target = s.tables[tt]
                    self.assertTrue(tuple(tcols) == target.pk or tuple(tcols) in [tuple(u) for u in target.unique])
                    fks += 1
            tables += len(s.tables)
        self.assertGreaterEqual(tables, 411)
        self.assertGreaterEqual(fks, 770)


OUT = HERE / 'out'


@unittest.skipUnless((OUT / 'expected.json').exists(), 'мир не собран (world.py)')
class WorldTest(unittest.TestCase):
    def test_check(self):
        r = subprocess.run([sys.executable, '-X', 'utf8', '-I', str(HERE / 'check.py'), str(OUT)],
                           capture_output=True, text=True, encoding='utf-8')
        self.assertEqual(r.returncode, 0, r.stdout[-3000:])
        self.assertIn('МИР СОГЛАСОВАН', r.stdout)

    def test_expectations(self):
        e = json.loads((OUT / 'expected.json').read_text(encoding='utf-8'))
        persons = e['persons']
        self.assertTrue(20 <= len(persons) <= 80, len(persons))
        cross = [p for p in persons if p['brands'] >= 2]
        self.assertTrue(any(p['brands'] == 4 for p in cross))
        self.assertTrue(all(p['weight'] == 4 for p in cross))
        for name, s in e['rule']['profiles'].items():
            seeds = [p['person_id'] for p in persons if p['seed'][name]]
            self.assertEqual(seeds, e['seeds'][str(s)])
            self.assertTrue(seeds, name)
        self.assertLessEqual(set(e['seeds']['0.005']), set(e['seeds']['0.02']))
        self.assertTrue(e['dangling']['planted'])
        # человек «Кременъ» = id клиента; прочие — после наибольшего, по возрастанию ключа жребия
        keys = [p['draw_key'] for p in sorted(persons, key=lambda p: p['person_id'])]
        self.assertEqual(keys, sorted(keys))


@unittest.skipUnless(os.environ.get('TESTWORLD_BUILD') == '1', 'TESTWORLD_BUILD=1 — сборка дважды (≈ 6 мин)')
class DeterminismTest(unittest.TestCase):
    def test_twice(self):
        sums = []
        for _ in range(2):
            with tempfile.TemporaryDirectory() as tmp:
                subprocess.run([sys.executable, '-X', 'utf8', '-I', str(HERE / 'world.py'), '--out', tmp], check=True,
                               capture_output=True)
                one = {}
                for code in CODES:
                    m = json.loads((Path(tmp) / 'full' / code / 'manifest.json').read_text(encoding='utf-8'))
                    one.update({(code, f['name']): f['sha256_tsv'] for f in m['files']})
                one['expected'] = (Path(tmp) / 'expected.json').read_bytes()
                sums.append(one)
        self.assertEqual(sums[0], sums[1])


if __name__ == '__main__':
    unittest.main()
