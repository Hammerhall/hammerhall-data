#!/usr/bin/env bash
# Готовая база общей базы мира: дамп, восстановление в чистую базу и сверка с загруженной — описание всех схем
# (столбцы, ограничения с NOT VALID, индексы, комментарии, функции, представления) и отпечатки всех таблиц
# (строк и сумма хешей строк — от порядка строк не зависит). Postgres 16+: pg_dump, pg_restore, psql в PATH;
# подключение — PGHOST, PGPORT, PGUSER (как у psql).
#
#   bash world/dump-world.sh all --db world --file world-db-v1-small.dump [--restore-db world_restored]
#        [--drop-loaded] [--pg-check] [--jobs N]
#        дамп → описание загруженной → (--drop-loaded: загруженная удаляется — две большие базы рядом не держим) →
#        восстановление → описание восстановленной → сверка; --pg-check — ещё pg-check-world.sh на обеих (тот же вывод).
#        Восстановленная остаётся (её и проверяют дальше); расхождение — код 1.
#   bash world/dump-world.sh describe --db БАЗА --out ПАПКА     описание и отпечатки базы в ПАПКА/schema.txt, rows.txt
#   bash world/dump-world.sh dump --db БАЗА --file ФАЙЛ         pg_dump -Fc (gzip) --no-owner --no-privileges
#   bash world/dump-world.sh restore --file ФАЙЛ --db БАЗА [--replace] [--jobs N]
#        createdb, pg_restore --no-owner --exit-on-error -j N, ANALYZE — как у пользователя
#   bash world/dump-world.sh compare ПАПКА1 ПАПКА2              сверка двух описаний (код 1 — разные)
#
# Отпечаток не зависит от машины: сеанс — TimeZone UTC, DateStyle ISO, IntervalStyle postgres, extra_float_digits 1,
# bytea_output hex. Байты дампа от сборки к сборке разные (отметка времени, версия pg_dump) — сверяются база и строки,
# а не файл. С GITHUB_STEP_SUMMARY итог — и в сводку прогона.
set -euo pipefail
export LC_ALL=C PGCLIENTENCODING=UTF8
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

die() { echo "стоп: $*" >&2; exit 1; }
usage() { sed -n '2,/^set -euo/p' "${BASH_SOURCE[0]}" | sed '$d' | sed 's/^# \{0,1\}//'; exit 2; }
now() { date +%s; }
size_of() { wc -c < "$1" | tr -d ' '; }
cpus() { getconf _NPROCESSORS_ONLN 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null || echo 2; }
q() { psql -X -q -v ON_ERROR_STOP=1 "$@"; }
qa() { psql -X -q -v ON_ERROR_STOP=1 -At -F $'\t' "$@" | tr -d '\r'; }
SESSION="-c TimeZone=UTC -c DateStyle=ISO,YMD -c IntervalStyle=postgres -c extra_float_digits=1 -c bytea_output=hex"

# Схемы базы — все, кроме системных.
USER_SCHEMAS="n.nspname not in ('pg_catalog', 'information_schema', 'pg_toast') and n.nspname not like 'pg_temp%' and n.nspname not like 'pg_toast_temp%'"
DESCRIBE_SQL="
select 'итого', n.nspname,
       'таблиц ' || (select count(*) from pg_class c where c.relnamespace = n.oid and c.relkind in ('r', 'p'))
    || ', ограничений ' || (select count(*) from pg_constraint c where c.connamespace = n.oid)
    || ' (NOT VALID ' || (select count(*) from pg_constraint c where c.connamespace = n.oid and not c.convalidated) || ')'
    || ', индексов ' || (select count(*) from pg_indexes i where i.schemaname = n.nspname)
    || ', представлений ' || (select count(*) from pg_class c where c.relnamespace = n.oid and c.relkind in ('v', 'm'))
    || ', функций ' || (select count(*) from pg_proc p where p.pronamespace = n.oid)
    || ', последовательностей ' || (select count(*) from pg_class c where c.relnamespace = n.oid and c.relkind = 'S')
    || ', комментариев ' || (select count(*) from pg_description d join pg_class c on c.oid = d.objoid and d.classoid = 'pg_class'::regclass where c.relnamespace = n.oid)
  from pg_namespace n where $USER_SCHEMAS order by 2;
select 'схема', n.nspname, coalesce(obj_description(n.oid, 'pg_namespace'), '')
  from pg_namespace n where $USER_SCHEMAS order by 2;
