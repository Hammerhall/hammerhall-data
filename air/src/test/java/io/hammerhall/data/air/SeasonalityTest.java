package io.hammerhall.data.air;

import io.hammerhall.data.air.select.LongSet;
import io.hammerhall.data.air.select.Radix;
import io.hammerhall.data.air.select.Seasonality;
import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.io.Json;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Модель сезонности: MD5-доля, праздники, месяц × день недели, описание модели в манифесте; сортировка и множество. */
class SeasonalityTest {
    /** Первые 4 байта MD5 little-endian / 2^32 (значения посчитаны {@code hashlib.md5} в Python). */
    @Test
    void md5Unit() {
        assertEquals(2248567528L / 4294967296.0, Seasonality.unit("6TAS39"));
        assertEquals(1103250337L / 4294967296.0, Seasonality.unit("GGY5EU"));
        assertEquals(3657805298L / 4294967296.0, Seasonality.unit("JD369U"));
    }

    @Test
    void shareByHolidayRegionAndWeekday() {
        // 2026-01-12 — понедельник, Европа, январь: 0.84 × 0.95
        assertEquals(0.84 * 0.95, Seasonality.share("Germany", LocalDate.of(2026, 1, 12)));
        // 2026-01-04 — последний день рождественского окна Европы
        assertEquals(1.0, Seasonality.share("France", LocalDate.of(2026, 1, 4)));
        assertEquals(0.84 * 1.0, Seasonality.share("France", LocalDate.of(2026, 1, 11)), "воскресенье");
        // окно страны (не региона): День благодарения — у США, не у Канады
        assertEquals(1.0, Seasonality.share("United States", LocalDate.of(2025, 11, 24)));
        assertEquals(0.90 * 0.95, Seasonality.share("Canada", LocalDate.of(2025, 11, 24)));
        // Чили — и своё окно, и окно региона SH
        assertEquals(1.0, Seasonality.share("Chile", LocalDate.of(2026, 9, 18)));
        assertEquals(0.9 * 0.98, Seasonality.share("New Zealand", LocalDate.of(2026, 9, 18)));
        assertTrue(Double.isNaN(Seasonality.share("Testland", LocalDate.of(2026, 1, 12))), "страны нет в модели");
        assertFalse(Seasonality.keep("6TAS39", "Testland", LocalDate.of(2026, 1, 12)));
    }

