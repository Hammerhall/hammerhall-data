package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Накопительные счета ({@code accounts.kind = savings}): у кого их нет — открывает у части клиентов («Драупнир» —
 * четверть, иностранные — 15 %); у всех накопительных — пополнения с текущего (доля свободного остатка после
 * зарплатных дней), изредка снятия, проценты раз в месяц на минимальный остаток месяца (замер — 1-го, 8-го, 15-го,
 * 22-го и в последний день) — поступление вида {@code interest}; перед закрытием счёта остаток уходит на текущий.
 */
public final class SavingsAccounts implements Behavior {
    static final double HOME_SHARE = 0.25;
    static final double FOREIGN_SHARE = 0.15;

    @Override
    public String name() {
        return "savings";
    }

    /** Решение об открытии своего накопительного: день открытия или {@code null}. */
    static LocalDate myOpening(ClientLife c, Plan.Acc main) {
        Rng r = c.rng("savings.open");
        if (!r.chance(c.bank.home() ? HOME_SHARE : FOREIGN_SHARE)) return null;
        LocalDate from = c.from();
        LocalDate to = c.toExclusive();
        if (main.closed() != null && main.closed().isBefore(to)) to = main.closed();
        LocalDate opened;
        if (c.before() && r.chance(0.5)) {
            long span = c.period().from().toEpochDay() - main.opened().toEpochDay();
            opened = span <= 1 ? main.opened() : main.opened().plusDays(r.nextInt((int) Math.min(span - 1, 3000)));
        } else {
            long span = to.toEpochDay() - from.toEpochDay() - 30;
            if (span <= 1) return null;
            opened = from.plusDays(r.nextInt((int) span));
        }
        if (opened.isBefore(main.opened())) opened = main.opened();
        return opened;
    }

    @Override
    public void open(ClientLife c, Plan p) {
        Plan.Acc main = p.main();
        if (main == null) return;
        for (Plan.Acc a : p.accounts()) if (a.kind().equals("savings")) return;
        LocalDate opened = myOpening(c, main);
        if (opened == null) return;
        p.account("savings", main.currency(), opened, main.closed());
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc main = p.main();
        if (main == null) return;
        LocalDate mine = myOpening(c, main);
        for (Plan.Acc a : p.accounts()) {
            if (!a.kind().equals("savings")) continue;
            if (!a.currency().equals(main.currency())) continue;
            planOne(c, p, main, a, mine != null && a.opened().equals(mine));
        }
    }

    private void planOne(ClientLife c, Plan p, Plan.Acc main, Plan.Acc sav, boolean mine) {
        Client cl = c.client;
        String cur = sav.currency();
        LocalDate start = sav.opened().isAfter(c.from()) ? sav.opened() : c.from();
        LocalDate end = c.toExclusive();
        if (sav.closed() != null && sav.closed().isBefore(end)) end = sav.closed();
        if (main.closed() != null && main.closed().isBefore(end)) end = main.closed();
        if (!start.isBefore(end)) return;
        Rng r = c.rng("savings.saver");
        double share = 0.1 + 0.3 * r.nextDouble();
        int payday = 6 + r.nextInt(20);
        long minMove = c.bank.home() ? 500_00L : World.wholeUnits(cur) ? 1_000_00L : 10_00L;
        long reserve = Math.max(cl.salary / 2, c.bank.home() ? 10_000_00L : World.wholeUnits(cur) ? 20_000_00L : 200_00L);
        if (mine && sav.opened().isBefore(c.period().from())) {
            double base = cl.salary > 0 ? cl.salary * 1.5 : reserve * 3.0;
            long amt = SavingsRates.units(base * r.logNormal(1.0, 0.7), cur);
            if (amt > 0) p.opening(c.period().startEpoch(), sav, amt);
        }
        YearMonth first = YearMonth.from(start);
        YearMonth last = YearMonth.from(end.minusDays(1));
        final LocalDate endF = end;
        for (YearMonth m = first; !m.isAfter(last); m = m.plusMonths(1)) {
            Rng mr = c.rng("savings.month", m.atDay(1));
            // пополнение после зарплатного дня
            LocalDate pd = m.atDay(Math.min(payday, m.lengthOfMonth()));
            if (!pd.isBefore(start) && pd.isBefore(endF) && mr.chance(0.85)) {
                long at = c.at(pd, 19, mr.nextInt(60), mr.nextInt(60));
                p.dynamic(at, (v, pl) -> {
                    long surplus = v.balance(main) - reserve;
                    long amt = SavingsRates.units(surplus * share, cur);
                    if (amt >= minMove) pl.self(v.at(), main, sav, amt, "internal", "self", 0, null);
                });
            }
            // изредка снятие
            if (mr.chance(0.12)) {
                LocalDate wd = m.atDay(1 + mr.nextInt(m.lengthOfMonth()));
                if (!wd.isBefore(start) && wd.isBefore(endF)) {
                    double part = 0.2 + 0.6 * mr.nextDouble();
                    long at = c.at(wd, 10 + mr.nextInt(11), mr.nextInt(60), mr.nextInt(60));
                    p.dynamic(at, (v, pl) -> {
                        long amt = SavingsRates.units(v.balance(sav) * part, cur);
                        if (amt >= minMove) pl.self(v.at(), sav, main, amt, "internal", "self", 0, null);
                    });
                }
            }
            // проценты — за полный месяц жизни счёта
            LocalDate ms = m.atDay(1);
            LocalDate me = m.atEndOfMonth();
            if (ms.isBefore(start) || !me.isBefore(endF)) continue;
            long[] min = {Long.MAX_VALUE};
            p.dynamic(c.at(ms, 0, 5, 0), (v, pl) -> min[0] = v.balance(sav));
            for (int d : new int[]{8, 15, 22}) {
                p.dynamic(c.at(m.atDay(d), 23, 40, 0), (v, pl) -> min[0] = Math.min(min[0], v.balance(sav)));
            }
            int days = m.lengthOfMonth();
            double pct = SavingsRates.savingsPct(c.bank, c.world, me);
            p.dynamic(c.at(me, 23, 55, 0), (v, pl) -> {
                long base = Math.min(min[0], v.balance(sav));
                long interest = SavingsRates.interest(base, pct, days, cur);
                if (interest > 0) pl.income(v.at() + 60, sav, 0, null, null, interest, "interest", "internal", null);
            });
        }
        // закрытие: остаток — на текущий
        if (sav.closed() != null && sav.closed().isAfter(start) && !sav.closed().isAfter(c.toExclusive())) {
            LocalDate d = sav.closed().minusDays(1);
            if (!d.isBefore(start)) {
                p.dynamic(c.at(d, 12, 0, 0), (v, pl) -> {
                    long bal = v.balance(sav);
                    if (bal > 0) pl.self(v.at(), sav, main, bal, "internal", "self", 0, null);
                });
            }
        }
    }
}
