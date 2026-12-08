package io.hammerhall.data.sto.feedback;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Ids;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sto.StoKeys;
import io.hammerhall.data.sto.catalog.Catalog;
import io.hammerhall.data.sto.catalog.Kinds;
import io.hammerhall.data.sto.catalog.PriceBook;
import io.hammerhall.data.sto.customers.Customers;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.PublishedOrders;
import io.hammerhall.data.sto.ext.TsvReader;
import io.hammerhall.data.sto.market.Market;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static io.hammerhall.data.sto.ext.Facts.DAY;
import static io.hammerhall.data.sto.ext.Facts.HOUR;
import static io.hammerhall.data.sto.ext.Facts.MIN;
import static io.hammerhall.data.sto.ext.Facts.msk;

/**
 * Отзывы и вопросы «Кременъ» поверх опубликованных {@code reviews}, {@code orders} и {@code order_items}.
 *
 * <ul>
 *   <li><b>Поданное</b> ({@code review_submissions}): каждый отзыв {@code reviews} — подача {@code published} в момент
 *       {@code created_at}; сверх — отклонённое модерацией (правило магазина «только покупатели»: без покупки —
 *       {@code no_purchase}; ссылки, брань, телефоны, не о товаре, повтор, подозрительное устройство), в очереди на
 *       «сейчас» и отозванное. Модерация — правила за секунды или модератор за часы, у опубликованных — раньше
 *       ответа.</li>
 *   <li><b>Ответы</b> ({@code review_answers}) — к каждому {@code reviews.answered_at}: магазин у своего товара,
 *       продавец — у строки заказа продавца.</li>
 *   <li><b>Голоса</b> ({@code review_votes}) — сосредоточены: у большинства отзывов голосов нет, у немногих — десятки;
 *       не автор, после публикации, голосующий зарегистрирован раньше.</li>
 *   <li><b>Вопросы и ответы</b> ({@code product_questions}, {@code product_answers}) — о характеристиках (эталон —
 *       {@code product_specs}), гарантии, совместимости, применении, доставке; отвечают магазин, продавец и покупатели,
 *       получившие товар раньше (часть покупателей ошибается).</li>
 * </ul>
 * Заложено: волна оценок о цене на одну линейку ТВ (72 ч, в основном без покупки, часть — с нескольких устройств);
 * клиенты колец с общим адресом пишут с одного устройства; накрутка 5★ на товары одного продавца с нескольких устройств.
 */
final class FeedbackSim {
    static final byte WEB = 0, APP = 1, EMAIL = 2;
    static final String[] CHANNELS = {"web", "app", "email"};
    static final byte PUBLISHED = 0, REJECTED = 1, PENDING = 2, WITHDRAWN = 3;
    static final String[] STATUSES = {"published", "rejected", "pending", "withdrawn"};
    static final byte NO_PURCHASE = 0, SPAM = 1, PROFANITY = 2, PERSONAL = 3, OFF_TOPIC = 4, DUPLICATE = 5, SUSPICIOUS = 6;
    static final String[] REASONS = {"no_purchase", "spam_links", "profanity", "personal_data", "off_topic", "duplicate",
            "suspicious_device"};

    /** Заложено: волна оценок о цене (72 ч) на одну линейку ТВ; во всех профилях — не меньше 40 подач. */
    static final long BOMB_FROM = msk(2027, 4, 14, 10, 0), BOMB_TO = BOMB_FROM + 72 * HOUR;
    static final int BOMB_FULL = 600, BOMB_MIN = 40;
    /** Заложено: накрутка 5★ товарам одного продавца с нескольких устройств — три недели. */
    static final long FARM_FROM = msk(2026, 9, 1, 9, 0), FARM_TO = msk(2026, 9, 22, 9, 0);
    static final int FARM_FULL = 240, FARM_MIN = 12;

    private final Catalog cat;
    private final Customers cs;
    private final Market market;
    private final PriceBook prices;
    private final PublishedOrders orders;
    private final FeedbackTexts texts;
    private final long start, cutoff;
    private final double scale;
    private final LocalDate firstDay, lastDay;
    private final RandomStreams.Stream stBuyer, stDup, stNp, stPub, stBomb, stFarm, stFp, stVote, stQ, stAns;
    private final int[] ringOf;
    /** Заказы клиента: {@code [custStart[c], custStart[c + 1])} в {@code custOrders}. */
    private final int[] custStart, custOrders;
    /** Получения товара: у товара {@code p} — {@code [delStart[p], delStart[p + 1])}, значение — (момент << 32) | клиент. */
    private final int[] delStart;
    private final long[] deliveries;
    final FeedbackStats st = new FeedbackStats();

