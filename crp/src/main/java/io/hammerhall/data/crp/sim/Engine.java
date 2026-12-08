package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.gen.Planted;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;
import io.hammerhall.data.crp.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;


/**
 * Движок сопоставления — правила E1–E7 (README набора, «Правила торгов»): цена-время, цена сделки — цена стоящей
 * заявки; рыночная — до исполнения или защиты цены (±5 % от последней сделки); IOC, FOK, post-only; шаг, лот,
 * минимальная сумма; блокировка при подаче; самосделка — снимается стоящая своя; комиссия — в получаемом активе по
 * уровню на начало суток; с 01.12.2026 — тест, ликвидные, лимит неквалифицированных. Самопроверка повторяет эти
 * правила своим кодом ({@code check.Replay}), движок не вызывая.
 */
final class Engine {
    static final int R_MARKET_CLOSED = 0, R_DUPLICATE = 1, R_TICK = 2, R_LOT = 3, R_MIN_NOTIONAL = 4, R_TEST = 5,
            R_NOT_ALLOWED = 6, R_LIMIT_YEAR = 7, R_FUNDS = 8, R_POST_ONLY = 9, R_FOK = 10, R_USER = 11, R_SELF_TRADE = 12,
            R_IOC = 13, R_BAND = 14, R_NO_LIQUIDITY = 15, R_EXPIRED = 16, R_DELISTING = 17;

    final World world;
    final List<User> users;
    final Wallet wallet;
    final Purchases purchases;
    final Planted planted;
    final Sim sim;
    private final Pending<Order> orderRows;
    private final TableSink trades;
    final Book[] books = new Book[Defs.MARKETS.size() + 1];
    final long[] seq = new long[books.length];
    final long[] tradeSeq = new long[books.length];
    final long[] last = new long[books.length];
    private final List<TreeSet<Order>> gtc = new ArrayList<>();
    private final long[] expiryScheduled = new long[books.length];
    long nextOrderId = 1, nextTradeId = 1;
    long orders, tradesN, rejected;

    // дубли ключа клиента за сутки
    private final Map<String, Long> keys = new HashMap<>();
    private final ArrayDeque<Object[]> keyQueue = new ArrayDeque<>();

    // объём сделок для уровня комиссии: кольцо 31 сутки
    private final long[] dayVol;
    private final long[] rolling;
    private final List<List<Integer>> volDirty = new ArrayList<>();
    private final boolean[][] volMark;
    private int dayIdx = -1;
    private LocalDate today;
    private Defs.Fee[] fees;
    final LocalDate firstDay;
    /** История уровня комиссии (SCD2) — по тому же счёту, что комиссии сделок. */
    final TierHistory tierHistory;

    // свечи текущего часа
    private final long[][] candle = new long[books.length][];

    /** Слушатель сделок (поведение, AML). */
    interface TradeListener {
        void trade(Order maker, Order taker, long price, long qty, long quote, long ms);
    }

    TradeListener listener;

    Engine(World world, List<User> users, Wallet wallet, Purchases purchases, Planted planted, Sim sim, TableSink orderSink,
           TableSink trades) {
        this.world = world;
        this.users = users;
        this.wallet = wallet;
        this.purchases = purchases;
        this.planted = planted;
        this.sim = sim;
        this.orderRows = new Pending<>(orderSink);
        this.trades = trades;
        for (int m = 0; m < books.length; m++) {
            books[m] = new Book();
            gtc.add(new TreeSet<>((a, b) -> a.expiresMs != b.expiresMs ? Long.compare(a.expiresMs, b.expiresMs) : Long.compare(a.id, b.id)));
            if (m > 0) last[m] = world.market(m).openPrice();
        }
        int u = users.size();
        dayVol = new long[u * 31];
        rolling = new long[u];
        volMark = new boolean[31][u];
        for (int i = 0; i < 31; i++) volDirty.add(new ArrayList<>());
        firstDay = Defs.mskDate(world.start);
        tierHistory = new TierHistory(users, firstDay);
    }

    // ---------------------------------------------------------------- сутки и уровень комиссии

