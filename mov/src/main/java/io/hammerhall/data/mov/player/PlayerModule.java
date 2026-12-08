package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.mov.source.WorldCities;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.nulls;
import static io.hammerhall.data.core.check.Aggregate.sum;

/**
 * Модуль {@code player} — плеер «Свартальвхейма»: 7 таблиц {@link PlayerSchema}. Идёт последним, после {@code site}: вход
 * — опубликованные таблицы прогона из папки выпуска ({@link Published}: пользователи, устройства, просмотры, подписки,
 * покупки, каталог, фильмы и своё кино), города World и аэропорты (входы набора) — только чтение; прежние таблицы и
 * модели не трогает. Случайность — только потоки {@code player.*} под опубликованные id (просмотр, устройство,
 * пользователь, версия); id — только своих таблиц.
 *
 * <p>Порядок: версии ({@link Versions}), лестница ({@link Renditions}), точки ({@link Edges}) → версии на устройствах
 * ({@link Installs}) → каждый просмотр по порядку — сессия плеера ({@link Timeline}) и неудачные попытки перед ним (отказ
 * старта, уход до первого кадра; только при доступе к фильму, на живом устройстве, между сессиями устройства) → след
 * заложенного не меньше {@link #MIN_TRACE} в каждом профиле → сессии по началу → запись: сессия, её события и отсчёты
 * (раз в {@link #HEARTBEAT_MS} мс игры) потоком. Самопроверка — {@link PlayerAudit} по записанным таблицам.
 */
public final class PlayerModule implements Module {
    public static final String NAME = "player";
    public static final Key<Stats> STATS = Key.of("mov.player");
    static final long HEARTBEAT_MS = 60_000L;
    static final int MIN_TRACE = 3;

    // доли и множители неудач (§2 спецификации, калибровка — по full)
    static final double FAIL_BASE = 0.015, ABANDON_BASE = 0.075;
    static final double[] PLAT_FAIL = {1.1, 0.8, 1.2, 0.9, 0.8, 1.4, 1.4, 1.0};
    static final double[] NET_FAIL = {1.0, 1.6, 0.8};
    static final double OUTAGE_FAIL = 0.6, WEB_LICENSE_FAIL = 0.35, BAD_TV_FAIL = 5, BAD_TV_DECODER = 8;
    static final double[] NET_LOST = {0.012, 0.05, 0.006};
    static final double DECODER_LOST = 0.015;
    static final double SHARING = 0.004, SKEW = 0.008;
    static final double OFFLINE = 0.009, GAP = 0.06, COPY = 0.003, COPY_CELLULAR = 0.008;
    static final long CHAIN_GAP_S = 20 * 60, TV_QUIET_MS = 90 * 60_000L;

    private final Function<GenContext, WorldCities> world;
    private final Function<GenContext, Path> airports;
    private PlayerAudit.Inputs auditIn;

    /**
     * @param world    города World прогона (координаты; {@code null} — нет)
     * @param airports файл аэропортов авиа прогона ({@code null} — нет)
     */
    public PlayerModule(Function<GenContext, WorldCities> world, Function<GenContext, Path> airports) {
        this.world = world;
        this.airports = airports;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("site");
    }

    @Override
    public List<String> tables() {
        return PlayerSchema.TABLES;
    }

    /** Итоги прогона — для журнала, манифеста и тестов. */
    public record Stats(Map<String, Long> rows, long played, long failed, long abandoned, long heartbeats, long late,
                        long copies, double stallRatio) {
    }

    /** Поле манифеста; {@code null} — модуль не шёл. */
    public static Map<String, Object> manifest(GenContext ctx) {
        if (!ctx.has(STATS)) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", "synthetic player telemetry of every view: sessions, events, heartbeats; app versions, CDN edges");
        m.put("heartbeat_every_s", HEARTBEAT_MS / 1000);
        m.put("cdn_edges", (long) (Edges.RUS_EDGES + Edges.FOREIGN_EDGES));
        return m;
    }

    // ================================================================ модель прогона

    Published p;
    Geo geo;
    Edges edges;
    List<Versions.V> versions;
    Installs installs;
    RandomStreams st;
    long cutoffMs, w0Ms;
    int badTv = -1, badWeb = -1;
    long[] webOut;
    // устройство
    int[] dCity;
    boolean[] dHevc, dHdr;
    long[] dSkew;
    byte[] dNet;
    // просмотр
    int[] vNext, vPrev, vSame;
    long[] vT0, vEnd;
    int[] vStartIn, vStartOut, vEndPos;
    byte[] vPrompt, vNetwork;
    short[] vEdge, vVer;
    boolean[] vTransit;
    // попытки
    int na;
    long[] aStart;
    int[] aWait, aView, aStartPos;
    byte[] aCode, aK, aNet, aTrace;
    short[] aEdge, aVer;
    // заложенное
    final Map<String, Long> traces = new LinkedHashMap<>();

    static final byte T_NONE = 0, T_EDGE = 1, T_WEB = 2, T_TV = 3;

