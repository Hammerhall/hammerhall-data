#!/usr/bin/env bash
# Срез мира: сборка ядра, двенадцати наборов и точки входа вместе (схемы наборов — из их кода) и запуск. Linux, macOS,
# Windows (Git Bash) — как build.sh: пути для java — cygpath, разделитель classpath «;».
#   world/slice/slice.sh compile             — собрать (предупреждения — ошибки)
#   world/slice/slice.sh test                — собрать и прогнать тесты ядра среза и мини-мира (JUnit 5 из ~/.m2)
#   world/slice/slice.sh preflight ПАПКА      — проба на мини-мире перед долгим прогоном: run, verify, pack, сверка с
#                                               эталоном, докачка, Python, tar (≈ 1–3 мин; world/slice/preflight.sh)
#   world/slice/slice.sh roles [КОД …]       — проверить файлы ролей <код>/slice-roles.csv против схем
#   world/slice/slice.sh exec КОМАНДА …      — команда среза без пересборки (после compile)
#   world/slice/slice.sh run --out ПАПКА [--state ПАПКА] [--full ШАБЛОН] [--profiles a,b] [--fetch] [--free]
#                            [--pretouch ПАПКА_hld_small] (без неё при --fetch — архив small выпуска hld)
#                                             — весь срез по набору за раз: истина, проходы, сборка, отчёт; --fetch —
#                                               качать full набора перед проходом (выпуск GitHub, сверка sha256),
#                                               --free — удалять после; шаблон full — с {code}
#   world/slice/slice.sh fetch КОД ПАПКА      — скачать full набора в ПАПКУ (части склеиваются, сверка sha256)
#   world/slice/slice.sh verify --from ПАПКА_run --state ПАПКА [--profiles a,b]
#                                             — ядро согласно с истиной (правила core.world у зёрен готового среза):
#                                               ПАПКА_run/<срез>/verify.json, код 1 — расхождения
#   world/slice/slice.sh pack --from ПАПКА_run --out ПАПКА_СНИМКА [--profiles world-small,world-medium]
#                                             — файлы снимка среза: world-<p>.slice.json, <код>-data-v1-world-<p>.tar,
#                                               slice-world-<p>.tar, SHA256SUMS (файл > 1900 МиБ — частями .001…)
# Переменные: JAVA_HOME — JDK 25; M2_REPO; JAVA_XMX — куча (по умолчанию 5g); JAVA_OPTS — ещё параметры JVM;
# SLICE_LOCK — файл замка: каждый запуск JVM — под flock (если задан и flock есть); SLICE_RELEASES — откуда качать выпуски;
# GET_TRIES — сколько раз подряд пробовать сеть без единого нового байта (по умолчанию 15, ≈ 13 минут).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
case "$(uname -s)" in
  MINGW* | MSYS* | CYGWIN*) WIN=1 ;;
  *) WIN=0 ;;
esac
SEP=':'
[ "$WIN" = 1 ] && SEP=';'
jpath() { if [ "$WIN" = 1 ]; then cygpath -m "$1"; else printf '%s' "$1"; fi; }
upath() { if [ "$WIN" = 1 ]; then cygpath -u "$1"; else printf '%s' "$1"; fi; }
CODES=(wld air sto auc mov gam spt bnk net crp sup hld)
JAVA_HOME="${JAVA_HOME:-}"
[ -n "$JAVA_HOME" ] && JAVA_HOME="$(upath "$JAVA_HOME")"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
M2="$(upath "${M2_REPO:-$HOME/.m2/repository}")"
OUT="$ROOT/target/world-slice"
JOPTS=(-Xmx"${JAVA_XMX:-5g}" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8
       -Ddata.root="$(jpath "$ROOT")")
EXTRA=()
[ -n "${JAVA_OPTS:-}" ] && read -r -a EXTRA <<< "$JAVA_OPTS"
# замок — по желанию: в Git Bash flock нет — без него (и у шага генератора тоже)
LOCK="${SLICE_LOCK:-}"
if [ -n "$LOCK" ] && ! command -v flock >/dev/null 2>&1; then
  echo "⚠ flock в этой системе нет — SLICE_LOCK не действует" >&2
  LOCK="" SLICE_LOCK=""