    /** Начало суток (полночь по Москве): уровень — по объёму за 30 предыдущих суток. */
    void dayStart(LocalDate d) {
        int D = (int) (d.toEpochDay() - firstDay.toEpochDay());
        if (D <= dayIdx) return;
        for (int day = dayIdx + 1; day <= D; day++) {
            int slot = Math.floorMod(day, 31);
            java.util.Set<Integer> changed = new java.util.HashSet<>(volDirty.get(slot));
            for (int u : volDirty.get(slot)) {
                rolling[u] -= dayVol[u * 31 + slot];
                dayVol[u * 31 + slot] = 0;
                volMark[slot][u] = false;
            }
            volDirty.get(slot).clear();
            int prev = Math.floorMod(day - 1, 31);
            if (day - 1 >= 0) {
                for (int u : volDirty.get(prev)) rolling[u] += dayVol[u * 31 + prev];
                changed.addAll(volDirty.get(prev));
            }
            tierHistory.day(day, changed, rolling, Defs.feesOn(firstDay.plusDays(day)));
        }
        dayIdx = D;
        today = d;
        fees = Defs.feesOn(d);
    }

    int tier(int u) {
        return TierHistory.tierOf(users.get(u), rolling[u], fees);
    }

    private void addVolume(int u, long kop) {
        int slot = Math.floorMod(dayIdx, 31);
        dayVol[u * 31 + slot] += kop;
        if (!volMark[slot][u]) {
            volMark[slot][u] = true;
            volDirty.get(slot).add(u);
        }
    }

    /** Комиссия: ставка ≥ 0 — вверх до единицы шкалы; доплата (ставка < 0) — вниз по модулю. */
    static long fee(long amount, int ppm) {
        long p = Math.abs((long) ppm);
        if (p == 0) return 0;
        if (amount <= Long.MAX_VALUE / p) {
            long x = amount * p;
            long q = x / 1_000_000L, r = x % 1_000_000L;
            return ppm >= 0 ? (r > 0 ? q + 1 : q) : -q;
        }
        java.math.BigInteger[] qr = java.math.BigInteger.valueOf(amount).multiply(java.math.BigInteger.valueOf(p))
                .divideAndRemainder(java.math.BigInteger.valueOf(1_000_000L));
        long q = qr[0].longValueExact();
        if (ppm >= 0) return qr[1].signum() > 0 ? q + 1 : q;
        return -q;
    }

    // ---------------------------------------------------------------- подача

    long submit(Order o, long ms) throws IOException {
        Defs.Market m = world.market(o.market);
        o.id = nextOrderId++;
        o.seq = ++seq[o.market];
        o.createdMs = ms;
        o.remaining = o.qty >= 0 ? o.qty : o.quoteAmount;
        orders++;
        orderRows.add(o);
        long sec = Math.floorDiv(ms, 1000);
        User u = users.get(o.user);
        Book book = books[o.market];
        int reject = validate(o, m, u, sec, book);
        if (reject >= 0) {
            close(o, ms, o.seq, Order.S_REJECTED, reject);
            rejected++;
            orderRows.flush();
            return o.id;
        }
        // ключ клиента — запомнить на сутки
        String kk = o.userId + "|" + o.clientKey;
        keys.put(kk, ms);
        keyQueue.addLast(new Object[]{kk, ms});
        // блокировка
        wallet.lock(o.user, o.lockAsset, o.lockLeft);
        if (o.e7Est >= 0) purchases.reserve(o.user, o.e7Year, o.e7Est);
        match(o, m, book, ms);
        if (o.open()) {
            if (o.type == Order.LIMIT && (o.tif == Order.GTC || o.tif == Order.POST_ONLY) && o.remaining > 0) {
                book.add(o);
                o.expiresMs = ms + Defs.GTC_DAYS * 86_400_000L;
                gtc.get(o.market).add(o);
                scheduleExpiry(o.market);
            } else if (o.remaining > 0 && o.type == Order.LIMIT) {
                close(o, ms, o.seq, Order.S_CANCELLED, R_IOC);
            } else if (o.remaining > 0 && bandStopped) {
                close(o, ms, o.seq, Order.S_CANCELLED, R_BAND);
            } else if (o.remaining > 0 && (o.band < 0 || o.filled == 0)) {
                close(o, ms, o.seq, Order.S_CANCELLED, R_NO_LIQUIDITY);
            } else {
                close(o, ms, o.seq, Order.S_FILLED, -1);
            }
        }
        orderRows.flush();
        return o.id;
    }

