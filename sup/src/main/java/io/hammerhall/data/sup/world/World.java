package io.hammerhall.data.sup.world;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.core.world.BankPeople;
import io.hammerhall.data.core.world.ExchangeUsers;
import io.hammerhall.data.core.world.MovieCodes;
import io.hammerhall.data.core.world.StoreFans;
import io.hammerhall.data.sup.SupInputs;
import io.hammerhall.data.sup.causes.Ev;
import io.hammerhall.data.sup.causes.Kinds;
import io.hammerhall.data.sup.io.TsvIn;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;

/**
 * Мир, каким его видит центр: все записи брендов, события соседей, после которых человек обратится, доказательства
 * связей «кто есть кто» — из полных выпусков десяти наборов ({@link SupInputs}). Один разбор на прогон
 * ({@link #load}); профиль на разбор не влияет.
 */
public final class World {
    /** Город «Мира». */
    public record City(long id, String nameRu, String country, String zone, double lat, double lon, long population) {
    }

    /** Окно инцидента «Хвергельмира» у клиента провайдера (тяжесть 1–3). */
    public record NetIncident(long id, int severity, String title, int brand, long started, long detected, long resolved,
                              boolean byCustomer) {
    }

    /** Регион игры: дата-центр в городе. */
    public record Region(int id, String nameRu, long cityId) {
    }

    /** Связь истины: две записи — один человек; доказательство и его ключ. */
    public record Link(int a, int b, String evidence, String key) {
    }

    public final Recs recs = new Recs();
    public final List<Ev> events = new ArrayList<>();
    public final List<Link> links = new ArrayList<>();
    public final Map<Long, City> cities = new HashMap<>();
    public final List<City> ruCities = new ArrayList<>();
    public final List<NetIncident> netIncidents = new ArrayList<>();
    public final List<Region> regions = new ArrayList<>();
    public final Map<Integer, String> clubNames = new HashMap<>();
    /** Пулы имён для людей без полного имени у соседей: имя/фамилия/отчество по полу (m — 0, f — 1), с частотой. */
    public final List<TreeMap<String, Integer>> firstPool = List.of(new TreeMap<>(), new TreeMap<>());
    public final List<TreeMap<String, Integer>> lastPool = List.of(new TreeMap<>(), new TreeMap<>());
    public final List<TreeMap<String, Integer>> middlePool = List.of(new TreeMap<>(), new TreeMap<>());
    /** Имена клиентов иностранных банков по стране (alpha-3): имя и фамилия. */
    public final Map<String, List<String[]>> foreignNames = new TreeMap<>();
    /** Итоги разбора: счётчики для манифеста и проверок. */
    public final Map<String, Long> stats = new TreeMap<>();
    public List<Map<String, Object>> manifest;

    // индексы записей по ключу соседа
    int[] stoIdx, bnkIdx, crpIdx, gamIdx, aucIdx, sptIdx, movIdx;
    final Map<String, Integer> airIdx = new HashMap<>();

    private final Config cfg;
    private final RandomStreams.Stream pick;
    private final long from, now;
    private final Map<String, TsvIn.Result> got = new HashMap<>();
    private final Map<Long, Long> airportCity = new HashMap<>();
    private final Map<String, Long> airportCityByCode = new HashMap<>();
    private final Map<Long, Long> storeCityWorld = new HashMap<>();

    private static final long DAY = 86_400L;

    private World(Config cfg) {
        this.cfg = cfg;
        this.pick = new RandomStreams(cfg.seed()).stream("sup.causes.pick");
        this.from = cfg.period().startEpoch();
        this.now = cfg.period().nowEpoch();
    }

    // ---------------------------------------------------------------- кеш одного разбора на прогон

    private static Config lastConfig;
    private static World last;

    public static synchronized World load(Config cfg, boolean strict) throws IOException {
        if (last != null && cfg.equals(lastConfig)) return last;
        last = null;
        World w = new World(cfg);
        w.read();
        w.manifest = SupInputs.manifest(cfg, w.got, strict);
        lastConfig = cfg;
        last = w;
        return w;
    }

    public static synchronized World load(Config cfg) throws IOException {
        return load(cfg, false);
    }

    /** Освободить разобранный мир (после модулей, которым он нужен). */
    public static synchronized void release() {
        last = null;
        lastConfig = null;
    }

    private TsvIn.Result read(String name, TsvIn.RowHandler h) throws IOException {
        long t0 = System.nanoTime();
        TsvIn.Result r = TsvIn.read(cfg.input(name), h);
        got.put(name, r);
        System.out.printf(java.util.Locale.ROOT, "  вход %-22s %,12d строк, %5.1f с%n", name, r.rows(), (System.nanoTime() - t0) / 1e9);
        return r;
    }

    boolean pick(int kind, long key) {
        return pick.at(kind, key).nextDouble() < Kinds.get(kind).p();
    }

    boolean pick(int kind, String key) {
        return pick(kind, RandomStreams.fnv64(key));
    }

    /** Случайность при разборе (задержки и т. п.) — от вида и ключа. */
    public io.hammerhall.data.core.random.Rng rng(int kind, long key) {
        return pick.at(kind, key, 7);
    }

    void stat(String k, long d) {
        stats.merge(k, d, Long::sum);
    }

    Ev ev(int kind, int rec, long at, String key) {
        Ev e = new Ev(kind, rec, at, key);
        events.add(e);
        stat("event." + Kinds.get(kind).code(), 1);
        return e;
    }

    boolean inWindow(long t) {
        return t >= from && t < now;
    }

    // ---------------------------------------------------------------- разбор

    private void read() throws IOException {
        geo();
        store();
        auction();
        movie();
        game();
        sport();
        Map<String, long[]> refs = new HashMap<>();
        Air air = air(refs);
        bank(refs, air);
        net();
        crypto();
        Truth.links(this);
        stat("records", recs.n);
        dropLoadState();
    }

    /** Разбор окончен: индексы и словари входов дальше не нужны — освободить (≈ 1 ГБ в {@code full}). */
    private void dropLoadState() {
        recs.trim();
        broadcastViews = null;
        viewAt = null;
        viewUser = null;
        viewRecByTime = null;
        orderRec = null;
        loginRec = null;
        cardRec = null;
        accountRec = null;
        matchTitle = null;
        stoIdx = bnkIdx = crpIdx = gamIdx = aucIdx = sptIdx = movIdx = null;
        airIdx.clear();
        codes.clear();
        storeRefundAt.clear();
        storeOrderAmounts.clear();
        moviePayAmounts.clear();
        activatorBuyer.clear();
        clubsByCity.clear();
        airportCity.clear();
        storeCityWorld.clear();
    }

