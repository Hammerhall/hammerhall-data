package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.core.random.Rng;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/**
 * Доходы: остаток на начало окна, первое пополнение нового клиента, зарплата по обычаю страны (у «Драупнира» — аванс
 * 20-го и зарплата 5-го с переносом на рабочий день раньше), премии Японии и 13-я зарплата Бразилии, ежегодная
 * индексация; у банка «для покупок» — пополнения со своего счёта в другом банке; изредка — переводы от людей вне набора.
 */
public final class Income implements Behavior {
    @Override
    public String name() {
        return "income";
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc acc = p.main();
        if (acc == null) return;
        Client cl = c.client;
        LocalDate from = c.from();
        LocalDate to = Levels.activeTo(c);
        if (!from.isBefore(to)) return;
        String cur = acc.currency();
        long m = Levels.monthlyIncome(c);
        LocalDate dormant = Habits.dormantFrom(c);
        Rng r = c.rng("behave.income");

        // остаток на начало окна или первое пополнение
        if (c.before()) {
            p.opening(c.period().startEpoch(), acc, Levels.money(cur, m * r.logNormal(0.9, 0.8)));
            for (Plan.Acc a : p.accounts()) {
                if (a.kind().equals("savings") && a.opened().isBefore(c.period().from())) {
                    p.opening(c.period().startEpoch(), a, Levels.money(cur, m * r.logNormal(1.5, 1.0)));
                }
            }
        } else {
            long at = c.at(from, 10 + r.nextInt(10), r.nextInt(60), r.nextInt(60));
            p.income(at, acc, 0, Names.externalBank(c.bank.country(), r), Names.self(cl.firstName, cl.lastName),
                    Levels.round(cur, m * r.logNormal(0.5, 0.5)), "self", Habits.domesticRail(c), null);
        }

        boolean salaried = cl.employerId != 0 && cl.salary > 0;
        LocalDate stop = dormant != null && dormant.isBefore(to) ? dormant : to;
        if (salaried) salary(c, p, acc, m, from, stop);
        else topUps(c, p, acc, m, from, stop);

        // переводы от людей вне набора: ≈ раз в 3–4 месяца
        for (LocalDate d = from; d.isBefore(stop); d = d.plusDays(1)) {
            Rng rd = c.rng("behave.income.gift", d);
            if (!rd.chance(0.009 * Math.sqrt(cl.activity))) continue;
            long at = c.at(d, 9 + rd.nextInt(13), rd.nextInt(60), rd.nextInt(60));
            p.income(at, acc, 0, Names.externalBank(c.bank.country(), rd), Names.person(c.bank.country(), rd),
                    Levels.round(cur, m * rd.logNormal(0.05, 0.9)), "p2p", Habits.domesticRail(c), null);
        }
    }

    /** Зарплата по обычаю страны; индексация — в январе (у Турции — ещё в июле). */
    private void salary(ClientLife c, Plan p, Plan.Acc acc, long m, LocalDate from, LocalDate to) {
        Rng r = c.rng("behave.salary");
        String cur = acc.currency();
        String country = c.bank.country();
        double factor = 1.0;
        int biweeklyParity = r.nextInt(2);
        for (LocalDate month = from.withDayOfMonth(1); month.isBefore(to); month = month.plusMonths(1)) {
            if (month.getMonthValue() == 1 && month.isAfter(c.period().from())) {
                factor *= country.equals("TUR") ? 1.25 + r.nextDouble() * 0.15
                        : country.equals("RUS") ? 1.04 + r.nextDouble() * 0.10 : 1.01 + r.nextDouble() * 0.04;
            }
            if (country.equals("TUR") && month.getMonthValue() == 7) factor *= 1.12 + r.nextDouble() * 0.08;
            long pay = Math.round(m * factor);
            switch (country) {
                case "RUS" -> {
                    long advance = pay * 4 / 10;
                    pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(20)), advance, "advance", from, to);
                    pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(5)), pay - advance, "salary", from, to);
                }
                case "USA" -> {
                    long each = pay * 12 / 26;
                    LocalDate f = month.with(TemporalAdjusters.firstInMonth(DayOfWeek.FRIDAY));
                    for (LocalDate d = f; d.getMonth() == month.getMonth(); d = d.plusWeeks(1)) {
                        long week = d.toEpochDay() / 7;
                        if (week % 2 == biweeklyParity) pay(c, p, acc, d, each, "salary", from, to);
                    }
                }
                case "BRA" -> {
                    pay(c, p, acc, Levels.nthWorking(c, month, 5), pay, "salary", from, to);
                    if (month.getMonthValue() == 11) pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(30)), pay / 2, "salary", from, to);
                    if (month.getMonthValue() == 12) pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(20)), pay - pay / 2, "salary", from, to);
                }
                case "CHN" -> pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(10)), pay, "salary", from, to);
                case "IND" -> pay(c, p, acc, Levels.nthWorking(c, month, 1), pay, "salary", from, to);
                case "JPN" -> {
                    pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(25)), pay, "salary", from, to);
                    if (month.getMonthValue() == 6 || month.getMonthValue() == 12) {
                        pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(month.getMonthValue() == 6 ? 30 : 10)),
                                Math.round(pay * (1.0 + r.nextDouble())), "salary", from, to);
                    }
                }
                case "KOR" -> pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(25)), pay, "salary", from, to);
                case "TUR" -> pay(c, p, acc, Levels.workingOnOrBefore(c, month.withDayOfMonth(15)), pay, "salary", from, to);
                default -> pay(c, p, acc, Levels.lastWorking(c, month), pay, "salary", from, to);
            }
        }
    }

    private void pay(ClientLife c, Plan p, Plan.Acc acc, LocalDate d, long amount, String kind, LocalDate from, LocalDate to) {
        if (d.isBefore(from) || !d.isBefore(to)) return;
        Rng r = c.rng("behave.salary.time", d);
        long at = c.at(d, 7 + r.nextInt(5), r.nextInt(60), r.nextInt(60));
        p.income(at, acc, c.client.employerId, null, null, Levels.money(acc.currency(), amount), kind, "payroll", null);
    }

    /** Банк «для покупок»: пополнения со своего счёта в другом банке, ≈ 1–2 раза в месяц. */
    private void topUps(ClientLife c, Plan p, Plan.Acc acc, long m, LocalDate from, LocalDate to) {
        Client cl = c.client;
        for (LocalDate d = from; d.isBefore(to); d = d.plusDays(1)) {
            Rng r = c.rng("behave.topup", d);
            if (!r.chance(1.25 / 30.4)) continue;
            long at = c.at(d, 8 + r.nextInt(14), r.nextInt(60), r.nextInt(60));
            p.income(at, acc, 0, Names.externalBank(c.bank.country(), r), Names.self(cl.firstName, cl.lastName),
                    Levels.round(acc.currency(), m / 1.25 * r.logNormal(1.0, 0.45)), "self", Habits.domesticRail(c), null);
        }
    }
}
