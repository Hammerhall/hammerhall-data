#!/usr/bin/env bash
# Тест: slice.sh run и pack так, как их запускает Git Bash на Windows, — без Windows и без JVM. Подделки во временной
# папке: uname (MINGW64), cygpath, java (отвечает строками с CRLF, как println на Windows), curl (выпуски — папка www/,
# обрывы — по плану), sha256sum (« *имя», как в Git Bash), sleep. Диск «D:/» — папка «D:» рядом. Настоящие — bash, tar.
#   world/slice/test-windows.sh [СЛУЧАЙ …]
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
case "$(uname -s)" in
  MINGW* | MSYS* | CYGWIN*) echo "прогон в Git Bash: тест — подделка Windows для Linux и macOS, пропуск"; exit 0 ;;
esac
T="$(mktemp -d)"
trap 'rm -rf "$T"' EXIT
FAILED=0
CASE=""
bad() { echo "НЕТ  $CASE: $*"; FAILED=1; }
has() { grep -qF -- "$2" "$1" || { bad "в $(basename "$1") нет «$2»"; tail -n 15 "$T/out.log" | sed 's/^/       /'; }; }

mkdir -p "$T/bin" "$T/jdk/bin" "$T/sys"
# команды системы — кроме тех, которых в Git Bash нет (и rm: его подделка зовёт настоящий по прежнему PATH)
IFS=: read -r -a SYS <<< "$PATH"
for d in "${SYS[@]}"; do
  [ -d "$d" ] && find "$d" -maxdepth 1 \( -type f -o -type l \) ! -name flock ! -name nproc ! -name free ! -name runuser \
    ! -name unshare ! -name setsid ! -name rsync ! -name rm ! -name python ! -name python3 -exec ln -s -t "$T/sys" {} + 2>/dev/null || true
done
cat > "$T/bin/uname" <<'X'
#!/usr/bin/env bash
echo MINGW64_NT-10.0
X
cat > "$T/bin/cygpath" <<'X'
#!/usr/bin/env bash
# -m: /d/a → D:/a, прочее — как есть (подделка java читает файлы сама); -u — как есть
if [ "$1" = -m ] && [[ "$2" =~ ^/([a-z])/(.*)$ ]]; then printf '%s:/%s\n' "${BASH_REMATCH[1]^^}" "${BASH_REMATCH[2]}"; else printf '%s\n' "$2"; fi
X
cat > "$T/bin/sha256sum" <<'X'
#!/usr/bin/env bash
# Git Bash: двоичный режим — «сумма *имя»
/usr/bin/env -i PATH="$REAL_PATH" sha256sum "$@" | sed 's/^\([0-9a-f]\{64\}\)  /\1 */'
X
cat > "$T/bin/rm" <<'X'
#!/usr/bin/env bash
# занятый файл (антивирус): пока в $FAKE/busy строки «часть пути», rm -rf этой папки удаляет всё, кроме one.tsv.gz
real() { /usr/bin/env -i PATH="$REAL_PATH" rm "$@"; }
if [ "$1" = -rf ] && [ -s "$FAKE/busy" ] && [[ "$2" == *"$(head -n 1 "$FAKE/busy")" ]] && [ -d "$2" ]; then
  /usr/bin/env sed -i 1d "$FAKE/busy"
  find "$2" -mindepth 1 -type f ! -name one.tsv.gz -delete
  echo "rm: cannot remove '$2/one.tsv.gz': Device or resource busy" >&2; exit 1
