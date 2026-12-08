package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

import static io.hammerhall.data.crp.world.Defs.BTC;
import static io.hammerhall.data.crp.world.Defs.LINK;
import static io.hammerhall.data.crp.world.Defs.RUB;
import static io.hammerhall.data.crp.world.Defs.SHIB;
import static io.hammerhall.data.crp.world.Defs.USDT;

/**
 * Заложенное поведение (коды — в {@code Planted}, в выпуск — только словами): кольцо учёток с общим адресом вывода
 * торгует внутри себя на LINK/BTC; «накачка» SHIB группой; один человек — две-три учётки ради лимита; покупка сверх
 * лимита на стыке года; рублёвые пополнения сериями у порога проверки; монета с адреса с меткой риска — сразу продажи
 * P2P многим; двойное зачисление при реорганизации. Одни и те же во всех профилях.
 */
final class Plants {
    private final Exchange x;
    private final Flow flow;
    private boolean reorgDone;
    private final long[] washAddr = new long[2];

    Plants(Exchange x, Flow flow) {
        this.x = x;
        this.flow = flow;
    }

    void planDay(LocalDate d, long from, long to) {
        if (!reorgDone && x.people.reorgUser != null) {
            reorgDone = true;
            User w = x.people.reorgUser;
            try {
                x.chain.plantReorg(w.idx, 1_50000000L);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            x.planted.add("reorg_double_credit_user", w.id);
        }
        wash(d, from, to);
        pump(d, from, to);
        limits(d, from, to);
        structuring(d, from, to);
        fastInOut(d, from, to);
    }

    // ---------------------------------------------------------------- wash_ring

    private void wash(LocalDate d, long from, long to) {
        for (int g = 0; g < x.people.washRings.size(); g++) {
            List<User> ring = x.people.washRings.get(g);
            long a = Defs.WASH[g][0], b = Defs.WASH[g][1];
            int gg = g;
            if (a - 3 * 86_400L >= from && a - 3 * 86_400L < to) {
                long t = a - 3 * 86_400L + 3_600;
                for (User u : ring) {
                    x.planted.add("wash_ring", u.id);
                    x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_SEEN, () -> {
                        int k = x.world.point(t);
                        x.chain.deposit(u.idx, LINK, (long) (4_000 / (x.world.usd[LINK][k] / 1e8) * 1e8), 0, t);
                        x.chain.deposit(u.idx, BTC, (long) (4_000 / (x.world.usd[BTC][k] / 1e8) * 1e8), 0, t);
                    }));
                }
            }
            if (from >= a && from < b) {
                Rng r = x.stream("plants.wash").at(g, d.toEpochDay());
                int n = 4 + r.nextInt(7);
                for (int i = 0; i < n; i++) {
                    long t = Flow.when(r, d, from, to);
                    User s = ring.get(r.nextInt(ring.size()));
                    User bu = ring.get(r.nextInt(ring.size()));
                    if (s == bu) bu = ring.get((ring.indexOf(s) + 1) % ring.size());
                    User buyer = bu;
                    long ms = t * 1000 + r.nextInt(500);
                    long ms2 = ms + 500 + r.nextInt(2_500);
                    double usd = 300 + 1_500 * r.nextDouble();
                    x.sim.at(Ev.of(ms, Ev.MARKET, 8, () -> washSell(s, buyer, ms, ms2, usd)));
                }
                if (r.chance(0.08)) {
                    User u = ring.get(r.nextInt(ring.size()));
                    long t = Flow.when(r, d, from, to);
                    x.aml.trade("matched_trading", u.id, "user", u.idx, t);
                }
            }
            if (b >= from && b < to) {
                long t = b + 7_200;
                for (User u : ring) {
                    x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.WITHDRAW_REQUEST, () -> {
                        if (washAddr[gg] == 0) washAddr[gg] = x.chain.address("bitcoin", "external", null, null, t);
                        long fee = x.world.withdrawFees.at(BTC, t).fee();
                        long amt = x.wallet.available(u.idx, BTC) - fee;
                        if (amt > 0) x.chain.withdraw(u.idx, BTC, amt, washAddr[gg], t);
                    }));
                }
            }
        }
    }

    private void washSell(User s, User b, long ms, long ms2, double usd) throws IOException {
        long sec = ms / 1000;
        Defs.Market m = x.world.market(8);
        long bid = x.engine.best(8, Order.BUY), ask = x.engine.best(8, Order.SELL);
        long fair = x.makers.fair(8, sec);
        if (fair <= 0) return;
        long p = bid > 0 ? bid + m.tick() : fair;
        if (ask > 0 && p >= ask) return;
        long qty = x.makers.lots(m, usd, p, sec);
        if (qty < m.lot() || x.wallet.available(s.idx, LINK) < qty) return;
        Order o = new Order(8, s.idx, s.id, Order.SELL, Order.LIMIT, Order.GTC, p, qty, -1, flow.key(s.idx), (byte) 1);
        x.engine.submit(o, ms);
        if (!o.open()) return;
        x.sim.at(Ev.of(ms2, Ev.MARKET, 8, () -> {
            if (o.open() && x.wallet.available(b.idx, BTC) >= m.quote(p, qty)) {
                Order buy = new Order(8, b.idx, b.id, Order.BUY, Order.LIMIT, Order.IOC, p, qty, -1, flow.key(b.idx), (byte) 1);
                x.engine.submit(buy, ms2);
            }
            if (o.open()) x.engine.cancel(o, ms2, Engine.R_USER);
        }));
    }

    // ---------------------------------------------------------------- pump_dump

    private void pump(LocalDate d, long from, long to) {
        for (int g = 0; g < x.people.pumpGroups.size(); g++) {
            List<User> grp = x.people.pumpGroups.get(g);
            long t0 = Defs.PUMP_AT[g];
            long fund = t0 - 4 * 86_400L;
            if (fund >= from && fund < to) {
                for (User u : grp) {
                    x.planted.add("pump_dump", u.id);
                    Rng r = x.stream("plants.pump.fund").at(u.key);
                    long t = fund + r.nextInt(20_000);
                    double usd = 5_000 + 15_000 * r.nextDouble();
                    x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_SEEN, () -> x.chain.deposit(u.idx, USDT, (long) (usd * 1e8), 0, t)));
                }
            }
            if (t0 >= from && t0 < to) {
                Rng r = x.stream("plants.pump").at(g);
                for (User u : grp) {
                    int n = 3 + r.nextInt(4);
                    for (int i = 0; i < n; i++) {
                        long ms = (t0 + r.nextInt(900)) * 1000 + r.nextInt(1000);
                        long seed = r.nextLong();
                        x.sim.at(Ev.of(ms, Ev.MARKET, 6, () -> flow.placeOrder(u, 6, Order.BUY, 0.3, false, ms, seed)));
                    }
                    for (int i = 0; i < 3; i++) {
                        long ms = (t0 + 1_300 + r.nextInt(500)) * 1000 + r.nextInt(1000);
                        long seed = r.nextLong();
                        x.sim.at(Ev.of(ms, Ev.MARKET, 6, () -> flow.placeOrder(u, 6, Order.SELL, i2(seedShare(seed)), false, ms, seed)));
                    }
                }
                // «попутчики»: трейдеры покупают на росте
                int fomo = Math.max(5, (int) (400 * x.scale));
                for (int i = 0; i < fomo; i++) {
                    User u = x.users.get(r.nextInt(x.users.size()));
                    if (u.seg != User.Segment.TRADER || !u.planted.isEmpty()) continue;
                    long ms = (t0 + 300 + r.nextInt(1_800)) * 1000 + r.nextInt(1000);
                    long seed = r.nextLong();
                    x.sim.at(Ev.of(ms, Ev.MARKET, 6, () -> flow.placeOrder(u, 6, Order.BUY, 0.2, false, ms, seed)));
                }
                x.aml.trade("volume_spike", grp.getFirst().id, "user", grp.getFirst().idx, t0 + 2_400);
            }
        }
    }

    private static double seedShare(long seed) {
        return 0.5 + (Math.floorMod(seed, 100) / 200.0);
    }

    private static double i2(double v) {
        return Math.min(1.0, v + 0.45);
    }

    // ---------------------------------------------------------------- limit_split и limit_breach

    private void limits(LocalDate d, long from, long to) {
        // двойники: январь — апрель 2027, каждая учётка — под лимит
        if (d.getYear() == 2027 && d.getMonthValue() <= 4 && d.getDayOfMonth() == 10) {
            for (User u : x.users) {
                if (!u.has("limit_split")) continue;
                x.planted.add("limit_split", u.id);
                Rng r = x.stream("plants.split").at(u.key, d.toEpochDay());
                long t = Flow.when(r, d, from, to);
                long amount = (70_000 + r.nextInt(2_000)) * 100L;
                buyWithRub(u, amount, t, r, 9);
            }
        }
        // стык года: в декабре 2026 — покупки P2P под лимит, 30.12 — рубли, 31.12 23:52 — покупка сверх лимита
        if (d.getYear() == 2026 && d.getMonthValue() == 12 && (d.getDayOfMonth() == 3 || d.getDayOfMonth() == 15)) {
            for (User u : x.people.limitBreach) {
                Rng r = x.stream("plants.breach").at(u.key, d.toEpochDay());
                long t = Flow.when(r, d, from, Math.min(to, Defs.mskMidnight(d) + 20 * 3_600));
                long seed = r.nextLong();
                x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.P2P_CREATE, () -> {
                    Rng rr = new Rng(seed);
                    User.Detail bd = flow.live(u, t);
                    if (bd == null) return;
                    for (int tries = 0; tries < 20; tries++) {
                        User m = x.people.merchants.get(rr.nextInt(x.people.merchants.size()));
                        User.Detail sd = flow.sellerDetail(m, bd.bank, t, rr);
                        if (sd == null) continue;
                        P2p.Plan plan = new P2p.Plan();
                        plan.paid = t + 120 + rr.nextInt(300);
                        plan.release = plan.paid + 120 + rr.nextInt(600);
                        if (x.p2p.create(u.idx, m.idx, P2p.BUY, 140_000_00L, t, bd, sd, plan) != null) return;
                    }
                }));
            }
        }
        if (d.getYear() == 2026 && d.getMonthValue() == 12 && d.getDayOfMonth() == 30) {
            for (User u : x.people.limitBreach) {
                Rng r = x.stream("plants.breach").at(u.key, d.toEpochDay());
                buyWithRub(u, 60_000_00L, Flow.when(r, d, from, Math.min(to, Defs.mskMidnight(d) + 20 * 3_600)), r, -1);
            }
        }
        if (Defs.BREACH_AT >= from && Defs.BREACH_AT < to) {
            for (User u : x.people.limitBreach) {
                long ms = Defs.BREACH_AT * 1000 + 300;
                x.sim.at(Ev.of(ms, Ev.MARKET, 9, () -> {
                    Defs.Market m = x.world.market(9);
                    long have = x.wallet.available(u.idx, RUB);
                    long amount = Math.min(have, 45_000_00L);
                    if (amount < 1_000_00L) return;
                    Order o = new Order(9, u.idx, u.id, Order.BUY, Order.MARKET, Order.NONE, -1, -1, amount, flow.key(u.idx), (byte) 0);
                    o.plant = 3;
                    x.engine.submit(o, ms);
                    if (m.id() < 0) throw new IllegalStateException();
                }));
            }
        }
    }

    /** Пополнить рубли по СБП и (если market ≥ 0) купить на рублёвой паре на эту сумму. */
    private void buyWithRub(User u, long amount, long t, Rng r, int market) {
        x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.FIAT_DEPOSIT_CREATE, () -> {
            User.Detail det = flow.live(u, t);
            if (det != null) x.fiat.deposit(u.idx, amount, true, det, t);
        }));
        if (market < 0) return;
        long ms = (t + 900 + r.nextInt(1_800)) * 1000 + r.nextInt(1000);
        x.sim.at(Ev.of(ms, Ev.MARKET, market, () -> {
            long have = x.wallet.available(u.idx, RUB);
            if (have < 1_000_00L) return;
            Order o = new Order(market, u.idx, u.id, Order.BUY, Order.MARKET, Order.NONE, -1, -1, Math.min(have, amount),
                    flow.key(u.idx), (byte) 0);
            x.engine.submit(o, ms);
        }));
    }

    // ---------------------------------------------------------------- structuring

    private void structuring(LocalDate d, long from, long to) {
        boolean window = (d.getYear() == 2026 && d.getMonthValue() == 12 && d.getDayOfMonth() >= 2)
                || (d.getYear() == 2027 && d.getMonthValue() <= 3);
        if (!window || d.getDayOfMonth() % 14 != 2) return;
        for (User u : x.people.structuring) {
            x.planted.add("structuring", u.id);
            Rng r = x.stream("plants.struct").at(u.key, d.toEpochDay());
            int n = 3 + r.nextInt(3);
            long t = Flow.when(r, d, from, to);
            for (int i = 0; i < n; i++) {
                long amount = (540_000 + r.nextInt(59_000)) * 100L;
                long at = t + i * (3_600L * (3 + r.nextInt(30)));
                boolean sbp = r.chance(0.6);
                x.sim.at(Ev.of(at * 1000, Ev.MONEY, Ev.Rank.FIAT_DEPOSIT_CREATE, () -> {
                    User.Detail det = flow.live(u, at);
                    if (det != null) x.fiat.deposit(u.idx, amount, sbp, det, at);
                }));
            }
            long ms = (t + 5 * 86_400L) * 1000 + r.nextInt(1000);
            long seed = r.nextLong();
            if (ms / 1000 < x.now) x.sim.at(Ev.of(ms, Ev.MARKET, 9, () -> flow.placeOrder(u, 9, Order.BUY, 0.7, true, ms, seed)));
        }
    }

    // ---------------------------------------------------------------- fast_in_out

    private void fastInOut(LocalDate d, long from, long to) {
        for (int i = 0; i < x.people.fastInOut.size(); i++) {
            long t0 = Defs.FAST_IN_OUT_AT[i] - 1_800;
            if (t0 < from || t0 >= to) continue;
            User u = x.people.fastInOut.get(i);
            x.planted.add("fast_in_out", u.id);
            Rng r = x.stream("plants.fast").at(u.key);
            double usd = 30_000 + 30_000 * r.nextDouble();
            String label = r.chance(0.5) ? "mixer" : "fraud_reported";
            x.sim.at(Ev.of(t0 * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_SEEN, () -> {
                long from2 = x.chain.address("ethereum", "external", null, label, t0);
                x.chain.deposit(u.idx, USDT, (long) (usd * 1e8), from2, t0);
            }));
        }
    }

    /** После зачисления: у fast_in_out — сразу продажи P2P многим мерчантам. */
    void credited(Chain.Dep d) {
        User u = x.users.get(d.user);
        if (!u.has("fast_in_out") || d.asset != USDT) return;
        Rng r = x.stream("plants.fast.sell").at(d.id);
        int n = 8 + r.nextInt(8);
        long t = d.creditedAt + 60;
        for (int i = 0; i < n; i++) {
            long at = t + r.nextInt(3_000);
            long seed = r.nextLong();
            x.sim.at(Ev.of(at * 1000, Ev.MONEY, Ev.Rank.P2P_CREATE, () -> {
                Rng rr = new Rng(seed);
                User.Detail sd = flow.live(u, at);
                if (sd == null || x.people.merchants.isEmpty()) return;
                long rub = x.world.rubAt(USDT, x.world.point(at));
                long avail = x.wallet.available(u.idx, USDT);
                long amount = Math.min(Math.round(avail / 1e8 * rub / 1e8 * 0.3) * 100, (150_000 + rr.nextInt(200_000)) * 100L);
                amount = amount / 100_00 * 100_00;
                if (amount < 5_000_00L) return;
                for (int tries = 0; tries < 6; tries++) {
                    User m = x.people.merchants.get(rr.nextInt(x.people.merchants.size()));
                    User.Detail bd = flow.sellerDetail(m, sd.bank, at, rr);
                    if (bd == null) continue;
                    P2p.Plan plan = new P2p.Plan();
                    plan.paid = at + 120 + rr.nextInt(400);
                    plan.release = plan.paid + 60 + rr.nextInt(300);
                    if (x.p2p.create(u.idx, m.idx, P2p.SELL, amount, at, bd, sd, plan) != null) return;
                }
            }));
        }
        long blocked = u.blockedAt;
        x.aml.forced(d.creditedAt + 3_900, "fast_in_out", "user", u.id, u.idx, "blocked", blocked);
    }
}
