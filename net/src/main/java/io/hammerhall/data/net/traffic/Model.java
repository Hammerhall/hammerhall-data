package io.hammerhall.data.net.traffic;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.world.Catalog;

/**
 * Модель сервиса по минутам: доля 5xx (покой + отказы плана; полный отказ — все), доля 429, медиана задержки и разброс
 * (логнормальное; p99 ≫ p50), экземпляры. Одна во всех профилях: значения — функция сервиса и минуты. Значения минут
 * держатся в кольце: запросы идут почти по времени.
 */
final class Model {
    static final int RING = 2880;
    private final Clock clock;
    private final Plan plan;
    private final RandomStreams.Stream noise;
    private final int n = Catalog.SERVICES.size() + 1;
    private final int[] tag = new int[RING];
    private final double[][] p5 = new double[n][RING], p429 = new double[n][RING], p50 = new double[n][RING],
            sigma = new double[n][RING], p95 = new double[n][RING], p99 = new double[n][RING];
    private final int[][] inst = new int[n][RING];
    private final double[] eff = new double[3];

    Model(Clock clock, Plan plan, RandomStreams rs) {
        this.clock = clock;
        this.plan = plan;
        this.noise = rs.stream("traffic.model.noise");
        java.util.Arrays.fill(tag, Integer.MIN_VALUE);
    }

    private int slot(int m) {
        int s = Math.floorMod(m, RING);
        if (tag[s] != m) fill(s, m);
        return s;
    }

    private void fill(int s, int m) {
        tag[s] = m;
        long t = clock.minuteStart(m) + 30;
        int h = clock.hour(t);
        for (Catalog.Service svc : Catalog.SERVICES) {
            int i = svc.id();
            plan.effects.at(i, t, eff);
            double e = eff[0];
            long[] out = plan.outage(svc.tenant(), t);
            boolean down = false;
            if (out != null) for (Plan.Impact x : outageImpacts(svc.tenant(), t)) down |= x.service() == i;
            double err = down ? 1.0 : 1 - (1 - svc.baseErr()) * (1 - e);
            // загрузка: у пика нагрузки клиента и упора в максимум экземпляров — медленнее и чуть больше ошибок
            double peak = plan.load.peak(svc.tenant());
            double l = plan.load.of(svc.tenant(), h) / Math.max(1e-9, peak);
            int ins = instancesAt(i, m);
            double sat = ins >= svc.maxInst() ? Math.max(0, l * 1.35 - 1) : 0;
            Rng r = noise.at(i, m);
            double lf = 1 + 0.25 * Math.max(0, l - 0.4) + 1.5 * sat;
            double base = svc.baseMs() * lf * eff[1] * StrictMath.exp(0.07 * r.gaussian());
            p5[i][s] = Math.min(1.0, err + 0.004 * sat);
            p429[i][s] = Math.min(0.95, eff[2] + 0.02 * sat);
            p50[i][s] = Math.max(0.5, base);
            sigma[i][s] = StrictMath.log(svc.k99()) / 2.326;
            p95[i][s] = p50[i][s] * svc.k95() * StrictMath.exp(0.05 * r.gaussian());
            p99[i][s] = p50[i][s] * svc.k99() * StrictMath.exp(0.10 * r.gaussian());
            inst[i][s] = ins;
        }
    }

    private java.util.List<Plan.Impact> outageImpacts(int tenant, long t) {
        for (Plan.Fault f : plan.faults) {
            if (f.has(Plan.FULL_OUTAGE) && f.tenant() == tenant && t >= f.start() && t < f.mitigated()) return f.impacts();
        }
        return java.util.List.of();
    }

    /** Экземпляры в минуту: смена часа — в «свою» минуту часа (у каждого сервиса и часа своя). */
    int instancesAt(int svc, int m) {
        int h = Math.floorDiv(m, 60);
        int minuteOfChange = Math.floorMod(noise.hash(((long) svc << 32) ^ h), 60);
        int cur = plan.instances(svc, h), prev = plan.instances(svc, h - 1);
        return Math.floorMod(m, 60) < minuteOfChange ? prev : cur;
    }

    double err(int svc, int m) {
        return p5[svc][slot(m)];
    }

    double thr(int svc, int m) {
        return p429[svc][slot(m)];
    }

    double p50(int svc, int m) {
        return p50[svc][slot(m)];
    }

    double sigma(int svc, int m) {
        return sigma[svc][slot(m)];
    }

    int p95(int svc, int m) {
        return (int) Math.round(p95[svc][slot(m)]);
    }

    int p99(int svc, int m) {
        return (int) Math.round(p99[svc][slot(m)]);
    }

    int p50ms(int svc, int m) {
        return (int) Math.round(p50[svc][slot(m)]);
    }

    int instances(int svc, int m) {
        return inst[svc][slot(m)];
    }

    /** Доля запросов медленнее порога: 1 − Φ((ln T − ln p50) / σ). */
    double slowShare(int svc, int m, int thresholdMs) {
        int s = slot(m);
        double z = (StrictMath.log(thresholdMs) - StrictMath.log(p50[svc][s])) / sigma[svc][s];
        return 0.5 * erfc(z / StrictMath.sqrt(2));
    }

    /** Дополнительная функция ошибок (Абрамовиц — Стиган 7.1.26, точность 1,5·10⁻⁷). */
    static double erfc(double x) {
        double z = Math.abs(x);
        double t = 1 / (1 + 0.3275911 * z);
        double y = t * (0.254829592 + t * (-0.284496736 + t * (1.421413741 + t * (-1.453152027 + t * 1.061405429))))
                * StrictMath.exp(-z * z);
        return x >= 0 ? y : 2 - y;
    }

    /** Время ответа запроса маршрута: логнормальное вокруг медианы сервиса, пропорционально «весу» маршрута. */
    int duration(int svc, int m, double routeFactor, Rng r) {
        int s = slot(m);
        double v = p50[svc][s] * routeFactor * StrictMath.exp(sigma[svc][s] * r.gaussian());
        return (int) Math.max(1, Math.min(60_000, Math.round(v)));
    }
}
