package io.hammerhall.data.crp.check;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Planted;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;

/**
 * Самопроверка повтором — правила E1–E9 своим кодом, по таблицам готового выпуска, движок генератора не вызывая
 * (иначе его ошибка подтвердила бы сама себя). События восстанавливаются из данных и идут в том же порядке, что у
 * биржи: момент (мс), затем движения денег вне торгов (целые секунды; по виду и id), затем события движка (по паре и
 * seq). Повтор сверяет: отказы и их причины, сделки (цена, кол-во, стороны, комиссии), итоги заявок, seq без
 * пропусков, доступный остаток ≥ 0 в каждый момент, проводки и остатки на конец суток, резервы, снимки стакана,
 * свечи. Заложенное ({@link Planted}) — исключения ровно по своим ключам.
 */
public final class Replay {
    static final String[] REASONS_E = {"market_closed", "duplicate_key", "tick_size", "lot_size", "min_notional",
            "test_required", "not_allowed", "limit_year", "insufficient_funds", "post_only", "fok_unfilled"};

    private final Path dir;
    private final Ref ref;
    private final Planted planted;
    private final long now;
    private final int na;
    private final Violations v = new Violations();

    // остатки
    private final long[] total, locked;
    private final long[] liab;
    private final Set<Integer> dirty = new HashSet<>();

    // книги и заявки
    private final Map<Integer, TreeMap<Long, ArrayDeque<O>>> bids = new HashMap<>(), asks = new HashMap<>();
    private final Map<Integer, Long> lastSeq = new HashMap<>(), lastTradeSeq = new HashMap<>(), last = new HashMap<>();
    private final Map<Long, O> open = new HashMap<>();
    private final Map<String, Long> keys = new HashMap<>();
    private final ArrayDeque<Object[]> keyQ = new ArrayDeque<>();

    // уровень комиссии
    private final long[][] vol;
    private final long[] rolling;
    private int dayIdx = -1;
    private LocalDate firstDay, today;
    private final Map<String, Ref.Fee> feeOn = new HashMap<>();
    /** История уровня комиссии (SCD2) — сверяется с повтором на каждые сутки и с комиссией каждой сделки. */
    private final Tiers tiers;

    // E7
    private final long[][] realized, reserved;

    // сделки и свечи
    private final Tsv trades;
    private final int tId, tMkt, tSeq, tAt, tMs, tPrice, tQty, tQuote, tSide, tMaker, tTaker, tBf, tSf;
    private boolean tradeAhead;
    private final TreeMap<Long, long[]> candleAgg = new TreeMap<>();

    long orders, tradesChecked, events;

    /** Заявка в повторе. */
    static final class O {
        long id, seq, createdMs, price, qty, quoteAmt, remaining, lockLeft, band, filled, e7Est = -1, closedMs = -1, closedSeq = -1;
        int market, user, lockAsset, e7Year, e7Point;
        boolean buy, limit, released;
        String tif, key;
        // из файла — ожидаемый итог
        String fStatus, fReason;
        long fFilled, fClosedMs, fClosedSeq;
        String status, reason;
    }

    private Replay(Path dir, Ref ref, Planted planted, long now) throws IOException {
        this.dir = dir;
        this.ref = ref;
        this.planted = planted;
        this.now = now;
        this.na = ref.assetCodes.size();
        total = new long[ref.users * na];
        locked = new long[ref.users * na];
        liab = new long[na];
        vol = new long[31][ref.users];
        rolling = new long[ref.users];
        realized = new long[3][ref.users];
        reserved = new long[3][ref.users];
        trades = new Tsv(dir, "trades");
        tId = trades.col("id");
        tMkt = trades.col("market_id");
        tSeq = trades.col("seq");
        tAt = trades.col("at");
        tMs = trades.col("at_ms");
        tPrice = trades.col("price");
        tQty = trades.col("qty");
        tQuote = trades.col("quote_amount");
        tSide = trades.col("taker_side");
        tMaker = trades.col("maker_order_id");
        tTaker = trades.col("taker_order_id");
        tBf = trades.col("buyer_fee");
        tSf = trades.col("seller_fee");
        firstDay = Ref.mskDate(ref.start);
        tiers = new Tiers(dir, ref);
    }

    public static void run(GenContext ctx, CheckReport report) throws IOException {
        long t0 = System.nanoTime();
        long[] n = check(ctx.config().out(), ctx.config(), ctx.planted(), report);
        ctx.log("повтор и проверки по таблицам: " + (System.nanoTime() - t0) / 1_000_000 + " мс; заявок " + n[0] + ", сделок " + n[1]);
    }