    @Override
    public void generate(GenContext ctx) throws IOException {
        long t0 = System.nanoTime();
        st = ctx.streams();
        p = Published.read(ctx.config().out());
        cutoffMs = Math.min(ctx.period().nowEpoch(), ctx.period().endEpochExclusive()) * 1000L;
        w0Ms = ctx.period().startEpoch() * 1000L;
        WorldCities w = world.apply(ctx);
        Path ap = airports.apply(ctx);
        geo = Geo.of(w, ap);
        edges = new Edges(geo, st);
        versions = new ArrayList<>();
        for (Versions.V v : Versions.build(st)) if (v.released() < cutoffMs) versions.add(v);
        for (int i = 0; i < versions.size(); i++) {
            Versions.V v = versions.get(i);
            if (v.platform() == Versions.ANDROID_TV && v.train() == Versions.BAD_TV_TRAIN && v.patch() == 0) badTv = i;
            if (v.platform() == Versions.WEB && v.train() == Versions.BAD_WEB_TRAIN && v.patch() == 0) badWeb = i;
        }
        webOut = Versions.webLicenseOutage();
        devices(ctx);
        installs = new Installs(versions);
        installs.build(p, st, cutoffMs, new long[p.nd][]);
        long t1 = System.nanoTime();
        plan(ctx);
        fills(ctx);
        long t2 = System.nanoTime();
        // версии сайта: строка — в начале первой сессии на новой версии
        long[][] web = webRows();
        installs.build(p, st, cutoffMs, web);
        Map<String, Long> rows = new LinkedHashMap<>();
        writeReference(ctx, rows);
        long[] totals = writeSessions(ctx, rows);
        long t3 = System.nanoTime();
        Stats s = new Stats(rows, p.nv, totals[0], totals[1], totals[2], totals[3], totals[4],
                totals[5] / Math.max(1.0, totals[5] + totals[6]));
        ctx.put(STATS, s);
        for (Map.Entry<String, Long> e : traces.entrySet()) ctx.log("player: заложено " + e.getKey() + " — " + e.getValue());
        ctx.log(String.format(Locale.ROOT, "player: просмотров %,d, отказов старта %,d (%.2f %%), уходов до кадра %,d (%.2f %%); "
                        + "отсчётов %,d (поздних %.2f %%, копий %.2f %%), остановки %.3f %% времени игры",
                p.nv, totals[0], 100.0 * totals[0] / (p.nv + totals[0] + totals[1]), totals[1],
                100.0 * totals[1] / (p.nv + totals[0] + totals[1]), totals[2], 100.0 * totals[3] / Math.max(1, totals[2]),
                100.0 * totals[4] / Math.max(1, totals[2]), 100 * s.stallRatio()));
        ctx.log(String.format(Locale.ROOT, "player: модели %.1f с, план сессий %.1f с, запись %.1f с", (t1 - t0) / 1e9,
                (t2 - t1) / 1e9, (t3 - t2) / 1e9));
        int located = 0;
        for (int i = 0; i < geo.size(); i++) if (geo.coords(geo.city[i]) != null) located++;
        auditIn = new PlayerAudit.Inputs(cutoffMs, w0Ms, ctx.profile(), Versions.msk(Edges.DOWN_FROM), Versions.msk(Edges.DOWN_TO),
                webOut, located >= 0.9 * geo.size());
        // модели прогона больше не нужны
        p = null;
        installs = null;
    }

    // ---------------------------------------------------------------- устройства

    private void devices(GenContext ctx) {
        RandomStreams.Stream dev = st.stream("player.device"), share = st.stream("player.sharing");
        dCity = new int[p.nd];
        dHevc = new boolean[p.nd];
        dHdr = new boolean[p.nd];
        dSkew = new long[p.nd];
        dNet = new byte[p.nd];
        for (int d = 0; d < p.nd; d++) {
            Rng r = dev.at(d + 1);
            int k = p.dKind[d], pl = p.dPlatform[d];
            double h = r.nextDouble(), hd = r.nextDouble(), sk = r.nextDouble(), net = r.nextDouble();
            dHevc[d] = k == Published.TV || k == Published.BOX || pl == Versions.IOS || (pl == Versions.ANDROID && h < 0.55);
            dHdr[d] = (k == Published.TV && hd < 0.6) || (k == Published.BOX && hd < 0.45);
            if (k == Published.TV && sk < SKEW) {
                long mag = (long) Math.min(3 * 86_400_000.0, r.logNormal(40 * 60_000.0, 1.5));
                dSkew[d] = r.chance(0.7) ? mag : -mag;
                ctx.planted().add("tv_clock_skew", d + 1);
            }
            dNet[d] = switch (k) {
                case Published.TV -> (byte) (net < 0.35 ? 2 : 0);
                case Published.BOX -> (byte) (net < 0.55 ? 2 : 0);
                case Published.BROWSER -> (byte) (net < 0.40 ? 2 : 0);
                default -> -1;
            };
            dCity[d] = geo.indexOf(p.uCity[p.dUser[d] - 1]);
        }
        // чужой вход: у части подписчиков второе устройство смотрит из другого города (своя точка)
        int[][] byUser = p.devicesByUser();
        for (int u = 0; u < p.nu; u++) {
            if (byUser[u].length < 2 || p.subscriptions(u) == 0) continue;
            Rng r = share.at(u + 1);
            if (!r.chance(SHARING)) continue;
            int own = geo.indexOf(p.uCity[u]);
            int cc = own >= 0 ? geo.country[own] : 0;
            double tot = 0;
            for (int i = 0; i < geo.size(); i++) if (geo.country[i] == cc && i != own) tot += geo.population[i];
            double x = r.nextDouble() * tot;
            int pick = -1;
            for (int i = 0; i < geo.size() && pick < 0; i++) {
                if (geo.country[i] != cc || i == own) continue;
                x -= geo.population[i];
                if (x < 0) pick = i;
            }
            if (pick < 0) continue;
            dCity[byUser[u][1]] = pick;
            ctx.planted().add("account_sharing", u + 1);
        }
    }

