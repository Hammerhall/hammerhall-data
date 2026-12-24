#!/usr/bin/env python3
"""Паспорт общей базы мира world/world.properties — проверка и запись (только стандартная библиотека).

    python3 -X utf8 -I tools/world_passport.py                     — проверка по репозиторию, без сети
    python3 -X utf8 -I tools/world_passport.py --manifests DIR     — и манифесты двенадцати выпусков: DIR/<код>/manifest.json
                                                                     (так их кладёт bash tools/ci/inputs.sh world DIR)
    python3 -X utf8 -I tools/world_passport.py --slice FILE [--slice FILE] [--slice-tag ТЕГ]
                                                                   — и slice.json профилей снимка среза: жребий, доля,
                                                                     усиление и входы (sha256 манифестов и sha256_tsv
                                                                     таблиц full) — как в паспорте; sha256 файла — если
                                                                     паспорт закрепил этот снимок (ТЕГ — его тег)
    python3 -X utf8 -I tools/world_passport.py --strict            — для тега world-db-v*: снимок среза и опись связей
                                                                     закреплены (не пусто), файл описи есть; ожидания
                                                                     world/expected/{small,medium}/ на месте и про эти
                                                                     же таблицы и связи
    python3 -X utf8 -I tools/world_passport.py --write [--manifests DIR]
                                                   [--slice-release ТЕГ --slice-small СУММА --slice-medium СУММА]
                                                                   — переписать паспорт: входы — из манифестов (без DIR —
                                                                     прежние), таблицы full — из <код>/expected/, опись —
                                                                     sha256 нынешнего world/links.csv (если он есть)
    python3 -X utf8 -I tools/world_passport.py --get КЛЮЧ          — значение ключа (пусто — ключа нет)

Паспорт — как у наборов: строки «ключ=значение», «#» — комментарий. Входы базы — двенадцать выпусков (manifest.json и
его sha256) в порядке загрузки — порядке графа входов (tools/graph.py); таблицы full — full.<код>.<таблица>=sha256_tsv
(sha256 разжатого TSV), те же, что в manifest.json выпуска и в <код>/expected/<код>-data-v1-full.json. Тождество базы —
паспорт: байты дампа от сборки к сборке разные. Текст паспорта — ровно как пишет --write (порядок ключей, комментарии):
правка значения руками его не ломает, лишний или пропавший ключ — ошибка. Код 0 — в порядке, 1 — замечания.
"""
import csv
import datetime
import hashlib
import json
import re
import sys
import textwrap
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(Path(__file__).resolve().parent))
import graph  # noqa: E402  (соседний модуль tools/: граф входов и чтение паспортов)

PASSPORT = "world/world.properties"
HEX = re.compile(r"[0-9a-f]{64}")
SLICE_TAG = re.compile(r"world-slice-([0-9]{8})")
# ожидания профиля world/expected/<профиль>/ — их сверяет у тега базы tools/ci/world-load.sh
EXPECTED = ("tables.txt", "links.txt", "rows.txt", "pg-check.txt")

HEAD = """\
# Паспорт общей базы мира: двенадцать наборов в одной базе Postgres (схема на набор) и снимок среза мира, из которого
# строки её дампов. Читают CI (.github/workflows/world.yml, tools/ci/), загрузчик world/load-world.sh, проверка
# tools/world_passport.py и граф входов tools/graph.py (база — его лист). Формат — как у паспортов наборов: строки
# «ключ=значение» без пробелов вокруг «=», «#» — комментарий. Текст — как пишет tools/world_passport.py --write.
"""