    private void geo() throws IOException {
        read("cities", r -> {
            int id = r.col("id"), nr = r.col("name_ru"), nm = r.col("name"), cc = r.col("country_code"), tz = r.col("timezone"),
                    la = r.col("latitude"), lo = r.col("longitude"), po = r.col("population");
            City c = new City(r.getLong(id), r.isNull(nr) ? r.get(nm) : r.get(nr), r.get(cc), r.get(tz),
                    Double.parseDouble(r.get(la)), Double.parseDouble(r.get(lo)), r.isNull(po) ? 0 : r.getLong(po));
            cities.put(c.id(), c);
            if (c.country().equals("RUS") && c.population() >= 50_000) ruCities.add(c);
        });
        ruCities.sort(Comparator.comparingLong(City::population).reversed().thenComparingLong(City::id));
        read("countries", r -> {
        });
        read("airports", r -> {
            if (!r.isNull("city_id")) airportCityByCode.put(r.get("airport_code"), r.getLong("city_id"));
        });
        read("store_cities", r -> {
            Long w = airportCityByCode.get(r.get("airport_code"));
            if (w != null) storeCityWorld.put(r.getLong("id"), w);
        });
    }

    private int stoCity(long storeCity) {
        Long w = storeCityWorld.get(storeCity);
        return w == null ? 0 : (int) (long) w;
    }

    // ---------------------------------------------------------------- «Кременъ»

    /** Заказ «Кременъ» → клиент (индекс записи), момент заказа; платёж — сумма. */
    int[] orderRec;
    BitSet storePicked = new BitSet();
    /** Покупатели кодов: код → [клиент «Кременъ», вид кода]. */
    final Map<String, long[]> codes = new HashMap<>();
    /** Возврат «Кременъ» по заказу: момент (для позднего возврата в банке). */
    final Map<Long, Long> storeRefundAt = new HashMap<>();
    final Map<Long, long[]> storeOrderAmounts = new HashMap<>();

    private void store() throws IOException {
        recs.beginSource(Recs.STO);
        stoIdx = new int[2_400_000];
        Arrays.fill(stoIdx, -1);
        read("store_customers", r -> {
            long id = r.getLong("id");
            int i = recs.add(Recs.STO, id);
            if (id >= stoIdx.length) stoIdx = grow(stoIdx, id);
            stoIdx[(int) id] = i;
            String sex = r.get("gender");
            recs.first[i] = recs.names.id(r.get("first_name"));
            recs.last[i] = recs.names.id(r.get("last_name"));
            recs.sex[i] = Recs.sexOf(sex);
            recs.year[i] = (short) r.getInt("birth_year");
            recs.city[i] = stoCity(r.getLong("city_id"));
            recs.created[i] = r.getLong("registered_at");
            boolean b2b = "t".equals(r.get("is_b2b"));
            if (b2b) {
                recs.display[i] = r.get("company_name");
            } else {
                int s = recs.sex[i] == 2 ? 1 : 0;
                firstPool.get(s).merge(r.get("first_name"), 1, Integer::sum);
                lastPool.get(s).merge(r.get("last_name"), 1, Integer::sum);
                if (BankPeople.storeClient(id, 1.0)) storePicked.set((int) id);
            }
        });
        recs.endSource(Recs.STO);
        orderRec = new int[5_300_000];
        Arrays.fill(orderRec, -1);
        long[] late = new long[2];
        read("store_orders", r -> {
            int idc = r.col("id"), cu = r.col("customer_id"), de = r.col("delivered_at"), es = r.col("estimated_at"),
                    ca = r.col("cancelled_at"), tot = r.col("total_amount");
            long id = r.getLong(idc);
            if (id >= orderRec.length) orderRec = grow(orderRec, id);
            int rec = stoIdx[(int) r.getLong(cu)];
            orderRec[(int) id] = rec;
            recs.activity[rec]++;
            if (!r.isNull(de) && !r.isNull(es)) {
                long d = r.getLong(de), e = r.getLong(es);
                if (d > e + DAY) {
                    late[0]++;
                    if (pick(Kinds.STO_LATE, id)) {
                        Ev v = ev(Kinds.STO_LATE, rec, e, Long.toString(id));
                        v.until = d;
                        v.amount = r.getMinor(tot);
                    }
                } else if (d > e) {
                    late[1]++;
                    if (pick(Kinds.STO_LATE_SMALL, id)) {
                        Ev v = ev(Kinds.STO_LATE_SMALL, rec, e, Long.toString(id));
                        v.until = d;
                        v.amount = r.getMinor(tot);
                    }
                }
            }
            if (!r.isNull(ca) && pick(Kinds.STO_CANCELLED, id)) {
                Ev v = ev(Kinds.STO_CANCELLED, rec, r.getLong(ca), Long.toString(id));
                v.amount = r.getMinor(tot);
            }
            if (storePicked.get((int) r.getLong(cu))) storeOrderAmounts.put(id, new long[0]);
        });
        stat("sto.late_orders", late[0]);
        Map<Long, long[]> returns = new HashMap<>();
        read("store_returns", r -> {
            long id = r.getLong("id"), order = r.getLong("order_id");
            int rec = orderRec[(int) order];
            long req = r.getLong("requested_at");
            long rcv = r.moment(r.col("received_at"));
            String decision = r.get("decision");
            if (pick(Kinds.STO_RETURN_HOW, id)) ev(Kinds.STO_RETURN_HOW, rec, req, Long.toString(id));
            if (decision.equals("rejected") && pick(Kinds.STO_RETURN_REJECTED, id)) {
                Ev v = ev(Kinds.STO_RETURN_REJECTED, rec, rcv > 0 ? rcv : req, Long.toString(id));
                v.flag = pick.at(Kinds.STO_RETURN_REJECTED, id, 3).chance(0.15) ? 1 : 0;
            }
            if (rcv > 0 && !decision.equals("rejected")) returns.put(order, new long[]{id, rcv, rec});
        });
        read("store_payments", r -> {
            int idc = r.col("id"), oc = r.col("order_id"), st = r.col("status"), at = r.col("at"), am = r.col("amount"),
                    me = r.col("method");
            long order = r.getLong(oc);
            long[] amts = storeOrderAmounts.get(order);
            if (amts != null && (r.is(me, "card") || r.is(me, "sbp"))) {
                long a = Math.abs(r.getMinor(am));
                long[] n = Arrays.copyOf(amts, amts.length + 1);
                n[amts.length] = a;
                storeOrderAmounts.put(order, n);
            }
            if (r.is(st, "failed")) {
                long id = r.getLong(idc);
                if (pick(Kinds.STO_PAY_FAILED, id)) {
                    Ev v = ev(Kinds.STO_PAY_FAILED, orderRec[(int) order], r.getLong(at), Long.toString(order));
                    v.amount = Math.abs(r.getMinor(am));
                }
            } else if (r.is(st, "refunded")) {
                long t = r.getLong(at);
                storeRefundAt.merge(order, t, Math::max);
            }
        });
        for (Map.Entry<Long, long[]> e : new TreeMap<>(returns).entrySet()) {
            long[] v = e.getValue();
            Long refunded = storeRefundAt.get(e.getKey());
            if ((refunded == null || refunded > v[1] + 10 * DAY) && v[1] + 10 * DAY < now && pick(Kinds.STO_RETURN_NOMONEY, v[0])) {
                Ev x = ev(Kinds.STO_RETURN_NOMONEY, (int) v[2], v[1], Long.toString(v[0]));
                x.until = refunded == null ? 0 : refunded;
            }
        }
        read("store_shipments", r -> {
            int st = r.col("status");
            boolean lost = r.is(st, "lost"), back = r.is(st, "returned");
            if (!lost && !back) return;
            long id = r.getLong("id"), order = r.getLong("order_id");
            int kind = lost ? Kinds.STO_LOST : Kinds.STO_RETURNED;
            long at = r.isNull("shipped_at") ? r.getLong("planned_at") : r.getLong("shipped_at");
            if (pick(kind, id)) ev(kind, orderRec[(int) order], at + 3 * DAY, Long.toString(order));
        });
        read("store_codes", r -> codes.put(r.get("code"), new long[]{r.getLong("customer_id"),
                kindIndex(r.get("kind")), r.getLong("issued_at")}));
    }