    // ---------------------------------------------------------------- план сессий

    /** Сессия просмотра: вход хода — из опубликованного и сохранённого (начальная позиция, «вы ещё смотрите?»). */
    private Timeline.In input(int v, Rng r) {
        Timeline.In in = new Timeline.In();
        int d = p.vDev[v] - 1, u = p.vUser[v] - 1;
        in.t0 = p.vAt[v] * 1000L + r.nextInt(1000);
        in.cutoff = cutoffMs;
        in.watched = p.vWatched[v];
        in.completed = p.vDone[v];
        in.runtimeMs = p.vRuntime[v] * 1000;
        in.series = p.vSeries[v];
        in.free = p.vSource[v] == 3;
        in.platform = p.dPlatform[d];
        in.kind = p.dKind[d];
        in.transit = vTransit[v];
        long dl = cutoffMs;
        if (vNext[v] >= 0) dl = Math.min(dl, p.vAt[vNext[v]] * 1000L);
        if (p.uDel[u] != Published.NEVER) dl = Math.min(dl, p.uDel[u] * 1000L);
        in.deadline = dl;
        // сеть
        int net = dNet[d];
        double x = r.nextDouble();
        if (net < 0) {
            ZonedDateTime z = Instant.ofEpochMilli(in.t0).atZone(dCity[d] >= 0 ? geo.zone[dCity[d]] : java.time.ZoneOffset.ofHours(3));
            boolean day = z.getDayOfWeek().getValue() <= 5 && z.getHour() >= 7 && z.getHour() < 19;
            double cell = p.dKind[d] == Published.TABLET ? 0.08 : day ? 0.42 : 0.18;
            net = x < cell ? 1 : 0;
        }
        in.network = net;
        // качество
        int q = p.vQuality[v];
        boolean hevc = q >= 1 && (dHevc[d] || q == 3);
        boolean hdr = q == 3 && dHdr[d] && p.vYear[v] >= 2014;
        in.top = Renditions.top(q, hevc, hdr);
        double bw = switch (net) {
            case 1 -> r.logNormal(8_000, 0.8);
            case 2 -> r.logNormal(50_000, 0.5);
            default -> r.logNormal(22_000, 0.7);
        };
        in.bandwidth = Math.max(bw, Renditions.KBPS[in.top] * 1.3 * r.uniform(1, 1.3));
        // точка
        int e = edges.nearest(dCity[d], in.t0, false);
        boolean fallback = false;
        if (edges.isDown(e, in.t0)) {
            e = edges.nearest(dCity[d], in.t0, true);
            fallback = true;
        } else if (e == edges.down && in.t0 < edges.downFrom && in.t0 + in.watched * 60_000L + 60_000 > edges.downFrom) {
            in.outageAt = edges.downFrom;
        }
        double km = edges.km(dCity[d], e);
        in.startupFactor = (1 + km / 4000) * (fallback ? 2.4 : 1);
        in.stallFactor = (1 + km / 6000) * (fallback ? 4 : 1);
        vEdge[v] = (short) e;
        // версия
        int ver = in.platform == Versions.WEB ? installs.web(in.t0) : installs.versionAt(d, in.t0);
        if (ver < 0) throw new IllegalStateException("просмотр " + (v + 1) + ": на устройстве " + (d + 1) + " нет версии в " + in.t0);
        vVer[v] = (short) ver;
        in.decoderBug = ver == badTv && hevc && q >= 2;
        double dec = DECODER_LOST * (in.decoderBug ? BAD_TV_DECODER : 1), lost = NET_LOST[net];
        in.fatalError = dec + lost;
        in.fatalCode = r.nextDouble() * (dec + lost) < dec ? Timeline.E_DECODER : Timeline.E_NETWORK;
        in.startPos = vStartIn[v];
        in.prompt = vPrompt[v];
        in.nextEpisode = vNext[v] >= 0 && next(v, vNext[v]);
        vNetwork[v] = (byte) net;
        return in;
    }

    /** {@code b} — следующая серия того же сериала сразу после {@code a} (до 20 мин после конца игры). */
    private boolean next(int a, int b) {
        return p.vOrig[a] > 0 && p.vOrig[b] == p.vOrig[a] && p.vEp[a] > 0 && p.vEp[b] == p.vEp[a] + 1
                && p.vAt[b] - (p.vAt[a] + 60L * p.vWatched[a]) <= CHAIN_GAP_S;
    }

    private Rng sessionRng(int v) {
        return st.stream("player.session").at(v + 1, 0);
    }

