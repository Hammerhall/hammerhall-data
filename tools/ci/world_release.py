"""Файлы и заметки выпусков общей базы мира (world-db-vN) и снимка среза (world-slice-<ГГГГММДД>) — только стандартная
библиотека Python.

    python3 -X utf8 -I tools/ci/world_release.py assemble ТЕГ ПАПКА --manifests DIR --slice DIR --out-small DIR --out-medium DIR
        в ПАПКА уже лежат дампы ТЕГ-small.dump и ТЕГ-medium.dump (CI: задачи small и medium); кладёт рядом
        ТЕГ-links.sql (world/world-links.sql), load-world.sh, world.properties (паспорт), ТЕГ-links.csv (опись и по
        каждому профилю — статус, строк, найдено, сирот), manifest.json, README.md (world/README.md) и SHA256SUMS
    python3 -X utf8 -I tools/ci/world_release.py notes ТЕГ ПАПКА > notes.md        заметки к выпуску базы (после частей)
    python3 -X utf8 -I tools/ci/world_release.py notes-slice ТЕГ ПАПКА > notes.md  заметки к выпуску снимка среза
    python3 -X utf8 -I tools/ci/world_release.py names ПАПКА [ФАЙЛ…]              внутренних имён в текстах нет (код 0)

DIR у --manifests — manifest.json двенадцати выпусков full (DIR/<код>/manifest.json, tools/ci/inputs.sh world DIR);
у --slice — world-<профиль>.slice.json и SHA256SUMS снимка; у --out-<профиль> — итог tools/ci/world-load.sh (tables.txt,
links.txt, link-report.csv, rows.txt, db.txt). manifest.json выпуска: двенадцать выпусков и sha256 их манифестов,
снимок среза (sha256 slice.json профилей), опись (sha256), по профилю — дамп (байт, sha256, pg_dump), таблицы и строки
по схемам, связи по статусам. Тождество базы — паспорт; байты дампа от сборки к сборке разные.
"""
import csv
import hashlib
import io
import json
import os
import re
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
sys.path.insert(0, str(ROOT / "tools"))
sys.path.insert(0, str(ROOT / "tools" / "ci"))
import notes as data_notes  # noqa: E402  (tools/ci/notes.py: части, дампы, размеры)
import world_passport  # noqa: E402

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

PROFILES = ("small", "medium")
REPORT_COLS = ("status", "rows_from", "found", "orphans")
TEXT = (".md", ".csv", ".json", ".sql", ".sh", ".properties", ".txt", ".psql")


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def passport():
    return world_passport.read(ROOT / world_passport.PASSPORT)[0]


def tool_of(script, default=""):
    """TOOL="…" из скрипта (load-world.sh); нет — default."""
    m = re.search(r'^TOOL="([^"]+)"', script.read_text(encoding="utf-8"), re.M) if script.is_file() else None
    return m.group(1) if m else default


def read_tsv(path):
    return [line.split("\t") for line in path.read_text(encoding="utf-8").splitlines() if line]


def schema_totals(rows_txt):
    """rows.txt (dump-world.sh describe: «схема.таблица<TAB>строк<TAB>отпечаток») → {схема: [таблиц, строк]}."""
    out = {}
    for name, n, *_ in read_tsv(rows_txt):
        s = name.split(".", 1)[0]
        t = out.setdefault(s, [0, 0])
        t[0] += 1
        t[1] += int(n)
    return out


def links_csv(src, reports):
    """Опись world/links.csv и по профилю столбцы <профиль>_status, _rows_from, _found, _orphans (meta.link_report)."""
    text = src.read_text(encoding="utf-8")
    rows = list(csv.reader(io.StringIO(text)))
    head, body = rows[0], rows[1:]
    by = {}
    for prof, path in reports.items():
        rep = {r["link_id"]: r for r in csv.DictReader(io.StringIO(path.read_text(encoding="utf-8")))}
        miss = [r[0] for r in body if r[0] not in rep]
        if miss:
            raise SystemExit(f"⛔ {path}: нет связей {', '.join(miss[:5])} (в описи — {len(body)})")
        by[prof] = rep
    out = io.StringIO()
    w = csv.writer(out, lineterminator="\n")
    w.writerow(head + [f"{p}_{c}" for p in reports for c in REPORT_COLS])
    for r in body:
        w.writerow(r + [by[p][r[0]].get(c) or "" for p in reports for c in REPORT_COLS])
    return out.getvalue()


