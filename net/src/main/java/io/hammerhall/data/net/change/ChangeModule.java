package io.hammerhall.data.net.change;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Fleet;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Модуль {@code change}: план отказов, выкатки, прочие изменения, поды. */
public final class ChangeModule implements Module {
    public static final Key<List<Pods.Pod>> PODS = Key.of("net.pods");

    @Override
    public String name() {
        return "change";
    }

    @Override
    public List<String> requires() {
        return List.of("world");
    }

    @Override
    public List<String> tables() {
        return List.of("deploys", "changes", "pods");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(World.KEY);
        Load load = new Load(w.in, w.clock);
        Plan plan = new Planner(w, ctx.streams(), load).build();
        ctx.put(Plan.KEY, plan);
        List<Pods.Pod> pods = Pods.build(w, plan, ctx.streams());
        ctx.put(PODS, pods);

        TableSink d = ctx.sink("deploys");
        for (Plan.Deploy x : plan.deploys) {
            d.add(x.id(), x.service(), x.version(), x.commit(), x.author(), x.firstCommit(), x.started(), x.finished(),
                    x.strategy(), x.result(), x.rollbackOf(), x.hotfix());
        }
        ctx.close("deploys");
        TableSink c = ctx.sink("changes");
        for (Plan.Change x : plan.changes) {
            c.add(x.id(), x.kind(), x.service(), x.site(), x.author(), x.planned(), x.started(), x.finished(), x.status(), x.summary());
        }
        ctx.close("changes");
        TableSink p = ctx.sink("pods");
        for (Pods.Pod x : pods) {
            String last = null;
            for (int i = x.restartKind.length - 1; i >= 0 && last == null; i--) last = x.restartKind[i] == 1 ? "oom_killed" : "error";
            p.add(x.id, x.name, x.service, x.deploy, x.host, x.started, x.ended == Long.MAX_VALUE ? null : x.ended, x.reason,
                    x.restarts.length, last);
        }
        ctx.close("pods");
        int sev[] = new int[5];
        for (Plan.Fault f : plan.faults) sev[f.severity()]++;
        ctx.log(String.format(Locale.ROOT, "план: выкаток %d, изменений %d, отказов %d (SEV1 %d, SEV2 %d, SEV3 %d, SEV4 %d), "
                        + "возмущений %d, подов %d, окон полного отказа %d", plan.deploys.size(),
                plan.changes.size(), plan.faults.size(), sev[1], sev[2], sev[3], sev[4], plan.blips.size(), pods.size(),
                plan.outages.size()));
        for (Plan.Fault f : plan.faults) {
            if (f.has(Plan.SILENT)) ctx.planted().add("incident.silent", f.no());
            if (f.has(Plan.REOPENED)) ctx.planted().add("incident.reopened", f.no());
            if (f.has(Plan.FREEZE)) ctx.planted().add("deploy.freeze", f.deploy());
            if (f.has(Plan.FULL_OUTAGE)) ctx.planted().add("outage.full", f.no());
        }
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        World w = ctx.get(World.KEY);
        Plan plan = ctx.get(Plan.KEY);
        Clock clock = w.clock;
        List<String> bad = new ArrayList<>();
        Map<Integer, Plan.Deploy> prevOf = new HashMap<>();
        Map<Integer, Plan.Deploy> lastBySvc = new HashMap<>();
        int freeze = 0;
        for (Plan.Deploy d : plan.deploys) {
            if (d.finished() < d.started()) bad.add("выкатка " + d.id() + ": конец раньше начала");
            if (d.started() >= clock.now) bad.add("выкатка " + d.id() + " после «сейчас»");
            if (d.firstCommit() > d.started()) bad.add("выкатка " + d.id() + ": первый коммит позже начала");
            if (d.rollbackOf() != null) {
                Plan.Deploy x = plan.deploy(d.rollbackOf());
                Plan.Deploy before = prevOf.get(x.id());
                if (x.service() != d.service()) bad.add("откат " + d.id() + " — другого сервиса");
                else if (before != null && !before.version().equals(d.version())) {
                    bad.add("откат " + d.id() + ": версия " + d.version() + ", а до " + x.version() + " была " + before.version());
                }
            }
            if (Clock.freeze(Clock.mskDate(d.started())) && !d.hotfix() && d.rollbackOf() == null) {
                freeze++;
                if (!ctx.planted().has("deploy.freeze", d.id())) bad.add("выкатка " + d.id() + " в заморозку не заложена");
            }
            if (!d.result().equals("failed")) {
                Plan.Deploy last = lastBySvc.get(d.service());
                if (last != null) prevOf.put(d.id(), last);
                lastBySvc.put(d.service(), d);
            } else if (lastBySvc.get(d.service()) != null) {
                prevOf.put(d.id(), lastBySvc.get(d.service()));
            }
        }
        report.expectNone("выкатки: конец ≥ начала, откат — к прежней версии того же сервиса, в заморозку — только заложенная",
                bad, plan.deploys.size() + " выкаток, в заморозку " + freeze);
        List<String> pb = new ArrayList<>();
        long backoff = 0;
        for (Pods.Pod p : ctx.get(PODS)) {
            Fleet.Host h = w.host(p.host);
            long end = p.ended == Long.MAX_VALUE ? clock.now : p.ended;
            if (!h.role().equals("k8s")) pb.add("под " + p.id + " не на узле Kubernetes");
            if (!h.aliveAt(p.started) || (h.decommissioned() != null && end > h.decommissioned())) {
                pb.add("под " + p.id + " на узле " + h.name() + " вне его работы");
            }
            for (Plan.HostEvent e : plan.hostEvents) {
                if (e.kind().equals("crash") && e.host() == p.host && p.started < e.end() && end > e.start()
                        && !(end == e.start() && "node_lost".equals(p.reason))) pb.add("под " + p.id + " на упавшем узле");
            }
            if (end < p.started) pb.add("под " + p.id + ": конец раньше начала");
            if ("crash_loop".equals(p.reason)) {
                for (int i = 1; i < p.restarts.length; i++) {
                    long gap = p.restarts[i] - p.restarts[i - 1];
                    long want = Math.min(300, 10L << Math.min(5, i - 1));
                    if (gap < want || gap > want + 31) pb.add("под " + p.id + ": пауза перезапуска " + gap + " с, а надо " + want);
                    backoff++;
                }
            }
        }
        report.expectNone("поды: на живом узле Kubernetes, пауза CrashLoopBackOff — 10·2ⁿ с, не больше 300", pb,
                ctx.get(PODS).size() + " подов, пауз " + backoff);
        List<String> ch = new ArrayList<>();
        for (Plan.Change c : plan.changes) {
            Long t = c.started();
            if (c.status().equals("planned") && (c.planned() == null || c.planned() < clock.now)) ch.add("план " + c.id() + " в прошлом");
            if (!c.status().equals("planned") && t == null && !c.status().equals("cancelled")) ch.add("изменение " + c.id() + " без начала");
            if (t != null && (t >= clock.now || c.finished() >= clock.now)) ch.add("изменение " + c.id() + " после «сейчас»");
        }
        for (Plan.Change c : plan.changes) {
            String b = io.hammerhall.data.net.world.Brands.find(c.summary());
            if (b != null) ch.add("изменение " + c.id() + ": " + b);
        }
        report.expectNone("изменения: после «сейчас» — только планы; без названий настоящих продуктов", ch,
                plan.changes.size() + " изменений");
        // окна полного отказа — без событий источника
        List<String> ob = new ArrayList<>();
        for (long[] o : plan.outages) {
            int tenant = (int) o[0];
            long a = o[1], b = o[2];
            if (tenant == Catalog.SVARTALFHEIM) {
                for (int i = 0; i < w.in.views; i++) if (w.in.viewStart[i] >= a && w.in.viewStart[i] < b) ob.add("просмотр " + w.in.viewId[i]);
            } else if (tenant == Catalog.DRAUPNIR) {
                for (int i = 0; i < w.in.logins; i++) if (w.in.loginAt[i] >= a && w.in.loginAt[i] < b) ob.add("вход " + w.in.loginId[i]);
            } else if (tenant == Catalog.KREMEN) {
                for (int i = 0; i < w.in.orders; i++) if (w.in.ordAt[i] >= a && w.in.ordAt[i] < b) ob.add("заказ " + w.in.ordId[i]);
                for (int i = 0; i < w.in.payments; i++) if (w.in.payAt[i] >= a && w.in.payAt[i] < b) ob.add("платёж " + w.in.payId[i]);
                for (int i = 0; i < w.in.sessions; i++) {
                    if (w.in.sesStart[i] < b && w.in.sesEnd[i] >= a) ob.add("сессия " + w.in.sesId[i]);
                }
            }
        }
        report.expectNone("в окне полного отказа у клиента нет ни одного события источника", ob, plan.outages.size() + " окон");
        // ≈ 60 % SEV1–3 — в течение часа после выкатки или изменения задетого сервиса
        int n13 = 0, after = 0;
        for (Plan.Fault f : plan.faults) {
            if (f.severity() > 3) continue;
            n13++;
            if (afterChange(plan, f)) after++;
        }
        double share = 100.0 * after / Math.max(1, n13);
        report.expect("узор: SEV1–3 в течение часа после выкатки или изменения — 60 ± 2 %",
                Math.abs(share - 60) <= 2, String.format(Locale.ROOT, "%.1f %% (%d из %d)", share, after, n13));
    }

    /** Отказ начался в течение часа после выкатки или изменения задетого сервиса (или изменения его площадки и DNS). */
    public static boolean afterChange(Plan plan, Plan.Fault f) {
        java.util.Set<Integer> svc = new java.util.HashSet<>();
        for (Plan.Impact i : f.impacts()) svc.add(i.service());
        for (Plan.Deploy d : plan.deploys) {
            if (svc.contains(d.service()) && f.start() >= d.started() && f.start() - d.finished() <= 3600) return true;
        }
        for (Plan.Change c : plan.changes) {
            if (c.started() == null) continue;
            boolean mine = c.service() != null ? svc.contains(c.service()) : true;
            if (mine && f.start() >= c.started() && f.start() - c.finished() <= 3600
                    && (c.service() != null || c.kind().equals("dns") || c.kind().equals("maintenance"))) return true;
        }
        return false;
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("deploys", "result", "rolled_back"), Aggregate.countEq("deploys", "hotfix", "t"),
                Aggregate.countEq("changes", "status", "planned"), Aggregate.countEq("pods", "end_reason", "crash_loop"),
                Aggregate.sum("pods", "restarts"));
    }
}