    private void plan(GenContext ctx) {
        int nv = p.nv;
        vNext = new int[nv];
        vPrev = new int[nv];
        vSame = new int[nv];
        vT0 = new long[nv];
        vEnd = new long[nv];
        vStartIn = new int[nv];
        vStartOut = new int[nv];
        vEndPos = new int[nv];
        vPrompt = new byte[nv];
        vNetwork = new byte[nv];
        vEdge = new short[nv];
        vVer = new short[nv];
        vTransit = new boolean[nv];
        int[] lastOnDev = new int[p.nd];
        Arrays.fill(lastOnDev, -1);
        Map<Long, Integer> lastSame = new HashMap<>();
        long cutoffS = cutoffMs / 1000;
        for (int v = 0; v < nv; v++) {
            int d = p.vDev[v] - 1;
            vPrev[v] = lastOnDev[d];
            vNext[v] = -1;
            if (lastOnDev[d] >= 0) vNext[lastOnDev[d]] = v;
            lastOnDev[d] = v;
            long key = p.item(v) * (1L << 21) + p.vUser[v];
            Integer s = lastSame.put(key, v);
            vSame[v] = s == null ? -1 : s;
            int u = p.vUser[v] - 1;
            vTransit[v] = !p.vDone[v] && p.vWatched[v] == (cutoffS - p.vAt[v]) / 60 && cutoffS <= p.uDel[u];
        }
        // по порядку: позиция начала (продолжение), цепочки серий, ход сессии, попытки перед ней
        long[] lastEnd = new long[p.nd];
        long[] lastTouch = new long[p.nd], chainStart = new long[p.nd];
        Arrays.fill(lastTouch, -1);
        int[] chain = new int[nv];
        RandomStreams.Stream att = st.stream("player.attempts");
        Timeline tl = new Timeline();
        Attempts list = new Attempts();
        for (int v = 0; v < nv; v++) {
            int d = p.vDev[v] - 1;
            int same = vSame[v];
            long at = p.vAt[v] * 1000L;
            if (same >= 0 && !p.vDone[same] && p.vSource[same] == p.vSource[v] && vEnd[same] <= at
                    && at - vEnd[same] <= 7 * 86_400_000L) {
                vStartIn[v] = Math.min(vEndPos[same], p.vRuntime[v] * 1000 - 1000);
            }
            int prev = vPrev[v];
            chain[v] = prev >= 0 && next(prev, v) ? chain[prev] + 1 : 1;
            if (chain[v] == 1) chainStart[d] = at;
            Rng sr = sessionRng(v);
            Timeline.In in = input(v, sr);
            tl.play(in, sr);
            long touch = Math.max(lastTouch[d], tl.lastInteraction);
            if (p.vDone[v] && chain[v] >= 3 && tl.ended) {
                boolean tv = p.dKind[d] == Published.TV || p.dKind[d] == Published.BOX;
                boolean quiet = tv ? touch <= tl.endMs - TV_QUIET_MS : touch < chainStart[d];
                if (quiet) {
                    vPrompt[v] = vNext[v] >= 0 && next(v, vNext[v]) ? Timeline.P_ANSWERED : Timeline.P_UNANSWERED;
                    sr = sessionRng(v);
                    in = input(v, sr);
                    tl.play(in, sr);
                    touch = Math.max(lastTouch[d], tl.lastInteraction);
                }
            }
            lastTouch[d] = touch;
            vT0[v] = in.t0;
            vEnd[v] = tl.ended ? tl.endMs : Long.MAX_VALUE;
            vEndPos[v] = tl.endPos;
            vStartOut[v] = tl.startPos;
            // попытки перед просмотром
            attempts(ctx, v, in, att.at(v + 1), lastEnd[d], list);
            lastEnd[d] = vEnd[v];
        }
        na = list.n;
        aStart = Arrays.copyOf(list.start, na);
        aWait = Arrays.copyOf(list.wait, na);
        aView = Arrays.copyOf(list.view, na);
        aStartPos = Arrays.copyOf(list.pos, na);
        aCode = Arrays.copyOf(list.code, na);
        aK = Arrays.copyOf(list.k, na);
        aNet = Arrays.copyOf(list.net, na);
        aTrace = Arrays.copyOf(list.trace, na);
        aEdge = Arrays.copyOf(list.edge, na);
        aVer = Arrays.copyOf(list.ver, na);
    }

    /** Неудачные попытки прогона: момент, ожидание, просмотр-якорь, позиция, код (−1 — уход), номер, сеть, точка, версия. */
    static final class Attempts {
        int n;
        long[] start = new long[1024];
        int[] wait = new int[1024], view = new int[1024], pos = new int[1024];
        byte[] code = new byte[1024], k = new byte[1024], net = new byte[1024], trace = new byte[1024];
        short[] edge = new short[1024], ver = new short[1024];

        void add(long s, int w, int v, int ps, byte c, int kk, int nt, int e, int vr, byte tr) {
            if (n == start.length) {
                int m = n * 2;
                start = Arrays.copyOf(start, m);
                wait = Arrays.copyOf(wait, m);
                view = Arrays.copyOf(view, m);
                pos = Arrays.copyOf(pos, m);
                code = Arrays.copyOf(code, m);
                k = Arrays.copyOf(k, m);
                net = Arrays.copyOf(net, m);
                trace = Arrays.copyOf(trace, m);
                edge = Arrays.copyOf(edge, m);
                ver = Arrays.copyOf(ver, m);
            }
            start[n] = s;
            wait[n] = w;
            view[n] = v;
            pos[n] = ps;
            code[n] = c;
            k[n] = (byte) kk;
            net[n] = (byte) nt;
            edge[n] = (short) e;
            ver[n] = (short) vr;
            trace[n] = tr;
            n++;
        }
    }

