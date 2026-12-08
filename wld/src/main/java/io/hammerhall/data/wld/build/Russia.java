package io.hammerhall.data.wld.build;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Россия по официальным документам (не объект авторского права — ГК РФ, ст. 1259, п. 6): федеральные округа (указ
 * Президента РФ от 13.05.2000 № 849 с изменениями), субъекты (Конституция РФ, ст. 65) с кодами ISO 3166-2 и
 * производственный календарь (ТК РФ, ст. 95 и 112; постановления Правительства РФ о переносе выходных).
 */
public final class Russia {
    private Russia() {
    }

    // ---------------------------------------------------------------- федеральные округа и субъекты

    /** Федеральный округ: код (как у набора «Кременъ»), название по-английски и по-русски. */
    public record District(String code, String name, String nameRu) {
    }

    /** Федеральные округа по порядку кода. */
    public static final List<District> DISTRICTS = List.of(
            new District("central", "Central Federal District", "Центральный федеральный округ"),
            new District("far_east", "Far Eastern Federal District", "Дальневосточный федеральный округ"),
            new District("north_caucasus", "North Caucasian Federal District", "Северо-Кавказский федеральный округ"),
            new District("northwest", "Northwestern Federal District", "Северо-Западный федеральный округ"),
            new District("siberia", "Siberian Federal District", "Сибирский федеральный округ"),
            new District("south", "Southern Federal District", "Южный федеральный округ"),
            new District("ural", "Ural Federal District", "Уральский федеральный округ"),
            new District("volga", "Volga Federal District", "Приволжский федеральный округ"));

    /** Субъект РФ: код ISO 3166-2, название по-русски, федеральный округ. */
    public record Subject(String iso, String nameRu, String district) {
    }

    /** Субъекты по коду региона GeoNames ({@code RU.ADM1}). */
    public static final Map<String, Subject> SUBJECTS = subjects();