    // опубликованные отзывы (индекс = id)
    int nReviews;
    int[] rvOrder, rvProduct, rvCustomer, rvCreated, rvAnswered, rvModerated;
    byte[] rvScore;
    boolean[] rvText;
    private final Map<Integer, String> dupText = new HashMap<>();

    FeedbackSim(GenContext ctx, PublishedOrders orders) {
        this.cat = ctx.get(StoKeys.CATALOG);
        this.cs = ctx.get(StoKeys.CUSTOMERS);
        this.market = ctx.get(StoKeys.MARKET);
        this.prices = ctx.get(StoKeys.PRICES);
        this.orders = orders;
        this.texts = new FeedbackTexts(cat);
        this.start = ctx.period().startEpoch();
        this.cutoff = Facts.cutoff(ctx.period());
        this.scale = ctx.profile().scale();
        this.firstDay = ctx.period().from();
        this.lastDay = Facts.lastDay(ctx.period());
        stBuyer = ctx.stream("feedback.buyer");
        stDup = ctx.stream("feedback.duplicate");
        stNp = ctx.stream("feedback.no_purchase");
        stPub = ctx.stream("feedback.published");
        stBomb = ctx.stream("feedback.bomb");
        stFarm = ctx.stream("feedback.farm");
        stFp = ctx.stream("feedback.device");
        stVote = ctx.stream("feedback.votes");
        stQ = ctx.stream("feedback.questions");
        stAns = ctx.stream("feedback.answers");
        int nc = cs.size();
        ringOf = new int[nc + 1];
        Arrays.fill(ringOf, -1);
        for (int a = 1; a <= cs.addressCount(); a++) {
            int g = cs.sharedGroup(a);
            if (g >= 0) ringOf[cs.addressCustomer(a)] = g;
        }
        custStart = new int[nc + 2];
        for (int o = 1; o <= orders.n; o++) custStart[orders.customer[o] + 1]++;
        for (int c = 1; c <= nc + 1; c++) custStart[c] += custStart[c - 1];
        custOrders = new int[orders.n];
        int[] fill = Arrays.copyOf(custStart, nc + 1);
        for (int o = 1; o <= orders.n; o++) custOrders[fill[orders.customer[o]]++] = o;
        int maxProduct = 0;
        for (Catalog.Product p : cat.products()) maxProduct = Math.max(maxProduct, p.id);
        delStart = new int[maxProduct + 2];
        for (int o = 1; o <= orders.n; o++) {
            if (orders.delivered[o] == 0) continue;
            for (int i = orders.itemStart[o]; i < orders.itemStart[o + 1]; i++) delStart[orders.itemProduct[i] + 1]++;
        }
        for (int p = 1; p <= maxProduct + 1; p++) delStart[p] += delStart[p - 1];
        deliveries = new long[delStart[maxProduct + 1]];
        int[] df = Arrays.copyOf(delStart, maxProduct + 1);
        for (int o = 1; o <= orders.n; o++) {
            if (orders.delivered[o] == 0) continue;
            for (int i = orders.itemStart[o]; i < orders.itemStart[o + 1]; i++) {
                deliveries[df[orders.itemProduct[i]]++] = (long) orders.delivered[o] << 32 | orders.customer[o];
            }
        }
        for (int p = 1; p <= maxProduct; p++) Arrays.sort(deliveries, delStart[p], delStart[p + 1]);
    }

    // ================================================================ опубликованные отзывы

    void loadReviews(Path dir) throws IOException {
        int cap = 1 << 14, n = 0;
        int[] order = new int[cap], product = new int[cap], customer = new int[cap], created = new int[cap], answered = new int[cap];
        byte[] score = new byte[cap];
        boolean[] text = new boolean[cap];
        try (TsvReader r = TsvReader.open(dir.resolve("reviews.tsv.gz"))) {
            int cId = r.col("id"), cO = r.col("order_id"), cP = r.col("product_id"), cC = r.col("customer_id"),
                    cS = r.col("score"), cCr = r.col("created_at"), cA = r.col("answered_at"), cT = r.col("text");
            while (r.next()) {
                int id = r.getInt(cId);
                if (id != n + 1) throw new IllegalStateException("reviews: id " + id + " после " + n);
                if (id >= cap) {
                    cap *= 2;
                    order = Arrays.copyOf(order, cap);
                    product = Arrays.copyOf(product, cap);
                    customer = Arrays.copyOf(customer, cap);
                    created = Arrays.copyOf(created, cap);
                    answered = Arrays.copyOf(answered, cap);
                    score = Arrays.copyOf(score, cap);
                    text = Arrays.copyOf(text, cap);
                }
                order[id] = r.getInt(cO);
                product[id] = r.getInt(cP);
                customer[id] = r.getInt(cC);
                score[id] = (byte) r.getInt(cS);
                created[id] = r.getInt(cCr);
                answered[id] = r.getInt(cA, 0);
                text[id] = !r.isNull(cT);
                if (text[id] && stDup.unit(id) < DUP_SHARE) dupText.put(id, r.get(cT));
                n = id;
            }
        }
        nReviews = n;
        rvOrder = order;
        rvProduct = product;
        rvCustomer = customer;
        rvCreated = created;
        rvAnswered = answered;
        rvScore = score;
        rvText = text;
        rvModerated = new int[n + 1];
    }

