package io.hammerhall.data.net.video;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.traffic.Video;
import io.hammerhall.data.net.world.Places;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Модуль {@code video}: сессии просмотра на точках CDN (каждый просмотр Movie — удачная сессия с {@code view_id};
 * неудачные и брошенные старты, превью — без него), трасса сегментов одной точки за последние сутки и сводка точек по
 * часам (все зрители входов, с фоном прочих клиентов провайдера). Дальние зрители — дольше старт и больше остановок, у
 * недосмотренных остановок больше, премьера — почти вся из кэша благодаря ночной заливке.
 */
public final class VideoModule implements Module {
    /** Суток трассы точки до «сейчас». */
    public static final int TRACE_DAYS = 7;
    /** Битрейт качества, кбит/с: SD, HD, FHD, UHD. */
    static final int[] LADDER = {1_600, 3_500, 6_200, 15_500};
    public static final Key<Integer> TRACE_SITE = Key.of("net.video.trace_site");

    @Override
    public String name() {
        return "video";
    }

    @Override
    public List<String> requires() {
        return List.of("world", "change", "traffic");
    }

    @Override
    public List<String> tables() {
        return List.of("playback_sessions", "cdn_trace", "pop_metrics");
    }

    /** Премьера (released_at серии), если просмотр — в 3 сутки после неё. */
    static Map<Long, Long> premieres(NetInputs.Loaded in) {
        Map<Long, Long> m = new HashMap<>();
        for (int[] e : in.episodes) m.put(((long) e[0] << 16) | e[1], (long) e[2]);
        return m;
    }

