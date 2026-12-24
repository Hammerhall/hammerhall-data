"""Тесты tools/ci/inputs.sh — входы из выпусков через gh (подделка gh в PATH): список файлов выпуска читается целиком
и один раз на выпуск, имя ищется не в трубе (запись gh в закрытую трубу не роняет шаг), за частями .001… шаг идёт,
только если они в выпуске, gh release view и download не ответили — повторы через 5, 10, 20 с, потом стоп; вход с
верной суммой не качается снова; Python — тот, что запускается (py -3, python3, python), а не заглушка магазина Windows:
python3 -X utf8 -I -m unittest discover -s tools -p 'test_*.py'"""
import gzip
import hashlib
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

CI = Path(__file__).resolve().parent / "ci"
BASH = shutil.which("bash")

# Подделка gh. release view — имена файлов выпуска по одному в строке, с паузой после каждой (настоящий gh тоже пишет
# не одним куском), сначала настоящие файлы, за ними FAKE_GH_PAD лишних; запись в закрытую трубу — ошибка, как у gh.
# release download — файлы выпуска по шаблону --pattern (glob), нет таких — «no assets match the file pattern».
# Первые FAKE_GH_VIEW_FAIL вызовов release view — отказ. Журнал вызовов — FAKE_GH_LOG.
FAKE_GH = r'''
import fnmatch, os, shutil, sys, time
from pathlib import Path
rels, a = Path(os.environ["FAKE_GH_RELS"]), sys.argv[1:]
with open(os.environ["FAKE_GH_LOG"], "a", encoding="utf-8") as f:
    f.write(" ".join(a) + "\n")
def opt(k):
    return a[a.index(k) + 1]
if a[:2] == ["auth", "status"]:
    sys.exit(0)
if a[:2] == ["release", "view"]:
    n = Path(os.environ["FAKE_GH_LOG"] + ".views")
    k = int(n.read_text()) + 1 if n.exists() else 1
    n.write_text(str(k))
    if k <= int(os.environ.get("FAKE_GH_VIEW_FAIL", "0")):
        print("HTTP 502: Bad Gateway", file=sys.stderr)
        sys.exit(1)
    names = sorted(p.name for p in (rels / a[2]).iterdir())
    names += ["zz-pad-%03d.tsv.gz" % i for i in range(int(os.environ.get("FAKE_GH_PAD", "80")))]
    try:
        for x in names:
            sys.stdout.write(x + "\n")
            sys.stdout.flush()
            time.sleep(float(os.environ.get("FAKE_GH_DELAY", "0.01")))
    except BrokenPipeError:
        sys.stderr.write("write /dev/stdout: broken pipe\n")
        os._exit(1)
    sys.exit(0)
if a[:2] == ["release", "download"]:
    n = Path(os.environ["FAKE_GH_LOG"] + ".downloads")
    k = int(n.read_text()) + 1 if n.exists() else 1
    n.write_text(str(k))
    if k <= int(os.environ.get("FAKE_GH_DL_FAIL", "0")):
        (Path(opt("--dir")) / opt("--pattern")).write_bytes(b"part")
        print("read: connection reset by peer", file=sys.stderr)
        sys.exit(1)
    got = [p for p in sorted((rels / a[2]).iterdir()) if fnmatch.fnmatchcase(p.name, opt("--pattern"))]
    if not got:
        print("no assets match the file pattern", file=sys.stderr)
        sys.exit(1)
    for p in got:
        if (Path(opt("--dir")) / p.name).exists() and "--clobber" not in a:
            print(p.name + " already exists (use `--clobber` to overwrite file)", file=sys.stderr)
            sys.exit(1)
        shutil.copy(p, Path(opt("--dir")) / p.name)
    sys.exit(0)
print("подделка gh: не знаю " + " ".join(a), file=sys.stderr)
sys.exit(2)
'''


def sha(b):
    return hashlib.sha256(b).hexdigest()


