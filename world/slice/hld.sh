#!/usr/bin/env bash
# Шаг «hld» среза мира: книга группы «Бильскирнир» — генератором набора в режиме среза, после одиннадцати наборов.
#   world/slice/hld.sh --out ПАПКА [--profiles world-small,world-medium] [--inputs КАТАЛОГ] [--fetch] [--free]
#                      [--inputs-check strict|warn] [--expected ОЖИДАНИЯ.json]
# У каждого профиля: ключи — десять таблиц среза соседей в ПАПКА/<профиль>/<код>/<таблица>.tsv.gz (sto orders,
# payments, returns, shipments; auc invoices, payments, settlements; mov payments; gam purchases; spt ticket_orders —
# читается столбец id) → `generate --profile small --slice ПАПКА/<профиль>` (метка профиля на строки не влияет) →
# самопроверка книги среза (HldSliceCheck: оборотка и 31 таблица = full, поле slice манифеста = ключам, ключи документов,
# проводок и доставок — строки среза, строки самопроверок генератора) → ПАПКА/<профиль>/hld/ (выпуск генератора),
# ПАПКА/<профиль>/hld-check.json, журнал — ПАПКА/<профиль>/hld-generate.log, отметка — ПАПКА/<профиль>/hld.done
# (повтор шага с отметкой — пропуск). Метку world-* в manifest.json ставит упаковка среза.
# Входы — те же 93 таблицы full одиннадцати соседей, что у любого профиля hld (≈ 6,7 ГБ сжатого, нужны разом):
# КАТАЛОГ в раскладке tools/ci/inputs.sh (по умолчанию hld/work); --fetch — скачать туда (tools/ci/inputs.sh, суммы
# сверяются), --free — удалить КАТАЛОГ в конце. --inputs-check warn и --expected — только для проб на чужих входах.
# Переменные: JAVA_HOME — JDK 25; HLD_XMX — куча генератора (по умолчанию 4g; пик ≈ 2 ГБ); SLICE_LOCK — файл замка:
# каждый запуск JVM — под flock (если задан и flock есть, как у slice.sh). Linux и Git Bash.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
case "$(uname -s)" in MINGW* | MSYS* | CYGWIN*) WIN=1 ;; *) WIN=0 ;; esac
upath() { if [ "$WIN" = 1 ]; then cygpath -u "$1"; else printf '%s' "$1"; fi; }
jpath() { if [ "$WIN" = 1 ]; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
. "$ROOT/tools/ci/passport.sh"
[ -z "${JAVA_HOME:-}" ] || JAVA_HOME="$(upath "$JAVA_HOME")"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
KEYS=(sto/orders sto/payments sto/returns sto/shipments auc/invoices auc/payments auc/settlements mov/payments
      gam/purchases spt/ticket_orders)

OUTDIR="" PROFILES="world-small,world-medium" INPUTS="$ROOT/hld/work" FETCH=0 FREE=0 MODE=strict
EXPECTED="$ROOT/hld/expected/hld-data-v1-full.json"
while [ $# -gt 0 ]; do
  case "$1" in
    --out) OUTDIR="$2"; shift 2 ;;
    --profiles) PROFILES="$2"; shift 2 ;;
    --inputs) INPUTS="$2"; shift 2 ;;
    --fetch) FETCH=1; shift ;;
    --free) FREE=1; shift ;;
    --inputs-check) MODE="$2"; shift 2 ;;
    --expected) EXPECTED="$2"; shift 2 ;;
    *) sed -n '2,16p' "$0"; exit 2 ;;
  esac
done
[ -n "$OUTDIR" ] || { sed -n '2,16p' "$0"; exit 2; }
[ "$MODE" = strict ] || [ "$MODE" = warn ] || { echo "--inputs-check strict | warn"; exit 2; }
OUTDIR="$(cd "$OUTDIR" && pwd)"

# --free: занятая папка (Windows: антивирус держит файл) — предупреждение, не провал готового шага
free_inputs() {
  [ -d "$INPUTS" ] || return 0
  if rm -rf "$INPUTS" 2>/dev/null; then echo "hld: входы удалены ($INPUTS)"
  else echo "⚠ hld: входы удалены не все — $INPUTS занята другой программой, удали её потом"; fi
}

# ключи всех профилей — до долгих шагов
IFS=',' read -r -a PROFS <<< "$PROFILES"
for p in "${PROFS[@]}"; do
  for k in "${KEYS[@]}"; do
    [ -f "$OUTDIR/$p/$k.tsv.gz" ] || { echo "hld: нет ключей среза $OUTDIR/$p/$k.tsv.gz — сначала одиннадцать наборов"; exit 1; }
  done
