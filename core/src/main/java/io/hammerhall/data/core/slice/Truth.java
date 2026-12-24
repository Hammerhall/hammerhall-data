package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.world.WorldSlice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Истина людей из {@code full} «Фенсалира» ({@code persons}, {@code person_records}, {@code mdm_records} и его
 * {@code manifest.json}): жребий и вес каждого человека ({@link WorldSlice}), зёрна каждого среза, ключи записей
 * зёрен по таблицам корней (ключ — по типу поля корня, {@link Keys}).
 */
public final class Truth {
    /** Бренды записей ({@code mdm_records.source}); профиль поддержки — не бренд. */
    public static final List<String> BRANDS = List.of("kremen", "draupnir", "grotti", "vigrid", "odin", "nine", "svartalfheim");
    public static final String SUPPORT = "support";
    public static final List<String> FILES = List.of("persons.tsv.gz", "person_records.tsv.gz", "mdm_records.tsv.gz", "manifest.json");

    /** Зёрна одного среза. */
    public static final class Seeds {
        public final SliceProfile profile;
        public final LongKeys persons = new LongKeys(), records = new LongKeys(), support = new LongKeys();
        /** Ключи записей зёрен по корню {@code код.таблица}. */
        public final Map<String, LongKeys> keys = new LinkedHashMap<>();
        public long count;

        Seeds(SliceProfile profile) {
            this.profile = profile;
        }

        public LongKeys keys(String root) {
            return keys.computeIfAbsent(root, k -> new LongKeys());
        }
    }

    public final long storeCustomers;
    /** Людей ({@code persons}); номера — {@link #exists} (в {@code full} — подряд 1…N, в поддельных мирах — с дырами). */
    public final int persons;
    /** Наибольший номер человека (размер массивов по номеру). */
    public final int maxPerson;
    public final java.util.BitSet exists;
    public final double[] draw;
    public final byte[] brands;
    public final short[] mask;
    public final long records;
    /** Ключи всех записей по корню {@code код.таблица} — «в истине». */
    public final Map<String, LongKeys> truthKeys = new LinkedHashMap<>();
    public final LongKeys supportKeys = new LongKeys(), recordIds = new LongKeys();
    /** Записи по корню, у которых в плане нет корня (ошибка ролей), — число. */
    public final Map<String, Long> unrooted = new LinkedHashMap<>();
    public final List<Seeds> seeds = new ArrayList<>();

    private Truth(long storeCustomers, java.util.BitSet exists) {
        this.storeCustomers = storeCustomers;
        this.exists = exists;
        this.persons = exists.cardinality();
        this.maxPerson = Math.max(0, exists.length() - 1);
        this.draw = new double[maxPerson + 1];
        this.brands = new byte[maxPerson + 1];
        this.mask = new short[maxPerson + 1];
        this.records = 0;
    }

    private Truth(Truth t, long records) {
        this.storeCustomers = t.storeCustomers;
        this.exists = t.exists;
        this.persons = t.persons;
        this.maxPerson = t.maxPerson;
        this.draw = t.draw;
        this.brands = t.brands;
        this.mask = t.mask;
        this.records = records;
    }

    /**
     * Корни людей плана, чей ключ — ключ записи бренда ({@code поле} или {@code поле=person}: у «Кременъ» номер клиента
     * = номер человека): {@code код.таблица} → целое ли поле ключа.
     */
    static Map<String, Boolean> brandRoots(Plan plan) {
        Map<String, Boolean> m = new LinkedHashMap<>();
        for (Plan.DatasetPlan d : plan.datasets.values()) {
            for (Plan.TablePlan t : d.tables.values()) {
                if (t.role.role() == Role.ROOT && (t.role.root().kind() == PersonKey.Kind.BRAND || t.role.root().kind() == PersonKey.Kind.PERSON)) {
                    m.put(d.code + "." + t.name(), t.table.column(t.role.root().column()).type().integral());
                }
            }
        }
        return m;
    }

