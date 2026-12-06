package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Glicko-2: независимый пересчёт по статье Glickman (2012) и правила простоя и сброса. */
class GlickoTest {
    /** Пример из статьи: 1500 / 200 / 0,06 против трёх соперников — 1464,06 / 151,52 / 0,05999. */
    @Test
    void paperExampleWithIndependentMultiOpponent() {
        double[] g = reference(1500, 200, 0.06, new double[]{1400, 1550, 1700}, new double[]{30, 100, 300}, new double[]{1, 0, 0});
        assertEquals(1464.06, g[0], 0.01);
        assertEquals(151.52, g[1], 0.01);
        assertEquals(0.05999, g[2], 0.00001);
    }

    @Test
    void oneOpponentMatchesIndependentReference() {
        Rng r = new Rng(7);
        for (int k = 0; k < 2000; k++) {
            double rt = Glicko.round2(r.uniform(900, 2300)), rd = Glicko.round2(r.uniform(40, 350)), vol = Glicko.round6(r.uniform(0.04, 0.09));
            double ro = Glicko.round2(r.uniform(900, 2300)), rdo = Glicko.round2(r.uniform(40, 350));
            double s = r.nextInt(3) / 2.0;
            Glicko.Result g = Glicko.update(rt, rd, vol, ro, rdo, s);
            double[] ref = reference(rt, rd, vol, new double[]{ro}, new double[]{rdo}, new double[]{s});
            assertEquals(Glicko.round2(ref[0]), g.rating(), 0.01);
            assertEquals(Glicko.round2(ref[1]), g.rd(), 0.01);
            assertEquals(Glicko.round6(ref[2]), g.vol(), 0.000002);
        }
    }

    @Test
    void idleAndReset() {
        // 30 дней без игр: φ² + 30·σ²
        double phi = 50 / Glicko.SCALE;
        assertEquals(Glicko.round2(Math.sqrt(phi * phi + 30 * 0.06 * 0.06) * Glicko.SCALE), Glicko.idle(50, 0.06, 30), 1e-9);
        assertEquals(350, Glicko.idle(300, 0.06, 5000), 1e-9);
        assertEquals(1800.0, Glicko.resetRating(1900, 0.75), 1e-9);
        assertEquals(1650.0, Glicko.resetRating(1800, 0.5), 1e-9);
        assertEquals(200.0, Glicko.resetRd(80), 1e-9);
        assertEquals(240.5, Glicko.resetRd(240.5), 1e-9);
        Glicko.Result win = Glicko.update(1500, 350, 0.06, 1500, 350, 1);
        assertTrue(win.rating() > 1500 && win.rd() < 350);
    }

    /** Glicko-2 по статье, с несколькими соперниками; без округления. */
    static double[] reference(double r, double rd, double sigma, double[] ro, double[] rdo, double[] s) {
        double mu = (r - 1500) / 173.7178, phi = rd / 173.7178;
        double v = 0, d = 0;
        for (int j = 0; j < ro.length; j++) {
            double muj = (ro[j] - 1500) / 173.7178, phij = rdo[j] / 173.7178;
            double g = 1 / Math.sqrt(1 + 3 * phij * phij / (Math.PI * Math.PI));
            double e = 1 / (1 + Math.exp(-g * (mu - muj)));
            v += g * g * e * (1 - e);
            d += g * (s[j] - e);
        }
        final double vv = 1 / v, dd = d;
        final double delta = vv * dd;
        double a = Math.log(sigma * sigma), tau = 0.5;
        java.util.function.DoubleUnaryOperator f = x -> Math.exp(x) * (delta * delta - phi * phi - vv - Math.exp(x))
                / (2 * Math.pow(phi * phi + vv + Math.exp(x), 2)) - (x - a) / (tau * tau);
        double A = a, B;
        if (delta * delta > phi * phi + vv) B = Math.log(delta * delta - phi * phi - vv);
        else {
            int k = 1;
            while (f.applyAsDouble(a - k * tau) < 0) k++;
            B = a - k * tau;
        }
        double fA = f.applyAsDouble(A), fB = f.applyAsDouble(B);
        while (Math.abs(B - A) > 0.000001) {
            double C = A + (A - B) * fA / (fB - fA), fC = f.applyAsDouble(C);
            if (fC * fB <= 0) {
                A = B;
                fA = fB;
            } else {
                fA /= 2;
            }
            B = C;
            fB = fC;
        }
        double sig = Math.exp(A / 2);
        double pstar = Math.sqrt(phi * phi + sig * sig);
        double phiNew = 1 / Math.sqrt(1 / (pstar * pstar) + 1 / vv);
        double muNew = mu + phiNew * phiNew * dd;
        return new double[]{173.7178 * muNew + 1500, Math.min(350, 173.7178 * phiNew), sig};
    }
}