    static final double DUP_SHARE = 0.025, NP_SHARE = 0.055, BUYER_REJECT = 0.012, BUYER_PENDING = 0.03;

    // ================================================================ поданное

    /** Подача, не попавшая в reviews (или опубликованная — с review). */
    static final class Sub {
        long at, key;
        byte type, status = PUBLISHED, reason = -1, channel, by = -1;
        int customer, product, order, review, score;
        long fp, moderated;
        String text;
    }

    long fp(int customer) {
        int g = ringOf[customer];
        if (g >= 0) return stFp.at(-1 - g).nextLong() >>> 11;
        String dev = cs.device(customer);
        return stFp.at(customer, deviceIndex(dev)).nextLong() >>> 11;
    }

    private static int deviceIndex(String dev) {
        return switch (dev) {
            case "desktop" -> 0;
            case "mobile_web" -> 1;
            case "tablet" -> 2;
            default -> 3;
        };
    }

    private byte channel(int customer, Rng r, boolean buyer) {
        if (buyer && r.chance(0.25)) return EMAIL;
        return cs.device(customer).equals("app") ? APP : WEB;
    }

    /** Получил ли клиент товар раньше момента. */
    boolean received(int customer, int product, long t) {
        if (customer <= 0 || customer + 1 >= custStart.length) return false;
        for (int i = custStart[customer]; i < custStart[customer + 1]; i++) {
            int o = custOrders[i];
            if (orders.delivered[o] != 0 && orders.delivered[o] < t && orders.lineOf(o, product) > 0) return true;
        }
        return false;
    }

    /** Модерация: правила за секунды или модератор за часы; не позже {@code limit}; после «сейчас» — в очереди. */
    private void moderate(Sub s, Rng r, double humanShare) {
        if (r.chance(humanShare)) {
            long done = s.at + 10 * MIN + (long) r.logNormal(3 * HOUR, 0.8);
            if (r.chance(0.05)) {
                s.status = WITHDRAWN;
                s.reason = -1;
                return;
            }
            if (done >= cutoff) {
                s.status = PENDING;
                s.reason = -1;
                return;
            }
            s.moderated = done;
            s.by = 1;
        } else {
            s.moderated = Math.min(s.at + 2 + r.nextInt(38), cutoff - 1);
            s.by = 0;
        }
    }

    /** Модерация опубликованного: раньше ответа и «сейчас». */
    long moderatePublished(int id) {
        Rng r = stPub.at(id);
        long created = rvCreated[id];
        long limit = Math.min(rvAnswered[id] != 0 ? rvAnswered[id] : Long.MAX_VALUE, cutoff) - 60;
        if (r.chance(0.13)) {
            long done = created + 10 * MIN + (long) r.logNormal(3 * HOUR, 0.8);
            if (done < limit) return -done;
        }
        return Math.max(created, Math.min(created + 2 + r.nextInt(38), cutoff - 1));
    }

    private int jScore(Rng r) {
        return 1 + r.weighted(new double[]{0.38, 0.07, 0.08, 0.1, 0.37});
    }

