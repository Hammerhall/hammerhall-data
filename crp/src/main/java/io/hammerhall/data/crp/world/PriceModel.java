package io.hammerhall.data.crp.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static io.hammerhall.data.crp.world.Defs.AAVE;
import static io.hammerhall.data.crp.world.Defs.ASSETS;
import static io.hammerhall.data.crp.world.Defs.BTC;
import static io.hammerhall.data.crp.world.Defs.RUB;
import static io.hammerhall.data.crp.world.Defs.USDT;

/**
 * Синтетический «мировой» индекс в долларах каждые 5 минут — один во всех профилях. Режимы волатильности (спокойный,
 * обычный, шторм) — цепью Маркова по суткам; биткоин — логарифм с медленным возвратом к уровню и годовой
 * волатильностью 40 / 60 / 110 %; альткоины — бета к биткоину и свой шум; USDT — около 1 с одним эпизодом отрыва
 * ({@code depeg}); новый листинг — −40 % за первый месяц; один эпизод «застывшего» индекса ({@code stale_index}).
 */
public final class PriceModel {
    public static final long STEP = 300;
    static final double[] VOL = {0.40, 0.60, 1.10};
    static final double PER_YEAR = 365.0 * 288.0;

    /** Эпизод отрыва USDT: начало (UTC) и длительность в точках. */
    public static final long DEPEG_AT = Defs.msk(2026, 5, 14, 6, 0);
    public static final int DEPEG_POINTS = 5 * 12;
    /** Эпизод «застывшего» индекса: 20 минут — четыре точки подряд равны предыдущей. */
    public static final long STALE_AT = Defs.msk(2026, 2, 11, 14, 20);
    public static final int STALE_POINTS = 4;

    /** Итог: цены в единицах 10⁻⁸ доллара по активу и точке (0 — актива нет в листинге), режим по суткам. */
    public record Result(long[][] usd, byte[] regimeByDay) {
    }

    private PriceModel() {
    }

    public static Result build(RandomStreams rs, long start, int points) {
        int days = (int) ((points * STEP + 86_399) / 86_400) + 1;
        byte[] regime = new byte[days];
        Rng rr = rs.stream("world.regime").at(0);
        int r = 1;
        for (int d = 0; d < days; d++) {
            double u = rr.nextDouble();
            // смена режима — раз в несколько недель; шторм короче
            double leave = r == 2 ? 0.09 : 0.035;
            if (u < leave) {
                double v = rr.nextDouble();
                r = r == 1 ? (v < 0.55 ? 0 : 2) : 1;
            }
            regime[d] = (byte) r;
        }
        long[][] usd = new long[ASSETS][points];
        double[] logp = new double[ASSETS];
        double[] anchor = new double[ASSETS];
        for (Defs.Asset a : Defs.ASSET_LIST) {
            if (a.idx() == RUB) continue;
            logp[a.idx()] = StrictMath.log(a.startUsd());
            anchor[a.idx()] = logp[a.idx()];
        }
        double usdt = 0;
        int dayIdx = -1;
        Rng rb = null;
        Rng[] ra = new Rng[ASSETS];
        double kappa = 1.0 / (200.0 * 288.0);
        double drift = 0.25 / PER_YEAR;
        long depegFrom = (DEPEG_AT - start) / STEP, staleFrom = (STALE_AT - start) / STEP;
        for (int k = 0; k < points; k++) {
            long t = start + k * STEP;
            int d = (int) ((t - start) / 86_400);
            if (d != dayIdx) {
                dayIdx = d;
                rb = rs.stream("world.index.btc").at(d);
                for (int a = 1; a < ASSETS; a++) ra[a] = rs.stream("world.index.alt").at(a, d);
            }
            LocalDate date = LocalDate.ofEpochDay(Math.floorDiv(t, 86_400));
            DayOfWeek dow = date.getDayOfWeek();
            double weekend = dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY ? 0.75 : 1.0;
            double sigma = VOL[regime[d]] / StrictMath.sqrt(PER_YEAR) * weekend;
            double z = rb.gaussian();
            double shock = sigma * z;
            // медленный уровень биткоина: рост ≈ 25 % в год, возврат к нему — за ≈ 200 суток
            anchor[BTC] += drift;
            logp[BTC] += shock + kappa * (anchor[BTC] - logp[BTC]);
            for (Defs.Asset a : Defs.ASSET_LIST) {
                int i = a.idx();
                if (i == RUB || i == BTC || i == USDT) continue;
                double idio = a.idioVol() / StrictMath.sqrt(PER_YEAR) * weekend * ra[i].gaussian();
                double extra = 0;
                if (i == AAVE && t >= a.listedAt() && t < a.listedAt() + 30 * 86_400L) {
                    extra = StrictMath.log(0.6) / (30.0 * 288.0);
                }
                anchor[i] += drift * a.beta() * 0.6;
                logp[i] += a.beta() * shock + idio + extra + kappa * (anchor[i] - logp[i]);
            }
            usdt = 0.92 * usdt + 0.00012 * ra[USDT].gaussian();
            double pUsdt = 1.0 + usdt;
            if (k >= depegFrom && k < depegFrom + DEPEG_POINTS) {
                double x = (k - depegFrom) / (double) DEPEG_POINTS;
                pUsdt = 1.0 - 0.048 * StrictMath.sin(StrictMath.PI * x) - 0.004;
            }
            for (Defs.Asset a : Defs.ASSET_LIST) {
                int i = a.idx();
                if (i == RUB || !a.listed(t)) continue;
                double p = i == USDT ? pUsdt : StrictMath.exp(logp[i]);
                usd[i][k] = Math.max(1, Math.round(p * 1e8));
            }
            if (k >= staleFrom && k < staleFrom + STALE_POINTS && k > 0) {
                for (int i = 1; i < ASSETS; i++) if (usd[i][k] != 0 && usd[i][k - 1] != 0) usd[i][k] = usd[i][k - 1];
            }
        }
        return new Result(usd, regime);
    }

    /** UTC-дата точки (для отладки). */
    static LocalDate date(long t) {
        return java.time.Instant.ofEpochSecond(t).atOffset(ZoneOffset.UTC).toLocalDate();
    }
}
