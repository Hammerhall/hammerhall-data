package io.hammerhall.data.net.traffic;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.change.Pods;
import io.hammerhall.data.net.world.Addresses;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Places;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Движок края: потоки событий по часам — просмотры, заказы, оплаты, возвраты, входы, посещения (сессии «Кременъ» с
 * согласием, посещения заказов без сессии, посещения без согласия, просмотры каталога кино), фон и следы атак. Каждый
 * запрос считается в сводки сервиса (все люди, без выборки), строкой пишется — по правилам выборки и профиля.
 *
 * <p>Случайность решений (сколько страниц, какой ответ) — от ключа потока и одна во всех профилях; подробности строки
 * (миллисекунды, время ответа, байты) — от ключа запроса: строка {@code small} — та же, что в {@code full}.
 */
public final class Engine {
    static final int RING = Model.RING;
    static final int BACK = 3 * 60;

    final World w;
    final Plan plan;
    final Clock clock;
    final NetInputs.Loaded in;
    final Model model;
    final ServiceAgg agg;
    final Agents agents;
    final Places.Site[] siteById;
    private final TableSink sink;
    private final RandomStreams.Stream sFlow, sDetail, sAnon, sAttack, sRecv;
    private final List<ArrayList<Req>> bucket = new ArrayList<>(java.util.Collections.nCopies(RING, (ArrayList<Req>) null));
    private final int[] btag = new int[RING];
    private int flushed = -1;
    private long nextId = 1;
    final Stats stats = new Stats();
    /** Строки для журналов: access (вход SVO1, окно access) и ошибки 5xx сервисов с подами. */
    final List<Req> access = new ArrayList<>();
    final List<long[]> appErrors = new ArrayList<>();
    /** Сессии видео людей профиля — для модуля {@code video}. */
    final List<Video.Session> sessions = new ArrayList<>();
    final long accessFrom;
    final int accessSite;
    private final int[] gateway;
    private final int edgeGw, cdnEdge, edgeWaf;
    private final int[] orderIndexById;
    private final int[] sessionOrder;
    private final Products products;

    public static final class Stats {
        public long rows, requests, sampledVisits, visits, dropped, hole, viewsFinal, ordersFinal, paysFinal, backFinal, loginsFinal;
        public long brute, scraper, ddos, crawler, lostCheckouts;
    }

    Engine(GenContext ctx, World w, Plan plan, TableSink sink, ServiceAgg agg, Model model, long accessFrom) {
        this.w = w;
        this.plan = plan;
        this.clock = w.clock;
        this.in = w.in;
        this.sink = sink;
        this.agg = agg;
        this.model = model;
        this.agents = new Agents(clock, ctx.streams());
        this.sFlow = ctx.stream("traffic.flow");
        this.sDetail = ctx.stream("traffic.detail");
        this.sAnon = ctx.stream("traffic.anon");
        this.sAttack = ctx.stream("traffic.attack");
        this.sRecv = ctx.stream("traffic.received");
        this.siteById = w.sites.toArray(new Places.Site[0]);
        this.accessFrom = accessFrom;
        this.accessSite = w.site("SVO1").id();
        this.gateway = new int[Catalog.ROUTES.size() + 1];
        for (Catalog.Route r : Catalog.ROUTES) {
            for (Catalog.Service s : Catalog.SERVICES) {
                if (r.host().equals(s.host()) && s.id() != r.service()) gateway[r.id()] = s.id();
            }
        }
        edgeGw = Catalog.service("edge-gateway").id();
        cdnEdge = Catalog.service("cdn-edge").id();
        edgeWaf = Catalog.service("edge-waf").id();
        int maxOrder = 0;
        for (int i = 0; i < in.orders; i++) maxOrder = Math.max(maxOrder, in.ordId[i]);
        orderIndexById = new int[maxOrder + 1];
        java.util.Arrays.fill(orderIndexById, -1);
        for (int i = 0; i < in.orders; i++) orderIndexById[in.ordId[i]] = i;
        int maxSes = 0;
        for (int i = 0; i < in.sessions; i++) maxSes = Math.max(maxSes, in.sesId[i]);
        sessionOrder = new int[maxSes + 1];
        java.util.Arrays.fill(sessionOrder, -1);
        for (int i = 0; i < in.orders; i++) if (in.ordSession[i] > 0) sessionOrder[in.ordSession[i]] = i;
        java.util.Arrays.fill(btag, Integer.MIN_VALUE);
        products = new Products(in, ctx.streams());
        indexSiteEvents();
    }

    // ---------------------------------------------------------------- маршруты

    static Catalog.Route r(String key) {
        return Catalog.route(key);
    }

    static final String KA = "api.kremen.example", K = "kremen.example", SA = "api.svartalfheim.example",
            S = "svartalfheim.example", DA = "api.draupnir.example", D = "draupnir.example";
    final Catalog.Route kHome = r("GET " + K + "/"), kCat = r("GET " + K + "/catalog/{id}"), kProd = r("GET " + K + "/product/{id}"),
            kSearch = r("GET " + K + "/search"), kCart = r("GET " + K + "/cart"), kCheckout = r("GET " + K + "/checkout"),
            kAccount = r("GET " + K + "/account/orders"), kAsset = r("GET static.kremen.example/assets/{id}"),
            kImg = r("GET img.kremen.example/products/{id}"), aProd = r("GET " + KA + "/api/products/{id}"),
            aCatProd = r("GET " + KA + "/api/categories/{id}/products"), aSearch = r("GET " + KA + "/api/search"),
            aSuggest = r("GET " + KA + "/api/search/suggest"), aPrice = r("GET " + KA + "/api/products/{id}/price"),
            aStock = r("GET " + KA + "/api/products/{id}/stock"), aReviews = r("GET " + KA + "/api/products/{id}/reviews"),
            aRecs = r("GET " + KA + "/api/recommendations"), aPromo = r("GET " + KA + "/api/promo/active"),
            aDelivery = r("GET " + KA + "/api/delivery/options"), aCart = r("GET " + KA + "/api/cart"),
            aCartAdd = r("POST " + KA + "/api/cart/items"), aCartDel = r("DELETE " + KA + "/api/cart/items/{id}"),
            aMe = r("GET " + KA + "/api/me"), aLogin = r("POST " + KA + "/api/auth/login"), aOrder = r("POST " + KA + "/api/orders"),
            aOrderGet = r("GET " + KA + "/api/orders/{id}"), aPay = r("POST " + KA + "/api/orders/{id}/pay"),
            boRefund = r("POST backoffice.kremen.example/internal/orders/{id}/refund"),
            boCancel = r("POST backoffice.kremen.example/internal/orders/{id}/cancel-payment"),
            sHome = r("GET " + S + "/"), sTitleWeb = r("GET " + S + "/title/{id}"), sApiHome = r("GET " + SA + "/api/home"),
            sTitle = r("GET " + SA + "/api/titles/{id}"), sEpisodes = r("GET " + SA + "/api/titles/{id}/episodes"),
            sPreview = r("GET " + SA + "/api/titles/{id}/preview"), sOriginal = r("GET " + SA + "/api/originals/{id}"),
            sSearch = r("GET " + SA + "/api/search"), sRecs = r("GET " + SA + "/api/recommendations"),
            sMe = r("GET " + SA + "/api/me"), sSub = r("GET " + SA + "/api/subscription"),
            sRating = r("GET " + SA + "/api/titles/{id}/rating"), sLicense = r("POST " + SA + "/api/license"),
            sPlay = r("POST " + SA + "/api/playback"), sStop = r("POST " + SA + "/api/playback/{id}/stop"),
            dHome = r("GET " + D + "/"), dLogin = r("POST " + DA + "/api/auth/login"), dLogout = r("POST " + DA + "/api/auth/logout"),
            dAccounts = r("GET " + DA + "/api/accounts"), dHistory = r("GET " + DA + "/api/history"),
            dCards = r("GET " + DA + "/api/cards"), dTemplates = r("GET " + DA + "/api/transfers/templates"),
            dNotif = r("GET " + DA + "/api/notifications");