    /** Длительность попытки до ошибки или ухода, мс. */
    static int waitMs(Rng r, byte code, double startupFactor) {
        return switch (code) {
            case Timeline.E_EDGE -> r.between(8_000, 15_000);
            case Timeline.E_HTTP -> r.between(400, 2_500);
            case Timeline.E_DRM -> r.between(1_000, 4_000);
            case Timeline.E_DECODER_INIT -> r.between(1_000, 3_000);
            default -> (int) Math.max(1_500, Math.min(40_000, r.logNormal(5_000 * Math.sqrt(startupFactor), 0.6)));
        };
    }

    /**
     * Попытки перед просмотром {@code v}: повторы после отказа или ухода — за 5–120 с до него, отдельные — за 10 мин – 2
     * ч; каждая — при доступе к фильму, на живом устройстве, после прежней сессии устройства. Заложенное: точка лежит —
     * отказ {@code vsf_edge_timeout} на ней и старт с соседней; сбой лицензий сайта — {@code vsf_drm_license}; Android TV
     * 7.4.0 на HEVC FHD/UHD — отказы старта ×5 ({@code vsf_decoder_init}).
     */
    private void attempts(GenContext ctx, int v, Timeline.In in, Rng r, long prevEnd, Attempts out) {
        int d = p.vDev[v] - 1;
        int pl = in.platform, net = in.network;
        double pf = FAIL_BASE * PLAT_FAIL[pl] * NET_FAIL[net];
        double pa = ABANDON_BASE * Math.pow(Timeline.STARTUP_MS[pl] / 1600.0 * in.startupFactor * (net == 1 ? 1.5 : 1), 0.8);
        boolean outage = edges.isDown(edges.nearest(dCity[d], in.t0, false), in.t0);
        boolean web = pl == Versions.WEB && in.t0 >= webOut[0] && in.t0 < webOut[1];
        boolean tv = in.decoderBug;
        if (outage) pa *= 3;
        if (tv) pf *= BAD_TV_FAIL;
        // повторы — от просмотра назад
        byte[] codes = new byte[4];
        byte[] tr = new byte[4];
        int n = 0;
        if (outage && r.chance(OUTAGE_FAIL)) {
            codes[n] = Timeline.E_EDGE;
            tr[n++] = T_EDGE;
        } else if (web && r.chance(WEB_LICENSE_FAIL)) {
            codes[n] = Timeline.E_DRM;
            tr[n++] = T_WEB;
            if (r.chance(WEB_LICENSE_FAIL)) {
                codes[n] = Timeline.E_DRM;
                tr[n++] = T_WEB;
            }
        } else if (r.chance(pf * 0.75)) {
            codes[n] = tv && r.chance(0.8) ? Timeline.E_DECODER_INIT : baseCode(r, net);
            tr[n++] = codes[n - 1] == Timeline.E_DECODER_INIT ? T_TV : T_NONE;
            if (r.chance(0.2)) {
                codes[n] = codes[n - 1];
                tr[n] = tr[n - 1];
                n++;
            }
        }
        if (r.chance(pa * 0.5)) {
            codes[n] = -1;
            tr[n++] = T_NONE;
        }
        long cursor = in.t0;
        int k = 0;
        for (int i = 0; i < n; i++) {
            int w = waitMs(r, codes[i], in.startupFactor);
            long gap = codes[i] < 0 ? r.between(5_000, 90_000) : r.between(3_000, 60_000);
            long s = cursor - gap - w;
            if (!place(v, d, s, w, prevEnd, codes[i], tr[i], k++, net, out)) break;
            cursor = s;
        }
        // отдельные: отказ или уход за 10 мин – 2 ч до просмотра
        double x = r.nextDouble();
        byte code = x < pf * 0.25 ? baseCode(r, net) : (byte) (x < pf * 0.25 + pa * 0.5 ? -1 : -2);
        if (code >= -1) {
            long s = in.t0 - r.between(10 * 60_000, 120 * 60_000);
            int w = waitMs(r, code, in.startupFactor);
            if (s + w + 60_000 <= cursor) place(v, d, s, w, prevEnd, code, T_NONE, 3, net, out);
        }
    }

    private static byte baseCode(Rng r, int net) {
        double x = r.nextDouble();
        double edge = net == 1 ? 0.5 : 0.35;
        return x < edge ? Timeline.E_EDGE : x < edge + 0.45 * (1 - edge) / 0.65 ? Timeline.E_HTTP : Timeline.E_DRM;
    }

