package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.check.Integrity;
import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.world.WorldSlice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * Отчёт среза по собранным наборам: члены среза ({@code slice/slice_persons.tsv.gz}, {@code slice/slice_records.tsv.gz}),
 * разрешимость каждой ссылки (своей и описи) по таблицам среза, самопроверки и {@code slice.json}. Читает срез
 * ({@code out}), состояние ({@code state}) и манифесты {@code full}, если они есть.
 */
public final class Report {
    private Report() {
    }

    /** Доля проверяется по 3σ, если ожидается не меньше стольких зёрен (меньше — нормальное приближение не годится). */
    static final double MIN_EXPECTED = 10;

    /** Таблицы членов среза. */
    public static final Schema MEMBERS = members();

    private static Schema members() {
        Schema s = new Schema("slice", "world-slice-v1").group("m", "Члены среза");
        s.add(Table.of("slice_records", "m", "Записи истины, чья строка корня есть в срезе").title("Записи")
                .col("record_id", ColType.BIGINT, "Запись — sup.mdm_records.id")
                .col("dataset", ColType.TEXT, "Набор-источник записи").nullable()
                .col("source_table", ColType.TEXT, "Таблица записи").nullable()
                .col("source_key", ColType.TEXT, "Ключ записи у источника")
                .col("person_id", ColType.BIGINT, "Человек — sup.persons.id")
                .col("role", ColType.TEXT, "seed — запись зерна, touch — касанием").values("seed", "touch").pk("record_id"));
        s.add(Table.of("slice_persons", "m", "Люди среза: зёрна и задетые касанием").title("Люди")
                .col("person_id", ColType.BIGINT, "Человек — sup.persons.id")
                .col("draw", ColType.TEXT, "Жребий unit(20261207, sup.profile, ключ человека)")
                .col("weight", ColType.SMALLINT, "Вес: 4 — записи двух брендов и больше")
                .col("brands", ColType.SMALLINT, "Брендов у человека")
                .col("role", ColType.TEXT, "seed — зерно, touch — только касанием").values("seed", "touch").pk("person_id"));
        return s;
    }

    /** Ключи таблицы среза по полям (кэш на отчёт). */
    private static final class SliceKeys {
        final Path root;
        final Plan plan;
        final Map<String, LongKeys> cache = new LinkedHashMap<>();

        SliceKeys(Path root, Plan plan) {
            this.root = root;
            this.plan = plan;
        }

        LongKeys of(String code, String table, List<String> cols) throws IOException {
            String set = Plan.setName(code, table, cols);
            LongKeys k = cache.get(set);
            if (k != null) return k;
            Plan.TablePlan t = plan.datasets.get(code).table(table);
            Path f = root.resolve(code).resolve(table + ".tsv.gz");
            k = new LongKeys();
            if (Files.isRegularFile(f)) {
                try (TsvReader r = new TsvReader(f)) {
                    int[] c = new int[cols.size()];
                    for (int i = 0; i < c.length; i++) c[i] = r.col(cols.get(i));
                    boolean[] in = t.integral(cols);
                    TsvReader.Line l = new TsvReader.Line();
                    while (r.next(l)) {
                        long x = Keys.of(l, c, in);
                        if (x != Keys.NONE) k.add(x);
                    }
                }
            }
            cache.put(set, k);
            return k;
        }
    }

    private static Map<String, Object> check(boolean ok, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", ok);
        m.put("detail", detail);
        return m;
    }

