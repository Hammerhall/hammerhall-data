package io.hammerhall.data.net.response;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.alerts.AlertSink;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.io.TsvIn;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Rules;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Самопроверки ответа: инциденты (порядок моментов, разбор у SEV1–2), вызовы (дежурному команды в этот момент),
 * воспроизведение тревог правилами по минутным рядам в окнах сырья (независимо — по записанным файлам), узоры.
 */
final class Checks {
    private Checks() {
    }

    static void response(GenContext ctx, CheckReport report) {
        World w = ctx.get(World.KEY);
        Plan plan = ctx.get(Plan.KEY);
        ResponseModule.Out out = ctx.get(ResponseModule.OUT);
        Clock clock = w.clock;
        List<String> bad = new ArrayList<>();
        Set<Integer> withItems = new HashSet<>(out.itemIncidents());
        for (ResponseModule.Incident i : out.incidents()) {
            long s = i.fault().start();
            if (!(s <= i.detected() && i.detected() <= i.ack() && i.ack() <= i.mitigated() && i.mitigated() <= i.resolved()))
                bad.add("инцидент " + i.id() + ": моменты не по порядку");
            if (i.resolved() >= clock.now) bad.add("инцидент " + i.id() + " решён после «сейчас»");
            if (i.fault().severity() <= 2 && i.postmortem() == null) bad.add("инцидент " + i.id() + " SEV" + i.fault().severity() + " без разбора");
            if (i.fault().severity() <= 2 && !withItems.contains(i.id())) bad.add("инцидент " + i.id() + " без пунктов разбора");
            if (io.hammerhall.data.net.world.Brands.find(i.fault().title()) != null) bad.add("инцидент " + i.id() + ": название продукта");
            if (i.postmortem() != null && (i.postmortem() < i.resolved() || i.postmortem() >= clock.now)) bad.add("инцидент " + i.id() + ": разбор вне срока");
            if (i.fault().has(Plan.SILENT) && (!i.by().equals("customer") || i.alert() != null || i.detected() - s < 3 * 3600))
                bad.add("тихий отказ " + i.id() + " обнаружен не клиентом или быстро");
        }
        report.expectNone("инциденты: начало ≤ обнаружен ≤ подтверждён ≤ смягчён ≤ решён; у SEV1–2 — разбор; тихий — клиентом",
                bad, out.incidents().size() + " инцидентов");
        List<String> nb = new ArrayList<>();
        int esc = 0;
        for (long[] n : out.notifications()) {
            if (n[3] >= clock.now || n[4] >= clock.now) nb.add("вызов " + n[0] + " после «сейчас»");
            int team = (int) n[6];
            long t = n[3];
            int p = w.onCall(team, "primary", t), sec = w.onCall(team, "secondary", t);
            if (n[2] != p && n[2] != sec) nb.add("вызов " + n[0] + ": не дежурный");
            if (n[4] != 0 && n[4] < t) nb.add("вызов " + n[0] + ": подтверждён раньше отправки");
            if (n[5] == 1) esc++;
        }
        report.expectNone("вызов — дежурному команды в этот момент; подтверждение — после отправки", nb,
                out.notifications().size() + " вызовов, эскалаций " + esc);
        report.expect("заложено: вызов без подтверждения — эскалация на запасного", esc > 0, esc + " эскалаций");
        // узор: шумные правила — Парето (≈ 10 % правил — больше половины срабатываний)
        Map<Integer, Integer> perRule = new HashMap<>();
        for (AlertSink.Alert a : out.alertIds().keySet()) perRule.merge(a.rule(), 1, Integer::sum);
        List<Integer> counts = new ArrayList<>(perRule.values());
        counts.sort(Collections.reverseOrder());
        int top = Math.max(1, (int) Math.round(w.rules.size() * 0.1)), sumTop = 0, sum = 0;
        for (int i = 0; i < counts.size(); i++) {
            sum += counts.get(i);
            if (i < top) sumTop += counts.get(i);
        }
        report.expect("узор: шумные правила — 10 % правил дают больше половины тревог", sumTop * 2 > sum,
                String.format(Locale.ROOT, "%d из %d (%.0f %%)", sumTop, sum, 100.0 * sumTop / Math.max(1, sum)));
        // узор: ночью подтверждают дольше
        List<Long> day = new ArrayList<>(), night = new ArrayList<>();
        for (long[] n : out.notifications()) {
            if (n[4] == 0) continue;
            int h = Clock.mskHour(n[3]);
            (h < 8 || h >= 23 ? night : day).add(n[4] - n[3]);
        }
        day.sort(null);
        night.sort(null);
        long md = day.isEmpty() ? 0 : day.get(day.size() / 2), mn = night.isEmpty() ? 0 : night.get(night.size() / 2);
        report.expect("узор: ночью подтверждают дольше (медиана)", night.isEmpty() || mn > md, "ночью " + mn + " с, днём " + md + " с");
        reproduce(ctx, report, w, out);
    }

    // ---------------------------------------------------------------- тревоги по минутным рядам

