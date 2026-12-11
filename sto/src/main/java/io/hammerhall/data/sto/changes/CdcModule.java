package io.hammerhall.data.sto.changes;

import io.hammerhall.data.core.cdc.Cdc;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.orders.OrderModule;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;

/**
 * Журнал изменений «Кременъ» ({@code cdc_events}): заказы ({@code REPLICA IDENTITY FULL}), платежи и отгрузки
 * ({@code DEFAULT} — в {@code before} только ключ) в конверте Debezium за 30 суток до «сейчас» — как тема Kafka,
 * которую хранят ограниченно. Модуль расширения: идёт после {@code orders}, всё берёт из опубликованных таблиц
 * ({@link CdcRows}), потоки — {@code cdc.*}.
 *
 * <ul>
 *   <li>В начале окна — снимок ({@code r}) незакрытых заказов, их платежей и отгрузок на этот момент; дальше — поток:
 *       вставки и изменения строк. Изменения одного заказа в одну секунду — одна транзакция (статус заказа и платёж,
 *       отгрузка и статус); {@code lsn} растёт по транзакциям, события транзакции — подряд.</li>
 *   <li>Тема на таблицу ({@code kremen.public.orders} …), 3 раздела, раздел — по хешу ключа; смещения подряд.</li>
 *   <li>Заложено ({@code Planted}, словами — в SOURCE.md): потеря слота репликации на 40 минут (событий нет, затем
 *       инкрементальный снимок затронутых ключей), два падения коннектора с повтором пачки (те же {@code lsn}),
 *       редкие перестановки внутри раздела, вечер с отставанием одного раздела на 2–15 минут.</li>
 * </ul>
 * Проигрыш по {@code lsn} с отсевом дублей даёт ровно выпущенные строки (проверка ядра {@link Cdc#check}).
 */
public final class CdcModule implements Module {
    public static final String NAME = "cdc";
    public static final List<String> TABLES = List.of(Cdc.TABLE);
    static final Cdc.Connector CONNECTOR = new Cdc.Connector("kremen", "kremen", "2.7.4.Final");
    static final int PARTITIONS = 3;
    static final long DAY = Facts.DAY, HOUR = Facts.HOUR, MIN = Facts.MIN;
    static final int WINDOW_DAYS = 30;

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(OrderModule.NAME);
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    static String topic(byte type) {
        return CONNECTOR.topic("public", CdcRows.TABLES[type]);
    }

    /** Темы журнала → таблицы выпуска. */
    static Map<String, String> topics() {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        for (byte t = 0; t < CdcRows.TABLES.length; t++) m.put(topic(t), CdcRows.TABLES[t]);
        return m;
    }

    /** Окно журнала: [начало, «сейчас»). */
    static long windowStart(long cutoff) {
        return cutoff - WINDOW_DAYS * DAY;
    }

    /** Потеря слота: 40 минут без событий в середине окна (у полного окна — 17.08.2027 03:10–03:50 UTC). */
    static long gapFrom(long cutoff) {
        return cutoff - 15 * DAY + 3 * HOUR + 10 * MIN;
    }

    static final long GAP = 40 * MIN;

    /** Падения коннектора: момент и сколько минут до него отправлено повторно после перезапуска. */
    static long[][] crashes(long w0) {
        return new long[][]{{w0 + 7 * DAY + 11 * HOUR + 42 * MIN, 9}, {w0 + 26 * DAY + 19 * HOUR + 7 * MIN, 22}};
    }

    static final long RESTART = 75;

    /** Вечер отставания раздела 1 темы заказов: 3,5 часа, пик — 15 минут. */
    static long lagFrom(long w0) {
        return w0 + 18 * DAY + 17 * HOUR + 30 * MIN;
    }

    static final long LAG = 3 * HOUR + 30 * MIN;

    // ---------------------------------------------------------------- события

    /** События журнала — массивами (без JSON: тексты пишутся в конце, по строкам выпуска). */
    static final class Events {
        int n;
        byte[] type = new byte[1 << 12], op = new byte[1 << 12], snap = new byte[1 << 12], part = new byte[1 << 12];
        int[] ent = new int[1 << 12], t = new int[1 << 12], total = new int[1 << 12], coll = new int[1 << 12];
        short[] ms = new short[1 << 12];
        long[] lsn = new long[1 << 12], tx = new long[1 << 12], commit = new long[1 << 12], prev = new long[1 << 12],
                emitted = new long[1 << 12];

