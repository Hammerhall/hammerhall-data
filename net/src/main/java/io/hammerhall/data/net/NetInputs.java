package io.hammerhall.data.net;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.net.io.TsvIn;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Входы набора — полные выпуски World, авиа, «Кременъ», Movie и банка. Каждый файл читается один раз: сумма
 * {@code sha256_tsv} сверяется с паспортом, из строк берётся только нужное краю — моменты, номера, город, устройство, итог.
 * События хранятся столбцами примитивов (десятки миллионов строк). Профиль на разбор не влияет: входы у всех профилей
 * полные, и сводки провайдера считают всех людей; кого из людей писать строками — решают модули по хешу ключа человека.
 *
 * <p>⚠️ Банк ({@code banks}, {@code bank_clients}, {@code bank_devices}, {@code bank_logins}) — вход как все: его
 * перевыпуск — новые суммы в паспорте и в {@link #INPUTS}, пересборка без правки кода.
 */
public final class NetInputs {
    /** Вход: имя в паспорте, файл, выпуск, эталон sha256_tsv. */
    public record In(String name, String file, String release, String sha256Tsv) {
        public Dataset.Input input() {
            return new Dataset.Input(name, file, sha256Tsv, null);
        }
    }

    public static final List<In> INPUTS = List.of(
            new In("cities", "cities.tsv.gz", "wld-data-v1", "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f"),
            new In("airports", "airports.tsv.gz", "air-data-v1", "97cc510bc0c24e7eb14abf0c44b9f0cae875e4bcec66cf8cf46e2d0eca89aa10"),
            new In("store_cities", "cities.tsv.gz", "sto-data-v1", "d8bbfdf8b08a6df360922c55698e2789835b71f2d1da81c967c9ccd3a8931cee"),
            new In("store_customers", "customers.tsv.gz", "sto-data-v1", "680921a43b98a29438a28654af497342fd557b8321df709656409c970c64eaa5"),
            new In("store_products", "products.tsv.gz", "sto-data-v1", "f690392add429cb2ac341cc924d3009108f274dae1e8627900fca9517bd5f6bf"),
            new In("store_sessions", "sessions.tsv.gz", "sto-data-v1", "05be9c171c8a484db347d3fd2c59c1cdb9a06245268e95172792dd4d5e9b4177"),
            new In("store_orders", "orders.tsv.gz", "sto-data-v1", "7d24b2e3cdcc2737a0016b833c515e25bc042be9f154ba3e5bb8997b5c6a5b3f"),
            new In("store_payments", "payments.tsv.gz", "sto-data-v1", "c272e59a5ae80836cbd6611bd030b0d3e765804b772366cb628ae0b0f7e739b0"),
            new In("movie_users", "users.tsv.gz", "mov-data-v1", "db960fbae57790607294fc8cef64ad104acdee4147ac375d7181066b7fe69517"),
            new In("movie_devices", "devices.tsv.gz", "mov-data-v1", "f1f811e549803cd199211fc859cf6beb0d4967de17dee5cf2bdcbcb7a85e934d"),
            new In("movie_views", "views.tsv.gz", "mov-data-v1", "45610fc8315f0270f90af016c66e2b00dfc96423b7743cc5e4cc90031fc55a69"),
            new In("movie_episodes", "original_episodes.tsv.gz", "mov-data-v1", "a8601dd9c03ec82c4b5534b5e03a6442c3b4643b1cfb771574ae26723de238bc"),
            new In("banks", "banks.tsv.gz", "bnk-data-v1", "6b36700ce99f45ef8f0435303e5ce8dab71ea2d4bc719229ad999cdd53055f4c"),
            new In("bank_clients", "clients.tsv.gz", "bnk-data-v1", "184c977339998f7c15dc08ca5189ab8d40575bf41c7852e2b0697d715bcc900e"),
            new In("bank_devices", "devices.tsv.gz", "bnk-data-v1", "db872621555b7ab87e60f23795ed0e924e7cc67e51a4b0ada1c5fa5eb1546ddf"),
            new In("bank_logins", "logins.tsv.gz", "bnk-data-v1", "004e9b86f5ee44db2c6026cce087d4c019db1ead14f7dd475b2ba484320087e8"));

    // ---------------------------------------------------------------- коды перечислений входов

    public static final String[] STORE_DEVICES = {"desktop", "mobile_web", "tablet", "app"};
    public static final String[] STORE_CHANNELS = {"web", "app", "phone"};
    public static final String[] PAY_METHODS = {"card", "sbp", "installment", "cash_on_delivery", "gift_card", "points"};
    public static final String[] PAY_STATUSES = {"authorized", "succeeded", "failed", "refunded", "cancelled"};
    public static final String[] MOVIE_KINDS = {"tv", "phone", "tablet", "browser", "set_top_box"};
    public static final String[] MOVIE_OS = {"android", "ios", "ipados", "windows", "macos", "linux", "tizen", "webos",
            "android_tv", "tvos"};
    public static final String[] QUALITIES = {"SD", "HD", "FHD", "UHD"};
    public static final String[] BANK_PLATFORMS = {"ios", "android", "web"};
    public static final String[] LOGIN_RESULTS = {"success", "wrong_password", "blocked"};

    static byte code(String[] dict, String v, String what) {
        for (int i = 0; i < dict.length; i++) if (dict[i].equals(v)) return (byte) i;
        throw new IllegalArgumentException(what + ": неизвестное значение «" + v + "»");
    }

    // ---------------------------------------------------------------- разобранное

    /** Город World. */
    public record City(long id, String name, String nameRu, String country, int population, double lat, double lon,
                       String timezone) {
    }

    /** Итог разбора входов одного прогона: справочники — объектами, события — столбцами примитивов. */
    public static final class Loaded {
        public final Map<Long, City> cities = new HashMap<>();
        /** Аэропорт → город World (у кого есть). */
        public final Map<String, Long> airportCity = new HashMap<>();
        /** Город World → главный аэропорт: ближайший к центру (первый по коду при равенстве). */
        public final Map<Long, String> cityAirport = new HashMap<>();
        /** Город «Кременъ» → город World (через аэропорт), федеральный округ. */
        public long[] storeCityWorld = new long[0];
        public String[] storeCityDistrict = new String[0];
        /** Клиент «Кременъ» → его город «Кременъ». */
        public short[] customerCity = new short[0];

        // товары «Кременъ»: id, категория, дни продаж [с, по)
        public int products;
        public int[] prodId, prodCategory, prodFrom, prodTo;
        // сессии «Кременъ»
        public int sessions;
        public int[] sesId, sesCustomer, sesStart, sesEnd;
        public byte[] sesDevice;
        public short[] sesCity;
        // заказы «Кременъ»
        public int orders;
        public int[] ordId, ordCustomer, ordSession, ordAt;
        public byte[] ordChannel;
        // платежи «Кременъ» — по (моменту, id)
        public int payments;
        public int[] payId, payOrder, payAt;
        public byte[] payMethod, payStatus;
        public boolean[] payRefund;

        // Movie
        public long[] userCity = new long[0];
        public byte[] deviceKind = new byte[0], deviceOs = new byte[0];
        public int views;
        public int[] viewId, viewUser, viewDevice, viewMovie, viewOriginal, viewStart, viewMin;
        public short[] viewEpisode;
        public byte[] viewQuality;
        public boolean[] viewCompleted;
        /** Премьеры серий: original_id, episode_no, released_at. */
        public final List<int[]> episodes = new ArrayList<>();

        // банк — только «Драупнир»
        public int draupnirBankId;
        public long[] clientCity = new long[0];
        public byte[] bankDevicePlatform = new byte[0];
        public int logins;
        public long[] loginId;
        public int[] loginClient, loginDevice, loginAt;
        public byte[] loginResult;
        public short[] loginCountry;
        /** Страны входов (alpha-3) по номеру. */
        public final List<String> countries = new ArrayList<>();

        public List<Map<String, Object>> manifest;

        public short country(String c) {
            int i = countries.indexOf(c);
            if (i < 0) {
                countries.add(c);
                i = countries.size() - 1;
            }
            return (short) i;
        }
    }

    private static Config lastConfig;
    private static Loaded last;

    private NetInputs() {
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
        if (last != null && cfg.inputs().equals(lastConfig.inputs())) return last;
        verify(cfg, false);
        return last;
    }

    // ---------------------------------------------------------------- разбор

    /** Номера строк по возрастанию (момент, номер строки) — сортировка примитивов, без объектов. */
    static int[] byTime(int[] at, int n) {
        long[] k = new long[n];
        for (int i = 0; i < n; i++) k[i] = ((long) at[i] << 32) | i;
        Arrays.sort(k);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = (int) k[i];
        return out;
    }

    private static int grow(int n) {
        return Math.max(16, n + (n >> 1));
    }

    private static Loaded parse(Config cfg, boolean strict) throws IOException {
        Loaded l = new Loaded();
        Map<String, TsvIn.Result> got = new HashMap<>();

        got.put("cities", TsvIn.read(cfg.input("cities"), h -> {
            int id = h.col("id"), name = h.col("name"), ru = h.col("name_ru"), cc = h.col("country_code"),
                    pop = h.col("population"), lat = h.col("latitude"), lon = h.col("longitude"), tz = h.col("timezone");
            return r -> l.cities.put(r.getLong(id), new City(r.getLong(id), r.get(name), r.get(ru), r.get(cc),
                    r.isNull(pop) ? 0 : r.getInt(pop), Double.parseDouble(r.get(lat)), Double.parseDouble(r.get(lon)),
                    r.get(tz)));
        }));
        Map<Long, double[]> best = new HashMap<>();
        got.put("airports", TsvIn.read(cfg.input("airports"), h -> {
            int code = h.col("airport_code"), city = h.col("city_id"), km = h.col("city_km");
            return r -> {
                if (r.isNull(city)) return;
                long c = r.getLong(city);
                String a = r.get(code);
                l.airportCity.put(a, c);
                double d = r.isNull(km) ? 999 : Double.parseDouble(r.get(km));
                double[] b = best.get(c);
                String cur = l.cityAirport.get(c);
                if (b == null || d < b[0] || (d == b[0] && a.compareTo(cur) < 0)) {
                    best.put(c, new double[]{d});
                    l.cityAirport.put(c, a);
                }
            };
        }));
        List<long[]> sc = new ArrayList<>();
        List<String> scd = new ArrayList<>();
        got.put("store_cities", TsvIn.read(cfg.input("store_cities"), h -> {
            int id = h.col("id"), ap = h.col("airport_code"), fd = h.col("federal_district");
            return r -> {
                Long w = l.airportCity.get(r.get(ap));
                sc.add(new long[]{r.getLong(id), w == null ? 0 : w});
                scd.add(r.get(fd));
            };
        }));
        int maxSc = 0;
        for (long[] x : sc) maxSc = (int) Math.max(maxSc, x[0]);
        l.storeCityWorld = new long[maxSc + 1];
        l.storeCityDistrict = new String[maxSc + 1];
        for (int i = 0; i < sc.size(); i++) {
            l.storeCityWorld[(int) sc.get(i)[0]] = sc.get(i)[1];
            l.storeCityDistrict[(int) sc.get(i)[0]] = scd.get(i);
        }

        got.put("store_customers", TsvIn.read(cfg.input("store_customers"), h -> {
            int id = h.col("id"), city = h.col("city_id");
            return r -> {
                int i = r.getInt(id);
                if (i >= l.customerCity.length) l.customerCity = Arrays.copyOf(l.customerCity, grow(i + 1));
                l.customerCity[i] = (short) r.getInt(city);
            };
        }));

        // товары: id, категория, продаётся с — по (для ссылок чтений каталога)
        List<int[]> prod = new ArrayList<>();
        got.put("store_products", TsvIn.read(cfg.input("store_products"), h -> {
            int id = h.col("id"), cat = h.col("category_id"), on = h.col("launched_on"), off = h.col("discontinued_on");
            return r -> prod.add(new int[]{r.getInt(id), r.getInt(cat), (int) java.time.LocalDate.parse(r.get(on)).toEpochDay(),
                    r.isNull(off) ? Integer.MAX_VALUE : (int) java.time.LocalDate.parse(r.get(off)).toEpochDay()});
        }));
        l.products = prod.size();
        l.prodId = new int[l.products];
        l.prodCategory = new int[l.products];
        l.prodFrom = new int[l.products];
        l.prodTo = new int[l.products];
        for (int i = 0; i < l.products; i++) {
            int[] x = prod.get(i);
            l.prodId[i] = x[0];
            l.prodCategory[i] = x[1];
            l.prodFrom[i] = x[2];
            l.prodTo[i] = x[3];
        }

        // сессии: id по времени начала
        int[][] s = {new int[1 << 20], new int[1 << 20], new int[1 << 20], new int[1 << 20]};
        byte[][] sd = {new byte[1 << 20]};
        short[][] scity = {new short[1 << 20]};
        int[] sn = {0};
        got.put("store_sessions", TsvIn.read(cfg.input("store_sessions"), h -> {
            int id = h.col("id"), cust = h.col("customer_id"), st = h.col("started_at"), en = h.col("ended_at"),
                    dev = h.col("device"), city = h.col("city_id");
            return r -> {
                int n = sn[0];
                if (n == s[0].length) {
                    for (int k = 0; k < 4; k++) s[k] = Arrays.copyOf(s[k], grow(n));
                    sd[0] = Arrays.copyOf(sd[0], grow(n));
                    scity[0] = Arrays.copyOf(scity[0], grow(n));
                }
                s[0][n] = r.getInt(id);
                s[1][n] = r.isNull(cust) ? 0 : r.getInt(cust);
                s[2][n] = r.getInt(st);
                s[3][n] = r.getInt(en);
                sd[0][n] = code(STORE_DEVICES, r.get(dev), "sessions.device");
                scity[0][n] = r.isNull(city) ? 0 : (short) r.getInt(city);
                sn[0] = n + 1;
            };
        }));
        l.sessions = sn[0];
        l.sesId = Arrays.copyOf(s[0], sn[0]);
        l.sesCustomer = Arrays.copyOf(s[1], sn[0]);
        l.sesStart = Arrays.copyOf(s[2], sn[0]);
        l.sesEnd = Arrays.copyOf(s[3], sn[0]);
        l.sesDevice = Arrays.copyOf(sd[0], sn[0]);
        l.sesCity = Arrays.copyOf(scity[0], sn[0]);
        s[0] = s[1] = s[2] = s[3] = null;

        int[][] o = {new int[1 << 20], new int[1 << 20], new int[1 << 20], new int[1 << 20]};
        byte[][] oc = {new byte[1 << 20]};
        int[] on = {0};
        got.put("store_orders", TsvIn.read(cfg.input("store_orders"), h -> {
            int id = h.col("id"), cust = h.col("customer_id"), ses = h.col("session_id"), ch = h.col("channel"),
                    at = h.col("created_at");
            return r -> {
                int n = on[0];
                if (n == o[0].length) {
                    for (int k = 0; k < 4; k++) o[k] = Arrays.copyOf(o[k], grow(n));
                    oc[0] = Arrays.copyOf(oc[0], grow(n));
                }
                o[0][n] = r.getInt(id);
                o[1][n] = r.getInt(cust);
                o[2][n] = r.isNull(ses) ? 0 : r.getInt(ses);
                o[3][n] = r.getInt(at);
                oc[0][n] = code(STORE_CHANNELS, r.get(ch), "orders.channel");
                on[0] = n + 1;
            };
        }));
        l.orders = on[0];
        l.ordId = Arrays.copyOf(o[0], on[0]);
        l.ordCustomer = Arrays.copyOf(o[1], on[0]);
        l.ordSession = Arrays.copyOf(o[2], on[0]);
        l.ordAt = Arrays.copyOf(o[3], on[0]);
        l.ordChannel = Arrays.copyOf(oc[0], on[0]);
        o[0] = o[1] = o[2] = o[3] = null;

        int[][] p = {new int[1 << 20], new int[1 << 20], new int[1 << 20]};
        byte[][] pb = {new byte[1 << 20], new byte[1 << 20]};
        boolean[][] pr = {new boolean[1 << 20]};
        int[] pn = {0};
        got.put("store_payments", TsvIn.read(cfg.input("store_payments"), h -> {
            int id = h.col("id"), ord = h.col("order_id"), m = h.col("method"), st = h.col("status"), am = h.col("amount"),
                    at = h.col("at");
            return r -> {
                int n = pn[0];
                if (n == p[0].length) {
                    for (int k = 0; k < 3; k++) p[k] = Arrays.copyOf(p[k], grow(n));
                    for (int k = 0; k < 2; k++) pb[k] = Arrays.copyOf(pb[k], grow(n));
                    pr[0] = Arrays.copyOf(pr[0], grow(n));
                }
                p[0][n] = r.getInt(id);
                p[1][n] = r.getInt(ord);
                p[2][n] = r.getInt(at);
                pb[0][n] = code(PAY_METHODS, r.get(m), "payments.method");
                pb[1][n] = code(PAY_STATUSES, r.get(st), "payments.status");
                pr[0][n] = r.get(am).startsWith("-");
                pn[0] = n + 1;
            };
        }));
        int np = pn[0];
        // по (моменту, id): во входе строки идут по id, поэтому номер строки при равном моменте — порядок id
        int[] order = byTime(p[2], np);
        l.payments = np;
        l.payId = new int[np];
        l.payOrder = new int[np];
        l.payAt = new int[np];
        l.payMethod = new byte[np];
        l.payStatus = new byte[np];
        l.payRefund = new boolean[np];
        for (int i = 0; i < np; i++) {
            int k = order[i];
            l.payId[i] = p[0][k];
            l.payOrder[i] = p[1][k];
            l.payAt[i] = p[2][k];
            l.payMethod[i] = pb[0][k];
            l.payStatus[i] = pb[1][k];
            l.payRefund[i] = pr[0][k];
        }
        p[0] = p[1] = p[2] = null;

        got.put("movie_users", TsvIn.read(cfg.input("movie_users"), h -> {
            int id = h.col("id"), city = h.col("city_id");
            return r -> {
                int i = r.getInt(id);
                if (i >= l.userCity.length) l.userCity = Arrays.copyOf(l.userCity, grow(i + 1));
                l.userCity[i] = r.isNull(city) ? 0 : r.getLong(city);
            };
        }));
        got.put("movie_devices", TsvIn.read(cfg.input("movie_devices"), h -> {
            int id = h.col("id"), kind = h.col("kind"), os = h.col("os");
            return r -> {
                int i = r.getInt(id);
                if (i >= l.deviceKind.length) {
                    l.deviceKind = Arrays.copyOf(l.deviceKind, grow(i + 1));
                    l.deviceOs = Arrays.copyOf(l.deviceOs, grow(i + 1));
                }
                l.deviceKind[i] = code(MOVIE_KINDS, r.get(kind), "devices.kind");
                l.deviceOs[i] = code(MOVIE_OS, r.get(os), "devices.os");
            };
        }));
        int[][] v = new int[7][1 << 20];
        short[][] ve = {new short[1 << 20]};
        byte[][] vq = {new byte[1 << 20]};
        boolean[][] vc = {new boolean[1 << 20]};
        int[] vn = {0};
        got.put("movie_views", TsvIn.read(cfg.input("movie_views"), h -> {
            int id = h.col("id"), user = h.col("user_id"), dev = h.col("device_id"), mov = h.col("movie_id"),
                    orig = h.col("original_id"), ep = h.col("episode_no"), st = h.col("started_at"), wm = h.col("watched_min"),
                    comp = h.col("completed"), q = h.col("quality");
            return r -> {
                int n = vn[0];
                if (n == v[0].length) {
                    for (int k = 0; k < 7; k++) v[k] = Arrays.copyOf(v[k], grow(n));
                    ve[0] = Arrays.copyOf(ve[0], grow(n));
                    vq[0] = Arrays.copyOf(vq[0], grow(n));
                    vc[0] = Arrays.copyOf(vc[0], grow(n));
                }
                v[0][n] = r.getInt(id);
                v[1][n] = r.getInt(user);
                v[2][n] = r.getInt(dev);
                v[3][n] = r.isNull(mov) ? 0 : r.getInt(mov);
                v[4][n] = r.isNull(orig) ? 0 : r.getInt(orig);
                v[5][n] = r.getInt(st);
                v[6][n] = r.getInt(wm);
                ve[0][n] = r.isNull(ep) ? 0 : (short) r.getInt(ep);
                vq[0][n] = code(QUALITIES, r.get(q), "views.quality");
                vc[0][n] = "t".equals(r.get(comp));
                vn[0] = n + 1;
            };
        }));
        l.views = vn[0];
        l.viewId = Arrays.copyOf(v[0], vn[0]);
        l.viewUser = Arrays.copyOf(v[1], vn[0]);
        l.viewDevice = Arrays.copyOf(v[2], vn[0]);
        l.viewMovie = Arrays.copyOf(v[3], vn[0]);
        l.viewOriginal = Arrays.copyOf(v[4], vn[0]);
        l.viewStart = Arrays.copyOf(v[5], vn[0]);
        l.viewMin = Arrays.copyOf(v[6], vn[0]);
        l.viewEpisode = Arrays.copyOf(ve[0], vn[0]);
        l.viewQuality = Arrays.copyOf(vq[0], vn[0]);
        l.viewCompleted = Arrays.copyOf(vc[0], vn[0]);
        got.put("movie_episodes", TsvIn.read(cfg.input("movie_episodes"), h -> {
            int o2 = h.col("original_id"), ep = h.col("episode_no"), at = h.col("released_at");
            return r -> l.episodes.add(new int[]{r.getInt(o2), r.getInt(ep), r.getInt(at)});
        }));

        int[] dr = {-1};
        got.put("banks", TsvIn.read(cfg.input("banks"), h -> {
            int id = h.col("id"), cc = h.col("country_code"), cur = h.col("currency");
            return r -> {
                // «Драупнир» — банк России в рублях (в выпуске банка — id 1)
                if ("RUS".equals(r.get(cc)) && "RUB".equals(r.get(cur))) {
                    if (dr[0] >= 0) throw new IllegalStateException("banks: два банка России в рублях");
                    dr[0] = r.getInt(id);
                }
            };
        }));
        if (dr[0] < 0) throw new IllegalStateException("banks: нет «Драупнира» (банк России в рублях)");
        l.draupnirBankId = dr[0];
        got.put("bank_clients", TsvIn.read(cfg.input("bank_clients"), h -> {
            int id = h.col("id"), bank = h.col("bank_id"), city = h.col("city_id");
            return r -> {
                if (r.getInt(bank) != l.draupnirBankId) return;
                int i = r.getInt(id);
                if (i >= l.clientCity.length) l.clientCity = Arrays.copyOf(l.clientCity, grow(i + 1));
                l.clientCity[i] = r.getLong(city);
            };
        }));
        got.put("bank_devices", TsvIn.read(cfg.input("bank_devices"), h -> {
            int id = h.col("id"), client = h.col("client_id"), pl = h.col("platform");
            return r -> {
                int c = r.getInt(client);
                if (c >= l.clientCity.length || l.clientCity[c] == 0) return;
                int i = r.getInt(id);
                if (i >= l.bankDevicePlatform.length) l.bankDevicePlatform = Arrays.copyOf(l.bankDevicePlatform, grow(i + 1));
                l.bankDevicePlatform[i] = (byte) (code(BANK_PLATFORMS, r.get(pl), "devices.platform") + 1);
            };
        }));
        long[][] li = {new long[1 << 20]};
        int[][] lg = new int[3][1 << 20];
        byte[][] lr = {new byte[1 << 20]};
        short[][] lc = {new short[1 << 20]};
        int[] ln = {0};
        got.put("bank_logins", TsvIn.read(cfg.input("bank_logins"), h -> {
            int id = h.col("id"), client = h.col("client_id"), dev = h.col("device_id"), at = h.col("at"), res = h.col("result"),
                    cc = h.col("country_code");
            return r -> {
                int c = r.getInt(client);
                if (c >= l.clientCity.length || l.clientCity[c] == 0) return;
                int n = ln[0];
                if (n == li[0].length) {
                    li[0] = Arrays.copyOf(li[0], grow(n));
                    for (int k = 0; k < 3; k++) lg[k] = Arrays.copyOf(lg[k], grow(n));
                    lr[0] = Arrays.copyOf(lr[0], grow(n));
                    lc[0] = Arrays.copyOf(lc[0], grow(n));
                }
                li[0][n] = r.getLong(id);
                lg[0][n] = c;
                lg[1][n] = r.getInt(dev);
                lg[2][n] = r.getInt(at);
                lr[0][n] = code(LOGIN_RESULTS, r.get(res), "logins.result");
                lc[0][n] = l.country(r.get(cc));
                ln[0] = n + 1;
            };
        }));
        int nl = ln[0];
        int[] lo = byTime(lg[2], nl);
        l.logins = nl;
        l.loginId = new long[nl];
        l.loginClient = new int[nl];
        l.loginDevice = new int[nl];
        l.loginAt = new int[nl];
        l.loginResult = new byte[nl];
        l.loginCountry = new short[nl];
        for (int i = 0; i < nl; i++) {
            int k = lo[i];
            l.loginId[i] = li[0][k];
            l.loginClient[i] = lg[0][k];
            l.loginDevice[i] = lg[1][k];
            l.loginAt[i] = lg[2][k];
            l.loginResult[i] = lr[0][k];
            l.loginCountry[i] = lc[0][k];
        }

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
}
