#!/usr/bin/env bash
# Тест: slice.sh run в Git Bash отдаёт Java пути в её виде (/d/… → D:/…). Без Windows: подменные uname (MINGW64),
# cygpath и java (пишет свои аргументы) во временной папке; slice.sh — копией в своём корне (сборка не трогается).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
T="$(mktemp -d)"
trap 'rm -rf "$T"' EXIT
mkdir -p "$T/root/world/slice" "$T/root/target/world-slice/classes/io" "$T/bin" "$T/jdk/bin" "$T/state/truth"
cp "$HERE/slice.sh" "$T/root/world/slice/slice.sh"
printf '{}' > "$T/state/truth/manifest.json"
cat > "$T/bin/uname" <<'X'
#!/usr/bin/env bash
echo MINGW64_NT-10.0
X
cat > "$T/bin/cygpath" <<'X'
#!/usr/bin/env bash
# -m ПУТЬ: /d/a → D:/a, прочее абсолютное → C:/msys64/…; -u ПУТЬ — как есть
mode="$1"; p="$2"
if [ "$mode" = -m ]; then
  if [[ "$p" =~ ^/([a-zA-Z])/(.*)$ ]]; then printf '%s:/%s\n' "${BASH_REMATCH[1]^^}" "${BASH_REMATCH[2]}";
  elif [[ "$p" == /* ]]; then printf 'C:/msys64%s\n' "$p"; else printf '%s\n' "$p"; fi
else printf '%s\n' "$p"; fi
X
cat > "$T/jdk/bin/java" <<X
#!/usr/bin/env bash
printf '%s\n' "\$*" >> "$T/java.log"
X
chmod +x "$T/bin/uname" "$T/bin/cygpath" "$T/jdk/bin/java"
PATH="$T/bin:$PATH" JAVA_HOME="$T/jdk" bash "$T/root/world/slice/slice.sh" run --out /d/hh-slice/out \
  --state "$T/state" --full '/d/hh-full/{code}' --links /d/hh/links.csv > "$T/out.log" 2>&1 || true
fail=0
want() { grep -qF -- "$1" "$T/java.log" || { echo "НЕТ в аргументах Java: $1"; fail=1; }; }
[ -s "$T/java.log" ] || { echo "Java не звалась:"; cat "$T/out.log"; exit 1; }
want "--full D:/hh-full/{code}"
want "--state C:/msys64$T/state"
want "--out D:/hh-slice/out"
want "--links D:/hh/links.csv"
want "-Ddata.root=C:/msys64$T/root"
if grep -qE -- '--(full|state|out|links) /' "$T/java.log"; then echo "путь Git Bash ушёл в Java как есть:"; cat "$T/java.log"; fail=1; fi
[ "$fail" = 0 ] && echo "пути Git Bash → Java: OK ($(wc -l < "$T/java.log") запусков Java)"
exit "$fail"
