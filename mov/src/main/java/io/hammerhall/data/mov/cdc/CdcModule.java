package io.hammerhall.data.mov.cdc;

import io.hammerhall.data.core.cdc.Cdc;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.mov.site.SiteModule;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.nulls;

/**
 * Модуль {@code cdc} ({@code mov-gen 0.3.0}): журнал изменений «Свартальвхейма» ({@code cdc_events}) — подписки,
 * оценки и фильмы подборок за всё окно в конверте Debezium (ядро, {@link Cdc}). Модуль расширения: идёт последним,
 * всё берёт из опубликованных таблиц прогона ({@link History}), случайность — потоки {@code cdc.*}.
 *
 * <ul>
 *   <li>Снимок ({@code r}) на 01.10.2025 — подписки, шедшие на начало окна; дальше — поток: изменения одной подписки,
 *       оценки, подборки в одну секунду — одна транзакция; {@code lsn} растёт по транзакциям.</li>
 *   <li>Тема на таблицу ({@code svartalfheim.public.subscriptions} …), 3 раздела, раздел — по хешу ключа; смещения
 *       подряд. {@code subscriptions} и {@code ratings} — {@code REPLICA IDENTITY FULL} (в {@code before} вся прежняя
 *       строка), {@code collection_items} — {@code DEFAULT} (только ключ); после удаления — надгробие.</li>
 *   <li>Заложено ({@code Planted}, словами — в SOURCE.md): потеря слота репликации на 40 минут (событий нет, затем
 *       инкрементальный снимок затронутых ключей), два падения коннектора с повтором пачки (те же {@code lsn}), редкие
 *       перестановки соседей в разделе, вечер с отставанием одного раздела темы оценок на 2–15 минут.</li>
 * </ul>
 * Проигрыш по {@code lsn} с отсевом дублей даёт ровно выпущенные строки (проверка ядра {@link Cdc#check}).
 */
public final class CdcModule implements Module {
    public static final String NAME = "cdc";
    public static final List<String> TABLES = List.of(Cdc.TABLE);
    static final Cdc.Connector CONNECTOR = new Cdc.Connector("svartalfheim", "svartalfheim", "2.7.4.Final");
    static final int PARTITIONS = 3;
    static final long DAY = History.DAY, HOUR = History.HOUR, MIN = History.MIN;
    /** Потеря слота: 17.11.2026 18:10–18:50 UTC (вечер — оценок больше). */
    static final long GAP_FROM = Instant.parse("2026-11-17T18:10:00Z").getEpochSecond(), GAP = 40 * MIN;
    /** Падения коннектора: момент и сколько последних событий потока отправлено повторно (у full; меньше — по доле). */
    static final long[][] CRASHES = {{Instant.parse("2026-04-18T11:42:00Z").getEpochSecond(), 1500},
            {Instant.parse("2027-03-05T19:07:00Z").getEpochSecond(), 900}};
    static final long RESTART = 75;
    /** Вечер отставания раздела 1 темы оценок: 18.02.2027 с 17:30 UTC, 3,5 часа, пик — 15 минут. */
    static final long LAG_FROM = Instant.parse("2027-02-18T17:30:00Z").getEpochSecond(), LAG = 3 * HOUR + 30 * MIN;
    static final boolean[] FULL_IDENTITY = {true, true, false};

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(SiteModule.NAME);
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    static String topic(int type) {
        return CONNECTOR.topic("public", History.TABLES[type]);
    }

    /** Темы журнала → таблицы выпуска. */
    static Map<String, String> topics() {
        Map<String, String> m = new LinkedHashMap<>();
        for (int t = 0; t < History.TABLES.length; t++) m.put(topic(t), History.TABLES[t]);
        return m;
    }

    static int partition(long key, int type) {
        return Math.floorMod(Rng.mix64(key * 0x9E3779B97F4A7C15L + type), PARTITIONS);
    }

    static final byte STREAM = 0, SNAPSHOT = 1, SNAPSHOT_LAST = 2, INCREMENTAL = 3, TOMBSTONE = 4;

    /** События журнала — массивами; образ — изменение истории ({@link History.Change}). */
    static final class Events {
        int n;
        History.Change[] ch = new History.Change[1 << 12];
        byte[] snap = new byte[1 << 12], part = new byte[1 << 12];
        int[] t = new int[1 << 12], total = new int[1 << 12], coll = new int[1 << 12];
        short[] ms = new short[1 << 12];
        long[] lsn = new long[1 << 12], tx = new long[1 << 12], commit = new long[1 << 12], prev = new long[1 << 12],
                emitted = new long[1 << 12];

