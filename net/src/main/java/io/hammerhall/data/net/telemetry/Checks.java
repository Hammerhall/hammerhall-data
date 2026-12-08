package io.hammerhall.data.net.telemetry;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.io.TsvIn;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Самопроверки рядов по записанным файлам: минутные ряды узлов, сервисов и опроса сходятся с часовыми — сумма, среднее
 * (до 0,01, половина вверх), максимум — точно, в каждом часе, где есть минуты.
 */
final class Checks {
    private Checks() {
    }

    static void telemetry(GenContext ctx, CheckReport report) {
        try {
            hosts(ctx, report);
            services(ctx, report);
            probes(ctx, report);
        } catch (IOException e) {
            report.fail("ряды: чтение файлов", e.toString());
        }
    }

    /** Ключ часа ряда: сущность и номер часа. */
    static long key(long entity, long at) {
        return (entity << 32) | (at / 3600);
    }

    private static void hosts(GenContext ctx, CheckReport report) throws IOException {
        // [n, sumCpu, maxCpu, sumMem, maxMem, maxDisk, sumIn, sumOut] по часу из минут
        Map<Long, long[]> agg = new HashMap<>();
        TsvIn.read(ctx.config().out().resolve("host_metrics_1m.tsv.gz"), h -> {
            int ch = h.col("host_id"), ca = h.col("at"), cc = h.col("cpu"), cm = h.col("mem"), cd = h.col("disk"),
                    ci = h.col("net_in"), co = h.col("net_out");
            return r -> {
                long[] a = agg.computeIfAbsent(key(r.getLong(ch), r.getLong(ca)), k -> new long[8]);
                int cpu = tenths(r.get(cc)), mem = tenths(r.get(cm)), disk = tenths(r.get(cd));
                a[0]++;
                a[1] += cpu;
                a[2] = Math.max(a[2], cpu);
                a[3] += mem;
                a[4] = Math.max(a[4], mem);
                a[5] = Math.max(a[5], disk);
                a[6] += tenths(r.get(ci));
                a[7] += tenths(r.get(co));
            };
        });
        List<String> bad = new ArrayList<>();
        long[] matched = {0};
        TsvIn.read(ctx.config().out().resolve("host_metrics.tsv.gz"), h -> {
            int ch = h.col("host_id"), ca = h.col("at"), cs = h.col("samples"), cpuA = h.col("cpu_avg"), cpuM = h.col("cpu_max"),
                    memA = h.col("mem_avg"), memM = h.col("mem_max"), dm = h.col("disk_max"), ia = h.col("net_in_avg"),
                    oa = h.col("net_out_avg");
            return r -> {
                long[] a = agg.get(key(r.getLong(ch), r.getLong(ca)));
                if (a == null) return;
                // час целиком в сырье: число минут ряда — samples
                if (a[0] != r.getInt(cs)) return;
                matched[0]++;
                int n = (int) a[0];
                String w = "узел " + r.get(ch) + " час " + r.get(ca);
                if (!TelemetryModule.avg(a[1], n).toPlainString().equals(norm(r.get(cpuA), 2))) bad.add(w + ": cpu_avg");
                if (a[2] != tenths(r.get(cpuM))) bad.add(w + ": cpu_max");
                if (!TelemetryModule.avg(a[3], n).toPlainString().equals(norm(r.get(memA), 2))) bad.add(w + ": mem_avg");
                if (a[4] != tenths(r.get(memM))) bad.add(w + ": mem_max");
                if (a[5] != tenths(r.get(dm))) bad.add(w + ": disk_max");
                if (!TelemetryModule.avg(a[6], n).toPlainString().equals(norm(r.get(ia), 2))) bad.add(w + ": net_in_avg");
                if (!TelemetryModule.avg(a[7], n).toPlainString().equals(norm(r.get(oa), 2))) bad.add(w + ": net_out_avg");
            };
        });
        report.expectNone("минутные ряды узлов сходятся с часовыми: среднее, максимум — точно", bad, matched[0] + " часов");
    }

