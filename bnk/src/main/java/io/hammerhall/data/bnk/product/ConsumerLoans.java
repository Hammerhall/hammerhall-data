package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Exec;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Потребкредиты (шаг 2): ссудный счёт {@code loan} с лимитом на сумму кредита; выдача — переводом
 * {@code loan_disbursement} на текущий счёт (10–18 ч местного дня выдачи, не раньше начала окна); ставка — ключевая
 * Банка России (у иностранных — база страны) плюс надбавка; аннуитет 12–60 мес. В срок банк начисляет проценты месяца
 * на ссудный счёт ({@code interest}), заёмщик платёж переводит с текущего ({@code loan_payment}), если хватает своего
 * остатка; нет — позже, с просрочкой; 90 дней просрочки — кредит списан ({@code written_off}), дальше не платят.
 * Будущие строки графика — без оплаты. Таблицы — {@code loans}, {@code loan_payments}.
 */
public final class ConsumerLoans implements Behavior {
    static final String LOANS = "loans";
    static final String PAYMENTS = "loan_payments";
    static final int[] TERMS = {12, 18, 24, 36, 48, 60};
    static final double[] TERM_W = {14, 8, 26, 26, 12, 14};
    static final String[] PURPOSES = {"consumer", "car", "renovation", "education", "refinance"};
    static final double[] PURPOSE_W = {50, 12, 18, 6, 14};
    /** Заёмщик: платит в срок, иногда опаздывает, перестаёт платить. */
    static final int GOOD = 0, LATE = 1, DEFAULT = 2;
    static final int WRITE_OFF_DAYS = 90;

    record Offer(LocalDate issued, long principal, double ratePct, int term, String purpose, int borrower, int stopAfter) {
    }

    private long loans;
    private long rows;
    private long scheduleMismatch;
    private long negativeOverdue;
    private long paidWithoutTransfer;
    private long notIssued;
    private long movedIssues;
    private final List<String> examples = new ArrayList<>();
    private final List<String> notIssuedExamples = new ArrayList<>();

    @Override
    public String name() {
        return "consumer-loans";
    }

    @Override
    public List<String> tables() {
        return List.of(LOANS, PAYMENTS);
    }

    static Offer offer(ClientLife c) {
        if (c.client.left != null) return null;
        Bank b = c.bank;
        Rng r = c.rng("credit.loan.offer");
        double share = b.home() ? 0.18 : 0.10;
        if (c.client.salary == 0) share *= 0.3; // без зарплаты здесь — платит из другого банка
        if (!r.chance(share)) return null;
        LocalDate issued = CreditTerms.day(r, CreditTerms.earliest(c, 30), c.toExclusive().minusDays(20));
        if (issued == null) return null;
        CreditTerms.Base base = CreditTerms.base(b);
        double units = base.loan() * r.logNormal(1.0, 0.7);
        if (c.client.salary > 0) units = Math.min(units, c.client.salary / 100.0 * 30);
        units = Math.max(units, base.loan() * 0.12);
        int term = TERMS[r.weighted(TERM_W)];
        double baseRate = b.home() ? c.world.keyRate(issued) : base.loanBaseRate();
        double rate = Math.round((baseRate + (b.home() ? 3 + r.nextDouble() * 11 : 2 + r.nextDouble() * 6)) * 10) / 10.0;
        if (c.client.salary > 0) {
            // платёж — не больше 35 % зарплаты: сумма — не больше приведённой стоимости такого аннуитета
            double mr = rate / 100 / 12;
            double maxPay = c.client.salary / 100.0 * 0.35;
            units = Math.min(units, maxPay * (1 - Math.pow(1 + mr, -term)) / mr);
        }
        long principal = CreditTerms.nice(Math.min(units, base.loan() * 12), CreditTerms.step(b));
        String purpose = PURPOSES[r.weighted(PURPOSE_W)];
        double x = r.nextDouble();
        int borrower = x < 0.85 ? GOOD : x < 0.97 ? LATE : DEFAULT;
        int stopAfter = borrower == DEFAULT ? 1 + r.nextInt(Math.max(1, term / 2)) : Integer.MAX_VALUE;
        return new Offer(issued, principal, rate, term, purpose, borrower, stopAfter);
    }

