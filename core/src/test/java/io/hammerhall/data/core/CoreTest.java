package io.hammerhall.data.core;

import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.geo.Polygon;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.io.RowFormat;
import io.hammerhall.data.core.money.Money;
import io.hammerhall.data.core.money.Tax;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.core.time.RuCalendar;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoreTest {

    @Test
    void rngIsKeyedNotOrdered() {
        RandomStreams s = new RandomStreams(42);
        RandomStreams.Stream a = s.stream("orders.daily");
        long x1 = a.at(7, LocalDate.of(2026, 3, 1)).nextLong();
        a.at(8).nextLong();
        long x2 = new RandomStreams(42).stream("orders.daily").at(7, LocalDate.of(2026, 3, 1)).nextLong();
        assertEquals(x1, x2, "одна сущность — одно значение, независимо от прочих вызовов");
        assertNotEquals(x1, s.stream("orders.other").at(7, LocalDate.of(2026, 3, 1)).nextLong());
        assertNotEquals(x1, new RandomStreams(43).stream("orders.daily").at(7, LocalDate.of(2026, 3, 1)).nextLong());
    }

    @Test
    void rngAlgorithmIsFrozen() {
        // SplitMix64: первые значения от нуля — эталон алгоритма (смена = новая версия генератора)
        Rng r = new Rng(0);
        assertEquals(0xe220a8397b1dcdafL, r.nextLong());
        assertEquals(0x6e789e6aa1b965f4L, r.nextLong());
        assertEquals(0xaf63dc4c8601ec8cL, RandomStreams.fnv64("a"));
    }

    @Test
    void rngBounds() {
        Rng r = new Rng(1);
        int[] hist = new int[7];
        for (int i = 0; i < 70_000; i++) hist[r.nextInt(7)]++;
        for (int h : hist) assertTrue(h > 9_000 && h < 11_000);
        for (int i = 0; i < 1000; i++) {
            int v = r.between(3, 5);
            assertTrue(v >= 3 && v <= 5);
            double d = r.nextDouble();
            assertTrue(d >= 0 && d < 1);
        }
    }

    @Test
    void money() {
        assertEquals("1290.00", Money.format(129000));
        assertEquals("-5.07", Money.format(-507));
        assertEquals("0.09", Money.format(9));
        assertEquals(22000, Money.vatIncluded(122000, 22));
        assertEquals(20000, Money.vatIncluded(120000, 20));
        assertEquals(1667, Money.vatIncluded(10001, 20), "1/6 от 100.01 = 16.668… → 16.67");
        assertEquals(3, Money.mulDiv(5, 1, 2), "половина — вверх");
        assertEquals(199_90, Money.retail(199.6));
        assertEquals(1_290_00, Money.retail(1312));
        assertEquals(12_490_00, Money.retail(12_380));
        assertEquals(54_990_00, Money.retail(54_700));
        assertTrue(Money.retailAtLeast(1000, 1_100_00) >= 1_100_00);
    }

    @Test
    void taxes() {
        assertEquals(20, Tax.vatRate(LocalDate.of(2025, 12, 31)));
        assertEquals(22, Tax.vatRate(LocalDate.of(2026, 1, 1)));
        assertEquals(0, Tax.techFeeKop("smartphone", LocalDate.of(2026, 11, 30)));
        assertEquals(250_00, Tax.techFeeKop("smartphone", LocalDate.of(2026, 12, 1)));
        assertEquals(500_00, Tax.techFeeKop("laptop", LocalDate.of(2027, 1, 1)));
        assertEquals(0, Tax.techFeeKop("kettle", LocalDate.of(2027, 1, 1)));
    }

    @Test
    void calendar() {
        RuCalendar c = new RuCalendar();
        assertTrue(c.isNonWorking(LocalDate.of(2026, 1, 9)), "перенос с 3 января");
        assertTrue(c.isNonWorking(LocalDate.of(2026, 3, 9)), "8 марта в воскресенье");
        assertTrue(c.isNonWorking(LocalDate.of(2026, 11, 4)));
        assertTrue(c.isNonWorking(LocalDate.of(2025, 11, 3)));
        assertFalse(c.isNonWorking(LocalDate.of(2025, 11, 1)), "рабочая суббота");
        assertFalse(c.isNonWorking(LocalDate.of(2026, 1, 12)));
        assertFalse(c.isNonWorking(LocalDate.of(2027, 2, 20)), "рабочая суббота 2027 (постановление № 1187)");
        assertTrue(c.isNonWorking(LocalDate.of(2027, 2, 22)), "перенос с 20 февраля 2027");
        assertEquals(LocalDate.of(2025, 11, 28), RuCalendar.blackFriday(2025));
        assertEquals(LocalDate.of(2026, 11, 27), RuCalendar.blackFriday(2026));
        assertEquals(LocalDate.of(2027, 11, 26), RuCalendar.blackFriday(2027));
        assertTrue(c.eventsOn(LocalDate.of(2026, 11, 11)).contains(RuCalendar.SalesEvent.ELEVEN_ELEVEN));
        assertTrue(c.demand(LocalDate.of(2026, 7, 10), RuCalendar.Season.COOLING)
                > 3 * c.demand(LocalDate.of(2026, 1, 20), RuCalendar.Season.COOLING));
        List<RuCalendar.EventWindow> w = c.eventWindows(LocalDate.of(2025, 10, 1), LocalDate.of(2027, 10, 30));
        assertTrue(w.size() >= 17 && w.size() <= 20, "событий в окне: " + w.size());
    }

    /**
     * Официальные годы — день в день по постановлениям (2024 — № 1314 от 10.08.2023, 2025 — № 1335 от 04.10.2024,
     * 2026 — № 1466 от 24.09.2025, 2027 — № 1187 от 17.09.2026) и ТК РФ, ст. 112: нерабочие будни, рабочие субботы,
     * рабочие дни по месяцам (производственный календарь пятидневки) и за год — 248, 247, 247, 247.
     */
    @Test
    void productionCalendarOfficialYears() {
        RuCalendar c = new RuCalendar();
        Map<Integer, List<String>> offWeekdays = Map.of(
                2024, List.of("01-01", "01-02", "01-03", "01-04", "01-05", "01-08", "02-23", "03-08", "04-29", "04-30",
                        "05-01", "05-09", "05-10", "06-12", "11-04", "12-30", "12-31"),
                2025, List.of("01-01", "01-02", "01-03", "01-06", "01-07", "01-08", "05-01", "05-02", "05-08", "05-09",
                        "06-12", "06-13", "11-03", "11-04", "12-31"),
                2026, List.of("01-01", "01-02", "01-05", "01-06", "01-07", "01-08", "01-09", "02-23", "03-09", "05-01",
                        "05-11", "06-12", "11-04", "12-31"),
                2027, List.of("01-01", "01-04", "01-05", "01-06", "01-07", "01-08", "02-22", "02-23", "03-08", "05-03",
                        "05-10", "06-14", "11-04", "11-05", "12-31"));
        Map<Integer, List<String>> workingWeekends = Map.of(2024, List.of("04-27", "11-02", "12-28"),
                2025, List.of("11-01"), 2026, List.of(), 2027, List.of("02-20"));
        Map<Integer, List<Integer>> perMonth = Map.of(
                2024, List.of(17, 20, 20, 21, 20, 19, 23, 22, 21, 23, 21, 21),
                2025, List.of(17, 20, 21, 22, 18, 19, 23, 21, 22, 23, 19, 22),
                2026, List.of(15, 19, 21, 22, 19, 21, 23, 21, 22, 22, 20, 22),
                2027, List.of(15, 19, 22, 22, 19, 21, 22, 22, 22, 21, 20, 22));
        for (int y = 2024; y <= 2027; y++) {
            assertTrue(RuCalendar.official(y), "официальный год " + y);
            List<String> off = new ArrayList<>(), sat = new ArrayList<>();
            int working = 0;
            Integer[] month = new Integer[12];
            Arrays.fill(month, 0);
            for (LocalDate d = LocalDate.of(y, 1, 1); d.getYear() == y; d = d.plusDays(1)) {
                boolean weekend = d.getDayOfWeek().getValue() >= 6;
                String md = String.format(Locale.ROOT, "%02d-%02d", d.getMonthValue(), d.getDayOfMonth());
                if (!weekend && c.isNonWorking(d)) off.add(md);
                if (weekend && c.isWorking(d)) sat.add(md);
                if (c.isWorking(d)) {
                    working++;
                    month[d.getMonthValue() - 1]++;
                }
                if (c.isHoliday(d)) assertTrue(c.isNonWorking(d), "праздник ст. 112 — нерабочий: " + d);
            }
            assertEquals(offWeekdays.get(y), off, "нерабочие будни " + y);
            assertEquals(workingWeekends.get(y), sat, "рабочие выходные " + y);
            assertEquals(perMonth.get(y), List.of(month), "рабочих дней по месяцам " + y);
            assertEquals(y == 2024 ? 248 : 247, working, "рабочих дней в " + y);
        }
        assertFalse(RuCalendar.official(2023) || RuCalendar.official(2028), "прочие годы — прогноз");
    }

    @Test
    void period() {
        Period p = new Period(LocalDate.of(2025, 10, 1), LocalDate.of(2027, 10, 30), java.time.Instant.parse("2027-09-01T00:00:00Z"),
                Period.MOSCOW);
        assertEquals(1759276800L, p.startEpoch());
        assertEquals(1824940800L, p.endEpochExclusive(), "2027-10-31T00:00Z");
        assertEquals(1764536400L, p.businessMidnight(LocalDate.of(2025, 12, 1)), "00:00 по Москве = 21:00 UTC");
        assertEquals(LocalDate.of(2025, 12, 1), p.businessDate(1764536400L));
        assertEquals(p, Period.common(Period.MOSCOW), "общее окно связанных наборов");
        assertEquals(1819756800L, Period.common(java.time.ZoneOffset.UTC).nowEpoch(), "2027-09-01T00:00Z");
    }

    @Test
    void formatting() {
        assertEquals("55.751244", RowFormat.fixed(55.7512441, 6));
        assertEquals("-0.500000", RowFormat.fixed(-0.5, 6));
        assertEquals("0.000000", RowFormat.fixed(-0.0000001, 6));
        assertEquals("6.1", RowFormat.trimZeros("6.100"));
        assertEquals("128", RowFormat.trimZeros("128.000"));
        assertEquals("0", RowFormat.trimZeros("-0.000"));
    }

    @Test
    void json() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", "sto-data-v1");
        m.put("rows", 12L);
        m.put("files", List.of(Map.of("name", "a\"b"), List.of()));
        String s = Json.write(m);
        assertTrue(s.startsWith("{\n \"version\": \"sto-data-v1\",\n \"rows\": 12,"));
        assertEquals(Json.write(Json.parse(s)), s);
        // дробные — из чужого JSON (манифест, собранный Python): тот же текст туда и обратно
        String air = "{\n \"month\": [\n  0.84,\n  1.0\n ],\n \"n\": -3\n}\n";
        assertEquals(air, Json.write(Json.parse(air)));
        assertEquals(new java.math.BigDecimal("0.84"), ((List<?>) ((Map<?, ?>) Json.parse(air)).get("month")).getFirst());
    }

    /** Компактный JSON поля TSV (тип JSON): одной строкой, ключи по порядку объекта, без экранирования. */
    @Test
    void jsonCompact() {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("id", 7L);
        after.put("status", "оплачен");
        after.put("amount", "1290.00");
        after.put("paid_at", null);
        after.put("items", List.of(1, 2, Map.of("qty", (short) 3)));
        after.put("ok", true);
        after.put("score", new java.math.BigDecimal("0.875"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("after", after);
        m.put("empty", new LinkedHashMap<>());
        m.put("none", List.of());
        String s = Json.compact(m);
        assertEquals("{\"after\":{\"id\":7,\"status\":\"оплачен\",\"amount\":\"1290.00\",\"paid_at\":null,"
                + "\"items\":[1,2,{\"qty\":3}],\"ok\":true,\"score\":0.875},\"empty\":{},\"none\":[]}", s);
        assertEquals(s, Json.canonical(s), "разбор и запись обратно — те же байты");
        assertEquals(s, Json.compact(Json.parse(s)));
        java.util.TreeMap<String, Object> sorted = new java.util.TreeMap<>(Map.of("b", 1, "a", 2));
        assertEquals("{\"a\":2,\"b\":1}", Json.compact(sorted), "TreeMap — порядок задан");
        assertEquals("[9007199254740991,-9007199254740991]", Json.compact(List.of(Json.MAX_SAFE, -Json.MAX_SAFE)));
        assertEquals("{\"k\":\"\uD83D\uDE00 ёж\"}", Json.compact(Map.of("k", "\uD83D\uDE00 ёж")), "не-ASCII — как есть");
    }

    /** Что JSON поля не пишет: всё, что требовало бы экранирования, неопределённый порядок ключей, double, большие числа. */
    @Test
    void jsonCompactRejects() {
        java.util.function.Consumer<Object> bad = v -> {
            try {
                Json.compact(v);
            } catch (IllegalArgumentException e) {
                return;
            }
            throw new AssertionError("записалось: " + v);
        };
        bad.accept(Map.of("a", "x\ty"));
        bad.accept(Map.of("a", "x\ny"));
        bad.accept(Map.of("a", "C:\\dir"));
        bad.accept(Map.of("a", "say \"hi\""));
        bad.accept(Map.of("a", "\uD83D"));
        bad.accept(Map.of("", 1));
        bad.accept(Map.of("a", 1.5));
        bad.accept(Map.of("a", Json.MAX_SAFE + 1));
        bad.accept(Map.of("a", new java.math.BigDecimal("1e20")));
        bad.accept(new java.util.HashMap<>(Map.of("a", 1, "b", 2)));
        bad.accept(Map.of("a", 1, "b", 2));
        bad.accept("строка");
        bad.accept(42L);
        bad.accept(null);
        for (String text : List.of("{\"a\": 1}", "{ \"a\":1}", "{\"a\":1,\"a\":2}", "{\"a\":\"\\u0041\"}", "{\"a\":01}",
                "{\"a\":-0}", "{\"a\":1.0e5}", "\"x\"", "[1,]", "{\"a\":1", "", "{\"a\":tru}")) {
            try {
                Json.canonical(text);
            } catch (IllegalArgumentException e) {
                continue;
            }
            throw new AssertionError("принято как компактное: " + text);
        }
        assertEquals("{\"a\":1.50}", Json.canonical("{\"a\":1.50}"), "дробное — с тем же текстом");
    }

    @Test
    void polygon() {
        double[] lat = new double[16], lon = new double[16];
        for (int i = 0; i < 16; i++) {
            double[] p = GeoMath.polar(55.75, 37.62, 20, 360.0 * i / 16);
            lat[i] = p[0];
            lon[i] = p[1];
        }
        Polygon cw = new Polygon(lon, lat);
        assertTrue(cw.contains(37.62, 55.75));
        assertFalse(cw.contains(37.62, 56.2));
        assertEquals(cw.wkt(), Polygon.parseWkt(cw.wkt()).wkt());
        assertEquals(cw.lon(0), cw.lon(cw.vertices() - 1));
        double d = GeoMath.haversineKm(55.75, 37.62, 59.94, 30.31);
        assertTrue(d > 630 && d < 640, "Москва — Петербург ≈ 634 км: " + d);
    }
}
