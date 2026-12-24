package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.schema.Schema;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Командная строка среза мира — для точки входа со списком наборов (схемы — у {@link Dataset}):
 *
 * <pre>
 *   roles [КОД …]                 файлы ролей &lt;код&gt;/slice-roles.csv против схем
 *   plan                          порядок проходов, таблицы, множества ключей
 *   order                         порядок проходов и граф — строками (для оболочки)
 *   truth [--sup ПАПКА]           истина людей из full «Фенсалира» → state/truth
 *   pretouch --from ПАПКА         касания от набора, который строит генератор (hld): таблицы выпуска ПАПКА, равные full
 *   visit КОД                     проход 1 набора
 *   needs-revisit КОД             код 0 — нужен проход 2, 3 — нет
 *   revisit КОД                   проход 2 набора
 *   assemble КОД --out ПАПКА      сборка набора среза
 *   report --out ПАПКА            slice.json, члены среза, самопроверки
 *   verify --from ПАПКА           ядро согласно с истиной (правила core.world у зёрен) → ПАПКА/&lt;срез&gt;/verify.json
 *   run --out ПАПКА               всё подряд в одном запуске (full всех наборов — на месте)
 * опции: --full ШАБЛОН ({code} — код; по умолчанию world/slice/work/full/{code}) --state ПАПКА --profiles a,b
 *        --links ФАЙЛ|none (по умолчанию world/links.csv) --roles КОРЕНЬ (папки &lt;код&gt;/slice-roles.csv)
 *        --datasets a,b (подмножество наборов)
 * </pre>
 * Корень репозитория — {@code -Ddata.root} (его ставит {@code world/slice/slice.sh}), иначе текущая папка.
 */
public final class SliceCli {
    private SliceCli() {
    }

    /** Корень репозитория: папки наборов, {@code world/links.csv}. */
    public static Path root() {
        String r = System.getProperty("data.root");
        return Path.of(r == null || r.isBlank() ? "." : r);
    }

    /** Правила кода набора по имени (класс {@link SliceRules#className}); нет класса — пусто. Каждый вызов — новые правила. */
    public static Map<String, SliceRule> rulesOf(String code) {
        try {
            Class<?> c = Class.forName(SliceRules.className(code));
            return ((SliceRules) c.getDeclaredConstructor().newInstance()).rules();
        } catch (ClassNotFoundException e) {
            return Map.of();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("правила среза набора " + code + ": " + e, e);
        }
    }