fi
real "$@"
X
cat > "$T/bin/mv" <<'X'
#!/usr/bin/env bash
# в папке открыт файл: первые N раз ($FAKE/mv-busy) папка не переименовывается
n=$(cat "$FAKE/mv-busy" 2>/dev/null || echo 0)
if [ "$n" -gt 0 ]; then echo $((n - 1)) > "$FAKE/mv-busy"; echo "mv: cannot move '$1' to '$2': Permission denied" >&2; exit 1; fi
/usr/bin/env -i PATH="$REAL_PATH" mv "$@"
X
cat > "$T/bin/sleep" <<'X'
#!/usr/bin/env bash
echo "$1" >> "$FAKE/sleep.log"
X
cat > "$T/bin/curl" <<'X'
#!/usr/bin/env bash
# curl -C - -o ФАЙЛ URL: файл — из $FAKE/www/<выпуск>/<имя>; план обрывов — $FAKE/plan/<имя>: строка «N» — отдать ещё
# N байт и оборваться (код 56), «x» — нет сети (код 7); строк больше нет — отдать до конца; нет файла — 404 (код 22)
out="" url="" code=0
while [ $# -gt 0 ]; do
  case "$1" in -o) out="$2"; shift 2 ;; -w) code=1; shift 2 ;; -C | --*) [[ "$1" =~ ^--(retry-all-errors)$ ]] || shift; shift ;; -*) shift ;; *) url="$1"; shift ;; esac
done
src="$FAKE/www/${url#*/download/}" n="${url##*/}"
echo "$n" >> "$FAKE/curl.log"
if [ -s "$FAKE/plan/$n" ]; then
  act="$(head -n 1 "$FAKE/plan/$n")"; sed -i 1d "$FAKE/plan/$n"
  if [ "$act" = x ]; then [ "$code" = 0 ] || printf 000; exit 7; fi
  have=0; [ ! -f "$out" ] || have=$(wc -c < "$out")
  tail -c +$((have + 1)) "$src" | head -c "$act" >> "$out"
  [ "$code" = 0 ] || printf 200; exit 56
fi
if [ ! -f "$src" ]; then [ "$code" = 0 ] || printf 404; exit 22; fi
have=0; [ ! -f "$out" ] || have=$(wc -c < "$out")
tail -c +$((have + 1)) "$src" >> "$out"
[ "$code" = 0 ] || printf 200
X
cat > "$T/jdk/bin/java" <<'X'
#!/usr/bin/env bash
# подделка инструмента среза: наборы aaa, bbb и hld (строит генератор); вывод — с CRLF, как println на Windows
set -euo pipefail
while [ "$1" != io.hammerhall.data.world.slice.Main ]; do
  [ "$1" != io.hammerhall.data.hld.slice.HldSliceCheck ] || exit 0
  shift
done
shift
say() { printf '%s\r\n' "$*"; }
cmd="$1"; shift
pos="" state="" full="" out="" from=""
while [ $# -gt 0 ]; do
  case "$1" in --state) state="$2"; shift 2 ;; --full) full="$2"; shift 2 ;; --out) out="$2"; shift 2 ;; --from) from="$2"; shift 2 ;;
    --*) shift 2 ;; *) pos="$1"; shift ;; esac
done
echo "$cmd $pos" >> "$FAKE/java.log"
dir="${full//\{code\}/$pos}"
[ ! -e "$FAKE/java-fail-$cmd" ] || { echo "Exception: подделка" >&2; exit 1; }
case "$cmd" in
  files) sed 's/$/\r/' "$pos" ;;
  truth) mkdir -p "$state/truth"; echo ok > "$state/truth/manifest.json" ;;
  order) say "visit bbb"; say "visit aaa"; say "graph aaa"; say "graph bbb"; say "graph hld generated" ;;
  pretouch) [ -f "$from/t.tsv.gz" ] || { echo "pretouch: нет $from/t.tsv.gz"; exit 1; } ;;
  visit) [ -f "$dir/manifest.json" ] && [ -f "$dir/one.tsv.gz" ] || { echo "visit: нет full $dir"; exit 1; }
    : > "$state/$pos.visit.done" ;;
  needs-revisit) if [ "$pos" = aaa ]; then say "need-table aaa one"; say "aaa: нужен проход 2"; else exit 3; fi ;;
  revisit) [ -f "$dir/one.tsv.gz" ] || { say "need-table $pos one"; exit 4; }
    [ -f "$dir/two.tsv.gz" ] || { say "need-table $pos two"; exit 4; }
    say "$pos: проход 2" ;;
  assemble) [ "$pos" = hld ] || mkdir -p "$out/world-small/$pos" ;;
  report) say "отчёт готов" ;;