# (ключ, комментарий над ним или None) — порядок и комментарии раздела настроек
SETTINGS = [
    ("code", None),
    ("title", None),
    ("summary", None),
    ("version", "версия базы — она же тег выпуска (world-db-vN)"),
    ("license", None),
    ("release.environment", "окружение GitHub для выпуска базы и снимка среза: правила тегов world-db-v* и world-slice-* "
                            "и обязательное одобрение"),
    ("tool", "инструмент базы — tools/world_db.py (его TOOL): версия"),
    ("links.file", "опись связей наборов (папка world/) и sha256 файла: другая опись — другая база"),
    ("links.sha256", None),
    ("profiles", "дампы базы: строки — срез мира, вырезка из full двенадцати выпусков по людям; у full дампа нет"),
    ("profile.small", None),
    ("profile.medium", None),
    ("slice.seed", "срез: жребий человека — unit(seed, «sup.profile», наименьший id его записи) < доля × усиление; "
                   "усиление — у людей нескольких брендов"),
    ("slice.share.small", None),
    ("slice.share.medium", None),
    ("slice.boost", None),
    ("medium.single_copy_gb", "medium в CI: база больше стольких ГБ — две базы рядом не держим (восстановленную сверяют с "
                              "описанием и отпечатками загруженной из файла)"),
    ("slice.release", "снимок среза — выпуск world-slice-<ГГГГММДД> этого репозитория и sha256 файлов slice.json его "
                      "профилей (в выпуске — world-small.slice.json, world-medium.slice.json); пусто — снимка ещё нет"),
    ("slice.small.sha256", None),
    ("slice.medium.sha256", None),
]
SETTING_KEYS = [k for k, _ in SETTINGS]

INPUTS_NOTE = """\
# Входы — двенадцать выпусков в порядке загрузки (порядок графа входов): manifest.json выпуска и sha256 файла
"""
FULL_NOTE = """\
# Таблицы full двенадцати выпусков — full.<код>.<таблица>=sha256_tsv (sha256 разжатого TSV): те же, что в manifest.json
# выпуска и в <код>/expected/<код>-data-v1-full.json; на них же ссылается slice.json снимка среза (его входы)
"""


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read(path):
    """(ключи по порядку → значения, замечания) — как graph.read_passport, но с именем файла от корня."""
    props, problems = graph.read_passport(path)
    return props, [p.replace(f"{path.parent.name}/{path.name}", PASSPORT, 1) for p in problems]


def datasets(root):
    """Наборы репозитория (tools/graph.py) и порядок загрузки — порядок графа; круг — None."""
    ds, problems = graph.load(root)
    g = graph.Graph(ds)
    return g, problems + g.problems


def expected_full(root, d):
    """Таблицы full набора из <код>/expected/<версия>-full.json: [(таблица, sha256_tsv)] по порядку файла; нет — None."""
    p = root / d.folder / "expected" / f"{d.version}-full.json"
    if not p.is_file():
        return None
    e = json.loads(p.read_text(encoding="utf-8"))
    return [(f.get("table") or re.sub(r"\.tsv\.gz$", "", f["name"]), f["sha256_tsv"]) for f in e["files"]]


def render(props, order, fulls):
    """Текст паспорта: настройки (props), входы по order, таблицы full (fulls: код → [(таблица, сумма)])."""
    out = [HEAD]
    for k, note in SETTINGS:
        if note:
            out.append("")
            out += textwrap.wrap(note, width=118, initial_indent="# ", subsequent_indent="# ", break_on_hyphens=False)
        out.append(f"{k}={props.get(k, '')}")
    out += ["", INPUTS_NOTE.rstrip("\n"), "inputs=" + " ".join(order)]
    for c in order:
        out += [f"input.{c}.file={props.get(f'input.{c}.file', 'manifest.json')}",
                f"input.{c}.release={props.get(f'input.{c}.release', '')}",
                f"input.{c}.sha256={props.get(f'input.{c}.sha256', '')}"]
    out += ["", FULL_NOTE.rstrip("\n")]
    for c in order:
        for t, s in fulls.get(c, []):
            out.append(f"full.{c}.{t}={s}")
    text = "\n".join(out)
    return re.sub(r"\n{3,}", "\n\n", text).replace(HEAD + "\n\n", HEAD + "\n") + "\n"


def full_from_props(props, order):
    """Таблицы full паспорта по наборам, в порядке строк паспорта."""
    out = {c: [] for c in order}
    for k, v in props.items():
        m = re.fullmatch(r"full\.([a-z][a-z0-9]*)\.([A-Za-z0-9_]+)", k)
        if m and m.group(1) in out:
            out[m.group(1)].append((m.group(2), v))
    return out


