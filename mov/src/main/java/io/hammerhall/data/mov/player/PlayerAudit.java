package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.gen.Planted;
import io.hammerhall.data.core.gen.Profile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Самопроверка плеера (§7 спецификации) — по записанным таблицам выпуска, заново: ключи и ссылки проверяет ядро, здесь —
 * правила домена и {@code CHECK} схемы. Сессии: у каждого просмотра ровно одна {@code played} — тот же пользователь,
 * устройство, фильм, начало, качество, минуты (игра — {@code watched_min·60 ± 30 с}), досмотр — конец ≥ 90 %
 * хронометража; сессии устройства не пересекаются; версия — та, что стоит на устройстве, выпущена и своей платформы;
 * точка открыта; неудачные — только при доступе к фильму и на живом устройстве; время сессии сходится с её частями.
 * События: по порядку и по времени, позиции растут кроме перемоток, первый кадр — старт сессии, остановки и смены
 * качества — счёт сессии. Отсчёты: шаг 60 с игры (разрыв — ровно паузы), только в окне, число — по времени игры,
 * копии — тот же отсчёт. Коридоры — по {@code full} (у {@code medium} — вдвое, у {@code small} — втрое шире), след
 * заложенного — не меньше {@link PlayerModule#MIN_TRACE} в каждом профиле.
 */
final class PlayerAudit {
    private PlayerAudit() {
    }

    /**
     * Что известно, кроме таблиц: срез и начало окна (мс), профиль, когда лежала точка и сбоили лицензии сайта;
     * {@code located} — города зрителей с координатами (настоящий «Мир»): только тогда след заложенного обязан быть.
     */
    record Inputs(long cutoffMs, long w0Ms, Profile profile, long downFrom, long downTo, long[] webOut, boolean located) {
    }

    // коридоры full: доля отказов старта, уходов до кадра, остановок, поздних и копий отсчётов, медиана старта (мс)
    static final double[] FAILED = {0.015, 0.022}, ABANDONED = {0.06, 0.08}, STALLS = {0.003, 0.008}, LATE = {0.003, 0.008},
            COPIES = {0.0015, 0.005}, STARTUP = {1300, 2000};
    static final int EXAMPLES = 5;

    /** Записи по {@code width} чисел подряд — без объекта на запись (у full — 1,7 млн сессий). */
    private static final class Longs {
        private final int width;
        private long[] a = new long[1 << 16];
        private int n;

        Longs(int width) {
            this.width = width;
        }

        void add(long... v) {
            if ((n + 1) * width > a.length) a = Arrays.copyOf(a, a.length * 2);
            System.arraycopy(v, 0, a, n * width, width);
            n++;
        }

        long get(int i, int k) {
            return a[i * width + k];
        }

        int size() {
            return n;
        }

        long[] sorted() {
            long[] out = Arrays.copyOf(a, n * width);
            Arrays.sort(out);
            return out;
        }
    }

    private static final class Bad {
        final String name;
        long n;
        final List<String> ex = new ArrayList<>();

        Bad(String name) {
            this.name = name;
        }

        void add(String s) {
            n++;
            if (ex.size() < EXAMPLES) ex.add(s);
        }

        void report(CheckReport r, String ok) {
            r.expectNone(name, n, ex, ok);
        }
    }

    /** Быстрый разбор строки TSV в числа (пустое — {@code Long.MIN_VALUE}); текстовые поля — по номерам в {@code text}. */
    private static void parse(String line, long[] out, String[] text, boolean[] isText) {
        int k = 0, from = 0, n = line.length();
        for (int i = 0; i <= n && k < out.length; i++) {
            if (i == n || line.charAt(i) == '\t') {
                if (isText[k]) {
                    text[k] = line.substring(from, i);
                } else if (i == from) {
                    out[k] = Long.MIN_VALUE;
                } else {
                    long v = 0;
                    boolean neg = line.charAt(from) == '-';
                    for (int j = neg ? from + 1 : from; j < i; j++) v = v * 10 + (line.charAt(j) - '0');
                    out[k] = neg ? -v : v;
                }
                k++;
                from = i + 1;
            }
        }
    }

    interface Line {
        void row(long[] f, String[] t);
    }

    private static long stream(Path dir, String table, String header, boolean[] isText, Line line) throws IOException {
        Path p = dir.resolve(table + ".tsv.gz");
        long n = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(p), 1 << 16),
                StandardCharsets.UTF_8), 1 << 20)) {
            String head = r.readLine();
            if (!header.equals(head)) throw new IOException(table + ": заголовок «" + head + "», ожидался «" + header + "»");
            long[] f = new long[isText.length];
            String[] t = new String[isText.length];
            for (String s; (s = r.readLine()) != null; ) {
                parse(s, f, t, isText);
                line.row(f, t);
                n++;
            }
        }
        return n;
    }

    static void run(Path dir, Inputs in, Planted planted, CheckReport report) throws IOException {
        Published p = Published.read(dir);
        long cutS = in.cutoffMs() / 1000;
        // версии
        List<long[]> vers = new ArrayList<>();
        List<String> verName = new ArrayList<>();
        TsvIn.read(dir, "app_versions", List.of("id", "platform", "version", "released_at", "rollout_until", "withdrawn_at"), f -> {
            vers.add(new long[]{TsvIn.index(PlayerSchema.PLATFORMS, f[1]), Long.parseLong(f[3]), Long.parseLong(f[4]),
                    f[5].isEmpty() ? Long.MAX_VALUE : Long.parseLong(f[5])});
            verName.add(f[1] + " " + f[2]);
        });
        List<long[]> edges = new ArrayList<>();
        TsvIn.read(dir, "cdn_edges", List.of("id", "opened_at", "closed_at", "country_code"), f -> edges.add(new long[]{
                Long.parseLong(f[1]), f[2].isEmpty() ? Long.MAX_VALUE : Long.parseLong(f[2]), f[3].equals("RUS") ? 1 : 0}));
        Bad bv = new Bad("player: версии — раскатка не раньше выпуска, у Android TV 7.4.0 отзыв, у сайта 6.8.0 — сбой на сутки");
        for (int i = 0; i < vers.size(); i++) {
            long[] v = vers.get(i);
            if (v[2] < v[1] || (v[3] != Long.MAX_VALUE && v[3] <= v[1])) bv.add("версия " + (i + 1));
        }
        int badTv = verName.indexOf("android_tv 7.4.0"), badWeb = verName.indexOf("web 6.8.0");
        if (badTv >= 0 && vers.get(badTv)[3] == Long.MAX_VALUE) bv.add("android_tv 7.4.0 не отозвана");
        if (badWeb >= 0 && vers.get(badWeb)[3] - vers.get(badWeb)[1] != 86_400) bv.add("web 6.8.0 — не сутки");
        bv.report(report, "версий " + vers.size() + ", точек " + edges.size());
        // версии на устройствах
        int[] daOff = new int[p.nd + 1];
        List<long[]> da = new ArrayList<>();
        Bad bd = new Bad("player: версии на устройствах — по порядку, своей платформы, после выпуска и до отзыва, пока устройство живо");
        long[] lastDev = {-1, 0, -1};
        TsvIn.read(dir, "device_apps", List.of("device_id", "seq", "version_id", "installed_at"), f -> {
            int d = Integer.parseInt(f[0]) - 1, seq = Integer.parseInt(f[1]), ver = Integer.parseInt(f[2]) - 1;
            long at = Long.parseLong(f[3]);
            boolean first = d != lastDev[0];
            if (first ? seq != 1 : (seq != lastDev[1] + 1 || at <= lastDev[2])) bd.add("устройство " + (d + 1) + " № " + seq);
            long[] v = vers.get(ver);
            if (v[0] != p.dPlatform[d]) bd.add("устройство " + (d + 1) + ": версия " + verName.get(ver) + " не его платформы");
            if (at < v[1] || at >= v[3]) bd.add("устройство " + (d + 1) + ": " + verName.get(ver) + " в " + at + " — вне выпуска");
            if (at < p.dFirst[d] || at > p.dLast[d]) bd.add("устройство " + (d + 1) + ": установка вне жизни");
            lastDev[0] = d;
            lastDev[1] = seq;
            lastDev[2] = at;
            daOff[d + 1]++;
            da.add(new long[]{at, ver});
        });
        for (int d = 0; d < p.nd; d++) daOff[d + 1] += daOff[d];
        bd.report(report, "строк " + da.size() + " у " + p.nd + " устройств");

        // ---------------------------------------------------------------- сессии
        final String sh = String.join("\t", "id", "view_id", "user_id", "device_id", "version_id", "edge_id", "movie_id",
                "original_id", "episode_no", "started_at", "startup_ms", "ended_at", "outcome", "end_reason", "start_position_s",
                "end_position_s", "play_s", "pause_s", "ad_s", "stalls", "stall_ms", "switches", "avg_kbps", "top_quality", "mb",
                "network", "error_code");
        boolean[] st = new boolean[27];
        st[12] = st[13] = st[23] = st[25] = st[26] = true;
        Longs ses = new Longs(6);
        int[] seen = new int[p.nv];
        Bad bs = new Bad("player: сессия просмотра — тот же пользователь, устройство, фильм, начало и качество; игра — "
                + "watched_min·60 ± 30 с; досмотр — конец ≥ 90 % хронометража");
        Bad bo = new Bad("player: неудачные — только при доступе к фильму, на живом устройстве; ошибка старта — vsf_*");
        Bad bt = new Bad("player: время сессии — старт, игра, паузы, реклама и остановки; идущая на срез — доходит до среза");
        Bad bw = new Bad("player: версия сессии — стоит на устройстве в начале, своей платформы; точка открыта");
        long[] cnt = new long[3];
        long[] errs = new long[PlayerSchema.ERRORS.length];
        long[] sums = new long[4];
        Longs startups = new Longs(1);
        Map<String, Integer> trace = new HashMap<>();
        stream(dir, "player_sessions", sh, st, (f, t) -> {
            int id = (int) f[0];
            int outcome = TsvIn.index(PlayerSchema.OUTCOMES, t[12]);
            cnt[outcome]++;
            int u = (int) f[2] - 1, d = (int) f[3] - 1, ver = (int) f[4] - 1, e = (int) f[5] - 1;
            long start = f[9], end = f[11];
            ses.add(id, d, start, end == Long.MIN_VALUE ? Long.MAX_VALUE : end, f[17], outcome);
            int movie = f[6] == Long.MIN_VALUE ? 0 : (int) f[6], orig = f[7] == Long.MIN_VALUE ? 0 : (int) f[7],
                    ep = f[8] == Long.MIN_VALUE ? 0 : (int) f[8];
            // версия и точка
            int at = -1;
            for (int i = daOff[d]; i < daOff[d + 1] && da.get(i)[0] <= start; i++) at = (int) da.get(i)[1];
            if (at != ver) bw.add("сессия " + id + ": версия " + (ver + 1) + ", на устройстве " + (at + 1));
            long[] ev = edges.get(e);
            if (start < ev[0] || start >= ev[1]) bw.add("сессия " + id + ": точка " + (e + 1) + " закрыта");
            if (!t[26].isEmpty()) errs[TsvIn.index(PlayerSchema.ERRORS, t[26])]++;
            // время сессии
            long wall = (f[10] == Long.MIN_VALUE ? 0 : f[10]) + 1000 * (f[16] + f[17] + f[18]) + f[20];
            if (end != Long.MIN_VALUE) {
                if (outcome == 0 && Math.abs((end - start) * 1000 - wall) > 4_000) bt.add("сессия " + id + ": " + (end - start) + " с, части " + wall + " мс");
            } else if (start * 1000 + wall + 4_000 < in.cutoffMs()) {
                bt.add("сессия " + id + ": без конца, а части кончаются до среза");
            }
            if (outcome == 0) {
                sums[0] += f[16];
                sums[1] += f[20];
                startups.add(f[10]);
                int v = (int) f[1] - 1;
                seen[v]++;
                long R = p.vRuntime[v];
                if (p.vUser[v] != u + 1 || p.vDev[v] != d + 1 || p.vMovie[v] != movie || p.vOrig[v] != orig || p.vEp[v] != ep
                        || p.vAt[v] != start || !PlayerSchema.QUALITIES[p.vQuality[v]].equals(t[23])
                        || Math.abs(f[16] - 60L * p.vWatched[v]) > 30) {
                    bs.add("сессия " + id + " ↔ просмотр " + (v + 1));
                } else if (end != Long.MIN_VALUE && (p.vDone[v] != (f[15] >= R * 9 / 10) || f[15] > R || f[14] > R)) {
                    bs.add("сессия " + id + ": досмотр " + p.vDone[v] + ", конец " + f[15] + " из " + R);
                }
                if (t[13].equals("error") && p.vDone[v]) bs.add("сессия " + id + ": досмотрен, а конец — ошибка");
                if (t[26].startsWith("vsf_")) bs.add("сессия " + id + ": сыграла, а ошибка старта");
                if (t[13].equals("still_watching") && (orig == 0 || ep == 0)) bs.add("сессия " + id + ": «вы ещё смотрите?» не у серии");
            } else {
                if (f[1] != Long.MIN_VALUE || f[10] != Long.MIN_VALUE || f[16] != 0) bo.add("сессия " + id + ": неудачная с игрой");
                if (!p.access(u, movie, orig, ep, start)) bo.add("сессия " + id + ": нет доступа в " + start);
                if (start < p.dFirst[d] || start > p.dLast[d]) bo.add("сессия " + id + ": устройство не живо");
                if (outcome == 1 != t[26].startsWith("vsf_")) bo.add("сессия " + id + ": исход " + t[12] + ", ошибка " + t[26]);
                long ms = start * 1000;
                if (t[26].equals("vsf_edge_timeout") && e == 1 && ms >= in.downFrom() - 1000 && ms < in.downTo()) trace.merge("edge", 1, Integer::sum);
                if (t[26].equals("vsf_drm_license") && ver == badWeb && ms >= in.webOut()[0] - 1000 && ms < in.webOut()[1]) trace.merge("web", 1, Integer::sum);
                if (t[26].equals("vsf_decoder_init") && ver == badTv) trace.merge("tv", 1, Integer::sum);
            }
            if (outcome == 0 && e == 1 && start * 1000 >= in.downFrom() && start * 1000 < in.downTo()) bw.add("сессия " + id + ": старт на лежащей точке");
        });
        Bad bc = new Bad("player: у каждого просмотра — ровно одна сессия played");
        for (int v = 0; v < p.nv; v++) if (seen[v] != 1) bc.add("просмотр " + (v + 1) + ": " + seen[v]);
        bc.report(report, "просмотров " + p.nv);
        bs.report(report, "сессий played " + cnt[0]);
        bo.report(report, "отказов " + cnt[1] + ", уходов " + cnt[2]);
        bt.report(report, "сессий " + ses.size());
        bw.report(report, "сессий " + ses.size());
        // устройство: сессии не пересекаются
        Bad bx = new Bad("player: сессии устройства не пересекаются (конец — не позже начала следующей)");
        Integer[] ord = new Integer[ses.size()];
        for (int i = 0; i < ord.length; i++) ord[i] = i;
        Arrays.sort(ord, (a, b) -> {
            long xd = ses.get(a, 1), yd = ses.get(b, 1), xs = ses.get(a, 2), ys = ses.get(b, 2);
            return xd != yd ? Long.compare(xd, yd) : xs != ys ? Long.compare(xs, ys) : Long.compare(ses.get(a, 0), ses.get(b, 0));
        });
        for (int i = 1; i < ord.length; i++) {
            int a = ord[i - 1], b = ord[i];
            if (ses.get(a, 1) == ses.get(b, 1) && ses.get(a, 3) > ses.get(b, 2)) {
                bx.add("устройство " + (ses.get(a, 1) + 1) + ": сессии " + ses.get(a, 0) + " и " + ses.get(b, 0));
            }
        }
        bx.report(report, "сессий " + ses.size());

        // ---------------------------------------------------------------- события
        Map<Long, Long> skew = new HashMap<>();
        for (int d = 0; d < p.nd; d++) if (planted.has("tv_clock_skew", d + 1)) skew.put((long) d, 1L);
        long[] sStart = new long[ses.size() + 1], sEnd = new long[ses.size() + 1];
        int[] sDev = new int[ses.size() + 1], sPause = new int[ses.size() + 1];
        byte[] sOut = new byte[ses.size() + 1];
        for (int i = 0; i < ses.size(); i++) {
            int id = (int) ses.get(i, 0);
            sStart[id] = ses.get(i, 2);
            sEnd[id] = ses.get(i, 3);
            sDev[id] = (int) ses.get(i, 1);
            sPause[id] = (int) ses.get(i, 4);
            sOut[id] = (byte) ses.get(i, 5);
        }
        Bad be = new Bad("player: события сессии — по номеру и по времени, позиции растут кроме перемоток, в пределах сессии, "
                + "приход — не раньше момента");
        boolean[] et = new boolean[10];
        et[2] = et[9] = true;
        long[] cur = {-1, 0, 0, 0};
        stream(dir, "player_events", "session_id\tseq\tkind\tat\tms\treceived_at\tposition_s\trendition_id\tvalue\terror_code", et, (f, t) -> {
            int id = (int) f[0];
            long at = f[3] * 1000 + f[4];
            boolean sk = skew.containsKey((long) sDev[id]);
            if (id != cur[0]) {
                cur[0] = id;
                cur[1] = f[1];
                cur[2] = at;
                cur[3] = f[6];
                if (f[1] == 1 && !t[2].equals("request")) be.add("сессия " + id + ": первое — " + t[2]);
            } else {
                if (f[1] <= cur[1] || at < cur[2]) be.add("сессия " + id + " № " + f[1] + ": не по порядку");
                if (f[6] < cur[3]) be.add("сессия " + id + " № " + f[1] + ": позиция назад без перемотки");
                cur[1] = f[1];
                cur[2] = at;
            }
            cur[3] = t[2].equals("seek") || t[2].equals("skip_intro") ? f[8] : f[6];
            if (!sk) {
                if (f[3] < sStart[id] - 1 || (sEnd[id] != Long.MAX_VALUE && f[3] > sEnd[id] + 1)) be.add("сессия " + id + " № " + f[1] + ": вне сессии");
                if (f[5] * 1000 + 999 < at) be.add("сессия " + id + " № " + f[1] + ": пришло раньше, чем случилось");
            }
            if (f[5] >= cutS) be.add("сессия " + id + " № " + f[1] + ": пришло после среза");
        });
        be.report(report, "событий прочитано");

        // ---------------------------------------------------------------- отсчёты
        Bad bh = new Bad("player: отсчёты — шаг 60 с игры (разрыв — паузы сессии), номер с 1 подряд, копия — тот же отсчёт, "
                + "в окне, приход до среза");
        long[] hbs = new long[4]; // отсчётов, поздних, копий, мс остановок
        long[] hc = {-1, 0, 0, 0, 0, 0}; // сессия, номер, at, приход, at первого, лишнее время
        boolean[] ht = new boolean[11];
        stream(dir, "player_heartbeats", "session_id\tseq\tat\tms\treceived_at\tposition_s\trendition_id\tbandwidth_kbps\tbuffer_ms\tstall_ms\tdropped_frames", ht, (f, t) -> {
            int id = (int) f[0];
            long at = f[2] * 1000 + f[3];
            boolean sk = skew.containsKey((long) sDev[id]);
            hbs[0]++;
            hbs[3] += f[9];
            if (f[4] * 1000 - at > 60_000 && !sk) hbs[1]++;
            if (sOut[id] != 0) bh.add("сессия " + id + ": отсчёт у неудачной");
            if (id != hc[0]) {
                hc[0] = id;
                hc[1] = f[1];
                hc[2] = at;
                hc[3] = f[4];
                hc[5] = 0;
                if (f[1] != 1 && sEnd[id] != Long.MAX_VALUE && sEnd[id] < cutS - 86_400) bh.add("сессия " + id + ": первый отсчёт № " + f[1]);
            } else if (f[1] == hc[1]) {
                hbs[2]++;
                if (at != hc[2] || f[4] <= hc[3]) bh.add("сессия " + id + " № " + f[1] + ": копия не та");
                hc[3] = f[4];
            } else {
                long step = at - hc[2];
                if (f[1] != hc[1] + 1 && sEnd[id] < cutS - 86_400) bh.add("сессия " + id + " № " + f[1] + ": пропуск номера");
                if (step < 60_000 * (f[1] - hc[1])) bh.add("сессия " + id + " № " + f[1] + ": шаг " + step + " мс");
                hc[5] += step - 60_000 * (f[1] - hc[1]);
                if (hc[5] > sPause[id] * 1000L + 1_000) bh.add("сессия " + id + " № " + f[1] + ": разрывы больше пауз");
                hc[1] = f[1];
                hc[2] = at;
                hc[3] = f[4];
            }
            if (!sk && (at < in.w0Ms() || f[4] * 1000 + 999 < at)) bh.add("сессия " + id + " № " + f[1] + ": вне окна или приход раньше");
            if (f[4] >= cutS) bh.add("сессия " + id + " № " + f[1] + ": приход после среза");
        });
        bh.report(report, "отсчётов " + hbs[0]);

        // ---------------------------------------------------------------- коридоры и след заложенного
        double attempts = cnt[0] + cnt[1] + cnt[2];
        double failed = cnt[1] / attempts, abandoned = cnt[2] / attempts, stall = sums[1] / Math.max(1.0, sums[1] + 1000.0 * sums[0]);
        double late = hbs[1] / Math.max(1.0, hbs[0]), copies = hbs[2] / Math.max(1.0, hbs[0]);
        long[] su = startups.sorted();
        double med = su.length == 0 ? 0 : su[su.length / 2];
        double wide = switch (in.profile()) {
            case FULL -> 1;
            case MEDIUM -> 2;
            case SMALL -> 3;
        };
        boolean enough = cnt[0] >= 5_000;
        corridor(report, "доля отказов старта", failed, FAILED, wide, enough);
        corridor(report, "доля уходов до первого кадра", abandoned, ABANDONED, wide, enough);
        corridor(report, "доля остановок во времени игры", stall, STALLS, wide, enough);
        corridor(report, "доля поздних отсчётов", late, LATE, wide, enough);
        corridor(report, "доля копий отсчётов", copies, COPIES, wide, enough);
        corridor(report, "медиана старта, мс", med, STARTUP, wide, enough);
        long[] when = {in.downFrom(), in.webOut()[0], badTv >= 0 ? vers.get(badTv)[1] * 1000 : Long.MAX_VALUE};
        String[][] kinds = {{"edge", "edge_down_failure", "точка легла — отказы vsf_edge_timeout на ней"},
                {"web", "web_license_failure", "сбой лицензий сайта — отказы vsf_drm_license на 6.8.0"},
                {"tv", "tv_740_start_failure", "Android TV 7.4.0 — отказы старта vsf_decoder_init"}};
        for (int i = 0; i < kinds.length; i++) {
            String[] k = kinds[i];
            int have = trace.getOrDefault(k[0], 0);
            long want = planted.count(k[1]);
            boolean must = in.located() && when[i] < in.cutoffMs();
            report.expect("player: след — " + k[2], have == want && (!must || have >= PlayerModule.MIN_TRACE),
                    "сессий " + have + ", заложено " + want + (must ? ", не меньше " + PlayerModule.MIN_TRACE : ""));
        }
        // ошибки игры: на 7.4.0 — чаще (только full на настоящих входах: в малых их единицы)
        if (in.profile() == Profile.FULL && in.located()) {
            long dec = planted.count("tv_740_decoder_error");
            report.expect("player: след — Android TV 7.4.0 — недосмотренные кончаются mid_decoder_error", dec >= 3, "сессий " + dec);
        }
        Bad bn = new Bad("player: коды и версии — без внутренних имён");
        for (String s : verName) if (PublicNames.isInternal(s)) bn.add(s);
        bn.report(report, "версий " + verName.size());
        report.ok("player: справка", String.format(Locale.ROOT, "отказов %.2f %%, уходов %.2f %%, остановки %.3f %%, поздних %.2f %%, "
                        + "копий %.2f %%, медиана старта %.0f мс; ошибки %s", 100 * failed, 100 * abandoned, 100 * stall, 100 * late,
                100 * copies, med, Arrays.toString(errs)));
    }

    private static void corridor(CheckReport report, String what, double v, double[] c, double wide, boolean enough) {
        double mid = (c[0] + c[1]) / 2, half = (c[1] - c[0]) / 2 * wide;
        String d = String.format(Locale.ROOT, "%.4f, коридор %.4f–%.4f", v, mid - half, mid + half);
        if (!enough) {
            report.ok("player: коридор — " + what, d + " (выборка мала — только печать)");
            return;
        }
        report.expect("player: коридор — " + what, v >= mid - half && v <= mid + half, d);
    }
}
