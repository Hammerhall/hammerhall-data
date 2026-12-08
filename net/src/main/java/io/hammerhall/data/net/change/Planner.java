package io.hammerhall.data.net.change;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.RuCalendar;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Fleet;
import io.hammerhall.data.net.world.Places;
import io.hammerhall.data.net.world.Rules;
import io.hammerhall.data.net.world.Staff;
import io.hammerhall.data.net.world.World;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Построение плана: выкатки (рабочие часы, в пятницу реже, заморозки и пачка после, выкаток всё больше, неудачных — всё
 * меньше), прочие изменения, отказы (≈ 60 % SEV1–3 — в течение часа после выкатки или изменения задетого сервиса),
 * возмущения без инцидентов, события узлов и площадок, заложенные случаи. Всё — от seed и ключа (сервис, день, номер).
 */
final class Planner {
    private final World w;
    private final Clock clock;
    private final RandomStreams rs;
    private final RuCalendar cal = new RuCalendar();
    private final Plan plan;
    /** Последняя живая версия сервиса (для отката): service → [major, minor, patch]. */
    private final Map<Integer, int[]> live = new HashMap<>();
    /** Последняя выданная версия сервиса — версии не повторяются (откат — к живой версии). */
    private final Map<Integer, int[]> issued = new HashMap<>();
    /** До какого момента у сервиса идёт откат — новых выкаток нет. */
    private final Map<Integer, Long> busyUntil = new HashMap<>();

    Planner(World w, RandomStreams rs, Load load) {
        this.w = w;
        this.clock = w.clock;
        this.rs = rs;
        this.plan = new Plan(load, clock.hours);
    }

    Plan build() {
        instances();
        deploys();
        changes();
        faults();
        plan.faults.sort(Comparator.comparingLong(Plan.Fault::start).thenComparingInt(Plan.Fault::no));
        List<Plan.Fault> renum = new ArrayList<>();
        for (Plan.Fault f : plan.faults) {
            renum.add(new Plan.Fault(renum.size() + 1, f.severity(), f.tenant(), f.service(), f.start(), f.mitigated(),
                    f.resolved(), f.cause(), f.deploy(), f.change(), f.impacts(), f.detect(), f.title(), f.flags()));
        }
        plan.faults.clear();
        plan.faults.addAll(renum);
        for (Plan.Fault f : plan.faults) {
            long ramp = f.has(Plan.FULL_OUTAGE) || f.has(Plan.CERT) ? 1 : Math.max(60, Math.min(600, (f.mitigated() - f.start()) / 8));
            for (Plan.Impact i : f.impacts()) {
                plan.effects.add(i.service(), f.start(), f.mitigated(), ramp, i.err(), i.lat(), i.thr(), f.no());
            }
        }
        for (Plan.Blip b : plan.blips) plan.effects.add(b.service(), b.start(), b.end(), 60, b.err(), b.lat(), 0, 0);
        plan.effects.freeze();
        return plan;
    }

    // ---------------------------------------------------------------- экземпляры

    /** Экземпляры по часам: доля нагрузки клиента от пика, с запасом; на пиках — упор в максимум. */
    private void instances() {
        for (Catalog.Service s : Catalog.SERVICES) {
            double peak = plan.load.peak(s.tenant());
            short prev = (short) s.minInst();
            for (int h = 0; h <= clock.hours; h++) {
                // окно в три часа: автомасштабирование не дёргается каждый час
                int b0 = h - h % 6;
                double l = 0;
                for (int k = b0; k < b0 + 6; k++) l = Math.max(l, plan.load.of(s.tenant(), k));
                l /= Math.max(1e-9, peak);
                double want = s.minInst() + (s.maxInst() - s.minInst()) * Math.min(1.0, l * 1.2);
                int n = (int) Math.ceil(want - 1e-9);
                n = Math.max(s.minInst(), Math.min(s.maxInst(), n));
                // гистерезис: вниз — не больше двух за час, вверх — сразу
                if (h % 6 != 0) n = prev;
                else if (n < prev - 3) n = prev - 3;
                plan.instances[s.id()][h] = (short) n;
                prev = (short) n;
            }
        }
    }

    // ---------------------------------------------------------------- выкатки

    double progress(long t) {
        return Math.max(0, Math.min(1, (t - clock.from) / (double) (clock.now - clock.from)));
    }

    /** Множитель дня для выкаток: будни, пятница реже, выходные и праздники — почти нет, заморозка, пачка после. */
    double dayFactor(LocalDate d) {
        if (Clock.freeze(d)) return 0;
        if (cal.isNonWorking(d)) return 0.03;
        double f = d.getDayOfWeek() == DayOfWeek.FRIDAY ? 0.5 : 1.0;
        // пачка после заморозки: первые рабочие дни после 10.01 и после 14.11
        LocalDate p = d.minusDays(1);
        int back = 0;
        while (back < 8 && !Clock.freeze(p)) {
            p = p.minusDays(1);
            back++;
        }
        if (back < 8) f *= 2.4;
        return f;
    }