    /** Поставить попытку, если можно: после прежней сессии устройства, на живом устройстве, при доступе. */
    private boolean place(int v, int d, long s, int w, long prevEnd, byte code, byte trace, int k, int net, Attempts out) {
        int u = p.vUser[v] - 1;
        if (s < prevEnd + 2_000 || s < p.dFirst[d] * 1000L || s < w0Ms || s + w + 1_000 >= cutoffMs) return false;
        long sec = s / 1000;
        if (!p.access(u, p.vMovie[v], p.vOrig[v], p.vEp[v], sec)) return false;
        int e = edges.nearest(dCity[d], s, false);
        if (trace == T_EDGE && !edges.isDown(e, s)) return false;
        if (trace != T_EDGE && edges.isDown(e, s)) e = edges.nearest(dCity[d], s, true);
        int pl = p.dPlatform[d];
        int ver = pl == Versions.WEB ? installs.web(s) : installs.versionAt(d, s);
        if (ver < 0) return false;
        if (code == Timeline.E_DRM && ver == badWeb) trace = T_WEB;
        if (trace == T_WEB && ver != badWeb) return false;
        if (trace == T_TV && ver != badTv) return false;
        int pos = vSame[v] >= 0 && vEnd[vSame[v]] > s ? 0 : vStartOut[v];
        out.add(s, w, v, pos, code, k, net, e, ver, trace);
        String t = switch (trace) {
            case T_EDGE -> "edge_down_failure";
            case T_WEB -> "web_license_failure";
            case T_TV -> "tv_740_start_failure";
            default -> null;
        };
        if (t != null) traces.merge(t, 1L, Long::sum);
        return true;
    }

    /**
     * Нижняя граница следа заложенного ({@link #MIN_TRACE}): у малых профилей просмотров в окне узора мало — добавляются
     * отдельные отказы старта в окне у зрителей, к которым узор относится (доступ к фильму их ближайшего просмотра, живое
     * устройство, без пересечения с сессиями устройства).
     */
    private void fills(GenContext ctx) {
        Attempts out = new Attempts();
        fill(T_EDGE, edges.downFrom, edges.downTo, out);
        fill(T_WEB, webOut[0], webOut[1], out);
        if (badTv >= 0) fill(T_TV, versions.get(badTv).released(), versions.get(badTv).withdrawn(), out);
        if (out.n == 0) return;
        int m = na + out.n;
        aStart = Arrays.copyOf(aStart, m);
        aWait = Arrays.copyOf(aWait, m);
        aView = Arrays.copyOf(aView, m);
        aStartPos = Arrays.copyOf(aStartPos, m);
        aCode = Arrays.copyOf(aCode, m);
        aK = Arrays.copyOf(aK, m);
        aNet = Arrays.copyOf(aNet, m);
        aTrace = Arrays.copyOf(aTrace, m);
        aEdge = Arrays.copyOf(aEdge, m);
        aVer = Arrays.copyOf(aVer, m);
        System.arraycopy(out.start, 0, aStart, na, out.n);
        System.arraycopy(out.wait, 0, aWait, na, out.n);
        System.arraycopy(out.view, 0, aView, na, out.n);
        System.arraycopy(out.pos, 0, aStartPos, na, out.n);
        System.arraycopy(out.code, 0, aCode, na, out.n);
        System.arraycopy(out.k, 0, aK, na, out.n);
        System.arraycopy(out.net, 0, aNet, na, out.n);
        System.arraycopy(out.trace, 0, aTrace, na, out.n);
        System.arraycopy(out.edge, 0, aEdge, na, out.n);
        System.arraycopy(out.ver, 0, aVer, na, out.n);
        na = m;
    }

    private void fill(byte trace, long from, long to, Attempts out) {
        if (from >= cutoffMs) return;
        to = Math.min(to, cutoffMs);
        long have = 0;
        for (int i = 0; i < na; i++) if (aTrace[i] == trace) have++;
        if (have >= MIN_TRACE) return;
        // кандидаты: просмотры за 30 суток до и после окна, по хешу id просмотра
        RandomStreams.Stream fs = st.stream("player.fill");
        List<long[]> cand = new ArrayList<>();
        for (int v = 0; v < p.nv; v++) {
            long t = p.vAt[v] * 1000L;
            if (t < from - 30 * 86_400_000L || t > to + 30 * 86_400_000L) continue;
            int d = p.vDev[v] - 1, pl = p.dPlatform[d];
            if (trace == T_WEB && pl != Versions.WEB) continue;
            if (trace == T_TV && pl != Versions.ANDROID_TV) continue;
            cand.add(new long[]{fs.at(v + 1, trace).nextLong(), v});
        }
        cand.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        // сессии устройств кандидатов — чтобы не пересечься
        Map<Integer, List<long[]>> busy = new HashMap<>();
        for (long[] c : cand) busy.putIfAbsent(p.vDev[(int) c[1]] - 1, new ArrayList<>());
        for (int v = 0; v < p.nv; v++) {
            List<long[]> b = busy.get(p.vDev[v] - 1);
            if (b != null) b.add(new long[]{vT0[v] - 2_000, vEnd[v] == Long.MAX_VALUE ? Long.MAX_VALUE : vEnd[v] + 2_000});
        }
        for (int i = 0; i < na; i++) {
            List<long[]> b = busy.get(p.vDev[aView[i]] - 1);
            if (b != null) b.add(new long[]{aStart[i] - 2_000, aStart[i] + aWait[i] + 2_000});
        }
        for (long[] c : cand) {
            if (have >= MIN_TRACE) break;
            int v = (int) c[1], d = p.vDev[v] - 1;
            Rng r = fs.at(v + 1, 10 + trace);
            byte code = trace == T_EDGE ? Timeline.E_EDGE : trace == T_WEB ? Timeline.E_DRM : Timeline.E_DECODER_INIT;
            int w = waitMs(r, code, 1);
            long s = from + (long) (r.nextDouble() * Math.max(1, to - from - w - 1000));
            if (s > p.dLast[d] * 1000L) continue;
            boolean free = true;
            for (long[] b : busy.get(d)) if (s < b[1] && s + w > b[0]) free = false;
            if (!free) continue;
            int net = dNet[d] >= 0 ? dNet[d] : 0;
            int before = out.n;
            if (trace == T_TV) {
                int q = p.vQuality[v];
                if (q < 2 || !(dHevc[d] || q == 3)) continue;
            }
            if (place(v, d, s, w, Long.MIN_VALUE / 2, code, trace, 8 + trace, net, out) && out.n > before) {
                busy.get(d).add(new long[]{s - 2_000, s + w + 2_000});
                have++;
            }
        }
    }