    // ---------------------------------------------------------------- посещение

    /** Кто на краю: человек, его адрес, клиент, площадка входа, вес строк. */
    final class Visitor {
        long person, key;
        long city;
        boolean mobile;
        Addresses.Addr addr;
        String ua;
        Places.Site dc;
        boolean inProfile, sampled;
        int seq;
        Rng r;

        /** Тот же посетитель (адрес, клиент, выборка) в другом действии того же посещения. */
        Visitor(Visitor o, long key, Rng r) {
            this.person = o.person;
            this.key = key;
            this.city = o.city;
            this.mobile = o.mobile;
            this.addr = o.addr;
            this.ua = o.ua;
            this.dc = o.dc;
            this.inProfile = o.inProfile;
            this.sampled = o.sampled;
            this.r = r;
        }

        Visitor(long person, long key, long city, boolean mobile, String ua, long t, Rng r) {
            this.person = person;
            this.key = key;
            this.city = city == 0 ? in.airportCity.get("SVO") : city;
            this.mobile = mobile;
            this.ua = ua;
            this.r = r;
            this.addr = w.addresses.address(person, this.city, mobile, key, t);
            this.dc = w.dcFor(this.city, person);
            this.inProfile = w.person(person);
            this.sampled = inProfile && w.readsSampled(person, key);
        }
    }

    /**
     * Запрос: статус — от модели сервиса (или задан), учёт в сводках; строка — если запрос пишется: деловой маршрут —
     * у человека профиля; чтение — у посещения в выборке; 5xx и 429 — всегда у человека профиля.
     *
     * @return код ответа
     */
    int request(Visitor v, Catalog.Route route, Places.Site site, long t, long ref, int forced, int attempt, int business) {
        int seq = v.seq++;
        if (t < clock.from || t >= clock.now) return 0;
        int svc = route.service();
        if (plan.certOutage != null && svc == plan.certOutage[0] && t >= plan.certOutage[1] && t < plan.certOutage[2]) {
            stats.dropped++;
            return 0;
        }
        int m = clock.minute(t);
        int status = forced;
        if (status == 0) {
            double p5 = model.err(svc, m), p4 = model.thr(svc, m);
            double se = siteErr(site, t);
            if (se > 0) p5 = 1 - (1 - p5) * (1 - se);
            double u = v.r.nextDouble();
            if (u < p5) status = fiveXX(v.r, p5);
            else if (u < p5 + p4) status = 429;
            else status = okStatus(route, v.r);
        }
        count(route, site, m, status, 0);
        boolean err = status >= 500 || status == 429;
        int weight = 0;
        if (!route.sampled()) {
            if (v.inProfile) weight = w.personWeight;
        } else if (v.sampled && !err) {
            weight = w.readWeight();
        } else if (err && v.inProfile) {
            weight = w.personWeight;
        }
        if (weight > 0) emit(v, route, site, t, ref, status, 0, attempt, weight, seq, business);
        return status;
    }

    private int okStatus(Catalog.Route route, Rng r) {
        if (route.kind().equals("static")) return r.nextDouble() < 0.18 ? 304 : 200;
        if (route.refKind() != null && route.refKind().equals("product") && r.nextDouble() < 0.002) return 404;
        return 200;
    }

    static int fiveXX(Rng r, double p) {
        if (p >= 0.999) return 503;
        double u = r.nextDouble();
        return u < 0.30 ? 500 : u < 0.48 ? 502 : u < 0.80 ? 503 : 504;
    }

    /** События площадок по площадке: деградация и «без связи». */
    private final List<List<Plan.SiteEvent>> degradedBySite = new ArrayList<>(), darkBySite = new ArrayList<>();

    private void indexSiteEvents() {
        for (int i = 0; i <= w.sites.size(); i++) {
            degradedBySite.add(new ArrayList<>());
            darkBySite.add(new ArrayList<>());
        }
        for (Plan.SiteEvent e : plan.siteEvents) (e.kind().equals("dark") ? darkBySite : degradedBySite).get(e.site()).add(e);
    }

    /** Площадка деградировала (потери на точке): доля ошибок сверху. */
    double siteErr(Places.Site site, long t) {
        for (Plan.SiteEvent e : degradedBySite.get(site.id())) if (t >= e.start() && t < e.end()) return 0.04 * e.value();
        return 0;
    }

    double siteLat(Places.Site site, long t) {
        for (Plan.SiteEvent e : degradedBySite.get(site.id())) if (t >= e.start() && t < e.end()) return 1 + 1.5 * e.value();
        return 1;
    }

    /** Учёт запроса в сводках: сервис маршрута и его шлюз (если пропущен защитой), вход ЦОДа или точка, защита. */
    void count(Catalog.Route route, Places.Site site, int m, int status, int waf) {
        stats.requests++;
        if (m < 0 || m >= clock.minutes) return;
        int s = agg.slotFor(m);
        int cls = status >= 500 ? ServiceAgg.F_5XX : status == 429 ? ServiceAgg.F_THR : status >= 400 ? ServiceAgg.F_4XX : -1;
        boolean write = !route.sampled();
        if (waf == 0) {
            agg.inc(route.service(), s, cls, write);
            int g = gateway[route.id()];
            if (g != 0) agg.inc(g, s, cls, write);
        }
        agg.inc(site.dc() ? edgeGw : cdnEdge, s, cls, write && waf == 0);
        agg.inc(edgeWaf, s, waf == 1 || waf == 2 ? ServiceAgg.F_4XX : waf == 3 ? ServiceAgg.F_THR : -1, false);
    }