    /**
     * Проверить выпуск в {@code dir} (может быть и не папка прогона — тест портит копию и ждёт провала): повтор и
     * проверки по таблицам. Возвращает [заявок, сделок].
     */
    public static long[] check(Path dir, io.hammerhall.data.core.gen.Config cfg, Planted planted, CheckReport report)
            throws IOException {
        long now = cfg.period().nowEpoch();
        Ref ref = Ref.load(dir, cfg.period().startEpoch(), now);
        Replay r = new Replay(dir, ref, planted, now);
        r.replay();
        r.trades.close();
        r.v.report(report, "повтор торгов и денег (E1–E9): заявок " + r.orders + ", сделок " + r.tradesChecked + ", событий " + r.events);
        r.tiers.v.report(report, "история уровня комиссии (SCD2): версий " + r.tiers.rows + " — интервалы без разрывов, первая — "
                + "с регистрации, уровень на каждые сутки = объём за 30 суток, на «сейчас» — последняя, комиссии сделок — по ней");
        Statics.run(dir, cfg, planted, ref, report);
        return new long[]{r.orders, r.tradesChecked};
    }

    // ---------------------------------------------------------------- события

    /** Событие повтора: ключ (мс, класс, k1, k2) и действие. */
    abstract static class E implements Comparable<E> {
        final long ms;
        final int cls;
        final long k1, k2;

        E(long ms, int cls, long k1, long k2) {
            this.ms = ms;
            this.cls = cls;
            this.k1 = k1;
            this.k2 = k2;
        }

        abstract void run() throws IOException;

        @Override
        public int compareTo(E o) {
            int c = Long.compare(ms, o.ms);
            if (c != 0) return c;
            c = Integer.compare(cls, o.cls);
            if (c != 0) return c;
            c = Long.compare(k1, o.k1);
            if (c != 0) return c;
            return Long.compare(k2, o.k2);
        }
    }

    static final int P2P_CREATE = 0, WD_REQUEST = 1, FIAT_WD_REQUEST = 2, DEP_CREDIT = 3, FIAT_DEP = 4, P2P_SETTLE = 5,
            WD_FINAL = 6, FIAT_WD_FINAL = 7;

    private final PriorityQueue<E> pq = new PriorityQueue<>();

    private void replay() throws IOException {
        Money money = new Money(this, dir, ref);
        try (Tsv o = new Tsv(dir, "orders"); Ledger ledger = new Ledger(this, dir); Snaps snaps = new Snaps(this, dir)) {
            int id = o.col("id"), mk = o.col("market_id"), sq = o.col("seq"), us = o.col("user_id"), sd = o.col("side"),
                    ty = o.col("type"), tf = o.col("tif"), pr = o.col("price"), qt = o.col("qty"), qa = o.col("quote_amount"),
                    ca = o.col("created_at"), cm = o.col("created_ms"), ck = o.col("client_key"), st = o.col("status"),
                    fq = o.col("filled_qty"), cla = o.col("closed_at"), clm = o.col("closed_ms"), cls = o.col("closed_seq"),
                    rs = o.col("reason");
            O next = null;
            long nextHour = (Math.floorDiv(ref.start, 3_600) + 1) * 3_600;
            long nextMid = Ref.mskMidnight(Ref.mskDate(ref.start).plusDays(1));
            dayStart(Ref.mskDate(ref.start));
            while (true) {
                if (next == null && o.next()) {
                    next = new O();
                    next.id = o.l(id);
                    next.market = (int) o.l(mk);
                    Ref.Market m = ref.markets.get(next.market);
                    int qs = ref.scale[m.quote()], bs = ref.scale[m.base()];
                    next.seq = o.l(sq);
                    next.user = (int) o.l(us) - 1;
                    next.buy = o.s(sd).equals("buy");
                    next.limit = o.s(ty).equals("limit");
                    next.tif = o.nul(tf) ? null : o.s(tf);
                    next.price = o.u(pr, qs, -1);
                    next.qty = o.u(qt, bs, -1);
                    next.quoteAmt = o.u(qa, qs, -1);
                    next.createdMs = o.l(ca) * 1000 + o.l(cm);
                    next.key = o.s(ck);
                    next.fStatus = o.s(st);
                    next.fReason = o.nul(rs) ? null : o.s(rs);
                    next.fFilled = o.u(fq, bs, 0);
                    next.fClosedMs = o.nul(cla) ? -1 : o.l(cla) * 1000 + o.l(clm);
                    next.fClosedSeq = o.lOr(cls, -1);
                }
                long cand = Long.MAX_VALUE;
                if (next != null) cand = next.createdMs;
                if (!pq.isEmpty()) cand = Math.min(cand, pq.peek().ms);
                money.pull(cand, pq);
                if (!pq.isEmpty()) cand = Math.min(cand, pq.peek().ms);
                if (cand == Long.MAX_VALUE) break;
                // служебное: начало часа и суток — до событий этой миллисекунды
                while (Math.min(cand, now * 1000) >= nextHour * 1000 && nextHour <= now) {
                    if (nextHour >= nextMid) {
                        LocalDate d = Ref.mskDate(nextMid - 1);
                        ledger.dayEnd(d, nextMid);
                        dayStart(Ref.mskDate(nextMid));
                        nextMid = Ref.mskMidnight(Ref.mskDate(nextMid).plusDays(1));
                    }
                    flushCandles(nextHour, snaps);
                    snaps.hour(nextHour);
                    nextHour += 3_600;
                }
                if (cand >= now * 1000) break;
                E top = pq.peek();
                boolean arrival = next != null && (top == null || compareArrival(next, top) < 0);
                events++;
                if (arrival) {
                    O x = next;
                    next = null;
                    arrive(x);
                } else {
                    pq.poll().run();
                }
            }
            // конец окна
            while (nextHour <= now) {
                if (nextHour >= nextMid) {
                    ledger.dayEnd(Ref.mskDate(nextMid - 1), nextMid);
                    dayStart(Ref.mskDate(nextMid));
                    nextMid = Ref.mskMidnight(Ref.mskDate(nextMid).plusDays(1));
                }
                flushCandles(nextHour, snaps);
                snaps.hour(nextHour);
                nextHour += 3_600;
            }
            ledger.dayEnd(Ref.mskDate(now - 1), now + 1);
            tiers.finish();
            ledger.finish();
            snaps.finish();
            if (next != null || o.next()) v.add("заявки после «сейчас» в файле", "id " + (next != null ? next.id : o.s(id)));
            for (O x : open.values()) {
                if (!x.fStatus.equals("open")) v.add("заявка в повторе открыта, в файле — " + x.fStatus, "id " + x.id);
                else if (x.filled != x.fFilled) v.add("исполнено ≠ Σ сделок (открытая)", "id " + x.id);
            }
            if (tradeAhead || trades.next()) v.add("лишние сделки в файле", "id " + trades.s(tId));
            money.finish(v);
        }
        flushCandlesAll();
    }

