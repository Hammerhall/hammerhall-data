package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Exec;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.model.Merchant;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Кредитные карты (шаг 2): счёт {@code credit_card} с лимитом и картой той же платёжной системы; покупки по ней —
 * крупные, поездки, онлайн; расчётный период — календарный месяц, выписка — в начале следующего дня по собственному
 * долгу, минимальный платёж, льготный период; погашение — переводом {@code card_repayment} с текущего счёта: обычно
 * полностью, у части — минимальный, у малой доли — с просрочкой. Не погашено к сроку полностью — проценты за период
 * ({@code interest}, не сверх лимита). Таблицы — {@code credit_cards}, {@code card_statements}.
 */
public final class CreditCards implements Behavior {
    static final String CARDS = "credit_cards";
    static final String STATEMENTS = "card_statements";
    /** Тип плательщика: весь долг к сроку, минимальный, с просрочками. */
    static final int FULL = 0, MIN = 1, BAD = 2;
    /** MCC покупок по кредитке и веса: крупное, поездки, онлайн, кафе. */
    static final String[] MCC = {"5732", "4511", "5812", "5651", "5541", "5999", "4121", "5411"};
    static final double[] MCC_W = {18, 10, 14, 12, 10, 16, 8, 12};
    static final int MAX_OVERDUE_DAYS = 90;

    /** Условия карты клиента — одинаково в фазах open и plan (из одного потока случайности). */
    record Offer(LocalDate opened, long limit, double ratePct, double minPct, int graceDays, int payer, String scheme) {
    }

    // самопроверки — копятся в проходе 2
    private long statements;
    private long debtOverLimit;
    private long minOverDebt;
    private long interestInGrace;
    private long negativeOverdue;
    private final List<String> examples = new ArrayList<>();

    @Override
    public String name() {
        return "credit-cards";
    }

    @Override
    public List<String> tables() {
        return List.of(CARDS, STATEMENTS);
    }

    static Offer offer(ClientLife c) {
        if (c.client.left != null) return null;
        Bank b = c.bank;
        Rng r = c.rng("credit.card.offer");
        double share = b.home() ? 0.22 : 0.12;
        if (c.client.salary == 0) share *= 0.4; // без зарплаты здесь — платит из другого банка
        if (!r.chance(share)) return null;
        LocalDate from = c.client.joined.plusDays(60);
        LocalDate lo = from.isAfter(c.period().from().minusYears(3)) ? from : c.period().from().minusYears(3);
        LocalDate opened = CreditTerms.day(r, lo, c.toExclusive().minusDays(45));
        if (opened == null) return null;
        CreditTerms.Base base = CreditTerms.base(b);
        double units = c.client.salary > 0 ? c.client.salary / 100.0 * (0.8 + r.nextDouble() * 1.4)
                : base.cardLimit() * r.logNormal(1.0, 0.5);
        double cap = base.cardLimit() * 15;
        long limit = CreditTerms.nice(Math.min(units, cap), CreditTerms.step(b));
        double rate = Math.round((base.cardRateLo() + r.nextDouble() * (base.cardRateHi() - base.cardRateLo())) * 10) / 10.0;
        double minPct = b.home() ? new double[]{3, 4, 5}[r.nextInt(3)] : new double[]{2, 3, 5}[r.nextInt(3)];
        int grace = 50 + r.nextInt(7);
        double p = r.nextDouble();
        int payer = p < 0.65 ? FULL : p < 0.93 ? MIN : BAD;
        return new Offer(opened, limit, rate, minPct, grace, payer, b.schemes().getFirst());
    }

    @Override
    public void open(ClientLife c, Plan p) {
        Offer o = offer(c);
        if (o == null || p.main() == null) return;
        Plan.Acc acc = p.account("credit_card", c.bank.currency(), o.opened(), null, o.limit());
        Rng r = c.rng("credit.card.cards");
        LocalDate issued = o.opened();
        Plan.Card prev = null;
        for (int n = 0; n < 8 && issued.isBefore(c.toExclusive()); n++) {
            LocalDate exp = CreditTerms.expires(issued);
            prev = p.card(acc, o.scheme(), CreditTerms.pan(o.scheme(), r), false, issued, exp, prev, null, null);
            issued = exp.minusDays(20);
        }
    }

