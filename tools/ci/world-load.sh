#!/usr/bin/env bash
# Общая база одного профиля в CI (и у себя на Linux): свой временный кластер Postgres 16 → загрузка строго из снимка
# среза (world/load-world.sh) → самопроверки (tools/world_db.py check) → числа для выпуска и ожиданий → дамп,
# восстановление в чистую базу и сверка с загруженной (world/dump-world.sh all --pg-check) → самопроверки
# восстановленной → кластер останавливается.
#
#   bash tools/ci/world-load.sh ПРОФИЛЬ ПАПКА_СРЕЗА РАБОЧАЯ_ПАПКА ФАЙЛ_ДАМПА
#     ПРОФИЛЬ       small | medium (паспорт world/world.properties)
#     ПАПКА_СРЕЗА   распакованный снимок профиля: …/world-<профиль>/ (tools/ci/world_slice.py fetch)
#     РАБОЧАЯ_ПАПКА кластер, кэш загрузчика и итог: ПАПКА/out/ — tables.txt, links.txt, rows.txt, pg-check.txt (ожидания
#                   профиля, как world/expected/<профиль>/), link-report.csv, db.txt (размер, версии, время шагов)
#     ФАЙЛ_ДАМПА    куда дамп (pg_dump -Fc) — вне РАБОЧЕЙ_ПАПКИ
#
# Две базы рядом: база больше medium.single_copy_gb ГБ (паспорт) или второй такой же с дампом не хватит места на диске —
# загруженную после её описания и отпечатков удаляет dump-world.sh (--drop-loaded), восстановленную сверяет с описанием
# из файла (так medium на диске раннера).
# Ожидания: world/expected/<профиль>/ есть — числа и выводы сверяются с ними (STRICT=1 — расхождение или нет ожиданий —
# ошибка; без STRICT — справка в сводке). Переменные: PGBIN (по умолчанию /usr/lib/postgresql/16/bin), STRICT,
# WORLD_PG_SETTINGS — параметры сервера (по умолчанию — для одноразовой загрузки: без fsync, WAL до ≈ 4 ГБ),
# GITHUB_STEP_SUMMARY. Под root кластер — в пространстве имён пользователя (unshare), как у tools/pg-check.sh.
set -euo pipefail
[ $# = 4 ] || { sed -n '2,/^set -euo/p' "$0" | sed '$d' | sed 's/^# \{0,1\}//'; exit 2; }
if [ "$(id -u)" = 0 ] && [ -z "${WORLD_LOAD_NS:-}" ]; then
  exec unshare --user --map-user=1000 --map-group=1000 env WORLD_LOAD_NS=1 bash "$0" "$@"
fi
PROFILE="$1"
SLICE="$(cd "$2" && pwd)"
mkdir -p "$3" "$(dirname "$4")"
WORK="$(cd "$3" && pwd)"
DUMP="$(cd "$(dirname "$4")" && pwd)/$(basename "$4")"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
. "$ROOT/tools/ci/passport.sh"
PGBIN="${PGBIN:-/usr/lib/postgresql/16/bin}"
PY="${PYTHON:-python3}"
command -v "$PY" >/dev/null 2>&1 || PY=python
export PATH="$PGBIN:$PATH" LC_ALL=C.UTF-8
case "$PROFILE" in small | medium) ;; *) fail "профиль «$PROFILE» — small или medium" ;; esac
case "$DUMP" in "$WORK"/*) fail "файл дампа $DUMP — внутри рабочей папки $WORK" ;; esac
[ -f "$SLICE/slice.json" ] || fail "$SLICE: нет slice.json — это не папка снимка профиля"
GB="$(passport world medium.single_copy_gb)"
EXPECTED="$ROOT/world/expected/$PROFILE"
OUT="$WORK/out"
SUMMARY="${GITHUB_STEP_SUMMARY:-/dev/null}"
rm -rf "$WORK/data" "$OUT" "$WORK/sock"
mkdir -p "$OUT" "$WORK/sock"
t() { date +%s; }
T0=$(t)

# кластер: одноразовый — без fsync (база проверяется дампом и восстановлением, не переживает задачу); WAL — до ≈ 4 ГБ:
# он лежит на том же диске, что две базы рядом (16 ГБ WAL с базами medium на диск раннера не помещались бы), а загрузка
# от большего не быстрее — без fsync контрольная точка почти ничего не стоит
initdb -D "$WORK/data" -U postgres -E UTF8 --locale=C.UTF-8 -A trust >/dev/null
SETTINGS="${WORLD_PG_SETTINGS:--c shared_buffers=1GB -c maintenance_work_mem=1GB -c max_wal_size=4GB -c checkpoint_timeout=30min -c wal_level=minimal -c max_wal_senders=0 -c fsync=off -c synchronous_commit=off -c full_page_writes=off}"
PORT=''
for try in 0 1 2 3 4 5 6 7 8 9; do
  P=$((55400 + ($$ + try * 37) % 500))
  if pg_ctl -D "$WORK/data" -o "-k '' -c listen_addresses=127.0.0.1 -p $P $SETTINGS" -l "$WORK/postgres.log" -w start >/dev/null; then
    PORT=$P
    break
  fi
done
[ -n "$PORT" ] || { tail -n 30 "$WORK/postgres.log" || true; fail "Postgres не поднялся — см. $WORK/postgres.log"; }
trap 'pg_ctl -D "$WORK/data" -m fast stop >/dev/null 2>&1 || true' EXIT
export PGHOST=127.0.0.1 PGPORT=$PORT PGUSER=postgres
q() { psql -X -q -v ON_ERROR_STOP=1 -At -F $'\t' "$@"; }
echo "кластер: $(postgres --version), порт $PORT, $WORK/data"

STATUS=0
step() { echo; echo "── $*"; }
note() { echo "$*"; echo "$*" >> "$OUT/db.txt"; }
: > "$OUT/db.txt"
note "профиль: world-$PROFILE · снимок: $(basename "$SLICE") · $(postgres --version | awk '{ print $1, $3 }')"

step "загрузка строго — world/load-world.sh --slice"
T1=$(t)
bash "$ROOT/world/load-world.sh" --slice "$SLICE" --cache "$WORK/cache" --db world --report "$OUT/load-report.md"
T2=$(t)
SIZE=$(q -d world -c "select pg_database_size('world')")
note "загрузка: $((T2 - T1)) с; база на диске — $SIZE байт ($((SIZE / 1048576)) МиБ)"
df -h "$WORK" | tail -n 1 | awk '{ print "диск рабочей папки: занято " $3 ", свободно " $4 }' | tee -a "$OUT/db.txt"

step "самопроверки загруженной — tools/world_db.py check"
# строго — ожидания сверяет и сам world_db.py check (расхождение — провал); иначе — только справка ниже
EXP=()
[ -n "${STRICT:-}" ] && [ -d "$EXPECTED" ] && EXP=(--expected "$EXPECTED")
"$PY" -X utf8 -I "$ROOT/tools/world_db.py" check --db world "${EXP[@]}" --summary "$SUMMARY" --save "$OUT/pg-check.txt" || STATUS=1

step "числа: таблицы и связи"
q -d world -c "select schema_name, table_name, rows, sha256_tsv from meta.tables order by 1, 2" > "$OUT/tables.txt"
q -d world -c "select link_id, status, coalesce(rows_from::text, ''), coalesce(found::text, ''), coalesce(orphans::text, ''),
                      coalesce(expected::text, '') from meta.link_report order by 1" > "$OUT/links.txt"
psql -X -q -v ON_ERROR_STOP=1 -d world -c "\\copy (select * from meta.link_report order by link_id) to '$OUT/link-report.csv' csv header"
note "таблиц: $(wc -l < "$OUT/tables.txt" | tr -d ' '), строк: $(awk -F '\t' '{ s += $3 } END { print s + 0 }' "$OUT/tables.txt"); связей в отчёте: $(wc -l < "$OUT/links.txt" | tr -d ' ') ($(cut -f 2 "$OUT/links.txt" | sort | uniq -c | awk '{ printf "%s%s %s", (NR > 1 ? ", " : ""), $2, $1 }'))"

step "дамп → восстановление в чистую базу → сверка — world/dump-world.sh all"
# второй базе рядом нужно: сама база, дамп (≈ 1/10 базы) и 6 ГБ — WAL, сортировки индексов, запас
DROP=()
FREE=$(( $(df -Pk "$WORK" | awk 'NR == 2 { print $4 }') * 1024 ))
NEED=$(( SIZE + SIZE / 10 + 6 * 1024 * 1024 * 1024 ))
if [ "$SIZE" -gt $((GB * 1000 * 1000 * 1000)) ]; then
  DROP=(--drop-loaded)
  note "база больше $GB ГБ — две рядом не держим: загруженная удаляется после описания, восстановленная сверяется с файлом"
elif [ "$FREE" -lt "$NEED" ]; then
  DROP=(--drop-loaded)
  note "на диске свободно $((FREE / 1048576)) МиБ, второй базе рядом нужно $((NEED / 1048576)): загруженная удаляется после описания, восстановленная сверяется с файлом"
fi
T3=$(t)
bash "$ROOT/world/dump-world.sh" all --db world --file "$DUMP" --restore-db world_restored "${DROP[@]}" --pg-check || STATUS=1
T4=$(t)
note "дамп и восстановление: $((T4 - T3)) с; дамп — $(stat -c %s "$DUMP") байт, $(pg_dump --version | awk '{ print $1, $3 }')"
# отпечатки всех таблиц загруженной — из описания, что сделал dump-world.sh (второй раз базу не читаем)
cp "${DUMP%.dump}.check/loaded/rows.txt" "$OUT/rows.txt" || { note "НЕТ отпечатков загруженной (${DUMP%.dump}.check/loaded/rows.txt)"; STATUS=1; }

# сверка с ожиданиями профиля
if [ -d "$EXPECTED" ]; then
  for f in tables.txt links.txt rows.txt pg-check.txt; do
    if [ ! -f "$EXPECTED/$f" ]; then
      note "ожидания: нет world/expected/$PROFILE/$f"; [ -z "${STRICT:-}" ] || STATUS=1
    elif cmp -s "$EXPECTED/$f" "$OUT/$f"; then
      note "ожидания: $f — как world/expected/$PROFILE/$f"
    else
      note "ожидания: $f — НЕ как world/expected/$PROFILE/$f:"
      diff -u --label "expected/$PROFILE/$f" --label "$f" "$EXPECTED/$f" "$OUT/$f" | head -n 30 | tee -a "$OUT/db.txt" || true
      [ -z "${STRICT:-}" ] && echo "::warning::$PROFILE: $f не как в world/expected/ — для ручного запуска это справка" || STATUS=1
    fi
  done
else
  note "ожиданий world/expected/$PROFILE/ нет — новые ожидания: $OUT/{tables.txt,links.txt,rows.txt,pg-check.txt}"
  [ -z "${STRICT:-}" ] || STATUS=1
fi

step "самопроверки восстановленной — tools/world_db.py check"
"$PY" -X utf8 -I "$ROOT/tools/world_db.py" check --db world_restored "${EXP[@]}" --save "$WORK/pg-check-restored.txt" || STATUS=1
cmp -s "$OUT/pg-check.txt" "$WORK/pg-check-restored.txt" && note "world/pg-check.sql в восстановленной — тот же вывод" \
  || { note "НЕТ: world/pg-check.sql в восстановленной выводит другое"; STATUS=1; }
note "всего: $(( $(t) - T0 )) с"
{
  echo "### Общая база world-$PROFILE: числа"
  echo
  echo '```'
  cat "$OUT/db.txt"
  echo '```'
} >> "$SUMMARY"
if [ "$STATUS" = 0 ]; then echo "ОБЩАЯ БАЗА world-$PROFILE — В ПОРЯДКЕ: $DUMP"; else echo "ОБЩАЯ БАЗА world-$PROFILE — ЕСТЬ РАСХОЖДЕНИЯ (выше)"; fi
exit "$STATUS"