        int add(History.Change c, int at, byte kind) {
            if (n == ch.length) {
                int cap = n * 2;
                ch = Arrays.copyOf(ch, cap);
                snap = Arrays.copyOf(snap, cap);
                part = Arrays.copyOf(part, cap);
                t = Arrays.copyOf(t, cap);
                total = Arrays.copyOf(total, cap);
                coll = Arrays.copyOf(coll, cap);
                ms = Arrays.copyOf(ms, cap);
                lsn = Arrays.copyOf(lsn, cap);
                tx = Arrays.copyOf(tx, cap);
                commit = Arrays.copyOf(commit, cap);
                prev = Arrays.copyOf(prev, cap);
                emitted = Arrays.copyOf(emitted, cap);
            }
            ch[n] = c;
            t[n] = at;
            snap[n] = kind;
            part[n] = (byte) partition(c.key(), c.type());
            return n++;
        }

        int copy(int i) {
            int j = add(ch[i], t[i], snap[i]);
            total[j] = total[i];
            coll[j] = coll[i];
            ms[j] = ms[i];
            lsn[j] = lsn[i];
            tx[j] = tx[i];
            commit[j] = commit[i];
            prev[j] = prev[i];
            return j;
        }

        long sourceMs(int i) {
            return t[i] * 1000L + ms[i];
        }

        boolean delete(int i) {
            return snap[i] != TOMBSTONE && ch[i].op() == 'd';
        }
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        long cutoff = SiteModule.cutoff(ctx), w0 = ctx.period().startEpoch();
        long g0 = GAP_FROM, g1 = g0 + GAP;
        boolean gapInWindow = g0 >= w0 && g1 < cutoff;
        History h = new History(w0, cutoff, gapInWindow ? g0 : Long.MAX_VALUE, gapInWindow ? g1 : Long.MAX_VALUE);
        h.subscriptions(ctx.config().out(), ctx.stream("cdc.subscriptions"));
        h.ratings(ctx.config().out(), ctx.stream("cdc.ratings"));
        h.collectionItems(ctx.config().out(), ctx.stream("cdc.collections"));
        h.sort();
        ctx.log("cdc: окно " + Cdc.iso(w0) + " … " + Cdc.iso(cutoff) + "; " + h + "; убрано фильмов подборок " + h.removedItems
                + ", подъёмов " + h.moves + ", сортировок " + h.sorts + "; оценок с правкой на момент рецензии " + h.reviewPinned
                + ", вне соседей " + h.ratingFallback + "; расхождений истории с выпуском " + h.mismatches + " " + h.mismatchExamples);
        for (long k = 0; k < h.removedItems; k++) ctx.planted().add("cdc_item_removed", k);
        for (long k = 0; k < h.moves; k++) ctx.planted().add("cdc_item_moved", k);

        // 1. снимок на начало окна и потеря слота: изменения в [g0, g1) пропадают, их ключи — в инкрементальный снимок
        Events ev = new Events();
        RandomStreams.Stream stTx = ctx.stream("cdc.tx"), stLag = ctx.stream("cdc.lag");
        Rng lsnR = ctx.stream("cdc.lsn").at(w0);
        long lsn = 0x16_0000_0000L + lsnR.between(0, 1 << 24), txId = 1_200_000L + lsnR.between(0, 100_000);
        long snapLsn = lsn, snapTx = txId;
        List<History.Change> stream = new ArrayList<>();
        Map<Long, History.Change> lost = new LinkedHashMap<>();
        for (History.Change c : h.changes) {
            if (c.op() == 'r') {
                int i = ev.add(c, (int) (w0 - 1), SNAPSHOT);
                ev.lsn[i] = snapLsn;
                ev.tx[i] = snapTx;
                ev.prev[i] = snapLsn;
            } else if (gapInWindow && c.t() >= g0 && c.t() < g1) {
                lost.put(((long) c.type() << 60) ^ c.key(), c);
            } else {
                stream.add(c);
            }
        }
        int nSnap = ev.n;
        if (nSnap > 0) ev.snap[nSnap - 1] = SNAPSHOT_LAST;
        long snapEnd = w0 * 1000L + 1500 + nSnap / 2;
        for (int i = 0; i < nSnap; i++) ev.emitted[i] = w0 * 1000L + 1500 + i / 2;
        long nLost = 0;
        for (History.Change c : h.changes) if (gapInWindow && c.op() != 'r' && c.t() >= g0 && c.t() < g1) nLost++;
        lsn += 1024;
        txId += 1;
        // ключи потери: образ — на момент чанка (последнее изменение не позже него)
        List<History.Change> lostKeys = new ArrayList<>(lost.values());
        lostKeys.sort(Comparator.comparingInt(History.Change::type).thenComparingLong(History.Change::key));
        long chunk0 = g1 + 9 * MIN;
        int chunkSize = 256, nChunks = (lostKeys.size() + chunkSize - 1) / chunkSize;