    /** Почему отклонить (код причины) или −1. Заодно — блокировка и оценка E7 у принятой. */
    private int validate(Order o, Defs.Market m, User u, long sec, Book book) {
        if (!m.open(sec) || !Defs.asset(m.base()).listed(sec)) return R_MARKET_CLOSED;
        // дубль ключа клиента за сутки
        long ms = o.createdMs;
        while (!keyQueue.isEmpty() && (long) keyQueue.peekFirst()[1] <= ms - 86_400_000L) {
            Object[] e = keyQueue.pollFirst();
            if (keys.get((String) e[0]) == (long) e[1]) keys.remove((String) e[0]);
        }
        String kk = o.userId + "|" + o.clientKey;
        if (keys.containsKey(kk)) {
            if (o.plant == 2) planted.add("duplicate_key", o.id);
            else return R_DUPLICATE;
        }
        if (o.type == Order.LIMIT && (o.price <= 0 || o.price % m.tick() != 0)) return R_TICK;
        if (o.qty >= 0 && (o.qty <= 0 || o.qty % m.lot() != 0)) return R_LOT;
        int k = world.point(sec);
        if (o.type == Order.MARKET) {
            long ref = last[o.market];
            o.band = o.side == Order.BUY ? ref * (100 + m.bandPct()) / 100 / m.tick() * m.tick()
                    : Math.ceilDiv(ref * (100 - m.bandPct()), 100L * m.tick()) * m.tick();
        }
        long notional = o.type == Order.LIMIT ? m.quote(o.price, o.qty)
                : o.qty >= 0 ? m.quote(last[o.market], o.qty) : o.quoteAmount;
        if (notional < m.minNotional()) return R_MIN_NOTIONAL;
        // E7 — покупка с 01.12.2026 (по Москве)
        LocalDate d = Defs.mskDate(sec);
        if (o.side == Order.BUY && !d.isBefore(Defs.LICENSE)) {
            long licMid = Defs.mskMidnight(Defs.LICENSE), trMid = Defs.mskMidnight(Defs.TRANSITION_END);
            boolean needTest = u.registeredAt >= licMid || sec >= trMid;
            if (needTest && (u.testAt == 0 || u.testAt > sec)) return R_TEST;
            boolean qualified = u.qualified(d);
            LocalDate liq = Defs.asset(m.base()).liquidFrom();
            if (!qualified && (liq == null || liq.isAfter(d))) return R_NOT_ALLOWED;
            long q = o.type == Order.LIMIT ? m.quote(o.price, o.qty) : o.qty >= 0 ? m.quote(o.band, o.qty) : o.quoteAmount;
            o.e7Est = world.toRubKop(m.quote(), q, k);
            o.e7Year = d.getYear() - 2026;
            o.e7Point = k;
            if (!qualified && purchases.used(o.user, o.e7Year) + o.e7Est > Defs.BUY_YEAR_KOP) {
                if (o.plant == 3) planted.add("limit_breach", o.id);
                else return R_LIMIT_YEAR;
            }
        }
        // средства
        if (o.side == Order.BUY) {
            o.lockAsset = m.quote();
            o.lockLeft = o.type == Order.LIMIT ? m.quote(o.price, o.qty) : o.qty >= 0 ? m.quote(o.band, o.qty) : o.quoteAmount;
        } else {
            o.lockAsset = m.base();
            o.lockLeft = o.qty;
        }
        if (wallet.available(o.user, o.lockAsset) < o.lockLeft) return R_FUNDS;
        if (o.tif == Order.POST_ONLY) {
            long best = book.best(o.side == Order.BUY ? Order.SELL : Order.BUY);
            if (best >= 0 && (o.side == Order.BUY ? o.price >= best : o.price <= best)) return R_POST_ONLY;
        }
        if (o.tif == Order.FOK) {
            long avail = 0;
            for (Book.Level l : book.opposite(o.side).values()) {
                if (o.side == Order.BUY ? l.price > o.price : l.price < o.price) break;
                for (Order x = l.head; x != null; x = x.next) if (x.user != o.user) avail += x.remaining;
                if (avail >= o.qty) break;
            }
            if (avail < o.qty) return R_FOK;
        }
        return -1;
    }

    private boolean bandStopped;

    private void match(Order o, Defs.Market m, Book book, long ms) throws IOException {
        bandStopped = false;
        boolean through = o.plant == 1;
        while (o.remaining > 0) {
            java.util.TreeMap<Long, Book.Level> opp = book.opposite(o.side);
            if (opp.isEmpty()) {
                if (o.type == Order.MARKET) o.band = -1;
                return;
            }
            Book.Level l = opp.firstEntry().getValue();
            if (through) {
                // заложенное trade_through: сначала — второй уровень (хуже лучшей встречной)
                through = false;
                java.util.Map.Entry<Long, Book.Level> second = opp.higherEntry(l.price);
                if (second != null && acceptable(o, second.getValue().price) && second.getValue().head.user != o.user
                        && l.head.user != o.user) {
                    Order mk = second.getValue().head;
                    long q = fillQty(o, m, mk);
                    if (q > 0) {
                        planted.add("trade_through", o.id);
                        fill(o, mk, m, book, q, ms);
                        continue;
                    }
                }
            }
            if (!acceptable(o, l.price)) {
                bandStopped = o.type == Order.MARKET;
                return;
            }
            Order mk = l.head;
            if (mk.user == o.user) {
                // E5: снимается стоящая своя
                book.remove(mk);
                gtc.get(mk.market).remove(mk);
                release(mk);
                close(mk, ms, o.seq, Order.S_CANCELLED, R_SELF_TRADE);
                continue;
            }
            long q = fillQty(o, m, mk);
            if (q <= 0) return;
            fill(o, mk, m, book, q, ms);
        }
    }