    /** Строка запроса: подробности — от ключа запроса (одни во всех профилях). */
    void emit(Visitor v, Catalog.Route route, Places.Site site, long t, long ref, int status, int waf, int attempt, int weight,
              int seq, int business) {
        Req q = new Req();
        Rng d = sDetail.at(v.key, seq);
        q.at = t;
        q.ms = d.nextInt(1000);
        q.site = site.id();
        q.route = route.id();
        q.ref = ref;
        q.status = status;
        int m = clock.minute(t);
        int svc = route.service();
        double lat = siteLat(site, t);
        if (status == 504) q.dur = 30_000 + d.nextInt(40);
        else if (status == 503 || waf != 0 || status == 429) q.dur = 1 + d.nextInt(12);
        else q.dur = (int) Math.min(60_000, Math.round(model.duration(svc, m, routeFactor(route), d) * lat));
        q.bytes = status >= 400 || status == 304 ? 150 + d.nextInt(600)
                : (int) Math.max(80, Math.round(route.bytes() * StrictMath.exp(0.35 * d.gaussian())));
        q.addr = v.addr;
        q.ua = v.ua;
        q.waf = waf;
        q.cache = route.kind().equals("static") ? (status == 304 ? 1 : d.nextDouble() < (route.path().startsWith("/assets") ? 0.96 : 0.9) ? 1 : 2)
                : site.pop() ? 3 : 0;
        q.attempt = attempt;
        q.weight = weight;
        q.key = d.nextLong();
        q.business = business;
        q.delay = delay(site, t, d);
        push(q);
    }

    double routeFactor(Catalog.Route route) {
        Catalog.Service s = Catalog.SERVICES.get(route.service() - 1);
        return route.baseMs() / (double) Math.max(1, s.baseMs());
    }

    int delay(Places.Site site, long t, Rng d) {
        double base = site.pop() ? 6 : 2.5;
        int x = (int) Math.min(site.pop() ? 600 : 120, Math.round(1 + d.logNormal(base, 0.8)));
        for (Plan.SiteEvent e : darkBySite.get(site.id())) {
            if (t >= e.start() && t < e.end()) {
                // точка без связи: строки ждут восстановления и уходят пачкой
                return (int) (e.end() - t) + 30 + d.nextInt(1800);
            }
        }
        return x;
    }

    private void push(Req q) {
        int m = clock.minute(q.at);
        if (m <= flushed) throw new IllegalStateException("строка в минуту " + m + ", а записано по " + flushed);
        if (m - flushed >= RING) throw new IllegalStateException("строка слишком далеко вперёд: минута " + m);
        int s = Math.floorMod(m, RING);
        if (btag[s] != m) {
            if (bucket.get(s) != null && !bucket.get(s).isEmpty()) throw new IllegalStateException("кольцо строк переполнено");
            btag[s] = m;
            if (bucket.get(s) == null) bucket.set(s, new ArrayList<>());
        }
        bucket.get(s).add(q);
    }

    // ---------------------------------------------------------------- запись

    private static final Comparator<Req> ORDER = Comparator.comparingLong((Req q) -> q.at).thenComparingInt(q -> q.ms)
            .thenComparingLong(q -> q.key);

    /** Записать минуты по {@code upTo} включительно и закрыть их в сводках. */
    void flush(int upTo) throws IOException {
        upTo = Math.min(upTo, clock.minutes - 1);
        StringBuilder ip = new StringBuilder(40);
        while (flushed < upTo) {
            int m = flushed + 1;
            int s = Math.floorMod(m, RING);
            if (btag[s] == m && bucket.get(s) != null && !bucket.get(s).isEmpty()) {
                ArrayList<Req> b = bucket.get(s);
                b.sort(ORDER);
                for (Req q : b) write(q, ip);
                b.clear();
            }
            flushed = m;
        }
        agg.closeUpTo(upTo);
    }

    private void write(Req q, StringBuilder ip) throws IOException {
        long id = nextId++;
        Places.Site site = siteById[q.site - 1];
        if (site.dc() && q.at >= plan.logHoleFrom && q.at < plan.logHoleTo) {
            // дыра в журнале: строка не дошла до хранилища (номер запроса израсходован)
            stats.hole++;
            if (q.business != 0) holeRefs.add(q.business * 100_000_000_000L + q.ref);
            if (q.status >= 500) appErrors.add(new long[]{id, q.at, q.ms, q.route, q.status});
            return;
        }
        ip.setLength(0);
        q.addr.append(ip);
        // к срезу всё дошло: приход — не позже последней секунды до «сейчас»
        long received = Math.max(q.at, Math.min(q.at + q.delay, clock.now - 1));
        q.delay = (int) (received - q.at);
        sink.add(id, q.at, (short) q.ms, received, q.site, q.route, q.ref < 0 ? null : q.ref, (short) q.status, q.dur,
                q.bytes, ip.toString(), q.ua, Req.WAF[q.waf], Req.CACHE[q.cache], (short) q.attempt, q.weight);
        stats.rows++;
        if (q.status >= 500) appErrors.add(new long[]{id, q.at, q.ms, q.route, q.status});
        if (q.site == accessSite && q.at >= accessFrom) {
            q.key = id;
            access.add(q);
        }
        switch (q.business) {
            case 1 -> stats.viewsFinal++;
            case 2 -> stats.ordersFinal++;
            case 3 -> stats.paysFinal++;
            case 4 -> stats.backFinal++;
            case 5 -> stats.loginsFinal++;
            default -> {
            }
        }
    }

    /** Итоговые строки, попавшие в дыру журнала: вид × 10¹¹ + номер. */
    final java.util.Set<Long> holeRefs = new java.util.HashSet<>();

    // ---------------------------------------------------------------- прогон по часам

    void run(GenContext ctx) throws IOException {
        int vi = 0, oi = 0, pi = 0, li = 0, si = 0;
        for (int h = 0; h < clock.hours; h++) {
            long t1 = clock.hourStart(h + 1);
            int v0 = vi, s0 = si, o0 = oi;
            while (vi < in.views && in.viewStart[vi] < t1) view(vi++);
            while (si < in.sessions && in.sesStart[si] < t1) session(si++);
            while (oi < in.orders && in.ordAt[oi] < t1) order(oi++);
            while (pi < in.payments && in.payAt[pi] < t1) payment(pi++);
            while (li < in.logins && in.loginAt[li] < t1) login(li++);
            movieExtras(h, v0, vi);
            storeAnon(h, s0, si, o0, oi);
            background(h);
            flush(clock.minute(clock.hourStart(h)) - BACK - 1);
            if (h % 720 == 0) ctx.log("край: час " + h + " из " + clock.hours + ", строк " + stats.rows + ", запросов " + stats.requests);
        }
        flush(clock.minutes - 1);
    }

