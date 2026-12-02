#!/usr/bin/env python3
"""Сверить опубликованные банковские операции и комиссии с входами сборки."""
from argparse import ArgumentParser
from collections import defaultdict
from datetime import datetime, timezone
from decimal import Decimal
import csv
import gzip
import json
from pathlib import Path
from zoneinfo import ZoneInfo


METHODS = {"card", "sbp"}


def rows(path):
    with gzip.open(path, "rt", encoding="utf-8", newline="") as stream:
        yield from csv.DictReader(stream, delimiter="\t", quoting=csv.QUOTE_NONE)


def table(folder, name):
    return rows(folder / f"{name}.tsv.gz")


def index(folder, name):
    return {row["id"]: row for row in table(folder, name)}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def kop(value):
    return int(Decimal(value) * 100)


def expected_store(folder, cutoff):
    orders = {r["id"]: r["customer_id"] for r in table(folder, "orders")}
    events = defaultdict(dict)
    for row in table(folder, "payments"):
        result = row["status"]
        if row["method"] in METHODS and result in {"succeeded", "failed", "refunded"} and int(row["at"]) < cutoff:
            kind = "refund" if result == "refunded" else "purchase"
            events[orders[row["order_id"]]][row["id"], kind] = (
                row["order_id"], row["at"], abs(kop(row["amount"])), result, row["method"]
            )
    return events


def expected_movie(folder, cutoff):
    events = defaultdict(dict)
    for row in table(folder, "payments"):
        if row["method"] not in METHODS:
            continue
        actor, payment = row["user_id"], row["id"]
        amount, method = kop(row["amount_rub"]), row["method"]
        if int(row["created_at"]) < cutoff:
            events[actor][payment, "purchase"] = (
                payment, row["created_at"], amount, "failed" if row["status"] == "failed" else "succeeded", method
            )
        if row["refunded_at"] and int(row["refunded_at"]) < cutoff:
            events[actor][payment, "refund"] = payment, row["refunded_at"], amount, "refunded", method
    return events


def expected_air(folder, countries, cutoff):
    tickets = {}
    for ticket in table(folder, "tickets"):
        prior = tickets.get(ticket["book_ref"])
        if prior is None or ticket["ticket_no"] < prior["ticket_no"]:
            tickets[ticket["book_ref"]] = ticket
    events = defaultdict(dict)
    for row in table(folder, "bookings"):
        country, reference = row["first_passenger_country"], row["book_ref"]
        if country in countries and int(row["book_date"]) < cutoff:
            actor = country, tickets[reference]["passenger_id"]
            events[actor][reference, "purchase"] = (
                reference, row["book_date"], kop(row["total_amount"]), "succeeded", "card"
            )
    return events


def check(dataset, air, store, movie, world):
    manifest = json.loads((dataset / "manifest.json").read_text(encoding="utf-8"))
    cutoff = min(datetime.fromisoformat(manifest["period"]["now"]).timestamp(),
                 datetime.fromisoformat(manifest["period"]["to"]).replace(tzinfo=timezone.utc).timestamp() + 86_400)
    banks = index(dataset, "banks")
    clients = index(dataset, "clients")
    accounts = index(dataset, "accounts")
    cards = index(dataset, "cards")
    expected = {
        "sto": expected_store(store, cutoff),
        "mov": expected_movie(movie, cutoff),
        "air": expected_air(air, {bank["country_code"] for bank in banks.values()}, cutoff),
    }
    source_actors = {
        source: {key: actor for actor, events in people.items() for key in events}
        for source, people in expected.items()
    }
    linked = {source: defaultdict(dict) for source in expected}
    owners = {source: {} for source in expected}
    cities = {row["id"]: row["timezone"] for row in rows(world)}
    require(all(client["city_id"] in cities for client in clients.values()), "Клиент без города World")
    monthly = defaultdict(int)
    fees = 0

    for name in ("card_operations", "transfers"):
        method = "card" if name == "card_operations" else "sbp"
        for row in table(dataset, name):
            moment = row["occurred_at"]
            require(int(moment) < cutoff, f"{name} {row['id']} на срезе или после него")
            account_id = (cards[row["card_id"]]["account_id"] if method == "card"
                          else row["sender_account_id"] or row["recipient_account_id"])
            account = accounts[account_id]
            client_id = account["client_id"]
            source = row["source"]
            if row["kind"] == "sbp_p2p" and row["status"] == "approved":
                zone = ZoneInfo(cities[clients[client_id]["city_id"]])
                month = datetime.fromtimestamp(int(moment), zone).strftime("%Y-%m")
                key = client_id, month
                amount = int(row["amount_minor"])
                previous = monthly[key]
                taxable = max(0, previous + amount - 10_000_000) - max(0, previous - 10_000_000)
                fee = min(150_000, (taxable + 100) // 200)
                require(fee == int(row["fee_minor"]), f"Неверная комиссия СБП: {row['id']}")
                fees += fee > 0
                monthly[key] += amount
            if not source or (source == "sto" and not row["source_payment_id"]):
                # Намеренная опечатка номера заказа не соответствует строке реального платежа.
                continue
            kind = "refund" if row["kind"] in {"refund", "sbp_c2b_refund"} else "purchase"
            payment_id = row["reference"] if source == "air" else row["source_payment_id"]
            key = payment_id, kind
            actor = source_actors[source].get(key)
            require(actor is not None, f"Нет операции источника {source}/{key}")
            amount_field = "amount_rub_kop" if source == "air" else "amount_minor"
            result = "failed" if row["status"] == "declined" else "refunded" if kind == "refund" else "succeeded"
            actual = row["reference"], moment, int(row[amount_field]), result, method
            require(key not in linked[source][actor], f"Двойная связь {source}/{key}")
            linked[source][actor][key] = actual
            owner = owners[source].setdefault(actor, client_id)
            require(owner == client_id, f"Платежи одного плательщика разнесены по разным клиентам: {source}/{key}")
            if source == "air":
                bank = banks[account["bank_id"]]
                require(bank["country_code"] == actor[0], f"Страна банка не совпадает с бронью {payment_id}")

    for source, observed in linked.items():
        for actor, events in observed.items():
            require(events == expected[source][actor], f"Пропущен или изменён платёж выбранного клиента {source}")
        seen = sum(map(len, observed.values()))
        field = {"air": "air_bookings_posted", "sto": "store_events_written", "mov": "movie_events_written"}[source]
        require(seen == manifest["coverage"][field], f"Число связей не совпало с манифестом {source}")
        print(f"{source}: {seen} связанных операций")
    print(f"Точно сверены комиссии СБП: {fees}")


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    for argument in ("dataset", "air", "store", "movie", "world"):
        parser.add_argument(argument, type=Path)
    args = parser.parse_args()
    check(args.dataset, args.air, args.store, args.movie, args.world)