    private boolean acceptable(Order o, long price) {
        if (o.type == Order.LIMIT) return o.side == Order.BUY ? price <= o.price : price >= o.price;
        return o.side == Order.BUY ? price <= o.band : price >= o.band;
    }

    private long fillQty(Order o, Defs.Market m, Order mk) {
        if (o.qty >= 0) return Math.min(o.remaining, mk.remaining);
        long perLot = m.quote(mk.price, m.lot());
        long lots = o.remaining / perLot;
        return Math.min(mk.remaining, lots * m.lot());
    }

    private void fill(Order t, Order mk, Defs.Market m, Book book, long q, long ms) throws IOException {
        long price = mk.price;
        long quote = m.quote(price, q);
        long sec = Math.floorDiv(ms, 1000);
        Order buyer = t.side == Order.BUY ? t : mk, seller = t.side == Order.BUY ? mk : t;
        int base = m.base(), qa = m.quote();
        boolean takerBuys = t.side == Order.BUY;
        int bTier = tier(buyer.user), sTier = tier(seller.user);
        int bPpm = takerBuys ? fees[bTier].takerPpm() : fees[bTier].makerPpm();
        int sPpm = takerBuys ? fees[sTier].makerPpm() : fees[sTier].takerPpm();
        long feeB = fee(q, bPpm), feeS = fee(quote, sPpm);
        // покупатель: котируемый — из блокировки
        long reduce = buyer.type == Order.LIMIT ? m.quote(buyer.price, q) : buyer.qty >= 0 ? m.quote(buyer.band, q) : quote;
        buyer.lockLeft -= reduce;
        wallet.unlock(buyer.user, qa, reduce);
        wallet.trade(buyer.user, qa, -quote, sec);
        wallet.trade(buyer.user, base, q - feeB, sec);
        seller.lockLeft -= q;
        wallet.unlock(seller.user, base, q);
        wallet.trade(seller.user, base, -q, sec);
        wallet.trade(seller.user, qa, quote - feeS, sec);
        // E7: исполненная покупка — по курсу на момент подачи
        if (buyer.e7Est >= 0) purchases.realize(buyer.user, buyer.e7Year, world.toRubKop(qa, quote, buyer.e7Point));
        // объём для уровня комиссии
        long kop = world.toRubKop(qa, quote, world.point(sec));
        addVolume(buyer.user, kop);
        addVolume(seller.user, kop);
        book.reduce(mk, q);
        mk.filled += q;
        t.filled += q;
        t.remaining -= t.qty >= 0 ? q : quote;
        long id = nextTradeId++;
        long ts = ++tradeSeq[t.market];
        trades.add(id, t.market, ts, sec, (short) Math.floorMod(ms, 1000), BigDecimal.valueOf(price, Defs.asset(qa).scale()),
                BigDecimal.valueOf(q, Defs.asset(base).scale()), BigDecimal.valueOf(quote, Defs.asset(qa).scale()),
                takerBuys ? "buy" : "sell", mk.id, t.id, BigDecimal.valueOf(feeB, Defs.asset(base).scale()),
                BigDecimal.valueOf(feeS, Defs.asset(qa).scale()));
        tradesN++;
        last[t.market] = price;
        candle(t.market, price, q, quote);
        if (listener != null) listener.trade(mk, t, price, q, quote, ms);
        if (mk.remaining == 0) {
            book.remove(mk);
            gtc.get(mk.market).remove(mk);
            release(mk);
            close(mk, ms, t.seq, Order.S_FILLED, -1);
        }
    }

    /** Остаток блокировки и оценки E7 — снять. */
    private void release(Order o) {
        if (o.released) return;
        o.released = true;
        if (o.lockLeft > 0) wallet.unlock(o.user, o.lockAsset, o.lockLeft);
        o.lockLeft = 0;
        if (o.e7Est >= 0) purchases.unreserve(o.user, o.e7Year, o.e7Est);
    }

