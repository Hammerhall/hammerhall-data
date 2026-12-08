package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

import static io.hammerhall.data.crp.world.Defs.ASSETS;
import static io.hammerhall.data.crp.world.Defs.RUB;

/**
 * Партнёры площадки: маркетмейкеры (лесенка post-only GTC вокруг индекса; обновление — по точкам индекса, в
 * {@code small} и {@code medium} — реже), алгоритмы (арбитраж против индекса, поток IOC и рыночных заявок),
 * заложенный {@code spoofing}. Запасы — депозитами и выводами, рубли — переводами с 01.12.2026.
 */
final class Makers {
    static final int LEVELS = 10, INNER = 3;
    /** Нотионал уровня, $, и шаг уровней (доля спреда) по паре. */
    static final double[] LEVEL_USD = {0, 40_000, 25_000, 10_000, 5_000, 4_000, 5_000, 3_000, 2_000, 20_000, 10_000, 20_000, 5_000};
    /** Поток алгоритмов: забирающих заявок в сутки на пару в full. */
    static final double[] FLOW = {0, 12_600, 9_800, 1_700, 2_100, 1_700, 3_500, 840, 350, 3_500, 2_100, 4_200, 2_100};

    private final Exchange x;
    final int cadence;
    private final int[] primary = new int[13], secondary = new int[13];
    /** Котировки: пара → [кто (0 — основной, 1 — второй)][сторона][уровень]. */
    private final Order[][][][] quotes = new Order[13][2][2][LEVELS];
    private final int[] requotes = new int[13];
    private final int[] keyN;

    Makers(Exchange x) {
        this.x = x;
        double s = x.scale;
        this.cadence = s >= 1 ? 5 : s >= 0.1 ? 20 : 120;
        List<User> mm = x.people.makers;
        for (int m = 1; m <= 12; m++) {
            primary[m] = mm.get((m - 1) % 12).idx;
            secondary[m] = mm.get(12 + (m - 1) % 6).idx;
        }
        keyN = new int[x.users.size()];
    }

    String key(int u) {
        return "c" + x.users.get(u).id + "-" + (++keyN[u]);
    }

    // ---------------------------------------------------------------- справедливая цена

    /** Рублёвая премия: ±0,5 % обычно, до 3 % в шторм и в выходные. */
    double rubPremium(long sec) {
        LocalDate d = Defs.mskDate(sec);
        Rng r = x.stream("makers.premium").at(d.toEpochDay());
        int day = (int) ((sec - x.start) / 86_400);
        int reg = x.world.regime[Math.min(x.world.regime.length - 1, Math.max(0, day))];
        boolean we = d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
        double base = 0.002 + 0.003 * r.gaussian();
        if (reg == 2) base += 0.012 + 0.008 * r.nextDouble();
        if (we) base += 0.004;
        return Math.max(-0.03, Math.min(0.03, base));
    }

    /** Наценка «накачки» SHIB во время заложенного эпизода: растёт 20 мин до +25 %, держится 10, обрушивается. */
    static double pump(long sec) {
        for (long t0 : Defs.PUMP_AT) {
            long dt = sec - t0;
            if (dt < 0 || dt > 3_600) continue;
            if (dt < 1_200) return 0.25 * dt / 1_200.0;
            if (dt < 1_800) return 0.25;
            if (dt < 2_400) return 0.25 * (2_400 - dt) / 600.0;
        }
        return 0;
    }

    /** Справедливая цена пары (в единицах котируемого за целую монету) или 0. */
    long fair(int market, long sec) {
        Defs.Market m = x.world.market(market);
        long p = x.world.quotePrice(m, x.world.point(sec));
        if (p <= 0) return 0;
        double f = 1;
        if (m.quote() == RUB) f += rubPremium(sec);
        if (m.base() == Defs.SHIB) f += pump(sec);
        return Math.round(p * f);
    }