    static int kindIndex(String k) {
        return switch (k) {
            case "box" -> MovieCodes.BOX;
            case "gift_card" -> MovieCodes.GIFT_CARD;
            case "promo_gift" -> MovieCodes.PROMO_GIFT;
            default -> throw new IllegalArgumentException("вид кода «" + k + "»");
        };
    }

    static int[] grow(int[] a, long need) {
        int[] b = Arrays.copyOf(a, (int) Math.max(need + 1, a.length * 3L / 2));
        Arrays.fill(b, a.length, b.length, -1);
        return b;
    }

    // ---------------------------------------------------------------- «Дом Одина»

    private void auction() throws IOException {
        recs.beginSource(Recs.AUC);
        aucIdx = new int[800_000];
        Arrays.fill(aucIdx, -1);
        read("auction_clients", r -> {
            long id = r.getLong("id");
            int i = recs.add(Recs.AUC, id);
            if (id >= aucIdx.length) aucIdx = grow(aucIdx, id);
            aucIdx[(int) id] = i;
            if (r.get("kind").equals("company")) {
                recs.display[i] = r.get("company_name");
            }
            recs.first[i] = recs.names.id(r.get("first_name"));
            recs.last[i] = recs.names.id(r.get("last_name"));
            recs.middle[i] = recs.names.id(r.get("patronymic"));
            recs.sex[i] = Recs.sexOf(r.get("gender"));
            if (!r.isNull("birth_year")) recs.year[i] = (short) r.getInt("birth_year");
            if (!r.isNull("city_id")) recs.city[i] = stoCity(r.getLong("city_id"));
            recs.handle[i] = r.isNull("email") ? null : r.get("email");
            recs.created[i] = r.getLong("registered_at");
            recs.en[i] = (byte) ("en".equals(r.get("language")) ? 1 : 0);
        });
        recs.endSource(Recs.AUC);
        read("auction_registrations", r -> {
            int rec = aucIdx[(int) r.getLong("client_id")];
            recs.activity[rec]++;
            if (!r.get("status").equals("rejected")) return;
            long id = r.getLong("id");
            if (pick(Kinds.AUC_REG, id) && !r.isNull("decided_at")) ev(Kinds.AUC_REG, rec, r.getLong("decided_at"), Long.toString(id));
        });
        read("auction_invoices", r -> {
            if (!r.get("status").equals("overdue") && (r.isNull("late_fee") || r.getMinor("late_fee") <= 0)) return;
            long id = r.getLong("id");
            if (!pick(Kinds.AUC_OVERDUE, id)) return;
            Ev v = ev(Kinds.AUC_OVERDUE, aucIdx[(int) r.getLong("client_id")], r.getLong("due_at"), r.get("number"));
            v.amount = r.getMinor("total");
        });
        Map<Long, Long> settlementCreated = new HashMap<>();
        Map<Long, Long> settlementConsignor = new HashMap<>();
        read("auction_settlements", r -> {
            long id = r.getLong("id");
            settlementCreated.put(id, r.getLong("created_at"));
            settlementConsignor.put(id, r.getLong("consignor_id"));
        });
        read("auction_payments", r -> {
            long id = r.getLong("id");
            String st = r.get("status");
            if (st.equals("failed") && pick(Kinds.AUC_PAY_FAILED, id)) {
                Ev v = ev(Kinds.AUC_PAY_FAILED, aucIdx[(int) r.getLong("client_id")], r.getLong("at"), Long.toString(id));
                v.amount = r.getMinor("amount");
            }
            if (!r.isNull("settlement_id") && st.equals("succeeded")) {
                long s = r.getLong("settlement_id");
                Long c = settlementCreated.get(s);
                long at = r.getLong("at");
                if (c != null && at - c > 35 * DAY && pick(Kinds.AUC_PAYOUT_LATE, s)) {
                    Ev v = ev(Kinds.AUC_PAYOUT_LATE, aucIdx[(int) (long) settlementConsignor.get(s)], c + 35 * DAY, Long.toString(s));
                    v.until = at;
                    v.amount = r.getMinor("amount");
                }
            }
        });
        read("auction_notifications", r -> {
            int st = r.col("status");
            if (!r.is(st, "failed")) return;
            long id = r.getLong("id");
            if (pick(Kinds.AUC_NOTIF, id)) ev(Kinds.AUC_NOTIF, aucIdx[(int) r.getLong("client_id")], r.getLong("created_at"), Long.toString(id));
        });
    }

    // ---------------------------------------------------------------- «Свартальвхейм»

    int[] viewUser;
    long[] viewAt;
    final Map<Long, long[]> moviePayAmounts = new HashMap<>();
    /** Пользователь → покупатель кода (активация, первая по файлу) — правило банка «зритель = покупатель». */
    final TreeMap<Long, Long> activatorBuyer = new TreeMap<>();