    private static Plan.Acc account(Plan p) {
        for (Plan.Acc a : p.accounts()) if (a.kind().equals("credit_card")) return a;
        return null;
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc cc = account(p);
        Plan.Acc main = p.main();
        if (cc == null || main == null) return;
        Offer o = offer(c);
        String cur = cc.currency();
        long start = c.period().startEpoch();
        LocalDate first = o.opened().isAfter(c.period().from()) ? o.opened() : c.period().from();
        LocalDate end = c.toExclusive();
        long last = c.at(end, 0, 0, 0) - 1;

        // строка условий карты — в начале жизни карты в окне
        p.dynamic(Math.max(start, c.at(first, 0, 0, 1)), (v, plan) -> v.row(CARDS, cc.id(), c.client.id,
                cc.limit(), o.graceDays(), dec(o.ratePct()), dec(o.minPct()), o.opened(), null));

        // покупки по кредитке
        for (YearMonth m = YearMonth.from(first); !m.atDay(1).isAfter(end.minusDays(1)); m = m.plusMonths(1)) {
            Rng r = c.rng("credit.card.buy", m.atDay(1));
            int n = r.poisson(Math.min(6.0, 2.5 * c.client.activity));
            for (int i = 0; i < n; i++) {
                LocalDate d = m.atDay(1 + r.nextInt(m.lengthOfMonth()));
                if (d.isBefore(first) || !d.isBefore(end)) continue;
                long at = c.at(d, 9 + r.nextInt(13), r.nextInt(60), r.nextInt(60));
                Merchant mer = c.world.merchant(c.bank.country(), MCC[r.weighted(MCC_W)], c.client.cityId, r);
                Plan.Card card = p.cardAt(cc, at, d, mer.online());
                if (card == null) continue;
                double median = cc.limit() / 100.0 * 0.035;
                long amt = CreditMath.round(Math.min(cc.limit() * 0.4, r.logNormal(median, 0.9) * 100), cur);
                if (amt <= 0) continue;
                p.purchase(at, card, mer, amt, 0, null, null);
            }
        }

        // выписки: конец месяца → долг, минимальный платёж, срок; погашение; проценты; просрочка
        List<Stmt> open = new ArrayList<>();
        CreditTerms.Base base = CreditTerms.base(c.bank);
        long floor = base.minFloor() * 100L;
        for (YearMonth m = YearMonth.from(first); ; m = m.plusMonths(1)) {
            LocalDate pTo = m.atEndOfMonth();
            LocalDate stmtDay = pTo.plusDays(1);
            if (!stmtDay.isBefore(end)) break;
            LocalDate pFrom = m.atDay(1).isBefore(o.opened()) ? o.opened() : m.atDay(1);
            if (pTo.isBefore(pFrom)) continue;
            long stmtAt = c.at(stmtDay, 0, 10, 0);
            p.dynamic(stmtAt, (v, plan) -> {
                long debt = Math.max(0, -v.balance(cc));
                if (debt == 0) return;
                LocalDate due = pFrom.plusDays(o.graceDays() - 1);
                if (due.isBefore(pTo.plusDays(15))) due = pTo.plusDays(15);
                Stmt s = new Stmt(pFrom, pTo, debt, CreditMath.minPayment(debt, o.minPct(), floor, cur), due);
                open.add(s);
                schedulePayment(c, plan, o, s, cc, main, cur);
                LocalDate dueDay = due;
                long resolveAt = c.at(dueDay, 23, 50, 0);
                if (resolveAt <= last) plan.dynamic(resolveAt, (v2, plan2) -> resolve(c, v2, plan2, o, s, cc, main, cur, last, open));
            });
        }
        // в конце жизни в окне — незакрытые выписки (срок впереди или просрочка идёт)
        p.dynamic(last, (v, plan) -> {
            LocalDate today = c.day(v.at());
            for (Stmt s : open) {
                if (s.done) continue;
                long od = today.isAfter(s.due) && s.paid < s.min ? ChronoUnit.DAYS.between(s.due, today) : 0;
                emit(v, cc, s, false, od);
            }
            open.clear();
        });
    }

