"""Снимок среза мира (выпуск world-slice-<ГГГГММДД>): скачать файлы профиля и проверить их — только стандартная
библиотека Python и gh или curl.

    python3 -X utf8 -I tools/ci/world_slice.py fetch ТЕГ ПАПКА --profile small [--profile medium] [--published]
    python3 -X utf8 -I tools/ci/world_slice.py unpack ПАПКА --profile small [--profile medium]
    python3 -X utf8 -I tools/ci/world_slice.py check ПАПКА --tag ТЕГ --profile small [--profile medium] [--summary ФАЙЛ]

Файлы снимка (их пишет инструмент среза, slice.sh pack): world-<профиль>.slice.json — slice.json профиля (его sha256 —
в паспорте базы, когда снимок закреплён); <код>-data-v1-world-<профиль>.tar — по набору, внутри world-<профиль>/<код>/
(формат профиля: manifest.json с profile world-<профиль>, schema-*.sql, load-postgres.psql, *.tsv.gz);
slice-world-<профиль>.tar — внутри world-<профиль>/slice.json и world-<профиль>/slice/ (slice_persons.tsv.gz,
slice_records.tsv.gz); SHA256SUMS —
суммы всех файлов. Файл больше 1900 МиБ лежит в выпуске частями <файл>.001, <файл>.002, … — fetch их склеивает.

fetch: выпуск — через gh, если он вошёл (так виден и черновик: снимок до одобрения; --published — черновик не годится),
иначе curl со страницы выпуска (только опубликованный); в ПАПКА — SHA256SUMS и файлы профилей, затем архивы распакованы в ПАПКА/unpacked/ (там
world-<профиль>/ — ровно папка снимка для загрузчика: bash world/load-world.sh --slice ПАПКА/unpacked/world-small).
unpack — то же для своей папки снимка (выход slice.sh pack на своей машине), без скачивания.

check: (1) суммы скачанных файлов — как в SHA256SUMS; (2) slice.json профиля — паспорт базы: жребий, доля, усиление,
входы (выпуски, sha256 их манифестов, sha256_tsv таблиц full; tools/world_passport.py --slice), самопроверки среза —
все пройдены; (3) архивы — все двенадцать наборов и члены среза, пути — только world-<профиль>/…, slice.json в архиве —
тот же файл; (4) у каждого набора manifest.json — профиль world-<профиль> (у «Мира» — профиль full: он в срезе всегда
целиком — manifest.json выпуска побайтно или с полем world_slice на него), таблицы — все таблицы full, строки и
sha256_tsv — как в slice.json; поле world_slice (если есть) — тот же манифест full, доля и профиль, что в паспорте;
каждый *.tsv.gz пересчитан (sha256 файла, sha256_tsv и строки — как в manifest.json); DDL — как схема набора в
репозитории; (5) члены среза — заголовки; у двух профилей — зёрна small ⊂ зёрна medium.
Код 0 — снимок в порядке, 1 — нет (что разошлось — выше), 2 — не те параметры.
"""
import gzip
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import world_passport  # noqa: E402

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

REPO = os.environ.get("GITHUB_REPOSITORY") or "Hammerhall/hammerhall-data"
PROFILES = ("small", "medium")
# члены среза — в папке профиля, подпапка slice/ (как ждёт загрузчик)
MEMBERS = {"slice/slice_persons.tsv.gz": ["person_id", "draw", "weight", "brands", "role"],
           "slice/slice_records.tsv.gz": ["record_id", "dataset", "source_table", "source_key", "person_id", "role"]}
DDL = ("schema-tables.sql", "schema-constraints.sql")
# наборы, которые в срезе всегда целиком: справочник «Мир» (папка — выпуск full как есть)
FULL_ALWAYS = ("wld",)


def codes():
    """Наборы снимка — входы паспорта базы, в порядке графа."""
    props = world_passport.read(ROOT / world_passport.PASSPORT)[0]
    return props.get("inputs", "").split()


def names_for(profile):
    """Файлы выпуска снимка одного профиля (без SHA256SUMS)."""
    return [f"world-{profile}.slice.json", f"slice-world-{profile}.tar"] + [f"{c}-data-v1-world-{profile}.tar"
                                                                          for c in codes()]


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read_sums(path):
    """SHA256SUMS: {имя: сумма}; строки «сумма  имя» или «сумма *имя»; повтор имени и путь в имени — ошибка."""
    out, bad = {}, []
    for n, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        m = re.fullmatch(r"([0-9a-f]{64}) [ *](\S+)", line.rstrip("\r"))
        if not m or "/" in m.group(2) or "\\" in m.group(2) or m.group(2) in out:
            bad.append(f"SHA256SUMS:{n}: «{line[:90]}»")
            continue
        out[m.group(2)] = m.group(1)
    return out, bad


