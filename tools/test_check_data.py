"""Тесты tools/check_data.py (дамп Postgres рядом с выпуском — только справка):
python3 -X utf8 -I -m unittest discover -s tools -p 'test_*.py'"""
import contextlib
import gzip
import hashlib
import io
import json
import tempfile
import unittest
from pathlib import Path

import check_data

TSV = b"id\tname\n1\ta\n2\tb\n"


class CheckDataDumpTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.rel = self.root / "xyz-data-v1-small"
        self.rel.mkdir()
        packed = gzip.compress(TSV, mtime=0)
        (self.rel / "t.tsv.gz").write_bytes(packed)
        manifest = {"version": "xyz-data-v1", "profile": "small", "files": [{
            "name": "t.tsv.gz", "table": "t", "rows": 2, "bytes": len(packed),
            "sha256": hashlib.sha256(packed).hexdigest(), "sha256_tsv": hashlib.sha256(TSV).hexdigest()}]}
        (self.rel / "manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
        self.expected = self.root / "expected.json"
        self.expected.write_text(json.dumps({
            "manifest": {"version": "xyz-data-v1", "profile": "small"},
            "files": [{"name": "t.tsv.gz", "table": "t", "rows": 2, "sha256_tsv": hashlib.sha256(TSV).hexdigest(),
                       "sha256_gz_reference": hashlib.sha256(packed).hexdigest()}],
            "reference_only": ["manifest.json"]}), encoding="utf-8")

    def tearDown(self):
        self.tmp.cleanup()

    def check(self):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            rc = check_data.main(["check_data.py", str(self.rel), "--expected", str(self.expected)])
        return rc, out.getvalue()

    def test_without_dump_nothing_said(self):
        rc, out = self.check()
        self.assertEqual(0, rc, out)
        self.assertIn("ВЫПУСК В ПОРЯДКЕ", out)
        self.assertNotIn("готовая база", out)

    def test_dump_next_to_profile_folder_is_mentioned_only(self):
        (self.root / "xyz-data-v1-small.dump").write_bytes(b"PGDMP" + b"\0" * 2_499_995)
        (self.root / "other-data-v1-small.dump").write_bytes(b"PGDMP")
        rc, out = self.check()
        self.assertEqual(0, rc, out)
        self.assertIn("справочно: готовая база Postgres — xyz-data-v1-small.dump (2,5 МБ)", out)
        self.assertIn("в тождество не входит", out)
        self.assertNotIn("other-data-v1-small.dump", out)

    def test_broken_dump_does_not_fail_release(self):
        (self.rel / "xyz-data-v1-small.dump").write_bytes(b"not a dump at all")
        rc, out = self.check()
        self.assertEqual(0, rc, out)
        self.assertIn("xyz-data-v1-small.dump (0,0 МБ)", out)

    def test_dump_in_parts_is_not_an_unglued_table(self):
        (self.rel / "xyz-data-v1-medium.dump.001").write_bytes(b"x" * 1_000_000)
        (self.rel / "xyz-data-v1-medium.dump.002").write_bytes(b"x" * 500_000)
        rc, out = self.check()
        self.assertEqual(0, rc, out)
        self.assertIn("xyz-data-v1-medium.dump (1,5 МБ, частями — склейте перед pg_restore)", out)
        self.assertNotIn("лежит частями", out)

    def test_table_in_parts_still_fails(self):
        packed = (self.rel / "t.tsv.gz").read_bytes()
        (self.rel / "t.tsv.gz").unlink()
        (self.rel / "t.tsv.gz.001").write_bytes(packed[:10])
        (self.rel / "t.tsv.gz.002").write_bytes(packed[10:])
        rc, out = self.check()
        self.assertEqual(1, rc, out)
        self.assertIn("НЕТ  t.tsv.gz лежит частями", out)

    def test_identity_still_checked_with_dump_present(self):
        (self.root / "xyz-data-v1-small.dump").write_bytes(b"PGDMP")
        (self.rel / "t.tsv.gz").write_bytes(gzip.compress(TSV + b"3\tc\n", mtime=0))
        rc, out = self.check()
        self.assertEqual(1, rc, out)
        self.assertIn("ВЫПУСК НЕ СОВПАЛ С ОЖИДАНИЯМИ", out)
        self.assertIn("готовая база Postgres", out)


if __name__ == "__main__":
    unittest.main()