    private void movie() throws IOException {
        recs.beginSource(Recs.MOV);
        movIdx = new int[200_000];
        Arrays.fill(movIdx, -1);
        read("movie_users", r -> {
            long id = r.getLong("id");
            int i = recs.add(Recs.MOV, id);
            if (id >= movIdx.length) movIdx = grow(movIdx, id);
            movIdx[(int) id] = i;
            String dn = r.get("display_name");
            recs.display[i] = dn;
            String[] p = dn.split(" ");
            if (p.length >= 1 && !p[0].isEmpty() && Character.isUpperCase(p[0].charAt(0))) recs.first[i] = recs.names.id(p[0]);
            recs.handle[i] = r.get("login");
            recs.sex[i] = Recs.sexOf(r.get("gender"));
            recs.year[i] = (short) r.getInt("birth_year");
            if (!r.isNull("city_id")) recs.city[i] = (int) r.getLong("city_id");
            recs.created[i] = r.getLong("registered_at");
        });
        recs.endSource(Recs.MOV);
        read("movie_devices", r -> {
        });
        read("movie_subscriptions", r -> {
            String reason = r.get("cancel_reason");
            if (!reason.equals("technical") && !reason.equals("payment_failed")) return;
            long id = r.getLong("id");
            if (pick(Kinds.MOV_SUB_CANCEL, id) && !r.isNull("cancelled_at")) {
                ev(Kinds.MOV_SUB_CANCEL, movIdx[(int) r.getLong("user_id")], r.getLong("cancelled_at"), Long.toString(id));
            }
        });
        read("movie_payments", r -> {
            long id = r.getLong("id"), u = r.getLong("user_id");
            int rec = movIdx[(int) u];
            recs.activity[rec]++;
            String st = r.get("status"), method = r.get("method");
            long amount = r.getMinor("amount_rub");
            if (method.equals("card") || method.equals("sbp")) moviePayAmounts.put(id, new long[]{u, amount});
            if (st.equals("failed") && pick(Kinds.MOV_PAY_FAILED, id)) {
                ev(Kinds.MOV_PAY_FAILED, rec, r.getLong("created_at"), Long.toString(id)).amount = amount;
            } else if (st.equals("refunded") && !r.isNull("refunded_at") && pick(Kinds.MOV_REFUNDED, id)) {
                ev(Kinds.MOV_REFUNDED, rec, r.getLong("refunded_at"), Long.toString(id)).amount = amount;
            }
        });
        Map<String, Long> activated = new HashMap<>();
        read("movie_activations", r -> {
            String code = r.get("code");
            long u = r.getLong("user_id");
            activated.put(code, u);
            long[] c = codes.get(code);
            if (c != null) activatorBuyer.putIfAbsent(u, c[0]);
        });
        // попытки: пользователь плана кода — первая попытка с этим кодом
        Map<String, long[]> firstAttempt = new HashMap<>();
        read("movie_attempts", r -> {
            String code = r.get("code");
            long at = r.getLong("attempted_at"), id = r.getLong("id"), u = r.getLong("user_id");
            long[] f = firstAttempt.get(code);
            if (f == null || at < f[0] || (at == f[0] && id < f[1])) firstAttempt.put(code, new long[]{at, id, u});
            if (!r.get("result").equals("ok") && pick(Kinds.MOV_CODE, id)) ev(Kinds.MOV_CODE, movIdx[(int) u], at, code);
        });
        Truth.movieCodes(this, firstAttempt);
        List<long[]> views = new ArrayList<>();
        read("movie_views", r -> views.add(new long[]{r.getLong("started_at"), r.getLong("id"), r.getLong("user_id")}));
        int maxView = 0;
        for (long[] v : views) maxView = (int) Math.max(maxView, v[1]);
        viewUser = new int[maxView + 1];
        Arrays.fill(viewUser, -1);
        views.sort(Comparator.comparingLong((long[] v) -> v[0]).thenComparingLong(v -> v[1]));
        viewAt = new long[views.size()];
        int[] byTime = new int[views.size()];
        for (int i = 0; i < views.size(); i++) {
            long[] v = views.get(i);
            viewUser[(int) v[1]] = movIdx[(int) v[2]];
            viewAt[i] = v[0];
            byTime[i] = movIdx[(int) v[2]];
            recs.activity[byTime[i]]++;
        }
        viewRecByTime = byTime;
    }

    /** Просмотры по времени (для сбоев): момент и запись зрителя. */
    int[] viewRecByTime;

    // ---------------------------------------------------------------- «Вигрид»

    private void game() throws IOException {
        recs.beginSource(Recs.GAM);
        gamIdx = new int[2_000_000];
        Arrays.fill(gamIdx, -1);
        read("game_players", r -> {
            long id = r.getLong("id");
            int i = recs.add(Recs.GAM, id);
            if (id >= gamIdx.length) gamIdx = grow(gamIdx, id);
            gamIdx[(int) id] = i;
            recs.display[i] = r.get("nickname");
            recs.country[i] = recs.names.id(r.get("country_code"));
            if (!r.isNull("city_id")) recs.city[i] = (int) r.getLong("city_id");
            if (!r.isNull("birth_year")) recs.year[i] = (short) r.getInt("birth_year");
            recs.en[i] = (byte) ("ru".equals(r.get("language")) ? 0 : 1);
            recs.created[i] = r.getLong("created_at");
        });
        recs.endSource(Recs.GAM);
        read("game_links", r -> {
            int a = gamIdx[(int) r.getLong("player_id")], b = movIdx[(int) r.getLong("movie_user_id")];
            links.add(new Link(b, a, "game_link", r.get("id")));
        });
        read("game_regions", r -> regions.add(new Region(r.getInt("id"), r.get("name_ru"), r.getLong("city_id"))));
        List<long[]> incidents = new ArrayList<>();
        read("game_incidents", r -> incidents.add(new long[]{r.getLong("id"), r.getLong("region_id"), r.getLong("starts_at"),
                r.getLong("ends_at")}));
        read("game_purchases", r -> {
            long id = r.getLong("id");
            int rec = gamIdx[(int) r.getLong("player_id")];
            recs.activity[rec] += 2;
            String st = r.get("status");
            int kind = switch (st) {
                case "failed" -> Kinds.GAM_FAILED;
                case "refunded" -> Kinds.GAM_REFUNDED;
                case "chargeback" -> Kinds.GAM_CHARGEBACK;
                default -> -1;
            };
            if (kind < 0 || !pick(kind, id)) return;
            long at = kind == Kinds.GAM_FAILED ? r.getLong("completed_at") : r.getLong("refunded_at");
            Ev v = ev(kind, rec, at, r.get("number"));
            v.amount = r.getMinor("amount");
        });
        read("game_sanctions", r -> {
            long id = r.getLong("id");
            int rec = gamIdx[(int) r.getLong("player_id")];
            String kind = r.get("kind");
            if (!r.isNull("appealed_at")) {
                Ev v = ev(Kinds.GAM_APPEAL, rec, r.getLong("appealed_at"), Long.toString(id));
                v.until = r.moment(r.col("revoked_at"));
                v.flag = v.until > 0 ? 1 : 0;
            } else if ((kind.equals("temp_ban") || kind.equals("perm_ban") || kind.equals("payment_lock")) && pick(Kinds.GAM_BAN, id)) {
                ev(Kinds.GAM_BAN, rec, r.getLong("issued_at"), Long.toString(id));
            }
        });
        read("game_reports", r -> {
            long id = r.getLong("id");
            if (pick(Kinds.GAM_REPORT, id)) ev(Kinds.GAM_REPORT, gamIdx[(int) r.getLong("reporter_id")], r.getLong("reported_at"), Long.toString(id));
        });
        Truth.gameOutages(this, incidents);
    }

    // ---------------------------------------------------------------- «Девять миров»

    final Map<Long, Set<Integer>> clubsByCity = new HashMap<>();

