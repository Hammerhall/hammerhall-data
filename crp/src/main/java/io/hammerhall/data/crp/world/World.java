package io.hammerhall.data.crp.world;

import io.hammerhall.data.core.gen.Key;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.crp.world.Defs.ASSETS;
import static io.hammerhall.data.crp.world.Defs.RUB;

/**
 * Мир биржи для следующих модулей: пары с ценой отсчёта, индекс в долларах и рублях по точкам (каждые 5 минут),
 * курс USD банка по дням, режим волатильности по суткам, цепь биткоина, города узлов.
 */
public final class World {
    public static final Key<World> KEY = Key.of("crp.world");

    public final long start;
    public final long now;
    public final int points;
    public final long[][] usd;
    public final long[][] rub;
    public final byte[] regime;
    public final List<Defs.Market> markets;
    public final BitcoinChain bitcoin;
    /** Курс USD банка: день (эпоха) → рублей за доллар × 10⁶. */
    public final Map<LocalDate, Long> usdRate;
    public final long[] nodeCities;
    public final WithdrawFees withdrawFees;

    public World(long start, long now, PriceModel.Result pm, Map<LocalDate, Long> usdRate, BitcoinChain bitcoin,
                 long[] nodeCities, WithdrawFees withdrawFees) {
        this.start = start;
        this.now = now;
        this.points = pm.usd()[1].length;
        this.usd = pm.usd();
        this.regime = pm.regimeByDay();
        this.usdRate = usdRate;
        this.bitcoin = bitcoin;
        this.nodeCities = nodeCities;
        this.withdrawFees = withdrawFees;
        this.rub = new long[ASSETS][points];
        BigInteger e14 = BigInteger.TEN.pow(6);
        for (int a = 1; a < ASSETS; a++) {
            for (int k = 0; k < points; k++) {
                if (usd[a][k] == 0) continue;
                long rate = rateAt(start + k * PriceModel.STEP);
                rub[a][k] = new BigDecimal(BigInteger.valueOf(usd[a][k]).multiply(BigInteger.valueOf(rate)))
                        .divide(new BigDecimal(e14), 0, RoundingMode.HALF_UP).longValueExact();
            }
        }
        List<Defs.Market> ms = new ArrayList<>();
        for (Defs.Market m : Defs.MARKETS) {
            int k = point(m.openedAt());
            long p = quotePrice(m, k);
            p = Math.max(m.tick(), p / m.tick() * m.tick());
            ms.add(new Defs.Market(m.id(), m.base(), m.quote(), m.tick(), m.lot(), m.minNotional(), m.bandPct(), p,
                    m.openedAt(), m.closedAt(), m.spreadBps(), m.lotRub()));
        }
        this.markets = List.copyOf(ms);
    }

    /** Курс USD банка на день по Москве момента (рублей × 10⁶). */
    public long rateAt(long t) {
        LocalDate d = Defs.mskDate(t);
        Long r = usdRate.get(d);
        if (r == null) throw new IllegalStateException("нет курса USD на " + d);
        return r;
    }

    public Defs.Market market(int id) {
        return markets.get(id - 1);
    }

    /** Точка индекса — последняя не позже момента {@code t} (секунды). */
    public int point(long t) {
        long k = Math.floorDiv(t - start, PriceModel.STEP);
        return (int) Math.max(0, Math.min(points - 1, k));
    }

    /** Цена индекса актива в рублях × 10⁸ на точке (у рубля — 10⁸). */
    public long rubAt(int asset, int k) {
        return asset == RUB ? 100_000_000L : rub[asset][k];
    }

    /** «Справедливая» цена пары по индексу в единицах котируемого за целую монету базового. */
    public long quotePrice(Defs.Market m, int k) {
        int b = m.base(), q = m.quote();
        long qu = Defs.asset(q).unit();
        if (q == RUB) return mulDiv(rub[b][k], qu, 100_000_000L);
        long pb = usd[b][k], pq = usd[q][k];
        if (pb == 0 || pq == 0) return 0;
        return mulDiv(pb, qu, pq);
    }

    /**
     * Сумма актива в копейках по индексу на точке: {@code units} — в единицах шкалы актива. Половина — вверх.
     */
    public long toRubKop(int asset, long units, int k) {
        if (asset == RUB) return units;
        long unit = Defs.asset(asset).unit();
        // units · rub(10⁻⁸ ₽) / unit → 10⁻⁸ ₽; / 10⁶ → копейки
        return mulDiv(units, rub[asset][k], unit * 1_000_000L);
    }

    /** a·b/d, округление половины вверх (для неотрицательных), без переполнения. */
    public static long mulDiv(long a, long b, long d) {
        long hi = Math.multiplyHigh(a, b);
        long lo = a * b;
        if ((hi == 0 && lo >= 0) || (hi == -1 && lo < 0)) {
            long q = Math.floorDiv(lo, d), r = Math.floorMod(lo, d);
            return 2 * r >= d ? q + 1 : q;
        }
        BigInteger[] qr = BigInteger.valueOf(a).multiply(BigInteger.valueOf(b)).divideAndRemainder(BigInteger.valueOf(d));
        long q = qr[0].longValueExact();
        return qr[1].shiftLeft(1).compareTo(BigInteger.valueOf(d)) >= 0 ? q + 1 : q;
    }
}