    /**
     * Страны, которых нет в модели, — регион по подрегиону ООН (Беларусь — по коду страны); страна модели — свой регион,
     * какой бы ни был подрегион.
     */
    @Test
    void regionBySubregionForCountriesOutsideTheTable() {
        LocalDate mon = LocalDate.of(2026, 1, 12);
        assertEquals("EU", Seasonality.region("Spain", "ESP", "Southern Europe"));
        assertEquals(0.84 * 0.95, Seasonality.share("Spain", "ESP", "Southern Europe", mon), "Испания — как Европа");
        assertEquals("RU", Seasonality.region("Russia", "RUS", "Eastern Europe"), "страна модели — свой регион");
        assertEquals(0.9 * 0.95, Seasonality.share("Russia", "RUS", "Eastern Europe", mon));
        assertEquals("RU", Seasonality.region("Belarus", "BLR", "Eastern Europe"), "исключение по коду страны");
        assertEquals(1.0, Seasonality.share("Belarus", "BLR", "Eastern Europe", LocalDate.of(2026, 1, 9)), "новогодние RU");
        assertEquals("EU", Seasonality.region("Poland", "POL", "Eastern Europe"));
        assertEquals("EU", Seasonality.region("Turkey", "TUR", "Western Asia"));
        assertEquals(1.0, Seasonality.share("Turkey", "TUR", "Western Asia", LocalDate.of(2026, 4, 6)), "Пасха — окно EU");
        assertEquals(0.92 * 0.95, Seasonality.share("Turkey", "TUR", "Western Asia", LocalDate.of(2025, 10, 20)), "не Дивали");
        assertEquals("IN", Seasonality.region("Pakistan", "PAK", "Southern Asia"));
        assertEquals("IN", Seasonality.region("Kazakhstan", "KAZ", "Central Asia"));
        assertEquals("CN", Seasonality.region("Vietnam", "VNM", "Southeast Asia"));
        assertEquals(1.0, Seasonality.share("Vietnam", "VNM", "Southeast Asia", LocalDate.of(2026, 2, 10)), "Чуньюнь — окно CN");
        assertEquals("CN", Seasonality.region("South Korea", "KOR", "Eastern Asia"));
        assertEquals("NA", Seasonality.region("Mexico", "MEX", "Central America"));
        assertEquals("NA", Seasonality.region("Jamaica", "JAM", "Caribbean"));
        assertEquals(1.0, Seasonality.share("Mexico", "MEX", "Central America", LocalDate.of(2025, 12, 20)), "Рождество — окно NA");
        // окно одной страны — только у неё: День благодарения США — не у Мексики
        assertEquals(0.9 * 0.95, Seasonality.share("Mexico", "MEX", "Central America", LocalDate.of(2025, 11, 24)));
        assertEquals("SH", Seasonality.region("Brazil", "BRA", "South America"));
        assertEquals(1.0, Seasonality.share("Brazil", "BRA", "South America", mon), "южное лето — окно SH");
        assertEquals(0.92 * 0.95, Seasonality.share("Brazil", "BRA", "South America", LocalDate.of(2026, 3, 2)));
        assertEquals("SH", Seasonality.region("South Africa", "ZAF", "Southern Africa"));
        assertEquals("EU", Seasonality.region("Kenya", "KEN", "Eastern Africa"));
        assertEquals(1.0, Seasonality.share("Kenya", "KEN", "Eastern Africa", LocalDate.of(2026, 4, 6)), "Пасха — окно EU");
        assertEquals("SH", Seasonality.region("Australia", "AUS", "Australasia"));
        assertEquals("SH", Seasonality.region("Fiji", "FJI", "Melanesia"));
        assertTrue(Double.isNaN(Seasonality.share("Antarctica", "ATA", "Outlying Oceania", mon)), "подрегиона нет в модели");
        assertTrue(Double.isNaN(Seasonality.share("Testland", null, null, mon)), "страны нет в «Мире»");
        assertFalse(Seasonality.keep("6TAS39", "Antarctica", "ATA", "Outlying Oceania", mon));
        assertEquals(Seasonality.keep("6TAS39", "Germany", mon), Seasonality.keep("6TAS39", "Germany", "DEU", "Western Europe", mon));
        assertEquals(22, Seasonality.REGION_BY_SUBREGION.size());
    }

    /**
     * Описание модели в манифесте — то же, что в ожиданиях выпуска (поле selection): все поля ожиданий — те же; сверх
     * них может быть только регион по коду страны и по подрегиону ({@code region_by_country_code},
     * {@code region_by_subregion}) — их не было у первого выпуска.
     */
    @Test
    @SuppressWarnings("unchecked")
    void manifestSelectionMatchesRelease() throws Exception {
        Path exp = Cli.dataDir(new AirDataset()).resolve("expected").resolve("air-data-v1-full.json");
        Map<String, Object> e = (Map<String, Object>) Json.parse(Files.readString(exp, StandardCharsets.UTF_8));
        Map<String, Object> want = (Map<String, Object>) ((Map<String, Object>) e.get("manifest")).get("selection");
        Map<String, Object> have = Seasonality.manifest();
        for (Map.Entry<String, Object> w : want.entrySet()) {
            assertEquals(Json.write(w.getValue()), Json.write(have.get(w.getKey())), w.getKey());
        }
        Set<String> extra = new java.util.TreeSet<>(have.keySet());
        extra.removeAll(want.keySet());
        assertTrue(Set.of("region_by_country_code", "region_by_subregion").containsAll(extra), "новые поля selection: " + extra);
        assertEquals(List.of("unit", "key", "share", "by", "region", "region_by_country_code", "region_by_subregion", "month",
                "weekday", "holidays"), List.copyOf(have.keySet()));
    }

    @Test
    void radixAndSet() {
        Random r = new Random(1);
        int n = 200_000;
        long[] k = new long[n], v = new long[n];
        for (int i = 0; i < n; i++) {
            k[i] = r.nextLong() >>> 1 >>> (r.nextInt(40));
            v[i] = k[i] ^ 0x5555;
        }
        long[] sorted = k.clone();
        java.util.Arrays.sort(sorted);
        Radix.sort(k, v, n);
        for (int i = 0; i < n; i++) {
            assertEquals(sorted[i], k[i]);
            assertEquals(k[i] ^ 0x5555, v[i], "значение едет с ключом");
        }
        LongSet s = new LongSet(n);
        for (long x : sorted) if (x != 0) s.add(x);
        for (long x : sorted) if (x != 0) assertTrue(s.contains(x));
        assertFalse(s.contains(Long.MAX_VALUE - 7));
    }
}