select 'столбец', n.nspname, c.relname, a.attnum, a.attname, format_type(a.atttypid, a.atttypmod), a.attnotnull,
       coalesce(pg_get_expr(d.adbin, d.adrelid), ''), a.attidentity, a.attgenerated, coalesce(co.collname, '')
  from pg_class c join pg_namespace n on n.oid = c.relnamespace
  join pg_attribute a on a.attrelid = c.oid and a.attnum > 0 and not a.attisdropped
  left join pg_attrdef d on d.adrelid = c.oid and d.adnum = a.attnum
  left join pg_collation co on co.oid = a.attcollation and a.attcollation <> 100
 where $USER_SCHEMAS and c.relkind in ('r', 'p', 'v', 'm') order by 2, 3, 4;
select 'ограничение', n.nspname, c.conrelid::regclass::text, c.conname, c.contype, c.convalidated, c.condeferrable,
       pg_get_constraintdef(c.oid)
  from pg_constraint c join pg_namespace n on n.oid = c.connamespace where $USER_SCHEMAS order by 2, 3, 4;
select 'индекс', schemaname, tablename, indexname, indexdef from pg_indexes i
  join pg_namespace n on n.nspname = i.schemaname where $USER_SCHEMAS order by 2, 3, 4;
select 'комментарий', n.nspname, c.relname, coalesce(a.attname, ''), d.description
  from pg_description d join pg_class c on c.oid = d.objoid and d.classoid = 'pg_class'::regclass
  join pg_namespace n on n.oid = c.relnamespace
  left join pg_attribute a on a.attrelid = c.oid and a.attnum = d.objsubid and d.objsubid > 0
 where $USER_SCHEMAS order by 2, 3, 4;
select 'комментарий ограничения', n.nspname, c.conrelid::regclass::text, c.conname, d.description
  from pg_description d join pg_constraint c on c.oid = d.objoid and d.classoid = 'pg_constraint'::regclass
  join pg_namespace n on n.oid = c.connamespace where $USER_SCHEMAS order by 2, 3, 4;
select 'функция', n.nspname, p.oid::regprocedure::text, md5(pg_get_functiondef(p.oid)),
       coalesce(obj_description(p.oid, 'pg_proc'), '')
  from pg_proc p join pg_namespace n on n.oid = p.pronamespace where $USER_SCHEMAS and p.prokind in ('f', 'p') order by 2, 3;
select 'представление', n.nspname, c.relname, c.relkind, md5(pg_get_viewdef(c.oid))
  from pg_class c join pg_namespace n on n.oid = c.relnamespace where $USER_SCHEMAS and c.relkind in ('v', 'm') order by 2, 3;
select 'последовательность', s.schemaname, s.sequencename, s.data_type, s.start_value, s.increment_by, coalesce(s.last_value::text, '')
  from pg_sequences s join pg_namespace n on n.nspname = s.schemaname where $USER_SCHEMAS order by 2, 3;
"
# Отпечаток каждой таблицы: схема.таблица, строк, сумма первых 64 бит md5 текста строки (от порядка строк не зависит).
FINGERPRINT_SQL="
select format('select %L, count(*), coalesce(sum((''x'' || left(md5(hh_row_::text), 16))::bit(64)::bigint::numeric), 0) from %I.%I hh_row_',
              n.nspname || '.' || c.relname, n.nspname, c.relname)
  from pg_class c join pg_namespace n on n.oid = c.relnamespace
 where $USER_SCHEMAS and c.relkind in ('r', 'p', 'm') order by n.nspname, c.relname
\\gexec
"

describe() {  # describe БАЗА ПАПКА
  local db="$1" out="$2" t0
  mkdir -p "$out"
  t0=$(now)
  printf '%s\n' "$DESCRIBE_SQL" | PGOPTIONS="${PGOPTIONS:-} $SESSION" qa -d "$db" -f - > "$out/schema.txt"
  printf '%s\n' "$FINGERPRINT_SQL" | PGOPTIONS="${PGOPTIONS:-} $SESSION" qa -d "$db" -f - > "$out/rows.txt"
  echo "описание $db: схем $(grep -c '^итого' "$out/schema.txt"), таблиц $(wc -l < "$out/rows.txt" | tr -d ' '), строк $(awk -F '\t' '{ s += $2 } END { print s + 0 }' "$out/rows.txt") — $(( $(now) - t0 )) с"
}

