package io.hammerhall.data.net.telemetry;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.alerts.AlertSink;
import io.hammerhall.data.net.alerts.RuleEval;
import io.hammerhall.data.net.change.ChangeModule;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.change.Pods;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Fleet;
import io.hammerhall.data.net.world.Places;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Модуль {@code telemetry}: ряды узлов (часы — всё окно, минуты — сырьё), внешний опрос проверочных адресов с трёх точек
 * (минуты — сырьё, часы — всё окно, попытки с повтором), правила узлов и опроса по минутному ряду.
 */
public final class TelemetryModule implements Module {
    public static final Key<long[]> STATS = Key.of("net.telemetry.stats");

    @Override
    public String name() {
        return "telemetry";
    }

    @Override
    public List<String> requires() {
        return List.of("world", "change", "traffic");
    }

    @Override
    public List<String> tables() {
        return List.of("host_metrics", "host_metrics_1m", "probes", "probe_hourly", "probe_attempts");
    }

    /** Окна SEV1–2 (±6 ч) у узлов Kubernetes с подами задетых сервисов — только в full. */
    static List<int[]> sevWindows(World w, Plan plan, List<Pods.Pod> pods, Profile p) {
        List<int[]> out = new ArrayList<>();
        if (p != Profile.FULL) return out;
        Clock c = w.clock;
        for (Plan.Fault f : plan.faults) {
            if (f.severity() > 2) continue;
            Set<Integer> svc = new HashSet<>();
            for (Plan.Impact i : f.impacts()) svc.add(i.service());
            Set<Integer> hosts = new java.util.TreeSet<>();
            for (Pods.Pod x : pods) {
                if (svc.contains(x.service) && x.started <= f.start() && x.ended > f.start()) hosts.add(x.host);
                if (hosts.size() >= 12) break;
            }
            for (int h : hosts) out.add(new int[]{h, Math.max(0, c.minute(f.start() - 6 * 3600)), Math.min(c.minutes, c.minute(f.mitigated() + 6 * 3600))});
        }
        return out;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(World.KEY);
        Plan plan = ctx.get(Plan.KEY);
        List<Pods.Pod> pods = ctx.get(ChangeModule.PODS);
        Clock clock = w.clock;
        AlertSink sink = ctx.get(AlertSink.KEY);
        RuleEval eval = new RuleEval(w, sink);
        HostModel model = new HostModel(w, plan, pods, ctx.streams());
        int rawFrom = clock.minute(clock.rawFrom);
        List<int[]> sev = sevWindows(w, plan, pods, ctx.profile());
        TableSink hh = ctx.streamSink("host_metrics"), hm = ctx.streamSink("host_metrics_1m");
        int[] v = new int[5];
        long rows1m = 0, hours = 0;
        for (Fleet.Host h : w.hosts) {
            boolean written = w.hostIncluded[h.id()];
            HostModel.Series s = model.series(h);
            int m0 = Math.max(0, clock.minute(h.commissioned())), m1 = h.decommissioned() == null ? clock.minutes
                    : Math.min(clock.minutes, clock.minute(h.decommissioned()) + 1);
            List<int[]> win = new ArrayList<>();
            for (int[] x : sev) if (x[0] == h.id()) win.add(x);
            long sumCpu = 0, sumMem = 0, sumIn = 0, sumOut = 0;
            int maxCpu = 0, maxMem = 0, maxDisk = 0, n = 0, curHour = -1;
            for (int m = (m0 / 60) * 60; m < m1; m++) {
                int hr = m / 60;
                if (hr != curHour) {
                    if (curHour >= 0 && n > 0 && written) {
                        writeHour(hh, h, clock.hourStart(curHour), n, sumCpu, maxCpu, sumMem, maxMem, maxDisk, sumIn, sumOut);
                        hours++;
                    }
                    curHour = hr;
                    sumCpu = sumMem = sumIn = sumOut = 0;
                    maxCpu = maxMem = maxDisk = 0;
                    n = 0;
                }
                boolean present = m >= m0 && s.minute(m, v);
                if (m >= m0) eval.host(h, m, present, v[0], v[1], v[2]);
                if (!present) continue;
                n++;
                sumCpu += v[0];
                sumMem += v[1];
                sumIn += v[3];
                sumOut += v[4];
                maxCpu = Math.max(maxCpu, v[0]);
                maxMem = Math.max(maxMem, v[1]);
                maxDisk = Math.max(maxDisk, v[2]);
                boolean raw = m >= rawFrom;
                for (int[] x : win) raw |= m >= x[1] && m < x[2];
                if (raw && written) {
                    hm.add(h.id(), clock.minuteStart(m), BigDecimal.valueOf(v[0], 1), BigDecimal.valueOf(v[1], 1),
                            BigDecimal.valueOf(v[2], 1), BigDecimal.valueOf(v[3], 1), BigDecimal.valueOf(v[4], 1));
                    rows1m++;
                }
            }
            if (curHour >= 0 && n > 0 && written) {
                writeHour(hh, h, clock.hourStart(curHour), n, sumCpu, maxCpu, sumMem, maxMem, maxDisk, sumIn, sumOut);
                hours++;
            }
        }
        ctx.close("host_metrics");
        ctx.close("host_metrics_1m");
        long[] probeStats = probes(ctx, w, plan, eval);
        eval.finish();
        ctx.put(STATS, new long[]{hours, rows1m, probeStats[0], probeStats[1]});
        ctx.log(String.format(Locale.ROOT, "ряды: узлов по часам %,d, по минутам %,d; опросов %,d, попыток %,d", hours, rows1m,
                probeStats[0], probeStats[1]));
    }

