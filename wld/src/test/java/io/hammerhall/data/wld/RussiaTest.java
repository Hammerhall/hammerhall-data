package io.hammerhall.data.wld;

import io.hammerhall.data.core.time.RuCalendar;
import io.hammerhall.data.wld.build.Russia;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Россия по документам: производственный календарь 2025–2030 (2025–2027 — по постановлениям № 1335, № 1466, № 1187 и
 * календарю Минтруда, дальше — прогноз по ТК РФ), праздники, субъекты и федеральные округа.
 */
class RussiaTest {
    static Map<LocalDate, Russia.Day> days(int y) {
        Map<LocalDate, Russia.Day> m = new TreeMap<>();
        for (Russia.Day d : Russia.year(y).days()) m.put(d.date(), d);
        return m;
    }

    @Test
    @DisplayName("Официальные годы: 247 рабочих дней и 1972 часа; нерабочие будни, рабочие субботы, сокращённые дни — по документам")
    void officialYears() {
        Map<Integer, List<String>> offWeekdays = Map.of(
                2025, List.of("01-01", "01-02", "01-03", "01-06", "01-07", "01-08", "05-01", "05-02", "05-08", "05-09",
                        "06-12", "06-13", "11-03", "11-04", "12-31"),
                2026, List.of("01-01", "01-02", "01-05", "01-06", "01-07", "01-08", "01-09", "02-23", "03-09", "05-01",
                        "05-11", "06-12", "11-04", "12-31"),
                2027, List.of("01-01", "01-04", "01-05", "01-06", "01-07", "01-08", "02-22", "02-23", "03-08", "05-03",
                        "05-10", "06-14", "11-04", "11-05", "12-31"));
        Map<Integer, List<String>> saturdays = Map.of(2025, List.of("11-01"), 2026, List.of(), 2027, List.of("02-20"));
        Map<Integer, List<String>> shortened = Map.of(2025, List.of("03-07", "04-30", "06-11", "11-01"),
                2026, List.of("04-30", "05-08", "06-11", "11-03"), 2027, List.of("02-20", "04-30", "06-11", "11-03"));
        for (int y = 2025; y <= 2027; y++) {
            List<String> off = new ArrayList<>(), sat = new ArrayList<>(), sh = new ArrayList<>();
            int working = 0, hours = 0;
            for (Russia.Day d : days(y).values()) {
                String md = d.date().toString().substring(5);
                boolean weekend = d.date().getDayOfWeek().getValue() >= 6;
                boolean work = d.kind().equals("working") || d.kind().equals("working_weekend");
                if (!weekend && !work) off.add(md);
                if (weekend && work) sat.add(md);
                if (d.shortened()) sh.add(md);
                if (work) working++;
                hours += d.hours();
                assertTrue(d.official());
            }
            assertEquals(offWeekdays.get(y), off, "нерабочие будни " + y);
            assertEquals(saturdays.get(y), sat, "рабочие субботы " + y);
            assertEquals(shortened.get(y), sh, "сокращённые " + y);
            assertEquals(247, working, "рабочих дней " + y);
            assertEquals(1972, hours, "часов " + y);
        }
        Russia.Day feb20 = days(2027).get(LocalDate.of(2027, 2, 20));
        assertEquals("working_weekend", feb20.kind());
        assertEquals("постановление Правительства РФ от 17.09.2026 № 1187", feb20.basis());
        assertEquals("ТК РФ, ст. 112, ч. 2", days(2026).get(LocalDate.of(2026, 3, 9)).basis());
        assertEquals("ТК РФ, ст. 95", days(2026).get(LocalDate.of(2026, 4, 30)).basis());
        assertEquals("ТК РФ, ст. 112, ч. 1", days(2026).get(LocalDate.of(2026, 1, 7)).basis());
        int[] perMonth = new int[12];
        for (Russia.Day d : days(2027).values()) if (d.hours() > 0) perMonth[d.date().getMonthValue() - 1]++;
        assertEquals("[15, 19, 22, 22, 19, 21, 22, 22, 22, 21, 20, 22]", java.util.Arrays.toString(perMonth), "2027 по месяцам");
    }

    @Test
    @DisplayName("Прогноз 2028–2030: праздник в выходной → следующий рабочий день, совпадения 1–8 января не переносятся")
    void forecast() {
        Map<Integer, List<String>> dayOff = Map.of(2028, List.of("11-06"), 2029, List.of("11-05"), 2030, List.of("02-25"));
        for (int y = 2028; y <= 2030; y++) {
            List<String> off = new ArrayList<>();
            for (Russia.Day d : days(y).values()) {
                assertFalse(d.official());
                if (d.kind().equals("day_off")) off.add(d.date().toString().substring(5));
                if (d.kind().equals("working_weekend")) throw new AssertionError("рабочая суббота в прогнозе: " + d);
                LocalDate next = d.date().plusDays(1);
                boolean beforeHoliday = Russia.year(next.getYear()).holidays().stream().anyMatch(h -> h.date().equals(next) && !h.observed()
                        && !h.name().startsWith("Day off"));
                assertEquals(beforeHoliday && d.hours() > 0, d.shortened(), "сокращён рабочий день накануне праздника: " + d);
            }
            assertEquals(dayOff.get(y), off, "перенесённые " + y);
        }
        assertEquals("holiday", days(2028).get(LocalDate.of(2028, 1, 1)).kind(), "1 января 2028 (суббота) — праздник, без переноса");
        assertEquals("working", days(2028).get(LocalDate.of(2028, 1, 10)).kind(), "январское совпадение не переносится");
    }