    private void sport() throws IOException {
        read("sport_clubs", r -> {
            clubNames.put(r.getInt("id"), r.get("name_ru"));
            clubsByCity.computeIfAbsent(r.getLong("city_id"), k -> new java.util.TreeSet<>()).add(r.getInt("id"));
        });
        recs.beginSource(Recs.SPT);
        sptIdx = new int[1_600_000];
        Arrays.fill(sptIdx, -1);
        read("sport_fans", r -> {
            long id = r.getLong("id");
            int i = recs.add(Recs.SPT, id);
            if (id >= sptIdx.length) sptIdx = grow(sptIdx, id);
            sptIdx[(int) id] = i;
            recs.first[i] = recs.names.id(r.get("first_name"));
            recs.last[i] = recs.names.id(r.get("last_name"));
            recs.sex[i] = Recs.sexOf(r.get("sex"));
            recs.year[i] = (short) r.getInt("birth_year");
            recs.city[i] = (int) r.getLong("city_id");
            recs.created[i] = Period.epochOf(LocalDate.parse(r.get("since")).atTime(12, 0), Period.MOSCOW);
            recs.key2(i, r.isNull("club_id") ? 0 : r.getInt("club_id"));
        });
        recs.endSource(Recs.SPT);
        Map<Integer, String> matchTitle = new HashMap<>();
        Map<Integer, Long> matchStart = new HashMap<>();
        read("sport_matches", r -> {
            int id = r.getInt("id");
            matchTitle.put(id, clubNames.get(r.getInt("home_club_id")) + " — " + clubNames.get(r.getInt("away_club_id")));
            if (!r.isNull("scheduled_at")) matchStart.put(id, r.getLong("scheduled_at"));
        });
        this.matchTitle = matchTitle;
        List<long[]> changes = new ArrayList<>();
        read("sport_changes", r -> {
            String k = r.get("kind");
            if (!k.equals("tv") && !k.equals("weather")) return;
            changes.add(new long[]{r.getLong("id"), r.getLong("match_id"), r.getLong("changed_at"), k.equals("weather") ? 1 : 0});
        });
        Map<Long, List<long[]>> changesByMatch = new HashMap<>();
        for (long[] c : changes) changesByMatch.computeIfAbsent(c[1], k -> new ArrayList<>()).add(c);
        read("sport_orders", r -> {
            long id = r.getLong("id");
            int rec = sptIdx[(int) r.getLong("fan_id")];
            recs.activity[rec]++;
            String st = r.get("status");
            if (st.equals("declined") && pick(Kinds.SPT_DECLINED, id)) {
                ev(Kinds.SPT_DECLINED, rec, r.getLong("ordered_at"), Long.toString(id)).amount = r.getMinor("amount");
            } else if (st.equals("refunded") && !r.isNull("refunded_at") && pick(Kinds.SPT_REFUNDED, id)) {
                ev(Kinds.SPT_REFUNDED, rec, r.getLong("refunded_at"), Long.toString(id)).amount = r.getMinor("amount");
            }
            if (st.equals("paid") && r.get("kind").equals("match")) {
                List<long[]> cs = changesByMatch.get(r.getLong("match_id"));
                if (cs == null) return;
                long ordered = r.getLong("ordered_at");
                for (long[] c : cs) {
                    int kind = c[3] == 1 ? Kinds.SPT_WEATHER : Kinds.SPT_POSTPONED;
                    if (ordered < c[2] && pick(kind, id * 31 + c[0])) {
                        Ev v = ev(kind, rec, c[2], Long.toString(c[0]));
                        v.amount = r.getMinor("amount");
                        v.flag = (int) c[1];
                    }
                }
            }
        });
        read("sport_entries", r -> {
            int res = r.col("result");
            if (!r.is(res, "invalid") && !r.is(res, "wrong_match") && !r.is(res, "duplicate")) return;
            long id = r.getLong("id");
            if (r.isNull("fan_id") || !pick(Kinds.SPT_ENTRY, id)) return;
            Ev v = ev(Kinds.SPT_ENTRY, sptIdx[(int) r.getLong("fan_id")], r.getLong("at"), Long.toString(id));
            v.category = "entry." + r.get(res);
            v.flag = r.getInt("match_id");
        });
        List<long[]> bviews = new ArrayList<>();
        Map<Long, Long> broadcastMatch = new HashMap<>();
        read("sport_broadcasts", r -> broadcastMatch.put(r.getLong("id"), r.getLong("match_id")));
        read("sport_views", r -> bviews.add(new long[]{r.getLong("started_at"), r.getLong("id"), r.getLong("user_id")}));
        bviews.sort(Comparator.comparingLong((long[] v) -> v[0]).thenComparingLong(v -> v[1]));
        broadcastViews = bviews;
    }

    Map<Integer, String> matchTitle;
    /** Просмотры эфиров (момент, id, пользователь Movie) — для сбоев «Свартальвхейма». */
    List<long[]> broadcastViews;

    public String matchTitle(int match) {
        return matchTitle == null ? null : matchTitle.get(match);
    }

    // ---------------------------------------------------------------- авиа

    /** Брони, первые пассажиры которых — клиенты «Драупнира»: номер, сумма, имя, сорванные рейсы. */
    static final class Air {
        final TreeMap<String, long[]> picked = new TreeMap<>();
        final Map<String, String> names = new HashMap<>();
    }

    private Air air(Map<String, long[]> refs) throws IOException {
        Air air = new Air();
        // Отменённые рейсы и задержанные на 2 ч и больше — момент: плановый вылет или фактический.
        Map<Integer, Long> cancelled = new HashMap<>();
        read("flights", r -> {
            if (r.get("status").equals("Cancelled")) {
                cancelled.put(r.getInt("flight_id"), r.getLong("scheduled_departure"));
                return;
            }
            int ad = r.col("actual_departure");
            if (r.isNull(ad)) return;
            long late = r.getLong(ad) - r.getLong("scheduled_departure");
            if (late >= 2 * 3600) cancelled.put(r.getInt("flight_id"), r.getLong(ad));
        });
        stat("air.disrupted_flights", cancelled.size());
        int k = BankPeople.airPassengers(BankPeople.HOME_COUNTRY, 1.0);
        PriorityQueue<Object[]> heap = new PriorityQueue<>((a, b) -> Double.compare((double) b[0], (double) a[0]));
        read("bookings", r -> {
            int cc = r.col("first_passenger_country_code");
            if (!r.is(cc, BankPeople.HOME_COUNTRY)) return;
            long at = r.getLong("book_date");
            if (at < from || at >= now) return;
            String ref = r.get("book_ref");
            double u = BankPeople.airDraw(ref);
            if (heap.size() >= k && (double) heap.peek()[0] <= u) return;
            heap.add(new Object[]{u, ref, at, r.getMinor("total_amount"), r.get("first_passenger_name")});
            if (heap.size() > k) heap.poll();
        });
        for (Object[] o : heap) {
            air.picked.put((String) o[1], new long[]{(long) o[2], (long) o[3]});
            air.names.put((String) o[1], (String) o[4]);
        }
        recs.beginSource(Recs.AIR);
        long n = 0;
        for (Map.Entry<String, long[]> e : air.picked.entrySet()) {
            int i = recs.add(Recs.AIR, ++n);
            airIdx.put(e.getKey(), i);
            recs.display[i] = air.names.get(e.getKey());
            recs.handle[i] = e.getKey();
            recs.created[i] = e.getValue()[0];
            refs.put(e.getKey(), new long[]{i, e.getValue()[1]});
        }
        recs.endSource(Recs.AIR);
        Map<String, String> ticketBook = new HashMap<>();
        read("air_tickets", r -> {
            String b = r.get("book_ref");
            if (air.picked.containsKey(b)) ticketBook.put(r.get("ticket_no"), b);
        });
        Map<String, long[]> bookCancelled = new TreeMap<>();
        read("segments", r -> {
            String b = ticketBook.get(r.get("ticket_no"));
            if (b == null) return;
            Long dep = cancelled.get(r.getInt("flight_id"));
            if (dep != null) bookCancelled.putIfAbsent(b, new long[]{r.getInt("flight_id"), dep});
        });
        for (Map.Entry<String, long[]> e : bookCancelled.entrySet()) {
            if (!pick(Kinds.AIR_FLIGHT, e.getKey())) continue;
            Ev v = ev(Kinds.AIR_FLIGHT, airIdx.get(e.getKey()), e.getValue()[1], e.getKey());
            v.amount = air.picked.get(e.getKey())[1];
            v.flag = (int) e.getValue()[0];
        }
        stat("air.picked", air.picked.size());
        stat("air.cancelled_bookings", bookCancelled.size());
        return air;
    }

