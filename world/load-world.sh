#!/usr/bin/env bash
# Загрузчик общей базы мира world-db-v1: двенадцать наборов в одной базе Postgres, схема на набор (wld … hld), сверху —
# межсхемные ключи, мосты, mdm, slice и meta (world-links.sql). Один путь у CI и у пользователя: bash, curl, tar, gzip,
# awk, sha256sum (или shasum) и psql (Postgres 16+; для --check-only не нужен); Linux, macOS, Git Bash.
#
#   bash world/load-world.sh --profile small                   нынешние профили (small, medium) — терпимо
#   bash world/load-world.sh --profile full                    full всех наборов — строго (≈ 35 ГБ скачать, ≈ 400 ГБ)
#   bash world/load-world.sh --slice ПАПКА                     снимок среза мира — строго
#
# Подключение — как у psql: PGHOST, PGPORT, PGUSER, PGPASSWORD (база по умолчанию — world).
#
# Что делает, по шагам:
#   1. входы: у каждого набора — manifest.json выпуска full, его три файла DDL (schema-tables.sql, load-postgres.psql,
#      schema-constraints.sql) и строки: профиль (архив <выпуск>-<профиль>.tar), full (файлы выпуска; больше 1 900 МиБ —
#      частями .001, .002, … — склеиваются) или папка снимка среза. «Мир» — всегда full. Чего нет в --from и в кэше —
#      скачивается в кэш (--cache) со страницы выпуска.
#   2. сверка до базы: у каждого файла таблицы sha256 — как в manifest.json (другие байты gzip того же содержимого —
#      сверка по sha256_tsv разжатого); таблицы — те же, что в full; DDL — тот же, что у выпуска full; манифест full =
#      паспорту world.properties (input.<код>.sha256; строго — ещё sha256_tsv таблиц full = full.<код>.<таблица>); у
#      среза — строки и sha256_tsv = slice.json, поле world_slice манифеста — тот же full, slice.json — паспорту.
#   3. база: создаётся (есть — стоп; --replace — пересоздать); world-links.sql part=prepare; meta.start(режим, профиль);
#      у среза — meta.register_slice(slice.json).
#   4. по графу (wld → air → sto → auc → mov → gam → spt → bnk → crp → net → sup → hld): CREATE SCHEMA <код>; три файла
#      набора с search_path = <код>; строки каждой таблицы = manifest.json (count(*)); meta.register_release;
#      world-links.sql part=<код> — межсхемные ключи этой схемы.
#   5. члены среза (slice.slice_persons, slice.slice_records), world-links.sql part=world — мосты, mdm, итог отчёта
#      связей; ANALYZE; сводка: таблиц, строк, места на диске, время шагов.
#   Любая ошибка — стоп с кодом не 0 (psql ON_ERROR_STOP); база остаётся как есть — смотреть и пересоздавать.
#
# Режимы: строгий (full, срез) — ключи и отчёт связей по правилам описи, нехватка паспорта — стоп; терпимый (small,
# medium) — строки наборов между собой не связаны (у каждого профиля свой жребий, входы — full соседей), ключи — только
# на таблицы, равные full; транзакционные связи — «не связано» в meta.link_report; выпуска из терпимой базы нет.
#
# Параметры:
#   --profile small|medium|full   откуда строки: профиль выпусков наборов
#   --slice ПАПКА                 откуда строки: снимок среза (ПАПКА/slice.json, ПАПКА/<код>/ — папка в формате
#                                 профиля, ПАПКА/slice/slice_persons.tsv.gz и slice_records.tsv.gz)
#   --from ПАПКА                  готовые файлы выпусков вместо скачивания (можно несколько раз): ПАПКА/<код>/<профиль>/
#                                 (как распакованный архив профиля; full — ПАПКА/<код>/full/); только читается
#   --cache ПАПКА                 куда скачивать недостающее (по умолчанию ./world-cache): ПАПКА/<код>/<профиль>/
#   --offline                     ничего не скачивать: всё — в --from и кэше
#   --db ИМЯ                      база (по умолчанию world); --replace — удалить и создать заново, если есть
#   --links ФАЙЛ|none             world-links.sql (по умолчанию — рядом со скриптом; нет файла или none — только
#                                 схемы наборов: без meta, ключей, мостов, mdm)
#   --passport ФАЙЛ|none          паспорт базы world.properties (по умолчанию — рядом со скриптом)
#   --datasets "КОД КОД …"        наборы и порядок загрузки (по умолчанию — inputs= паспорта, без него — граф)
#   --maintenance-db ИМЯ          база для служебных запросов до создания своей (по умолчанию postgres)
#   --report ФАЙЛ                 сводку — ещё и в файл (Markdown)
#   --check-only                  только шаги 1–2: скачать и сверить, базу не трогать (без Postgres и psql)
# Переменные: WORLD_BASE_URL (по умолчанию https://github.com/<WORLD_REPO>/releases/download, WORLD_REPO —
#   Hammerhall/hammerhall-data; file:///… — для проверок без сети), WORLD_PART_BYTES (порог частей, 1 900 МиБ).
set -euo pipefail
export LC_ALL=C

SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOL="load-world.sh 1.0.0"
DEFAULT_DATASETS="wld air sto auc mov gam spt bnk crp net sup hld"
DDL_FILES="schema-tables.sql load-postgres.psql schema-constraints.sql"
REPO="${WORLD_REPO:-Hammerhall/hammerhall-data}"
BASE_URL="${WORLD_BASE_URL:-https://github.com/$REPO/releases/download}"
PART_BYTES="${WORLD_PART_BYTES:-$((1900 * 1024 * 1024))}"
JTAG='$hhj$'

PROFILE='' SLICE='' CACHE='./world-cache' OFFLINE=0 DB=world REPLACE=0 LINKS='' PASSPORT='' DATASETS='' MAINT=postgres
REPORT='' CHECK_ONLY=0
FROM=()

die() { echo "стоп: $*" >&2; exit 1; }
say() { echo "$*"; }
usage() { sed -n '2,/^set -euo/p' "${BASH_SOURCE[0]}" | sed '$d' | sed 's/^# \{0,1\}//'; exit 2; }

while [ $# -gt 0 ]; do
  case "$1" in
    --profile) PROFILE="${2:?}"; shift ;;
    --slice) SLICE="${2:?}"; shift ;;
    --from) FROM+=("${2:?}"); shift ;;
    --cache) CACHE="${2:?}"; shift ;;
    --offline) OFFLINE=1 ;;
    --db) DB="${2:?}"; shift ;;
    --replace) REPLACE=1 ;;
    --links) LINKS="${2:?}"; shift ;;
    --passport) PASSPORT="${2:?}"; shift ;;
    --datasets) DATASETS="${2:?}"; shift ;;
    --maintenance-db) MAINT="${2:?}"; shift ;;
    --report) REPORT="${2:?}"; shift ;;
    --check-only) CHECK_ONLY=1 ;;
    -h | --help) usage ;;
    *) echo "неизвестный параметр: $1" >&2; usage ;;
  esac
  shift
done

# ---------------------------------------------------------------- режим
if [ -n "$SLICE" ] && [ -n "$PROFILE" ]; then die "--slice и --profile вместе нельзя: строки — из одного места"; fi
case "$PROFILE" in
  small | medium) MODE=profile STRICT=0 ;;
  full) MODE=full STRICT=1 ;;
  '') [ -n "$SLICE" ] || die "откуда строки: --profile small|medium|full или --slice ПАПКА (--help)"
      MODE=slice STRICT=1
      SLICE="$(cd "$SLICE" 2>/dev/null && pwd)" || die "--slice: нет папки" ;;
  *) die "--profile: small, medium или full, а не «$PROFILE»" ;;
esac
[[ "$DB" =~ ^[a-z_][a-z0-9_]*$ ]] || die "--db: имя из строчных латинских букв, цифр и _"

# ---------------------------------------------------------------- инструменты
# утилиты — до любой сверки: без них проверка не должна молча проходить
for t in gzip awk sed sort diff cut tr wc head cat cp mv mkdir rm date; do
  command -v "$t" >/dev/null 2>&1 || die "нет $t в PATH"
done
[ "$CHECK_ONLY" = 1 ] || command -v psql >/dev/null 2>&1 || die "нет psql в PATH (Postgres 16+; --check-only — без него)"
[ "$OFFLINE" = 1 ] || command -v curl >/dev/null 2>&1 || die "нет curl в PATH (или --offline и готовые файлы в --from)"
if command -v sha256sum >/dev/null 2>&1; then sha_file() { sha256sum "$1" | cut -d' ' -f1; }; sha_in() { sha256sum | cut -d' ' -f1; }
elif command -v shasum >/dev/null 2>&1; then sha_file() { shasum -a 256 "$1" | cut -d' ' -f1; }; sha_in() { shasum -a 256 | cut -d' ' -f1; }
else die "нет sha256sum (или shasum) в PATH"; fi
size_of() { wc -c < "$1" | tr -d ' '; }
now() { date +%s; }

# psql без ~/.psqlrc, со стопом на ошибке; текст — UTF-8 (в Windows иначе — кодовая страница консоли); вывод — без \r
# (psql в Windows пишет CRLF)
export PGCLIENTENCODING=UTF8
q() { psql -X -q -v ON_ERROR_STOP=1 "$@"; }
qa() { psql -X -q -v ON_ERROR_STOP=1 -At -F $'\t' "$@" | tr -d '\r'; }

# ---------------------------------------------------------------- паспорт
if [ -z "$PASSPORT" ]; then
  PASSPORT="$SELF_DIR/world.properties"
  [ -f "$PASSPORT" ] || PASSPORT=none
fi
[ "$PASSPORT" = none ] || [ -f "$PASSPORT" ] || die "--passport $PASSPORT: нет файла"
pp() {  # pp КЛЮЧ — значение из паспорта (первое; нет — пусто)
  [ "$PASSPORT" = none ] && return 0
  sed -n "s/^$1=//p" "$PASSPORT" | tr -d '\r' | head -n 1
}
if [ -z "$DATASETS" ]; then DATASETS="$(pp inputs)"; fi
[ -n "$DATASETS" ] || DATASETS="$DEFAULT_DATASETS"
for c in $DATASETS; do [[ "$c" =~ ^[a-z][a-z0-9]*$ ]] || die "код набора «$c» — не строчные латинские буквы и цифры"; done
version_of() { local v; v="$(pp "input.$1.release")"; echo "${v:-$1-data-v1}"; }