fi
JUNIT=(org/junit/jupiter/junit-jupiter-api/5.14.0/junit-jupiter-api-5.14.0.jar
       org/junit/jupiter/junit-jupiter-engine/5.14.0/junit-jupiter-engine-5.14.0.jar
       org/junit/platform/junit-platform-commons/1.14.0/junit-platform-commons-1.14.0.jar
       org/junit/platform/junit-platform-engine/1.14.0/junit-platform-engine-1.14.0.jar
       org/junit/platform/junit-platform-launcher/1.14.0/junit-platform-launcher-1.14.0.jar
       org/opentest4j/opentest4j/1.3.0/opentest4j-1.3.0.jar
       org/apiguardian/apiguardian-api/1.1.2/apiguardian-api-1.1.2.jar)

sources() {
  local out="$1"
  shift
  local dirs=()
  for d in "$@"; do [ -d "$d" ] && dirs+=("$d"); done
  find "${dirs[@]}" -name '*.java' | LC_ALL=C sort | { if [ "$WIN" = 1 ]; then cygpath -m -f -; else cat; fi; } \
    | sed 's/.*/"&"/' > "$out"
}

compile() {
  rm -rf "$OUT/classes"
  mkdir -p "$OUT/classes"
  local dirs=("$ROOT/core/src/main/java")
  for c in "${CODES[@]}"; do dirs+=("$ROOT/$c/src/main/java"); done
  dirs+=("$HERE/src/main/java")
  sources "$OUT/main-sources.txt" "${dirs[@]}"
  "$JAVAC" --release 25 -encoding UTF-8 -Xlint:all -Werror -d "$(jpath "$OUT/classes")" "@$(jpath "$OUT/main-sources.txt")"
  for r in "$ROOT/core/src/main/resources" "$HERE/src/main/resources"; do [ -d "$r" ] && cp -r "$r/." "$OUT/classes/"; done
  for c in "${CODES[@]}"; do [ -d "$ROOT/$c/src/main/resources" ] && cp -r "$ROOT/$c/src/main/resources/." "$OUT/classes/"; done
  return 0
}

run_java() {
  exec "$JAVA" "${JOPTS[@]}" ${EXTRA[@]+"${EXTRA[@]}"} "$@"
}

# запуск команды среза (без exec — оболочка идёт дальше); под замком, если задан SLICE_LOCK
slice() {
  local cmd=("$JAVA" "${JOPTS[@]}" ${EXTRA[@]+"${EXTRA[@]}"} -cp "$(jpath "$OUT/classes")" io.hammerhall.data.world.slice.Main "$@")
  if [ -n "$LOCK" ]; then flock "$LOCK" "${cmd[@]}"; else "${cmd[@]}"; fi
}

# строки из slice для разбора в bash: на Windows println пишет CRLF, и «\r» остался бы в имени таблицы; код — у slice
slice_text() { slice "$@" | tr -d '\r'; }

RELEASES="${SLICE_RELEASES:-https://github.com/Hammerhall/hammerhall-data/releases/download}"
PART_BYTES=$((1900 * 1024 * 1024))
GET_TRIES="${GET_TRIES:-15}"
# rmtree ПАПКА — удалить; на Windows файл, который ещё держит антивирус или индексатор, не удаляется — ещё до 5 раз
rmtree() {
  local n
  for n in 1 2 3 4 5 6; do
    rm -rf "$1" 2>/dev/null && return 0
    [ "$n" = 6 ] || sleep 2
  done
  return 1
}