    // ---------------------------------------------------------------- «Свартальвхейм»

    long movieCity(int user) {
        return user < in.userCity.length ? in.userCity[user] : 0;
    }

    private Visitor movieVisitor(int user, int device, long key, long t, Rng r) {
        String kind = NetInputs.MOVIE_KINDS[in.deviceKind[device]], os = NetInputs.MOVIE_OS[in.deviceOs[device]];
        long person = World.MOVIE | user;
        boolean mobile = kind.equals("phone") || kind.equals("tablet");
        return new Visitor(person, key, movieCity(user), mobile, agents.movie(kind, os, person, t), t, r);
    }

    /** Просмотр: просмотр каталога перед ним, лицензия, старт (итоговая строка — в момент начала), стоп. */
    private void view(int i) {
        long start = in.viewStart[i];
        long key = World.VISIT | (1L << 36) | in.viewId[i];
        Rng r = sFlow.at(key);
        Visitor v = movieVisitor(in.viewUser[i], in.viewDevice[i], key, start, r);
        Places.Site pop = w.pop(v.city, start);
        stats.visits++;
        if (v.sampled) stats.sampledVisits++;
        long title = in.viewMovie[i] != 0 ? in.viewMovie[i] : in.viewOriginal[i];
        boolean original = in.viewMovie[i] == 0;
        browse(v, pop, start - 30 - r.nextInt(600), start - 15, title, original, r);
        request(v, sLicense, pop, start - 2 - r.nextInt(5), -1, 0, 1, 0);
        // старт: неудачные попытки (во время отказа) — сверх, итоговая — в момент просмотра
        int fails = failures(sPlay.service(), start, r);
        long t = start;
        long[] at = new long[fails];
        for (int k = fails - 1; k >= 0; k--) {
            t -= 2 + (1L << (fails - 1 - k)) + r.nextInt(3);
            at[k] = t;
        }
        for (int k = 0; k < fails; k++) {
            int st = request(v, sPlay, pop, at[k], -1, failStatus(sPlay.service(), at[k], r), k + 1, 0);
            if (v.inProfile && st != 0) sessions.add(new Video.Session(at[k], 0, "failed", pop.id(), v.addr, v.ua, -1, 0, false,
                    in.deviceKind[in.viewDevice[i]], i, st == 504 ? "start_timeout" : "http_5xx", v.key * 8 + k, v.city, title,
                    original ? in.viewEpisode[i] : 0));
        }
        request(v, sPlay, pop, start, in.viewId[i], 200, fails + 1, 1);
        long stop = start + 60L * in.viewMin[i] + r.nextInt(60);
        if (stop < clock.now) {
            int st = plan.outage(Catalog.SVARTALFHEIM, stop) != null ? 503 : 200;
            request(v, sStop, pop, stop, in.viewId[i], st, 1, 0);
        }
        if (v.inProfile) {
            sessions.add(new Video.Session(start, in.viewId[i], "view", pop.id(), v.addr, v.ua, in.viewQuality[i],
                    60 * in.viewMin[i], in.viewCompleted[i], in.deviceKind[in.viewDevice[i]], i, null, v.key * 8 + 7, v.city,
                    title, original ? in.viewEpisode[i] : 0));
        }
        // сегменты всех просмотров — в сводке точки (cdn-edge): 10 в минуту
        segments(pop, start, start + 60L * in.viewMin[i]);
    }

    void segments(Places.Site pop, long from, long to) {
        int m0 = clock.minute(from), m1 = clock.minute(Math.min(to, clock.now - 1));
        for (int m = Math.max(m0, flushed + 1); m <= m1 && m < clock.minutes; m++) {
            if (m - flushed >= RING - 60) break;
            agg.add(cdnEdge, m, ServiceAgg.F_REQ, 10);
        }
    }

    /** Просмотр каталога кино: 1–4 страницы, на карточке — превью (сессия на точке). */
    private void browse(Visitor v, Places.Site pop, long from, long to, long title, boolean original, Rng r) {
        int pages = 1 + r.nextInt(4);
        boolean web = v.ua.startsWith("svartalfheim-web");
        for (int p = 0; p < pages; p++) {
            long t = from + (to - from) * p / pages + r.nextInt(5);
            long shown = p == pages - 1 ? title : titleAround(r);
            boolean orig = p == pages - 1 && original;
            int kind = p == 0 ? 0 : 1 + r.nextInt(3);
            switch (kind) {
                case 0 -> {
                    if (web) request(v, sHome, pop, t, -1, 0, 1, 0);
                    request(v, sApiHome, pop, t, -1, 0, 1, 0);
                    request(v, sRecs, pop, t + 1, -1, 0, 1, 0);
                    request(v, sMe, pop, t, -1, 0, 1, 0);
                    if (r.nextDouble() < 0.3) request(v, sSub, pop, t + 1, -1, 0, 1, 0);
                }
                case 1 -> {
                    request(v, sSearch, pop, t, -1, 0, 1, 0);
                    request(v, sSearch, pop, t + 2, -1, 0, 1, 0);
                }
                default -> request(v, sRecs, pop, t, -1, 0, 1, 0);
            }
            if (p == pages - 1 || kind == 3) {
                if (web) request(v, sTitleWeb, pop, t + 2, shown, 0, 1, 0);
                if (orig) {
                    request(v, sOriginal, pop, t + 2, shown, 0, 1, 0);
                    request(v, sEpisodes, pop, t + 3, shown, 0, 1, 0);
                } else {
                    request(v, sTitle, pop, t + 2, shown, 0, 1, 0);
                    request(v, sRating, pop, t + 3, shown, 0, 1, 0);
                }
                if (r.nextDouble() < 0.2 && !orig) {
                    int secs = 20 + r.nextInt(70);
                    int st = request(v, sPreview, pop, t + 4, shown, 0, 1, 0);
                    if (v.inProfile && st == 200) {
                        sessions.add(new Video.Session(t + 4, 0, "preview", pop.id(), v.addr, v.ua, 1 + (int) (shown % 2), secs,
                                false, (byte) 0, -1, null, v.key * 8 + 5, v.city, shown, -1));
                    }
                }
            }
        }
    }