if [ -z "$LINKS" ]; then LINKS="$SELF_DIR/world-links.sql"; [ -f "$LINKS" ] || LINKS=none; fi
[ "$LINKS" = none ] || [ -f "$LINKS" ] || die "--links $LINKS: нет файла"
[ "$LINKS" = none ] || LINKS="$(cd "$(dirname "$LINKS")" && pwd)/$(basename "$LINKS")"
mkdir -p "$CACHE"
CACHE="$(cd "$CACHE" && pwd)"
WORK="$CACHE/.run-$DB"
rm -rf "$WORK"; mkdir -p "$WORK"
T_START=$(now)
STEPS=''  # строки «шаг<TAB>секунды» для сводки
step_done() { STEPS="$STEPS$1"$'\t'"$2"$'\n'; }

MODE_TEXT="режим $MODE$([ "$MODE" != profile ] || echo " ($PROFILE)")"
say "общая база мира: $TOOL · база $DB · $MODE_TEXT$([ "$STRICT" = 1 ] && echo ' — строго' || echo ' — терпимо')"
say "наборы: $DATASETS"
say "world-links.sql: $([ "$LINKS" = none ] && echo 'нет — только схемы наборов' || echo "$LINKS")"
say "паспорт: $([ "$PASSPORT" = none ] && echo нет || echo "$PASSPORT")"

# ---------------------------------------------------------------- сервер (не нужен для --check-only)
if [ "$CHECK_ONLY" = 0 ]; then
  qa -d "$MAINT" -c "select 1" >/dev/null || die "Postgres не отвечает (PGHOST=${PGHOST:-}, PGPORT=${PGPORT:-}, база $MAINT)"
  SERVER_NUM="$(qa -d "$MAINT" -c "show server_version_num")"
  [ "$SERVER_NUM" -ge 160000 ] || die "нужен Postgres 16 или новее, сервер — $(qa -d "$MAINT" -c 'show server_version')"
  say "сервер: Postgres $(qa -d "$MAINT" -c 'show server_version')"
fi

# ---------------------------------------------------------------- JSON
# Разбор — своим awk (без сервера и без python: --check-only на машине без Postgres), строкой «путь<TAB>значение» на
# каждое значение: путь — ключи и номера элементов массивов через «/» (files/0/sha256, world_slice/profile); \uXXXX в
# строках не раскрывается (в манифестах ключи и суммы — ASCII). В базу JSON уходит литералом (json_sql) через stdin:
# без предела командной строки Windows.
JSON_AWK='
function fail(m) { printf "стоп: %s: JSON — %s (знак %d)\n", FILENAME, m, i > "/dev/stderr"; bad = 1; exit 2 }
function ws(   c) { while (i <= n) { c = substr(s, i, 1); if (c == " " || c == "\t" || c == "\n" || c == "\r") i++; else break } }
function str(   out, c, e) {
  i++; out = ""
  while (i <= n) {
    c = substr(s, i, 1)
    if (c == "\"") { i++; return out }
    if (c == "\\") {
      e = substr(s, i + 1, 1); i += 2
      if (e == "u") { out = out "\\u" substr(s, i, 4); i += 4 }
      else if (e == "n" || e == "t" || e == "r" || e == "b" || e == "f") out = out " "
      else out = out e
      continue
    }
    out = out c; i++
  }
  fail("строка не закрыта")
}
function val(path,   c, k, idx, b) {
  ws(); c = substr(s, i, 1)
  if (c == "{") {
    i++; ws(); if (substr(s, i, 1) == "}") { i++; return }
    while (1) {
      ws(); if (substr(s, i, 1) != "\"") fail("ждали ключ")
      k = str(); ws(); if (substr(s, i, 1) != ":") fail("ждали «:»")
      i++; val(path == "" ? k : path "/" k); if (bad) return
      ws(); c = substr(s, i, 1); i++
      if (c == "}") return
      if (c != ",") fail("ждали «,» или «}»")
    }
  }
  if (c == "[") {
    i++; ws(); if (substr(s, i, 1) == "]") { i++; return }
    idx = 0
    while (1) {
      val(path == "" ? idx : path "/" idx); if (bad) return
      idx++; ws(); c = substr(s, i, 1); i++
      if (c == "]") return
      if (c != ",") fail("ждали «,» или «]»")
    }
  }
  if (c == "\"") { print path "\t" str(); return }
  b = i
  while (i <= n && substr(s, i, 1) ~ /[-+.0-9eEtrufalsn]/) i++
  if (i == b) fail("не значение")
  print path "\t" substr(s, b, i - b)
}
BEGIN { RS = "\001" }
{ s = s $0 }
END { if (bad) exit 2; n = length(s); i = 1; val(""); if (bad) exit 2; ws(); if (i <= n) { fail("лишнее после конца") } }
'
json_flat() { awk "$JSON_AWK" "$1"; }  # json_flat ФАЙЛ → «путь<TAB>значение»
json_get() {  # json_get ФАЙЛ ПУТЬ — значение по пути (world_slice/profile); нет — пусто
  local flat
  flat="$(json_flat "$1")" || exit 1
  awk -F '\t' -v p="$2" '$1 == p { print substr($0, length(p) + 2); exit }' <<< "$flat"
}
json_has() {  # json_has ФАЙЛ КЛЮЧ — есть ли значение с путём КЛЮЧ или внутри него
  local flat
  flat="$(json_flat "$1")" || exit 1
  awk -F '\t' -v p="$2" '$1 == p || index($1, p "/") == 1 { f = 1; exit } END { exit !f }' <<< "$flat"
}
# manifest_files ФАЙЛ → строки «таблица<TAB>файл<TAB>строк<TAB>байт<TAB>sha256<TAB>sha256_tsv» в порядке манифеста
manifest_files() {
  local flat
  flat="$(json_flat "$1")" || exit 1
  awk -F '\t' '
    { m = split($1, p, "/") }
    p[1] == "files" && m == 3 { k = p[2] + 0; if (k > top) top = k; seen[k] = 1; v[k, p[3]] = substr($0, length($1) + 2) }
    END {
      for (k = 0; k <= top; k++) {
        if (!(k in seen)) continue
        t = v[k, "table"]; if (t == "") { t = v[k, "name"]; sub(/\.tsv\.gz$/, "", t) }
        print t "\t" v[k, "name"] "\t" v[k, "rows"] "\t" v[k, "bytes"] "\t" v[k, "sha256"] "\t" v[k, "sha256_tsv"]
      }
    }' <<< "$flat"
}
manifest_get() { json_get "$1" "$(printf '%s' "$2" | tr ',' '/')"; }  # manifest_get ФАЙЛ ПОЛЕ[,ПОЛЕ…]
# slice_tables ФАЙЛ → «код<TAB>таблица<TAB>строк<TAB>sha256_tsv» из datasets (объектом по коду или массивом с code;
# tables — объектом по таблице или массивом с table/name)
slice_tables() {
  local flat
  flat="$(json_flat "$1")" || exit 1
  awk -F '\t' '
    { m = split($1, p, "/"); x = substr($0, length($1) + 2) }
    p[1] == "datasets" && m == 3 && p[3] == "code" { code[p[2]] = x }
    p[1] == "datasets" && m == 5 && p[3] == "tables" {
      k = p[2] SUBSEP p[4]; ds[k] = p[2]; tb[k] = p[4]
      if (p[5] == "table") nt[k] = x
      if (p[5] == "name") nn[k] = x
      if (p[5] == "rows") r[k] = x
      if (p[5] == "sha256_tsv") h[k] = x
    }
    END {
      for (k in ds) {
        d = ds[k]; c = (d in code) ? code[d] : d
        t = (k in nt) ? nt[k] : ((k in nn) ? nn[k] : tb[k]); sub(/\.tsv\.gz$/, "", t)
        print c "\t" t "\t" r[k] "\t" h[k]
      }
    }' <<< "$flat" | LC_ALL=C sort
}
json_sql() {  # json_sql ФАЙЛ — текст файла литералом в долларовых кавычках (для функций meta.* в базе)
  local text
  text="$(cat "$1")"
  case "$text" in *'$hhj$'*) die "$1: в тексте есть $JTAG — так JSON не передать" ;; esac
  printf '%s%s%s' "$JTAG" "$text" "$JTAG"
}