    private int compareArrival(O a, E e) {
        int c = Long.compare(a.createdMs, e.ms);
        if (c != 0) return c;
        c = Integer.compare(2, e.cls);
        if (c != 0) return c;
        c = Long.compare(a.market, e.k1);
        if (c != 0) return c;
        return Long.compare(a.seq, e.k2);
    }

    // ---------------------------------------------------------------- остатки

    void change(int u, int a, long delta, String what) {
        int i = u * na + a;
        total[i] += delta;
        liab[a] += delta;
        dirty.add(i);
        if (total[i] - locked[i] < 0) v.add("доступный остаток < 0 (" + what + ")", "пользователь " + (u + 1) + " " + ref.assetCodes.get(a));
    }

    void lock(int u, int a, long x, String what) {
        int i = u * na + a;
        locked[i] += x;
        if (total[i] - locked[i] < 0) v.add("блокировка больше доступного (" + what + ")", "пользователь " + (u + 1) + " " + ref.assetCodes.get(a));
    }

    void unlock(int u, int a, long x, String what) {
        int i = u * na + a;
        locked[i] -= x;
        if (locked[i] < 0) v.add("снятие блокировки больше заблокированного (" + what + ")", "пользователь " + (u + 1));
    }

    long avail(int u, int a) {
        int i = u * na + a;
        return total[i] - locked[i];
    }

    long total(int u, int a) {
        return total[u * na + a];
    }

    Set<Integer> takeDirty() {
        Set<Integer> d = new HashSet<>(dirty);
        dirty.clear();
        return d;
    }

    long liabilities(int a) {
        return liab[a];
    }

    Violations violations() {
        return v;
    }

    Planted planted() {
        return planted;
    }

    // ---------------------------------------------------------------- сутки: уровень комиссии

    private void dayStart(LocalDate d) {
        int D = (int) (d.toEpochDay() - firstDay.toEpochDay());
        for (int day = dayIdx + 1; day <= D; day++) {
            int slot = Math.floorMod(day, 31);
            int prev = Math.floorMod(day - 1, 31);
            for (int u = 0; u < ref.users; u++) {
                rolling[u] -= vol[slot][u];
                vol[slot][u] = 0;
                if (day >= 1) rolling[u] += vol[prev][u];
            }
            tiers.day(firstDay.plusDays(day), rolling);
        }
        dayIdx = D;
        today = d;
        feeOn.clear();
        for (Ref.Fee f : ref.fees) {
            if (f.from().isAfter(d)) continue;
            Ref.Fee have = feeOn.get(f.tier());
            if (have == null || f.from().isAfter(have.from())) feeOn.put(f.tier(), f);
        }
    }