    private static void services(GenContext ctx, CheckReport report) throws IOException {
        String[] sums = {"requests", "writes", "errors_4xx", "errors_5xx", "throttled", "slow"};
        Map<Long, long[]> agg = new HashMap<>();
        TsvIn.read(ctx.config().out().resolve("service_metrics_1m.tsv.gz"), h -> {
            int cs = h.col("service_id"), ca = h.col("at"), cp = h.col("p99_ms"), ci = h.col("instances");
            int[] c = new int[sums.length];
            for (int i = 0; i < sums.length; i++) c[i] = h.col(sums[i]);
            return r -> {
                long[] a = agg.computeIfAbsent(key(r.getLong(cs), r.getLong(ca)), k -> new long[sums.length + 4]);
                for (int i = 0; i < sums.length; i++) a[i] += r.getLong(c[i]);
                a[sums.length] = Math.max(a[sums.length], r.getLong(cp));
                a[sums.length + 1] += r.getLong(ci);
                a[sums.length + 2] = Math.max(a[sums.length + 2], r.getLong(ci));
                a[sums.length + 3]++;
            };
        });
        List<String> bad = new ArrayList<>();
        long[] matched = {0};
        TsvIn.read(ctx.config().out().resolve("service_metrics.tsv.gz"), h -> {
            int cs = h.col("service_id"), ca = h.col("at"), cp = h.col("p99_max_ms"), cia = h.col("instances_avg"),
                    cim = h.col("instances_max");
            int[] c = new int[sums.length];
            for (int i = 0; i < sums.length; i++) c[i] = h.col(sums[i]);
            return r -> {
                long[] a = agg.get(key(r.getLong(cs), r.getLong(ca)));
                if (a == null || a[sums.length + 3] != 60) return;
                matched[0]++;
                String w = "сервис " + r.get(cs) + " час " + r.get(ca);
                for (int i = 0; i < sums.length; i++) if (a[i] != r.getLong(c[i])) bad.add(w + ": " + sums[i]);
                if (a[sums.length] != r.getLong(cp)) bad.add(w + ": p99_max_ms");
                if (!java.math.BigDecimal.valueOf(a[sums.length + 1]).divide(java.math.BigDecimal.valueOf(60), 2,
                        java.math.RoundingMode.HALF_UP).toPlainString().equals(norm(r.get(cia), 2))) bad.add(w + ": instances_avg");
                if (a[sums.length + 2] != r.getLong(cim)) bad.add(w + ": instances_max");
            };
        });
        report.expectNone("минутные ряды сервисов сходятся с часовыми: суммы, среднее, максимум — точно", bad, matched[0] + " часов");
    }

    private static void probes(GenContext ctx, CheckReport report) throws IOException {
        World w = ctx.get(World.KEY);
        Clock clock = w.clock;
        Map<Long, List<int[]>> agg = new HashMap<>();
        TsvIn.read(ctx.config().out().resolve("probes.tsv.gz"), h -> {
            int cs = h.col("site_id"), cr = h.col("route_id"), ca = h.col("at"), cres = h.col("result"), cl = h.col("latency_ms");
            return r -> {
                long k = key(r.getLong(cs) * 1000 + r.getLong(cr), r.getLong(ca));
                String res = r.get(cres);
                agg.computeIfAbsent(k, x -> new ArrayList<>()).add(new int[]{res.equals("ok") ? 0 : res.equals("error") ? 1 : 2,
                        r.isNull(cl) ? -1 : r.getInt(cl)});
            };
        });
        List<String> bad = new ArrayList<>();
        long[] matched = {0};
        TsvIn.read(ctx.config().out().resolve("probe_hourly.tsv.gz"), h -> {
            int cs = h.col("site_id"), cr = h.col("route_id"), ca = h.col("at"), cc = h.col("checks"), co = h.col("ok"),
                    ce = h.col("errors"), ct = h.col("timeouts"), cp = h.col("latency_p50_ms"), cm = h.col("latency_max_ms");
            return r -> {
                List<int[]> l = agg.get(key(r.getLong(cs) * 1000 + r.getLong(cr), r.getLong(ca)));
                if (l == null || l.size() != r.getInt(cc)) return;
                matched[0]++;
                int ok = 0, er = 0, to = 0;
                List<Integer> lat = new ArrayList<>();
                for (int[] x : l) {
                    if (x[0] == 0) {
                        ok++;
                        lat.add(x[1]);
                    } else if (x[0] == 1) er++;
                    else to++;
                }
                lat.sort(null);
                String w2 = "опрос " + r.get(cs) + "/" + r.get(cr) + " час " + r.get(ca);
                if (ok != r.getInt(co) || er != r.getInt(ce) || to != r.getInt(ct)) bad.add(w2 + ": счётчики");
                if (!lat.isEmpty() && (lat.get((lat.size() - 1) / 2) != r.getInt(cp) || lat.getLast() != r.getInt(cm))) bad.add(w2 + ": задержка");
            };
        });
        report.expectNone("минутный опрос сходится с часовым: счётчики, медиана и максимум задержки — точно", bad,
                matched[0] + " часов");

    }

    /** «12.3» → 123; «12» → 120. */
    static int tenths(String s) {
        int dot = s.indexOf('.');
        if (dot < 0) return Integer.parseInt(s) * 10;
        return Integer.parseInt(s.substring(0, dot)) * 10 + (s.charAt(dot + 1) - '0') * (s.startsWith("-") ? -1 : 1);
    }

    /** Число из TSV (без хвостовых нулей) → с {@code scale} знаками. */
    static String norm(String s, int scale) {
        return new java.math.BigDecimal(s).setScale(scale, java.math.RoundingMode.UNNECESSARY).toPlainString();
    }
}