# ---------------------------------------------------------------- файлы выпусков
fetch() {  # fetch АДРЕС ФАЙЛ — скачать (через .part); код 1 — нет такого файла
  [ "$OFFLINE" = 0 ] || die "нужен $2, а --offline: положите файлы в --from"
  mkdir -p "$(dirname "$2")"
  if curl -fsSL --retry 5 --retry-delay 3 -o "$2.part" "$1"; then mv "$2.part" "$2"; else rm -f "$2.part"; return 1; fi
}
# locate КОД ПРОФИЛЬ ФАЙЛ — путь к файлу выпуска: --from, затем кэш; нет — пусто
locate() {
  local r
  for r in ${FROM[@]+"${FROM[@]}"} "$CACHE"; do
    if [ -f "$r/$1/$2/$3" ]; then echo "$r/$1/$2/$3"; return 0; fi
  done
}
# release_file КОД ФАЙЛ — файл выпуска full (manifest.json, DDL): найти или скачать в кэш/<код>/full/
release_file() {
  local p
  p="$(locate "$1" full "$2")"
  if [ -z "$p" ]; then
    p="$CACHE/$1/full/$2"
    fetch "$BASE_URL/$(version_of "$1")/$2" "$p" || die "$(version_of "$1"): нет файла $2 в выпуске"
    say "  скачан $(version_of "$1")/$2" >&2
  fi
  echo "$p"
}
# rows_dir КОД — папка строк набора (с manifest.json и *.tsv.gz)
rows_dir() {
  local code="$1" prof="$PROFILE" r d tarf ver
  if [ "$MODE" = slice ]; then
    [ -f "$SLICE/$code/manifest.json" ] || die "срез: нет $SLICE/$code/manifest.json"
    echo "$SLICE/$code"; return 0
  fi
  [ "$code" = wld ] && prof=full   # «Мир» — всегда full: читатели берут его full во всех профилях
  for r in ${FROM[@]+"${FROM[@]}"} "$CACHE"; do
    if [ -f "$r/$code/$prof/manifest.json" ]; then
      # full в кэше может быть неполным (качали только манифест и DDL) — докачивается ниже
      if [ "$prof" != full ] || [ "$r" = "$CACHE" ] || [ -f "$r/$code/$prof/.complete" ] || full_complete "$r/$code/$prof"; then
        echo "$r/$code/$prof"; return 0
      fi
    fi
  done
  ver="$(version_of "$code")"
  d="$CACHE/$code/$prof"
  if [ "$prof" = full ]; then
    release_file "$code" manifest.json >/dev/null
    echo "$d"; return 0
  fi
  tarf="$CACHE/$code/$ver-$prof.tar"
  [ -f "$tarf" ] || fetch "$BASE_URL/$ver/$ver-$prof.tar" "$tarf" || die "$ver: нет архива $ver-$prof.tar в выпуске"
  rm -rf "$CACHE/$code/.x-$prof"; mkdir -p "$CACHE/$code/.x-$prof"
  tar -C "$CACHE/$code/.x-$prof" -xf "$tarf"
  [ -f "$CACHE/$code/.x-$prof/$ver-$prof/manifest.json" ] || die "$tarf: внутри нет $ver-$prof/manifest.json"
  rm -rf "$d"; mv "$CACHE/$code/.x-$prof/$ver-$prof" "$d"; rm -rf "$CACHE/$code/.x-$prof" "$tarf"
  say "  скачан и распакован $ver-$prof.tar" >&2
  echo "$d"
}
full_complete() {  # в папке full есть все файлы таблиц манифеста
  local t f list
  list="$(manifest_files "$1/manifest.json")" || return 1
  while IFS=$'\t' read -r t f _; do [ -f "$1/$f" ] || return 1; done <<< "$list"
}
# full_get ПАПКА КОД ФАЙЛ БАЙТ — файл таблицы full: целиком или частями .001… (больше WORLD_PART_BYTES), склеить
full_get() {
  local d="$1" code="$2" f="$3" bytes="$4" ver n i part
  ver="$(version_of "$code")"
  if [ -n "$bytes" ] && [ "$bytes" -gt "$PART_BYTES" ]; then
    n=$(( (bytes + PART_BYTES - 1) / PART_BYTES ))
    for i in $(seq 1 "$n"); do
      part="$f.$(printf '%03d' "$i")"
      [ -f "$d/$part" ] || fetch "$BASE_URL/$ver/$part" "$d/$part" || die "$ver: нет части $part"
    done
    cat "$d/$f".[0-9][0-9][0-9] > "$d/$f.part"
    rm -f "$d/$f".[0-9][0-9][0-9]
    mv "$d/$f.part" "$d/$f"
    say "  скачан $ver/$f ($n частей, склеен)"
  else
    fetch "$BASE_URL/$ver/$f" "$d/$f" || die "$ver: нет файла $f"
    say "  скачан $ver/$f"
  fi
}