    /** Число с двумя знаками — строкой (JSON выпусков — без дробных чисел). */
    private static String round(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> run(SliceRun run, SliceProfile sp, Path outRoot) throws IOException {
        Path root = outRoot.resolve(sp.name());
        Plan plan = run.plan;
        Truth truth = run.truth();
        Truth.Seeds seeds = truth.seeds(sp);
        Map<String, Object> checks = new LinkedHashMap<>();
        Map<String, Object> inputs = new LinkedHashMap<>(), datasets = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (Plan.DatasetPlan d : plan.datasets.values()) {
            if (!plan.active.contains(d.code)) continue;
            Path dir = root.resolve(d.code);
            if (!Files.isRegularFile(dir.resolve("manifest.json"))) {
                missing.add(d.code);
                continue;
            }
            Map<String, Object> man = (Map<String, Object>) Json.parse(Files.readString(dir.resolve("manifest.json"), StandardCharsets.UTF_8));
            SliceRun.PState ps = run.new PState(sp);
            run.loadStats(ps, d.code);
            Map<String, Object> tables = new LinkedHashMap<>();
            for (Map<String, Object> f : (List<Map<String, Object>>) man.get("files")) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("rows", f.get("rows"));
                e.put("sha256_tsv", f.get("sha256_tsv"));
                long[] st = ps.stats.get((String) f.get("table"));
                if (st != null) {
                    e.put("full_rows", st[0]);
                    e.put("own", st[1]);
                    e.put("touch", st[2]);
                    if (st[3] > 0 || st[4] > 0) {
                        e.put("if_kept", st[3]);
                        e.put("if_kept_dropped", st[4]);
                    }
                }
                tables.put((String) f.get("table"), e);
            }
            Map<String, Object> de = new LinkedHashMap<>();
            de.put("version", man.get("version"));
            de.put("tables", tables);
            datasets.put(d.code, de);
            Map<String, Object> ws = (Map<String, Object>) man.get("world_slice");
            Map<String, Object> ie = new LinkedHashMap<>();
            ie.put("version", man.get("version"));
            ie.put("manifest_sha256", ws == null ? null : ws.get("full_manifest_sha256"));
            Path fm = run.release(d.code).resolve("manifest.json");
            if (Files.isRegularFile(fm)) {
                Map<String, Object> full = (Map<String, Object>) Json.parse(Files.readString(fm, StandardCharsets.UTF_8));
                Map<String, Object> ft = new LinkedHashMap<>();
                for (Map<String, Object> f : (List<Map<String, Object>>) full.get("files")) {
                    Map<String, Object> x = new LinkedHashMap<>();
                    x.put("rows", f.get("rows"));
                    x.put("sha256_tsv", f.get("sha256_tsv"));
                    ft.put((String) f.get("table"), x);
                }
                ie.put("tables", ft);
            }
            inputs.put(d.code, ie);
        }
        checks.put("datasets", check(missing.isEmpty(), missing.isEmpty() ? "наборов " + datasets.size() : "нет наборов среза: " + missing));
        // разрешимость ссылок по таблицам среза
        SliceKeys sk = new SliceKeys(root, plan);
        SliceRun.PState ps = run.new PState(sp);
        Map<String, Object> links = new LinkedHashMap<>();
        long internalOrphans = 0;
        List<String> bad = new ArrayList<>();
        for (Plan.DatasetPlan d : plan.datasets.values()) {
            if (missing.contains(d.code) || !plan.active.contains(d.code)) continue;
            for (Plan.TablePlan t : d.order) {
                Path f = root.resolve(d.code).resolve(t.name() + ".tsv.gz");
                List<Plan.RefPlan> refs = new ArrayList<>();
                for (Plan.RefPlan r : t.touches) if (!missing.contains(r.tCode) && plan.active.contains(r.tCode)) refs.add(r);
                if (!Files.isRegularFile(f) || refs.isEmpty()) continue;
                int n = refs.size();
                long[] rows = new long[n], found = new long[n], fullOrphans = new long[n];
                LongKeys[] target = new LongKeys[n], absent = new LongKeys[n];
                boolean[] whole = new boolean[n];
                for (int i = 0; i < n; i++) {
                    Plan.RefPlan r = refs.get(i);
                    target[i] = sk.of(r.tCode, r.tTable, r.tCols);
                    absent[i] = SliceRun.readKeys(run.setFile(ps, r.target(), "absent"));
                    whole[i] = plan.datasets.get(r.tCode).table(r.tTable).whole();
                }
                Map<String, Map<String, String>> lookups = new LinkedHashMap<>();
                for (String lk : d.lookups) {
                    String[] p = lk.split("\\.");
                    lookups.put(lk, sliceLookup(root.resolve(d.code).resolve(p[0] + ".tsv.gz"), p[1], p[2]));
                }
                try (TsvReader rd = new TsvReader(f)) {
                    TsvReader.Line l = new TsvReader.Line();
                    while (rd.next(l)) {
                        for (int i = 0; i < n; i++) {
                            long k = refs.get(i).key(l, lookups);
                            if (k == Keys.NONE) continue;
                            rows[i]++;
                            if (target[i].contains(k)) found[i]++;
                            else if (whole[i] || (absent[i] != null && absent[i].contains(k))) fullOrphans[i]++;
                        }
                    }
                }
                for (int i = 0; i < n; i++) {
                    Plan.RefPlan r = refs.get(i);
                    long orphans = rows[i] - found[i];
                    if (orphans != fullOrphans[i]) bad.add(r.id + ": висит в срезе " + orphans + ", из них висит и в full " + fullOrphans[i]);
                    if (r.kind == Plan.Kind.LINK || r.kind == Plan.Kind.CHECK) {
                        Map<String, Object> e = new LinkedHashMap<>();
                        e.put("rows_from", rows[i]);
                        e.put("found", found[i]);
                        e.put("orphans", orphans);
                        e.put("orphans_full", fullOrphans[i]);
                        links.put(r.id.substring("link ".length()), e);
                    } else {
                        internalOrphans += orphans;
                    }
                }
            }
        }
        checks.put("links_resolvable", check(bad.isEmpty(), bad.isEmpty()
                ? "по каждой ссылке: висит в срезе ⇒ висит в full; связей описи " + links.size() + ", своих висячих (заложенных) " + internalOrphans
                : String.join("; ", bad.subList(0, Math.min(30, bad.size())))));
        // человек целиком: записи зёрен — строками корней
        List<String> whole = new ArrayList<>();
        for (Plan.DatasetPlan d : plan.datasets.values()) {
            if (missing.contains(d.code) || !plan.active.contains(d.code)) continue;
            SliceRun.PState st = run.new PState(sp);
            run.loadStats(st, d.code);
            for (Plan.TablePlan t : d.tables.values()) {
                if (t.role.role() != Role.ROOT) continue;
                // счёт строк = счёт записей — только у корня по своему ключу (поле ключа — первичный ключ)
                if (!t.table.primaryKey().equals(List.of(t.role.root().column()))) continue;
                String rootName = d.code + "." + t.name();
                Long hits = st.rootHits.get(t.name());
                long want = switch (t.role.root().kind()) {
                    case BRAND -> {
                        LongKeys k = seeds.keys.get(rootName);
                        yield k == null ? 0 : k.size();
                    }
                    case PERSON -> {
                        // корень по номеру человека: записи этой таблицы (у «Кременъ» — и клиенты без записи, номер
                        // ≤ N); нет записей сюда (sup.persons) — все зёрна
                        LongKeys k = seeds.keys.get(rootName);
                        boolean store = rootName.equals("sto.customers");
                        if (k == null && !store) yield seeds.count;
                        LongKeys want2 = new LongKeys();
                        if (k != null) want2.addAll(k);
                        if (store) seeds.persons.forEach(p -> {
                            if (WorldSlice.storeCustomer(p, truth.storeCustomers)) want2.add(p);
                        });
                        yield want2.size();
                    }
                    case SUPPORT -> seeds.support.size();
                    case RECORD -> seeds.records.size();
                };
                if (hits == null || hits != want) whole.add(rootName + ": зёрен-записей " + want + ", строк найдено " + hits);
            }
        }
        Map<String, Long> unrooted = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : truth.unrooted.entrySet()) {
            if (plan.active.contains(e.getKey().substring(0, e.getKey().indexOf('.')))) unrooted.put(e.getKey(), e.getValue());
        }
        if (!unrooted.isEmpty()) whole.add("записи истины без корня в ролях: " + unrooted);
        checks.put("persons_whole", check(whole.isEmpty(), whole.isEmpty() ? "у каждого зерна все записи — строками корней" : String.join("; ", whole)));
        // доли
        Map<String, Object> persons = new LinkedHashMap<>();
        double[] all = truth.expected(sp.share(), p -> true);
        long sumW = 0;
        for (int p = truth.exists.nextSetBit(1); p >= 0; p = truth.exists.nextSetBit(p + 1)) sumW += WorldSlice.weight(truth.brands[p]);
        persons.put("persons", truth.persons);
        persons.put("seeds", seeds.count);
        persons.put("sum_weight", sumW);
        persons.put("expected", round(all[0]));
        persons.put("sigma", round(all[1]));
        List<String> off = new ArrayList<>();
        if (all[0] >= MIN_EXPECTED && Math.abs(seeds.count - all[0]) > 3 * all[1]) off.add("всего: " + seeds.count + " при " + round(all[0]) + " ± " + round(all[1]));
        Map<String, Object> strata = new LinkedHashMap<>();
        strata.put("cross", stratum(truth, seeds, sp, p -> truth.brands[p] >= 2, off, "cross"));
        strata.put("single", stratum(truth, seeds, sp, p -> truth.brands[p] < 2, off, "single"));
        for (int b = 0; b < Truth.BRANDS.size(); b++) {
            int bit = 1 << b;
            strata.put(Truth.BRANDS.get(b), stratum(truth, seeds, sp, p -> (truth.mask[p] & bit) != 0, off, Truth.BRANDS.get(b)));
        }
        persons.put("strata", strata);
        checks.put("shares_3sigma", check(off.isEmpty(), off.isEmpty()
                ? "зёрен " + seeds.count + " ≈ " + round(all[0]) + " ± " + round(all[1]) + ", по стратам — в пределах 3σ (страты с ожиданием ≥ 10)" : String.join("; ", off)));
        Map<String, Object> members = members(run, root, sk, truth, seeds);
        checks.put("subset", check(true, "строки среза — строки full байт в байт, порядок — как в full (сверка при сборке)"));
        checks.put("integrity", check(true, "Integrity каждого набора — 0 нарушений (иначе сборка падает)"));
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("version", "world-slice-v1");
        doc.put("tool", Assemble.TOOL);
        doc.put("profile", sp.name());
        doc.put("share", String.valueOf(sp.share()));
        doc.put("weight", WorldSlice.CROSS_WEIGHT);
        doc.put("seed", WorldSlice.SEED);
        doc.put("stream", WorldSlice.STREAM);
        doc.put("store_customers", truth.storeCustomers);
        doc.put("inputs", inputs);
        doc.put("datasets", datasets);
        doc.put("persons", persons);
        doc.put("members", members);
        doc.put("links", links);
        doc.put("checks", checks);
        boolean ok = true;
        for (Object c : checks.values()) ok &= Boolean.TRUE.equals(((Map<String, Object>) c).get("ok"));
        doc.put("ok", ok);
        Files.writeString(root.resolve("slice.json"), Json.write(doc), StandardCharsets.UTF_8);
        return doc;
    }

    private static Map<String, String> sliceLookup(Path f, String keyCol, String valueCol) throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        if (!Files.isRegularFile(f)) return m;
        try (TsvReader r = new TsvReader(f)) {
            int k = r.col(keyCol), v = r.col(valueCol);
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) m.put(l.text(k), l.text(v));
        }
        return m;
    }

    private static Map<String, Object> stratum(Truth truth, Truth.Seeds seeds, SliceProfile sp, IntPredicate f, List<String> off, String name) {
        double[] e = truth.expected(sp.share(), f);
        final long[] n = {0};
        seeds.persons.forEach(p -> {
            if (f.test((int) p)) n[0]++;
        });
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seeds", n[0]);
        m.put("expected", round(e[0]));
        m.put("sigma", round(e[1]));
        if (e[0] >= MIN_EXPECTED && Math.abs(n[0] - e[0]) > 3 * e[1]) off.add(name + ": " + n[0] + " при " + round(e[0]) + " ± " + round(e[1]));
        return m;
    }

    private static Map<String, Object> counts(GzipTsvFile.Info f, long seed, long touch) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("rows", f.rows());
        m.put("sha256_tsv", f.sha256Tsv());
        m.put("seed", seed);
        m.put("touch", touch);
        return m;
    }

    /** Члены среза: записи истины, чья строка корня есть в срезе, и люди — зёрна и задетые касанием. */
    private static Map<String, Object> members(SliceRun run, Path root, SliceKeys sk, Truth truth, Truth.Seeds seeds) throws IOException {
        Plan plan = run.plan;
        Map<String, Plan.TablePlan> roots = new LinkedHashMap<>();
        Plan.TablePlan supportRoot = null, recordRoot = null;
        for (Plan.DatasetPlan d : plan.datasets.values()) {
            for (Plan.TablePlan t : d.tables.values()) {
                if (t.role.role() != Role.ROOT) continue;
                switch (t.role.root().kind()) {
                    case BRAND, PERSON -> roots.put(d.code + "." + t.name(), t);
                    case SUPPORT -> supportRoot = t;
                    case RECORD -> recordRoot = t;
                }
            }
        }
        Path dir = root.resolve("slice");
        Files.createDirectories(dir);
        Table tr = MEMBERS.table("slice_records"), tp = MEMBERS.table("slice_persons");
        LongKeys touched = new LongKeys();
        long seedRecs = 0, touchRecs = 0, seedP = 0, touchP = 0;
        GzipTsvFile.Info ri, pi;
        try (Integrity integ = new Integrity(MEMBERS)) {
            TableSink recs = new TableSink(tr, TableSink.Mode.STREAM, dir, 6, integ);
            LongKeys supKeys = supportRoot == null ? null : sk.of(supportRoot.code, supportRoot.name(), List.of(supportRoot.role.root().column()));
            LongKeys recKeys = recordRoot == null ? null : sk.of(recordRoot.code, recordRoot.name(), List.of(recordRoot.role.root().column()));
            try (TsvReader pr = new TsvReader(run.truthDir().resolve("person_records.tsv.gz"));
                 TsvReader mr = new TsvReader(run.truthDir().resolve("mdm_records.tsv.gz"))) {
                int prR = pr.col("record_id"), prP = pr.col("person_id");
                int ci = mr.col("id"), cs = mr.col("source"), cd = mr.col("dataset"), ct = mr.col("source_table"), ck = mr.col("source_key");
                TsvReader.Line a = new TsvReader.Line(), b = new TsvReader.Line();
                while (pr.next(a)) {
                    if (!mr.next(b)) throw new IOException("mdm_records короче person_records");
                    long rec = a.asLong(prR), person = a.asLong(prP);
                    if (b.asLong(ci) != rec) throw new IOException("mdm_records и person_records — не одни записи по порядку");
                    boolean in;
                    if (Truth.SUPPORT.equals(b.text(cs))) {
                        in = (supKeys != null && supKeys.contains(b.asLong(ck))) || (recKeys != null && recKeys.contains(rec));
                    } else {
                        Plan.TablePlan rt = roots.get(LinkFile.code(b.text(cd)) + "." + b.text(ct));
                        if (rt == null) continue;
                        LongKeys keys = sk.of(rt.code, rt.name(), List.of(rt.role.root().column()));
                        boolean integral = rt.table.column(rt.role.root().column()).type().integral();
                        long k = integral ? b.asLong(ck) : Keys.text(b.bytes(), b.from(ck), b.to(ck));
                        in = keys.contains(k);
                    }
                    if (!in) continue;
                    boolean seed = seeds.persons.contains(person);
                    if (seed) {
                        seedRecs++;
                    } else {
                        touchRecs++;
                        touched.add(person);
                    }
                    recs.add(rec, b.text(cd), b.text(ct), b.text(ck), person, seed ? "seed" : "touch");
                }
                if (mr.next(b)) throw new IOException("mdm_records длиннее person_records");
            }
            ri = recs.close();
            TableSink per = new TableSink(tp, TableSink.Mode.STREAM, dir, 6, integ);
            for (int p = truth.exists.nextSetBit(1); p >= 0; p = truth.exists.nextSetBit(p + 1)) {
                boolean seed = seeds.persons.contains(p);
                if (!seed && !touched.contains(p)) continue;
                if (seed) seedP++;
                else touchP++;
                per.add((long) p, new java.math.BigDecimal(Double.toString(truth.draw[p])).toPlainString(), (long) WorldSlice.weight(truth.brands[p]), (long) truth.brands[p],
                        seed ? "seed" : "touch");
            }
            pi = per.close();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slice_persons", counts(pi, seedP, touchP));
        m.put("slice_records", counts(ri, seedRecs, touchRecs));
        return m;
    }
}