    @SuppressWarnings("unchecked")
    public static Truth load(Plan plan, Path dir, List<SliceProfile> profiles) throws IOException {
        Map<String, Object> m = (Map<String, Object>) Json.parse(Files.readString(dir.resolve("manifest.json"), StandardCharsets.UTF_8));
        long sto = -1;
        for (Map<String, Object> in : (List<Map<String, Object>>) m.get("inputs")) {
            if ("store_customers".equals(in.get("input"))) sto = ((Number) in.get("rows")).longValue();
        }
        if (sto < 0) throw new IOException(dir + "/manifest.json: нет входа store_customers — число клиентов «Кременъ»");
        java.util.BitSet exists = new java.util.BitSet();
        try (TsvReader r = new TsvReader(dir.resolve("persons.tsv.gz"))) {
            int ci = r.col("id");
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) {
                long p = l.asLong(ci);
                if (p < 1 || p >= Integer.MAX_VALUE) throw new IOException("persons: номер " + p);
                exists.set((int) p);
            }
        }
        Truth base = new Truth(sto, exists);
        Map<String, Boolean> roots = brandRoots(plan);
        // person_records: запись → человек, наименьшая запись человека
        long[] minRec = new long[base.maxPerson + 1];
        Arrays.fill(minRec, Long.MAX_VALUE);
        int cap = 1 << 20;
        long[] recId = new long[cap];
        int[] recPerson = new int[cap];
        int nr = 0;
        try (TsvReader r = new TsvReader(dir.resolve("person_records.tsv.gz"))) {
            int cr = r.col("record_id"), cp = r.col("person_id");
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) {
                long rec = l.asLong(cr);
                int p = Math.toIntExact(l.asLong(cp));
                if (p < 1 || p > base.maxPerson || !base.exists.get(p)) throw new IOException("person_records: нет человека " + p);
                if (nr == recId.length) {
                    recId = Arrays.copyOf(recId, nr * 2);
                    recPerson = Arrays.copyOf(recPerson, nr * 2);
                }
                recId[nr] = rec;
                recPerson[nr] = p;
                nr++;
                if (rec < minRec[p]) minRec[p] = rec;
            }
        }
        // mdm_records — в том же порядке id: бренд записи → человек; корень и ключ записи
        int[] recRoot = new int[nr];
        long[] recKey = new long[nr];
        List<String> rootNames = new ArrayList<>();
        Map<String, Integer> rootIdx = new LinkedHashMap<>();
        Truth t = new Truth(base, nr);
        try (TsvReader r = new TsvReader(dir.resolve("mdm_records.tsv.gz"))) {
            int ci = r.col("id"), cs = r.col("source"), cd = r.col("dataset"), ct = r.col("source_table"), ck = r.col("source_key");
            TsvReader.Line l = new TsvReader.Line();
            int i = 0;
            while (r.next(l)) {
                if (i >= nr || l.asLong(ci) != recId[i]) {
                    throw new IOException("mdm_records и person_records — не одни записи по порядку (строка " + i + ")");
                }
                String src = l.text(cs);
                int b = BRANDS.indexOf(src);
                int p = recPerson[i];
                if (b >= 0) t.mask[p] |= (short) (1 << b);
                t.recordIds.add(recId[i]);
                if (SUPPORT.equals(src)) {
                    recRoot[i] = -2;
                    recKey[i] = l.asLong(ck);
                    t.supportKeys.add(recKey[i]);
                } else {
                    String code = LinkFile.code(l.text(cd)), table = l.text(ct);
                    String root = code + "." + table;
                    Boolean integral = roots.get(root);
                    if (integral == null) {
                        t.unrooted.merge(root, 1L, Long::sum);
                        recRoot[i] = -1;
                    } else {
                        Integer k = rootIdx.get(root);
                        if (k == null) {
                            k = rootNames.size();
                            rootNames.add(root);
                            rootIdx.put(root, k);
                        }
                        recRoot[i] = k;
                        recKey[i] = integral ? l.asLong(ck) : Keys.text(l.bytes(), l.from(ck), l.to(ck));
                        t.truthKeys.computeIfAbsent(root, x -> new LongKeys()).add(recKey[i]);
                    }
                }
                i++;
            }
            if (i != nr) throw new IOException("mdm_records: строк " + i + ", в person_records " + nr);
        }
        int kremen = 1 << BRANDS.indexOf("kremen");
        for (int p = exists.nextSetBit(1); p >= 0; p = exists.nextSetBit(p + 1)) {
            if (WorldSlice.storeCustomer(p, t.storeCustomers)) t.mask[p] |= (short) kremen;
            t.brands[p] = (byte) Integer.bitCount(t.mask[p]);
            t.draw[p] = WorldSlice.draw(WorldSlice.key(p, minRec[p], t.storeCustomers));
        }
        for (SliceProfile sp : profiles) {
            Seeds s = new Seeds(sp);
            for (int p = exists.nextSetBit(1); p >= 0; p = exists.nextSetBit(p + 1)) {
                if (WorldSlice.seed(t.draw[p], t.brands[p], sp.share())) {
                    s.persons.add(p);
                    s.count++;
                }
            }
            for (int i = 0; i < nr; i++) {
                if (!s.persons.contains(recPerson[i])) continue;
                s.records.add(recId[i]);
                if (recRoot[i] == -2) s.support.add(recKey[i]);
                else if (recRoot[i] >= 0) s.keys(rootNames.get(recRoot[i])).add(recKey[i]);
            }
            t.seeds.add(s);
        }
        return t;
    }

    public Seeds seeds(SliceProfile p) {
        for (Seeds s : seeds) if (s.profile.equals(p)) return s;
        throw new IllegalArgumentException("нет среза " + p.name());
    }

    /** Ожидаемое число зёрен и σ при доле {@code share}: Σ min(1, s·w) и √Σ p(1−p); по стратам — {@code filter}. */
    public double[] expected(double share, java.util.function.IntPredicate filter) {
        double e = 0, v = 0;
        for (int p = exists.nextSetBit(1); p >= 0; p = exists.nextSetBit(p + 1)) {
            if (!filter.test(p)) continue;
            double q = Math.min(1.0, WorldSlice.threshold(brands[p], share));
            e += q;
            v += q * (1 - q);
        }
        return new double[]{e, Math.sqrt(v)};
    }
}
