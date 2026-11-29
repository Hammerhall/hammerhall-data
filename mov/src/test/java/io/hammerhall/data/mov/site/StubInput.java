package io.hammerhall.data.mov.site;

import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Выдуманные фильмы для тестов синтетики — похожие на профиль {@code small} настоящего снимка: 3 561 фильм, рейтинг
 * 8,4–9,9 (медиана 9,5), хронометраж около 113 минут, годы 1940–2026, жанры с долями как в снимке (драма, комедия,
 * боевик…), языки — в основном английский, часть — русский. Названия и имена — выдуманные латиницей и по-русски.
 * Серии — по желанию ({@code series}): тройки самых известных фильмов подряд по месту — одна серия.
 */
final class StubInput {
    private StubInput() {
    }

    static final int MOVIES = 3561, MOVIES_FULL = 356_088;
    private static final double[] RANK_Q = {0, 0.01, 0.05, 0.10, 0.25, 0.50, 0.75, 0.90, 0.99, 1};
    private static final double[] RANK_V = {8.0, 8.4, 8.8, 9.0, 9.1, 9.5, 9.7, 9.8, 9.9, 9.9};
    /** Доля фильмов с жанром (индекс — id жанра) — как в small настоящего снимка. */
    private static final double[] GENRE_SHARE = {0, 0.26, 0, 0.17, 0.10, 0.10, 0.33, 0.16, 0.012, 0.65, 0.08, 0.15, 0.02, 0.06,
            0.08, 0.001, 0.09, 0.07, 0.20, 0.13, 0.004, 0.02, 0.19, 0.08, 0.02};
    private static final String[] SYL = {"ka", "ro", "mi", "ta", "lo", "ve", "sa", "nor", "dal", "ri", "an", "tor", "bel", "ku"};
    private static final String[] RU = {"Тень", "Река", "Город", "Ветер", "Огонь", "Дорога", "Сад", "Остров", "Звезда", "Мост"};

    static SiteInput build(long seed, boolean series) {
        return build(seed, series, MOVIES, MOVIES_FULL);
    }

    private static Flights flights;

    /**
     * Выдуманные рейсы авиа: Шереметьево ↔ каждый город выездов плана съёмок (кроме городов поездом) раз в сутки в обе
     * стороны — туда в 09:00, обратно в 16:00 по Москве — за окно и чуть дальше.
     */
    static synchronized Flights flights() {
        if (flights != null) return flights;
        List<Flights.Flight> out = new ArrayList<>();
        long id = 0;
        for (LocalDate d = LocalDate.of(2025, 10, 1); d.isBefore(LocalDate.of(2027, 9, 10)); d = d.plusDays(1)) {
            long mid = SiteRules.mskMidnight(d);
            for (io.hammerhall.data.core.world.Productions.City c : io.hammerhall.data.core.world.Productions.CITIES) {
                if (c.byTrain()) continue;
                out.add(new Flights.Flight(++id, "SVO", c.airport(), mid + 9 * 3600L, mid + 11 * 3600L));
                out.add(new Flights.Flight(++id, c.airport(), "SVO", mid + 16 * 3600L, mid + 18 * 3600L));
            }
        }
        flights = new Flights(out);
        return flights;
    }

