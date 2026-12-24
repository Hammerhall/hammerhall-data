package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * План среза: роли, ссылки и множества ключей всех наборов, разобранные против схем. Строится один раз на запуск; по
 * нему проходы знают, какие множества «своих» ({@code own}) и «взятых» ({@code kept}) ключей держать, куда тянуть
 * касание и в каком порядке читать таблицы набора.
 */
public final class Plan {
    /** Вид ссылки строки. */
    public enum Kind {
        /** Владелец (звено {@code owner_path}, сторона {@code pair}, владелец правила кода): решает «своя» и тянет касанием. */
        OWNER,
        /** Внешний ключ или смысловая связь схемы: тянет касанием. */
        FK,
        /** Связь описи с {@code slice = touch}: тянет касанием. */
        LINK,
        /** Связь описи с {@code slice = check}: только проверка разрешимости. */
        CHECK,
        /** Поправка {@code +} файла ролей: тянет касанием. */
        ADD
    }

    /** Ссылка строки таблицы на цель (в своём или более раннем наборе). */
    public static final class RefPlan {
        public final String id;
        public final Kind kind;
        public final int[] from;
        public final KeyRule rule;
        public final String tCode, tTable;
        public final List<String> tCols;
        public final boolean[] integral;
        final List<CondPlan> when = new ArrayList<>();

        RefPlan(String id, Kind kind, int[] from, KeyRule rule, String tCode, String tTable, List<String> tCols, boolean[] integral) {
            this.id = id;
            this.kind = kind;
            this.from = from;
            this.rule = rule;
            this.tCode = tCode;
            this.tTable = tTable;
            this.tCols = List.copyOf(tCols);
            this.integral = integral;
        }

        /** Имя множества цели: {@code код.таблица.поле+поле}. */
        public String target() {
            return setName(tCode, tTable, tCols);
        }

        /** Ключ цели из строки; {@link Keys#NONE} — ссылки нет (пусто, не разобралось, признак цели не тот). */
        public long key(TsvReader.Line l, Map<String, Map<String, String>> lookups) {
            for (CondPlan c : when) if (!c.test(l, lookups)) return Keys.NONE;
            if (rule.asIs()) return Keys.of(l, from, integral);
            String v = l.text(from[0]);
            if (v == null) return Keys.NONE;
            String[] parts = rule.apply(v);
            if (parts == null || parts.length != integral.length) return Keys.NONE;
            return Keys.of(parts, integral);
        }

        @Override
        public String toString() {
            return id;
        }
    }

    /** Условие признака цели, разобранное против схемы. */
    static final class CondPlan {
        final int col;
        final String lookup;
        final Set<String> values;

        CondPlan(int col, String lookup, List<String> values) {
            this.col = col;
            this.lookup = lookup;
            this.values = new HashSet<>(values);
        }

        boolean test(TsvReader.Line l, Map<String, Map<String, String>> lookups) {
            String v = l.text(col);
            if (v == null) return false;
            if (lookup != null) {
                Map<String, String> m = lookups.get(lookup);
                if (m == null) throw new IllegalStateException("нет справочника " + lookup);
                v = m.get(v);
                if (v == null) return false;
            }
            return values.contains(v);
        }
    }

