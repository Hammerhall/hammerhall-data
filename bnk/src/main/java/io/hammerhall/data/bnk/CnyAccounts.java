package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankModel.Client;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class CnyAccounts implements Module {
    static final Key<Map<String, Long>> COVERAGE = Key.of("cny.coverage");
    private static final BankCurrency CURRENCY = BankCurrency.CNY;

    @Override public String name() { return "cny"; }
    @Override public List<String> requires() { return List.of("ledger"); }
    @Override public List<String> tables() { return List.of("cny_fx_rates", "cny_accounts", "cny_operations"); }

    @Override
    public void generate(GenContext ctx) throws IOException {
        long cutoff = Math.min(ctx.period().nowEpoch(), ctx.period().endEpochExclusive());
        TableSink rates = ctx.streamSink("cny_fx_rates");
        for (LocalDate day = ctx.period().from(); at(day, 0) < cutoff; day = day.plusDays(1)) {
            rates.add(day, CURRENCY.rate(day));
        }
        ctx.close("cny_fx_rates");

        TableSink accounts = ctx.streamSink("cny_accounts");
        TableSink operations = ctx.streamSink("cny_operations");
        int counterparty = BankCatalog.forCountry("CN").id();
        Map<String, Long> coverage = new LinkedHashMap<>();
        for (String kind : List.of("rub_funding", "buy_cny", "sell_cny", "cny_incoming", "cny_outgoing")) {
            coverage.put(kind, 0L);
        }
        for (Client client : ctx.get(BankCore.CLIENTS)) {
            if (client.person().bank != BankCatalog.DRAUPNIR || client.primary().closed != null) continue;
            Rng rng = ctx.stream("cny.accounts").at(client.person().id);
            if (!rng.chance(0.14)) continue;
            LocalDate issue = BankModel.utc(client.primary().opened + rng.between(20, 365) * BankModel.DAY);
            long opened = at(issue, 9);
            if (opened >= cutoff) continue;

            int id = (int) accounts.rows() + 1;
            var ledger = new Ledger(id, operations, coverage, opened, cutoff, counterparty);
            ledger.post(opened, "rub_funding", null, null, rng.between(7, 45) * 1_000_000L, 0);
            for (YearMonth month = YearMonth.from(issue); at(month.atDay(1), 0) < cutoff; month = month.plusMonths(1)) {
                ledger.month(month, ctx.stream("cny.month").at(client.person().id, month.atDay(1)));
            }
            String mask = String.format(Locale.ROOT, "RU** **** CNY %04d", id % 10_000);
            accounts.add(id, client.person().id, client.person().bank.id(), mask, opened, ledger.rub, ledger.cny);
        }
        ctx.close("cny_accounts");
        ctx.close("cny_operations");
        coverage.put("accounts", accounts.rows());
        coverage.put("daily_rates", rates.rows());
        ctx.put(COVERAGE, coverage);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("cny_operations", "kind", "buy_cny"),
                Aggregate.countEq("cny_operations", "kind", "sell_cny"),
                Aggregate.countEq("cny_operations", "kind", "cny_outgoing"),
                Aggregate.sum("cny_accounts", "cny_balance_minor"));
    }

    private static long at(LocalDate date, int hour) {
        return date.atTime(hour, 0).toEpochSecond(ZoneOffset.UTC);
    }

    private static final class Ledger {
        private final int account;
        private final TableSink operations;
        private final Map<String, Long> coverage;
        private final long opened;
        private final long cutoff;
        private final int counterparty;
        long rub;
        long cny;

        Ledger(int account, TableSink operations, Map<String, Long> coverage, long opened, long cutoff, int counterparty) {
            this.account = account;
            this.operations = operations;
            this.coverage = coverage;
            this.opened = opened;
            this.cutoff = cutoff;
            this.counterparty = counterparty;
        }

        void month(YearMonth month, Rng rng) throws IOException {
            if (rng.chance(0.22)) {
                long time = at(month.atDay(2), 10);
                if (active(time)) post(time, "rub_funding", null, null, rng.between(10, 95) * 100_000L, 0);
            }

            LocalDate buyDay = month.atDay(4);
            long time = at(buyDay, 12);
            long quantity = rng.between(2, 45) * 10_000L;
            long cost = CURRENCY.toRubKop(quantity, CURRENCY.rate(buyDay));
            if (active(time) && rub >= cost) post(time, "buy_cny", buyDay, null, -cost, quantity);

            LocalDate sellDay = month.atDay(11);
            time = at(sellDay, 14);
            if (active(time) && cny > 0 && rng.chance(0.49)) {
                long sold = Math.min(cny, rng.between(2, 22) * 10_000L);
                long proceeds = CURRENCY.toRubKop(sold, CURRENCY.rate(sellDay));
                post(time, "sell_cny", sellDay, null, proceeds, -sold);
            }

            time = at(month.atDay(18), 16);
            if (!active(time)) return;
            long amount = rng.between(2, 26) * 10_000L;
            if (rng.chance(0.23)) {
                post(time, "cny_incoming", null, counterparty, 0, amount);
            } else if (cny >= amount && rng.chance(0.38)) {
                post(time, "cny_outgoing", null, counterparty, 0, -amount);
            }
        }

        void post(long at, String kind, LocalDate rate, Integer destination, long rubDelta, long cnyDelta) throws IOException {
            rub = Math.addExact(rub, rubDelta);
            cny = Math.addExact(cny, cnyDelta);
            if (rub < 0 || cny < 0) throw new IllegalStateException("Отрицательный остаток валютного счёта");
            operations.add(operations.rows() + 1, account, at, kind, rate, destination, rubDelta, cnyDelta, rub, cny);
            coverage.merge(kind, 1L, Long::sum);
        }

        private boolean active(long at) {
            return at >= opened && at < cutoff;
        }
    }
}