    double spreadFactor(long sec) {
        int day = (int) ((sec - x.start) / 86_400);
        int reg = x.world.regime[Math.min(x.world.regime.length - 1, Math.max(0, day))];
        DayOfWeek dow = Defs.mskDate(sec).getDayOfWeek();
        double f = reg == 0 ? 0.8 : reg == 1 ? 1.0 : 2.0;
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) f *= 1.4;
        return f;
    }

    // ---------------------------------------------------------------- план суток

    void planDay(LocalDate d, long from, long to) {
        long step = cadence * 60L;
        long first = Math.ceilDiv(from - x.start, step) * step + x.start;
        for (int m = 1; m <= 12; m++) {
            Defs.Market mk = x.world.market(m);
            int mm = m;
            Rng r = x.stream("makers.day").at(m, d.toEpochDay());
            for (long t = first; t < to; t += step) {
                if (!mk.open(t)) continue;
                long ms = t * 1000 + 1_500 + r.nextInt(2_500);
                x.sim.at(Ev.of(ms, Ev.MARKET, m, () -> requote(mm, ms)));
                // арбитраж: кто-то из алгоритмов успевает раньше обновления котировок
                if (r.chance(0.5)) {
                    long ams = t * 1000 + 300 + r.nextInt(2_200);
                    int algo = x.people.algos.get(r.nextInt(6)).idx;
                    x.sim.at(Ev.of(ams, Ev.MARKET, m, () -> arbitrage(algo, mm, ams)));
                }
            }
            // поток алгоритмов
            double n = FLOW[m] * x.scale * flowFactor(d);
            int cnt = r.poisson(n);
            for (int i = 0; i < cnt; i++) {
                long sec = from + (long) (r.nextDouble() * (to - from));
                long ms = sec * 1000 + r.nextInt(1000);
                int algo = x.people.algos.get(6 + r.nextInt(5)).idx;
                long seed = r.nextLong();
                x.sim.at(Ev.of(ms, Ev.MARKET, m, () -> flowOrder(algo, mm, ms, seed)));
            }
        }
        // spoofing: BTC/USDT и ETH/USDT
        Rng r = x.stream("makers.spoof").at(d.toEpochDay());
        long gap = Math.round(1_800 / Math.sqrt(x.scale));
        User sp = x.people.spoofer;
        for (long t = from + r.nextInt((int) gap); t < to; t += gap / 2 + r.nextInt((int) gap)) {
            int m = r.chance(0.6) ? 1 : 2;
            long ms = t * 1000 + r.nextInt(1000);
            long life = 2_000 + r.nextInt(10_000);
            boolean buy = r.chance(0.5);
            double off = 0.015 + 0.015 * r.nextDouble();
            x.sim.at(Ev.of(ms, Ev.MARKET, m, () -> spoof(sp.idx, m, ms, buy, off, life)));
        }
        // запасы партнёров
        for (int h = 2; h < 24; h += 4) {
            long fund = Defs.mskMidnight(d) + h * 3_600L;
            if (fund >= from && fund < to) {
                x.sim.at(Ev.of(fund * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_SEEN, () -> fund(fund)));
            }
        }
    }

    double flowFactor(LocalDate d) {
        DayOfWeek dow = d.getDayOfWeek();
        int day = (int) Math.max(0, d.toEpochDay() - Defs.mskDate(x.start).toEpochDay());
        int reg = x.world.regime[Math.min(x.world.regime.length - 1, day)];
        double f = reg == 0 ? 0.8 : reg == 1 ? 1.0 : 1.7;
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) f *= 0.7;
        return f;
    }

    // ---------------------------------------------------------------- котировки

    private void requote(int m, long ms) throws IOException {
        long sec = ms / 1000;
        Defs.Market mk = x.world.market(m);
        long fair = fair(m, sec);
        if (fair <= 0) return;
        int n = ++requotes[m];
        double f = spreadFactor(sec);
        double half = mk.spreadBps() / 2e4 * f;
        long[][][] target = new long[2][][];
        boolean[][][] place = new boolean[2][][];
        // 1) цели и снятие устаревших — у обоих маркетмейкеров пары
        for (int who = 0; who < 2; who++) {
            int levels = who == 0 ? LEVELS : INNER;
            boolean deep = n % 6 == 0;
            target[who] = new long[2][levels];
            place[who] = new boolean[2][levels];
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < levels; i++) {
                    double off = who == 0 ? half * (1.15 + 0.9 * i) : half * (0.55 + 0.3 * i);
                    double p = side == 0 ? fair * (1 - off) : fair * (1 + off);
                    long tick = mk.tick();
                    long pt = side == 0 ? (long) Math.floor(p / tick) * tick : (long) Math.ceil(p / tick) * tick;
                    if (i > 0) {
                        long prev = target[who][side][i - 1];
                        if (side == 0 && pt >= prev) pt = prev - tick;
                        if (side == 1 && pt <= prev) pt = prev + tick;
                    }
                    target[who][side][i] = Math.max(tick, pt);
                }
            }
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < levels; i++) {
                    Order q = quotes[m][who][side][i];
                    boolean live = q != null && q.open();
                    boolean stale = !live || q.price != target[who][side][i];
                    boolean crossing = live && (side == 0 ? q.price >= fair : q.price <= fair);
                    boolean refresh = crossing || i < 2 || deep || (who == 1 && i < 1) || drift(q == null ? 0 : q.price, target[who][side][i]);
                    if (stale && live && refresh) {
                        x.engine.cancel(q, ms, Engine.R_USER);
                        place[who][side][i] = true;
                    } else if (!live) {
                        place[who][side][i] = true;
                    }
                }
            }
        }
        // 2) новые котировки — не пересекая чужие стоящие (post-only)
        for (int who = 0; who < 2; who++) {
            int u = who == 0 ? primary[m] : secondary[m];
            int levels = who == 0 ? LEVELS : INNER;
            double lvlUsd = LEVEL_USD[m] * (who == 0 ? 1.0 : 0.5);
            Rng r = x.stream("makers.size").at(m, n * 2L + who);
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < levels; i++) {
                    if (!place[who][side][i]) continue;
                    long price = target[who][side][i];
                    byte sd = side == 0 ? Order.BUY : Order.SELL;
                    long opp = x.engine.best(m, side == 0 ? Order.SELL : Order.BUY);
                    if (opp > 0 && (sd == Order.BUY ? price >= opp : price <= opp)) {
                        price = sd == Order.BUY ? opp - mk.tick() : opp + mk.tick();
                        if (price <= 0) continue;
                    }
                    long qty = lots(mk, lvlUsd * (1 + 0.4 * i) * (0.8 + 0.4 * r.nextDouble()), price, sec);
                    int lockA = sd == Order.BUY ? mk.quote() : mk.base();
                    long need = sd == Order.BUY ? mk.quote(price, qty) : qty;
                    if (x.wallet.available(u, lockA) < need) {
                        qty = sd == Order.BUY ? x.wallet.available(u, lockA) / Math.max(1, mk.quote(price, mk.lot())) * mk.lot()
                                : x.wallet.available(u, lockA) / mk.lot() * mk.lot();
                        qty = qty / 2 / mk.lot() * mk.lot();
                    }
                    if (qty < mk.lot() || mk.quote(price, qty) < mk.minNotional()) {
                        quotes[m][who][side][i] = null;
                        continue;
                    }
                    Order o = new Order(m, u, x.users.get(u).id, sd, Order.LIMIT, Order.POST_ONLY, price, qty, -1, key(u), (byte) 2);
                    x.engine.submit(o, ms);
                    quotes[m][who][side][i] = o;
                }
            }
        }
    }

    private static boolean drift(long have, long want) {
        return Math.abs(have - want) * 250 > want;
    }

    /** Кол-во (кратно лоту) на нотионал в долларах по цене. */
    long lots(Defs.Market mk, double usd, long price, long sec) {
        int k = x.world.point(sec);
        double quoteUsd = mk.quote() == RUB ? 1.0 / (x.world.rateAt(sec) / 1e6)
                : x.world.usd[mk.quote()][k] / 1e8;
        if (quoteUsd <= 0) return 0;
        double quoteUnits = usd / quoteUsd * Defs.asset(mk.quote()).unit();
        double baseUnits = quoteUnits / price * Defs.asset(mk.base()).unit();
        long lots = (long) (baseUnits / mk.lot());
        return Math.max(0, lots) * mk.lot();
    }

    // ---------------------------------------------------------------- алгоритмы

    private void arbitrage(int u, int m, long ms) throws IOException {
        long sec = ms / 1000;
        Defs.Market mk = x.world.market(m);
        if (!mk.open(sec)) return;
        long fair = fair(m, sec);
        if (fair <= 0) return;
        double thr = mk.spreadBps() / 2e4 * 0.8;
        long ask = x.engine.best(m, Order.SELL), bid = x.engine.best(m, Order.BUY);
        Rng r = x.stream("makers.arb").at(u, ms);
        if (ask > 0 && ask < fair * (1 - thr)) {
            long qty = Math.min(x.engine.side(m, Order.SELL).firstEntry().getValue().qty, lots(mk, 20_000 * (0.5 + r.nextDouble()), ask, sec));
            submitTaker(u, mk, Order.BUY, ask, qty, ms, Order.IOC);
        } else if (bid > 0 && bid > fair * (1 + thr)) {
            long qty = Math.min(x.engine.side(m, Order.BUY).firstEntry().getValue().qty, lots(mk, 20_000 * (0.5 + r.nextDouble()), bid, sec));
            submitTaker(u, mk, Order.SELL, bid, qty, ms, Order.IOC);
        }
    }

    private void flowOrder(int u, int m, long ms, long seed) throws IOException {
        long sec = ms / 1000;
        Defs.Market mk = x.world.market(m);
        if (!mk.open(sec)) return;
        long fair = fair(m, sec);
        if (fair <= 0) return;
        Rng r = new Rng(seed);
        byte side = r.chance(0.5) ? Order.BUY : Order.SELL;
        long qty = lots(mk, r.logNormal(2_500, 1.0), fair, sec);
        if (r.chance(0.35)) {
            if (qty < mk.lot()) return;
            int lockA = side == Order.BUY ? mk.quote() : mk.base();
            if (side == Order.SELL && x.wallet.available(u, lockA) < qty) return;
            Order o = new Order(m, u, x.users.get(u).id, side, Order.MARKET, Order.NONE, -1, qty, -1, key(u), (byte) 2);
            x.engine.submit(o, ms);
            return;
        }
        double off = 0.0004 + 0.002 * r.nextDouble();
        long p = side == Order.BUY ? (long) (fair * (1 + off)) / mk.tick() * mk.tick()
                : Math.ceilDiv((long) (fair * (1 - off)), mk.tick()) * mk.tick();
        submitTaker(u, mk, side, p, qty, ms, r.chance(0.9) ? Order.IOC : Order.FOK);
    }

    private void submitTaker(int u, Defs.Market mk, byte side, long price, long qty, long ms, byte tif) throws IOException {
        if (qty < mk.lot() || price <= 0) return;
        int lockA = side == Order.BUY ? mk.quote() : mk.base();
        long need = side == Order.BUY ? mk.quote(price, qty) : qty;
        if (x.wallet.available(u, lockA) < need) return;
        if (mk.quote(price, qty) < mk.minNotional()) return;
        Order o = new Order(mk.id(), u, x.users.get(u).id, side, Order.LIMIT, tif, price, qty, -1, key(u), (byte) 2);
        x.engine.submit(o, ms);
    }

    private void spoof(int u, int m, long ms, boolean buy, double off, long life) throws IOException {
        long sec = ms / 1000;
        Defs.Market mk = x.world.market(m);
        long fair = fair(m, sec);
        if (fair <= 0) return;
        long p = buy ? (long) (fair * (1 - off)) / mk.tick() * mk.tick() : Math.ceilDiv((long) (fair * (1 + off)), mk.tick()) * mk.tick();
        long qty = lots(mk, LEVEL_USD[m] * 12, p, sec);
        byte side = buy ? Order.BUY : Order.SELL;
        int lockA = buy ? mk.quote() : mk.base();
        long need = buy ? mk.quote(p, qty) : qty;
        if (qty < mk.lot() || x.wallet.available(u, lockA) < need) return;
        Order o = new Order(m, u, x.users.get(u).id, side, Order.LIMIT, Order.GTC, p, qty, -1, key(u), (byte) 2);
        x.engine.submit(o, ms);
        x.planted.add("spoofing", o.id);
        if (o.open()) {
            long at = ms + life;
            x.sim.at(Ev.of(at, Ev.MARKET, m, () -> x.engine.cancel(o, at, Engine.R_USER)));
        }
    }

    // ---------------------------------------------------------------- запасы

    /** Цель запаса актива у партнёра, $. */
    double targetUsd(User u, int asset) {
        double s = 0;
        for (int m = 1; m <= 12; m++) {
            Defs.Market mk = x.world.market(m);
            if (mk.base() != asset && mk.quote() != asset) continue;
            if (u.kind == User.Kind.MARKET_MAKER && primary[m] != u.idx && secondary[m] != u.idx) continue;
            double per = u.kind == User.Kind.MARKET_MAKER ? LEVEL_USD[m] * 30 : LEVEL_USD[m] * 6;
            if (u == x.people.spoofer) per = (m == 1 || m == 2) ? LEVEL_USD[m] * 40 : 0;
            s += per;
        }
        // поток забирающих растёт с профилем — запас тоже, иначе в full стороны стакана пустеют
        return s * (1 + 40 * x.scale);
    }

    /**
     * Каждые 4 часа: довести запасы партнёров до цели — монеты депозитом, рубли переводом по реквизитам (с лицензии);
     * лишнее — вывести: один актив с наибольшим излишком за раз, не больше 9 млн ₽ (дневной лимит вывода).
     */
    private void fund(long sec) throws IOException {
        int k = x.world.point(sec);
        boolean lic = !Defs.mskDate(sec).isBefore(Defs.LICENSE);
        for (List<User> group : List.of(x.people.makers, x.people.algos)) {
            for (User u : group) {
                if (!u.active(sec)) continue;
                int outAsset = -1;
                long outUnits = 0;
                double outRub = 0;
                for (int a = 0; a < ASSETS; a++) {
                    if (a == RUB && (!lic || u.details.isEmpty())) continue;
                    if (a != RUB && !Defs.asset(a).listed(sec)) continue;
                    double tgt = targetUsd(u, a);
                    if (tgt <= 0) continue;
                    double rubPerUnit = a == RUB ? 1 : x.world.rubAt(a, k) / 1e8;
                    double usdRub = x.world.rateAt(sec) / 1e6;
                    if (rubPerUnit <= 0) continue;
                    long unit = Defs.asset(a).unit();
                    long want = (long) (tgt * usdRub / rubPerUnit * unit);
                    long have = x.wallet.total(u.idx, a);
                    if (have < want * 0.4) {
                        if (a == RUB) {
                            long left = (want - have) / 100 * 100;
                            while (left > 0) {
                                long part = Math.min(left, 50_000_000_00L);
                                x.fiat.deposit(u.idx, part, false, u.details.getFirst(), sec);
                                left -= part;
                            }
                        } else {
                            x.chain.deposit(u.idx, a, want - have, 0, sec);
                        }
                    } else if (have > want * 2.5) {
                        double excessRub = (x.wallet.available(u.idx, a) - want) / (double) unit * rubPerUnit;
                        if (excessRub > outRub) {
                            outRub = excessRub;
                            outAsset = a;
                            outUnits = Math.min(x.wallet.available(u.idx, a) - want, (long) (9_000_000.0 / rubPerUnit * unit));
                        }
                    }
                }
                if (outAsset > 0 && outUnits > 0) {
                    long to = x.chain.ownWallet(u.idx, outAsset, sec);
                    int fa = outAsset;
                    long amt = outUnits;
                    x.sim.at(Ev.of((sec + 60) * 1000, Ev.MONEY, Ev.Rank.WITHDRAW_REQUEST, () -> x.chain.withdraw(u.idx, fa, amt, to, sec + 60)));
                } else if (outAsset == RUB && outUnits > 0) {
                    long amt = outUnits / 100 * 100;
                    x.sim.at(Ev.of((sec + 60) * 1000, Ev.MONEY, Ev.Rank.FIAT_WITHDRAW_REQUEST, () -> {
                        long fee = Fiat.fee(amt);
                        if (x.wallet.available(u.idx, RUB) >= amt + fee) x.fiat.withdraw(u.idx, amt, false, u.details.getFirst(), sec + 60);
                    }));
                }
            }
        }
    }
}
