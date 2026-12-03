package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankModel.Account;
import io.hammerhall.data.bnk.BankModel.Client;
import io.hammerhall.data.bnk.BankModel.SavingsMovement;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.money.Money;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class BankSavings implements Module {
    static final Key<Map<String, Long>> COVERAGE = Key.of("savings.coverage");
    private static final int SAVINGS_SPREAD = 200;

    @Override public String name() { return "savings"; }
    @Override public List<String> requires() { return List.of("ledger"); }
    @Override
    public List<String> tables() {
        return List.of("bank_key_rates", "term_deposits", "deposit_events", "savings_balances", "savings_interest_periods");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        var rateTable = ctx.streamSink("bank_key_rates");
        for (var rate : BankKeyRates.SCHEDULE) rateTable.add(rate.effectiveOn(), rate.basisPoints(), rate.source());
        ctx.close("bank_key_rates");
        var deposits = ctx.streamSink("term_deposits");
        var depositEvents = ctx.streamSink("deposit_events");
        var balances = ctx.streamSink("savings_balances");
        var interest = ctx.streamSink("savings_interest_periods");
        var history = new History(ctx, deposits, depositEvents, balances, interest);
        for (Client client : ctx.get(BankCore.CLIENTS)) {
            if (client.person().bank != BankCatalog.DRAUPNIR) continue;
            history.addDeposit(client);
            Account savings = client.second();
            if (savings != null && savings.savingsMovements != null) history.addSavings(savings);
        }
        ctx.close("term_deposits");
        ctx.close("deposit_events");
        ctx.close("savings_balances");
        ctx.close("savings_interest_periods");
        var coverage = new LinkedHashMap<String, Long>();
        coverage.put("term_deposits", deposits.rows());
        coverage.put("matured_deposits", history.maturedDeposits);
        coverage.put("savings_accounts", balances.rows());
        coverage.put("interest_periods", interest.rows());
        ctx.put(COVERAGE, coverage);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("bank_key_rates", "source", "published"),
                Aggregate.sum("term_deposits", "interest_paid_kop"),
                Aggregate.sum("savings_balances", "capitalized_kop"));
    }

    private static final class History {
        private final GenContext ctx;
        private final Period period;
        private final long cutoff;
        private final LocalDate cutoffDay;
        private final TableSink deposits;
        private final TableSink depositEvents;
        private final TableSink balances;
        private final TableSink interest;
        long maturedDeposits;

        History(GenContext ctx, TableSink deposits, TableSink depositEvents, TableSink balances, TableSink interest) {
            this.ctx = ctx;
            period = ctx.period();
            cutoff = Math.min(period.nowEpoch(), period.endEpochExclusive());
            cutoffDay = period.businessDate(cutoff);
            this.deposits = deposits;
            this.depositEvents = depositEvents;
            this.balances = balances;
            this.interest = interest;
        }

        void addDeposit(Client client) throws IOException {
            Account current = client.primary();
            if (current.closed != null) return;
            Rng rng = ctx.stream("savings.deposit").at(client.person().id);
            if (!rng.chance(0.18)) return;
            long eligible = current.opened + rng.between(20, 430) * BankModel.DAY;
            LocalDate opened = period.businessDate(eligible).plusDays(1);
            long openedAt = period.businessMidnight(opened);
            if (openedAt >= cutoff) return;

            int months = rng.pick(List.of(3, 6, 9, 12));
            LocalDate maturity = opened.plusMonths(months);
            long maturityAt = period.businessMidnight(maturity);
            LocalDate accruedUntil = maturity.isBefore(cutoffDay) ? maturity : cutoffDay;
            long principal = rng.between(4, 100) * 500_000L;
            var keyRate = BankKeyRates.at(opened);
            int spread = rng.between(2, 6) * 25;
            int annual = keyRate.basisPoints() - spread;
            long earned = Money.mulDiv(principal, annual * ChronoUnit.DAYS.between(opened, accruedUntil),
                    BankKeyRates.DAILY_DENOMINATOR);
            boolean closed = maturityAt < cutoff;
            int id = (int) deposits.rows() + 1;
            deposits.add(id, client.person().id, opened, maturity, closed ? maturityAt : null, accruedUntil, months,
                    principal, keyRate.effectiveOn(), spread, annual, closed ? 0L : earned, closed ? earned : 0L,
                    closed ? 0L : principal);
            depositEvents.add(depositEvents.rows() + 1, id, openedAt, "funding", principal, principal);
            if (closed) {
                maturedDeposits++;
                depositEvents.add(depositEvents.rows() + 1, id, maturityAt, "interest", earned, principal + earned);
                depositEvents.add(depositEvents.rows() + 1, id, maturityAt, "payout", -(principal + earned), 0L);
            }
        }

        void addSavings(Account account) throws IOException {
            List<SavingsMovement> movements = account.savingsMovements;
            LocalDate end = account.closed == null ? cutoffDay : period.businessDate(account.closed);
            LocalDate start = period.businessDate(account.opened);
            long principal = 0;
            long capitalized = 0;
            long pending = 0;
            int move = 0;
            for (LocalDate day = start; day.isBefore(end);) {
                LocalDate nextMonth = day.withDayOfMonth(1).plusMonths(1);
                LocalDate stop = nextMonth.isBefore(end) ? nextMonth : end;
                long weightedBalance = 0;
                for (LocalDate current = day; current.isBefore(stop); current = current.plusDays(1)) {
                    long nextDay = period.businessMidnight(current.plusDays(1));
                    while (move < movements.size() && movements.get(move).at() < nextDay) {
                        principal = movements.get(move++).balanceKop();
                    }
                    int rate = BankKeyRates.at(current).basisPoints() - SAVINGS_SPREAD;
                    weightedBalance = Math.addExact(weightedBalance, Math.multiplyExact(principal + capitalized, rate));
                }
                long earned = BankKeyRates.roundedDailyInterest(weightedBalance);
                long boundary = period.businessMidnight(stop);
                Long creditAt = null;
                if (stop.equals(end) && account.closed != null) {
                    creditAt = account.closed;
                } else if (stop.equals(nextMonth) && boundary < cutoff) {
                    creditAt = boundary;
                }
                interest.add(account.id, day, stop, capitalized, earned, creditAt);
                if (creditAt == null) pending = earned;
                else capitalized += earned;
                day = stop;
            }
            balances.add(account.id, SAVINGS_SPREAD, account.balance, account.closed == null ? capitalized : 0L,
                    pending, account.closed == null ? 0L : capitalized);
        }
    }
}