esac
X
chmod +x "$T/bin/"* "$T/jdk/bin/java"

# новый случай: чистый корень с slice.sh, поддельный шаг hld и выпуски
fresh() {
  rm -rf "$T/w"; mkdir -p "$T/w"; W="$T/w"
  mkdir -p "$W/root/world/slice" "$W/root/target/world-slice/classes/io" "$W/www" "$W/plan" "$W/D:/hh"
  cp "$HERE/slice.sh" "$W/root/world/slice/slice.sh"
  printf '#!/usr/bin/env bash\necho "$*" > "$FAKE/hld.args"\n' > "$W/root/world/slice/hld.sh"
  local c f d
  for c in sup aaa bbb hld; do
    d="$W/www/$c-data-v1"; mkdir -p "$d"
    for f in one two; do head -c 3000 /dev/urandom > "$d/$f.tsv.gz"; done
    (cd "$d" && for f in *.tsv.gz; do printf '%s\t%s\t%s\n' "$f" "$(wc -c < "$f")" "$(sha256sum "$f" | cut -d' ' -f1)"; done > manifest.json)
    echo ddl > "$d/schema-tables.sql"
  done
  mkdir -p "$W/small/hld-data-v1-small"
  echo t > "$W/small/hld-data-v1-small/t.tsv.gz"; echo '{}' > "$W/small/hld-data-v1-small/manifest.json"
  tar -C "$W/small" -cf "$W/www/hld-data-v1/hld-data-v1-small.tar" hld-data-v1-small
}
# slice.sh как в Git Bash; вывод — $T/out.log, код — $RC
run() {
  RC=0
  (cd "$W" && FAKE="$W" REAL_PATH="$PATH" PATH="$T/bin:$T/sys" JAVA_HOME="$T/jdk" SLICE_RELEASES=https://x/download \
    bash root/world/slice/slice.sh "$@") > "$T/out.log" 2>&1 || RC=$?
}
run_hld() {
  RC=0
  (cd "$W" && FAKE="$W" REAL_PATH="$PATH" PATH="$T/bin:$T/sys" JAVA_HOME="$T/jdk" bash root/world/slice/hld.sh "$@") > "$T/out.log" 2>&1 || RC=$?
}
RUN=(run --out D:/hh/out --state D:/hh/state --full 'D:/hh/full/{code}' --fetch --free)
ok() { [ "$RC" = 0 ] || { bad "код $RC"; tail -n 15 "$T/out.log" | sed 's/^/       /'; }; }

# архив касаний и снимок: пути D:/… у GNU tar
case_tar() {
  fresh; run "${RUN[@]}"; has "$W/java.log" "pretouch hld"
  ! grep -q 'Cannot connect' "$T/out.log" || bad "tar принял D: за имя машины"
  mkdir -p "$W/D:/hh/snap/world-small/aaa" "$W/D:/hh/snap/world-small/slice"
  echo '{}' | tee "$W/D:/hh/snap/world-small/slice.json" "$W/D:/hh/snap/world-small/aaa/manifest.json" > "$W/D:/hh/snap/world-small/slice/p"
  run pack --from D:/hh/snap --out D:/hh/pack --profiles world-small; ok
  tar -tf - < "$W/D:/hh/pack/aaa-data-v1-world-small.tar" > "$W/list" 2>/dev/null || bad "нет архива набора"
  has "$W/list" "world-small/aaa/manifest.json"
}

# CRLF у java: имя таблицы прохода 2 — без «\r»; прогон доходит до отчёта, шаг hld зовётся
case_crlf() {
  fresh; run "${RUN[@]}"; ok
  has "$T/out.log" "aaa: таблица two скачана"
  has "$W/java.log" "report"
  has "$W/hld.args" "--out D:/hh/out"
  [ "$(grep -c '^revisit aaa' "$W/java.log")" = 2 ] || bad "проход 2 не с двух попыток"
  fresh; : > "$W/java-fail-order"; run "${RUN[@]}"
  [ "$RC" != 0 ] && ! grep -q '^report' "$W/java.log" || bad "упавший slice order не остановил прогон"
}

