#!/usr/bin/env bash
# Рабочая папка задачи общей базы: ./work — ссылка на папку на самом свободном диске раннера.
#
#   bash tools/ci/workdir.sh НУЖНО_ГБ [ХОЧЕТСЯ_ГБ]
#
# У раннера GitHub ubuntu-24.04 на / свободно ≈ 20 ГБ (обещано 14), а второй диск /mnt (свободно ≈ 65 ГБ) бывает не
# всегда — GitHub его не обещает: без него /mnt — просто папка на /. Поэтому диск выбирается по свободному месту, а не
# по имени. Свободно меньше ХОЧЕТСЯ_ГБ (нет — НУЖНО_ГБ) — на раннере GitHub (GITHUB_ACTIONS и ImageOS) с / убираются
# большие наборы инструментов образа, которых базе не нужно (Android SDK, GHC, .NET, Swift, CodeQL: ≈ 25–30 ГБ), по
# одному, пока не хватит. Меньше НУЖНО_ГБ и после этого — стоп сразу, а не через час на полном диске.
# Переменные (для проверок): WORKDIR_MNT — второй диск (/mnt), WORKDIR_SPARE — что убирать.
set -euo pipefail
. "$(dirname "$0")/passport.sh"
NEED="${1:?НУЖНО_ГБ}" WANT="${2:-$1}"
MNT="${WORKDIR_MNT:-/mnt}"
SPARE="${WORKDIR_SPARE:-/usr/local/lib/android /opt/hostedtoolcache/CodeQL /usr/local/.ghcup /usr/share/dotnet /usr/share/swift}"
[ ! -e work ] || fail "./work уже есть — рабочая папка делается один раз на задачу"
free_gb() { df -Pk "$1" | awk 'NR == 2 { print int($4 / 1048576) }'; }  # свободно, ГиБ
pick() {  # самый свободный из двух дисков → BEST, FREE
  BEST=. FREE="$(free_gb .)"
  if [ -d "$MNT" ]; then
    local m
    m="$(free_gb "$MNT")"
    if [ "$m" -gt "$FREE" ]; then BEST="$MNT" FREE="$m"; fi
  fi
}
pick
echo "свободно: $BEST — $FREE ГиБ (нужно $NEED, хочется $WANT)"
if [ "$FREE" -lt "$WANT" ] && [ "${GITHUB_ACTIONS:-}" = true ] && [ -n "${ImageOS:-}" ]; then
  for d in $SPARE; do
    [ -d "$d" ] || continue
    sudo rm -rf "$d"
    pick
    echo "убрано $d — свободно: $BEST — $FREE ГиБ"
    [ "$FREE" -lt "$WANT" ] || break
  done
fi
[ "$FREE" -ge "$NEED" ] || fail "на раннере мало места: свободно $FREE ГиБ ($BEST), нужно $NEED — перезапусти задачу (раннеры бывают с разными дисками)"
if [ "$BEST" = "$MNT" ]; then
  sudo mkdir -p "$MNT/work"
  sudo chown "$(id -u):$(id -g)" "$MNT/work"
  ln -s "$MNT/work" work
else
  mkdir work
fi
df -h . "$MNT" 2>/dev/null || df -h .
