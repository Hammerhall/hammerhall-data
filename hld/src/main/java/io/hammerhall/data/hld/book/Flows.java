package io.hammerhall.data.hld.book;

import io.hammerhall.data.core.gen.Key;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Что модули передают дальше по цепочке: эквайринг по суткам, строки выписок, счета поставщиков на проведение и
 * оплату, документы покупателям, операционные итоги для сверки книги с соседями.
 */
public final class Flows {
    public static final Key<Flows> KEY = Key.of("hld.flows");

    /** Способы эквайринга: карта, СБП, рассрочка. */
    public static final int CARD = 0, SBP = 1, INSTALLMENT = 2;
    /** Тариф группы, сотые доли процента: 1,6 %, 0,4 %, 4 %. */
    public static final long[] FEE_BP = {160, 40, 400};

    /** Эквайринг: [юрлицо][день][способ] — нетто (оплаты − возвраты) и оплаты. */
    public final long[][][] acqNet = new long[Journal.E][Journal.DAYS][3];
    public final long[][][] acqGross = new long[Journal.E][Journal.DAYS][3];
    /** Эквайринг: [юрлицо][день][способ] — операций (оплат и возвратов) в реестре. */
    public final int[][][] acqRows = new int[Journal.E][Journal.DAYS][3];

    public void acquiring(int entity, LocalDate day, int method, long amount) {
        int d = Journal.dayIndex(day);
        acqNet[entity][d][method] += amount;
        if (amount > 0) acqGross[entity][d][method] += amount;
        acqRows[entity][d][method]++;
    }

    /** Строка выписки (документ — временный id книги; заменится окончательным). */
    public static final class Stmt {
        public int entity;
        public String currency = "RUB";
        public boolean special;
        public LocalDate date;
        public long at;
        public boolean in;
        public long amount;
        public String payer;
        public int cp;
        public String purpose;
        public long doc;
        /** Номер по порядку создания (ключ разноски). */
        public int seq;
    }

    /**
     * Строки выписок — на диск по мере создания (их миллионы у {@code full}): в памяти — момент, юрлицо и смещение
     * записи. Вызывающий может дописать поля строки (плательщик, валюта, спецсчёт) до следующего вызова {@link #stmt}.
     */
    private final Path dir;
    private OutputStream spill;
    private final ByteArrayOutputStream rec = new ByteArrayOutputStream(256);
    private final DataOutputStream recOut = new DataOutputStream(rec);
    private Stmt pending;
    private int stmtCount;
    private long offset;
    private final Journal.LongList stmtAt = new Journal.LongList(), stmtOff = new Journal.LongList(), stmtFlags = new Journal.LongList();

    public Flows(Path dir) {
        this.dir = dir;
    }

    public Stmt stmt(int entity, LocalDate date, long at, boolean in, long amount, int cp, String purpose, long doc) {
        flushPending();
        Stmt s = new Stmt();
        s.entity = entity;
        s.date = date;
        s.at = at;
        s.in = in;
        s.amount = amount;
        s.cp = cp;
        s.purpose = purpose;
        s.doc = doc;
        s.seq = stmtCount++;
        pending = s;
        return s;
    }