    private Ref.Fee tierFee(int u) {
        if (ref.kind[u].equals("market_maker")) return feeOn.get("mm");
        Ref.Fee best = null;
        for (Ref.Fee f : feeOn.values()) {
            if (f.tier().equals("mm")) continue;
            if (rolling[u] >= f.minKop() && (best == null || f.minKop() > best.minKop())) best = f;
        }
        return best;
    }

    static long fee(long amount, int ppm) {
        java.math.BigInteger[] qr = java.math.BigInteger.valueOf(amount).multiply(java.math.BigInteger.valueOf(Math.abs((long) ppm)))
                .divideAndRemainder(java.math.BigInteger.valueOf(1_000_000L));
        long q = qr[0].longValueExact();
        if (ppm >= 0) return qr[1].signum() > 0 ? q + 1 : q;
        return -q;
    }

    // ---------------------------------------------------------------- E7

    /** Нужен ли тест: новым пользователям — с даты правила, всем — с конца переходного периода. */
    boolean testRequired(int u, long sec) {
        LocalDate d = Ref.mskDate(sec);
        LocalDate newFrom = ref.ruleFrom("new_users", "test_required", 10_000);
        LocalDate oldFrom = ref.ruleFrom("old_users", "test_required", 10_000);
        if (newFrom == null || d.isBefore(newFrom)) return false;
        boolean isNew = ref.registered[u] >= Ref.mskMidnight(newFrom);
        return isNew || (oldFrom != null && !d.isBefore(oldFrom));
    }

    boolean qualified(int u, LocalDate d) {
        return ref.qualifiedFrom[u] != null && !ref.qualifiedFrom[u].isAfter(d);
    }

    long yearLimitKop(LocalDate d) {
        long v4 = ref.rule("non_qualified", "buy_year_rub", d);
        return v4 < 0 ? -1 : v4 / 100;
    }

    int yearIdx(LocalDate d) {
        return d.getYear() - 2026;
    }

    long used(int u, int y) {
        return realized[y][u] + reserved[y][u];
    }

    void reserve(int u, int y, long kop) {
        reserved[y][u] += kop;
    }

    void unreserve(int u, int y, long kop) {
        reserved[y][u] -= kop;
    }

    void realize(int u, int y, long kop) {
        realized[y][u] += kop;
    }

    long realized(int u, int y) {
        return realized[y][u];
    }

    // ---------------------------------------------------------------- подача заявки

    private TreeMap<Long, ArrayDeque<O>> side(int m, boolean buy) {
        return (buy ? bids : asks).computeIfAbsent(m, k -> buy ? new TreeMap<>(Comparator.reverseOrder()) : new TreeMap<>());
    }

    private void checkSeq(int m, long seq, String what) {
        long prev = lastSeq.getOrDefault(m, 0L);
        if (seq != prev + 1) v.add("seq пары с пропуском или не по порядку", what + ": пара " + m + " seq " + seq + " после " + prev);
        lastSeq.put(m, seq);
    }

