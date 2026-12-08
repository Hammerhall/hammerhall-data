package io.hammerhall.data.sto.search;

import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Ids;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sto.StoKeys;
import io.hammerhall.data.sto.catalog.Catalog;
import io.hammerhall.data.sto.catalog.PriceBook;
import io.hammerhall.data.sto.customers.Customers;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.PublishedOrders;
import io.hammerhall.data.sto.ext.PublishedSessions;
import io.hammerhall.data.sto.market.Market;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.sto.ext.Facts.DAY;
import static io.hammerhall.data.sto.ext.Facts.HOUR;
import static io.hammerhall.data.sto.ext.Facts.MIN;
import static io.hammerhall.data.sto.ext.Facts.msk;

/**
 * Журнал сервера поиска «Кременъ» сутки за сутками: все запросы, первый экран выдачи, клики.
 *
 * <ul>
 *   <li><b>Согласившиеся на аналитику</b> — каждое событие {@code search} журнала {@code session_events} — строка с тем
 *       же моментом и текстом и ссылкой {@code (session_id, event_seq)}; уточнения на странице выдачи — между поиском
 *       и следующим событием сессии, без {@code event_seq}; клик — первый {@code view} после поиска (момент тот же),
 *       если выдача не пуста; выдача строится вокруг него.</li>
 *   <li><b>Несогласные</b> (без сессии): по суткам и каналу — трекаемые × (1 − c)/c, c — доля заказов с сессией за 28
 *       суток; среди них — запросы перед заказами без сессии (доля — как у трекаемых заказов того же канала).</li>
 *   <li><b>Боты</b> — сборщики цен: артикулы и EAN подряд с ровным шагом, без кликов.</li>
 * </ul>
 * Id запроса — по моменту (сутки за сутками; запросы после полуночи переходят в следующие сутки). Потоки — только
 * {@code search.*}, ключи — опубликованные id (сессия и номер события, заказ) или (сутки, канал, номер).
 */
final class SearchSim {
    static final byte WEB = 0, APP = 1;
    static final String[] PLATFORMS = {"desktop", "mobile_web", "tablet", "app"};
    static final String[] CLIENTS = {"browser_desktop", "browser_mobile", "app_android", "app_ios", "script"};
    static final String[] SORTS = {"relevance", "price_asc", "price_desc", "new"};
    static final byte REL = 0, PRICE_ASC = 1, PRICE_DESC = 2, NEW = 3;
    /** Первый экран выдачи: компьютер, телефон, планшет, приложение. */
    static final int[] SCREEN = {12, 6, 8, 6};
    static final int MAX_PAGE = 3;

    static final String[] ENGINES = {"s-2025.08.3", "s-2025.11.1", "s-2026.01.2", "s-2026.03.1", "s-2026.05.2",
            "s-2026.07.1", "s-2026.09.3", "s-2026.12.1", "s-2027.02.1", "s-2027.04.2", "s-2027.06.1", "s-2027.06.2",
            "s-2027.06.3", "s-2027.08.1"};
    static final long[] ENGINE_FROM = {Long.MIN_VALUE, msk(2025, 11, 18, 10, 0), msk(2026, 1, 20, 10, 0),
            msk(2026, 3, 17, 10, 0), msk(2026, 5, 19, 10, 0), msk(2026, 7, 14, 10, 0), msk(2026, 9, 22, 10, 0),
            msk(2026, 12, 8, 10, 0), msk(2027, 2, 16, 10, 0), msk(2027, 4, 20, 10, 0), msk(2027, 6, 1, 10, 0),
            msk(2027, 6, 16, 10, 0), msk(2027, 6, 17, 22, 0), msk(2027, 8, 10, 10, 0)};
    /** Заложено: исправитель опечаток сломан в версии s-2027.06.2 — до выхода исправления. */
    static final long FIX_BROKEN_FROM = msk(2027, 6, 16, 10, 0), FIX_BROKEN_TO = msk(2027, 6, 17, 22, 0);
    static final double FAIL_NORMAL = 0.25, FAIL_BROKEN = 0.9;
    /** Заложено: всплески сборщиков цен — 11.11 и «чёрная пятница» 2026. */
    static final LocalDate[] BOT_PEAKS = {LocalDate.of(2026, 11, 11), LocalDate.of(2026, 11, 27)};
    static final double BOT_SHARE = 0.03;
    /** Опечаток при наборе (у несогласных; у запросов журнала аналитики — как в нём). */
    static final double TYPO = 0.16;

    /** Клик по позиции при выдаче по релевантности (каскад: ≈ 0,28 · 0,14 · 0,09 · 0,07 …). */
    static final double[] CLICK_A = {0.28, 0.14, 0.09, 0.07, 0.055, 0.045, 0.038, 0.032, 0.027, 0.023, 0.02, 0.018};
    /** Корзина B (≈ 5 % посетителей): верхние три перемешаны — клик среди них по одному смещению позиции. */
    static final double[] EXAM_B = {0.25, 0.155, 0.105};
    static final double B_SHARE = 0.05;
    private static final double[] HOURS_MSK = {0.35, 0.2, 0.1, 0.07, 0.06, 0.1, 0.25, 0.55, 0.9, 1.15, 1.3, 1.4, 1.45,
            1.45, 1.4, 1.4, 1.45, 1.55, 1.75, 2.0, 2.15, 2.05, 1.65, 1.0};
    private static final int[] EMPTY = new int[0];