    private void close(Order o, long ms, long closedSeq, byte status, int reason) {
        if (status != Order.S_REJECTED) release(o);
        o.status = status;
        o.closedMs = ms;
        o.closedSeq = closedSeq;
        o.reason = (byte) reason;
    }

    // ---------------------------------------------------------------- снятие, срок, делистинг

    /** Снять заявку (пользователь, срок, делистинг): своё событие движка — свой seq. */
    boolean cancel(Order o, long ms, int reason) throws IOException {
        if (!o.open() || o.level == null) return false;
        books[o.market].remove(o);
        gtc.get(o.market).remove(o);
        close(o, ms, ++seq[o.market], reason == R_EXPIRED ? Order.S_EXPIRED : Order.S_CANCELLED, reason);
        orderRows.flush();
        return true;
    }

    private void scheduleExpiry(int market) {
        TreeSet<Order> s = gtc.get(market);
        if (s.isEmpty()) return;
        long at = s.first().expiresMs;
        if (expiryScheduled[market] != 0 && expiryScheduled[market] <= at) return;
        expiryScheduled[market] = at;
        sim.at(Ev.of(at, Ev.MARKET, market, () -> expire(market, at)));
    }

    private void expire(int market, long at) throws IOException {
        if (expiryScheduled[market] != at) return;
        expiryScheduled[market] = 0;
        TreeSet<Order> s = gtc.get(market);
        while (!s.isEmpty() && s.first().expiresMs <= at) cancel(s.first(), at, R_EXPIRED);
        scheduleExpiry(market);
    }

    void delist(int market, long ms) throws IOException {
        List<Order> open = new ArrayList<>();
        for (Book.Level l : books[market].bids.values()) for (Order x = l.head; x != null; x = x.next) open.add(x);
        for (Book.Level l : books[market].asks.values()) for (Order x = l.head; x != null; x = x.next) open.add(x);
        open.sort((a, b) -> Long.compare(a.id, b.id));
        for (Order o : open) cancel(o, ms, R_DELISTING);
    }

    // ---------------------------------------------------------------- свечи и снимки

    private void candle(int market, long price, long q, long quote) {
        long[] c = candle[market];
        if (c == null) {
            candle[market] = new long[]{price, price, price, price, q, quote, 1};
            return;
        }
        if (price > c[1]) c[1] = price;
        if (price < c[2]) c[2] = price;
        c[3] = price;
        c[4] += q;
        c[5] += quote;
        c[6]++;
    }

    /** Начало часа {@code hourMs}: свечи прошедшего часа, снимки стакана. */
    void hour(long hourMs, TableSink candles, TableSink snaps) throws IOException {
        long prev = hourMs / 1000 - 3_600;
        for (int m = 1; m < books.length; m++) {
            long[] c = candle[m];
            if (c == null) continue;
            Defs.Market mk = world.market(m);
            int qs = Defs.asset(mk.quote()).scale(), bs = Defs.asset(mk.base()).scale();
            candles.add(m, prev, BigDecimal.valueOf(c[0], qs), BigDecimal.valueOf(c[1], qs), BigDecimal.valueOf(c[2], qs),
                    BigDecimal.valueOf(c[3], qs), BigDecimal.valueOf(c[4], bs), BigDecimal.valueOf(c[5], qs), (int) c[6]);
            candle[m] = null;
        }
        long sec = hourMs / 1000;
        for (int m = 1; m < books.length; m++) {
            Defs.Market mk = world.market(m);
            if (!mk.open(sec)) continue;
            int qs = Defs.asset(mk.quote()).scale(), bs = Defs.asset(mk.base()).scale();
            for (byte side : new byte[]{Order.SELL, Order.BUY}) {
                int lv = 0;
                for (Book.Level l : books[m].side(side).values()) {
                    if (++lv > 10) break;
                    snaps.add(sec, m, side == Order.SELL ? "ask" : "bid", (short) lv, BigDecimal.valueOf(l.price, qs),
                            BigDecimal.valueOf(l.qty, bs), l.count);
                }
            }
        }
    }

    /** Конец окна: открытые заявки — строками «open». */
    void finish() throws IOException {
        orderRows.finish();
    }

    long pendingPeak() {
        return orderRows.peak;
    }

    /** Лучшая цена стороны или −1. */
    long best(int market, byte side) {
        return books[market].best(side);
    }

    TreeMap<Long, Book.Level> side(int market, byte side) {
        return books[market].side(side);
    }
}
