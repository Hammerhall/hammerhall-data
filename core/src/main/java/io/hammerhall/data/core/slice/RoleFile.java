package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Файл ролей набора {@code <код>/slice-roles.csv}: UTF-8, разделитель {@code ;}, заголовок; столбцы — по имени,
 * обязательны {@code table} и {@code role}; машинные — {@code person_key}, {@code owner_path}, {@code window},
 * {@code fallback}, {@code touch}, {@code rule}, {@code also}, {@code pair_any_when}, {@code if_kept}; прочие (пояснения) не разбираются. Синтаксис полей — в описании
 * {@link Ref}, {@link Target}, {@link PersonKey}, {@link Window}, {@link Fallback}.
 */
public final class RoleFile {
    /** Имя файла ролей в папке набора. */
    public static final String NAME = "slice-roles.csv";
    /** Коды наборов (первая часть цели — код, если она из этого списка). */
    public static final Set<String> CODES = Set.of("wld", "air", "sto", "auc", "mov", "gam", "spt", "bnk", "net", "crp", "sup", "hld");

    private RoleFile() {
    }

    /** Роли набора: таблица → роль, в порядке файла. */
    public record Roles(String code, Map<String, TableRole> tables) {
        public TableRole of(String table) {
            TableRole r = tables.get(table);
            if (r == null) throw new IllegalArgumentException(code + ": нет роли таблицы " + table);
            return r;
        }
    }

    public static Roles read(String code, Path file) throws IOException {
        return parse(code, Files.readAllLines(file, StandardCharsets.UTF_8), file.toString());
    }

