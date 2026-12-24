package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.schema.Table;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Проходы среза по {@code full}: {@link #visit} (проход 1 и замыкание касаний внутри набора), {@link #revisit}
 * (проход 2 — касания из более поздних наборов), состояние между запусками — на диске ({@code state/}): множества
 * ключей, части таблиц, запросы касания, счёт строк. Сборка таблиц и отчёт — {@link Assemble}, {@link Report}.
 */
public final class SliceRun {
    final Plan plan;
    final List<SliceProfile> profiles;
    final Path state;
    final String fullTemplate;
    final Consumer<String> log;
    private Truth truth;

    public SliceRun(Plan plan, List<SliceProfile> profiles, Path state, String fullTemplate, Consumer<String> log) {
        this.plan = plan;
        this.profiles = List.copyOf(profiles);
        this.state = state;
        this.fullTemplate = fullTemplate;
        this.log = log;
    }

    /** Папка {@code full} набора по шаблону ({@code {code}} — код). */
    public Path full(String code) {
        return Path.of(fullTemplate.replace("{code}", code));
    }

    /**
     * Папка с {@code manifest.json} и текстами выпуска {@code full} набора: сам {@code full}, если он на месте, иначе
     * копия, снятая при проходе ({@code state/release/<код>}: {@code full} можно убрать после прохода).
     */
    public Path release(String code) {
        Path f = full(code);
        return Files.isRegularFile(f.resolve("manifest.json")) ? f : state.resolve("release").resolve(code);
    }

    /** Копия манифеста и текстов выпуска {@code full} — для сборки без {@code full}. */
    void keepRelease(String code) throws IOException {
        Path to = state.resolve("release").resolve(code);
        Files.createDirectories(to);
        List<String> files = new ArrayList<>(Assemble.TEXTS);
        files.add("manifest.json");
        files.add("SOURCE.md");
        for (String x : files) {
            Path src = full(code).resolve(x);
            if (Files.isRegularFile(src)) Files.copy(src, to.resolve(x), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    Path truthDir() {
        return state.resolve("truth");
    }

    Truth truth() throws IOException {
        if (truth == null) {
            long t0 = System.nanoTime();
            truth = Truth.load(plan, truthDir(), profiles);
            StringBuilder sb = new StringBuilder();
            for (Truth.Seeds s : truth.seeds) sb.append(", ").append(s.profile.name()).append(" — зёрен ").append(s.count);
            log.accept("истина: людей " + truth.persons + ", записей " + truth.records + ", клиентов «Кременъ» " + truth.storeCustomers
                    + sb + " (" + (System.nanoTime() - t0) / 1_000_000 + " мс)");
            if (!truth.unrooted.isEmpty()) log.accept("⚠ записи истины без корня в ролях: " + truth.unrooted);
        }
        return truth;
    }

    /** Шаг 0: копия трёх таблиц истины и манифеста {@code sup} в {@code state/truth}. */
    public void copyTruth(Path supFull) throws IOException {
        Files.createDirectories(truthDir());
        for (String f : Truth.FILES) {
            Path src = supFull.resolve(f);
            if (!Files.isRegularFile(src)) throw new IOException("истина: нет " + src);
            Path tmp = truthDir().resolve(f + ".tmp");
            Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING);
            Disk.move(tmp, truthDir().resolve(f), StandardCopyOption.REPLACE_EXISTING);
        }
        log.accept("истина скопирована: " + truthDir());
    }

    // ---------------------------------------------------------------- состояние

    /** Состояние одного среза в проходе. */
    final class PState {
        final SliceProfile profile;
        Truth.Seeds seeds;
        final Map<String, LongKeys> own = new HashMap<>(), kept = new HashMap<>(), req = new HashMap<>(),
                probe = new HashMap<>(), absent = new HashMap<>();
        final Map<String, long[]> stats = new LinkedHashMap<>();
        final Map<String, Long> rootHits = new LinkedHashMap<>();

        PState(SliceProfile profile) {
            this.profile = profile;
        }

        Path dir() {
            return state.resolve(profile.name());
        }

        LongKeys req(String set) {
            return req.computeIfAbsent(set, k -> new LongKeys());
        }

        /** Счёт по таблице: строк full, своих, касанием, «если цель в срезе» взято, отброшено. */
        long[] stats(String table) {
            return stats.computeIfAbsent(table, k -> new long[5]);
        }
    }

    private static String file(String set) {
        return set.replace('+', ',');
    }

    static void writeKeys(Path p, LongKeys k) throws IOException {
        Files.createDirectories(p.getParent());
        Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp), 1 << 16))) {
            k.write(out);
        }
        Disk.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
    }

    static LongKeys readKeys(Path p) throws IOException {
        if (!Files.isRegularFile(p)) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(p), 1 << 16))) {
            return LongKeys.read(in);
        }
    }

    Path setFile(PState ps, String set, String kind) {
        return ps.dir().resolve("sets").resolve(file(set) + "." + kind);
    }

    Path pendingFile(PState ps, String set, String kind) {
        return ps.dir().resolve("pending").resolve(file(set) + "." + kind);
    }

    Path partsDir(PState ps, String code) {
        return ps.dir().resolve("parts").resolve(code);
    }

    /** Части таблицы по номеру: {@code <таблица>.<n>.gz}. */
    List<Path> parts(PState ps, String code, String table) throws IOException {
        Path d = partsDir(ps, code);
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(d)) return out;
        try (var st = Files.list(d)) {
            for (Path p : st.toList()) {
                String n = p.getFileName().toString();
                if (n.startsWith(table + ".") && n.endsWith(".gz") && n.substring(table.length() + 1, n.length() - 3).matches("\\d+")) out.add(p);
            }
        }
        out.sort((a, b) -> Integer.compare(partNo(a, table), partNo(b, table)));
        return out;
    }

    private static int partNo(Path p, String table) {
        String n = p.getFileName().toString();
        return Integer.parseInt(n.substring(table.length() + 1, n.length() - 3));
    }

    Path statsFile(PState ps, String code) {
        return ps.dir().resolve("stats").resolve(code + ".json");
    }

    @SuppressWarnings("unchecked")
    void loadStats(PState ps, String code) throws IOException {
        Path f = statsFile(ps, code);
        if (!Files.isRegularFile(f)) return;
        Map<String, Object> m = (Map<String, Object>) Json.parse(Files.readString(f, StandardCharsets.UTF_8));
        for (Map.Entry<String, Object> e : ((Map<String, Object>) m.get("tables")).entrySet()) {
            List<Object> v = (List<Object>) e.getValue();
            long[] s = ps.stats(e.getKey());
            for (int i = 0; i < Math.min(s.length, v.size()); i++) s[i] = ((Number) v.get(i)).longValue();
        }
        for (Map.Entry<String, Object> e : ((Map<String, Object>) m.getOrDefault("root_hits", Map.of())).entrySet()) {
            ps.rootHits.put(e.getKey(), ((Number) e.getValue()).longValue());
        }
    }

    void saveStats(PState ps, String code) throws IOException {
        Map<String, Object> t = new LinkedHashMap<>();
        for (Map.Entry<String, long[]> e : ps.stats.entrySet()) {
            List<Long> v = new ArrayList<>();
            for (long x : e.getValue()) v.add(x);
            t.put(e.getKey(), v);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tables", t);
        m.put("root_hits", new LinkedHashMap<>(ps.rootHits));
        Path f = statsFile(ps, code);
        Files.createDirectories(f.getParent());
        Files.writeString(f, Json.write(m), StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- «сейчас», справочники

    @SuppressWarnings("unchecked")
    Instant now(String code) throws IOException {
        Path m = release(code).resolve("manifest.json");
        Map<String, Object> mm = (Map<String, Object>) Json.parse(Files.readString(m, StandardCharsets.UTF_8));
        return Instant.parse((String) ((Map<String, Object>) mm.get("period")).get("now"));
    }

    /** Малый справочник набора целиком: ключ → значение. */
    Map<String, String> lookup(String code, String table, String keyCol, String valueCol) throws IOException {
        Map<String, String> m = new HashMap<>();
        try (TsvReader r = new TsvReader(fullTable(code, table))) {
            int k = r.col(keyCol), v = r.col(valueCol);
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) {
                String key = l.text(k);
                if (key != null) m.put(key, l.text(v));
                if (m.size() > 5_000_000) throw new IOException(table + ": справочник для признака цели больше 5 млн строк");
            }
        }
        return m;
    }

    // ---------------------------------------------------------------- проход 1

    /** Проход 1 набора {@code code} и замыкание касаний внутри него. */
    public void visit(String code) throws IOException {
        Plan.DatasetPlan d = plan.datasets.get(code);
        if (d.generated()) throw new IllegalStateException(code + ": набор строит генератор (--slice), проход ядра не нужен");
        long t0 = System.nanoTime();
        Instant now = now(code);
        Map<String, Map<String, String>> lookups = new HashMap<>();
        for (String lk : d.lookups) {
            String[] p = lk.split("\\.");
            lookups.put(lk, lookup(code, p[0], p[1], p[2]));
        }
        boolean roots = d.tables.values().stream().anyMatch(t -> t.role.role() == Role.ROOT);
        List<PState> pss = new ArrayList<>();
        for (SliceProfile sp : profiles) {
            PState ps = new PState(sp);
            if (roots) ps.seeds = truth().seeds(sp);
            for (Plan.TablePlan t : d.tables.values()) {
                for (Plan.RefPlan r : t.owners) loadCrossOwn(ps, code, r.tCode, r.target());
                for (Plan.RefPlan r : t.sides) loadCrossOwn(ps, code, r.tCode, r.target());
                for (String o : t.ruleOwners) loadCrossOwn(ps, code, o.substring(0, o.indexOf('.')), o);
                for (Plan.RefPlan r : t.touches) loadCrossKept(ps, code, r);
            }
            for (Plan.TablePlan t : d.tables.values()) {
                for (String c : t.keptNeeded) {
                    String set = Plan.setName(code, t.name(), List.of(c.split("\\+")));
                    takePending(ps, set);
                }
            }
            pss.add(ps);
        }
        Map<String, Map<SliceProfile, SliceRule>> rules = new HashMap<>();
        for (Plan.TablePlan t : d.order) {
            // правило готовится перед своей таблицей: «свои» ключи его владельцев уже собраны
            if (t.role.role() == Role.RULE) rules.put(t.name(), bindRule(d, t, pss, now));
            scanOwn(d, t, pss, now, lookups, rules);
        }
        closure(d, pss, lookups);
        boolean ifKept = false;
        for (Plan.TablePlan t : d.order) {
            if (t.role.role() == Role.IF_KEPT || t.ifKept != null) {
                ifKeptScan(d, t, pss, lookups, rules.get(t.name()));
                ifKept = true;
            }
        }
        if (ifKept) closure(d, pss, lookups);
        save(d, pss);
        keepRelease(code);
        log.accept(code + ": проход 1 — " + (System.nanoTime() - t0) / 1_000_000_000 + " с");
    }

    private void loadCrossOwn(PState ps, String self, String tCode, String set) throws IOException {
        if (tCode.equals(self) || ps.own.containsKey(set)) return;
        if (!plan.active.contains(tCode)) {
            ps.own.put(set, new LongKeys());
            return;
        }
        LongKeys k = readKeys(setFile(ps, set, "own"));
        if (k == null) throw new IOException("нет «своих» ключей " + set + " (" + ps.profile.name() + "): набор " + tCode + " не пройден");
        ps.own.put(set, k);
    }

    private void loadCrossKept(PState ps, String self, Plan.RefPlan r) throws IOException {
        if (r.tCode.equals(self) || ps.kept.containsKey(r.target())) return;
        if (plan.datasets.get(r.tCode).table(r.tTable).whole()) return;
        LongKeys k = readKeys(setFile(ps, r.target(), "kept"));
        if (k != null) ps.kept.put(r.target(), k);
        LongKeys a = readKeys(setFile(ps, r.target(), "absent"));
        if (a != null) ps.absent.put(r.target(), a);
    }

    /** Запросы касания из других наборов к множеству {@code set} — в работу (файлы — удаляются после сохранения). */
    private void takePending(PState ps, String set) throws IOException {
        LongKeys r = readKeys(pendingFile(ps, set, "req"));
        if (r != null) ps.req(set).addAll(r);
        LongKeys p = readKeys(pendingFile(ps, set, "probe"));
        if (p != null) ps.probe.computeIfAbsent(set, k -> new LongKeys()).addAll(p);
    }

    private Map<SliceProfile, SliceRule> bindRule(Plan.DatasetPlan d, Plan.TablePlan t, List<PState> pss, Instant now) {
        long t0 = System.nanoTime();
        Map<SliceProfile, SliceRule> per = new HashMap<>();
        for (PState ps : pss) {
            SliceRule rule = plan.rules.apply(d.code).get(t.role.rule());
            rule.bind(new LiveContext(d.code, t, ps, now));
            per.put(ps.profile, rule);
        }
        log.accept("  правило " + t + " " + t.role.rule() + ": готово (" + (System.nanoTime() - t0) / 1_000_000 + " мс)");
        return per;
    }

    /** Контекст правила в проходе. */
    private final class LiveContext implements RuleContext {
        final String code;
        final Plan.TablePlan t;
        final PState ps;
        final Instant now;

        LiveContext(String code, Plan.TablePlan t, PState ps, Instant now) {
            this.code = code;
            this.t = t;
            this.ps = ps;
            this.now = now;
        }

        @Override
        public String code() {
            return code;
        }

        @Override
        public Table table() {
            return t.table;
        }

        @Override
        public int col(String name) {
            return t.table.indexOf(name);
        }

        @Override
        public OwnKeys own(String target) {
            Target tg = RoleFile.target(target);
            Plan.TablePlan to = plan.datasets.get(tg.datasetOr(code)).table(tg.table());
            List<String> cols = tg.columns().isEmpty() ? to.table.primaryKey() : tg.columns();
            String set = Plan.setName(to.code, to.name(), cols);
            boolean[] integral = Plan.integralOf(to.table, cols);
            if (!t.ruleOwners.contains(set)) throw new IllegalStateException("владелец " + set + " не объявлен при подготовке");
            return new OwnKeys() {
                LongKeys keys() {
                    LongKeys k = ps.own.get(set);
                    if (k == null) throw new IllegalStateException("«свои» ключи " + set + " ещё не собраны");
                    return k;
                }

                @Override
                public boolean contains(long key) {
                    return keys().contains(key);
                }

                @Override
                public boolean containsText(String... fields) {
                    long k = Keys.of(fields, integral);
                    return k != Keys.NONE && keys().contains(k);
                }
            };
        }

        @Override
        public Draw draw(String stream, long seed) {
            RandomStreams.Stream st = new RandomStreams(seed).stream(stream);
            double s = ps.profile.share();
            return new Draw() {
                @Override
                public boolean pick(long key) {
                    return st.unit(key) < s;
                }

                @Override
                public boolean pick(String key) {
                    return st.unit(RandomStreams.fnv64(key)) < s;
                }
            };
        }

        @Override
        public Map<String, String> lookup(String table, String keyCol, String valueCol) {
            try {
                return SliceRun.this.lookup(code, table, keyCol, valueCol);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @Override
        public void scan(String table, List<String> columns, java.util.function.Consumer<String[]> row) {
            try (TsvReader r = new TsvReader(fullTable(code, table))) {
                int[] c = new int[columns.size()];
                for (int i = 0; i < c.length; i++) c[i] = r.col(columns.get(i));
                TsvReader.Line l = new TsvReader.Line();
                while (r.next(l)) {
                    String[] v = new String[c.length];
                    for (int i = 0; i < c.length; i++) v[i] = l.text(c[i]);
                    row.accept(v);
                }
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @Override
        public double share() {
            return ps.profile.share();
        }

        @Override
        public Instant now() {
            return now;
        }
    }

    private int nextPart(PState ps, String code, String table) throws IOException {
        List<Path> p = parts(ps, code, table);
        return p.isEmpty() ? 0 : partNo(p.getLast(), table) + 1;
    }

    private void scanOwn(Plan.DatasetPlan d, Plan.TablePlan t, List<PState> pss, Instant now,
                         Map<String, Map<String, String>> lookups, Map<String, Map<SliceProfile, SliceRule>> rules) throws IOException {
        long t0 = System.nanoTime();
        Path f = fullTable(d.code, t.name());
        int np = pss.size();
        Parts.Writer[] w = new Parts.Writer[np];
        Decider[] dec = new Decider[np];
        List<List<String>> ownCols = new ArrayList<>(), keptCols = new ArrayList<>();
        for (String c : t.ownNeeded) ownCols.add(List.of(c.split("\\+")));
        for (String c : t.keptNeeded) keptCols.add(List.of(c.split("\\+")));
        int[][] oc = new int[ownCols.size()][], kc = new int[keptCols.size()][];
        boolean[][] oi = new boolean[ownCols.size()][], ki = new boolean[keptCols.size()][];
        String[] on = new String[ownCols.size()], kn = new String[keptCols.size()];
        for (int i = 0; i < oc.length; i++) {
            oc[i] = t.cols(ownCols.get(i));
            oi[i] = t.integral(ownCols.get(i));
            on[i] = Plan.setName(d.code, t.name(), ownCols.get(i));
        }
        for (int i = 0; i < kc.length; i++) {
            kc[i] = t.cols(keptCols.get(i));
            ki[i] = t.integral(keptCols.get(i));
            kn[i] = Plan.setName(d.code, t.name(), keptCols.get(i));
        }
        LongKeys[][] own = new LongKeys[np][], kept = new LongKeys[np][];
        for (int p = 0; p < np; p++) {
            PState ps = pss.get(p);
            own[p] = new LongKeys[oc.length];
            kept[p] = new LongKeys[kc.length];
            for (int i = 0; i < oc.length; i++) ps.own.put(on[i], own[p][i] = new LongKeys());
            for (int i = 0; i < kc.length; i++) ps.kept.put(kn[i], kept[p][i] = new LongKeys());
            Map<SliceProfile, SliceRule> rl = rules.get(t.name());
            dec[p] = new Decider(d.code, t, ps, now, lookups, rl == null ? null : rl.get(ps.profile));
        }
        long rows = 0;
        long[] owned = new long[np];
        try (TsvReader r = new TsvReader(f)) {
            if (!r.header().equals(header(t.table))) throw new IOException(f + ": заголовок " + r.header() + " ≠ схеме " + header(t.table));
            for (int p = 0; p < np; p++) w[p] = new Parts.Writer(partsDir(pss.get(p), d.code).resolve(t.name() + "." + nextPart(pss.get(p), d.code, t.name()) + ".gz"));
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) {
                rows++;
                for (int p = 0; p < np; p++) {
                    if (!dec[p].own(l)) continue;
                    owned[p]++;
                    w[p].add(l);
                    for (int i = 0; i < oc.length; i++) {
                        long k = Keys.of(l, oc[i], oi[i]);
                        if (k != Keys.NONE) own[p][i].add(k);
                    }
                    for (int i = 0; i < kc.length; i++) {
                        long k = Keys.of(l, kc[i], ki[i]);
                        if (k != Keys.NONE) kept[p][i].add(k);
                    }
                    requests(pss.get(p), t, l, lookups);
                }
            }
        } catch (IOException | RuntimeException e) {
            for (Parts.Writer x : w) if (x != null) x.abandon();
            throw e;
        }
        StringBuilder sb = new StringBuilder();
        for (int p = 0; p < np; p++) {
            if (owned[p] > 0) w[p].close();
            else w[p].abandon();
            long[] s = pss.get(p).stats(t.name());
            s[0] = rows;
            s[1] += owned[p];
            if (t.role.role() == Role.ROOT) pss.get(p).rootHits.put(t.name(), dec[p].rootHits);
            sb.append(' ').append(pss.get(p).profile.name()).append('=').append(owned[p]);
        }
        log.accept("  " + t + " " + t.role.role().code() + ": " + rows + " строк;" + sb + " (" + (System.nanoTime() - t0) / 1_000_000 + " мс)");
    }

    static List<String> header(Table t) {
        List<String> h = new ArrayList<>();
        for (var c : t.columns()) h.add(c.name());
        return h;
    }

    /** Ссылки строки среза — запросы касания родителей, чьи ключи ещё не взяты. */
    private void requests(PState ps, Plan.TablePlan t, TsvReader.Line l, Map<String, Map<String, String>> lookups) {
        for (Plan.RefPlan r : t.touches) {
            Plan.TablePlan to = plan.datasets.get(r.tCode).table(r.tTable);
            if (to.whole() || !to.active) continue;
            long k = r.key(l, lookups);
            if (k == Keys.NONE) continue;
            String set = r.target();
            LongKeys kept = ps.kept.get(set);
            if (kept != null && kept.contains(k)) continue;
            LongKeys ab = ps.absent.get(set);
            if (ab != null && ab.contains(k)) continue;
            if (r.kind == Plan.Kind.CHECK) ps.probe.computeIfAbsent(set, x -> new LongKeys()).add(k);
            else ps.req(set).add(k);
        }
    }

    /** Решение роли по строке для одного среза. */
    private final class Decider {
        final Plan.TablePlan t;
        final PState ps;
        final Map<String, Map<String, String>> lookups;
        final SliceRule rule;
        final long[] window, fbWindow;
        final RandomStreams.Stream draw;
        final LongKeys[] owners, sides;
        final String root;
        final boolean rootIntegral;
        long rootHits;

        Decider(String code, Plan.TablePlan t, PState ps, Instant now, Map<String, Map<String, String>> lookups, SliceRule rule) {
            this.t = t;
            this.ps = ps;
            this.lookups = lookups;
            this.rule = rule;
            this.window = t.role.window() == null ? null : t.role.window().bounds(now);
            this.fbWindow = t.fallbackWindow == null ? null : t.fallbackWindow.window().bounds(now);
            this.draw = t.role.fallback() instanceof Fallback.Draw d ? new RandomStreams(d.seed()).stream(d.stream()) : null;
            this.owners = sets(t.owners);
            this.sides = sets(t.sides);
            this.root = code + "." + t.name();
            this.rootIntegral = t.rootCol >= 0 && t.table.columns().get(t.rootCol).type().integral();
        }

        private LongKeys[] sets(List<Plan.RefPlan> refs) {
            LongKeys[] s = new LongKeys[refs.size()];
            for (int i = 0; i < s.length; i++) {
                s[i] = ps.own.get(refs.get(i).target());
                if (s[i] == null) throw new IllegalStateException(t + ": владелец " + refs.get(i).target() + " не пройден раньше");
            }
            return s;
        }

        boolean own(TsvReader.Line l) {
            for (int i = 0; i < t.alsoCols.length; i++) if (l.equalsBytes(t.alsoCols[i], t.alsoValues[i])) return true;
            switch (t.role.role()) {
                case REF, WORLD -> {
                    return true;
                }
                case TOUCHED, HLD, IF_KEPT -> {
                    return false;
                }
                case RULE -> {
                    return rule.keep(l);
                }
                case ROOT -> {
                    return root(l);
                }
                case OWN -> {
                    int o = owned(l);
                    return o >= 0 ? o == 1 : fallback(l);
                }
                case WINDOW -> {
                    int o = owned(l);
                    if (o >= 0) return o == 1;
                    return inWindow(l, t.windowCol, t.windowDate, window);
                }
                case PAIR -> {
                    int present = 0, own = 0;
                    for (int i = 0; i < sides.length; i++) {
                        long k = t.sides.get(i).key(l, lookups);
                        if (k == Keys.NONE) continue;
                        present++;
                        if (sides[i].contains(k)) own++;
                    }
                    if (present == 0) return fallback(l);
                    if (own == 0) return false;
                    if (t.anyWhenCol < 0 || own == present) return true;
                    String v = l.text(t.anyWhenCol);
                    return v != null && t.anyWhenValues.contains(v);
                }
                default -> throw new IllegalStateException();
            }
        }

        /** 1 — владелец свой, 0 — чужой, −1 — владельца нет (все звенья пусты). */
        private int owned(TsvReader.Line l) {
            for (int i = 0; i < owners.length; i++) {
                long k = t.owners.get(i).key(l, lookups);
                if (k == Keys.NONE) continue;
                return owners[i].contains(k) ? 1 : 0;
            }
            return -1;
        }

        private boolean root(TsvReader.Line l) {
            int c = t.rootCol;
            if (l.isNull(c)) return fallback(l);
            Truth tr;
            try {
                tr = truth();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            Truth.Seeds s = ps.seeds;
            boolean in, seed;
            switch (t.role.root().kind()) {
                case BRAND -> {
                    long k = rootIntegral ? l.asLong(c) : Keys.text(l.bytes(), l.from(c), l.to(c));
                    LongKeys all = tr.truthKeys.get(root);
                    in = all != null && all.contains(k);
                    LongKeys sk = s.keys.get(root);
                    seed = in && sk != null && sk.contains(k);
                }
                case PERSON -> {
                    long p = l.asLong(c);
                    in = p >= 1 && p <= tr.maxPerson && tr.exists.get((int) p);
                    seed = in && s.persons.contains(p);
                }
                case RECORD -> {
                    long r = l.asLong(c);
                    in = tr.recordIds.contains(r);
                    seed = in && s.records.contains(r);
                }
                case SUPPORT -> {
                    long k = l.asLong(c);
                    in = tr.supportKeys.contains(k);
                    seed = in && s.support.contains(k);
                }
                default -> throw new IllegalStateException();
            }
            if (!in) return fallback(l);
            if (seed) rootHits++;
            return seed;
        }

        private boolean fallback(TsvReader.Line l) {
            Fallback f = t.role.fallback();
            if (f instanceof Fallback.None) return false;
            if (f instanceof Fallback.All) return true;
            if (f instanceof Fallback.InWindow) return inWindow(l, t.fallbackWindowCol, t.fallbackWindowDate, fbWindow);
            long k;
            if (t.drawCols.length == 1) {
                int c = t.drawCols[0];
                if (l.isNull(c)) return false;
                k = t.drawIntegral[0] ? l.asLong(c) : Keys.fnv(l.bytes(), l.from(c), l.to(c));
            } else {
                k = Keys.of(l, t.drawCols, t.drawIntegral);
                if (k == Keys.NONE) return false;
            }
            return draw.unit(k) < ps.profile.share();
        }
    }

    static boolean inWindow(TsvReader.Line l, int col, boolean date, long[] bounds) {
        if (l.isNull(col)) return false;
        long v;
        if (date) {
            v = LocalDate.parse(l.text(col)).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        } else {
            v = l.asLong(col);
        }
        for (int i = 0; i < bounds.length; i += 2) if (v >= bounds[i] && v < bounds[i + 1]) return true;
        return false;
    }

    // ---------------------------------------------------------------- замыкание касаний

    /** Таблицы набора с запросами касания — в обратном порядке, пока запросы есть; новые запросы — дальше вверх. */
    private void closure(Plan.DatasetPlan d, List<PState> pss, Map<String, Map<String, String>> lookups) throws IOException {
        List<Plan.TablePlan> rev = new ArrayList<>(d.order);
        java.util.Collections.reverse(rev);
        boolean progress = true;
        int round = 0;
        while (progress) {
            progress = false;
            round++;
            for (Plan.TablePlan t : rev) {
                if (t.whole()) {
                    for (PState ps : pss) for (String c : t.keptNeeded) ps.req.remove(Plan.setName(d.code, t.name(), List.of(c.split("\\+"))));
                    continue;
                }
                if (touchScan(d, t, pss, lookups, round)) progress = true;
            }
            if (round > 50) throw new IllegalStateException(d.code + ": замыкание касаний не сошлось за 50 кругов");
        }
    }

    private boolean touchScan(Plan.DatasetPlan d, Plan.TablePlan t, List<PState> pss, Map<String, Map<String, String>> lookups,
                              int round) throws IOException {
        int np = pss.size();
        List<String> cols = new ArrayList<>(t.keptNeeded);
        int nc = cols.size();
        LongKeys[][] want = new LongKeys[np][nc], probe = new LongKeys[np][nc], found = new LongKeys[np][nc];
        boolean any = false;
        String[] sets = new String[nc];
        for (int i = 0; i < nc; i++) sets[i] = Plan.setName(d.code, t.name(), List.of(cols.get(i).split("\\+")));
        for (int p = 0; p < np; p++) {
            PState ps = pss.get(p);
            for (int i = 0; i < nc; i++) {
                want[p][i] = filter(ps.req.remove(sets[i]), ps.kept.get(sets[i]), ps.absent.get(sets[i]));
                probe[p][i] = filter(ps.probe.remove(sets[i]), ps.kept.get(sets[i]), ps.absent.get(sets[i]));
                if (want[p][i] != null || probe[p][i] != null) any = true;
                found[p][i] = new LongKeys();
            }
        }
        if (!any) return false;
        long t0 = System.nanoTime();
        int[][] kc = new int[nc][];
        boolean[][] ki = new boolean[nc][];
        for (int i = 0; i < nc; i++) {
            List<String> c = List.of(cols.get(i).split("\\+"));
            kc[i] = t.cols(c);
            ki[i] = t.integral(c);
        }
        Parts.Writer[] w = new Parts.Writer[np];
        long[] touched = new long[np];
        Path f = fullTable(d.code, t.name());
        try (TsvReader r = new TsvReader(f)) {
            for (int p = 0; p < np; p++) w[p] = new Parts.Writer(partsDir(pss.get(p), d.code).resolve(t.name() + "." + nextPart(pss.get(p), d.code, t.name()) + ".gz"));
            TsvReader.Line l = new TsvReader.Line();
            long[] keys = new long[nc];
            while (r.next(l)) {
                for (int i = 0; i < nc; i++) keys[i] = Keys.of(l, kc[i], ki[i]);
                for (int p = 0; p < np; p++) {
                    boolean take = false;
                    for (int i = 0; i < nc; i++) {
                        long k = keys[i];
                        if (k == Keys.NONE) continue;
                        if (want[p][i] != null && want[p][i].contains(k)) {
                            take = true;
                            found[p][i].add(k);
                        } else if (probe[p][i] != null && probe[p][i].contains(k)) {
                            found[p][i].add(k);
                        }
                    }
                    if (!take) continue;
                    PState ps = pss.get(p);
                    touched[p]++;
                    w[p].add(l);
                    for (int i = 0; i < nc; i++) if (keys[i] != Keys.NONE) ps.kept.computeIfAbsent(sets[i], x -> new LongKeys()).add(keys[i]);
                    requests(ps, t, l, lookups);
                }
            }
        } catch (IOException | RuntimeException e) {
            for (Parts.Writer x : w) if (x != null) x.abandon();
            throw e;
        }
        StringBuilder sb = new StringBuilder();
        for (int p = 0; p < np; p++) {
            PState ps = pss.get(p);
            if (touched[p] > 0) w[p].close();
            else w[p].abandon();
            ps.stats(t.name())[2] += touched[p];
            long missing = 0, probeHits = 0;
            for (int i = 0; i < nc; i++) {
                LongKeys fo = found[p][i];
                LongKeys ab = ps.absent.computeIfAbsent(sets[i], x -> new LongKeys());
                for (LongKeys src : new LongKeys[]{want[p][i], probe[p][i]}) {
                    if (src == null) continue;
                    final long[] miss = {0};
                    src.forEach(k -> {
                        if (!fo.contains(k)) {
                            ab.add(k);
                            miss[0]++;
                        }
                    });
                    missing += miss[0];
                }
                if (probe[p][i] != null) {
                    LongKeys pf = ps.probe.computeIfAbsent(sets[i] + "#found", x -> new LongKeys());
                    LongKeys pr = probe[p][i];
                    fo.forEach(k -> {
                        if (pr.contains(k)) pf.add(k);
                    });
                    probeHits += pf.size();
                }
            }
            sb.append(' ').append(ps.profile.name()).append("=+").append(touched[p]).append(missing > 0 ? " (висит в full " + missing + ")" : "")
                    .append(probeHits > 0 ? " (проверка: есть в full, нет в срезе " + probeHits + ")" : "");
        }
        log.accept("  касание " + t + " (круг " + round + "):" + sb + " (" + (System.nanoTime() - t0) / 1_000_000 + " мс)");
        return true;
    }

    /** Роль {@link Role#IF_KEPT}: строка — если цель первого непустого звена уже взята (своей или касанием). */
    private void ifKeptScan(Plan.DatasetPlan d, Plan.TablePlan t, List<PState> pss, Map<String, Map<String, String>> lookups,
                            Map<SliceProfile, SliceRule> rules) throws IOException {
        long t0 = System.nanoTime();
        int np = pss.size();
        List<List<String>> keptCols = new ArrayList<>();
        for (String c : t.keptNeeded) keptCols.add(List.of(c.split("\\+")));
        Parts.Writer[] w = new Parts.Writer[np];
        long[] took = new long[np], dropped = new long[np];
        try (TsvReader r = new TsvReader(fullTable(d.code, t.name()))) {
            for (int p = 0; p < np; p++) w[p] = new Parts.Writer(partsDir(pss.get(p), d.code).resolve(t.name() + "." + nextPart(pss.get(p), d.code, t.name()) + ".gz"));
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) {
                for (int p = 0; p < np; p++) {
                    PState ps = pss.get(p);
                    int decided = -1;
                    List<Plan.RefPlan> refs = t.owners;
                    if (t.ifKept != null) {
                        // строки правила: только отложенные им (keep — нет, deferred — да)
                        SliceRule rule = rules.get(ps.profile);
                        if (rule.keep(l) || !rule.deferred(l)) continue;
                        refs = List.of(t.ifKept);
                    }
                    for (Plan.RefPlan o : refs) {
                        long k = o.key(l, lookups);
                        if (k == Keys.NONE) continue;
                        Plan.TablePlan to = plan.datasets.get(o.tCode).table(o.tTable);
                        LongKeys kept = ps.kept.get(o.target());
                        decided = to.whole() || (kept != null && kept.contains(k)) ? 1 : 0;
                        break;
                    }
                    if (decided < 0) continue;
                    if (decided == 0) {
                        dropped[p]++;
                        continue;
                    }
                    took[p]++;
                    w[p].add(l);
                    for (List<String> c : keptCols) {
                        long k = Keys.of(l, t.cols(c), t.integral(c));
                        if (k != Keys.NONE) ps.kept.computeIfAbsent(Plan.setName(d.code, t.name(), c), x -> new LongKeys()).add(k);
                    }
                    requests(ps, t, l, lookups);
                }
            }
        } catch (IOException | RuntimeException e) {
            for (Parts.Writer x : w) if (x != null) x.abandon();
            throw e;
        }
        StringBuilder sb = new StringBuilder();
        for (int p = 0; p < np; p++) {
            if (took[p] > 0) w[p].close();
            else w[p].abandon();
            long[] s = pss.get(p).stats(t.name());
            s[3] += took[p];
            s[4] += dropped[p];
            sb.append(' ').append(pss.get(p).profile.name()).append('=').append(took[p]).append(" (отброшено ").append(dropped[p]).append(')');
        }
        log.accept("  " + t + " if_kept:" + sb + " (" + (System.nanoTime() - t0) / 1_000_000 + " мс)");
    }

    /** Ключи {@code src}, которых нет ни во взятых, ни в висячих; пусто — {@code null}. */
    private static LongKeys filter(LongKeys src, LongKeys kept, LongKeys absent) {
        if (src == null || src.size() == 0) return null;
        LongKeys out = new LongKeys();
        src.forEach(k -> {
            if ((kept == null || !kept.contains(k)) && (absent == null || !absent.contains(k))) out.add(k);
        });
        return out.size() == 0 ? null : out;
    }

    // ---------------------------------------------------------------- сохранение и проход 2

    private void save(Plan.DatasetPlan d, List<PState> pss) throws IOException {
        for (PState ps : pss) {
            for (Plan.TablePlan t : d.tables.values()) {
                for (String c : t.ownCross) {
                    String set = Plan.setName(d.code, t.name(), List.of(c.split("\\+")));
                    writeKeys(setFile(ps, set, "own"), ps.own.getOrDefault(set, new LongKeys()));
                }
                for (String c : t.keptNeeded) {
                    String set = Plan.setName(d.code, t.name(), List.of(c.split("\\+")));
                    writeKeys(setFile(ps, set, "kept"), ps.kept.getOrDefault(set, new LongKeys()));
                    LongKeys ab = ps.absent.get(set);
                    if (ab != null && ab.size() > 0) writeKeys(setFile(ps, set, "absent"), ab);
                }
            }
            // запросы к прежним наборам — в их очередь (объединением)
            for (Map.Entry<String, LongKeys> e : ps.req.entrySet()) mergePending(ps, d.code, e.getKey(), "req", e.getValue());
            for (Map.Entry<String, LongKeys> e : ps.probe.entrySet()) {
                if (e.getKey().endsWith("#found")) {
                    if (e.getValue().size() > 0) writeKeys(setFile(ps, e.getKey().substring(0, e.getKey().length() - 6), "probe-found"), e.getValue());
                } else {
                    mergePending(ps, d.code, e.getKey(), "probe", e.getValue());
                }
            }
            saveStats(ps, d.code);
        }
    }

    /**
     * Запросы касания к набору, разобранные проходом, — убрать (после отметки шага: упавший шаг повторится с ними).
     * Запросы, пришедшие во время прохода от других наборов, сюда не попадают: наборы идут по одному.
     */
    public void consumePending(String code, java.util.Set<Path> taken) throws IOException {
        for (Path p : taken) Disk.deleteIfExists(p);
    }

    /** Файлы запросов касания к набору, что есть сейчас. */
    public java.util.Set<Path> pendingOf(String code) throws IOException {
        java.util.Set<Path> out = new java.util.LinkedHashSet<>();
        Plan.DatasetPlan d = plan.datasets.get(code);
        for (SliceProfile sp : profiles) {
            PState ps = new PState(sp);
            for (Plan.TablePlan t : d.tables.values()) {
                for (String c : t.keptNeeded) {
                    String set = Plan.setName(code, t.name(), List.of(c.split("\\+")));
                    for (String kind : List.of("req", "probe")) {
                        Path f = pendingFile(ps, set, kind);
                        if (Files.isRegularFile(f)) out.add(f);
                    }
                }
            }
        }
        return out;
    }

    private void mergePending(PState ps, String self, String set, String kind, LongKeys keys) throws IOException {
        if (keys.size() == 0) return;
        String code = set.substring(0, set.indexOf('.'));
        if (code.equals(self)) throw new IllegalStateException(set + ": запросы внутри набора остались после замыкания");
        Path f = pendingFile(ps, set, kind);
        LongKeys old = readKeys(f);
        if (old != null) keys.addAll(old);
        writeKeys(f, keys);
    }

    /** Есть ли у набора запросы касания из других наборов, которых нет ни во взятых, ни в висячих. */
    public boolean needsRevisit(String code) throws IOException {
        return !revisitTables(code).isEmpty();
    }

    /**
     * Таблицы {@code full}, которые проходу 2 нужны сразу: с запросами касания (их ключей нет ни во взятых, ни в
     * висячих) и справочники признаков цели набора; пусто — проход 2 не нужен. Таблицы, до которых дойдёт касание
     * дальше вверх, оболочка докачивает по ходу ({@link MissingTable}).
     */
    public java.util.Set<String> revisitTables(String code) throws IOException {
        Plan.DatasetPlan d = plan.datasets.get(code);
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (SliceProfile sp : profiles) {
            PState ps = new PState(sp);
            for (Plan.TablePlan t : d.tables.values()) {
                for (String c : t.keptNeeded) {
                    String set = Plan.setName(code, t.name(), List.of(c.split("\\+")));
                    LongKeys kept = null, ab = null;
                    boolean loaded = false;
                    for (String kind : List.of("req", "probe")) {
                        LongKeys pend = readKeys(pendingFile(ps, set, kind));
                        if (pend == null) continue;
                        if (!loaded) {
                            kept = readKeys(setFile(ps, set, "kept"));
                            ab = readKeys(setFile(ps, set, "absent"));
                            loaded = true;
                        }
                        if (filter(pend, kept, ab) != null) out.add(t.name());
                    }
                }
            }
        }
        if (!out.isEmpty()) for (String lk : d.lookups) out.add(lk.substring(0, lk.indexOf('.')));
        return out;
    }

    /** Проход 2 набора: касания из более поздних наборов (и дальше вверх). */
    public void revisit(String code) throws IOException {
        Plan.DatasetPlan d = plan.datasets.get(code);
        long t0 = System.nanoTime();
        Map<String, Map<String, String>> lookups = new HashMap<>();
        for (String lk : d.lookups) {
            String[] p = lk.split("\\.");
            lookups.put(lk, lookup(code, p[0], p[1], p[2]));
        }
        List<PState> pss = new ArrayList<>();
        for (SliceProfile sp : profiles) {
            PState ps = new PState(sp);
            loadStats(ps, code);
            for (Plan.TablePlan t : d.tables.values()) {
                for (String c : t.keptNeeded) {
                    String set = Plan.setName(code, t.name(), List.of(c.split("\\+")));
                    LongKeys k = readKeys(setFile(ps, set, "kept"));
                    ps.kept.put(set, k == null ? new LongKeys() : k);
                    LongKeys a = readKeys(setFile(ps, set, "absent"));
                    if (a != null) ps.absent.put(set, a);
                    takePending(ps, set);
                }
                for (Plan.RefPlan r : t.touches) loadCrossKept(ps, code, r);
                for (String c : t.ownCross) {
                    String set = Plan.setName(code, t.name(), List.of(c.split("\\+")));
                    LongKeys o = readKeys(setFile(ps, set, "own"));
                    if (o != null) ps.own.put(set, o);
                }
            }
            pss.add(ps);
        }
        closure(d, pss, lookups);
        save(d, pss);
        log.accept(code + ": проход 2 — " + (System.nanoTime() - t0) / 1_000_000_000 + " с");
    }

    /** Нет файла таблицы {@code full}: оболочка докачивает таблицу и повторяет шаг. */
    public static final class MissingTable extends IOException {
        private static final long serialVersionUID = 1L;
        public final String code, table;

        MissingTable(String code, String table, Path p) {
            super("нет таблицы full " + code + "." + table + " (" + p + ")");
            this.code = code;
            this.table = table;
        }
    }

    /** Файл таблицы {@code full}; нет — {@link MissingTable}. */
    Path fullTable(String code, String table) throws MissingTable {
        Path p = full(code).resolve(table + ".tsv.gz");
        if (!Files.isRegularFile(p)) throw new MissingTable(code, table, p);
        return p;
    }

    /** Подпись среза для журнала. */
    String names() {
        StringBuilder sb = new StringBuilder();
        for (SliceProfile p : profiles) sb.append(sb.isEmpty() ? "" : ", ").append(p.name()).append(String.format(Locale.ROOT, " (%.3f)", p.share()));
        return sb.toString();
    }
}
