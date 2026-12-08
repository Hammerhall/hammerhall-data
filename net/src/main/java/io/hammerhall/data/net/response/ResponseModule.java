package io.hammerhall.data.net.response;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.alerts.AlertSink;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Rules;
import io.hammerhall.data.net.world.Staff;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Модуль {@code response}: тревоги (из рядов — сервисы, SLO, узлы, опрос; сертификаты — по срокам), вызовы дежурных по
 * тревогам page (подтверждение дольше ночью и при перегрузе; без подтверждения — эскалация на запасного), инциденты из
 * плана (обнаружение — первой тревогой или опросом, тихий отказ — клиентом), задетые сервисы, хронология, пункты разбора.
 */
public final class ResponseModule implements Module {
    public static final Key<Out> OUT = Key.of("net.response");

    /** Записанные тревоги и инциденты — для проверок. */
    public record Out(List<AlertSink.Alert> alerts, Map<AlertSink.Alert, Integer> alertIds, List<Incident> incidents,
                      List<long[]> notifications, List<Integer> itemIncidents) {
    }

    /** Инцидент как записан. */
    public record Incident(int id, Plan.Fault fault, long detected, String by, Integer alert, long ack, long mitigated,
                           long resolved, int commander, Long postmortem) {
    }

    @Override
    public String name() {
        return "response";
    }

    @Override
    public List<String> requires() {
        return List.of("world", "change", "traffic", "telemetry");
    }

    @Override
    public List<String> tables() {
        return List.of("alerts", "notifications", "incidents", "incident_services", "incident_events", "action_items");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(World.KEY);
        Plan plan = ctx.get(Plan.KEY);
        Clock clock = w.clock;
        AlertSink sink = ctx.get(AlertSink.KEY);
        certAlerts(w, sink);
        List<AlertSink.Alert> all = new ArrayList<>();
        for (AlertSink.Alert a : sink.alerts) if (a.started() < clock.now) all.add(a);
        all.sort(Comparator.comparingLong(AlertSink.Alert::started).thenComparingInt(AlertSink.Alert::rule)
                .thenComparingInt(a -> entity(a)));
        Map<AlertSink.Alert, Integer> ids = new LinkedHashMap<>();
        TableSink at = ctx.streamSink("alerts");
        int id = 0;
        for (AlertSink.Alert a : all) {
            ids.put(a, ++id);
            Long end = a.ended() == null || a.ended() >= clock.now ? null : a.ended();
            at.add(id, a.rule(), a.service(), a.host(), a.site(), a.cert(), a.started(), end,
                    BigDecimal.valueOf(a.peak()).setScale(4, RoundingMode.HALF_UP));
        }
        ctx.close("alerts");

        // вызовы: тревоги page — основному дежурному команды правила; без подтверждения — запасному
        RandomStreams.Stream ns = ctx.stream("response.notifications");
        TableSink nt = ctx.streamSink("notifications");
        Map<Integer, List<Long>> recentPages = new HashMap<>();
        List<long[]> notes = new ArrayList<>();
        Map<Integer, Long> ackOfAlert = new HashMap<>();
        int nid = 0, escalated = 0;
        for (Map.Entry<AlertSink.Alert, Integer> e : ids.entrySet()) {
            AlertSink.Alert a = e.getKey();
            Rules.Rule rule = w.rules.get(a.rule() - 1);
            if (!rule.severity().equals("page")) continue;
            Catalog.Team team = Catalog.TEAMS.get(rule.team() - 1);
            Rng r = ns.at(e.getValue());
            long t = a.started();
            int primary = w.onCall(team.id(), "primary", t), secondary = w.onCall(team.id(), "secondary", t);
            int h = Clock.mskHour(t);
            boolean night = h < 8 || h >= 23;
            List<Long> rec = recentPages.computeIfAbsent(team.id(), k -> new ArrayList<>());
            rec.removeIf(x -> x < t - 6 * 3600);
            int load = rec.size();
            rec.add(t);
            double median = team.ackTargetMin() * 60 * (team.ackTargetMin() <= 5 ? 0.45 : 0.3) * (night ? 2.2 : 1) * (1 + 0.12 * load);
            long delay = (long) Math.max(15, r.logNormal(median, 0.6));
            long end = a.ended() == null ? clock.now : a.ended();
            boolean noAck = r.nextDouble() < (night ? 0.06 : 0.025) || id(e) == forcedEscalation(ids, w);
            Long acked = noAck ? null : t + delay;
            if (acked != null && acked >= clock.now) acked = null;
            boolean esc = acked == null && end - t > team.ackTargetMin() * 60L;
            String channel = night ? "call" : r.nextDouble() < 0.7 ? "push" : "sms";
            nt.add(++nid, e.getValue(), primary, "primary", t, channel, acked, esc);
            notes.add(new long[]{nid, e.getValue(), primary, t, acked == null ? 0 : acked, esc ? 1 : 0, team.id()});
            if (acked != null) ackOfAlert.put(e.getValue(), acked);
            if (esc && t + team.ackTargetMin() * 60L >= clock.now) esc = false;
            if (esc) {
                escalated++;
                long st = t + team.ackTargetMin() * 60L;
                Long ack2 = st + (long) r.logNormal(240, 0.5);
                if (ack2 >= clock.now) ack2 = null;
                nt.add(++nid, e.getValue(), secondary, "secondary", st, "call", ack2, false);
                notes.add(new long[]{nid, e.getValue(), secondary, st, ack2 == null ? 0 : ack2, 0, team.id()});
                if (ack2 != null) ackOfAlert.put(e.getValue(), ack2);
            }
        }
        ctx.close("notifications");

        List<Integer> itemIncidents = new ArrayList<>();
        List<Incident> incidents = Incidents.write(ctx, w, plan, sink, all, ids, ackOfAlert, itemIncidents);
        ctx.put(OUT, new Out(all, ids, incidents, notes, itemIncidents));
        int pages = 0;
        for (AlertSink.Alert a : ids.keySet()) if (w.rules.get(a.rule() - 1).severity().equals("page")) pages++;
        ctx.log(String.format(Locale.ROOT, "ответ: тревог %,d (вызовов page %,d, всего посчитано %,d), вызовов %,d (эскалаций %,d), "
                + "инцидентов %,d", ids.size(), pages, all.size(), nid, escalated, incidents.size()));
    }