def tool_version(root):
    """Версия инструмента из tools/world_db.py (TOOL = "world_db.py X.Y.Z"); нет файла или строки — None."""
    p = root / "tools" / "world_db.py"
    if not p.is_file():
        return None
    m = re.search(r'^TOOL\s*=\s*["\']([^"\']+)["\']', p.read_text(encoding="utf-8"), re.M)
    return m.group(1) if m else None


def number(v, kind):
    try:
        return kind(v)
    except (TypeError, ValueError):
        return None


class Check:
    def __init__(self, root, strict=False):
        self.root, self.strict = root, strict
        self.problems, self.notes = [], []
        self.path = root / PASSPORT
        self.props, pr = read(self.path) if self.path.is_file() else ({}, [f"нет {PASSPORT}"])
        self.problems += pr
        self.graph, gp = datasets(root)
        self.problems += gp
        self.order = self.graph.order() or []

    def bad(self, text):
        self.problems.append(f"{PASSPORT}: {text}")

    def warn(self, text):
        (self.problems if self.strict else self.notes).append(f"{PASSPORT}: {text}")

    def settings(self):
        p = self.props
        if p.get("code") != "world":
            self.bad(f"code={p.get('code', '')} — нужно world")
        if not re.fullmatch(r"world-db-v[1-9][0-9]*", p.get("version", "")):
            self.bad(f"version={p.get('version', '')} — нужно world-db-v<N>")
        if p.get("release.environment") != "world-db-release":
            self.bad(f"release.environment={p.get('release.environment', '')} — нужно world-db-release")
        for k in ("title", "summary", "license", "profile.small", "profile.medium"):
            if not p.get(k):
                self.bad(f"{k} — пусто")
        if not re.fullmatch(r"world_db\.py [0-9]+\.[0-9]+\.[0-9]+", p.get("tool", "")):
            self.bad(f"tool={p.get('tool', '')} — нужно «world_db.py X.Y.Z»")
        have = tool_version(self.root)
        if have is not None and have != p.get("tool"):
            self.bad(f"tool={p.get('tool')}, а tools/world_db.py — {have}")
        if p.get("profiles") != "small medium":
            self.bad(f"profiles={p.get('profiles', '')} — нужно «small medium» (full — без дампа, загрузчиком)")
        seed = number(p.get("slice.seed"), int)
        small, medium = number(p.get("slice.share.small"), float), number(p.get("slice.share.medium"), float)
        boost, gb = number(p.get("slice.boost"), int), number(p.get("medium.single_copy_gb"), int)
        if seed is None or seed <= 0:
            self.bad(f"slice.seed={p.get('slice.seed', '')} — нужно целое больше 0")
        if small is None or medium is None or not 0 < small < medium < 1:
            self.bad(f"slice.share.small={p.get('slice.share.small', '')}, slice.share.medium="
                     f"{p.get('slice.share.medium', '')} — нужно 0 < small < medium < 1 (срезы вложены)")
        if boost is None or boost < 1:
            self.bad(f"slice.boost={p.get('slice.boost', '')} — нужно целое от 1")
        if gb is None or gb < 1:
            self.bad(f"medium.single_copy_gb={p.get('medium.single_copy_gb', '')} — нужно целое от 1")
        # опись связей
        lf, ls = p.get("links.file", ""), p.get("links.sha256", "")
        if not re.fullmatch(r"[A-Za-z0-9._-]+\.csv", lf):
            self.bad(f"links.file={lf} — нужно имя файла .csv в world/")
        elif not (self.root / "world" / lf).is_file():
            (self.bad if ls else self.warn)(f"нет world/{lf} (опись связей)")
        elif not ls:
            self.warn(f"links.sha256 пусто — опись world/{lf} не закреплена (--write впишет её сумму)")
        elif not HEX.fullmatch(ls):
            self.bad(f"links.sha256={ls} — нужна sha256 (64 знака 0-9a-f)")
        elif sha256_file(self.root / "world" / lf) != ls:
            self.bad(f"links.sha256 — не сумма world/{lf} ({sha256_file(self.root / 'world' / lf)}): опись правили — "
                     f"tools/world_passport.py --write")
        # снимок среза
        sr = p.get("slice.release", "")
        sums = [p.get(f"slice.{q}.sha256", "") for q in ("small", "medium")]
        if any(bool(sr) != bool(x) for x in sums):
            self.bad("slice.release, slice.small.sha256 и slice.medium.sha256 — все пусто или все заполнены")
        if sr:
            m = SLICE_TAG.fullmatch(sr)
            if not m:
                self.bad(f"slice.release={sr} — нужно world-slice-<ГГГГММДД>")
            else:
                try:
                    datetime.datetime.strptime(m.group(1), "%Y%m%d")
                except ValueError:
                    self.bad(f"slice.release={sr}: даты {m.group(1)} нет в календаре")
        for q, x in zip(("small", "medium"), sums):
            if x and not HEX.fullmatch(x):
                self.bad(f"slice.{q}.sha256={x} — нужна sha256 (64 знака 0-9a-f)")
        if not sr:
            self.warn("снимка среза нет (slice.release пусто) — для выпуска world-db-v* он нужен")

    def inputs(self):
        p, g = self.props, self.graph
        names = p.get("inputs", "").split()
        if not self.order:
            return
        if names != self.order:
            self.bad("inputs=" + " ".join(names) + " — нужны все наборы репозитория в порядке графа входов: "
                     + " ".join(self.order))
        for c in names:
            d = g.datasets.get(c)
            if d is None:
                continue
            if p.get(f"input.{c}.file") != "manifest.json":
                self.bad(f"input.{c}.file={p.get(f'input.{c}.file', '')} — нужно manifest.json")
            if p.get(f"input.{c}.release") != d.version:
                self.bad(f"input.{c}.release={p.get(f'input.{c}.release', '')}, а версия набора — {d.version}")
            s = p.get(f"input.{c}.sha256", "")
            if not HEX.fullmatch(s) or set(s) == {"0"}:
                self.bad(f"input.{c}.sha256={s} — нужна sha256 файла manifest.json выпуска")
        # таблицы full — как в ожиданиях наборов
        have = full_from_props(p, self.order)
        for c in self.order:
            want = expected_full(self.root, g.datasets[c])
            if want is None:
                self.bad(f"нет ожиданий full набора {c}: {c}/expected/{g.datasets[c].version}-full.json")
                continue
            w, h = dict(want), dict(have.get(c, []))
            miss, extra = sorted(set(w) - set(h)), sorted(set(h) - set(w))
            diff = sorted(t for t in set(w) & set(h) if w[t] != h[t])
            if miss:
                self.bad(f"full.{c}: нет таблиц {', '.join(miss[:8])}{' …' if len(miss) > 8 else ''} "
                         f"(в ожиданиях — {len(w)})")
            if extra:
                self.bad(f"full.{c}: лишние таблицы {', '.join(extra[:8])} — их нет в {c}/expected/")
            if diff:
                self.bad(f"full.{c}: sha256_tsv не как в {c}/expected/ у {', '.join(diff[:8])}"
                         f"{' …' if len(diff) > 8 else ''}")

    def expected(self):
        """Ожидания базы world/expected/<профиль>/ (tools/ci/world-load.sh; у тега базы обязательны): файлы есть, таблицы
        — все таблицы full паспорта, связи — все связи описи. Без них тег упал бы через час, в конце загрузки medium."""
        tables = {f"{c}.{t}" for c, ts in full_from_props(self.props, self.order).items() for t, _ in ts}
        lf = self.root / "world" / self.props.get("links.file", "links.csv")
        links = set()
        if lf.is_file():
            with open(lf, encoding="utf-8", newline="") as f:
                links = {r[0] for r in csv.reader(f) if r} - {"id"}
        for prof in ("small", "medium"):
            d = self.root / "world" / "expected" / prof
            miss = [n for n in EXPECTED if not (d / n).is_file() or not (d / n).stat().st_size]
            if miss:
                self.warn(f"ожиданий world/expected/{prof}/ нет: {', '.join(miss)} — для выпуска world-db-v* они нужны "
                          f"(артефакт world-expected-{prof} ручного запуска CI world)")
                continue

            def rows(name):
                return [x.split("\t") for x in (d / name).read_text(encoding="utf-8").splitlines() if x]
            for name, have, want in (("tables.txt", {".".join(x[:2]) for x in rows("tables.txt")}, tables),
                                     ("rows.txt", {x[0] for x in rows("rows.txt")} & tables, tables),
                                     ("links.txt", {x[0] for x in rows("links.txt")}, links)):
                if have != want:
                    bad = sorted(have ^ want)
                    self.warn(f"world/expected/{prof}/{name} — не от этих выпусков и описи: расходится {len(bad)} "
                              f"({', '.join(bad[:4])}{' …' if len(bad) > 4 else ''})")

    def keys(self):
        known = set(SETTING_KEYS) | {"inputs"}
        for c in self.props.get("inputs", "").split():
            known |= {f"input.{c}.file", f"input.{c}.release", f"input.{c}.sha256"}
        codes = set(self.order)
        for k in self.props:
            if k in known:
                continue
            m = re.fullmatch(r"full\.([a-z][a-z0-9]*)\.[A-Za-z0-9_]+", k)
            if m and m.group(1) in codes:
                continue
            self.bad(f"ключ {k} — неизвестен (опечатка?)")
        for k in SETTING_KEYS:
            if k not in self.props:
                self.bad(f"нет ключа {k}")

    def canonical(self):
        if self.problems or not self.path.is_file():
            return
        text = self.path.read_text(encoding="utf-8")
        if "\r" in text:
            self.bad("переводы строк — CRLF; нужно LF (.gitattributes)")
            text = text.replace("\r\n", "\n")
        want = render(self.props, self.order, full_from_props(self.props, self.order))
        if text != want:
            a, b = text.splitlines(), want.splitlines()
            n = next((i for i, (x, y) in enumerate(zip(a, b)) if x != y), min(len(a), len(b)))
            self.bad(f"текст — не как пишет --write (строка {n + 1}: «{(a[n] if n < len(a) else '')[:60]}», ждали "
                     f"«{(b[n] if n < len(b) else '')[:60]}») — tools/world_passport.py --write")

    def manifests(self, folder):
        """Манифесты двенадцати выпусков: sha256 файла = паспорту, версия, профиль full, таблицы и суммы = full.*."""
        have = full_from_props(self.props, self.order)
        for c in self.order:
            f = folder / c / "manifest.json"
            if not f.is_file():
                self.problems.append(f"нет {f} (bash tools/ci/inputs.sh world {folder})")
                continue
            s = sha256_file(f)
            if s != self.props.get(f"input.{c}.sha256"):
                self.problems.append(f"выпуск {c}: sha256 manifest.json {s}, в паспорте {self.props.get(f'input.{c}.sha256')}")
            m = json.loads(f.read_text(encoding="utf-8"))
            if m.get("version") != self.props.get(f"input.{c}.release") or m.get("profile", "full") != "full":
                self.problems.append(f"выпуск {c}: в manifest.json version={m.get('version')}, profile={m.get('profile')}")
            mf = {x.get("table") or re.sub(r"\.tsv\.gz$", "", x["name"]): x.get("sha256_tsv") for x in m.get("files", [])}
            if mf != dict(have.get(c, [])):
                bad = sorted(set(mf.items()) ^ set(have.get(c, [])))
                self.problems.append(f"выпуск {c}: таблицы manifest.json не как full.{c} паспорта "
                                     f"({len(bad)} расхождений: {', '.join(sorted({t for t, _ in bad})[:6])})")

    def slice_json(self, path, tag=None):
        """slice.json профиля снимка: sha256 файла (если паспорт закрепил этот снимок), профиль, жребий, доля,
        усиление и входы — по набору выпуск, sha256 manifest.json и sha256_tsv таблиц full — как в паспорте."""
        p = self.props
        if not path.is_file():
            self.problems.append(f"нет {path}")
            return
        try:
            doc = json.loads(path.read_text(encoding="utf-8"))
        except ValueError as e:
            self.problems.append(f"{path.name} — не JSON: {e}")
            return
        f = slice_facts(doc)
        prof = f["profile"]
        if prof not in ("small", "medium"):
            self.problems.append(f"{path.name}: profile={doc.get('profile')} — нужно world-small или world-medium")
            return
        s = sha256_file(path)
        pinned = p.get("slice.release", "")
        if pinned and (tag is None or tag == pinned):
            if s != p.get(f"slice.{prof}.sha256"):
                self.problems.append(f"{path.name} (world-{prof}): sha256 {s}, в паспорте ({pinned}) "
                                     f"{p.get(f'slice.{prof}.sha256')} — не тот снимок")
        else:
            self.notes.append(f"{path.name} (world-{prof}, {tag or 'снимок'}) в паспорте не закреплён — sha256 {s}"
                              + (f"; закреплён {pinned}" if pinned else ""))
        for k, want, have in (("seed", number(p.get("slice.seed"), int), f["seed"]),
                              ("усиление", number(p.get("slice.boost"), int), f["boost"]),
                              (f"доля {prof}", number(p.get(f"slice.share.{prof}"), float), f["share"])):
            if have is None or want is None or abs(float(have) - float(want)) > 1e-12:
                self.problems.append(f"{path.name}: {k} {have}, в паспорте {want}")
        want = {}
        for c, ts in full_from_props(p, self.order).items():
            want[c] = (p.get(f"input.{c}.release"), p.get(f"input.{c}.sha256"), dict(ts))
        have = f["inputs"]
        for c in sorted(set(want) | set(have), key=lambda x: (self.order + sorted(have)).index(x)):
            if c not in have:
                self.problems.append(f"{path.name}: входа {c} нет")
                continue
            if c not in want:
                self.problems.append(f"{path.name}: вход {c} — такого набора в паспорте нет")
                continue
            (wv, wm, wt), (hv, hm, ht) = want[c], have[c]
            if hv != wv or (hm is not None and hm != wm):
                self.problems.append(f"{path.name}: вход {c} — {hv}, manifest.json {hm}; в паспорте {wv}, {wm}")
            if ht != wt:
                bad = sorted(t for t in set(wt) | set(ht) if wt.get(t) != ht.get(t))
                self.problems.append(f"{path.name}: вход {c} — sha256_tsv таблиц full не как в паспорте: "
                                     f"{', '.join(bad[:6])}{' …' if len(bad) > 6 else ''} ({len(bad)})")


