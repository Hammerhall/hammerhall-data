#!/usr/bin/env bash
# Контрольные запросы двенадцати наборов в общей базе мира: <код>/pg-check.sql каждого набора — с search_path = <код>,
# как в отдельной базе набора (tools/pg-check.sh); схемы наборов в общей базе не меняются, поэтому и вывод — тот же.
# В отличие от tools/pg-check.sh — со стопом: инвариант с нарушениями — код 1.
#
#   bash world/pg-check-world.sh --db world [--out ПАПКА] [--datasets "КОД …"] [--mode profile|full|slice]
#        [--rules ФАЙЛ] [--expected ПАПКА] [--no-stop]
#
# Вывод набора — ПАПКА/<код>.txt (строка на запрос, «что: значение»), разбор — ПАПКА/<код>.lines.tsv (вид, нарушений,
# строка), итог — ПАПКА/summary.log. Подключение — PGHOST, PGPORT, PGUSER (как у psql); сеанс — TimeZone UTC (как в CI).
#
# Какая строка — инвариант (ждём 0):
#   * по умолчанию — строка со словом «нарушений» и числами за ним («… — нарушений 0», «нарушений 0, 0»,
#     «(нарушений): 0»), кроме строк «справка…»; остальное — справка;
#   * правила world/pg-check-rules.csv (dataset;match;kind;keys;note — match: начало строки вывода) перекрывают это:
#     invariant — инвариант без слова «нарушений» (после каждого слова keys первое число — 0; keys пусто — все числа
#     после match — 0), reference — справка,
#     not_for_slice — инвариант, но не в режиме slice: сводка мира против строк людей на срезе не сходится
#     (world-slice-spec.md, «Чего на срезе нет») — там она только печатается.
# Режим — из meta.settings (mode), если есть; иначе --mode (по умолчанию profile).
# --expected ПАПКА — ещё и весь вывод набора = ПАПКА/<код>.txt (справка — в ожиданиях профиля); разница — код 1.
# --no-stop — только отчёт, код 0 (сверка вывода двух баз — dump-world.sh).
# --reuse — запросов не выполнять: разобрать готовый вывод ПАПКА/<код>.txt (новые правила на старом выводе; нужен --mode
#   и --datasets, базы не нужно).
set -euo pipefail
export LC_ALL=C PGCLIENTENCODING=UTF8
SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SELF_DIR/.." && pwd)"
DEFAULT_DATASETS="wld air sto auc mov gam spt bnk crp net sup hld"

die() { echo "стоп: $*" >&2; exit 1; }
usage() { sed -n '2,/^set -euo/p' "${BASH_SOURCE[0]}" | sed '$d' | sed 's/^# \{0,1\}//'; exit 2; }
qa() { psql -X -q -v ON_ERROR_STOP=1 -At -F $'\t' "$@" | tr -d '\r'; }
now() { date +%s; }

DB='' OUT='' DATASETS='' MODE='' RULES="$SELF_DIR/pg-check-rules.csv" EXPECTED='' STOP=1 REUSE=0
while [ $# -gt 0 ]; do
  case "$1" in
    --db) DB="${2:?}"; shift ;;
    --out) OUT="${2:?}"; shift ;;
    --datasets) DATASETS="${2:?}"; shift ;;
    --mode) MODE="${2:?}"; shift ;;
    --rules) RULES="${2:?}"; shift ;;
    --expected) EXPECTED="${2:?}"; shift ;;
    --repo) REPO="${2:?}"; shift ;;
    --no-stop) STOP=0 ;;
    --reuse) REUSE=1 ;;
    -h | --help) usage ;;
    *) echo "неизвестный параметр: $1" >&2; usage ;;
  esac
  shift
done
if [ "$REUSE" = 1 ]; then
  [ -n "$OUT" ] && [ -n "$MODE" ] && [ -n "$DATASETS" ] || die "--reuse: нужны --out, --mode и --datasets"
  DB="${DB:-(вывод $OUT)}"