    private final SearchIndex idx;
    private final Catalog cat;
    private final Customers cs;
    private final Market market;
    private final PriceBook prices;
    private final PublishedOrders orders;
    private final int[] orderOfSession;
    private final TableSink sQ, sI, sC;
    private final long start, cutoff;
    private final LocalDate firstDay, lastDay;
    private final Ids.Sequence ids;
    private final RandomStreams.Stream stTracked, stOrder, stOrderPick, stChain, stChainN, stBot, stFix, stVisC, stVisS,
            stVisG, stVisB, stBucket, stClient;
    private final Market.Listing[][] listings;
    private final Map<String, Boolean> internal = new HashMap<>();
    final SearchStats st = new SearchStats();

    /** Строка журнала: запрос, его выдача и клики. */
    static final class Row {
        long at;
        byte type;
        long ka, kb;
        long visitor;
        int customer, session, eventSeq;
        byte platform, client, sort, engine;
        String raw, norm;
        SearchIndex.Match m;
        Row refines;
        int page = 1, filters, brand, found, shown, took, id;
        boolean bucketB, bot;
        int[] imp = EMPTY, offer = EMPTY;
        boolean[] ad;
        List<Click> clicks;
    }

    record Click(int position, int product, long at, int viewSeq, boolean cart, int order) {
    }

    SearchSim(GenContext ctx, SearchIndex idx, PublishedOrders orders, TableSink q, TableSink i, TableSink c) {
        this.idx = idx;
        this.cat = ctx.get(StoKeys.CATALOG);
        this.cs = ctx.get(StoKeys.CUSTOMERS);
        this.market = ctx.get(StoKeys.MARKET);
        this.prices = ctx.get(StoKeys.PRICES);
        this.orders = orders;
        this.sQ = q;
        this.sI = i;
        this.sC = c;
        this.start = ctx.period().startEpoch();
        this.cutoff = Facts.cutoff(ctx.period());
        this.firstDay = ctx.period().from();
        this.lastDay = Facts.lastDay(ctx.period());
        this.ids = ctx.ids().of("search_queries");
        stTracked = ctx.stream("search.tracked");
        stOrder = ctx.stream("search.order");
        stOrderPick = ctx.stream("search.from_search");
        stChain = ctx.stream("search.chain");
        stChainN = ctx.stream("search.chain_count");
        stBot = ctx.stream("search.bot");
        stFix = ctx.stream("search.fix");
        stVisC = ctx.stream("search.visitor.customer");
        stVisS = ctx.stream("search.visitor.session");
        stVisG = ctx.stream("search.visitor.guest");
        stVisB = ctx.stream("search.visitor.bot");
        stBucket = ctx.stream("search.bucket");
        stClient = ctx.stream("search.client");
        int maxSession = 0;
        for (int o = 1; o <= orders.n; o++) maxSession = Math.max(maxSession, orders.session[o]);
        orderOfSession = new int[maxSession + 1];
        for (int o = 1; o <= orders.n; o++) if (orders.session[o] > 0) orderOfSession[orders.session[o]] = o;
        List<List<Market.Listing>> by = new ArrayList<>();
        for (int p = 0; p <= idx.maxProduct; p++) by.add(null);
        for (Market.Listing l : market.listings()) {
            if (l.productId() > idx.maxProduct) continue;
            List<Market.Listing> x = by.get(l.productId());
            if (x == null) by.set(l.productId(), x = new ArrayList<>(2));
            x.add(l);
        }
        listings = new Market.Listing[idx.maxProduct + 1][];
        for (int p = 0; p <= idx.maxProduct; p++) {
            List<Market.Listing> x = by.get(p);
            listings[p] = x == null ? new Market.Listing[0] : x.toArray(new Market.Listing[0]);
        }
    }

    // ================================================================ сутки

