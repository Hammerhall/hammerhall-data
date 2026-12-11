package io.hammerhall.data.hld.book;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.hld.model.Chart;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Kinds;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Книга группы: проведение документов, оборотно-сальдовая (юрлицо × счёт × месяц), проверка двойной записи на
 * каждой проводке, сводные документы дня по профилю, зеркало счетов юрлиц в банке «Драупнир». Документы копятся на
 * диске по месяцам (сжатый временный файл), модуль книги ({@code ledger}) читает месяц, упорядочивает по дате, даёт
 * окончательные id и номера и пишет таблицы.
 *
 * <p><b>Профиль</b> меняет только детальность массовых потоков: документ источника — «по одному», если доля его ключа
 * (поток {@code hld.individual.<таблица>}) меньше масштаба профиля, иначе он входит в сводный документ дня с теми же
 * счетами и суммами. Оборотно-сальдовая поэтому одна во всех профилях. В режиме «срез» ({@link io.hammerhall.data.hld.HldSlice})
 * вместо доли — есть ли строка источника в срезе.
 */
public final class Journal {
    public static final Key<Journal> KEY = Key.of("hld.journal");
    public static final ZoneId MSK = ZoneId.of("Europe/Moscow");
    /** Первый месяц книги — сентябрь 2025 (вступительные остатки на 30.09.2025). */
    public static final YearMonth FIRST = YearMonth.of(2025, 9);
    public static final YearMonth LAST = YearMonth.of(2027, 10);
    public static final LocalDate DAY0 = LocalDate.of(2025, 9, 30);
    /** «Сейчас» окна — 01.09.2027 00:00 UTC. */
    public static final long NOW = 1_819_756_800L;
    public static final int MONTHS = (int) (FIRST.until(LAST, java.time.temporal.ChronoUnit.MONTHS) + 1);
    public static final int DAYS = (int) (LAST.atEndOfMonth().toEpochDay() - DAY0.toEpochDay() + 1);
    static final int E = Group.ENTITIES.size() + 1;

    private final GenContext ctx;
    private final double scale;
    /** Срез (режим «срез»); {@code null} — детальность по профилю. */
    private final io.hammerhall.data.hld.HldSlice slice;
    // срез: набор|таблица → ключи, дошедшие до книги, и ключи документов «по одному» (самопроверка)
    private final Map<String, java.util.BitSet[]> sliceSeen = new TreeMap<>();
    private final Path dir;
    private final DataOutputStream[] spill = new DataOutputStream[MONTHS];
    private final long[] spillDocs = new long[MONTHS];
    private long nextTemp = 1;
    private long lines;
    private final Map<String, long[]> byKind = new TreeMap<>();

    // оборотно-сальдовая: [юрлицо][счёт][месяц] — дебет и кредит
    private final long[][][] tbD = new long[E][Chart.size()][MONTHS];
    private final long[][][] tbC = new long[E][Chart.size()][MONTHS];
    // по событиям (до сводных) — для самопроверки «профиль не меняет оборотку»
    private final long[][][] evD = new long[E][Chart.size()][MONTHS];
    private final long[][][] evC = new long[E][Chart.size()][MONTHS];
    // сальдо ВГО: [юрлицо][партнёр][счёт][месяц] — обороты Дт − Кт
    private final long[][][][] ic = new long[E][E][][];
    // Дт − Кт по юрлицу за сутки
    private final long[][] day = new long[E][DAYS];
    // зеркало: движение по счетам 51, 52, 55.41 юрлиц группы за сутки (приход, расход; переоценка — отдельно)
    private final long[][] mirrorIn = new long[E][DAYS], mirrorOut = new long[E][DAYS], mirrorReval = new long[E][DAYS];
    // проведённое позже чем через 60 дней после конца своего месяца (раньше любой подачи отчётности): юрлицо, счёт,
    // месяц, момент, Дт − Кт
    static final long LAG_SECONDS = 60L * 86_400;
    private final LongList lagE = new LongList(), lagAcc = new LongList(), lagM = new LongList(), lagAt = new LongList(),
            lagAmt = new LongList();
    private final Map<String, RandomStreams.Stream> unit = new HashMap<>();
    // валютные остатки: [юрлицо][счёт][валюта] — в валюте (стомиллионные) и в рублях
    private final long[][][] curNano = new long[E][Chart.size()][Currencies.ALL.size()];
    private final long[][][] curRub = new long[E][Chart.size()][Currencies.ALL.size()];
    // вложения во внеоборотные активы по объекту (08.04, 08.05)
    private final Map<Integer, Long> wip = new HashMap<>();
    private static final int A0804 = Chart.index("08.04"), A0805 = Chart.index("08.05"), A9902 = Chart.index("99.02"),
            A6804 = Chart.index("68.04");
    // по статьям: [юрлицо][статья][месяц] — Дт − Кт строк затрат и результата (20, 26, 44, 90, 91, 99.02, 08.05)
    private final long[][][] items = new long[E][io.hammerhall.data.hld.model.Items.all().size() + 1][MONTHS];
    private static final boolean[] PL = new boolean[Chart.size()];
    // обороты без закрытия месяца и года: [юрлицо][счёт][месяц] — для отчёта о финансовых результатах
    private final long[][][] opD = new long[E][Chart.size()][MONTHS], opC = new long[E][Chart.size()][MONTHS];

