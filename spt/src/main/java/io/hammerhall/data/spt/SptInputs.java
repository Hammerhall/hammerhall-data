package io.hammerhall.data.spt;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.world.StoreFans;
import io.hammerhall.data.spt.io.TsvIn;
import io.hammerhall.data.spt.league.Clubs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Входы набора — полные выпуски «Мира», авиа, «Кременъ» и «Кино» (как у банка — у всех профилей). Каждый файл читается
 * один раз: сумма sha256_tsv сверяется с паспортом, из строк берётся только нужное — города клубов и их аэропорты, рейсы
 * между ними, словарь имён и болельщики-клиенты «Кременъ», зрители эфиров с подписками, устройствами и просмотрами кино.
 */
public final class SptInputs {
    /** Вход: имя в паспорте, файл, выпуск, эталон sha256_tsv. */
    public record In(String name, String file, String release, String sha256Tsv) {
        public Dataset.Input input() {
            return new Dataset.Input(name, file, sha256Tsv, null);
        }
    }

    public static final List<In> INPUTS = List.of(
            new In("cities", "cities.tsv.gz", "wld-data-v1", "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f"),
            new In("countries", "countries.tsv.gz", "wld-data-v1", "d1092f7e875d2cc9146b212529e36a242ed770a8bcbf72d7481832682419c1d1"),
            new In("airports", "airports.tsv.gz", "air-data-v1", "97cc510bc0c24e7eb14abf0c44b9f0cae875e4bcec66cf8cf46e2d0eca89aa10"),
            new In("routes", "routes.tsv.gz", "air-data-v1", "68aacb81d848f833998af876eb3cc0069e41dc7bb38ed400d29180894b0b9d14"),
            new In("flights", "flights.tsv.gz", "air-data-v1", "4c1bf9ffb08e5cb85e1637cbbed0f5e88bb5d96873bb3818a8b8c68b54a4ba28"),
            new In("store_cities", "cities.tsv.gz", "sto-data-v1", "d8bbfdf8b08a6df360922c55698e2789835b71f2d1da81c967c9ccd3a8931cee"),
            new In("store_customers", "customers.tsv.gz", "sto-data-v1", "680921a43b98a29438a28654af497342fd557b8321df709656409c970c64eaa5"),
            new In("movie_users", "users.tsv.gz", "mov-data-v1", "db960fbae57790607294fc8cef64ad104acdee4147ac375d7181066b7fe69517"),
            new In("movie_subscriptions", "subscriptions.tsv.gz", "mov-data-v1", "6756b19451603c5503dfe064683fe914fd638537097c953022b3b9d39e1dda0d"),
            new In("movie_devices", "devices.tsv.gz", "mov-data-v1", "f1f811e549803cd199211fc859cf6beb0d4967de17dee5cf2bdcbcb7a85e934d"),
            new In("movie_plans", "plans.tsv.gz", "mov-data-v1", "9a509499589962b1422f8ae3bb116a3a08185edf6d436fd7346b18df1f4aa7ce"),
            new In("movie_views", "views.tsv.gz", "mov-data-v1", "45610fc8315f0270f90af016c66e2b00dfc96423b7743cc5e4cc90031fc55a69"));

    /** Доля пользователей «Свартальвхейма», смотрящих футбол (во всём мире набора; профиль отбирает из них по хешу). */
    public static final double VIEWER_SHARE = 0.20;

    // ---------------------------------------------------------------- разобранное

    /** Город «Мира». */
    public record City(int id, String name, String nameRu, String country, int population, double lat, double lon,
                       String zone) {
    }

    /** Аэропорт авиа: код, город «Мира», пояс. */
    public record Airport(String code, int cityId, String zone, String country) {
    }

    /** Рейс авиа между аэропортами городов клубов. */
    public record Flight(int id, String from, String to, long schedDep, long schedArr, long actDep, long actArr,
                         boolean cancelled) {
        /** Вылет: фактический, если есть, иначе по расписанию. */
        public long departs() {
            return actDep > 0 ? actDep : schedDep;
        }

        public long arrives() {
            return actArr > 0 ? actArr : schedArr;
        }
    }