fi
[ -n "$DB" ] || usage
[ -n "$OUT" ] || OUT="./pg-check-$DB"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
[ "$REUSE" = 1 ] || rm -f "$OUT"/*.txt
rm -f "$OUT"/*.lines.tsv "$OUT"/*.diff
[ "$RULES" = none ] || [ -f "$RULES" ] || RULES=none

if [ -z "$MODE" ] && [ "$REUSE" = 0 ]; then
  MODE="$(qa -d "$DB" -c "select coalesce((select value from meta.settings where key = 'mode'), '') where to_regclass('meta.settings') is not null" 2>/dev/null || true)"
  [ -n "$MODE" ] || MODE=profile
fi
case "$MODE" in profile | full | slice) ;; *) die "--mode: profile, full или slice, а не «$MODE»" ;; esac
if [ -z "$DATASETS" ] && [ "$REUSE" = 0 ]; then  # схемы базы, у которых есть <код>/pg-check.sql: сначала двенадцать по графу, потом прочие
  for s in $DEFAULT_DATASETS $(qa -d "$DB" -c "select string_agg(nspname, ' ' order by nspname) from pg_namespace"); do
    case " $DATASETS " in *" $s "*) continue ;; esac
    [ -f "$REPO/$s/pg-check.sql" ] || continue
    [ "$(qa -d "$DB" -c "select count(*) from pg_namespace where nspname = '$s'")" = 1 ] || continue
    DATASETS="${DATASETS:+$DATASETS }$s"
  done
fi

# classify КОД ВЫВОД → строки «вид<TAB>нарушения(0/1)<TAB>строка»
classify() {
  awk -v code="$1" -v mode="$MODE" -v rules="$RULES" '
    BEGIN {
      FS = "\t"; n = 0; word = "нарушений"
      if (rules != "none") {
        while ((getline r < rules) > 0) {
          sub(/\r$/, "", r)
          if (r ~ /^#/ || r == "") continue
          split(r, f, ";")
          if (f[1] != code) continue
          n++; rm[n] = f[2]; rk[n] = f[3]; rw[n] = f[4]
        }
      }
    }
    function first_nonzero(s) {  # первое число в s — не 0 (числа нет — 0)
      if (!match(s, /[0-9]+/)) return 0
      return substr(s, RSTART, RLENGTH) + 0 != 0
    }
    function any_nonzero(s,   t) {  # в s есть число, отличное от 0
      t = s
      while (match(t, /[0-9]+/)) {
        if (substr(t, RSTART, RLENGTH) + 0 != 0) return 1
        t = substr(t, RSTART + RLENGTH)
      }
      return 0
    }
    function after_keys(s, keys,   k, m, i, t, p, bad) {  # после каждого вхождения каждого слова — первое число 0
      m = split(keys, k, "|"); bad = 0
      for (i = 1; i <= m; i++) {
        if (k[i] == "") continue
        t = s
        while ((p = index(t, k[i])) > 0) {
          t = substr(t, p + length(k[i]))
          if (first_nonzero(t)) bad = 1
        }
      }
      return bad
    }
    {
      line = $0; kind = ""; bad = 0; keys = ""; rest = ""
      for (i = 1; i <= n; i++) if (index(line, rm[i]) == 1) { kind = rk[i]; keys = rw[i]; rest = substr(line, length(rm[i]) + 1); break }
      if (kind == "") {  # по умолчанию: «нарушений» и числа сразу за ним (каждое вхождение), кроме справок
        if (line !~ /^справка/) {
          t = line
          while ((p = index(t, word)) > 0) {
            t = substr(t, p + length(word))
            u = t
            sub(/^[):]*[ ]*/, "", u)
            if (match(u, /^[0-9]+([ ]*[,\/+][ ]*[0-9]+)*/)) {
              kind = "invariant"
              if (any_nonzero(substr(u, 1, RLENGTH))) bad = 1
            }
          }
        }
        if (kind == "") kind = "reference"
      } else {
        if (kind == "not_for_slice") kind = (mode == "slice") ? "not_for_slice:reference" : "invariant"
        if (kind == "invariant") bad = (keys == "") ? any_nonzero(rest) : after_keys(rest, keys)
      }
      print kind "\t" bad "\t" line
    }' "$2"
}

