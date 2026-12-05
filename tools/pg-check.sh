#!/usr/bin/env bash
# Проверка выпуска любого набора в Postgres: временный кластер → schema-tables.sql → load-postgres.psql →
# schema-constraints.sql → общие запросы (таблиц, ограничений) и контрольные запросы набора (<код>/pg-check.sql, если
# есть; код — из версии в manifest.json выпуска) → кластер удаляется.
# Запуск: tools/pg-check.sh ПАПКА_ВЫПУСКА [КАТАЛОГ_PG_BIN]   (Linux; KEEP=1 — не удалять каталог кластера)
# Под root кластер поднимается в пространстве имён пользователя (unshare), чтобы initdb не отказывался.
#
# Необязательные переменные (без них — всё, как выше):
#   DUMP=ФАЙЛ          готовая база: после контрольных запросов — дамп загруженной базы в ФАЙЛ (pg_dump -Fc, gzip,
#                      --no-owner --no-privileges; ФАЙЛ — вне папки выпуска, иначе дамп попадёт в архив профиля),
#                      восстановление в соседнюю чистую базу и сверка с загруженной:
#                      (1) pg_restore --exit-on-error — без ошибок, затем ANALYZE, как у ученика;
#                      (2) таблицы и строки — как в manifest.json; столбцы, ограничения, индексы и комментарии — как в
#                          загруженной (и их число);
#                      (3) отпечаток каждой таблицы — число строк и сумма хешей строк (от порядка строк не зависит) —
#                          как в загруженной;
#                      (4) <код>/pg-check.sql даёт тот же вывод.
#                      Расхождение — ошибка (код 1). С GITHUB_STEP_SUMMARY итог — и в сводку прогона.
#   PGCHECK_WORK=КАТ   где кластер (по умолчанию target/pg в репозитории; medium в CI — на /mnt). Непустой каталог без
#                      отметки .pg-check (её ставит этот скрипт) не трогается — ошибка.
#   PGCHECK_PORT=ПОРТ  порт кластера (по умолчанию — свободный из 55400–55899).
set -euo pipefail
REL="$(cd "$1" && pwd)"
PGBIN="${2:-/usr/lib/postgresql/16/bin}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="$(sed -n 's/^ *"version": *"\([^"]*\)".*/\1/p' "$REL/manifest.json" | head -n 1)"
CODE="${VERSION%%-data-v*}"
[[ "$CODE" =~ ^[a-z][a-z0-9]*$ ]] && [ "$CODE" != "$VERSION" ] \
  || { echo "в $REL/manifest.json версия не <код>-data-vN: «$VERSION»"; exit 2; }
QUERIES="$ROOT/$CODE/pg-check.sql"
[ -f "$QUERIES" ] || QUERIES=''
echo "выпуск $VERSION, контрольные запросы: ${QUERIES:-нет}"
if [ -n "${PGCHECK_WORK:-}" ]; then
  mkdir -p "$PGCHECK_WORK"
  WORK="$(cd "$PGCHECK_WORK" && pwd)"
  if [ -n "$(ls -A "$WORK")" ] && [ ! -e "$WORK/.pg-check" ]; then
    echo "PGCHECK_WORK=$WORK: каталог не пуст и не от pg-check (нет отметки .pg-check) — не трогаю"
    exit 2
  fi
else
  WORK="$ROOT/target/pg"
