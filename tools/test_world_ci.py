"""Тесты шагов CI общей базы мира: tools/ci/world.sh (что собираем) и tools/ci/world_release.py (файлы и заметки
выпуска) — на крошечном поддельном репозитории: python3 -X utf8 -I -m unittest discover -s tools -p 'test_*.py'"""
import csv
import io
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import test_world_slice as tws
import world_passport

HERE = Path(__file__).resolve().parent
BASH = shutil.which("bash")
TAG = "world-db-v1"
LINKS = "id,from_dataset,from_table,from_columns,to_dataset,to_table,to_columns,kind,world,orphans,note\n" \
        "bbb.orders.city_id>aaa.cities,bbb,orders,city_id,aaa,cities,id,fk_input,fk,0,\"город, по id\"\n" \
        "bbb.orders.x>aaa.countries,bbb,orders,x,aaa,countries,code,semantic,task,0,\n"


def fake_repo(root):
    """Репозиторий с двумя наборами, паспортом базы (снимок закреплён), описью и инструментами CI общей базы."""
    tws.make_repo(root)
    (root / "tools" / "ci").mkdir(parents=True)
    for f in ("world_passport.py", "graph.py"):
        shutil.copy(HERE / f, root / "tools" / f)
    for f in ("world_release.py", "notes.py", "passport.sh", "world.sh"):
        shutil.copy(HERE / "ci" / f, root / "tools" / "ci" / f)
    w = root / "world"
    (w / "links.csv").write_text(LINKS, encoding="utf-8")
    (w / "world-links.sql").write_text("-- SQL базы\n", encoding="utf-8")
    (w / "load-world.sh").write_text('#!/usr/bin/env bash\nTOOL="load-world.sh 1.0.0"\n', encoding="utf-8")
    (w / "README.md").write_text("# Общая база\n", encoding="utf-8")
    for prof in ("small", "medium"):  # ожидания базы: у тега world-db-v* обязательны
        d = w / "expected" / prof
        d.mkdir(parents=True)
        (d / "tables.txt").write_text("aaa\tcities\t2\tx\naaa\tcountries\t1\tx\nbbb\torders\t2\tx\n", encoding="utf-8")
        (d / "rows.txt").write_text("aaa.cities\t2\t1\naaa.countries\t1\t2\nbbb.orders\t2\t3\n", encoding="utf-8")
        (d / "links.txt").write_text("bbb.orders.city_id>aaa.cities\tvalidated\nbbb.orders.x>aaa.countries\ttask\n",
                                     encoding="utf-8")
        (d / "pg-check.txt").write_text("справка: x — 1\n", encoding="utf-8")
    out = io.StringIO()
    rc = world_passport.main(["--write", "--manifests", str(root / "inputs"), "--slice-release", "world-slice-20261224",
                              "--slice-small", "1" * 64, "--slice-medium", "2" * 64], root=root, out=out)
    assert rc == 0, out.getvalue()