# сеть: обрывы и пропавшая сеть — докачка с места; битый файл — удалён и скачан заново; части — по порядку, обрыв на
# части — не «частей больше нет»; сеть не вернулась — стоп, повтор команды продолжает с места
case_net() {
  fresh
  printf '1000\n500\nx\nx\n' > "$W/plan/one.tsv.gz"
  run fetch sup D:/hh/f; ok
  cmp -s "$W/D:/hh/f/one.tsv.gz" "$W/www/sup-data-v1/one.tsv.gz" || bad "one.tsv.gz после обрывов — не тот"
  [ "$(grep -c '^one.tsv.gz$' "$W/curl.log")" = 5 ] || bad "запросов one.tsv.gz: $(grep -c '^one.tsv.gz$' "$W/curl.log"), ждали 5"
  fresh; mkdir -p "$W/D:/hh/f"; head -c 3500 /dev/urandom > "$W/D:/hh/f/two.tsv.gz"
  run fetch sup D:/hh/f; ok
  cmp -s "$W/D:/hh/f/two.tsv.gz" "$W/www/sup-data-v1/two.tsv.gz" || bad "битый two.tsv.gz не скачан заново"
  has "$T/out.log" "НЕ СОВПАЛ sha256"
  fresh; printf 'x\n%.0s' {1..40} > "$W/plan/one.tsv.gz"
  run fetch sup D:/hh/f; [ "$RC" = 1 ] || bad "сети нет — код $RC, ждали 1"
  [ ! -e "$W/D:/hh/f/.complete" ] || bad "отметка .complete без файла"
  rm "$W/plan/one.tsv.gz"; run fetch sup D:/hh/f; ok
  fresh; sed -i 's/PART_BYTES=.*/PART_BYTES=1000/' "$W/root/world/slice/slice.sh"
  (cd "$W/www/sup-data-v1" && split -b 1000 -a 3 --numeric-suffixes=1 one.tsv.gz one.tsv.gz. && split -b 1000 -a 3 --numeric-suffixes=1 two.tsv.gz two.tsv.gz.)
  printf 'x\n300\n' > "$W/plan/one.tsv.gz.002"
  run fetch sup D:/hh/f; ok
  cmp -s "$W/D:/hh/f/one.tsv.gz" "$W/www/sup-data-v1/one.tsv.gz" || bad "части one.tsv.gz склеены не так"
  ! ls "$W/D:/hh/f/" | grep -q '\.00' || bad "части остались"
  fresh; : > "$W/java-fail-files"; run fetch sup D:/hh/f
  [ "$RC" = 1 ] && [ ! -e "$W/D:/hh/f/.complete" ] || bad "список файлов не прочитан, а full отмечен скачанным"
}

# занятые файлы: full не удалился с первого раза — повтор; не удалился совсем — предупреждение, прогон идёт дальше, а
# остаток папки не сходит за скачанный full; прерванная распаковка архива касаний — с начала
case_busy() {
  fresh; printf 'full/bbb\nfull/bbb\n' > "$W/busy"; run "${RUN[@]}"; ok
  has "$T/out.log" "bbb: full убран"; [ ! -e "$W/D:/hh/full/bbb" ] || bad "full bbb остался"
  fresh; printf 'full/aaa\n%.0s' {1..6} > "$W/busy"; run "${RUN[@]}"; ok
  has "$T/out.log" "aaa: full убран не весь"; has "$T/out.log" "aaa: таблица one скачана"
  fresh; mkdir -p "$W/D:/hh/state/pretouch/hld/hld-data-v1-small"
  echo '{}' > "$W/D:/hh/state/pretouch/hld/hld-data-v1-small/manifest.json"
  run "${RUN[@]}"; ok
}

# flock в Git Bash нет: SLICE_LOCK задан — предупреждение, прогон идёт
case_flock() {
  fresh; SLICE_LOCK="$W/lock" run "${RUN[@]}"; ok
  has "$T/out.log" "flock в этой системе нет"
  ! grep -q 'command not found' "$T/out.log" || bad "зовётся команда, которой в Git Bash нет: $(grep -m1 'command not found' "$T/out.log")"
}