# ---------------------------------------------------------------- шаги 1–2: входы и сверка
T0=$(now)
say ""
say "== входы и сверка"
SLICE_DOC=''
if [ "$MODE" = slice ]; then
  [ -f "$SLICE/slice.json" ] || die "срез: нет $SLICE/slice.json"
  SLICE_DOC="$SLICE/slice.json"
  sprof="$(manifest_get "$SLICE_DOC" profile)"
  case "$sprof" in world-small | world-medium) ;; *) die "slice.json: профиль «$sprof» — не world-small/world-medium" ;; esac
  want="$(pp "slice.${sprof#world-}.sha256")"
  if [ -n "$(pp slice.release)" ] && [ -n "$want" ]; then
    [ "$(sha_file "$SLICE_DOC")" = "$want" ] || die "slice.json — не тот, что в паспорте (slice.${sprof#world-}.sha256, снимок $(pp slice.release))"
    say "  slice.json: $sprof — как в паспорте (снимок $(pp slice.release))"
  else
    say "  slice.json: $sprof — снимка в паспорте нет (slice.release пуст): с паспортом не сверен"
  fi
fi
for code in $DATASETS; do
  ver="$(version_of "$code")"
  mfull="$(release_file "$code" manifest.json)"
  # манифест full — паспорту (input.<код>.sha256); строго — и sha256_tsv таблиц full (full.<код>.<таблица>)
  want="$(pp "input.$code.sha256")"
  if [ -n "$want" ]; then
    [ "$(sha_file "$mfull")" = "$want" ] || die "$code: manifest.json выпуска full — не тот, что в паспорте (sha256)"
  elif [ "$STRICT" = 1 ] && [ "$PASSPORT" != none ]; then
    die "$code: в паспорте нет input.$code.sha256 — строго нельзя"
  elif [ "$STRICT" = 1 ]; then
    die "строгий режим без паспорта world.properties (--passport ФАЙЛ)"
  fi
  [ "$(manifest_get "$mfull" version)" = "$ver" ] || die "$code: в manifest.json full версия не $ver"
  manifest_files "$mfull" > "$WORK/$code.full.tsv"
  if [ "$PASSPORT" != none ] && { [ "$STRICT" = 1 ] || awk -v p="full.$code." 'index($0, p) == 1 { f = 1; exit } END { exit !f }' "$PASSPORT"; }; then
    sed -n "s/^full\.$code\.\([a-z_][a-z0-9_]*\)=/\1\t/p" "$PASSPORT" | tr -d '\r' | LC_ALL=C sort > "$WORK/$code.pp.tsv"
    cut -f 1,6 "$WORK/$code.full.tsv" | LC_ALL=C sort > "$WORK/$code.fullsha.tsv"
    diff "$WORK/$code.pp.tsv" "$WORK/$code.fullsha.tsv" > "$WORK/$code.diff" \
      || die "$code: таблицы и sha256_tsv выпуска full — не как в паспорте (full.$code.*): $(head -n 4 "$WORK/$code.diff" | tr '\n' ' ')"
  fi
  rdir="$(rows_dir "$code")"
  echo "$rdir" > "$WORK/$code.dir"
  cp "$mfull" "$WORK/$code.manifest-full.json"
  manifest_files "$rdir/manifest.json" > "$WORK/$code.files.tsv"
  rver="$(manifest_get "$rdir/manifest.json" version)"
  rprof="$(manifest_get "$rdir/manifest.json" profile)"
  [ "$rver" = "$ver" ] || die "$code: в $rdir/manifest.json версия «$rver», ждали $ver"
  rprof="${rprof:-full}"  # у full профиля в манифесте может не быть: выпуск одним профилем
  case "$MODE" in
    profile) want="$PROFILE"; [ "$code" = wld ] && want=full ;;
    full) want=full ;;
    slice) want="$rprof"; case "$rprof" in world-small | world-medium) ;; *) [ "$code" = wld ] && [ "$rprof" = full ] \
             || die "$code: профиль среза «$rprof» — не world-small/world-medium (у wld — full)" ;; esac ;;
  esac
  [ "$rprof" = "$want" ] || die "$code: в $rdir/manifest.json профиль «$rprof», ждали $want"
  echo "$rprof" > "$WORK/$code.profile"
  if [ "$MODE" = slice ]; then  # поле среза в манифесте: вырезан из того самого full, профиль — тот же
    json_has "$rdir/manifest.json" world_slice || die "$code: в $rdir/manifest.json нет поля world_slice — это не манифест среза"
    [ "$(manifest_get "$rdir/manifest.json" world_slice,full_manifest_sha256)" = "$(sha_file "$mfull")" ] \
      || die "$code: world_slice.full_manifest_sha256 — не sha256 manifest.json выпуска full"
    wsp="$(manifest_get "$rdir/manifest.json" world_slice,profile)"
    [ -z "$wsp" ] || [ "$wsp" = "$rprof" ] || [ "$code" = wld ] || die "$code: world_slice.profile «$wsp» — не $rprof"
  fi
  # таблицы — те же, что в full
  if ! diff <(cut -f1 "$WORK/$code.full.tsv" | sort) <(cut -f1 "$WORK/$code.files.tsv" | sort) > "$WORK/$code.diff"; then
    die "$code: таблицы $rdir/manifest.json — не те, что в full: $(tr '\n' ' ' < "$WORK/$code.diff")"
  fi
  # DDL — тот же, что у выпуска full
  for f in $DDL_FILES; do
    ref="$(release_file "$code" "$f")"
    [ -f "$rdir/$f" ] || die "$code: нет $rdir/$f"
    [ "$(sha_file "$rdir/$f")" = "$(sha_file "$ref")" ] || die "$code: $f строк — не тот, что у выпуска $ver (full)"
    want="$(pp "$code.$f.sha256")"
    [ -z "$want" ] || [ "$(sha_file "$ref")" = "$want" ] || die "$code: $f выпуска — не тот, что в паспорте"
  done
  # файлы таблиц: есть (full — докачать), sha256 файла = манифесту; иначе — содержимое (sha256_tsv)
  ntab=0; nrows=0; nbytes=0; regz=0
  while IFS=$'\t' read -r t f rows bytes sha tsv; do
    [[ "$t" =~ ^[a-z_][a-z0-9_]*$ ]] || die "$code: имя таблицы «$t» в манифесте"
    [ -f "$rdir/$f" ] || { [ "$rdir" = "$CACHE/$code/full" ] && full_get "$rdir" "$code" "$f" "$bytes"; } \
      || die "$code: нет файла $rdir/$f"
    if [ "$(sha_file "$rdir/$f")" != "$sha" ]; then
      [ "$(gzip -dc "$rdir/$f" | sha_in)" = "$tsv" ] || die "$code: $f — ни sha256 файла, ни sha256_tsv не как в манифесте"
      regz=$((regz + 1))
    fi
    if [ "$(cat "$WORK/$code.profile")" = full ]; then
      [ "$(awk -F '\t' -v t="$t" '$1 == t { print $3 "\t" $6 }' "$WORK/$code.full.tsv")" = "$rows"$'\t'"$tsv" ] \
        || die "$code: $t — строки или sha256_tsv не как в manifest.json full"
    fi
    ntab=$((ntab + 1)); nrows=$((nrows + rows)); nbytes=$((nbytes + $(size_of "$rdir/$f")))
  done < "$WORK/$code.files.tsv"
  [ "$rdir" != "$CACHE/$code/full" ] || : > "$rdir/.complete"
  echo "$ntab"$'\t'"$nrows"$'\t'"$nbytes" > "$WORK/$code.sum"
  say "  $code: $ver $rprof — таблиц $ntab, строк $nrows, сжато $((nbytes / 1048576)) МиБ — sha256 сошлись$([ "$regz" = 0 ] || echo " (у $regz — по содержимому: другие байты gzip)")"