    void run(Path dir) throws IOException {
        int[][] consent = new int[28][4];   // web: заказов, с сессией; app: заказов, с сессией
        int[][] attrib = new int[28][4];    // web: трекаемых заказов, из поиска; app: то же
        List<Row> carry = new ArrayList<>();
        int orderPtr = 1, consentPtr = 1;
        try (PublishedSessions ss = PublishedSessions.open(dir)) {
            boolean have = ss.next();
            for (LocalDate d = firstDay; !d.isAfter(lastDay); d = d.plusDays(1)) {
                long ds = Facts.dayStart(d), de = ds + DAY;
                int slot = (int) Math.floorMod(d.toEpochDay(), 28L);
                Arrays.fill(consent[slot], 0);
                Arrays.fill(attrib[slot], 0);
                List<Row> batch = new ArrayList<>(carry);
                carry.clear();
                int[] tracked = new int[2];
                while (have && ss.start < de) {
                    tracked(ss, batch, tracked, attrib[slot]);
                    have = ss.next();
                }
                while (consentPtr <= orders.n && orders.created[consentPtr] < de) {
                    int o = consentPtr++;
                    byte ch = orders.channel[o];
                    if (ch == PublishedOrders.PHONE) continue;
                    consent[slot][ch * 2]++;
                    if (orders.session[o] > 0) consent[slot][ch * 2 + 1]++;
                }
                double[] c = new double[2], share = new double[2];
                for (int ch = 0; ch < 2; ch++) {
                    long all = 0, tr = 0, to = 0, fs = 0;
                    for (int k = 0; k < 28; k++) {
                        all += consent[k][ch * 2];
                        tr += consent[k][ch * 2 + 1];
                        to += attrib[k][ch * 2];
                        fs += attrib[k][ch * 2 + 1];
                    }
                    c[ch] = all >= 20 && tr > 0 ? (double) tr / all : (ch == WEB ? 0.13 : 0.26);
                    share[ch] = to >= 10 ? (double) fs / to : 0.3;
                }
                // запросы перед заказами без сессии: заказы из окна [ds + 1 ч, de + 1 ч)
                int[] orderChains = new int[2];
                long from = d.equals(firstDay) ? ds : ds + HOUR;
                while (orderPtr <= orders.n && orders.created[orderPtr] < from) orderPtr++;
                while (orderPtr <= orders.n && orders.created[orderPtr] < de + HOUR) {
                    int o = orderPtr++;
                    byte ch = orders.channel[o];
                    if (ch == PublishedOrders.PHONE || orders.session[o] > 0) continue;
                    if (stOrderPick.unit(o) >= share[ch]) continue;
                    orderChain(o, batch);
                    orderChains[ch]++;
                }
                long human = 0;
                for (int ch = 0; ch < 2; ch++) {
                    double want = tracked[ch] * (1 - c[ch]) / c[ch];
                    Rng rn = stChainN.at(d.toEpochDay(), ch);
                    long n = (long) want + (rn.nextDouble() < want - (long) want ? 1 : 0);
                    long rest = Math.max(0, n - orderChains[ch]);
                    for (int k = 0; k < rest; k++) guestChain(d, ds, (byte) ch, k, batch);
                    human += n + tracked[ch];
                }
                bots(d, ds, human, batch);
                emit(batch, de, carry);
                if (d.getDayOfMonth() == 1 && d.getMonthValue() % 3 == 1) {
                    Runtime rt = Runtime.getRuntime();
                    System.out.printf(java.util.Locale.ROOT, "  search: %s, запросов %d, куча %d МБ%n", d, st.queries,
                            (rt.totalMemory() - rt.freeMemory()) >> 20);
                }
            }
        }
    }

