package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.random.RandomStreams;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Точки CDN — по образцу сети (ИАТА главного аэропорта, город World, 24 в России и 6 за рубежом), но по своей модели
 * зрителей: ожидаемые зрители города = вес страны × доля жителей города в стране (справочник городов кинотеатра) —
 * одинаково во всех профилях. Россия — 24 города с наибольшим числом ожидаемых зрителей, у которых есть аэропорт и
 * координаты; четыре последних открываются внутри окна (сеть растёт). За рубежом — шесть стран по весу, город —
 * самый большой с аэропортом; шестая точка закрыта 30.11.2026. Точка зрителя — ближайшая открытая: зрителям из
 * России — российские, зарубежным — зарубежные. Заложено: вторая в России точка лежит 19.08.2027 19:40–21:10 МСК.
 */
final class Edges {
    static final int RUS_EDGES = 24, FOREIGN_EDGES = 6, GROWING = 4;
    static final LocalDate RUS_FIRST = LocalDate.of(2019, 3, 1), FOREIGN_FIRST = LocalDate.of(2020, 6, 1);
    static final LocalDate GROW_FROM = LocalDate.of(2026, 1, 15);
    static final int GROW_DAYS = 420;
    static final LocalDate FOREIGN_CLOSED = LocalDate.of(2026, 11, 30);
    /** Точка, которая ляжет (номер в России по зрителям, с 1), и когда. */
    static final int DOWN_RANK = 2;
    static final LocalDateTime DOWN_FROM = LocalDateTime.of(2027, 8, 19, 19, 40), DOWN_TO = LocalDateTime.of(2027, 8, 19, 21, 10);

    record Edge(int id, String code, int city, String country, long opened, long closed, int capacity, double[] at,
                boolean domestic) {
        boolean openAt(long t) {
            return t >= opened && t < closed;
        }
    }

    final List<Edge> edges = new ArrayList<>();
    final long downFrom = Versions.msk(DOWN_FROM), downTo = Versions.msk(DOWN_TO);
    final int down;
    private final Geo geo;
    /** Город кинотеатра (индекс) → точки его стороны (Россия или нет) от ближней к дальней. */
    private final int[][] near;
    private final Map<Integer, int[]> nearOther = new HashMap<>();

