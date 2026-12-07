package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.io.TsvIn;
import io.hammerhall.data.bnk.model.Linked;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.world.StoreFans;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;

/**
 * Входы набора — полные выпуски «Мира», авиа, «Кременъ», Movie, игры «Вигрид» и лиги «Девять миров». Каждый файл
 * читается один раз: сумма sha256_tsv сверяется с паспортом, а из строк берётся только нужное людям банка — сначала
 * выбор людей по хешу ключа (доля × масштаб профиля), потом заказы и платежи только выбранных. Покупки игры — у учётных
 * записей, привязанных к зрителям банка (тот же человек); заказы билетов — у болельщиков, которые по общему правилу
 * {@link StoreFans} — клиенты «Кременъ» в банке. Итог разбора — {@link Loaded}: его берёт модуль {@code people}
 * ({@link #load}).
 */
public final class BankInputs {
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
            new In("bookings", "bookings.tsv.gz", "air-data-v1", "fb814eb92f4bdbfa250147fbcd3ea8a71dea2ffdf45a9d5eb8e1fc6ba2f62da4"),
            new In("store_cities", "cities.tsv.gz", "sto-data-v1", "d8bbfdf8b08a6df360922c55698e2789835b71f2d1da81c967c9ccd3a8931cee"),
            new In("store_customers", "customers.tsv.gz", "sto-data-v1", "680921a43b98a29438a28654af497342fd557b8321df709656409c970c64eaa5"),
            new In("store_orders", "orders.tsv.gz", "sto-data-v1", "aba4aa7e78657a31e9f94e99f2931313364bab5c5d482d5682686f2323afaf38"),
            new In("store_payments", "payments.tsv.gz", "sto-data-v1", "44d827ea417c44fef0d4fdd92340ea85d820d6e830ba904aed03412fe9437820"),
            new In("store_codes", "activation_codes.tsv.gz", "sto-data-v1", "1cf20144df1e7dd11598ad5e336822f64b04258b789571692d7103ef689dd6e5"),
            new In("movie_users", "users.tsv.gz", "mov-data-v1", "8dcfbeb7dc791ec5a13b52624d02ca2d8066926172f2efa396c9f952ba9d3339"),
            new In("movie_payments", "payments.tsv.gz", "mov-data-v1", "5bdcc0e3b72afd4ac1a029678be464c9a168641557eea2630a40b93302754f40"),
            new In("movie_activations", "activations.tsv.gz", "mov-data-v1", "8f9c37e01dde0556366f7ab98c6a945bfea5e24bd8657eb2a5f3e5df3b1825ee"),
            new In("game_links", "account_links.tsv.gz", "gam-data-v1", "224522358176fde3dd42a26270196b3b224a8f1bd34d5277b5094fa99ac90cfa"),
            new In("game_purchases", "purchases.tsv.gz", "gam-data-v1", "a7a4c9e7b56e1cce64ab200e0918d2d71fde1a13d461737bf728bd00695a7965"),
            new In("sport_clubs", "clubs.tsv.gz", "spt-data-v1", "9fc6a8c0493013dc75c0cea3bbc6b3a1710f524b5ef29e1f6be97e72f0666cdd"),
            new In("sport_matches", "matches.tsv.gz", "spt-data-v1", "13d7ed98979b581f50e0157602c7f89861a5c3278529cac687af0a7e9a25366f"),
            new In("sport_fans", "fans.tsv.gz", "spt-data-v1", "a155d7600682e56c91a283aaa1e99e7affb6aa0cf3149f1488fe25dcf83543de"),
            new In("sport_orders", "ticket_orders.tsv.gz", "spt-data-v1", "1e33d5a0c94a9d8646777593d130f06c1d1c0fe955b25152c1a70208f2d2d76d"),
            new In("sport_season_tickets", "season_tickets.tsv.gz", "spt-data-v1", "7f24fba35eab63eb03b787f158890399b7d878dfed1fc60f427b75fc5d567aac"));

    // ---------------------------------------------------------------- доли выбора (full; × масштаб профиля)

    /** Доля клиентов «Кременъ» — клиенты «Драупнира». */
    public static final double STORE_SHARE = 0.065;
    /** Доля зрителей Movie (не совпавших с покупателем кода) — клиенты «Драупнира». */
    public static final double MOVIE_SHARE = 0.08;
    /** Первых пассажиров броней с документом RUS — клиентов «Драупнира» (full). */
    public static final int AIR_HOME_FULL = 14_000;
    /** Первых пассажиров броней с документом страны банка — клиентов каждого иностранного банка (full). */
    public static final int AIR_FOREIGN_FULL = 6_000;
    /** Страны банков набора (alpha-3) — для отбора пассажиров. */
    public static final Set<String> BANK_COUNTRIES = Set.of("RUS", "USA", "GBR", "DEU", "FRA", "ITA", "ESP", "BRA",
            "CHN", "IND", "JPN", "KOR", "TUR", "ARE");

    // ---------------------------------------------------------------- разобранное

    /** Город «Мира». */
    public record City(long id, String name, String nameRu, String country, long population, String zone) {
    }

    /** Человек «Кременъ», выбранный в банк. */
    public record StorePerson(long customerId, String firstName, String lastName, String sex, int birthYear,
                              long registeredAt, long cityId) {
    }

    /**
     * Зритель Movie, выбранный в банк; {@code customerId} — покупатель кода, если это тот же человек (тогда зритель —
     * часть клиента «Кременъ»).
     */
    public record MoviePerson(long userId, String displayName, String sex, int birthYear, long cityId, long registeredAt,
                              long customerId) {
    }

    /** Бронь, первый пассажир которой стал клиентом банка своей страны. */
    public record AirPick(String bookRef, long at, long amount, String name, String country, String airport, long cityId,
                          double u) {
    }

    /** Итог разбора входов одного прогона. */
    public static final class Loaded {
        public final Map<Long, City> cities = new HashMap<>();
        /** Города стран банков (население ≥ 10 тыс.) по убыванию населения. */
        public final Map<String, List<City>> citiesByCountry = new HashMap<>();
        public final Map<String, String> iso2ByIso3 = new HashMap<>();
        /** Имена клиентов «Кременъ» по полу (m/f) — с частотой (порядок — по имени). */
        public final Map<String, TreeMap<String, Integer>> storeFirstNames = new HashMap<>();
        public final Map<String, TreeMap<String, Integer>> storeLastNames = new HashMap<>();
        public final List<StorePerson> store = new ArrayList<>();
        public final List<MoviePerson> movie = new ArrayList<>();
        /** Брони по стране первого пассажира. */
        public final Map<String, List<AirPick>> air = new HashMap<>();
        /**
         * Платежи по людям: «Кременъ» — ключ id клиента магазина, Movie — id зрителя, «Вигрид» — id зрителя, к которому
         * привязана учётная запись игры, «Девять миров» — id клиента магазина, который болельщик.
         */
        public final Map<Long, List<Linked>> storeLinked = new HashMap<>();
        public final Map<Long, List<Linked>> movieLinked = new HashMap<>();
        public final Map<Long, List<Linked>> gameLinked = new HashMap<>();
        public final Map<Long, List<Linked>> sportLinked = new HashMap<>();
        /** Совпавших «покупатель кода = активатор» (всего во входах). */
        public long sameBuyerViewer;
        /** «Вигрид»: учётных записей, привязанных к зрителям банка. */
        public long gamePlayers;
        /**
         * «Девять миров»: клиентов «Кременъ» в банке, которые по правилу — болельщики; из них найдены однозначно,
         * неоднозначно (тёзки — заказы не связаны), не найдены (нарушение правила); болельщик, найденный двоим.
         */
        public long sportRuleFans;
        public long sportUnique;
        public long sportAmbiguous;
        public long sportMissing;
        public long sportConflicts;
        /** «Девять миров»: городов клубов, которым в «Кременъ» соответствует не один город (нарушение правила). */
        public final List<String> sportCityProblems = new ArrayList<>();
        public List<Map<String, Object>> manifest;
    }

    private static Config lastConfig;
    private static Loaded last;

    private BankInputs() {
    }

    /** {@link Dataset#readInputs}: разбор и сверка; итог запоминается для модуля {@code people}. */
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

    // ---------------------------------------------------------------- разбор

    private static Loaded parse(Config cfg, boolean strict) throws IOException {
        Loaded l = new Loaded();
        RandomStreams rs = new RandomStreams(cfg.seed());
        double scale = cfg.profile().scale();
        Map<String, TsvIn.Result> got = new HashMap<>();

        got.put("countries", TsvIn.read(cfg.input("countries"), r -> l.iso2ByIso3.put(r.get("code"), r.get("code2"))));
        got.put("cities", TsvIn.read(cfg.input("cities"), r -> {
            City c = new City(r.getLong("id"), r.get("name"), r.get("name_ru"), r.get("country_code"),
                    r.isNull("population") ? 0 : r.getLong("population"), r.get("timezone"));
            l.cities.put(c.id(), c);
            if (BANK_COUNTRIES.contains(c.country()) && c.population() >= 10_000) {
                l.citiesByCountry.computeIfAbsent(c.country(), k -> new ArrayList<>()).add(c);
            }
        }));
        for (List<City> cs : l.citiesByCountry.values()) {
            cs.sort(Comparator.comparingLong(City::population).reversed().thenComparingLong(City::id));
        }
        Map<String, Long> airportCity = new HashMap<>();
        got.put("airports", TsvIn.read(cfg.input("airports"), r -> {
            if (!r.isNull("city_id")) airportCity.put(r.get("airport_code"), r.getLong("city_id"));
        }));
        Map<Long, Long> storeCityToWorld = new HashMap<>();
        got.put("store_cities", TsvIn.read(cfg.input("store_cities"), r -> {
            Long w = airportCity.get(r.get("airport_code"));
            if (w != null) storeCityToWorld.put(r.getLong("id"), w);
        }));

        // коды и активации: зритель-активатор ↔ покупатель кода
        Map<String, Long> codeBuyer = new HashMap<>();
        got.put("store_codes", TsvIn.read(cfg.input("store_codes"), r -> codeBuyer.put(r.get("code"), r.getLong("customer_id"))));
        Map<Long, Long> activatorBuyer = new TreeMap<>();
        got.put("movie_activations", TsvIn.read(cfg.input("movie_activations"), r -> {
            Long buyer = codeBuyer.get(r.get("code"));
            if (buyer != null) activatorBuyer.putIfAbsent(r.getLong("user_id"), buyer);
        }));

        // зрители: выбранные по хешу и активаторы (их пол и год — для совпадения с покупателем)
        RandomStreams.Stream pickMovie = rs.stream("bnk.people.pick.movie");
        Map<Long, MoviePerson> viewers = new HashMap<>();
        got.put("movie_users", TsvIn.read(cfg.input("movie_users"), r -> {
            long id = r.getLong("id");
            boolean picked = pickMovie.unit(id) < MOVIE_SHARE * scale;
            if (!picked && !activatorBuyer.containsKey(id)) return;
            viewers.put(id, new MoviePerson(id, r.get("display_name"), r.get("gender").toLowerCase(),
                    r.getInt("birth_year"), r.isNull("city_id") ? 0 : r.getLong("city_id"), r.getLong("registered_at"), 0));
        }));

        // клиенты «Кременъ»: пулы имён, выбранные по хешу, покупатели кодов
        RandomStreams.Stream pickStore = rs.stream("bnk.people.pick.store");
        Map<Long, String[]> buyers = new HashMap<>();
        java.util.HashSet<Long> buyerIds = new java.util.HashSet<>(activatorBuyer.values());
        got.put("store_customers", TsvIn.read(cfg.input("store_customers"), r -> {
            String sex = r.get("gender");
            if ("t".equals(r.get("is_b2b"))) return;
            l.storeFirstNames.computeIfAbsent(sex, k -> new TreeMap<>()).merge(r.get("first_name"), 1, Integer::sum);
            l.storeLastNames.computeIfAbsent(sex, k -> new TreeMap<>()).merge(r.get("last_name"), 1, Integer::sum);
            long id = r.getLong("id");
            if (buyerIds.contains(id)) buyers.put(id, new String[]{sex, r.get("birth_year")});
            if (pickStore.unit(id) >= STORE_SHARE * scale) return;
            long city = storeCityToWorld.getOrDefault(r.getLong("city_id"), 0L);
            l.store.add(new StorePerson(id, r.get("first_name"), r.get("last_name"), sex, r.getInt("birth_year"),
                    r.getLong("registered_at"), city));
        }));
        java.util.HashSet<Long> storeIds = new java.util.HashSet<>();
        for (StorePerson p : l.store) storeIds.add(p.customerId());
        // зрители: совпавший с покупателем (пол и год) — тот же человек: в банке, только если выбран покупатель
        for (Map.Entry<Long, Long> e : activatorBuyer.entrySet()) {
            MoviePerson v = viewers.get(e.getKey());
            String[] b = buyers.get(e.getValue());
            if (v == null || b == null) continue;
            if (b[0].equals(v.sex()) && Integer.parseInt(b[1]) == v.birthYear()) {
                l.sameBuyerViewer++;
                if (storeIds.contains(e.getValue())) {
                    viewers.put(v.userId(), new MoviePerson(v.userId(), v.displayName(), v.sex(), v.birthYear(),
                            v.cityId(), v.registeredAt(), e.getValue()));
                } else {
                    viewers.remove(v.userId());
                }
            }
        }
        for (MoviePerson v : new TreeMap<>(viewers).values()) {
            boolean picked = pickMovie.unit(v.userId()) < MOVIE_SHARE * scale;
            if (v.customerId() != 0 || picked) l.movie.add(v);
        }

        long from = cfg.period().startEpoch();
        long now = cfg.period().nowEpoch();

        // заказы выбранных людей «Кременъ» → их платежи
        Map<Long, Long> orderCustomer = new HashMap<>();
        Map<Long, Long> orderCancelled = new HashMap<>();
        got.put("store_orders", TsvIn.read(cfg.input("store_orders"), r -> {
            long c = r.getLong("customer_id");
            if (!storeIds.contains(c)) return;
            long id = r.getLong("id");
            orderCustomer.put(id, c);
            if (!r.isNull("cancelled_at")) orderCancelled.put(id, r.getLong("cancelled_at"));
        }));
        got.put("store_payments", TsvIn.read(cfg.input("store_payments"), r -> {
            Long c = orderCustomer.get(r.getLong("order_id"));
            if (c == null) return;
            String method = r.get("method");
            if (!method.equals("card") && !method.equals("sbp")) return;
            long at = r.getLong("at");
            long amount = Math.abs(r.getMinor("amount"));
            String status = r.get("status");
            String ref = r.get("order_id");
            List<Linked> out = l.storeLinked.computeIfAbsent(c, k -> new ArrayList<>());
            switch (status) {
                case "succeeded" -> add(out, new Linked("store", "pay", method, true, at, amount, ref), from, now);
                case "failed" -> add(out, new Linked("store", "pay", method, false, at, amount, ref), from, now);
                case "refunded" -> add(out, new Linked("store", "refund", method, true, at, amount, ref), from, now);
                case "authorized" -> {
                    // удержание без списания: заказ отменён — операция и отмена в момент отмены заказа
                    add(out, new Linked("store", "pay", method, true, at, amount, ref), from, now);
                    Long cancel = orderCancelled.get(r.getLong("order_id"));
                    if (cancel != null) add(out, new Linked("store", "reversal", method, true, cancel, amount, ref), from, now);
                }
                default -> {
                    // cancelled (СБП: покупатель не подтвердил оплату) — денег не было
                }
            }
        }));

        // платежи Movie выбранных зрителей
        Map<Long, Boolean> movieIds = new HashMap<>();
        for (MoviePerson v : l.movie) movieIds.put(v.userId(), Boolean.TRUE);
        got.put("movie_payments", TsvIn.read(cfg.input("movie_payments"), r -> {
            long u = r.getLong("user_id");
            if (!movieIds.containsKey(u)) return;
            String method = r.get("method");
            if (!method.equals("card") && !method.equals("sbp")) return;
            long at = r.getLong("created_at");
            long amount = r.getMinor("amount_rub");
            String ref = r.get("id");
            List<Linked> out = l.movieLinked.computeIfAbsent(u, k -> new ArrayList<>());
            switch (r.get("status")) {
                case "succeeded" -> add(out, new Linked("movie", "pay", method, true, at, amount, ref), from, now);
                case "failed" -> add(out, new Linked("movie", "pay", method, false, at, amount, ref), from, now);
                case "refunded" -> {
                    add(out, new Linked("movie", "pay", method, true, at, amount, ref), from, now);
                    if (!r.isNull("refunded_at")) {
                        add(out, new Linked("movie", "refund", method, true, r.getLong("refunded_at"), amount, ref), from, now);
                    }
                }
                default -> {
                }
            }
        }));

        // брони: по стране первого пассажира — k наименьших хешей (равномерная выборка, small ⊂ full)
        RandomStreams.Stream pickAir = rs.stream("bnk.people.pick.air");
        Map<String, PriorityQueue<AirPick>> heaps = new HashMap<>();
        Map<String, Integer> k = new HashMap<>();
        for (String c : BANK_COUNTRIES) {
            k.put(c, Math.max(1, (int) Math.round((c.equals("RUS") ? AIR_HOME_FULL : AIR_FOREIGN_FULL) * scale)));
        }
        got.put("bookings", TsvIn.read(cfg.input("bookings"), r -> {
            String country = r.get("first_passenger_country_code");
            if (!BANK_COUNTRIES.contains(country)) return;
            long at = r.getLong("book_date");
            if (at < from || at >= now) return;
            String ref = r.get("book_ref");
            double u = pickAir.unit(RandomStreams.fnv64(ref));
            PriorityQueue<AirPick> h = heaps.computeIfAbsent(country,
                    c -> new PriorityQueue<>(Comparator.comparingDouble(AirPick::u).reversed()));
            int cap = k.get(country);
            if (h.size() >= cap && h.peek().u() <= u) return;
            String airport = r.get("first_departure_airport");
            h.add(new AirPick(ref, at, r.getMinor("total_amount"), r.get("first_passenger_name"), country, airport,
                    airportCity.getOrDefault(airport, 0L), u));
            if (h.size() > cap) h.poll();
        }));
        for (Map.Entry<String, PriorityQueue<AirPick>> e : heaps.entrySet()) {
            List<AirPick> list = new ArrayList<>(e.getValue());
            list.sort(Comparator.comparingDouble(AirPick::u).thenComparing(AirPick::bookRef));
            l.air.put(e.getKey(), list);
        }
        game(cfg, l, got, movieIds.keySet(), from, now);
        sport(cfg, l, got, storeCityToWorld, from, now);
        for (List<Linked> v : l.storeLinked.values()) v.sort(LINKED_ORDER);
        for (List<Linked> v : l.movieLinked.values()) v.sort(LINKED_ORDER);
        for (List<Linked> v : l.gameLinked.values()) v.sort(LINKED_ORDER);
        for (List<Linked> v : l.sportLinked.values()) v.sort(LINKED_ORDER);

        // сверка и манифест — в порядке паспорта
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

    /**
     * «Вигрид»: учётная запись, привязанная к зрителю банка, — тот же человек (связь {@code account_links} однозначна, в
     * любой момент — и до привязки, и после отвязки). В банк идут его покупки в веб-магазине игры в рублях картой или по
     * СБП: момент — {@code completed_at} (оплата или отказ), сумма — {@code amount}, ключ — номер {@code VG-…}; возврат и
     * оспаривание — в момент {@code refunded_at}. Покупки на платформах и электронным кошельком в банк не идут.
     */
    private static void game(Config cfg, Loaded l, Map<String, TsvIn.Result> got, Set<Long> viewers, long from, long now)
            throws IOException {
        Map<Long, Long> playerViewer = new HashMap<>();
        got.put("game_links", TsvIn.read(cfg.input("game_links"), r -> {
            long u = r.getLong("movie_user_id");
            if (viewers.contains(u)) playerViewer.put(r.getLong("player_id"), u);
        }));
        l.gamePlayers = playerViewer.size();
        got.put("game_purchases", TsvIn.read(cfg.input("game_purchases"), r -> {
            Long u = playerViewer.get(r.getLong("player_id"));
            if (u == null || !r.get("channel").equals("web") || !r.get("currency").equals("RUB")) return;
            String method = r.get("method");
            if (!method.equals("card") && !method.equals("sbp")) return;
            long at = r.getLong("completed_at");
            long amount = r.getMinor("amount");
            String ref = r.get("number");
            List<Linked> out = l.gameLinked.computeIfAbsent(u, k -> new ArrayList<>());
            String status = r.get("status");
            switch (status) {
                case "succeeded" -> add(out, new Linked("game", "pay", method, true, at, amount, ref), from, now);
                case "failed" -> add(out, new Linked("game", "pay", method, false, at, amount, ref), from, now);
                case "refunded", "chargeback" -> {
                    add(out, new Linked("game", "pay", method, true, at, amount, ref), from, now);
                    add(out, new Linked("game", status.equals("refunded") ? "refund" : "chargeback", method, true,
                            r.getLong("refunded_at"), amount, ref), from, now);
                }
                default -> throw new IllegalStateException("game_purchases: статус " + status);
            }
        }));
    }

    /**
     * «Девять миров»: клиент «Кременъ» в банке из города клуба, который по общему правилу {@link StoreFans#isFan} —
     * болельщик, ищется среди болельщиков по тому, что спорт берёт из магазина: имя, пол и год рождения — те же,
     * фамилия — та же или со швом ({@link StoreFans#sameLastName}), любимый клуб — клуб его города (город болельщика
     * мог смениться — переезд). Найден один болельщик — это он; несколько (тёзки) — заказы не связываются. В банк идут
     * его заказы картой или по СБП (наличные в кассе — нет): момент — {@code ordered_at}, сумма — билеты и сервисный
     * сбор, ключ — номер заказа; возврат (без сбора) — в момент {@code refunded_at}. Точка — клуб: у билетов на матч —
     * хозяин матча, у абонементов — клуб абонемента; касса стадиона — своя точка клуба.
     */
    private static void sport(Config cfg, Loaded l, Map<String, TsvIn.Result> got, Map<Long, Long> storeCityToWorld,
                              long from, long now) throws IOException {
        Map<Long, Set<Integer>> clubsByCity = new HashMap<>();
        got.put("sport_clubs", TsvIn.read(cfg.input("sport_clubs"),
                r -> clubsByCity.computeIfAbsent(r.getLong("city_id"), k -> new java.util.TreeSet<>()).add(r.getInt("id"))));
        // город клуба — ровно один город «Кременъ» (через аэропорт): иначе нельзя сказать, чьи клиенты — болельщики
        Map<Long, Integer> storeCities = new TreeMap<>();
        for (long w : storeCityToWorld.values()) if (clubsByCity.containsKey(w)) storeCities.merge(w, 1, Integer::sum);
        for (Map.Entry<Long, Integer> e : storeCities.entrySet()) {
            if (e.getValue() > 1) l.sportCityProblems.add(e.getKey() + ": городов «Кременъ» " + e.getValue());
        }
        Map<String, List<StorePerson>> wanted = new HashMap<>();
        for (StorePerson p : l.store) {
            if (!clubsByCity.containsKey(p.cityId()) || !StoreFans.isFan(p.customerId())) continue;
            wanted.computeIfAbsent(p.firstName() + "|" + p.sex() + "|" + p.birthYear(), k -> new ArrayList<>()).add(p);
            l.sportRuleFans++;
        }
        Map<Long, List<Long>> candidates = new HashMap<>();
        got.put("sport_fans", TsvIn.read(cfg.input("sport_fans"), r -> {
            List<StorePerson> ps = wanted.get(r.get("first_name") + "|" + r.get("sex") + "|" + r.get("birth_year"));
            if (ps == null || r.isNull("club_id")) return;
            int club = r.getInt("club_id");
            String last = r.get("last_name");
            for (StorePerson p : ps) {
                if (clubsByCity.get(p.cityId()).contains(club) && StoreFans.sameLastName(p.lastName(), last)) {
                    candidates.computeIfAbsent(p.customerId(), k -> new ArrayList<>()).add(r.getLong("id"));
                }
            }
        }));
        Map<Long, Long> fanCustomer = new HashMap<>();
        for (List<StorePerson> ps : wanted.values()) {
            for (StorePerson p : ps) {
                List<Long> c = candidates.get(p.customerId());
                if (c == null) {
                    l.sportMissing++;
                } else if (c.size() > 1) {
                    l.sportAmbiguous++;
                } else if (fanCustomer.putIfAbsent(c.getFirst(), p.customerId()) != null) {
                    l.sportConflicts++;
                } else {
                    l.sportUnique++;
                }
            }
        }
        Map<Integer, Integer> matchClub = new HashMap<>();
        got.put("sport_matches", TsvIn.read(cfg.input("sport_matches"),
                r -> matchClub.put(r.getInt("id"), r.getInt("home_club_id"))));
        record Order(long customer, String id, boolean season, int match, long at, boolean box, long paid, String method,
                     String status, long refundedAt, long refund) {
        }
        List<Order> orders = new ArrayList<>();
        Map<String, Integer> seasonClub = new HashMap<>();
        got.put("sport_orders", TsvIn.read(cfg.input("sport_orders"), r -> {
            Long c = fanCustomer.get(r.getLong("fan_id"));
            if (c == null) return;
            String method = r.get("method");
            if (!method.equals("card") && !method.equals("sbp")) return;
            boolean season = r.get("kind").equals("season");
            boolean refunded = r.get("status").equals("refunded");
            Order o = new Order(c, r.get("id"), season, season ? 0 : r.getInt("match_id"), r.getLong("ordered_at"),
                    r.get("channel").equals("box_office"), r.getMinor("amount") + r.getMinor("service_fee"), method,
                    r.get("status"), refunded ? r.getLong("refunded_at") : 0, refunded ? r.getMinor("refund_amount") : 0);
            orders.add(o);
            if (season) seasonClub.put(o.id(), 0);
        }));
        got.put("sport_season_tickets", TsvIn.read(cfg.input("sport_season_tickets"), r -> {
            String order = r.get("order_id");
            if (seasonClub.containsKey(order)) seasonClub.put(order, r.getInt("club_id"));
        }));
        for (Order o : orders) {
            Integer club = o.season() ? seasonClub.get(o.id()) : matchClub.get(o.match());
            if (club == null || club == 0) throw new IllegalStateException("sport_orders " + o.id() + ": клуба нет во входах");
            List<Linked> out = l.sportLinked.computeIfAbsent(o.customer(), k -> new ArrayList<>());
            switch (o.status()) {
                case "paid" -> add(out, new Linked("sport", "pay", o.method(), true, o.at(), o.paid(), o.id(), club, o.box()),
                        from, now);
                case "declined" -> add(out, new Linked("sport", "pay", o.method(), false, o.at(), o.paid(), o.id(), club,
                        o.box()), from, now);
                case "refunded" -> {
                    add(out, new Linked("sport", "pay", o.method(), true, o.at(), o.paid(), o.id(), club, o.box()), from, now);
                    add(out, new Linked("sport", "refund", o.method(), true, o.refundedAt(), o.refund(), o.id(), club, o.box()),
                            from, now);
                }
                default -> throw new IllegalStateException("sport_orders " + o.id() + ": статус " + o.status());
            }
        }
    }

    /** Порядок связанных платежей: момент, ключ, вид (оплата раньше возврата в ту же секунду). */
    public static final Comparator<Linked> LINKED_ORDER = Comparator.comparingLong(Linked::at)
            .thenComparing(Linked::reference).thenComparing(x -> x.kind().equals("pay") ? 0 : 1);

    private static void add(List<Linked> out, Linked x, long from, long now) {
        if (x.at() >= from && x.at() < now) out.add(x);
    }

    /** Путь входа (для тестов и отладки). */
    public static Path path(Config cfg, String name) {
        return cfg.input(name);
    }
}
