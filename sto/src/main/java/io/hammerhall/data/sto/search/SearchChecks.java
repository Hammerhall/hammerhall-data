package io.hammerhall.data.sto.search;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.TsvReader;
import io.hammerhall.data.sto.ext.Violations;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Самопроверки поиска — по готовым файлам выпуска, независимо от генерации:
 * <ul>
 *   <li>каждое событие {@code search} журнала аналитики — ровно одна строка {@code search_queries} с тем же моментом
 *       и текстом (слиянием по {@code (session_id, seq)}, без хранения журнала в памяти);</li>
 *   <li>выдача — позиции 1…shown без пропусков; клик — товар выдачи на своей позиции, не раньше запроса; клик
 *       согласившегося — событие {@code view} того же товара в тот же момент; заказ клика содержит товар;</li>
 *   <li>уточнение — того же посетителя и раньше; id — по моменту; ничего после конца фактов; тексты без внутренних
 *       имён;</li>
 *   <li>коридоры (люди, вне сбоя исправителя): пустая выдача 5–8 %, с опечаткой 10–15 %; в сбой пустых среди опечаток
 *       заметно больше.</li>
 * </ul>
 */
final class SearchChecks {
    private SearchChecks() {
    }

    static void run(GenContext ctx, CheckReport report, SearchStats st) {
        try {
            check(ctx.config().out(), Facts.cutoff(ctx.period()), report, st);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static long key(long session, long seq) {
        return session << 16 | seq;
    }

    static void check(Path dir, long cutoff, CheckReport report, SearchStats st) throws IOException {
        Violations order = new Violations("search_queries: id по моменту, до конца фактов");
        Violations refines = new Violations("search_queries: уточнение — того же посетителя и раньше");
        Violations imp = new Violations("search_impressions: позиции 1…shown без пропусков");
        Violations click = new Violations("search_clicks: товар выдачи на своей позиции, не раньше запроса");
        Violations names = new Violations("search_queries: тексты без внутренних имён");
        Violations tracked = new Violations("search_queries ↔ session_events: каждое search — ровно одна строка "
                + "с тем же моментом и текстом");
        Violations views = new Violations("search_clicks: клик согласившегося — событие view того же товара в тот же момент");
        Violations orders = new Violations("search_clicks: заказ клика содержит товар");
        int ring = 1 << 20;
        long[] visitors = new long[ring];
        LongList tKey = new LongList(), tAt = new LongList(), tText = new LongList();
        LongList vKey = new LongList(), vAt = new LongList(), vProd = new LongList();
        LongList oKey = new LongList();
        Map<String, Boolean> seen = new HashMap<>();
        long rows = 0, clicks = 0;
        try (TsvReader q = TsvReader.open(dir.resolve("search_queries.tsv.gz"));
             TsvReader im = TsvReader.open(dir.resolve("search_impressions.tsv.gz"));
             TsvReader cl = TsvReader.open(dir.resolve("search_clicks.tsv.gz"))) {
            int qId = q.col("id"), qAt = q.col("at"), qVis = q.col("visitor_id"), qSess = q.col("session_id"),
                    qSeq = q.col("event_seq"), qRaw = q.col("query_raw"), qNorm = q.col("query_norm"),
                    qRef = q.col("refines_id"), qShown = q.col("shown"), qFound = q.col("found");
            int iQ = im.col("query_id"), iPos = im.col("position"), iProd = im.col("product_id");
            int cQ = cl.col("query_id"), cPos = cl.col("position"), cProd = cl.col("product_id"), cAt = cl.col("clicked_at"),
                    cView = cl.col("view_seq"), cOrd = cl.col("order_id");
            boolean iHave = im.next(), cHave = cl.next();
            int[] shownProducts = new int[64];
            long prevAt = Long.MIN_VALUE;
            while (q.next()) {
                rows++;
                int id = q.getInt(qId);
                long at = q.getLong(qAt);
                order.check(id == rows && at >= prevAt && at < cutoff, "id " + id + ", момент " + at);
                prevAt = at;
                long vis = q.getLong(qVis);
                visitors[id & (ring - 1)] = vis;
                if (!q.isNull(qRef)) {
                    int ref = q.getInt(qRef);
                    refines.check(ref < id && (id - ref >= ring || visitors[ref & (ring - 1)] == vis), "запрос " + id + " → " + ref);
                }
                for (int c : new int[]{qRaw, qNorm}) {
                    String s = q.get(c);
                    Boolean bad = seen.get(s);
                    if (bad == null) {
                        if (seen.size() > 500_000) seen.clear();
                        seen.put(s, bad = PublicNames.isInternal(s));
                    }
                    if (bad) names.add("запрос " + id);
                }
                int session = q.getInt(qSess, 0);
                if (!q.isNull(qSeq)) {
                    tKey.add(key(session, q.getInt(qSeq)));
                    tAt.add(at);
                    tText.add(RandomStreams.fnv64(q.get(qRaw)));
                }
                int shown = q.getInt(qShown);
                int n = 0;
                while (iHave && im.getInt(iQ) == id) {
                    int pos = im.getInt(iPos);
                    imp.check(pos == n + 1, "запрос " + id + ", позиция " + pos);
                    if (n == shownProducts.length) shownProducts = Arrays.copyOf(shownProducts, n * 2);
                    shownProducts[n++] = im.getInt(iProd);
                    iHave = im.next();
                }
                imp.check(n == shown && shown <= q.getInt(qFound), "запрос " + id + ": показов " + n + " при shown " + shown);
                if (iHave && im.getInt(iQ) < id) imp.add("показ запроса " + im.getInt(iQ) + " без строки запроса");
                while (cHave && cl.getInt(cQ) == id) {
                    clicks++;
                    int pos = cl.getInt(cPos), prod = cl.getInt(cProd);
                    long cat = cl.getLong(cAt);
                    click.check(pos >= 1 && pos <= n && shownProducts[pos - 1] == prod && cat >= at && cat < cutoff,
                            "запрос " + id + ", позиция " + pos + ", товар " + prod);
                    if (!cl.isNull(cView)) {
                        if (session == 0) {
                            views.add("запрос " + id + " без сессии, а клик с view_seq");
                        } else {
                            vKey.add(key(session, cl.getInt(cView)));
                            vAt.add(cat);
                            vProd.add(prod);
                        }
                    }
                    if (!cl.isNull(cOrd)) oKey.add((long) cl.getInt(cOrd) << 32 | prod);
                    cHave = cl.next();
                }
                if (cHave && cl.getInt(cQ) < id) click.add("клик запроса " + cl.getInt(cQ) + " без строки запроса");
            }
            if (iHave) imp.add("показы после последнего запроса");
            if (cHave) click.add("клики после последнего запроса");
        }
        // журнал аналитики: слиянием по (session_id, seq)
        long[][] t = sortBy(tKey, tAt, tText), v = sortBy(vKey, vAt, vProd);
        for (int i = 1; i < t[0].length; i++) {
            if (t[0][i] == t[0][i - 1]) tracked.add("два запроса на событие " + (t[0][i] >>> 16) + "/" + (t[0][i] & 0xffff));
        }
        boolean[] tUsed = new boolean[t[0].length], vUsed = new boolean[v[0].length];
        long searches = 0;
        try (TsvReader e = TsvReader.open(dir.resolve("session_events.tsv.gz"))) {
            int eS = e.col("session_id"), eSeq = e.col("seq"), eAt = e.col("at"), eK = e.col("kind"), eP = e.col("product_id"),
                    eQ = e.col("query");
            int ti = 0, vi = 0;
            while (e.next()) {
                long k = key(e.getInt(eS), e.getInt(eSeq));
                while (ti < t[0].length && t[0][ti] < k) ti++;
                while (vi < v[0].length && v[0][vi] < k) vi++;
                boolean isSearch = e.is(eK, "search");
                if (isSearch) {
                    searches++;
                    if (ti < t[0].length && t[0][ti] == k) {
                        tUsed[ti] = true;
                        tracked.check(t[1][ti] == e.getLong(eAt) && t[2][ti] == RandomStreams.fnv64(e.get(eQ)),
                                "событие " + (k >>> 16) + "/" + (k & 0xffff) + ": другой момент или текст");
                    } else {
                        tracked.add("событие " + (k >>> 16) + "/" + (k & 0xffff) + " без строки запроса");
                    }
                }
                if (vi < v[0].length && v[0][vi] == k) {
                    vUsed[vi] = true;
                    views.check(e.is(eK, "view") && !e.isNull(eP) && e.getInt(eP) == v[2][vi] && e.getLong(eAt) == v[1][vi],
                            "событие " + (k >>> 16) + "/" + (k & 0xffff));
                }
            }
        }
        for (int i = 0; i < tUsed.length; i++) if (!tUsed[i]) tracked.add("запрос на событие " + (t[0][i] >>> 16) + "/" + (t[0][i] & 0xffff) + " — события нет или не search");
        for (int i = 0; i < vUsed.length; i++) if (!vUsed[i]) views.add("клик на событие " + (v[0][i] >>> 16) + "/" + (v[0][i] & 0xffff) + " — события нет");
        // заказы кликов — слиянием по order_items
        long[] ok = oKey.sorted();
        int oi = 0;
        try (TsvReader it = TsvReader.open(dir.resolve("order_items.tsv.gz"))) {
            int cO = it.col("order_id"), cP = it.col("product_id");
            boolean[] hit = new boolean[ok.length];
            while (it.next() && oi < ok.length) {
                long o = it.getInt(cO);
                while (oi < ok.length && (ok[oi] >>> 32) < o) oi++;
                for (int j = oi; j < ok.length && (ok[j] >>> 32) == o; j++) if ((int) ok[j] == it.getInt(cP)) hit[j] = true;
            }
            for (int j = 0; j < ok.length; j++) if (!hit[j]) orders.add("заказ " + (ok[j] >>> 32) + ", товар " + (int) ok[j]);
        }
        order.report(report, "строк " + rows);
        refines.report(report, "");
        imp.report(report, "");
        click.report(report, "кликов " + clicks);
        names.report(report, "");
        tracked.report(report, "событий search " + searches + ", строк с событием " + t[0].length);
        views.report(report, "кликов согласившихся " + v[0].length);
        orders.report(report, "кликов с заказом " + ok.length);
        corridors(report, st);
    }

    static void corridors(CheckReport report, SearchStats st) {
        String d = String.format(Locale.ROOT, "%.2f %%", 100 * st.emptyShare());
        report.expect("search: пустая выдача у людей вне сбоя — 5–8 %", st.emptyShare() >= 0.05 && st.emptyShare() <= 0.08, d);
        d = String.format(Locale.ROOT, "%.2f %%", 100 * st.typoShare());
        report.expect("search: запросов с опечаткой — 10–15 %", st.typoShare() >= 0.10 && st.typoShare() <= 0.15, d);
        d = String.format(Locale.ROOT, "пустых среди опечаток: вне сбоя %.1f %%, в сбой %.1f %% (%d)",
                100 * st.typoEmptyNormal(), 100 * st.typoEmptyBroken(), st.brokenTypo);
        boolean ok = st.typoEmptyNormal() <= 0.4 && (st.brokenTypo < 10 || st.typoEmptyBroken() >= 0.6);
        report.expect("search: сбой исправителя s-2027.06.2 виден", ok, d);
    }

    private static long[][] sortBy(LongList key, LongList a, LongList b) {
        int n = key.size();
        Integer[] ix = new Integer[n];
        for (int i = 0; i < n; i++) ix[i] = i;
        Arrays.sort(ix, (x, y) -> Long.compare(key.get(x), key.get(y)));
        long[][] out = new long[3][n];
        for (int i = 0; i < n; i++) {
            out[0][i] = key.get(ix[i]);
            out[1][i] = a.get(ix[i]);
            out[2][i] = b.get(ix[i]);
        }
        return out;
    }

    /** Растущий массив long. */
    static final class LongList {
        private long[] a = new long[1024];
        private int n;

        void add(long v) {
            if (n == a.length) a = Arrays.copyOf(a, n * 2);
            a[n++] = v;
        }

        long get(int i) {
            return a[i];
        }

        int size() {
            return n;
        }

        long[] sorted() {
            long[] s = Arrays.copyOf(a, n);
            Arrays.sort(s);
            return s;
        }
    }
}
