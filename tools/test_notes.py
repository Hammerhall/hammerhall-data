"""Тесты tools/ci/notes.py (раздел «Готовая база Postgres», дамп частями, версия pg_dump из заголовка):
python3 -X utf8 -I -m unittest discover -s tools -p 'test_*.py'"""
import contextlib
import hashlib
import importlib.util
import io
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

_spec = importlib.util.spec_from_file_location("notes", Path(__file__).resolve().parent / "ci" / "notes.py")
notes = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(notes)

# начало настоящего дампа: pg_dump 16.15 -Fc, база sto (архив 1.15.0, gzip) — до версии pg_dump включительно
REAL_HEAD = bytes.fromhex(
    "5047444d50010f0004080101002b000000000100000000150000000005000000000b000000007e0000000000000000000300000073746f"
    "002500000031362e313520285562756e74752031362e31352d307562756e7475302e32342e30342e3129002500000031362e3135202855"
    "62756e74752031362e31352d307562756e7475302e32342e30342e3129")


def header(dump, server, version=(1, 15, 0), fmt=1):
    """Заголовок архива pg_dump в формате custom (ReadHead в pg_backup_archiver.c), int — 4 байта."""

    def i(v):
        return bytes([1 if v < 0 else 0]) + abs(v).to_bytes(4, "little")

    def s(t):
        b = t.encode("utf-8")
        return i(len(b)) + b

    out = b"PGDMP" + bytes(version) + bytes([4, 8, fmt])
    out += bytes([1]) if version >= (1, 15, 0) else i(-1)
    out += b"".join(i(v) for v in (5, 4, 3, 2, 11, 126, 0)) + s("abc") + s(server) + s(dump)
    return out


PASSPORT = """code=xyz
title=Набор
summary=всё на свете
version=xyz-data-v1
license=MIT
profiles=small medium full
"""


class NotesTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        (root / "repo" / "xyz").mkdir(parents=True)
        (root / "repo" / "xyz" / "dataset.properties").write_text(PASSPORT, encoding="utf-8")
        self.work = root / "work"
        self.full = self.work / "full"
        self.full.mkdir(parents=True)
        (self.full / "t.tsv.gz").write_bytes(b"x")
        (self.full / "manifest.json").write_text(json.dumps({
            "version": "xyz-data-v1", "seed": 1, "generator": "xyz-gen 0.1",
            "period": {"from": "2025-01-01", "to": "2025-12-31"},
            "files": [{"name": "t.tsv.gz", "table": "t", "rows": 2, "bytes": 1}]}), encoding="utf-8")
        for p in ("small", "medium"):
            (self.work / f"xyz-data-v1-{p}.tar").write_bytes(b"tar")
        patcher = mock.patch.object(notes, "ROOT", root / "repo")
        patcher.start()
        self.addCleanup(patcher.stop)

    def tearDown(self):
        self.tmp.cleanup()

    def run_notes(self, env=None):
        out = io.StringIO()
        with mock.patch.dict(os.environ, env or {}, clear=False), contextlib.redirect_stdout(out):
            rc = notes.main(["notes.py", "xyz", "xyz-data-v1", str(self.full)])
        self.assertEqual(0, rc)
        return out.getvalue()

    def test_versions_from_real_header(self):
        path = self.work / "real.dump"
        path.write_bytes(REAL_HEAD + b"\0" * 64)
        self.assertEqual(("16.15", "16.15"), notes.dump_versions(path))

    def test_versions_from_built_header_and_older_archive(self):
        path = self.work / "a.dump"
        path.write_bytes(header("17.2 (Debian 17.2-1)", "16.6"))
        self.assertEqual(("17.2", "16.6"), notes.dump_versions(path))
        path.write_bytes(header("15.8", "15.8", version=(1, 14, 0)))
        self.assertEqual(("15.8", "15.8"), notes.dump_versions(path))

    def test_not_a_custom_dump(self):
        path = self.work / "b.dump"
        for body in (b"", b"-- PostgreSQL database dump\n", header("16.1", "16.1", fmt=3), b"PGDMP\x01\x0f"):
            path.write_bytes(body)
            self.assertIsNone(notes.dump_versions(path), body[:20])

    def test_no_dumps_no_section(self):
        out = self.run_notes()
        self.assertNotIn("Готовая база", out)
        self.assertIn("* `small` (масштаб 1 %) — архив `xyz-data-v1-small.tar`;", out)

    def test_section_with_small_and_medium(self):
        small = header("16.15 (Ubuntu 16.15-1)", "16.15") + b"\0" * 5_500_000
        (self.work / "xyz-data-v1-small.dump").write_bytes(small)
        (self.work / "xyz-data-v1-medium.dump").write_bytes(header("16.15", "16.15"))
        out = self.run_notes({"GITHUB_REPOSITORY": "someone/fork"})
        self.assertIn("— архив `xyz-data-v1-small.tar`, готовая база Postgres — `xyz-data-v1-small.dump`;", out)
        self.assertIn("**Готовая база Postgres**", out)
        sha = hashlib.sha256(small).hexdigest()
        self.assertIn(f"* `xyz-data-v1-small.dump` — 5,5 МБ, sha256 `{sha}`, `pg_dump` 16.15;", out)
        self.assertIn("* `xyz-data-v1-medium.dump` — 0,0 МБ", out)
        self.assertTrue(out.split("* `xyz-data-v1-medium.dump`")[1].split("\n")[0].endswith("16.15."), out)
        self.assertIn("https://github.com/someone/fork/releases/download/xyz-data-v1/xyz-data-v1-small.dump", out)
        self.assertIn("docker exec -i hh-xyz pg_restore -U postgres -d xyz --no-owner --exit-on-error "
                      "< xyz-data-v1-small.dump", out)
        self.assertIn("pg_restore -d xyz --no-owner --exit-on-error -j 4 xyz-data-v1-small.dump && psql -d xyz -c ANALYZE",
                      out)
        self.assertIn("/c/Program Files/PostgreSQL/", out)
        self.assertLess(out.index("Готовая база Postgres**"), out.index("Тождество выпуска — содержимое"))
        self.assertNotIn("**Частями**", out)

    def test_dump_in_parts(self):
        body = header("16.15", "16.15") + bytes(range(256)) * 10
        (self.work / "xyz-data-v1-medium.dump.001").write_bytes(body[:100])
        (self.work / "xyz-data-v1-medium.dump.002").write_bytes(body[100:])
        out = self.run_notes()
        self.assertIn("**Частями**", out)
        self.assertIn("`xyz-data-v1-medium.dump` (2 части)", out)
        self.assertIn("у дампа — sha256 ниже", out)
        self.assertIn(f"sha256 `{hashlib.sha256(body).hexdigest()}`, `pg_dump` 16.15.", out)
        self.assertIn("готовая база Postgres — `xyz-data-v1-medium.dump`;", out)

    def test_unknown_dump_bytes_listed_without_version(self):
        (self.work / "xyz-data-v1-small.dump").write_bytes(b"garbage")
        out = self.run_notes()
        self.assertIn("* `xyz-data-v1-small.dump` — 0,0 МБ, sha256 `", out)
        self.assertNotIn("`pg_dump` 1", out)


if __name__ == "__main__":
    unittest.main()