    private void arrive(O o) throws IOException {
        orders++;
        Ref.Market m = ref.markets.get(o.market);
        long sec = Math.floorDiv(o.createdMs, 1000);
        checkSeq(o.market, o.seq, "подача " + o.id);
        String reason = validate(o, m, sec);
        boolean fileRejected = o.fStatus.equals("rejected");
        if (reason != null) {
            boolean plantedDup = reason.equals("duplicate_key") && planted.has("duplicate_key", o.id);
            boolean plantedBreach = reason.equals("limit_year") && planted.has("limit_breach", o.id);
            if (fileRejected && reason.equals(o.fReason)) {
                if (o.fClosedSeq != o.seq || o.fClosedMs != o.createdMs) v.add("отказ: закрыта не своим событием", "id " + o.id);
                return;
            }
            if (!(plantedDup || plantedBreach) || fileRejected) {
                v.add("отказ не совпал (повтор: " + reason + ", файл: " + o.fStatus + " " + o.fReason + ")", "id " + o.id);
                return;
            }
            String r2 = validate(o, m, sec, plantedDup, plantedBreach);
            if (r2 != null) {
                v.add("заложенное отклонено по другой причине " + r2, "id " + o.id);
                return;
            }
        } else if (fileRejected) {
            v.add("отказ без причины по правилам (файл: " + o.fReason + ")", "id " + o.id);
            return;
        }
        String kk = (o.user + 1) + "|" + o.key;
        keys.put(kk, o.createdMs);
        keyQ.addLast(new Object[]{kk, o.createdMs});
        lock(o.user, o.lockAsset, o.lockLeft, "заявка " + o.id);
        if (o.e7Est >= 0) reserve(o.user, o.e7Year, o.e7Est);
        boolean through = planted.has("trade_through", o.id);
        boolean bandStop = false, empty = false;
        if (through) {
            applyFileTrades(o, m, sec);
        } else {
            TreeMap<Long, ArrayDeque<O>> opp = side(o.market, !o.buy);
            while (o.remaining > 0) {
                if (opp.isEmpty()) {
                    empty = true;
                    break;
                }
                Map.Entry<Long, ArrayDeque<O>> lvl = opp.firstEntry();
                long p = lvl.getKey();
                boolean ok = o.limit ? (o.buy ? p <= o.price : p >= o.price) : (o.buy ? p <= o.band : p >= o.band);
                if (!ok) {
                    bandStop = !o.limit;
                    break;
                }
                O mk = lvl.getValue().peekFirst();
                if (mk.user == o.user) {
                    removeFromBook(mk);
                    closeOrder(mk, o.createdMs, o.seq, "cancelled", "self_trade");
                    continue;
                }
                long q;
                if (o.qty >= 0) {
                    q = Math.min(o.remaining, mk.remaining);
                } else {
                    long perLot = m.quote(p, m.lot(), ref.unit(m.base()));
                    q = Math.min(mk.remaining, o.remaining / perLot * m.lot());
                }
                if (q <= 0) break;
                fill(o, mk, m, q, sec);
            }
        }
        if (o.status == null) {
            if (o.limit && ("gtc".equals(o.tif) || "post_only".equals(o.tif)) && o.remaining > 0) {
                side(o.market, o.buy).computeIfAbsent(o.price, k -> new ArrayDeque<>()).addLast(o);
                open.put(o.id, o);
                if (!o.fStatus.equals("open") && !o.fStatus.equals("filled") && !o.fStatus.equals("cancelled")
                        && !o.fStatus.equals("expired")) {
                    v.add("стоящая заявка с итогом " + o.fStatus, "id " + o.id);
                }
                if (o.fStatus.equals("cancelled") && !"self_trade".equals(o.fReason) || o.fStatus.equals("expired")) {
                    long ms = o.fClosedMs;
                    O x = o;
                    pq.add(new E(ms, 2, o.market, o.fClosedSeq) {
                        @Override
                        void run() {
                            cancelEvent(x);
                        }
                    });
                }
            } else if (o.remaining > 0 && o.limit) {
                closeOrder(o, o.createdMs, o.seq, "cancelled", "ioc_remainder");
            } else if (o.remaining > 0 && bandStop) {
                closeOrder(o, o.createdMs, o.seq, "cancelled", "price_band");
            } else if (o.remaining > 0 && (empty || o.filled == 0)) {
                closeOrder(o, o.createdMs, o.seq, "cancelled", "no_liquidity");
            } else {
                closeOrder(o, o.createdMs, o.seq, "filled", null);
            }
        }
    }

    /** Причина отказа по правилам E2–E7 (в порядке проверки) или null; заодно — блокировка и оценка E7. */
    private String validate(O o, Ref.Market m, long sec) {
        return validate(o, m, sec, false, false);
    }