    /** Отклонённое и в очереди — по всему окну, по моменту подачи. */
    List<Sub> plan() {
        List<Sub> out = new ArrayList<>();
        // покупатели: строки полученных заказов
        for (int o = 1; o <= orders.n; o++) {
            if (orders.delivered[o] == 0) continue;
            for (int i = orders.itemStart[o]; i < orders.itemStart[o + 1]; i++) {
                int line = i - orders.itemStart[o] + 1;
                long key = (long) o << 8 | line;
                double u = stBuyer.unit(key);
                if (u >= BUYER_REJECT + BUYER_PENDING) continue;
                Rng r = stBuyer.at(o, line);
                long t = orders.delivered[o] + 2 * HOUR + (long) (r.exponential(5.5) * DAY);
                if (t >= cutoff) continue;
                Sub s = new Sub();
                s.type = 1;
                s.key = key;
                s.at = t;
                s.customer = orders.customer[o];
                s.product = orders.itemProduct[i];
                s.order = o;
                s.fp = fp(s.customer);
                s.channel = channel(s.customer, r, true);
                Catalog.Product p = cat.product(s.product);
                if (u < BUYER_REJECT) {
                    s.reason = (byte) (1 + r.weighted(new double[]{0.28, 0.24, 0.2, 0.28}));
                    switch (s.reason) {
                        case SPAM -> {
                            s.score = r.chance(0.85) ? 5 : 4;
                            s.text = texts.spam(r);
                        }
                        case PROFANITY -> {
                            s.score = r.chance(0.75) ? 1 : 2;
                            s.text = texts.profanity(r, p, s.score);
                        }
                        case PERSONAL -> {
                            s.score = jScore(r);
                            s.text = texts.personalData(r, p, s.score);
                        }
                        default -> {
                            s.score = 1 + r.weighted(new double[]{0.45, 0.3, 0.25});
                            s.text = texts.offTopic(r);
                        }
                    }
                    s.status = REJECTED;
                    moderate(s, r, s.reason == OFF_TOPIC ? 1.0 : s.reason == PROFANITY ? 0.3 : 0.1);
                } else {
                    // обычный отзыв в очереди модератора на «сейчас»
                    if (t < cutoff - 36 * HOUR) continue;
                    s.score = 1 + r.weighted(new double[]{0.06, 0.03, 0.14, 0.32, 0.45});
                    s.text = texts.review(r, p, s.score, true);
                    s.status = PENDING;
                }
                out.add(s);
            }
        }
        // повторы опубликованного и мнения не покупателей — рядом с отзывами
        for (int id = 1; id <= nReviews; id++) {
            if (rvText[id] && stDup.unit(id) < DUP_SHARE) {
                Rng r = stDup.at(id, 1);
                Sub s = new Sub();
                s.type = 2;
                s.key = id;
                s.at = rvCreated[id] + 5 * MIN + (long) (r.exponential(1.0) * DAY);
                if (s.at < cutoff) {
                    s.customer = rvCustomer[id];
                    s.product = rvProduct[id];
                    s.order = rvOrder[id];
                    s.score = rvScore[id];
                    s.text = FeedbackTexts.safe(dupText.get(id), "Повторяю отзыв.");
                    s.fp = fp(s.customer);
                    s.channel = channel(s.customer, r, true);
                    s.reason = DUPLICATE;
                    s.status = REJECTED;
                    moderate(s, r, 0.05);
                    out.add(s);
                }
            }
            if (stNp.unit(id) < NP_SHARE) {
                Rng r = stNp.at(id, 1);
                long t = rvCreated[id] + 10 * MIN + (long) (r.exponential(2.0) * DAY);
                int c = t < cutoff ? nonBuyer(r, rvProduct[id], t, 0) : 0;
                if (c > 0) {
                    Sub s = new Sub();
                    s.type = 3;
                    s.key = id;
                    s.at = t;
                    s.customer = c;
                    s.product = rvProduct[id];
                    s.score = jScore(r);
                    s.text = texts.review(r, cat.product(s.product), s.score, true);
                    s.fp = fp(c);
                    s.channel = channel(c, r, false);
                    s.reason = NO_PURCHASE;
                    s.status = REJECTED;
                    moderate(s, r, 0.08);
                    out.add(s);
                }
            }
        }
        bomb(out);
        farm(out);
        out.sort((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : a.type != b.type ? Byte.compare(a.type, b.type)
                : Long.compare(a.key, b.key));
        return out;
    }

    /** Клиент, зарегистрированный к моменту, не получавший этот товар; {@code fresh} > 0 — из зарегистрированных за столько секунд. */
    private int nonBuyer(Rng r, int product, long t, long fresh) {
        int max = cs.lastRegisteredBefore(t);
        if (max <= 0) return 0;
        int min = fresh > 0 ? Math.max(1, cs.lastRegisteredBefore(t - fresh)) : 1;
        if (min >= max) min = 1;
        for (int tries = 0; tries < 4; tries++) {
            int c = min + r.nextInt(max - min + 1);
            if (cs.registeredAt(c) < t && !received(c, product, t)) return c;
        }
        return 0;
    }

    /** Самая популярная линейка ТВ выдуманного бренда (не своей марки), продающаяся к началу волны. */
    int[] bombLine() {
        LocalDate d = LocalDate.ofEpochDay(Facts.mskDay(BOMB_FROM));
        Map<String, double[]> pop = new TreeMap<>();
        Map<String, List<Integer>> ids = new TreeMap<>();
        for (Catalog.Product p : cat.ofKind("tv")) {
            if (p.brand.privateLabel() || !p.aliveOn(d)) continue;
            String k = p.brand.name() + "|" + p.modelLine;
            pop.computeIfAbsent(k, x -> new double[1])[0] += p.popularity;
            ids.computeIfAbsent(k, x -> new ArrayList<>()).add(p.id);
        }
        String best = null;
        for (Map.Entry<String, double[]> e : pop.entrySet()) {
            if (best == null || e.getValue()[0] > pop.get(best)[0]) best = e.getKey();
        }
        if (best == null) return new int[0];
        return ids.get(best).stream().mapToInt(Integer::intValue).toArray();
    }

    private void bomb(List<Sub> out) {
        if (BOMB_FROM >= cutoff) return;
        int[] line = bombLine();
        if (line.length == 0) return;
        int n = Math.max(BOMB_MIN, (int) StrictMath.round(BOMB_FULL * scale));
        long[] shared = new long[4];
        for (int k = 0; k < shared.length; k++) shared[k] = stFp.at(-1_000_000 - k).nextLong() >>> 11;
        for (int j = 0; j < n; j++) {
            Rng r = stBomb.at(j);
            long t = BOMB_FROM + (long) ((BOMB_TO - BOMB_FROM) * StrictMath.pow(r.nextDouble(), 1.6));
            if (t >= cutoff) continue;
            int product = line[r.nextInt(line.length)];
            int c;
            boolean buyer = false;
            if (r.chance(0.08)) {
                c = recentBuyer(r, product, t);
                buyer = c > 0;
                if (!buyer) c = nonBuyer(r, product, t, 30 * DAY);
            } else {
                c = nonBuyer(r, product, t, r.chance(0.6) ? 30 * DAY : 0);
            }
            if (c <= 0) continue;
            Sub s = new Sub();
            s.type = 4;
            s.key = j;
            s.at = t;
            s.customer = c;
            s.product = product;
            s.score = r.chance(0.88) ? 1 : 2;
            s.text = texts.priceBomb(r);
            s.fp = r.chance(0.45) ? shared[r.nextInt(shared.length)] : fp(c);
            s.channel = channel(c, r, false);
            s.status = REJECTED;
            if (buyer) {
                s.order = orderWith(c, product, t);
                s.reason = OFF_TOPIC;
                moderate(s, r, 1.0);
            } else {
                s.reason = NO_PURCHASE;
                moderate(s, r, 0.03);
            }
            out.add(s);
            st.bomb++;
        }
    }

    /** Покупатель, получивший товар раньше момента (0 — нет). */
    private int recentBuyer(Rng r, int product, long t) {
        int a = delStart[product], b = delStart[product + 1];
        int k = upperIndex(a, b, t) - a;
        return k <= 0 ? 0 : (int) deliveries[a + r.nextInt(k)];
    }

    /** Первый индекс отрезка, у которого момент получения не раньше {@code t}. */
    private int upperIndex(int a, int b, long t) {
        long key = t << 32;
        int lo = a, hi = b;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (deliveries[mid] < key) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private int orderWith(int customer, int product, long t) {
        for (int i = custStart[customer]; i < custStart[customer + 1]; i++) {
            int o = custOrders[i];
            if (orders.delivered[o] != 0 && orders.delivered[o] < t && orders.lineOf(o, product) > 0) return o;
        }
        return 0;
    }

    /** Продавец накрутки: больше всех действующих листингов в начале окна. */
    int farmSeller() {
        Map<Integer, Integer> n = new TreeMap<>();
        for (Market.Listing l : market.listings()) {
            if (l.from() <= FARM_FROM && FARM_FROM < l.to()) n.merge(l.sellerId(), 1, Integer::sum);
        }
        int best = 0, bn = -1;
        for (Map.Entry<Integer, Integer> e : n.entrySet()) {
            if (e.getValue() > bn) {
                bn = e.getValue();
                best = e.getKey();
            }
        }
        return best;
    }

    private void farm(List<Sub> out) {
        if (FARM_FROM >= cutoff) return;
        int seller = farmSeller();
        if (seller == 0) return;
        List<Market.Listing> ls = market.listingsOfSeller(seller);
        int n = Math.max(FARM_MIN, (int) StrictMath.round(FARM_FULL * scale));
        long[] shared = new long[3];
        for (int k = 0; k < shared.length; k++) shared[k] = stFp.at(-2_000_000 - k).nextLong() >>> 11;
        for (int j = 0; j < n; j++) {
            Rng r = stFarm.at(j);
            long t = FARM_FROM + (long) ((FARM_TO - FARM_FROM) * r.nextDouble());
            if (t >= cutoff) continue;
            List<Integer> active = new ArrayList<>();
            for (Market.Listing l : ls) if (l.from() <= t && t < l.to()) active.add(l.productId());
            if (active.isEmpty()) continue;
            int product = active.get(r.nextInt(active.size()));
            int c = nonBuyer(r, product, t, 20 * DAY);
            if (c <= 0) continue;
            Sub s = new Sub();
            s.type = 5;
            s.key = j;
            s.at = t;
            s.customer = c;
            s.product = product;
            s.score = 5;
            s.text = texts.farm(r);
            s.fp = shared[r.nextInt(shared.length)];
            s.channel = r.chance(0.7) ? APP : WEB;
            s.status = REJECTED;
            s.reason = SUSPICIOUS;
            moderate(s, r, 0.0);
            out.add(s);
            st.farm++;
        }
    }

    /** Подачи по моменту: опубликованные (из reviews) и прочие ({@link #plan}); id — по порядку. */
    void writeSubmissions(List<Sub> plan, TableSink sink, Ids.Sequence ids) throws IOException {
        int pi = 0;
        for (int id = 1; id <= nReviews || pi < plan.size(); ) {
            boolean pub = id <= nReviews && (pi >= plan.size() || rvCreated[id] <= plan.get(pi).at);
            if (pub) {
                long m = moderatePublished(id);
                boolean human = m < 0;
                long mod = Math.abs(m);
                rvModerated[id] = (int) mod;
                Rng r = stPub.at(id, 1);
                int c = rvCustomer[id];
                sink.add(ids.nextInt(), c, rvProduct[id], rvOrder[id], id, (long) rvCreated[id], (short) rvScore[id], null,
                        fp(c), CHANNELS[channel(c, r, true)], STATUSES[PUBLISHED], null, mod, human ? "human" : "auto");
                st.count(PUBLISHED, -1, rvScore[id], human ? 1 : 0);
                id++;
            } else {
                Sub s = plan.get(pi++);
                sink.add(ids.nextInt(), s.customer, s.product, s.order == 0 ? null : s.order, null, s.at, (short) s.score,
                        s.text, s.fp, CHANNELS[s.channel], STATUSES[s.status],
                        s.status == REJECTED ? REASONS[s.reason] : null, s.by < 0 ? null : s.moderated,
                        s.by < 0 ? null : s.by == 0 ? "auto" : "human");
                st.count(s.status, s.status == REJECTED ? s.reason : -1, s.score, s.by);
            }
        }
    }

    // ================================================================ ответы и голоса

    void writeAnswers(TableSink sink) throws IOException {
        for (int id = 1; id <= nReviews; id++) {
            if (rvAnswered[id] == 0) continue;
            int o = rvOrder[id], line = orders.lineOf(o, rvProduct[id]);
            int seller = line > 0 ? orders.itemSeller[orders.itemStart[o] + line - 1] : 0;
            Rng r = stPub.at(id, 2);
            String t = texts.answer(r, cat.product(rvProduct[id]), rvScore[id], o, seller > 0);
            sink.add(id, (long) rvAnswered[id], seller > 0 ? "seller" : "shop", seller > 0 ? seller : null, t);
            st.answers++;
        }
    }

    void writeVotes(TableSink sink) throws IOException {
        long[] buf = new long[64];
        for (int id = 1; id <= nReviews; id++) {
            Rng r = stVote.at(id);
            double pAny = rvText[id] ? 0.45 : 0.24;
            if (!r.chance(pAny)) {
                st.reviewsNoVotes++;
                continue;
            }
            int n = 1 + (int) Math.min(400, r.logNormal(4.0, 1.1));
            long mod = rvModerated[id];
            int m = 0;
            for (int k = 0; k < n; k++) {
                // у голоса — свой поток: голоса после «сейчас» не сдвигают числа прежних (продление окна)
                Rng rk = stVote.at(id, k + 1);
                long t = mod + 60 + (long) (rk.exponential(25) * DAY);
                if (t >= cutoff) continue;
                int max = cs.lastRegisteredBefore(t);
                if (max <= 1) continue;
                int c = 1 + rk.nextInt(max);
                if (c == rvCustomer[id]) continue;
                double ph = rvText[id] ? 0.82 : 0.68;
                if (rvScore[id] == 1) ph -= 0.1;
                boolean helpful = rk.chance(ph);
                if (m == buf.length) buf = Arrays.copyOf(buf, m * 2);
                buf[m++] = (long) c << 32 | (t - mod) << 1 | (helpful ? 1 : 0);
            }
            Arrays.sort(buf, 0, m);
            int written = 0;
            for (int i = 0; i < m; i++) {
                int c = (int) (buf[i] >>> 32);
                if (i > 0 && (int) (buf[i - 1] >>> 32) == c) continue;
                long t = mod + ((buf[i] & 0xffffffffL) >>> 1);
                sink.add(id, c, t, (buf[i] & 1) == 1);
                written++;
            }
            st.votes += written;
            if (written == 0) st.reviewsNoVotes++;
        }
    }

    // ================================================================ вопросы о товаре

    private static final String[] NO_SPEC_KEYS = {"vendor_code", "model_year", "compatible_model", "net_weight_g"};
    private static final double[] HOURS_MSK = {0.2, 0.1, 0.05, 0.03, 0.03, 0.06, 0.2, 0.5, 0.9, 1.2, 1.3, 1.4, 1.4, 1.4,
            1.35, 1.35, 1.4, 1.5, 1.7, 1.9, 2.0, 1.8, 1.3, 0.6};

    record Answer(long at, String author, int seller, int customer, String text) {
    }

    record Question(long at, long key, int product, int customer, String topic, String specKey, String text,
                    String status, List<Answer> answers) {
    }

    List<Question> questions() {
        List<Question> out = new ArrayList<>();
        Map<String, Kinds.SpecKey> keys = cat.kinds().keys();
        for (LocalDate d = firstDay; !d.isAfter(lastDay); d = d.plusDays(1)) {
            long ds = Facts.dayStart(d);
            int a = orders.firstCreatedAtOrAfter(ds), b = orders.firstCreatedAtOrAfter(ds + DAY);
            if (b <= a) continue;
            Rng rd = stQ.at(d.toEpochDay());
            int k = rd.poisson(0.052 * (b - a));
            for (int j = 0; j < k; j++) {
                Rng r = stQ.at(d.toEpochDay(), j);
                int o = a + r.nextInt(b - a);
                int product = orders.product(o, 1 + r.nextInt(orders.lines(o)));
                Catalog.Product p = cat.product(product);
                int h = r.weighted(HOURS_MSK);
                long at = ds + Math.floorMod(h * HOUR + r.nextInt((int) HOUR) - Facts.MSK, DAY);
                if (at >= cutoff || at < start) continue;
                int max = cs.lastRegisteredBefore(at);
                if (max <= 0) continue;
                int asker = 1 + r.nextInt(max);
                List<Catalog.SpecValue> askable = new ArrayList<>();
                for (Catalog.SpecValue v : p.specs) {
                    if (keys.get(v.key()) == null || Arrays.asList(NO_SPEC_KEYS).contains(v.key())) continue;
                    if (FeedbackTexts.value(keys.get(v.key()), v).isEmpty()) continue;
                    askable.add(v);
                }
                boolean compat = p.spec("compatible_model") != null;
                double u = r.nextDouble();
                String topic = u < 0.55 && !askable.isEmpty() ? "spec" : u < 0.65 ? "warranty"
                        : u < 0.75 && compat ? "compatibility" : u < 0.88 ? "usage" : "delivery";
                Catalog.SpecValue sv = topic.equals("spec") ? askable.get(r.nextInt(askable.size())) : null;
                Kinds.SpecKey sk = sv == null ? null : keys.get(sv.key());
                String status = "published";
                String text;
                if (r.chance(0.04)) {
                    status = "rejected";
                    text = texts.questionSpam(r);
                } else {
                    text = sk != null ? texts.questionSpec(r, sk) : texts.question(r, topic, p);
                    if (at >= cutoff - 6 * HOUR && r.chance(0.6)) status = "pending";
                }
                List<Answer> ans = status.equals("published") ? answers(d.toEpochDay(), j, p, at, asker, topic, sv, sk)
                        : List.of();
                out.add(new Question(at, d.toEpochDay() << 20 | j, product, asker, topic, sk == null ? null : sk.key(), text,
                        status, ans));
            }
        }
        out.sort((x, y) -> x.at != y.at ? Long.compare(x.at, y.at) : Long.compare(x.key, y.key));
        return out;
    }

    private List<Answer> answers(long day, int j, Catalog.Product p, long asked, int asker, String topic,
                                 Catalog.SpecValue sv, Kinds.SpecKey sk) {
        Rng r = stAns.at(day, j);
        List<Answer> out = new ArrayList<>();
        double pOfficial = topic.equals("delivery") || topic.equals("warranty") ? 0.95 : 0.85;
        if (r.chance(pOfficial)) {
            long t = asked + 10 * MIN + (long) r.logNormal(5 * HOUR, 0.9);
            String author = "shop";
            int seller = 0;
            if (p.assortment != Catalog.Assortment.ONLY_1P && (p.assortment == Catalog.Assortment.ONLY_3P
                    || prices.priceAt(p.id, asked) <= 0)) {
                Market.OfferAt best = market.cheapestAt(p.id, asked);
                if (best != null) {
                    author = "seller";
                    seller = best.sellerId();
                } else if (p.assortment == Catalog.Assortment.ONLY_3P) {
                    author = null;
                }
            }
            if (author != null && t < cutoff) {
                String text = sv != null ? texts.answerSpec(r, sk, FeedbackTexts.value(sk, sv), author)
                        : texts.answerOther(r, topic, p, author);
                out.add(new Answer(t, author, seller, 0, text));
            }
        }
        double lambda = switch (topic) {
            case "spec", "usage", "compatibility" -> 1.4;
            case "warranty" -> 0.4;
            default -> 0;
        };
        int nb = r.poisson(lambda);
        int a = delStart[p.id], b = delStart[p.id + 1];
        List<Integer> used = new ArrayList<>();
        for (int k = 0; k < nb; k++) {
            Rng rk = stAns.at(day, j, k + 1);
            long t = asked + 30 * MIN + (long) rk.logNormal(30 * HOUR, 1.0);
            if (t >= cutoff) continue;
            int n = upperIndex(a, b, t) - a;
            if (n <= 0) continue;
            int c = (int) deliveries[a + rk.nextInt(n)];
            if (c == asker || used.contains(c)) continue;
            used.add(c);
            String text;
            if (sv != null) {
                String v = FeedbackTexts.value(sk, sv);
                if (rk.chance(0.08)) {
                    String w = wrongValue(rk, p, sv, sk);
                    if (w != null) {
                        v = w;
                        st.wrongAnswers++;
                    }
                }
                text = texts.answerSpec(rk, sk, v, "buyer");
            } else {
                text = texts.answerOther(rk, topic, p, "buyer");
            }
            out.add(new Answer(t, "buyer", 0, c, text));
        }
        out.sort((x, y) -> Long.compare(x.at, y.at));
        return out;
    }

    /** Неверное значение характеристики (другое из возможных у вида); {@code null} — подменить нечем. */
    static String wrongValue(Rng r, Catalog.Product p, Catalog.SpecValue sv, Kinds.SpecKey sk) {
        Kinds.Spec s = p.kind.spec(sv.key());
        if (s == null) return null;
        if (sv.num() != null) {
            double v = sv.num(), w;
            if (s.type == Kinds.VType.NUMLIST && s.nums != null && s.nums.length > 1) {
                do {
                    w = s.nums[r.nextInt(s.nums.length)];
                } while (w == v);
            } else if (s.type == Kinds.VType.RANGE && s.step > 0) {
                int k = 1 + r.nextInt(3);
                w = r.chance(0.5) && v - k * s.step >= s.lo ? v - k * s.step : v + k * s.step;
            } else {
                w = StrictMath.round(v * 1.25);
                if (w == v) return null;
            }
            return FeedbackTexts.value(sk, new Catalog.SpecValue(sv.key(), null, null, w));
        }
        if (s.ru != null && s.ru.length > 1) {
            String w;
            do {
                w = s.ru[r.nextInt(s.ru.length)];
            } while (w.equals(sv.textRu()));
            return w;
        }
        if (s.type == Kinds.VType.YN && sv.textRu() != null) return sv.textRu().equals("да") ? "нет" : "да";
        return null;
    }

    void writeQuestions(List<Question> qs, TableSink sq, TableSink sa, Ids.Sequence ids) throws IOException {
        for (Question q : qs) {
            int id = ids.nextInt();
            sq.add(id, q.product(), q.customer(), q.at(), q.topic(), q.specKey(), q.text(), q.status());
            int seq = 0;
            for (Answer a : q.answers()) {
                sa.add(id, (short) ++seq, a.at(), a.author(), a.seller() == 0 ? null : a.seller(),
                        a.customer() == 0 ? null : a.customer(), a.text());
                if (a.author().equals("buyer")) st.buyerAnswers++;
                st.questionAnswers++;
            }
            st.questions++;
        }
    }
}
