package io.hammerhall.data.net.telemetry;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.change.Pods;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Fleet;
import io.hammerhall.data.net.world.World;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * Модель узла по минутам (одна во всех профилях — функция узла и минуты): CPU и сеть — от нагрузки клиентов и роли,
 * память — с «пилой» подов версии с утечкой, диск — растёт и чистится (у одной базы растёт до конца: кончится через
 * ≈ 40 суток после «сейчас»), пропуски сбора — короткие случайные (агент сбора перезапускался) и заложенные, упавший
 * узел и точка без связи — без замеров. Значения — в десятых долях, как пишутся. Шум — из таблицы нормальных значений
 * по хешу (узел, минута): быстро и одинаково на всех платформах.
 */
final class HostModel {
    private static final double[] NORMAL = new double[4096];

    static {
        Rng r = new Rng(0x6a09e667f3bcc908L);
        for (int i = 0; i < NORMAL.length; i++) NORMAL[i] = r.gaussian();
    }

    private final World w;
    private final Plan plan;
    private final Clock clock;
    private final RandomStreams.Stream noise, gaps, disk;
    private final List<Pods.Pod> leaky = new ArrayList<>();

    HostModel(World w, Plan plan, List<Pods.Pod> pods, RandomStreams rs) {
        this.w = w;
        this.plan = plan;
        this.clock = w.clock;
        this.noise = rs.stream("telemetry.host.noise");
        this.gaps = rs.stream("telemetry.host.gaps");
        this.disk = rs.stream("telemetry.host.disk");
        if (plan.leakDeploy != 0) for (Pods.Pod p : pods) if (p.deploy != null && p.deploy == plan.leakDeploy) leaky.add(p);
        this.peakMovie = plan.load.peak(Catalog.SVARTALFHEIM);
        this.peakAll = plan.load.peak(Catalog.HVERGELMIR);
    }

    /** Ряд одного узла: заранее посчитанные параметры, пропуски — битами минут. */
    final class Series {
        final Fleet.Host h;
        final BitSet missing = new BitSet();
        final List<Pods.Pod> leak = new ArrayList<>();
        final List<Plan.SiteEvent> events = new ArrayList<>();
        final double diskBase, diskRate;
        final int diskPeriod;
        final boolean edge;
        final double cpu0, cpuL, mem0, memL, in0, inL, out0, outL;
        final boolean outOfIn;

        Series(Fleet.Host h) {
            this.h = h;
            for (int[] g : gapList(h)) missing.set(Math.max(0, g[0]), Math.max(0, Math.min(clock.minutes, g[1])));
            for (Pods.Pod p : leaky) if (p.host == h.id()) leak.add(p);
            for (Plan.SiteEvent e : plan.siteEvents) if (e.site() == h.site() && e.kind().equals("degraded")) events.add(e);
            Rng g = disk.at(h.id());
            String role = h.role();
            diskBase = switch (role) {
                case "db" -> 48 + 14 * g.nextDouble();
                case "storage" -> 52 + 16 * g.nextDouble();
                case "edge" -> 66 + 8 * g.nextDouble();
                case "monitoring" -> 44 + 10 * g.nextDouble();
                default -> 22 + 15 * g.nextDouble();
            };
            diskRate = 0.05 + 0.25 * g.nextDouble();
            diskPeriod = 10 + g.nextInt(40);
            edge = role.equals("edge");
            double[] c = switch (role) {
                case "k8s" -> new double[]{16, 52, 42, 22, 180, 900, 0, 0};
                case "db" -> new double[]{14, 44, 71, 8, 120, 600, 0, 0};
                case "cache" -> new double[]{7, 26, 78, 6, 300, 1500, 400, 2200};
                case "storage" -> new double[]{9, 16, 38, 0, 200, 700, 0, 0};
                case "queue" -> new double[]{9, 30, 33, 8, 20, 60, 0, 0};
                case "bastion" -> new double[]{2, 0, 33, 8, 20, 60, 0, 0};
                case "monitoring" -> new double[]{32, 12, 62, 0, 20, 60, 0, 0};
                case "ingress" -> new double[]{11, 55, 33, 8, 400, 3600, 500, 5200};
                case "edge" -> new double[]{7, 58, 55, 10, 120, 600, 900, 9000};
                default -> new double[]{3, 0, 33, 8, 20, 60, 0, 0};
            };
            cpu0 = c[0];
            cpuL = c[1];
            mem0 = c[2];
            memL = c[3];
            in0 = c[4];
            inL = c[5];
            out0 = c[6];
            outL = c[7];
            outOfIn = c[6] == 0 && c[7] == 0;
        }