    /** Таблица набора в плане. */
    public static final class TablePlan {
        public final String code;
        public final Table table;
        public final TableRole role;
        public final List<RefPlan> owners = new ArrayList<>();
        public final List<RefPlan> sides = new ArrayList<>();
        /** Ссылка отложенных правилом строк ({@code if_kept} у роли rule): цель — только проверяется, не тянется. */
        public RefPlan ifKept;
        /** Ссылки, по которым строка среза тянет родителей (и проверяется разрешимость). */
        public final List<RefPlan> touches = new ArrayList<>();
        /** Поля, по которым нужны множества «своих» ключей (таблица — владелец). */
        public final Set<String> ownNeeded = new LinkedHashSet<>();
        /** Из них нужны наборам позже (хранить на диске после прохода). */
        public final Set<String> ownCross = new LinkedHashSet<>();
        /** Поля, по которым нужны множества взятых ключей (таблица — цель касания). */
        public final Set<String> keptNeeded = new LinkedHashSet<>();
        /** Владельцы правила кода (цели {@code ctx.own}). */
        public final List<String> ruleOwners = new ArrayList<>();
        int rootCol = -1;
        int windowCol = -1;
        boolean windowDate;
        int[] drawCols;
        boolean[] drawIntegral;
        int[] alsoCols;
        byte[][] alsoValues;
        Fallback.InWindow fallbackWindow;
        int fallbackWindowCol = -1;
        boolean fallbackWindowDate;
        int anyWhenCol = -1;
        Set<String> anyWhenValues = Set.of();

        TablePlan(String code, Table table, TableRole role) {
            this.code = code;
            this.table = table;
            this.role = role;
        }

        public String name() {
            return table.name();
        }

        /** Все строки — свои (справочник, ряд мира): касание сюда не нужно. */
        public boolean whole() {
            return role.role() == Role.REF || role.role() == Role.WORLD;
        }

        /** Набор таблицы проходится срезом. */
        public boolean active;

        int[] cols(List<String> names) {
            int[] c = new int[names.size()];
            for (int i = 0; i < c.length; i++) c[i] = table.indexOf(names.get(i));
            return c;
        }

        boolean[] integral(List<String> names) {
            boolean[] b = new boolean[names.size()];
            for (int i = 0; i < b.length; i++) b[i] = table.column(names.get(i)).type().integral();
            return b;
        }

        @Override
        public String toString() {
            return code + "." + table.name();
        }
    }

    /** Набор в плане: таблицы в порядке прохода (владельцы и родители — раньше). */
    public static final class DatasetPlan {
        public final String code;
        public final Schema schema;
        public final RoleFile.Roles roles;
        public final List<TablePlan> order = new ArrayList<>();
        public final Map<String, TablePlan> tables = new LinkedHashMap<>();
        /** Малые справочники для признаков цели: таблица.ключ.значение. */
        public final Set<String> lookups = new LinkedHashSet<>();

        DatasetPlan(String code, Schema schema, RoleFile.Roles roles) {
            this.code = code;
            this.schema = schema;
            this.roles = roles;
        }

        public boolean generated() {
            return roles.tables().values().stream().anyMatch(r -> r.role() == Role.HLD);
        }

        public TablePlan table(String name) {
            TablePlan t = tables.get(name);
            if (t == null) throw new IllegalArgumentException(code + ": нет таблицы " + name);
            return t;
        }
    }

    public final List<String> order;
    /** Правила кода по набору (каждый вызов — новые правила). */
    public Function<String, Map<String, SliceRule>> rules = c -> Map.of();
    /** Наборы, которые срез проходит (прочие — только схемы). */
    public final Set<String> active = new LinkedHashSet<>();
    public final Map<String, DatasetPlan> datasets = new LinkedHashMap<>();
    public final List<Link> links;

    private Plan(List<String> order, List<Link> links) {
        this.order = List.copyOf(order);
        this.links = List.copyOf(links);
    }

    /** {@code код.таблица.поле+поле}. */
    public static String setName(String code, String table, List<String> cols) {
        return code + "." + table + "." + String.join("+", cols);
    }

    /**
     * План: схемы и роли наборов в порядке графа, опись связей, правила кода (фабрика: код → новые правила по имени).
     * Ошибки ролей и связей — исключением со списком.
     */
    public static Plan build(Map<String, Schema> schemas, Map<String, RoleFile.Roles> roles, List<Link> links,
                             Function<String, Map<String, SliceRule>> rules) {
        return build(schemas, roles, links, rules, schemas.keySet());
    }