def _items(x, key):
    """Список объектов или словарь «имя → объект» — как пары (имя, объект)."""
    if isinstance(x, dict):
        return [(k, v) for k, v in x.items() if isinstance(v, dict)]
    return [(v.get(key) if isinstance(v, dict) else None, v) for v in (x or []) if isinstance(v, dict)]


def slice_facts(doc):
    """Что паспорт сверяет в slice.json профиля (формат инструмента среза): profile (world-small | world-medium), seed,
    weight (усиление людей нескольких брендов), share (доля), inputs — по набору (словарь по коду или список с code):
    version, manifest_sha256, tables — по таблице (словарь по имени или список с table/name) rows и sha256_tsv full."""
    prof = str(doc.get("profile") or "")
    inputs = {}
    for code, d in _items(doc.get("inputs"), "code"):
        version = d.get("version") or d.get("release")
        code = code or (version or "").split("-data-v")[0]
        tables = {}
        for name, t in _items(d.get("tables"), "table"):
            name = name or t.get("name") or ""
            tables[re.sub(r"\.tsv\.gz$", "", name)] = t.get("sha256_tsv")
        inputs[code] = (version, d.get("manifest_sha256"), tables)
    return {"profile": prof[len("world-"):] if prof.startswith("world-") else prof, "seed": doc.get("seed"),
            "boost": doc.get("weight", doc.get("boost")), "share": doc.get("share"), "inputs": inputs,
            "version": doc.get("version"), "tool": doc.get("tool")}


