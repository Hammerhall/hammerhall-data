package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.crp.people.People;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static io.hammerhall.data.crp.world.Defs.BTC;
import static io.hammerhall.data.crp.world.Defs.ETH;
import static io.hammerhall.data.crp.world.Defs.F_RUB;
import static io.hammerhall.data.crp.world.Defs.RUB;
import static io.hammerhall.data.crp.world.Defs.USDT;

/**
 * Люди на бирже: план суток по сегменту (ходлер, регулярные покупки после зарплаты, трейдер, только P2P,
 * крупный), рубли — P2P (до 01.12.2026 — только так) и напрямую, монеты — депозитами; покупка на росте, паника в
 * шторм, выходные тише; связанные с банком сделки P2P — в момент перевода банка; мерчанты держат запас своих монет
 * (USDT, у части — BTC и ETH). P2P: монета — чаще USDT, изредка BTC или ETH; у людей со счётом в банке мира — чаще
 * доллары или евро.
 */
final class Flow {
    /** Человек со счётом в банке мира платит и получает в долларах или евро с этой вероятностью (иначе — рубли). */
    static final double ABROAD_USE = 0.8;
    /** Доли BTC и ETH в покупках и продажах P2P (остальное — USDT). */
    static final double BUY_BTC = 0.075, BUY_ETH = 0.055, SELL_BTC = 0.09, SELL_ETH = 0.06;

    private final Exchange x;
    private final List<User> living = new ArrayList<>();
    private final int[] keyN;
    private int linkedPos;
    final Plants plants;
    long plannedOrders;
    private int dupPlanted, throughPlanted;
    private final int dupLimit, throughLimit;

    Flow(Exchange x) {
        this.x = x;
        for (User u : x.users) {
            if (u.kind == User.Kind.PERSON && u.l1At > 0 && u.seg != User.Segment.NONE && u.planted.isEmpty()) living.add(u);
        }
        keyN = new int[x.users.size()];
        dupLimit = x.scale >= 1 ? 6 : x.scale >= 0.1 ? 3 : 2;
        throughLimit = x.scale >= 1 ? 5 : x.scale >= 0.1 ? 3 : 2;
        plants = new Plants(x, this);
        pendingIn = new long[3][x.users.size()];
    }

    String key(int u) {
        return "c" + x.users.get(u).id + "-" + (++keyN[u]);
    }

    /** Секунда суток по Москве с пиками 10–13 и 19–23, в [from, to). */
    static long when(Rng r, LocalDate d, long from, long to) {
        double[] w = {0.35, 0.25, 0.2, 0.2, 0.25, 0.35, 0.6, 0.9, 1.1, 1.3, 1.9, 2.0, 1.9, 1.5, 1.4, 1.4, 1.5, 1.6, 1.8, 2.1, 2.2,
                2.1, 1.7, 0.9};
        long mid = Defs.mskMidnight(d);
        for (int tries = 0; tries < 8; tries++) {
            long t = mid + r.weighted(w) * 3_600L + r.nextInt(3_600);
            if (t >= from && t < to) return t;
        }
        return from + (long) (r.nextDouble() * Math.max(1, to - from - 1));
    }

    static boolean salaryDay(LocalDate d) {
        int dom = d.getDayOfMonth();
        DayOfWeek w = d.getDayOfWeek();
        boolean wd = w != DayOfWeek.SATURDAY && w != DayOfWeek.SUNDAY;
        if ((dom == 5 || dom == 20) && wd) return true;
        // перенос с выходных — на пятницу
        if (w == DayOfWeek.FRIDAY && (dom == 3 || dom == 4 || dom == 18 || dom == 19)) return true;
        return false;
    }

    /** Настроение рынка: рост за неделю ≥ 15 % — приток вдвое; шторм и падение — паника (продажи). */
    double[] mood(long sec) {
        int k = x.world.point(sec), k7 = Math.max(0, k - 7 * 288);
        double r7 = x.world.usd[BTC][k] / (double) Math.max(1, x.world.usd[BTC][k7]) - 1;
        int day = (int) ((sec - x.start) / 86_400);
        int reg = x.world.regime[Math.min(x.world.regime.length - 1, Math.max(0, day))];
        double buy = r7 > 0.15 ? 2.0 : r7 > 0.07 ? 1.3 : 1.0;
        double sell = reg == 2 && r7 < -0.1 ? 2.2 : 1.0;
        return new double[]{buy, sell, reg};
    }