    private static Map<String, Subject> subjects() {
        Map<String, Subject> m = new LinkedHashMap<>();
        s(m, "RU.01", "RU-AD", "Республика Адыгея", "south");
        s(m, "RU.03", "RU-AL", "Республика Алтай", "siberia");
        s(m, "RU.04", "RU-ALT", "Алтайский край", "siberia");
        s(m, "RU.05", "RU-AMU", "Амурская область", "far_east");
        s(m, "RU.06", "RU-ARK", "Архангельская область", "northwest");
        s(m, "RU.07", "RU-AST", "Астраханская область", "south");
        s(m, "RU.08", "RU-BA", "Республика Башкортостан", "volga");
        s(m, "RU.09", "RU-BEL", "Белгородская область", "central");
        s(m, "RU.10", "RU-BRY", "Брянская область", "central");
        s(m, "RU.11", "RU-BU", "Республика Бурятия", "far_east");
        s(m, "RU.12", "RU-CE", "Чеченская Республика", "north_caucasus");
        s(m, "RU.13", "RU-CHE", "Челябинская область", "ural");
        s(m, "RU.15", "RU-CHU", "Чукотский автономный округ", "far_east");
        s(m, "RU.16", "RU-CU", "Чувашская Республика", "volga");
        s(m, "RU.17", "RU-DA", "Республика Дагестан", "north_caucasus");
        s(m, "RU.19", "RU-IN", "Республика Ингушетия", "north_caucasus");
        s(m, "RU.20", "RU-IRK", "Иркутская область", "siberia");
        s(m, "RU.21", "RU-IVA", "Ивановская область", "central");
        s(m, "RU.22", "RU-KB", "Кабардино-Балкарская Республика", "north_caucasus");
        s(m, "RU.23", "RU-KGD", "Калининградская область", "northwest");
        s(m, "RU.24", "RU-KL", "Республика Калмыкия", "south");
        s(m, "RU.25", "RU-KLU", "Калужская область", "central");
        s(m, "RU.27", "RU-KC", "Карачаево-Черкесская Республика", "north_caucasus");
        s(m, "RU.28", "RU-KR", "Республика Карелия", "northwest");
        s(m, "RU.29", "RU-KEM", "Кемеровская область — Кузбасс", "siberia");
        s(m, "RU.30", "RU-KHA", "Хабаровский край", "far_east");
        s(m, "RU.31", "RU-KK", "Республика Хакасия", "siberia");
        s(m, "RU.32", "RU-KHM", "Ханты-Мансийский автономный округ — Югра", "ural");
        s(m, "RU.33", "RU-KIR", "Кировская область", "volga");
        s(m, "RU.34", "RU-KO", "Республика Коми", "northwest");
        s(m, "RU.37", "RU-KOS", "Костромская область", "central");
        s(m, "RU.38", "RU-KDA", "Краснодарский край", "south");
        s(m, "RU.40", "RU-KGN", "Курганская область", "ural");
        s(m, "RU.41", "RU-KRS", "Курская область", "central");
        s(m, "RU.42", "RU-LEN", "Ленинградская область", "northwest");
        s(m, "RU.43", "RU-LIP", "Липецкая область", "central");
        s(m, "RU.44", "RU-MAG", "Магаданская область", "far_east");
        s(m, "RU.45", "RU-ME", "Республика Марий Эл", "volga");
        s(m, "RU.46", "RU-MO", "Республика Мордовия", "volga");
        s(m, "RU.47", "RU-MOS", "Московская область", "central");
        s(m, "RU.48", "RU-MOW", "Москва", "central");
        s(m, "RU.49", "RU-MUR", "Мурманская область", "northwest");
        s(m, "RU.50", "RU-NEN", "Ненецкий автономный округ", "northwest");
        s(m, "RU.51", "RU-NIZ", "Нижегородская область", "volga");
        s(m, "RU.52", "RU-NGR", "Новгородская область", "northwest");
        s(m, "RU.53", "RU-NVS", "Новосибирская область", "siberia");
        s(m, "RU.54", "RU-OMS", "Омская область", "siberia");
        s(m, "RU.55", "RU-ORE", "Оренбургская область", "volga");
        s(m, "RU.56", "RU-ORL", "Орловская область", "central");
        s(m, "RU.57", "RU-PNZ", "Пензенская область", "volga");
        s(m, "RU.59", "RU-PRI", "Приморский край", "far_east");
        s(m, "RU.60", "RU-PSK", "Псковская область", "northwest");
        s(m, "RU.61", "RU-ROS", "Ростовская область", "south");
        s(m, "RU.62", "RU-RYA", "Рязанская область", "central");
        s(m, "RU.63", "RU-SA", "Республика Саха (Якутия)", "far_east");
        s(m, "RU.64", "RU-SAK", "Сахалинская область", "far_east");
        s(m, "RU.65", "RU-SAM", "Самарская область", "volga");
        s(m, "RU.66", "RU-SPE", "Санкт-Петербург", "northwest");
        s(m, "RU.67", "RU-SAR", "Саратовская область", "volga");
        s(m, "RU.68", "RU-SE", "Республика Северная Осетия — Алания", "north_caucasus");
        s(m, "RU.69", "RU-SMO", "Смоленская область", "central");
        s(m, "RU.70", "RU-STA", "Ставропольский край", "north_caucasus");
        s(m, "RU.71", "RU-SVE", "Свердловская область", "ural");
        s(m, "RU.72", "RU-TAM", "Тамбовская область", "central");
        s(m, "RU.73", "RU-TA", "Республика Татарстан", "volga");
        s(m, "RU.75", "RU-TOM", "Томская область", "siberia");
        s(m, "RU.76", "RU-TUL", "Тульская область", "central");
        s(m, "RU.77", "RU-TVE", "Тверская область", "central");
        s(m, "RU.78", "RU-TYU", "Тюменская область", "ural");
        s(m, "RU.79", "RU-TY", "Республика Тыва", "siberia");
        s(m, "RU.80", "RU-UD", "Удмуртская Республика", "volga");
        s(m, "RU.81", "RU-ULY", "Ульяновская область", "volga");
        s(m, "RU.83", "RU-VLA", "Владимирская область", "central");
        s(m, "RU.84", "RU-VGG", "Волгоградская область", "south");
        s(m, "RU.85", "RU-VLG", "Вологодская область", "northwest");
        s(m, "RU.86", "RU-VOR", "Воронежская область", "central");
        s(m, "RU.87", "RU-YAN", "Ямало-Ненецкий автономный округ", "ural");
        s(m, "RU.88", "RU-YAR", "Ярославская область", "central");
        s(m, "RU.89", "RU-YEV", "Еврейская автономная область", "far_east");
        s(m, "RU.90", "RU-PER", "Пермский край", "volga");
        s(m, "RU.91", "RU-KYA", "Красноярский край", "siberia");
        s(m, "RU.92", "RU-KAM", "Камчатский край", "far_east");
        s(m, "RU.93", "RU-ZAB", "Забайкальский край", "far_east");
        return java.util.Collections.unmodifiableMap(m);
    }

