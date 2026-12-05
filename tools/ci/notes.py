"""Заметки к выпуску GitHub любого набора — из паспорта (<код>/dataset.properties) и manifest.json full.

Запуск: python3 -X utf8 -I tools/ci/notes.py КОД ТЕГ ПАПКА_FULL > notes.md

Файл больше предела GitHub (2 ГиБ на файл выпуска) шаг выпуска выкладывает частями <файл>.001, <файл>.002, …;
заметки называют такие файлы и говорят, как их склеить. Архивы small и medium — рядом с ПАПКА_FULL.

Готовая база Postgres — дампы <тег>-small.dump и <тег>-medium.dump (pg_dump -Fc; делает и сверяет tools/pg-check.sh
с DUMP=…) — тоже рядом с ПАПКА_FULL: заметки дают их размер, sha256 файла (проверка скачивания; тождество набора —
по-прежнему sha256_tsv), версию pg_dump из заголовка дампа и рецепт восстановления. Дампов нет — раздела нет.
"""
import hashlib
import json
import os
import pathlib
import sys

if hasattr(sys.stdout, 'reconfigure'):
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent


def passport(code):
    """Паспорт: строки «ключ=значение», «#» — комментарий (как у tools/ci/passport.sh)."""
    out = {}
    for line in (ROOT / code / 'dataset.properties').read_text(encoding='utf-8').splitlines():
        if line and not line.startswith('#') and '=' in line:
            k, v = line.split('=', 1)
            out.setdefault(k, v)
    return out


def parts(path):
    """Части файла (<файл>.001, …), если сам файл выложен частями; иначе — пусто."""
    if path.exists():
        return []
    return sorted(q for q in path.parent.glob(path.name + '.[0-9][0-9][0-9]'))


def pieces(path):
    """Файл целиком или его части по порядку; нет ни того, ни другого — пусто."""
    return [path] if path.exists() else parts(path)


def dump_versions(path):
    """(pg_dump, сервер) из заголовка архива pg_dump в формате custom (ReadHead в pg_backup_archiver.c); не такой
    архив или версия архива до 1.10 (в заголовке нет версий) — None."""
    with open(path, 'rb') as f:
        head = f.read(8192)
    if head[:5] != b'PGDMP' or len(head) < 11:
        return None
    pos = 5
    vmaj, vmin = head[pos], head[pos + 1]
    pos += 2
    vrev = 0
    if vmaj > 1 or (vmaj == 1 and vmin > 0):
        vrev = head[pos]
        pos += 1
    ver = (vmaj, vmin, vrev)
    int_size = head[pos]
    pos += 1
    if ver >= (1, 7, 0):
        pos += 1  # размер смещения
    if head[pos] != 1:  # формат: 1 — custom
        return None
    pos += 1

    def read_int():
        nonlocal pos
        sign = head[pos] if ver > (1, 0, 0) else 0
        pos += 1 if ver > (1, 0, 0) else 0
        value = int.from_bytes(head[pos:pos + int_size], 'little')
        pos += int_size
        return -value if sign else value

    def read_str():
        nonlocal pos
        n = read_int()
        if n < 0:
            return None
        text = head[pos:pos + n].decode('utf-8', 'replace')
        pos += n
        return text

    if ver < (1, 10, 0):
        return None
    if ver >= (1, 15, 0):
        pos += 1  # алгоритм сжатия
    else:
        read_int()  # уровень сжатия
    for _ in range(7):  # время создания: секунды … признак летнего времени
        read_int()
    read_str()  # имя базы
    try:
        server = read_str()
        dump = read_str()
    except IndexError:
        return None
    if not dump or not server:
        return None
    return dump.split()[0], server.split()[0]


def describe_dump(path):
    """(байт, sha256 файла, версия pg_dump) дампа — целого или частями (сумма — склеенного файла)."""
    ps = pieces(path)
    sha, size = hashlib.sha256(), 0
    for q in ps:
        size += q.stat().st_size
        with open(q, 'rb') as f:
            for chunk in iter(lambda: f.read(1 << 20), b''):
                sha.update(chunk)
    versions = dump_versions(ps[0])
    return size, sha.hexdigest(), versions[0] if versions else None


def human(n):
    """Байты — «5,5 МБ», «1,23 ГБ»."""
    return (f"{n / 1e9:.2f}".replace('.', ',') + ' ГБ') if n >= 1e9 else (f"{n / 1e6:.1f}".replace('.', ',') + ' МБ')