    private static void writeHour(TableSink hh, Fleet.Host h, long at, int n, long sumCpu, int maxCpu, long sumMem, int maxMem,
                                  int maxDisk, long sumIn, long sumOut) throws IOException {
        hh.add(h.id(), at, (short) n, avg(sumCpu, n), BigDecimal.valueOf(maxCpu, 1), avg(sumMem, n), BigDecimal.valueOf(maxMem, 1),
                BigDecimal.valueOf(maxDisk, 1), avg(sumIn, n), avg(sumOut, n));
    }

    /** Среднее десятых долей: сумма / n, до 0,01, половина — вверх (как round(avg(x), 2) в Postgres). */
    static BigDecimal avg(long sumTenths, int n) {
        return BigDecimal.valueOf(sumTenths).divide(BigDecimal.valueOf(10L * n), 2, RoundingMode.HALF_UP);
    }

    // ---------------------------------------------------------------- внешний опрос

    /** Куда смотрит проверочный адрес: вход ЦОДа (SVO1) или ближайшая к точке опроса открытая точка CDN (кино). */
    static Places.Site target(World w, Catalog.Route r, Places.Site probe, long t) {
        if (r.host().contains("svartalfheim")) return w.pop(probe.cityId(), t);
        return w.site("SVO1");
    }