def assemble(tag, folder, manifests, slice_dir, outs):
    p = passport()
    if tag != p.get("version"):
        raise SystemExit(f"⛔ тег {tag}, а версия в паспорте — {p.get('version')}")
    for prof in PROFILES:
        if not (folder / f"{tag}-{prof}.dump").is_file():
            raise SystemExit(f"⛔ нет {folder / f'{tag}-{prof}.dump'}")
    # снимок: slice.json, что видела задача «Снимок среза», — тот, что в паспорте
    for prof in PROFILES:
        f = slice_dir / f"world-{prof}.slice.json"
        if f.is_file() and sha256_file(f) != p.get(f"slice.{prof}.sha256"):
            raise SystemExit(f"⛔ {f.name}: sha256 не как slice.{prof}.sha256 паспорта")
    for src, dst in (("world/world-links.sql", f"{tag}-links.sql"), ("world/load-world.sh", "load-world.sh"),
                     ("world/world.properties", "world.properties"), ("world/README.md", "README.md")):
        shutil.copyfile(ROOT / src, folder / dst)
    (folder / f"{tag}-links.csv").write_text(
        links_csv(ROOT / "world" / p.get("links.file", "links.csv"), {q: outs[q] / "link-report.csv" for q in PROFILES}),
        encoding="utf-8", newline="\n")
    inputs = []
    for c in p.get("inputs", "").split():
        m = json.loads((manifests / c / "manifest.json").read_text(encoding="utf-8"))
        s = sha256_file(manifests / c / "manifest.json")
        if s != p.get(f"input.{c}.sha256"):
            raise SystemExit(f"⛔ {c}: manifest.json — не тот, что в паспорте")
        inputs.append({"release": m["version"], "generator": m.get("generator"), "manifest_sha256": s,
                       "tables": len(m["files"]), "rows_full": sum(f["rows"] for f in m["files"])})
    profiles = {}
    for prof in PROFILES:
        dump = folder / f"{tag}-{prof}.dump"
        versions = data_notes.dump_versions(dump)
        tables = read_tsv(outs[prof] / "tables.txt")
        links = read_tsv(outs[prof] / "links.txt")
        by_status = {}
        for r in links:
            by_status[r[1]] = by_status.get(r[1], 0) + 1
        schemas = schema_totals(outs[prof] / "rows.txt")
        profiles[prof] = {
            "slice": f"world-{prof}", "share": float(p[f"slice.share.{prof}"]),
            "slice_json_sha256": p.get(f"slice.{prof}.sha256"),
            "dump": {"name": dump.name, "bytes": dump.stat().st_size, "sha256": sha256_file(dump),
                     "pg_dump": versions[0] if versions else None},
            "datasets": {"tables": len(tables), "rows": sum(int(r[2]) for r in tables)},
            "schemas": {s: {"tables": v[0], "rows": v[1]} for s, v in sorted(schemas.items())},
            "links": dict(sorted(by_status.items())),
        }
    manifest = {
        "version": tag,
        "title": p.get("title"),
        "tool": p.get("tool"),
        "loader": tool_of(ROOT / "world" / "load-world.sh"),
        "seed": int(p["slice.seed"]),
        "boost": int(p["slice.boost"]),
        "inputs": inputs,
        "slice": {"release": p.get("slice.release"),
                  "small": {"slice_json_sha256": p.get("slice.small.sha256")},
                  "medium": {"slice_json_sha256": p.get("slice.medium.sha256")}},
        "links": {"file": f"{tag}-links.csv", "source": "world/links.csv", "sha256": p.get("links.sha256"),
                  "count": sum(1 for _ in csv.reader(io.StringIO((ROOT / "world" / "links.csv").read_text(encoding="utf-8")))) - 1},
        "profiles": profiles,
        "files": [],
    }
    names = sorted(x.name for x in folder.iterdir() if x.is_file() and x.name not in ("manifest.json", "SHA256SUMS"))
    manifest["files"] = [{"name": n, "bytes": (folder / n).stat().st_size, "sha256": sha256_file(folder / n)} for n in names]
    (folder / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=1) + "\n", encoding="utf-8",
                                          newline="\n")
    names = sorted(x.name for x in folder.iterdir() if x.is_file() and x.name != "SHA256SUMS")
    (folder / "SHA256SUMS").write_text("".join(f"{sha256_file(folder / n)}  {n}\n" for n in names), encoding="utf-8",
                                       newline="\n")
    print(f"✅ выпуск {tag}: файлов {len(names) + 1} в {folder}")
    for n in names:
        print(f"  {n} — {data_notes.human((folder / n).stat().st_size)}")
    return 0