say_sum() { echo "$*" | tee -a "$OUT/summary.log"; }
: > "$OUT/summary.log"
say_sum "pg-check наборов в общей базе $DB (режим $MODE; правила: $([ "$RULES" = none ] && echo нет || basename "$RULES"))"
total_bad=0 total_inv=0 total_lines=0 diffs=0 ran=0
for code in $DATASETS; do
  sql="$REPO/$code/pg-check.sql"
  [ -f "$sql" ] || { say_sum "  $code: нет $code/pg-check.sql — пропуск"; continue; }
  [[ "$code" =~ ^[a-z][a-z0-9_]*$ ]] || die "код набора «$code»"
  t0=$(now)
  if [ "$REUSE" = 1 ]; then
    [ -f "$OUT/$code.txt" ] || { say_sum "  $code: нет $OUT/$code.txt — пропуск"; continue; }
  else
    [ "$(qa -d "$DB" -c "select count(*) from pg_namespace where nspname = '$code'")" = 1 ] \
      || { say_sum "  $code: схемы нет в базе — пропуск"; continue; }
    PGOPTIONS="${PGOPTIONS:-} -c search_path=$code -c TimeZone=UTC" \
      psql -X -v ON_ERROR_STOP=1 -At -d "$DB" -f "$sql" 2> "$OUT/$code.err" | tr -d '\r' > "$OUT/$code.txt" \
      || { cat "$OUT/$code.err" >&2; die "$code: pg-check.sql не выполнился (ошибка запроса)"; }
    [ -s "$OUT/$code.err" ] || rm -f "$OUT/$code.err"
  fi
  classify "$code" "$OUT/$code.txt" > "$OUT/$code.lines.tsv"
  lines=$(wc -l < "$OUT/$code.txt" | tr -d ' ')
  inv=$(awk -F '\t' '$1 == "invariant"' "$OUT/$code.lines.tsv" | wc -l | tr -d ' ')
  nfs=$(awk -F '\t' '$1 == "not_for_slice:reference"' "$OUT/$code.lines.tsv" | wc -l | tr -d ' ')
  bad=$(awk -F '\t' '$2 == 1' "$OUT/$code.lines.tsv" | wc -l | tr -d ' ')
  ran=$((ran + 1)); total_lines=$((total_lines + lines)); total_inv=$((total_inv + inv)); total_bad=$((total_bad + bad))
  say_sum "  $code: строк $lines, инвариантов $inv$([ "$nfs" = 0 ] || echo ", не для среза $nfs"), с нарушениями $bad — $(( $(now) - t0 )) с"
  awk -F '\t' '$2 == 1 { print "    НАРУШЕНИЕ: " $3 }' "$OUT/$code.lines.tsv" | tee -a "$OUT/summary.log"
  if [ -n "$EXPECTED" ]; then
    if [ ! -f "$EXPECTED/$code.txt" ]; then
      say_sum "    НЕТ ожиданий $EXPECTED/$code.txt"; diffs=$((diffs + 1))
    elif ! diff -u --label "ожидания/$code.txt" --label "$DB/$code.txt" "$EXPECTED/$code.txt" "$OUT/$code.txt" > "$OUT/$code.diff"; then
      say_sum "    вывод — не как в ожиданиях:"; head -n 20 "$OUT/$code.diff" | sed 's/^/    /' | tee -a "$OUT/summary.log"
      diffs=$((diffs + 1))
    else
      rm -f "$OUT/$code.diff"
    fi
  fi
done
say_sum "итого: наборов $ran, строк $total_lines, инвариантов $total_inv, с нарушениями $total_bad$([ -z "$EXPECTED" ] || echo ", наборов с другим выводом, чем в ожиданиях, $diffs")"
if [ "$STOP" = 1 ] && { [ "$total_bad" != 0 ] || [ "$diffs" != 0 ]; }; then
  say_sum "СТОП: инварианты наборов в общей базе нарушены или вывод не как в ожиданиях"
  exit 1
fi
