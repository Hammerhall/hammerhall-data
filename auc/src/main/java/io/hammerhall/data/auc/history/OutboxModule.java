package io.hammerhall.data.auc.history;

import io.hammerhall.data.auc.money.MoneyModule;
import io.hammerhall.data.auc.world.Horizon;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Модуль {@code outbox} ({@code auc-gen 0.2.0}): outbox торгов за 30 суток до «сейчас» — как записи темы Kafka после
 * Debezium Outbox Event Router ({@code outbox_events}): {@code id} (UUID), {@code aggregatetype}, {@code aggregateid},
 * {@code type}, {@code payload} (JSON). События — {@link OutboxFacts}. Тема — {@code outbox.event.<aggregatetype>}, 3
 * раздела по хешу {@code aggregateid}; ретранслятор один: в разделе события идут по моменту, запись в тему не раньше
 * события. Заложено: ≈ 0,3 % событий доставлены дважды (тот же {@code id}, новое смещение — после перезапуска
 * ретранслятора); дыр нет. Потоки — {@code outbox.*}.
 */
public final class OutboxModule implements Module {
    public static final String NAME = "outbox";
    static final int PARTITIONS = 3, WINDOW_DAYS = 30;
    static final double DUPLICATE = 0.003;

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(MoneyModule.NAME);
    }

    @Override
    public List<String> tables() {
        return HistoryTables.OUTBOX;
    }

    static String topic(int agg) {
        return "outbox.event." + HistoryTables.AGGREGATES[agg];
    }

    static int partition(long aggId, int agg) {
        return Math.floorMod(Rng.mix64(aggId * 0x9E3779B97F4A7C15L + agg), PARTITIONS);
    }

    /** UUID версии 4 из потока: 128 бит, версия и вариант — по RFC 9562. */
    static String uuid(Rng r) {
        long hi = (r.nextLong() & 0xffffffffffff0fffL) | 0x0000000000004000L;
        long lo = (r.nextLong() & 0x3fffffffffffffffL) | 0x8000000000000000L;
        String h = String.format(Locale.ROOT, "%016x%016x", hi, lo);
        return h.substring(0, 8) + "-" + h.substring(8, 12) + "-" + h.substring(12, 16) + "-" + h.substring(16, 20) + "-"
                + h.substring(20);
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        long now = Horizon.cut(ctx.period()), from = now - WINDOW_DAYS * 86_400L;
        List<OutboxFacts.Fact> facts = OutboxFacts.load(ctx.config().out(), from, now);
        RandomStreams.Stream stId = ctx.stream("outbox.id"), stMs = ctx.stream("outbox.ms"), stLag = ctx.stream("outbox.lag"),
                stDup = ctx.stream("outbox.duplicate");
        int n = facts.size();
        long[] created = new long[n], delivered = new long[n];
        String[] ids = new String[n];
        byte[] part = new byte[n];
        for (int i = 0; i < n; i++) {
            OutboxFacts.Fact f = facts.get(i);
            long key = f.aggId() * 256 + f.type() * 4 + f.agg();
            int ms = f.ms() >= 0 ? f.ms() : stMs.at(key, f.at()).nextInt(1000);
            created[i] = f.at() * 1000 + ms;
            ids[i] = uuid(stId.at(key, f.at(), f.payload().hashCode()));
            part[i] = (byte) partition(f.aggId(), f.agg());
            Rng r = stLag.at(key, f.at());
            long lag = r.chance(0.002) ? 5_000 + r.nextInt(55_000) : (long) Math.min(4_000, 15 + r.logNormal(180, 0.6));
            delivered[i] = created[i] + lag;
        }
        // в разделе — по моменту события (один ретранслятор читает outbox по порядку фиксации)
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.<Integer>comparingInt(i -> facts.get(i).agg()).thenComparingInt(i -> part[i])
                .thenComparingLong(i -> created[i]).thenComparingLong(i -> facts.get(i).aggId())
                .thenComparingInt(i -> facts.get(i).type()));
        long nowMs = now * 1000 - 1;
        long[][] last = new long[4][PARTITIONS];
        for (int i : idx) {
            OutboxFacts.Fact f = facts.get(i);
            long d = Math.min(Math.max(delivered[i], last[f.agg()][part[i]]), nowMs);
            delivered[i] = d;
            last[f.agg()][part[i]] = d;
        }
        // повторная доставка: то же событие ещё раз — через 30 с … 10 мин (после перезапуска ретранслятора)
        List<long[]> rows = new ArrayList<>(); // {индекс события, время записи, копия}
        for (int i : idx) rows.add(new long[]{i, delivered[i], 0});
        int nDup = 0;
        for (int i : idx) {
            Rng r = stDup.at(facts.get(i).aggId() * 256 + facts.get(i).type() * 4 + facts.get(i).agg(), facts.get(i).at());
            if (!r.chance(DUPLICATE)) continue;
            long d = Math.min(delivered[i] + 30_000 + r.nextInt(570_000), nowMs);
            rows.add(new long[]{i, d, 1});
            nDup++;
            ctx.planted().add("outbox_duplicate", nDup);
        }
        rows.sort(Comparator.<long[]>comparingInt(x -> facts.get((int) x[0]).agg()).thenComparingInt(x -> part[(int) x[0]])
                .thenComparingLong(x -> x[1]).thenComparingLong(x -> x[2]).thenComparingLong(x -> created[(int) x[0]])
                .thenComparingLong(x -> facts.get((int) x[0]).aggId()).thenComparingInt(x -> facts.get((int) x[0]).type()));
        // темы — в порядке имени (как ключ таблицы): bid, invoice, lot, payment
        Integer[] byTopic = {0, 1, 2, 3};
        Arrays.sort(byTopic, Comparator.comparing(OutboxModule::topic));
        Rng offR = ctx.stream("outbox.offsets").at(from);
        long[][] next = new long[4][PARTITIONS];
        for (int a = 0; a < 4; a++) for (int p = 0; p < PARTITIONS; p++) next[a][p] = 10_000L * (1 + offR.nextInt(90)) + offR.nextInt(10_000);
        TableSink t = ctx.streamSink("outbox_events");
        long[] perAgg = new long[4];
        for (int a : byTopic) {
            for (long[] x : rows) {
                OutboxFacts.Fact f = facts.get((int) x[0]);
                if (f.agg() != a) continue;
                int i = (int) x[0], p = part[i];
                t.add(topic(a), (short) p, next[a][p]++, ids[i], HistoryTables.AGGREGATES[a], Long.toString(f.aggId()),
                        OutboxFacts.TYPES.get(f.type()), f.payload(), Math.floorDiv(created[i], 1000),
                        (short) Math.floorMod(created[i], 1000), Math.floorDiv(x[1], 1000), (short) Math.floorMod(x[1], 1000));
                perAgg[a]++;
            }
        }
        ctx.close("outbox_events");
        ran = true;
        ctx.log("outbox: событий " + n + " (лоты " + perAgg[0] + ", ставки " + perAgg[1] + ", счета " + perAgg[2] + ", платежи "
                + perAgg[3] + " — с повторами), повторно доставлено " + nDup);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("outbox: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            OutboxChecks.run(ctx, report);
        } catch (IOException e) {
            report.fail("outbox: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("outbox_events", "aggregatetype", "lot"),
                Aggregate.countEq("outbox_events", "aggregatetype", "bid"),
                Aggregate.countEq("outbox_events", "aggregatetype", "invoice"),
                Aggregate.countEq("outbox_events", "aggregatetype", "payment"), Aggregate.distinct("outbox_events", "id"));
    }
}