# шаг hld: журнал входов при ошибке виден; занятая папка — переименование с повтором; готовые профили — без скачивания
case_hld() {
  fresh; mkdir -p "$W/root/tools/ci" "$W/root/hld" "$W/root/target/hld/classes" "$W/D:/hh/out"
  cp "$HERE/hld.sh" "$W/root/world/slice/hld.sh"; cp "$HERE/../../tools/ci/passport.sh" "$W/root/tools/ci/"
  printf 'code=hld\ninputs=a b\ninput.a.file=x.tsv.gz\ninput.b.file=y.tsv.gz\n' > "$W/root/hld/dataset.properties"
  cat > "$W/root/tools/ci/inputs.sh" <<'X'
echo in >> "$FAKE/inputs.log"
[ ! -e "$FAKE/inputs-fail" ] || { echo "::error::вход a: не скачан"; exit 1; }
: > "$2/x.tsv.gz"; : > "$2/y.tsv.gz"
X
  cat > "$W/root/build.sh" <<'X'
#!/usr/bin/env bash
[ "$2" = exec ] || exit 0
while [ "$1" != --out ]; do shift; done
[[ "$2" = /* ]] || { echo "Ошибка: --out не от корня: $2"; exit 1; }
mkdir -p "$2"; echo '{}' > "$2/manifest.json"; echo "$*" >> "$FAKE/gen.log"
X
  chmod +x "$W/root/build.sh"
  local k p
  for p in world-small world-medium; do for k in sto/orders sto/payments sto/returns sto/shipments auc/invoices auc/payments \
    auc/settlements mov/payments gam/purchases spt/ticket_orders; do mkdir -p "$W/D:/hh/out/$p/${k%/*}"; : > "$W/D:/hh/out/$p/$k.tsv.gz"; done; done
  local H=(--out D:/hh/out --inputs D:/hh/in --fetch --free)
  : > "$W/inputs-fail"; SLICE_LOCK="$W/lock" run_hld "${H[@]}"
  [ "$RC" = 1 ] || bad "входы не собраны — код $RC, ждали 1"
  has "$T/out.log" "вход a: не скачан"
  rm "$W/inputs-fail"; echo 2 > "$W/mv-busy"; SLICE_LOCK="$W/lock" run_hld "${H[@]}"; ok
  [ -f "$W/D:/hh/out/world-medium/hld/manifest.json" ] || bad "нет книги medium"
  [ ! -e "$W/D:/hh/in" ] || bad "входы не убраны"
  run_hld "${H[@]}"; ok
  has "$T/out.log" "все профили уже готовы"
  [ "$(wc -l < "$W/inputs.log")" = 2 ] || bad "входы качались при готовых профилях"
}

# SHA256SUMS снимка: «сумма  имя» — так его читают CI и проверка скачивания
case_sums() {
  fresh
  mkdir -p "$W/D:/hh/snap/world-small/aaa" "$W/D:/hh/snap/world-small/slice"
  echo '{}' | tee "$W/D:/hh/snap/world-small/slice.json" "$W/D:/hh/snap/world-small/aaa/manifest.json" > "$W/D:/hh/snap/world-small/slice/p"
  run pack --from D:/hh/snap --out D:/hh/pack --profiles world-small; ok
  [ "$(grep -cE '^[0-9a-f]{64}  [a-z]' "$W/D:/hh/pack/SHA256SUMS")" = 3 ] || bad "SHA256SUMS: $(cat "$W/D:/hh/pack/SHA256SUMS")"
  (cd "$W/D:/hh/pack" && sha256sum -c --quiet SHA256SUMS) || bad "суммы не сходятся"
  [ ! -e "$W/D:/hh/pack/.sums" ] || bad "остался .sums"
}

[ $# -gt 0 ] || set -- $(declare -F | sed -n 's/^declare -f case_//p')
for CASE in "$@"; do "case_$CASE"; done
[ "$FAILED" = 0 ] && echo "прогон среза в Git Bash (подделка): OK ($#)"
exit "$FAILED"
