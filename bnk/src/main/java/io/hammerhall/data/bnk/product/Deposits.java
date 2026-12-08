package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Exec;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Вклады ({@code deposits}, счёт {@code deposit}): «Драупнир» — 7 % клиентов, иностранные — 2,5 %; у части — второй
 * вклад после первого. Сумма — переводом {@code deposit} с текущего, сколько позволяет свой остаток, остальное —
 * поступлением «себе из другого банка»; ставка — от ключевой на день открытия ({@link SavingsRates#depositPct}); срок
 * 3–24 мес.; с капитализацией (проценты — на вклад в день месяца открытия) или с выплатой в конце срока на текущий.
 * По сроку — всё на текущий ({@code withdrawal}). Досрочно закрываются только вклады без капитализации: проценты —
 * по ставке до востребования. Назначение переводов вклада — его номер {@code D-<id>}.
 */
public final class Deposits implements Behavior {
    static final double HOME_SHARE = 0.07;
    static final double FOREIGN_SHARE = 0.025;
    static final int[] TERMS = {3, 6, 6, 12, 12, 12, 18, 24};

    // самопроверка номера вклада — копится в проходе 2
    private long openedCount;
    private long beforeOpening;
    private final List<String> examples = new ArrayList<>();

    /** Вклад клиента: даты и условия — решаются в {@code open} и {@code plan} одинаково. */
    record Spec(LocalDate opened, int term, LocalDate matures, LocalDate early, boolean capitalization, long amount) {
        LocalDate end() {
            return early != null ? early : matures;
        }
    }

    @Override
    public String name() {
        return "deposits";
    }

    @Override
    public List<String> tables() {
        return List.of("deposits");
    }

    static List<Spec> specs(ClientLife c, Plan.Acc main) {
        List<Spec> out = new ArrayList<>();
        Rng r = c.rng("deposits.pick");
        if (!r.chance(c.bank.home() ? HOME_SHARE : FOREIGN_SHARE)) return out;
        LocalDate from = c.from().plusDays(14);
        LocalDate to = c.toExclusive().minusDays(2);
        LocalDate stop = main.closed();
        Client cl = c.client;
        String cur = main.currency();
        int count = r.chance(0.25) ? 2 : 1;
        LocalDate earliest = from;
        for (int k = 0; k < count; k++) {
            long span = to.toEpochDay() - earliest.toEpochDay();
            if (span < 30) break;
            LocalDate opened = k == 0 ? earliest.plusDays(r.nextInt((int) Math.min(span, 400)))
                    : earliest.plusDays(r.nextInt(10));
            if (!opened.isBefore(to)) break;
            int term = TERMS[r.nextInt(TERMS.length)];
            LocalDate matures = opened.plusMonths(term);
            boolean cap = r.chance(0.5);
            LocalDate early = null;
            if (!cap && r.chance(0.12)) {
                long len = ChronoUnit.DAYS.between(opened, matures);
                early = opened.plusDays(7 + r.nextInt((int) Math.max(1, len - 8)));
            }
            if (stop != null && !matures.isBefore(stop.minusDays(2))) {
                cap = false;
                early = stop.minusDays(3);
            }
            if (early != null && early.isBefore(opened.plusDays(7))) break;
            double base = cl.salary > 0 ? cl.salary * 3.0 : (c.bank.home() ? 150_000_00.0 : 3_000_00.0);
            if (!c.bank.home() && cl.salary <= 0 && World.wholeUnits(cur)) base *= 150;
            long amount = SavingsRates.nice(Math.round(base * r.logNormal(1.0, 0.6)), cur);
            Spec s = new Spec(opened, term, matures, early, cap, amount);
            out.add(s);
            LocalDate e = s.end();
            if (e.isAfter(c.toExclusive().minusDays(35))) break;
            earliest = e;
        }
        return out;
    }

    @Override
    public void open(ClientLife c, Plan p) {
        Plan.Acc main = p.main();
        if (main == null) return;
        for (Spec s : specs(c, main)) {
            LocalDate closed = closedOn(c, s);
            p.account("deposit", main.currency(), s.opened(), closed);
        }
    }

    /** День закрытия счёта вклада или {@code null}, если на «сейчас» он открыт. */
    static LocalDate closedOn(ClientLife c, Spec s) {
        LocalDate nowDay = Period.localDate(c.period().nowEpoch(), c.zone);
        return s.end().isBefore(nowDay) ? s.end() : null;
    }

    static String status(ClientLife c, Spec s) {
        if (closedOn(c, s) == null) return "active";
        return s.early() != null ? "closed_early" : "matured";
    }

    @Override
    public void check(io.hammerhall.data.core.gen.GenContext ctx, io.hammerhall.data.core.check.CheckReport report) {
        SavingsChecks.deposits(ctx, report);
        report.expectNone("deposits: движения по вкладу — после его открытия (номер D-<id> задан)", beforeOpening,
                examples, "вкладов " + openedCount);
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc main = p.main();
        if (main == null) return;
        List<Spec> specs = specs(c, main);
        if (specs.isEmpty()) return;
        List<Plan.Acc> used = new ArrayList<>();
        for (int i = 0; i < specs.size(); i++) {
            Spec s = specs.get(i);
            Plan.Acc dep = null;
            for (Plan.Acc a : p.accounts()) {
                if (a.kind().equals("deposit") && a.opened().equals(s.opened()) && !used.contains(a)) {
                    dep = a;
                    break;
                }
            }
            if (dep == null) continue;
            used.add(dep);
            planOne(c, p, main, dep, s, i);
        }
    }

    private void planOne(ClientLife c, Plan p, Plan.Acc main, Plan.Acc dep, Spec s, int k) {
        Client cl = c.client;
        String cur = dep.currency();
        Rng r = c.rng("deposits.flow", s.opened());
        double pct = SavingsRates.depositPct(c.bank, c.world, s.opened(), s.term());
        long reserve = Math.max(cl.salary / 2, c.bank.home() ? 10_000_00L
                : World.wholeUnits(cur) ? 20_000_00L : 200_00L);
        String extName = cl.firstName + " " + cl.lastName.charAt(0) + ".";
        String rail = c.bank.home() ? "sbp" : c.bank.domesticRail();
        long[] depositId = {0};
        // открытие и пополнение
        long openAt = c.at(s.opened(), 11 + r.nextInt(7), r.nextInt(60), r.nextInt(60));
        p.dynamic(openAt, (v, pl) -> {
            depositId[0] = v.nextId("deposits");
            if (v.writing()) openedCount++;
            String ref = "D-" + depositId[0];
            long fromMain = Math.max(0, Math.min(s.amount(), v.balance(main) - reserve));
            if (!cur.equals("RUB") && World.wholeUnits(cur)) fromMain = fromMain / 100 * 100;
            if (fromMain > 0) pl.self(v.at(), main, dep, fromMain, "internal", "deposit", 0, ref);
            if (s.amount() - fromMain > 0) {
                pl.income(v.at(), dep, 0, null, extName, s.amount() - fromMain, "deposit", rail, ref);
            }
            v.row("deposits", depositId[0], dep.id(), cl.id, s.amount(), SavingsRates.pct(pct), s.term(), s.opened(),
                    s.matures(), s.capitalization(), status(c, s));
        });
        LocalDate end = s.end();
        int payHour = 1;
        if (s.capitalization()) {
            // капитализация: каждый месяц в день открытия — проценты на вклад
            LocalDate prev = s.opened();
            for (int m = 1; m <= s.term(); m++) {
                LocalDate d = s.opened().plusMonths(m);
                if (d.isAfter(end)) break;
                long days = ChronoUnit.DAYS.between(prev, d);
                prev = d;
                p.dynamic(c.at(d, payHour, 0, 0), (v, pl) -> {
                    unopened(v, depositId[0], dep, "проценты " + d);
                    long interest = SavingsRates.interest(v.balance(dep), pct, days, cur);
                    if (interest > 0) {
                        pl.income(v.at(), dep, 0, null, null, interest, "interest", "internal", "D-" + depositId[0]);
                    }
                });
            }
        }
        // конец срока или досрочное закрытие: проценты (без капитализации) и всё — на текущий
        long totalDays = ChronoUnit.DAYS.between(s.opened(), end);
        double finalPct = s.early() != null ? SavingsRates.DEMAND_PCT : pct;
        p.dynamic(c.at(end, 10, r.nextInt(60), r.nextInt(60)), (v, pl) -> {
            unopened(v, depositId[0], dep, "закрытие " + end);
            String ref = "D-" + depositId[0];
            if (!s.capitalization()) {
                long interest = SavingsRates.interest(v.balance(dep), finalPct, totalDays, cur);
                if (interest > 0) pl.income(v.at(), main, 0, null, null, interest, "interest", "internal", ref);
            }
            long bal = v.balance(dep);
            if (bal > 0) pl.self(v.at(), dep, main, bal, "internal", "withdrawal", 0, ref);
        });
    }

    /**
     * Номер вклада берёт событие открытия; движение по вкладу без него (открытие не исполнено — например, до начала
     * окна) ушло бы с назначением {@code D-0} — в самопроверку.
     */
    private void unopened(Exec.View v, long depositId, Plan.Acc dep, String what) {
        if (depositId != 0 || !v.writing()) return;
        beforeOpening++;
        if (examples.size() < 5) examples.add("счёт вклада " + dep.id() + ": " + what + " до открытия");
    }
}
