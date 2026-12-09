#!/usr/bin/env bash
# Пересборка «Фенсалира» на новых выпусках соседей — одной командой (из корня репозитория):
#   bash sup/rebuild.sh [ПАПКА_МАНИФЕСТОВ]
# 1) суммы входов: для каждого входа паспорта — sha256_tsv его файла из manifest.json выпуска-источника (со страницы
#    выпуска или из ПАПКА_МАНИФЕСТОВ/<выпуск>/manifest.json) → sup/dataset.properties и SupInputs.java;
# 2) входы — tools/ci/inputs.sh sup sup/work (суммы сверяются с паспортом);
# 3) small, medium, full — generate --inputs strict, затем freeze → sup/expected/sup-data-v1-<профиль>.json.
# Переменные: JAVA_XMX (по умолчанию 5g — все профили), OUT (папка выпусков, по умолчанию target/sup-out), PROFILES
# (по умолчанию «small medium full»), SKIP_INPUTS=1 — входы уже на месте.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
MAN="${1:-}"
OUT="${OUT:-$ROOT/target/sup-out}"
PROFILES="${PROFILES:-small medium full}"
REPO="${GITHUB_REPOSITORY:-Hammerhall/hammerhall-data}"
PY="${PYTHON:-python3}"

"$PY" -X utf8 -I - "$ROOT" "$MAN" "$REPO" <<'EOF'
import json, re, sys, urllib.request
from pathlib import Path
root, man, repo = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
passport = root / "sup" / "dataset.properties"
java = root / "sup/src/main/java/io/hammerhall/data/sup/SupInputs.java"
props = {}
for line in passport.read_text(encoding="utf-8").splitlines():
    if line and not line.startswith("#") and "=" in line:
        k, v = line.split("=", 1)
        props[k] = v
names = props["inputs"].split()
manifests = {}
def manifest(release):
    if release not in manifests:
        if man:
            manifests[release] = json.loads((Path(man) / release / "manifest.json").read_text(encoding="utf-8"))
        else:
            url = f"https://github.com/{repo}/releases/download/{release}/manifest.json"
            with urllib.request.urlopen(url) as r:
                manifests[release] = json.loads(r.read().decode("utf-8"))
    return manifests[release]
ptext, jtext, changed = passport.read_text(encoding="utf-8"), java.read_text(encoding="utf-8"), 0
for n in names:
    rel, file = props[f"input.{n}.release"], props[f"input.{n}.file"]
    sums = {f["name"]: f["sha256_tsv"] for f in manifest(rel)["files"]}
    new, old = sums[file], props[f"input.{n}.sha256_tsv"]
    if new == old:
        continue
    changed += 1
    ptext = ptext.replace(f"input.{n}.sha256_tsv={old}", f"input.{n}.sha256_tsv={new}")
    pat = re.compile(r'(new In\("' + re.escape(n) + r'", "[^"]+", "[^"]+", ")' + old + '"')
    jtext, k = pat.subn(lambda m: m.group(1) + new + '"', jtext)
    if k != 1:
        sys.exit(f"SupInputs.java: вход {n} не найден")
    print(f"  {n}: {old[:12]} → {new[:12]} ({rel})")
passport.write_text(ptext, encoding="utf-8", newline="\n")
java.write_text(jtext, encoding="utf-8", newline="\n")
print(f"сумм входов изменилось: {changed}")
EOF

[ "${SKIP_INPUTS:-0}" = 1 ] || bash tools/ci/inputs.sh sup sup/work
./build.sh sup compile
mkdir -p "$OUT"
for P in $PROFILES; do
  echo "=== $P"
  rm -rf "$OUT/sup-data-v1-$P"
  JAVA_XMX="${JAVA_XMX:-5g}" ./build.sh sup exec generate --profile "$P" --out "$OUT/sup-data-v1-$P" --inputs strict
  ./build.sh sup exec freeze "$OUT/sup-data-v1-$P" --out "sup/expected/sup-data-v1-$P.json"
done
echo "готово: ожидания — sup/expected/, выпуски — $OUT"