    // ---------------------------------------------------------------- план суток

    void planDay(LocalDate d, long from, long to) {
        boolean weekend = d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
        double we = weekend ? 0.7 : 1.0;
        double[] mood = mood(from);
        boolean lic = !d.isBefore(Defs.LICENSE);
        boolean salary = salaryDay(d);
        // связанные с банком сделки P2P
        List<People.Linked> linked = x.people.linked;
        while (linkedPos < linked.size() && linked.get(linkedPos).t().createdAt() - 600 < to) {
            People.Linked l = linked.get(linkedPos++);
            linked(l, from);
        }
        for (User u : living) {
            if (u.l1At >= to || (u.blockedAt > 0 && u.blockedAt <= from)) continue;
            Rng r = x.stream("flow.day").at(u.key, d.toEpochDay());
            boolean home = u.bankClientId > 0;
            switch (u.seg) {
                case HOLDER -> {
                    if (!home && r.chance(0.08 * mood[0])) fund(u, r, d, from, to, lic, 8_000, 0.8);
                    if (!home && r.chance(0.008 * mood[1])) p2pSell(u, r, d, from, to, 0.5);
                    if (r.chance(0.015)) depositCoin(u, r, d, from, to, r.chance(0.6) ? BTC : ETH, 600, 0.9);
                    if (r.chance(0.07 * we * mood[0])) order(u, r, d, from, to, pickMain(r, lic), Order.BUY, 0.9, false);
                    if (r.chance(0.006 * mood[1])) order(u, r, d, from, to, pickMain(r, lic), Order.SELL, 0.6, false);
                    if (r.chance(0.008)) withdrawCoin(u, r, d, from, to, r.chance(0.6) ? BTC : ETH, 0.8);
                }
                case DCA -> {
                    if (salary) {
                        if (!home) fund(u, r, d, from, to, lic, 12_000, 0.5);
                        int n = 1 + (r.chance(0.3) ? 1 : 0);
                        for (int i = 0; i < n; i++) order(u, r, d, from, to, pickMain(r, lic), Order.BUY, 0.95, true);
                    } else if (r.chance(0.01)) {
                        order(u, r, d, from, to, pickMain(r, lic), Order.BUY, 0.5, false);
                    }
                    if (r.chance(0.004)) withdrawCoin(u, r, d, from, to, r.chance(0.6) ? BTC : ETH, 0.9);
                }
                case TRADER -> {
                    double val = valueKop(u.idx, from);
                    if (!home && val < 15_000_00L && r.chance(0.35)) fund(u, r, d, from, to, lic, 60_000, 0.9);
                    else if (val < 15_000_00L && r.chance(0.3)) depositCoin(u, r, d, from, to, USDT, 1_500, 0.8);
                    if (r.chance(0.03)) depositCoin(u, r, d, from, to, r.chance(0.5) ? USDT : r.chance(0.6) ? BTC : ETH, 1_000, 1.0);
                    double lam = 4.5 * u.activity * we * (mood[0] + mood[1]) / 2 * (mood[2] == 2 ? 1.4 : 1.0);
                    int n = r.poisson(lam);
                    for (int i = 0; i < n; i++) order(u, r, d, from, to, pickAny(r, lic, from), (byte) -1, 0.1 + 0.3 * r.nextDouble(), false);
                    if (r.chance(0.02)) withdrawCoin(u, r, d, from, to, r.chance(0.5) ? USDT : BTC, 0.5);
                    if (lic && !home && val > 400_000_00L && r.chance(0.02)) fiatOut(u, r, d, from, to, 0.3);
                }
                case P2P_ONLY -> {
                    if (!home && r.chance(0.15 * mood[0])) fund(u, r, d, from, to, false, 15_000, 0.9);
                    if (r.chance(0.05)) depositCoin(u, r, d, from, to, USDT, 800, 0.9);
                    if (!home && r.chance(0.05)) p2pSell(u, r, d, from, to, 0.7);
                }
                case WHALE -> {
                    if (r.chance(0.06)) depositCoin(u, r, d, from, to, r.chance(0.4) ? BTC : r.chance(0.5) ? ETH : USDT, 40_000, 1.0);
                    if (lic && !home && r.chance(0.012)) fiatIn(u, r, d, from, to, 800_000, 0.8);
                    int n = r.poisson(0.9 * u.activity * we * mood[0]);
                    for (int i = 0; i < n; i++) order(u, r, d, from, to, pickAny(r, lic, from), (byte) -1, 0.2 + 0.3 * r.nextDouble(), false);
                    if (r.chance(0.02)) withdrawCoin(u, r, d, from, to, r.chance(0.5) ? BTC : ETH, 0.5);
                    if (lic && !home && r.chance(0.01)) fiatOut(u, r, d, from, to, 0.4);
                }
                default -> {
                }
            }
        }
        // мерчанты: запас USDT
        for (User m : x.people.merchants) {
            if (m.l1At >= to) continue;
            Rng r = x.stream("flow.merchant").at(m.key, d.toEpochDay());
            long t = when(r, d, from, to);
            x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_SEEN, () -> merchantStock(m, t, r.nextLong())));
        }
        plants.planDay(d, from, to);
    }

    /** Основные пары для «купить монету»: BTC и ETH к USDT, с лицензии — и к рублю. */
    int pickMain(Rng r, boolean lic) {
        if (lic && r.chance(0.35)) return r.chance(0.6) ? 9 : 10;
        return r.chance(0.6) ? 1 : 2;
    }

    int pickAny(Rng r, boolean lic, long sec) {
        double[] w = {0, 32, 22, 5, 7, 6, 10, 3, 1.5, lic ? 7 : 0, lic ? 4 : 0, lic ? 6 : 0, 5};
        for (int m = 1; m <= 12; m++) if (!x.world.market(m).open(sec + 3_600)) w[m] = 0;
        return r.weighted(w);
    }

    /** Стоимость активов пользователя в копейках по индексу. */
    double valueKop(int u, long sec) {
        int k = x.world.point(sec);
        double s = x.wallet.total(u, RUB);
        for (int a = 1; a < Defs.ASSETS; a++) {
            long v = x.wallet.total(u, a);
            if (v != 0) s += v / (double) Defs.asset(a).unit() * (x.world.rubAt(a, k) / 1e8) * 100;
        }
        return s;
    }

    // ---------------------------------------------------------------- действия

    /** Пополнить рубли и купить: до лицензии — P2P (USDT), после — P2P или рубли напрямую. */
    void fund(User u, Rng r, LocalDate d, long from, long to, boolean lic, double medianRub, double sigma) {
        if (u.bankClientId > 0) return;
        long t = when(r, d, from, to);
        long amount = Math.max(500_00L, Math.round(r.logNormal(medianRub, sigma)) * 100 / 10_000 * 10_000);
        // со счётом в банке мира — чаще P2P в долларах или евро (своим потоком: у прочих решения не сдвигаются)
        boolean abroad = hasAbroad(u) && x.stream("flow.abroad").at(u.key, t).chance(ABROAD_USE);
        // с лицензии рубли напрямую вытесняют P2P постепенно: доля прямых — от 10 % до 65 % за полгода
        double months = lic ? (t - Defs.mskMidnight(Defs.LICENSE)) / (30.4 * 86_400.0) : 0;
        if (!abroad && lic && r.chance(Math.min(0.65, 0.1 + 0.55 * months / 6))) {
            boolean sbp = r.chance(0.75);
            x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.FIAT_DEPOSIT_CREATE, () -> {
                User.Detail det = live(u, t);
                if (det != null && x.users.get(u.idx).active(t)) x.fiat.deposit(u.idx, amount, sbp, det, t);
            }));
            return;
        }
        long seed = r.nextLong();
        x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.P2P_CREATE, () -> p2pBuy(u, amount, t, seed, abroad)));
    }

    /** Живые рублёвые реквизиты (первые) или null. */
    User.Detail live(User u, long t) {
        for (User.Detail d : u.details) if (d.rub() && d.live(t)) return d;
        return null;
    }

    /** Живые реквизиты в банке мира (доллары или евро) или null. */
    static User.Detail abroad(User u, long t) {
        for (User.Detail d : u.details) if (!d.rub() && d.live(t)) return d;
        return null;
    }

    static boolean hasAbroad(User u) {
        for (User.Detail d : u.details) if (!d.rub()) return true;
        return false;
    }

    /** Монета P2P по доле: BTC, ETH или USDT. */
    static int coin(double q, double btc, double eth) {
        return q < btc ? BTC : q < btc + eth ? ETH : USDT;
    }

    /**
     * Купить монету у случайного мерчанта профиля: рубли — с рублёвых реквизитов; со счётом в банке мира — чаще доллары
     * или евро (сумма — рубли по курсу дня, до 10 единиц); монета — чаще USDT. Монета и валюта — своим потоком.
     */
    void p2pBuy(User u, long amountRub, long t, long seed, boolean abroad) throws IOException {
        Rng r = new Rng(seed);
        User.Detail bd = abroad ? abroad(u, t) : null;
        if (bd == null) bd = live(u, t);
        if (bd == null) return;
        byte fiat = P2p.fiatOf(bd.currency);
        int asset = coin(x.stream("flow.p2p.coin").at(u.key, t).nextDouble(), BUY_BTC, BUY_ETH);
        List<User> ms = x.p2p.merchants(asset, fiat, P2p.SELL);
        if (ms.isEmpty()) {
            asset = USDT;
            ms = x.p2p.merchants(asset, fiat, P2p.SELL);
        }
        if (ms.isEmpty()) return;
        long amount = fiat == F_RUB ? amountRub : Math.max(10_00L, x.p2p.fromRub(fiat, amountRub, t) / 10_00 * 10_00);
        for (int tries = 0; tries < 4; tries++) {
            User m = ms.get(r.nextInt(ms.size()));
            User.Detail sd = sellerDetail(m, bd.currency, bd.bank, t, r);
            if (sd == null) continue;
            P2p.Plan plan = x.p2p.ordinary(r, t);
            if (x.p2p.create(u.idx, m.idx, P2p.BUY, asset, fiat, amount, false, t, bd, sd, plan) != null) return;
        }
    }

    /** Рублёвые реквизиты мерчанта: в банке покупателя, если есть, иначе — любые живые (не чужие). */
    User.Detail sellerDetail(User m, String bank, long t, Rng r) {
        return sellerDetail(m, "RUB", bank, t, r);
    }

    /** Реквизиты мерчанта в валюте: в банке другой стороны, если есть, иначе — любые живые (не чужие). */
    User.Detail sellerDetail(User m, String currency, String bank, long t, Rng r) {
        User.Detail any = null;
        for (User.Detail d : m.details) {
            if (!d.currency.equals(currency)) continue;
            if (!d.live(t) || !d.holder.equals(m.holder()) && m.persona >= 0) continue;
            if (d.bankAccountId != 0) continue;
            if (d.bank.equals(bank)) return d;
            if (any == null || r.chance(0.3)) any = d;
        }
        return any;
    }

    /** Продать монету мерчанту (P2P): чаще USDT, изредка BTC или ETH (если есть); валюта — как у покупки. */
    void p2pSell(User u, Rng r, LocalDate d, long from, long to, double share) {
        long t = when(r, d, from, to);
        long seed = r.nextLong();
        x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.P2P_CREATE, () -> {
            Rng rr = new Rng(seed);
            Rng c = x.stream("flow.p2p.coin").at(u.key, t);
            User.Detail sd = hasAbroad(u) && c.chance(ABROAD_USE) ? abroad(u, t) : null;
            if (sd == null) sd = live(u, t);
            if (sd == null) return;
            byte fiat = P2p.fiatOf(sd.currency);
            int asset = coin(c.nextDouble(), SELL_BTC, SELL_ETH);
            long amount = sellAmount(u, asset, fiat, t, share);
            if (amount == 0 && asset != USDT) {
                asset = USDT;
                amount = sellAmount(u, asset, fiat, t, share);
            }
            if (amount == 0) return;
            List<User> ms = x.p2p.merchants(asset, fiat, P2p.BUY);
            if (ms.isEmpty()) return;
            for (int tries = 0; tries < 4; tries++) {
                User m = ms.get(rr.nextInt(ms.size()));
                User.Detail bd = sellerDetail(m, sd.currency, sd.bank, t, rr);
                if (bd == null) continue;
                P2p.Plan plan = x.p2p.ordinary(rr, t);
                if (x.p2p.create(u.idx, m.idx, P2p.SELL, asset, fiat, amount, false, t, bd, sd, plan) != null) return;
            }
        }));
    }

    /** Сумма продажи доли монеты по индексу × 0,97: рубли — до 100 ₽ (от 1 000 ₽), доллары и евро — до 10 (от 20); 0 — мало. */
    private long sellAmount(User u, int asset, byte fiat, long t, double share) {
        long units = (long) (x.wallet.available(u.idx, asset) * share);
        if (fiat == F_RUB) {
            long rub = x.world.rubAt(asset, x.world.point(t));
            long a = Math.round(units / 1e8 * rub / 1e8 * 0.97) * 100 / 10_000 * 10_000;
            return a < 1_000_00L ? 0 : Math.min(a, 900_000_00L);
        }
        long cents = x.p2p.indexPrice(asset, fiat, t, 0);
        long a = Math.round(units / 1e8 * cents / 100 * 0.97) * 100 / 10_00 * 10_00;
        return a < 20_00L ? 0 : Math.min(a, 8_000_00L);
    }

    /** Заявка на споте: решение — в момент события, по остаткам и цене. */
    void order(User u, Rng r, LocalDate d, long from, long to, int market, byte side, double share, boolean amountOrder) {
        long t = when(r, d, from, to);
        long ms = t * 1000 + r.nextInt(1000);
        long seed = r.nextLong();
        plannedOrders++;
        x.sim.at(Ev.of(ms, Ev.MARKET, market, () -> placeOrder(u, market, side, share, amountOrder, ms, seed)));
    }

    /** Отклонит ли E7 покупку (пользователь почти всегда знает правила и не пробует). */
    boolean e7Blocks(User u, Defs.Market m, long sec) {
        LocalDate d = Defs.mskDate(sec);
        if (d.isBefore(Defs.LICENSE)) return false;
        boolean needTest = u.registeredAt >= Defs.mskMidnight(Defs.LICENSE) || sec >= Defs.mskMidnight(Defs.TRANSITION_END);
        if (needTest && (u.testAt == 0 || u.testAt > sec)) return true;
        boolean q = u.qualified(d);
        LocalDate liq = Defs.asset(m.base()).liquidFrom();
        if (!q && (liq == null || liq.isAfter(d))) return true;
        return !q && x.purchases.used(u.idx, d.getYear() - 2026) > Defs.BUY_YEAR_KOP * 0.85;
    }

    void placeOrder(User u, int market, byte wantSide, double share, boolean amountOrder, long ms, long seed) throws IOException {
        long sec = ms / 1000;
        Defs.Market m = x.world.market(market);
        if (!m.open(sec) || !u.active(sec)) return;
        long fair = x.makers.fair(market, sec);
        if (fair <= 0) return;
        Rng r = new Rng(seed);
        int base = m.base(), quote = m.quote();
        long haveBase = x.wallet.available(u.idx, base), haveQuote = x.wallet.available(u.idx, quote);
        byte side = wantSide;
        if (side < 0) {
            double baseVal = haveBase / (double) Defs.asset(base).unit() * fair / Defs.asset(quote).unit();
            double quoteVal = haveQuote / (double) Defs.asset(quote).unit();
            side = baseVal > quoteVal * 0.6 && r.chance(0.55) ? Order.SELL : Order.BUY;
        }
        if (side == Order.BUY && e7Blocks(u, m, sec) && !r.chance(0.1)) {
            if (haveBase > 0 && r.chance(0.3)) side = Order.SELL;
            else return;
        }
        boolean api = u.seg == User.Segment.TRADER && u.activity > 2.2;
        byte channel = api ? (byte) 2 : r.chance(0.72) ? (byte) 0 : (byte) 1;
        double u01 = r.nextDouble();
        byte type = u01 < (u.seg == User.Segment.TRADER ? 0.35 : 0.55) ? Order.MARKET : Order.LIMIT;
        byte tif = Order.NONE;
        if (type == Order.LIMIT) {
            double t = r.nextDouble();
            tif = t < 0.8 ? Order.GTC : t < 0.9 ? Order.IOC : t < 0.93 ? Order.FOK : Order.POST_ONLY;
        }
        long price = -1, qty, amount = -1;
        long avail = side == Order.BUY ? haveQuote : haveBase;
        double use = avail * share;
        if (r.chance(0.015)) use = avail * 1.3 + Defs.asset(side == Order.BUY ? quote : base).unit();
        if (type == Order.LIMIT) {
            double off = tif == Order.POST_ONLY ? 0.001 + 0.004 * r.nextDouble()
                    : r.chance(0.35) ? -0.002 * r.nextDouble() : 0.0005 + 0.01 * r.exponential(1.0);
            double p = side == Order.BUY ? fair * (1 - off) : fair * (1 + off);
            price = side == Order.BUY ? (long) Math.floor(p / m.tick()) * m.tick() : (long) Math.ceil(p / m.tick()) * m.tick();
            if (price <= 0) return;
            if (api && r.chance(0.004)) price += m.tick() / 2 > 0 ? m.tick() / 2 : 1;
            double baseUnits = side == Order.BUY ? use / price * Defs.asset(base).unit() : use;
            qty = (long) (baseUnits / m.lot()) * m.lot();
        } else if (side == Order.BUY && (amountOrder || r.chance(0.3))) {
            long perLot = m.quote(fair / m.tick() * m.tick(), m.lot());
            amount = (long) use;
            if (amount < 3 * perLot) return;
            qty = -1;
        } else {
            double baseUnits = side == Order.BUY ? use / (fair * (1 + m.bandPct() / 100.0)) * Defs.asset(base).unit() : use;
            qty = (long) (baseUnits / m.lot()) * m.lot();
        }
        if (qty == 0 && r.chance(0.02)) qty = m.lot();
        if (qty == 0) return;
        // E7: неквалифицированный не выходит за годовой лимит (почти всегда — сам урезает покупку)
        LocalDate day = Defs.mskDate(sec);
        if (side == Order.BUY && !day.isBefore(Defs.LICENSE) && !u.qualified(day) && !r.chance(0.04)) {
            long q = type == Order.LIMIT ? m.quote(price, qty) : qty >= 0 ? m.quote(fair / m.tick() * m.tick(), qty) * (100 + m.bandPct()) / 100 : amount;
            long est = x.world.toRubKop(quote, q, x.world.point(sec));
            long left = Defs.BUY_YEAR_KOP - x.purchases.used(u.idx, day.getYear() - 2026) - 50_00L;
            if (est > left) {
                if (left <= 0) return;
                double f = left / (double) est * 0.95;
                if (qty >= 0) qty = (long) (qty * f) / m.lot() * m.lot();
                else amount = (long) (amount * f);
                if (qty == 0 || amount == 0) return;
            }
        }
        long notional = type == Order.LIMIT ? m.quote(price, qty) : qty >= 0 ? m.quote(fair / m.tick() * m.tick(), qty) : amount;
        if (notional < m.minNotional() && !r.chance(0.03)) return;
        String key = key(u.idx);
        Order o = new Order(market, u.idx, u.id, side, type, tif, price, qty, amount, key, channel);
        if (side == Order.BUY && type == Order.MARKET && market == 1 && throughPlanted < throughLimit
                && sec > Defs.msk(2026, 3, 1) && x.engine.side(market, Order.SELL).size() >= 2 && r.chance(0.002)) {
            o.plant = 1;
            throughPlanted++;
        }
        x.engine.submit(o, ms);
        // повтор с тем же ключом (сбой сети у API) — отклоняется; заложенный — принят
        if (api && r.chance(0.003)) {
            boolean plant = dupPlanted < dupLimit && sec > Defs.msk(2026, 2, 1) && r.chance(0.3);
            if (plant) dupPlanted++;
            long ms2 = ms + 200 + r.nextInt(3_000);
            Order dup = new Order(market, u.idx, u.id, side, type, tif, price, qty, amount, key, channel);
            if (plant) dup.plant = 2;
            x.sim.at(Ev.of(ms2, Ev.MARKET, market, () -> {
                if (u.active(ms2 / 1000) && m.open(ms2 / 1000)) x.engine.submit(dup, ms2);
            }));
        }
        if (o.open() && o.tif == Order.GTC) {
            double life = r.logNormal(api ? 300 : 3_600, 1.6);
            if (life < Defs.GTC_DAYS * 86_400.0 && r.chance(0.97)) {
                long at = ms + 1_000 + (long) (life * 1000);
                x.sim.at(Ev.of(at, Ev.MARKET, market, () -> x.engine.cancel(o, at, Engine.R_USER)));
            }
        }
    }

    void depositCoin(User u, Rng r, LocalDate d, long from, long to, int asset, double usdMedian, double sigma) {
        long t = when(r, d, from, to);
        double usd = r.logNormal(usdMedian, sigma);
        x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_SEEN, () -> {
            if (!u.active(t) || !Defs.asset(asset).listed(t)) return;
            int k = x.world.point(t);
            double p = x.world.usd[asset][k] / 1e8;
            long units = (long) (usd / p * Defs.asset(asset).unit());
            if (units <= 0) return;
            long from2 = 0;
            if (r.chance(0.02)) from2 = x.chain.address(Chain.chainCode(asset), "external", null,
                    r.chance(0.5) ? "high_risk_service" : "mixer", t);
            x.chain.deposit(u.idx, asset, units, from2, t);
        }));
    }

    void withdrawCoin(User u, Rng r, LocalDate d, long from, long to, int asset, double share) {
        long t = when(r, d, from, to);
        x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.WITHDRAW_REQUEST, () -> {
            if (!u.active(t)) return;
            long avail = x.wallet.available(u.idx, asset);
            long fee = x.world.withdrawFees.at(asset, t).fee();
            long amt = (long) ((avail - fee) * share);
            if (amt <= 0) return;
            long to2 = x.chain.ownWallet(u.idx, asset, t);
            x.chain.withdraw(u.idx, asset, amt, to2, t);
        }));
    }

    void fiatIn(User u, Rng r, LocalDate d, long from, long to, double median, double sigma) {
        long t = when(r, d, from, to);
        long amount = Math.max(1_000_00L, Math.round(r.logNormal(median, sigma)) / 1000 * 1000 * 100);
        boolean sbp = amount < 300_000_00L && r.chance(0.7);
        x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.FIAT_DEPOSIT_CREATE, () -> {
            User.Detail det = live(u, t);
            if (det != null && u.active(t)) x.fiat.deposit(u.idx, amount, sbp, det, t);
        }));
    }

    void fiatOut(User u, Rng r, LocalDate d, long from, long to, double share) {
        long t = when(r, d, from, to);
        boolean sbp = r.chance(0.6);
        x.sim.at(Ev.of(t * 1000, Ev.MONEY, Ev.Rank.FIAT_WITHDRAW_REQUEST, () -> {
            User.Detail det = live(u, t);
            if (det == null || !u.active(t)) return;
            long avail = x.wallet.available(u.idx, RUB);
            long amount = (long) (avail * share) / 100 * 100;
            if (amount < 1_000_00L) return;
            if (amount + Fiat.fee(amount) > avail) amount = (avail - Fiat.fee(avail)) / 100 * 100;
            if (amount < 1_000_00L) return;
            x.fiat.withdraw(u.idx, amount, sbp && amount <= 1_000_000_00L, det, t);
        }));
    }

    // ---------------------------------------------------------------- связанные с банком

    private void linked(People.Linked l, long from) {
        long pay = l.t().createdAt();
        Rng r = x.stream("flow.linked").at(l.t().id());
        long created = Math.max(from, pay - 60 - r.nextInt(540));
        if (created > pay) created = pay;
        long c = created;
        x.sim.at(Ev.of(c * 1000, Ev.MONEY, Ev.Rank.P2P_CREATE, () -> {
            P2p.Plan p = new P2p.Plan();
            p.paid = pay;
            long done = l.t().completed() ? l.t().completedAt() : pay;
            byte side = l.kind() == People.LinkKind.SELL ? P2p.SELL : P2p.BUY;
            switch (l.kind()) {
                case BUY, DROPPER -> p.release = done + 60 + r.nextInt(840);
                case SELL -> p.release = done + 60 + r.nextInt(1_140);
                case CB_BASE -> {
                    p.disputeOpen = pay + 1_800 + r.nextInt(3_600);
                    p.cancel = p.disputeOpen + 2 * 3_600 + r.nextInt(22 * 3_600);
                    p.cancelReason = "dispute_refund";
                    p.disputeResult = "refunded";
                }
            }
            P2p.Deal deal = x.p2p.create(l.taker().idx, l.merchant().idx, side, l.t().amountKop(), c, l.buyerDetail(),
                    l.sellerDetail(), p);
            if (deal == null) return;
            x.p2p.linkedMade++;
            if (l.kind() == People.LinkKind.CB_BASE) x.planted.add("cb_base_payment", deal.id);
            if (l.kind() == People.LinkKind.DROPPER) x.planted.add("foreign_details", deal.id);
        }));
    }

    // ---------------------------------------------------------------- отклики

    /** После выпуска P2P: за USDT — купить монету на споте; только P2P — вывести купленное. */
    void p2pSettled(P2p.Deal d) {
        if (!d.status.equals("released") || d.takerSide != P2p.BUY) return;
        User u = x.users.get(d.taker);
        if (u.kind != User.Kind.PERSON || !u.planted.isEmpty()) return;
        long t = d.plan.release;
        Rng r = x.stream("flow.after").at(d.id);
        LocalDate day = Defs.mskDate(t);
        switch (u.seg) {
            case HOLDER, DCA -> {
                if (d.asset == USDT && r.chance(0.65)) {
                    long ms = (t + 300 + r.nextInt(7_200)) * 1000 + r.nextInt(1000);
                    int market = r.chance(0.6) ? 1 : 2;
                    long seed = r.nextLong();
                    plannedOrders++;
                    x.sim.at(Ev.of(ms, Ev.MARKET, market, () -> placeOrder(u, market, Order.BUY, 0.95, true, ms, seed)));
                }
            }
            case P2P_ONLY -> {
                if (r.chance(0.5)) {
                    long at = t + 600 + r.nextInt(36_000);
                    int a = d.asset;
                    x.sim.at(Ev.of(at * 1000, Ev.MONEY, Ev.Rank.WITHDRAW_REQUEST, () -> {
                        if (!u.active(at)) return;
                        long fee = x.world.withdrawFees.at(a, at).fee();
                        long amt = x.wallet.available(u.idx, a) - fee;
                        if (amt > 0) x.chain.withdraw(u.idx, a, amt, x.chain.ownWallet(u.idx, a, at), at);
                    }));
                }
            }
            default -> {
            }
        }
        if (day == null) throw new IllegalStateException();
    }

    void credited(Chain.Dep d) throws IOException {
        int ci = stockIdx(d.asset);
        if (ci >= 0) depositCredited(d.user, ci, d.amount);
        plants.credited(d);
    }

    private static int stockIdx(int asset) {
        return asset == USDT ? 0 : asset == BTC ? 1 : asset == ETH ? 2 : -1;
    }

    /** Мерчант: запас каждой своей монеты (цель — своя у мерчанта) — депозит при нехватке, вывод излишка. */
    private void merchantStock(User m, long t, long seed) throws IOException {
        if (!m.active(t)) return;
        for (int a : x.p2p.coins(m.idx)) stock(m, a, t);
        if (seed == 0) throw new IllegalStateException();
    }

    private void stock(User m, int a, long t) throws IOException {
        int ci = stockIdx(a);
        int k = x.world.point(t);
        long want;
        long cap;
        if (a == USDT) {
            Rng own = x.stream("flow.merchant.target").at(m.key);
            want = (long) (own.logNormal(25_000, 0.5) * Math.max(0.3, m.activity) * 1e8);
            cap = 90_000_00000000L;
        } else {
            // BTC и ETH: цель в долларах, в монетах — по индексу момента
            Rng own = x.stream("flow.merchant.target").at(m.key, a);
            double usd = own.logNormal(a == BTC ? 12_000 : 8_000, 0.5) * Math.max(0.3, m.activity);
            double px = x.world.usd[a][k] / 1e8;
            want = (long) (usd / px * 1e8);
            cap = (long) (90_000 / px * 1e8);
        }
        long have = x.wallet.total(m.idx, a);
        long pending = pendingIn[ci][m.idx];
        if (have + pending < want * 0.35) {
            long amt = want - have;
            pendingIn[ci][m.idx] += amt;
            Chain.Dep dep = x.chain.deposit(m.idx, a, amt, 0, t);
            if (dep.creditedAt < 0 || dep.creditedAt >= x.now) pendingIn[ci][m.idx] -= amt;
        } else if (have > want * 3) {
            long out = Math.min(x.wallet.available(m.idx, a) - want, cap);
            if (out > 0) {
                long to = x.chain.ownWallet(m.idx, a, t);
                x.sim.at(Ev.of((t + 30) * 1000, Ev.MONEY, Ev.Rank.WITHDRAW_REQUEST, () -> x.chain.withdraw(m.idx, a, out, to, t + 30)));
            }
        }
    }

    /** Ждущие зачисления депозиты мерчанта по монете (USDT, BTC, ETH) — чтобы не пополнять дважды. */
    private final long[][] pendingIn;

    void depositCredited(int u, int ci, long amount) {
        if (u < pendingIn[ci].length && pendingIn[ci][u] >= amount) pendingIn[ci][u] -= amount;
    }
}