    private static void s(Map<String, Subject> m, String geonames, String iso, String nameRu, String district) {
        if (m.put(geonames, new Subject(iso, nameRu, district)) != null) throw new IllegalStateException("субъект дважды: " + geonames);
    }

    // ---------------------------------------------------------------- производственный календарь

    /** Первый и последний год календаря и праздников. */
    public static final int FIRST_YEAR = 2025;
    public static final int LAST_YEAR = 2030;

    /** Нерабочий праздник (ТК РФ, ст. 112, ч. 1): месяц, день, название по-английски и по-русски. */
    record Holiday(int month, int day, String name, String nameRu) {
    }

    static final List<Holiday> HOLIDAYS = List.of(
            new Holiday(1, 1, "New Year Holidays", "Новогодние каникулы"),
            new Holiday(1, 2, "New Year Holidays", "Новогодние каникулы"),
            new Holiday(1, 3, "New Year Holidays", "Новогодние каникулы"),
            new Holiday(1, 4, "New Year Holidays", "Новогодние каникулы"),
            new Holiday(1, 5, "New Year Holidays", "Новогодние каникулы"),
            new Holiday(1, 6, "New Year Holidays", "Новогодние каникулы"),
            new Holiday(1, 7, "Christmas Day", "Рождество Христово"),
            new Holiday(1, 8, "New Year Holidays", "Новогодние каникулы"),
            new Holiday(2, 23, "Defender of the Fatherland Day", "День защитника Отечества"),
            new Holiday(3, 8, "International Women's Day", "Международный женский день"),
            new Holiday(5, 1, "Holiday of Spring and Labor", "Праздник Весны и Труда"),
            new Holiday(5, 9, "Victory Day", "День Победы"),
            new Holiday(6, 12, "Russia Day", "День России"),
            new Holiday(11, 4, "Unity Day", "День народного единства"));

    /** Постановление Правительства РФ о переносе выходных дней года. */
    public record Decree(int year, String basis, List<LocalDate[]> transfers, Set<LocalDate> shortened) {
    }

    private static LocalDate d(String iso) {
        return LocalDate.parse(iso);
    }

    private static LocalDate[] move(String from, String to) {
        return new LocalDate[]{d(from), d(to)};
    }

    /**
     * Официальные годы: перенос выходного (откуда → куда; «откуда» в будни — рабочая суббота наоборот: суббота «откуда»
     * — рабочая) и сокращённые предпраздничные дни (ст. 95; по производственному календарю Минтруда года).
     */
    public static final Map<Integer, Decree> DECREES = decrees();

    private static Map<Integer, Decree> decrees() {
        Map<Integer, Decree> m = new TreeMap<>();
        m.put(2025, new Decree(2025, "постановление Правительства РФ от 04.10.2024 № 1335", List.of(
                move("2025-01-04", "2025-05-02"), move("2025-01-05", "2025-12-31"), move("2025-02-23", "2025-05-08"),
                move("2025-03-08", "2025-06-13"), move("2025-11-01", "2025-11-03")),
                Set.of(d("2025-03-07"), d("2025-04-30"), d("2025-06-11"), d("2025-11-01"))));
        m.put(2026, new Decree(2026, "постановление Правительства РФ от 24.09.2025 № 1466", List.of(
                move("2026-01-03", "2026-01-09"), move("2026-01-04", "2026-12-31")),
                Set.of(d("2026-04-30"), d("2026-05-08"), d("2026-06-11"), d("2026-11-03"))));
        m.put(2027, new Decree(2027, "постановление Правительства РФ от 17.09.2026 № 1187", List.of(
                move("2027-01-02", "2027-11-05"), move("2027-01-03", "2027-12-31"), move("2027-02-20", "2027-02-22")),
                Set.of(d("2027-02-20"), d("2027-04-30"), d("2027-06-11"), d("2027-11-03"))));
        return java.util.Collections.unmodifiableMap(m);
    }

    static final String ART_112_1 = "ТК РФ, ст. 112, ч. 1";
    static final String ART_112_2 = "ТК РФ, ст. 112, ч. 2";
    static final String ART_95 = "ТК РФ, ст. 95";

    /** День производственного календаря. */
    public record Day(LocalDate date, String kind, boolean shortened, int hours, String basis, boolean official) {
    }

    /** Праздник или перенесённый выходной (как строки пакета holidays у России). */
    public record HolidayRow(LocalDate date, String name, String nameRu, boolean observed) {
    }

    /** Календарь года и его праздники. */
    public record Year(List<Day> days, List<HolidayRow> holidays) {
    }

