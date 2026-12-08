package io.hammerhall.data.net.traffic;

import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.alerts.AlertSink;
import io.hammerhall.data.net.alerts.RuleEval;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Rules;
import io.hammerhall.data.net.world.World;

import java.util.ArrayList;
import java.util.List;

/**
 * Сводки сервисов: счётчики минут (кольцо — запросы идут почти по времени), закрытие минуты — модель задержки,
 * «медленные», экземпляры, правила тревог по минутному ряду, часовые сводки и сырьё минут (в окнах сырья).
 */
final class ServiceAgg {
    static final int RING = Model.RING;
    static final int F_REQ = 0, F_WRITES = 1, F_4XX = 2, F_5XX = 3, F_THR = 4;
    private final int n = Catalog.SERVICES.size() + 1;
    private final int[][][] cnt = new int[5][n][RING];
    private final int[] tag = new int[RING];
    private final Clock clock;
    private final Model model;
    private final World w;
    /** Часы: счётчики и задержка. */
    final long[][][] hour;
    final int[][] hP50, hP95, hP99, hP99max, hInstMax;
    final double[][] hInstSum;
    final int[][] hMinutes;
    private final double[][] wP50, wP95, wP99;
    /** Сырьё минут: строки по сервису и минуте. */
    final List<int[]> raw = new ArrayList<>();
    private final Raw rawMinute;
    final RuleEval eval;
    int closed = Integer.MIN_VALUE;
    /** Сервисы без маршрутов на краю — их запросы выводятся из вызывающих (внутренний трафик), по графу. */
    private final int[] derivedOrder;
    private final int[][] callers;
    private final double[] fan;
    private final double[] baseRate;
    private final io.hammerhall.data.core.random.RandomStreams.Stream derivedRng;
    private final Plan plan;

    /** Окна сырья: общее (последние сутки) и окна вокруг SEV1–2 у задетых сервисов. */
    interface Raw {
        boolean has(int svc, int minute);
    }

    ServiceAgg(World w, Model model, Plan plan, AlertSink alerts, Raw rawMinute,
               io.hammerhall.data.core.random.RandomStreams rs) {
        this.w = w;
        this.clock = w.clock;
        this.model = model;
        this.plan = plan;
        this.rawMinute = rawMinute;
        this.derivedRng = rs.stream("traffic.derived");
        boolean[] pub = new boolean[n];
        for (Catalog.Route r : Catalog.ROUTES) {
            if (!r.kind().equals("internal") && !r.kind().equals("probe")) pub[r.service()] = true;
        }
        for (Catalog.Service s : Catalog.SERVICES) if (s.host() != null && hasRoutesOnHost(s.host())) pub[s.id()] = true;
        pub[Catalog.service("edge-gateway").id()] = true;
        pub[Catalog.service("edge-waf").id()] = true;
        pub[Catalog.service("cdn-edge").id()] = true;
        // порядок: вызывающие раньше вызываемых (граф без кругов)
        List<Integer> order = new ArrayList<>();
        boolean[] done = new boolean[n];
        for (int i = 1; i < n; i++) if (pub[i]) done[i] = true;
        boolean progress = true;
        while (progress) {
            progress = false;
            for (int i = 1; i < n; i++) {
                if (done[i]) continue;
                boolean ready = true;
                for (Catalog.Dep d : Catalog.DEPS) if (d.callee() == i && !done[d.caller()]) ready = false;
                if (ready) {
                    order.add(i);
                    done[i] = true;
                    progress = true;
                }
            }
        }
        for (int i = 1; i < n; i++) if (!done[i]) throw new IllegalStateException("граф вызовов с кругом у " + i);
        derivedOrder = order.stream().mapToInt(Integer::intValue).toArray();
        callers = new int[n][];
        for (int i = 1; i < n; i++) {
            final int callee = i;
            callers[i] = Catalog.DEPS.stream().filter(d -> d.callee() == callee).mapToInt(Catalog.Dep::caller).toArray();
        }
        fan = new double[n];
        baseRate = new double[n];
        for (Catalog.Service s : Catalog.SERVICES) {
            fan[s.id()] = switch (s.code()) {
                case "managed-db" -> 1.3;
                case "managed-cache" -> 1.8;
                case "queue" -> 0.12;
                case "object-storage" -> 0.04;
                case "logs-pipeline" -> 0.02;
                case "dns" -> 0.01;
                case "kremen-notifications", "draupnir-notifications" -> 0.6;
                case "kremen-analytics" -> 0.3;
                case "svart-media-origin" -> 0.03;
                default -> 0.05;
            };
            baseRate[s.id()] = switch (s.code()) {
                case "metrics-store" -> 2400;
                case "alerting" -> 60;
                case "k8s-control" -> 380;
                case "ci-runner" -> 6;
                case "image-registry" -> 12;
                case "bastion" -> 2;
                case "svart-transcoder" -> 3;
                case "kremen-callcenter" -> 25;
                default -> 1;
            };
        }
        int hours = clock.hours + 1;
        hour = new long[6][n][hours];
        hP50 = new int[n][hours];
        hP95 = new int[n][hours];
        hP99 = new int[n][hours];
        hP99max = new int[n][hours];
        hInstMax = new int[n][hours];
        hInstSum = new double[n][hours];
        hMinutes = new int[n][hours];
        wP50 = new double[n][hours];
        wP95 = new double[n][hours];
        wP99 = new double[n][hours];
        java.util.Arrays.fill(tag, Integer.MIN_VALUE);
        eval = new RuleEval(w, alerts);
    }