def write(root, manifests=None, slice_release=None, slice_sha=None, out=sys.stdout):
    path = root / PASSPORT
    props = read(path)[0] if path.is_file() else {}
    g, problems = datasets(root)
    if problems:
        for p in problems:
            print("⛔ " + p, file=out)
        return 1
    order = g.order()
    unknown = [k for k in props if k not in SETTING_KEYS and k != "inputs"
               and not re.fullmatch(r"(input\.[a-z][a-z0-9]*\.(file|release|sha256)|full\.[a-z][a-z0-9]*\.[A-Za-z0-9_]+)", k)]
    if unknown:
        print(f"⛔ {PASSPORT}: неизвестные ключи {', '.join(unknown)} — поправь руками (--write их не переносит)", file=out)
        return 1
    fulls = {}
    for c in order:
        d = g.datasets[c]
        props[f"input.{c}.release"] = d.version
        props.setdefault(f"input.{c}.file", "manifest.json")
        if manifests:
            f = Path(manifests) / c / "manifest.json"
            if not f.is_file():
                print(f"⛔ нет {f}", file=out)
                return 1
            props[f"input.{c}.sha256"] = sha256_file(f)
        want = expected_full(root, d)
        if want is None:
            print(f"⛔ нет {c}/expected/{d.version}-full.json", file=out)
            return 1
        fulls[c] = want
    lf = props.get("links.file") or "links.csv"
    props["links.file"] = lf
    if (root / "world" / lf).is_file():
        props["links.sha256"] = sha256_file(root / "world" / lf)
    if slice_release is not None:
        props["slice.release"] = slice_release
        for q, x in zip(("small", "medium"), slice_sha or ("", "")):
            props[f"slice.{q}.sha256"] = x
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(render(props, order, fulls), encoding="utf-8", newline="\n")
    print(f"✅ {PASSPORT} переписан: входов {len(order)}, таблиц full {sum(len(v) for v in fulls.values())}", file=out)
    return 0


