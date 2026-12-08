package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.crp.CrpInputs;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;
import io.hammerhall.data.crp.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.crp.world.Defs.BTC;
import static io.hammerhall.data.crp.world.Defs.ETH;
import static io.hammerhall.data.crp.world.Defs.F_EUR;
import static io.hammerhall.data.crp.world.Defs.F_RUB;
import static io.hammerhall.data.crp.world.Defs.F_USD;
import static io.hammerhall.data.crp.world.Defs.USDT;

/**
 * P2P (E9): объявления мерчантов — продать или купить монету (USDT, BTC, ETH) за рубли, доллары или евро, цена
 * фиксированная или с наценкой к индексу в валюте оплаты; реквизиты объявления — в его валюте (рубли — российский банк,
 * доллары — банк мира в США, евро — банк мира в еврозоне). Сделки: монета продавца — в эскроу при создании, оплата —
 * 15 минут, «оплачено» → выпуск, спор — решает поддержка; эскроу либо выпущен, либо возвращён. Сумма — кол-во × цена,
 * округление до копейки или цента; рублёвый эквивалент (лимит E7, предел сделки) — у долларов и евро по курсу банка дня.
 * У клиентов «Драупнира» сделки — только USDT за рубли: сумма и момент оплаты — ровно перевод банка.
 */
final class P2p {
    static final byte SELL = 0, BUY = 1;
    /** Доли мерчантов-персон, торгующих BTC и ETH (во всех своих валютах). */
    static final double MERCHANT_BTC = 0.35, MERCHANT_ETH = 0.25;

    private final Exchange x;
    private final TableSink adsSink;
    private final Pending<Deal> rows;
    private final Map<LocalDate, Long> eurRate;
    long nextId = 1;
    long created, released, cancelled, linkedMade;

    /** Объявление: сторона мерчанта, монета и валюта, цена, пределы, действует [from, to). */
    static final class Ad {
        long id;
        int merchant;
        byte side;
        int asset;
        byte fiat;
        boolean fixed;
        long price;
        int premiumBps;
        long min, max;
        long detailId;
        long from, to;
    }

    /** Объявления по (мерчант, сторона, линия «монета — валюта») — подряд, без разрывов. */
    private final Map<Long, List<Ad>> adsBy = new HashMap<>();
    /** Мерчанты с объявлениями по линии и стороне — в порядке {@code people.merchants}. */
    private final Map<Integer, List<User>> merchantsBy = new HashMap<>();
    /** Монеты мерчанта (индекс пользователя → монеты; USDT — первой). */
    private final Map<Integer, int[]> coinsOf = new HashMap<>();

    P2p(Exchange x, TableSink ads, TableSink orders) throws IOException {
        this.x = x;
        this.adsSink = ads;
        this.rows = new Pending<>(orders);
        this.eurRate = CrpInputs.load(x.ctx.config()).eurRate;
    }

    static int line(int asset, byte fiat) {
        return asset * 4 + fiat;
    }

    private static long key(int merchant, byte side, int line) {
        return ((long) merchant << 16) | ((long) side << 8) | line;
    }

    static byte fiatOf(String currency) {
        return (byte) Defs.FIATS.indexOf(currency);
    }

    // ---------------------------------------------------------------- курсы и цены

    /** Курс валюты к рублю на день по Москве момента (рублей × 10⁶); у рубля — 10⁶. */
    long rate(byte fiat, long t) {
        if (fiat == F_RUB) return 1_000_000L;
        if (fiat == F_USD) return x.world.rateAt(t);
        Long r = eurRate.get(Defs.mskDate(t));
        if (r == null) throw new IllegalStateException("нет курса EUR на " + Defs.mskDate(t));
        return r;
    }

    /** Цена монеты по индексу с наценкой в копейках или центах: рубли и евро — от рублёвого индекса, доллары — от долларового. */
    long indexPrice(int asset, byte fiat, long t, int premiumBps) {
        int k = x.world.point(t);
        return switch (fiat) {
            case F_RUB -> World.mulDiv(x.world.rubAt(asset, k), 10_000 + premiumBps, 10_000L * 1_000_000L);
            case F_USD -> World.mulDiv(x.world.usd[asset][k], 10_000 + premiumBps, 10_000L * 1_000_000L);
            default -> World.mulDiv(x.world.rubAt(asset, k), 10_000 + premiumBps, 10_000L * rate(F_EUR, t));
        };
    }