def dump_section(code, tag, where, profiles):
    """Раздел «Готовая база Postgres»: дампы профилей, что лежат в where; нет ни одного — пусто."""
    found = [(prof, f"{tag}-{prof}.dump") for prof in profiles if pieces(where / f"{tag}-{prof}.dump")]
    if not found:
        return []
    repo = os.environ.get('GITHUB_REPOSITORY') or 'Hammerhall/hammerhall-data'
    out = ['**Готовая база Postgres** — дамп `pg_dump` рядом с архивом профиля (формат custom, сжатие gzip,',
           '`--no-owner --no-privileges`; таблицы с комментариями, ограничения и индексы — в схеме `public`). `full` — без',
           'дампа: для него TSV и загрузчик. CI восстановил каждый дамп в чистую базу и сверил с базой, загруженной из TSV.',
           '']
    for k, (prof, name) in enumerate(found):
        size, sha, version = describe_dump(where / name)
        made = f", `pg_dump` {version}" if version else ''
        out.append(f"* `{name}` — {human(size)}, sha256 `{sha}`{made}" + ('.' if k == len(found) - 1 else ';'))
    first = found[0][1]
    out += ['',
            'Через Docker (Linux, macOS, Git Bash; дамп — через stdin, путь в аргументах `docker exec` Git Bash портит):',
            '',
            '```bash',
            f"curl -fLO https://github.com/{repo}/releases/download/{tag}/{first}",
            f"docker run -d --name hh-{code} -p 5432:5432 -e POSTGRES_PASSWORD=hh -e POSTGRES_DB={code} "
            f"-e POSTGRES_INITDB_ARGS=--locale=C.UTF-8 postgres:16",
            f"until docker exec hh-{code} pg_isready -qh 127.0.0.1; do sleep 1; done; "
            f"docker exec -i hh-{code} pg_restore -U postgres -d {code} --no-owner --exit-on-error < {first} "
            f"&& docker exec hh-{code} psql -U postgres -d {code} -c ANALYZE",
            '```',
            '',
            'Свой Postgres 16 и новее (Windows, Git Bash — `PATH="/c/Program Files/PostgreSQL/<версия>/bin:$PATH"` и',
            '`-U postgres` у команд):',
            '',
            '```bash',
            f"createdb {code}",
            f"pg_restore -d {code} --no-owner --exit-on-error -j 4 {first} && psql -d {code} -c ANALYZE",
            '```',
            '',
            '`pg_restore` — той же версии, что сервер, 16 и новее; после восстановления — `ANALYZE` (статистик в дампе нет).',
            'Байты дампа от сборки к сборке разные; sha256 выше — проверка скачивания, тождество набора — `sha256_tsv`.',
            '']
    return out


def main(argv):
    if len(argv) != 4:
        print(__doc__)
        return 2
    code, tag, full = argv[1], argv[2], pathlib.Path(argv[3])
    p = passport(code)
    m = json.loads((full / 'manifest.json').read_text(encoding='utf-8'))
    rows = f"{sum(f['rows'] for f in m['files']):,}".replace(',', ' ')
    total = sum(f['bytes'] for f in m['files'])
    size = (f"{total / 1e9:.2f}".replace('.', ',') + ' ГБ') if total >= 1e8 else (f"{total / 1e6:.1f}".replace('.', ',') + ' МБ')
    print(f"{p['title']} — {p['summary']}, `{m['version']}`.")
    print()
    print(f"* `full`: {len(m['files'])} таблиц, {rows} строк, {size} сжатого (файлы `*.tsv.gz` ниже);")
    split = [(f['name'], len(parts(full / f['name']))) for f in m['files'] if parts(full / f['name'])]
    # что такое профиль у набора — profile.<профиль> в паспорте; нет — масштаб, как у генераторов
    profiles = [prof for prof in ('small', 'medium') if prof in p.get('profiles', 'small full').split()]
    for prof, scale in (('small', 'масштаб 1 %'), ('medium', 'масштаб 10 %')):
        if prof in profiles:
            tar = f"{tag}-{prof}.tar"
            dump = f"{tag}-{prof}.dump"
            ready = f", готовая база Postgres — `{dump}`" if pieces(full.parent / dump) else ''
            print(f"* `{prof}` ({p.get('profile.' + prof, scale)}) — архив `{tar}`{ready};")
            for name in (tar, dump):
                if parts(full.parent / name):
                    split.append((name, len(parts(full.parent / name))))
    print(f"* seed `{m['seed']}`, генератор `{m['generator']}`; период {m['period']['from']} … {m['period']['to']}.")
    print()
    if split:
        names = ', '.join(f"`{n}` ({k} части)" if 1 < k < 5 else f"`{n}` ({k} частей)" for n, k in split)
        first = split[0][0]
        print(f"**Частями** — файлы больше 1900 МиБ (предел GitHub — 2 ГиБ на файл выпуска): {names}. Таблица целая, частями")
        same = "тот же sha256" + ("; у дампа — sha256 ниже" if any(n.endswith('.dump') for n, _ in split) else '')
        print(f"лежит только файл: склейте части по порядку — получится ровно файл из `manifest.json` ({same}):")
        print()
        print("```bash")
        print(f"cat {first}.??? > {first}")
        print("```")
        print()
        print(f"Windows: `copy /b {first}.001 + {first}.002 {first}` (частей больше — все через `+`) или 7-Zip,")
        print("«Объединить файлы» на `.001`. Проверка ниже — после склейки.")
        print()
    for line in dump_section(code, tag, full.parent, profiles):
        print(line)
    print("Тождество выпуска — содержимое: число строк и `sha256_tsv` (sha256 разжатого TSV) каждой таблицы.")
    print("Проверка скачанного: `python3 -X utf8 -I tools/check_data.py ПАПКА` из репозитория на этом теге")
    print(f"(Windows: `py -3 -X utf8 -I tools\\check_data.py ПАПКА`). Состав — `SOURCE.md`, лицензия — {p['license']}.")
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
