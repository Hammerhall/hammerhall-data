package io.hammerhall.data.auc.history;

import io.hammerhall.data.auc.world.Horizon;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.RandomStreams;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Самопроверка outbox по тексту выпуска (спецификация Р3.4, §3, §5): каждое событие окна, пересчитанное по
 * {@code lot_events}, {@code bids}, {@code invoices}, {@code payments}, — ровно один {@code id} с тем же агрегатом, видом,
 * моментом и телом (дыр и лишнего нет); повтор {@code id} — та же запись; тема — по виду агрегата, раздел — по
 * {@code aggregateid}, смещения раздела подряд, запись в тему не убывает и не раньше события, до «сейчас»; события
 * агрегата — по порядку; {@code id} — UUID версии 4; повторов — в коридоре.
 */
final class OutboxChecks {
    private OutboxChecks() {
    }

    static final Pattern UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    static long key(int agg, String aggId, String type, long at, String payload) {
        return RandomStreams.fnv64(agg + "|" + aggId + "|" + type + "|" + at + "|" + payload);
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        long now = Horizon.cut(ctx.period()), from = now - OutboxModule.WINDOW_DAYS * 86_400L;
        Map<Long, Integer> expected = new HashMap<>();
        long nFacts = 0;
        for (OutboxFacts.Fact f : OutboxFacts.load(dir, from, now)) {
            expected.merge(key(f.agg(), Long.toString(f.aggId()), OutboxFacts.TYPES.get(f.type()), f.at(), f.payload()), 1, Integer::sum);
            nFacts++;
        }
        Map<String, Long> byId = new HashMap<>();
        Map<String, Long> lastOfAggregate = new HashMap<>();
        List<String> topo = new ArrayList<>(), dup = new ArrayList<>(), extra = new ArrayList<>(), order = new ArrayList<>();
        long[] c = new long[8]; // строк, нарушений темы/раздела/смещений, повторов, разных повторов, лишних, порядка агрегата
        String[] prevTopic = {null};
        long[] prev = {-1, 0, 0}; // раздел, смещение, запись
        List<String> aggs = List.of(HistoryTables.AGGREGATES);
        ClientHistory.lines(dir.resolve("outbox_events.tsv.gz"), (h, f) -> {
            c[0]++;
            String topic = f[h.indexOf("topic")], id = f[h.indexOf("id")], aggId = f[h.indexOf("aggregateid")];
            int agg = aggs.indexOf(f[h.indexOf("aggregatetype")]);
            int part = Integer.parseInt(f[h.indexOf("kafka_partition")]);
            long off = Long.parseLong(f[h.indexOf("kafka_offset")]);
            long created = Long.parseLong(f[h.indexOf("created_at")]) * 1000 + Long.parseLong(f[h.indexOf("created_ms")]);
            long delivered = Long.parseLong(f[h.indexOf("delivered_at")]) * 1000 + Long.parseLong(f[h.indexOf("delivered_ms")]);
            boolean same = topic.equals(prevTopic[0]) && part == prev[0];
            boolean ok = agg >= 0 && topic.equals(OutboxModule.topic(agg)) && part == OutboxModule.partition(Long.parseLong(aggId), agg)
                    && (!same || (off == prev[1] + 1 && delivered >= prev[2])) && delivered >= created && delivered < now * 1000
                    && created >= from * 1000 && created < now * 1000 && UUID.matcher(id).matches();
            if (!ok && c[1]++ < 5) topo.add(topic + "/" + part + "@" + off + ": тема, раздел, смещение, время или id");
            prevTopic[0] = topic;
            prev[0] = part;
            prev[1] = off;
            prev[2] = delivered;
            String type = f[h.indexOf("type")], payload = f[h.indexOf("payload")];
            long k = key(agg, aggId, type, Math.floorDiv(created, 1000), payload) ^ created;
            Long was = byId.putIfAbsent(id, k);
            if (was != null) {
                c[2]++;
                if (was != k && c[3]++ < 5) dup.add("id " + id + ": повтор с другой записью");
                return;
            }
            Integer left = expected.get(k ^ created);
            if (left == null || left == 0) {
                if (c[4]++ < 5) extra.add("id " + id + ": " + type + " " + aggId + " — нет такого события в окне (или второй id)");
            } else {
                expected.put(k ^ created, left - 1);
            }
            Long lastCreated = lastOfAggregate.put(agg + "|" + aggId, created);
            if (lastCreated != null && lastCreated > created && c[5]++ < 5) order.add(agg + " " + aggId + ": события не по порядку");
        });
        long missing = 0;
        for (int v : expected.values()) missing += v;
        double dupShare = byId.isEmpty() ? 0 : 100.0 * c[2] / byId.size();
        report.expectNone("outbox: тема, раздел по aggregateid, смещения подряд, запись не раньше события и до «сейчас», UUID",
                c[1], topo, "строк " + c[0]);
        report.expectNone("outbox: повтор id — та же запись", c[3], dup, String.format(java.util.Locale.ROOT,
                "повторов %d (%.2f %%)", c[2], dupShare));
        report.expectNone("outbox: каждое событие окна — ровно один id, лишних нет", c[4] + missing,
                missing > 0 ? List.of("событий без записи: " + missing) : extra, "событий " + nFacts);
        report.expectNone("outbox: события агрегата — по порядку", c[5], order, "агрегатов " + lastOfAggregate.size());
        report.expect("outbox: повторов — 0,1–0,6 % (у малых — хоть один)", c[2] >= 1 && (nFacts < 50_000 || (dupShare >= 0.1 && dupShare <= 0.6)),
                String.format(java.util.Locale.ROOT, "%.3f %%", dupShare));
    }
}