done

# все профили готовы (повтор прогона) — входы не качать: ≈ 6,7 ГБ
left=0
for p in "${PROFS[@]}"; do [ -f "$OUTDIR/$p/hld.done" ] && [ -f "$OUTDIR/$p/hld/manifest.json" ] || left=$((left + 1)); done
if [ "$left" = 0 ]; then
  echo "hld: все профили уже готовы (${PROFS[*]})"
  [ "$FREE" = 0 ] || free_inputs
  exit 0
fi

# входы: раскладка inputs.sh; не в hld/work — путём для каждого входа (--ИМЯ ПУТЬ)
if [ "$FETCH" = 1 ]; then
  mkdir -p "$INPUTS"
  echo "hld: входы → $INPUTS ($(date +%H:%M:%S), журнал — $OUTDIR/hld-inputs.log)"
  bash "$ROOT/tools/ci/inputs.sh" hld "$INPUTS" > "$OUTDIR/hld-inputs.log" 2>&1 \
    || { echo "hld: входы не собраны — $OUTDIR/hld-inputs.log (повтор той же команды продолжит с места):"; tail -n 5 "$OUTDIR/hld-inputs.log"; exit 1; }
fi
[ ! -d "$INPUTS" ] || INPUTS="$(cd "$INPUTS" && pwd)"
INARGS=()
NAMES="$(passport hld inputs)"
declare -A SEEN
for n in $NAMES; do f="$(passport hld "input.$n.file")"; SEEN[$f]=$(( ${SEEN[$f]:-0} + 1 )); done
for n in $NAMES; do
  f="$(passport hld "input.$n.file")"
  if [ "${SEEN[$f]}" -gt 1 ]; then path="$INPUTS/$n/$f"; else path="$INPUTS/$f"; fi
  [ -f "$path" ] || { echo "hld: нет входа $n ($path) — world/slice/hld.sh … --fetch или tools/ci/inputs.sh hld КАТАЛОГ"; exit 1; }
  INARGS+=("--$n" "$(jpath "$path")")
done

(cd "$ROOT" && ./build.sh hld compile)
LOCK=()
if [ -n "${SLICE_LOCK:-}" ]; then
  if command -v flock >/dev/null 2>&1; then LOCK=(flock "$SLICE_LOCK"); else echo "⚠ flock в этой системе нет — SLICE_LOCK не действует" >&2; fi
fi
# переименовать папку: Windows отказывает, пока в ней открыт хоть один файл (антивирус), — до шести попыток
mv_retry() {
  local n
  for n in 1 2 3 4 5; do mv "$1" "$2" 2>/dev/null && return 0; sleep 2; done
  mv "$1" "$2"
}
CP="$(jpath "$ROOT/target/hld/classes")"
for p in "${PROFS[@]}"; do
  P="$OUTDIR/$p"
  if [ -f "$P/hld.done" ] && [ -f "$P/hld/manifest.json" ]; then echo "hld $p: уже готово ($P/hld.done)"; continue; fi
  rm -rf "$P/hld.tmp" "$P/hld"
  echo "hld $p: generate --slice $P ($(date +%H:%M:%S))"
  if ! (cd "$ROOT" && JAVA_XMX="${HLD_XMX:-4g}" ${LOCK[@]+"${LOCK[@]}"} ./build.sh hld exec generate --profile small --slice "$(jpath "$P")" \
        --out "$(jpath "$P/hld.tmp")" --inputs "$MODE" "${INARGS[@]}") > "$P/hld-generate.log" 2>&1; then
    echo "hld $p: генератор не выпустил книгу — $P/hld-generate.log:"
    grep -E '^\s*НЕТ |НЕ ПРОЙДЕНА|Exception|Ошибка|ошибка' "$P/hld-generate.log" | head -20 || true
  fi
  if ! ${LOCK[@]+"${LOCK[@]}"} "$JAVA" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$CP" io.hammerhall.data.hld.slice.HldSliceCheck \
       --out "$(jpath "$P/hld.tmp")" --slice "$(jpath "$P")" --expected "$(jpath "$EXPECTED")" \
       --log "$(jpath "$P/hld-generate.log")" --json "$(jpath "$P/hld-check.json")"; then
    echo "hld $p: самопроверка книги среза не прошла — $P/hld-check.json"
    exit 1
  fi
  mv_retry "$P/hld.tmp" "$P/hld"
  date +%Y-%m-%dT%H:%M:%S > "$P/hld.done"
  echo "hld $p: готово → $P/hld ($(date +%H:%M:%S))"
done
[ "$FREE" = 0 ] || free_inputs