def fmt(n):
    return f"{n:,}".replace(",", " ")


def notes(tag, folder):
    p = passport()
    m = json.loads((folder / "manifest.json").read_text(encoding="utf-8"))
    repo = os.environ.get("GITHUB_REPOSITORY") or "Hammerhall/hammerhall-data"
    out = [f"{p['title']} — {p['summary']}, `{tag}`.", ""]
    for prof in PROFILES:
        q = m["profiles"][prof]
        d = q["dump"]
        split = data_notes.parts(folder / d["name"])
        where = f"`{d['name']}`" + (f" ({len(split)} части)" if 1 < len(split) < 5 else f" ({len(split)} частей)" if split else "")
        out.append(f"* `{prof}` — {p['profile.' + prof]}: таблиц наборов {q['datasets']['tables']}, строк "
                   f"{fmt(q['datasets']['rows'])}; дамп {where} — {data_notes.human(d['bytes'])}, sha256 `{d['sha256']}`"
                   + (f", `pg_dump` {d['pg_dump']}" if d.get("pg_dump") else "") + ";")
    out.append(f"* строки — снимок среза `{m['slice']['release']}` (вырезка из `full` двенадцати выпусков по людям); "
               f"`full` — без дампа: `load-world.sh --profile full` у себя;")
    out.append(f"* опись связей — `{tag}-links.csv` ({m['links']['count']} связей; по профилю — статус ключа, строк, "
               f"найдено, сирот), SQL базы — `{tag}-links.sql`, загрузчик — `load-world.sh`, паспорт — `world.properties`.")
    out.append("")
    st = ", ".join(f"{k} {v}" for k, v in m["profiles"]["small"]["links"].items())
    out.append(f"Связи в `small`: {st}. Схемы: двенадцать наборов (`wld` … `hld`) — как их выпуски; `bridge` — мосты "
               "полиморфных ссылок; `mdm` — единый клиент; `slice` — люди и записи среза; `meta` — каталог и отчёт связей.")
    out.append("")
    split = [(x["name"], len(data_notes.parts(folder / x["name"]))) for x in m["files"] if data_notes.parts(folder / x["name"])]
    if split:
        names = ", ".join(f"`{n}` ({k} части)" if 1 < k < 5 else f"`{n}` ({k} частей)" for n, k in split)
        first = split[0][0]
        out += [f"**Частями** — файлы больше 1900 МиБ (предел GitHub — 2 ГиБ на файл выпуска): {names}. Склейте части по "
                f"порядку — получится ровно файл из `SHA256SUMS`:", "", "```bash", f"cat {first}.??? > {first}", "```", "",
                f"Windows: `copy /b {first}.001 + {first}.002 {first}` (частей больше — все через `+`) или 7-Zip, "
                f"«Объединить файлы» на `.001`.", ""]
    first = m["profiles"]["small"]["dump"]["name"]
    out += ["Через Docker (Linux, macOS, Git Bash; дамп — через stdin, без `-j`):", "", "```bash",
            f"curl -fLO https://github.com/{repo}/releases/download/{tag}/{first}",
            "docker run -d --name hh-world -p 5432:5432 -e POSTGRES_PASSWORD=hh -e POSTGRES_DB=world "
            "-e POSTGRES_INITDB_ARGS=--locale=C.UTF-8 postgres:16",
            "until docker exec hh-world pg_isready -qh 127.0.0.1; do sleep 1; done; "
            f"docker exec -i hh-world pg_restore -U postgres -d world --no-owner --exit-on-error < {first} "
            "&& docker exec hh-world psql -U postgres -d world -c ANALYZE", "```", "",
            "Свой Postgres 16 и новее: `createdb world && pg_restore -d world --no-owner --exit-on-error -j 4 "
            f"{first} && psql -d world -c ANALYZE`. Запросы набора без префиксов — `SET search_path = bnk, wld`; "
            "одноимённые таблицы разных наборов — только через схему. Как устроена база — `README.md`; загрузить самому "
            f"из файлов выпуска — `bash load-world.sh --links {tag}-links.sql --passport world.properties --slice "
            "world-small` (снимок среза) или `--profile full`.", "",
            "Тождество базы — паспорт `world.properties` (sha256 манифестов двенадцати выпусков и sha256_tsv их таблиц "
            "`full`, снимок среза, опись связей); байты дампа от сборки к сборке разные — проверка скачивания — "
            "`sha256sum -c SHA256SUMS`. CI восстановил каждый дамп в чистую базу и сверил с загруженной (описание всех "
            "схем, отпечатки всех таблиц, контрольные запросы).",
            f"Лицензия — {p['license']}."]
    print("\n".join(out))
    return 0


