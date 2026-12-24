# Чтение паспорта набора (<код>/dataset.properties) из bash — подключается точкой:
#   . tools/ci/passport.sh; passport sto version        → sto-data-v1
# Паспорт — строки «ключ=значение» (без пробелов вокруг «=», без экранирования), «#» — комментарий.
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

# passport КОД КЛЮЧ — значение ключа (пусто, если ключа нет); ключ сравнивается буквально (точки — не «любой символ»).
# Паспорт — <код>/dataset.properties; у папки без него — <код>/<код>.properties (общая база мира: world/world.properties,
# её входы — двенадцать выпусков, в том же виде input.<имя>.*)
passport() {
  local file="$ROOT/$1/dataset.properties"
  [ -f "$file" ] || file="$ROOT/$1/$1.properties"
  [ -f "$file" ] || return 1
  awk -v k="$2" 'index($0, k "=") == 1 { v = substr($0, length(k) + 2); sub(/\r$/, "", v); print v; exit }' "$file"
}

# fail ТЕКСТ — ошибка шага GitHub Actions (и в сводку запуска, если она есть)
fail() {
  echo "::error::$*"
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then echo "**Стоп:** $*" >> "$GITHUB_STEP_SUMMARY"; fi
  exit 1
}

# pick_python — Python 3 в массив PY: PYTHON, если задан, иначе первый, который считает: py -3, python3, python. Проверка —
# делом: в Windows «python» и «python3» бывают заглушкой магазина (есть в PATH, но не работает). Код 1 — ни одного нет
pick_python() {
  local try
  if [ -n "${PYTHON:-}" ]; then PY=("$PYTHON"); return 0; fi
  for try in "py -3" python3 python; do
    read -r -a PY <<< "$try"
    if [ "$("${PY[@]}" -X utf8 -I -c 'print(6 * 7)' 2>/dev/null | tr -d '\r')" = 42 ]; then return 0; fi
  done
  PY=()
  return 1
}
