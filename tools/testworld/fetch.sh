#!/usr/bin/env bash
# Входы тестового мира: small одиннадцати выпусков (архив <код>-data-v1-small.tar) и full «Мира» (16 таблиц, ≈ 4 МБ)
# в ПАПКУ (по умолчанию tools/testworld/in/): ПАПКА/<код>/small/, ПАПКА/wld/full/. Уже скачанное не качает.
# Суммы сверяет world.py (sha256_tsv против <код>/expected/ репозитория). Linux, macOS, Git Bash: bash, curl, tar.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
dir="${1:-$here/in}"
base=https://github.com/Hammerhall/hammerhall-data/releases/download
for c in air sto auc mov gam spt bnk net crp sup hld; do
  d="$dir/$c"
  [ -f "$d/small/manifest.json" ] && { echo "$c: уже есть"; continue; }
  mkdir -p "$d/tmp"
  curl -fsSL --retry 5 --retry-delay 3 -o "$d/tmp/$c.tar" "$base/$c-data-v1/$c-data-v1-small.tar"
  tar -C "$d/tmp" -xf "$d/tmp/$c.tar"
  rm -rf "$d/small"
  mv "$d/tmp/$c-data-v1-small" "$d/small"
  rm -rf "$d/tmp"
  echo "$c: small скачан"
done
w="$dir/wld/full"
mkdir -p "$w"
names="$(python3 -X utf8 -I -c "import json,sys; e=json.load(open(sys.argv[1],encoding='utf-8')); print(' '.join([f['name'] for f in e['files']] + [t['name'] for t in e['texts'] if not t['name'].endswith('.svg')]))" "$root/wld/expected/wld-data-v1-full.json")"
for f in $names manifest.json; do
  [ -f "$w/$f" ] || curl -fsSL --retry 5 --retry-delay 3 -o "$w/$f" "$base/wld-data-v1/$f"
done
echo "wld: full скачан"
echo "входы — $dir (world.py --small '$dir/{code}/small' --wld-full '$w')"