    /** Вечера «шумного соседа»: точка, начало, конец (фон прочих клиентов вытесняет кэш). */
    static List<long[]> noisy(World w, RandomStreams rs) {
        RandomStreams.Stream st = rs.stream("video.noisy");
        List<long[]> out = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            Rng r = st.at(i);
            Places.Site p = w.pops.get(r.nextInt(Math.min(12, w.pops.size())));
            long day = w.clock.from + 86_400L * (30 + r.nextInt(Math.max(1, w.clock.days - 40)));
            long start = day + 3600L * (16 + r.nextInt(3));
            out.add(new long[]{p.id(), start, start + 3600L * (2 + r.nextInt(3))});
        }
        return out;
    }

    static boolean in(List<long[]> windows, int site, long t) {
        for (long[] x : windows) if (x[0] == site && t >= x[1] && t < x[2]) return true;
        return false;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(World.KEY);
        Plan plan = ctx.get(Plan.KEY);
        Clock clock = w.clock;
        NetInputs.Loaded in = w.in;
        List<Video.Session> ss = new ArrayList<>(ctx.get(Video.SESSIONS));
        ss.sort(Comparator.comparingLong(Video.Session::started).thenComparingLong(Video.Session::key));
        List<long[]> noisy = noisy(w, ctx.streams());
        Map<Long, Long> prem = premieres(in);
        RandomStreams.Stream st = ctx.stream("video.sessions");
        Map<Integer, List<Plan.SiteEvent>> degradedBySite = new HashMap<>();
        for (Plan.SiteEvent e : plan.siteEvents) if (e.kind().equals("degraded")) degradedBySite.computeIfAbsent(e.site(), k -> new ArrayList<>()).add(e);

        // точка трассы: ожидаемый объём сегментов просмотров за окно трассы ближе всего к 3 млн (по полным входам)
        long traceFrom = clock.now - TRACE_DAYS * 86_400L;
        Map<Integer, Long> segs = new HashMap<>();
        for (int i = 0; i < in.views; i++) {
            if (in.viewStart[i] < traceFrom || in.viewStart[i] >= clock.now) continue;
            Places.Site p = w.pop(cityOf(in, i), in.viewStart[i]);
            segs.merge(p.id(), (long) Math.max(1, in.viewMin[i]) * 10, Long::sum);
        }
        int traceSite = w.pops.getFirst().id();
        long best = Long.MAX_VALUE;
        for (Places.Site p : w.pops) {
            long v = Math.abs(segs.getOrDefault(p.id(), 0L) - 3_000_000L);
            if (v < best) {
                best = v;
                traceSite = p.id();
            }
        }
        ctx.put(TRACE_SITE, traceSite);

        // кэш точки трассы — по всем просмотрам входов (одинаков во всех профилях)
        TraceCache cache = TraceCache.build(w, traceSite, traceFrom, prem, ctx.stream("video.trace"));

        TableSink ps = ctx.streamSink("playback_sessions");
        TableSink tr = ctx.streamSink("cdn_trace");
        List<long[]> traceRows = new ArrayList<>();
        long id = 0;
        StringBuilder ip = new StringBuilder();
        long stalls = 0, far = 0, farStalls = 0, nearN = 0, nearStalls = 0;
        for (Video.Session s : ss) {
            id++;
            Rng r = st.at(s.key());
            Places.Site site = w.site(s.site());
            NetInputs.City c = in.cities.get(s.city());
            double km = c == null ? 0 : GeoMath.haversineKm(c.lat(), c.lon(), site.lat(), site.lon());
            boolean nz = in(noisy, site.id(), s.started());
            boolean degraded = false;
            for (Plan.SiteEvent e : degradedBySite.getOrDefault(site.id(), List.of())) {
                if (s.started() >= e.start() && s.started() < e.end()) degraded = true;
            }
            boolean failed = s.kind().equals("failed");
            Integer startup = failed ? null : (int) Math.round(r.logNormal(650 + 0.35 * km, 0.45) * (degraded ? 2.6 : 1) * (nz ? 1.4 : 1));
            int q = s.quality();
            Integer kbps = q < 0 || failed ? null : (int) Math.round(LADDER[q] * (0.74 + 0.2 * r.nextDouble()) * (1 - Math.min(0.25, km / 8000)));
            int seconds = failed ? 0 : s.seconds();
            int segments = (seconds + 5) / 6;
            long bytes = kbps == null ? 0 : (long) kbps * 125L * seconds;
            double lambda = seconds / 60.0 * 0.006 * (1 + km / 1200) * (s.completed() || !s.kind().equals("view") ? 1 : 2.6)
                    * (degraded ? 6 : 1) * (nz ? 2.5 : 1);
            int stall = failed ? 0 : r.poisson(lambda);
            int stallMs = 0;
            for (int k = 0; k < stall; k++) stallMs += (int) Math.min(30_000, Math.round(r.logNormal(1400, 0.7)));
            Long pr = s.episode() > 0 ? prem.get((s.title() << 16) | s.episode()) : null;
            boolean premiere = pr != null && s.started() - pr < 3 * 86_400L && s.started() >= pr;
            BigDecimal hit = null;
            if (!failed && segments > 0) {
                double h = premiere ? 0.993 : s.kind().equals("preview") ? 0.97 : 0.86 + 0.1 * r.nextDouble();
                if (!site.country().equals("RUS")) h -= 0.05;
                if (nz) h -= 0.12;
                hit = BigDecimal.valueOf(Math.max(0, Math.min(1, h))).setScale(4, RoundingMode.HALF_UP);
            }
            ip.setLength(0);
            s.addr().append(ip);
            ps.add(id, s.viewId() == 0 ? null : s.viewId(), s.kind(), site.id(), s.started(), ip.toString(), s.ua(), startup,
                    q < 0 || failed ? null : NetInputs.QUALITIES[q], kbps, bytes, segments, (short) stall, stallMs, hit, s.error());
            stalls += stall;
            if (s.kind().equals("view")) {
                if (km > 1500) {
                    far++;
                    farStalls += stall;
                } else {
                    nearN++;
                    nearStalls += stall;
                }
            }
            if (site.id() == traceSite && s.started() >= traceFrom && !failed && segments > 0) {
                cache.trace(s, id, traceRows);
            }
        }
        ctx.close("playback_sessions");
        traceRows.sort(Comparator.comparingLong((long[] x) -> x[0]).thenComparingLong(x -> x[1]).thenComparingLong(x -> x[7]));
        long tid = 0;
        for (long[] x : traceRows) {
            if (x[0] >= clock.now) continue;
            tr.add(++tid, x[0], (short) x[1], x[2], cache.object(x), NetInputs.QUALITIES[(int) x[4]], (int) x[5], (int) x[6],
                    x[8] == 1 ? "hit" : "miss");
        }
        ctx.close("cdn_trace");
        ctx.log(String.format(Locale.ROOT, "видео: сессий %,d, трасса %s — строк %,d; остановок на просмотр: дальние %.3f, ближние %.3f",
                id, w.site(traceSite).code(), tid, far == 0 ? 0 : farStalls / (double) far, nearN == 0 ? 0 : nearStalls / (double) nearN));
        ctx.put(STATS, new double[]{far == 0 ? 0 : farStalls / (double) far, nearN == 0 ? 0 : nearStalls / (double) nearN});

        PopMetrics.write(ctx, w, plan, noisy, prem);
    }

    public static final Key<double[]> STATS = Key.of("net.video.stats");

    static long cityOf(NetInputs.Loaded in, int view) {
        int u = in.viewUser[view];
        long c = u < in.userCity.length ? in.userCity[u] : 0;
        return c == 0 ? in.airportCity.get("SVO") : c;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        World w = ctx.get(World.KEY);
        double[] s = ctx.get(STATS);
        report.expect("узор: у дальних зрителей (> 1 500 км до точки) остановок больше", s[0] > s[1],
                String.format(Locale.ROOT, "%.3f против %.3f на просмотр", s[0], s[1]));
        // каждый просмотр человека профиля — ровно одна удачная сессия на точке (по записанному файлу)
        List<String> bad = new ArrayList<>();
        try {
            Map<Long, Integer> seen = new HashMap<>();
            io.hammerhall.data.net.io.TsvIn.read(ctx.config().out().resolve("playback_sessions.tsv.gz"), h -> {
                int cv = h.col("view_id"), ck = h.col("kind");
                return row -> {
                    if (!row.isNull(cv) && row.get(ck).equals("view")) seen.merge(row.getLong(cv), 1, Integer::sum);
                };
            });
            int n = 0;
            for (int i = 0; i < w.in.views; i++) {
                if (w.in.viewStart[i] >= w.clock.now || !w.person(World.MOVIE | w.in.viewUser[i])) continue;
                n++;
                Integer c = seen.get((long) w.in.viewId[i]);
                if (c == null || c != 1) bad.add("просмотр " + w.in.viewId[i] + ": сессий " + c);
            }
            if (seen.size() != n) bad.add("сессий с view_id " + seen.size() + ", а просмотров " + n);
            report.expectNone("каждый просмотр человека профиля — ровно одна удачная сессия на точке", bad, n + " просмотров");
        } catch (IOException e) {
            report.fail("видео: чтение playback_sessions", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("playback_sessions", "kind", "failed"), Aggregate.sum("playback_sessions", "stalls"),
                Aggregate.countEq("cdn_trace", "cache", "hit"), Aggregate.sum("pop_metrics", "fill_gb"));
    }

    // ---------------------------------------------------------------- кэш точки трассы

    /**
     * Кэш точки трассы: LRU по байтам (четверть уникальных байт окна) над сегментами всех просмотров точки за окно — из
     * входов, одинаково во всех профилях; премьеры окна залиты заранее. У просмотра итог сегмента — из прогона; у
     * превью и брошенных стартов — попадание, если объект уже запрашивали.
     */
    static final class TraceCache {
        private final RandomStreams.Stream st;
        private final java.util.BitSet result = new java.util.BitSet();
        private final Map<Integer, Integer> base = new HashMap<>();
        private final Map<Long, Long> firstSeen = new HashMap<>();

        private TraceCache(RandomStreams.Stream st) {
            this.st = st;
        }

        /** Ключ объекта кэша: фильм или серия, качество, сегмент — одним числом. */
        static long key(long title, int episode, int quality, int segment) {
            return (title << 28) | ((long) Math.max(0, episode) << 18) | ((long) quality << 16) | (segment & 0xffff);
        }

        /** Сегменты сессии: [момент, мс, сессия, объект, качество, сегмент, байт, порядок, кэш]. */
        void trace(Video.Session s, long sessionId, List<long[]> out) {
            int segments = (s.seconds() + 5) / 6;
            Rng r = st.at(s.key(), 1);
            int top = Math.max(0, s.quality());
            Integer b = s.kind().equals("view") ? base.get(s.viewIndex()) : null;
            for (int k = 0; k < segments; k++) {
                int q = k < 3 ? Math.max(0, top - 1) : top;
                long at = s.started() + (k < 3 ? 0 : 6L * (k - 2)) + (k < 3 ? 0 : r.nextInt(3) - 1);
                int ms = r.nextInt(1000);
                boolean h;
                if (b != null) h = result.get(b + k);
                else {
                    Long f = firstSeen.get(key(s.title(), s.episode(), q, k));
                    h = f != null && f < at;
                }
                out.add(new long[]{at, ms, sessionId, (s.title() << 16) | Math.max(0, s.episode()), q, k, LADDER[q] * 125L * 6,
                        s.key() * 4096 + k, h ? 1 : 0});
            }
        }

        String object(long[] x) {
            long title = x[3] >>> 16;
            int ep = (int) (x[3] & 0xffff);
            return ep > 0 ? "o" + title + "e" + ep : "m" + title;
        }

        static TraceCache build(World w, int site, long from, Map<Long, Long> prem, RandomStreams.Stream st) {
            NetInputs.Loaded in = w.in;
            TraceCache c = new TraceCache(st);
            List<long[]> reqs = new ArrayList<>();
            int offset = 0;
            for (int i = 0; i < in.views; i++) {
                long s0 = in.viewStart[i];
                if (s0 < from || s0 >= w.clock.now) continue;
                if (w.pop(cityOf(in, i), s0).id() != site) continue;
                long title = in.viewMovie[i] != 0 ? in.viewMovie[i] : in.viewOriginal[i];
                int ep = in.viewMovie[i] != 0 ? 0 : in.viewEpisode[i];
                int top = in.viewQuality[i];
                int segments = (60 * in.viewMin[i] + 5) / 6;
                c.base.put(i, offset);
                for (int k = 0; k < segments; k++) {
                    int q = k < 3 ? Math.max(0, top - 1) : top;
                    long at = s0 + (k < 3 ? 0 : 6L * (k - 2));
                    reqs.add(new long[]{at, key(title, ep, q, k), LADDER[q] * 125L * 6, offset + k});
                }
                offset += segments;
            }
            reqs.sort(Comparator.comparingLong((long[] x) -> x[0]).thenComparingLong(x -> x[1]));
            Map<Long, Long> unique = new HashMap<>();
            for (long[] x : reqs) unique.putIfAbsent(x[1], x[2]);
            long total = 0;
            for (long b : unique.values()) total += b;
            long cap = Math.max(1, total / 4);
            LinkedHashMap<Long, Long> lru = new LinkedHashMap<>(1 << 16, 0.75f, true);
            long used = 0;
            // ночная заливка премьер окна — в кэше заранее
            List<Long> sorted = new ArrayList<>(unique.keySet());
            sorted.sort(null);
            for (long k : sorted) {
                long title = k >>> 28;
                int ep = (int) ((k >>> 18) & 1023);
                Long rel = ep == 0 ? null : prem.get((title << 16) | ep);
                if (rel == null || rel < from || rel >= w.clock.now) continue;
                lru.put(k, unique.get(k));
                used += unique.get(k);
                c.firstSeen.putIfAbsent(k, rel - 86_400L);
            }
            for (long[] x : reqs) {
                long k = x[1];
                boolean h = lru.get(k) != null;
                c.firstSeen.putIfAbsent(k, x[0]);
                if (h) c.result.set((int) x[3]);
                else {
                    lru.put(k, x[2]);
                    used += x[2];
                    var it = lru.entrySet().iterator();
                    while (used > cap && it.hasNext()) {
                        used -= it.next().getValue();
                        it.remove();
                    }
                }
            }
            return c;
        }
    }
}