    @Override
    public void open(ClientLife c, Plan p) {
        Offer o = offer(c);
        if (o == null || p.main() == null) return;
        p.account("loan", c.bank.currency(), o.issued(), null, o.principal());
    }

    private static Plan.Acc account(Plan p) {
        for (Plan.Acc a : p.accounts()) if (a.kind().equals("loan")) return a;
        return null;
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc loan = account(p);
        Plan.Acc main = p.main();
        if (loan == null || main == null) return;
        Offer o = offer(c);
        String cur = loan.currency();
        long last = c.at(c.toExclusive(), 0, 0, 0) - 1;
        List<CreditMath.Installment> plan = CreditMath.annuity(o.principal(), o.ratePct(), o.term(), o.issued(), cur);
        State st = new State(plan);
        String ref = "LN-" + loan.id();
        Rng r = c.rng("credit.loan.issue");
        long drawn = c.at(o.issued(), 10 + r.nextInt(8), r.nextInt(60), r.nextInt(60));
        // выдача — не раньше начала окна: восточнее UTC+10 утро его первого дня (CreditTerms.earliest) — ещё до
        // начала, и движок отбросил бы и выдачу, и id кредита (строка loans ушла бы с id 0)
        long issueAt = c.notBeforeStart(drawn);
        boolean moved = issueAt != drawn;

        p.dynamic(issueAt, (v, pl) -> {
            st.issued = true;
            st.id(v);
            if (moved && v.writing()) movedIssues++;
        });
        p.self(issueAt, loan, main, o.principal(), "internal", "loan_disbursement", ref);

        for (CreditMath.Installment ins : plan) {
            long dueAt = c.at(ins.due(), 6, 0, 0);
            if (dueAt > last) break;
            p.dynamic(dueAt, (v, pl) -> {
                if (st.writtenOff) return;
                pl.charge(v.at(), loan, ins.interest(), "interest", ref);
                if (ins.n() > o.stopAfter()) return; // перестал платить
                Rng rr = c.rng("credit.loan.pay", ins.due());
                LocalDate payDay = ins.due();
                if (o.borrower() == LATE && rr.chance(0.25)) payDay = payDay.plusDays(5 + rr.nextInt(36));
                long at = c.at(payDay, 8 + rr.nextInt(12), rr.nextInt(60), rr.nextInt(60));
                tryPay(c, v, pl, st, ins, loan, main, ref, at, last, 0);
            });
            // 90 дней без оплаты — списание
            long writeOffAt = c.at(ins.due().plusDays(WRITE_OFF_DAYS), 23, 0, 0);
            if (writeOffAt <= last) {
                p.dynamic(writeOffAt, (v, pl) -> {
                    if (!st.writtenOff && !st.paid[ins.n() - 1]) st.writtenOff = true;
                });
            }
        }
        // «сейчас»: кредит и все неоплаченные строки графика (будущие — без оплаты)
        p.dynamic(last, (v, pl) -> {
            LocalDate today = c.day(v.at());
            for (CreditMath.Installment ins : plan) {
                if (st.paid[ins.n() - 1]) continue;
                long od = ins.due().isBefore(today) ? ChronoUnit.DAYS.between(ins.due(), today) : 0;
                emitPayment(v, st, ins, null, null, od);
            }
            boolean allPaid = true;
            boolean overdue = false;
            for (CreditMath.Installment ins : plan) {
                if (!st.paid[ins.n() - 1]) {
                    allPaid = false;
                    if (ins.due().isBefore(today)) overdue = true;
                }
            }
            String status = st.writtenOff ? "written_off" : allPaid ? "repaid" : overdue ? "overdue" : "active";
            long id = st.id(v);
            if (v.writing()) {
                loans++;
                long sum = 0;
                for (CreditMath.Installment ins : plan) sum += ins.principal();
                if (sum != o.principal()) {
                    scheduleMismatch++;
                    if (examples.size() < 5) examples.add("кредит " + id + ": Σ основного " + sum + " ≠ " + o.principal());
                }
                if (!st.issued) {
                    notIssued++;
                    if (notIssuedExamples.size() < 5) {
                        notIssuedExamples.add("кредит " + id + " (счёт " + loan.id() + ", клиент " + c.client.id
                                + ", пояс " + c.zone + "): выдача " + o.issued() + " в " + issueAt + " не исполнена");
                    }
                }
            }
            v.row(LOANS, id, loan.id(), c.client.id, o.principal(), dec(o.ratePct()), o.term(), o.issued(),
                    o.purpose(), status);
        });
    }

