package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankModel.Account;
import io.hammerhall.data.bnk.BankModel.Card;
import io.hammerhall.data.bnk.BankModel.Client;
import io.hammerhall.data.bnk.BankModel.Event;
import io.hammerhall.data.bnk.BankModel.Merchant;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.money.Money;

import java.io.IOException;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class BankCore implements Module {
    record PeerTransfer(long id, long at, Account sender, Account recipient, long amountKop) {
    }

    record CashbackOperation(long id, int client, int mcc, long at, String kind, long amountKop, String source,
                             String reference, Long related) {
    }

    static final Key<List<CashbackOperation>> CASHBACK_OPERATIONS = Key.of("bank.cashback_operations");
    static final Key<List<PeerTransfer>> PEER_TRANSFERS = Key.of("bank.peer_transfers");
    static final Key<List<Client>> CLIENTS = Key.of("bank.clients");
    static final Key<Map<String, Long>> COVERAGE = Key.of("bank.coverage");
    private static final long SBP_ALLOWANCE = 10_000_000L;
    private static final long SBP_FEE_CAP = 150_000L;
    private static final String[] PATRONYMICS_M = {"Александрович", "Иванович", "Сергеевич", "Андреевич", "Викторович"};
    private static final String[] PATRONYMICS_F = {"Александровна", "Ивановна", "Сергеевна", "Андреевна", "Викторовна"};

    @Override public String name() { return "ledger"; }

    @Override
    public List<String> tables() {
        return List.of("banks", "clients", "accounts", "cards", "merchants", "card_operations", "transfers", "account_entries");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        long cutoff = Math.min(ctx.period().nowEpoch(), ctx.period().endEpochExclusive());
        BankPopulation population = new BankSources(ctx, cutoff).load();
        BankModel model = new BankModel();
        model.establishPopulation(population, ctx, cutoff);
        model.establishMerchants(population, ctx);
        List<Event> events = new BankSchedule(ctx, model, cutoff).build();
        ctx.log("физические лица: " + model.clients.size() + ", событий до разнесения: " + events.size());

        TableSink banks = ctx.streamSink("banks");
        for (BankCatalog.Bank bank : BankCatalog.BANKS) {
            banks.add(bank.id(), bank.country(), bank.name(), bank.currency().name(), bank.currency().scale());
        }
        ctx.close("banks");
        writeClients(ctx, model.clients);
        writeMerchants(ctx, model.merchants);

        TableSink accounts = ctx.streamSink("accounts");
        TableSink cards = ctx.streamSink("cards");
        for (Account account : model.accounts) {
            for (Card card : account.cards) {
                cards.add(card.id(), account.person.bank.id(), account.id, cardMask(card), card.network(),
                        card.virtual(), card.issued(), card.expires(), card.blocked(), card.replaces());
            }
        }
        // Ссылки на счета будут закрыты после проведения журнала и подсчёта итоговых остатков.
        ctx.close("cards");
        TableSink operations = ctx.streamSink("card_operations");
        TableSink transfers = ctx.streamSink("transfers");
        TableSink entries = ctx.streamSink("account_entries");
        Ledger ledger = new Ledger(ctx, operations, transfers, entries, model.merchants);
        for (Event event : events) ledger.record(event);

        for (Account account : model.accounts) {
            if (account.reserved != 0) throw new IllegalStateException("Остались неразнесённые платежи: счёт " + account.id);
            accounts.add(account.id, account.person.bank.id(), account.person.id, accountMask(account), account.kind,
                    account.currency().name(), account.opened, account.closed, account.balance);
        }
        ctx.close("accounts");
        ctx.close("card_operations");
        ctx.close("transfers");
        ctx.close("account_entries");

        Map<String, Long> coverage = new LinkedHashMap<>(population.coverage);
        appendCoverage("store", "sto", population, ledger, coverage);
        appendCoverage("movie", "mov", population, ledger, coverage);
        coverage.put("air_bookings_posted", ledger.linkedCounts.getOrDefault("air", 0L));
        ctx.put(COVERAGE, Collections.unmodifiableMap(coverage));
        ctx.put(CLIENTS, List.copyOf(model.clients));
        ctx.put(PEER_TRANSFERS, List.copyOf(ledger.peerTransfers));
        ctx.put(CASHBACK_OPERATIONS, List.copyOf(ledger.cashbackOperations));
    }

    private static void appendCoverage(String key, String source, BankPopulation population, Ledger ledger,
                                       Map<String, Long> coverage) {
        long planned = population.people.stream().flatMap(person -> person.merchantPayments.stream())
                .filter(p -> p.merchant().source.equals(source)).count();
        coverage.put(key + "_events_expected", planned);
        coverage.put(key + "_events_written", ledger.linkedCounts.getOrDefault(source, 0L));
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Map<String, Long> c = ctx.get(COVERAGE);
        for (String prefix : List.of("store", "movie")) {
            report.expect("сквозная связь " + prefix, c.get(prefix + "_events_expected").equals(c.get(prefix + "_events_written")),
                    "операций: " + c.get(prefix + "_events_written"));
        }
        report.expect("сквозная связь air", c.get("air_bookings_linked").equals(c.get("air_bookings_posted")),
                "броней: " + c.get("air_bookings_posted"));
        report.ok("остатки и срок действия", "проверены в порядке проведения каждой операции");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("card_operations", "source", "air"),
                Aggregate.countEq("card_operations", "status", "declined"),
                Aggregate.countEq("transfers", "kind", "sbp_p2p"));
    }

    private static void writeClients(GenContext ctx, List<Client> clients) throws IOException {
        TableSink sink = ctx.streamSink("clients");
        for (Client client : clients) {
            var person = client.person();
            var profile = person.profile;
            String patronymic = person.bank == BankCatalog.DRAUPNIR
                    ? ctx.stream("bank.patronymic").at(person.id).pick(profile.gender().equals("f") ? PATRONYMICS_F : PATRONYMICS_M)
                    : null;
            sink.add(person.id, person.bank.id(), profile.name(), patronymic, profile.gender(), person.birth(ctx), profile.city().id(),
                    client.channel(), client.mainBank() ? "primary" : "shopping", client.primary().opened, client.primary().closed);
        }
        ctx.close("clients");
    }

    private static void writeMerchants(GenContext ctx, List<Merchant> merchants) throws IOException {
        TableSink sink = ctx.streamSink("merchants");
        for (Merchant m : merchants) sink.add(m.id(), m.country(), m.name(), m.mcc(), m.city(), m.city() == null);
        ctx.close("merchants");
    }

    private static String accountMask(Account a) {
        return a.person.bank.country() + "** **** **** " + suffix(a.id);
    }

    private static String cardMask(Card card) {
        String prefix = switch (card.network()) {
            case "MIR" -> "2200";
            case "Mastercard" -> "5300";
            case "Visa" -> "4100";
            case "UnionPay" -> "6200";
            default -> throw new IllegalArgumentException("Неизвестная платёжная система");
        };
        return prefix + " **** **** " + suffix(card.id());
    }

    private static String suffix(int id) {
        return String.format(Locale.ROOT, "%04d", id % 10_000);
    }

    private static final class Ledger {
        private record FeeKey(int client, YearMonth month) {
        }

        final Map<String, Long> linkedCounts = new HashMap<>();
        final List<PeerTransfer> peerTransfers = new ArrayList<>();
        final List<CashbackOperation> cashbackOperations = new ArrayList<>();
        private final Map<Integer, Long> originals = new HashMap<>();
        private final Map<FeeKey, Long> monthly = new HashMap<>();
        private final GenContext ctx;
        private final TableSink cards;
        private final TableSink transfers;
        private final TableSink entries;
        private final List<Merchant> merchants;
        private long cardId;
        private long transferId;
        private long entryId;

        Ledger(GenContext ctx, TableSink cards, TableSink transfers, TableSink entries, List<Merchant> merchants) {
            this.ctx = ctx;
            this.cards = cards;
            this.transfers = transfers;
            this.entries = entries;
            this.merchants = merchants;
        }

        void record(Event event) throws IOException {
            Account account = event.account();
            if (event.kind().equals("closure")) {
                if (account.reserved != 0) throw new IllegalStateException("Закрытие до проведения платежей");
                if (account.balance > 0) {
                    writeTransfer(new Event(event.at(), account, null, "closure", account.balance, 0, null,
                            event.counterparty(), null, null, null, null, null, null, null, 0), null, 0L);
                }
                return;
            }
            if (!account.active(event.at()) || event.peer() != null && !event.peer().active(event.at())) {
                throw new IllegalStateException("Операция по неактивному счёту: " + event);
            }
            boolean isLinked = event.linked();
            if (isLinked) linkedCounts.merge(event.source(), 1L, Long::sum);

            FeeKey key = event.kind().equals("sbp_p2p")
                    ? new FeeKey(account.person.id,
                    YearMonth.from(io.hammerhall.data.core.time.Period.localDate(event.at(), account.person.profile.city().zone()))) : null;
            long previous = key == null ? 0 : monthly.getOrDefault(key, 0L);
            long fee = key == null ? 0 : sbpFee(previous, event.amount());
            String reason = event.reason();
            if (!event.credit() && reason == null) {
                if (isLinked) account.reserved -= event.amount();
                if (account.balance - account.reserved < Math.addExact(event.amount(), fee)) {
                    if (isLinked) throw new IllegalStateException("Недостаточный резерв под связанный платёж");
                    reason = "insufficient_funds";
                }
            }

            Long related = null;
            if (event.chain() != 0 && event.credit()) {
                related = originals.get(event.chain());
                if (related == null) return;
            }
            if (event.card()) writeCard(event, reason, related);
            else writeTransfer(event, reason, fee);
            if (key != null && reason == null) monthly.put(key, Math.addExact(previous, event.amount()));
        }

        private void writeCard(Event e, String reason, Long related) throws IOException {
            Account a = e.account();
            Card card = a.cards.stream().filter(candidate -> candidate.valid(e.at())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Нет действующей карты для счёта " + a.id));
            long id = ++cardId;
            cards.add(id, a.person.bank.id(), card.id(), e.merchant(), e.at(), e.kind(),
                    reason == null ? "approved" : "declined", reason, e.amount(), a.currency().name(),
                    e.amountRubKop(), e.fx(), e.source(), e.reference(), e.sourcePayment(), related);
            if (e.anomaly() != null) ctx.planted().add(e.anomaly(), id);
            if (reason == null) {
                if (e.chain() != 0 && !e.credit()) originals.put(e.chain(), id);
                if (a.person.bank == BankCatalog.DRAUPNIR && e.merchant() != null
                        && (e.kind().equals("purchase") || e.kind().equals("refund") || e.kind().equals("reversal"))) {
                    int mcc = merchants.get(e.merchant() - 1).mcc();
                    cashbackOperations.add(new CashbackOperation(id, a.person.id, mcc, e.at(), e.kind(),
                            e.amount(), e.source(), e.reference(), related));
                }
                post(a, e.credit() ? e.amount() : -e.amount(), e.at(), id, null, e.credit() ? "credit" : "debit");
            }
        }

        private void writeTransfer(Event e, String reason, long fee) throws IOException {
            Account a = e.account();
            Account peer = e.peer();
            long id = ++transferId;
            Integer sender = e.credit() ? null : a.id;
            Integer recipient = e.credit() ? Integer.valueOf(a.id) : peer == null ? null : peer.id;
            transfers.add(id, a.person.bank.id(), sender, recipient, e.merchant(), e.counterparty(), e.at(), e.kind(),
                    reason == null ? "approved" : "declined", reason, e.amount(), a.currency().name(),
                    peer == null ? null : e.peerAmount(), peer == null ? null : peer.currency().name(),
                    reason == null ? fee : 0L, e.source(), e.reference(), e.sourcePayment());
            if (reason == null) {
                post(a, e.credit() ? e.amount() : -e.amount(), e.at(), null, id, e.credit() ? "credit" : "debit");
                if (fee != 0) post(a, -fee, e.at(), null, id, "fee");
                if (peer != null) {
                    post(peer, e.peerAmount(), e.at(), null, id, "credit");
                    if (a.person.bank == BankCatalog.DRAUPNIR && peer.person.bank == BankCatalog.DRAUPNIR
                            && a.person.id != peer.person.id && (e.kind().equals("sbp_p2p") || e.kind().equals("internal"))) {
                        peerTransfers.add(new PeerTransfer(id, e.at(), a, peer, e.amount()));
                    }
                }
            }
        }

        private void post(Account a, long amount, long at, Long card, Long transfer, String kind) throws IOException {
            a.balance = Math.addExact(a.balance, amount);
            if (a.balance < 0) throw new IllegalStateException("Дебетовый счёт в минусе: " + a.id);
            if (a.savingsMovements != null) a.savingsMovements.add(new BankModel.SavingsMovement(at, a.balance));
            entries.add(++entryId, a.id, card, transfer, at, kind, amount, a.balance);
        }

        private static long sbpFee(long previous, long amount) {
            long after = Math.addExact(previous, amount);
            long taxable = Math.max(0, after - SBP_ALLOWANCE) - Math.max(0, previous - SBP_ALLOWANCE);
            return Math.min(SBP_FEE_CAP, Money.mulDiv(taxable, 5, 1_000));
        }
    }
}