# get URL ФАЙЛ — скачать с докачкой: обрыв, пропавшая сеть, уснувшая машина — повтор с места (до GET_TRIES раз подряд
# без единого нового байта, паузы 5…60 с). Код 0 — скачан; 44 — в выпуске такого файла нет (404); 1 — сеть не вернулась
get() {
  local n=1 rc http pause=5 have was
  while :; do
    was=$(file_size "$2"); rc=0
    http="$(curl -fsSL --connect-timeout 30 --speed-limit 1000 --speed-time 60 -C - -w '%{http_code}' -o "$2" "$1" 2>/dev/null)" || rc=$?
    [ "$rc" = 0 ] && return 0
    [ "$http" = 404 ] && return 44
    # сервер не продолжает с места — файл заново
    case "$rc" in 33 | 36) rm -f "$2" ;; esac
    have=$(file_size "$2")
    if [ "$have" -gt "$was" ]; then n=1; pause=5; else n=$((n + 1)); fi
    if [ "$n" -gt "$GET_TRIES" ]; then echo "сеть: ${1##*/} не скачан (curl — код $rc, HTTP ${http:-—}) — повтор той же команды продолжит с места" >&2; return 1; fi
    echo "сеть: ${1##*/} — curl прервался (код $rc, HTTP ${http:-—}), скачано $have байт; продолжу через $pause с" >&2
    sleep "$pause"
    pause=$((pause * 2 > 60 ? 60 : pause * 2))
  done
}
file_size() { if [ -f "$1" ]; then wc -c < "$1" | tr -d ' '; else echo 0; fi; }

# get_file КОД ПАПКА ИМЯ БАЙТ SHA256 — файл выпуска full (больше 1900 МиБ — части .001…, склеиваются), сумма — как в
# manifest.json; не сошлась — файл удаляется и качается ещё раз с нуля (иначе докачка сочла бы битый файл готовым)
get_file() {
  local base="$RELEASES/$1-data-v1" dir="$2" name="$3" bytes="$4" want="$5" try i p rc
  [ -f "$dir/.ok-$name" ] && [ -f "$dir/$name" ] && return 0
  rm -f "$dir/.ok-$name"
  for try in 1 2; do
    if [ "$bytes" -gt "$PART_BYTES" ]; then
      rm -f "$dir/$name"
      i=1
      while :; do
        p=$(printf '%s.%03d' "$name" "$i"); rc=0
        get "$base/$p" "$dir/$p" || rc=$?
        [ "$rc" = 44 ] && break
        [ "$rc" = 0 ] || return 1
        i=$((i + 1))
      done
      [ "$i" -gt 1 ] || { echo "нет частей $name.001… в выпуске $1-data-v1"; return 1; }
      cat "$dir/$name".[0-9][0-9][0-9] > "$dir/$name" || return 1
    else
      rc=0; get "$base/$name" "$dir/$name" || rc=$?
      [ "$rc" != 44 ] || echo "нет $name в выпуске $1-data-v1"
      [ "$rc" = 0 ] || return 1
    fi
    rc=0; [ "$(sha256sum "$dir/$name" | cut -d' ' -f1)" = "$want" ] || rc=1
    rm -f "$dir/$name".[0-9][0-9][0-9]
    if [ "$rc" = 0 ]; then : > "$dir/.ok-$name"; return 0; fi
    rm -f "$dir/$name"
    echo "НЕ СОВПАЛ sha256: $dir/$name — файл удалён$([ "$try" = 1 ] && echo ', качаю заново')"
  done
  return 1
}

# файлы full из manifest.json набора: строки «имя TAB байт TAB sha256»; не прочитались — стоп (манифест удаляется)
full_files() {
  [ -f "$2/manifest.json" ] || get "$RELEASES/$1-data-v1/manifest.json" "$2/manifest.json" \
    || { echo "$1: manifest.json выпуска $1-data-v1 не скачан" >&2; return 1; }
  local list
  list="$(slice_text files "$(jpath "$2/manifest.json")")" && [ -n "$list" ] \
    || { rm -f "$2/manifest.json"; echo "$1: список файлов из manifest.json не прочитан" >&2; return 1; }
  printf '%s\n' "$list"
}