# ------------------------------------------------------------------------------------------------ скачивание

def gh_ok():
    if not shutil.which("gh"):
        return False
    return subprocess.run(["gh", "auth", "status"], capture_output=True).returncode == 0


def run(cmd, tries=(5, 10, 20)):
    """Команда с повторами (gh и curl иногда не отвечают): код 0 — вывод; нет — стоп после повторов."""
    for d in list(tries) + [None]:
        r = subprocess.run(cmd, capture_output=True, text=True)
        if r.returncode == 0:
            return r.stdout
        if d is None:
            raise SystemExit(f"⛔ {' '.join(cmd[:4])} …: {r.stderr.strip()[:300]}")
        print(f"  {' '.join(cmd[:3])} не ответил — повтор через {d} с")
        time.sleep(d)


def fetch(tag, folder, profiles, published=False):
    folder.mkdir(parents=True, exist_ok=True)
    gh = gh_ok()
    if gh:
        info = json.loads(run(["gh", "release", "view", tag, "--repo", REPO, "--json", "assets,isDraft,isPrerelease"]))
        assets = {a["name"] for a in info.get("assets", [])}
        print(f"выпуск {tag} (gh): {'черновик' if info.get('isDraft') else 'опубликован'}, файлов {len(assets)}")
        if published and info.get("isDraft"):
            raise SystemExit(f"⛔ выпуск {tag} — ещё черновик: снимок не опубликован (его тег, CI и одобрение — раньше)")
    else:
        assets = None
        print(f"выпуск {tag} (curl, без gh): только опубликованный")

    def get(name):
        dest = folder / name
        for p in [dest, *folder.glob(name + ".[0-9][0-9][0-9]")]:
            p.unlink(missing_ok=True)
        if gh:
            # --clobber: оборванное скачивание оставляет кусок файла, и без него повтор падал бы на «already exists»
            if name in assets:
                run(["gh", "release", "download", tag, "--repo", REPO, "--pattern", name, "--dir", str(folder), "--clobber"])
            elif f"{name}.001" in assets:
                run(["gh", "release", "download", tag, "--repo", REPO, "--pattern", f"{name}.[0-9][0-9][0-9]",
                     "--dir", str(folder), "--clobber"])
            else:
                raise SystemExit(f"⛔ выпуск {tag}: нет ни {name}, ни его частей {name}.001… (файлов в выпуске — "
                                 f"{len(assets)})")
        else:
            base = f"https://github.com/{REPO}/releases/download/{tag}"
            curl = ["curl", "-fsSL", "--retry", "5", "--retry-delay", "3"]
            if subprocess.run(curl + ["-o", str(dest), f"{base}/{name}"]).returncode != 0:
                dest.unlink(missing_ok=True)
                for i in range(1, 1000):
                    part = folder / f"{name}.{i:03d}"
                    if subprocess.run(curl + ["-o", str(part), f"{base}/{part.name}"]).returncode != 0:
                        part.unlink(missing_ok=True)
                        break
        if not dest.exists():
            parts = sorted(folder.glob(name + ".[0-9][0-9][0-9]"))
            if not parts:
                raise SystemExit(f"⛔ выпуск {tag}: нет ни {name}, ни его частей {name}.001…")
            with open(dest, "wb") as out:
                for p in parts:
                    with open(p, "rb") as f:
                        shutil.copyfileobj(f, out, 1 << 20)
                    p.unlink()
            print(f"  {name}: склеен из частей {len(parts)}")
        print(f"  {name} — {dest.stat().st_size:,} байт".replace(",", " "))

    get("SHA256SUMS")
    for prof in profiles:
        for name in names_for(prof):
            get(name)
    unpack_all(folder, profiles)
    print(f"✅ снимок {tag}: профили {', '.join(profiles)} — в {folder} (распакованы — {folder / 'unpacked'})")
    return 0


def unpack_all(folder, profiles):
    """Архивы профилей из folder — в folder/unpacked/world-<профиль>/ (прежняя распаковка — заново)."""
    unpacked = folder / "unpacked"
    for prof in profiles:
        shutil.rmtree(unpacked / f"world-{prof}", ignore_errors=True)
        for name in names_for(prof):
            if name.endswith(".tar"):
                if not (folder / name).is_file():
                    raise SystemExit(f"⛔ нет {folder / name}")
                bad = unpack(folder / name, unpacked, prof)
                if bad:
                    raise SystemExit(f"⛔ {name}: {bad}")
    return 0