        int add(byte ty, int e, int at, byte o) {
            if (n == type.length) {
                int cap = n * 2;
                type = Arrays.copyOf(type, cap);
                op = Arrays.copyOf(op, cap);
                snap = Arrays.copyOf(snap, cap);
                part = Arrays.copyOf(part, cap);
                ent = Arrays.copyOf(ent, cap);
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
            type[n] = ty;
            ent[n] = e;
            t[n] = at;
            op[n] = o;
            return n++;
        }

        /** Копия события (дубль после падения коннектора): те же поля, своё время записи. */
        int copy(int i) {
            int j = add(type[i], ent[i], t[i], op[i]);
            snap[j] = snap[i];
            part[j] = part[i];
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
    }

    static final byte STREAM = 0, SNAPSHOT = 1, SNAPSHOT_LAST = 2, INCREMENTAL = 3;

    /** Изменение строки: секунда, заказ, таблица, сущность, вставка или правка. */
    record Change(int t, int order, byte type, int ent, int id, byte op) {
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        long cutoff = Facts.cutoff(ctx.period()), w0 = windowStart(cutoff);
        CdcRows rows = new CdcRows(ctx.schema(), w0, cutoff);
        rows.load(ctx.config().out(), new Gateway(ctx), ctx.stream("cdc.ship"));
        ctx.log("cdc: окно " + Cdc.iso(w0) + " … " + Cdc.iso(cutoff) + "; строк в журнале: заказов " + rows.nRel
                + ", платежей " + rows.nPay + ", отгрузок " + rows.nShip);

        // 1. изменения в окне: момент, у которого строка другая, чем секундой раньше
        List<Change> changes = new ArrayList<>();
        int[] counts = {rows.nRel, rows.nPay, rows.nShip};
        for (byte ty = 0; ty < 3; ty++) {
            for (int k = 0; k < counts[ty]; k++) {
                long[] ts = rows.changes(ty, k);
                for (int i = 0; i < ts.length; i++) {
                    long x = ts[i];
                    if (x < w0 || x >= cutoff) continue;
                    if (i > 0 && Arrays.equals(rows.row(ty, k, x), rows.row(ty, k, x - 1))) continue;
                    changes.add(new Change((int) x, rows.orderOf(ty, k), ty, k, rows.id(ty, k), i == 0 ? (byte) 'c' : (byte) 'u'));
                }
            }
        }
        changes.sort(Comparator.comparingInt(Change::t).thenComparingInt(Change::order).thenComparingInt(Change::type)
                .thenComparingInt(Change::id));

        // 2. потеря слота: транзакции в [gap, gap + 40 мин) пропадают; их ключи — в инкрементальный снимок
        long g0 = gapFrom(cutoff), g1 = g0 + GAP;
        boolean gapInWindow = g0 >= w0 && g1 < cutoff;
        List<long[]> lostKeys = new ArrayList<>();
        java.util.Set<Long> lostSeen = new java.util.HashSet<>();
        for (Change c : changes) {
            if (gapInWindow && c.t() >= g0 && c.t() < g1 && lostSeen.add(((long) c.type() << 32) | c.ent())) {
                lostKeys.add(new long[]{c.type(), c.ent(), c.id()});
            }
        }
        lostKeys.sort(Comparator.<long[]>comparingLong(a -> a[0]).thenComparingLong(a -> a[2]));
        long chunk0 = g1 + 9 * MIN;
        int chunkSize = 1024;

        // 3. снимок в начале окна: незакрытые заказы, их платежи и отгрузки, существующие к началу окна
        Events ev = new Events();
        RandomStreams.Stream stTx = ctx.stream("cdc.tx"), stLag = ctx.stream("cdc.lag");
        Rng lsnR = ctx.stream("cdc.lsn").at(w0);
        long lsn = 0x1F4_0000_0000L + lsnR.between(0, 1 << 24), txId = 48_000_000L + lsnR.between(0, 1_000_000);
        long snapLsn = lsn, snapTx = txId;
        for (byte ty = 0; ty < 3; ty++) {
            for (int k = 0; k < counts[ty]; k++) {
                int o = rows.orderOf(ty, k);
                if (!rows.openAtW0[o]) continue;
                long first = rows.changes(ty, k)[0];
                if (first >= w0) continue;
                int i = ev.add(ty, k, (int) (w0 - 1), (byte) 'r');
                ev.snap[i] = SNAPSHOT;
                ev.lsn[i] = snapLsn;
                ev.tx[i] = snapTx;
                ev.prev[i] = snapLsn;
            }
        }
        int nSnap = ev.n;
        if (nSnap > 0) ev.snap[nSnap - 1] = SNAPSHOT_LAST;
        long snapEnd = w0 * 1000L + 1500 + nSnap / 2;
        for (int i = 0; i < nSnap; i++) ev.emitted[i] = w0 * 1000L + 1500 + i / 2;
        lsn += 1024;
        txId += 1;

        // 4. поток: транзакции по секундам; в секунде — по случайной миллисекунде; снимок чанками — в конце секунды
        long prevCommit = snapLsn;
        int nLost = 0, nIncr = 0;
        int ci = 0, nextChunk = 0, nChunks = (lostKeys.size() + chunkSize - 1) / chunkSize;
        while (ci < changes.size() || nextChunk < nChunks) {
            long sec = ci < changes.size() ? changes.get(ci).t() : Long.MAX_VALUE;
            long chunkSec = nextChunk < nChunks ? chunk0 + 4L * nextChunk : Long.MAX_VALUE;
            if (chunkSec < sec) {
                // чанк инкрементального снимка: сигнал (своя транзакция) и строки на этот момент
                txId += 1;
                lsn += 300;
                int from = nextChunk * chunkSize, to = Math.min(lostKeys.size(), from + chunkSize);
                for (int j = from; j < to; j++) {
                    long[] lk = lostKeys.get(j);
                    int i = ev.add((byte) lk[0], (int) lk[1], (int) chunkSec, (byte) 'r');
                    ev.snap[i] = INCREMENTAL;
                    ev.ms[i] = 999;
                    ev.lsn[i] = lsn;
                    ev.tx[i] = txId;
                    ev.prev[i] = prevCommit;
                    nIncr++;
                    ctx.planted().add("cdc_incremental_snapshot", (lk[0] << 32) | lk[2]);
                }
                lsn += 100;
                nextChunk++;
                continue;
            }
            // все транзакции секунды sec
            int cj = ci;
            while (cj < changes.size() && changes.get(cj).t() == sec) cj++;
            List<int[]> txs = new ArrayList<>();
            for (int a = ci; a < cj; ) {
                int b = a;
                while (b < cj && changes.get(b).order() == changes.get(a).order()) b++;
                Rng r = stTx.at(sec, changes.get(a).order());
                txs.add(new int[]{r.between(0, 998), a, b});
                a = b;
            }
            txs.sort(Comparator.<int[]>comparingInt(x -> x[0]).thenComparingInt(x -> changes.get(x[1]).order()));
            for (int[] x : txs) {
                Rng r = stTx.at(sec, changes.get(x[1]).order(), 1);
                txId += 1 + r.nextInt(3);
                lsn += 200 + r.nextInt(6000);
                boolean lost = gapInWindow && sec >= g0 && sec < g1;
                int first = ev.n;
                int[] perTable = new int[3];
                for (int a = x[1]; a < x[2]; a++) {
                    Change c = changes.get(a);
                    lsn += 120 + r.nextInt(400);
                    if (lost) {
                        nLost++;
                        ctx.planted().add("cdc_slot_lost", lsn);
                        continue;
                    }
                    int i = ev.add(c.type(), c.ent(), c.t(), c.op());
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

        // 5. разделы и время записи в тему
        for (int i = 0; i < nStream; i++) {
            int id = rows.id(ev.type[i], ev.ent[i]);
            ev.part[i] = (byte) Math.floorMod(Rng.mix64(id * 0x9E3779B97F4A7C15L + ev.type[i]), PARTITIONS);
            if (i < nSnap) continue;
            Rng r = stLag.at(ev.lsn[i], ev.type[i], id);
            long lag = ev.snap[i] == INCREMENTAL ? 20 + r.nextInt(400) : (long) Math.min(5000, 20 + r.logNormal(220, 0.7));
            ev.emitted[i] = Math.max(ev.sourceMs(i) + lag, snapEnd + 1);
        }
        // вечер отставания: раздел 1 темы заказов
        long l0 = lagFrom(w0), l1 = l0 + LAG;
        int nLag = 0;
        for (int i = nSnap; i < nStream; i++) {
            if (ev.type[i] != CdcRows.ORDERS || ev.part[i] != 1 || ev.t[i] < l0 || ev.t[i] >= l1) continue;
            double x = (ev.t[i] - l0) / (double) LAG;
            long lag = (long) ((2 + 13 * (1 - Math.abs(2 * x - 1))) * 60_000) + stLag.at(ev.lsn[i], 7).nextInt(20_000);
            ev.emitted[i] = Math.max(ev.emitted[i], ev.sourceMs(i) + lag);
            if (lag >= 120_000) {
                nLag++;
                ctx.planted().add("cdc_partition_lag", ev.lsn[i]);
            }
        }
        // падения коннектора: события простоя — после перезапуска; события последних минут до падения — ещё раз
        int nDup = 0;
        for (long[] cr : crashes(w0)) {
            long k = cr[0], restart = (k + RESTART) * 1000L;
            if (k < w0 || k >= cutoff) continue;
            long from = k - cr[1] * MIN;
            List<Integer> batch = new ArrayList<>();
            for (int i = nSnap; i < nStream; i++) if (ev.snap[i] == STREAM && ev.t[i] >= from && ev.t[i] < k) batch.add(i);
            // у малых профилей — не меньше трёх событий: пачка тянется назад
            for (int i = nStream - 1; batch.size() < 3 && i >= nSnap; i--) {
                if (ev.snap[i] == STREAM && ev.t[i] < from && !batch.contains(i)) batch.add(0, i);
            }
            batch.sort(Comparator.comparingLong(i -> ev.lsn[i]));
            long when = restart;
            for (int i : batch) {
                int j = ev.copy(i);
                ev.emitted[j] = when;
                when += 2;
                nDup++;
                ctx.planted().add("cdc_redelivered", ev.lsn[i] * 4 + ev.type[i]);
            }
            for (int i = nSnap; i < nStream; i++) {
                if (ev.t[i] >= k && ev.t[i] < k + RESTART) ev.emitted[i] = Math.max(ev.emitted[i], when + (ev.sourceMs(i) - k * 1000L) / 100);
            }
        }

        // один поток коннектора: в разделе записи идут по lsn — время записи не убывает (кроме повторно отправленных)
        long[][] last = new long[3][PARTITIONS];
        for (int i = 0; i < nStream; i++) {
            long e = Math.max(ev.emitted[i], last[ev.type[i]][ev.part[i]]);
            ev.emitted[i] = e;
            last[ev.type[i]][ev.part[i]] = e;
        }

        // 6. порядок в разделе — по времени записи (ничья — по lsn); редкие перестановки соседей; смещения
        Integer[] idx = new Integer[ev.n];
        for (int i = 0; i < ev.n; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.<Integer>comparingInt(i -> ev.type[i]).thenComparingInt(i -> ev.part[i])
                .thenComparingLong(i -> ev.emitted[i]).thenComparingLong(i -> ev.lsn[i]).thenComparingInt(i -> i));
        RandomStreams.Stream stSwap = ctx.stream("cdc.swap");
        int nSwap = 0;
        for (int p = 0; p + 1 < idx.length; p++) {
            int a = idx[p], b = idx[p + 1];
            if (ev.type[a] != ev.type[b] || ev.part[a] != ev.part[b] || ev.op[a] == 'r' || ev.op[b] == 'r') continue;
            if (ev.lsn[a] == ev.lsn[b] || !stSwap.at(ev.lsn[a], ev.type[a]).chance(0.0005)) continue;
            // повтор отправки без идемпотентности: следующая запись раздела уходит раньше; время записи — у мест
            long ea = ev.emitted[a], eb = ev.emitted[b];
            idx[p] = b;
            idx[p + 1] = a;
            ev.emitted[b] = ea;
            ev.emitted[a] = eb;
            nSwap++;
            ctx.planted().add("cdc_reordered", ev.lsn[b] * 4 + ev.type[b]);
            p++;
        }

        // 7. запись: тема, раздел, смещение
        TableSink out = ctx.streamSink(Cdc.TABLE);
        Rng offR = ctx.stream("cdc.offsets").at(w0);
        long[][] base = new long[3][PARTITIONS];
        for (int ty = 0; ty < 3; ty++) for (int p = 0; p < PARTITIONS; p++) base[ty][p] = 1_000_000L * (1 + offR.nextInt(40)) + offR.nextInt(1_000_000);
        // темы — в порядке имени (как ключ таблицы)
        Integer[] byTopic = new Integer[3];
        for (int i = 0; i < 3; i++) byTopic[i] = i;
        Arrays.sort(byTopic, Comparator.comparing(i -> topic((byte) (int) i)));
        List<List<Integer>> perTopic = new ArrayList<>();
        for (int i = 0; i < 3; i++) perTopic.add(new ArrayList<>());
        for (Integer i : idx) perTopic.get(ev.type[i]).add(i);
        long[][] next = new long[3][PARTITIONS];
        for (int ty = 0; ty < 3; ty++) next[ty] = base[ty].clone();
        long written = 0;
        for (int tyI : byTopic) {
            byte ty = (byte) tyI;
            Table tb = rows.table(ty);
            String topic = topic(ty);
            for (int i : perTopic.get(ty)) {
                int p = ev.part[i];
                long off = next[ty][p]++;
                String[] after = ev.op[i] == 'd' ? null : rows.row(ty, ev.ent[i], ev.t[i]);
                String[] key = after != null ? after : rows.row(ty, ev.ent[i], cutoff - 1);
                Object before = null;
                if (ev.op[i] == 'u') {
                    before = ty == CdcRows.ORDERS ? Cdc.image(tb, rows.row(ty, ev.ent[i], ev.t[i] - 1)) : Cdc.key(tb, key);
                }
                String snapshot = switch (ev.snap[i]) {
                    case SNAPSHOT -> "true";
                    case SNAPSHOT_LAST -> "last";
                    case INCREMENTAL -> "incremental";
                    default -> "false";
                };
                long srcAt = ev.snap[i] == SNAPSHOT || ev.snap[i] == SNAPSHOT_LAST ? w0 : ev.t[i];
                int srcMs = ev.snap[i] == SNAPSHOT || ev.snap[i] == SNAPSHOT_LAST ? 0 : ev.ms[i];
                Map<String, Object> source = CONNECTOR.source("public", tb.name(), srcAt * 1000 + srcMs, ev.tx[i], ev.lsn[i],
                        snapshot, ev.prev[i]);
                Object txb = ev.op[i] == 'r' ? null : Cdc.transaction(ev.tx[i], ev.commit[i], ev.total[i], ev.coll[i]);
                out.add(topic, (short) p, off, String.valueOf((char) ev.op[i]), Cdc.key(tb, key), before,
                        after == null ? null : Cdc.image(tb, after), source, txb, ev.lsn[i],
                        ev.tx[i], srcAt, (short) srcMs, Math.floorDiv(ev.emitted[i], 1000), (short) Math.floorMod(ev.emitted[i], 1000));
                written++;
            }
        }
        ctx.close(Cdc.TABLE);
        ran = true;
        ctx.log("cdc: событий " + written + " (снимок " + nSnap + ", поток " + (nStream - nSnap - nIncr) + ", инкрементальный снимок "
                + nIncr + ", повторно отправлено " + nDup + "); потеряно со слотом " + nLost + ", переставлено " + nSwap
                + ", с отставанием раздела " + nLag);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("cdc: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            CdcChecks.run(ctx, report);
        } catch (IOException e) {
            report.fail("cdc: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(countEq(Cdc.TABLE, "op", "c"), countEq(Cdc.TABLE, "op", "u"), countEq(Cdc.TABLE, "op", "r"),
                countEq(Cdc.TABLE, "topic", topic(CdcRows.ORDERS)), countEq(Cdc.TABLE, "topic", topic(CdcRows.PAYMENTS)),
                countEq(Cdc.TABLE, "topic", topic(CdcRows.SHIPMENTS)), min(Cdc.TABLE, "source_at"), max(Cdc.TABLE, "source_at"),
                max(Cdc.TABLE, "lsn"), max(Cdc.TABLE, "tx_id"));
    }
}