compare() {  # compare ПАПКА1 ПАПКА2 → код 0/1, отчёт в stdout
  local a="$1" b="$2" bad=0
  if diff -u --label "$(basename "$a")" --label "$(basename "$b")" "$a/schema.txt" "$b/schema.txt" > "$b/diff-schema.txt"; then
    echo "(2) описание схем — как у загруженной: $(grep -c '^итого' "$b/schema.txt") схем; столбцов $(grep -c '^столбец' "$b/schema.txt"), ограничений $(grep -c '^ограничение' "$b/schema.txt") (NOT VALID $(awk -F '\t' '$1 == "ограничение" && $6 == "f"' "$b/schema.txt" | wc -l | tr -d ' ')), индексов $(grep -c '^индекс' "$b/schema.txt"), комментариев $(grep -c '^комментарий' "$b/schema.txt"), функций $(grep -c '^функция' "$b/schema.txt")"
  else
    echo "(2) НЕТ: описание схем — не как у загруженной:"; head -n 40 "$b/diff-schema.txt"; bad=1
  fi
  if diff -u --label "$(basename "$a")" --label "$(basename "$b")" "$a/rows.txt" "$b/rows.txt" > "$b/diff-rows.txt"; then
    echo "(3) отпечатки всех $(wc -l < "$b/rows.txt" | tr -d ' ') таблиц ($(awk -F '\t' '{ s += $2 } END { print s + 0 }' "$b/rows.txt") строк) — как у загруженной"
  else
    echo "(3) НЕТ: отпечатки строк (таблица, строк, сумма хешей) — не как у загруженной:"; head -n 40 "$b/diff-rows.txt"; bad=1
  fi
  return "$bad"
}

dump() {  # dump БАЗА ФАЙЛ
  local t0
  t0=$(now)
  rm -f "$2"
  pg_dump -d "$1" -Fc --compress=gzip --no-owner --no-privileges -f "$2"
  echo "дамп: $(basename "$2") — $(size_of "$2") байт ($(( $(size_of "$2") / 1048576 )) МиБ), $(pg_dump --version | awk '{ print $1, $3 }'), $(( $(now) - t0 )) с"
}

restore() {  # restore ФАЙЛ БАЗА ЗАМЕНИТЬ ПОТОКОВ
  local file="$1" db="$2" replace="$3" jobs="$4" t0
  t0=$(now)
  if [ "$(qa -d "$MAINT" -c "select count(*) from pg_database where datname = '$db'")" != 0 ]; then
    [ "$replace" = 1 ] || die "база $db уже есть (--replace — пересоздать)"
    q -d "$MAINT" -c "DROP DATABASE \"$db\" WITH (FORCE)"
  fi
  q -d "$MAINT" -c "CREATE DATABASE \"$db\" TEMPLATE template0 ENCODING 'UTF8' LOCALE 'C.UTF-8'" 2>/dev/null \
    || q -d "$MAINT" -c "CREATE DATABASE \"$db\" TEMPLATE template0 ENCODING 'UTF8' LC_COLLATE 'C'"
  # (1) как у пользователя: pg_restore --no-owner --exit-on-error -j N, затем ANALYZE
  pg_restore -d "$db" --no-owner --exit-on-error -j "$jobs" "$file"
  q -d "$db" -c ANALYZE
  echo "(1) pg_restore --no-owner --exit-on-error -j $jobs в чистую базу $db — без ошибок; с ANALYZE — $(( $(now) - t0 )) с"
}

CMD="${1:-}"
[ -n "$CMD" ] || usage
shift
DB='' FILE='' OUT='' RDB='' DROP=0 PGCHECK=0 JOBS="$(cpus)" REPLACE=0 MAINT=postgres ARGS=()
while [ $# -gt 0 ]; do
  case "$1" in
    --db) DB="${2:?}"; shift ;;
    --file) FILE="${2:?}"; shift ;;
    --out) OUT="${2:?}"; shift ;;
    --restore-db) RDB="${2:?}"; shift ;;
    --drop-loaded) DROP=1 ;;
    --pg-check) PGCHECK=1 ;;
    --jobs) JOBS="${2:?}"; shift ;;
    --replace) REPLACE=1 ;;
    --maintenance-db) MAINT="${2:?}"; shift ;;
    -h | --help) usage ;;
    --*) echo "неизвестный параметр: $1" >&2; usage ;;
    *) ARGS+=("$1") ;;
  esac
  shift
done