    public static Roles parse(String code, List<String> lines, String source) {
        if (lines.isEmpty()) throw new IllegalArgumentException(source + ": пустой файл ролей");
        String[] head = lines.getFirst().replace("\uFEFF", "").split(";", -1);
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < head.length; i++) {
            if (col.put(head[i].strip(), i) != null) throw new IllegalArgumentException(source + ": столбец дважды: " + head[i]);
        }
        for (String need : List.of("table", "role")) {
            if (!col.containsKey(need)) throw new IllegalArgumentException(source + ": нет столбца " + need);
        }
        Map<String, TableRole> out = new LinkedHashMap<>();
        List<String> errors = new ArrayList<>();
        for (int n = 1; n < lines.size(); n++) {
            String line = lines.get(n);
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] f = line.split(";", -1);
            Function<String, String> get = k -> {
                Integer i = col.get(k);
                return i == null || i >= f.length ? "" : f[i].strip();
            };
            try {
                TableRole r = row(get, n + 1);
                if (out.put(r.table(), r) != null) errors.add(source + ":" + (n + 1) + ": таблица " + r.table() + " — второй раз");
            } catch (RuntimeException e) {
                errors.add(source + ":" + (n + 1) + ": " + e.getMessage());
            }
        }
        if (!errors.isEmpty()) throw new IllegalArgumentException(String.join("\n", errors));
        return new Roles(code, out);
    }

    private static TableRole row(Function<String, String> get, int line) {
        String table = get.apply("table");
        if (!table.matches("[a-z][a-z0-9_]*")) throw new IllegalArgumentException("имя таблицы «" + table + "»");
        Role role = Role.parse(get.apply("role"));
        String pk = get.apply("person_key");
        PersonKey root = null;
        List<Ref> sides = List.of();
        if (role == Role.ROOT) {
            if (pk.isEmpty()) throw new IllegalArgumentException(table + ": у root нужен person_key");
            root = PersonKey.parse(pk);
        } else if (role == Role.PAIR) {
            sides = new ArrayList<>();
            for (String s : splitTop(pk)) sides.add(ref(s));
            if (sides.size() < 2) throw new IllegalArgumentException(table + ": у pair нужны две стороны и больше в person_key");
        }
        List<Ref> owners = new ArrayList<>();
        String op = get.apply("owner_path");
        if (!op.isEmpty()) for (String alt : op.split(" \\| ")) owners.add(alt.contains("→") || alt.contains("->") ? chain(alt) : ref(alt.strip()));
        if ((role == Role.OWN || role == Role.IF_KEPT) && owners.isEmpty()) throw new IllegalArgumentException(table + ": у " + role.code() + " нужен owner_path");
        String w = get.apply("window");
        Window window = w.isEmpty() ? null : Window.parse(w);
        if (role == Role.WINDOW && window == null) throw new IllegalArgumentException(table + ": у window нужно окно");
        Fallback fb = Fallback.parse(get.apply("fallback"));
        List<Ref> add = new ArrayList<>();
        List<String> drop = new ArrayList<>();
        for (String t : splitTop(get.apply("touch"))) {
            if (t.startsWith("+")) add.add(ref(t.substring(1)));
            else if (t.startsWith("-")) drop.add(t.substring(1).strip());
            else throw new IllegalArgumentException(table + ": поправка касания «" + t + "» — не +ссылка и не -поле");
        }
        String rule = get.apply("rule");
        if (role == Role.RULE && rule.isEmpty()) throw new IllegalArgumentException(table + ": у rule нужно имя правила");
        if (role != Role.RULE && !rule.isEmpty()) throw new IllegalArgumentException(table + ": правило «" + rule + "» — только у роли rule");
        List<TableRole.Also> also = new ArrayList<>();
        String al = get.apply("also");
        if (!al.isEmpty()) {
            for (String a : al.split(" \\| ")) {
                int eq = a.indexOf('=');
                if (eq <= 0) throw new IllegalArgumentException(table + ": also — «поле=значение», а не «" + a + "»");
                also.add(new TableRole.Also(a.substring(0, eq).strip(), a.substring(eq + 1).strip()));
            }
        }
        String aw = get.apply("pair_any_when");
        TableRole.Also anyWhen = null;
        if (!aw.isEmpty()) {
            if (role != Role.PAIR) throw new IllegalArgumentException(table + ": pair_any_when — только у pair");
            int eq = aw.indexOf('=');
            if (eq <= 0) throw new IllegalArgumentException(table + ": pair_any_when — «поле=v1|v2», а не «" + aw + "»");
            anyWhen = new TableRole.Also(aw.substring(0, eq).strip(), aw.substring(eq + 1).strip());
        }
        String ik = get.apply("if_kept");
        Ref ifKept = null;
        if (!ik.isEmpty()) {
            if (role != Role.RULE) throw new IllegalArgumentException(table + ": столбец if_kept — только у rule (у прочих — роль if_kept)");
            ifKept = ref(ik);
        }
        return new TableRole(table, role, root, sides, owners, window, fb, add, drop, rule.isEmpty() ? null : rule, also, anyWhen, ifKept, line);
    }

    /** Части через запятую на верхнем уровне (не внутри скобок). */
    static List<String> splitTop(String s) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isBlank()) return out;
        int depth = 0, from = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[') depth++;
            else if (c == ')' || c == ']') depth--;
            else if (c == ',' && depth == 0) {
                out.add(s.substring(from, i).strip());
                from = i + 1;
            }
        }
        out.add(s.substring(from).strip());
        out.removeIf(String::isEmpty);
        return out;
    }

    private static List<String> fields(String s) {
        s = s.strip();
        if (s.startsWith("(") && s.endsWith(")")) {
            List<String> f = splitTop(s.substring(1, s.length() - 1));
            if (f.isEmpty()) throw new IllegalArgumentException("пустой список полей " + s);
            return f;
        }
        return List.of(s);
    }

    /** Ссылка {@code поля>цель[правило]}. */
    public static Ref ref(String s) {
        int gt = s.indexOf('>');
        if (gt <= 0) throw new IllegalArgumentException("ссылка «" + s + "» — не «поле>цель»");
        List<String> cols = fields(s.substring(0, gt));
        String rest = s.substring(gt + 1).strip();
        KeyRule rule = KeyRule.AS_IS;
        int lb = rest.indexOf('[');
        if (lb >= 0) {
            if (!rest.endsWith("]")) throw new IllegalArgumentException("ссылка «" + s + "»: правило — в [ ] в конце");
            rule = KeyRule.parse(rest.substring(lb + 1, rest.length() - 1));
            rest = rest.substring(0, lb).strip();
        }
        return new Ref(cols, target(rest), rule);
    }

    /** Цель {@code [код.]таблица[.поле|.(x,y)]}. */
    public static Target target(String s) {
        String[] head = s.split("\\.", 2);
        String dataset = null;
        String rest = s;
        if (head.length == 2 && CODES.contains(head[0])) {
            dataset = head[0];
            rest = head[1];
        }
        int dot = rest.indexOf('.');
        String table = dot < 0 ? rest : rest.substring(0, dot);
        if (!table.matches("[a-z][a-z0-9_]*")) throw new IllegalArgumentException("цель «" + s + "»: имя таблицы");
        List<String> cols = dot < 0 ? List.of() : fields(rest.substring(dot + 1));
        for (String c : cols) if (!c.matches("[a-z][a-z0-9_]*")) throw new IllegalArgumentException("цель «" + s + "»: поле «" + c + "»");
        return new Target(dataset, table, cols);
    }

    /** Цепочка {@code a.b → c.d → …}: первое звено — поле {@code b} на первичный ключ {@code c}. */
    private static Ref chain(String s) {
        String[] p = s.split("→|->");
        if (p.length < 2) throw new IllegalArgumentException("цепочка «" + s + "»");
        String[] from = p[0].strip().split("\\.");
        Target to = target(p[1].strip());
        String col = from[from.length - 1];
        String ds = to.dataset();
        // во втором звене «таблица.поле» — поле владельца у неё, не поле ключа: цель — её первичный ключ
        return new Ref(List.of(col), new Target(ds, to.table(), List.of()), KeyRule.AS_IS);
    }

    // ---------------------------------------------------------------- проверка против схем

    /**
     * Проверка ролей набора против схем: каждая таблица — одной строкой, поля и цели есть, число и типы полей
     * сходятся, владельцы — без кругов и раньше по порядку наборов; пустой список — роли годны.
     *
     * @param schemas схема набора по коду (своя и соседей)
     * @param order   порядок наборов (граф входов): владелец в чужом наборе — только раньше своего
     * @param rules   имена правил кода набора (пусто — правил нет)
     */
    public static List<String> validate(Roles roles, Function<String, Schema> schemas, List<String> order, Set<String> rules) {
        List<String> e = new ArrayList<>();
        String code = roles.code();
        Schema schema = schemas.apply(code);
        for (Table t : schema.tables()) if (!roles.tables().containsKey(t.name())) e.add(code + ": нет роли таблицы " + t.name());
        for (TableRole r : roles.tables().values()) {
            String where = code + "." + r.table() + " (строка " + r.line() + ")";
            if (!schema.has(r.table())) {
                e.add(where + ": нет такой таблицы в схеме");
                continue;
            }
            Table t = schema.table(r.table());
            if (r.role() == Role.HLD && !code.equals("hld")) e.add(where + ": роль hld — только у набора hld");
            if (r.root() != null) {
                if (!has(t, r.root().column())) e.add(where + ": нет поля " + r.root().column());
            }
            for (Ref ref : r.ownerRefs()) e.addAll(checkRef(where, code, t, ref, schemas, order, roles, true));
            for (Ref ref : r.touchAdd()) e.addAll(checkRef(where, code, t, ref, schemas, order, roles, false));
            if (r.ifKept() != null) e.addAll(checkRef(where, code, t, r.ifKept(), schemas, order, roles, false));
            for (String c : r.touchDrop()) if (!has(t, c)) e.add(where + ": поправка касания — нет поля " + c);
            for (TableRole.Also a : r.also()) if (!has(t, a.column())) e.add(where + ": also — нет поля " + a.column());
            if (r.anyWhen() != null && !has(t, r.anyWhen().column())) e.add(where + ": pair_any_when — нет поля " + r.anyWhen().column());
            if (r.window() != null) e.addAll(checkWindow(where, t, r.window()));
            if (r.fallback() instanceof Fallback.Draw d) {
                for (String c : d.columns()) if (!has(t, c)) e.add(where + ": жребий — нет поля " + c);
            } else if (r.fallback() instanceof Fallback.InWindow w) {
                e.addAll(checkWindow(where, t, w.window()));
            }
            if (r.rule() != null && !rules.contains(r.rule())) e.add(where + ": правила «" + r.rule() + "» нет в коде набора " + rules);
        }
        e.addAll(cycles(roles));
        return e;
    }

    private static boolean has(Table t, String c) {
        return t.columns().stream().anyMatch(x -> x.name().equals(c));
    }

    private static List<String> checkWindow(String where, Table t, Window w) {
        if (!has(t, w.column())) return List.of(where + ": окно — нет поля " + w.column());
        ColType ty = t.column(w.column()).type();
        return ty == ColType.MOMENT || ty == ColType.DATE ? List.of() : List.of(where + ": окно — поле " + w.column() + " не момент и не дата");
    }

    private static List<String> checkRef(String where, String code, Table t, Ref ref, Function<String, Schema> schemas,
                                         List<String> order, Roles roles, boolean owner) {
        List<String> e = new ArrayList<>();
        for (String c : ref.columns()) if (!has(t, c)) e.add(where + ": " + ref + " — нет поля " + c);
        String ds = ref.target().datasetOr(code);
        Schema ts;
        try {
            ts = schemas.apply(ds);
        } catch (RuntimeException ex) {
            e.add(where + ": " + ref + " — нет набора " + ds);
            return e;
        }
        if (ts == null || !ts.has(ref.target().table())) {
            e.add(where + ": " + ref + " — нет таблицы " + ds + "." + ref.target().table());
            return e;
        }
        Table tt = ts.table(ref.target().table());
        List<String> tc = ref.target().columns().isEmpty() ? tt.primaryKey() : ref.target().columns();
        for (String c : tc) if (!has(tt, c)) e.add(where + ": " + ref + " — у цели нет поля " + c);
        if (!e.isEmpty()) return e;
        int arity = ref.rule().arity(ref.columns().size());
        if (arity != tc.size()) e.add(where + ": " + ref + " — полей " + arity + ", у цели " + tc.size());
        else if (ref.rule().asIs()) {
            for (int i = 0; i < tc.size(); i++) {
                Column a = t.column(ref.columns().get(i)), b = tt.column(tc.get(i));
                if (a.type().integral() != b.type().integral()) {
                    e.add(where + ": " + ref + " — тип " + a.name() + " " + a.type() + " ≠ " + b.name() + " " + b.type() + " (нужно правило разбора)");
                }
            }
        }
        if (!ds.equals(code)) {
            int a = order.indexOf(code), b = order.indexOf(ds);
            if (a >= 0 && b >= 0 && b >= a) e.add(where + ": " + ref + " — набор " + ds + " не раньше " + code + " по графу");
        } else if (owner) {
            TableRole tr = roles.tables().get(tt.name());
            if (tr != null && !tr.role().canOwn()) e.add(where + ": " + ref + " — владелец с ролью " + tr.role().code() + " своим не бывает");
        }
        return e;
    }

    /** Круги владения внутри набора. */
    private static List<String> cycles(Roles roles) {
        Map<String, List<String>> next = new HashMap<>();
        for (TableRole r : roles.tables().values()) {
            List<String> to = new ArrayList<>();
            for (Ref ref : r.ownerRefs()) if (ref.target().dataset() == null || ref.target().dataset().equals(roles.code())) to.add(ref.target().table());
            next.put(r.table(), to);
        }
        List<String> e = new ArrayList<>();
        Map<String, Integer> state = new HashMap<>();
        for (String t : next.keySet()) visit(t, next, state, new ArrayList<>(), e, roles.code());
        return e;
    }

    private static void visit(String t, Map<String, List<String>> next, Map<String, Integer> state, List<String> path, List<String> e, String code) {
        Integer s = state.get(t);
        if (s != null && s == 2) return;
        if (s != null && s == 1) {
            e.add(code + ": круг владения " + String.join(" → ", path.subList(path.indexOf(t), path.size())) + " → " + t);
            return;
        }
        state.put(t, 1);
        path.add(t);
        for (String n : next.getOrDefault(t, List.of())) if (next.containsKey(n)) visit(n, next, state, path, e, code);
        path.removeLast();
        state.put(t, 2);
    }
}