@unittest.skipUnless(BASH and os.name != "nt", "нужен bash (Linux, macOS)")
class WorldShTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        fake_repo(self.root)

    def tearDown(self):
        self.tmp.cleanup()

    def plan(self, **env):
        e = {k: v for k, v in os.environ.items() if not k.startswith(("GITHUB_", "INPUT_", "EVENT", "TAG"))}
        e.update(PYTHON=sys.executable, **env)
        r = subprocess.run([BASH, str(self.root / "tools" / "ci" / "world.sh")], env=e, capture_output=True, text=True,
                           timeout=60)
        out = dict(line.split("=", 1) for line in r.stdout.splitlines() if "=" in line and " " not in line.split("=")[0])
        return r.returncode, out, r.stdout + r.stderr

    def test_modes(self):
        rc, o, log = self.plan(EVENT="push", TAG="world-db-v1")
        self.assertEqual(0, rc, log)
        self.assertEqual(("db", "world-slice-20261224", "1", "small", "world-db-release"),
                         (o["mode"], o["slice"], o["medium"], o["profiles"], o["environment"]))
        rc, o, log = self.plan(EVENT="push", TAG="world-slice-20261231")
        self.assertEqual((0, "slice", "world-slice-20261231", "", "small medium"),
                         (rc, o.get("mode"), o.get("slice"), o.get("medium"), o.get("profiles")), log)
        rc, o, log = self.plan(EVENT="workflow_dispatch", INPUT_SLICE="", INPUT_MEDIUM="true")
        self.assertEqual((0, "manual", "world-slice-20261224", "1"), (rc, o.get("mode"), o.get("slice"), o.get("medium")), log)
        rc, o, log = self.plan(EVENT="workflow_dispatch", INPUT_SLICE=" world-slice-20261225 ", INPUT_MEDIUM="false")
        self.assertEqual((0, "world-slice-20261225", ""), (rc, o.get("slice"), o.get("medium")), log)

    def test_refusals(self):
        for env, text in ((dict(EVENT="push", TAG="world-db-v2"), "тег world-db-v2, а версия базы"),
                          (dict(EVENT="push", TAG="world-slice-2026122"), "не тег снимка"),
                          (dict(EVENT="push", TAG="world-slice-20260230"), "даты 20260230 нет в календаре"),
                          (dict(EVENT="workflow_dispatch", INPUT_SLICE="air-source-20261128"), "не тег снимка")):
            rc, _, log = self.plan(**env)
            self.assertEqual(1, rc, log)
            self.assertIn(text, log)
        # строго (тег базы): нет ожиданий medium — стоп в задаче «Входы», а не после часа загрузки
        shutil.move(self.root / "world" / "expected" / "medium", self.root / "away")
        rc, _, log = self.plan(EVENT="push", TAG="world-db-v1")
        self.assertEqual(1, rc, log)
        self.assertIn("ожиданий world/expected/medium/ нет", log)
        self.assertEqual(0, self.plan(EVENT="push", TAG="world-slice-20261231")[0])
        shutil.move(self.root / "away", self.root / "world" / "expected" / "medium")
        # строго: опись и снимок закреплены; снимка нет — стоп
        p = self.root / "world" / "world.properties"
        world_passport.main(["--write", "--slice-release", ""], root=self.root, out=io.StringIO())
        rc, _, log = self.plan(EVENT="push", TAG="world-db-v1")
        self.assertEqual(1, rc, log)
        self.assertIn("в паспорте нет снимка среза", log)
        self.assertTrue(p.is_file())