    private int slot(int m) {
        int s = Math.floorMod(m, RING);
        if (tag[s] != m) {
            if (tag[s] != Integer.MIN_VALUE && tag[s] > closed) {
                throw new IllegalStateException("кольцо минут переполнено: минута " + tag[s] + " не закрыта, а пришла " + m);
            }
            tag[s] = m;
            for (int f = 0; f < 5; f++) for (int i = 0; i < n; i++) cnt[f][i][s] = 0;
        }
        return s;
    }

    /** Ячейка кольца минуты (минута ещё не закрыта). */
    int slotFor(int m) {
        if (m <= closed) throw new IllegalStateException("минута " + m + " уже закрыта");
        return slot(m);
    }

    /** Запрос сервиса в ячейку: всего, класс ответа (−1 — без ошибки), деловая запись. */
    void inc(int svc, int s, int cls, boolean write) {
        cnt[F_REQ][svc][s]++;
        if (cls >= 0) cnt[cls][svc][s]++;
        if (write) cnt[F_WRITES][svc][s]++;
    }

    /** Учесть запросы сервиса в минуту. */
    void add(int svc, int m, int field, int k) {
        if (m < 0 || m >= clock.minutes) return;
        if (m <= closed) throw new IllegalStateException("минута " + m + " уже закрыта, сервис " + svc);
        cnt[field][svc][slot(m)] += k;
    }

    /** Закрыть минуты по {@code upTo} включительно. */
    void closeUpTo(int upTo) {
        upTo = Math.min(upTo, clock.minutes - 1);
        while (closed < upTo) {
            int m = closed == Integer.MIN_VALUE ? 0 : closed + 1;
            close(m);
            closed = m;
        }
    }

    private static boolean hasRoutesOnHost(String host) {
        for (Catalog.Route r : Catalog.ROUTES) if (r.host().equals(host) && !r.kind().equals("internal") && !r.kind().equals("probe")) return true;
        return false;
    }

    /** Внутренний трафик минуты: из вызывающих по графу; ошибки и 429 — по модели сервиса. */
    private void derive(int m, int s) {
        double lf = plan.load.of(Catalog.HVERGELMIR, m / 60);
        for (int i : derivedOrder) {
            double sum = 0;
            for (int c : callers[i]) sum += cnt[F_REQ][c][s];
            io.hammerhall.data.core.random.Rng r = derivedRng.at(i, m);
            int req = (int) Math.round(sum * fan[i] * (0.9 + 0.2 * r.nextDouble()) + baseRate[i] * lf * (0.8 + 0.4 * r.nextDouble()));
            cnt[F_REQ][i][s] = req;
            cnt[F_5XX][i][s] = r.poisson(req * model.err(i, m));
            cnt[F_THR][i][s] = r.poisson(req * model.thr(i, m));
            cnt[F_4XX][i][s] = r.poisson(req * 0.001);
        }
    }

    private void close(int m) {
        int s = slot(m);
        int h = m / 60;
        derive(m, s);
        for (Catalog.Service svc : Catalog.SERVICES) {
            int i = svc.id();
            int req = cnt[F_REQ][i][s];
            int slow = (int) Math.round(req * model.slowShare(i, m, svc.sloMs()));
            int p50 = model.p50ms(i, m), p95 = model.p95(i, m), p99 = model.p99(i, m), inst = model.instances(i, m);
            hour[F_REQ][i][h] += req;
            hour[F_WRITES][i][h] += cnt[F_WRITES][i][s];
            hour[F_4XX][i][h] += cnt[F_4XX][i][s];
            hour[F_5XX][i][h] += cnt[F_5XX][i][s];
            hour[F_THR][i][h] += cnt[F_THR][i][s];
            hour[5][i][h] += slow;
            double wt = Math.max(1, req);
            wP50[i][h] += wt * p50;
            wP95[i][h] += wt * p95;
            wP99[i][h] += wt * p99;
            hP50[i][h] = (int) Math.round(wP50[i][h] / Math.max(1, weight(i, h, wt)));
            hP99max[i][h] = Math.max(hP99max[i][h], p99);
            hInstSum[i][h] += inst;
            hInstMax[i][h] = Math.max(hInstMax[i][h], inst);
            hMinutes[i][h]++;
            if (rawMinute.has(i, m)) {
                raw.add(new int[]{i, m, req, cnt[F_WRITES][i][s], cnt[F_4XX][i][s], cnt[F_5XX][i][s], cnt[F_THR][i][s], slow,
                        p50, p95, p99, inst});
            }
            eval.service(svc, m, req, cnt[F_5XX][i][s], cnt[F_THR][i][s], slow, p99, inst);
        }
    }

    private final double[][] wSum = new double[Catalog.SERVICES.size() + 1][];

    private double weight(int i, int h, double wt) {
        if (wSum[i] == null) wSum[i] = new double[clock.hours + 1];
        wSum[i][h] += wt;
        return wSum[i][h];
    }

    /** Взвешенные по запросам задержки часа. */
    void finishHours() {
        for (int i = 1; i < n; i++) {
            for (int h = 0; h <= clock.hours; h++) {
                double ws = wSum[i] == null ? 0 : wSum[i][h];
                if (ws <= 0) continue;
                hP50[i][h] = (int) Math.round(wP50[i][h] / ws);
                hP95[i][h] = (int) Math.round(wP95[i][h] / ws);
                hP99[i][h] = (int) Math.round(wP99[i][h] / ws);
            }
        }
    }

    /** Правило-сводка по SLO для журнала сборки. */
    static String describe(Rules.Slo s) {
        return Catalog.SERVICES.get(s.service() - 1).code() + ":" + s.kind();
    }
}
