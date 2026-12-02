package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankModel.Client;
import io.hammerhall.data.bnk.CreditTerms.Debt;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class CreditCards implements Module {
    static final Key<Map<String, Long>> COVERAGE = Key.of("credit.coverage");
    private static final Debt ZERO = new Debt(0, 0);
    private static final int GRACE_DAYS = 20;
    private static final int MINIMUM_BPS = 500;
    private static final long MINIMUM_FLOOR_KOP = 50_000;

    @Override public String name() { return "credit"; }
    @Override public List<String> requires() { return List.of("ledger"); }
    @Override public List<String> tables() { return List.of("credit_cards", "credit_card_statements", "credit_card_events"); }

    @Override
    public void generate(GenContext ctx) throws IOException {
        TableSink cards = ctx.streamSink("credit_cards");
        TableSink statements = ctx.streamSink("credit_card_statements");
        TableSink events = ctx.streamSink("credit_card_events");
        var history = new History(ctx, statements, events);
        for (Client client : ctx.get(BankCore.CLIENTS)) {
            if (client.person().bank != BankCatalog.DRAUPNIR || client.primary().closed != null) continue;
            Rng rng = ctx.stream("credit.card").at(client.person().id);
            if (!rng.chance(0.20)) continue;
            long eligible = client.primary().opened + rng.between(20, 180) * BankModel.DAY;
            YearMonth month = YearMonth.from(ctx.period().businessDate(eligible));
            long issued = history.at(month.atDay(22), 9);
            if (issued < eligible) {
                month = month.plusMonths(1);
                issued = history.at(month.atDay(22), 9);
            }
            if (issued >= history.cutoff) continue;

            int card = (int) cards.rows() + 1;
            var terms = new CreditTerms(rng.between(6, 32) * 500_000L, rng.between(20, 34) * 100,
                    MINIMUM_BPS, MINIMUM_FLOOR_KOP, GRACE_DAYS);
            Debt debt = history.build(card, client.person().id, month, terms);
            String mask = String.format(Locale.ROOT, "2201 **** **** %04d", card % 10_000);
            cards.add(card, client.person().id, client.person().bank.id(), mask, issued, terms.limitKop(),
                    terms.annualRateBps(), terms.minimumBps(), terms.minimumFloorKop(), terms.graceDays(),
                    debt.principal(), debt.interest());
        }
        ctx.close("credit_cards");
        ctx.close("credit_card_statements");
        ctx.close("credit_card_events");
        ctx.put(COVERAGE, Collections.unmodifiableMap(history.coverage));
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("credit_card_statements", "outcome", "paid_in_grace"),
                Aggregate.countEq("credit_card_statements", "outcome", "minimum_paid"),
                Aggregate.countEq("credit_card_statements", "outcome", "overdue"),
                Aggregate.countEq("credit_card_statements", "outcome", "pending"),
                Aggregate.countEq("credit_card_events", "status", "declined"));
    }

    private static final class History {
        final long cutoff;
        final Map<String, Long> coverage = new LinkedHashMap<>();
        private final GenContext ctx;
        private final Period period;
        private final TableSink statements;
        private final TableSink events;
        private long statementId;
        private long eventId;

        History(GenContext ctx, TableSink statements, TableSink events) {
            this.ctx = ctx;
            this.period = ctx.period();
            this.statements = statements;
            this.events = events;
            cutoff = Math.min(period.nowEpoch(), period.endEpochExclusive());
            for (String outcome : List.of("paid_in_grace", "minimum_paid", "overdue", "pending")) coverage.put(outcome, 0L);
        }

        Debt build(int card, int client, YearMonth firstMonth, CreditTerms terms) throws IOException {
            Debt debt = ZERO;
            for (YearMonth month = firstMonth; at(month.atDay(23), 12) < cutoff; month = month.plusMonths(1)) {
                long opening = debt.total();
                long principalBefore = debt.principal();
                Rng rng = ctx.stream("credit.cycle").at(client, month.atDay(1));
                debt = purchase(card, debt, terms, at(month.atDay(23), 12), rng.between(800, 17_000) * 100L);
                long secondAmount = rng.chance(0.12) ? rng.between(18_000, 95_000) * 100L : rng.between(400, 16_000) * 100L;
                debt = purchase(card, debt, terms, at(month.atDay(27), 17), secondAmount);
                long purchases = debt.principal() - principalBefore;
                LocalDate issueDay = month.plusMonths(1).atDay(1);
                if (at(issueDay, 0) < cutoff && debt.total() > 0) {
                    debt = statement(card, month.atDay(1), issueDay, opening, purchases, debt, terms, rng);
                }
            }
            return debt;
        }

        private Debt purchase(int card, Debt debt, CreditTerms terms, long at, long amount) throws IOException {
            if (at >= cutoff) return debt;
            boolean approved = amount <= terms.limitKop() - debt.principal();
            Debt after = approved ? debt.purchase(amount) : debt;
            event(card, null, at, "purchase", approved ? "approved" : "declined", amount, debt, after);
            return after;
        }

        private Debt statement(int card, LocalDate start, LocalDate issueDay, long opening, long purchases,
                               Debt debt, CreditTerms terms, Rng rng) throws IOException {
            long id = ++statementId;
            LocalDate dueDay = issueDay.plusDays(terms.graceDays());
            long due = at(dueDay, 18);
            long balance = debt.total();
            long minimum = terms.minimum(balance);
            int draw = rng.nextInt(100);
            long planned = draw < 65 ? balance : draw < 91 ? minimum : rng.chance(0.32) ? minimum / 2 : 0;
            long paymentTime = at(dueDay.minusDays(3), 15);
            long paid = paymentTime < cutoff ? planned : 0;
            if (paid > 0) {
                Debt after = debt.repay(paid);
                event(card, id, paymentTime, "payment", "approved", paid, debt, after);
                debt = after;
            }

            Long interest = null;
            String outcome = "pending";
            if (due < cutoff) {
                outcome = paid == balance ? "paid_in_grace" : paid >= minimum ? "minimum_paid" : "overdue";
                interest = terms.interest(debt.principal(), ChronoUnit.DAYS.between(start, issueDay));
                if (interest > 0) {
                    Debt after = debt.chargeInterest(interest);
                    event(card, id, due, "interest", "approved", interest, debt, after);
                    debt = after;
                }
            }
            statements.add(id, card, start, at(issueDay, 0), due, opening, purchases, balance, minimum, paid, interest, outcome);
            coverage.merge(outcome, 1L, Long::sum);
            return debt;
        }

        private void event(int card, Long statement, long at, String kind, String status, long amount,
                           Debt before, Debt after) throws IOException {
            events.add(++eventId, card, statement, at, kind, status, amount, after.principal() - before.principal(),
                    after.interest() - before.interest(), after.principal(), after.interest());
        }

        private long at(LocalDate date, int hour) {
            return date.atTime(hour, 0).atZone(period.businessZone()).toEpochSecond();
        }
    }
}