    private long titleAround(Rng r) {
        // популярное — по недавним просмотрам
        int j = Math.max(0, recentView - r.nextInt(2000));
        return in.viewMovie[j] != 0 ? in.viewMovie[j] : 1 + r.nextInt(300_000);
    }

    private int recentView;

    /** Брошенные старты и просмотры каталога без просмотра — у зрителей часа. */
    private void movieExtras(int h, int v0, int v1) {
        recentView = Math.max(0, v1 - 1);
        int n = v1 - v0;
        if (n == 0) return;
        Rng hr = sAnon.at(1, h);
        int ab = hr.poisson(0.2 * n), br = hr.poisson(0.45 * n);
        long t0 = clock.hourStart(h);
        for (int k = 0; k < ab + br; k++) {
            int i = v0 + hr.nextInt(n);
            long key = World.VISIT | (2L << 36) | ((long) h << 20) | k;
            Rng r = sFlow.at(key);
            long t = t0 + r.nextInt(3600);
            Visitor v = movieVisitor(in.viewUser[i], in.viewDevice[i], key, t, r);
            Places.Site pop = w.pop(v.city, t);
            stats.visits++;
            if (v.sampled) stats.sampledVisits++;
            browse(v, pop, t - 30 - r.nextInt(300), t, titleAround(r), false, r);
            if (k < ab) {
                int secs = 5 + r.nextInt(50);
                request(v, sLicense, pop, t + 1, -1, 0, 1, 0);
                int st = request(v, sPlay, pop, t + 3, -1, 0, 1, 0);
                if (v.inProfile && st == 200) {
                    long tt = in.viewMovie[i] != 0 ? in.viewMovie[i] : in.viewOriginal[i];
                    sessions.add(new Video.Session(t + 3, 0, "abandoned", pop.id(), v.addr, v.ua, in.viewQuality[i],
                            secs, false, in.deviceKind[in.viewDevice[i]], i, null, v.key * 8 + 6, v.city, tt,
                            in.viewMovie[i] != 0 ? 0 : in.viewEpisode[i]));
                }
                segments(pop, t + 3, t + 60);
            }
        }
    }

    // ---------------------------------------------------------------- «Кременъ»

    private String storeDevice(int code) {
        return NetInputs.STORE_DEVICES[code];
    }

    /** Посетитель «Кременъ»: человек — клиент или аноним (ключ посещения). */
    private Visitor storeVisitor(int customer, long anonKey, String device, long city, long key, long t, Rng r) {
        long person = customer > 0 ? World.STORE | customer : World.ANON | anonKey;
        return new Visitor(person, key, city, !device.equals("desktop"), agents.store(device, person, t), t, r);
    }

    /** Сессия с согласием: страницы от начала до конца; если в ней заказ — корзина и оформление перед ним. */
    private void session(int s) {
        long key = World.VISIT | (3L << 36) | in.sesId[s];
        Rng r = sFlow.at(key);
        int cu = in.sesCustomer[s];
        long city = in.sesCity[s] > 0 ? w.storeCity(in.sesCity[s]) : w.customerCity(cu);
        String device = storeDevice(in.sesDevice[s]);
        Visitor v = storeVisitor(cu, in.sesId[s], device, city, key, in.sesStart[s], r);
        int oi = sessionOrder[in.sesId[s]];
        long end = in.sesEnd[s];
        if (oi >= 0) {
            sessionVisitor[oi & 0xffff] = v;
            sessionVisitorOrder[oi & 0xffff] = oi;
        }
        storeVisit(v, device, in.sesStart[s], end, oi >= 0 ? in.ordAt[oi] : -1, r);
    }

    /** Посетитель сессии заказа (заказ — в том же или следующем часе): кольцо по номеру заказа. */
    private final Visitor[] sessionVisitor = new Visitor[1 << 16];
    private final int[] sessionVisitorOrder = new int[1 << 16];

    /**
     * Страницы посещения: главная, каталог, карточки, поиск; у web — страница и файлы, у приложения — только API и
     * картинки; перед заказом — корзина и оформление.
     */
    void storeVisit(Visitor v, String device, long start, long end, long orderAt, Rng r) {
        stats.visits++;
        if (v.sampled) stats.sampledVisits++;
        boolean web = !device.equals("app");
        long dur = Math.max(10, end - start);
        int pages = (int) Math.max(1, Math.min(40, Math.round(dur / 75.0) + 1));
        int day = (int) Math.floorDiv(start, 86_400L);
        long city = v.city;
        Places.Site cdn = w.popRu(city, start);
        long checkoutFrom = orderAt > 0 ? Math.max(start, orderAt - 90 - r.nextInt(240)) : Long.MAX_VALUE;
        for (int p = 0; p < pages; p++) {
            long t = start + dur * p / pages + r.nextInt(8);
            if (orderAt > 0 && t >= checkoutFrom) break;
            int type;
            if (p == 0) {
                double u = r.nextDouble();
                type = u < 0.45 ? 0 : u < 0.75 ? 2 : u < 0.9 ? 1 : 3;
            } else {
                double u = r.nextDouble();
                type = u < 0.05 ? 0 : u < 0.30 ? 1 : u < 0.72 ? 2 : u < 0.92 ? 3 : 4;
            }
            int prod = products.pick(day, r);
            switch (type) {
                case 0 -> {
                    if (web) request(v, kHome, v.dc, t, -1, 0, 1, 0);
                    request(v, aRecs, v.dc, t + 1, -1, 0, 1, 0);
                    request(v, aPromo, v.dc, t + 1, -1, 0, 1, 0);
                    images(v, cdn, t + 1, day, web ? 6 : 4, r);
                }
                case 1 -> {
                    long cat = products.category(prod);
                    if (web) request(v, kCat, v.dc, t, cat, 0, 1, 0);
                    request(v, aCatProd, v.dc, t + 1, cat, 0, 1, 0);
                    images(v, cdn, t + 1, day, web ? 10 : 6, r);
                }
                case 2 -> {
                    if (web) request(v, kProd, v.dc, t, products.id(prod), 0, 1, 0);
                    long pid = products.id(prod);
                    request(v, aProd, v.dc, t + 1, pid, 0, 1, 0);
                    request(v, aPrice, v.dc, t + 1, pid, 0, 1, 0);
                    request(v, aStock, v.dc, t + 1, pid, 0, 1, 0);
                    if (r.nextDouble() < 0.6) request(v, aReviews, v.dc, t + 2, pid, 0, 1, 0);
                    if (r.nextDouble() < 0.5) request(v, aRecs, v.dc, t + 2, -1, 0, 1, 0);
                    request(v, kImg, cdn, t + 1, pid, 0, 1, 0);
                    images(v, cdn, t + 2, day, 3, r);
                    if (r.nextDouble() < 0.06) request(v, aCartAdd, v.dc, t + 20 + r.nextInt(20), -1, 0, 1, 0);
                }
                case 3 -> {
                    if (web) request(v, kSearch, v.dc, t, -1, 0, 1, 0);
                    request(v, aSuggest, v.dc, t, -1, 0, 1, 0);
                    request(v, aSuggest, v.dc, t + 1, -1, 0, 1, 0);
                    request(v, aSearch, v.dc, t + 2, -1, 0, 1, 0);
                    images(v, cdn, t + 2, day, web ? 8 : 5, r);
                }
                default -> {
                    if (web) request(v, kCart, v.dc, t, -1, 0, 1, 0);
                    request(v, aCart, v.dc, t + 1, -1, 0, 1, 0);
                }
            }
            if (p == 0 && web) for (int a = 0; a < 8; a++) request(v, kAsset, cdn, t + 1, -1, 0, 1, 0);
            if (p == 0 && r.nextDouble() < 0.35) request(v, aMe, v.dc, t + 1, -1, 0, 1, 0);
        }
        if (orderAt > 0) {
            // корзина и оформление перед заказом
            int adds = 1 + r.nextInt(3);
            long t = checkoutFrom;
            for (int a = 0; a < adds; a++) {
                request(v, aCartAdd, v.dc, t, -1, 0, 1, 0);
                t += 5 + r.nextInt(20);
            }
            if (web) request(v, kCart, v.dc, t, -1, 0, 1, 0);
            request(v, aCart, v.dc, t + 1, -1, 0, 1, 0);
            if (web) request(v, kCheckout, v.dc, t + 10, -1, 0, 1, 0);
            request(v, aDelivery, v.dc, Math.min(orderAt - 3, t + 12), -1, 0, 1, 0);
            request(v, aPromo, v.dc, Math.min(orderAt - 2, t + 13), -1, 0, 1, 0);
        }
    }