    static boolean weekend(LocalDate x) {
        return x.getDayOfWeek() == DayOfWeek.SATURDAY || x.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    static Holiday holiday(LocalDate x) {
        for (Holiday h : HOLIDAYS) if (h.month() == x.getMonthValue() && h.day() == x.getDayOfMonth()) return h;
        return null;
    }

    private static final DateTimeFormatter US = DateTimeFormatter.ofPattern("MM/dd/yyyy");
    private static final DateTimeFormatter RU = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /**
     * Календарь года по правилам:
     * <ol>
     *   <li>праздник ст. 112, ч. 1 — {@code holiday};</li>
     *   <li>официальный год (есть постановление): перенос «откуда → куда» — «откуда» в выходной: «куда» —
     *       {@code day_off}; «откуда» — рабочая суббота ({@code working_weekend}), «куда» — {@code day_off};
     *       праздник (кроме 1–8 января) в выходной, не перенесённый постановлением, — следующий рабочий день
     *       {@code day_off} (ст. 112, ч. 2); сокращённые дни — список года;</li>
     *   <li>год-прогноз: праздник (кроме 1–8 января) в выходной — следующий рабочий день {@code day_off} (ст. 112,
     *       ч. 2); совпадения 1–8 января не переносятся (их переносит будущее постановление); сокращённый — рабочий
     *       день накануне праздника ст. 112;</li>
     *   <li>прочие субботы и воскресенья — {@code weekend}, остальное — {@code working}; часов при 40-часовой неделе —
     *       8, сокращённый — 7, нерабочий — 0.</li>
     * </ol>
     */
    public static Year year(int y) {
        Decree decree = DECREES.get(y);
        Map<LocalDate, String> dayOff = new TreeMap<>();
        Map<LocalDate, String> workingWeekend = new TreeMap<>();
        List<HolidayRow> rows = new ArrayList<>();
        Set<LocalDate> moved = new java.util.HashSet<>();
        if (decree != null) {
            for (LocalDate[] t : decree.transfers()) {
                LocalDate from = t[0], to = t[1];
                moved.add(from);
                dayOff.put(to, decree.basis());
                if (holiday(from) == null) workingWeekend.put(from, decree.basis());
            }
        }
        Map<LocalDate, Holiday> observed = new TreeMap<>();
        for (LocalDate x = LocalDate.of(y, 1, 1); x.getYear() == y; x = x.plusDays(1)) {
            Holiday h = holiday(x);
            if (h == null || !weekend(x) || x.getMonthValue() == 1 && x.getDayOfMonth() <= 8 || moved.contains(x)) continue;
            LocalDate next = x.plusDays(1);
            while (weekend(next) || holiday(next) != null || dayOff.containsKey(next)) next = next.plusDays(1);
            dayOff.put(next, ART_112_2);
            observed.put(next, h);
        }
        List<Day> days = new ArrayList<>();
        for (LocalDate x = LocalDate.of(y, 1, 1); x.getYear() == y; x = x.plusDays(1)) {
            Holiday h = holiday(x);
            String kind, basis = null;
            if (h != null) {
                kind = "holiday";
                basis = ART_112_1;
                rows.add(new HolidayRow(x, h.name(), h.nameRu(), false));
            } else if (dayOff.containsKey(x)) {
                kind = "day_off";
                basis = dayOff.get(x);
                Holiday o = observed.get(x);
                if (o != null) {
                    rows.add(new HolidayRow(x, o.name() + " (observed)", o.nameRu() + " (выходной)", true));
                } else {
                    LocalDate from = null;
                    for (LocalDate[] t : decree.transfers()) if (t[1].equals(x)) from = t[0];
                    rows.add(new HolidayRow(x, "Day off (substituted from " + US.format(from) + ")",
                            "Выходной (перенесено с " + RU.format(from) + ")", false));
                }
            } else if (workingWeekend.containsKey(x)) {
                kind = "working_weekend";
                basis = workingWeekend.get(x);
            } else if (weekend(x)) {
                kind = "weekend";
            } else {
                kind = "working";
            }
            boolean working = kind.equals("working") || kind.equals("working_weekend");
            boolean shortened = working && (decree != null ? decree.shortened().contains(x) : holiday(x.plusDays(1)) != null);
            if (shortened && kind.equals("working")) basis = ART_95;
            days.add(new Day(x, kind, shortened, working ? (shortened ? 7 : 8) : 0, basis, decree != null));
        }
        return new Year(List.copyOf(days), List.copyOf(rows));
    }
}