    // ---------------------------------------------------------------- «Драупнир»

    int[] loginRec;
    /** Карта «Драупнира» → запись клиента. */
    int[] cardRec;
    int[] accountRec;
    final Map<Long, String> accountMask = new HashMap<>();
    /** Клиент «Драупнира» → [индекс записи] для правила биржи: id клиента, вес, «база ЦБ». */
    final List<long[]> exchangePicked = new ArrayList<>();
    String homeBankName;

    private void bank(Map<String, long[]> airRefs, Air air) throws IOException {
        read("bank_banks", r -> {
            if (r.getLong("id") == ExchangeUsers.HOME_BANK) homeBankName = r.get("name");
        });
        Set<Long> cbClients = new HashSet<>();
        List<long[]> fraud = new ArrayList<>();
        read("bank_fraud_checks", r -> {
            if (r.get("rule").equals("cb_base")) cbClients.add(r.getLong("client_id"));
            fraud.add(new long[]{r.getLong("id"), r.getLong("client_id"), r.get("decision").equals("suspend") ? 1 : r.get("decision").equals("refuse") ? 2 : 0,
                    r.moment(r.col("decided_at")), r.get("outcome").equals("released") ? 1 : 0});
        });
        recs.beginSource(Recs.BNK);
        bnkIdx = new int[500_000];
        Arrays.fill(bnkIdx, -1);
        List<long[]> eligible = new ArrayList<>();
        double[] total = new double[1];
        read("bank_clients", r -> {
            long id = r.getLong("id");
            long bank = r.getLong("bank_id");
            String sex = r.get("sex");
            if (bank != ExchangeUsers.HOME_BANK) {
                String cc = bankCountry(bank);
                foreignNames.computeIfAbsent(cc, k -> new ArrayList<>()).add(new String[]{r.get("first_name"), r.get("last_name"), sex});
                return;
            }
            int i = recs.add(Recs.BNK, id);
            if (id >= bnkIdx.length) bnkIdx = grow(bnkIdx, id);
            bnkIdx[(int) id] = i;
            recs.first[i] = recs.names.id(r.get("first_name"));
            recs.last[i] = recs.names.id(r.get("last_name"));
            recs.middle[i] = recs.names.id(r.get("middle_name"));
            recs.sex[i] = Recs.sexOf(sex);
            LocalDate b = LocalDate.parse(r.get("birth_date"));
            recs.bday[i] = (int) b.toEpochDay();
            recs.year[i] = (short) b.getYear();
            recs.city[i] = (int) r.getLong("city_id");
            LocalDate joined = LocalDate.parse(r.get("joined_on"));
            recs.created[i] = Period.epochOf(joined.atTime(10, 0), Period.MOSCOW);
            if (!r.isNull("middle_name")) middlePool.get(recs.sex[i] == 2 ? 1 : 0).merge(r.get("middle_name"), 1, Integer::sum);
            LocalDate left = r.isNull("left_on") ? null : LocalDate.parse(r.get("left_on"));
            if (ExchangeUsers.eligible(joined, left)) {
                City c = cities.get(r.getLong("city_id"));
                long pop = c != null && c.country().equals("RUS") ? c.population() : 0;
                double w = ExchangeUsers.weight(sex, b.getYear(), pop);
                total[0] += w;
                eligible.add(new long[]{id, Double.doubleToLongBits(w)});
            }
        });
        recs.endSource(Recs.BNK);
        for (long[] e : eligible) {
            if (ExchangeUsers.picked(e[0], Double.longBitsToDouble(e[1]), total[0], cbClients.contains(e[0]), 1.0)) {
                exchangePicked.add(new long[]{e[0]});
            }
        }
        stat("crp.rule_clients", exchangePicked.size());
        accountRec = new int[900_000];
        Arrays.fill(accountRec, -1);
        read("bank_accounts", r -> {
            if (r.getLong("bank_id") != ExchangeUsers.HOME_BANK) return;
            long id = r.getLong("id");
            if (id >= accountRec.length) accountRec = grow(accountRec, id);
            accountRec[(int) id] = bnkIdx[(int) r.getLong("client_id")];
            accountMask.put(id, r.get("number_mask"));
        });
        cardRec = new int[900_000];
        Arrays.fill(cardRec, -1);
        read("bank_cards", r -> {
            long id = r.getLong("id"), acc = r.getLong("account_id");
            if (id >= cardRec.length) cardRec = grow(cardRec, id);
            int rec = acc < accountRec.length ? accountRec[(int) acc] : -1;
            cardRec[(int) id] = rec;
            if (rec < 0 || r.isNull("blocked_at")) return;
            String reason = r.get("block_reason");
            if ((reason.equals("lost") || reason.equals("stolen")) && inWindow(r.getLong("blocked_at")) && pick(Kinds.BNK_CARD_LOST, id)) {
                Ev v = ev(Kinds.BNK_CARD_LOST, rec, r.getLong("blocked_at"), Long.toString(id));
                v.flag = reason.equals("stolen") ? 1 : 0;
            }
        });
        for (long[] f : fraud) {
            int rec = f[1] < bnkIdx.length ? bnkIdx[(int) f[1]] : -1;
            if (rec < 0 || f[2] == 0 || f[3] == 0) continue;
            int kind = f[2] == 1 ? Kinds.BNK_SUSPEND : Kinds.BNK_REFUSE;
            if (!pick(kind, f[0])) continue;
            Ev v = ev(kind, rec, f[3], Long.toString(f[0]));
            v.until = f[3];
            v.flag = (int) f[4];
        }
        bankOperations(airRefs);
        read("bank_devices", r -> {
        });
        loginRec = new int[17_000_000];
        read("bank_logins", r -> {
            long id = r.getLong("id");
            if (id >= loginRec.length) loginRec = Arrays.copyOf(loginRec, (int) (id * 3 / 2));
            long c = r.getLong("client_id");
            int rec = c < bnkIdx.length ? bnkIdx[(int) c] : -1;
            loginRec[(int) id] = rec + 1;
            if (rec >= 0 && r.get("result").equals("blocked") && pick(Kinds.BNK_LOGIN_BLOCKED, id)) {
                ev(Kinds.BNK_LOGIN_BLOCKED, rec, r.getLong("at"), Long.toString(id));
            }
        });
    }

    private static final String[] BANK_COUNTRY = {null, "RUS", "USA", "GBR", "DEU", "FRA", "ITA", "ESP", "BRA", "CHN", "IND",
            "JPN", "KOR", "TUR", "ARE"};

