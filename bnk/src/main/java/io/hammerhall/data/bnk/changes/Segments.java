package io.hammerhall.data.bnk.changes;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Пороги сегментов по валюте банка — средний дневной остаток прошлого месяца не меньше порога: {@code affluent},
 * {@code premium}, {@code private}; ниже первого — {@code mass}. Пороги — круглые числа местного рынка (у «Драупнира» —
 * 1, 3 и 15 млн ₽), а не пересчёт рублёвых по курсу; та же таблица — в README набора и в {@code pg-check.sql}.
 */
final class Segments {
    static final byte MASS = 0, AFFLUENT = 1, PREMIUM = 2, PRIVATE = 3;

    /** Валюта → пороги affluent, premium, private (единицы валюты). */
    static final Map<String, long[]> THRESHOLDS = new LinkedHashMap<>();

    static {
        THRESHOLDS.put("RUB", new long[]{1_000_000, 3_000_000, 15_000_000});
        THRESHOLDS.put("USD", new long[]{50_000, 150_000, 800_000});
        THRESHOLDS.put("GBP", new long[]{25_000, 75_000, 350_000});
        THRESHOLDS.put("EUR", new long[]{25_000, 75_000, 350_000});
        THRESHOLDS.put("BRL", new long[]{30_000, 100_000, 500_000});
        THRESHOLDS.put("CNY", new long[]{100_000, 350_000, 1_500_000});
        THRESHOLDS.put("INR", new long[]{500_000, 1_500_000, 8_000_000});
        THRESHOLDS.put("JPY", new long[]{3_000_000, 10_000_000, 50_000_000});
        THRESHOLDS.put("KRW", new long[]{35_000_000, 100_000_000, 500_000_000});
        THRESHOLDS.put("TRY", new long[]{650_000, 2_000_000, 10_000_000});
        THRESHOLDS.put("AED", new long[]{125_000, 400_000, 2_000_000});
    }

    private Segments() {
    }

    /** Сегмент по среднему остатку {@code avgMinor} (сотые валюты {@code currency}). */
    static byte of(String currency, long avgMinor) {
        long[] t = THRESHOLDS.get(currency);
        if (t == null) throw new IllegalArgumentException("нет порогов сегментов для валюты " + currency);
        byte s = MASS;
        for (int i = 0; i < t.length; i++) if (avgMinor >= t[i] * 100) s = (byte) (i + 1);
        return s;
    }
}