    /**
     * Платёж по выписке по типу плательщика: несколько попыток до срока — платит, когда на текущем счёте есть деньги
     * (оставляя на жизнь, кроме дня срока); без зарплаты в этом банке — пополняет счёт переводом себе из другого банка.
     */
    private void schedulePayment(ClientLife c, Plan plan, Offer o, Stmt s, Plan.Acc cc, Plan.Acc main, String cur) {
        Rng r = c.rng("credit.card.pay", s.to);
        long want;
        LocalDate first;
        switch (o.payer()) {
            case FULL -> {
                want = s.debt;
                first = s.to.plusDays(2 + r.nextInt(10));
            }
            case MIN -> {
                want = s.min + CreditMath.round((s.debt - s.min) * r.nextDouble() * 0.3, cur);
                first = s.due.minusDays(6 + r.nextInt(5));
            }
            default -> {
                if (!r.chance(0.55)) return; // пропустил срок — дальше попытки при просрочке
                want = s.min;
                first = s.due.minusDays(r.nextInt(4));
            }
        }
        if (!first.isAfter(s.to)) first = s.to.plusDays(1);
        if (first.isAfter(s.due)) first = s.due;
        long reserve = c.client.salary / 4;
        boolean topUp = c.client.salary == 0;
        for (LocalDate d = first; !d.isAfter(s.due); d = d.plusDays(topUp ? 1000 : 3)) {
            boolean lastTry = d.plusDays(3).isAfter(s.due);
            long at = c.at(d, lastTry ? 14 : 11 + r.nextInt(8), r.nextInt(60), r.nextInt(60));
            long keep = lastTry ? 0 : reserve;
            plan.dynamic(at, (v, p) -> pay(c, v, p, s, cc, main, want, keep, topUp));
        }
    }

    /**
     * Погасить до {@code want} (за вычетом уже заплаченного) — не больше долга и своего остатка текущего счёта сверх
     * {@code keep}; {@code topUp} — недостающее сначала приходит переводом себе из другого банка.
     */
    static void pay(ClientLife c, Exec.View v, Plan p, Stmt s, Plan.Acc cc, Plan.Acc main, long want, long keep,
                    boolean topUp) {
        if (s.done) return;
        long debtNow = Math.max(0, -v.balance(cc));
        long need = Math.min(want - s.paid, debtNow);
        if (need <= 0) return;
        long avail = Math.max(0, v.balance(main) - keep);
        if (topUp && avail < need) {
            p.income(v.at(), main, 0, null, selfName(c), need - avail, "income", c.bank.home() ? "sbp" : c.bank.domesticRail(),
                    null);
            avail = need;
        }
        long amount = Math.min(need, avail);
        if (amount <= 0) return;
        int t = p.self(v.at(), main, cc, amount, "internal", "card_repayment", null);
        p.dynamic(v.at(), (v2, p2) -> {
            if (v2.completedTransferId(t) != null) s.paid += amount;
        });
    }

    /** «Имя Ф.» самого клиента — отправитель перевода себе из другого банка. */
    static String selfName(ClientLife c) {
        return c.client.firstName + " " + c.client.lastName.charAt(0) + ".";
    }

