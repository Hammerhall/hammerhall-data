package io.hammerhall.data.gam.play;

/**
 * Рейтинг Glicko-2 (Glickman, 2012) — одна партия против одного соперника (у 5 × 5 — против средней команды соперника:
 * среднее рейтинга и RD соперников до матча, округлённое до 2 знаков). Постоянная системы τ = 0,5, точность итераций
 * волатильности ε = 0,000001 (алгоритм Иллинойс). После каждой операции — округление: рейтинг и RD — 2 знака,
 * волатильность — 6; следующий расчёт — от округлённых, поэтому пересчёт на любом языке сходится с допуском 0,01.
 *
 * <p>Перед матчем: рост RD за простой — φ² + n·σ² за n полных дней без матчей в режиме (RD — не больше 350); затем, если с
 * прошлого матча начался новый сезон (или несколько), сброс каждого: r' = 1500 + (r − 1500)·k, RD' = max(RD, 200).
 * Первый матч в режиме — от 1500, RD 350, σ 0,06 (у игроков, игравших до окна, — от их состояния на начало окна).
 */
public final class Glicko {
    public static final double SCALE = 173.7178, TAU = 0.5, EPS = 0.000001;
    public static final double R0 = 1500, RD0 = 350, VOL0 = 0.06, RD_MAX = 350;

    private Glicko() {
    }

    public static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    public static double round6(double v) {
        return Math.round(v * 1_000_000.0) / 1_000_000.0;
    }

    /** RD после {@code days} полных дней без матчей. */
    public static double idle(double rd, double vol, long days) {
        if (days <= 0) return rd;
        double phi = rd / SCALE;
        double p2 = phi * phi + days * vol * vol;
        return round2(Math.min(RD_MAX, StrictMath.sqrt(p2) * SCALE));
    }

    /** Сброс сезона: рейтинг к 1500 с коэффициентом, RD не меньше 200. */
    public static double resetRating(double r, double k) {
        return round2(R0 + (r - R0) * k);
    }

    public static double resetRd(double rd) {
        return round2(Math.max(rd, 200));
    }

    /** Итог партии: новые рейтинг, RD, волатильность (округлённые). */
    public record Result(double rating, double rd, double vol) {
    }

    /** @param s очки: 1 — победа, 0,5 — ничья, 0 — поражение */
    public static Result update(double r, double rd, double vol, double rOpp, double rdOpp, double s) {
        double mu = (r - R0) / SCALE, phi = rd / SCALE;
        double muJ = (rOpp - R0) / SCALE, phiJ = rdOpp / SCALE;
        double g = 1.0 / StrictMath.sqrt(1 + 3 * phiJ * phiJ / (StrictMath.PI * StrictMath.PI));
        double e = 1.0 / (1 + StrictMath.exp(-g * (mu - muJ)));
        double v = 1.0 / (g * g * e * (1 - e));
        double delta = v * g * (s - e);
        // волатильность — Иллинойс
        double a = StrictMath.log(vol * vol);
        double phi2 = phi * phi;
        double A = a, B;
        if (delta * delta > phi2 + v) {
            B = StrictMath.log(delta * delta - phi2 - v);
        } else {
            int k = 1;
            while (f(a - k * TAU, delta, phi2, v, a) < 0) k++;
            B = a - k * TAU;
        }
        double fA = f(A, delta, phi2, v, a), fB = f(B, delta, phi2, v, a);
        for (int it = 0; it < 100 && Math.abs(B - A) > EPS; it++) {
            double C = A + (A - B) * fA / (fB - fA);
            double fC = f(C, delta, phi2, v, a);
            if (fC * fB <= 0) {
                A = B;
                fA = fB;
            } else {
                fA = fA / 2;
            }
            B = C;
            fB = fC;
        }
        double vol2 = StrictMath.exp(A / 2);
        double phiStar = StrictMath.sqrt(phi2 + vol2 * vol2);
        double phiNew = 1.0 / StrictMath.sqrt(1 / (phiStar * phiStar) + 1 / v);
        double muNew = mu + phiNew * phiNew * g * (s - e);
        return new Result(round2(muNew * SCALE + R0), round2(Math.min(RD_MAX, phiNew * SCALE)), round6(vol2));
    }

    private static double f(double x, double delta, double phi2, double v, double a) {
        double ex = StrictMath.exp(x);
        double d = phi2 + v + ex;
        return ex * (delta * delta - phi2 - v - ex) / (2 * d * d) - (x - a) / (TAU * TAU);
    }
}