        /** Значения минуты в {@code out}: [cpu, mem, disk, net_in, net_out] в десятых; {@code false} — замера нет. */
        boolean minute(int m, int[] out) {
            long t = clock.minuteStart(m);
            if (!h.aliveAt(t) || missing.get(m)) return false;
            long x = noise.hash(((long) h.id() << 32) | m);
            double n1 = NORMAL[(int) (x & 4095)], n2 = NORMAL[(int) ((x >>> 12) & 4095)], n3 = NORMAL[(int) ((x >>> 24) & 4095)],
                    n4 = NORMAL[(int) ((x >>> 36) & 4095)];
            int hour = m / 60;
            double l = edge ? plan.load.of(Catalog.SVARTALFHEIM, hour) / peakMovie : plan.load.of(Catalog.HVERGELMIR, hour) / peakAll;
            double cpu = cpu0 + cpuL * l + 3.2 * n1;
            double mem = mem0 + memL * l + 1.2 * n2;
            for (Pods.Pod p : leak) mem += leak(p, t);
            double netIn = (in0 + inL * l) * (1 + 0.06 * n3);
            double netOut = outOfIn ? netIn * 0.8 : (out0 + outL * l) * (1 + 0.06 * n4);
            for (Plan.SiteEvent e : events) if (t >= e.start() && t < e.end()) cpu += 8 * e.value();
            out[0] = clamp(cpu, 0.5, 100);
            out[1] = clamp(mem, 1, 99.9);
            out[2] = clamp(disk(t), 1, 99.9);
            out[3] = (int) Math.max(1, Math.round(netIn * 10));
            out[4] = (int) Math.max(1, Math.round(netOut * 10));
            return true;
        }

        double disk(long t) {
            if (h.id() == plan.diskHost) {
                long from = clock.now - 185 * 86_400L;
                if (t >= from) return 55 + (t - from) / 86_400.0 * 0.2;
            }
            double days = (t - clock.from) / 86_400.0;
            return diskBase + diskRate * (days % diskPeriod);
        }
    }

    private final double peakMovie, peakAll;

    Series series(Fleet.Host h) {
        return new Series(h);
    }

    double peak(int tenant) {
        return plan.load.peak(tenant);
    }

    static int clamp(double v, double lo, double hi) {
        return (int) Math.round(Math.max(lo, Math.min(hi, v)) * 10);
    }

    /** Память пода с утечкой: растёт ≈ 7 % в час от старта или перезапуска. */
    private static double leak(Pods.Pod p, long t) {
        if (t < p.started || t >= p.ended) return 0;
        long since = p.started;
        for (long x : p.restarts) if (x <= t) since = Math.max(since, x);
        return Math.min(40, (t - since) / 3600.0 * 7.0);
    }

    /** Пропуски сбора узла: короткие, заложенные, упал, точка без связи — [минута, минута). */
    List<int[]> gapList(Fleet.Host h) {
        List<int[]> out = new ArrayList<>();
        for (int d = 0; d < clock.days; d++) {
            Rng r = gaps.at(h.id(), d);
            int k = r.poisson(0.035);
            for (int i = 0; i < k; i++) {
                int m = d * 1440 + r.nextInt(1440);
                out.add(new int[]{m, m + 1 + r.nextInt(18)});
            }
        }
        for (Plan.HostEvent e : plan.hostEvents) {
            if (e.host() != h.id() || e.kind().equals("ntp")) continue;
            out.add(new int[]{clock.minute(e.start()), clock.minute(e.end())});
        }
        for (Plan.SiteEvent e : plan.siteEvents) {
            if (e.site() == h.site() && e.kind().equals("dark")) out.add(new int[]{clock.minute(e.start()), clock.minute(e.end())});
        }
        return out;
    }

    World world() {
        return w;
    }
}