    private static long[] probes(GenContext ctx, World w, Plan plan, RuleEval eval) throws IOException {
        Clock clock = w.clock;
        RandomStreams.Stream st = ctx.stream("telemetry.probes");
        TableSink pr = ctx.streamSink("probes"), ph = ctx.streamSink("probe_hourly"), pa = ctx.streamSink("probe_attempts");
        int rawFrom = clock.minute(clock.rawFrom);
        List<Catalog.Route> routes = new ArrayList<>();
        for (Catalog.Route r : Catalog.ROUTES) if (r.kind().equals("probe")) routes.add(r);
        double[] eff = new double[3];
        java.util.Map<Integer, List<Plan.SiteEvent>> degraded = new java.util.HashMap<>();
        for (Plan.SiteEvent e : plan.siteEvents) if (e.kind().equals("degraded")) degraded.computeIfAbsent(e.site(), k -> new ArrayList<>()).add(e);
        long n = 0, na = 0;
        int[] lat = new int[60];
        for (Places.Site ps : w.probeSites) {
            for (Catalog.Route r : routes) {
                Catalog.Service svc = Catalog.SERVICES.get(r.service() - 1);
                int checks = 0, ok = 0, err = 0, tmo = 0, nLat = 0;
                for (int m = 0; m < clock.minutes; m++) {
                    long t = clock.minuteStart(m) + (ps.id() * 7 + r.id() * 3) % 50;
                    Rng g = st.at(ps.id(), r.id(), m);
                    Places.Site tg = target(w, r, ps, t);
                    double km = GeoMath.haversineKm(ps.lat(), ps.lon(), tg.lat(), tg.lon());
                    plan.effects.at(svc.id(), t, eff);
                    boolean down = plan.outage(svc.tenant(), t) != null && isOutageService(plan, svc.id(), t);
                    boolean tls = plan.certOutage != null && svc.id() == plan.certOutage[0] && t >= plan.certOutage[1]
                            && t < plan.certOutage[2];
                    double siteFail = 0;
                    for (Plan.SiteEvent e : degraded.getOrDefault(tg.id(), List.of())) {
                        if (t >= e.start() && t < e.end()) siteFail = 0.25 * e.value();
                    }
                    // попытка: сбои сети на пути (у дальней точки опроса и за рубежом — чаще) и отказы сервиса
                    double path = ps.country().equals("RUS") ? (km > 3000 ? 0.06 : 0.03) : 0.045;
                    double pFail = down ? 1 : 1 - (1 - path - svc.baseErr()) * (1 - eff[0]) * (1 - siteFail);
                    double base = r.baseMs() + 12 + km / 70.0;
                    int attempts = 0, offset = 0, status = 0, latency = -1;
                    String result = "error";
                    List<int[]> at = new ArrayList<>();
                    while (attempts < 3) {
                        attempts++;
                        int dur;
                        String res;
                        int stat;
                        if (tls) {
                            dur = (int) Math.round(base * 0.6);
                            res = "error";
                            stat = 0;
                        } else if (g.nextDouble() < pFail) {
                            if (down || g.nextDouble() < 0.5) {
                                dur = down ? 2 + g.nextInt(20) : 3000;
                                res = down ? "error" : "timeout";
                                stat = down ? 503 : 0;
                            } else {
                                dur = (int) Math.round(base * (0.5 + g.nextDouble()));
                                res = "error";
                                stat = new int[]{500, 502, 503, 504}[g.nextInt(4)];
                            }
                        } else {
                            dur = (int) Math.max(1, Math.round(base * eff[1] * StrictMath.exp(0.25 * g.gaussian())));
                            if (dur >= 3000) {
                                dur = 3000;
                                res = "timeout";
                                stat = 0;
                            } else {
                                res = "ok";
                                stat = 200;
                            }
                        }
                        at.add(new int[]{offset, dur, res.equals("ok") ? 0 : res.equals("error") ? 1 : 2, stat});
                        result = res;
                        status = stat;
                        if (res.equals("ok")) {
                            latency = dur;
                            break;
                        }
                        int next = offset + dur + 1000 * (1 << (attempts - 1)) + g.nextInt(300);
                        if (next + 3000 > 10_000) break;
                        offset = next;
                    }
                    boolean failed = !result.equals("ok");
                    eval.probe(ps.id(), r.id(), m, failed);
                    int hr = m / 60;
                    checks++;
                    if (result.equals("ok")) {
                        ok++;
                        lat[nLat++] = latency;
                    } else if (result.equals("error")) err++;
                    else tmo++;
                    if (m >= rawFrom) {
                        long tm = clock.minuteStart(m);
                        pr.add(ps.id(), r.id(), tm, result, status == 0 ? null : (short) status, latency < 0 ? null : latency,
                                (short) attempts);
                        n++;
                        if (attempts > 1) {
                            for (int k = 0; k < at.size(); k++) {
                                int[] x = at.get(k);
                                pa.add(ps.id(), r.id(), tm, (short) (k + 1), x[0], x[1], x[2] == 0 ? "ok" : x[2] == 1 ? "error" : "timeout",
                                        x[3] == 0 ? null : (short) x[3]);
                                na++;
                            }
                        }
                    }
                    if (m % 60 == 59 || m == clock.minutes - 1) {
                        Integer p50 = null, max = null;
                        if (nLat > 0) {
                            int[] l = Arrays.copyOf(lat, nLat);
                            Arrays.sort(l);
                            p50 = l[(nLat - 1) / 2];
                            max = l[nLat - 1];
                        }
                        ph.add(ps.id(), r.id(), clock.hourStart(hr), (short) checks, (short) ok, (short) err, (short) tmo, p50, max);
                        checks = ok = err = tmo = nLat = 0;
                    }
                }
            }
        }
        ctx.close("probes");
        ctx.close("probe_hourly");
        ctx.close("probe_attempts");
        return new long[]{n, na};
    }

    static boolean isOutageService(Plan plan, int svc, long t) {
        for (Plan.Fault f : plan.faults) {
            if (!f.has(Plan.FULL_OUTAGE) || t < f.start() || t >= f.mitigated()) continue;
            for (Plan.Impact i : f.impacts()) if (i.service() == svc) return true;
        }
        return false;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Checks.telemetry(ctx, report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.sum("host_metrics", "samples"), Aggregate.max("host_metrics", "disk_max"),
                Aggregate.countEq("probes", "result", "timeout"), Aggregate.sum("probe_hourly", "errors"));
    }
}