case "$CMD" in
  describe) [ -n "$DB" ] && [ -n "$OUT" ] || usage; describe "$DB" "$OUT" ;;
  dump) [ -n "$DB" ] && [ -n "$FILE" ] || usage; dump "$DB" "$FILE" ;;
  restore) [ -n "$DB" ] && [ -n "$FILE" ] || usage; restore "$FILE" "$DB" "$REPLACE" "$JOBS" ;;
  compare) [ "${#ARGS[@]}" = 2 ] || usage; compare "${ARGS[0]}" "${ARGS[1]}" ;;
  all)
    [ -n "$DB" ] && [ -n "$FILE" ] || usage
    [ -n "$RDB" ] || RDB="${DB}_restored"
    [ "$RDB" != "$DB" ] || die "--restore-db — другая база, не $DB"
    mkdir -p "$(dirname "$FILE")"
    FILE="$(cd "$(dirname "$FILE")" && pwd)/$(basename "$FILE")"
    W="${FILE%.dump}.check"
    rm -rf "$W"; mkdir -p "$W"
    {
      dump "$DB" "$FILE"
      describe "$DB" "$W/loaded"
      if [ "$PGCHECK" = 1 ]; then  # инварианты наборов — со стопом (итог — ниже, после сверки), вывод — для (4)
        if bash "$SELF_DIR/pg-check-world.sh" --db "$DB" --out "$W/loaded/pg-check" > "$W/loaded/pg-check.log" 2>&1; then
          echo "pg-check наборов по схемам загруженной: $(tail -n 1 "$W/loaded/pg-check.log")"
        else
          echo "pg-check наборов по схемам загруженной — НЕТ: $(grep -c 'НАРУШЕНИЕ' "$W/loaded/pg-check.log") нарушений (см. $W/loaded/pg-check.log)"
          : > "$W/loaded/pg-check.failed"
        fi
      fi
      if [ "$DROP" = 1 ]; then
        q -d "$MAINT" -c "DROP DATABASE \"$DB\" WITH (FORCE)"
        echo "загруженная база $DB удалена (--drop-loaded): сверка — с её описанием в файле"
      fi
      restore "$FILE" "$RDB" 1 "$JOBS"
      describe "$RDB" "$W/restored"
    } 2>&1 | tee "$W/report.txt"
    status=0
    compare "$W/loaded" "$W/restored" 2>&1 | tee -a "$W/report.txt" || status=1
    if [ "$PGCHECK" = 1 ]; then
      bash "$SELF_DIR/pg-check-world.sh" --db "$RDB" --out "$W/restored/pg-check" > "$W/restored/pg-check.log" 2>&1 || true
      : > "$W/diff-pg-check.txt"
      for f in "$W/loaded/pg-check"/*.txt "$W/restored/pg-check"/*.txt; do
        [ -f "$f" ] || continue
        n="$(basename "$f")"
        diff -u --label "loaded/$n" --label "restored/$n" "$W/loaded/pg-check/$n" "$W/restored/pg-check/$n" >> "$W/diff-pg-check.txt" 2>&1 || true
      done
      if [ -f "$W/loaded/pg-check.failed" ]; then
        echo "(4) НЕТ: инварианты наборов в загруженной нарушены — $W/loaded/pg-check.log" | tee -a "$W/report.txt"
        status=1
      fi
      if [ ! -s "$W/diff-pg-check.txt" ]; then
        echo "(4) pg-check наборов по схемам — тот же вывод ($(cat "$W/restored/pg-check"/*.txt | wc -l | tr -d ' ') строк)" | tee -a "$W/report.txt"
      else
        echo "(4) НЕТ: pg-check в восстановленной базе выводит другое:" | tee -a "$W/report.txt"; head -n 40 "$W/diff-pg-check.txt" | tee -a "$W/report.txt"
        status=1
      fi
    fi
    if [ "$status" = 0 ]; then echo "дамп сверен: $FILE" | tee -a "$W/report.txt"
    else echo "ДАМП НЕ СОВПАЛ С ЗАГРУЖЕННОЙ БАЗОЙ" | tee -a "$W/report.txt"; fi
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
      { echo "### Готовая общая база: $(basename "$FILE")"; echo; echo '```'; cat "$W/report.txt"
        echo "sha256 $( (sha256sum "$FILE" 2>/dev/null || shasum -a 256 "$FILE") | cut -d' ' -f1)"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
    fi
    exit "$status" ;;
  *) usage ;;
esac