    Edges(Geo geo, RandomStreams rs) {
        this.geo = geo;
        RandomStreams.Stream grow = rs.stream("player.edges.open");
        int rus = Arrays.asList(Geo.COUNTRIES).indexOf("RUS");
        double[] share = expected(geo);
        // Россия: по ожидаемым зрителям, с аэропортом и координатами (нет таких — тесты: любые)
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < geo.size(); i++) if (geo.country[i] == rus) order.add(i);
        order.sort(Comparator.comparingDouble((Integer i) -> -share[i]).thenComparingInt(i -> geo.city[i]));
        List<Integer> pick = choose(order, RUS_EDGES);
        Map<String, Integer> codes = new HashMap<>();
        for (int k = 0; k < pick.size(); k++) {
            int c = geo.city[pick.get(k)];
            long opened = k >= RUS_EDGES - GROWING
                    ? Versions.msk(GROW_FROM.plusDays(grow.at(c).nextInt(GROW_DAYS)), LocalTime.of(4, 0))
                    : Versions.msk(RUS_FIRST.plusDays(45L * k), LocalTime.of(4, 0));
            add(c, "RUS", opened, Long.MAX_VALUE, k < 2 ? 400 : k < 8 ? 200 : 100, true, codes);
        }
        // за рубежом: страны по весу (затем код), город — самый большой с аэропортом
        List<Integer> countries = new ArrayList<>();
        for (int c = 0; c < Geo.COUNTRIES.length; c++) if (c != rus) countries.add(c);
        countries.sort(Comparator.comparingDouble((Integer c) -> -Geo.COUNTRY_WEIGHTS[c]).thenComparing(c -> Geo.COUNTRIES[c]));
        int k = 0;
        for (int cc : countries) {
            if (k >= FOREIGN_EDGES) break;
            List<Integer> cities = new ArrayList<>();
            for (int i = 0; i < geo.size(); i++) if (geo.country[i] == cc) cities.add(i);
            cities.sort(Comparator.comparingLong((Integer i) -> -geo.population[i]).thenComparingInt(i -> geo.city[i]));
            List<Integer> one = choose(cities, 1);
            if (one.isEmpty()) continue;
            long closed = k == FOREIGN_EDGES - 1 ? Versions.msk(FOREIGN_CLOSED, LocalTime.of(4, 0)) : Long.MAX_VALUE;
            add(geo.city[one.getFirst()], Geo.COUNTRIES[cc], Versions.msk(FOREIGN_FIRST.plusDays(90L * k), LocalTime.of(4, 0)),
                    closed, k < 2 ? 100 : 40, false, codes);
            k++;
        }
        down = DOWN_RANK - 1;
        near = new int[geo.size()][];
        for (int i = 0; i < geo.size(); i++) near[i] = order(geo.coords(geo.city[i]), geo.country[i] == rus);
    }

    /** Ожидаемые зрители города: вес страны × доля жителей города в стране. */
    static double[] expected(Geo geo) {
        double[] pop = new double[Geo.COUNTRIES.length];
        for (int i = 0; i < geo.size(); i++) pop[geo.country[i]] += geo.population[i];
        double[] out = new double[geo.size()];
        for (int i = 0; i < geo.size(); i++) out[i] = Geo.COUNTRY_WEIGHTS[geo.country[i]] * geo.population[i] / pop[geo.country[i]];
        return out;
    }

    /** Первые {@code n} городов с аэропортом и координатами; не хватает — добираются остальные (крошечные входы тестов). */
    private List<Integer> choose(List<Integer> order, int n) {
        List<Integer> out = new ArrayList<>();
        for (int i : order) {
            if (out.size() >= n) break;
            if (geo.airport(geo.city[i]) != null && geo.coords(geo.city[i]) != null) out.add(i);
        }
        for (int i : order) {
            if (out.size() >= n) break;
            if (!out.contains(i)) out.add(i);
        }
        return out;
    }

    private void add(int city, String country, long opened, long closed, int cap, boolean domestic, Map<String, Integer> codes) {
        String a = geo.airport(city);
        String base = a != null ? a : "C" + city;
        int no = codes.merge(base, 1, Integer::sum);
        edges.add(new Edge(edges.size() + 1, base + no, city, country, opened, closed, cap, geo.coords(city), domestic));
    }

    /** Точки стороны от ближней к дальней (нет координат — по номеру). */
    private int[] order(double[] at, boolean domestic) {
        List<Integer> l = new ArrayList<>();
        for (int e = 0; e < edges.size(); e++) if (edges.get(e).domestic() == domestic) l.add(e);
        if (l.isEmpty()) for (int e = 0; e < edges.size(); e++) l.add(e);
        double[] km = new double[edges.size()];
        for (int e : l) {
            double[] p = edges.get(e).at();
            km[e] = at == null || p == null ? 1e9 + e : GeoMath.haversineKm(at[0], at[1], p[0], p[1]);
        }
        l.sort(Comparator.comparingDouble((Integer e) -> km[e]).thenComparingInt(e -> e));
        return l.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Лежит ли точка в момент {@code t} (мс). */
    boolean isDown(int e, long t) {
        return e == down && t >= downFrom && t < downTo;
    }

    /** Ближайшая открытая точка города кинотеатра (индекс) в момент {@code t}; {@code skipDown} — мимо лежащей. */
    int nearest(int cityIdx, long t, boolean skipDown) {
        int[] l = cityIdx >= 0 ? near[cityIdx] : nearOther.computeIfAbsent(-1, x -> order(null, true));
        for (int e : l) {
            if (!edges.get(e).openAt(t)) continue;
            if (skipDown && isDown(e, t)) continue;
            return e;
        }
        for (int e = 0; e < edges.size(); e++) if (edges.get(e).openAt(t) && !(skipDown && isDown(e, t))) return e;
        throw new IllegalStateException("нет открытой точки CDN в " + t);
    }

    /** Расстояние от города кинотеатра до точки, км; нет координат — 500. */
    double km(int cityIdx, int e) {
        double[] a = cityIdx >= 0 ? geo.coords(geo.city[cityIdx]) : null, b = edges.get(e).at();
        return a == null || b == null ? 500 : GeoMath.haversineKm(a[0], a[1], b[0], b[1]);
    }
}