done
# срез: строки и sha256_tsv таблиц = slice.json
if [ "$MODE" = slice ]; then
  for code in $DATASETS; do
    awk -F '\t' -v c="$code" '{ print c "\t" $1 "\t" $3 "\t" $6 }' "$WORK/$code.files.tsv"
  done | LC_ALL=C sort > "$WORK/slice-have.tsv"
  slice_tables "$SLICE_DOC" > "$WORK/slice-json.tsv" || die "slice.json: не прочитать datasets.<код>.tables.<таблица>.{rows, sha256_tsv}"
  awk -F '\t' -v list=" $DATASETS " 'index(list, " " $1 " ")' "$WORK/slice-json.tsv" | LC_ALL=C sort > "$WORK/slice-want.tsv"
  if ! diff "$WORK/slice-want.tsv" "$WORK/slice-have.tsv" > "$WORK/slice.diff"; then
    die "срез: строки или sha256_tsv таблиц — не как в slice.json: $(head -n 6 "$WORK/slice.diff" | tr '\n' ' ')"
  fi
  say "  срез: строки и sha256_tsv $(wc -l < "$WORK/slice-have.tsv" | tr -d ' ') таблиц — как в slice.json"
fi
step_done "входы и сверка" $(( $(now) - T0 ))
if [ "$CHECK_ONLY" = 1 ]; then say "входы сверены (--check-only): базу не трогаю"; exit 0; fi

