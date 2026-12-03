package io.hammerhall.data.crypto;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ExchangeModule implements Module {
    private static final int ACCOUNT_COUNT = 48;
    private static final long DEPOSIT = 500_000_000L;
    private static final long WITHDRAWAL = 5_000_000L;
    private static final List<String> ASSETS = List.of("RUB", "BTC", "ETH");
    private static final List<Market> MARKETS = List.of(
            new Market(1, "BTC", 100_000, 830_000),
            new Market(2, "ETH", 1000, 27_000));
    private static final Key<Boolean> BALANCED = Key.of("exchange.balanced");
    private final List<BankAccounts.Account> bankAccounts;

    ExchangeModule(List<BankAccounts.Account> bankAccounts) {
        this.bankAccounts = bankAccounts;
    }

    @Override public String name() { return "exchange"; }

    @Override
    public List<String> tables() {
        return List.of("assets", "markets", "exchange_accounts", "fiat_transfers", "balances", "orders", "trades", "book_levels");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.sum("trades", "quote_minor"), Aggregate.sum("book_levels", "lots"),
                Aggregate.countEq("orders", "status", "cancelled"), Aggregate.countEq("fiat_transfers", "direction", "deposit"));
    }

    static int roundCount(GenContext ctx) {
        int wanted = (int) Math.round(1200 * ctx.profile().scale());
        long slots = (ctx.period().endEpochExclusive() - ctx.period().startEpoch() - 7200) / 300;
        return (int) Math.min(wanted, slots);
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        if (bankAccounts.size() < ACCOUNT_COUNT) {
            throw new IOException("Недостаточно активных рублёвых счетов банка: " + bankAccounts.size() + " из " + ACCOUNT_COUNT);
        }
        TableSink assets = ctx.sink("assets");
        assets.add("RUB", 2);
        assets.add("BTC", 8);
        assets.add("ETH", 6);
        ctx.close("assets");
        TableSink markets = ctx.sink("markets");
        for (Market market : MARKETS) {
            markets.add(market.id(), market.asset() + "/RUB", market.asset(), "RUB", market.lotSize());
        }
        ctx.close("markets");

        TableSink accounts = ctx.streamSink("exchange_accounts");
        RandomStreams.Stream rank = ctx.stream("exchange.accountRank");
        List<BankAccounts.Account> selected = new ArrayList<>(bankAccounts);
        selected.sort(Comparator.comparingLong((BankAccounts.Account a) -> rank.hash(a.accountId()))
                .thenComparingLong(BankAccounts.Account::accountId));
        for (int i = 0; i < ACCOUNT_COUNT; i++) {
            BankAccounts.Account account = selected.get(i);
            accounts.add(i + 1, account.accountId(), account.clientId());
        }
        ctx.close("exchange_accounts");

        TableSink transfers = ctx.streamSink("fiat_transfers");
        long start = ctx.period().startEpoch();
        long end = ctx.period().endEpochExclusive();
        long[][] wallets = new long[ACCOUNT_COUNT + 1][ASSETS.size()];
        for (int account = 1; account <= ACCOUNT_COUNT; account++) {
            transfers.add(account, account, "CRX-IN-" + account, start + account, "deposit", DEPOSIT);
            wallets[account][0] = DEPOSIT;
            for (Market market : MARKETS) wallets[account][market.id()] = market.openingBalance();
        }

        TableSink orders = ctx.streamSink("orders");
        TableSink trades = ctx.streamSink("trades");
        TableSink levels = ctx.sink("book_levels");
        RandomStreams.Stream pricing = ctx.stream("exchange.price");
        for (int round = 1; round <= roundCount(ctx); round++) {
            Market market = MARKETS.get((round - 1) % MARKETS.size());
            long time = start + 3600 + (round - 1) * 300L;
            Rng random = pricing.at(round);
            writeRound(market, round, time, random, wallets, orders, trades, levels);
        }

        TableSink balances = ctx.sink("balances");
        boolean nonnegative = true;
        for (int account = 1; account <= ACCOUNT_COUNT; account++) {
            transfers.add(ACCOUNT_COUNT + account, account, "CRX-OUT-" + account, end - 120 + account, "withdrawal", WITHDRAWAL);
            wallets[account][0] -= WITHDRAWAL;
            for (int asset = 0; asset < ASSETS.size(); asset++) {
                long opening = asset == 0 ? 0 : MARKETS.get(asset - 1).openingBalance();
                balances.add(account, ASSETS.get(asset), opening, wallets[account][asset]);
                nonnegative &= wallets[account][asset] >= 0;
            }
        }
        ctx.put(BALANCED, nonnegative);
    }

    private static void writeRound(Market market, int round, long time, Rng random, long[][] wallets,
                                   TableSink orders, TableSink trades, TableSink levels) throws IOException {
        long ask = market.anchorPrice() + random.between(-1_000, 1_000) + round % 25 * 5L;
        int first = (round - 1) * 5;
        List<OrderBook.Order> batch = List.of(
                new OrderBook.Order(first + 1, account(round, 0), OrderBook.Side.SELL, time, ask, 3),
                new OrderBook.Order(first + 2, account(round, 1), OrderBook.Side.SELL, time, ask, 3),
                new OrderBook.Order(first + 3, account(round, 2), OrderBook.Side.SELL, time + 1, ask + 30, 2),
                new OrderBook.Order(first + 4, account(round, 3), OrderBook.Side.BUY, time + 2, ask - 10, 2),
                new OrderBook.Order(first + 5, account(round, 4), OrderBook.Side.BUY, time + 3, ask + 10, random.between(4, 5)));
        OrderBook book = new OrderBook();
        for (OrderBook.Order order : batch) {
            book.submit(order, (maker, taker, volume) -> {
                long quote = maker.price * volume;
                int buyer = maker.buy ? maker.account : taker.account;
                int seller = maker.buy ? taker.account : maker.account;
                if (wallets[buyer][0] < quote || wallets[seller][market.id()] < market.lotSize() * volume) {
                    throw new IOException("Недостаточно средств при исполнении заявки " + taker.id);
                }
                wallets[buyer][0] -= quote;
                wallets[seller][0] += quote;
                wallets[buyer][market.id()] += market.lotSize() * volume;
                wallets[seller][market.id()] -= market.lotSize() * volume;
                trades.add(trades.rows() + 1, market.id(), maker.id, taker.id, taker.time, maker.price, volume, quote);
            });
        }
        Map<Level, Integer> remaining = new LinkedHashMap<>();
        for (OrderBook.Order order : batch) {
            orders.add(order.id, round, market.id(), order.account, order.time, order.side(), order.price,
                    order.lots, order.lots - order.remaining, order.remaining == 0 ? "filled" : "cancelled");
            if (order.remaining > 0) remaining.merge(new Level(order.side(), order.price), order.remaining, Integer::sum);
        }
        for (Map.Entry<Level, Integer> level : remaining.entrySet()) {
            levels.add(market.id(), round, level.getKey().side(), level.getKey().price(), time + 4, level.getValue());
        }
    }

    private static int account(int round, int slot) {
        return ((round - 1) + slot) % ACCOUNT_COUNT + 1;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        report.expect("биржа: неотрицательные остатки", ctx.get(BALANCED), "после сделок и фиатных расчётов");
    }

    private record Level(String side, long price) {
    }

    private record Market(int id, String asset, long lotSize, int anchorPrice) {
        long openingBalance() {
            return 1000 * lotSize;
        }
    }
}