    /** Город клуба: город «Кременъ», его аэропорт, город «Мира» и все аэропорты этого города. */
    public record ClubCity(String nameRu, int storeCityId, String mainAirport, City world, List<String> airports) {
    }

    /** Клиент «Кременъ» — болельщик (тот же человек). */
    public record StorePerson(long customerId, String firstName, String lastName, String sex, int birthYear,
                              int cityId, long registeredAt) {
    }

    /** Пользователь «Свартальвхейма», смотрящий футбол. */
    public record Viewer(int id, String sex, int birthYear, int cityId, long registeredAt, long deletedAt) {
    }

    /** Тариф: потоков одновременно, наибольшее качество. */
    public record Plan(int id, String code, int maxStreams, String maxQuality) {
    }

    /** Подписка: доступ [начало, конец). */
    public record Sub(int id, int userId, int planId, long startedAt, long endsAt) {
    }

    /** Устройство пользователя. */
    public record Device(int id, int userId, String kind, long firstSeen, long lastSeen) {
    }

    /** Просмотр кино: [начало, конец). */
    public record MovView(int userId, int deviceId, long start, long end) {
    }

    public static final class Loaded {
        public final Map<Integer, City> cities = new HashMap<>();
        public final Set<String> countries = new HashSet<>();
        /** Российские города от 50 тыс. жителей (для переезда болельщика) — по id. */
        public final List<City> ruCities = new ArrayList<>();
        public final Map<String, Airport> airports = new HashMap<>();
        public final Map<String, ClubCity> clubCities = new LinkedHashMap<>();
        public final List<Flight> flights = new ArrayList<>();
        public final Map<String, TreeMap<String, Integer>> firstNames = new HashMap<>();
        public final Map<String, TreeMap<String, Integer>> lastNames = new HashMap<>();
        public final List<StorePerson> storeFans = new ArrayList<>();
        public final Map<Integer, Plan> plans = new TreeMap<>();
        public final List<Viewer> viewers = new ArrayList<>();
        public final Map<Integer, List<Sub>> subs = new HashMap<>();
        public final Map<Integer, List<Device>> devices = new HashMap<>();
        public final Map<Integer, List<MovView>> views = new HashMap<>();
        public long storeCustomersInClubCities;
        public List<Map<String, Object>> manifest;
    }

    private static Config lastConfig;
    private static Loaded last;

    private SptInputs() {
    }

    /** {@link Dataset#readInputs}: разбор и сверка; итог запоминается для модулей. */
    public static synchronized List<Map<String, Object>> verify(Config cfg, boolean strict) throws IOException {
        Loaded l = parse(cfg, strict);
        lastConfig = cfg;
        last = l;
        return l.manifest;
    }

    /** Разобранные входы этого прогона (если {@link #verify} не звали — разобрать сейчас, расхождения — предупреждением). */
    public static synchronized Loaded load(Config cfg) throws IOException {
        if (last != null && cfg.equals(lastConfig)) return last;
        verify(cfg, false);
        return last;
    }