    private static int id(Map.Entry<AlertSink.Alert, Integer> e) {
        return e.getValue();
    }

    private Integer forced;

    /** Заложено (п. 5): хотя бы один вызов без подтверждения — первый вызов page долгой тревоги после 01.06.2027 ночью. */
    private int forcedEscalation(Map<AlertSink.Alert, Integer> ids, World w) {
        if (forced != null) return forced;
        forced = -1;
        long from = Clock.utc(LocalDate.of(2027, 6, 1));
        for (Map.Entry<AlertSink.Alert, Integer> e : ids.entrySet()) {
            AlertSink.Alert a = e.getKey();
            Rules.Rule r = w.rules.get(a.rule() - 1);
            int h = Clock.mskHour(a.started());
            if (r.severity().equals("page") && a.started() > from && a.ended() != null && a.ended() - a.started() > 3600
                    && (h >= 1 && h < 6)) {
                forced = e.getValue();
                break;
            }
        }
        return forced;
    }

    static int entity(AlertSink.Alert a) {
        return a.host() != null ? a.host() : a.site() != null ? 10_000 + a.site() : a.cert() != null ? 20_000 + a.cert()
                : a.service() != null ? 30_000 + a.service() : 0;
    }

    /** Тревоги сертификатов: условие «осталось меньше N суток» у действующего (ещё не заменённого) сертификата. */
    static void certAlerts(World w, AlertSink sink) {
        for (Rules.Rule r : w.rules) {
            if (!r.scope().equals("certificate")) continue;
            long thr = r.threshold() * 86_400L / 10_000;
            for (Rules.Cert c : w.certs) {
                long until = c.replacedBy() == null ? Long.MAX_VALUE : w.certs.get(c.replacedBy() - 1).issued();
                long start = Math.max(c.issued(), c.expires() - thr);
                start = w.clock.from + ((start - w.clock.from + 59) / 60) * 60;
                if (start >= until || start >= w.clock.now || start < w.clock.from) continue;
                double peak = (c.expires() - Math.min(until, w.clock.now)) / 86_400.0;
                sink.add(new AlertSink.Alert(r.id(), c.service(), null, null, c.id(), start, until == Long.MAX_VALUE ? null : until,
                        peak));
            }
        }
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Checks.response(ctx, report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("incidents", "severity", "1"), Aggregate.countEq("incidents", "detected_by", "customer"),
                Aggregate.countEq("notifications", "escalated", "t"), Aggregate.nulls("alerts", "ended_at"),
                Aggregate.countEq("incident_events", "kind", "reopened"));
    }

    /** Инженер команды, работающий в дату (для пунктов разбора и записей). */
    static int engineerOf(World w, int team, LocalDate d, Rng r) {
        List<Staff.Engineer> ok = new ArrayList<>();
        for (Staff.Engineer e : w.engineers) if (e.team() == team && e.activeOn(d)) ok.add(e);
        return ok.get(r.nextInt(ok.size())).id();
    }
}
