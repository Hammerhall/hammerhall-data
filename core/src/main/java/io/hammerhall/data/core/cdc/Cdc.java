package io.hammerhall.data.core.cdc;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.JSON;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Журнал изменений в конверте Debezium — один на все наборы: таблица {@code cdc_events} (строка — запись темы Kafka:
 * тема, раздел, смещение; порядок — внутри раздела), образ строки по типам полей, блоки {@code source} и
 * {@code transaction}, проверка проигрыша.
 *
 * <p><b>Правила (спецификация Р3.4, §1.4).</b> Проигрыш событий по {@code lsn} с отсевом дублей по {@code lsn} + ключ
 * от снимка {@code r} даёт ровно выпущенные строки по захваченным полям; у каждого события {@code r}, {@code c},
 * {@code u} — образ строки целиком ({@code after}), поэтому итог по ключу — образ события с наибольшим {@code lsn}
 * (у {@code d} — строки нет). {@code before}: при {@code REPLICA IDENTITY FULL} — вся прежняя строка, при
 * {@code DEFAULT} — только ключ. После {@code d} — «надгробие» (ключ, всё прочее пусто) в том же разделе. События
 * одной транзакции — подряд по {@code lsn}, {@code transaction.total_order} — 1 … n без пропусков; у снимка блока
 * {@code transaction} нет.
 *
 * <p><b>Образ строки</b> ({@link #image}): поле → значение JSON по типу схемы, из текста TSV выпуска: целые — числом,
 * деньги и DECIMAL — строкой ({@code decimal.handling.mode=string}), DOUBLE — числом с той же записью, момент — строкой
 * ISO 8601 UTC ({@code 2027-08-02T10:15:30Z}, как {@code ZonedTimestamp}), дата — {@code YYYY-MM-DD}, логическое —
 * {@code true}/{@code false}, пусто — {@code null}.
 */
public final class Cdc {
    private Cdc() {
    }

    public static final String TABLE = "cdc_events";
    public static final String[] OPS = {"c", "u", "d", "r"};

    /** Описание таблицы журнала: одно у всех наборов (группа и описание — свои). */
    public static Table table(String group, String descRu) {
        return Table.of(TABLE, group, descRu).title("Журнал изменений")
                .col("topic", TEXT, "Тема Kafka: <префикс>.<схема>.<таблица>")
                .col("kafka_partition", SMALLINT, "Раздел темы — по хешу ключа: все события ключа — в одном разделе")
                .col("kafka_offset", BIGINT, "Смещение в разделе: порядок записей раздела (тема хранится ограниченно — "
                        + "смещения начинаются не с нуля)")
                .col("op", TEXT, "Операция: c — вставка, u — изменение, d — удаление, r — чтение снимка; NULL — "
                        + "надгробие (ключ без значения) после удаления").nullable().values(OPS)
                .col("key", JSON, "Ключ записи — первичный ключ строки")
                .col("before", JSON, "Строка до изменения: при REPLICA IDENTITY FULL — вся, при DEFAULT — только ключ; "
                        + "у c и r — NULL").nullable()
                .col("after", JSON, "Строка после изменения — вся (у d и надгробия — NULL)").nullable()
                .col("source", JSON, "Блок source: версия, коннектор, имя, база, схема, таблица, ts_ms, txId, lsn, "
                        + "sequence, snapshot").nullable()
                .col("transaction", JSON, "Блок transaction: id (txId:LSN фиксации), total_order, data_collection_order; "
                        + "у снимка — NULL").nullable()
                .col("lsn", BIGINT, "LSN изменения (source.lsn); у снимка — LSN снимка").nullable()
                .col("tx_id", BIGINT, "Транзакция (source.txId)").nullable()
                .col("source_at", MOMENT, "Момент изменения в базе (source.ts_ms), секунды").nullable()
                .col("source_ms", SMALLINT, "Миллисекунды source.ts_ms (0–999)").nullable()
                .col("emitted_at", MOMENT, "Запись в тему (ts_ms конверта), секунды")
                .col("emitted_ms", SMALLINT, "Миллисекунды записи в тему (0–999)")
                .pk("topic", "kafka_partition", "kafka_offset").index("lsn")
                .check("tombstone", "op IS NOT NULL OR (before IS NULL AND after IS NULL AND source IS NULL"
                        + " AND transaction IS NULL AND lsn IS NULL AND tx_id IS NULL AND source_at IS NULL"
                        + " AND source_ms IS NULL)")
                .check("event", "op IS NULL OR (source IS NOT NULL AND lsn IS NOT NULL AND tx_id IS NOT NULL"
                        + " AND source_at IS NOT NULL AND source_ms IS NOT NULL)")
                .check("after_image", "op IS NULL OR (op = 'd') = (after IS NULL)")
                .check("before_image", "op IS NULL OR (op IN ('c', 'r') AND before IS NULL)"
                        + " OR (op IN ('u', 'd') AND before IS NOT NULL)")
                .check("tx_block", "op IS NULL OR (op = 'r') = (transaction IS NULL)")
                .check("ms", "source_ms >= 0 AND source_ms <= 999 AND emitted_ms >= 0 AND emitted_ms <= 999");
    }

    // ---------------------------------------------------------------- образ строки

    /** Момент ISO 8601 UTC с точностью до секунды: {@code 2027-08-02T10:15:30Z}. */
    public static String iso(long epochSecond) {
        return Instant.ofEpochSecond(epochSecond).toString();
    }

    /** Значение поля JSON образа по тексту TSV (пусто — {@code null}). */
    public static Object value(Column c, String text) {
        if (text == null || text.isEmpty()) return null;
        return switch (c.type()) {
            case SMALLINT, INT, BIGINT -> Long.parseLong(text);
            case MONEY, DECIMAL, TEXT, DATE -> text;
            case DOUBLE -> new BigDecimal(text);
            case BOOL -> text.equals("t");
            case MOMENT -> iso(Long.parseLong(text));
            case JSON -> Json.parse(text);
        };
    }

    /** Образ строки: все поля таблицы по порядку описания; {@code fields} — тексты TSV в том же порядке. */
    public static Map<String, Object> image(Table t, String[] fields) {
        List<Column> cols = t.columns();
        if (fields.length != cols.size()) {
            throw new IllegalArgumentException(t + ": полей " + fields.length + ", а в описании " + cols.size());
        }
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < fields.length; i++) m.put(cols.get(i).name(), value(cols.get(i), fields[i]));
        return m;
    }

    /** Ключ записи: поля первичного ключа строки. */
    public static Map<String, Object> key(Table t, String[] fields) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : t.primaryKey()) {
            int i = t.indexOf(k);
            m.put(k, value(t.columns().get(i), fields[i]));
        }
        return m;
    }

    /** Коннектор: имя (приставка тем), база, версия — общие для блока {@code source}. */
    public record Connector(String name, String db, String version) {
        /** Тема таблицы: {@code <имя>.<схема>.<таблица>}. */
        public String topic(String schema, String table) {
            return name + "." + schema + "." + table;
        }

        /**
         * Блок {@code source}. {@code snapshot} — {@code "false"} (поток), {@code "true"}, {@code "last"} (снимок),
         * {@code "incremental"}; {@code sequence} — LSN прошлой фиксации и этого события (массивом, а не строкой с
         * массивом: в поле JSON нет обратной косой); {@code xmin} — всегда {@code null}.
         */
        public Map<String, Object> source(String schema, String table, long tsMs, long txId, long lsn, String snapshot,
                                          long prevCommitLsn) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("version", version);
            m.put("connector", "postgresql");
            m.put("name", name);
            m.put("ts_ms", tsMs);
            m.put("snapshot", snapshot);
            m.put("db", db);
            m.put("sequence", List.of(Long.toString(prevCommitLsn), Long.toString(lsn)));
            m.put("schema", schema);
            m.put("table", table);
            m.put("txId", txId);
            m.put("lsn", lsn);
            m.put("xmin", null);
            return m;
        }
    }

    /** Блок {@code transaction}: {@code id} — {@code txId:LSN фиксации}, номер события в транзакции и в таблице. */
    public static Map<String, Object> transaction(long txId, long commitLsn, int totalOrder, int collectionOrder) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", txId + ":" + commitLsn);
        m.put("total_order", (long) totalOrder);
        m.put("data_collection_order", (long) collectionOrder);
        return m;
    }

    /** 64-битный отпечаток строки (FNV-1a по символам и перемешивание) — для сверки образов без хранения текста. */
    public static long h64(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return Rng.mix64(h ^ ((long) s.length() << 32));
    }

    // ---------------------------------------------------------------- проигрыш

    /**
     * Итог проигрыша журнала: по ключу — событие с наибольшим {@code lsn} (дубли — отсеяны). {@link #contains} — есть ли
     * ключ в журнале (для проверок полноты у набора).
     */
    public static final class Replay {
        private long[] keys = new long[1 << 16], lsn = new long[1 << 16], img = new long[1 << 16];
        private byte[] op = new byte[1 << 16];
        private short[] part = new short[1 << 16];
        private boolean[] pending = new boolean[1 << 16], released = new boolean[1 << 16];
        private int size;
        long events, snapshot, incremental, duplicates, tombstones, deletes;
        final Map<String, Long> perTopic = new LinkedHashMap<>();

        private int slot(long k) {
            int mask = keys.length - 1;
            int i = (int) (Rng.mix64(k) & mask);
            while (keys[i] != 0 && keys[i] != k) i = (i + 1) & mask;
            return i;
        }

        private int put(long k) {
            if ((size + 1) * 10L > keys.length * 6L) grow();
            int i = slot(k);
            if (keys[i] == 0) {
                keys[i] = k;
                lsn[i] = Long.MIN_VALUE;
                part[i] = -1;
                size++;
            }
            return i;
        }

        private void grow() {
            long[] ok = keys, ol = lsn, oi = img;
            byte[] oo = op;
            short[] op2 = part;
            boolean[] opd = pending, orl = released;
            int n = ok.length * 2;
            keys = new long[n];
            lsn = new long[n];
            img = new long[n];
            op = new byte[n];
            part = new short[n];
            pending = new boolean[n];
            released = new boolean[n];
            for (int j = 0; j < ok.length; j++) {
                if (ok[j] == 0) continue;
                int i = slot(ok[j]);
                keys[i] = ok[j];
                lsn[i] = ol[j];
                img[i] = oi[j];
                op[i] = oo[j];
                part[i] = op2[j];
                pending[i] = opd[j];
                released[i] = orl[j];
            }
        }

        static long keyOf(String topic, String keyJson) {
            long k = h64(topic + "|" + keyJson);
            return k == 0 ? 1 : k;
        }

        /** Есть ли ключ {@code keyJson} (компактный JSON ключа) в теме {@code topic}. */
        public boolean contains(String topic, String keyJson) {
            long k = keyOf(topic, keyJson);
            return keys[slot(k)] == k;
        }

        /** Ключей в журнале. */
        public int keys() {
            return size;
        }

        public long events() {
            return events;
        }

        public String summary() {
            return "событий " + events + " (" + perTopic + "), ключей " + size + ", снимок " + snapshot
                    + " (из них инкрементальный " + incremental + "), дублей " + duplicates + ", удалений " + deletes
                    + ", надгробий " + tombstones;
        }
    }

    /**
     * Проверить журнал {@code cdc_events.tsv.gz} в папке выпуска: смещения раздела подряд, время записи в разделе не
     * убывает, ключ — в одном разделе, дубли ({@code lsn} + ключ) одинаковы, после {@code d} — надгробие, у транзакции
     * {@code total_order} — 1 … n без пропусков, поля-дубли ({@code lsn}, {@code tx_id}, {@code source_at}) равны блокам,
     * моменты изменений — в {@code [from, to)}; итог проигрыша по каждому ключу — выпущенная строка таблицы темы
     * ({@code topics}: тема → таблица выпуска), и ключей не из выпуска нет. Строки отчёта — с приставкой {@code label}.
     */
    public static Replay check(Path dir, Schema schema, Map<String, String> topics, long from, long to, String label,
                               CheckReport report) throws IOException {
        Replay rp = new Replay();
        List<String> order = new ArrayList<>(), dupBad = new ArrayList<>(), tomb = new ArrayList<>(), part = new ArrayList<>(),
                fields = new ArrayList<>(), window = new ArrayList<>();
        long nOrder = 0, nDupBad = 0, nTomb = 0, nPart = 0, nFields = 0, nWindow = 0;
        TxStats tx = new TxStats();
        LongKeys distinct = new LongKeys();
        Table t = schema.table(TABLE);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(
                Files.newInputStream(dir.resolve(TABLE + ".tsv.gz")), 1 << 16), StandardCharsets.UTF_8), 1 << 16)) {
            String header = r.readLine();
            if (!t.header().equals(header)) throw new IllegalStateException(TABLE + ": заголовок не по описанию");
            int cTopic = t.indexOf("topic"), cPart = t.indexOf("kafka_partition"), cOff = t.indexOf("kafka_offset"),
                    cOp = t.indexOf("op"), cKey = t.indexOf("key"), cAfter = t.indexOf("after"), cSource = t.indexOf("source"),
                    cTx = t.indexOf("transaction"), cLsn = t.indexOf("lsn"), cTxId = t.indexOf("tx_id"),
                    cAt = t.indexOf("source_at"), cMs = t.indexOf("source_ms"), cEm = t.indexOf("emitted_at"),
                    cEmMs = t.indexOf("emitted_ms");
            String prevTopic = null;
            long prevPart = -1, prevOff = 0, prevEmit = 0;
            for (String line; (line = r.readLine()) != null; ) {
                String[] v = line.split("\t", -1);
                rp.events++;
                String topic = v[cTopic];
                rp.perTopic.merge(topic, 1L, Long::sum);
                long p = Long.parseLong(v[cPart]), off = Long.parseLong(v[cOff]);
                long emit = Long.parseLong(v[cEm]) * 1000 + Long.parseLong(v[cEmMs]);
                if (topic.equals(prevTopic) && p == prevPart) {
                    if (off != prevOff + 1 && nOrder++ < 5) order.add(topic + "/" + p + ": смещение " + off + " после " + prevOff);
                    if (emit < prevEmit && nOrder++ < 5) order.add(topic + "/" + p + "@" + off + ": запись в тему раньше прежней");
                }
                prevTopic = topic;
                prevPart = p;
                prevOff = off;
                prevEmit = emit;
                if (!topics.containsKey(topic)) {
                    if (nFields++ < 5) fields.add("тема " + topic + " не из " + topics.keySet());
                    continue;
                }
                long k = Replay.keyOf(topic, v[cKey]);
                int i = rp.put(k);
                if (rp.part[i] < 0) rp.part[i] = (short) p;
                else if (rp.part[i] != p && nPart++ < 5) part.add(topic + " " + v[cKey] + ": разделы " + rp.part[i] + " и " + p);
                if (v[cOp].isEmpty()) {
                    rp.tombstones++;
                    if (!rp.pending[i] && nTomb++ < 5) tomb.add(topic + " " + v[cKey] + "@" + off + ": надгробие без удаления");
                    rp.pending[i] = false;
                    continue;
                }
                char op = v[cOp].charAt(0);
                long lsn = Long.parseLong(v[cLsn]), txId = Long.parseLong(v[cTxId]);
                long at = Long.parseLong(v[cAt]);
                if ((at < from || at >= to) && nWindow++ < 5) window.add(topic + " " + v[cKey] + ": момент " + iso(at));
                Map<?, ?> src = (Map<?, ?>) Json.parse(v[cSource]);
                long tsMs = at * 1000 + Long.parseLong(v[cMs]);
                if ((!Long.valueOf(lsn).equals(src.get("lsn")) || !Long.valueOf(txId).equals(src.get("txId"))
                        || !Long.valueOf(tsMs).equals(src.get("ts_ms"))) && nFields++ < 5) {
                    fields.add(topic + " " + v[cKey] + "@" + off + ": lsn, tx_id или source_at ≠ блоку source");
                }
                String snap = String.valueOf(src.get("snapshot"));
                if (op == 'r') {
                    rp.snapshot++;
                    if (snap.equals("incremental")) rp.incremental++;
                } else if (!snap.equals("false") && nFields++ < 5) {
                    fields.add(topic + " " + v[cKey] + "@" + off + ": " + op + " со snapshot=" + snap);
                }
                if (op == 'd') {
                    rp.deletes++;
                    rp.pending[i] = true;
                }
                long imgHash = op == 'd' ? 0 : h64(v[cAfter]);
                boolean fresh = distinct.add(Rng.mix64(lsn) ^ k);
                if (!fresh) rp.duplicates++;
                if (lsn > rp.lsn[i]) {
                    rp.lsn[i] = lsn;
                    rp.img[i] = imgHash;
                    rp.op[i] = (byte) op;
                } else if (lsn == rp.lsn[i] && (rp.img[i] != imgHash || rp.op[i] != op) && nDupBad++ < 5) {
                    dupBad.add(topic + " " + v[cKey] + " lsn " + lsn + ": два разных события");
                }
                if (op != 'r' && fresh) {
                    Map<?, ?> txb = (Map<?, ?>) Json.parse(v[cTx]);
                    long total = (Long) txb.get("total_order");
                    if (!String.valueOf(txb.get("id")).startsWith(txId + ":") && nFields++ < 5) {
                        fields.add(topic + " " + v[cKey] + "@" + off + ": transaction.id не с tx_id");
                    }
                    tx.add(txId, total);
                }
            }
        }
        List<String> gaps = new ArrayList<>();
        long nGaps = 0;
        for (int i = 0; i < tx.keys.length; i++) {
            if (!tx.used[i]) continue;
            long n = tx.n[i];
            if ((tx.max[i] != n || tx.sum[i] != n * (n + 1) / 2 || tx.sq[i] != n * (n + 1) * (2 * n + 1) / 6) && nGaps++ < 5) {
                gaps.add("транзакция " + tx.keys[i] + ": событий " + n + ", total_order до " + tx.max[i]);
            }
        }
        for (int i = 0; i < rp.keys.length; i++) {
            if (rp.keys[i] != 0 && rp.pending[i] && nTomb++ < 5) tomb.add("удаление без надгробия");
        }

        // итог проигрыша — выпущенные строки
        List<String> img = new ArrayList<>(), extra = new ArrayList<>();
        long nImg = 0, nExtra = 0, matched = 0;
        for (Map.Entry<String, String> e : topics.entrySet()) {
            Table rt = schema.table(e.getValue());
            Path f = dir.resolve(rt.name() + ".tsv.gz");
            if (!Files.isRegularFile(f)) continue;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f), 1 << 16),
                    StandardCharsets.UTF_8), 1 << 16)) {
                r.readLine();
                for (String line; (line = r.readLine()) != null; ) {
                    String[] v = line.split("\t", -1);
                    String keyJson = Json.compact(key(rt, v));
                    long k = Replay.keyOf(e.getKey(), keyJson);
                    int i = rp.slot(k);
                    if (rp.keys[i] != k) continue;
                    rp.released[i] = true;
                    if (rp.op[i] == 'd') {
                        if (nExtra++ < 5) extra.add(e.getKey() + " " + keyJson + ": удалён в журнале, а в выпуске есть");
                        continue;
                    }
                    if (rp.img[i] != h64(Json.compact(image(rt, v)))) {
                        if (nImg++ < 5) img.add(e.getKey() + " " + keyJson + ": итог проигрыша ≠ строке выпуска");
                    } else {
                        matched++;
                    }
                }
            }
        }
        for (int i = 0; i < rp.keys.length; i++) {
            if (rp.keys[i] != 0 && !rp.released[i] && rp.op[i] != 'd' && rp.lsn[i] != Long.MIN_VALUE && nExtra++ < 5) {
                extra.add("ключ журнала, которого нет в выпуске");
            }
        }
        report.expectNone(label + ": смещения раздела подряд, запись в тему по порядку", nOrder, order, rp.summary());
        report.expectNone(label + ": ключ — в одном разделе", nPart, part, "ключей " + rp.size);
        report.expectNone(label + ": дубли (lsn + ключ) одинаковы", nDupBad, dupBad, "дублей " + rp.duplicates);
        report.expectNone(label + ": после удаления — надгробие", nTomb, tomb, "удалений " + rp.deletes + ", надгробий " + rp.tombstones);
        report.expectNone(label + ": total_order транзакций без пропусков", nGaps, gaps, "транзакций " + tx.size);
        report.expectNone(label + ": поля-дубли = блокам, тема известна", nFields, fields, "");
        report.expectNone(label + ": моменты изменений — в окне журнала", nWindow, window, iso(from) + " … " + iso(to));
        report.expectNone(label + ": проигрыш с отсевом дублей = выпущенные строки", nImg + nExtra,
                concat(img, extra), "сошлось ключей " + matched);
        return rp;
    }

    /**
     * Транзакции по {@code tx_id}: событий (без дублей), наибольший {@code total_order}, сумма и сумма квадратов —
     * набор номеров 1 … n без пропусков и повторов (практически) узнаётся по этим четырём числам.
     */
    private static final class TxStats {
        long[] keys = new long[1 << 16], n = new long[1 << 16], max = new long[1 << 16], sum = new long[1 << 16],
                sq = new long[1 << 16];
        boolean[] used = new boolean[1 << 16];
        int size;

        private int slot(long k) {
            int mask = keys.length - 1;
            int i = (int) (Rng.mix64(k) & mask);
            while (used[i] && keys[i] != k) i = (i + 1) & mask;
            return i;
        }

        void add(long k, long total) {
            if ((size + 1) * 10L > keys.length * 6L) grow();
            int i = slot(k);
            if (!used[i]) {
                used[i] = true;
                keys[i] = k;
                size++;
            }
            n[i]++;
            max[i] = Math.max(max[i], total);
            sum[i] += total;
            sq[i] += total * total;
        }

        private void grow() {
            long[] ok = keys, on = n, om = max, os = sum, oq = sq;
            boolean[] ou = used;
            int cap = ok.length * 2;
            keys = new long[cap];
            n = new long[cap];
            max = new long[cap];
            sum = new long[cap];
            sq = new long[cap];
            used = new boolean[cap];
            for (int j = 0; j < ok.length; j++) {
                if (!ou[j]) continue;
                int i = slot(ok[j]);
                used[i] = true;
                keys[i] = ok[j];
                n[i] = on[j];
                max[i] = om[j];
                sum[i] = os[j];
                sq[i] = oq[j];
            }
        }
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }
}