    private void flushPending() {
        if (pending == null) return;
        Stmt s = pending;
        pending = null;
        try {
            if (spill == null) spill = new BufferedOutputStream(Files.newOutputStream(dir.resolve("statements.bin")), 1 << 16);
            rec.reset();
            recOut.writeByte(s.entity);
            recOut.writeUTF(s.currency);
            recOut.writeBoolean(s.special);
            recOut.writeInt((int) s.date.toEpochDay());
            recOut.writeLong(s.at);
            recOut.writeBoolean(s.in);
            recOut.writeLong(s.amount);
            recOut.writeUTF(s.payer == null ? "" : s.payer);
            recOut.writeInt(s.cp);
            recOut.writeUTF(s.purpose);
            recOut.writeLong(s.doc);
            recOut.flush();
            rec.writeTo(spill);
            stmtAt.add(s.at);
            stmtOff.add(offset);
            stmtFlags.add(s.entity | (s.amount == 0 ? 0x100 : 0));
            offset += rec.size();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Строк выписок создано. */
    public int statements() {
        flushPending();
        return stmtCount;
    }

    public long stmtAt(int seq) {
        return stmtAt.get(seq);
    }

    public int stmtEntity(int seq) {
        return (int) (stmtFlags.get(seq) & 0xff);
    }

    public boolean stmtZero(int seq) {
        return (stmtFlags.get(seq) & 0x100) != 0;
    }

    /** Закрыть запись и открыть чтение строк по номеру. */
    public StmtReader statementsReader() throws IOException {
        flushPending();
        if (spill != null) {
            spill.close();
            spill = null;
        }
        return new StmtReader(dir.resolve("statements.bin"));
    }

    /** Чтение строки выписки по номеру создания. */
    public final class StmtReader implements AutoCloseable {
        private final Path path;
        private final RandomAccessFile raf;
        private byte[] buf = new byte[512];

        StmtReader(Path path) throws IOException {
            this.path = path;
            this.raf = Files.exists(path) ? new RandomAccessFile(path.toFile(), "r") : null;
        }

        public Stmt read(int seq) throws IOException {
            long from = stmtOff.get(seq), to = seq + 1 < stmtOff.size() ? stmtOff.get(seq + 1) : offset;
            int len = (int) (to - from);
            if (buf.length < len) buf = new byte[len * 2];
            raf.seek(from);
            raf.readFully(buf, 0, len);
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(buf, 0, len));
            Stmt s = new Stmt();
            s.entity = in.readUnsignedByte();
            s.currency = in.readUTF().intern();
            s.special = in.readBoolean();
            s.date = LocalDate.ofEpochDay(in.readInt());
            s.at = in.readLong();
            s.in = in.readBoolean();
            s.amount = in.readLong();
            String payer = in.readUTF();
            s.payer = payer.isEmpty() ? null : payer;
            s.cp = in.readInt();
            s.purpose = in.readUTF();
            s.doc = in.readLong();
            s.seq = seq;
            return s;
        }

        @Override
        public void close() throws IOException {
            if (raf != null) raf.close();
            Files.deleteIfExists(path);
        }
    }

    /** Строка счёта поставщика: на какой счёт затрат, статья, подразделение. */
    public static final class ApLine {
        public String description;
        public Integer product, batch;
        public long qtyMilli = 1000;
        public long amount; // без НДС, коп.
        public int vatRate;
        public long vat;
        public String account;
        public int item, ou, asset;
    }

    /** Счёт поставщика (в том числе ВГО — сторона покупателя). */
    public static final class ApInv {
        public int id;
        public int entity, cp, contract;
        public String kind; // goods, services, rent, intragroup, assets, travel
        public String number;
        public LocalDate date;
        public long receivedAt;
        public String currency = "RUB";
        public int dueDays;
        public int icSeller;
        public String purchaseOrder;
        public Integer request;
        public final List<ApLine> lines = new ArrayList<>();
        public long docTemp;
        public long paidTemp;
        public boolean prepaid;
        /** Оплачен в источнике (заказ «Кременъ» картой «Продакшн»): реестр платежей не нужен. */
        public boolean sourcePaid;
        /** Заложенное расхождение ВГО, исправленное у покупателя по акту сверки: дата, сумма без НДС и НДС. */
        public LocalDate fixDate;
        public long fixNet, fixVat;
        public String status;
        /** Документ продавца ВГО (customer_invoices.id), если есть. */
        public int arInvoice;
        public boolean planted;

        public long total() {
            long s = 0;
            for (ApLine l : lines) s += l.amount + l.vat;
            return s;
        }

        public long vat() {
            long s = 0;
            for (ApLine l : lines) s += l.vat;
            return s;
        }
    }

    public final List<ApInv> ap = new ArrayList<>();

    /** Документ покупателю (УПД B2B, акт ВГО, отчёт агента, корректировочный). */
    public static final class ArInv {
        public int id;
        public int entity, cp, contract;
        public String kind;
        public String number;
        public LocalDate date;
        public long amount, vat;
        public LocalDate due;
        public String status = "open";
        public Integer corrects;
        public long docTemp;
        public final List<Object[]> lines = new ArrayList<>(); // описание, товар, кол-во (тыс.), цена, сумма, ставка, НДС
    }

    public final List<ArInv> ar = new ArrayList<>();

    public ArInv ar(int entity, int cp, int contract, String kind, LocalDate date) {
        ArInv a = new ArInv();
        a.id = ar.size() + 1;
        a.entity = entity;
        a.cp = cp;
        a.contract = contract;
        a.kind = kind;
        a.date = date;
        ar.add(a);
        return a;
    }

    /** Операционные итоги для сверки: имя → по месяцам книги. */
    public final Map<String, long[]> control = new TreeMap<>();

    public void control(String name, LocalDate d, long v) {
        control.computeIfAbsent(name, k -> new long[Journal.MONTHS])[Journal.month(d)] += v;
    }

    public long[] control(String name) {
        return control.getOrDefault(name, new long[Journal.MONTHS]);
    }

    /** Проверки, найденные модулями по ходу (имя → нарушения). */
    public final Map<String, List<String>> issues = new TreeMap<>();

    public void issue(String check, String example) {
        List<String> l = issues.computeIfAbsent(check, k -> new ArrayList<>());
        if (l.size() < 5) l.add(example);
        issueCount.merge(check, 1L, Long::sum);
    }

    public final Map<String, Long> issueCount = new TreeMap<>();
    /** Заложенные поздние проводки (временные id книги). */
    public final java.util.Set<Long> late = new java.util.HashSet<>();

    /** Объявленные проверки модулей (имя → описание при успехе). */
    public final Map<String, String> declared = new TreeMap<>();

    public void declare(String check, String okDetail) {
        declared.put(check, okDetail);
    }
}