def main(argv, root=ROOT, out=sys.stdout):
    args, opts = list(argv), {}
    flags = {"--strict", "--write"}
    while args:
        a = args.pop(0)
        if a in flags:
            opts[a] = True
        elif a == "--slice" and args:
            opts.setdefault(a, []).append(args.pop(0))
        elif a in ("--manifests", "--slice-tag", "--slice-release", "--slice-small", "--slice-medium", "--get") and args:
            opts[a] = args.pop(0)
        else:
            print(__doc__.strip(), file=out)
            return 2
    if "--get" in opts:
        props = read(root / PASSPORT)[0] if (root / PASSPORT).is_file() else {}
        print(props.get(opts["--get"], ""), file=out)
        return 0
    if opts.get("--write"):
        sums = None
        if "--slice-release" in opts:
            sums = (opts.get("--slice-small", ""), opts.get("--slice-medium", ""))
        return write(root, opts.get("--manifests"), opts.get("--slice-release"), sums, out)
    c = Check(root, strict=bool(opts.get("--strict")))
    if c.props:
        c.settings()
        c.inputs()
        c.keys()
        c.canonical()
        c.expected()
    if "--manifests" in opts and not c.problems:
        c.manifests(Path(opts["--manifests"]))
    if "--slice" in opts and not c.problems:
        for f in opts["--slice"]:
            c.slice_json(Path(f), opts.get("--slice-tag"))
    for n in c.notes:
        print("⚠ " + n, file=out)
    if c.problems:
        for p in c.problems:
            print("⛔ " + p, file=out)
        return 1
    tables = sum(len(v) for v in full_from_props(c.props, c.order).values())
    print(f"✅ паспорт базы {c.props.get('version')}: входов {len(c.order)} (порядок графа), таблиц full {tables}"
          + (", манифесты выпусков — как в паспорте" if "--manifests" in opts else "")
          + (", slice.json — как в паспорте" if "--slice" in opts else "")
          + (f"; снимок среза {c.props['slice.release']}" if c.props.get("slice.release") else "; снимка среза нет"),
          file=out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
