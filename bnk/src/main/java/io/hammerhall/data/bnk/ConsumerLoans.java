package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankModel.Client;
import io.hammerhall.data.bnk.LoanPlan.Installment;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ConsumerLoans implements Module {
    static final Key<Map<String, Long>> COVERAGE = Key.of("loan.coverage");
    private static final int[] TERMS = {6, 12, 18, 24};

    @Override public String name() { return "loans"; }
    @Override public List<String> requires() { return List.of("ledger"); }
    @Override public List<String> tables() { return List.of("consumer_loans", "loan_installments", "loan_repayments"); }

    @Override
    public void generate(GenContext ctx) throws IOException {
        var history = new History(ctx, ctx.streamSink("consumer_loans"), ctx.streamSink("loan_installments"),
                ctx.streamSink("loan_repayments"));
        for (Client client : ctx.get(BankCore.CLIENTS)) {
            if (client.person().bank != BankCatalog.DRAUPNIR || client.primary().closed != null) continue;
            Rng rng = ctx.stream("loans.origination").at(client.person().id);
            if (!rng.chance(0.16)) continue;
            long eligible = client.primary().opened + rng.between(20, 365) * BankModel.DAY;
            LocalDate issueDate = ctx.period().businessDate(eligible);
            if (history.at(issueDate, 12) >= history.cutoff) continue;

            int months = TERMS[rng.nextInt(TERMS.length)];
            int rate = rng.between(32, 58) * 50;
            long amount = rng.between(9, 64) * 500_000L;
            history.addLoan(client, issueDate, months, rate, amount);
        }
        ctx.close("consumer_loans");
        ctx.close("loan_installments");
        ctx.close("loan_repayments");
        ctx.put(COVERAGE, Collections.unmodifiableMap(history.coverage));
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("consumer_loans", "status", "repaid"),
                Aggregate.countEq("consumer_loans", "status", "overdue"),
                Aggregate.countEq("loan_installments", "status", "paid_late"),
                Aggregate.countEq("loan_installments", "status", "partial_overdue"),
                Aggregate.countEq("loan_installments", "status", "overdue"));
    }

    private static final class Scheduled {
        final Installment plan;
        final long dueAt;
        long principalPaid;
        long interestPaid;
        Long settledAt;

        Scheduled(Installment plan, long dueAt) {
            this.plan = plan;
            this.dueAt = dueAt;
        }

        long unpaid() {
            return plan.amountKop() - principalPaid - interestPaid;
        }

        String status(long cutoff) {
            if (settledAt != null) return settledAt <= dueAt ? "paid_on_time" : "paid_late";
            if (dueAt >= cutoff) return "pending";
            return principalPaid + interestPaid > 0 ? "partial_overdue" : "overdue";
        }

        int daysPastDue(long cutoff, Period period) {
            long until = settledAt == null ? cutoff : settledAt;
            if (until <= dueAt) return 0;
            return (int) Math.max(1, ChronoUnit.DAYS.between(plan.dueDate(), period.businessDate(until)));
        }
    }

    private static final class History {
        final long cutoff;
        final Map<String, Long> coverage = new LinkedHashMap<>();
        private final GenContext ctx;
        private final Period period;
        private final TableSink loans;
        private final TableSink installments;
        private final TableSink repayments;

        History(GenContext ctx, TableSink loans, TableSink installments, TableSink repayments) {
            this.ctx = ctx;
            period = ctx.period();
            this.loans = loans;
            this.installments = installments;
            this.repayments = repayments;
            cutoff = Math.min(period.nowEpoch(), period.endEpochExclusive());
            for (String status : List.of("active", "overdue", "repaid")) coverage.put("loans_" + status, 0L);
            for (String status : List.of("pending", "paid_on_time", "paid_late", "overdue", "partial_overdue")) {
                coverage.put("installments_" + status, 0L);
            }
        }

        void addLoan(Client client, LocalDate issueDate, int months, int rate, long principal) throws IOException {
            int id = (int) loans.rows() + 1;
            LoanPlan plan = LoanPlan.annuity(principal, rate, months, issueDate);
            List<Scheduled> schedule = new ArrayList<>();
            for (Installment installment : plan.installments()) {
                schedule.add(new Scheduled(installment, at(installment.dueDate(), 18)));
            }
            repay(id, client.person().id, schedule);

            long principalOutstanding = 0;
            long overdue = 0;
            for (Scheduled row : schedule) {
                String status = row.status(cutoff);
                principalOutstanding += row.plan.principalKop() - row.principalPaid;
                if (row.dueAt < cutoff) overdue += row.unpaid();
                installments.add(id, row.plan.number(), row.dueAt, row.plan.principalKop(), row.plan.interestKop(),
                        row.plan.amountKop(), row.principalPaid, row.interestPaid, row.settledAt,
                        row.daysPastDue(cutoff, period), status);
                coverage.merge("installments_" + status, 1L, Long::sum);
            }
            Scheduled last = schedule.getLast();
            String status = last.settledAt != null ? "repaid" : overdue > 0 ? "overdue" : "active";
            loans.add(id, client.person().id, client.person().bank.id(), at(issueDate, 12), last.dueAt, last.settledAt, months,
                    rate, principal, plan.regularPaymentKop(), principalOutstanding, overdue, status);
            coverage.merge("loans_" + status, 1L, Long::sum);
        }

        private void repay(int loan, int client, List<Scheduled> schedule) throws IOException {
            int oldest = 0;
            int payment = 0;
            for (int current = 0; current < schedule.size(); current++) {
                Scheduled target = schedule.get(current);
                Rng rng = ctx.stream("loans.payments").at(client, target.plan.dueDate());
                int behavior = rng.nextInt(100);
                if (behavior >= 94) continue;
                boolean late = behavior >= 76 && behavior < 86;
                int offset = late ? rng.between(6, 19) : -3;
                long paidAt = at(target.plan.dueDate().plusDays(offset), 12);
                if (paidAt >= cutoff) continue;

                long amount = target.plan.amountKop();
                if (behavior < 64 || late) {
                    // Полный платёж включает накопленный долг по более ранним взносам.
                    for (int due = oldest; due < current; due++) amount += schedule.get(due).unpaid();
                } else if (behavior >= 86) {
                    amount = amount * rng.between(25, 70) / 100;
                }
                payment++;
                while (amount > 0 && oldest <= current) {
                    Scheduled row = schedule.get(oldest);
                    long interest = Math.min(amount, row.plan.interestKop() - row.interestPaid);
                    long principal = Math.min(amount - interest, row.plan.principalKop() - row.principalPaid);
                    row.interestPaid += interest;
                    row.principalPaid += principal;
                    long applied = interest + principal;
                    repayments.add(repayments.rows() + 1, loan, payment, row.plan.number(), paidAt,
                            applied, principal, interest);
                    amount -= applied;
                    if (row.unpaid() == 0) {
                        row.settledAt = paidAt;
                        oldest++;
                    }
                }
                if (amount != 0) throw new IllegalStateException("Часть платежа не распределена по графику");
            }
        }

        long at(LocalDate date, int hour) {
            return date.atTime(hour, 0).atZone(period.businessZone()).toEpochSecond();
        }
    }
}