# full набора: файлы выпуска как есть, части .001… склеены, sha256 — против manifest.json выпуска
fetch_full() {
  local code="$1" dir="$2" name bytes sha list x rc
  [ -f "$dir/.complete" ] && return 0
  mkdir -p "$dir"
  list="$(full_files "$code" "$dir")" || exit 1
  # тексты выпуска: нет в выпуске — не беда, не скачан из-за сети — стоп (срез остался бы без DDL)
  for x in schema-tables.sql schema-constraints.sql load-postgres.psql LICENSE SOURCE.md; do
    rc=0; get "$RELEASES/$code-data-v1/$x" "$dir/$x" || rc=$?
    [ "$rc" = 0 ] || [ "$rc" = 44 ] || { echo "$code: $x не скачан"; exit 1; }
  done
  while IFS=$'\t' read -r name bytes sha; do
    get_file "$code" "$dir" "$name" "$bytes" "$sha" || { echo "$code: $name не скачан"; exit 1; }
  done <<< "$list"
  : > "$dir/.complete"
  echo "$code: full скачан в $dir"
}

# одна таблица full набора (и manifest.json) — для прохода 2: нужны только таблицы с запросами касания
fetch_table() {
  local code="$1" dir="$2" table="$3" name bytes sha list
  mkdir -p "$dir"
  [ -f "$dir/.ok-$table.tsv.gz" ] && [ -f "$dir/$table.tsv.gz" ] && [ -f "$dir/manifest.json" ] && return 0
  list="$(full_files "$code" "$dir")" || exit 1
  while IFS=$'\t' read -r name bytes sha; do
    [ "$name" = "$table.tsv.gz" ] || continue
    get_file "$code" "$dir" "$name" "$bytes" "$sha" || { echo "$code: $name не скачан"; exit 1; }
    echo "$code: таблица $table скачана"
    return 0
  done <<< "$list"
  echo "нет таблицы $table в выпуске $code"; exit 1
}

# снимок среза: tar с постоянным порядком файлов и без отметок владельца
pack_all() {
  local out="" to="" profiles="world-small,world-medium"
  while [ $# -gt 0 ]; do
    case "$1" in
      --from) out="$2"; shift 2 ;;
      --out) to="$2"; shift 2 ;;
      --profiles) profiles="$2"; shift 2 ;;
      *) echo "pack: --from ПАПКА_run --out ПАПКА_СНИМКА [--profiles …]"; exit 2 ;;
    esac
  done
  [ -n "$out" ] && [ -n "$to" ] || { echo "pack: --from ПАПКА_run --out ПАПКА_СНИМКА"; exit 2; }
  mkdir -p "$to"
  # полные пути в виде bash (/d/…): в «D:/…» GNU tar принимает «D:» за имя машины; относительные — от текущей папки
  out="$(cd "$out" && pwd)"
  to="$(cd "$to" && pwd)"
  # tar — без времени, владельца и прав машины, файлы по имени (байты C-локали); байты .tsv.gz внутри — от zlib
  # сборки JDK: тождество снимка — slice.json и sha256_tsv, SHA256SUMS — проверка скачивания
  local TAR=(tar --format=gnu --sort=name --owner=0 --group=0 --numeric-owner --mtime=@0 --mode=a=rX,u+w)
  export LC_ALL=C
  IFS=',' read -r -a PS <<< "$profiles"
  for p in "${PS[@]}"; do
    [ -f "$out/$p/slice.json" ] || { echo "pack: нет $out/$p/slice.json — сначала run"; exit 1; }
    cp "$out/$p/slice.json" "$to/$p.slice.json"
    for d in "$out/$p"/*/; do
      c="$(basename "$d")"
      [ "$c" = slice ] && continue
      [ -f "$d/manifest.json" ] || continue
      (cd "$out" && "${TAR[@]}" -cf "$to/$c-data-v1-$p.tar" "$p/$c")
    done
    (cd "$out" && "${TAR[@]}" -cf "$to/slice-$p.tar" "$p/slice.json" "$p/slice")
  done
  (cd "$to" && for f in *; do
    [ "$f" = SHA256SUMS ] && continue
    case "$f" in *.[0-9][0-9][0-9]) continue ;; esac
    sz=$(wc -c < "$f")
    if [ "$sz" -gt "$PART_BYTES" ]; then split -b "$PART_BYTES" -d -a 3 --numeric-suffixes=1 "$f" "$f."; fi
  done)
  # «сумма  имя» и в Git Bash: там sha256sum пишет «сумма *имя» (двоичный режим)
  (cd "$to" && rm -f SHA256SUMS && sha256sum $(ls | LC_ALL=C sort | grep -v '\.[0-9][0-9][0-9]$' | grep -v '^SHA256SUMS$') \
    | sed 's/^\([0-9a-f]\{64\}\) \*/\1  /' > "$to/.sums" && mv "$to/.sums" SHA256SUMS)
  echo "снимок: $to ($(ls "$to" | wc -l) файлов)"
}