def unpack(tar_path, dest, profile, code=None):
    """Распаковать архив снимка в dest: только обычные файлы и папки под world-<профиль>/ (у архива набора — под
    world-<профиль>/<код>/); иначе — текст замечания, ничего не распаковано."""
    code = code or (tar_path.name.split("-data-v")[0] if "-data-v" in tar_path.name else None)
    top = f"world-{profile}/" + (f"{code}/" if code else "")
    with tarfile.open(tar_path) as t:
        members = t.getmembers()
        for m in members:
            name = m.name[2:] if m.name.startswith("./") else m.name
            if not (m.isfile() or m.isdir()) or name.startswith("/") or ".." in name.split("/"):
                return f"в архиве не файл или путь вне папки: {m.name}"
            if not (name + "/").startswith(top) and name + "/" != f"world-{profile}/":
                return f"в архиве путь {m.name} — не под {top}"
        t.extractall(dest, filter="data")
    return None


# ------------------------------------------------------------------------------------------------ проверка

def tsv_facts(path):
    """(sha256 файла, sha256 разжатого, строк без заголовка, заголовок) — одним чтением."""
    raw, plain = hashlib.sha256(), hashlib.sha256()
    lines, head = 0, b""

    class Tap:
        def __init__(self, f):
            self.f = f

        def read(self, n=-1):
            b = self.f.read(n)
            raw.update(b)
            return b

    with open(path, "rb") as f, gzip.GzipFile(fileobj=Tap(f)) as g:
        first = True
        for chunk in iter(lambda: g.read(1 << 20), b""):
            plain.update(chunk)
            if first:
                head = chunk.split(b"\n", 1)[0]
                first = False
            lines += chunk.count(b"\n")
        rest = f.read()
        raw.update(rest)
    return raw.hexdigest(), plain.hexdigest(), max(lines - 1, 0), head.decode("utf-8", "replace").split("\t")


def _items(x, key):
    if isinstance(x, dict):
        return [(k, v) for k, v in x.items() if isinstance(v, dict)]
    return [(v.get(key), v) for v in (x or []) if isinstance(v, dict)]


def slice_tables(doc):
    """slice.json → {код: {таблица: (строк, sha256_tsv)}} — таблицы среза (datasets)."""
    out = {}
    for code, d in _items(doc.get("datasets"), "code"):
        code = code or str(d.get("version", "")).split("-data-v")[0]
        tabs = {}
        for name, t in _items(d.get("tables"), "table"):
            name = re.sub(r"\.tsv\.gz$", "", name or t.get("name") or "")
            tabs[name] = (t.get("rows"), t.get("sha256_tsv"))
        out[code] = tabs
    return out


def failed_checks(doc):
    """Самопроверки среза (checks: имя → {ok, …} или имя → true/false): имена непройденных; нет checks — ['checks']."""
    checks = doc.get("checks")
    if not isinstance(checks, dict) or not checks:
        return ["нет раздела checks"]
    bad = []
    for name, v in checks.items():
        ok = v.get("ok") if isinstance(v, dict) else v
        if ok is not True:
            bad.append(name)
    return bad


def seeds(path):
    """Номера людей-зёрен из slice_persons.tsv.gz (role = seed)."""
    out = set()
    with gzip.open(path, "rt", encoding="utf-8", newline="\n") as f:
        head = f.readline().rstrip("\n").split("\t")
        i, r = head.index("person_id"), head.index("role")
        for line in f:
            v = line.rstrip("\n").split("\t")
            if v[r] == "seed":
                out.add(int(v[i]))
    return out