    private String validate(O o, Ref.Market m, long sec, boolean skipDup, boolean skipLimit) {
        if (sec < m.openedAt() || sec >= m.closedAt() || sec < ref.listedAt[m.base()] || sec >= ref.delistedAt[m.base()]) {
            return "market_closed";
        }
        while (!keyQ.isEmpty() && (long) keyQ.peekFirst()[1] <= o.createdMs - 86_400_000L) {
            Object[] e = keyQ.pollFirst();
            if (keys.get((String) e[0]) == (long) e[1]) keys.remove((String) e[0]);
        }
        if (!skipDup && keys.containsKey((o.user + 1) + "|" + o.key)) return "duplicate_key";
        if (o.limit && (o.price <= 0 || o.price % m.tick() != 0)) return "tick_size";
        if (o.qty >= 0 && (o.qty <= 0 || o.qty % m.lot() != 0)) return "lot_size";
        long bu = ref.unit(m.base());
        long lastP = last.getOrDefault(o.market, m.open());
        if (!o.limit) {
            o.band = o.buy ? lastP * (100 + m.band()) / 100 / m.tick() * m.tick()
                    : Math.ceilDiv(lastP * (100 - m.band()), 100L * m.tick()) * m.tick();
        }
        long notional = o.limit ? m.quote(o.price, o.qty, bu) : o.qty >= 0 ? m.quote(lastP, o.qty, bu) : o.quoteAmt;
        if (notional < m.min()) return "min_notional";
        LocalDate d = Ref.mskDate(sec);
        long limit = yearLimitKop(d);
        if (o.buy && limit >= 0) {
            if (testRequired(o.user, sec) && (ref.testAt[o.user] == 0 || ref.testAt[o.user] > sec)) return "test_required";
            boolean q = qualified(o.user, d);
            LocalDate liq = ref.liquidFrom[m.base()];
            if (!q && (liq == null || liq.isAfter(d))) return "not_allowed";
            long qv = o.limit ? m.quote(o.price, o.qty, bu) : o.qty >= 0 ? m.quote(o.band, o.qty, bu) : o.quoteAmt;
            int k = ref.point(sec);
            o.e7Est = ref.kop(m.quote(), qv, k);
            o.e7Year = yearIdx(d);
            o.e7Point = k;
            if (!skipLimit && !q && used(o.user, o.e7Year) + o.e7Est > limit) return "limit_year";
        }
        o.lockAsset = o.buy ? m.quote() : m.base();
        o.lockLeft = o.buy ? (o.limit ? m.quote(o.price, o.qty, bu) : o.qty >= 0 ? m.quote(o.band, o.qty, bu) : o.quoteAmt) : o.qty;
        o.remaining = o.qty >= 0 ? o.qty : o.quoteAmt;
        if (avail(o.user, o.lockAsset) < o.lockLeft) return "insufficient_funds";
        if ("post_only".equals(o.tif)) {
            TreeMap<Long, ArrayDeque<O>> opp = side(o.market, !o.buy);
            if (!opp.isEmpty() && (o.buy ? o.price >= opp.firstKey() : o.price <= opp.firstKey())) return "post_only";
        }
        if ("fok".equals(o.tif)) {
            long have = 0;
            for (Map.Entry<Long, ArrayDeque<O>> e : side(o.market, !o.buy).entrySet()) {
                if (o.buy ? e.getKey() > o.price : e.getKey() < o.price) break;
                for (O x : e.getValue()) if (x.user != o.user) have += x.remaining;
                if (have >= o.qty) break;
            }
            if (have < o.qty) return "fok_unfilled";
        }
        return null;
    }

    private Ref.Market mkt(int id) {
        return ref.markets.get(id);
    }

    private void fill(O t, O mk, Ref.Market m, long q, long sec) throws IOException {
        long bu = ref.unit(m.base());
        long price = mk.price;
        long quote = m.quote(price, q, bu);
        O buyer = t.buy ? t : mk, seller = t.buy ? mk : t;
        Ref.Fee fb = tierFee(buyer.user), fs = tierFee(seller.user);
        long feeB = fee(q, t.buy ? fb.taker() : fb.maker());
        long feeS = fee(quote, t.buy ? fs.maker() : fs.taker());
        long tradeSeq = lastTradeSeq.getOrDefault(t.market, 0L) + 1;
        lastTradeSeq.put(t.market, tradeSeq);
        // сделка из файла — та же
        if (!nextTrade()) {
            v.add("сделки в файле кончились", "заявка " + t.id);
        } else {
            int qs = ref.scale[m.quote()], bs = ref.scale[m.base()];
            boolean same = trades.l(tMkt) == t.market && trades.l(tSeq) == tradeSeq && trades.l(tMaker) == mk.id
                    && trades.l(tTaker) == t.id && trades.u(tPrice, qs, -1) == price && trades.u(tQty, bs, -1) == q
                    && trades.u(tQuote, qs, -1) == quote && trades.s(tSide).equals(t.buy ? "buy" : "sell")
                    && trades.l(tAt) * 1000 + trades.l(tMs) == t.createdMs && trades.u(tBf, bs, 0) == feeB
                    && trades.u(tSf, qs, 0) == feeS;
            if (!same) v.add("сделка не совпала с повтором (E1–E6)", "сделка " + trades.s(tId) + ", заявка " + t.id);
            // комиссия сделки (совпала с файлом) — по ставке уровня версии истории на её сутки
            if (same) {
                Ref.Fee hb = feeOn.get(tiers.tier(buyer.user)), hs = feeOn.get(tiers.tier(seller.user));
                if (hb == null || hs == null || feeB != fee(q, t.buy ? hb.taker() : hb.maker())
                        || feeS != fee(quote, t.buy ? hs.maker() : hs.taker())) {
                    tiers.v.add("комиссия сделки ≠ ставке уровня из истории на её сутки", "сделка " + trades.s(tId));
                }
            }
            candle(t.market, trades.l(tAt), price, q, quote);
            tradesChecked++;
        }
        settle(buyer, seller, m, price, q, quote, feeB, feeS, sec);
        mk.remaining -= q;
        mk.filled += q;
        t.filled += q;
        t.remaining -= t.qty >= 0 ? q : quote;
        last.put(t.market, price);
        if (mk.remaining == 0) {
            removeFromBook(mk);
            closeOrder(mk, t.createdMs, t.seq, "filled", null);
        }
    }