        // 2. поток: транзакции по секундам (группа — подписка, оценка, подборка); снимок чанками — в своей секунде
        long prevCommit = snapLsn;
        int nIncr = 0, ci = 0, nextChunk = 0;
        while (ci < stream.size() || nextChunk < nChunks) {
            long sec = ci < stream.size() ? stream.get(ci).t() : Long.MAX_VALUE;
            long chunkSec = nextChunk < nChunks ? chunk0 + 4L * nextChunk : Long.MAX_VALUE;
            if (chunkSec < sec) {
                txId += 1;
                lsn += 300;
                int from = nextChunk * chunkSize, to = Math.min(lostKeys.size(), from + chunkSize);
                for (int j = from; j < to; j++) {
                    History.Change at = imageAt(h, lostKeys.get(j), chunkSec);
                    if (at == null || at.op() == 'd') continue;
                    int i = ev.add(at, (int) chunkSec, INCREMENTAL);
                    ev.ms[i] = 999;
                    ev.lsn[i] = lsn;
                    ev.tx[i] = txId;
                    ev.prev[i] = prevCommit;
                    nIncr++;
                    ctx.planted().add("cdc_incremental_snapshot", ((long) at.type() << 56) ^ at.key());
                }
                lsn += 100;
                nextChunk++;
                continue;
            }
            int cj = ci;
            while (cj < stream.size() && stream.get(cj).t() == sec) cj++;
            List<int[]> txs = new ArrayList<>();
            for (int a = ci; a < cj; ) {
                int b = a;
                while (b < cj && stream.get(b).type() == stream.get(a).type() && stream.get(b).group() == stream.get(a).group()) b++;
                Rng r = stTx.at(sec, stream.get(a).group() * 4 + stream.get(a).type());
                txs.add(new int[]{r.between(0, 998), a, b});
                a = b;
            }
            txs.sort(Comparator.<int[]>comparingInt(x -> x[0]).thenComparingInt(x -> x[1]));
            for (int[] x : txs) {
                History.Change c0 = stream.get(x[1]);
                Rng r = stTx.at(sec, c0.group() * 4 + c0.type(), 1);
                txId += 1 + r.nextInt(3);
                lsn += 200 + r.nextInt(6000);
                int first = ev.n;
                int[] perTable = new int[3];
                for (int a = x[1]; a < x[2]; a++) {
                    History.Change c = stream.get(a);
                    lsn += 120 + r.nextInt(400);
                    int i = ev.add(c, c.t(), STREAM);
                    ev.ms[i] = (short) x[0];
                    ev.lsn[i] = lsn;
                    ev.tx[i] = txId;
                    ev.total[i] = a - x[1] + 1;
                    ev.coll[i] = ++perTable[c.type()];
                    ev.prev[i] = prevCommit;
                }
                long commit = lsn + 56;
                for (int i = first; i < ev.n; i++) ev.commit[i] = commit;
                prevCommit = commit;
                lsn = commit;
            }
            ci = cj;
        }
        int nStream = ev.n;