def check(folder, tag, profiles, summary=None):
    problems, report = [], []
    props = world_passport.read(ROOT / world_passport.PASSPORT)[0]
    full = world_passport.full_from_props(props, codes())
    sums_path = folder / "SHA256SUMS"
    if not sums_path.is_file():
        print(f"⛔ нет {sums_path}")
        return 1
    sums, bad = read_sums(sums_path)
    problems += bad
    # (1) суммы скачанных файлов
    need = [n for p in profiles for n in names_for(p)]
    miss = [n for n in need if n not in sums]
    if miss:
        problems.append(f"(1) в SHA256SUMS нет {', '.join(miss[:6])}{' …' if len(miss) > 6 else ''}")
    for n in need:
        f = folder / n
        if not f.is_file():
            problems.append(f"(1) не скачан {n}")
        elif n in sums and sha256_file(f) != sums[n]:
            problems.append(f"(1) {n}: sha256 не как в SHA256SUMS")
    report.append(f"(1) SHA256SUMS — файлов {len(sums)}; скачано и сверено {sum(1 for n in need if (folder / n).is_file())}")
    # (2) slice.json профилей — паспорт базы
    args = []
    for p in profiles:
        args += ["--slice", str(folder / f"world-{p}.slice.json")]
    out = io.StringIO()
    rc = world_passport.main(args + ["--slice-tag", tag], root=ROOT, out=out)
    for line in out.getvalue().splitlines():
        (problems if line.startswith("⛔") else report).append("(2) " + line.lstrip("⛔✅⚠ ").strip())
    if rc != 0 and not any(x.startswith("(2)") for x in problems):
        problems.append("(2) паспорт базы — замечания выше")
    seeds_by = {}
    for prof in profiles:
        jf = folder / f"world-{prof}.slice.json"
        if not jf.is_file():
            continue
        doc = json.loads(jf.read_text(encoding="utf-8"))
        nb = failed_checks(doc)
        if nb:
            problems.append(f"(2) world-{prof}: самопроверки среза не пройдены: {', '.join(nb[:8])}")
        base = folder / "unpacked" / f"world-{prof}"
        # (3) архивы
        inner = base / "slice.json"
        if not inner.is_file() or inner.read_bytes() != jf.read_bytes():
            problems.append(f"(3) world-{prof}: slice.json в slice-world-{prof}.tar — не тот же файл, что "
                            f"world-{prof}.slice.json")
        dirs = sorted(p.name for p in base.iterdir() if p.is_dir() and p.name != "slice") if base.is_dir() else []
        if dirs != sorted(codes()):
            problems.append(f"(3) world-{prof}: папки наборов {' '.join(dirs)} — ждали {' '.join(sorted(codes()))}")
        # (4) наборы
        st = slice_tables(doc)
        rows_total = 0
        for c in codes():
            d = base / c
            mf = d / "manifest.json"
            if not mf.is_file():
                problems.append(f"(4) world-{prof}/{c}: нет manifest.json")
                continue
            m = json.loads(mf.read_text(encoding="utf-8"))
            ws = m.get("world_slice")
            if m.get("profile") == "full":
                # «Мир» — всегда full: в снимке — выпуск full как есть (manifest.json побайтно или с полем world_slice,
                # чей full_manifest_sha256 — манифест из паспорта); таблицы — full (ниже — как в паспорте)
                same = sha256_file(mf) == props.get(f"input.{c}.sha256")
                via = isinstance(ws, dict) and ws.get("full_manifest_sha256") == props.get(f"input.{c}.sha256")
                full_tabs = {re.sub(r"\.tsv\.gz$", "", x["name"]): x.get("sha256_tsv") for x in m.get("files", [])}
                if c not in FULL_ALWAYS:
                    problems.append(f"(4) world-{prof}/{c}: manifest.json — profile full, но набор не из «всегда full»")
                elif not (same or (via and full_tabs == dict(full.get(c, [])))):
                    problems.append(f"(4) world-{prof}/{c}: manifest.json — profile full, но это не выпуск full из "
                                    f"паспорта (ни побайтно, ни world_slice.full_manifest_sha256 с таблицами full)")
            elif m.get("profile") != f"world-{prof}" or m.get("version") != props.get(f"input.{c}.release"):
                problems.append(f"(4) world-{prof}/{c}: manifest.json — profile {m.get('profile')}, version "
                                f"{m.get('version')}")
            elif c in FULL_ALWAYS:
                problems.append(f"(4) world-{prof}/{c}: «Мир» в срезе — всегда full (manifest.json выпуска full), а тут "
                                f"{m.get('profile')}")
            if isinstance(ws, dict) and m.get("profile") != "full":
                want = (props.get(f"input.{c}.sha256"), float(props.get(f"slice.share.{prof}", "nan")), f"world-{prof}")
                have = (ws.get("full_manifest_sha256"), ws.get("share"), ws.get("profile"))
                if have[0] != want[0] or have[2] != want[2] or have[1] is None or abs(float(have[1]) - want[1]) > 1e-12:
                    problems.append(f"(4) world-{prof}/{c}: world_slice в manifest.json — манифест full {str(have[0])[:12]}…, "
                                    f"доля {have[1]}, профиль {have[2]}; ждали {str(want[0])[:12]}…, {want[1]}, {want[2]}")
            files = {re.sub(r"\.tsv\.gz$", "", x["name"]): x for x in m.get("files", [])}
            want_tables = {t for t, _ in full.get(c, [])}
            if set(files) != want_tables:
                problems.append(f"(4) world-{prof}/{c}: таблицы manifest.json не как в full (нет "
                                f"{len(want_tables - set(files))}, лишних {len(set(files) - want_tables)})")
            if {t: (x.get("rows"), x.get("sha256_tsv")) for t, x in files.items()} != st.get(c):
                problems.append(f"(4) world-{prof}/{c}: строки и sha256_tsv в manifest.json — не как в slice.json")
            for t, x in files.items():
                p = d / x["name"]
                if not p.is_file():
                    problems.append(f"(4) world-{prof}/{c}: нет {x['name']}")
                    continue
                raw, plain, rows, _ = tsv_facts(p)
                if (raw, plain, rows) != (x.get("sha256"), x.get("sha256_tsv"), x.get("rows")):
                    problems.append(f"(4) world-{prof}/{c}/{x['name']}: пересчёт — строк {rows}, sha256_tsv "
                                    f"{plain[:12]}…, а в manifest.json — {x.get('rows')}, {str(x.get('sha256_tsv'))[:12]}…"
                                    + ("" if raw == x.get("sha256") else " (и sha256 файла)"))
                rows_total += rows
            for ddl in DDL:
                git = ROOT / c / "schema" / ddl
                if not (d / ddl).is_file() or (git.is_file() and (d / ddl).read_bytes() != git.read_bytes()):
                    problems.append(f"(4) world-{prof}/{c}/{ddl}: нет или не как {c}/schema/{ddl} в репозитории")
            if not (d / "load-postgres.psql").is_file():
                problems.append(f"(4) world-{prof}/{c}: нет load-postgres.psql")
        # (5) члены среза
        for name, cols in MEMBERS.items():
            p = base / name
            if not p.is_file():
                problems.append(f"(5) world-{prof}: нет {name}")
                continue
            head = tsv_facts(p)[3]
            if head != cols:
                problems.append(f"(5) world-{prof}/{name}: заголовок {head}, ждали {cols}")
        if (base / "slice" / "slice_persons.tsv.gz").is_file():
            seeds_by[prof] = seeds(base / "slice" / "slice_persons.tsv.gz")
        size = sum(f.stat().st_size for f in folder.glob(f"*-world-{prof}.tar"))
        rows_text = f"{rows_total:,}".replace(",", " ")
        report.append(f"(3)–(5) world-{prof}: наборов {len(dirs)}, таблиц {sum(len(v) for v in st.values())}, строк "
                      f"{rows_text}, архивов {size / 1e9:.2f} ГБ".replace(".", ",") + f", зёрен {len(seeds_by.get(prof, ()))}")
    if "small" in seeds_by and "medium" in seeds_by:
        extra = seeds_by["small"] - seeds_by["medium"]
        if extra:
            problems.append(f"(5) зёрна small не вложены в medium: {len(extra)} людей small — не зёрна medium")
        else:
            report.append("(5) зёрна small ⊂ зёрна medium")
    ok = not problems
    lines = report + ["⛔ " + p for p in problems] + [f"СНИМОК {tag} В ПОРЯДКЕ" if ok else f"СНИМОК {tag} НЕ ПРОШЁЛ ПРОВЕРКУ"]
    for line in lines:
        print(line)
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(f"### Снимок среза {tag}: {', '.join(profiles)}\n\n```\n" + "\n".join(lines) + "\n```\n")
    return 0 if ok else 1


def main(argv):
    if len(argv) < 3 or argv[0] not in ("fetch", "check", "unpack"):
        print(__doc__.strip())
        return 2
    cmd, args = argv[0], list(argv[1:])
    pos, profiles, opts = [], [], {}
    while args:
        a = args.pop(0)
        if a == "--profile" and args:
            profiles.append(args.pop(0))
        elif a == "--published":
            opts[a] = True
        elif a in ("--tag", "--summary") and args:
            opts[a] = args.pop(0)
        else:
            pos.append(a)
    if not profiles or any(p not in PROFILES for p in profiles) or len(set(profiles)) != len(profiles):
        print("--profile small и/или medium")
        return 2
    if cmd == "fetch" and len(pos) == 2:
        return fetch(pos[0], Path(pos[1]), profiles, bool(opts.get("--published")))
    if cmd == "unpack" and len(pos) == 1:
        return unpack_all(Path(pos[0]), profiles)
    if cmd == "check" and len(pos) == 1 and "--tag" in opts:
        return check(Path(pos[0]), opts["--tag"], profiles, opts.get("--summary"))
    print(__doc__.strip())
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