    static String bankCountry(long bank) {
        return bank > 0 && bank < BANK_COUNTRY.length ? BANK_COUNTRY[(int) bank] : "USA";
    }

    /**
     * Операции по картам: отказы клиентов «Драупнира» (поводы), двойное списание, поздний возврат «Кременъ»;
     * ключи соседей в {@code reference} — доказательства связей банка с магазином, кино и авиа.
     */
    private void bankOperations(Map<String, long[]> airRefs) throws IOException {
        // ключи, по которым банк узнаёт людей соседей: заказ «Кременъ», оплата Movie, бронь
        Map<String, long[]> refs = new HashMap<>(airRefs);
        for (Map.Entry<Long, long[]> e : storeOrderAmounts.entrySet()) {
            long[] amts = e.getValue();
            long[] v = new long[2 + amts.length];
            v[0] = orderRec[(int) (long) e.getKey()];
            v[1] = -1;
            System.arraycopy(amts, 0, v, 2, amts.length);
            refs.put(Long.toString(e.getKey()), v);
        }
        Set<Long> bankViewers = Truth.bankViewers(this);
        for (Map.Entry<Long, long[]> e : moviePayAmounts.entrySet()) {
            long[] p = e.getValue();
            if (!bankViewers.contains(p[0])) continue;
            refs.putIfAbsent(Long.toString(e.getKey()), new long[]{movIdx[(int) p[0]], -2, p[1]});
        }
        long[] lastAt = new long[cardRec.length], lastAmt = new long[cardRec.length];
        long[] lastMerchant = new long[cardRec.length];
        long[] counts = new long[4];
        read("bank_operations", r -> {
            if (r.isNull(1)) return;
            int card = r.getInt(1);
            int rec = card < cardRec.length ? cardRec[card] : -1;
            if (rec < 0) return;
            int st = 5, kd = 4;
            if (r.is(st, "declined")) {
                String reason = r.get(6);
                int kind = switch (reason) {
                    case "suspected_fraud" -> Kinds.BNK_DECL_FRAUD;
                    case "card_blocked" -> Kinds.BNK_DECL_BLOCKED;
                    case "limit_exceeded" -> Kinds.BNK_DECL_LIMIT;
                    case "card_expired" -> Kinds.BNK_DECL_EXPIRED;
                    case "insufficient_funds" -> Kinds.BNK_DECL_FUNDS;
                    default -> -1;
                };
                long id = r.getLong(0);
                if (kind >= 0 && pick(kind, id)) {
                    long at = r.getLong(11);
                    if (inWindow(at)) ev(kind, rec, at, Long.toString(id)).amount = Math.abs(r.getMinor(7));
                }
                return;
            }
            long at = r.getLong(11);
            long amount = Math.abs(r.getMinor(7));
            if (r.is(kd, "purchase")) {
                long m = r.isNull(3) ? 0 : r.getLong(3);
                if (lastMerchant[card] == m && m != 0 && lastAmt[card] == amount && at - lastAt[card] <= 60 && at > lastAt[card]) {
                    long id = r.getLong(0);
                    counts[0]++;
                    if (pick(Kinds.BNK_DOUBLE, id) && inWindow(at)) ev(Kinds.BNK_DOUBLE, rec, at, Long.toString(id)).amount = amount;
                }
                lastAt[card] = at;
                lastAmt[card] = amount;
                lastMerchant[card] = m;
            }
            if (r.isNull(12)) return;
            String ref = r.get(12);
            long[] t = refs.get(ref);
            if (t == null) return;
            boolean match = false;
            for (int i = (t[1] < 0 ? 2 : 1); i < t.length; i++) if (t[i] == amount) match = true;
            if (!match && !r.is(kd, "refund")) return;
            counts[1]++;
            // доказательство — только операция на сумму соседа (номера заказов магазина и платежей кино могут совпасть;
            // возврат на другую сумму — не доказательство, но поздний возврат по нему ищется)
            if (match) Truth.bankEvidence(this, (int) t[0], rec, t[1] == -1 ? "bank_store_ref" : t[1] == -2 ? "bank_movie_ref" : "bank_air_ref", ref);
            if (t[1] == -1 && r.is(kd, "refund")) {
                Long decided = storeRefundAt.get(Long.parseLong(ref));
                if (decided != null && at > decided + 30 * DAY) {
                    counts[2]++;
                    if (pick(Kinds.BNK_LATE_REFUND, Long.parseLong(ref)) && inWindow(decided + 10 * DAY)) {
                        Ev v = ev(Kinds.BNK_LATE_REFUND, rec, decided + 10 * DAY, ref);
                        v.until = at;
                        v.amount = amount;
                    }
                }
            }
        });
        stat("bnk.double_charges", counts[0]);
        stat("bnk.reference_hits", counts[1]);
        stat("bnk.late_store_refunds", counts[2]);
    }

    // ---------------------------------------------------------------- «Хвергельмир»

    private void net() throws IOException {
        Map<Integer, Integer> tenantBrand = new HashMap<>();
        read("net_tenants", r -> {
            String code = r.get("code");
            int b = switch (code) {
                case "svartalfheim" -> 6;
                case "kremen" -> 0;
                case "draupnir" -> 1;
                default -> -1;
            };
            if (b >= 0) tenantBrand.put(r.getInt("id"), b);
        });
        read("net_services", r -> {
        });
        Map<Integer, String> routeRef = new HashMap<>();
        read("net_routes", r -> {
            String k = r.get("ref_kind");
            if (k.equals("order") || k.equals("view") || k.equals("login")) routeRef.put(r.getInt("id"), k);
        });
        read("net_incidents", r -> {
            int sev = r.getInt("severity");
            Integer b = tenantBrand.get(r.getInt("tenant_id"));
            if (sev > 3 || b == null) return;
            long started = r.getLong("started_at");
            if (started < from || started >= now) return;
            netIncidents.add(new NetIncident(r.getLong("id"), sev, r.get("title"), b, started, r.getLong("detected_at"),
                    r.isNull("resolved_at") ? now : r.getLong("resolved_at"), r.get("detected_by").equals("customer")));
        });
        read("net_incident_services", r -> {
        });
        netIncidents.sort(Comparator.comparingLong(NetIncident::started).thenComparingLong(NetIncident::id));
        long[] wFrom = new long[netIncidents.size()], wTo = new long[netIncidents.size()];
        for (int i = 0; i < wFrom.length; i++) {
            wFrom[i] = netIncidents.get(i).started();
            wTo[i] = netIncidents.get(i).resolved();
        }
        Set<Long> seen = new HashSet<>();
        long[] hits = new long[1];
        read("net_requests", r -> {
            int status = r.getInt(7);
            if (status < 500 && status != 429) return;
            if (r.isNull(6)) return;
            String k = routeRef.get(r.getInt(5));
            if (k == null) return;
            long at = r.getLong(1);
            int w = -1;
            for (int i = 0; i < wFrom.length; i++) {
                if (wFrom[i] > at) break;
                if (at < wTo[i]) w = i;
            }
            if (w < 0) return;
            NetIncident inc = netIncidents.get(w);
            long ref = r.getLong(6);
            int rec = switch (k) {
                case "order" -> ref < orderRec.length ? orderRec[(int) ref] : -1;
                case "view" -> ref < viewUser.length ? viewUser[(int) ref] : -1;
                default -> ref < loginRec.length ? loginRec[(int) ref] - 1 : -1;
            };
            if (rec < 0) return;
            int brand = Recs.BRAND[recs.src[rec]];
            if (brand != inc.brand()) return;
            hits[0]++;
            long dedup = inc.id() * 10_000_000_000L + recs.id(rec);
            if (!seen.add(dedup)) return;
            double p = inc.severity() == 1 ? Math.min(0.95, 0.08 * Kinds.SCALE) : Kinds.get(Kinds.NET_EDGE).p();
            if (pick.at(Kinds.NET_EDGE, dedup).nextDouble() >= p) return;
            Ev v = ev(Kinds.NET_EDGE, rec, at, r.get(0));
            v.brand = brand;
            v.category = brand == 6 ? "playback.not_playing" : "site.down";
            v.table = "http_requests";
            v.until = inc.resolved();
            v.flag = w;
        });
        stat("net.edge_errors_in_windows", hits[0]);
        for (int i = 0; i < netIncidents.size(); i++) {
            NetIncident inc = netIncidents.get(i);
            if (inc.severity() > 2) continue;
            Ev v = ev(Kinds.NET_PROBLEM, -1, inc.detected(), Long.toString(inc.id()));
            v.brand = 7;
            v.until = inc.resolved();
            v.flag = i;
        }
    }