fi
DUMPFILE=''
if [ -n "${DUMP:-}" ]; then
  mkdir -p "$(dirname "$DUMP")"
  DUMPFILE="$(cd "$(dirname "$DUMP")" && pwd)/$(basename "$DUMP")"
  case "$DUMPFILE" in
    "$REL"/*) echo "DUMP=$DUMP — внутри папки выпуска $REL: дамп попал бы в архив профиля"; exit 2 ;;
    "$WORK"/*) echo "DUMP=$DUMP — внутри каталога кластера $WORK: его удаляют после проверки"; exit 2 ;;
  esac
  rm -f "$DUMPFILE"
fi
rm -rf "$WORK"; mkdir -p "$WORK/sock"
[ -z "${PGCHECK_WORK:-}" ] || : > "$WORK/.pg-check"
export REL PGBIN WORK CODE QUERIES DUMPFILE

# Всё, что идёт под пользователем кластера (под root — в пространстве имён пользователя).
check() {
  set -euo pipefail
  "$PGBIN/initdb" -D "$WORK/data" -U "$CODE" -E UTF8 --locale=C.UTF-8 -A trust >/dev/null
  # порт: PGCHECK_PORT или свободный из 55400–55899 (параллельные проверки не мешают друг другу)
  PORT=''
  for try in 0 1 2 3 4 5 6 7 8 9; do
    P=${PGCHECK_PORT:-$((55400 + ($$ + try * 37) % 500))}
    if "$PGBIN/pg_ctl" -D "$WORK/data" -o "-k '' -c listen_addresses=127.0.0.1 -p $P" -l "$WORK/log" -w start >/dev/null; then
      PORT=$P
      break
    fi
    [ -z "${PGCHECK_PORT:-}" ] || break
  done
  [ -n "$PORT" ] || { echo "Postgres не поднялся — см. $WORK/log"; exit 1; }
  trap '"$PGBIN/pg_ctl" -D "$WORK/data" -m fast stop >/dev/null' EXIT
  cd "$REL"
  export PGHOST=127.0.0.1 PGPORT=$PORT PGUSER="$CODE"
  "$PGBIN/createdb" "$CODE"
  START=$(date +%s)
  "$PGBIN/psql" -q -v ON_ERROR_STOP=1 -d "$CODE" -f schema-tables.sql -f load-postgres.psql
  LOADED=$(date +%s)
  "$PGBIN/psql" -q -v ON_ERROR_STOP=1 -d "$CODE" -f schema-constraints.sql
  DONE=$(date +%s)
  echo "загрузка: $((LOADED-START)) с, ограничения: $((DONE-LOADED)) с"
  "$PGBIN/psql" -d "$CODE" -At -c "select 'таблиц: ' || count(*) from information_schema.tables where table_schema='public'"
  "$PGBIN/psql" -d "$CODE" -At -c "select 'ограничений: ' || count(*) from pg_constraint c join pg_namespace n on n.oid=c.connamespace where n.nspname='public'"
  if [ -n "$QUERIES" ]; then "$PGBIN/psql" -v ON_ERROR_STOP=1 -d "$CODE" -At -f "$QUERIES" | tee "$WORK/queries-$CODE.txt"; fi
  if [ -n "$DUMPFILE" ]; then dump_and_compare; fi
}

# Схема базы одной строкой на объект: число таблиц, ограничений, индексов, комментариев; столбцы; ограничения;
# индексы; комментарии.
DESCRIBE_SQL="
select 'таблиц ' || (select count(*) from pg_class c join pg_namespace n on n.oid = c.relnamespace
                      where n.nspname = 'public' and c.relkind in ('r', 'p'))
    || ', ограничений ' || (select count(*) from pg_constraint c join pg_namespace n on n.oid = c.connamespace
                            where n.nspname = 'public')
    || ', индексов ' || (select count(*) from pg_indexes where schemaname = 'public')
    || ', комментариев ' || (select count(*) from pg_description d join pg_class c on c.oid = d.objoid
                             and d.classoid = 'pg_class'::regclass join pg_namespace n on n.oid = c.relnamespace
                             where n.nspname = 'public');
select 'столбец', c.relname, a.attnum, a.attname, format_type(a.atttypid, a.atttypmod), a.attnotnull,
       coalesce(pg_get_expr(d.adbin, d.adrelid), '')
  from pg_class c join pg_namespace n on n.oid = c.relnamespace
  join pg_attribute a on a.attrelid = c.oid and a.attnum > 0 and not a.attisdropped
  left join pg_attrdef d on d.adrelid = c.oid and d.adnum = a.attnum
 where n.nspname = 'public' and c.relkind in ('r', 'p') order by 2, 3;
select 'ограничение', c.conrelid::regclass::text, c.conname, pg_get_constraintdef(c.oid)
  from pg_constraint c join pg_namespace n on n.oid = c.connamespace where n.nspname = 'public' order by 2, 3;
select 'индекс', tablename, indexname, indexdef from pg_indexes where schemaname = 'public' order by 2, 3;
select 'комментарий', c.relname, coalesce(a.attname, ''), d.description
  from pg_description d join pg_class c on c.oid = d.objoid and d.classoid = 'pg_class'::regclass
  join pg_namespace n on n.oid = c.relnamespace
  left join pg_attribute a on a.attrelid = c.oid and a.attnum = d.objsubid and d.objsubid > 0
 where n.nspname = 'public' order by 2, 3;
"
# Отпечаток каждой таблицы: имя, строк, сумма первых 64 бит md5 текста строки — от порядка строк не зависит.
FINGERPRINT_SQL="
select format('select %L, count(*), coalesce(sum((''x'' || left(md5(hh_row_::text), 16))::bit(64)::bigint::numeric), 0) from %I hh_row_',
              c.relname, c.relname)
  from pg_class c join pg_namespace n on n.oid = c.relnamespace
 where n.nspname = 'public' and c.relkind in ('r', 'p') order by c.relname
\\gexec
"
# Таблицы и строки по manifest.json выпуска (переменная psql manifest — текст файла).
MANIFEST_SQL="
select coalesce(f ->> 'table', regexp_replace(f ->> 'name', '\\.tsv\\.gz\$', '')), f ->> 'rows'
  from json_array_elements(:'manifest'::json -> 'files') f order by 1;
"
export DESCRIBE_SQL FINGERPRINT_SQL MANIFEST_SQL

# Готовая база: дамп, восстановление в соседнюю базу, сверка (1)–(4) с загруженной.
dump_and_compare() {
  local DB="${CODE}_dump" T0 T1 T2
  T0=$(date +%s)
  "$PGBIN/pg_dump" -d "$CODE" -Fc --compress=gzip --no-owner --no-privileges -f "$DUMPFILE"
  T1=$(date +%s)
  "$PGBIN/createdb" "$DB"
  # (1) восстановление — как у ученика: pg_restore --no-owner --exit-on-error, затем ANALYZE
  "$PGBIN/pg_restore" -d "$DB" --no-owner --exit-on-error -j "$(nproc)" "$DUMPFILE"
  "$PGBIN/psql" -q -v ON_ERROR_STOP=1 -d "$DB" -c ANALYZE
  T2=$(date +%s)
  {
    echo "дамп: $(basename "$DUMPFILE") — $(stat -c %s "$DUMPFILE") байт, $("$PGBIN/pg_dump" --version | awk '{ print $1, $3 }'); дамп — $((T1-T0)) с, восстановление (pg_restore -j $(nproc)) и ANALYZE — $((T2-T1)) с"
    echo "(1) pg_restore --exit-on-error в чистую базу $DB — без ошибок"
  } | tee "$WORK/dump-report.txt"
  for db in "$CODE" "$DB"; do
    printf '%s\n' "$DESCRIBE_SQL" | "$PGBIN/psql" -X -q -v ON_ERROR_STOP=1 -d "$db" -At -F $'\t' > "$WORK/schema-$db.txt"
    printf '%s\n' "$FINGERPRINT_SQL" | "$PGBIN/psql" -X -q -v ON_ERROR_STOP=1 -d "$db" -At -F $'\t' > "$WORK/rows-$db.txt"
  done
  printf '%s\n' "$MANIFEST_SQL" | "$PGBIN/psql" -X -q -v ON_ERROR_STOP=1 -d "$DB" -At -F $'\t' \
    -v manifest="$(cat "$REL/manifest.json")" | LC_ALL=C sort > "$WORK/rows-manifest.txt"
  cut -f 1,2 "$WORK/rows-$DB.txt" | LC_ALL=C sort > "$WORK/rows-restored.txt"
  # (2) таблицы и строки — manifest.json; схема — как в загруженной
  if diff -u --label manifest.json --label "$DB" "$WORK/rows-manifest.txt" "$WORK/rows-restored.txt" > "$WORK/diff.txt"; then
    echo "(2) таблиц $(wc -l < "$WORK/rows-restored.txt"), строк $(awk -F '\t' '{ s += $2 } END { print s + 0 }' "$WORK/rows-restored.txt") — как в manifest.json"
  else
    echo "(2) НЕТ: таблицы и строки восстановленной базы — не как в manifest.json:"; head -n 40 "$WORK/diff.txt"
  fi | tee -a "$WORK/dump-report.txt"
  if diff -u --label "$CODE" --label "$DB" "$WORK/schema-$CODE.txt" "$WORK/schema-$DB.txt" > "$WORK/diff.txt"; then
    echo "    $(head -n 1 "$WORK/schema-$DB.txt") — столбцы, ограничения, индексы и комментарии как в загруженной"
  else
    echo "(2) НЕТ: схема восстановленной базы — не как у загруженной:"; head -n 40 "$WORK/diff.txt"
  fi | tee -a "$WORK/dump-report.txt"
  # (3) отпечатки таблиц
  if diff -u --label "$CODE" --label "$DB" "$WORK/rows-$CODE.txt" "$WORK/rows-$DB.txt" > "$WORK/diff.txt"; then
    echo "(3) отпечатки строк всех $(wc -l < "$WORK/rows-$DB.txt") таблиц — как в загруженной"
  else
    echo "(3) НЕТ: отпечатки строк (таблица, строк, сумма хешей) — не как в загруженной:"; head -n 40 "$WORK/diff.txt"
  fi | tee -a "$WORK/dump-report.txt"
  # (4) контрольные запросы набора
  if [ -z "$QUERIES" ]; then
    echo "(4) контрольных запросов у набора нет"
  else
    "$PGBIN/psql" -v ON_ERROR_STOP=1 -d "$DB" -At -f "$QUERIES" > "$WORK/queries-$DB.txt"
    if diff -u --label "$CODE" --label "$DB" "$WORK/queries-$CODE.txt" "$WORK/queries-$DB.txt" > "$WORK/diff.txt"; then
      echo "(4) $CODE/pg-check.sql — тот же вывод ($(wc -l < "$WORK/queries-$DB.txt") строк)"
    else
      echo "(4) НЕТ: $CODE/pg-check.sql в восстановленной базе выводит другое:"; cat "$WORK/diff.txt"
    fi
  fi | tee -a "$WORK/dump-report.txt"
  # проверки выше идут в подоболочках конвейеров с tee — итог — по отчёту
  if grep -q '^([1-4]) НЕТ' "$WORK/dump-report.txt"; then
    echo "ДАМП НЕ СОВПАЛ С ЗАГРУЖЕННОЙ БАЗОЙ" | tee -a "$WORK/dump-report.txt"
    return 1
  fi
  echo "дамп сверен: $DUMPFILE" | tee -a "$WORK/dump-report.txt"
}
export -f check dump_and_compare

run() { if [ "$(id -u)" = 0 ]; then unshare --user --map-user=1000 --map-group=1000 "$@"; else "$@"; fi; }
status=0
run bash -c check || status=$?
if [ -n "$DUMPFILE" ] && [ -n "${GITHUB_STEP_SUMMARY:-}" ] && [ -f "$WORK/dump-report.txt" ]; then
  {
    echo "### Готовая база Postgres: $(basename "$DUMPFILE")"
    echo
    echo '```'
    cat "$WORK/dump-report.txt"
    [ ! -f "$DUMPFILE" ] || echo "sha256 $(sha256sum "$DUMPFILE" | cut -d' ' -f1)"
    echo '```'
  } >> "$GITHUB_STEP_SUMMARY"
fi
# провал — каталог кластера остаётся (журнал — $WORK/log), как и раньше
if [ "$status" = 0 ] && [ -z "${KEEP:-}" ]; then rm -rf "$WORK"; fi
exit "$status"
