package io.hammerhall.data.net.traffic;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.alerts.AlertSink;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Модуль {@code traffic}: запросы на краю ({@code http_requests}) и сводки сервисов по часам и минутам; по минутному
 * ряду — тревоги правил сервисов и SLO. Для следующих модулей — сессии видео, строки access и ошибки приложений.
 */
public final class TrafficModule implements Module {
    public static final Key<Out> OUT = Key.of("net.traffic");

    /** Что край оставляет следующим модулям. */
    public record Out(List<Req> access, List<long[]> appErrors, long accessFrom, int accessSite, Engine.Stats stats,
                      java.util.Set<Long> holeRefs, java.util.Set<Long> bruteLogins, List<int[]> raw, long[][][] hour) {
    }

    /** Суток строк access до «сейчас» (вход SVO1). */
    public static final int ACCESS_DAYS = 3;

    @Override
    public String name() {
        return "traffic";
    }

    @Override
    public List<String> requires() {
        return List.of("world", "change");
    }

    @Override
    public List<String> tables() {
        return List.of("http_requests", "service_metrics", "service_metrics_1m");
    }

    /** Окна SEV1–2 (±6 ч) у задетых сервисов — только в full. */
    static List<long[]> sevWindows(Plan plan, Profile p) {
        List<long[]> out = new ArrayList<>();
        if (p != Profile.FULL) return out;
        for (Plan.Fault f : plan.faults) {
            if (f.severity() > 2) continue;
            for (Plan.Impact i : f.impacts()) out.add(new long[]{i.service(), f.start() - 6 * 3600, f.mitigated() + 6 * 3600});
        }
        return out;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(World.KEY);
        Plan plan = ctx.get(Plan.KEY);
        Clock clock = w.clock;
        AlertSink alerts = new AlertSink();
        ctx.put(AlertSink.KEY, alerts);
        Model model = new Model(clock, plan, ctx.streams());
        int rawFrom = clock.minute(clock.rawFrom);
        List<long[]> sev = sevWindows(plan, ctx.profile());
        int nsvc = Catalog.SERVICES.size() + 1;
        List<List<int[]>> extra = new ArrayList<>();
        for (int i = 0; i < nsvc; i++) extra.add(null);
        for (long[] x : sev) {
            int s = (int) x[0];
            if (extra.get(s) == null) extra.set(s, new ArrayList<>());
            extra.get(s).add(new int[]{Math.max(0, clock.minute(x[1])), Math.min(clock.minutes - 1, clock.minute(x[2]))});
        }
        ServiceAgg.Raw raw = (svc, m) -> {
            if (m >= rawFrom) return true;
            List<int[]> l = extra.get(svc);
            if (l == null) return false;
            for (int[] x : l) if (m >= x[0] && m <= x[1]) return true;
            return false;
        };
        ServiceAgg agg = new ServiceAgg(w, model, plan, alerts, raw, ctx.streams());
        TableSink sink = ctx.streamSink("http_requests");
        long accessFrom = clock.now - ACCESS_DAYS * 86_400L;
        Engine e = new Engine(ctx, w, plan, sink, agg, model, accessFrom);
        e.run(ctx);
        ctx.close("http_requests");
        agg.eval.finish();
        agg.finishHours();
        ctx.put(Video.SESSIONS, e.sessions);
        for (long id : e.ctxPlanted) ctx.planted().add("brute.passed_login", id);
        ctx.put(OUT, new Out(e.access, e.appErrors, accessFrom, e.accessSite, e.stats, e.holeRefs, e.ctxPlanted, agg.raw, agg.hour));
        Engine.Stats st = e.stats;
        ctx.log(String.format(Locale.ROOT, "край: запросов %,d, строк %,d (дыра журнала %,d), посещений %,d (в выборке %,d), "
                        + "итоговых: просмотров %,d, заказов %,d, оплат %,d, возвратов и отмен %,d, входов %,d; перебор %,d, "
                        + "скрейпер %,d, DDoS %,d, робот %,d, брошенных оформлений %,d; сессий видео %,d", st.requests, st.rows,
                st.hole, st.visits, st.sampledVisits, st.viewsFinal, st.ordersFinal, st.paysFinal, st.backFinal, st.loginsFinal,
                st.brute, st.scraper, st.ddos, st.crawler, st.lostCheckouts, e.sessions.size()));

        TableSink h = ctx.streamSink("service_metrics");
        for (Catalog.Service s : Catalog.SERVICES) {
            int i = s.id();
            for (int hr = 0; hr < clock.hours; hr++) {
                int mins = agg.hMinutes[i][hr];
                if (mins == 0) continue;
                h.add(i, clock.hourStart(hr), agg.hour[ServiceAgg.F_REQ][i][hr], agg.hour[ServiceAgg.F_WRITES][i][hr],
                        agg.hour[ServiceAgg.F_4XX][i][hr], agg.hour[ServiceAgg.F_5XX][i][hr], agg.hour[ServiceAgg.F_THR][i][hr],
                        agg.hour[5][i][hr], agg.hP50[i][hr], agg.hP95[i][hr], agg.hP99[i][hr], agg.hP99max[i][hr],
                        BigDecimal.valueOf(Math.round(agg.hInstSum[i][hr])).divide(BigDecimal.valueOf(mins), 2, RoundingMode.HALF_UP),
                        (short) agg.hInstMax[i][hr]);
            }
        }
        ctx.close("service_metrics");
        agg.raw.sort(Comparator.comparingInt((int[] x) -> x[0]).thenComparingInt(x -> x[1]));
        TableSink m1 = ctx.streamSink("service_metrics_1m");
        for (int[] x : agg.raw) {
            m1.add(x[0], clock.minuteStart(x[1]), x[2], x[3], x[4], x[5], x[6], x[7], x[8], x[9], x[10], (short) x[11]);
        }
        ctx.close("service_metrics_1m");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Checks.traffic(ctx, report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.sum("http_requests", "sample_rate"), Aggregate.countEq("http_requests", "status", "503"),
                Aggregate.countEq("http_requests", "waf", "block"), Aggregate.countEq("http_requests", "attempt", "2"),
                Aggregate.sum("service_metrics", "requests"), Aggregate.sum("service_metrics", "errors_5xx"),
                Aggregate.sum("service_metrics_1m", "requests"));
    }
}