@unittest.skipUnless(BASH and os.name != "nt", "нужен bash (Linux, macOS)")
class WorkdirTest(unittest.TestCase):
    """tools/ci/workdir.sh: самый свободный диск, уборка образа раннера, стоп — df и sudo поддельные."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        t = self.t = Path(self.tmp.name)
        for d in ("bin", "mnt", "ws", "spare/a", "spare/b", "spare/c"):
            (t / d).mkdir(parents=True)
        # свободно на «/» (рабочая папка) — root ГиБ и по 10 за каждую убранную папку; на «/mnt» — mnt (пусто — тот же диск)
        (t / "bin" / "df").write_text(
            '#!/bin/bash\n[ "$1" = -Pk ] || exit 0\nn=$(ls "$T/spare" | wc -l); g=$(( ROOT_GB + (3 - n) * 10 ))\n'
            'case "$2" in */mnt) [ -z "$MNT_GB" ] || g=$MNT_GB ;; esac\n'
            'echo "Filesystem 1024-blocks Used Available Capacity Mounted"; echo "/dev/x 1 1 $((g * 1048576)) 1% /"\n')
        (t / "bin" / "sudo").write_text('#!/bin/sh\nexec "$@"\n')
        for f in ("df", "sudo"):
            (t / "bin" / f).chmod(0o755)

    def tearDown(self):
        self.tmp.cleanup()

    def run_it(self, root_gb, mnt_gb, *args, **env):
        t = self.t
        spare = " ".join(str(t / "spare" / x) for x in "abc")
        e = {**os.environ, "PATH": f"{t / 'bin'}{os.pathsep}{os.environ['PATH']}", "T": str(t), "ROOT_GB": str(root_gb),
             "MNT_GB": str(mnt_gb), "WORKDIR_MNT": str(t / "mnt"), "WORKDIR_SPARE": spare, "GITHUB_ACTIONS": "", "ImageOS": "",
             "GITHUB_STEP_SUMMARY": "", **env}
        r = subprocess.run([BASH, str(HERE / "ci" / "workdir.sh"), *args], cwd=t / "ws", env=e, capture_output=True,
                           text=True, timeout=60)
        return r.returncode, r.stdout + r.stderr

    def test_big_second_disk(self):
        rc, log = self.run_it(20, 65, "18", "52", GITHUB_ACTIONS="true", ImageOS="ubuntu24")
        self.assertEqual(0, rc, log)
        self.assertEqual((self.t / "mnt" / "work").resolve(), (self.t / "ws" / "work").resolve())
        self.assertEqual(3, len(list((self.t / "spare").iterdir())), "места хватает — ничего не убираем")

    def test_no_second_disk(self):
        # /mnt — папка на том же диске: место — уборкой образа, рабочая папка — на месте; убирается не больше нужного
        rc, log = self.run_it(20, "", "18", "38", GITHUB_ACTIONS="true", ImageOS="ubuntu24")
        self.assertEqual(0, rc, log)
        self.assertFalse((self.t / "ws" / "work").is_symlink())
        self.assertTrue((self.t / "ws" / "work").is_dir())
        self.assertEqual(["c"], [x.name for x in (self.t / "spare").iterdir()])

    def test_not_enough_and_own_machine(self):
        rc, log = self.run_it(5, "", "50", GITHUB_ACTIONS="true", ImageOS="ubuntu24")
        self.assertEqual(1, rc, log)
        self.assertIn("мало места: свободно 35 ГиБ", log)
        self.tearDown()
        self.setUp()  # не раннер GitHub — чужих папок не убираем
        rc, log = self.run_it(5, "", "50")
        self.assertEqual(1, rc, log)
        self.assertEqual(3, len(list((self.t / "spare").iterdir())))


class WorldReleaseTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        t = Path(self.tmp.name)
        self.root = t / "repo"
        fake_repo(self.root)
        self.rel = t / "release"
        self.rel.mkdir()
        (self.rel / f"{TAG}-small.dump").write_bytes(b"PGDMP-small")
        (self.rel / f"{TAG}-medium.dump").write_bytes(b"PGDMP-medium" * 100)
        self.slice = t / "slice"
        self.slice.mkdir()
        self.outs = {}
        for prof, n in (("small", 2), ("medium", 3)):
            o = t / f"out-{prof}"
            o.mkdir()
            (o / "tables.txt").write_text(f"aaa\tcities\t{n}\t{'a' * 64}\naaa\tcountries\t1\t{'b' * 64}\nbbb\torders\t{n}\t{'c' * 64}\n",
                                          encoding="utf-8")
            (o / "links.txt").write_text("bbb.orders.city_id>aaa.cities\tvalidated\t2\t2\t0\t\n"
                                         "bbb.orders.x>aaa.countries\ttask\t\t\t\t\n", encoding="utf-8")
            (o / "link-report.csv").write_text("link_id,status,rows_from,found,orphans,expected,constraint_name,detail\n"
                                               f"bbb.orders.city_id>aaa.cities,validated,{n},{n},0,,x_bbb,\n"
                                               "bbb.orders.x>aaa.countries,task,,,,,,\n", encoding="utf-8")
            (o / "rows.txt").write_text(f"aaa.cities\t{n}\t1\naaa.countries\t1\t2\nbbb.orders\t{n}\t3\nmeta.links\t2\t4\n",
                                        encoding="utf-8")
            self.outs[prof] = o

    def tearDown(self):
        self.tmp.cleanup()

    def run_tool(self, *args):
        r = subprocess.run([sys.executable, "-X", "utf8", "-I", str(self.root / "tools" / "ci" / "world_release.py"), *args],
                           capture_output=True, text=True, timeout=60)
        return r.returncode, r.stdout + r.stderr

    def test_assemble_and_notes(self):
        rc, log = self.run_tool("assemble", TAG, str(self.rel), "--manifests", str(self.root / "inputs"), "--slice",
                                str(self.slice), "--out-small", str(self.outs["small"]), "--out-medium",
                                str(self.outs["medium"]))
        self.assertEqual(0, rc, log)
        names = sorted(p.name for p in self.rel.iterdir())
        self.assertEqual(sorted([f"{TAG}-small.dump", f"{TAG}-medium.dump", f"{TAG}-links.sql", f"{TAG}-links.csv",
                                 "load-world.sh", "world.properties", "README.md", "manifest.json", "SHA256SUMS"]), names)
        m = json.loads((self.rel / "manifest.json").read_text(encoding="utf-8"))
        self.assertEqual("load-world.sh 1.0.0", m["loader"])
        self.assertEqual(["aaa-data-v1", "bbb-data-v1"], [i["release"] for i in m["inputs"]])
        self.assertEqual({"tables": 3, "rows": 7}, m["profiles"]["medium"]["datasets"])
        self.assertEqual({"aaa": {"tables": 2, "rows": 3}, "bbb": {"tables": 1, "rows": 2}, "meta": {"tables": 1, "rows": 2}},
                         m["profiles"]["small"]["schemas"])
        self.assertEqual({"task": 1, "validated": 1}, m["profiles"]["small"]["links"])
        self.assertEqual("2" * 64, m["profiles"]["medium"]["slice_json_sha256"])
        rows = list(csv.reader(io.StringIO((self.rel / f"{TAG}-links.csv").read_text(encoding="utf-8"))))
        self.assertEqual(["small_status", "small_rows_from", "small_found", "small_orphans", "medium_status"], rows[0][11:16])
        self.assertEqual("город, по id", rows[1][10])
        self.assertEqual(["validated", "3", "3", "0"], rows[1][15:19])
        sums = (self.rel / "SHA256SUMS").read_text(encoding="utf-8")
        self.assertEqual(8, len(sums.splitlines()))
        # большой дамп — частями: заметки называют части и говорят, как склеить
        big = self.rel / f"{TAG}-medium.dump"
        b = big.read_bytes()
        (self.rel / (big.name + ".001")).write_bytes(b[:600])
        (self.rel / (big.name + ".002")).write_bytes(b[600:])
        big.unlink()
        rc, notes = self.run_tool("notes", TAG, str(self.rel))
        self.assertEqual(0, rc, notes)
        self.assertIn(f"`{TAG}-medium.dump` (2 части)", notes)
        self.assertIn(f"cat {TAG}-medium.dump.??? > {TAG}-medium.dump", notes)
        self.assertIn("снимок среза `world-slice-20261224`", notes)
        self.assertIn(f"docker exec -i hh-world pg_restore -U postgres -d world --no-owner --exit-on-error < {TAG}-small.dump", notes)

    def test_assemble_refuses_other_manifest(self):
        m = self.root / "inputs" / "bbb" / "manifest.json"
        m.write_text(m.read_text(encoding="utf-8") + " ", encoding="utf-8")
        rc, log = self.run_tool("assemble", TAG, str(self.rel), "--manifests", str(self.root / "inputs"), "--slice",
                                str(self.slice), "--out-small", str(self.outs["small"]), "--out-medium",
                                str(self.outs["medium"]))
        self.assertEqual(1, rc, log)
        self.assertIn("bbb: manifest.json — не тот, что в паспорте", log)

    def test_notes_slice(self):
        tws.make_snapshot(self.root, self.slice)
        rc, notes = self.run_tool("notes-slice", "world-slice-20261224", str(self.slice))
        self.assertEqual(0, rc, notes)
        self.assertIn("* `world-small` — 0,5 %: таблиц 3, строк 4", notes)
        self.assertIn("seed `20261207`", notes)


if __name__ == "__main__":
    unittest.main()
