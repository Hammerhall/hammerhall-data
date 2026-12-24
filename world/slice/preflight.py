"""Проба среза на мини-мире (зовёт world/slice/preflight.sh) — только стандартная библиотека:

    preflight.py make ПАПКА     мини-мир (world/slice/src/test/resources/world-mini) → ПАПКА/<код>/ в виде выпуска full:
                                *.tsv.gz, manifest.json, DDL; отметки «скачано» — чтобы прогон шёл с --fetch без сети
    preflight.py check ПАПКА    ПАПКА/out и ПАПКА/pack против эталона мини-мира (expected/<срез>/tables.txt: строк и
                                sha256_tsv каждой таблицы): slice.json, таблицы в архивах снимка, SHA256SUMS; verify.json —
                                против expected/<срез>/verify.txt (мини-мир придуман не по правилам ядра: сколько
                                расхождений — известно заранее; SLICE_MINI_WRITE=1 — записать verify.txt заново)

Код 0 — сошлось, 1 — нет (что — напечатано)."""
import gzip
import hashlib
import json
import os
import re
import shutil
import sys
import tarfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import world_db  # noqa: E402

MINI = ROOT / "world" / "slice" / "src" / "test" / "resources" / "world-mini"
CODES = "wld air sto auc mov gam spt bnk net crp sup".split()
SLICES = ("world-small", "world-medium")


def sha(b):
    return hashlib.sha256(b).hexdigest()


def make(dest):
    schemas = world_db.load_schemas(CODES)
    # клиентов «Кременъ» — наибольший номер клиента (в full номера подряд)
    customers = max(int(x.split("\t", 1)[0])
                    for x in (MINI / "sto" / "customers.tsv").read_text(encoding="utf-8").splitlines()[1:])
    for c in CODES:
        d = dest / c
        d.mkdir(parents=True)
        files = []
        for t, table in schemas[c].items():
            f = MINI / c / f"{t}.tsv"
            text = f.read_bytes() if f.is_file() else ("\t".join(table.columns) + "\n").encode("utf-8")
            if b"\r" in text.split(b"\n", 1)[0]:
                sys.exit(f"{f}: переводы строк CRLF — рабочая копия испорчена (нужен .gitattributes репозитория)")
            packed = gzip.compress(text, mtime=0)
            (d / f"{t}.tsv.gz").write_bytes(packed)
            (d / f".ok-{t}.tsv.gz").touch()
            files.append({"name": f"{t}.tsv.gz", "table": t, "rows": text.count(b"\n") - 1, "bytes": len(packed),
                          "sha256": sha(packed), "sha256_tsv": sha(text)})
        period = MINI / c / "period.json"
        m = {"version": f"{c}-data-v1", "profile": "full", "scale": "1.0",
             "period": json.loads(period.read_text(encoding="utf-8")) if period.is_file() else {"now": "2027-09-01T00:00:00Z"}}
        if c == "sup":
            m["inputs"] = [{"input": "store_customers", "rows": customers}]
        m["files"] = files
        (d / "manifest.json").write_text(json.dumps(m, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\n")
        for x in ("schema-tables.sql", "schema-constraints.sql"):
            shutil.copyfile(ROOT / c / "schema" / x, d / x)
        (d / "load-postgres.psql").write_text("-- мини-мир\n", encoding="utf-8", newline="\n")
        (d / ".complete").touch()
    print(f"мини-мир: наборов {len(CODES)}, таблиц {sum(len(s) for s in schemas.values())} → {dest}")
    return 0


def check(folder):
    bad = []
    sums = {}
    raw = (folder / "pack" / "SHA256SUMS").read_bytes()
    for line in raw.decode("utf-8").split("\n")[:-1]:
        m = re.fullmatch(r"([0-9a-f]{64})  (\S+)", line)
        if not m:
            bad.append(f"SHA256SUMS: строка не «сумма, два пробела, имя»: {line!r}")
            continue
        sums[m.group(2)] = m.group(1)
    for n, s in sums.items():
        if sha((folder / "pack" / n).read_bytes()) != s:
            bad.append(f"SHA256SUMS: {n} — сумма не та")
    tables = 0
    for p in SLICES:
        want = [x.split("\t") for x in (MINI / "expected" / p / "tables.txt").read_text(encoding="utf-8").splitlines()]
        doc = json.loads((folder / "out" / p / "slice.json").read_text(encoding="utf-8"))
        if doc.get("ok") is not True:
            bad.append(f"{p}: самопроверки slice.json не пройдены: "
                       + ", ".join(k for k, v in doc.get("checks", {}).items() if not v.get("ok")))
        have = [[c, t, str(x["rows"]), x["sha256_tsv"]] for c, d in doc["datasets"].items() for t, x in d["tables"].items()]
        if have != want:
            diff = [w for w in want if w not in have] or [h for h in have if h not in want] or [["", "порядок таблиц"]]
            bad.append(f"{p}: таблиц не как в эталоне — {len(diff)}; первая: {'.'.join(diff[0][:2])}")
        if (folder / "pack" / f"{p}.slice.json").read_bytes() != (folder / "out" / p / "slice.json").read_bytes():
            bad.append(f"{p}: slice.json снимка — не тот, что у прогона")
        v = json.loads((folder / "out" / p / "verify.json").read_text(encoding="utf-8"))["checks"]
        have_v = "".join(f"{k}\t{x['checked']}\t{x['failed']}\n" for k, x in v.items())
        ref = MINI / "expected" / p / "verify.txt"
        if os.environ.get("SLICE_MINI_WRITE"):
            ref.write_text(have_v, encoding="utf-8", newline="\n")
        elif have_v != ref.read_text(encoding="utf-8"):
            bad.append(f"{p}: verify.json — не как в эталоне {ref.name}")
        for c in CODES:
            try:
                with tarfile.open(folder / "pack" / f"{c}-data-v1-{p}.tar") as t:
                    for code, table, _, s in want:
                        if code == c and sha(gzip.decompress(t.extractfile(f"{p}/{c}/{table}.tsv.gz").read())) != s:
                            bad.append(f"{p}: {c}.{table} в архиве — не та")
            except (KeyError, OSError, EOFError, zlib.error, tarfile.TarError) as e:
                bad.append(f"{p}: архив {c}-data-v1-{p}.tar не читается — {type(e).__name__}: {e}")
        tables += len(want)
    for b in bad[:20]:
        print("НЕТ " + b)
    print(f"мини-мир: таблиц {tables} (оба среза) и архивы снимка (файлов {len(sums)}) — "
          + ("как в эталоне" if not bad else f"РАСХОЖДЕНИЙ {len(bad)}"))
    return 1 if bad else 0


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in ("make", "check"):
        sys.exit(__doc__)
    sys.exit({"make": make, "check": check}[sys.argv[1]](Path(sys.argv[2])))
