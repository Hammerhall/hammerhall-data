#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 5 ]]; then
  echo 'Запуск: bnk/build-small.sh КАТАЛОГ_AIR КАТАЛОГ_STO КАТАЛОГ_MOV ФАЙЛ_WORLD_CITIES КАТАЛОГ_ВЫХОДА' >&2
  exit 2
fi
root="$(cd "$(dirname "$0")/.." && pwd)"
air=$1
sto=$2
mov=$3
world=$4
out=$5

exec "$root/build.sh" bnk run generate --profile small --inputs strict --out "$out" \
  --world "$world" --airports "$air/airports.tsv.gz" --bookings "$air/bookings.tsv.gz" --tickets "$air/tickets.tsv.gz" \
  --store_cities "$sto/cities.tsv.gz" --store_customers "$sto/customers.tsv.gz" --store_orders "$sto/orders.tsv.gz" \
  --store_payments "$sto/payments.tsv.gz" --store_codes "$sto/activation_codes.tsv.gz" \
  --movie_users "$mov/users.tsv.gz" --movie_payments "$mov/payments.tsv.gz" --movie_activations "$mov/activations.tsv.gz"
