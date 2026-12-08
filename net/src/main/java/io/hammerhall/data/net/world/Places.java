package io.hammerhall.data.net.world;

import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.net.NetInputs;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Площадки: три ЦОДа в России (Москва ×2, Санкт-Петербург), ≈ 24 точки CDN в России (города с наибольшим числом
 * зрителей и покупателей, хотя бы одна на федеральный округ), ≈ 6 за рубежом (страны зрителей по весу), 3 точки
 * внешнего опроса. Код — ИАТА главного аэропорта города; город — World. Выбор — из полных входов, одинаков во всех
 * профилях.
 */
public final class Places {
    private Places() {
    }

    public record Site(int id, String code, String kind, long cityId, String airport, String country, String serves,
                       LocalDate opened, LocalDate closed, String uplink, int capacityGbps, String publicPrefix,
                       String internalPrefix, int internalOctet, double lat, double lon, String tz) {
        public boolean dc() {
            return kind.equals("dc");
        }

        public boolean pop() {
            return kind.equals("pop");
        }

        public boolean openAt(LocalDate d) {
            return !d.isBefore(opened) && (closed == null || d.isBefore(closed));
        }
    }

    public static final int RUS_POPS = 24;
    public static final int FOREIGN_POPS = 6;
    static final LocalDate LONG_AGO = LocalDate.of(2022, 4, 1);

    /** Вес города World для точки: просмотры Movie и заказы «Кременъ» (по городу заказа). */
    static Map<Long, double[]> weights(NetInputs.Loaded in) {
        Map<Long, double[]> w = new HashMap<>();
        for (int i = 0; i < in.views; i++) {
            long c = in.userCity[in.viewUser[i]];
            if (c != 0) w.computeIfAbsent(c, k -> new double[2])[0] += 1;
        }
        for (int i = 0; i < in.orders; i++) {
            int sc = in.ordCustomer[i] < in.customerCity.length ? in.customerCity[in.ordCustomer[i]] : 0;
            long c = sc > 0 && sc < in.storeCityWorld.length ? in.storeCityWorld[sc] : 0;
            if (c != 0) w.computeIfAbsent(c, k -> new double[2])[1] += 1;
        }
        return w;
    }

