package io.hammerhall.data.sto.changes;

import io.hammerhall.data.core.cdc.Cdc;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.TsvReader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Самопроверка журнала изменений по тексту выпуска (спецификация Р3.4, §1.4, §6): проверки ядра ({@link Cdc#check} —
 * проигрыш = выпущенные строки, дубли, разделы, транзакции); полнота — каждый заказ, незакрытый к началу окна или
 * менявшийся в окне, каждый платёж и отгрузка с изменением в окне — в журнале; каждое заполнение выпущенного момента
 * ({@code paid_at}, {@code shipped_at}, {@code payments.at} …) в окне — событие ровно в этот момент; каждый переход
 * {@code order_status_log} в окне — событие заказа в ту же секунду; в потерю слота событий нет, а у каждого ключа,
 * изменённого в ней, — инкрементальный снимок.
 */
final class CdcChecks {
    private CdcChecks() {
    }

    /** Поля-моменты, заполнение которых — событие ровно в этот момент (план — {@code estimated_at}, {@code planned_at} — нет). */
    static final String[][] FILLS = {{"created_at", "paid_at", "assembled_at", "shipped_at", "delivered_at", "cancelled_at"},
            {"at"}, {"shipped_at", "delivered_at"}};

    static long h(long a, long b, long c) {
        return Rng.mix64(Rng.mix64(Rng.mix64(a) ^ b) ^ c);
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        long cutoff = Facts.cutoff(ctx.period()), w0 = CdcModule.windowStart(cutoff);
        long g0 = CdcModule.gapFrom(cutoff), g1 = g0 + CdcModule.GAP;
        boolean gap = g0 >= w0 && g1 < cutoff;
        Map<String, String> topics = CdcModule.topics();
        Cdc.Replay rp = Cdc.check(dir, ctx.schema(), topics, w0, cutoff, "cdc", report);

        // события: заполнения моментов, секунды изменений заказов, инкрементальный снимок, события в потере слота
        LongKeys fills = new LongKeys(), orderSecs = new LongKeys(), incremental = new LongKeys();
        long inGap = 0, incr = 0;
        List<String> topicNames = new ArrayList<>(topics.keySet());
        Table ct = ctx.schema().table(Cdc.TABLE);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(
                Files.newInputStream(dir.resolve(Cdc.TABLE + ".tsv.gz")), 1 << 16), StandardCharsets.UTF_8), 1 << 16)) {
            r.readLine();
            int cTopic = ct.indexOf("topic"), cOp = ct.indexOf("op"), cKey = ct.indexOf("key"), cAfter = ct.indexOf("after"),
                    cAt = ct.indexOf("source_at"), cSrc = ct.indexOf("source");
            for (String line; (line = r.readLine()) != null; ) {
                String[] v = line.split("\t", -1);
                if (v[cOp].isEmpty()) continue;
                int ty = topicNames.indexOf(v[cTopic]);
                long id = (Long) ((Map<?, ?>) Json.parse(v[cKey])).get("id");
                long at = Long.parseLong(v[cAt]);
                if (v[cOp].equals("r")) {
                    if (String.valueOf(((Map<?, ?>) Json.parse(v[cSrc])).get("snapshot")).equals("incremental")) {
                        incr++;
                        incremental.add(h(ty, id, 0));
                    }
                    continue;
                }
                if (gap && at >= g0 && at < g1) inGap++;
                if (ty == CdcRows.ORDERS) orderSecs.add(h(id, at, 1));
                Map<?, ?> after = (Map<?, ?>) Json.parse(v[cAfter]);
                String iso = Cdc.iso(at);
                for (int f = 0; f < FILLS[ty].length; f++) {
                    if (iso.equals(after.get(FILLS[ty][f]))) fills.add(h(ty * 16L + f, id, at));
                }
            }
        }

        // выпуск: что обязано быть в журнале
        List<String> miss = new ArrayList<>(), fillBad = new ArrayList<>(), logBad = new ArrayList<>(), incBad = new ArrayList<>();
        long nMiss = 0, nFill = 0, nLog = 0, nInc = 0, fillsChecked = 0, logChecked = 0;
        for (byte ty = 0; ty < 3; ty++) {
            String topic = topicNames.get(ty);
            Table t = ctx.schema().table(CdcRows.TABLES[ty]);
            int[] cols = new int[FILLS[ty].length];
            try (TsvReader r = TsvReader.open(dir.resolve(t.name() + ".tsv.gz"))) {
                for (int f = 0; f < cols.length; f++) cols[f] = r.col(FILLS[ty][f]);
                int cId = r.col("id");
                while (r.next()) {
                    long id = r.getLong(cId);
                    boolean inWin = false, lostHere = false;
                    for (int f = 0; f < cols.length; f++) {
                        if (r.isNull(cols[f])) continue;
                        long x = r.getLong(cols[f]);
                        if (x < w0 || x >= cutoff) continue;
                        inWin = true;
                        if (gap && x >= g0 && x < g1) {
                            lostHere = true;
                            continue;
                        }
                        fillsChecked++;
                        if (!fills.contains(h(ty * 16L + f, id, x)) && nFill++ < 5) {
                            fillBad.add(topic + " " + id + ": " + FILLS[ty][f] + " " + Cdc.iso(x) + " — нет события в этот момент");
                        }
                    }
                    if (inWin && !rp.contains(topic, "{\"id\":" + id + "}") && nMiss++ < 5) {
                        miss.add(topic + " " + id + ": изменение в окне, а в журнале нет");
                    }
                    if (lostHere && !incremental.contains(h(ty, id, 0)) && nInc++ < 5) {
                        incBad.add(topic + " " + id + ": изменение в потере слота без инкрементального снимка");
                    }
                }
            }
        }
        // заказы, незакрытые к началу окна, и переходы журнала статусов в окне
        String ordersTopic = topicNames.get(CdcRows.ORDERS);
        try (TsvReader r = TsvReader.open(dir.resolve("order_status_log.tsv.gz"))) {
            int cO = r.col("order_id"), cAt = r.col("at"), cS = r.col("status");
            long cur = -1;
            String atW0 = null;
            boolean more = r.next();
            while (true) {
                long o = more ? r.getLong(cO) : -1;
                if (o != cur && cur >= 0) {
                    if (atW0 != null && !CdcRows.closed((byte) CdcRows.ORDER_STATUSES.indexOf(atW0))
                            && !rp.contains(ordersTopic, "{\"id\":" + cur + "}") && nMiss++ < 5) {
                        miss.add(ordersTopic + " " + cur + ": незакрыт к началу окна, а в журнале нет");
                    }
                    atW0 = null;
                }
                if (!more) break;
                cur = o;
                long at = r.getLong(cAt);
                if (at < w0) atW0 = r.get(cS);
                else if (at < cutoff && !(gap && at >= g0 && at < g1)) {
                    logChecked++;
                    if (!orderSecs.contains(h(o, at, 1)) && nLog++ < 5) {
                        logBad.add("заказ " + o + ": переход " + r.get(cS) + " в " + Cdc.iso(at) + " — нет события заказа");
                    }
                }
                more = r.next();
            }
        }
        report.expectNone("cdc: в журнале — всё, что незакрыто к началу окна или менялось в окне", nMiss, miss,
                "ключей " + rp.keys());
        report.expectNone("cdc: заполнение выпущенного момента — событие ровно в этот момент", nFill, fillBad,
                "моментов проверено " + fillsChecked);
        report.expectNone("cdc: переход журнала статусов в окне — событие заказа в ту же секунду", nLog, logBad,
                "переходов проверено " + logChecked);
        report.expectNone("cdc: в потерю слота событий нет", inGap, List.of("событий в потере слота: " + inGap),
                gap ? Cdc.iso(g0) + " … " + Cdc.iso(g1) : "потеря слота вне окна");
        report.expectNone("cdc: изменённое в потерю слота — в инкрементальном снимке", nInc, incBad,
                "событий инкрементального снимка " + incr);
        report.expect("cdc: заложенное видно (потеря слота, повтор пачки)", !gap || (incr > 0 && rp.events() > 0),
                ctx.planted().counts().toString());
    }
}
