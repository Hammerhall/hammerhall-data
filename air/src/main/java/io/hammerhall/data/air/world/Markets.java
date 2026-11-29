package io.hammerhall.data.air.world;

import java.util.List;

/**
 * Рынки авиаперевозок — крупные части света, по которым строится маршрутная сеть генератора (хабы рынков, дальние
 * рейсы между ними): таблица {@code markets}. Рынок страны — {@link #of} по части света и подрегиону ООН страны
 * набора «Мир».
 */
public final class Markets {
    private Markets() {
    }

    /** Рынок: код, название по-английски и по-русски. */
    public record Market(String code, String nameEn, String nameRu) {
    }

    /** Рынки — в порядке таблицы. */
    public static final List<Market> ALL = List.of(
            new Market("EUR", "Europe", "Европа"),
            new Market("NAM", "North America", "Северная Америка"),
            new Market("LAM", "Latin America", "Латинская Америка"),
            new Market("FEA", "Far East", "Дальний Восток"),
            new Market("ASI", "Asia", "Азия"),
            new Market("PAC", "Pacific", "Тихий океан"),
            new Market("AFR", "Africa", "Африка"));

    /**
     * Рынок страны по части света ({@code countries.continent}) и подрегиону ООН ({@code countries.region}) «Мира»:
     * Европа — {@code EUR}; Северная Америка без Мексики, Центральной Америки и Карибов (подрегион
     * {@code Northern America}) — {@code NAM}; остальные Северная и Южная Америка — {@code LAM}; Океания — {@code PAC};
     * Африка — {@code AFR}; Восточная Азия — {@code FEA}; остальная Азия — {@code ASI}; прочее (Антарктида) —
     * {@code null}. Правило — то же, что у отбора сети генератора.
     */
    public static String of(String continent, String region) {
        if (continent == null) return null;
        if (continent.equals("Europe")) return "EUR";
        if ("Northern America".equals(region)) return "NAM";
        if (continent.equals("North America") || continent.equals("South America")) return "LAM";
        if (continent.equals("Oceania")) return "PAC";
        if (continent.equals("Africa")) return "AFR";
        if ("Eastern Asia".equals(region)) return "FEA";
        if (continent.equals("Asia")) return "ASI";
        return null;
    }

    /** Рынок страны «Мира»; нет страны — {@code null}. */
    public static String of(World.Country c) {
        return c == null ? null : of(c.continent(), c.region());
    }
}