    static {
        for (int a = 0; a < Chart.size(); a++) {
            String c = Chart.code(a);
            PL[a] = c.startsWith("20") || c.startsWith("26") || c.startsWith("44") || (c.startsWith("90") && !c.equals("90.09"))
                    || c.equals("91.01") || c.equals("91.02") || c.equals("99.02") || c.equals("08.05");
        }
    }
    private final Map<SumKey, Summary> summaries = new LinkedHashMap<>();
    private long violations;
    private final List<String> violationExamples = new ArrayList<>();

    public Journal(GenContext ctx, Path dir) throws IOException {
        this.ctx = ctx;
        this.scale = ctx.profile().scale();
        this.slice = io.hammerhall.data.hld.HldSlice.current();
        if (slice != null) ctx.put(io.hammerhall.data.hld.HldSlice.KEY, slice);
        this.dir = dir;
        Files.createDirectories(dir);
        for (int a = 0; a < E; a++) for (int b = 0; b < E; b++) ic[a][b] = null;
    }

    // ---------------------------------------------------------------- время

    public static int month(LocalDate d) {
        int m = (int) FIRST.until(YearMonth.from(d), java.time.temporal.ChronoUnit.MONTHS);
        if (m < 0 || m >= MONTHS) throw new IllegalArgumentException("дата вне книги: " + d);
        return m;
    }

    public static YearMonth ym(int month) {
        return FIRST.plusMonths(month);
    }

    public static int dayIndex(LocalDate d) {
        return (int) (d.toEpochDay() - DAY0.toEpochDay());
    }

    public static LocalDate date(long epochSecond) {
        return java.time.Instant.ofEpochSecond(epochSecond).atZone(MSK).toLocalDate();
    }

    /** Момент местного (московского) времени. */
    public static long at(LocalDate d, int hour, int minute) {
        return d.atTime(hour, minute).atZone(MSK).toEpochSecond();
    }

    // ---------------------------------------------------------------- документы

    public Doc doc(int entity, String kind, LocalDate date, long eventAt) {
        Kinds.prefix(kind);
        return new Doc(entity, kind, date, eventAt);
    }

    /**
     * Документ «по одному»? Срез — строка источника (набор, таблица, id) есть в срезе; иначе — жребий потока
     * {@code hld.individual.<stream>} по id меньше масштаба профиля.
     */
    public boolean individual(String dataset, String table, String stream, long id) {
        if (slice == null) return individual(stream, id);
        boolean one = slice.contains(dataset, table, id);
        java.util.BitSet[] b = sliceSeen.computeIfAbsent(dataset + "|" + table, k -> new java.util.BitSet[]{new java.util.BitSet(),
                new java.util.BitSet()});
        b[0].set((int) id);
        if (one) b[1].set((int) id);
        return one;
    }

    /** Режим «срез»: детальность — по строкам среза, а не по доле профиля. */
    public boolean sliceMode() {
        return slice != null;
    }

    /** Срез: набор|таблица → {ключи, дошедшие до книги; ключи документов «по одному»}; пусто — режима нет. */
    public Map<String, java.util.BitSet[]> sliceSeen() {
        return sliceSeen;
    }

    private boolean individual(String table, long id) {
        if (scale >= 1.0) return true;
        RandomStreams.Stream s = unit.computeIfAbsent(table, t -> ctx.stream("hld.individual." + t));
        return s.unit(id) < scale;
    }

    /** То же для доли в {@code small}: такие документы — «по одному» во всех профилях (заложенное — среди них). */
    public boolean individualEverywhere(String table, long id) {
        RandomStreams.Stream s = unit.computeIfAbsent(table, t -> ctx.stream("hld.individual." + t));
        return s.unit(id) < 0.01;
    }