    private void settle(O buyer, O seller, Ref.Market m, long price, long q, long quote, long feeB, long feeS, long sec) {
        long bu = ref.unit(m.base());
        long reduce = buyer.limit ? m.quote(buyer.price, q, bu) : buyer.qty >= 0 ? m.quote(buyer.band, q, bu) : quote;
        buyer.lockLeft -= reduce;
        unlock(buyer.user, m.quote(), reduce, "сделка");
        change(buyer.user, m.quote(), -quote, "сделка");
        change(buyer.user, m.base(), q - feeB, "сделка");
        seller.lockLeft -= q;
        unlock(seller.user, m.base(), q, "сделка");
        change(seller.user, m.base(), -q, "сделка");
        change(seller.user, m.quote(), quote - feeS, "сделка");
        if (buyer.e7Est >= 0) realize(buyer.user, buyer.e7Year, ref.kop(m.quote(), quote, buyer.e7Point));
        long kop = ref.kop(m.quote(), quote, ref.point(sec));
        int slot = Math.floorMod(dayIdx, 31);
        vol[slot][buyer.user] += kop;
        vol[slot][seller.user] += kop;
    }

    /** Заложенное trade_through: сделки заявки — из файла (с проверкой, что одна из них хуже лучшей встречной). */
    private void applyFileTrades(O t, Ref.Market m, long sec) throws IOException {
        TreeMap<Long, ArrayDeque<O>> opp = side(t.market, !t.buy);
        long best = opp.isEmpty() ? -1 : opp.firstKey();
        boolean worse = false;
        int qs = ref.scale[m.quote()], bs = ref.scale[m.base()];
        while (true) {
            if (!tradeAhead && !trades.next()) break;
            tradeAhead = true;
            if (trades.l(tTaker) != t.id) break;
            tradeAhead = false;
            O mk = open.get(trades.l(tMaker));
            if (mk == null) {
                v.add("заложенная сделка: стоящей заявки нет в книге", "сделка " + trades.s(tId));
                continue;
            }
            long price = trades.u(tPrice, qs, 0), q = trades.u(tQty, bs, 0), quote = trades.u(tQuote, qs, 0);
            if (t.buy ? price > best : price < best) worse = true;
            lastTradeSeq.put(t.market, trades.l(tSeq));
            candle(t.market, trades.l(tAt), price, q, quote);
            tradesChecked++;
            settle(t.buy ? t : mk, t.buy ? mk : t, m, price, q, quote, trades.u(tBf, bs, 0), trades.u(tSf, qs, 0), sec);
            mk.remaining -= q;
            mk.filled += q;
            t.filled += q;
            t.remaining -= t.qty >= 0 ? q : quote;
            last.put(t.market, price);
            if (mk.remaining == 0) {
                removeFromBook(mk);
                closeOrder(mk, t.createdMs, t.seq, "filled", null);
            }
        }
        if (!worse) v.add("заложенный trade_through без сделки хуже лучшей встречной", "заявка " + t.id);
        // итог — как в файле
        closeOrder(t, t.fClosedMs, t.fClosedSeq, t.fStatus, t.fReason);
    }

    // trades.next() в fill — с учётом заглянутой строки
    private boolean nextTrade() throws IOException {
        if (tradeAhead) {
            tradeAhead = false;
            return true;
        }
        return trades.next();
    }

    private void removeFromBook(O o) {
        TreeMap<Long, ArrayDeque<O>> s = side(o.market, o.buy);
        ArrayDeque<O> l = s.get(o.price);
        if (l == null || !l.remove(o)) {
            v.add("заявки нет в книге", "id " + o.id);
            return;
        }
        if (l.isEmpty()) s.remove(o.price);
    }

    private void release(O o) {
        if (o.released) return;
        o.released = true;
        if (o.lockLeft > 0) unlock(o.user, o.lockAsset, o.lockLeft, "закрытие заявки " + o.id);
        o.lockLeft = 0;
        if (o.e7Est >= 0) unreserve(o.user, o.e7Year, o.e7Est);
    }