    private void images(Visitor v, Places.Site cdn, long t, int day, int n, Rng r) {
        for (int k = 0; k < n; k++) request(v, kImg, cdn, t + r.nextInt(3), products.id(products.pick(day, r)), 0, 1, 0);
    }

    /** Заказ: сайт и приложение — тот же посетитель, что в сессии, иначе посещение без согласия; телефон — колл-центр. */
    private void order(int j) {
        long at = in.ordAt[j];
        int cu = in.ordCustomer[j];
        String channel = NetInputs.STORE_CHANNELS[in.ordChannel[j]];
        long key = World.VISIT | (4L << 36) | in.ordId[j];
        Rng r = sFlow.at(key);
        Visitor v;
        if (channel.equals("phone")) {
            v = new Visitor(World.STORE | cu, key, w.customerCity(cu), false, Agents.CALLCENTER, at, r);
            v.addr = new Addresses.Addr(false, 0, (10L << 24) | (30L << 16) | (1L << 8) | (10 + Math.floorMod(key, 200)));
            v.dc = w.site("SVO1");
            v.sampled = false;
        } else if (in.ordSession[j] > 0 && sessionVisitorOrder[j & 0xffff] == j && sessionVisitor[j & 0xffff] != null) {
            v = sessionVisitor[j & 0xffff];
            v = new Visitor(v, key, r);
        } else {
            String device = channel.equals("app") ? "app" : r.nextDouble() < 0.58 ? "desktop" : r.nextDouble() < 0.88 ? "mobile_web" : "tablet";
            long city = w.customerCity(cu);
            long start = at - (long) Math.min(7200, r.logNormal(380, 0.9)) - 60;
            Rng vr = sFlow.at(key, 1);
            v = storeVisitor(cu, 0, device, city, key, start, vr);
            storeVisit(v, device, start, at - 1, at, vr);
            v.r = r;
        }
        int fails = failures(aOrder.service(), at, r);
        long t = at;
        long[] att = new long[fails];
        for (int k = fails - 1; k >= 0; k--) {
            t -= 2 + (1L << (fails - 1 - k)) + r.nextInt(3);
            att[k] = t;
        }
        for (int k = 0; k < fails; k++) request(v, aOrder, v.dc, att[k], -1, failStatus(aOrder.service(), att[k], r), k + 1, 0);
        request(v, aOrder, v.dc, at, in.ordId[j], 201, fails + 1, 2);
        if (!channel.equals("phone") && r.nextDouble() < 0.7) request(v, aOrderGet, v.dc, at + 2 + r.nextInt(8), in.ordId[j], 0, 1, 0);
    }

    /** Онлайн-оплата — тот же покупатель; возврат и отмена — бэк-офис магазина (10/8). */
    private void payment(int k) {
        long at = in.payAt[k];
        int oi = in.payOrder[k] < orderIndexById.length ? orderIndexById[in.payOrder[k]] : -1;
        if (oi < 0) return;
        int cu = in.ordCustomer[oi];
        boolean refund = in.payRefund[k];
        String status = NetInputs.PAY_STATUSES[in.payStatus[k]];
        String method = NetInputs.PAY_METHODS[in.payMethod[k]];
        long key = World.VISIT | (5L << 36) | in.payId[k];
        Rng r = sFlow.at(key);
        if (refund || status.equals("cancelled")) {
            Visitor v = new Visitor(World.STORE | cu, key, w.customerCity(cu), false, Agents.BACKOFFICE, at, r);
            v.addr = new Addresses.Addr(false, 0, (10L << 24) | (20L << 16) | (1L << 8) | (10 + Math.floorMod(sFlow.hash(key), 120)));
            v.dc = w.site("SVO1");
            v.sampled = false;
            request(v, refund ? boRefund : boCancel, v.dc, at, in.ordId[oi], 200, 1, 4);
            return;
        }
        if (method.equals("cash_on_delivery")) return;
        String channel = NetInputs.STORE_CHANNELS[in.ordChannel[oi]];
        String device = channel.equals("app") ? "app" : channel.equals("phone") ? "mobile_web" : "desktop";
        Visitor v = storeVisitor(cu, 0, device, w.customerCity(cu), key, at, r);
        v.sampled = false;
        int fails = failures(aPay.service(), at, r);
        long t = at;
        long[] att = new long[fails];
        for (int i = fails - 1; i >= 0; i--) {
            t -= 3 + (1L << (fails - 1 - i)) + r.nextInt(3);
            att[i] = t;
        }
        for (int i = 0; i < fails; i++) request(v, aPay, v.dc, att[i], in.ordId[oi], failStatus(aPay.service(), att[i], r), i + 1, 0);
        request(v, aPay, v.dc, at, in.ordId[oi], status.equals("failed") ? 402 : 200, fails + 1, 3);
    }

