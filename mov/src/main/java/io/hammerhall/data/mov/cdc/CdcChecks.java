package io.hammerhall.data.mov.cdc;

import io.hammerhall.data.core.cdc.Cdc;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.mov.site.SiteModule;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Самопроверка журнала изменений по тексту выпуска (спецификация Р3.4, §1.4, §6): проверки ядра ({@link Cdc#check} —
 * проигрыш = выпущенные строки, дубли, разделы, транзакции, надгробия после удалений); полнота — каждая строка
 * {@code subscriptions}, {@code ratings}, {@code collection_items} выпуска — в журнале; у оценки — ровно {@code changes}
 * изменений и одна вставка; оценка на момент рецензии — оценка рецензии; начало подписки и её отмена — события ровно в
 * эти моменты; места подборки после каждой транзакции — 1 … n без повторов; в потерю слота событий нет, а выпущенное,
 * что в неё попало, — в инкрементальном снимке.
 */
final class CdcChecks {
    private CdcChecks() {
    }

    static long h(long a, long b, long c) {
        return Rng.mix64(Rng.mix64(Rng.mix64(a) ^ b) ^ c);
    }

    record ItemEv(long lsn, long tx, int coll, int movie, int pos, boolean del) {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        long cutoff = SiteModule.cutoff(ctx), w0 = ctx.period().startEpoch();
        long g0 = CdcModule.GAP_FROM, g1 = g0 + CdcModule.GAP;
        boolean gap = g0 >= w0 && g1 < cutoff;
        long chunkEnd = g1 + 3 * History.HOUR;
        Map<String, String> topics = CdcModule.topics();
        Cdc.Replay rp = Cdc.check(dir, ctx.schema(), topics, w0, cutoff, "cdc", report);
        List<String> names = new ArrayList<>(topics.keySet());
        Table ct = ctx.schema().table(Cdc.TABLE);

        // рецензии: (автор, фильм) → момент и оценка; оценки выпуска: id → ключ рецензии
        Released reviews = Released.read(dir, "reviews"), ratings = Released.read(dir, "ratings");
        Map<String, long[]> rev = new HashMap<>();
        for (int i = 0; i < reviews.size(); i++) {
            String[] f = reviews.row(i);
            rev.put(f[reviews.col("user_id")] + "|" + f[reviews.col("movie_id")] + "|" + f[reviews.col("original_id")],
                    new long[]{Long.parseLong(f[reviews.col("created_at")]), Long.parseLong(f[reviews.col("rating")])});
        }
        Map<Long, long[]> reviewOf = new HashMap<>();
        Map<Long, Integer> changesOf = new HashMap<>();
        for (int i = 0; i < ratings.size(); i++) {
            String[] f = ratings.row(i);
            long id = Long.parseLong(f[ratings.col("id")]);
            changesOf.put(id, Integer.parseInt(f[ratings.col("changes")]));
            long[] r = rev.get(f[ratings.col("user_id")] + "|" + f[ratings.col("movie_id")] + "|" + f[ratings.col("original_id")]);
            if (r != null) reviewOf.put(id, r);
        }

        LongKeys seen = new LongKeys(), fills = new LongKeys(), incremental = new LongKeys();
        Map<Long, int[]> perRating = new HashMap<>(); // {вставок, правок}
        Map<Long, List<long[]>> history = new HashMap<>(); // оценка с рецензией: {момент, оценка}
        List<ItemEv> items = new ArrayList<>();
        java.util.Set<Integer> lossCollections = new java.util.HashSet<>();
        long inGap = 0, renewals = 0, deletes = 0, redelivered = 0;
        try (BufferedReader r = Released.open(dir.resolve(Cdc.TABLE + ".tsv.gz"))) {
            r.readLine();
            int cTopic = ct.indexOf("topic"), cOp = ct.indexOf("op"), cKey = ct.indexOf("key"), cAfter = ct.indexOf("after"),
                    cBefore = ct.indexOf("before"), cAt = ct.indexOf("source_at"), cSrc = ct.indexOf("source"),
                    cLsn = ct.indexOf("lsn"), cTx = ct.indexOf("tx_id");
            for (String line; (line = r.readLine()) != null; ) {
                String[] v = line.split("\t", -1);
                if (v[cOp].isEmpty()) continue;
                int ty = names.indexOf(v[cTopic]);
                long lsn = Long.parseLong(v[cLsn]);
                long keyH = Cdc.h64(v[cKey]);
                if (!seen.add(Rng.mix64(lsn) ^ keyH ^ ty)) {
                    redelivered++;
                    continue;
                }
                char op = v[cOp].charAt(0);
                long at = Long.parseLong(v[cAt]);
                if (op == 'r') {
                    if (String.valueOf(((Map<?, ?>) Json.parse(v[cSrc])).get("snapshot")).equals("incremental")) {
                        incremental.add(h(ty, keyH, 0));
                    }
                } else if (gap && at >= g0 && at < g1) {
                    inGap++;
                }
                Map<?, ?> after = op == 'd' ? null : (Map<?, ?>) Json.parse(v[cAfter]);
                if (after != null) {
                    String iso = Cdc.iso(at);
                    for (String f : List.of("started_at", "cancelled_at", "rated_at", "added_at")) {
                        if (iso.equals(after.get(f))) fills.add(h(ty, keyH, f.hashCode()));
                    }
                }
                if (ty == History.SUBS && op == 'u') {
                    Map<?, ?> before = (Map<?, ?>) Json.parse(v[cBefore]);
                    if (String.valueOf(after.get("ends_at")).compareTo(String.valueOf(before.get("ends_at"))) > 0) renewals++;
                } else if (ty == History.RATINGS) {
                    long id = (Long) after.get("id");
                    int[] c = perRating.computeIfAbsent(id, k -> new int[2]);
                    if (op == 'u') c[1]++;
                    else if (op == 'c' || !String.valueOf(((Map<?, ?>) Json.parse(v[cSrc])).get("snapshot")).equals("incremental")) c[0]++;
                    if (reviewOf.containsKey(id)) {
                        history.computeIfAbsent(id, k -> new ArrayList<>()).add(new long[]{lsn, at, (Long) after.get("rating")});
                    }
                } else if (ty == History.ITEMS) {
                    Map<?, ?> k = (Map<?, ?>) Json.parse(v[cKey]);
                    int coll = ((Long) k.get("collection_id")).intValue(), movie = ((Long) k.get("movie_id")).intValue();
                    if (op == 'd') deletes++;
                    if (op == 'r') lossCollections.add(coll);
                    items.add(new ItemEv(lsn, Long.parseLong(v[cTx]), coll, movie,
                            op == 'd' ? 0 : ((Long) after.get("position")).intValue(), op == 'd'));
                }
            }
        }

        // выпуск: каждая строка — в журнале; моменты начала, отмены, оценки, добавления — события в этот момент
        List<String> miss = new ArrayList<>(), fillBad = new ArrayList<>(), incBad = new ArrayList<>(), rateBad = new ArrayList<>();
        long nMiss = 0, nFill = 0, nInc = 0, nRate = 0, keys = 0, fillsChecked = 0;
        String[][] fillCols = {{"started_at", "cancelled_at"}, {"rated_at"}, {"added_at"}};
        for (int ty = 0; ty < 3; ty++) {
            Table t = ctx.schema().table(History.TABLES[ty]);
            Released rel = Released.read(dir, t.name());
            for (int i = 0; i < rel.size(); i++) {
                String[] f = rel.row(i);
                String keyJson = Json.compact(Cdc.key(t, f));
                long keyH = Cdc.h64(keyJson);
                keys++;
                if (!rp.contains(names.get(ty), keyJson) && nMiss++ < 5) miss.add(names.get(ty) + " " + keyJson + ": нет в журнале");
                for (String fc : fillCols[ty]) {
                    String x = f[rel.col(fc)];
                    if (x.isEmpty()) continue;
                    long at = Long.parseLong(x);
                    if (at < w0 || at >= cutoff) continue;
                    if (gap && at >= g0 && at < g1) {
                        if (!incremental.contains(h(ty, keyH, 0)) && nInc++ < 5) incBad.add(names.get(ty) + " " + keyJson + ": " + fc + " в потерю слота без снимка");
                        continue;
                    }
                    fillsChecked++;
                    if (!fills.contains(h(ty, keyH, fc.hashCode())) && nFill++ < 5) {
                        fillBad.add(names.get(ty) + " " + keyJson + ": " + fc + " " + Cdc.iso(at) + " — нет события в этот момент");
                    }
                }
            }
        }
        for (Map.Entry<Long, Integer> e : changesOf.entrySet()) {
            int[] c = perRating.get(e.getKey());
            if (incremental.contains(h(History.RATINGS, Cdc.h64("{\"id\":" + e.getKey() + "}"), 0))) continue;
            if ((c == null || c[0] != 1 || c[1] != e.getValue()) && nRate++ < 5) {
                rateBad.add("оценка " + e.getKey() + ": вставок и правок " + (c == null ? "нет" : c[0] + ", " + c[1]) + ", changes " + e.getValue());
            }
        }
        // оценка на момент рецензии = оценка рецензии
        List<String> revBad = new ArrayList<>();
        long nRev = 0, revChecked = 0;
        for (Map.Entry<Long, List<long[]>> e : history.entrySet()) {
            long[] rv = reviewOf.get(e.getKey());
            if (gap && rv[0] >= g0 && rv[0] < chunkEnd) continue;
            List<long[]> l = e.getValue();
            l.sort(Comparator.comparingLong(a -> a[0]));
            long val = -1;
            for (long[] x : l) if (x[1] <= rv[0]) val = x[2];
            revChecked++;
            if (val != rv[1] && nRev++ < 5) revBad.add("оценка " + e.getKey() + ": на момент рецензии " + val + ", в рецензии " + rv[1]);
        }
        // места подборки после каждой транзакции — 1 … n
        items.sort(Comparator.comparingLong(ItemEv::lsn));
        Map<Integer, Map<Integer, Integer>> state = new HashMap<>();
        List<String> posBad = new ArrayList<>();
        long nPos = 0, txChecked = 0;
        for (int a = 0; a < items.size(); ) {
            int b = a;
            while (b < items.size() && items.get(b).tx() == items.get(a).tx()) b++;
            java.util.Set<Integer> touched = new java.util.TreeSet<>();
            for (int j = a; j < b; j++) {
                ItemEv x = items.get(j);
                Map<Integer, Integer> m = state.computeIfAbsent(x.coll(), k -> new HashMap<>());
                if (x.del()) m.remove(x.movie());
                else m.put(x.movie(), x.pos());
                touched.add(x.coll());
            }
            for (int coll : touched) {
                if (lossCollections.contains(coll)) continue;
                Map<Integer, Integer> m = state.get(coll);
                boolean ok = true;
                boolean[] seenPos = new boolean[m.size() + 1];
                for (int p : m.values()) {
                    if (p < 1 || p > m.size() || seenPos[p]) ok = false;
                    else seenPos[p] = true;
                }
                txChecked++;
                if (!ok && nPos++ < 5) posBad.add("подборка " + coll + ": места " + new java.util.TreeMap<>(m));
            }
            a = b;
        }
        report.expectNone("cdc: каждая строка подписок, оценок и подборок выпуска — в журнале", nMiss, miss, "ключей " + keys);
        report.expectNone("cdc: начало подписки, отмена, оценка, добавление — событие ровно в этот момент", nFill, fillBad,
                "моментов проверено " + fillsChecked);
        report.expectNone("cdc: оценка — одна вставка и ровно changes правок", nRate, rateBad, "оценок " + changesOf.size());
        report.expectNone("cdc: оценка на момент рецензии — оценка рецензии", nRev, revBad, "рецензий проверено " + revChecked);
        report.expectNone("cdc: места подборки после каждой транзакции — 1 … n", nPos, posBad,
                "проверено " + txChecked + ", удалений " + deletes);
        report.expectNone("cdc: в потерю слота событий нет", inGap, List.of("событий в потере слота: " + inGap),
                gap ? Cdc.iso(g0) + " … " + Cdc.iso(g1) : "потеря слота вне окна");
        report.expectNone("cdc: выпущенное в потерю слота — в инкрементальном снимке", nInc, incBad,
                "ключей инкрементального снимка " + incremental.size());
        report.expect("cdc: продления подписок и повтор пачки видны", renewals > 0 && redelivered > 0,
                "продлений " + renewals + ", повторно отправлено " + redelivered + "; " + ctx.planted().counts());
    }
}