# ---------------------------------------------------------------- шаг 3: база
T0=$(now)
say ""
say "== база $DB"
if [ "$(qa -d "$MAINT" -c "select count(*) from pg_database where datname = '$DB'")" != 0 ]; then
  [ "$REPLACE" = 1 ] || die "база $DB уже есть (--replace — удалить и создать заново, --db ИМЯ — другая)"
  q -d "$MAINT" -c "DROP DATABASE \"$DB\" WITH (FORCE)"
  say "  прежняя база $DB удалена"
fi
# сортировка текста — побайтно (C.UTF-8, как у pg-check наборов); нет такой локали (Windows) — LC_COLLATE C
q -d "$MAINT" -c "CREATE DATABASE \"$DB\" TEMPLATE template0 ENCODING 'UTF8' LOCALE 'C.UTF-8'" 2>/dev/null \
  || q -d "$MAINT" -c "CREATE DATABASE \"$DB\" TEMPLATE template0 ENCODING 'UTF8' LC_COLLATE 'C'"
say "  создана: UTF8, сортировка $(qa -d "$DB" -c "select datcollate || ', символы ' || datctype from pg_database where datname = current_database()")"
links() {  # links ЧАСТЬ — часть world-links.sql; вывод запросов — в журнал прогона, ошибки — на экран
  [ "$LINKS" = none ] && return 0
  q -d "$DB" -v part="$1" -f "$LINKS" >> "$WORK/links.log"
}
call_sql() {  # call_sql SQL — один запрос на stdin (JSON литералом)
  printf '%s\n' "$1" | q -d "$DB" -f - >> "$WORK/links.log"
}
if [ "$LINKS" != none ]; then
  links prepare
  mprof="$PROFILE"
  if [ "$MODE" = slice ]; then
    for code in $DATASETS; do [ "$(cat "$WORK/$code.profile")" = full ] || mprof="$(cat "$WORK/$code.profile")"; done
  fi
  call_sql "select meta.start('$MODE', '$mprof');"
  [ "$MODE" != slice ] || call_sql "select meta.register_slice($(json_sql "$SLICE_DOC")::jsonb);"
  say "  world-links.sql: prepare, meta.start('$MODE', '$mprof')$([ "$MODE" != slice ] || echo ', meta.register_slice')"
fi
step_done "база и prepare" $(( $(now) - T0 ))

# ---------------------------------------------------------------- шаг 4: наборы по графу
say ""
say "== наборы"
for code in $DATASETS; do
  rdir="$(cat "$WORK/$code.dir")"
  T0=$(now)
  q -d "$DB" -c "CREATE SCHEMA $code"
  ( cd "$rdir" && PGOPTIONS="${PGOPTIONS:-} -c search_path=$code" \
      q -d "$DB" -f schema-tables.sql -f load-postgres.psql ) || die "$code: загрузка строк не прошла"
  T1=$(now)
  ( cd "$rdir" && PGOPTIONS="${PGOPTIONS:-} -c search_path=$code" q -d "$DB" -f schema-constraints.sql ) \
    || die "$code: ключи и проверки набора не встали (schema-constraints.sql)"
  T2=$(now)
  # строки каждой таблицы = manifest.json; лишних таблиц в схеме нет
  { awk -F '\t' -v c="$code" 'BEGIN { n = 0 } { printf "%sselect %c%s%c, count(*) from %s.%s\n", (n++ ? "union all " : ""), 39, $1, 39, c, $1 }' "$WORK/$code.files.tsv"
    echo ";"; } | qa -d "$DB" -f - | LC_ALL=C sort > "$WORK/$code.count.tsv"
  cut -f 1,3 "$WORK/$code.files.tsv" | LC_ALL=C sort > "$WORK/$code.want.tsv"
  diff "$WORK/$code.want.tsv" "$WORK/$code.count.tsv" > "$WORK/$code.diff" \
    || die "$code: строк в таблицах — не как в manifest.json: $(head -n 6 "$WORK/$code.diff" | tr '\n' ' ')"
  extra="$(qa -d "$DB" -c "select string_agg(c.relname, ' ' order by c.relname) from pg_class c join pg_namespace n on n.oid = c.relnamespace where n.nspname = '$code' and c.relkind in ('r', 'p')" )"
  [ "$(echo "$extra" | tr ' ' '\n' | LC_ALL=C sort)" = "$(cut -f1 "$WORK/$code.want.tsv")" ] \
    || die "$code: в схеме таблицы не те, что в манифесте: $extra"
  if [ "$LINKS" != none ]; then
    call_sql "select meta.register_release('$code', $(json_sql "$rdir/manifest.json")::jsonb, $(json_sql "$WORK/$code.manifest-full.json")::jsonb);"
    links "$code"
  fi
  T3=$(now)
  read -r ntab nrows _ < "$WORK/$code.sum"
  say "  $code: таблиц $ntab, строк $nrows — загрузка $((T1 - T0)) с, ключи набора $((T2 - T1)) с, сверка и межсхемные ключи $((T3 - T2)) с"
  step_done "$code" $((T3 - T0))