    public static int exec(List<Dataset> datasets, String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println("slice: roles | plan | truth | pretouch | visit | needs-revisit | revisit | assemble | report | run");
            return 2;
        }
        Map<String, String> opt = new LinkedHashMap<>();
        List<String> pos = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            if (args[i].startsWith("--")) {
                if (i + 1 >= args.length) throw new IllegalArgumentException("нет значения у " + args[i]);
                opt.put(args[i].substring(2), args[++i]);
            } else {
                pos.add(args[i]);
            }
        }
        if (args[0].equals("files")) {
            // для оболочки: файлы манифеста выпуска — «имя TAB байт TAB sha256»
            for (Object f : (List<?>) manifest(Path.of(pos.getFirst())).get("files")) {
                Map<?, ?> m = (Map<?, ?>) f;
                System.out.println(m.get("name") + "\t" + m.get("bytes") + "\t" + m.get("sha256"));
            }
            return 0;
        }
        Map<String, Dataset> byCode = new LinkedHashMap<>();
        for (Dataset d : datasets) byCode.put(d.code(), d);
        Set<String> active = opt.containsKey("datasets") ? new java.util.LinkedHashSet<>(List.of(opt.get("datasets").split(","))) : byCode.keySet();
        Path rolesRoot = Path.of(opt.getOrDefault("roles", root().toString()));
        if (args[0].equals("roles")) return roles(byCode, rolesRoot, pos.isEmpty() ? new ArrayList<>(byCode.keySet()) : pos) ? 0 : 1;
        long t0 = System.nanoTime();
        Plan plan = plan(byCode, rolesRoot, opt.getOrDefault("links", root().resolve("world").resolve("links.csv").toString()), active);
        List<SliceProfile> profiles = new ArrayList<>();
        for (String p : opt.getOrDefault("profiles", "world-small,world-medium").split(",")) profiles.add(SliceProfile.parse(p));
        Path state = Path.of(opt.getOrDefault("state", "slice-state"));
        String full = opt.getOrDefault("full", root().resolve("world").resolve("slice").resolve("work").resolve("full") + "/{code}");
        SliceRun run = new SliceRun(plan, profiles, state, full, SliceCli::log);
        int rc;
        switch (args[0]) {
            case "plan" -> {
                printPlan(plan);
                rc = 0;
            }
            case "order" -> {
                // для оболочки: строка «visit КОД» в порядке проходов, затем «graph КОД» — порядок графа
                for (String c : plan.visitOrder()) System.out.println("visit " + c);
                for (String c : plan.order) {
                    if (plan.active.contains(c)) System.out.println("graph " + c + (plan.datasets.get(c).generated() ? " generated" : ""));
                }
                return 0;
            }
            case "truth" -> {
                run.copyTruth(Path.of(opt.getOrDefault("sup", run.full("sup").toString())));
                run.truth();
                rc = 0;
            }
            case "pretouch" -> {
                Pretouch.run(run, Path.of(need(opt, "from")), pos.isEmpty() ? "hld" : pos.getFirst());
                rc = 0;
            }
            case "visit" -> {
                visit(run, one(pos));
                rc = 0;
            }
            case "needs-revisit" -> {
                java.util.Set<String> need = run.revisitTables(one(pos));
                // для оболочки: таблицы, что докачать до прохода 2
                for (String t : need) System.out.println("need-table " + one(pos) + " " + t);
                log(one(pos) + (need.isEmpty() ? ": проход 2 не нужен" : ": нужен проход 2, таблиц " + need.size()));
                rc = need.isEmpty() ? 3 : 0;
            }
            case "revisit" -> {
                try {
                    revisit(run, one(pos));
                    rc = 0;
                } catch (SliceRun.MissingTable e) {
                    // оболочка докачает таблицу и повторит проход (части сливаются без повторов)
                    System.out.println("need-table " + e.code + " " + e.table);
                    return 4;
                }
            }
            case "assemble" -> {
                assemble(run, one(pos), Path.of(need(opt, "out")));
                rc = 0;
            }
            case "report" -> rc = report(run, Path.of(need(opt, "out"))) ? 0 : 1;
            case "verify" -> {
                Path from = Path.of(need(opt, "from"));
                long sto = -1;
                for (Object in : (List<?>) manifest(state.resolve("truth")).get("inputs")) {
                    Map<?, ?> m = (Map<?, ?>) in;
                    if ("store_customers".equals(m.get("input"))) sto = ((Number) m.get("rows")).longValue();
                }
                boolean ok = true;
                for (SliceProfile p : profiles) {
                    log(p.name() + ": ядро согласно с истиной");
                    ok &= Verify.run(p, from, state.resolve("truth"), sto, SliceCli::log);
                }
                log(ok ? "verify: расхождений нет" : "verify: ЕСТЬ РАСХОЖДЕНИЯ — verify.json");
                rc = ok ? 0 : 1;
            }
            case "run" -> {
                Path out = Path.of(need(opt, "out"));
                if (!Files.isRegularFile(state.resolve("truth").resolve("manifest.json"))) {
                    run.copyTruth(Path.of(opt.getOrDefault("sup", run.full("sup").toString())));
                }
                if (opt.containsKey("pretouch") && !Files.exists(state.resolve("pretouch.done"))) {
                    Pretouch.run(run, Path.of(opt.get("pretouch")), "hld");
                    Files.writeString(state.resolve("pretouch.done"), "");
                }
                for (String c : plan.visitOrder()) visit(run, c);
                List<String> rev = new ArrayList<>(plan.order);
                java.util.Collections.reverse(rev);
                for (String c : rev) if (plan.active.contains(c) && !plan.datasets.get(c).generated() && run.needsRevisit(c)) revisit(run, c);
                for (String c : plan.order) if (plan.active.contains(c) && !plan.datasets.get(c).generated()) assemble(run, c, out);
                rc = report(run, out) ? 0 : 1;
            }
            default -> {
                System.err.println("неизвестная команда " + args[0]);
                return 2;
            }
        }
        long peak = 0;
        for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) if (p.getType() == MemoryType.HEAP) peak += p.getPeakUsage().getUsed();
        log(String.format(Locale.ROOT, "итого %s: %.1f с, пик кучи ≤ %d МБ из %d МБ", args[0], (System.nanoTime() - t0) / 1e9, peak >> 20,
                Runtime.getRuntime().maxMemory() >> 20));
        return rc;
    }

    static void log(String s) {
        System.out.println(java.time.LocalTime.now().withNano(0) + " " + s);
        System.out.flush();
    }

    private static String need(Map<String, String> opt, String k) {
        String v = opt.get(k);
        if (v == null) throw new IllegalArgumentException("нужно --" + k);
        return v;
    }

    private static String one(List<String> pos) {
        if (pos.size() != 1) throw new IllegalArgumentException("нужен один код набора");
        return pos.getFirst();
    }

    public static void visit(SliceRun run, String code) throws IOException {
        Path done = run.state.resolve(code + ".visit.done");
        if (Files.exists(done)) {
            log(code + ": проход 1 уже сделан (" + done + ")");
            return;
        }
        for (SliceProfile p : run.profiles) Assemble.deleteTree(run.state.resolve(p.name()).resolve("parts").resolve(code));
        java.util.Set<Path> taken = run.pendingOf(code);
        run.visit(code);
        Files.createDirectories(run.state);
        Files.writeString(done, "");
        run.consumePending(code, taken);
    }

    public static void revisit(SliceRun run, String code) throws IOException {
        java.util.Set<Path> taken = run.pendingOf(code);
        run.revisit(code);
        run.consumePending(code, taken);
    }

    public static void assemble(SliceRun run, String code, Path out) throws IOException {
        Plan.DatasetPlan d = run.plan.datasets.get(code);
        for (SliceProfile p : run.profiles) {
            SliceRun.PState ps = run.new PState(p);
            long t0 = System.nanoTime();
            Map<String, Object> man = d.generated() ? Assemble.relabel(run, ps, d, out) : Assemble.run(run, ps, d, out);
            long rows = 0;
            for (Object f : (List<?>) man.get("files")) rows += ((Number) ((Map<?, ?>) f).get("rows")).longValue();
            log(code + " " + p.name() + ": собран, строк " + rows + " (" + (System.nanoTime() - t0) / 1_000_000 + " мс)");
        }
    }

    @SuppressWarnings("unchecked")
    public static boolean report(SliceRun run, Path out) throws IOException {
        boolean ok = true;
        for (SliceProfile p : run.profiles) {
            Map<String, Object> doc = Report.run(run, p, out);
            log(p.name() + ": slice.json — " + (Boolean.TRUE.equals(doc.get("ok")) ? "самопроверки пройдены" : "САМОПРОВЕРКИ НЕ ПРОЙДЕНЫ"));
            for (Map.Entry<String, Object> c : ((Map<String, Object>) doc.get("checks")).entrySet()) {
                Map<String, Object> v = (Map<String, Object>) c.getValue();
                log("  " + (Boolean.TRUE.equals(v.get("ok")) ? "OK  " : "НЕТ ") + c.getKey() + ": " + v.get("detail"));
            }
            ok &= Boolean.TRUE.equals(doc.get("ok"));
        }
        return ok;
    }

    /** План по наборам (схемы — их {@link Dataset}), файлам ролей и описи. */
    public static Plan plan(Map<String, Dataset> byCode, Path rolesRoot, String links, Set<String> active) throws IOException {
        Map<String, Schema> schemas = new LinkedHashMap<>();
        Map<String, RoleFile.Roles> roles = new LinkedHashMap<>();
        for (Dataset d : byCode.values()) {
            schemas.put(d.code(), d.schema());
            Path f = rolesRoot.resolve(d.code()).resolve(RoleFile.NAME);
            if (Files.isRegularFile(f)) roles.put(d.code(), RoleFile.read(d.code(), f));
        }
        List<Link> l = links.equals("none") ? List.of() : LinkFile.read(Path.of(links));
        return Plan.build(schemas, roles, l, SliceCli::rulesOf, active);
    }

    static void printPlan(Plan plan) {
        System.out.println("порядок проходов: " + plan.visitOrder());
        for (Plan.DatasetPlan d : plan.datasets.values()) {
            System.out.println(d.code + (d.generated() ? " (строит генератор)" : "") + (d.lookups.isEmpty() ? "" : " справочники " + d.lookups));
            for (Plan.TablePlan t : d.order) {
                StringBuilder sb = new StringBuilder("  " + t.name() + " " + t.role.role().code());
                if (!t.ownNeeded.isEmpty()) sb.append(" own").append(t.ownNeeded);
                if (!t.keptNeeded.isEmpty()) sb.append(" kept").append(t.keptNeeded);
                long cross = t.touches.stream().filter(r -> !r.tCode.equals(d.code)).count();
                if (cross > 0) sb.append(" связей наружу ").append(cross);
                System.out.println(sb);
            }
        }
    }

    static boolean roles(Map<String, Dataset> byCode, Path rolesRoot, List<String> codes) throws IOException {
        Map<String, Schema> schemas = new LinkedHashMap<>();
        for (Dataset d : byCode.values()) schemas.put(d.code(), d.schema());
        List<String> order = new ArrayList<>(byCode.keySet());
        boolean ok = true;
        for (String code : codes) {
            if (!byCode.containsKey(code)) {
                System.out.println("НЕТ  " + code + ": неизвестный набор");
                ok = false;
                continue;
            }
            Path f = rolesRoot.resolve(code).resolve(RoleFile.NAME);
            if (!Files.isRegularFile(f)) {
                System.out.println("НЕТ  " + code + ": нет файла ролей " + f);
                ok = false;
                continue;
            }
            List<String> errors;
            RoleFile.Roles roles = null;
            try {
                roles = RoleFile.read(code, f);
                Set<String> rules = new TreeSet<>(rulesOf(code).keySet());
                errors = RoleFile.validate(roles, c -> {
                    Schema s = schemas.get(c);
                    if (s == null) throw new IllegalArgumentException("нет набора " + c);
                    return s;
                }, order, rules);
            } catch (IllegalArgumentException e) {
                errors = List.of(e.getMessage().split("\n"));
            }
            if (errors.isEmpty()) {
                Map<Role, Integer> n = new LinkedHashMap<>();
                for (TableRole r : roles.tables().values()) n.merge(r.role(), 1, Integer::sum);
                System.out.println("OK   " + code + ": " + roles.tables().size() + " таблиц, " + n);
            } else {
                ok = false;
                System.out.println("НЕТ  " + code + ": ошибок " + errors.size());
                for (String e : errors) System.out.println("       " + e);
            }
        }
        return ok;
    }

    /** Манифест папки как словарь. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> manifest(Path dirOrFile) throws IOException {
        Path f = Files.isDirectory(dirOrFile) ? dirOrFile.resolve("manifest.json") : dirOrFile;
        return (Map<String, Object>) Json.parse(Files.readString(f, StandardCharsets.UTF_8));
    }
}