    private void closeOrder(O o, long ms, long seq, String status, String reason) {
        release(o);
        open.remove(o.id);
        o.status = status;
        o.reason = reason;
        boolean ok = status.equals(o.fStatus) && java.util.Objects.equals(reason, o.fReason) && o.fClosedMs == ms
                && o.fClosedSeq == seq && o.filled == o.fFilled;
        if (!ok) {
            v.add("итог заявки не совпал (повтор: " + status + " " + reason + ", файл: " + o.fStatus + " " + o.fReason + ")",
                    "id " + o.id + " исполнено " + o.filled + "/" + o.fFilled);
        }
    }

    private void cancelEvent(O o) {
        events++;
        checkSeq(o.market, o.fClosedSeq, "снятие " + o.id);
        if (!open.containsKey(o.id)) {
            v.add("снятие закрытой заявки", "id " + o.id);
            return;
        }
        Ref.Market m = mkt(o.market);
        if (o.fStatus.equals("expired")) {
            long gtc = ref.rule("all", "gtc_days", Ref.mskDate(o.createdMs / 1000)) / 10_000;
            if (o.fClosedMs != o.createdMs + gtc * 86_400_000L) v.add("срок GTC не по правилу", "id " + o.id);
        }
        if ("delisting".equals(o.fReason) && o.fClosedMs != m.closedAt() * 1000) v.add("снятие при делистинге не в момент закрытия", "id " + o.id);
        removeFromBook(o);
        closeOrder(o, o.fClosedMs, o.fClosedSeq, o.fStatus, o.fReason);
    }

    // ---------------------------------------------------------------- свечи и снимки

    private void candle(int market, long at, long price, long q, long quote) {
        long hour = Math.floorDiv(at, 3_600) * 3_600;
        long key = hour * 100 + market;
        long[] c = candleAgg.get(key);
        if (c == null) candleAgg.put(key, new long[]{price, price, price, price, q, quote, 1});
        else {
            c[1] = Math.max(c[1], price);
            c[2] = Math.min(c[2], price);
            c[3] = price;
            c[4] += q;
            c[5] += quote;
            c[6]++;
        }
    }

    private Tsv candles;
    private int cM, cH, cO, cHi, cL, cC, cV, cQ, cT;

    private void flushCandles(long hourStart, Snaps snaps) throws IOException {
        if (candles == null) {
            candles = new Tsv(dir, "candles");
            cM = candles.col("market_id");
            cH = candles.col("hour");
            cO = candles.col("open");
            cHi = candles.col("high");
            cL = candles.col("low");
            cC = candles.col("close");
            cV = candles.col("volume");
            cQ = candles.col("quote_volume");
            cT = candles.col("trades");
        }
        while (!candleAgg.isEmpty() && candleAgg.firstKey() / 100 < hourStart) {
            Map.Entry<Long, long[]> e = candleAgg.pollFirstEntry();
            long hour = e.getKey() / 100;
            int market = (int) (e.getKey() % 100);
            long[] c = e.getValue();
            Ref.Market m = mkt(market);
            int qs = ref.scale[m.quote()], bs = ref.scale[m.base()];
            if (!candles.next()) {
                v.add("свечей в файле меньше", "час " + hour);
                continue;
            }
            boolean ok = candles.l(cH) == hour && candles.l(cM) == market && candles.u(cO, qs, 0) == c[0]
                    && candles.u(cHi, qs, 0) == c[1] && candles.u(cL, qs, 0) == c[2] && candles.u(cC, qs, 0) == c[3]
                    && candles.u(cV, bs, 0) == c[4] && candles.u(cQ, qs, 0) == c[5] && candles.l(cT) == c[6];
            if (!ok) v.add("свеча ≠ агрегату сделок", "час " + hour + " пара " + market);
        }
        if (snaps == null) throw new IllegalStateException();
    }

    private void flushCandlesAll() throws IOException {
        if (candles != null) {
            if (candles.next()) v.add("лишние свечи в файле", "час " + candles.s(cH));
            candles.close();
        }
    }

    /** Уровни стороны для снимка: цена, остаток, заявок. */
    List<long[]> levels(int market, boolean buy, int n) {
        List<long[]> out = new ArrayList<>();
        TreeMap<Long, ArrayDeque<O>> s = side(market, buy);
        for (Map.Entry<Long, ArrayDeque<O>> e : s.entrySet()) {
            if (out.size() >= n) break;
            long q = 0;
            for (O o : e.getValue()) q += o.remaining;
            out.add(new long[]{e.getKey(), q, e.getValue().size()});
        }
        return out;
    }

    Ref ref() {
        return ref;
    }

    long now() {
        return now;
    }
}