    static double serviceRate(Catalog.Service s) {
        double base = switch (s.tier()) {
            case 1 -> 1.0;
            case 2 -> 0.72;
            default -> 0.43;
        };
        if (s.tenant() == Catalog.HVERGELMIR) base *= 0.6;
        return base;
    }

    private int author(int team, LocalDate d, Rng r) {
        List<Staff.Engineer> ok = new ArrayList<>();
        for (Staff.Engineer e : w.engineers) if (e.team() == team && e.activeOn(d)) ok.add(e);
        return ok.get(r.nextInt(ok.size())).id();
    }

    static String hex(Rng r, int n) {
        StringBuilder sb = new StringBuilder(n);
        while (sb.length() < n) {
            String h = Long.toHexString(r.nextLong());
            for (int i = h.length(); i < 16; i++) sb.append('0');
            sb.append(h);
        }
        return sb.substring(0, n);
    }

    private long workTime(LocalDate d, Rng r) {
        // 10:00–19:00 по Москве, гуще в середине дня
        double u = (r.nextDouble() + r.nextDouble()) / 2;
        int sec = (int) (u * 9 * 3600);
        return Clock.epoch(LocalDateTime.of(d, LocalTime.of(10, 0))) + sec;
    }

    private record Draft(int service, long started, boolean hotfix, boolean freezePlanted) {
    }