        // 3. время записи в тему
        for (int i = nSnap; i < nStream; i++) {
            Rng r = stLag.at(ev.lsn[i], ev.ch[i].type(), ev.ch[i].key());
            long lag = ev.snap[i] == INCREMENTAL ? 20 + r.nextInt(400) : (long) Math.min(5000, 20 + r.logNormal(220, 0.7));
            ev.emitted[i] = Math.max(ev.sourceMs(i) + lag, snapEnd + 1);
        }
        long l0 = LAG_FROM, l1 = l0 + LAG;
        int nLag = 0;
        for (int i = nSnap; i < nStream; i++) {
            if (ev.ch[i].type() != History.RATINGS || ev.part[i] != 1 || ev.t[i] < l0 || ev.t[i] >= l1) continue;
            double x = (ev.t[i] - l0) / (double) LAG;
            long lag = (long) ((2 + 13 * (1 - Math.abs(2 * x - 1))) * 60_000) + stLag.at(ev.lsn[i], 7).nextInt(20_000);
            ev.emitted[i] = Math.max(ev.emitted[i], ev.sourceMs(i) + lag);
            if (lag >= 120_000) {
                nLag++;
                ctx.planted().add("cdc_partition_lag", ev.lsn[i]);
            }
        }
        // падения коннектора: последние K событий потока до падения — ещё раз после перезапуска (у малых — не меньше трёх)
        double scale = ctx.profile().scale();
        int nDup = 0;
        for (long[] cr : CRASHES) {
            long k = cr[0];
            if (k < w0 || k >= cutoff) continue;
            int want = (int) Math.max(3, Math.round(cr[1] * scale));
            List<Integer> batch = new ArrayList<>();
            for (int i = nStream - 1; i >= nSnap && batch.size() < want; i--) {
                if (ev.snap[i] == STREAM && ev.t[i] < k) batch.add(i);
            }
            batch.sort(Comparator.comparingLong(i -> ev.lsn[i]));
            long when = (k + RESTART) * 1000L;
            for (int i : batch) {
                int j = ev.copy(i);
                ev.emitted[j] = when;
                when += 2;
                nDup++;
                ctx.planted().add("cdc_redelivered", ev.lsn[i] * 4 + ev.ch[i].type());
            }
            for (int i = nSnap; i < nStream; i++) {
                if (ev.t[i] >= k && ev.t[i] < k + RESTART) ev.emitted[i] = Math.max(ev.emitted[i], when + (ev.sourceMs(i) - k * 1000L) / 100);
            }
        }
        // один поток коннектора: в разделе записи идут по lsn — время записи не убывает (кроме повторно отправленных)
        long[][] last = new long[3][PARTITIONS];
        for (int i = 0; i < nStream; i++) {
            int ty = ev.ch[i].type();
            long e = Math.max(ev.emitted[i], last[ty][ev.part[i]]);
            ev.emitted[i] = e;
            last[ty][ev.part[i]] = e;
        }
        // надгробия: после каждого удаления (и его повтора) — ключ без значения, следом в том же разделе
        int nAll = ev.n;
        for (int i = 0; i < nAll; i++) {
            if (!ev.delete(i)) continue;
            int j = ev.add(ev.ch[i], ev.t[i], TOMBSTONE);
            ev.lsn[j] = ev.lsn[i];
            ev.emitted[j] = ev.emitted[i];
        }

        // 4. порядок в разделе — по времени записи (ничья — по lsn, надгробие — за удалением); перестановки; смещения
        Integer[] idx = new Integer[ev.n];
        for (int i = 0; i < ev.n; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.<Integer>comparingInt(i -> ev.ch[i].type()).thenComparingInt(i -> ev.part[i])
                .thenComparingLong(i -> ev.emitted[i]).thenComparingLong(i -> ev.lsn[i])
                .thenComparingInt(i -> ev.snap[i] == TOMBSTONE ? 1 : 0).thenComparingInt(i -> i));
        RandomStreams.Stream stSwap = ctx.stream("cdc.swap");
        int nSwap = 0;
        for (int p = 0; p + 1 < idx.length; p++) {
            int a = idx[p], b = idx[p + 1];
            if (ev.ch[a].type() != ev.ch[b].type() || ev.part[a] != ev.part[b] || ev.snap[a] != STREAM || ev.snap[b] != STREAM
                    || ev.delete(a) || ev.delete(b)) continue;
            if (ev.lsn[a] == ev.lsn[b] || !stSwap.at(ev.lsn[a], ev.ch[a].type()).chance(0.0005)) continue;
            long ea = ev.emitted[a], eb = ev.emitted[b];
            idx[p] = b;
            idx[p + 1] = a;
            ev.emitted[b] = ea;
            ev.emitted[a] = eb;
            nSwap++;
            ctx.planted().add("cdc_reordered", ev.lsn[b] * 4 + ev.ch[b].type());
            p++;
        }