    /**
     * Массовый документ: по одному или в сводный документ дня (ключ сводного — юрлицо, вид, дата, контрагент, договор).
     * Источник документа — строка (набор, таблица, {@code id}); {@code stream} — поток жребия профиля.
     */
    public long mass(Doc d, String stream, long id) throws IOException {
        if (!Kinds.mass(d.kind)) throw new IllegalArgumentException("сводным может быть только массовый вид, не " + d.kind);
        if (d.srcTable == null || !Long.toString(id).equals(d.srcKey)) {
            throw new IllegalArgumentException("массовый документ: ключ источника " + d.srcTable + " " + d.srcKey + " ≠ " + id);
        }
        if (individual(d.srcDataset, d.srcTable, stream, id)) return post(d);
        account(d, evD, evC);
        SumKey k = new SumKey(d.entity, d.kind, d.date, d.cp, d.ct, d.srcDataset, d.srcTable, d.cur);
        Summary s = summaries.computeIfAbsent(k, x -> new Summary());
        s.add(d);
        long day = d.date.toEpochDay();
        long[] h = horizon.computeIfAbsent(d.srcDataset + "|" + d.srcTable, x -> new long[]{Long.MIN_VALUE, Long.MIN_VALUE / 2});
        if (day > h[0]) {
            h[0] = day;
            if (day - h[1] > SUMMARY_DAYS + 7) {
                flushOlder(d.srcDataset, d.srcTable, day - SUMMARY_DAYS);
                h[1] = day - SUMMARY_DAYS;
            }
        }
        return 0;
    }

    /**
     * Сводные копятся в памяти не дольше {@value #SUMMARY_DAYS} суток от самой поздней даты своего источника (таблицы):
     * источники идут почти по времени, поэтому старые сутки проводятся по ходу (опоздавшее событие — ещё один сводный
     * документ тех же суток; оборотка от этого не меняется).
     */
    static final int SUMMARY_DAYS = 62;
    // набор и таблица источника → {самая поздняя дата, граница проведённого}
    private final Map<String, long[]> horizon = new HashMap<>();

