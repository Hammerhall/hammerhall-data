#!/usr/bin/env bash
# Тестовый мир в Postgres 16: свой временный кластер, одна база, схема на набор; DDL и загрузчик — файлы выпуска
# (schema-tables.sql → load-postgres.psql → schema-constraints.sql), как у общей базы. Код 0 — все двенадцать
# загрузились и все ключи, проверки и индексы наборов встали; строки каждой таблицы = manifest.json.
#   bash tools/testworld/pg-load.sh [ПАПКА_МИРА] [ПАПКА_КЛАСТЕРА]
# ПАПКА_МИРА — выход world.py (по умолчанию tools/testworld/out/full), ПАПКА_КЛАСТЕРА — где поднять кластер
# (по умолчанию $TMPDIR/testworld-pg; удаляется в конце, KEEP=1 — оставить запущенным).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
world="${1:-$here/out/full}"
pgdir="${2:-${TMPDIR:-/tmp}/testworld-pg}"
bin="${PGBIN:-$(ls -d /usr/lib/postgresql/*/bin 2>/dev/null | sort -V | tail -1)}"
export PATH="$bin:$PATH"
port="${PGPORT_TW:-54329}"
codes="wld air sto auc mov gam spt bnk net crp sup hld"

as=()
if [ "$(id -u)" = 0 ]; then as=(runuser -u postgres --); fi   # сервер Postgres не запускается от root
rm -rf "$pgdir"
mkdir -p "$pgdir"
[ ${#as[@]} -eq 0 ] || chown postgres "$pgdir"
"${as[@]}" initdb -D "$pgdir/data" -U postgres -A trust --locale=C.UTF-8 -E UTF8 >/dev/null
"${as[@]}" pg_ctl -D "$pgdir/data" -o "-p $port -k $pgdir -c listen_addresses='' -c shared_buffers=64MB -c fsync=off" \
  -l "$pgdir/log" -w start >/dev/null 2>&1
stop() { [ "${KEEP:-0}" = 1 ] || { "${as[@]}" pg_ctl -D "$pgdir/data" -m fast stop >/dev/null 2>&1 || true; rm -rf "$pgdir"; }; }
trap stop EXIT
q() { psql -X -q -v ON_ERROR_STOP=1 -h "$pgdir" -p "$port" -U postgres "$@"; }
q -d postgres -c 'create database world'
for c in $codes; do
  q -d world -c "create schema $c"
  (cd "$world/$c" && PGOPTIONS="-csearch_path=$c" q -d world -f schema-tables.sql -f load-postgres.psql \
    -f schema-constraints.sql >/dev/null)
  python3 -X utf8 -I - "$world/$c/manifest.json" > "$pgdir/rows.sql" <<'PY'
import json, sys
m = json.load(open(sys.argv[1], encoding='utf-8'))
parts = ["select '%s' t, %d n, count(*) c from %s" % (f['table'], f['rows'], f['table']) for f in m['files']]
print("select string_agg(t || ' ' || n || ' / ' || c, ', ') from (" + ' union all '.join(parts) + ") x where n <> c;")
PY
  bad="$(PGOPTIONS="-csearch_path=$c" q -d world -At -f "$pgdir/rows.sql")"
  if [ -n "$bad" ]; then echo "НЕТ  $c: строки не те, что в manifest.json: $bad"; exit 1; fi
  n="$(q -d world -At -c "select count(*) from pg_constraint k join pg_namespace s on s.oid = k.connamespace where s.nspname = '$c'")"
  t="$(q -d world -At -c "select count(*), coalesce(sum(n_live_tup), 0) from pg_stat_user_tables where schemaname = '$c'")"
  echo "OK   $c: таблиц и строк ${t/|/, }, ограничений $n"
done
echo "МИР ЗАГРУЖЕН"