        // 5. запись: темы — в порядке имени, раздел, смещение
        TableSink out = ctx.streamSink(Cdc.TABLE);
        Rng offR = ctx.stream("cdc.offsets").at(w0);
        long[][] next = new long[3][PARTITIONS];
        for (int ty = 0; ty < 3; ty++) for (int p = 0; p < PARTITIONS; p++) next[ty][p] = 100_000L * (1 + offR.nextInt(40)) + offR.nextInt(100_000);
        Integer[] byTopic = {0, 1, 2};
        Arrays.sort(byTopic, Comparator.comparing(CdcModule::topic));
        List<List<Integer>> perTopic = new ArrayList<>();
        for (int i = 0; i < 3; i++) perTopic.add(new ArrayList<>());
        for (Integer i : idx) perTopic.get(ev.ch[i].type()).add(i);
        Table[] tables = new Table[3];
        for (int ty = 0; ty < 3; ty++) tables[ty] = ctx.schema().table(History.TABLES[ty]);
        long written = 0, tombs = 0;
        for (int ty : byTopic) {
            Table tb = tables[ty];
            String topic = topic(ty);
            for (int i : perTopic.get(ty)) {
                History.Change c = ev.ch[i];
                int p = ev.part[i];
                long off = next[ty][p]++;
                String[] img = c.image().split("\t", -1);
                long emittedMs = ev.emitted[i];
                if (ev.snap[i] == TOMBSTONE) {
                    out.add(topic, (short) p, off, null, Cdc.key(tb, img), null, null, null, null, null, null, null, null,
                            Math.floorDiv(emittedMs, 1000), (short) Math.floorMod(emittedMs, 1000));
                    written++;
                    tombs++;
                    continue;
                }
                byte op = ev.snap[i] == STREAM ? c.op() : (byte) 'r';
                Object before = null;
                if (op == 'u' || op == 'd') {
                    String[] b = (op == 'd' ? c.image() : c.before()).split("\t", -1);
                    before = FULL_IDENTITY[ty] ? Cdc.image(tb, b) : Cdc.key(tb, b);
                }
                String snapshot = switch (ev.snap[i]) {
                    case SNAPSHOT -> "true";
                    case SNAPSHOT_LAST -> "last";
                    case INCREMENTAL -> "incremental";
                    default -> "false";
                };
                boolean initial = ev.snap[i] == SNAPSHOT || ev.snap[i] == SNAPSHOT_LAST;
                long srcAt = initial ? w0 : ev.t[i];
                int srcMs = initial ? 0 : ev.ms[i];
                Map<String, Object> source = CONNECTOR.source("public", tb.name(), srcAt * 1000 + srcMs, ev.tx[i], ev.lsn[i],
                        snapshot, ev.prev[i]);
                Object txb = op == 'r' ? null : Cdc.transaction(ev.tx[i], ev.commit[i], ev.total[i], ev.coll[i]);
                out.add(topic, (short) p, off, String.valueOf((char) op), Cdc.key(tb, img), before,
                        op == 'd' ? null : Cdc.image(tb, img), source, txb, ev.lsn[i], ev.tx[i], srcAt, (short) srcMs,
                        Math.floorDiv(emittedMs, 1000), (short) Math.floorMod(emittedMs, 1000));
                written++;
            }
        }
        ctx.close(Cdc.TABLE);
        ran = true;
        mismatches = h.mismatches;
        mismatchExamples = h.mismatchExamples;
        ctx.log("cdc: событий " + written + " (снимок " + nSnap + ", поток " + (nStream - nSnap - nIncr) + ", инкрементальный снимок "
                + nIncr + ", повторно отправлено " + nDup + ", надгробий " + tombs + "); потеряно со слотом " + nLost
                + ", переставлено " + nSwap + ", с отставанием раздела " + nLag);
    }

    private long mismatches;
    private List<String> mismatchExamples = List.of();

    /** Образ ключа на момент {@code t}: последнее изменение не позже {@code t} (у потерянного — оно же или позже потери). */
    static History.Change imageAt(History h, History.Change lostOne, long t) {
        History.Change best = null;
        int lo = 0, hi = h.changes.size();
        // изменения отсортированы по секунде: от первой секунды потери до t — немного
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (h.changes.get(mid).t() < lostOne.t()) lo = mid + 1;
            else hi = mid;
        }
        for (int i = lo; i < h.changes.size() && h.changes.get(i).t() <= t; i++) {
            History.Change c = h.changes.get(i);
            if (c.type() == lostOne.type() && c.key() == lostOne.key()) best = c;
        }
        return best;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("cdc: самопроверка", "модуль не прогнан");
            return;
        }
        report.expectNone("cdc: история кончается строкой выпуска", mismatches, mismatchExamples, "подписки, оценки, подборки");
        try {
            CdcChecks.run(ctx, report);
        } catch (IOException e) {
            report.fail("cdc: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(countEq(Cdc.TABLE, "op", "c"), countEq(Cdc.TABLE, "op", "u"), countEq(Cdc.TABLE, "op", "d"),
                countEq(Cdc.TABLE, "op", "r"), nulls(Cdc.TABLE, "op"), countEq(Cdc.TABLE, "topic", topic(History.SUBS)),
                countEq(Cdc.TABLE, "topic", topic(History.RATINGS)), countEq(Cdc.TABLE, "topic", topic(History.ITEMS)),
                max(Cdc.TABLE, "lsn"), max(Cdc.TABLE, "tx_id"));
    }
}
