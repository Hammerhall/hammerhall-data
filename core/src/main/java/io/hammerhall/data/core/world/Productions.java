package io.hammerhall.data.core.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.RuCalendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Свои проекты онлайн-кинотеатра «Свартальвхейм» — общий план мира (как календарь распродаж {@code RuCalendar}): что
 * снимают, где и когда. Читают два набора: «Кременъ» ({@code sto}) — заказы клиента {@link #COMPANY} с доставкой в
 * город съёмок перед каждым блоком; Movie ({@code mov}) — свои сериалы и фильмы, блоки съёмок и перелёты группы. План не
 * зависит от seed прогона и окна: он — факт мира, как праздники.
 *
 * <p>Как в жизни у российских онлайн-кинотеатров: в основном сериалы по 8 серий, немного фильмов; съёмки — павильон в
 * Москве и выезды в города (6–20 съёмочных дней, только рабочие дни производственного календаря); монтаж — 5–9 месяцев;
 * сериал выходит по неделям. 14 проектов: 4 сняты до окна (премьеры — в первый год окна), 8 сняты и вышли в окне, 2 к
 * «сейчас» ещё снимают или монтируют.
 *
 * <p>Города выездов — российские города с прямыми рейсами из Москвы в сети авиа ({@code air-data-v1}) и с городом
 * магазина «Кременъ» (по коду аэропорта); до городов ближе {@link #TRAIN_KM} км группа едет поездом.
 */
public final class Productions {
    /** Клиент-организация магазина «Кременъ» — производящая компания кинотеатра. */
    public static final String COMPANY = "ООО «Свартальвхейм Продакшн»";
    /** Москва (geonameid World): павильон, офис компании, откуда летит группа; её аэропорты. */
    public static final int MOSCOW = 524901;
    public static final List<String> MOSCOW_AIRPORTS = List.of("SVO", "DME", "VKO");
    /** Ближе — поездом, рейсов в данных нет. */
    public static final int TRAIN_KM = 500;

    /** Город выезда: аэропорт сети авиа, город World, название, расстояние от Москвы (км), вес выбора. */
    public record City(String airport, int cityId, String nameRu, int km, int weight) {
        public boolean byTrain() {
            return km < TRAIN_KM;
        }
    }

    public static final List<City> CITIES = List.of(
            new City("LED", 498817, "Санкт-Петербург", 599, 6),
            new City("KZN", 551487, "Казань", 742, 3),
            new City("AER", 491422, "Сочи", 1404, 3),
            new City("GOJ", 520555, "Нижний Новгород", 396, 2),
            new City("IAR", 468902, "Ярославль", 243, 2),
            new City("MMK", 524305, "Мурманск", 1443, 2),
            new City("ARH", 581049, "Архангельск", 976, 1),
            new City("MCX", 532096, "Махачкала", 1636, 2),
            new City("OGZ", 473249, "Владикавказ", 1509, 1),
            new City("ASF", 580497, "Астрахань", 1303, 1),
            new City("VOG", 472757, "Волгоград", 927, 1),
            new City("KRR", 542420, "Краснодар", 1222, 1),
            new City("KUF", 499099, "Самара", 862, 1),
            new City("PEE", 511196, "Пермь", 1145, 1),
            new City("SVX", 1486209, "Екатеринбург", 1436, 1),
            new City("OVB", 1496747, "Новосибирск", 2800, 1),
            new City("IKT", 2023469, "Иркутск", 4211, 1),
            new City("VVO", 2013348, "Владивосток", 6404, 1));

    public enum Kind {SERIES, FILM}

    /**
     * Блок съёмок: павильон в Москве ({@code city == null}) или выезд; съёмочные дни — будни, с … по включительно;
     * {@code travellers} — сколько человек группы едет на выезд (у павильона 0).
     */
    public record Block(int project, int no, City city, LocalDate from, LocalDate to, int days, int travellers) {
        public boolean pavilion() {
            return city == null;
        }

        public int cityId() {
            return city == null ? MOSCOW : city.cityId();
        }
    }

    /**
     * Проект: вид, серий (у фильма 1), одобрен, съёмки с … по (по блокам), премьера, бюджет (₽), группа (человек), блоки
     * по порядку.
     */
    public record Project(int id, Kind kind, int episodes, LocalDate greenlit, LocalDate shootFrom, LocalDate shootTo,
                          LocalDate premiere, long budgetRub, int crew, List<Block> blocks) {
    }

    private static final long SEED = RandomStreams.fnv64("svartalfheim-originals-v1");
    private static final RuCalendar CAL = new RuCalendar();
    /** Премьеры снятых до окна — с начала окна; вышедших в окне — до «сейчас» (с запасом недели). */
    private static final LocalDate WINDOW = LocalDate.of(2025, 10, 2), NOW_WEEK = LocalDate.of(2027, 8, 26);
    private static final int BEFORE_WINDOW = 4, RELEASED = 12;
    /** Начала съёмок (первые блоки) — так, чтобы 4 проекта сняты до окна, 8 — в окне, 2 к «сейчас» в работе. */
    private static final LocalDate[] STARTS = {
            LocalDate.of(2024, 10, 7), LocalDate.of(2024, 12, 2), LocalDate.of(2025, 2, 10), LocalDate.of(2025, 4, 14),
            LocalDate.of(2025, 10, 13), LocalDate.of(2025, 11, 17), LocalDate.of(2026, 2, 2), LocalDate.of(2026, 3, 16),
            LocalDate.of(2026, 5, 18), LocalDate.of(2026, 7, 6), LocalDate.of(2026, 8, 24), LocalDate.of(2026, 9, 28),
            LocalDate.of(2027, 4, 5), LocalDate.of(2027, 7, 12)};
    /** Фильмы — проекты с этими номерами (остальные — сериалы). */
    private static final List<Integer> FILMS = List.of(3, 6, 9, 13);

    private static volatile List<Project> plan;

    private Productions() {
    }

    /** План: проекты по номеру (1–14). */
    public static List<Project> plan() {
        List<Project> p = plan;
        if (p == null) plan = p = build();
        return p;
    }

    private static List<Project> build() {
        RandomStreams st = new RandomStreams(SEED);
        RandomStreams.Stream s = st.stream("productions");
        int totalW = 0;
        for (City c : CITIES) totalW += c.weight();
        List<Project> out = new ArrayList<>();
        for (int i = 0; i < STARTS.length; i++) {
            int id = i + 1;
            Rng r = s.at(id);
            boolean film = FILMS.contains(id);
            int episodes = film ? 1 : 8;
            int crew = film ? r.between(25, 40) : r.between(35, 60);
            int shootDays = film ? r.between(35, 48) : r.between(60, 76);
            int locations = film ? r.between(1, 2) : r.between(1, 3);
            // выезды — доля дней, остальное павильон; павильон — первый и последний блок
            int locDays = (int) Math.round(shootDays * r.uniform(0.30, 0.40));
            int[] ld = new int[locations];
            for (int k = 0; k < locations; k++) ld[k] = Math.max(6, Math.min(20, locDays / locations + r.between(-2, 2)));
            int pav = Math.max(10, shootDays - sum(ld));
            List<int[]> parts = new ArrayList<>(); // {дней, город или -1}
            int pav1 = pav / 2 + r.between(-2, 2);
            parts.add(new int[]{pav1, -1});
            List<Integer> used = new ArrayList<>();
            for (int k = 0; k < locations; k++) {
                int c;
                do {
                    int x = r.nextInt(totalW), acc = 0;
                    c = 0;
                    while ((acc += CITIES.get(c).weight()) <= x) c++;
                } while (used.contains(c));
                used.add(c);
                parts.add(new int[]{ld[k], c});
            }
            parts.add(new int[]{pav - pav1, -1});
            LocalDate d = STARTS[i];
            List<Block> blocks = new ArrayList<>();
            int no = 0;
            for (int[] part : parts) {
                if (part[0] <= 0) continue;
                City city = part[1] < 0 ? null : CITIES.get(part[1]);
                if (city != null && no > 0) d = workday(d.plusDays(r.between(3, 6))); // переезд и подготовка
                LocalDate from = workday(d);
                LocalDate to = plusWorkdays(from, part[0] - 1);
                int travellers = city == null ? 0 : Math.min(crew - 4, r.between(16, film ? 30 : 36));
                blocks.add(new Block(id, ++no, city, from, to, part[0], travellers));
                d = to.plusDays(1);
            }
            LocalDate shootFrom = blocks.getFirst().from(), shootTo = blocks.getLast().to();
            LocalDate greenlit = shootFrom.minusDays(r.between(120, 200));
            int post = r.between(150, 270);
            if (id <= BEFORE_WINDOW) post = Math.max(post, (int) ChronoUnit.DAYS.between(shootTo, WINDOW));
            else if (id <= RELEASED) post = Math.min(post, (int) ChronoUnit.DAYS.between(shootTo, NOW_WEEK) - 7);
            LocalDate premiere = nextWeekday(shootTo.plusDays(post), DayOfWeek.THURSDAY);
            // премьеры — не чаще раза в три недели: у вышедших в окне — раньше (монтаж не короче 4 месяцев), иначе позже
            boolean earlier = id > BEFORE_WINDOW && id <= RELEASED;
            for (int tries = 0; tries < 20 && clash(out, premiere); tries++) {
                LocalDate e = premiere.minusWeeks(3);
                premiere = earlier && !e.isBefore(shootTo.plusDays(120)) ? e : premiere.plusWeeks(3);
            }
            long perUnit = film ? 1_000_000L * r.between(120, 300) : 1_000_000L * r.between(18, 35);
            long budget = perUnit * episodes;
            out.add(new Project(id, film ? Kind.FILM : Kind.SERIES, episodes, greenlit, shootFrom, shootTo, premiere, budget,
                    crew, List.copyOf(blocks)));
        }
        return List.copyOf(out);
    }

    private static boolean clash(List<Project> done, LocalDate premiere) {
        for (Project p : done) if (Math.abs(ChronoUnit.DAYS.between(p.premiere(), premiere)) < 21) return true;
        return false;
    }

    private static int sum(int[] a) {
        int s = 0;
        for (int x : a) s += x;
        return s;
    }

    /** Рабочий день производственного календаря: выходные и праздники — на следующий рабочий. */
    static LocalDate workday(LocalDate d) {
        while (!CAL.isWorking(d)) d = d.plusDays(1);
        return d;
    }

    /** Через {@code n} рабочих дней после {@code d} (сам {@code d} — рабочий). */
    static LocalDate plusWorkdays(LocalDate d, int n) {
        for (int k = 0; k < n; k++) d = workday(d.plusDays(1));
        return d;
    }

    static LocalDate nextWeekday(LocalDate d, DayOfWeek w) {
        while (d.getDayOfWeek() != w) d = d.plusDays(1);
        return d;
    }

    /** Город выезда по коду аэропорта или {@code null}. */
    public static City city(String airport) {
        for (City c : CITIES) if (c.airport().equals(airport)) return c;
        return null;
    }
}