done

# ---------------------------------------------------------------- шаг 5: срез, мосты, mdm, ANALYZE
if [ "$MODE" = slice ] && [ "$LINKS" != none ]; then
  T0=$(now)
  for t in slice_persons slice_records; do
    f="$SLICE/slice/$t.tsv.gz"
    [ -f "$f" ] || die "срез: нет $f"
    # заголовок: head закрывает трубу после первой строки — gzip большого файла падает на записи (SIGPIPE, код 141),
    # и с pipefail это провал всей подстановки; поэтому код gzip здесь не в счёт (битый файл остановит \copy ниже)
    cols="$( { gzip -dc "$f" 2>/dev/null || true; } | head -n 1 | tr -d '\r' | tr '\t' ',')"
    [[ "$cols" =~ ^[a-z_][a-z0-9_]*(,[a-z_][a-z0-9_]*)*$ ]] || die "$f: заголовок — не имена столбцов"
    ( cd "$SLICE/slice" && q -d "$DB" -c "\\copy slice.$t ($cols) FROM PROGRAM 'gzip -dc $t.tsv.gz' WITH (FORMAT text, HEADER true, NULL '')" )
    say "  slice.$t: $(qa -d "$DB" -c "select count(*) from slice.$t") строк"
  done
  step_done "члены среза" $(( $(now) - T0 ))
fi
if [ "$LINKS" != none ]; then
  T0=$(now)
  links world
  say "  world-links.sql part=world: мосты, mdm, отчёт связей — $(( $(now) - T0 )) с"
  step_done "мосты, mdm, отчёт" $(( $(now) - T0 ))
fi
T0=$(now)
q -d "$DB" -c ANALYZE
step_done "ANALYZE" $(( $(now) - T0 ))

# ---------------------------------------------------------------- сводка
{
  echo "### Общая база мира: $DB — $MODE_TEXT$([ "$STRICT" = 1 ] && echo ', строго' || echo ', терпимо')"
  echo
  echo "| схема | таблиц | строк | на диске, МиБ |"
  echo "|---|--:|--:|--:|"
  qa -d "$DB" -c "select n.nspname, count(*) filter (where c.relkind in ('r', 'p')), coalesce(sum(c.reltuples) filter (where c.relkind in ('r', 'p') and c.reltuples > 0), 0)::bigint, round(sum(pg_total_relation_size(c.oid)) filter (where c.relkind in ('r', 'p', 'm')) / 1048576.0) from pg_class c join pg_namespace n on n.oid = c.relnamespace where n.nspname not in ('pg_catalog', 'information_schema', 'pg_toast') and n.nspname not like 'pg_temp%' and n.nspname not like 'pg_toast_temp%' group by 1 order by 1" \
    | while IFS=$'\t' read -r s nt nr mb; do
        exact=''
        [ -f "$WORK/$s.sum" ] && read -r _ exact _ < "$WORK/$s.sum"
        echo "| \`$s\` | $nt | ${exact:-≈ $nr} | $mb |"
      done
  echo
  echo "Таблиц наборов: $(cat "$WORK"/*.sum | awk -F '\t' '{ s += $1 } END { print s + 0 }'), строк: $(cat "$WORK"/*.sum | awk -F '\t' '{ s += $2 } END { print s + 0 }') (= manifest.json$([ "$MODE" != slice ] || echo ' и slice.json')); база на диске — $(qa -d "$DB" -c "select round(pg_database_size(current_database()) / 1073741824.0, 2)") ГиБ."
  if [ "$LINKS" != none ]; then
    st="$(qa -d "$DB" -c "select string_agg(status || ' ' || n, ', ' order by status) from (select status, count(*) n from meta.link_report group by 1) x" 2>/dev/null || true)"
    [ -z "$st" ] || echo "Связи (meta.link_report): $st."
  fi
  echo
  echo "| шаг | с |"
  echo "|---|--:|"
  printf '%s' "$STEPS" | awk -F '\t' '{ printf "| %s | %s |\n", $1, $2 }'
  echo "| **всего** | **$(( $(now) - T_START ))** |"
} > "$WORK/report.md"
say ""
cat "$WORK/report.md"
[ -z "$REPORT" ] || cp "$WORK/report.md" "$REPORT"
[ -z "${GITHUB_STEP_SUMMARY:-}" ] || cat "$WORK/report.md" >> "$GITHUB_STEP_SUMMARY"
say ""
say "готово: база $DB — SET search_path = <код>, wld; запросы набора — без префиксов"