    private static Loaded parse(Config cfg, boolean strict) throws IOException {
        Loaded l = new Loaded();
        Map<String, TsvIn.Result> got = new HashMap<>();
        got.put("countries", TsvIn.read(cfg.input("countries"), r -> l.countries.add(r.get("code"))));
        got.put("cities", TsvIn.read(cfg.input("cities"), r -> {
            City c = new City(r.getInt("id"), r.get("name"), r.isNull("name_ru") ? r.get("name") : r.get("name_ru"),
                    r.get("country_code"), r.getInt("population"), Double.parseDouble(r.get("latitude")),
                    Double.parseDouble(r.get("longitude")), r.isNull("timezone") ? "UTC" : r.get("timezone"));
            l.cities.put(c.id(), c);
            if (c.country().equals("RUS") && c.population() >= 50_000 && !r.isNull("name_ru")) l.ruCities.add(c);
        }));
        l.ruCities.sort(Comparator.comparingInt(City::id));
        got.put("airports", TsvIn.read(cfg.input("airports"), r -> {
            if (r.isNull("city_id")) return;
            l.airports.put(r.get("airport_code"), new Airport(r.get("airport_code"), r.getInt("city_id"), r.get("timezone"),
                    r.get("country_code")));
        }));
        // города клубов: город «Кременъ» → его аэропорт → город «Мира» → все аэропорты этого города
        Set<String> wanted = new HashSet<>(Clubs.cities());
        Map<Integer, String> storeCityName = new HashMap<>();
        got.put("store_cities", TsvIn.read(cfg.input("store_cities"), r -> {
            String name = r.get("name_ru");
            storeCityName.put(r.getInt("id"), name);
            if (!wanted.contains(name)) return;
            Airport a = l.airports.get(r.get("airport_code"));
            if (a == null) throw new IllegalStateException("город клуба " + name + ": аэропорта " + r.get("airport_code") + " нет в «Мире»");
            l.clubCities.put(name, new ClubCity(name, r.getInt("id"), a.code(), l.cities.get(a.cityId()), new ArrayList<>()));
        }));
        for (String c : wanted) if (!l.clubCities.containsKey(c)) throw new IllegalStateException("нет города клуба " + c);
        Map<String, String> airportClubCity = new HashMap<>();
        for (Airport a : new TreeMap<>(l.airports).values()) {
            for (ClubCity cc : l.clubCities.values()) {
                if (cc.world().id() == a.cityId()) {
                    cc.airports().add(a.code());
                    airportClubCity.put(a.code(), cc.nameRu());
                }
            }
        }
        // маршруты → рейсы между аэропортами городов клубов
        Map<String, List<long[]>> routeVersions = new HashMap<>();
        Map<String, String[]> routeEnds = new HashMap<>();
        got.put("routes", TsvIn.read(cfg.input("routes"), r -> {
            String dep = r.get("departure_airport"), arr = r.get("arrival_airport");
            if (!airportClubCity.containsKey(dep) || !airportClubCity.containsKey(arr)) return;
            String key = r.get("route_no") + "|" + r.get("valid_from");
            routeVersions.computeIfAbsent(r.get("route_no"), k -> new ArrayList<>())
                    .add(new long[]{r.getLong("valid_from"), r.getLong("valid_to")});
            routeEnds.put(key, new String[]{dep, arr});
        }));
        got.put("flights", TsvIn.read(cfg.input("flights"), r -> {
            List<long[]> vs = routeVersions.get(r.get("route_no"));
            if (vs == null) return;
            long dep = r.getLong("scheduled_departure");
            for (long[] v : vs) {
                if (dep >= v[0] && dep < v[1]) {
                    String[] ends = routeEnds.get(r.get("route_no") + "|" + v[0]);
                    l.flights.add(new Flight(r.getInt("flight_id"), ends[0], ends[1], dep, r.getLong("scheduled_arrival"),
                            r.isNull("actual_departure") ? 0 : r.getLong("actual_departure"),
                            r.isNull("actual_arrival") ? 0 : r.getLong("actual_arrival"),
                            r.get("status").equals("Cancelled")));
                    return;
                }
            }
        }));
        l.flights.sort(Comparator.comparingLong(Flight::schedDep).thenComparingInt(Flight::id));

        // клиенты «Кременъ»: словарь имён (все люди) и болельщики — по общему правилу core.world.StoreFans
        // (город клуба, не юрлицо)
        Map<Integer, Integer> clubStoreCityWorld = new HashMap<>();
        for (ClubCity cc : l.clubCities.values()) clubStoreCityWorld.put(cc.storeCityId(), cc.world().id());
        got.put("store_customers", TsvIn.read(cfg.input("store_customers"), r -> {
            if ("t".equals(r.get("is_b2b"))) return;
            String sex = r.get("gender");
            l.firstNames.computeIfAbsent(sex, k -> new TreeMap<>()).merge(r.get("first_name"), 1, Integer::sum);
            l.lastNames.computeIfAbsent(sex, k -> new TreeMap<>()).merge(r.get("last_name"), 1, Integer::sum);
            Integer world = clubStoreCityWorld.get(r.getInt("city_id"));
            if (world == null) return;
            l.storeCustomersInClubCities++;
            long id = r.getLong("id");
            if (!StoreFans.isFan(id)) return;
            l.storeFans.add(new StorePerson(id, r.get("first_name"), r.get("last_name"), sex, r.getInt("birth_year"),
                    world, r.getLong("registered_at")));
        }));

        // «Кино»: тарифы, зрители футбола (по хешу id), их подписки, устройства и просмотры в окне
        got.put("movie_plans", TsvIn.read(cfg.input("movie_plans"), r -> l.plans.put(r.getInt("id"),
                new Plan(r.getInt("id"), r.get("code"), r.getInt("max_streams"), r.get("max_quality")))));
        RandomStreams.Stream pick = new RandomStreams(cfg.seed()).stream("spt.viewers.pick");
        Set<Integer> viewerIds = new HashSet<>();
        got.put("movie_users", TsvIn.read(cfg.input("movie_users"), r -> {
            int id = r.getInt("id");
            if (pick.unit(id) >= VIEWER_SHARE) return;
            viewerIds.add(id);
            l.viewers.add(new Viewer(id, r.get("gender").equals("F") ? "f" : "m", r.getInt("birth_year"),
                    r.getInt("city_id"), r.getLong("registered_at"), r.isNull("deleted_at") ? 0 : r.getLong("deleted_at")));
        }));
        got.put("movie_subscriptions", TsvIn.read(cfg.input("movie_subscriptions"), r -> {
            int u = r.getInt("user_id");
            if (!viewerIds.contains(u)) return;
            l.subs.computeIfAbsent(u, k -> new ArrayList<>()).add(new Sub(r.getInt("id"), u, r.getInt("plan_id"),
                    r.getLong("started_at"), r.getLong("ends_at")));
        }));
        got.put("movie_devices", TsvIn.read(cfg.input("movie_devices"), r -> {
            int u = r.getInt("user_id");
            if (!viewerIds.contains(u)) return;
            l.devices.computeIfAbsent(u, k -> new ArrayList<>()).add(new Device(r.getInt("id"), u, r.get("kind"),
                    r.getLong("first_seen_at"), r.getLong("last_seen_at")));
        }));
        got.put("movie_views", TsvIn.read(cfg.input("movie_views"), r -> {
            int u = r.getInt("user_id");
            if (!viewerIds.contains(u)) return;
            long s = r.getLong("started_at");
            l.views.computeIfAbsent(u, k -> new ArrayList<>()).add(new MovView(u, r.getInt("device_id"), s,
                    s + 60L * Math.max(1, r.getInt("watched_min"))));
        }));

        List<Map<String, Object>> out = new ArrayList<>();
        for (In in : INPUTS) {
            TsvIn.Result r = got.get(in.name());
            if (r == null) throw new IllegalStateException("вход " + in.name() + " не прочитан");
            if (!r.sha256Tsv().equals(in.sha256Tsv())) {
                String msg = in.name() + " (" + cfg.input(in.name()) + "): sha256_tsv " + r.sha256Tsv() + ", в паспорте "
                        + in.sha256Tsv();
                if (strict) throw new IllegalStateException(msg);
                System.out.println("ВНИМАНИЕ: " + msg);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", in.file());
            m.put("input", in.name());
            m.put("release", in.release());
            m.put("rows", r.rows());
            m.put("sha256_tsv", r.sha256Tsv());
            out.add(m);
        }
        l.manifest = out;
        return l;
    }
}
