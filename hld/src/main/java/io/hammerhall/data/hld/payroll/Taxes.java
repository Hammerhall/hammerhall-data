package io.hammerhall.data.hld.payroll;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.hld.book.Journal;

/** Налоги и взносы с зарплаты к уплате: юрлицо × месяц начисления — НДФЛ, взносы, НС и ПЗ (уплата — 28-го следующего). */
public final class Taxes {
    public static final Key<Taxes> KEY = Key.of("hld.payroll_taxes");

    public final long[][] gross = new long[13][Journal.MONTHS], ndfl = new long[13][Journal.MONTHS], contrib = new long[13][Journal.MONTHS], injury = new long[13][Journal.MONTHS];

    /** НДФЛ по прогрессивной шкале с дохода нарастающим итогом года (резидент, с 2025): разница налога до и после. */
    public static long ndfl(long ytdBefore, long income) {
        return tax(ytdBefore + income) - tax(ytdBefore);
    }

    static final long[] STEPS = {2_400_000_00L, 5_000_000_00L, 20_000_000_00L, 50_000_000_00L};
    static final int[] RATES = {13, 15, 18, 20, 22};

    public static long tax(long ytd) {
        long t = 0, prev = 0;
        for (int i = 0; i < STEPS.length; i++) {
            if (ytd <= STEPS[i]) return t + (ytd - prev) * RATES[i] / 100;
            t += (STEPS[i] - prev) * RATES[i] / 100;
            prev = STEPS[i];
        }
        return t + (ytd - prev) * RATES[4] / 100;
    }

    /** Ошибка «шкала не нарастающим итогом»: налог с месячного дохода, будто он первый в году. */
    public static long ndflNonCumulative(long income) {
        return tax(income);
    }

    /** Предельная база взносов года, коп. */
    public static long base(int year) {
        return year <= 2025 ? 2_759_000_00L : year == 2026 ? 2_979_000_00L : 3_311_000_00L;
    }

    /** Взносы: в пределах базы и сверх; у аккредитованных IT — свои тарифы (2025 — 7,6 %, с 2026 — 15 % и 7,6 %). */
    public static long contributions(boolean it, int year, long ytdBefore, long income) {
        long base = base(year);
        long within = Math.max(0, Math.min(ytdBefore + income, base) - Math.min(ytdBefore, base));
        long above = income - within;
        if (it) {
            if (year <= 2025) return Math.round(income * 0.076);
            return Math.round(within * 0.15 + above * 0.076);
        }
        return Math.round(within * 0.30 + above * 0.151);
    }
}