    /**
     * План по подмножеству наборов {@code active} (пробный прогон): прочие наборы дают только схемы — их таблицы
     * «только касанием», владельцы в них — без своих строк, касание в них не идёт.
     */
    public static Plan build(Map<String, Schema> schemas, Map<String, RoleFile.Roles> roles, List<Link> links,
                             Function<String, Map<String, SliceRule>> rules0, Set<String> active) {
        List<String> order = new ArrayList<>(schemas.keySet());
        Plan p = new Plan(order, links);
        p.active.addAll(active);
        Function<String, Map<String, SliceRule>> rules = c -> active.contains(c) ? rules0.apply(c) : Map.of();
        p.rules = rules;
        List<String> errors = new ArrayList<>();
        for (String code : order) {
            RoleFile.Roles r = roles.get(code);
            if (!active.contains(code)) {
                Map<String, TableRole> tr = new LinkedHashMap<>();
                for (Table t : schemas.get(code).tables()) tr.put(t.name(), TableRole.of(t.name(), Role.TOUCHED));
                r = new RoleFile.Roles(code, tr);
            }
            if (r == null) {
                errors.add(code + ": нет файла ролей");
                continue;
            }
            Map<String, SliceRule> rl = rules.apply(code);
            List<String> e = RoleFile.validate(r, c -> {
                Schema s = schemas.get(c);
                if (s == null) throw new IllegalArgumentException("нет набора " + c);
                return s;
            }, order, rl.keySet());
            errors.addAll(e);
            DatasetPlan d = new DatasetPlan(code, schemas.get(code), r);
            p.datasets.put(code, d);
            if (!e.isEmpty()) continue;
            for (Table t : d.schema.tables()) d.tables.put(t.name(), new TablePlan(code, t, r.of(t.name())));
        }
        if (!errors.isEmpty()) throw new IllegalArgumentException("роли с ошибками:\n" + String.join("\n", errors));
        for (DatasetPlan d : p.datasets.values()) {
            for (TablePlan t : d.tables.values()) {
                try {
                    p.resolve(d, t, rules.apply(d.code));
                } catch (RuntimeException ex) {
                    errors.add(t + ": " + ex.getMessage());
                }
            }
        }
        for (Link l : links) {
            if (l.use() == Link.Use.NONE) continue;
            DatasetPlan d = p.datasets.get(l.fromDataset());
            if (d == null || !p.datasets.containsKey(l.toDataset())) continue;
            if (!d.tables.containsKey(l.fromTable())) {
                errors.add("связь " + l.id() + ": нет таблицы " + l.fromDataset() + "." + l.fromTable());
                continue;
            }
            try {
                p.link(d.tables.get(l.fromTable()), l);
            } catch (RuntimeException ex) {
                errors.add("связь " + l.id() + ": " + ex.getMessage());
            }
        }
        if (!errors.isEmpty()) throw new IllegalArgumentException("план среза с ошибками:\n" + String.join("\n", errors));
        for (DatasetPlan d : p.datasets.values()) {
            p.sort(d);
            for (TablePlan t : d.tables.values()) t.active = active.contains(d.code);
        }
        p.needs();
        return p;
    }

    private TablePlan target(String self, Target t) {
        String code = t.datasetOr(self);
        DatasetPlan d = datasets.get(code);
        if (d == null) throw new IllegalArgumentException("нет набора " + code);
        return d.table(t.table());
    }

    private RefPlan ref(String id, Kind kind, TablePlan from, Ref r) {
        TablePlan to = target(from.code, r.target());
        List<String> tc = r.target().columns().isEmpty() ? to.table.primaryKey() : r.target().columns();
        return new RefPlan(id, kind, from.cols(r.columns()), r.rule(), to.code, to.name(), tc, to.integral(tc));
    }