    /**
     * Попытка платежа: хватает своего остатка — перевод и строка графика; нет — повтор назавтра (до списания); без
     * зарплаты в этом банке — недостающее сначала приходит переводом себе из другого банка.
     */
    private void tryPay(ClientLife c, Exec.View v, Plan pl, State st, CreditMath.Installment ins, Plan.Acc loan,
                        Plan.Acc main, String ref, long at, long last, int attempt) {
        if (at > last) return;
        pl.dynamic(at, (v2, p2) -> {
            if (st.writtenOff || st.paid[ins.n() - 1]) return;
            if (c.client.salary == 0 && v2.balance(main) < ins.total()) {
                p2.income(v2.at(), main, 0, null, CreditCards.selfName(c), ins.total() - v2.balance(main), "income",
                        c.bank.home() ? "sbp" : c.bank.domesticRail(), null);
            }
            if (c.client.salary == 0 || v2.balance(main) >= ins.total()) {
                int t = p2.self(v2.at(), main, loan, ins.total(), "internal", "loan_payment", ref);
                p2.dynamic(v2.at(), (v3, p3) -> {
                    Long tid = v3.completedTransferId(t);
                    if (tid == null) {
                        tryPay(c, v3, p3, st, ins, loan, main, ref, v3.at() + 3 * 86_400L, last, attempt + 1);
                        return;
                    }
                    st.paid[ins.n() - 1] = true;
                    long od = Math.max(0, ChronoUnit.DAYS.between(ins.due(), c.day(v3.at())));
                    emitPayment(v3, st, ins, v3.at(), tid, od);
                });
            } else {
                Rng rr = c.rng("credit.loan.retry", ins.due().plusDays(attempt));
                long next = c.at(c.day(v2.at()).plusDays(1), 9 + rr.nextInt(11), rr.nextInt(60), rr.nextInt(60));
                tryPay(c, v2, p2, st, ins, loan, main, ref, next, last, attempt + 1);
            }
        });
    }

    private void emitPayment(Exec.View v, State st, CreditMath.Installment ins, Long paidAt, Long transferId, long overdue)
            throws IOException {
        long loanId = st.id(v);
        if (v.writing()) {
            rows++;
            if (overdue < 0) {
                negativeOverdue++;
                if (examples.size() < 5) examples.add("кредит " + loanId + " №" + ins.n() + ": просрочка < 0");
            }
            if (paidAt != null && transferId == null) paidWithoutTransfer++;
        }
        v.row(PAYMENTS, v.nextId(PAYMENTS), loanId, ins.n(), ins.due(), ins.principal(), ins.interest(), ins.total(),
                paidAt, transferId, (int) overdue);
    }

    private static BigDecimal dec(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        report.expectNone("кредиты: Σ основного графика = сумме кредита, просрочка ≥ 0, оплата — с переводом",
                scheduleMismatch + negativeOverdue + paidWithoutTransfer, examples,
                "кредитов " + loans + ", строк графика " + rows);
        report.expectNone("кредиты: выдача исполнена у каждого кредита (id кредита — с выдачи)", notIssued,
                notIssuedExamples, "кредитов " + loans + ", выдач сдвинуто к началу окна " + movedIssues);
    }

    /** Состояние кредита внутри плана одного клиента. */
    static final class State {
        private long loanId;
        /** Событие выдачи исполнено: id кредита взят (перевод выдачи — в тот же момент). */
        boolean issued;
        boolean writtenOff;
        final boolean[] paid;

        State(List<CreditMath.Installment> plan) {
            this.paid = new boolean[plan.size()];
        }

        /**
         * Id кредита: берётся событием выдачи; если бы оно не исполнилось — при первой строке, чтобы строки не ушли с
         * id 0 (такой кредит ловит самопроверка выдачи). Кредит у клиента один — номер тот же, где бы его ни взяли.
         */
        long id(Exec.View v) {
            if (loanId == 0) loanId = v.nextId(LOANS);
            return loanId;
        }
    }
}