    /** Строки версий сайта: у устройства сайта — в начале первой сессии на новой версии. */
    private long[][] webRows() {
        long[][] out = new long[p.nd][];
        List<List<long[]>> per = new ArrayList<>();
        Map<Integer, Integer> idx = new HashMap<>();
        for (int v = 0; v < p.nv; v++) {
            int d = p.vDev[v] - 1;
            if (p.dPlatform[d] != Versions.WEB) continue;
            per(idx, per, d).add(new long[]{vT0[v], vVer[v]});
        }
        for (int i = 0; i < na; i++) {
            int d = p.vDev[aView[i]] - 1;
            if (p.dPlatform[d] != Versions.WEB) continue;
            per(idx, per, d).add(new long[]{aStart[i], aVer[i]});
        }
        for (Map.Entry<Integer, Integer> e : idx.entrySet()) {
            List<long[]> l = per.get(e.getValue());
            l.sort((a, b) -> Long.compare(a[0], b[0]));
            List<Long> rows = new ArrayList<>();
            long cur = -1;
            for (long[] x : l) {
                if (x[1] == cur) continue;
                cur = x[1];
                rows.add(x[0] / 1000 * 1000);
                rows.add(x[1]);
            }
            out[e.getKey()] = rows.stream().mapToLong(Long::longValue).toArray();
        }
        return out;
    }

    private static List<long[]> per(Map<Integer, Integer> idx, List<List<long[]>> per, int d) {
        Integer i = idx.get(d);
        if (i == null) {
            idx.put(d, per.size());
            per.add(new ArrayList<>());
            return per.getLast();
        }
        return per.get(i);
    }

    // ---------------------------------------------------------------- запись

    private void writeReference(GenContext ctx, Map<String, Long> rows) throws IOException {
        TableSink s = ctx.sink("app_versions");
        for (int i = 0; i < versions.size(); i++) {
            Versions.V v = versions.get(i);
            s.add(i + 1, PlayerSchema.PLATFORMS[v.platform()], v.version(), v.released() / 1000,
                    Math.max(v.released(), v.rollout()) / 1000, v.withdrawn() < cutoffMs ? v.withdrawn() / 1000 : null);
        }
        rows.put("app_versions", ctx.close("app_versions").rows());
        s = ctx.sink("renditions");
        for (int i = 0; i < Renditions.N; i++) {
            s.add(i + 1, PlayerSchema.QUALITIES[Renditions.QUALITY[i]], Renditions.WIDTH[i], Renditions.HEIGHT[i],
                    Renditions.KBPS[i], Renditions.HEVC[i] ? "hevc" : "avc", Renditions.HDR[i]);
        }
        rows.put("renditions", ctx.close("renditions").rows());
        s = ctx.sink("cdn_edges");
        for (Edges.Edge e : edges.edges) {
            s.add(e.id(), e.code(), e.city(), e.country(), e.opened() / 1000, e.closed() < cutoffMs ? e.closed() / 1000 : null,
                    (short) e.capacity());
        }
        rows.put("cdn_edges", ctx.close("cdn_edges").rows());
        s = ctx.streamSink("device_apps");
        for (int d = 0; d < p.nd; d++) {
            int seq = 0;
            for (int i = installs.off[d]; i < installs.off[d + 1]; i++) s.add(d + 1, (short) ++seq, installs.ver[i] + 1, installs.at[i] / 1000);
        }
        rows.put("device_apps", ctx.close("device_apps").rows());
    }

