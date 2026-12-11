#!/usr/bin/env bash
# Входы набора по паспорту (inputs=…, input.<имя>.*): каждый — из выпуска этого репозитория (release) или по ссылке
# (url: curl), затем сверка с эталонной суммой (sha256_tsv — содержимого разжатого .tsv.gz, sha256 — файла). Путь ко
# входу — в переменную <КОД>_<ИМЯ> ($GITHUB_ENV, без него — на экран; на Windows — D:/…): её читают генератор и тесты.
#
# Раскладка — та же, что генератор ищет сам: ПАПКА/<файл>, а у двух входов с одним именем файла (города «Мира» и
# города «Кременъ» — оба cities.tsv.gz) — ПАПКА/<имя>/<файл>. Поэтому на своей машине хватает
#   bash tools/ci/inputs.sh КОД КОД/work
# — и генератор найдёт входы без переменных (по умолчанию он смотрит в КОД/work).
#
# Выпуск: gh release download, если gh вошёл (в CI — GH_TOKEN), иначе curl со страницы выпуска (репозиторий открытый;
# GITHUB_REPOSITORY по умолчанию — Hammerhall/hammerhall-data). Файл больше 2 ГиБ лежит в выпуске частями
# <файл>.001, <файл>.002, … — части скачиваются и склеиваются в тот самый файл.
# Запуск: tools/ci/inputs.sh КОД ПАПКА   (Python — PYTHON, по умолчанию python, нет его — python3)
set -euo pipefail
. "$(dirname "$0")/passport.sh"
CODE="$1"
mkdir -p "$2"
DIR="$(cd "$2" && pwd)"
REPO="${GITHUB_REPOSITORY:-Hammerhall/hammerhall-data}"
PY="${PYTHON:-python}"
command -v "$PY" >/dev/null 2>&1 || PY=python3
case "$(uname -s)" in MINGW* | MSYS* | CYGWIN*) WIN=1 ;; *) WIN=0 ;; esac
if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then GH=1; else GH=0; fi

NAMES="$(passport "$CODE" inputs)"
FILES=""
for NAME in $NAMES; do FILES="$FILES $(passport "$CODE" "input.$NAME.file")"; done

# Имена файлов выпусков (gh): список читается целиком в переменную — один запрос на выпуск, — и имя ищется в ней, не в
# трубе. Было `gh release view … | grep -qxF ФАЙЛ`: grep -q выходит на первом совпадении, gh падает на записи в закрытую
# трубу (SIGPIPE; на Windows — «write /dev/stdout: The pipe is being closed»), с pipefail условие ложно — и шаг шёл за
# частями ФАЙЛ.001…, которых нет («no assets match the file pattern»). Чем больше файлов в выпуске, тем чаще.
ASSETS=""   # строки «выпуск/файл» прочитанных выпусков (в именах выпусков и файлов «/» нет)
LISTED=" "  # прочитанные выпуски, через пробел

# release_assets ВЫПУСК — имена файлов выпуска в ASSETS (один раз на выпуск); gh не ответил — повтор через 5, 10, 20 с,
# потом стоп
release_assets() {
  local rel="$1" out="" d n
  case "$LISTED" in *" $rel "*) return 0 ;; esac
  for d in 5 10 20 -; do
    if out="$(gh release view "$rel" --repo "$REPO" --json assets --jq '.assets[].name')"; then break; fi
    [ "$d" != - ] || fail "выпуск $rel: список файлов не прочитан — gh release view не ответил 4 раза"
    echo "выпуск $rel: список файлов не прочитан (gh release view) — повтор через $d с"
    sleep "$d"
  done
  while IFS= read -r n; do
    n="${n%$'\r'}"
    [ -z "$n" ] || ASSETS="$ASSETS$rel/$n"$'\n'
  done <<< "$out"
  LISTED="$LISTED$rel "
}

# has_asset ВЫПУСК ФАЙЛ — ФАЙЛ есть среди файлов выпуска (после release_assets)
has_asset() { grep -qxF -- "$1/$2" <<< "$ASSETS"; }

