"""Тесты tools/world_passport.py (паспорт общей базы мира): python3 -X utf8 -I -m unittest discover -s tools -p 'test_*.py'"""
import hashlib
import io
import json
import tempfile
import unittest
from pathlib import Path

import world_passport as wp

SETTINGS = """code=world
title=Мир в одной базе
summary=два набора в одной базе
version=world-db-v1
license=MIT
release.environment=world-db-release
tool=world_db.py 1.0.0
links.file=links.csv
links.sha256=
profiles=small medium
profile.small=срез 0,5 %
profile.medium=срез 2 %
slice.seed=20261207
slice.share.small=0.005
slice.share.medium=0.02
slice.boost=4
medium.single_copy_gb=25
slice.release=
slice.small.sha256=
slice.medium.sha256=
"""


def sha(b):
    return hashlib.sha256(b).hexdigest()


class WorldPassportTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        # два набора: bbb берёт выпуск aaa; у каждого — ожидания full
        self.tables = {"aaa": {"cities": sha(b"c"), "countries": sha(b"k")}, "bbb": {"orders": sha(b"o")}}
        for code, ins in (("aaa", ""), ("bbb", "inputs=cities\ninput.cities.file=cities.tsv.gz\n"
                                              "input.cities.release=aaa-data-v1\ninput.cities.sha256_tsv=" + "1" * 64 + "\n")):
            d = self.root / code
            (d / "expected").mkdir(parents=True)
            (d / "dataset.properties").write_text(f"code={code}\ntitle={code}\nversion={code}-data-v1\n{ins}",
                                                  encoding="utf-8")
            files = [{"name": f"{t}.tsv.gz", "table": t, "rows": 1, "sha256_tsv": s} for t, s in self.tables[code].items()]
            (d / "expected" / f"{code}-data-v1-full.json").write_text(json.dumps({"files": files}), encoding="utf-8")
        # манифесты выпусков — как их кладёт tools/ci/inputs.sh world DIR
        self.man = self.root / "inputs"
        for code, ts in self.tables.items():
            (self.man / code).mkdir(parents=True)
            m = {"version": f"{code}-data-v1", "profile": "full",
                 "files": [{"name": f"{t}.tsv.gz", "table": t, "rows": 1, "sha256_tsv": s} for t, s in ts.items()]}
            (self.man / code / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
        (self.root / "world").mkdir()
        self.path = self.root / "world" / "world.properties"
        self.path.write_text(SETTINGS, encoding="utf-8")

    def tearDown(self):
        self.tmp.cleanup()

    def run_main(self, *argv):
        out = io.StringIO()
        rc = wp.main(list(argv), root=self.root, out=out)
        return rc, out.getvalue()

    def written(self):
        rc, out = self.run_main("--write", "--manifests", str(self.man))
        self.assertEqual(0, rc, out)
        return self.path.read_text(encoding="utf-8")

    def edit(self, old, new):
        text = self.path.read_text(encoding="utf-8")
        self.assertIn(old, text)
        self.path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def slice_doc(self, profile="small", **over):
        # slice.json профиля — как пишет инструмент среза: входы по набору (выпуск, сумма манифеста, таблицы full)
        doc = {"version": "world-slice-v1", "tool": "slice 0.1.0", "profile": f"world-{profile}",
               "share": {"small": 0.005, "medium": 0.02}[profile], "weight": 4, "seed": 20261207, "stream": "sup.profile",
               "inputs": {c: {"version": f"{c}-data-v1", "manifest_sha256": wp.sha256_file(self.man / c / "manifest.json"),
                              "tables": {t: {"rows": 1, "sha256_tsv": h} for t, h in ts.items()}}
                          for c, ts in self.tables.items()}}
        doc.update(over)
        p = self.root / f"world-{profile}.slice.json"
        p.write_text(json.dumps(doc), encoding="utf-8")
        return p

    def test_write_then_check(self):
        text = self.written()
        self.assertIn("inputs=aaa bbb\n", text)
        self.assertIn(f"input.aaa.sha256={wp.sha256_file(self.man / 'aaa' / 'manifest.json')}\n", text)
        self.assertIn(f"full.bbb.orders={sha(b'o')}\n", text)
        rc, out = self.run_main()
        self.assertEqual(0, rc, out)
        self.assertIn("входов 2 (порядок графа), таблиц full 3; снимка среза нет", out)
        self.assertIn("⚠ world/world.properties: нет world/links.csv", out)
        rc, out = self.run_main("--manifests", str(self.man))
        self.assertEqual(0, rc, out)
        self.assertIn("манифесты выпусков — как в паспорте", out)
        rc, out = self.run_main("--strict")
        self.assertEqual(1, rc)
        self.assertIn("⛔ world/world.properties: снимка среза нет", out)
        self.assertEqual((0, "world-db-v1\n"), self.run_main("--get", "version"))
        self.assertEqual(text, self.written())  # второй раз — те же байты

    def test_links_pinned(self):
        (self.root / "world" / "links.csv").write_text("a;b\n", encoding="utf-8")
        text = self.written()
        self.assertIn(f"links.sha256={sha(b'a;b' + chr(10).encode())}\n", text)
        self.assertEqual(0, self.run_main()[0])
        (self.root / "world" / "links.csv").write_text("a;c\n", encoding="utf-8")
        rc, out = self.run_main()
        self.assertEqual(1, rc)
        self.assertIn("links.sha256 — не сумма world/links.csv", out)

    def test_tables_and_inputs_must_match(self):
        self.written()
        self.edit(f"full.aaa.cities={sha(b'c')}", "full.aaa.cities=" + "2" * 64)
        self.edit("inputs=aaa bbb", "inputs=bbb aaa")
        self.edit("input.bbb.release=bbb-data-v1", "input.bbb.release=bbb-data-v2")
        rc, out = self.run_main()
        self.assertEqual(1, rc)
        self.assertIn("full.aaa: sha256_tsv не как в aaa/expected/ у cities", out)
        self.assertIn("inputs=bbb aaa — нужны все наборы репозитория в порядке графа входов: aaa bbb", out)
        self.assertIn("input.bbb.release=bbb-data-v2, а версия набора — bbb-data-v1", out)

    def test_unknown_and_missing_keys_text(self):
        self.written()
        self.edit("slice.boost=4\n", "slice.bost=4\n")
        rc, out = self.run_main()
        self.assertEqual(1, rc)
        self.assertIn("ключ slice.bost — неизвестен", out)
        self.assertIn("нет ключа slice.boost", out)
        rc, out = self.run_main("--write")
        self.assertEqual(1, rc)
        self.assertIn("неизвестные ключи slice.bost — поправь руками", out)
        self.edit("slice.bost=4\n", "slice.boost=4\n")
        self.written()
        self.edit("# Входы", "#  Входы")
        rc, out = self.run_main()
        self.assertEqual(1, rc)
        self.assertIn("текст — не как пишет --write", out)

    def test_manifest_of_another_build(self):
        self.written()
        m = json.loads((self.man / "bbb" / "manifest.json").read_text(encoding="utf-8"))
        m["files"][0]["sha256_tsv"] = "3" * 64
        (self.man / "bbb" / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
        rc, out = self.run_main("--manifests", str(self.man))
        self.assertEqual(1, rc)
        self.assertIn("выпуск bbb: sha256 manifest.json", out)
        self.assertIn("выпуск bbb: таблицы manifest.json не как full.bbb паспорта (2 расхождений: orders)", out)

    def test_slice_json(self):
        self.written()
        small, medium = self.slice_doc("small"), self.slice_doc("medium")
        rc, out = self.run_main("--slice", str(small), "--slice", str(medium), "--slice-tag", "world-slice-20261224")
        self.assertEqual(0, rc, out)
        self.assertIn("world-small.slice.json (world-small, world-slice-20261224) в паспорте не закреплён", out)
        # закреплён этот снимок — sha256 файлов обязаны совпасть
        rc, out = self.run_main("--write", "--slice-release", "world-slice-20261224", "--slice-small",
                                wp.sha256_file(small), "--slice-medium", wp.sha256_file(medium))
        self.assertEqual(0, rc, out)
        self.assertEqual(0, self.run_main("--slice", str(small), "--slice", str(medium))[0])
        p = self.slice_doc("small", seed=1, share=0.01, weight=1)
        doc = json.loads(p.read_text(encoding="utf-8"))
        doc["inputs"]["aaa"]["tables"]["cities"]["sha256_tsv"] = "4" * 64
        doc["inputs"]["bbb"]["manifest_sha256"] = "5" * 64
        del doc["inputs"]["aaa"]["tables"]["countries"]
        p.write_text(json.dumps(doc), encoding="utf-8")
        rc, out = self.run_main("--slice", str(p))
        self.assertEqual(1, rc)
        self.assertIn("world-small.slice.json (world-small): sha256", out)
        self.assertIn("world-small.slice.json: seed 1, в паспорте 20261207", out)
        self.assertIn("world-small.slice.json: усиление 1, в паспорте 4", out)
        self.assertIn("world-small.slice.json: доля small 0.01, в паспорте 0.005", out)
        self.assertIn("вход aaa — sha256_tsv таблиц full не как в паспорте: cities, countries (2)", out)
        self.assertIn("вход bbb — bbb-data-v1, manifest.json " + "5" * 64, out)

    def test_slice_settings(self):
        self.written()
        self.edit("slice.release=\n", "slice.release=world-slice-20261332\n")
        self.edit("slice.small.sha256=\n", "slice.small.sha256=" + "6" * 64 + "\n")
        self.edit("slice.share.medium=0.02", "slice.share.medium=0.001")
        rc, out = self.run_main()
        self.assertEqual(1, rc)
        self.assertIn("slice.release, slice.small.sha256 и slice.medium.sha256 — все пусто или все заполнены", out)
        self.assertIn("даты 20261332 нет в календаре", out)
        self.assertIn("нужно 0 < small < medium < 1", out)

    def test_expected_for_release(self):
        """Тег базы (--strict): ожидания обоих профилей на месте и от этих таблиц и связей — иначе стоп сразу, а не после
        загрузки medium; без --strict — замечание."""
        (self.root / "world" / "links.csv").write_text("id,kind\na>b,fk\n", encoding="utf-8")
        self.written()
        self.assertEqual(0, self.run_main("--write", "--slice-release", "world-slice-20261224", "--slice-small", "1" * 64,
                                          "--slice-medium", "2" * 64)[0])

        def put(prof, tables=("aaa.cities", "aaa.countries", "bbb.orders"), links=("a>b",)):
            d = self.root / "world" / "expected" / prof
            d.mkdir(parents=True, exist_ok=True)
            for n, lines in (("tables.txt", [t.replace(".", "\t") + "\t1\tx" for t in tables]),
                             ("rows.txt", [f"{t}\t1\t5" for t in (*tables, "meta.links")]),
                             ("links.txt", [f"{k}\tvalidated" for k in links]), ("pg-check.txt", ["справка: x — 1"])):
                (d / n).write_text("\n".join(lines) + "\n", encoding="utf-8")
        put("small")
        rc, out = self.run_main("--strict")
        self.assertEqual(1, rc, out)
        self.assertIn("⛔ world/world.properties: ожиданий world/expected/medium/ нет: tables.txt, links.txt", out)
        self.assertNotIn("expected/small", out)
        self.assertEqual(0, self.run_main()[0])
        put("medium")
        self.assertEqual(0, self.run_main("--strict")[0], self.run_main("--strict")[1])
        put("medium", tables=("aaa.cities", "bbb.orders"), links=("a>c",))
        rc, out = self.run_main("--strict")
        self.assertEqual(1, rc, out)
        self.assertIn("expected/medium/tables.txt — не от этих выпусков и описи: расходится 1 (aaa.countries)", out)
        self.assertIn("expected/medium/links.txt — не от этих выпусков и описи: расходится 2 (a>b, a>c)", out)

    def test_this_repository(self):
        out = io.StringIO()
        rc = wp.main([], out=out)
        self.assertEqual(0, rc, out.getvalue())


if __name__ == "__main__":
    unittest.main()