    public static List<Site> build(NetInputs.Loaded in, RandomStreams rs) {
        List<Site> out = new ArrayList<>();
        Map<Long, double[]> w = weights(in);
        double views = 0, orders = 0;
        for (double[] x : w.values()) {
            views += x[0];
            orders += x[1];
        }
        double vk = 1.0 / Math.max(1, views), ok = 1.0 / Math.max(1, orders);
        // ЦОДы
        long moscow = in.airportCity.get("SVO"), spb = in.airportCity.get("LED");
        add(out, in, "SVO1", "dc", moscow, "SVO", "all", LocalDate.of(2019, 3, 1), "private", 400, "192.0.2.0/26", 1);
        add(out, in, "SVO2", "dc", moscow, "SVO", "all", LocalDate.of(2021, 5, 1), "private", 400, "192.0.2.64/26", 2);
        add(out, in, "LED1", "dc", spb, "LED", "all", LocalDate.of(2020, 8, 1), "private", 200, "192.0.2.128/26", 3);

        // точки в России: города «Кременъ» (у них есть округ и аэропорт), по весу; хотя бы одна на округ
        Map<Long, String> district = new HashMap<>();
        Map<Long, String> airport = new HashMap<>();
        for (int sc = 1; sc < in.storeCityWorld.length; sc++) {
            long c = in.storeCityWorld[sc];
            if (c == 0 || in.storeCityDistrict[sc] == null) continue;
            district.putIfAbsent(c, in.storeCityDistrict[sc]);
            String a = in.cityAirport.get(c);
            if (a != null) airport.putIfAbsent(c, a);
        }
        List<Long> rus = new ArrayList<>(airport.keySet());
        Map<Long, Double> score = new HashMap<>();
        for (long c : rus) {
            double[] x = w.getOrDefault(c, new double[2]);
            score.put(c, x[0] * vk + x[1] * ok);
        }
        rus.sort(Comparator.comparingDouble((Long c) -> -score.get(c)).thenComparingLong(c -> c));
        List<Long> pick = new ArrayList<>();
        Set<String> covered = new HashSet<>();
        for (long c : rus) {
            if (pick.size() >= RUS_POPS - 3) break;
            pick.add(c);
            covered.add(district.get(c));
        }
        for (long c : rus) {
            if (pick.contains(c) || covered.contains(district.get(c))) continue;
            pick.add(c);
            covered.add(district.get(c));
        }
        for (long c : rus) {
            if (pick.size() >= RUS_POPS) break;
            if (!pick.contains(c)) pick.add(c);
        }
        RandomStreams.Stream open = rs.stream("world.sites.open");
        int n = 0;
        for (long c : pick) {
            n++;
            // четыре младшие точки открываются внутри окна — сеть растёт
            LocalDate opened = n > RUS_POPS - 4 ? LocalDate.of(2026, 1, 15).plusDays(open.at(c).nextInt(420)) : LONG_AGO;
            int cap = n <= 2 ? 400 : n <= 8 ? 200 : 100;
            add(out, in, airport.get(c), "pop", c, airport.get(c), "all", opened, n <= 6 ? "ix" : "transit", cap,
                    "198.51.100." + (8 * (n - 1)) + "/29", 10 + n);
        }
        // за рубежом: страны зрителей по весу; город — с наибольшим числом просмотров в стране
        Map<String, Double> byCountry = new HashMap<>();
        Map<String, Long> topCity = new HashMap<>();
        for (Map.Entry<Long, double[]> e : w.entrySet()) {
            NetInputs.City c = in.cities.get(e.getKey());
            if (c == null || c.country().equals("RUS") || e.getValue()[0] == 0) continue;
            byCountry.merge(c.country(), e.getValue()[0], Double::sum);
            Long t = topCity.get(c.country());
            if (t == null || w.get(t)[0] < e.getValue()[0] || (w.get(t)[0] == e.getValue()[0] && e.getKey() < t)) {
                if (in.cityAirport.containsKey(e.getKey())) topCity.put(c.country(), e.getKey());
            }
        }
        List<String> countries = new ArrayList<>(byCountry.keySet());
        countries.removeIf(c -> !topCity.containsKey(c));
        countries.sort(Comparator.comparingDouble((String c) -> -byCountry.get(c)).thenComparing(c -> c));
        int m = 0;
        for (String cc : countries) {
            if (m >= FOREIGN_POPS) break;
            m++;
            long c = topCity.get(cc);
            String a = in.cityAirport.get(c);
            add(out, in, a, "pop", c, a, "video", LONG_AGO, "transit", m <= 2 ? 100 : 40,
                    "198.51.100." + (8 * (RUS_POPS + m - 1)) + "/29", 40 + m);
        }
        // точки опроса: город России за пределами точек (дальний округ) и две страны зрителей без своей точки
        List<Long> probeCities = new ArrayList<>();
        for (long c : rus) {
            if (!pick.contains(c) && "far_east".equals(district.get(c))) {
                probeCities.add(c);
                break;
            }
        }
        for (String cc : countries.subList(Math.min(FOREIGN_POPS, countries.size()), countries.size())) {
            if (probeCities.size() >= 3) break;
            probeCities.add(topCity.get(cc));
        }
        int p = 0;
        for (long c : probeCities) {
            p++;
            String a = in.cityAirport.get(c);
            add(out, in, a + "9", "probe", c, a, "monitoring", LocalDate.of(2023, 6, 1), "transit", 1,
                    "203.0.113." + (16 * (p - 1)) + "/28", 60 + p);
        }
        return out;
    }

    private static void add(List<Site> out, NetInputs.Loaded in, String code, String kind, long city, String airport,
                            String serves, LocalDate opened, String uplink, int cap, String pub, int octet) {
        NetInputs.City c = in.cities.get(city);
        if (c == null) throw new IllegalStateException("площадка " + code + ": нет города " + city + " в World");
        out.add(new Site(out.size() + 1, code, kind, city, airport, c.country(), serves, opened, null, uplink, cap, pub,
                "10." + octet + ".0.0/16", octet, c.lat(), c.lon(), c.timezone()));
    }

    /** Ближайшая открытая точка CDN к координатам (для зрителя: Россия — любая, за рубежом — любая точка). */
    public static Site nearestPop(List<Site> pops, double lat, double lon, LocalDate d) {
        Site best = null;
        double bd = Double.MAX_VALUE;
        for (Site s : pops) {
            if (!s.openAt(d)) continue;
            double km = GeoMath.haversineKm(lat, lon, s.lat(), s.lon());
            if (km < bd) {
                bd = km;
                best = s;
            }
        }
        return best;
    }
}