    /** Срок платежа: погашено полностью — без процентов; нет — проценты за период; меньше минимального — просрочка. */
    private void resolve(ClientLife c, Exec.View v, Plan plan, Offer o, Stmt s, Plan.Acc cc, Plan.Acc main, String cur,
                         long last, List<Stmt> open) throws IOException {
        if (s.done) return;
        if (s.paid >= s.debt) {
            emit(v, cc, s, true, 0);
            open.remove(s);
            return;
        }
        long interest = CreditMath.interest(s.debt, o.ratePct(), s.from, s.due, cur);
        long room = Math.max(0, v.balance(cc) + cc.limit());
        long charged = Math.min(interest, room);
        if (charged > 0) plan.charge(v.at(), cc, charged, "interest", null);
        s.interest = charged;
        if (s.paid >= s.min) {
            emit(v, cc, s, false, 0);
            open.remove(s);
            return;
        }
        // просрочка: попытки погасить минимальный каждый день до 90 дней; у плательщика с просрочками — реже, иногда никогда
        Rng r = c.rng("credit.card.late", s.to);
        boolean never = o.payer() == BAD && r.chance(0.3);
        double daily = o.payer() == BAD ? 0.12 : 1.0;
        boolean topUp = c.client.salary == 0;
        for (int k = 1; k <= MAX_OVERDUE_DAYS; k++) {
            LocalDate d = s.due.plusDays(k);
            long at = c.at(d, 13 + r.nextInt(7), r.nextInt(60), 0);
            if (at > last) break;
            boolean tries = !never && r.chance(daily);
            boolean finalDay = k == MAX_OVERDUE_DAYS;
            if (!tries && !finalDay) continue;
            plan.dynamic(at, (v2, p2) -> {
                if (s.done) return;
                if (tries) pay(c, v2, p2, s, cc, main, s.min, 0, topUp && !never);
                p2.dynamic(v2.at(), (v3, p3) -> {
                    if (s.done) return;
                    if (s.paid >= s.min || finalDay) {
                        emit(v3, cc, s, false, ChronoUnit.DAYS.between(s.due, c.day(v3.at())));
                        open.remove(s);
                    }
                });
            });
        }
    }

    private void emit(Exec.View v, Plan.Acc cc, Stmt s, boolean full, long overdueDays) throws IOException {
        s.done = true;
        if (v.writing()) {
            statements++;
            if (s.debt > cc.limit()) bad("долг " + s.debt + " > лимита " + cc.limit() + " (счёт " + cc.id() + ")", 0);
            if (s.min > s.debt) bad("минимальный " + s.min + " > долга " + s.debt + " (счёт " + cc.id() + ")", 1);
            if (full && s.interest != 0) bad("проценты при полном погашении (счёт " + cc.id() + ")", 2);
            if (overdueDays < 0) bad("просрочка < 0 (счёт " + cc.id() + ")", 3);
        }
        v.row(STATEMENTS, v.nextId(STATEMENTS), cc.id(), s.from, s.to, s.debt, s.min, s.due, s.paid, full, s.interest,
                (int) overdueDays);
    }

    private void bad(String what, int kind) {
        switch (kind) {
            case 0 -> debtOverLimit++;
            case 1 -> minOverDebt++;
            case 2 -> interestInGrace++;
            default -> negativeOverdue++;
        }
        if (examples.size() < 5) examples.add(what);
    }

    private static BigDecimal dec(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        long bad = debtOverLimit + minOverDebt + interestInGrace + negativeOverdue;
        report.expectNone("кредитки: долг ≤ лимита, минимальный ≤ долга, без процентов при полном погашении, просрочка ≥ 0",
                bad, examples, "выписок " + statements);
    }

    /** Выписка в работе (живёт внутри плана одного клиента). */
    static final class Stmt {
        final LocalDate from;
        final LocalDate to;
        final long debt;
        final long min;
        final LocalDate due;
        long paid;
        long interest;
        boolean done;

        Stmt(LocalDate from, LocalDate to, long debt, long min, LocalDate due) {
            this.from = from;
            this.to = to;
            this.debt = debt;
            this.min = min;
            this.due = due;
        }
    }
}