    // ---------------------------------------------------------------- «Гротти»

    /** Реквизиты «Драупнира» пользователя биржи: маска счёта и держатель. */
    final Map<Long, List<String[]>> cryptoDetails = new HashMap<>();

    private void crypto() throws IOException {
        recs.beginSource(Recs.CRP);
        crpIdx = new int[260_000];
        Arrays.fill(crpIdx, -1);
        read("crypto_users", r -> {
            String kind = r.get("kind");
            if (!kind.equals("person") && !kind.equals("merchant")) return;
            long id = r.getLong("id");
            int i = recs.add(Recs.CRP, id);
            if (id >= crpIdx.length) crpIdx = grow(crpIdx, id);
            crpIdx[(int) id] = i;
            recs.first[i] = recs.names.id(r.get("first_name"));
            recs.last[i] = recs.names.id(r.get("last_name"));
            recs.middle[i] = recs.names.id(r.get("middle_name"));
            recs.sex[i] = Recs.sexOf(r.get("sex"));
            if (!r.isNull("birth_date")) {
                LocalDate b = LocalDate.parse(r.get("birth_date"));
                recs.bday[i] = (int) b.toEpochDay();
                recs.year[i] = (short) b.getYear();
            }
            if (!r.isNull("city_id")) recs.city[i] = (int) r.getLong("city_id");
            recs.created[i] = r.getLong("registered_at");
        });
        recs.endSource(Recs.CRP);
        read("crypto_kyc", r -> {
            if (!r.get("result").equals("rejected")) return;
            long id = r.getLong("id");
            int rec = rec(crpIdx, r.getLong("user_id"));
            if (rec >= 0 && !r.isNull("decided_at") && pick(Kinds.CRP_KYC, id)) ev(Kinds.CRP_KYC, rec, r.getLong("decided_at"), Long.toString(id));
        });
        read("crypto_details", r -> {
            if (!homeBankName.equals(r.get("bank_name"))) return;
            cryptoDetails.computeIfAbsent(r.getLong("user_id"), k -> new ArrayList<>()).add(new String[]{r.get("account_mask"), r.get("holder_name")});
        });
        read("crypto_p2p", r -> {
            int rec = rec(crpIdx, r.getLong("taker_id"));
            if (rec >= 0) recs.activity[rec]++;
            if (r.isNull("dispute_opened_at") || rec < 0) return;
            long id = r.getLong("id");
            Ev v = ev(Kinds.CRP_DISPUTE, rec, r.getLong("dispute_opened_at"), Long.toString(id));
            v.flag = r.get("dispute_result").equals("released") ? 1 : 0;
            v.until = r.moment(r.col(v.flag == 1 ? "released_at" : "cancelled_at"));
            if (!r.isNull("amount_rub")) v.amount = r.getMinor("amount_rub");
        });
        read("crypto_withdrawals", r -> {
            if (!r.get("status").equals("rejected")) return;
            long id = r.getLong("id");
            int rec = rec(crpIdx, r.getLong("user_id"));
            if (rec >= 0 && pick(Kinds.CRP_WITHDRAW, id)) {
                ev(Kinds.CRP_WITHDRAW, rec, r.isNull("decided_at") ? r.getLong("requested_at") : r.getLong("decided_at"), Long.toString(id));
            }
        });
        read("crypto_deposits", r -> {
            int seen = r.col("seen_at"), cred = r.col("credited_at");
            if (r.isNull(seen) || r.isNull(cred)) return;
            long s = r.getLong(seen), c = r.getLong(cred);
            if (c - s <= 3600) return;
            long id = r.getLong("id");
            int rec = rec(crpIdx, r.getLong("user_id"));
            if (rec >= 0 && pick(Kinds.CRP_DEPOSIT, id)) ev(Kinds.CRP_DEPOSIT, rec, s, Long.toString(id)).until = c;
        });
        read("crypto_fiat", r -> {
            if (!r.get("status").equals("rejected")) return;
            long id = r.getLong("id");
            int rec = rec(crpIdx, r.getLong("user_id"));
            if (rec >= 0 && pick(Kinds.CRP_FIAT, id)) ev(Kinds.CRP_FIAT, rec, r.getLong("created_at"), Long.toString(id)).amount = r.getMinor("amount");
        });
        read("crypto_aml", r -> {
            if (!r.get("decision").equals("blocked") || r.isNull("user_id")) return;
            long id = r.getLong("id");
            int rec = rec(crpIdx, r.getLong("user_id"));
            if (rec >= 0 && pick(Kinds.CRP_AML, id)) ev(Kinds.CRP_AML, rec, r.isNull("decided_at") ? r.getLong("created_at") : r.getLong("decided_at"), Long.toString(id));
        });
    }

    static int rec(int[] idx, long key) {
        return key >= 0 && key < idx.length ? idx[(int) key] : -1;
    }

    // ---------------------------------------------------------------- для истины

    public int storeRec(long customer) {
        return rec(stoIdx, customer);
    }

    public int movieRec(long user) {
        return rec(movIdx, user);
    }

    public int bankRec(long client) {
        return rec(bnkIdx, client);
    }

    public int cryptoRec(long user) {
        return rec(crpIdx, user);
    }

    public long now() {
        return now;
    }

    public long from() {
        return from;
    }

    public Config config() {
        return cfg;
    }

    public Map<Long, Long> storeCityWorld() {
        return storeCityWorld;
    }

    public Map<Long, Set<Integer>> clubsByCity() {
        return clubsByCity;
    }

    /** Ссылка для проверки: записи двух людей «не одного человека» — признак союза истины. */
    public static boolean storeFan(long customerId) {
        return StoreFans.isFan(customerId);
    }
}