    /** Посещения без согласия (без заказа) и брошенные из-за отказа оформления, по числу сессий часа. */
    private void storeAnon(int h, int s0, int s1, int o0, int o1) {
        int n = s1 - s0;
        if (n == 0) return;
        Rng hr = sAnon.at(2, h);
        int visits = hr.poisson(3.76 * n);
        long t0 = clock.hourStart(h);
        for (int k = 0; k < visits; k++) {
            long key = World.VISIT | (6L << 36) | ((long) h << 20) | k;
            Rng r = sFlow.at(key);
            int like = s0 + r.nextInt(n);
            long start = t0 + r.nextInt(3600);
            long dur = in.sesEnd[like] - in.sesStart[like];
            int cu = in.sesCustomer[like];
            long city = in.sesCity[like] > 0 ? w.storeCity(in.sesCity[like]) : w.customerCity(cu);
            String device = storeDevice(in.sesDevice[like]);
            Visitor v = storeVisitor(0, key & 0xffffffffffL, device, city, key, start, r);
            storeVisit(v, device, start, start + dur, -1, r);
        }
        // брошенные оформления: заказ не прошёл, покупатель ушёл (у соседа заказа нет)
        long mid = t0 + 1800;
        int m = clock.minute(mid);
        double p = model.err(aOrder.service(), m) + model.thr(aOrder.service(), m) - Catalog.SERVICES.get(aOrder.service() - 1).baseErr();
        if (p > 0.005) {
            int lost = hr.poisson((o1 - o0) * p * 0.6);
            for (int k = 0; k < lost; k++) {
                long key = World.VISIT | (7L << 36) | ((long) h << 20) | k;
                Rng r = sFlow.at(key);
                int like = o0 + r.nextInt(Math.max(1, o1 - o0));
                long t = t0 + r.nextInt(3600);
                Visitor v = storeVisitor(0, key & 0xffffffffffL, r.nextDouble() < 0.45 ? "app" : "desktop",
                        w.customerCity(in.ordCustomer[Math.min(like, in.orders - 1)]), key, t, r);
                int tries = 1 + r.nextInt(3);
                for (int a = 0; a < tries; a++) {
                    long ta = t + 5L * a * (a + 1);
                    request(v, aOrder, v.dc, ta, -1, failStatus(aOrder.service(), ta, r), a + 1, 0);
                }
                stats.lostCheckouts++;
            }
        }
    }

    // ---------------------------------------------------------------- «Драупнир»

    /** Вход: итоговая строка — в момент входа банка; после удачного — чтения счетов и истории. */
    private void login(int l) {
        long at = in.loginAt[l];
        int cl = in.loginClient[l];
        long key = World.VISIT | (8L << 36) | in.loginId[l];
        Rng r = sFlow.at(key);
        int dev = in.loginDevice[l];
        int plat = dev < in.bankDevicePlatform.length ? in.bankDevicePlatform[dev] - 1 : 2;
        String platform = NetInputs.BANK_PLATFORMS[Math.max(0, plat)];
        String country = in.countries.get(in.loginCountry[l]);
        long person = World.BANK | cl;
        long city = country.equals("RUS") ? (cl < in.clientCity.length ? in.clientCity[cl] : 0) : w.addresses.countryPoolCity(country);
        Visitor v = new Visitor(person, key, city, !platform.equals("web"), agents.bank(platform, person, at), at, r);
        if (!country.equals("RUS")) v.dc = w.site("SVO1");
        int result = in.loginResult[l];
        Plan.Attack wave = result == 1 ? brute(at) : null;
        if (wave != null && r.nextDouble() < 0.7) {
            // перебор паролей: прошедшая защиту попытка — неудачный вход банка с адреса атакующего
            v.addr = attacker(wave, r.nextInt(wave.sources()));
            v.ua = Agents.BRUTE;
            ctxPlanted.add(in.loginId[l]);
        }
        int fails = failures(dLogin.service(), at, r);
        long t = at;
        long[] att = new long[fails];
        for (int k = fails - 1; k >= 0; k--) {
            t -= 2 + (1L << (fails - 1 - k)) + r.nextInt(3);
            att[k] = t;
        }
        for (int k = 0; k < fails; k++) request(v, dLogin, v.dc, att[k], -1, failStatus(dLogin.service(), att[k], r), k + 1, 0);
        int status = result == 0 ? 200 : result == 1 ? 401 : 423;
        request(v, dLogin, v.dc, at, in.loginId[l], status, fails + 1, 5);
        stats.visits++;
        if (v.sampled) stats.sampledVisits++;
        if (result != 0) return;
        if (platform.equals("web")) request(v, dHome, v.dc, at - 3, -1, 0, 1, 0);
        int pages = 1 + r.nextInt(6);
        long tt = at + 1;
        for (int p = 0; p < pages; p++) {
            request(v, dAccounts, v.dc, tt, -1, 0, 1, 0);
            if (p == 0) request(v, dNotif, v.dc, tt, -1, 0, 1, 0);
            if (r.nextDouble() < 0.7) request(v, dHistory, v.dc, tt + 1, -1, 0, 1, 0);
            if (r.nextDouble() < 0.3) request(v, dCards, v.dc, tt + 2, -1, 0, 1, 0);
            if (r.nextDouble() < 0.15) request(v, dTemplates, v.dc, tt + 2, -1, 0, 1, 0);
            tt += 10 + r.nextInt(60);
        }
        if (r.nextDouble() < 0.3) request(v, dLogout, v.dc, tt, -1, 0, 1, 0);
    }

    /** Входы-«прошедшие» перебора паролей (logins.id) — для журнала сборки и проверок. */
    final java.util.Set<Long> ctxPlanted = new java.util.TreeSet<>();

    private Plan.Attack brute(long t) {
        for (Plan.Attack a : plan.attacks) if (a.kind().equals("brute_force") && t >= a.start() && t < a.end()) return a;
        return null;
    }

    Addresses.Addr attacker(Plan.Attack a, int k) {
        return w.addresses.hosting(0, ((long) a.no() << 16) | k);
    }

    // ---------------------------------------------------------------- повторы

    /** Сколько неудачных попыток до итоговой (у соседа событие было — со второй или третьей попытки). */
    int failures(int svc, long t, Rng r) {
        int m = clock.minute(t);
        if (m < 0 || m >= clock.minutes) return 0;
        double p = model.err(svc, m) + model.thr(svc, m);
        int k = 0;
        while (k < 3 && r.nextDouble() < p) k++;
        return k;
    }

    int failStatus(int svc, long t, Rng r) {
        int m = Math.max(0, Math.min(clock.minutes - 1, clock.minute(t)));
        double e = model.err(svc, m), th = model.thr(svc, m);
        if (e + th <= 0) return 503;
        return r.nextDouble() * (e + th) < th ? 429 : fiveXX(r, e);
    }