    private void deploys() {
        RandomStreams.Stream st = rs.stream("change.deploys");
        List<Draft> drafts = new ArrayList<>();
        LocalDate first = clock.period.from();
        LocalDate last = Clock.mskDate(clock.now - 1);
        for (Catalog.Service s : Catalog.SERVICES) {
            double rate = serviceRate(s);
            for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
                Rng r = st.at(s.id(), d.toEpochDay());
                double g = 0.7 + 0.7 * progress(Clock.utc(d));
                int n = r.poisson(rate * g * dayFactor(d));
                for (int k = 0; k < n; k++) {
                    long t = workTime(d, r);
                    if (t < clock.from || t >= clock.now - 4 * 3600) continue;
                    drafts.add(new Draft(s.id(), t, false, false));
                }
            }
        }
        // заложено (п. 6): выкатка в заморозку — кременъ-заказы, 29.12.2026 15:20 по Москве
        long freezeAt = Clock.epoch(LocalDateTime.of(2026, 12, 29, 15, 20));
        if (freezeAt > clock.from && freezeAt < clock.now) drafts.add(new Draft(Catalog.service("kremen-orders").id(), freezeAt, false, true));
        drafts.sort(Comparator.comparingLong(Draft::started).thenComparingInt(Draft::service));
        RandomStreams.Stream ver = rs.stream("change.versions");
        for (Catalog.Service s : Catalog.SERVICES) {
            Rng r = ver.at(s.id());
            live.put(s.id(), new int[]{1 + r.nextInt(4), r.nextInt(30), 0});
            issued.put(s.id(), live.get(s.id()).clone());
        }
        // утечка памяти — в одной версии кременъ-поиска (заложено): выкатка в середине окна, исправление — через 6–9 суток
        int leakSvc = Catalog.service("kremen-search").id();
        long leakAfter = Clock.utc(LocalDate.of(2027, 3, 1));
        Map<Integer, Long> pendingHotfix = new HashMap<>();
        RandomStreams.Stream hf = rs.stream("change.hotfix");
        for (Draft dr : drafts) {
            while (!pending.isEmpty() && pending.peek().at() <= dr.started()) {
                Pending p = pending.poll();
                long at = Math.max(p.at(), busyUntil.getOrDefault(p.service(), Long.MIN_VALUE) + 60);
                if (at < clock.now) add(Catalog.SERVICES.get(p.service() - 1), at, hf.at(p.key()), true, false);
            }
            Catalog.Service s = Catalog.SERVICES.get(dr.service() - 1);
            if (dr.started() < busyUntil.getOrDefault(s.id(), Long.MIN_VALUE) && !dr.freezePlanted()) continue;
            Rng r = st.at(s.id(), dr.started(), 1);
            Plan.Deploy d = add(s, dr.started(), r, false, dr.freezePlanted());
            if (s.id() == leakSvc && plan.leakDeploy == 0 && dr.started() > leakAfter) {
                if (d.result().equals("success")) {
                    plan.leakService = leakSvc;
                    plan.leakDeploy = d.id();
                    pendingHotfix.put(leakSvc, d.finished() + 86_400L * (6 + r.nextInt(3)));
                }
            }
            Long fix = pendingHotfix.get(s.id());
            if (fix != null && dr.started() >= fix && plan.leakFix == 0 && s.id() == leakSvc) {
                plan.leakFix = plan.deploys.getLast().id();
                pendingHotfix.remove(s.id());
            }
        }
        while (!pending.isEmpty()) {
            Pending p = pending.poll();
            long at = Math.max(p.at(), busyUntil.getOrDefault(p.service(), Long.MIN_VALUE) + 60);
            if (at < clock.now) add(Catalog.SERVICES.get(p.service() - 1), at, hf.at(p.key()), true, false);
        }
        if (plan.leakDeploy != 0 && plan.leakFix == 0) {
            throw new IllegalStateException("утечка памяти: нет выкатки-исправления");
        }
        plan.deploys.sort(Comparator.comparingLong(Plan.Deploy::started).thenComparingInt(Plan.Deploy::id));
        renumberDeploys();
    }

    private int nextDeployId = 1;

    /** Выкатка (и, если откачена, — её откат). */
    private Plan.Deploy add(Catalog.Service s, long started, Rng r, boolean hotfix, boolean freezePlanted) {
        int[] prev = live.get(s.id()).clone();
        int[] v = issued.get(s.id());
        int[] nv = hotfix ? new int[]{v[0], v[1], v[2] + 1} : new int[]{v[0], v[1] + 1, 0};
        if (!hotfix && r.nextDouble() < 0.015) nv = new int[]{v[0] + 1, 0, 0};
        issued.put(s.id(), nv);
        String strategy = strategy(s, r);
        long dur = switch (strategy) {
            case "canary" -> 1500 + r.nextInt(2700);
            case "blue_green" -> 480 + r.nextInt(720);
            default -> 240 + r.nextInt(660);
        };
        double p = progress(started);
        double pFail = 0.065 - 0.035 * p, pBack = 0.045 - 0.025 * p;
        String result = "success";
        double u = r.nextDouble();
        if (!hotfix && !freezePlanted && u < pFail) result = "failed";
        else if (!hotfix && !freezePlanted && u < pFail + pBack) result = "rolled_back";
        long finished = started + (result.equals("failed") ? dur / 3 + r.nextInt((int) Math.max(1, dur / 2)) : dur);
        double median = (30 - 14 * p) * 3600;
        long lead = (long) Math.max(1200, r.logNormal(median, 0.9));
        LocalDate d = Clock.mskDate(started);
        Plan.Deploy dep = new Plan.Deploy(nextDeployId++, s.id(), nv[0] + "." + nv[1] + "." + nv[2], hex(r, 40),
                author(s.team(), d, r), started - lead, started, finished, strategy, result, null, hotfix);
        plan.deploys.add(dep);
        if (!result.equals("failed")) live.put(s.id(), nv);
        if (result.equals("rolled_back")) {
            long back = finished + 600 + r.nextInt(80 * 60);
            Plan.Deploy rb = new Plan.Deploy(nextDeployId++, s.id(), prev[0] + "." + prev[1] + "." + prev[2], hex(r, 40),
                    author(s.team(), Clock.mskDate(back), r), back - 300 - r.nextInt(1800), back, back + 240 + r.nextInt(420),
                    "rolling", "success", dep.id(), false);
            plan.deploys.add(rb);
            live.put(s.id(), prev);
            busyUntil.put(s.id(), rb.finished());
        } else {
            busyUntil.put(s.id(), finished);
        }
        draftFault(s, dep, r, freezePlanted);
        return dep;
    }

    private static String strategy(Catalog.Service s, Rng r) {
        double u = r.nextDouble();
        if (s.tenant() == Catalog.HVERGELMIR) return u < 0.85 ? "rolling" : "canary";
        if (s.kind().equals("web")) return u < 0.45 ? "blue_green" : u < 0.8 ? "rolling" : "canary";
        if (s.tier() == 1) return u < 0.55 ? "canary" : u < 0.9 ? "rolling" : "blue_green";
        return u < 0.75 ? "rolling" : "canary";
    }

    /** Отказы выкаток откладываются до нумерации; здесь — черновик. */
    private record FaultDraft(Plan.Deploy deploy, int severity, long start, long mitigated, String cause, int flags) {
        boolean has(int x) {
            return (flags & x) != 0;
        }
    }

    /** Срочная выкатка, назначенная на будущее (исправление отказа без отката). */
    private record Pending(long at, int service, long key) {
    }

    private final java.util.PriorityQueue<Pending> pending = new java.util.PriorityQueue<>(
            Comparator.comparingLong(Pending::at).thenComparingInt(Pending::service));

    private final List<FaultDraft> deployFaults = new ArrayList<>();

    private void draftFault(Catalog.Service s, Plan.Deploy d, Rng r, boolean freezePlanted) {
        if (freezePlanted) {
            long start = d.finished() + 1500 + r.nextInt(600);
            deployFaults.add(new FaultDraft(d, 2, start, start + 3600 + r.nextInt(3600), "deploy", Plan.FREEZE));
            return;
        }
        double p;
        int sev;
        switch (d.result()) {
            case "rolled_back" -> {
                p = 0.55;
                double u = r.nextDouble();
                sev = u < 0.10 ? 2 : u < 0.58 ? 3 : 4;
            }
            case "failed" -> {
                p = 0.10;
                sev = r.nextDouble() < 0.2 ? 3 : 4;
            }
            default -> {
                p = 0.0045;
                double u = r.nextDouble();
                sev = u < 0.06 ? 2 : u < 0.5 ? 3 : 4;
            }
        }
        if (r.nextDouble() >= p) return;
        long start = d.result().equals("failed") ? d.started() + (d.finished() - d.started()) / 3
                : d.finished() + 60 + r.nextInt(48 * 60);
        long dur = duration(sev, r);
        deployFaults.add(new FaultDraft(d, sev, start, start + dur, "deploy", 0));
        // отказ без отката чинят срочной выкаткой незадолго до смягчения
        if (d.result().equals("success")) pending.add(new Pending(start + dur - 300 - r.nextInt(600), s.id(), d.id()));
    }

    private void renumberDeploys() {
        Map<Integer, Integer> map = new HashMap<>();
        List<Plan.Deploy> out = new ArrayList<>();
        int n = 0;
        for (Plan.Deploy d : plan.deploys) map.put(d.id(), ++n);
        for (Plan.Deploy d : plan.deploys) {
            out.add(new Plan.Deploy(map.get(d.id()), d.service(), d.version(), d.commit(), d.author(), d.firstCommit(),
                    d.started(), d.finished(), d.strategy(), d.result(), d.rollbackOf() == null ? null : map.get(d.rollbackOf()),
                    d.hotfix()));
        }
        plan.deploys.clear();
        plan.deploys.addAll(out);
        plan.leakDeploy = plan.leakDeploy == 0 ? 0 : map.get(plan.leakDeploy);
        plan.leakFix = plan.leakFix == 0 ? 0 : map.get(plan.leakFix);
        List<FaultDraft> fd = new ArrayList<>();
        for (FaultDraft f : deployFaults) {
            fd.add(new FaultDraft(plan.deploys.get(map.get(f.deploy().id()) - 1), f.severity(), f.start(), f.mitigated(),
                    f.cause(), f.flags()));
        }
        deployFaults.clear();
        deployFaults.addAll(fd);
    }

    static long duration(int sev, Rng r) {
        return switch (sev) {
            case 1 -> 1800 + r.nextInt(7200);
            case 2 -> 2400 + r.nextInt(9000);
            case 3 -> 1200 + r.nextInt(5400);
            default -> 600 + r.nextInt(2400);
        };
    }

    // ---------------------------------------------------------------- прочие изменения

    private record ChangeDraft(String kind, Integer service, Integer site, int team, Long planned, Long started, Long finished,
                               String status, String summary) {
    }

    private final List<ChangeDraft> changeDrafts = new ArrayList<>();

    private void changes() {
        RandomStreams.Stream st = rs.stream("change.changes");
        LocalDate first = clock.period.from();
        LocalDate lastFact = Clock.mskDate(clock.now - 1);
        LocalDate lastPlan = Clock.mskDate(clock.end - 1);
        for (LocalDate d = first; !d.isAfter(lastPlan); d = d.plusDays(1)) {
            boolean fact = !d.isAfter(lastFact);
            boolean work = !cal.isNonWorking(d) && !Clock.freeze(d);
            Rng r = st.at(d.toEpochDay());
            if (fact) {
                double g = 0.8 + 0.5 * progress(Clock.utc(d));
                int n;
                n = r.poisson((work ? 0.55 : 0.05) * g);
                for (int k = 0; k < n; k++) change("dns", r, d, null, null, 9);
                n = r.poisson(1.2 * g);
                for (int k = 0; k < n; k++) change("waf_rule", r, d, Catalog.service("edge-waf").id(), null, 8);
                n = r.poisson((work ? 6.6 : 0.5) * g);
                for (int k = 0; k < n; k++) {
                    Catalog.Service s = productService(r);
                    change("feature_flag", r, d, s.id(), null, s.team());
                }
                n = r.poisson((work ? 1.6 : 0.2) * g);
                for (int k = 0; k < n; k++) {
                    Catalog.Service s = Catalog.SERVICES.get(r.nextInt(Catalog.SERVICES.size()));
                    change("config", r, d, s.id(), null, s.team());
                }
                n = r.poisson(2.2 * g);
                for (int k = 0; k < n; k++) {
                    Catalog.Service s = Catalog.SERVICES.get(r.nextInt(Catalog.SERVICES.size()));
                    change("scaling", r, d, s.id(), null, s.team());
                }
            }
            // плановые работы: план за 3–14 суток, ночью; часть отменена; после «сейчас» — только план
            int m = r.poisson(work || d.getDayOfWeek() == DayOfWeek.SATURDAY ? 0.62 : 0.2);
            for (int k = 0; k < m; k++) maintenance(r, d, fact);
        }
        // премьеры серий: заливка в кэш всех точек в ночь накануне (окно наполнения 02:00–06:00 по Москве)
        for (int[] e : w.in.episodes) {
            long rel = e[2];
            LocalDate night = Clock.mskDate(rel).minusDays(1);
            long pst = Clock.epoch(LocalDateTime.of(night, LocalTime.of(2, 0))) + (e[0] * 97L + e[1] * 13L) % 900;
            if (pst < clock.from || pst + 3 * 3600 >= clock.now) continue;
            changeDrafts.add(new ChangeDraft("prefill", Catalog.service("cdn-edge").id(), null, 7, null, pst, pst + 3 * 3600,
                    "done", String.format(Locale.ROOT, "Prefill edge caches with o%de%d (all qualities) on all sites", e[0], e[1])));
        }
        // ручные продления сертификатов (не самопродлеваемые)
        for (Rules.Cert c : w.certs) {
            if (c.autoRenew() || c.issued() < clock.from || c.issued() >= clock.now) continue;
            changeDrafts.add(new ChangeDraft("certificate", c.service(), null, teamOf(c.service()), null, c.issued() - 900,
                    c.issued() + 300, "done", "Renew TLS certificate for " + c.name()));
        }
        // план замены сертификатов, истекающих после «сейчас» (кроме заложенного — у него плана нет)
        for (Rules.Cert c : w.certs) {
            if (c.autoRenew() || c.replacedBy() != null || c.expires() < clock.now) continue;
            if (c.name().equals(Rules.PLANTED_NO_RENEWAL)) continue;
            long planned = c.expires() - 86_400L * 12;
            if (planned < clock.now) planned = clock.now + 86_400L * 2;
            changeDrafts.add(new ChangeDraft("certificate", c.service(), null, teamOf(c.service()), planned, null, null,
                    "planned", "Renew TLS certificate for " + c.name()));
        }
        changeDrafts.sort(Comparator.comparingLong((ChangeDraft c) -> c.started() != null ? c.started() : c.planned())
                .thenComparing(ChangeDraft::summary));
        RandomStreams.Stream au = rs.stream("change.changes.author");
        int i = 0;
        for (ChangeDraft c : changeDrafts) {
            long t = c.started() != null ? c.started() : c.planned();
            Rng r = au.at(++i);
            LocalDate d = Clock.mskDate(t);
            plan.changes.add(new Plan.Change(plan.changes.size() + 1, c.kind(), c.service(), c.site(), author(c.team(), d, r),
                    c.planned(), c.started(), c.finished(), c.status(), c.summary()));
        }
    }

    private Catalog.Service productService(Rng r) {
        while (true) {
            Catalog.Service s = Catalog.SERVICES.get(r.nextInt(Catalog.SERVICES.size()));
            if (s.tenant() != Catalog.HVERGELMIR) return s;
        }
    }

    static int teamOf(int service) {
        return Catalog.SERVICES.get(service - 1).team();
    }

    private void change(String kind, Rng r, LocalDate d, Integer service, Integer site, int team) {
        long t = kind.equals("waf_rule") || kind.equals("scaling")
                ? Clock.epoch(LocalDateTime.of(d, LocalTime.MIDNIGHT)) + r.nextInt(86_400) : workTime(d, r);
        long fin = t + 30 + r.nextInt(kind.equals("dns") ? 600 : 300);
        if (t < clock.from || fin >= clock.now) return;
        String summary = summary(kind, service, r);
        changeDrafts.add(new ChangeDraft(kind, service, site, team, null, t, fin, "done", summary));
    }

    private void maintenance(Rng r, LocalDate d, boolean fact) {
        int team = new int[]{9, 10, 11, 11, 7}[r.nextInt(5)];
        Places.Site site = w.sites.get(r.nextInt(w.dcs.size() + Math.min(8, w.pops.size())));
        long planned = Clock.epoch(LocalDateTime.of(d, LocalTime.of(1, 0))) + r.nextInt(3 * 3600);
        String[] what = team == 9 ? new String[]{"Replace core switch in %s rack r%02d", "Upgrade border router firmware in %s",
                "Rebalance uplinks in %s"} : team == 10 ? new String[]{"Drain and upgrade worker nodes in %s",
                "Kernel update on worker nodes in %s (batch %d)", "Upgrade cluster control plane in %s"}
                : team == 11 ? new String[]{"Managed database minor upgrade in %s", "Storage disk replacement in %s rack r%02d",
                "Rebalance object storage in %s", "Queue broker restart in %s (batch %d)"}
                : new String[]{"Edge server firmware update in %s", "Replace NIC on edge servers in %s"};
        String s = String.format(Locale.ROOT, what[r.nextInt(what.length)], site.code(), 1 + r.nextInt(12));
        if (!fact || planned >= clock.now) {
            if (planned >= clock.now && planned < clock.end) {
                changeDrafts.add(new ChangeDraft("maintenance", null, site.id(), team, planned, null, null, "planned", s));
            }
            return;
        }
        if (planned < clock.from) return;
        if (r.nextDouble() < 0.1) {
            changeDrafts.add(new ChangeDraft("maintenance", null, site.id(), team, planned, null, null, "cancelled", s));
            return;
        }
        long st = planned + r.nextInt(900);
        if (st + 9000 >= clock.now) return;
        changeDrafts.add(new ChangeDraft("maintenance", null, site.id(), team, planned, st, st + 1800 + r.nextInt(7200), "done", s));
    }

    static final String[] FLAGS = {"new-checkout", "fast-search", "recs-v2", "lazy-images", "one-click-pay", "smart-cart",
            "price-cache", "promo-banner", "tv-autoplay", "kids-profile", "offline-download", "instant-transfer",
            "biometric-login", "dark-theme", "card-limits-v2", "history-export"};

    private String summary(String kind, Integer service, Rng r) {
        String svc = service == null ? "" : Catalog.SERVICES.get(service - 1).code();
        String[] hosts = {"api.kremen.example", "kremen.example", "img.kremen.example", "api.svartalfheim.example",
                "video.svartalfheim.example", "api.draupnir.example", "status.hvergelmir.example"};
        return switch (kind) {
            case "dns" -> String.format(Locale.ROOT, new String[]{"Update CNAME for %s", "Lower TTL for %s to 60s",
                    "Restore TTL for %s to 300s", "Add record for %s in the secondary zone", "Move %s to edge pool %d"}[r.nextInt(5)],
                    hosts[r.nextInt(hosts.length)], 1 + r.nextInt(4));
            case "waf_rule" -> String.format(Locale.ROOT, new String[]{"Rate limit /api/search to %d requests per minute per address",
                    "Tune injection rule sensitivity to level %d", "Add bot signature set %d", "Challenge suspicious clients on login, score %d",
                    "Allow monitoring probes from 203.0.113.0/24, rule %d"}[r.nextInt(5)], 60 + 30 * r.nextInt(6));
            case "feature_flag" -> String.format(Locale.ROOT, "%s %s for %d%% of users in %s",
                    r.nextDouble() < 0.7 ? "Enable" : "Disable", FLAGS[r.nextInt(FLAGS.length)], new int[]{1, 5, 10, 25, 50, 100}[r.nextInt(6)], svc);
            case "config" -> String.format(Locale.ROOT, new String[]{"Raise connection pool of %s to %d", "Set cache TTL of %s to %d s",
                    "Change request timeout of %s to %d ms", "Adjust retry budget of %s to %d%%"}[r.nextInt(4)], svc, 10 + r.nextInt(300));
            case "scaling" -> String.format(Locale.ROOT, "Set max instances of %s to %d", svc,
                    Catalog.SERVICES.get(service - 1).maxInst());
            default -> kind;
        };
    }

    // ---------------------------------------------------------------- отказы

    private void faults() {
        RandomStreams.Stream st = rs.stream("change.faults");
        int n = 0;
        // от выкаток
        for (FaultDraft f : deployFaults) {
            Plan.Deploy d = f.deploy();
            Rng r = st.at(1, d.id());
            Catalog.Service s = Catalog.SERVICES.get(d.service() - 1);
            long mitigated = f.mitigated();
            if (d.result().equals("rolled_back")) {
                for (Plan.Deploy x : plan.deploys) {
                    if (x.rollbackOf() != null && x.rollbackOf() == d.id()) {
                        mitigated = Math.max(f.start() + 300, x.finished());
                        break;
                    }
                }
            }
            String title = f.has(Plan.FREEZE) ? "Ошибки оформления заказов после выкатки " + d.version() + " в заморозку"
                    : "Ошибки " + s.code() + " после выкатки " + d.version();
            addFault(++n, f.severity(), s, f.start(), mitigated, f.cause(), d.id(), null, r, "auto", title, f.flags());
        }
        // от изменений
        for (Plan.Change c : plan.changes) {
            if (!"done".equals(c.status()) || c.started() == null) continue;
            Rng r = st.at(2, c.id());
            double p = switch (c.kind()) {
                case "dns" -> 0.04;
                case "config" -> 0.03;
                case "feature_flag" -> 0.012;
                case "maintenance" -> 0.04;
                case "scaling" -> 0.006;
                default -> 0;
            };
            if (r.nextDouble() >= p) continue;
            int sev = r.nextDouble() < 0.07 ? 2 : r.nextDouble() < 0.5 ? 3 : 4;
            Catalog.Service s = c.service() != null ? Catalog.SERVICES.get(c.service() - 1) : serviceAtSite(c.site(), r);
            long start = c.finished() + 60 + r.nextInt(45 * 60);
            String cause = c.kind().equals("dns") ? "dns" : c.kind().equals("maintenance") ? "network" : "config";
            if (c.kind().equals("maintenance") && s.tenant() == Catalog.HVERGELMIR && s.kind().equals("data")) cause = "database";
            String title = switch (c.kind()) {
                case "dns" -> "Ошибки разрешения имён после правки DNS";
                case "maintenance" -> "Деградация после плановых работ на " + w.site(c.site()).code();
                case "feature_flag" -> "Ошибки " + s.code() + " после включения флага";
                default -> "Ошибки " + s.code() + " после правки настроек";
            };
            addFault(++n, sev, s, start, start + duration(sev, r), cause, null, c.id(), r, "auto", title, 0);
        }
        // самопроизвольные: ночью реже
        RandomStreams.Stream sp = rs.stream("change.faults.spontaneous");
        for (int day = 0; day < clock.days; day++) {
            Rng r = sp.at(day);
            int k = r.poisson(1.05);
            for (int i = 0; i < k; i++) {
                long t = clock.from + 86_400L * day + r.nextInt(86_400);
                int h = Clock.mskHour(t);
                if ((h < 7 || h >= 23) && r.nextDouble() < 0.55) continue;
                if (t >= clock.now - 6 * 3600) continue;
                spontaneous(++n, t, r);
            }
        }
        // возмущения без инцидентов
        RandomStreams.Stream bl = rs.stream("change.blips");
        for (int day = 0; day < clock.days; day++) {
            Rng r = bl.at(day);
            int k = r.poisson(4.5);
            for (int i = 0; i < k; i++) {
                long t = clock.from + 86_400L * day + r.nextInt(86_400);
                if (t >= clock.now - 3600) continue;
                Catalog.Service s = Catalog.SERVICES.get(r.nextInt(Catalog.SERVICES.size()));
                plan.blips.add(new Plan.Blip(s.id(), t, t + 120 + r.nextInt(480), 0.02 + 0.2 * r.nextDouble(), 1 + r.nextDouble()));
            }
        }
        Planted.add(this, plan, w, rs, n);
        target60(rs);
    }

    /**
     * Цель генератора — ≈ 60 % SEV1–3 в течение часа после выкатки или изменения задетого сервиса: лишние самопроизвольные
     * SEV3 (или, наоборот, SEV3 от изменений) становятся SEV4 по порядку хеша, пока доля не станет ближайшей к 60 %.
     */
    private void target60(RandomStreams rs) {
        RandomStreams.Stream st = rs.stream("change.faults.target");
        List<Plan.Fault> f = plan.faults;
        int n13 = 0, after = 0;
        boolean[] causal = new boolean[f.size()];
        for (int i = 0; i < f.size(); i++) {
            causal[i] = ChangeModule.afterChange(plan, f.get(i));
            if (f.get(i).severity() <= 3) {
                n13++;
                if (causal[i]) after++;
            }
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < f.size(); i++) order.add(i);
        order.sort(Comparator.comparingLong(i -> st.hash(f.get(i).no())));
        boolean tooFew = after < 0.60 * n13;
        for (int i : order) {
            Plan.Fault x = f.get(i);
            if (Math.abs(after - 0.60 * n13) <= 0.5) break;
            if ((after < 0.60 * n13) != tooFew) break;
            if (x.severity() != 3 || x.flags() != 0 || causal[i] == tooFew) continue;
            f.set(i, new Plan.Fault(x.no(), 4, x.tenant(), x.service(), x.start(), x.mitigated(), x.resolved(), x.cause(),
                    x.deploy(), x.change(), x.impacts(), x.detect(), x.title(), x.flags()));
            n13--;
            if (causal[i]) after--;
        }
    }

    private Catalog.Service serviceAtSite(Integer site, Rng r) {
        Places.Site s = site == null ? null : w.site(site);
        if (s != null && s.pop()) return Catalog.service("cdn-edge");
        String[] at = {"managed-db", "managed-cache", "queue", "object-storage", "edge-gateway", "k8s-control"};
        return Catalog.service(at[r.nextInt(at.length)]);
    }

    /** Сервисы клиента, задетые отказом сервиса {@code s}: он сам и те, кто зовёт его синхронно и без него не может. */
    List<Plan.Impact> impacts(Catalog.Service s, int sev, Rng r, boolean slowOnly) {
        double err = switch (sev) {
            case 1 -> 0.6 + 0.35 * r.nextDouble();
            case 2 -> 0.10 + 0.25 * r.nextDouble();
            case 3 -> 0.03 + 0.08 * r.nextDouble();
            default -> 0.012 + 0.03 * r.nextDouble();
        };
        double lat = 1.3 + (5 - sev) * 0.6 * r.nextDouble();
        List<Plan.Impact> out = new ArrayList<>();
        if (slowOnly) {
            out.add(new Plan.Impact(s.id(), "slow", err * 0.1, lat + 1.5, 0));
        } else {
            out.add(new Plan.Impact(s.id(), sev == 1 ? "down" : "degraded", err, lat, 0));
        }
        // у платформенного сервиса задеты вызывающие одного клиента (отказ — в одной базе, на одной площадке)
        int only = 0;
        if (s.tenant() == Catalog.HVERGELMIR) {
            int[] ts = {Catalog.KREMEN, Catalog.SVARTALFHEIM, Catalog.DRAUPNIR};
            only = ts[r.nextInt(3)];
        }
        for (Catalog.Dep d : Catalog.DEPS) {
            if (d.callee() != s.id() || !d.critical() || !d.mode().equals("sync")) continue;
            Catalog.Service c = Catalog.SERVICES.get(d.caller() - 1);
            if (only != 0 && c.tenant() != Catalog.HVERGELMIR && c.tenant() != only) continue;
            if (out.size() >= 5) break;
            out.add(new Plan.Impact(c.id(), slowOnly ? "slow" : "degraded", (slowOnly ? 0.05 : 0.55) * err, 1 + (lat - 1) * 0.7, 0));
        }
        return out;
    }

    void addFault(int no, int sev, Catalog.Service s, long start, long mitigated, String cause, Integer deploy, Integer change,
                  Rng r, String detect, String title, int flags) {
        if (start >= clock.now - 1800) return;
        if (sev <= 2 && start > clock.now - 3 * 86_400L) sev = 3;
        mitigated = Math.min(mitigated, clock.now - 600);
        if (mitigated <= start + 120) mitigated = start + 120 + r.nextInt(600);
        long resolved = mitigated + 600 + r.nextInt(sev <= 2 ? 7200 : 3600);
        if (resolved >= clock.now) resolved = clock.now - 60;
        int tenant = s.tenant() != Catalog.HVERGELMIR ? s.tenant() : Catalog.HVERGELMIR;
        List<Plan.Impact> imp = impacts(s, sev, r, cause.equals("capacity") || cause.equals("database") && r.nextDouble() < 0.4);
        for (Plan.Impact i : imp) {
            Catalog.Service x = Catalog.SERVICES.get(i.service() - 1);
            if (x.tenant() != Catalog.HVERGELMIR) {
                tenant = x.tenant();
                break;
            }
        }
        plan.faults.add(new Plan.Fault(no, sev, tenant, s.id(), start, mitigated, resolved, cause, deploy, change, imp, detect,
                title, flags));
    }

    private void spontaneous(int no, long t, Rng r) {
        double u = r.nextDouble();
        int sev = r.nextDouble() < 0.06 ? 2 : r.nextDouble() < 0.42 ? 3 : 4;
        Catalog.Service s;
        String cause;
        String title;
        if (u < 0.2) {
            String[] platform = {"managed-db", "managed-db", "managed-cache", "queue", "object-storage"};
            s = Catalog.service(platform[r.nextInt(platform.length)]);
            cause = s.code().equals("managed-db") ? "database" : "dependency";
            title = s.code().equals("managed-db") ? "Медленные запросы управляемой базы" : "Отказ платформенного сервиса " + s.code();
        } else if (u < 0.42) {
            Places.Site site = w.pops.get(r.nextInt(w.pops.size()));
            s = Catalog.service("cdn-edge");
            cause = "network";
            title = "Потери пакетов на точке " + site.code();
            plan.siteEvents.add(new Plan.SiteEvent(site.id(), "degraded", t, t + duration(sev, r), 0.2 + 0.6 * r.nextDouble()));
        } else if (u < 0.58) {
            s = Catalog.SERVICES.get(r.nextInt(Catalog.SERVICES.size()));
            cause = "hardware";
            title = "Отказ узла под " + s.code();
            sev = Math.max(sev, 3);
            List<Fleet.Host> k8s = new ArrayList<>();
            for (Fleet.Host h : w.hosts) if (h.role().equals("k8s") && h.aliveAt(t)) k8s.add(h);
            Fleet.Host h = k8s.get(r.nextInt(k8s.size()));
            plan.hostEvents.add(new Plan.HostEvent(h.id(), "crash", t, t + 1800 + r.nextInt(14_400), 0));
        } else if (u < 0.72) {
            s = productService(r);
            cause = "dependency";
            title = "Ошибки " + s.code() + " из-за внешней зависимости";
        } else if (u < 0.86) {
            int[] tenants = {Catalog.KREMEN, Catalog.SVARTALFHEIM, Catalog.DRAUPNIR};
            int tn = tenants[r.nextInt(3)];
            s = Catalog.service(tn == Catalog.KREMEN ? "kremen-api-gateway" : tn == Catalog.SVARTALFHEIM ? "svart-api-gateway"
                    : "draupnir-api-gateway");
            cause = "capacity";
            title = "Нехватка ёмкости " + s.code() + " на пике";
        } else {
            s = productService(r);
            cause = "unknown";
            title = "Кратковременные ошибки " + s.code();
        }
        addFault(no, sev, s, t, t + duration(sev, r), cause, null, null, r, "auto", title, 0);
    }

    // ---------------------------------------------------------------- для заложенного

    Plan plan() {
        return plan;
    }

    World world() {
        return w;
    }

    NetInputs.Loaded in() {
        return w.in;
    }
}
