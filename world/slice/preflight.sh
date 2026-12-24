#!/usr/bin/env bash
# Проба среза перед долгим прогоном: те же инструменты, та же Java и те же пути, что у него, — на мини-мире (2,7 МБ,
# в репозитории) и на самом маленьком выпуске («Мир», ≈ 4 МБ). ≈ 1–3 мин; full остальных наборов не качается.
#   world/slice/slice.sh preflight ПАПКА [--no-net]        ПАПКА — новая или от прошлой пробы; после удачной — удаляется
# (1) входы: Python, gh или curl, суммы — манифесты двенадцати выпусков (tools/ci/inputs.sh); (2) докачка: начало файла
# «Мира» скачано заранее, slice.sh fetch продолжает с места, суммы — как в manifest.json; (3) мини-мир: run (истина,
# проходы, сборка, отчёт) → verify → pack, строки и sha256_tsv каждой таблицы — как в эталоне мини-мира, SHA256SUMS —
# в одном виде; (4) tar: архив снимка распаковывается; (5) генератор «Бильскирнира» собирается и пишет свою схему — ту
# же, что в репозитории. --no-net — без (1) и (2). Код 0 — всё сошлось; 1 — нет (шаг и конец журнала — на экране).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
. "$HERE/../../tools/ci/passport.sh"
case "$(uname -s)" in MINGW* | MSYS* | CYGWIN*) WIN=1 ;; *) WIN=0 ;; esac
jpath() { if [ "$WIN" = 1 ]; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
DIR="" NET=1
for a in "$@"; do case "$a" in --no-net) NET=0 ;; -*) DIR=""; break ;; *) DIR="$a" ;; esac; done
[ -n "$DIR" ] || { sed -n '2,/^set /p' "$0" | sed '$d'; exit 2; }
if [ -e "$DIR" ] && [ ! -e "$DIR/.preflight" ] && [ -n "$(ls -A "$DIR")" ]; then echo "проба: в $DIR чужие файлы — нужна новая папка"; exit 2; fi
rm -rf "$DIR"
mkdir -p "$DIR/log"
: > "$DIR/.preflight"
DIR="$(cd "$DIR" && pwd)"
T0=$SECONDS
export JAVA_XMX="${PREFLIGHT_XMX:-1g}"
SL=(bash "$HERE/slice.sh")

# step ИМЯ «что» КОМАНДА … — шаг с журналом; провал — конец журнала и код 1
step() {
  local name="$1" what="$2" t=$SECONDS
  shift 2
  if "$@" > "$DIR/log/$name.log" 2>&1; then echo "  проба: $what — ОК ($((SECONDS - t)) с)"; return 0; fi
  echo "  проба: $what — НЕ ПРОШЛА; конец журнала $DIR/log/$name.log:"
  grep -av 'Picked up' "$DIR/log/$name.log" | tail -n 25 | sed 's/^/    /'
  exit 1
}

resume() {
  local url="${SLICE_RELEASES:-https://github.com/Hammerhall/hammerhall-data/releases/download}/wld-data-v1/cities.tsv.gz"
  mkdir -p "$DIR/net/wld"
  curl -fsSL -r 0-99999 -o "$DIR/net/wld/cities.tsv.gz" "$url"
  echo "начало cities.tsv.gz: $(wc -c < "$DIR/net/wld/cities.tsv.gz") байт"
  "${SL[@]}" fetch wld "$(jpath "$DIR/net")/wld"
  [ -f "$DIR/net/wld/.complete" ]
}
mini_run() {
  # пути — как у блока сборки: D:/… и для bash, и для Java; --fetch — без сети: все файлы отмечены скачанными
  local d; d="$(jpath "$DIR")"
  SLICE_RELEASES=http://127.0.0.1:9/no-net GET_TRIES=1 "${SL[@]}" run --full "$d/full/{code}" --fetch \
    --state "$d/state" --out "$d/out" --datasets wld,air,sto,auc,mov,gam,spt,bnk,net,crp,sup
}
mini_verify() {
  # мини-мир придуман не по правилам ядра: код 1 — ждали; сколько расхождений в каждом правиле — сверяет check
  local rc=0
  "${SL[@]}" verify --from "$(jpath "$DIR/out")" --state "$(jpath "$DIR/state")" || rc=$?
  [ "$rc" = 0 ] || [ "$rc" = 1 ] || return "$rc"
  [ -s "$DIR/out/world-small/verify.json" ] && [ -s "$DIR/out/world-medium/verify.json" ]
}
untar() {
  mkdir -p "$DIR/tar"
  cp "$DIR/pack/wld-data-v1-world-small.tar" "$DIR/tar/small.tar"
  (cd "$DIR/tar" && tar -xf small.tar)
  cmp "$DIR/tar/world-small/wld/manifest.json" "$DIR/out/world-small/wld/manifest.json"
}
generator() {
  (cd "$ROOT" && ./build.sh hld compile && ./build.sh hld exec schema --out "$(jpath "$DIR/schema")")
  cmp "$DIR/schema/schema-tables.sql" "$ROOT/hld/schema/schema-tables.sql"
}

pick_python || { echo "  проба: нет Python 3 (py -3, python3, python не запускаются) — НЕ ПРОШЛА"; exit 1; }
PYF() { "${PY[@]}" -X utf8 -I "$(jpath "$HERE/preflight.py")" "$1" "$(jpath "$2")"; }
if [ "$NET" = 1 ]; then
  step inputs "Python (${PY[*]}) и манифесты двенадцати выпусков" bash "$ROOT/tools/ci/inputs.sh" world "$DIR/manifests"
  step net "скачивание с места на выпуске «Мира»" resume
fi
step make "мини-мир в виде full" PYF make "$DIR/full"
step run "slice.sh run на мини-мире" mini_run
step verify "slice.sh verify" mini_verify
step pack "slice.sh pack" "${SL[@]}" pack --from "$DIR/out" --out "$DIR/pack"
step check "сверка с эталоном мини-мира" PYF check "$DIR"
step tar "распаковка архива tar" untar
step hld "генератор «Бильскирнира» — сборка и схема" generator
tail -n 1 "$DIR/log/check.log" | sed 's/^/  /'
rm -rf "$DIR" 2>/dev/null || echo "  ⚠ $DIR удалена не вся — удали потом"
echo "проба среза: всё сошлось ($((SECONDS - T0)) с)"