    private void resolve(DatasetPlan d, TablePlan t, Map<String, SliceRule> rules) {
        TableRole r = t.role;
        String w = t.toString();
        for (Ref o : r.owners()) t.owners.add(ref(w + " owner " + o, Kind.OWNER, t, o));
        for (Ref s : r.sides()) t.sides.add(ref(w + " side " + s, Kind.OWNER, t, s));
        if (r.ifKept() != null) t.ifKept = ref(w + " if_kept " + r.ifKept(), Kind.FK, t, r.ifKept());
        if (r.root() != null) t.rootCol = t.table.indexOf(r.root().column());
        if (r.window() != null) {
            t.windowCol = t.table.indexOf(r.window().column());
            t.windowDate = t.table.column(r.window().column()).type() == ColType.DATE;
        }
        if (r.fallback() instanceof Fallback.Draw dr) {
            t.drawCols = t.cols(dr.columns());
            t.drawIntegral = t.integral(dr.columns());
        } else if (r.fallback() instanceof Fallback.InWindow iw) {
            t.fallbackWindow = iw;
            t.fallbackWindowCol = t.table.indexOf(iw.window().column());
            t.fallbackWindowDate = t.table.column(iw.window().column()).type() == ColType.DATE;
        }
        t.alsoCols = new int[r.also().size()];
        t.alsoValues = new byte[r.also().size()][];
        for (int i = 0; i < t.alsoCols.length; i++) {
            t.alsoCols[i] = t.table.indexOf(r.also().get(i).column());
            t.alsoValues[i] = r.also().get(i).value().getBytes(StandardCharsets.UTF_8);
        }
        if (r.anyWhen() != null) {
            t.anyWhenCol = t.table.indexOf(r.anyWhen().column());
            t.anyWhenValues = Set.of(r.anyWhen().value().split("\\|"));
        }
        if (r.role() == Role.RULE) {
            SliceRule rule = rules.get(r.rule());
            PlanningContext ctx = new PlanningContext(d.code, t.table);
            rule.bind(ctx);
            for (String o : ctx.owners) {
                Target tg = RoleFile.target(o);
                TablePlan to = target(t.code, tg);
                List<String> tc = tg.columns().isEmpty() ? to.table.primaryKey() : tg.columns();
                t.ruleOwners.add(setName(to.code, to.name(), tc));
                markOwn(to, tc, t.code);
            }
            d.lookups.addAll(ctx.lookups);
        }
        Schema s = d.schema;
        Set<String> seen = new HashSet<>();
        for (Table.ForeignKey f : t.table.foreignKeys(s)) {
            RefPlan rp = ref(w + " fk " + f.columns(), Kind.FK, t,
                    new Ref(f.columns(), new Target(null, f.refTable(), f.refColumns()), KeyRule.AS_IS));
            addTouch(t, rp, seen);
        }
        for (Table.Link l : t.table.links(s)) {
            RefPlan rp = ref(w + " link " + l.columns(), Kind.FK, t,
                    new Ref(l.columns(), new Target(null, l.refTable(), l.refColumns()), KeyRule.AS_IS));
            addTouch(t, rp, seen);
        }
        for (Ref a : r.touchAdd()) addTouch(t, ref(w + " add " + a, Kind.ADD, t, a), seen);
        for (RefPlan o : t.owners) addTouch(t, o, seen);
        for (RefPlan o : t.sides) addTouch(t, o, seen);
        for (RefPlan o : t.owners) markOwn(datasets.get(o.tCode).table(o.tTable), o.tCols, t.code);
        for (RefPlan o : t.sides) markOwn(datasets.get(o.tCode).table(o.tTable), o.tCols, t.code);
    }

    private static void addTouch(TablePlan t, RefPlan rp, Set<String> seen) {
        if (seen.add(rp.target() + "<" + java.util.Arrays.toString(rp.from) + rp.rule)) t.touches.add(rp);
    }

    private static void markOwn(TablePlan to, List<String> cols, String by) {
        String c = String.join("+", cols);
        to.ownNeeded.add(c);
        if (!to.code.equals(by)) to.ownCross.add(c);
    }