run_all() {
  local out="" state="slice-state" full="$ROOT/world/slice/work/full/{code}" fetch=0 free=0 pre="" pass=()
  while [ $# -gt 0 ]; do
    case "$1" in
      --out) out="$2"; shift 2 ;;
      --state) state="$2"; shift 2 ;;
      --full) full="$2"; shift 2 ;;
      --fetch) fetch=1; shift ;;
      --free) free=1; shift ;;
      --pretouch) pre="$2"; shift 2 ;;
      *) pass+=("$1" "$2"); shift 2 ;;
    esac
  done
  [ -n "$out" ] || { echo "нужно --out ПАПКА"; exit 2; }
  # пути — Java в её виде (Git Bash: /d/… → D:/…, cygpath -m; шаблон с {code} — тоже); bash работает с исходными
  local jpass=() k
  for ((k = 0; k < ${#pass[@]}; k += 2)); do
    case "${pass[$k]}" in
      --links | --roles | --sup) jpass+=("${pass[$k]}" "$(jpath "${pass[$((k + 1))]}")") ;;
      *) jpass+=("${pass[$k]}" "${pass[$((k + 1))]}") ;;
    esac
  done
  local common=(--state "$(jpath "$state")" --full "$(jpath "$full")" ${jpass[@]+"${jpass[@]}"})
  dir_of() { printf '%s' "${full//\{code\}/$1}"; }
  # full набора на месте: скачан целиком (.complete) — да; при --fetch — докачать (готовые файлы — по отметкам .ok-);
  # без --fetch — своя папка с manifest.json
  need() {
    local d; d="$(dir_of "$1")"
    [ -f "$d/.complete" ] && return 0
    if [ "$fetch" = 1 ]; then fetch_full "$1" "$d"; return 0; fi
    [ -f "$d/manifest.json" ] || { echo "нет full $1: $d (или --fetch)"; exit 1; }
  }
  # сначала — отметки и manifest.json: недоудалённая папка не сойдёт ни за скачанный full, ни за тексты выпуска
  drop() {
    [ "$free" = 1 ] || return 0
    local d; d="$(dir_of "$1")"
    rm -f "$d/.complete" "$d"/.ok-* "$d/manifest.json" || true
    if rmtree "$d"; then echo "$1: full убран"; else echo "⚠ $1: full убран не весь — $d занята другой программой, удали её потом"; fi
  }
  mkdir -p "$state"
  if [ ! -f "$state/truth/manifest.json" ]; then need sup; slice truth "${common[@]}"; fi
  local order; order="$(slice_text order "${common[@]}")" || { echo "порядок проходов не прочитан (slice order)"; exit 1; }
  mapfile -t ORDER <<< "$order"
  # касания от набора-генератора: его таблицы, одинаковые во всех профилях, — из выпуска small (--pretouch ПАПКА
  # или, при --fetch, архив <код>-data-v1-small.tar выпуска) — до проходов соседей
  for line in "${ORDER[@]}"; do
    case "$line" in "graph "*" generated") ;; *) continue ;; esac
    local g="${line#graph }"; g="${g% generated}"
    [ -f "$state/pretouch-$g.done" ] && continue
    local pdir="$pre"
    if [ -z "$pdir" ]; then
      [ "$fetch" = 1 ] || { echo "касания от $g: нужен выпуск small — --pretouch ПАПКА или --fetch"; exit 1; }
      pdir="$state/pretouch/$g/$g-data-v1-small"
      # отметка — после распаковки: прерванная распаковка повторяется с начала
      if [ ! -f "$state/pretouch/$g/.ok" ]; then
        rmtree "$pdir" || { echo "папка $pdir занята — закрой программу, которая её держит, и повтори"; exit 1; }
        mkdir -p "$state/pretouch/$g"
        get "$RELEASES/$g-data-v1/$g-data-v1-small.tar" "$state/pretouch/$g/small.tar" || { echo "выпуск small $g не скачан"; exit 1; }
        # имя архива — без папки: в «D:/…» GNU tar принимает «D:» за имя машины
        (cd "$state/pretouch/$g" && tar -xf small.tar) \
          || { rm -f "$state/pretouch/$g/small.tar"; echo "архив small $g не распаковался — удалён, повтор команды скачает заново"; exit 1; }
        rm -f "$state/pretouch/$g/small.tar"
        : > "$state/pretouch/$g/.ok"
      fi
    fi
    slice pretouch "$g" --from "$(jpath "$pdir")" "${common[@]}"
    : > "$state/pretouch-$g.done"
  done
  local visits=() graph=() gen=() line
  for line in "${ORDER[@]}"; do
    case "$line" in
      "visit "*) visits+=("${line#visit }") ;;
      "graph "*" generated") gen+=("${line#graph }") ;;
      "graph "*) graph+=("${line#graph }") ;;
    esac
  done
  for c in "${visits[@]}"; do
    [ -f "$state/$c.visit.done" ] && continue
    need "$c"; slice visit "$c" "${common[@]}"; drop "$c"
  done
  for ((i = ${#graph[@]} - 1; i >= 0; i--)); do
    c="${graph[$i]}"
    local nr nrc
    set +e; nr="$(slice_text needs-revisit "$c" "${common[@]}")"; nrc=$?; set -e
    printf '%s\n' "$nr" | grep -v '^need-table ' || true
    [ "$nrc" = 0 ] || [ "$nrc" = 3 ] || { echo "needs-revisit $c: код $nrc"; exit 1; }
    if [ "$nrc" = 0 ]; then
      # проход 2 — по таблицам: нужные сразу — докачать заранее, дальше вверх — по ходу (код 4) и повторить
      if [ "$fetch" = 1 ]; then
        while read -r _ tc tt; do fetch_table "$tc" "$(dir_of "$tc")" "$tt"; done < <(printf '%s\n' "$nr" | grep '^need-table ' || true)
      fi
      local rc=4 tries=0 out2
      while [ "$rc" = 4 ] && [ "$tries" -lt 50 ]; do
        set +e; out2="$(slice_text revisit "$c" "${common[@]}")"; rc=$?; set -e
        printf '%s\n' "$out2" | grep -v '^need-table ' || true
        if [ "$rc" = 4 ]; then
          read -r _ tc tt < <(printf '%s\n' "$out2" | grep '^need-table ' | tail -1)
          [ "$fetch" = 1 ] || { echo "нет full $tc.$tt (или --fetch)"; exit 1; }
          fetch_table "$tc" "$(dir_of "$tc")" "$tt"
        fi
        tries=$((tries + 1))
      done
      [ "$rc" = 0 ] || { echo "проход 2 $c не удался (код $rc)"; exit 1; }
      drop "$c"
    fi
  done
  for c in "${graph[@]}"; do slice assemble "$c" --out "$(jpath "$out")" "${common[@]}"; done
  # набор, который строит генератор (hld): шаг генератора по ключам среза, затем пометка манифеста
  for c in ${gen[@]+"${gen[@]}"}; do
    c="${c% generated}"
    local step="$HERE/$c.sh" profs=""
    for ((k = 0; k < ${#pass[@]}; k += 2)); do [ "${pass[$k]}" = --profiles ] && profs="${pass[$((k + 1))]}"; done
    [ -f "$step" ] || { echo "нет шага генератора $step"; exit 1; }
    # входы шага — в папке состояния, не в <код>/work клона: --free их удаляет
    local args=(--out "$out" --inputs "$state/$c-inputs")
    [ -n "$profs" ] && args+=(--profiles "$profs")
    [ "$fetch" = 1 ] && args+=(--fetch)
    [ "$free" = 1 ] && args+=(--free)
    bash "$step" "${args[@]}"
    [ -f "$(dir_of "$c")/manifest.json" ] || { mkdir -p "$(dir_of "$c")"; get "$RELEASES/$c-data-v1/manifest.json" "$(dir_of "$c")/manifest.json" || { echo "manifest.json выпуска $c не скачан"; exit 1; }; }
    slice assemble "$c" --out "$(jpath "$out")" "${common[@]}"
  done
  slice report --out "$(jpath "$out")" "${common[@]}"
}

case "${1:-}" in
  compile) compile ;;
  roles)
    compile
    shift
    run_java -cp "$(jpath "$OUT/classes")" io.hammerhall.data.world.slice.Main roles "$@"
    ;;
  run)
    [ -d "$OUT/classes/io" ] || compile
    shift
    run_all "$@"
    ;;
  fetch)
    [ $# = 3 ] || { echo "fetch КОД ПАПКА"; exit 2; }
    [ -d "$OUT/classes/io" ] || compile
    fetch_full "$2" "$3"
    ;;
  preflight)
    [ -d "$OUT/classes/io" ] || compile
    shift
    exec bash "$HERE/preflight.sh" "$@"
    ;;
  pack)
    shift
    pack_all "$@"
    ;;
  verify)
    [ -d "$OUT/classes/io" ] || compile
    shift
    vargs=()
    while [ $# -gt 0 ]; do
      case "$1" in
        --from | --state) vargs+=("$1" "$(jpath "$2")"); shift 2 ;;
        *) vargs+=("$1" "$2"); shift 2 ;;
      esac
    done
    slice verify ${vargs[@]+"${vargs[@]}"}
    ;;
  exec)
    [ -d "$OUT/classes/io" ] || { echo "нет $OUT/classes — сначала world/slice/slice.sh compile"; exit 2; }
    shift
    run_java -cp "$(jpath "$OUT/classes")" io.hammerhall.data.world.slice.Main "$@"
    ;;
  test)
    bash "$HERE/test-paths.sh" || { echo "тест путей Git Bash не прошёл"; exit 1; }
    bash "$HERE/test-windows.sh" || { echo "тест прогона в Git Bash не прошёл"; exit 1; }
    compile
    CP_TEST=""
    for j in "${JUNIT[@]}"; do
      [ -f "$M2/$j" ] || { echo "JUnit 5 не найден: $M2/$j"; exit 1; }
      CP_TEST="$CP_TEST$SEP$(jpath "$M2/$j")"
    done
    rm -rf "$OUT/test-classes"
    mkdir -p "$OUT/test-classes"
    tdirs=("$ROOT/core/src/test/java/io/hammerhall/data/core/slice" "$ROOT/core/src/test/java/io/hammerhall/data/core/check" "$HERE/src/test/java")
    for c in "${CODES[@]}"; do tdirs+=("$ROOT/$c/src/test/java/io/hammerhall/data/$c/slice"); done
    sources "$OUT/test-sources.txt" "${tdirs[@]}"
    if [ ! -s "$OUT/test-sources.txt" ]; then echo "тестов среза нет"; exit 1; fi
    "$JAVAC" --release 25 -encoding UTF-8 -d "$(jpath "$OUT/test-classes")" -cp "$(jpath "$OUT/classes")$CP_TEST" \
      "@$(jpath "$OUT/test-sources.txt")"
    [ -d "$HERE/src/test/resources" ] && cp -r "$HERE/src/test/resources/." "$OUT/test-classes/"
    run_java -cp "$(jpath "$OUT/classes")$SEP$(jpath "$OUT/test-classes")$CP_TEST" io.hammerhall.data.world.slice.SliceTestMain
    ;;
  *) sed -n '2,/^set /p' "$0" | sed '$d'; exit 2 ;;
esac
