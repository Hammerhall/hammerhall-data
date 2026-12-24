#!/usr/bin/env bash
# Что собирает workflow world.yml: тег world-db-vN — выпуск общей базы (снимок среза — из паспорта, small и medium,
# выпуск после одобрения); тег world-slice-<ГГГГММДД> — снимок среза (черновик выпуска с этим тегом: проверка файлов
# и slice.json, small строго, выпуск снимка после одобрения); ручной запуск — снимок из поля «slice» (пусто — из
# паспорта), small и по желанию medium, без выпуска. Паспорт — world/world.properties (tools/world_passport.py).
# Итог — строки «ключ=значение» в $GITHUB_OUTPUT (без него — на экран): mode (db | slice | manual), version, slice
# (тег снимка), environment, medium («1» — собирать medium), profiles (какие профили снимка проверять в задаче «Снимок
# среза»: у тега снимка — оба, иначе small; medium проверяет задача medium).
# Переменные: EVENT — github.event_name, TAG — github.ref_name, INPUT_SLICE, INPUT_MEDIUM — поля ручного запуска.
set -euo pipefail
. "$(dirname "$0")/passport.sh"
PY="${PYTHON:-python}"
command -v "$PY" >/dev/null 2>&1 || PY=python3

[ -f "$ROOT/world/world.properties" ] || fail "нет паспорта базы world/world.properties"
VERSION="$(passport world version)"
ENVIRONMENT="$(passport world release.environment)"
PINNED="$(passport world slice.release)"
[[ "$VERSION" =~ ^world-db-v[1-9][0-9]*$ ]] || fail "world/world.properties: version=$VERSION — не world-db-vN"
[ "$ENVIRONMENT" = world-db-release ] || fail "world/world.properties: release.environment=$ENVIRONMENT, ждали world-db-release"

# slice_tag ТЕГ — тег снимка: world-slice-<ГГГГММДД>, дата есть в календаре
slice_tag() {
  [[ "$1" =~ ^world-slice-([0-9]{8})$ ]] || fail "«$1» — не тег снимка world-slice-<ГГГГММДД> (например, world-slice-20261224)"
  [ "$(date -u -d "${BASH_REMATCH[1]}" +%Y%m%d 2>/dev/null)" = "${BASH_REMATCH[1]}" ] \
    || fail "тег $1: даты ${BASH_REMATCH[1]} нет в календаре"
}

STRICT=""
if [ "${EVENT:-}" = push ]; then
  case "${TAG:-}" in
    world-db-v*)
      [[ "$TAG" =~ ^world-db-v[1-9][0-9]*$ ]] || fail "тег «$TAG» — не world-db-vN (например, world-db-v1)"
      [ "$TAG" = "$VERSION" ] || fail "тег $TAG, а версия базы в world/world.properties — $VERSION"
      [ -n "$PINNED" ] || fail "тег $TAG: в паспорте нет снимка среза (slice.release пусто) — сначала снимок world-slice-<дата> и его суммы в паспорт"
      MODE=db SLICE="$PINNED" MEDIUM=1 PROFILES=small STRICT=--strict
      ;;
    world-slice-*)
      slice_tag "$TAG"
      MODE=slice SLICE="$TAG" MEDIUM="" PROFILES="small medium"
      ;;
    *) fail "тег «$TAG» — ни world-db-vN, ни world-slice-<ГГГГММДД>" ;;
  esac
else
  MODE=manual SLICE="${INPUT_SLICE:-}"
  SLICE="${SLICE//[[:space:]]/}"
  [ -n "$SLICE" ] || SLICE="$PINNED"
  [ -n "$SLICE" ] || fail "снимка среза нет ни в поле «slice», ни в паспорте (slice.release) — укажи тег world-slice-<ГГГГММДД>"
  slice_tag "$SLICE"
  MEDIUM=""
  [ "${INPUT_MEDIUM:-false}" = true ] && MEDIUM=1
  PROFILES=small
fi

# паспорт: строго (тег базы) — опись и снимок закреплены; иначе — замечания справкой
"$PY" -X utf8 -I "$ROOT/tools/world_passport.py" $STRICT || fail "паспорт world/world.properties — замечания выше"

{
  echo "mode=$MODE"
  echo "version=$VERSION"
  echo "slice=$SLICE"
  echo "environment=$ENVIRONMENT"
  echo "medium=$MEDIUM"
  echo "profiles=$PROFILES"
} >> "${GITHUB_OUTPUT:-/dev/stdout}"
case "$MODE" in
  db) WHAT="выпуск **$VERSION** — снимок среза \`$SLICE\`, small и medium, выпуск после одобрения в \`$ENVIRONMENT\`" ;;
  slice) WHAT="снимок среза **$SLICE** — файлы и slice.json, small строго, выпуск снимка после одобрения в \`$ENVIRONMENT\`" ;;
  *) WHAT="ручной запуск — снимок \`$SLICE\`, small${MEDIUM:+ и medium}, без выпуска" ;;
esac
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then echo "Общая база мира: $WHAT" >> "$GITHUB_STEP_SUMMARY"; fi
echo "общая база мира: ${WHAT//\*\*/}"