    private void link(TablePlan from, Link l) {
        if (from.role.touchDrop().stream().anyMatch(l.fromColumns()::contains)) return;
        TablePlan to = datasets.get(l.toDataset()).table(l.toTable());
        List<String> tc = l.toColumns().isEmpty() ? to.table.primaryKey() : l.toColumns();
        for (String c : tc) to.table.indexOf(c);
        RefPlan rp = new RefPlan("link " + l.id(), l.use() == Link.Use.TOUCH ? Kind.LINK : Kind.CHECK, from.cols(l.fromColumns()),
                l.rule(), to.code, to.name(), tc, to.integral(tc));
        if (rp.rule.arity(rp.from.length) != tc.size()) {
            throw new IllegalArgumentException("полей " + rp.rule.arity(rp.from.length) + ", у цели " + tc.size());
        }
        DatasetPlan d = datasets.get(from.code);
        for (Link.When.Cond c : l.when().conds()) {
            int col = from.table.indexOf(c.column());
            String lk = null;
            if (c.lookupTable() != null) {
                Table lt = d.schema.table(c.lookupTable());
                lt.indexOf(c.lookupColumn());
                lk = c.lookupTable() + "." + lt.primaryKey().getFirst() + "." + c.lookupColumn();
                d.lookups.add(lk);
            }
            rp.when.add(new CondPlan(col, lk, c.values()));
        }
        int a = order.indexOf(from.code), b = order.indexOf(to.code);
        if (b > a) throw new IllegalArgumentException("цель " + to + " позже " + from.code + " по графу");
        from.touches.add(rp);
    }

    /**
     * Порядок проходов наборов: набор — после наборов своих владельцев (чужие «свои» ключи ему нужны готовыми); среди
     * готовых — сначала поздний по графу: его касания в ранние наборы придут до их прохода, и прохода 2 не нужно.
     * Наборы, которые строит генератор ({@code hld}), — не проходятся.
     */
    public List<String> visitOrder() {
        Map<String, Set<String>> deps = new LinkedHashMap<>();
        for (DatasetPlan d : datasets.values()) {
            if (d.generated() || !active.contains(d.code)) continue;
            Set<String> s = new LinkedHashSet<>();
            for (TablePlan t : d.tables.values()) {
                for (RefPlan r : t.owners) if (!r.tCode.equals(d.code)) s.add(r.tCode);
                for (RefPlan r : t.sides) if (!r.tCode.equals(d.code)) s.add(r.tCode);
                for (String o : t.ruleOwners) {
                    String c = o.substring(0, o.indexOf('.'));
                    if (!c.equals(d.code)) s.add(c);
                }
            }
            s.retainAll(active);
            deps.put(d.code, s);
        }
        List<String> out = new ArrayList<>();
        while (out.size() < deps.size()) {
            String pick = null;
            for (int i = order.size() - 1; i >= 0; i--) {
                String c = order.get(i);
                if (deps.containsKey(c) && !out.contains(c) && out.containsAll(deps.get(c))) {
                    pick = c;
                    break;
                }
            }
            if (pick == null) throw new IllegalStateException("круг владельцев между наборами: " + deps);
            out.add(pick);
        }
        return out;
    }