    @Test
    @DisplayName("Календарь 2025–2030 день в день как core.time.RuCalendar: нерабочие дни и официальные годы")
    void sameAsCoreCalendar() {
        RuCalendar core = new RuCalendar();
        List<String> diff = new ArrayList<>();
        int days = 0;
        for (int y = Russia.FIRST_YEAR; y <= Russia.LAST_YEAR; y++) {
            for (Russia.Day d : Russia.year(y).days()) {
                days++;
                boolean nonWorking = d.hours() == 0;
                if (nonWorking != core.isNonWorking(d.date())) diff.add(d.date() + " " + d.kind());
                if (core.isHoliday(d.date()) != d.kind().equals("holiday")) diff.add(d.date() + " праздник: " + d.kind());
            }
            assertEquals(RuCalendar.official(y), Russia.DECREES.containsKey(y), "официальный год " + y);
        }
        assertEquals(2191, days);
        assertEquals(List.of(), diff, "расхождения с RuCalendar");
    }

    @Test
    @DisplayName("Праздники России — как строки пакета holidays 0.110 в официальные годы (дата, названия, перенос)")
    void holidaysLikePackage() {
        List<String> got = new ArrayList<>();
        for (int y = 2025; y <= 2027; y++) {
            for (Russia.HolidayRow h : Russia.year(y).holidays()) {
                if (h.name().equals("New Year Holidays")) continue;
                got.add(h.date() + " " + h.name() + " | " + h.nameRu() + (h.observed() ? " | observed" : ""));
            }
        }
        assertEquals(List.of(
                "2025-01-07 Christmas Day | Рождество Христово",
                "2025-02-23 Defender of the Fatherland Day | День защитника Отечества",
                "2025-03-08 International Women's Day | Международный женский день",
                "2025-05-01 Holiday of Spring and Labor | Праздник Весны и Труда",
                "2025-05-02 Day off (substituted from 01/04/2025) | Выходной (перенесено с 04.01.2025)",
                "2025-05-08 Day off (substituted from 02/23/2025) | Выходной (перенесено с 23.02.2025)",
                "2025-05-09 Victory Day | День Победы",
                "2025-06-12 Russia Day | День России",
                "2025-06-13 Day off (substituted from 03/08/2025) | Выходной (перенесено с 08.03.2025)",
                "2025-11-03 Day off (substituted from 11/01/2025) | Выходной (перенесено с 01.11.2025)",
                "2025-11-04 Unity Day | День народного единства",
                "2025-12-31 Day off (substituted from 01/05/2025) | Выходной (перенесено с 05.01.2025)",
                "2026-01-07 Christmas Day | Рождество Христово",
                "2026-01-09 Day off (substituted from 01/03/2026) | Выходной (перенесено с 03.01.2026)",
                "2026-02-23 Defender of the Fatherland Day | День защитника Отечества",
                "2026-03-08 International Women's Day | Международный женский день",
                "2026-03-09 International Women's Day (observed) | Международный женский день (выходной) | observed",
                "2026-05-01 Holiday of Spring and Labor | Праздник Весны и Труда",
                "2026-05-09 Victory Day | День Победы",
                "2026-05-11 Victory Day (observed) | День Победы (выходной) | observed",
                "2026-06-12 Russia Day | День России",
                "2026-11-04 Unity Day | День народного единства",
                "2026-12-31 Day off (substituted from 01/04/2026) | Выходной (перенесено с 04.01.2026)",
                "2027-01-07 Christmas Day | Рождество Христово",
                "2027-02-22 Day off (substituted from 02/20/2027) | Выходной (перенесено с 20.02.2027)",
                "2027-02-23 Defender of the Fatherland Day | День защитника Отечества",
                "2027-03-08 International Women's Day | Международный женский день",
                "2027-05-01 Holiday of Spring and Labor | Праздник Весны и Труда",
                "2027-05-03 Holiday of Spring and Labor (observed) | Праздник Весны и Труда (выходной) | observed",
                "2027-05-09 Victory Day | День Победы",
                "2027-05-10 Victory Day (observed) | День Победы (выходной) | observed",
                "2027-06-12 Russia Day | День России",
                "2027-06-14 Russia Day (observed) | День России (выходной) | observed",
                "2027-11-04 Unity Day | День народного единства",
                "2027-11-05 Day off (substituted from 01/02/2027) | Выходной (перенесено с 02.01.2027)",
                "2027-12-31 Day off (substituted from 01/03/2027) | Выходной (перенесено с 03.01.2027)"), got);
    }

    @Test
    @DisplayName("Субъекты: 83 (без исключённых регионов), коды ISO 3166-2 различны; округа — 8, состав по указу № 849")
    void subjects() {
        assertEquals(83, Russia.SUBJECTS.size());
        Set<String> iso = new HashSet<>();
        Map<String, Integer> per = new TreeMap<>();
        for (Russia.Subject s : Russia.SUBJECTS.values()) {
            assertTrue(iso.add(s.iso()), s.iso());
            assertTrue(s.iso().matches("RU-[A-Z]{2,3}"), s.iso());
            per.merge(s.district(), 1, Integer::sum);
        }
        assertEquals(Map.of("central", 18, "far_east", 11, "north_caucasus", 7, "northwest", 11, "siberia", 10, "south", 6,
                "ural", 6, "volga", 14), per);
        assertEquals(per.keySet(), new java.util.TreeSet<>(Russia.DISTRICTS.stream().map(Russia.District::code).toList()));
        assertEquals("RU-MOW", Russia.SUBJECTS.get("RU.48").iso());
        assertEquals("Москва", Russia.SUBJECTS.get("RU.48").nameRu());
        assertEquals("far_east", Russia.SUBJECTS.get("RU.11").district(), "Бурятия — в Дальневосточном с 2018 года");
    }
}
