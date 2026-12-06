package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.SptInputs;
import io.hammerhall.data.spt.league.League.Club;
import io.hammerhall.data.spt.league.League.Match;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Выезды команд: гости (на нейтральном поле — обе команды) едут из своего города в город стадиона и обратно. До
 * {@link #BUS_KM} км — автобусом, до {@link #TRAIN_KM} — поездом, дальше «Асгард» летит чартером, «Мидгард» — прямым
 * рейсом авиа (из аэропорта своего города в аэропорт города матча: вылет за 8–72 часа, прилёт — не позже чем за 4
 * часа до начала; обратно — вылет через 2,5–60 часов после конца); нет прямого — с пересадкой в Москве (две строки),
 * нет и такого — тоже чартером. Только с начала окна
 * (раньше у авиа рейсов нет) и до «сейчас».
 */
public final class Trips {
    public static final int BUS_KM = 450, TRAIN_KM = 750;

    private Trips() {
    }

    static void compute(League L, SptInputs.Loaded in, RandomStreams rs, Period period) {
        Map<String, String> airportCity = new HashMap<>();
        for (SptInputs.ClubCity cc : in.clubCities.values()) for (String a : cc.airports()) airportCity.put(a, cc.nameRu());
        // рейсы по паре городов — по вылету
        Map<String, List<SptInputs.Flight>> byPair = new HashMap<>();
        for (SptInputs.Flight f : in.flights) {
            if (f.cancelled()) continue;
            String a = airportCity.get(f.from()), b = airportCity.get(f.to());
            if (a == null || b == null || a.equals(b)) continue;
            byPair.computeIfAbsent(a + "|" + b, k -> new ArrayList<>()).add(f);
        }
        long from = period.startEpoch(), now = period.nowEpoch();
        RandomStreams.Stream st = rs.stream("spt.league.trips");
        for (Match m : L.matches) {
            if (!m.played() || m.startedAt < from) continue;
            List<Club> travel = new ArrayList<>();
            if (m.neutral) travel.add(m.home);
            travel.add(m.away);
            for (Club c : travel) {
                String home = c.city.nameRu(), there = cityOf(in, m.stadium);
                if (home.equals(there)) continue;
                Rng r = st.at(m.key, c.id);
                double km = GeoMath.haversineKm(c.city.world().lat(), c.city.world().lon(), m.stadium.lat, m.stadium.lon);
                boolean top = divisionOf(L, c, m) == 'A';
                int people = 32 + r.nextInt(13);
                long ko = m.startedAt, endAt = m.endedAt;
                for (String dir : new String[]{"out", "back"}) {
                    League.Trip t = new League.Trip();
                    t.match = m;
                    t.club = c;
                    t.direction = dir;
                    t.people = people;
                    boolean out = dir.equals("out");
                    t.fromCity = out ? c.city.world().id() : m.stadium.city.id();
                    t.toCity = out ? m.stadium.city.id() : c.city.world().id();
                    List<SptInputs.Flight> legs = null;
                    if (km >= TRAIN_KM && !top) {
                        String a = out ? home : there, b = out ? there : home;
                        legs = out ? outbound(byPair, a, b, ko, r) : inbound(byPair, a, b, endAt, r);
                    }
                    if (legs != null) {
                        // рейс авиа; с пересадкой в Москве — строка на каждый рейс; цепочка — целиком в окне или никак
                        boolean inside = true;
                        for (SptInputs.Flight f : legs) if (f.departs() < from || f.departs() >= now) inside = false;
                        if (!inside) continue;
                        for (SptInputs.Flight f : legs) {
                            League.Trip leg = new League.Trip();
                            leg.match = m;
                            leg.club = c;
                            leg.direction = dir;
                            leg.people = people;
                            leg.mode = "flight";
                            leg.flightId = f.id();
                            leg.fromCity = in.airports.get(f.from()).cityId();
                            leg.toCity = in.airports.get(f.to()).cityId();
                            leg.departs = f.departs();
                            leg.arrives = f.arrives();
                            L.trips.add(leg);
                        }
                        continue;
                    } else if (km < BUS_KM) {
                        t.mode = "bus";
                        long dur = (long) (km / 70.0 * 3600) + 1800;
                        t.departs = out ? ko - dur - 3 * 3600 - r.nextInt(3 * 3600) - (r.chance(0.6) ? 86_400 : 0)
                                : endAt + 3600 + r.nextInt(2 * 3600);
                        t.arrives = t.departs + dur;
                    } else if (km < TRAIN_KM) {
                        t.mode = "train";
                        long dur = (long) (km / 90.0 * 3600) + 1200;
                        t.departs = out ? ko - 86_400 - dur - r.nextInt(6 * 3600) : endAt + 2 * 3600 + r.nextInt(14 * 3600);
                        t.arrives = t.departs + dur;
                    } else {
                        t.mode = "charter";
                        long dur = (long) (km / 750.0 * 3600) + 2400;
                        t.departs = out ? ko - 86_400 - dur - r.nextInt(8 * 3600) + 3 * 3600 : endAt + 2 * 3600 + r.nextInt(4 * 3600);
                        if (out && t.departs + dur > ko - 4 * 3600) t.departs = ko - 4 * 3600 - dur - r.nextInt(3600);
                        t.arrives = t.departs + dur;
                    }
                    t.departs = t.departs / 60 * 60;
                    t.arrives = t.arrives / 60 * 60;
                    if (t.departs < from || t.departs >= now) continue;
                    L.trips.add(t);
                }
            }
        }
        L.trips.sort(Comparator.comparingLong((League.Trip t) -> t.departs).thenComparingInt(t -> t.match.id)
                .thenComparingInt(t -> t.club.id).thenComparing(t -> t.direction));
        for (int i = 0; i < L.trips.size(); i++) L.trips.get(i).id = i + 1;
    }

    /** Город клуба, где стоит стадион (по городу «Мира»). */
    static String cityOf(SptInputs.Loaded in, League.Stadium s) {
        for (SptInputs.ClubCity cc : in.clubCities.values()) if (cc.world().id() == s.city.id()) return cc.nameRu();
        return "";
    }

    /** Дивизион клуба в сезоне матча. */
    static char divisionOf(League L, Club c, Match m) {
        for (League.Season s : L.seasons) {
            if (s.year == m.season().year && s.league() && s.clubs.contains(c)) return s.comp.code.equals("asgard") ? 'A' : 'M';
        }
        return 'M';
    }

    static final String HUB = "Москва";

    /**
     * Туда: прямой рейс — вылет за 8–72 часа до начала, прилёт не позже чем за 4 часа (из подходящих — случайный); нет
     * прямого — с пересадкой в Москве (1,5–30 часов между рейсами).
     */
    static List<SptInputs.Flight> outbound(Map<String, List<SptInputs.Flight>> byPair, String a, String b, long ko, Rng r) {
        List<SptInputs.Flight> ok = new ArrayList<>();
        for (SptInputs.Flight f : byPair.getOrDefault(a + "|" + b, List.of())) {
            if (f.departs() >= ko - 72 * 3600 && f.departs() <= ko - 8 * 3600 && f.arrives() <= ko - 4 * 3600) ok.add(f);
        }
        if (!ok.isEmpty()) return List.of(ok.get(r.nextInt(ok.size())));
        if (a.equals(HUB) || b.equals(HUB)) return null;
        for (SptInputs.Flight f2 : byPair.getOrDefault(HUB + "|" + b, List.of())) {
            if (f2.departs() < ko - 72 * 3600 || f2.departs() > ko - 8 * 3600 || f2.arrives() > ko - 4 * 3600) continue;
            SptInputs.Flight best = null;
            for (SptInputs.Flight f1 : byPair.getOrDefault(a + "|" + HUB, List.of())) {
                if (f1.departs() < ko - 96 * 3600) continue;
                if (f1.arrives() + 5400 <= f2.departs() && f1.arrives() + 30 * 3600 >= f2.departs()) best = f1;
            }
            if (best != null) return List.of(best, f2);
        }
        return null;
    }

    /** Обратно: первый прямой рейс через 2,5–60 часов после конца матча, иначе — с пересадкой в Москве. */
    static List<SptInputs.Flight> inbound(Map<String, List<SptInputs.Flight>> byPair, String a, String b, long end, Rng r) {
        for (SptInputs.Flight f : byPair.getOrDefault(a + "|" + b, List.of())) {
            if (f.departs() >= end + 9000 && f.departs() <= end + 60 * 3600) return List.of(f);
        }
        if (a.equals(HUB) || b.equals(HUB)) return null;
        for (SptInputs.Flight f1 : byPair.getOrDefault(a + "|" + HUB, List.of())) {
            if (f1.departs() < end + 9000 || f1.departs() > end + 60 * 3600) continue;
            for (SptInputs.Flight f2 : byPair.getOrDefault(HUB + "|" + b, List.of())) {
                if (f2.departs() >= f1.arrives() + 5400 && f2.departs() <= f1.arrives() + 30 * 3600) return List.of(f1, f2);
            }
        }
        return null;
    }
}