    /** Порядок таблиц набора: владельцы и родители раньше; круг по внешним ключам — разрывается порядком схемы. */
    private void sort(DatasetPlan d) {
        Map<String, Set<String>> hard = new HashMap<>(), soft = new HashMap<>();
        for (TablePlan t : d.tables.values()) {
            Set<String> h = new LinkedHashSet<>(), s = new LinkedHashSet<>();
            for (RefPlan o : t.owners) if (o.tCode.equals(d.code) && !o.tTable.equals(t.name())) h.add(o.tTable);
            for (RefPlan o : t.sides) if (o.tCode.equals(d.code) && !o.tTable.equals(t.name())) h.add(o.tTable);
            for (String o : t.ruleOwners) {
                String[] p = o.split("\\.", 3);
                if (p[0].equals(d.code) && !p[1].equals(t.name())) h.add(p[1]);
            }
            for (RefPlan r : t.touches) if (r.tCode.equals(d.code) && !r.tTable.equals(t.name())) s.add(r.tTable);
            hard.put(t.name(), h);
            soft.put(t.name(), s);
        }
        Set<String> done = new LinkedHashSet<>();
        while (done.size() < d.tables.size()) {
            String pick = null;
            for (String n : d.tables.keySet()) {
                if (!done.contains(n) && done.containsAll(hard.get(n)) && done.containsAll(soft.get(n))) {
                    pick = n;
                    break;
                }
            }
            if (pick == null) {
                for (String n : d.tables.keySet()) {
                    if (!done.contains(n) && done.containsAll(hard.get(n))) {
                        pick = n;
                        break;
                    }
                }
            }
            if (pick == null) throw new IllegalStateException(d.code + ": круг владения");
            done.add(pick);
            d.order.add(d.tables.get(pick));
        }
    }

    /** Какие множества нужны: «свои» — по владельцам (уже отмечены), взятые — по целям касания. */
    private void needs() {
        for (DatasetPlan d : datasets.values()) {
            for (TablePlan t : d.tables.values()) {
                for (RefPlan r : t.touches) {
                    TablePlan to = datasets.get(r.tCode).table(r.tTable);
                    if (!to.whole()) to.keptNeeded.add(String.join("+", r.tCols));
                }
                List<RefPlan> ik = new ArrayList<>(t.role.role() == Role.IF_KEPT ? t.owners : List.of());
                if (t.ifKept != null) ik.add(t.ifKept);
                for (RefPlan r : ik) {
                    TablePlan to = datasets.get(r.tCode).table(r.tTable);
                    if (!to.whole()) to.keptNeeded.add(String.join("+", r.tCols));
                }
            }
        }
    }

    /** Контекст подготовки правила при построении плана: собирает владельцев и справочники, данных не даёт. */
    private static final class PlanningContext implements RuleContext {
        final String code;
        final Table table;
        final List<String> owners = new ArrayList<>();
        final List<String> lookups = new ArrayList<>();

        PlanningContext(String code, Table table) {
            this.code = code;
            this.table = table;
        }

        @Override
        public String code() {
            return code;
        }

        @Override
        public Table table() {
            return table;
        }

        @Override
        public int col(String name) {
            return table.indexOf(name);
        }

        @Override
        public OwnKeys own(String target) {
            owners.add(target);
            return new OwnKeys() {
                @Override
                public boolean contains(long key) {
                    throw new IllegalStateException("подготовка плана: ключей ещё нет");
                }

                @Override
                public boolean containsText(String... fields) {
                    throw new IllegalStateException("подготовка плана: ключей ещё нет");
                }
            };
        }

        @Override
        public Draw draw(String stream, long seed) {
            return new Draw() {
                @Override
                public boolean pick(long key) {
                    return false;
                }

                @Override
                public boolean pick(String key) {
                    return false;
                }
            };
        }

        @Override
        public Map<String, String> lookup(String t, String keyCol, String valueCol) {
            lookups.add(t + "." + keyCol + "." + valueCol);
            return Map.of();
        }

        @Override
        public void scan(String t, List<String> columns, java.util.function.Consumer<String[]> row) {
            // при подготовке плана строк нет: просмотр — пустой
        }

        @Override
        public double share() {
            return 0;
        }

        @Override
        public Instant now() {
            return Instant.EPOCH;
        }
    }

    /** Типы полей цели — целые ли (для ключа). */
    static boolean[] integralOf(Table t, List<String> cols) {
        boolean[] b = new boolean[cols.size()];
        for (int i = 0; i < b.length; i++) {
            Column c = t.column(cols.get(i));
            b[i] = c.type().integral();
        }
        return b;
    }
}