    /** Островок условия: правило, сущность, минута загорания, минута погасания (−1 — горит до конца окна). */
    record Fire(int rule, int entity, int start, int end) {
    }

    /**
     * Независимое воспроизведение: условия правил считаются по строкам минутных файлов, загорание — F минут подряд.
     * Сравниваются тревоги, загоревшиеся в общем окне сырья не раньше, чем окно правила (for или окно SLO) целиком в сырье.
     */
    static void reproduce(GenContext ctx, CheckReport report, World w, ResponseModule.Out out) {
        Clock clock = w.clock;
        int raw0 = clock.minute(clock.rawFrom), n = clock.minutes - raw0;
        List<Fire> mine = new ArrayList<>();
        try {
            // сервисы: [req, e5, thr, slow, p99, inst] по минутам окна
            Map<Integer, long[][]> svc = new HashMap<>();
            TsvIn.read(ctx.config().out().resolve("service_metrics_1m.tsv.gz"), h -> {
                int cs = h.col("service_id"), ca = h.col("at"), cr = h.col("requests"), c5 = h.col("errors_5xx"),
                        ct = h.col("throttled"), csl = h.col("slow"), cp = h.col("p99_ms"), ci = h.col("instances");
                return r -> {
                    int m = clock.minute(r.getLong(ca)) - raw0;
                    if (m < 0) return;
                    long[][] a = svc.computeIfAbsent(r.getInt(cs), k -> new long[6][n]);
                    a[0][m] = r.getLong(cr);
                    a[1][m] = r.getLong(c5);
                    a[2][m] = r.getLong(ct);
                    a[3][m] = r.getLong(csl);
                    a[4][m] = r.getLong(cp);
                    a[5][m] = r.getLong(ci);
                };
            });
            for (Rules.Rule rule : w.rules) {
                if (rule.scope().equals("service")) {
                    long[][] a = svc.get(rule.service());
                    if (a == null) continue;
                    Catalog.Service s = Catalog.SERVICES.get(rule.service() - 1);
                    boolean[] c = new boolean[n];
                    for (int m = 0; m < n; m++) {
                        long req = a[0][m];
                        c[m] = switch (rule.metric()) {
                            case "error_ratio" -> req > 0 && a[1][m] * 10_000 > rule.threshold() * req;
                            case "throttled_ratio" -> req > 0 && a[2][m] * 10_000 > rule.threshold() * req;
                            case "p99_ms" -> a[4][m] * 10_000 > rule.threshold();
                            case "instances_ratio" -> a[5][m] * 10_000 > rule.threshold() * s.maxInst();
                            default -> false;
                        };
                    }
                    islands(mine, rule, 0, c, Math.max(1, rule.forMin()), Math.max(1, rule.forMin()));
                } else if (rule.scope().equals("slo")) {
                    Rules.Slo slo = w.slos.get(rule.slo() - 1);
                    long[][] a = svc.get(slo.service());
                    if (a == null) continue;
                    long[] bad = slo.kind().equals("availability") ? a[1] : a[3];
                    long[] pb = new long[n + 1], pt = new long[n + 1];
                    for (int m = 0; m < n; m++) {
                        pb[m + 1] = pb[m] + bad[m];
                        pt[m + 1] = pt[m] + a[0][m];
                    }
                    boolean[] c = new boolean[n];
                    long lim = rule.threshold() * slo.budget();
                    for (int m = rule.longWin() - 1; m < n; m++) {
                        long lb = pb[m + 1] - pb[m + 1 - rule.longWin()], lt = pt[m + 1] - pt[m + 1 - rule.longWin()];
                        long sb = pb[m + 1] - pb[m + 1 - rule.shortWin()], stt = pt[m + 1] - pt[m + 1 - rule.shortWin()];
                        c[m] = lt > 0 && stt > 0 && lb * 100_000_000L > lim * lt && sb * 100_000_000L > lim * stt;
                    }
                    islands(mine, rule, 0, c, Math.max(1, rule.forMin()), rule.longWin() + Math.max(1, rule.forMin()));
                }
            }
            // узлы: замер есть / нет и значения
            Map<Integer, int[][]> host = new HashMap<>();
            TsvIn.read(ctx.config().out().resolve("host_metrics_1m.tsv.gz"), h -> {
                int ch = h.col("host_id"), ca = h.col("at"), cc = h.col("cpu"), cm = h.col("mem"), cd = h.col("disk");
                return r -> {
                    int m = clock.minute(r.getLong(ca)) - raw0;
                    if (m < 0) return;
                    int[][] a = host.computeIfAbsent(r.getInt(ch), k -> {
                        int[][] x = new int[4][n];
                        java.util.Arrays.fill(x[0], 0);
                        return x;
                    });
                    a[0][m] = 1;
                    a[1][m] = tenths(r.get(cc));
                    a[2][m] = tenths(r.get(cm));
                    a[3][m] = tenths(r.get(cd));
                };
            });
            for (var h : w.hosts) {
                if (!w.hostIncluded[h.id()]) continue;
                int[][] a = host.get(h.id());
                if (a == null) a = new int[4][n];
                int alive0 = Math.max(0, clock.minute(h.commissioned()) - raw0);
                int alive1 = h.decommissioned() == null ? n : Math.min(n, clock.minute(h.decommissioned()) - raw0 + 1);
                if (alive1 <= 0 || alive0 >= n) continue;
                for (Rules.Rule rule : w.rules) {
                    if (!rule.scope().equals("host") || !rule.hostRole().equals(h.role())) continue;
                    boolean[] c = new boolean[n];
                    for (int m = Math.max(0, alive0); m < alive1; m++) {
                        boolean present = a[0][m] == 1;
                        c[m] = switch (rule.metric()) {
                            case "samples" -> !present;
                            case "cpu" -> present && (long) a[1][m] * 1000 > rule.threshold();
                            case "mem" -> present && (long) a[2][m] * 1000 > rule.threshold();
                            case "disk" -> present && (long) a[3][m] * 1000 > rule.threshold();
                            default -> false;
                        };
                    }
                    islands(mine, rule, h.id(), c, Math.max(1, rule.forMin()), Math.max(1, rule.forMin()) + Math.max(0, alive0));
                }
            }
            // опрос
            Map<Long, boolean[]> probe = new HashMap<>();
            TsvIn.read(ctx.config().out().resolve("probes.tsv.gz"), h -> {
                int cs = h.col("site_id"), cr = h.col("route_id"), ca = h.col("at"), cres = h.col("result");
                return r -> {
                    int m = clock.minute(r.getLong(ca)) - raw0;
                    if (m < 0) return;
                    probe.computeIfAbsent(r.getLong(cs) * 1000 + r.getLong(cr), k -> new boolean[n])[m] = !r.get(cres).equals("ok");
                };
            });
            for (Rules.Rule rule : w.rules) {
                if (!rule.scope().equals("probe")) continue;
                for (var ps : w.probeSites) {
                    boolean[] c = probe.get((long) ps.id() * 1000 + rule.route());
                    if (c == null) continue;
                    islands(mine, rule, ps.id(), c, Math.max(1, rule.forMin()), Math.max(1, rule.forMin()));
                }
            }
        } catch (IOException e) {
            report.fail("тревоги: чтение минутных рядов", e.toString());
            return;
        }
        // тревоги генератора в том же окне и с тем же прогревом
        Set<String> want = new HashSet<>(), have = new HashSet<>();
        Map<Integer, Integer> warmup = new HashMap<>();
        for (Rules.Rule rule : w.rules) {
            int wu = rule.scope().equals("slo") ? rule.longWin() + Math.max(1, rule.forMin()) : Math.max(1, rule.forMin());
            warmup.put(rule.id(), wu);
        }
        for (Fire f : mine) want.add(f.rule() + "/" + f.entity() + "/" + f.start() + "/" + f.end());
        for (AlertSink.Alert a : out.alertIds().keySet()) {
            Rules.Rule rule = w.rules.get(a.rule() - 1);
            if (rule.scope().equals("certificate")) continue;
            int start = clock.minute(a.started() - 60) - raw0;
            if (start < warmup.get(rule.id()) || start >= n) continue;
            if (rule.scope().equals("host")) {
                if (!w.hostIncluded[a.host()]) continue; // тревоги узлов вне парка профиля — без минутных рядов в выпуске
                var h = w.host(a.host());
                int alive0 = Math.max(0, clock.minute(h.commissioned()) - raw0);
                if (start < alive0 + warmup.get(rule.id())) continue;
            }
            int end = a.ended() == null ? -1 : clock.minute(a.ended() - 60) - raw0;
            if (end >= n) end = -1;
            int entity = rule.scope().equals("host") ? a.host() : rule.scope().equals("probe") ? a.site() : 0;
            have.add(rule.id() + "/" + entity + "/" + start + "/" + end);
        }
        List<String> miss = new ArrayList<>();
        for (String s : want) if (!have.contains(s)) miss.add("нет тревоги " + s);
        for (String s : have) if (!want.contains(s)) miss.add("лишняя тревога " + s);
        Collections.sort(miss);
        report.expectNone("тревоги в окне сырья воспроизводятся правилами по минутным рядам (порог, for, окна SLO)", miss,
                want.size() + " тревог");
    }

    /** Островки условия длиной ≥ F: загорание в минуту {@code start + F − 1}, погасание — первая минута без условия. */
    static void islands(List<Fire> out, Rules.Rule rule, int entity, boolean[] c, int f, int warmup) {
        int run = 0;
        int start = -1;
        for (int m = 0; m < c.length; m++) {
            if (c[m]) {
                run++;
                if (start < 0 && run >= f) start = m;
            } else {
                if (start >= 0 && start >= warmup) out.add(new Fire(rule.id(), entity, start, m));
                run = 0;
                start = -1;
            }
        }
        if (start >= 0 && start >= warmup) out.add(new Fire(rule.id(), entity, start, -1));
    }

    static int tenths(String s) {
        int dot = s.indexOf('.');
        if (dot < 0) return Integer.parseInt(s) * 10;
        return Integer.parseInt(s.substring(0, dot)) * 10 + (s.charAt(dot + 1) - '0');
    }
}