    /** Сессии по началу; затем потоком — сессия, её события и отсчёты. Итоги: отказы, уходы, отсчёты, поздние, копии, мс остановок и игры. */
    private long[] writeSessions(GenContext ctx, Map<String, Long> rows) throws IOException {
        int n = p.nv + na;
        long[] key = new long[n];
        Integer[] ord = new Integer[n];
        for (int i = 0; i < n; i++) {
            ord[i] = i;
            key[i] = i < p.nv ? vT0[i] : aStart[i - p.nv];
        }
        Arrays.sort(ord, (a, b) -> {
            if (key[a] != key[b]) return Long.compare(key[a], key[b]);
            int da = a < p.nv ? p.vDev[a] : p.vDev[aView[a - p.nv]], db = b < p.nv ? p.vDev[b] : p.vDev[aView[b - p.nv]];
            if (da != db) return Integer.compare(da, db);
            return Integer.compare(a, b);
        });
        TableSink ss = ctx.streamSink("player_sessions"), es = ctx.streamSink("player_events"), hs = ctx.streamSink("player_heartbeats");
        Timeline tl = new Timeline();
        Emitter em = new Emitter(this, es, hs);
        RandomStreams.Stream del = st.stream("player.delivery"), hb = st.stream("player.heartbeats");
        long failed = 0, abandoned = 0;
        int id = 0;
        for (Integer o : ord) {
            id++;
            int i = o;
            if (i < p.nv) {
                int v = i;
                Rng sr = sessionRng(v);
                Timeline.In in = input(v, sr);
                tl.play(in, sr);
                if (tl.startPos != vStartOut[v] || (tl.ended ? tl.endMs : Long.MAX_VALUE) != vEnd[v]) {
                    throw new IllegalStateException("просмотр " + (v + 1) + ": ход сессии при записи не тот, что при плане");
                }
                int d = p.vDev[v] - 1;
                session(ss, id, v + 1, v, d, vVer[v], vEdge[v], tl, (byte) 0, in.network);
                em.emit(id, d, tl, in.network, del.at(v + 1, 0), hb.at(v + 1, 0));
            } else {
                int a = i - p.nv;
                int v = aView[a], d = p.vDev[v] - 1;
                tl.attempt(aStart[a], aWait[a], aStartPos[a], aCode[a], cutoffMs);
                byte outcome = (byte) (aCode[a] >= 0 ? 1 : 2);
                if (outcome == 1) failed++;
                else abandoned++;
                session(ss, id, null, v, d, aVer[a], aEdge[a], tl, outcome, aNet[a]);
                em.emit(id, d, tl, aNet[a], del.at(v + 1, 1 + aK[a]), null);
                if (aTrace[a] == T_EDGE) ctx.planted().add("edge_down_failure", id);
                if (aTrace[a] == T_WEB) ctx.planted().add("web_license_failure", id);
                if (aTrace[a] == T_TV) ctx.planted().add("tv_740_start_failure", id);
            }
            if (tl.errCode == Timeline.E_DECODER && i < p.nv && vVer[i] == badTv) ctx.planted().add("tv_740_decoder_error", id);
            if (em.offline) ctx.planted().add("offline_batch", id);
            if (em.gap) ctx.planted().add("network_gap", id);
        }
        rows.put("player_sessions", ctx.close("player_sessions").rows());
        rows.put("player_events", ctx.close("player_events").rows());
        rows.put("player_heartbeats", ctx.close("player_heartbeats").rows());
        traces.put("tv_740_decoder_error", ctx.planted().count("tv_740_decoder_error"));
        traces.put("offline_batch", ctx.planted().count("offline_batch"));
        traces.put("network_gap", ctx.planted().count("network_gap"));
        traces.put("account_sharing", ctx.planted().count("account_sharing"));
        traces.put("tv_clock_skew", ctx.planted().count("tv_clock_skew"));
        return new long[]{failed, abandoned, em.heartbeats, em.late, em.copies, em.stallMs, em.playMs};
    }

    private void session(TableSink s, int id, Integer viewId, int v, int d, int ver, int edge, Timeline tl, byte outcome, int net)
            throws IOException {
        boolean played = outcome == 0;
        Integer avg = played && tl.playMs > 0 ? (int) Math.round(tl.kbitMs / tl.playMs) : null;
        Integer mb = played ? (int) Math.round(tl.kbitMs / 8e6) : null;
        s.add(id, viewId, p.vUser[v], d + 1, ver + 1, edge + 1, p.vMovie[v] > 0 ? p.vMovie[v] : null,
                p.vOrig[v] > 0 ? p.vOrig[v] : null, p.vEp[v] > 0 ? (short) p.vEp[v] : null,
                (played ? vT0[v] : tl.eT[0]) / 1000, played ? tl.startupMs : null, tl.ended ? tl.endMs / 1000 : null,
                PlayerSchema.OUTCOMES[outcome], tl.ended ? PlayerSchema.END_REASONS[tl.endReason] : null, tl.startPos / 1000,
                tl.ended ? tl.endPos / 1000 : null, (int) Math.round(tl.playMs / 1000.0), (int) Math.round(tl.pauseMs / 1000.0),
                (int) Math.round(tl.adMs / 1000.0), tl.stalls, (int) tl.stallMs, tl.switches, avg,
                played ? PlayerSchema.QUALITIES[Renditions.QUALITY[tl.topRend]] : null, mb, PlayerSchema.NETWORKS[net],
                tl.ended && tl.errCode >= 0 ? PlayerSchema.ERRORS[tl.errCode] : null);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (auditIn == null) {
            report.fail("player: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            PlayerAudit.run(ctx.config().out(), auditIn, ctx.planted(), report);
        } catch (IOException e) {
            report.fail("player: самопроверка", "таблицы не прочитаны: " + e.getMessage());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(countEq("app_versions", "platform", "web"), nulls("app_versions", "withdrawn_at"),
                Aggregate.sum("cdn_edges", "capacity_gbps"), max("device_apps", "installed_at"),
                countEq("player_sessions", "outcome", "failed"), countEq("player_sessions", "outcome", "abandoned"),
                countEq("player_sessions", "end_reason", "error"), countEq("player_sessions", "end_reason", "still_watching"),
                countEq("player_sessions", "network", "cellular"), sum("player_sessions", "play_s"),
                sum("player_sessions", "stall_ms"), sum("player_sessions", "mb"),
                countEq("player_events", "kind", "skip_intro"), countEq("player_events", "kind", "seek"),
                sum("player_heartbeats", "stall_ms"));
    }
}
