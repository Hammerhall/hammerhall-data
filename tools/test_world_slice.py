"""Тесты tools/ci/world_slice.py (снимок среза мира: скачать и проверить) на крошечном поддельном снимке двух наборов:
python3 -X utf8 -I -m unittest discover -s tools -p 'test_*.py'"""
import gzip
import hashlib
import io
import json
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent / "ci"))
import world_passport  # noqa: E402
import world_slice  # noqa: E402

TAG = "world-slice-20261224"
FULL = {"aaa": {"cities": ["id\tname", "1\tA", "2\tB", "3\tC"], "countries": ["code", "RU"]},
        "bbb": {"orders": ["id\tcity_id", "10\t1", "11\t2", "12\t3", "13\t1"]}}
# строки среза по профилям: small ⊂ medium
CUT = {"small": {"aaa": {"cities": [0, 1], "countries": [0]}, "bbb": {"orders": [0]}},
       "medium": {"aaa": {"cities": [0, 1, 2], "countries": [0]}, "bbb": {"orders": [0, 1, 3]}}}
SEEDS = {"small": [7], "medium": [7, 8]}


def gz(lines):
    return gzip.compress(("\n".join(lines) + "\n").encode(), mtime=0)


def sha(b):
    return hashlib.sha256(b).hexdigest()


def tar_dir(src_root, rel, dest):
    with tarfile.open(dest, "w", format=tarfile.PAX_FORMAT) as t:
        t.add(src_root / rel, arcname=rel)