    private void flushOlder(String dataset, String table, long beforeDay) throws IOException {
        Map<SumKey, Summary> old = new LinkedHashMap<>();
        var it = summaries.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (Objects.equals(e.getKey().dataset, dataset) && Objects.equals(e.getKey().table, table) && e.getKey().date.toEpochDay() < beforeDay) {
                old.put(e.getKey(), e.getValue());
                it.remove();
            }
        }
        postSummaries(old);
    }

    /** Провести накопленные сводные документы (конец источника). */
    public void flushSummaries() throws IOException {
        postSummaries(summaries);
        summaries.clear();
        horizon.clear();
    }

    private void postSummaries(Map<SumKey, Summary> batch) throws IOException {
        for (Map.Entry<SumKey, Summary> e : batch.entrySet()) {
            SumKey k = e.getKey();
            Summary s = e.getValue();
            long end = at(k.date, 23, 59) + 59;
            Doc d = new Doc(k.entity, k.kind, k.date, s.lastEvent);
            d.postedAt = Math.max(s.lastPosted, end + 600);
            d.createdAt = d.postedAt;
            d.cp = k.cp;
            d.ct = k.ct;
            d.amount = s.amount;
            if (s.hasVat) d.vat = s.vat;
            d.cur = k.cur;
            if (s.hasCur) d.curNano = s.curNano;
            d.srcDataset = k.dataset;
            d.srcTable = k.table;
            d.summary = s.count;
            int regular = s.entryOf.size();
            for (Map.Entry<LineKey, long[]> le : s.lines.entrySet()) {
                LineKey lk = le.getKey();
                long[] v = le.getValue();
                Line l = new Line();
                l.entry = lk.entry > 0 ? lk.entry : regular - lk.entry;
                l.acc = lk.acc;
                l.debit = lk.debit;
                l.amount = v[0];
                l.cur = lk.cur;
                l.curNano = v[1];
                l.qtyMilli = v[2];
                l.hasQty = lk.hasQty;
                l.cp = lk.cp;
                l.ct = lk.ct;
                l.ou = lk.ou;
                l.emp = lk.emp;
                l.item = lk.item;
                l.asset = lk.asset;
                l.ic = lk.ic;
                d.lines.add(l);
            }
            d.lines.sort(java.util.Comparator.comparingInt((Line l) -> l.entry).thenComparing(l -> !l.debit));
            post(d, false);
        }
    }

    public long post(Doc d) throws IOException {
        return post(d, true);
    }

    private long post(Doc d, boolean events) throws IOException {
        Objects.requireNonNull(d.date);
        if (d.status != 0) {
            validate(d);
            long temp = nextTemp++;
            write(month(d.date), temp, d);
            return temp;
        }
        // нулевые строки не пишутся
        d.lines.removeIf(l -> l.amount == 0 && l.curNano == 0 && l.qtyMilli == 0);
        if (d.lines.isEmpty()) return 0;
        if (d.postedAt < d.eventAt && d.authorKind == 0) d.postedAt = d.eventAt;
        // ночные пакеты и интеграция последних суток окна: проведены до «сейчас»
        if (d.postedAt >= NOW && d.eventAt < NOW && d.authorKind != 1) d.postedAt = NOW - 60;
        // документ создан не позже проведения
        if (d.createdAt > d.postedAt || (d.authorKind != 0 && d.createdAt == d.postedAt)) d.createdAt = d.postedAt - 60;
        validate(d);
        int m = month(d.date);
        if (events) account(d, evD, evC);
        account(d, tbD, tbC);
        int di = dayIndex(d.date);
        long monthEnd = at(ym(m).atEndOfMonth(), 23, 59) + 60;
        for (Line l : d.lines) {
            long signed = l.debit ? l.amount : -l.amount;
            day[d.entity][di] += signed;
            if (l.cur > 0) {
                curNano[d.entity][l.acc][l.cur] += l.debit ? l.curNano : -l.curNano;
                curRub[d.entity][l.acc][l.cur] += signed;
            }
            if (l.asset != 0 && (l.acc == A0804 || l.acc == A0805)) wip.merge(l.asset, signed, Long::sum);
            boolean closing = d.kind.equals("month_close") || d.kind.equals("year_close");
            if (l.item != 0 && PL[l.acc] && !closing) items[d.entity][l.item][m] += signed;
            if (!closing || l.acc == A9902 || l.acc == A6804) {
                if (l.debit) opD[d.entity][l.acc][m] += l.amount;
                else opC[d.entity][l.acc][m] += l.amount;
            }
            if (l.ic != 0) {
                long[][] t = ic[d.entity][l.ic];
                if (t == null) t = ic[d.entity][l.ic] = new long[Chart.size()][MONTHS];
                t[l.acc][m] += signed;
            }
            if (d.entity != Group.DRAUPNIR && d.status == 0 && mirrored(l.acc)) {
                if (d.kind.equals("fx_revaluation")) mirrorReval[d.entity][di] += signed;
                else if (signed >= 0) mirrorIn[d.entity][di] += signed;
                else mirrorOut[d.entity][di] -= signed;
            }
            if (d.postedAt >= monthEnd + LAG_SECONDS) {
                lagE.add(d.entity);
                lagAcc.add(l.acc);
                lagM.add(m);
                lagAt.add(d.postedAt);
                lagAmt.add(signed);
            }
        }
        long temp = nextTemp++;
        write(m, temp, d);
        lines += d.lines.size();
        byKind.computeIfAbsent(d.kind, k -> new long[2])[0]++;
        byKind.get(d.kind)[1] += d.lines.size();
        return temp;
    }

    private static final int A51 = Chart.index("51"), A52 = Chart.index("52"), A5541 = Chart.index("55.41");

    private static boolean mirrored(int acc) {
        return acc == A51 || acc == A52 || acc == A5541;
    }

    private void account(Doc d, long[][][] dd, long[][][] cc) {
        if (d.status != 0) return;
        int m = month(d.date);
        for (Line l : d.lines) {
            if (l.debit) dd[d.entity][l.acc][m] += l.amount;
            else cc[d.entity][l.acc][m] += l.amount;
        }
    }

    /** Двойная запись по каждой проводке: Σ Дт = Σ Кт, одна сторона — одна строка. */
    private void validate(Doc d) {
        Map<Integer, long[]> e = new TreeMap<>();
        for (Line l : d.lines) {
            long[] v = e.computeIfAbsent(l.entry, k -> new long[4]);
            if (l.debit) {
                v[0] += l.amount;
                v[2]++;
            } else {
                v[1] += l.amount;
                v[3]++;
            }
        }
        for (Map.Entry<Integer, long[]> x : e.entrySet()) {
            long[] v = x.getValue();
            boolean ok = v[0] == v[1] && (v[2] == 1 || v[3] == 1) && v[2] > 0 && v[3] > 0;
            if (!ok) {
                violations++;
                if (violationExamples.size() < 10) {
                    violationExamples.add(d.kind + " " + Group.get(d.entity).code() + " " + d.date + " проводка " + x.getKey()
                            + ": Дт " + v[0] + " (" + v[2] + " стр.), Кт " + v[1] + " (" + v[3] + " стр.); " + describe(d));
                }
            }
        }
    }

    private static String describe(Doc d) {
        StringBuilder sb = new StringBuilder();
        for (Line l : d.lines) sb.append(l.entry).append(l.debit ? " Дт " : " Кт ").append(Chart.code(l.acc)).append(' ').append(l.amount).append("; ");
        return sb.toString();
    }

    // ---------------------------------------------------------------- временный файл месяца

    private void write(int m, long temp, Doc d) throws IOException {
        DataOutputStream o = spill[m];
        if (o == null) {
            OutputStream f = new GZIPOutputStream(Files.newOutputStream(dir.resolve("m" + m + ".bin.gz")), 1 << 16) {
                {
                    def.setLevel(Deflater.BEST_SPEED);
                }
            };
            o = spill[m] = new DataOutputStream(new BufferedOutputStream(f, 1 << 16));
        }
        spillDocs[m]++;
        o.writeLong(temp);
        o.writeByte(d.entity);
        o.writeUTF(d.kind);
        o.writeInt((int) d.date.toEpochDay());
        o.writeLong(d.eventAt);
        o.writeLong(d.postedAt);
        o.writeLong(d.createdAt);
        o.writeInt(d.cp);
        o.writeInt(d.ct);
        o.writeLong(d.amount);
        o.writeLong(d.vat);
        o.writeByte(d.cur);
        o.writeLong(d.curNano);
        o.writeUTF(nz(d.srcDataset));
        o.writeUTF(nz(d.srcTable));
        o.writeUTF(nz(d.srcKey));
        o.writeByte(d.authorKind);
        o.writeInt(d.author);
        o.writeLong(d.corrects);
        o.writeInt(d.summary);
        o.writeUTF(nz(d.comment));
        o.writeByte(d.status);
        o.writeByte(d.flags);
        o.writeInt(d.lines.size());
        for (Line l : d.lines) {
            o.writeShort(l.entry);
            o.writeShort(l.acc);
            o.writeBoolean(l.debit);
            o.writeLong(l.amount);
            o.writeByte(l.cur);
            o.writeLong(l.curNano);
            o.writeBoolean(l.hasQty);
            o.writeLong(l.qtyMilli);
            o.writeInt(l.cp);
            o.writeInt(l.ct);
            o.writeInt(l.ou);
            o.writeInt(l.emp);
            o.writeShort(l.item);
            o.writeInt(l.asset);
            o.writeByte(l.ic);
            o.writeUTF(nz(l.srcDataset));
            o.writeUTF(nz(l.srcTable));
            o.writeUTF(nz(l.key));
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String zn(String s) {
        return s.isEmpty() ? null : s;
    }

    /** Закрыть временные файлы (после последнего проведения). */
    public void finish() throws IOException {
        if (!summaries.isEmpty()) throw new IllegalStateException("остались непроведённые сводные документы");
        for (int m = 0; m < MONTHS; m++) {
            if (spill[m] != null) {
                spill[m].close();
                spill[m] = null;
            }
        }
    }

    /** Прочитанный документ месяца. */
    public static final class Rec {
        public long temp;
        public int entity;
        public String kind;
        public LocalDate date;
        public long eventAt, postedAt, createdAt;
        public int cp, ct;
        public long amount, vat, curNano;
        public int cur;
        public String srcDataset, srcTable, srcKey;
        public int authorKind, author;
        public long corrects;
        public int summary;
        public String comment;
        public int status, flags;
        public Line[] lines;
    }

    /** Обработчик документа месяца. */
    public interface RecHandler {
        void rec(Rec r) throws IOException;
    }

    /** Документы месяца из временного файла — по одному, в порядке проведения (в памяти — один документ). */
    public void each(int m, RecHandler h) throws IOException {
        Path p = dir.resolve("m" + m + ".bin.gz");
        if (!Files.exists(p)) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(p), 1 << 16), 1 << 16))) {
            Rec r;
            while ((r = readRec(in)) != null) h.rec(r);
        }
    }

    /** Папка временных файлов книги. */
    public Path dir() {
        return dir;
    }

    /** Прочитать документ (null — конец файла). */
    public static Rec readRec(DataInputStream in) throws IOException {
        Rec r = new Rec();
        try {
            r.temp = in.readLong();
        } catch (EOFException e) {
            return null;
        }
        r.entity = in.readUnsignedByte();
        r.kind = in.readUTF().intern();
        r.date = LocalDate.ofEpochDay(in.readInt());
        r.eventAt = in.readLong();
        r.postedAt = in.readLong();
        r.createdAt = in.readLong();
        r.cp = in.readInt();
        r.ct = in.readInt();
        r.amount = in.readLong();
        r.vat = in.readLong();
        r.cur = in.readByte();
        r.curNano = in.readLong();
        r.srcDataset = zn(in.readUTF());
        if (r.srcDataset != null) r.srcDataset = r.srcDataset.intern();
        r.srcTable = zn(in.readUTF());
        if (r.srcTable != null) r.srcTable = r.srcTable.intern();
        r.srcKey = zn(in.readUTF());
        r.authorKind = in.readByte();
        r.author = in.readInt();
        r.corrects = in.readLong();
        r.summary = in.readInt();
        r.comment = zn(in.readUTF());
        r.status = in.readByte();
        r.flags = in.readByte();
        int n = in.readInt();
        r.lines = new Line[n];
        for (int i = 0; i < n; i++) {
            Line l = new Line();
            l.entry = in.readShort();
            l.acc = in.readShort();
            l.debit = in.readBoolean();
            l.amount = in.readLong();
            l.cur = in.readByte();
            l.curNano = in.readLong();
            l.hasQty = in.readBoolean();
            l.qtyMilli = in.readLong();
            l.cp = in.readInt();
            l.ct = in.readInt();
            l.ou = in.readInt();
            l.emp = in.readInt();
            l.item = in.readShort();
            l.asset = in.readInt();
            l.ic = in.readByte();
            l.srcDataset = zn(in.readUTF());
            if (l.srcDataset != null) l.srcDataset = l.srcDataset.intern();
            l.srcTable = zn(in.readUTF());
            if (l.srcTable != null) l.srcTable = l.srcTable.intern();
            l.key = zn(in.readUTF());
            r.lines[i] = l;
        }
        return r;
    }

    /** Записать документ (тот же формат, что у временного файла месяца). */
    public static void writeRec(DataOutputStream o, Rec r) throws IOException {
        o.writeLong(r.temp);
        o.writeByte(r.entity);
        o.writeUTF(r.kind);
        o.writeInt((int) r.date.toEpochDay());
        o.writeLong(r.eventAt);
        o.writeLong(r.postedAt);
        o.writeLong(r.createdAt);
        o.writeInt(r.cp);
        o.writeInt(r.ct);
        o.writeLong(r.amount);
        o.writeLong(r.vat);
        o.writeByte(r.cur);
        o.writeLong(r.curNano);
        o.writeUTF(nz(r.srcDataset));
        o.writeUTF(nz(r.srcTable));
        o.writeUTF(nz(r.srcKey));
        o.writeByte(r.authorKind);
        o.writeInt(r.author);
        o.writeLong(r.corrects);
        o.writeInt(r.summary);
        o.writeUTF(nz(r.comment));
        o.writeByte(r.status);
        o.writeByte(r.flags);
        o.writeInt(r.lines.length);
        for (Line l : r.lines) {
            o.writeShort(l.entry);
            o.writeShort(l.acc);
            o.writeBoolean(l.debit);
            o.writeLong(l.amount);
            o.writeByte(l.cur);
            o.writeLong(l.curNano);
            o.writeBoolean(l.hasQty);
            o.writeLong(l.qtyMilli);
            o.writeInt(l.cp);
            o.writeInt(l.ct);
            o.writeInt(l.ou);
            o.writeInt(l.emp);
            o.writeShort(l.item);
            o.writeInt(l.asset);
            o.writeByte(l.ic);
            o.writeUTF(nz(l.srcDataset));
            o.writeUTF(nz(l.srcTable));
            o.writeUTF(nz(l.key));
        }
    }

    public void deleteSpill(int m) throws IOException {
        Files.deleteIfExists(dir.resolve("m" + m + ".bin.gz"));
    }

    public long documents() {
        return nextTemp - 1;
    }

    // ---------------------------------------------------------------- оборотно-сальдовая

    /** Дебетовый оборот юрлица по счёту за месяц. */
    public long debit(int entity, String acc, int m) {
        return tbD[entity][Chart.index(acc)][m];
    }

    public long credit(int entity, String acc, int m) {
        return tbC[entity][Chart.index(acc)][m];
    }

    public long debit(int entity, int acc, int m) {
        return tbD[entity][acc][m];
    }

    public long credit(int entity, int acc, int m) {
        return tbC[entity][acc][m];
    }

    /** Сальдо (Дт − Кт) на конец месяца {@code m} включительно. */
    public long balance(int entity, String acc, int m) {
        int a = Chart.index(acc);
        long s = 0;
        for (int i = 0; i <= m; i++) s += tbD[entity][a][i] - tbC[entity][a][i];
        return s;
    }

    public long balance(int entity, int a, int m) {
        long s = 0;
        for (int i = 0; i <= m; i++) s += tbD[entity][a][i] - tbC[entity][a][i];
        return s;
    }

    /** Обороты месяца Дт − Кт по всем счетам, начинающимся с префикса. */
    public long turnover(int entity, String prefix, int m) {
        long s = 0;
        for (int a = 0; a < Chart.size(); a++) {
            if (Chart.all().get(a).postable() && Chart.code(a).startsWith(prefix)) s += tbD[entity][a][m] - tbC[entity][a][m];
        }
        return s;
    }

    /** Сальдо ВГО (Дт − Кт) юрлица с партнёром по счёту на конец месяца. */
    public long icBalance(int entity, int partner, int acc, int m) {
        long[][] t = ic[entity][partner];
        if (t == null) return 0;
        long s = 0;
        for (int i = 0; i <= m; i++) s += t[acc][i];
        return s;
    }

    public long icTurnover(int entity, int partner, int acc, int m) {
        long[][] t = ic[entity][partner];
        return t == null ? 0 : t[acc][m];
    }

    /** Отпечаток оборотки: sha256 строк «юрлицо счёт месяц дебет кредит» (одинаков во всех профилях). */
    public String tbDigest(boolean events) {
        long[][][] dd = events ? evD : tbD, cc = events ? evC : tbC;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            for (int e = 1; e < E; e++) {
                for (int a = 0; a < Chart.size(); a++) {
                    for (int m = 0; m < MONTHS; m++) {
                        if (dd[e][a][m] == 0 && cc[e][a][m] == 0) continue;
                        sb.setLength(0);
                        sb.append(e).append(' ').append(Chart.code(a)).append(' ').append(ym(m)).append(' ')
                                .append(dd[e][a][m]).append(' ').append(cc[e][a][m]).append('\n');
                        md.update(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            }
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Строк оборотки (юрлицо × счёт × месяц с оборотом). */
    public long tbRows() {
        long n = 0;
        for (int e = 1; e < E; e++) for (int a = 0; a < Chart.size(); a++) for (int m = 0; m < MONTHS; m++) {
            if (tbD[e][a][m] != 0 || tbC[e][a][m] != 0) n++;
        }
        return n;
    }

    public long dayImbalance() {
        long bad = 0;
        for (int e = 0; e < E; e++) for (int d = 0; d < DAYS; d++) if (day[e][d] != 0) bad++;
        return bad;
    }

    public long violations() {
        return violations;
    }

    public List<String> violationExamples() {
        return violationExamples;
    }

    public long lines() {
        return lines;
    }

    public Map<String, long[]> byKind() {
        return byKind;
    }

    /** Валютный остаток (Дт − Кт) юрлица по счёту: {в валюте (стомиллионные), в рублях (коп.)}. */
    public long[] currencyBalance(int entity, String acc, String currency) {
        int a = Chart.index(acc), c = Currencies.index(currency);
        return new long[]{curNano[entity][a][c], curRub[entity][a][c]};
    }

    /** Оборот по счёту за месяц без закрытия месяца и года: {Дт, Кт}. */
    public long[] operating(int entity, String acc, int m) {
        int a = Chart.index(acc);
        return new long[]{opD[entity][a][m], opC[entity][a][m]};
    }

    /** Обороты статьи (Дт − Кт строк затрат и результата) юрлица за месяц. */
    public long item(int entity, int item, int m) {
        return items[entity][item][m];
    }

    /** Накоплено на 08.04 / 08.05 по объекту. */
    public long wip(int asset) {
        return wip.getOrDefault(asset, 0L);
    }

    // ---------------------------------------------------------------- зеркало в банке

    public long mirrorIn(int entity, int dayIdx) {
        return mirrorIn[entity][dayIdx];
    }

    public long mirrorOut(int entity, int dayIdx) {
        return mirrorOut[entity][dayIdx];
    }

    public long mirrorReval(int entity, int dayIdx) {
        return mirrorReval[entity][dayIdx];
    }

    /** Остаток юрлица на счетах в банке на конец дня (по зеркалу; переоценка — тоже). */
    public long[] dailyBankBalance(int entity) {
        long[] out = new long[DAYS];
        long s = 0;
        for (int d = 0; d < DAYS; d++) {
            s += mirrorIn[entity][d] - mirrorOut[entity][d] + mirrorReval[entity][d];
            out[d] = s;
        }
        return out;
    }

    // ---------------------------------------------------------------- проведённое после конца месяца

    /**
     * Суммы (Дт − Кт) по юрлицу и счёту за месяцы ≤ {@code m}, проведённые позже момента {@code after}: [юрлицо][счёт].
     * Учитываются строки, проведённые позже 60 дней после конца своего месяца, — момент подачи отчётности не раньше.
     */
    public long[][] postedAfter(int m, long after) {
        long[][] out = new long[E][Chart.size()];
        for (int i = 0; i < lagE.size(); i++) {
            if (lagM.get(i) <= m && lagAt.get(i) > after) out[(int) lagE.get(i)][(int) lagAcc.get(i)] += lagAmt.get(i);
        }
        return out;
    }

    // ---------------------------------------------------------------- сводные

    private record SumKey(int entity, String kind, LocalDate date, int cp, int ct, String dataset, String table, int cur) {
    }

    private record LineKey(int entry, int acc, boolean debit, int cur, boolean hasQty, int cp, int ct, int ou, int emp,
                           int item, int asset, int ic) {
    }

    /**
     * Сводный документ дня. Проводки источников сливаются по «опорной» строке — стороне из одной строки (при одной строке
     * с обеих сторон — дебету): у слитой проводки одна строка опорной стороны и строки другой стороны по субконто, так что
     * правило «одна сторона — одна строка» сохраняется.
     */
    private static final class Summary {
        int count;
        long amount, vat, curNano, lastEvent, lastPosted;
        boolean hasVat, hasCur;
        final Map<LineKey, long[]> lines = new LinkedHashMap<>();
        final Map<LineKey, Integer> entryOf = new HashMap<>();
        private int odd;

        void add(Doc d) {
            count++;
            amount += d.amount;
            if (d.vat != Long.MIN_VALUE) {
                hasVat = true;
                vat += d.vat;
            }
            if (d.curNano != Long.MIN_VALUE) {
                hasCur = true;
                curNano += d.curNano;
            }
            lastEvent = Math.max(lastEvent, d.eventAt);
            lastPosted = Math.max(lastPosted, d.postedAt);
            Map<Integer, List<Line>> byEntry = new TreeMap<>();
            for (Line l : d.lines) {
                if (l.amount == 0 && l.curNano == 0 && l.qtyMilli == 0) continue;
                byEntry.computeIfAbsent(l.entry, k -> new ArrayList<>(4)).add(l);
            }
            for (List<Line> group : byEntry.values()) {
                int dr = 0, cr = 0;
                Line dl = null, cl = null;
                for (Line l : group) {
                    if (l.debit) {
                        dr++;
                        dl = l;
                    } else {
                        cr++;
                        cl = l;
                    }
                }
                Line anchor = dr == 1 ? dl : cr == 1 ? cl : null;
                int entry;
                if (anchor == null) {
                    entry = -(++odd); // не по правилу — отдельной проводкой (проверка двойной записи её покажет)
                } else {
                    LineKey ak = key(anchor.amount < 0 ? -1 : 1, anchor); // сторно — отдельно от прямых
                    entry = entryOf.computeIfAbsent(ak, x -> entryOf.size() + 1);
                }
                for (Line l : group) {
                    long[] v = lines.computeIfAbsent(key(entry, l), x -> new long[3]);
                    v[0] += l.amount;
                    v[1] += l.curNano;
                    v[2] += l.qtyMilli;
                }
            }
        }

        private static LineKey key(int entry, Line l) {
            return new LineKey(entry, l.acc, l.debit, l.cur, l.hasQty, l.cp, l.ct, l.ou, l.emp, l.item, l.asset, l.ic);
        }
    }

    /** Растущий массив long. */
    public static final class LongList {
        private long[] a = new long[1024];
        private int n;

        public void add(long v) {
            if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2);
            a[n++] = v;
        }

        public long get(int i) {
            return a[i];
        }

        public int size() {
            return n;
        }
    }
}
