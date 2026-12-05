package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.world.World;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Map;

/**
 * Ставки сбережений и правила денег шага 2: накопительный счёт и вклад «Драупнира» — от ключевой ставки Банка России на
 * день, у иностранных — свои постоянные (синтетические, по уровню рынка страны); ставка «до востребования» при
 * досрочном закрытии; кешбэк по категориям MCC; округление до единиц валюты.
 */
public final class SavingsRates {
    /** Ставка до востребования (досрочное закрытие вклада), % годовых. */
    public static final double DEMAND_PCT = 0.01;
    /** Спред банка при обмене рублей и юаней, % суммы (комиссия отправителя). */
    public static final double FX_SPREAD_PCT = 2.0;

    /** Вклад у иностранных банков, % годовых (на 12 мес.). */
    static final Map<String, Double> FOREIGN_DEPOSIT = Map.ofEntries(Map.entry("USD", 4.0), Map.entry("GBP", 4.0),
            Map.entry("EUR", 2.5), Map.entry("BRL", 11.0), Map.entry("CNY", 1.6), Map.entry("INR", 6.5),
            Map.entry("JPY", 0.3), Map.entry("KRW", 3.0), Map.entry("TRY", 38.0), Map.entry("AED", 4.0));
    /** Накопительный счёт у иностранных банков, % годовых. */
    static final Map<String, Double> FOREIGN_SAVINGS = Map.ofEntries(Map.entry("USD", 1.5), Map.entry("GBP", 2.5),
            Map.entry("EUR", 1.0), Map.entry("BRL", 6.0), Map.entry("CNY", 0.8), Map.entry("INR", 3.0),
            Map.entry("JPY", 0.1), Map.entry("KRW", 1.5), Map.entry("TRY", 30.0), Map.entry("AED", 2.0));

    private SavingsRates() {
    }

    /** Накопительный счёт на день, % годовых: у «Драупнира» — ключевая минус 3 п. п. (не меньше 1 %). */
    public static double savingsPct(Bank bank, World w, LocalDate day) {
        if (bank.home()) return round2(Math.max(1.0, w.keyRate(day) - 3.0));
        return FOREIGN_SAVINGS.getOrDefault(bank.currency(), 1.0);
    }

    /**
     * Вклад на день открытия, % годовых: у «Драупнира» — ключевая минус надбавка за срок (кривая обратная — рынок ждёт
     * снижения ставки): 3 мес. −0,5, 6 мес. −1, 12 мес. −2, 24 мес. −3 п. п.; у иностранных — уровень страны чуть
     * выше на длинный срок. Шаг — 0,05 п. п.
     */
    public static double depositPct(Bank bank, World w, LocalDate day, int termMonths) {
        if (bank.home()) {
            double cut = termMonths <= 3 ? 0.5 : termMonths <= 6 ? 1.0 : termMonths <= 12 ? 2.0 : 3.0;
            return step05(Math.max(3.0, w.keyRate(day) - cut));
        }
        double base = FOREIGN_DEPOSIT.getOrDefault(bank.currency(), 2.0);
        double adj = termMonths <= 3 ? -0.2 : termMonths <= 6 ? -0.1 : termMonths <= 12 ? 0 : 0.1;
        return step05(Math.max(0.05, base + adj * Math.max(1.0, base / 4)));
    }

    /**
     * Простые проценты за {@code days} дней на {@code balance} сотых по ставке {@code pct} % годовых (база 365), до
     * единиц валюты (у JPY и KRW — до целых).
     */
    public static long interest(long balance, double pct, long days, String currency) {
        if (balance <= 0 || days <= 0) return 0;
        BigDecimal v = BigDecimal.valueOf(balance).multiply(BigDecimal.valueOf(pct)).multiply(BigDecimal.valueOf(days))
                .divide(BigDecimal.valueOf(36_500), 6, RoundingMode.HALF_UP);
        return units(v.doubleValue(), currency);
    }

    /** Округление сотых до единиц валюты: у JPY и KRW — кратно 100 сотых, иначе — до сотой. */
    public static long units(double minor, String currency) {
        if (World.wholeUnits(currency)) return Math.round(minor / 100.0) * 100;
        return Math.round(minor);
    }

    /** «Круглая» сумма вклада: рубли — до 1 000, иены и воны — до 10 000, прочие — до 100 единиц. */
    public static long nice(long minor, String currency) {
        long step = currency.equals("RUB") ? 1_000_00L : World.wholeUnits(currency) ? 10_000_00L : 100_00L;
        return Math.max(step, Math.round((double) minor / step) * step);
    }

    public static BigDecimal pct(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }

    static double step05(double v) {
        return Math.round(v * 20) / 20.0;
    }
}