def make_repo(root):
    """Репозиторий: два набора (паспорт, схема, ожидания full) и паспорт базы; манифесты full — root/inputs/<код>/."""
    for code, ins in (("aaa", ""), ("bbb", "inputs=cities\ninput.cities.file=cities.tsv.gz\n"
                                          "input.cities.release=aaa-data-v1\ninput.cities.sha256_tsv=" + "1" * 64 + "\n")):
        d = root / code
        (d / "expected").mkdir(parents=True)
        (d / "schema").mkdir()
        (d / "dataset.properties").write_text(f"code={code}\ntitle={code}\nversion={code}-data-v1\n{ins}", encoding="utf-8")
        for f in world_slice.DDL:
            (d / "schema" / f).write_text(f"-- {code} {f}\n", encoding="utf-8")
        files = [{"name": f"{t}.tsv.gz", "table": t, "rows": len(v) - 1, "sha256_tsv": sha(("\n".join(v) + "\n").encode())}
                 for t, v in FULL[code].items()]
        (d / "expected" / f"{code}-data-v1-full.json").write_text(json.dumps({"files": files}), encoding="utf-8")
        (root / "inputs" / code).mkdir(parents=True)
        m = {"version": f"{code}-data-v1", "profile": "full", "files": files}
        (root / "inputs" / code / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
    (root / "world").mkdir()
    (root / "world" / "world.properties").write_text(
        "\n".join(f"{k}={v}" for k, v in {
            "code": "world", "title": "Мир", "summary": "два набора", "version": "world-db-v1", "license": "MIT",
            "release.environment": "world-db-release", "tool": "world_db.py 1.0.0", "links.file": "links.csv",
            "links.sha256": "", "profiles": "small medium", "profile.small": "0,5 %", "profile.medium": "2 %",
            "slice.seed": "20261207", "slice.share.small": "0.005", "slice.share.medium": "0.02", "slice.boost": "4",
            "medium.single_copy_gb": "25", "slice.release": "", "slice.small.sha256": "",
            "slice.medium.sha256": ""}.items()) + "\n", encoding="utf-8")
    out = io.StringIO()
    assert world_passport.main(["--write", "--manifests", str(root / "inputs")], root=root, out=out) == 0, out.getvalue()


def make_snapshot(root, out, spoil=None):
    """Снимок обоих профилей в out/ — как выпуск: world-<p>.slice.json, архивы, SHA256SUMS. spoil(профиль, папка) —
    испортить папку профиля до упаковки."""
    work = out / "build"
    for prof, cut in CUT.items():
        base = work / f"world-{prof}"
        datasets = {}
        for code, tables in FULL.items():
            d = base / code
            d.mkdir(parents=True)
            files = []
            for t, lines in tables.items():
                keep = [lines[0]] + [lines[1 + i] for i in cut[code][t]]
                b = gz(keep)
                (d / f"{t}.tsv.gz").write_bytes(b)
                files.append({"name": f"{t}.tsv.gz", "table": t, "rows": len(keep) - 1, "bytes": len(b), "sha256": sha(b),
                              "sha256_tsv": sha(("\n".join(keep) + "\n").encode())})
            for f in world_slice.DDL:
                shutil.copy(root / code / "schema" / f, d / f)
            (d / "load-postgres.psql").write_text("\\copy …\n", encoding="utf-8")
            ws = {"seed": 20261207, "stream": "sup.profile", "share": {"small": 0.005, "medium": 0.02}[prof], "weight": 4,
                  "tool": "slice 0.1.0", "profile": f"world-{prof}",
                  "full_manifest_sha256": sha((root / "inputs" / code / "manifest.json").read_bytes())}
            (d / "manifest.json").write_text(json.dumps({"version": f"{code}-data-v1", "profile": f"world-{prof}",
                                                         "world_slice": ws, "files": files}), encoding="utf-8")
            datasets[code] = {"tables": {f["table"]: {"rows": f["rows"], "sha256_tsv": f["sha256_tsv"]} for f in files}}
        (base / "slice").mkdir()
        (base / "slice" / "slice_persons.tsv.gz").write_bytes(gz(["person_id\tdraw\tweight\tbrands\trole"]
                                                                 + [f"{p}\t0.001\t1\t1\tseed" for p in SEEDS[prof]]
                                                                 + ["9\t0.9\t1\t1\ttouch"]))
        (base / "slice" / "slice_records.tsv.gz").write_bytes(gz(["record_id\tdataset\tsource_table\tsource_key\tperson_id\trole"]))
        inputs = {}
        for code in FULL:
            m = json.loads((root / "inputs" / code / "manifest.json").read_text(encoding="utf-8"))
            inputs[code] = {"version": f"{code}-data-v1", "manifest_sha256": sha((root / "inputs" / code / "manifest.json").read_bytes()),
                            "tables": {f["table"]: {"rows": f["rows"], "sha256_tsv": f["sha256_tsv"]} for f in m["files"]}}
        doc = {"version": "world-slice-v1", "tool": "slice 0.1.0", "profile": f"world-{prof}",
               "share": {"small": 0.005, "medium": 0.02}[prof], "weight": 4, "seed": 20261207, "stream": "sup.profile",
               "inputs": inputs, "datasets": datasets, "checks": {"subset": {"ok": True}, "integrity": {"ok": True}}}
        (base / "slice.json").write_text(json.dumps(doc, ensure_ascii=False), encoding="utf-8")
        if spoil:
            spoil(prof, base)
        shutil.copy(base / "slice.json", out / f"world-{prof}.slice.json")
        for code in FULL:
            tar_dir(work, f"world-{prof}/{code}", out / f"{code}-data-v1-world-{prof}.tar")
        with tarfile.open(out / f"slice-world-{prof}.tar", "w", format=tarfile.PAX_FORMAT) as t:
            for n in ("slice.json", "slice/slice_persons.tsv.gz", "slice/slice_records.tsv.gz"):
                t.add(base / n, arcname=f"world-{prof}/{n}")
    shutil.rmtree(work)
    names = sorted(p.name for p in out.iterdir() if p.is_file())
    (out / "SHA256SUMS").write_text("".join(f"{sha((out / n).read_bytes())}  {n}\n" for n in names), encoding="utf-8")


class WorldSliceTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name) / "repo"
        make_repo(self.root)
        self.old_root = world_slice.ROOT
        world_slice.ROOT = self.root
        self.rel = Path(self.tmp.name) / "rel" / TAG
        self.rel.mkdir(parents=True)

    def tearDown(self):
        world_slice.ROOT = self.old_root
        self.tmp.cleanup()

    def local_fetch(self, dest):
        """Как fetch без сети: файлы выпуска → dest, архивы распакованы (unpack)."""
        shutil.copytree(self.rel, dest)
        self.assertEqual(0, world_slice.main(["unpack", str(dest), "--profile", "small", "--profile", "medium"]))
        return dest

    def run_check(self, folder, *profiles):
        out = io.StringIO()
        with redirect_stdout(out):
            rc = world_slice.check(folder, TAG, list(profiles or world_slice.PROFILES))
        return rc, out.getvalue()

    def test_good_snapshot(self):
        make_snapshot(self.root, self.rel)
        rc, out = self.run_check(self.local_fetch(Path(self.tmp.name) / "got"))
        self.assertEqual(0, rc, out)
        self.assertIn(f"СНИМОК {TAG} В ПОРЯДКЕ", out)
        self.assertIn("(5) зёрна small ⊂ зёрна medium", out)
        self.assertIn("world-medium: наборов 2, таблиц 3, строк 7", out)
        self.assertIn("в паспорте не закреплён", out)
        # снимок закреплён в паспорте — те же файлы в порядке; другой файл slice.json — нет
        s, m = (world_passport.sha256_file(self.rel / f"world-{p}.slice.json") for p in ("small", "medium"))
        world_passport.main(["--write", "--slice-release", TAG, "--slice-small", s, "--slice-medium", m],
                            root=self.root, out=io.StringIO())
        rc, out = self.run_check(Path(self.tmp.name) / "got")
        self.assertEqual(0, rc, out)
        world_passport.main(["--write", "--slice-release", TAG, "--slice-small", m, "--slice-medium", m],
                            root=self.root, out=io.StringIO())
        rc, out = self.run_check(Path(self.tmp.name) / "got", "small")
        self.assertEqual(1, rc)
        self.assertIn("world-small.slice.json (world-small): sha256", out)

    def test_spoiled_snapshot(self):
        def spoil(prof, base):
            if prof == "small":
                # строки таблицы — не те, что в манифесте; самопроверка не пройдена; вход — другой выпуск
                (base / "bbb" / "orders.tsv.gz").write_bytes(gz(["id\tcity_id", "99\t1"]))
                doc = json.loads((base / "slice.json").read_text(encoding="utf-8"))
                doc["checks"]["integrity"] = {"ok": False}
                doc["inputs"]["aaa"]["tables"]["cities"]["sha256_tsv"] = "0" * 64
                (base / "slice.json").write_text(json.dumps(doc), encoding="utf-8")
                (base / "slice" / "slice_persons.tsv.gz").write_bytes(gz(["person_id\tdraw\tweight\tbrands\trole",
                                                                          "5\t0\t1\t1\tseed"]))
                m = json.loads((base / "aaa" / "manifest.json").read_text(encoding="utf-8"))
                m["world_slice"]["share"] = 0.02
                (base / "aaa" / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
                (base / "aaa" / "schema-tables.sql").write_text("-- другая схема\n", encoding="utf-8")
        make_snapshot(self.root, self.rel, spoil)
        got = self.local_fetch(Path(self.tmp.name) / "got")
        (got / "slice-world-medium.tar").write_bytes(b"x")
        rc, out = self.run_check(got)
        self.assertEqual(1, rc)
        self.assertIn("(1) slice-world-medium.tar: sha256 не как в SHA256SUMS", out)
        self.assertIn("world-small.slice.json: вход aaa — sha256_tsv таблиц full не как в паспорте: cities (1)", out)
        self.assertIn("(2) world-small: самопроверки среза не пройдены: integrity", out)
        self.assertIn("(4) world-small/bbb/orders.tsv.gz: пересчёт — строк 1", out)
        self.assertIn("(4) world-small/aaa/schema-tables.sql: нет или не как aaa/schema/schema-tables.sql", out)
        self.assertIn("(5) зёрна small не вложены в medium: 1 людей", out)
        self.assertIn("(4) world-small/aaa: world_slice в manifest.json — манифест full", out)
        self.assertIn(f"СНИМОК {TAG} НЕ ПРОШЁЛ ПРОВЕРКУ", out)

    def test_full_always(self):
        # набор из «всегда full» (у нас — wld) — manifest.json выпуска full побайтно; прочие — только world-<профиль>
        def spoil(prof, base):
            shutil.copy(self.root / "inputs" / "bbb" / "manifest.json", base / "bbb" / "manifest.json")
        make_snapshot(self.root, self.rel, spoil)
        rc, out = self.run_check(self.local_fetch(Path(self.tmp.name) / "got"), "small")
        self.assertEqual(1, rc)
        self.assertIn("(4) world-small/bbb: manifest.json — profile full, но набор не из «всегда full»", out)
        old = world_slice.FULL_ALWAYS
        world_slice.FULL_ALWAYS = ("bbb",)
        try:
            rc, out = self.run_check(Path(self.tmp.name) / "got", "small")
        finally:
            world_slice.FULL_ALWAYS = old
        self.assertNotIn("world-small/bbb: manifest.json", out)

    def test_unpack_refuses_paths(self):
        bad = Path(self.tmp.name) / "bad.tar"
        src = Path(self.tmp.name) / "src"
        (src / "world-small" / "bbb").mkdir(parents=True)
        (src / "world-small" / "bbb" / "x.txt").write_text("x")
        with tarfile.open(bad, "w") as t:
            t.add(src / "world-small" / "bbb" / "x.txt", arcname="world-small/bbb/x.txt")
        self.assertIn("не под world-small/aaa/", world_slice.unpack(bad, Path(self.tmp.name) / "u", "small", "aaa"))
        with tarfile.open(bad, "w") as t:
            t.add(src / "world-small" / "bbb" / "x.txt", arcname="../x.txt")
        self.assertIn("путь вне папки", world_slice.unpack(bad, Path(self.tmp.name) / "u", "small", "aaa"))


FAKE_GH = r'''
import fnmatch, json, os, shutil, sys
from pathlib import Path
rels, a = Path(os.environ["FAKE_RELS"]), sys.argv[1:]
with open(os.environ["FAKE_LOG"], "a") as f:
    f.write(" ".join(a) + "\n")
if a[:2] == ["auth", "status"]:
    sys.exit(0)
d = rels / a[2]
if a[:2] == ["release", "view"]:
    print(json.dumps({"assets": [{"name": p.name} for p in sorted(d.iterdir())], "isDraft": True, "isPrerelease": False}))
    sys.exit(0)
if a[:2] == ["release", "download"]:
    pat, dest = a[a.index("--pattern") + 1], Path(a[a.index("--dir") + 1])
    got = [p for p in sorted(d.iterdir()) if fnmatch.fnmatchcase(p.name, pat)]
    if not got:
        sys.exit("no assets match the file pattern")
    for p in got:
        if (dest / p.name).exists() and "--clobber" not in a:
            sys.exit(f"{p.name} already exists (use `--clobber` to overwrite file or `--skip-existing` to skip file)")
        cut = rels / "cut"  # обрыв: один раз скачана половина файла
        if cut.exists() and cut.read_text() == p.name:
            cut.unlink()
            (dest / p.name).write_bytes(p.read_bytes()[:50])
            sys.exit("stream error: stream ID 5; INTERNAL_ERROR")
        shutil.copy(p, dest / p.name)
    sys.exit(0)
sys.exit("?")
'''


@unittest.skipUnless(shutil.which("bash") and os.name != "nt", "нужен Linux или macOS")
class FetchTest(unittest.TestCase):
    def test_fetch_draft_with_parts(self):
        with tempfile.TemporaryDirectory() as t:
            t = Path(t)
            root = t / "repo"
            make_repo(root)
            rel = t / "rels" / TAG
            rel.mkdir(parents=True)
            make_snapshot(root, rel)
            # большой файл — частями
            big = rel / "bbb-data-v1-world-medium.tar"
            b = big.read_bytes()
            (rel / (big.name + ".001")).write_bytes(b[:1000])
            (rel / (big.name + ".002")).write_bytes(b[1000:])
            big.unlink()
            (t / "rels" / "cut").write_text("aaa-data-v1-world-small.tar")  # скачивание обрывается — повтор должен пройти
            bin_ = t / "bin"
            bin_.mkdir()
            (bin_ / "gh").write_text("#!" + sys.executable + "\n" + FAKE_GH)
            (bin_ / "gh").chmod(0o755)
            # репозиторий-копия: инструмент берёт паспорт базы по своему пути
            tools = root / "tools" / "ci"
            tools.mkdir(parents=True)
            here = Path(__file__).resolve().parent
            for f in ("world_passport.py", "graph.py"):
                shutil.copy(here / f, root / "tools" / f)
            shutil.copy(here / "ci" / "world_slice.py", tools / "world_slice.py")
            env = {**os.environ, "PATH": f"{bin_}{os.pathsep}{os.environ['PATH']}", "FAKE_RELS": str(t / "rels"),
                   "FAKE_LOG": str(t / "gh.log")}
            r = subprocess.run([sys.executable, "-X", "utf8", "-I", str(tools / "world_slice.py"), "fetch", TAG,
                                str(t / "got"), "--profile", "small", "--profile", "medium"],
                               env=env, capture_output=True, text=True, timeout=120)
            self.assertEqual(0, r.returncode, r.stdout + r.stderr)
            self.assertIn("черновик", r.stdout)
            self.assertIn("не ответил — повтор", r.stdout)
            self.assertIn("bbb-data-v1-world-medium.tar: склеен из частей 2", r.stdout)
            self.assertEqual(b, (t / "got" / big.name).read_bytes())
            self.assertTrue((t / "got" / "unpacked" / "world-medium" / "bbb" / "orders.tsv.gz").is_file())
            r = subprocess.run([sys.executable, "-X", "utf8", "-I", str(tools / "world_slice.py"), "check", str(t / "got"),
                                "--tag", TAG, "--profile", "small", "--profile", "medium"],
                               env=env, capture_output=True, text=True, timeout=120)
            self.assertEqual(0, r.returncode, r.stdout + r.stderr)


if __name__ == "__main__":
    unittest.main()