    private void emit(List<Row> batch, long de, List<Row> carry) throws IOException {
        batch.sort((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : a.type != b.type ? Byte.compare(a.type, b.type)
                : a.ka != b.ka ? Long.compare(a.ka, b.ka) : Long.compare(a.kb, b.kb));
        for (Row q : batch) {
            if (q.at >= cutoff) continue;
            if (q.at >= de) {
                carry.add(q);
                continue;
            }
            if (q.refines != null && q.refines.id == 0) continue;
            q.id = ids.nextInt();
            write(q);
        }
    }

    private void write(Row q) throws IOException {
        sQ.add(q.id, q.at, q.visitor, q.customer == 0 ? null : q.customer, q.session == 0 ? null : q.session,
                q.eventSeq == 0 ? null : q.eventSeq, PLATFORMS[q.platform], CLIENTS[q.client], q.raw, q.norm,
                SearchIndex.CORRECTIONS[q.m.correction()], q.refines == null ? null : q.refines.id, (short) q.page,
                SORTS[q.sort], (short) q.filters, q.found, (short) q.shown, q.took, ENGINES[q.engine],
                q.bucketB ? "b" : "a");
        for (int i = 0; i < q.shown; i++) {
            sI.add(q.id, (short) (i + 1), q.imp[i], q.offer[i] == 0 ? null : q.offer[i], q.ad != null && q.ad[i]);
        }
        st.count(q, FIX_BROKEN_FROM, FIX_BROKEN_TO);
        if (q.clicks == null) return;
        q.clicks.sort((a, b) -> Integer.compare(a.position(), b.position()));
        for (Click c : q.clicks) {
            if (c.at() >= cutoff) continue;
            sC.add(q.id, (short) c.position(), c.product(), c.at(), c.viewSeq() == 0 ? null : c.viewSeq(), c.cart(),
                    c.order() == 0 ? null : c.order());
            st.clicks++;
            if (c.order() > 0) st.clickOrders++;
        }
    }

    // ================================================================ согласившиеся: события search журнала

    private void tracked(PublishedSessions ss, List<Row> batch, int[] tracked, int[] attrib) {
        byte platform = ss.device;
        byte ch = platform == 3 ? APP : WEB;
        long visitor = ss.customer > 0 ? visitorOf(ss.customer, platform) : stVisS.at(ss.id).nextLong() >>> 11;
        int order = ss.id < orderOfSession.length ? orderOfSession[ss.id] : 0;
        boolean fromSearch = false;
        for (int i = 0; i < ss.events; i++) {
            if (ss.kind[i] != PublishedSessions.SEARCH) continue;
            tracked[ch]++;
            Rng r = stTracked.at(ss.id, i + 1);
            Row q = base(visitor, ss.customer, platform, r);
            q.at = ss.at[i];
            q.type = 0;
            q.ka = ss.id;
            q.kb = (long) (i + 1) << 8;
            q.session = ss.id;
            q.eventSeq = i + 1;
            q.raw = ss.query[i];
            engine(q);
            st.tracked++;
            boolean view = i + 1 < ss.events && ss.kind[i + 1] == PublishedSessions.VIEW;
            int x = view ? ss.product[i + 1] : 0;
            long until = i + 1 < ss.events ? ss.at[i + 1] : Math.max(ss.end, q.at);
            List<Row> chain = refine(q, x, r, until, 0.22);
            Row last = chain.getLast();
            if (x > 0 && last.m.found()) {
                int pos = serp(last, x, r);
                boolean cart = false;
                for (int j = i + 2; j < ss.events; j++) {
                    if (ss.kind[j] == PublishedSessions.ADD && ss.product[j] == x) cart = true;
                }
                int ord = order > 0 && orders.lineOf(order, x) > 0 ? order : 0;
                if (ord > 0) fromSearch = true;
                last.clicks = new ArrayList<>(1);
                last.clicks.add(new Click(pos, x, ss.at[i + 1], i + 2, cart, ord));
            }
            batch.addAll(chain);
        }
        if (order > 0) {
            attrib[ch * 2]++;
            if (fromSearch) attrib[ch * 2 + 1]++;
        }
    }

    // ================================================================ несогласные: перед заказом без сессии

    private void orderChain(int o, List<Row> batch) {
        Rng r = stOrder.at(o);
        byte ch = orders.channel[o];
        int c = orders.customer[o];
        byte platform = ch == APP ? 3 : webPlatform(c);
        Row q = base(visitorOf(c, platform), c, platform, r);
        long created = orders.created[o];
        q.at = Math.max(start, created - MIN - r.nextInt(39 * 60));
        q.type = 1;
        q.ka = o;
        int x = orders.product(o, 1);
        Catalog.Product p = cat.product(x);
        q.raw = text(r, p, q.at, TYPO, 0.03, 0.04);
        engine(q);
        st.orderChains++;
        List<Row> chain = refine(q, x, r, created - 40, 0.2);
        Row last = chain.getLast();
        if (last.m.found()) {
            int pos = serp(last, x, r);
            long t = Math.min(last.at + 5 + r.nextInt(55), created - 30);
            if (t <= last.at) t = last.at + 1;
            last.clicks = new ArrayList<>(1);
            last.clicks.add(new Click(pos, x, t, 0, true, o));
        }
        batch.addAll(chain);
    }

    // ================================================================ несогласные: прочие

    private final Map<Long, double[]> samplerDay = new LinkedHashMap<>();
    private int[] sampleIds = EMPTY;

    private int sampleProduct(LocalDate d, Rng r) {
        double[] cum = samplerDay.get(d.toEpochDay());
        if (cum == null) {
            samplerDay.clear();
            int n = 0;
            int[] ids = new int[idx.maxProduct];
            double[] w = new double[idx.maxProduct];
            double acc = 0;
            int day = (int) d.toEpochDay();
            for (Catalog.Product p : cat.products()) {
                if (!idx.alive(p.id, day)) continue;
                int age = day - idx.launchDay[p.id];
                double l = age < 30 ? 0.3 + 0.7 * age / 30.0 : 1.0;
                if (p.successorLaunch != null && !d.isBefore(p.successorLaunch)) l *= 0.35;
                acc += p.popularity * l;
                ids[n] = p.id;
                w[n++] = acc;
            }
            sampleIds = Arrays.copyOf(ids, n);
            cum = Arrays.copyOf(w, n);
            samplerDay.put(d.toEpochDay(), cum);
        }
        if (cum.length == 0) return 1;
        double x = r.nextDouble() * cum[cum.length - 1];
        int i = Arrays.binarySearch(cum, x);
        if (i < 0) i = -i - 1;
        return sampleIds[Math.min(i, sampleIds.length - 1)];
    }

    private void guestChain(LocalDate d, long ds, byte ch, int k, List<Row> batch) {
        Rng r = stChain.at(d.toEpochDay(), ch, k);
        int h = r.weighted(HOURS_MSK);
        long at = ds + Math.floorMod(h * HOUR + r.nextInt((int) HOUR) - Facts.MSK, DAY);
        int customer = 0;
        byte platform;
        long visitor;
        if (r.chance(0.35)) {
            customer = pickCustomer(r, at);
        }
        if (customer > 0) {
            platform = ch == APP ? 3 : webPlatform(customer);
            visitor = visitorOf(customer, platform);
        } else {
            platform = ch == APP ? 3 : (byte) r.weighted(new double[]{0.375, 0.5625, 0.0625});
            visitor = stVisG.at(d.toEpochDay(), ch, k).nextLong() >>> 11;
        }
        Row q = base(visitor, customer, platform, r);
        q.at = at;
        q.type = 2;
        q.ka = ((long) ch << 40) | d.toEpochDay();
        q.kb = (long) k << 8;
        int x = 0;
        if (r.chance(0.04)) {
            q.raw = QueryText.NOT_SOLD[r.nextInt(QueryText.NOT_SOLD.length)];
            int[] kind = {0};
            q.raw = QueryText.misspell(r, q.raw, kind, TYPO, 0, 0);
        } else {
            x = sampleProduct(d, r);
            q.raw = text(r, cat.product(x), at, TYPO, 0.03, 0.04);
        }
        engine(q);
        st.guestChains++;
        List<Row> chain = refine(q, x, r, Long.MAX_VALUE, 0.22);
        Row row = chain.getLast();
        if (row.shown > 0 && r.chance(0.55)) {
            row.clicks = new ArrayList<>(2);
            int p1 = clickPosition(row, r, 0);
            long t = row.at + 2 + (long) r.logNormal(8, 0.7);
            row.clicks.add(new Click(p1, row.imp[p1 - 1], t, 0, r.chance(0.09), 0));
            if (row.shown > p1 && r.chance(0.2)) {
                int p2 = clickPosition(row, r, p1);
                if (p2 > 0) {
                    t += 20 + (long) r.logNormal(50, 0.6);
                    row.clicks.add(new Click(p2, row.imp[p2 - 1], t, 0, r.chance(0.09), 0));
                }
            }
        }
        batch.addAll(chain);
    }

    /** Клиент, вошедший без согласия на аналитику: зарегистрирован к моменту; чаще — покупатель, ещё не ушедший. */
    private int pickCustomer(Rng r, long t) {
        int max = cs.lastRegisteredBefore(t);
        if (max <= 0) return 0;
        int id = 1 + r.nextInt(max);
        for (int tries = 0; tries < 8 && !cs.activeAt(id, t) && r.chance(0.7); tries++) id = 1 + r.nextInt(max);
        return id;
    }

    // ================================================================ боты

    private void bots(LocalDate d, long ds, long human, List<Row> batch) {
        Rng r = stBot.at(d.toEpochDay());
        double lambda = human * BOT_SHARE / (1 - BOT_SHARE) / 180.0;
        boolean peak = false;
        for (LocalDate p : BOT_PEAKS) peak |= p.equals(d);
        if (peak) lambda = Math.max(2, lambda * 6);
        int n = r.poisson(lambda);
        for (int k = 0; k < n; k++) {
            Rng b = stBot.at(d.toEpochDay(), k);
            long visitor = stVisB.at(d.toEpochDay(), k).nextLong() >>> 11;
            boolean script = b.chance(0.55);
            boolean ean = b.chance(0.4);
            int len = 60 + b.nextInt(340);
            int day = (int) d.toEpochDay();
            int[] all = byCategory().get(cat.product(sampleProduct(d, b)).category.id);
            int[] items = new int[all.length];
            int ni = 0;
            for (int p : all) if (idx.alive(p, day)) items[ni++] = p;
            if (ni == 0) continue;
            items = Arrays.copyOf(items, ni);
            int off = b.nextInt(items.length);
            long t = ds + b.nextInt((int) DAY);
            long step = 2 + b.nextInt(4);
            for (int j = 0; j < len; j++) {
                Row q = new Row();
                q.visitor = visitor;
                q.platform = 0;
                q.client = (byte) (script ? 4 : 0);
                q.bot = true;
                q.at = t;
                q.type = 3;
                q.ka = d.toEpochDay() * 1000 + k;
                q.kb = j;
                Catalog.Product p = cat.product(items[(off + j) % items.length]);
                q.raw = ean ? p.ean13 : p.sku;
                engine(q);
                serp(q, 0, b);
                q.took = (int) Math.max(3, Math.min(400, b.logNormal(18, 0.3)));
                batch.add(q);
                st.bots++;
                t += step;
                if (b.chance(0.03)) t += 1;
            }
        }
    }

    private Map<Integer, int[]> byCategory;

    /** Товары категории по id — бот обходит категорию товара, который сейчас в продаже. */
    private Map<Integer, int[]> byCategory() {
        if (byCategory != null) return byCategory;
        Map<Integer, List<Integer>> by = new HashMap<>();
        for (Catalog.Product p : cat.products()) by.computeIfAbsent(p.category.id, k -> new ArrayList<>()).add(p.id);
        byCategory = new HashMap<>();
        for (Map.Entry<Integer, List<Integer>> e : by.entrySet()) {
            byCategory.put(e.getKey(), e.getValue().stream().mapToInt(Integer::intValue).toArray());
        }
        return byCategory;
    }

    // ================================================================ запрос, уточнения, выдача

    private long visitorOf(int customer, byte platform) {
        return stVisC.at(customer, platform).nextLong() >>> 11;
    }

    private byte webPlatform(int customer) {
        String dev = cs.device(customer);
        return switch (dev) {
            case "desktop" -> 0;
            case "tablet" -> 2;
            default -> 1;
        };
    }

    private Row base(long visitor, int customer, byte platform, Rng r) {
        Row q = new Row();
        q.visitor = visitor;
        q.customer = customer;
        q.platform = platform;
        q.client = platform == 3 ? (byte) (stClient.unit(visitor) < 0.68 ? 2 : 3) : platform == 0 ? (byte) 0 : (byte) 1;
        q.bucketB = stBucket.unit(visitor) < B_SHARE;
        return q;
    }

    private Row next(Row prev, long at) {
        Row q = new Row();
        q.visitor = prev.visitor;
        q.customer = prev.customer;
        q.session = prev.session;
        q.platform = prev.platform;
        q.client = prev.client;
        q.bucketB = prev.bucketB;
        q.sort = prev.sort;
        q.filters = prev.filters;
        q.brand = prev.brand;
        q.refines = prev;
        q.at = at;
        q.type = prev.type;
        q.ka = prev.ka;
        q.kb = prev.kb + 1;
        return q;
    }

    /** Текст запроса о товаре с ошибкой набора; проверен на внутренние имена (иначе — вид товара). */
    private String text(Rng r, Catalog.Product p, long at, double typo, double layout, double translit) {
        long priceRub = Math.max(0, effPrice(p.id, at)) / 100;
        String q = QueryText.forProduct(r, p, idx, priceRub);
        int[] kind = {0};
        q = QueryText.misspell(r, q, kind, typo, layout, translit);
        if (q.isBlank() || isInternal(q)) q = p.kind.nameRu.toLowerCase(java.util.Locale.ROOT);
        return q;
    }

    private boolean isInternal(String s) {
        Boolean b = internal.get(s);
        if (b == null) {
            if (internal.size() > 200_000) internal.clear();
            internal.put(s, b = PublicNames.isInternal(s));
        }
        return b;
    }

    private void engine(Row q) {
        int e = Arrays.binarySearch(ENGINE_FROM, q.at);
        q.engine = (byte) (e >= 0 ? e : -e - 2);
        boolean broken = q.at >= FIX_BROKEN_FROM && q.at < FIX_BROKEN_TO;
        double u = stFix.unit(RandomStreams.fnv64(SearchIndex.norm(q.raw)));
        q.m = idx.match(q.raw, Facts.mskDay(q.at), u, broken ? FAIL_BROKEN : FAIL_NORMAL);
        q.norm = q.m.norm();
        if (isInternal(q.norm)) q.norm = SearchIndex.norm(q.raw);
    }

    /**
     * Уточнения на странице выдачи (≈ 25 % цепочек): добавить бренд или размер, убрать слово, исправить опечатку,
     * сменить сортировку, следующая страница, фильтр бренда. Все — до {@code until}.
     */
    private List<Row> refine(Row q0, int target, Rng r, long until, double p) {
        List<Row> chain = new ArrayList<>(2);
        chain.add(q0);
        serp(q0, 0, r);
        boolean failed = !q0.m.found();
        double pr = failed && target > 0 ? Math.min(0.5, p * 2) : p;
        if (!r.chance(pr)) return chain;
        int k = r.chance(0.85) ? 1 : r.chance(0.8) ? 2 : 3;
        long at = q0.at;
        for (int j = 0; j < k; j++) {
            long step = 4 + (long) r.logNormal(14, 0.6);
            if (at + step >= until - 2) break;
            at += step;
            Row prev = chain.getLast();
            Row q = next(prev, at);
            if (!refineText(prev, q, target, r)) break;
            engine(q);
            serp(q, 0, r);
            chain.add(q);
            st.refinements++;
        }
        return chain;
    }

    private boolean refineText(Row prev, Row q, int target, Rng r) {
        Catalog.Product t = target > 0 ? cat.product(target) : null;
        if (!prev.m.found()) {
            if (t == null) {
                q.raw = QueryText.NOT_SOLD[r.nextInt(QueryText.NOT_SOLD.length)];
                return true;
            }
            q.raw = cleanText(r, t, q.at);
            return true;
        }
        String kind = t == null ? null : t.kind.nameRu.toLowerCase(java.util.Locale.ROOT);
        for (int tries = 0; tries < 4; tries++) {
            double u = r.nextDouble();
            if (u < 0.2) {
                if (t == null) continue;
                q.raw = t.brand.name().toLowerCase(java.util.Locale.ROOT) + " " + kind;
            } else if (u < 0.33) {
                List<String> sp = t == null ? null : idx.specPhrases.get(t.id);
                if (sp == null) continue;
                q.raw = sp.get(r.nextInt(sp.size()));
            } else if (u < 0.42) {
                if (t == null || prev.norm.indexOf(' ') < 0) continue;
                q.raw = kind;
            } else if (u < 0.6) {
                q.raw = prev.raw;
                q.sort = (byte) (1 + r.nextInt(3));
                if (q.sort == prev.sort) q.sort = REL;
            } else if (u < 0.75) {
                if (prev.found <= prev.page * SCREEN[prev.platform] || prev.page >= MAX_PAGE) continue;
                q.raw = prev.raw;
                q.page = prev.page + 1;
            } else {
                if (prev.shown == 0 || prev.brand != 0) continue;
                q.raw = prev.raw;
                q.filters = prev.filters + 1;
                q.brand = t != null && r.chance(0.7) ? t.brand.id() : cat.product(prev.imp[0]).brand.id();
            }
            if (isInternal(q.raw)) continue;
            return true;
        }
        return false;
    }

    private String cleanText(Rng r, Catalog.Product p, long at) {
        String q = QueryText.forProduct(r, p, idx, Math.max(0, effPrice(p.id, at)) / 100);
        return q.isBlank() || isInternal(q) ? p.kind.nameRu.toLowerCase(java.util.Locale.ROOT) : q;
    }

    // ---------------------------------------------------------------- выдача

    private record Ranked(int found, int[] top) {
    }

    private final Map<String, Ranked> rankCache = new LinkedHashMap<>();
    private int rankDay = Integer.MIN_VALUE;

    private Ranked rank(SearchIndex.Intent in, int day, byte sort, int brand, long priceMaxRub, boolean cheap) {
        int need = MAX_PAGE * SCREEN[0] + 1;
        if (sort == REL && brand == 0 && priceMaxRub == 0 && !cheap) {
            int found = SearchIndex.found(in, day);
            int[] top = new int[Math.min(need, found)];
            int n = 0;
            for (int i = 0; i < in.products.length && n < top.length; i++) {
                if (idx.alive(in.products[i], day)) top[n++] = in.products[i];
            }
            return new Ranked(found, n == top.length ? top : Arrays.copyOf(top, n));
        }
        if (day != rankDay) {
            rankCache.clear();
            rankDay = day;
        }
        String key = in.id + "|" + sort + "|" + brand + "|" + priceMaxRub + "|" + cheap;
        Ranked rk = rankCache.get(key);
        if (rk != null) return rk;
        long noon = (long) day * DAY + 12 * HOUR - Facts.MSK;
        int[] cand = new int[in.products.length];
        long[] price = new long[in.products.length];
        int n = 0;
        for (int p : in.products) {
            if (!idx.alive(p, day)) continue;
            if (brand != 0 && cat.product(p).brand.id() != brand) continue;
            long pr = 0;
            if (priceMaxRub > 0 || cheap || sort == PRICE_ASC || sort == PRICE_DESC) {
                pr = effPrice(p, noon);
                if (pr < 0) pr = Long.MAX_VALUE / 2;
                if (priceMaxRub > 0 && pr > priceMaxRub * 100) continue;
            }
            cand[n] = p;
            price[n++] = pr;
        }
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        final byte s = cheap && sort == REL ? PRICE_ASC : sort;
        if (s != REL) {
            Arrays.sort(order, (a, b) -> {
                int c = switch (s) {
                    case PRICE_ASC -> Long.compare(price[a], price[b]);
                    case PRICE_DESC -> Long.compare(price[b], price[a]);
                    default -> Integer.compare(idx.launchDay[cand[b]], idx.launchDay[cand[a]]);
                };
                return c != 0 ? c : Integer.compare(a, b);
            });
        }
        int[] top = new int[Math.min(need, n)];
        for (int i = 0; i < top.length; i++) top[i] = cand[order[i]];
        rk = new Ranked(n, top);
        if (rankCache.size() < 100_000) rankCache.put(key, rk);
        return rk;
    }

    /** Цена товара для покупателя на момент, копеек: магазина или самого дешёвого продавца; −1 — не продаётся. */
    private long effPrice(int p, long t) {
        Catalog.Product prod = cat.product(p);
        long best = prod.assortment == Catalog.Assortment.ONLY_3P ? -1 : prices.priceAt(p, t);
        if (prod.assortment != Catalog.Assortment.ONLY_1P) {
            for (Market.Listing l : listings[p]) {
                int id = market.offerIdAt(l, t);
                if (id <= 0) continue;
                long pr = market.offerPriceKop(id);
                if (best < 0 || pr < best) best = pr;
            }
        }
        return best;
    }

    /** Предложение продавца в карточке выдачи (самое дешёвое, если дешевле магазина); 0 — магазин или никто. */
    private int offerOf(int p, long t) {
        Catalog.Product prod = cat.product(p);
        if (prod.assortment == Catalog.Assortment.ONLY_1P) return 0;
        long shop = prod.assortment == Catalog.Assortment.ONLY_3P ? -1 : prices.priceAt(p, t);
        int best = 0;
        long bp = Long.MAX_VALUE;
        for (Market.Listing l : listings[p]) {
            int id = market.offerIdAt(l, t);
            if (id <= 0) continue;
            long pr = market.offerPriceKop(id);
            if (pr < bp || pr == bp && id < best) {
                bp = pr;
                best = id;
            }
        }
        if (best == 0 || shop > 0 && shop <= bp) return 0;
        return best;
    }

    /**
     * Выдача запроса: найдено, первый экран, предложения, реклама; {@code x > 0} — товар, по которому будет клик:
     * выдача строится вокруг него (позиция — по смещению клика). Возвращает позицию {@code x} (с 1) или 0.
     */
    private int serp(Row q, int x, Rng r) {
        int day = Facts.mskDay(q.at);
        int screen = SCREEN[q.platform];
        int off = (q.page - 1) * screen;
        int[] list;
        int found;
        SearchIndex.Match m = q.m;
        if (m.sku() > 0) {
            found = idx.launchDay[m.sku()] <= day ? 1 : 0;
            list = found > 0 && off == 0 ? new int[]{m.sku()} : EMPTY;
        } else if (m.intent() == null) {
            found = 0;
            list = EMPTY;
        } else {
            Ranked rk = rank(m.intent(), day, q.sort, q.brand, m.priceMaxRub(), m.cheap());
            found = rk.found;
            int from = Math.min(off, rk.top.length), to = Math.min(off + screen, rk.top.length);
            list = Arrays.copyOfRange(rk.top, from, to);
        }
        boolean adSlot = q.page == 1 && !q.bot && m.intent() != null && found > screen && r.chance(0.45);
        int pos = 0;
        if (x > 0) {
            boolean onScreen = false;
            for (int v : list) onScreen |= v == x;
            if (!onScreen && !(m.intent() != null && idx.alive(x, day) && idx.contains(m.intent(), x))) found++;
            int organicSlots = Math.min(screen - (adSlot ? 1 : 0), Math.max(1, found - off));
            int[] rest = new int[list.length];
            int nr = 0;
            for (int v : list) if (v != x) rest[nr++] = v;
            int k = Math.min(organicPosition(r, organicSlots), nr + 1);
            int len = Math.min(organicSlots, nr + 1);
            int[] l2 = new int[len];
            int n = 0;
            for (int i = 0; i < nr && n < len; i++) {
                if (n == k - 1) l2[n++] = x;
                if (n < len) l2[n++] = rest[i];
            }
            if (n == k - 1 && n < len) l2[n++] = x;
            list = n == len ? l2 : Arrays.copyOf(l2, n);
            pos = k;
            if (q.bucketB && q.page == 1 && pos <= 3 && list.length >= 3) {
                int want = r.weighted(EXAM_B) + 1;
                int[] others = new int[2];
                int o = 0;
                for (int i = 0; i < 3; i++) if (i != pos - 1) others[o++] = list[i];
                if (r.chance(0.5)) {
                    int t = others[0];
                    others[0] = others[1];
                    others[1] = t;
                }
                o = 0;
                for (int i = 0; i < 3; i++) list[i] = i == want - 1 ? x : others[o++];
                pos = want;
            } else if (q.bucketB && q.page == 1 && list.length >= 3) {
                shuffle3(list, r);
            }
        } else {
            if (list.length > screen) list = Arrays.copyOf(list, screen);
            if (q.bucketB && q.page == 1 && list.length >= 3) shuffle3(list, r);
        }
        int[] offer = new int[list.length + (adSlot ? 1 : 0)];
        boolean[] ad = null;
        if (adSlot && list.length >= 2) {
            int adp = adProduct(m.intent(), day, q.at, list, r);
            if (adp > 0) {
                int[] l3 = new int[Math.min(screen, list.length + 1)];
                ad = new boolean[l3.length];
                int n = 0;
                for (int i = 0; i < list.length && n < l3.length; i++) {
                    if (n == 2) {
                        ad[n] = true;
                        l3[n++] = adp;
                    }
                    if (n < l3.length) l3[n++] = list[i];
                }
                if (n == 2 && n < l3.length) {
                    ad[n] = true;
                    l3[n++] = adp;
                }
                list = Arrays.copyOf(l3, n);
                ad = Arrays.copyOf(ad, n);
                if (pos >= 3) pos++;
                if (pos > list.length) pos = 0;
            }
        }
        offer = new int[list.length];
        for (int i = 0; i < list.length; i++) {
            offer[i] = ad != null && ad[i] ? adOffer(list[i], q.at) : offerOf(list[i], q.at);
        }
        // кликнутый товар мог не пройти фильтр выдачи — движок нашёл его по другим полям
        q.found = Math.max(found, off + list.length);
        q.imp = list;
        q.offer = offer;
        q.ad = ad;
        q.shown = list.length;
        if (!q.bot) q.took = took(q, r);
        return pos;
    }

    private static void shuffle3(int[] list, Rng r) {
        for (int i = 2; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int t = list[i];
            list[i] = list[j];
            list[j] = t;
        }
    }

    /** Позиция клика среди {@code slots} органических мест: каскад для A; у B верхние три — по одному смещению. */
    private static int organicPosition(Rng r, int slots) {
        int n = Math.min(slots, CLICK_A.length);
        double[] w = Arrays.copyOf(CLICK_A, n);
        return r.weighted(w) + 1;
    }

    /** Позиция клика по готовой выдаче (несогласные): каскад, у корзины B верхние три — по смещению; после {@code after}. */
    private int clickPosition(Row q, Rng r, int after) {
        int n = Math.min(q.shown, CLICK_A.length);
        if (after >= n) return 0;
        double[] w = new double[n];
        for (int i = after; i < n; i++) w[i] = q.bucketB && q.page == 1 && i < 3 ? EXAM_B[i] : CLICK_A[i];
        return r.weighted(w) + 1;
    }

    private int adProduct(SearchIndex.Intent in, int day, long t, int[] onScreen, Rng r) {
        int[] cand = new int[40];
        int n = 0;
        for (int i = 0; i < in.products.length && n < cand.length; i++) {
            int p = in.products[i];
            if (!idx.alive(p, day) || cat.product(p).assortment == Catalog.Assortment.ONLY_1P) continue;
            boolean dup = false;
            for (int v : onScreen) dup |= v == p;
            if (dup || adOffer(p, t) == 0) continue;
            cand[n++] = p;
        }
        return n == 0 ? 0 : cand[r.nextInt(n)];
    }

    /** Предложение рекламодателя: самое дешёвое действующее (продавец платит за показ). */
    private int adOffer(int p, long t) {
        int best = 0;
        long bp = Long.MAX_VALUE;
        for (Market.Listing l : listings[p]) {
            int id = market.offerIdAt(l, t);
            if (id <= 0) continue;
            long pr = market.offerPriceKop(id);
            if (pr < bp || pr == bp && id < best) {
                bp = pr;
                best = id;
            }
        }
        return best;
    }

    private int took(Row q, Rng r) {
        double ms = r.logNormal(34, 0.45);
        if (q.m.correction() != SearchIndex.NONE || q.m.typoNeeded()) ms += 18;
        if (q.sort != REL || q.brand != 0 || q.m.priceMaxRub() > 0 || q.m.cheap()) ms += 25;
        ms += 12 * (q.page - 1);
        LocalDate d = LocalDate.ofEpochDay(Facts.mskDay(q.at));
        for (LocalDate p : BOT_PEAKS) if (p.equals(d)) ms *= 1.4;
        return (int) Math.max(4, Math.min(2500, StrictMath.round(ms)));
    }
}