    // ---------------------------------------------------------------- фон и атаки

    private void background(int h) {
        long t0 = clock.hourStart(h);
        Rng hr = sAttack.at(h);
        // поисковый робот: обход карточек каталога, вежливо (по запросу в 1–3 с)
        if (hr.nextDouble() < 0.16) {
            long key = World.BOT | ((long) h << 8);
            Rng r = sFlow.at(key);
            Visitor v = new Visitor(World.BOT | h, key, in.airportCity.get("SVO"), false, Agents.CRAWLER, t0, r);
            v.addr = w.addresses.hosting(1, h % 7);
            int n = 600 + r.nextInt(1800);
            long t = t0 + r.nextInt(1200);
            int day = (int) Math.floorDiv(t0, 86_400L);
            for (int i = 0; i < n && t < t0 + 3600; i++) {
                // выборка — по запросу, а не по часу обхода: час робота — тысячи чтений, целиком в выборке он дал бы
                // всплеск веса на месяц сводки (в medium — до +20 %)
                long one = (key << 12) | i;
                v.inProfile = w.person(one);
                v.sampled = w.readsSampled(one, one);
                request(v, kProd, v.dc, t, products.id(products.pick(day, r)), 0, 1, 0);
                t += 1 + r.nextInt(3);
                stats.crawler++;
            }
        }
        for (Plan.Attack a : plan.attacks) {
            if (a.end() <= t0 || a.start() >= t0 + 3600) continue;
            switch (a.kind()) {
                case "scraper" -> scraper(a, h);
                case "brute_force" -> bruteWave(a, h);
                case "ddos" -> ddos(a, h);
                default -> {
                }
            }
        }
    }

    /** Строка атаки: пишется целиком (подозрительное хранится всё), в профиле — доля по ключу строки. */
    private void attackRow(Visitor v, Catalog.Route route, Places.Site site, long t, long ref, int status, int waf) {
        if (t < clock.from || t >= clock.now) return;
        int seq = v.seq++;
        count(route, site, clock.minute(t), status, waf);
        if (sAttack.unit(v.key * 131 + seq) < w.profile.scale()) {
            emit(v, route, site, t, ref, status, waf, 1, w.personWeight, seq, 0);
        }
    }

    private void scraper(Plan.Attack a, int h) {
        long t0 = Math.max(a.start(), clock.hourStart(h)), t1 = Math.min(a.end(), clock.hourStart(h + 1));
        double rate = a.requests() / (double) (a.end() - a.start());
        long key = World.BOT | (1L << 30) | ((long) a.no() << 20) | h;
        Rng r = sFlow.at(key);
        Visitor[] src = new Visitor[a.sources()];
        for (int i = 0; i < src.length; i++) {
            src[i] = new Visitor(World.BOT | (1L << 30) | ((long) a.no() << 8) | i, key * 16 + i, in.airportCity.get("SVO"),
                    false, Agents.SCRAPER, t0, sFlow.at(key, i));
            src[i].addr = w.addresses.hosting(0, ((long) a.no() << 16) | (100 + i));
            src[i].dc = w.site("SVO1");
        }
        long pid = 1 + Math.floorMod(sFlow.hash(key), Math.max(1, products.size()));
        for (long t = t0; t < t1; t++) {
            int k = r.poisson(rate);
            for (int i = 0; i < k; i++) {
                Visitor v = src[r.nextInt(src.length)];
                long since = t - a.start();
                double u = r.nextDouble();
                // защита: после 10 минут — ограничение частоты, после часа — блокировка части адресов
                int waf = since < 600 ? 0 : u < 0.62 ? 3 : u < 0.72 && since > 3600 ? 1 : 0;
                int status = waf == 3 ? 429 : waf == 1 ? 403 : 0;
                pid = pid % Math.max(1, products.size()) + 1;
                if (waf == 0) {
                    status = okStatus(aProd, r);
                    attackRow(v, aProd, v.dc, t, products.id((int) pid - 1), status, 0);
                } else {
                    attackRow(v, aProd, v.dc, t, products.id((int) pid - 1), status, waf);
                }
                stats.scraper++;
            }
        }
    }

    private void bruteWave(Plan.Attack a, int h) {
        long t0 = Math.max(a.start(), clock.hourStart(h)), t1 = Math.min(a.end(), clock.hourStart(h + 1));
        double rate = a.requests() / (double) (a.end() - a.start());
        long key = World.BOT | (2L << 30) | ((long) a.no() << 20) | h;
        Rng r = sFlow.at(key);
        Visitor[] src = new Visitor[a.sources()];
        for (int i = 0; i < src.length; i++) {
            src[i] = new Visitor(World.BOT | (2L << 30) | ((long) a.no() << 8) | i, key * 32 + i, in.airportCity.get("SVO"),
                    false, Agents.BRUTE, t0, sFlow.at(key, i));
            src[i].addr = attacker(a, i);
            src[i].dc = w.site("SVO1");
        }
        for (long t = t0; t < t1; t++) {
            int k = r.poisson(rate);
            for (int i = 0; i < k; i++) {
                Visitor v = src[r.nextInt(src.length)];
                // отбито защитой: блок или проверка; прошедшие — это неудачные входы банка (строки входов выше)
                int waf = r.nextDouble() < 0.8 ? 1 : 2;
                attackRow(v, dLogin, v.dc, t, -1, 403, waf);
                stats.brute++;
            }
        }
    }

    private void ddos(Plan.Attack a, int h) {
        long t0 = Math.max(a.start(), clock.hourStart(h)), t1 = Math.min(a.end(), clock.hourStart(h + 1));
        double rate = a.requests() / (double) (a.end() - a.start());
        long key = World.BOT | (3L << 30) | ((long) a.no() << 20) | h;
        Rng r = sFlow.at(key);
        Places.Site pop = w.pops.getFirst();
        for (long t = t0; t < t1; t++) {
            int k = r.poisson(rate);
            for (int i = 0; i < k; i++) {
                int src = r.nextInt(a.sources());
                Visitor v = new Visitor(World.BOT | (3L << 30) | ((long) a.no() << 12) | src, key * 4096 + src,
                        in.airportCity.get("SVO"), false, Agents.DDOS, t, r);
                v.addr = w.addresses.hosting(2, ((long) a.no() << 16) | src);
                v.seq = (int) (t - t0) * 64 + i;
                attackRow(v, r.nextDouble() < 0.5 ? sApiHome : sSearch, pop, t, -1, 403, 1);
                stats.ddos++;
            }
        }
    }
}