    /** Рублёвый эквивалент суммы (копейки): у долларов и евро — по курсу банка дня, половина — вверх. */
    long toRub(byte fiat, long amount, long t) {
        return fiat == F_RUB ? amount : World.mulDiv(amount, rate(fiat, t), 1_000_000L);
    }

    /** Рубли → валюта (копейки → центы), без округления до круглого. */
    long fromRub(byte fiat, long kop, long t) {
        return fiat == F_RUB ? kop : World.mulDiv(kop, 1_000_000L, rate(fiat, t));
    }

    // ---------------------------------------------------------------- объявления

    /** Первые реквизиты мерчанта в валюте (у рублей — первые вообще, как у объявлений до долларов и евро). */
    private static User.Detail detailIn(User m, String currency) {
        for (User.Detail d : m.details) if (d.currency.equals(currency) && d.bankAccountId == 0) return d;
        return null;
    }

    void planAds() throws IOException {
        List<Ad> all = new ArrayList<>();
        for (User m : x.people.merchants) {
            if (m.details.isEmpty()) continue;
            Rng lr = x.stream("p2p.lines").at(m.key);
            boolean btc = m.persona >= 0 && lr.chance(MERCHANT_BTC), eth = m.persona >= 0 && lr.chance(MERCHANT_ETH);
            int[] coins = btc && eth ? new int[]{USDT, BTC, ETH} : btc ? new int[]{USDT, BTC} : eth ? new int[]{USDT, ETH} : new int[]{USDT};
            coinsOf.put(m.idx, coins);
            for (byte fiat = 0; fiat < Defs.FIATS.size(); fiat++) {
                User.Detail det = fiat == F_RUB ? m.details.getFirst() : detailIn(m, Defs.FIATS.get(fiat));
                if (det == null || !det.currency.equals(Defs.FIATS.get(fiat))) continue;
                for (int asset : coins) {
                    for (byte side : new byte[]{SELL, BUY}) {
                        int ln = line(asset, fiat);
                        // USDT за рубли — прежний поток объявлений (как до долларов и евро)
                        Rng r = ln == line(USDT, F_RUB) ? x.stream("p2p.ads").at(m.key, side) : x.stream("p2p.ads.more").at(m.key, side, ln);
                        List<Ad> list = new ArrayList<>();
                        long t = det.addedAt + 300 + r.nextInt(1_500);
                        while (t < x.now) {
                            Ad a = new Ad();
                            a.merchant = m.idx;
                            a.side = side;
                            a.asset = asset;
                            a.fiat = fiat;
                            a.fixed = r.chance(0.15);
                            if (fiat == F_RUB) {
                                a.premiumBps = side == SELL ? 80 + r.nextInt(280) : -(50 + r.nextInt(260));
                                a.min = r.chance(0.75) ? 100_00L : r.chance(0.6) ? 500_00L : 1_000_00L;
                                long max = Math.round(r.logNormal(250_000, 0.7)) * 100;
                                a.max = Math.max(50_000_00L, Math.min(Defs.P2P_MAX_KOP, max / 1000_00L * 1000_00L));
                            } else {
                                a.premiumBps = side == SELL ? 40 + r.nextInt(200) : -(30 + r.nextInt(180));
                                a.min = r.chance(0.7) ? 10_00L : r.chance(0.6) ? 50_00L : 100_00L;
                                long max = Math.round(r.logNormal(3_000, 0.7)) * 100;
                                a.max = Math.max(500_00L, Math.min(9_000_00L, max / 100_00L * 100_00L));
                            }
                            a.detailId = det.id;
                            a.from = t;
                            long life = a.fixed ? (3 + r.nextInt(8)) * 86_400L : (60 + r.nextInt(60)) * 86_400L;
                            a.to = t + life + r.nextInt(3_600);
                            if (a.fixed) a.price = indexPrice(asset, fiat, t, a.premiumBps);
                            list.add(a);
                            all.add(a);
                            t = a.to;
                        }
                        adsBy.put(key(m.idx, side, ln), list);
                        merchantsBy.computeIfAbsent(ln * 2 + side, k -> new ArrayList<>()).add(m);
                    }
                }
            }
        }
        all.sort(Comparator.comparingLong((Ad a) -> a.from).thenComparingLong(a -> x.users.get(a.merchant).id)
                .thenComparingInt(a -> a.side).thenComparingInt(a -> a.fiat).thenComparing(a -> Defs.asset(a.asset).code()));
        long id = 1;
        for (Ad a : all) {
            a.id = id++;
            adsSink.add(a.id, x.users.get(a.merchant).id, a.side == SELL ? "sell" : "buy", Defs.asset(a.asset).code(),
                    Defs.FIATS.get(a.fiat), a.fixed ? "fixed" : "floating", a.fixed ? a.price : null,
                    a.fixed ? null : BigDecimal.valueOf(a.premiumBps, 2), a.min, a.max, a.detailId, a.from,
                    a.to >= x.now ? null : a.to);
        }
        adsSink.close();
    }