def notes_slice(tag, folder):
    p = passport()
    out = [f"Снимок среза мира `{tag}` — вырезка из `full` двенадцати выпусков по людям: строки общей базы "
           f"`{p['version']}` (её дампы `small` и `medium`). Каждая строка — строка `full` того же набора с тем же id; "
           "справочники и ряды мира — целиком или окном; чужой человек, задетый событием зерна, — касанием (его строка, "
           "без его жизни).", ""]
    for prof in PROFILES:
        f = folder / f"world-{prof}.slice.json"
        if not f.is_file():
            continue
        doc = json.loads(f.read_text(encoding="utf-8"))
        tabs = sum(len(world_passport._items(d.get("tables"), "table")) for _, d in world_passport._items(doc.get("datasets"), "code"))
        rows = sum(int(t.get("rows") or 0) for _, d in world_passport._items(doc.get("datasets"), "code")
                   for _, t in world_passport._items(d.get("tables"), "table"))
        persons = doc.get("persons") or {}
        seeds = persons.get("seeds") if isinstance(persons, dict) else None
        out.append(f"* `world-{prof}` — {p['profile.' + prof]}: таблиц {tabs}, строк {fmt(rows)}"
                   + (f", людей-зёрен {fmt(int(seeds))}" if isinstance(seeds, (int, float)) else "")
                   + f"; `world-{prof}.slice.json` — sha256 `{sha256_file(f)}`;")
    out += [f"* жребий — seed `{p['slice.seed']}`, люди нескольких брендов — ×{p['slice.boost']}; входы — двенадцать "
            "выпусков `<код>-data-v1` (sha256 их `manifest.json` и sha256_tsv таблиц `full` — в `slice.json` и в паспорте "
            "базы `world/world.properties`).", "",
            "Файлы: по набору и профилю — `<код>-data-v1-world-<профиль>.tar` (папка в формате профиля: DDL, загрузка, "
            "`manifest.json`, таблицы `*.tsv.gz`), члены среза — `slice-world-<профиль>.tar`, суммы — `SHA256SUMS`. "
            "Распакуйте архивы профиля в одну папку — получится `world-<профиль>/`; загрузка — "
            "`bash world/load-world.sh --slice world-small` из репозитория. Сборка снимка у себя — `world/README.md`, "
            "«Срез на ноутбуке». CI проверил файлы, slice.json против паспорта, каждую таблицу архивов и загрузил `small` "
            "строго."]
    print("\n".join(out))
    return 0


def names(folder, extra):
    """Внутренних имён платформы нет в текстах выпуска (отпечатки — как у core.check.PublicNames; слова не печатаются)."""
    import world_db
    files = [x for x in sorted(folder.iterdir()) if x.is_file() and x.suffix in TEXT] + [Path(e) for e in extra]
    hits = {x.name: world_db.internal_names(x.read_text(encoding="utf-8", errors="replace")) for x in files}
    bad = {k: v for k, v in hits.items() if v}
    for k, v in bad.items():
        print(f"НЕТ  {k} — внутренних имён платформы: {v}")
    print("внутренних имён нет: " + ", ".join(hits) if not bad else f"ЕСТЬ ВНУТРЕННИЕ ИМЕНА: {len(bad)} файлов")
    return 0 if not bad else 1


def main(argv):
    if not argv:
        print(__doc__.strip())
        return 2
    cmd, args = argv[0], list(argv[1:])
    if cmd == "assemble" and len(args) >= 2:
        tag, folder, opts = args[0], Path(args[1]), {}
        rest = args[2:]
        while rest:
            k = rest.pop(0)
            if k in ("--manifests", "--slice", "--out-small", "--out-medium") and rest:
                opts[k] = Path(rest.pop(0))
            else:
                print(__doc__.strip())
                return 2
        if set(opts) != {"--manifests", "--slice", "--out-small", "--out-medium"}:
            print(__doc__.strip())
            return 2
        return assemble(tag, folder, opts["--manifests"], opts["--slice"],
                        {"small": opts["--out-small"], "medium": opts["--out-medium"]})
    if cmd == "notes" and len(args) == 2:
        return notes(args[0], Path(args[1]))
    if cmd == "notes-slice" and len(args) == 2:
        return notes_slice(args[0], Path(args[1]))
    if cmd == "names" and args:
        return names(Path(args[0]), args[1:])
    print(__doc__.strip())
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
