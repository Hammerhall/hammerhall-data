package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.world.World;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** Расчёты кредитов без состояния: аннуитет, минимальный платёж, проценты за дни. Деньги — в сотых. */
public final class CreditMath {
    private CreditMath() {
    }

    /** Строка графика: номер, срок, основной долг, проценты, платёж. */
    public record Installment(int n, LocalDate due, long principal, long interest, long total) {
    }

    /** Округление суммы до единиц валюты счёта: у JPY и KRW — до целых, у остальных — до копеек/центов. */
    public static long round(double minor, String currency) {
        if (World.wholeUnits(currency)) return Math.round(minor / 100.0) * 100;
        return Math.round(minor);
    }

    /**
     * Аннуитетный график: платёж {@code A = P·r / (1 − (1 + r)^−n)}, {@code r} — месячная ставка; проценты месяца — на
     * остаток, основной долг — платёж минус проценты; последний платёж закрывает остаток ровно (Σ основного = P).
     */
    public static List<Installment> annuity(long principal, double ratePct, int months, LocalDate issued, String currency) {
        double r = ratePct / 100.0 / 12.0;
        double a = r == 0 ? (double) principal / months : principal * r / (1 - Math.pow(1 + r, -months));
        long payment = round(a, currency);
        List<Installment> out = new ArrayList<>(months);
        long rest = principal;
        for (int n = 1; n <= months; n++) {
            long interest = round(rest * r, currency);
            long main = n == months ? rest : Math.min(rest, Math.max(0, payment - interest));
            rest -= main;
            out.add(new Installment(n, issued.plusMonths(n), main, interest, main + interest));
        }
        return out;
    }

    /** Минимальный платёж кредитки: {@code pct} % долга, не меньше {@code floor}, не больше долга. */
    public static long minPayment(long debt, double pct, long floor, String currency) {
        if (debt <= 0) return 0;
        long m = Math.max(floor, round(debt * pct / 100.0, currency));
        return Math.min(debt, m);
    }

    /** Проценты на сумму за дни {@code [from, to]} по годовой ставке (база — 365 дней). */
    public static long interest(long amount, double ratePct, LocalDate from, LocalDate to, String currency) {
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (amount <= 0 || days <= 0) return 0;
        return round(amount * ratePct / 100.0 * days / 365.0, currency);
    }
}
