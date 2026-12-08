package io.hammerhall.data.net.logs;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.io.TsvIn;
import io.hammerhall.data.net.traffic.Req;
import io.hammerhall.data.net.traffic.TrafficModule;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Самопроверки журналов по записанному файлу: момент строки ≤ {@code received_at} (кроме узла с убежавшими часами);
 * строка {@code access} разбирается ровно в свою строку {@code http_requests}; дубли (тот же узел, файл, смещение) — только
 * у узлов точки без связи; паузы {@code BackOff} — 10·2ⁿ с, не больше 300.
 */
final class Checks {
    private Checks() {
    }

    static final Pattern ACCESS = Pattern.compile("^(\\S+) - - \\[([^\\]]+)\\] \"(\\S+) (\\S+) HTTP/1\\.1\" (\\d+) (\\d+) \"-\" "
            + "\"([^\"]*)\" host=(\\S+) rt=(\\S+) rid=(\\d+)$");
    static final Pattern BACKOFF = Pattern.compile("back-off (\\d+)s restarting");

    static void logs(GenContext ctx, CheckReport report) {
        World w = ctx.get(World.KEY);
        Plan plan = ctx.get(Plan.KEY);
        TrafficModule.Out tr = ctx.get(TrafficModule.OUT);
        Map<Long, Req> access = new HashMap<>();
        for (Req q : tr.access()) access.put(q.key, q);
        int ntpHost = 0;
        long ntpFrom = 0, ntpTo = 0;
        for (Plan.HostEvent e : plan.hostEvents) {
            if (e.kind().equals("ntp")) {
                ntpHost = e.host();
                ntpFrom = e.start();
                ntpTo = e.end() + (long) e.value();
            }
        }
        Set<Integer> darkHosts = new HashSet<>();
        for (var h : w.hosts) if (h.site() == plan.darkSite) darkHosts.add(h.id());
        List<String> late = new ArrayList<>(), parse = new ArrayList<>(), dup = new ArrayList<>(), back = new ArrayList<>(),
                after = new ArrayList<>(), brands = new ArrayList<>();
        long now = w.clock.now;
        long[] n = new long[3];
        Set<String> seen = new HashSet<>();
        // паузы BackOff по поду — в порядке записи в файл (смещение), а не прихода: доставка журналов их переставляет
        Map<String, java.util.TreeMap<Long, Integer>> pauses = new HashMap<>();
        final int nh = ntpHost;
        final long nf = ntpFrom, nt = ntpTo;
        try {
            TsvIn.read(ctx.config().out().resolve("log_lines.tsv.gz"), h -> {
                int ch = h.col("host_id"), cs = h.col("source"), ca = h.col("at"), cr = h.col("received_at"), cf = h.col("file"),
                        co = h.col("file_offset"), crq = h.col("request_id"), cl = h.col("line");
                return r -> {
                    int host = r.getInt(ch);
                    long at = r.getLong(ca), rec = r.getLong(cr);
                    if (at > rec && !(host == nh && at >= nf && at < nt)) late.add("строка узла " + host + " в " + at);
                    String key = host + "|" + r.get(cf) + "|" + r.get(co);
                    if (!seen.add(key) && !darkHosts.contains(host)) dup.add(key);
                    String line = r.get(cl);
                    if (rec >= now) after.add("строка узла " + host + " пришла после «сейчас»");
                    if ((n[2]++ & 15) == 0 || r.get(cs).equals("syslog") && (n[2] & 3) == 0) {
                        String brand = io.hammerhall.data.net.world.Brands.find(line);
                        if (brand != null) brands.add(brand + ": " + line);
                    }
                    if (r.get(cs).equals("access")) {
                        n[0]++;
                        Matcher m = ACCESS.matcher(line);
                        Req q = r.isNull(crq) ? null : access.get(r.getLong(crq));
                        if (!m.matches() || q == null) {
                            parse.add(line);
                            return;
                        }
                        Catalog.Route route = Catalog.ROUTES.get(q.route - 1);
                        String path = q.ref < 0 ? route.path().replace("{id}", "0") : route.path(q.ref);
                        boolean ok = m.group(1).equals(q.addr.text()) && m.group(3).equals(route.method()) && m.group(4).equals(path)
                                && Integer.parseInt(m.group(5)) == q.status && Integer.parseInt(m.group(6)) == q.bytes
                                && m.group(7).equals(q.ua) && m.group(8).equals(route.host()) && Long.parseLong(m.group(10)) == q.key
                                && at == q.at;
                        if (!ok) parse.add(line);
                    }
                    Matcher b = BACKOFF.matcher(line);
                    if (b.find()) {
                        n[1]++;
                        int p = Integer.parseInt(b.group(1));
                        String pod = line.substring(line.indexOf("pod/") + 4, line.indexOf(':', line.indexOf("pod/")));
                        pauses.computeIfAbsent(pod, k -> new java.util.TreeMap<>()).put(r.getLong(co), p);
                    }
                };
            });
        } catch (IOException e) {
            report.fail("журналы: чтение log_lines", e.toString());
            return;
        }
        report.expectNone("момент строки журнала ≤ received_at (кроме узла с убежавшими часами)", late, "строк проверено");
        report.expectNone("строка access разбирается ровно в свою http_requests", parse, n[0] + " строк access");
        report.expectNone("дубли строк (узел, файл, смещение) — только у узлов точки без связи", dup, "уникальных строк " + seen.size());
        pauses.forEach((pod, byOffset) -> {
            Integer prev = null;
            for (int p : byOffset.values()) {
                int want = prev == null ? 10 : Math.min(300, prev * 2);
                if (p != want) back.add(pod + ": " + p + " после " + prev);
                prev = p;
            }
        });
        report.expectNone("паузы BackOff в журнале k8s (по порядку записи в файл) — 10·2ⁿ с, не больше 300", back,
                n[1] + " пауз");
        report.expectNone("журналы: ничего после «сейчас»", after, "строк " + n[2]);
        report.expectNone("журналы: без названий настоящих продуктов и компаний (выборка строк)", brands, "строк " + n[2]);
    }
}