    /**
     * Выдуманные коды магазина «Кременъ» — похожие на {@code full} выпуска: {@code n} кодов за окно (приставки ≈ 20 %,
     * карты ≈ 31 %, коды акции ≈ 49 % — в ноябре — январе), погашено ≈ 3 %; покупатели — пол, год рождения 1950–2005,
     * город — российский город справочника кинотеатра, ≈ 3 % — организации; покупатель с кодами — у ≈ 10 % по два кода.
     */
    static StoreCodes codes(long seed, int n) {
        Rng r = new Rng(seed);
        Cities cities = Cities.load();
        List<Integer> ru = new ArrayList<>();
        for (int i = 0; i < cities.size(); i++) if (SiteRules.COUNTRIES[cities.country[i]].equals("RUS")) ru.add(cities.id[i]);
        long from = SiteRules.mskMidnight(LocalDate.of(2025, 10, 1)), to = SiteRules.mskMidnight(LocalDate.of(2027, 8, 31));
        List<long[]> when = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double k = r.nextDouble();
            byte kind = k < 0.20 ? StoreCodes.BOX : k < 0.51 ? StoreCodes.GIFT_CARD : StoreCodes.PROMO_GIFT;
            long t;
            if (kind == StoreCodes.PROMO_GIFT) {
                LocalDate d = r.chance(0.5) ? LocalDate.of(2025, 11, 10) : LocalDate.of(2026, 11, 10);
                t = SiteRules.mskMidnight(d) + (long) (r.nextDouble() * 70 * SiteRules.DAY);
            } else {
                t = from + (long) (r.nextDouble() * (to - from));
            }
            when.add(new long[]{t, kind, i});
        }
        when.sort((x, y) -> Long.compare(x[0], y[0]));
        Set<String> seen = new HashSet<>();
        List<StoreCodes.Code> out = new ArrayList<>();
        int customer = 0;
        byte g = 0;
        short year = 1980;
        int city = ru.getFirst();
        boolean b2b = false;
        for (int i = 0; i < n; i++) {
            long[] w = when.get(i);
            byte kind = (byte) w[1];
            if (i == 0 || !r.chance(0.10)) {
                customer = 1 + r.nextInt(2_000_000);
                g = (byte) (r.chance(0.5) ? 1 : 0);
                year = (short) r.between(1950, 2005);
                city = ru.get(r.nextInt(ru.size()));
                b2b = r.chance(0.03);
            }
            int months = switch (kind) {
                case StoreCodes.BOX -> r.chance(0.2) ? 12 : 3;
                case StoreCodes.GIFT_CARD -> new int[]{3, 6, 12}[r.nextInt(3)];
                default -> 3;
            };
            String code;
            do {
                code = Activations.random(r);
            } while (!seen.add(code));
            long cancelled = r.chance(0.03) ? w[0] + (long) ((1 + r.nextDouble() * 20) * SiteRules.DAY) : -1;
            out.add(new StoreCodes.Code(i + 1, code, 1000 + i, customer, kind, months, w[0], w[0] + 365 * SiteRules.DAY, cancelled,
                    g, year, b2b, city, r.chance(0.8)));
        }
        return new StoreCodes(out);
    }

    static SiteInput build(long seed, boolean series, int n, int moviesFull) {
        Rng r = new Rng(seed);
        List<double[]> raw = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double q = r.nextDouble();
            int k = 1;
            while (k < RANK_Q.length - 1 && q > RANK_Q[k]) k++;
            double v = RANK_V[k - 1] + (RANK_V[k] - RANK_V[k - 1]) * (q - RANK_Q[k - 1]) / (RANK_Q[k] - RANK_Q[k - 1]);
            raw.add(new double[]{Math.round(v * 10) / 10.0, v + 0.6 * r.gaussian()});
        }
        Integer[] ord = new Integer[n];
        for (int i = 0; i < n; i++) ord[i] = i;
        Arrays.sort(ord, (a, b) -> Double.compare(raw.get(b)[1], raw.get(a)[1]));
        int[] place = new int[n];
        for (int i = 0; i < n; i++) place[ord[i]] = i;
        List<SiteInput.Movie> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int id = 1000 + i * 7;
            String title = cap(SYL[r.nextInt(SYL.length)] + SYL[r.nextInt(SYL.length)]) + " " + cap(SYL[r.nextInt(SYL.length)] + SYL[r.nextInt(SYL.length)]);
            String ru = r.chance(0.98) ? RU[r.nextInt(RU.length)] + " " + (i + 1) : null;
            int year = Math.min(2026, Math.max(1925, (int) Math.round(2000 + 22 * r.gaussian())));
            LocalDate rel = r.chance(0.8) ? LocalDate.of(year, 1 + r.nextInt(12), 1 + r.nextInt(28)) : null;
            Integer runtime = r.chance(0.998) ? Math.max(20, (int) Math.round(113 + 25 * r.gaussian())) : null;
            TreeSet<Integer> g = new TreeSet<>();
            for (int x = 1; x < GENRE_SHARE.length; x++) if (r.chance(GENRE_SHARE[x])) g.add(x);
            if (runtime != null && runtime <= 40) g.add(20);
            int[] gs = g.stream().mapToInt(Integer::intValue).toArray();
            boolean ruLang = r.chance(0.05);
            List<String> langs = ruLang ? List.of("ru") : List.of(r.chance(0.8) ? "en" : "fr");
            List<String> countries = ruLang ? List.of("RUS") : List.of(r.chance(0.7) ? "USA" : "FRA");
            int dir = 50_000 + r.nextInt(n / 2);
            // серии — у самых известных (по три фильма подряд по месту): чаще в каталоге и в просмотрах
            Integer sId = null, sNo = null;
            if (series && place[i] < 900) {
                sId = place[i] / 3 + 1;
                sNo = place[i] % 3 + 1;
            }
            out.add(new SiteInput.Movie(id, title, ru, year, rel, runtime, raw.get(i)[0], place[i], gs, langs, countries,
                    new int[]{dir}, List.of("Режиссёр " + (dir % 997)), List.of("Актёр " + r.nextInt(5000), "Актриса " + r.nextInt(5000)),
                    sId, sNo, new int[0]));
        }
        return new SiteInput(List.copyOf(out), moviesFull);
    }

    private static String cap(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