@unittest.skipUnless(BASH and os.name != "nt", "нужен bash (Linux, macOS)")
class InputsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.repo, self.rels, self.bin = root / "repo", root / "rels", root / "bin"
        (self.repo / "tools" / "ci").mkdir(parents=True)
        for f in ("inputs.sh", "passport.sh"):
            shutil.copy(CI / f, self.repo / "tools" / "ci" / f)
        self.bin.mkdir()
        gh = self.bin / "gh"
        gh.write_text("#!" + sys.executable + "\n" + FAKE_GH, encoding="utf-8")
        gh.chmod(0o755)
        # паузы повторов — без ожидания, в журнал
        (self.bin / "sleep").write_text('#!/bin/sh\necho "$1" >> "$FAKE_SLEEP_LOG"\n', encoding="utf-8")
        (self.bin / "sleep").chmod(0o755)
        self.log, self.sleeps = root / "gh.log", root / "sleep.log"
        self.env = {k: v for k, v in os.environ.items() if not k.startswith(("GITHUB_", "GH_", "FAKE_"))}
        self.env.update(PATH=str(self.bin) + os.pathsep + os.environ.get("PATH", ""), PYTHON=sys.executable,
                        FAKE_GH_RELS=str(self.rels), FAKE_GH_LOG=str(self.log), FAKE_SLEEP_LOG=str(self.sleeps),
                        GITHUB_ENV=str(root / "github.env"))
        self.work = root / "work"
        # выпуск aaa: два входа целиком; выпуск bbb: вход частями .001, .002
        self.a = b"id\tname\n1\talpha\n" * 50
        self.b = gzip.compress(b"id\tv\n1\tbeta\n", mtime=0)
        self.big = b"x" * 3000
        self.put("aaa-data-v1", "a.tsv", self.a)
        self.put("aaa-data-v1", "b.tsv.gz", self.b)
        self.put("bbb-data-v1", "big.bin.001", self.big[:1000])
        self.put("bbb-data-v1", "big.bin.002", self.big[1000:])
        self.passport({"alpha": ("aaa-data-v1", "a.tsv", "sha256", sha(self.a)),
                       "beta": ("aaa-data-v1", "b.tsv.gz", "sha256_tsv", sha(gzip.decompress(self.b))),
                       "gamma": ("bbb-data-v1", "big.bin", "sha256", sha(self.big))})

    def tearDown(self):
        self.tmp.cleanup()

    def put(self, rel, name, data):
        (self.rels / rel).mkdir(parents=True, exist_ok=True)
        (self.rels / rel / name).write_bytes(data)

    def passport(self, inputs):
        lines = ["code=xyz", "inputs=" + " ".join(inputs)]
        for n, (rel, f, kind, s) in inputs.items():
            lines += [f"input.{n}.release={rel}", f"input.{n}.file={f}", f"input.{n}.{kind}={s}"]
        (self.repo / "xyz").mkdir(exist_ok=True)
        (self.repo / "xyz" / "dataset.properties").write_text("\n".join(lines) + "\n", encoding="utf-8")

    def run_inputs(self, **env):
        r = subprocess.run([BASH, "-o", "pipefail", str(self.repo / "tools" / "ci" / "inputs.sh"), "xyz", str(self.work)],
                           env={**self.env, **env}, capture_output=True, text=True, timeout=120)
        calls = self.log.read_text(encoding="utf-8").splitlines() if self.log.exists() else []
        sleeps = self.sleeps.read_text().split() if self.sleeps.exists() else []
        return r, calls, sleeps

    def test_many_assets_match_early(self):
        # выпуски по 80+ файлов, нужный — в начале списка: gh ещё пишет, когда имя уже найдено
        r, calls, _ = self.run_inputs()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        for n in ("alpha", "beta", "gamma"):
            self.assertIn(f"вход {n}: ", r.stdout)
        self.assertEqual((self.work / "a.tsv").read_bytes(), self.a)
        self.assertEqual((self.work / "big.bin").read_bytes(), self.big)
        self.assertIn("склеен из частей 2", r.stdout)
        self.assertFalse(list(self.work.glob("big.bin.0*")))
        views = [c for c in calls if c.startswith("release view")]
        self.assertEqual(sorted(c.split()[2] for c in views), ["aaa-data-v1", "bbb-data-v1"])  # один запрос на выпуск
        self.assertNotIn("a.tsv.[0-9][0-9][0-9]", "\n".join(calls))
        self.assertIn("XYZ_GAMMA=", (Path(self.env["GITHUB_ENV"])).read_text(encoding="utf-8"))

    def test_no_file_no_parts(self):
        # ни файла, ни частей в выпуске — стоп с понятной причиной, за частями шаг не ходит
        self.passport({"delta": ("aaa-data-v1", "d.tsv", "sha256", "0" * 64)})
        r, calls, _ = self.run_inputs()
        self.assertEqual(r.returncode, 1)
        self.assertIn("выпуск aaa-data-v1: нет ни d.tsv, ни его частей d.tsv.001", r.stdout)
        self.assertEqual([c for c in calls if c.startswith("release download")], [])

    def test_world_passport(self):
        # общая база мира: паспорт — world/world.properties (не dataset.properties); входы — файлы выпусков, сумма файла;
        # одно имя файла у двух входов — в папки по имени входа
        lines = ["code=world", "inputs=aaa bbb"]
        for n, rel in (("aaa", "aaa-data-v1"), ("bbb", "bbb-data-v1")):
            self.put(rel, "manifest.json", n.encode() * 3)
            lines += [f"input.{n}.file=manifest.json", f"input.{n}.release={rel}", f"input.{n}.sha256={sha(n.encode() * 3)}"]
        (self.repo / "world").mkdir()
        (self.repo / "world" / "world.properties").write_text("\n".join(lines) + "\n", encoding="utf-8")
        r = subprocess.run([BASH, "-o", "pipefail", str(self.repo / "tools" / "ci" / "inputs.sh"), "world", str(self.work)],
                           env=self.env, capture_output=True, text=True, timeout=120)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual((self.work / "bbb" / "manifest.json").read_bytes(), b"bbbbbbbbb")
        self.assertIn("WORLD_AAA=", (Path(self.env["GITHUB_ENV"])).read_text(encoding="utf-8"))

    def test_view_retried(self):
        # gh release view дважды не ответил — повторы через 5 и 10 с, потом всё скачано
        r, calls, sleeps = self.run_inputs(FAKE_GH_VIEW_FAIL="2")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(sleeps, ["5", "10"])
        self.assertEqual(r.stdout.count("повтор через"), 2)
        self.assertEqual(len([c for c in calls if c.startswith("release view")]), 4)

    def test_view_fails(self):
        # gh release view не отвечает — стоп после повторов через 5, 10, 20 с, ничего не скачано
        r, calls, sleeps = self.run_inputs(FAKE_GH_VIEW_FAIL="99")
        self.assertEqual(r.returncode, 1)
        self.assertEqual(sleeps, ["5", "10", "20"])
        self.assertIn("выпуск aaa-data-v1: список файлов не прочитан — gh release view не ответил 4 раза", r.stdout)
        self.assertEqual([c for c in calls if c.startswith("release download")], [])

    def test_download_retried(self):
        # скачивание дважды оборвалось (остался обрывок) — повторы через 5 и 10 с, файл — целиком
        r, calls, sleeps = self.run_inputs(FAKE_GH_DL_FAIL="2")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(sleeps, ["5", "10"])
        self.assertEqual((self.work / "a.tsv").read_bytes(), self.a)
        r, _, _ = self.run_inputs(FAKE_GH_DL_FAIL="99")
        self.assertEqual(r.returncode, 0, "входы на месте — без сети: " + r.stdout)

    def test_repeat_continues(self):
        # повтор: входы с верной суммой не качаются, испорченный и обрезанный — заново
        self.assertEqual(self.run_inputs()[0].returncode, 0)
        self.log.unlink()
        (self.work / "a.tsv").write_bytes(b"broken")
        (self.work / "b.tsv.gz").write_bytes(self.b[:12])
        r, calls, _ = self.run_inputs()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        got = [c.split("--pattern ")[1].split()[0] for c in calls if c.startswith("release download")]
        self.assertEqual(got, ["a.tsv", "b.tsv.gz"])
        self.assertEqual((self.work / "b.tsv.gz").read_bytes(), self.b)

    def test_python_stub(self):
        # python и python3 — заглушки магазина Windows (есть в PATH, не работают), py -3 — настоящий, пишет CRLF
        for n in ("python", "python3"):
            (self.bin / n).write_text('#!/bin/sh\necho "Python was not found; run without arguments to install" >&2\nexit 49\n',
                                      encoding="utf-8")
            (self.bin / n).chmod(0o755)
        (self.bin / "py").write_text('#!/bin/sh\n[ "$1" = -3 ] || exit 3\nshift\n"' + sys.executable
                                     + '" "$@" | sed "s/\\$/\\r/"\n', encoding="utf-8")
        (self.bin / "py").chmod(0o755)
        self.env.pop("PYTHON")
        r, _, _ = self.run_inputs()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        (self.bin / "py").unlink()
        shutil.rmtree(self.work)
        r, _, _ = self.run_inputs()
        self.assertEqual(r.returncode, 1)
        self.assertIn("нет Python 3", r.stdout)


if __name__ == "__main__":
    unittest.main()