    Ad ad(int merchant, byte side, int ln, long t) {
        List<Ad> l = adsBy.get(key(merchant, side, ln));
        if (l == null) return null;
        int lo = 0, hi = l.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            Ad a = l.get(mid);
            if (t < a.from) hi = mid - 1;
            else if (t >= a.to) lo = mid + 1;
            else return a;
        }
        return null;
    }

    /** Мерчанты с объявлениями стороны {@code side} по монете и валюте. */
    List<User> merchants(int asset, byte fiat, byte side) {
        return merchantsBy.getOrDefault(line(asset, fiat) * 2 + side, List.of());
    }

    /** Монеты мерчанта: USDT — всегда, BTC и ETH — у части. */
    int[] coins(int merchant) {
        return coinsOf.getOrDefault(merchant, new int[]{USDT});
    }

    long price(Ad a, long t) {
        return a.fixed ? a.price : indexPrice(a.asset, a.fiat, t, a.premiumBps);
    }

    // ---------------------------------------------------------------- сделки

    /** План сделки: оплата, выпуск, отмена, спор (моменты, −1 — нет). */
    static final class Plan {
        long paid = -1, release = -1, cancel = -1, disputeOpen = -1;
        String cancelReason, disputeResult;
    }

    final class Deal implements Pending.Row {
        long id;
        Ad ad;
        int taker, merchant, buyer, seller;
        byte takerSide;
        int asset;
        byte fiat;
        long qty, price, amount, amountRub, created;
        long buyerDetail, sellerDetail;
        Plan plan;
        boolean done;
        int e7Year = -1;
        String status = "pending";

        @Override
        public boolean done() {
            return done;
        }

        @Override
        public Object[] row() {
            long now = x.now;
            Plan p = plan;
            boolean rel = status.equals("released"), can = status.equals("cancelled");
            return new Object[]{id, ad.id, x.users.get(merchant).id, x.users.get(taker).id,
                    takerSide == BUY ? "buy" : "sell", Defs.asset(asset).code(), Defs.FIATS.get(fiat), BigDecimal.valueOf(qty, 8),
                    price, amount, amountRub, buyerDetail, sellerDetail, created, p.paid >= 0 && p.paid < now ? p.paid : null,
                    rel ? p.release : null, can ? p.cancel : null, can ? p.cancelReason : null,
                    p.disputeOpen >= 0 && p.disputeOpen < now ? p.disputeOpen : null, done ? p.disputeResult : null, status};
        }
    }

    /** USDT за рубли, сумма — ровно как задана (связанные с банком и заложенные сделки). */
    Deal create(int taker, int merchant, byte takerSide, long amount, long sec, User.Detail buyerDetail,
                User.Detail sellerDetail, Plan plan) throws IOException {
        return create(taker, merchant, takerSide, USDT, F_RUB, amount, true, sec, buyerDetail, sellerDetail, plan);
    }

    /**
     * Создать сделку в {@code sec} (событие P2P_CREATE): {@code takerSide} — откликнувшийся покупает (BUY) или продаёт
     * (SELL) монету; сумма — в валюте оплаты (копейки или центы). {@code exact} — сумма должна выйти ровно (иначе —
     * сумма = кол-во × цена). null — не создана (нет объявления, пределов, монеты, E7, предела сделки).
     */
    Deal create(int taker, int merchant, byte takerSide, int asset, byte fiat, long amount, boolean exact, long sec,
                User.Detail buyerDetail, User.Detail sellerDetail, Plan plan) throws IOException {
        User t = x.users.get(taker), m = x.users.get(merchant);
        if (!t.active(sec) || !m.active(sec)) return null;
        if (!buyerDetail.live(sec) || !sellerDetail.live(sec)) return null;
        String cur = Defs.FIATS.get(fiat);
        if (!buyerDetail.currency.equals(cur) || !sellerDetail.currency.equals(cur)) return null;
        Ad ad = ad(merchant, takerSide == BUY ? SELL : BUY, line(asset, fiat), sec);
        if (ad == null || amount < ad.min || amount > ad.max) return null;
        long price = price(ad, sec);
        if (price <= 0) return null;
        long qty = World.mulDiv(amount, 100_000_000L, price);
        if (qty <= 0) return null;
        long got = World.mulDiv(qty, price, 100_000_000L);
        if (got != amount) {
            if (exact) return null;
            amount = got;
            if (amount < ad.min || amount > ad.max) return null;
        }
        long rub = toRub(fiat, amount, sec);
        if (rub > Defs.P2P_MAX_KOP) return null;
        int buyer = takerSide == BUY ? taker : merchant, seller = takerSide == BUY ? merchant : taker;
        if (x.wallet.available(seller, asset) < qty) return null;
        LocalDate d = Defs.mskDate(sec);
        int y = -1;
        if (!d.isBefore(Defs.LICENSE)) {
            User b = x.users.get(buyer);
            boolean needTest = b.registeredAt >= Defs.mskMidnight(Defs.LICENSE) || sec >= Defs.mskMidnight(Defs.TRANSITION_END);
            if (needTest && (b.testAt == 0 || b.testAt > sec)) return null;
            y = d.getYear() - 2026;
            if (!b.qualified(d) && x.purchases.used(buyer, y) + rub > Defs.BUY_YEAR_KOP) return null;
        }
        Deal deal = new Deal();
        deal.id = nextId++;
        deal.ad = ad;
        deal.taker = taker;
        deal.merchant = merchant;
        deal.buyer = buyer;
        deal.seller = seller;
        deal.takerSide = takerSide;
        deal.asset = asset;
        deal.fiat = fiat;
        deal.qty = qty;
        deal.price = price;
        deal.amount = amount;
        deal.amountRub = rub;
        deal.created = sec;
        deal.buyerDetail = buyerDetail.id;
        deal.sellerDetail = sellerDetail.id;
        deal.plan = plan;
        deal.e7Year = y;
        x.wallet.lock(seller, asset, qty);
        if (y >= 0) x.purchases.reserve(buyer, y, rub);
        rows.add(deal);
        created++;
        long end = plan.release >= 0 ? plan.release : plan.cancel;
        if (end < 0) throw new IllegalStateException("сделка P2P без итога");
        x.sim.at(Ev.of(end * 1000, Ev.MONEY, Ev.Rank.P2P_SETTLE, () -> settle(deal)).keyed(deal.id));
        x.aml.p2p(deal);
        return deal;
    }

    private void settle(Deal d) throws IOException {
        Plan p = d.plan;
        if (p.release >= 0) {
            x.wallet.debitLocked(d.seller, d.asset, d.qty, p.release, Wallet.P2P_SELL, Wallet.REF_P2P, d.id);
            x.wallet.credit(d.buyer, d.asset, d.qty, p.release, Wallet.P2P_BUY, Wallet.REF_P2P, d.id);
            if (d.e7Year >= 0) x.purchases.realize(d.buyer, d.e7Year, d.amountRub);
            d.status = "released";
            released++;
        } else {
            x.wallet.unlock(d.seller, d.asset, d.qty);
            d.status = "cancelled";
            cancelled++;
        }
        if (d.e7Year >= 0) x.purchases.unreserve(d.buyer, d.e7Year, d.amountRub);
        d.done = true;
        x.flow.p2pSettled(d);
        rows.flush();
    }

    /** Обычный ход сделки: оплата за 1–12 мин, выпуск за 1–25 мин; изредка — отмена, тайм-аут, спор. */
    Plan ordinary(Rng r, long sec) {
        Plan p = new Plan();
        double u = r.nextDouble();
        if (u < 0.02) {
            p.cancel = sec + 60 + r.nextInt(540);
            p.cancelReason = "buyer_cancelled";
            return p;
        }
        if (u < 0.05) {
            p.cancel = sec + Defs.P2P_PAY_MINUTES * 60L;
            p.cancelReason = "payment_timeout";
            return p;
        }
        p.paid = sec + 60 + r.nextInt(660);
        if (u < 0.06) {
            p.disputeOpen = p.paid + 1_800 + r.nextInt(3_600);
            long res = p.disputeOpen + 2 * 3_600 + r.nextInt(46 * 3_600);
            if (r.chance(0.75)) {
                p.release = res;
                p.disputeResult = "released";
            } else {
                p.cancel = res;
                p.cancelReason = "dispute_refund";
                p.disputeResult = "refunded";
            }
            return p;
        }
        p.release = p.paid + 60 + r.nextInt(1_440);
        return p;
    }

    void finish() throws IOException {
        rows.finish();
    }
}
