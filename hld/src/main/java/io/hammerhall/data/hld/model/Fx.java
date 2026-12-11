package io.hammerhall.data.hld.model;

import io.hammerhall.data.core.gen.Key;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Курсы: рублей за единицу валюты на день — валюты банка «Драупнир» как есть, пять валют игры — свой ряд, цифровые
 * валюты биржи — индекс на конец московского дня. Нет курса на день — ближайший прежний.
 */
public final class Fx {
    public static final Key<Fx> KEY = Key.of("hld.fx");

    private final Map<String, TreeMap<LocalDate, Double>> rates = new HashMap<>();

    public void put(String currency, LocalDate day, double rubPerUnit) {
        rates.computeIfAbsent(currency, k -> new TreeMap<>()).put(day, rubPerUnit);
    }

    public boolean has(String currency) {
        return currency.equals("RUB") || rates.containsKey(currency);
    }

    public double rate(String currency, LocalDate day) {
        if (currency.equals("RUB")) return 1.0;
        TreeMap<LocalDate, Double> t = rates.get(currency);
        if (t == null) throw new IllegalArgumentException("нет курса " + currency);
        Map.Entry<LocalDate, Double> e = t.floorEntry(day);
        if (e == null) e = t.firstEntry();
        return e.getValue();
    }

    /** Сумма в валюте (стомиллионные доли) → копейки по курсу дня. */
    public long rub(String currency, long nano, LocalDate day) {
        if (currency.equals("RUB")) return Math.round(nano / 1_000_000.0);
        return Math.round(nano / 1e8 * rate(currency, day) * 100.0);
    }

    public TreeMap<LocalDate, Double> series(String currency) {
        return rates.getOrDefault(currency, new TreeMap<>());
    }
}