# release_get ВЫПУСК ФАЙЛ ПАПКА — файл выпуска (или его части, склеенные по порядку) в ПАПКА/ФАЙЛ
release_get() {
  local rel="$1" file="$2" dir="$3" base i part
  rm -f "$dir/$file" "$dir/$file".[0-9][0-9][0-9]
  if [ "$GH" = 1 ]; then
    release_assets "$rel"
    if has_asset "$rel" "$file"; then
      gh release download "$rel" --repo "$REPO" --pattern "$file" --dir "$dir"
    elif has_asset "$rel" "$file.001"; then
      gh release download "$rel" --repo "$REPO" --pattern "$file.[0-9][0-9][0-9]" --dir "$dir"
    else
      fail "выпуск $rel: нет ни $file, ни его частей $file.001… (файлов в выпуске — $(awk -v p="$rel/" 'index($0, p) == 1 {n++} END {print n + 0}' <<< "$ASSETS"))"
    fi
  else
    base="https://github.com/$REPO/releases/download/$rel"
    if ! curl -fsSL --retry 5 --retry-delay 3 -o "$dir/$file" "$base/$file"; then
      rm -f "$dir/$file"
      for i in $(seq 1 999); do
        part="$file.$(printf '%03d' "$i")"
        curl -fsSL --retry 5 --retry-delay 3 -o "$dir/$part" "$base/$part" || { rm -f "$dir/$part"; break; }
      done
    fi
  fi
  if [ ! -f "$dir/$file" ]; then
    compgen -G "$dir/$file.[0-9][0-9][0-9]" >/dev/null || fail "выпуск $rel: нет ни $file, ни его частей $file.001…"
    cat "$dir/$file".[0-9][0-9][0-9] > "$dir/$file"
    echo "вход $file: склеен из частей $(ls "$dir/$file".[0-9][0-9][0-9] | wc -l | tr -d ' ')"
    rm -f "$dir/$file".[0-9][0-9][0-9]
  fi
}

for NAME in $NAMES; do
  FILE="$(passport "$CODE" "input.$NAME.file")"
  RELEASE="$(passport "$CODE" "input.$NAME.release")"
  URL="$(passport "$CODE" "input.$NAME.url")"
  WANT_TSV="$(passport "$CODE" "input.$NAME.sha256_tsv")"
  WANT_RAW="$(passport "$CODE" "input.$NAME.sha256")"
  [[ "$FILE" =~ ^[A-Za-z0-9._-]+$ ]] || fail "$CODE/dataset.properties: input.$NAME.file=«$FILE» — нужно имя файла"
  SAME=0
  for F in $FILES; do [ "$F" = "$FILE" ] && SAME=$((SAME + 1)); done
  if [ "$SAME" -gt 1 ]; then D="$DIR/$NAME"; else D="$DIR"; fi
  mkdir -p "$D"
  if [ -n "$RELEASE" ]; then
    release_get "$RELEASE" "$FILE" "$D"
  elif [ -n "$URL" ]; then
    curl -fsSL --retry 5 --retry-delay 3 -o "$D/$FILE" "$URL"
  else
    fail "$CODE/dataset.properties: у входа $NAME нет ни input.$NAME.release, ни input.$NAME.url"
  fi
  if [ -n "$WANT_TSV" ]; then
    KIND=tsv; SUM=sha256_tsv; WANT="$WANT_TSV"
  elif [ -n "$WANT_RAW" ]; then
    KIND=raw; SUM=sha256; WANT="$WANT_RAW"
  else
    fail "$CODE/dataset.properties: у входа $NAME нет эталонной суммы (input.$NAME.sha256_tsv или input.$NAME.sha256)"
  fi
  P="$D/$FILE"
  [ "$WIN" = 1 ] && P="$(cygpath -m "$P")"
  HAVE="$("$PY" -X utf8 -I -c '
import gzip, hashlib, sys
path, kind = sys.argv[1], sys.argv[2]
h = hashlib.sha256()
with (gzip.open(path, "rb") if kind == "tsv" else open(path, "rb")) as f:
    for chunk in iter(lambda: f.read(1 << 20), b""):
        h.update(chunk)
print(h.hexdigest())' "$P" "$KIND")"
  [ "$HAVE" = "$WANT" ] || fail "вход $NAME ($FILE): $SUM $HAVE, в паспорте $WANT — не тот файл"
  VAR="$(printf '%s_%s' "$CODE" "$NAME" | tr '[:lower:]' '[:upper:]')"
  echo "вход $NAME: $FILE — сумма совпала с паспортом; $VAR=$P"
  echo "$VAR=$P" >> "${GITHUB_ENV:-/dev/null}"
done
