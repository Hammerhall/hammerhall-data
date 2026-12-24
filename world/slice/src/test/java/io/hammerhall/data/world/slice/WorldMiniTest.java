package io.hammerhall.data.world.slice;

import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Plan;
import io.hammerhall.data.core.slice.RoleFile;
import io.hammerhall.data.core.slice.SliceCli;
import io.hammerhall.data.core.slice.SliceProfile;
import io.hammerhall.data.core.slice.SliceRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Срез «весь мир» на мини-мире ({@code world/slice/src/test/resources/world-mini/}: двенадцать наборов, настоящие
 * схемы, истина «Фенсалира»): одиннадцать наборов режет ядро (набор-генератор — только схема), самопроверки
 * {@code slice.json} проходят, члены среза — как в ожиданиях мини-мира ({@code expected/<срез>/slice_*.tsv}). Нет
 * мини-мира или ролей какого-то набора — тест пропускается.
 */
class WorldMiniTest {

    static Path mini() {
        return SliceCli.root().resolve("world").resolve("slice").resolve("src").resolve("test").resolve("resources").resolve("world-mini");
    }

    /** Мини-мир → папки {@code full}: таблицы gzip, манифест с периодом, у «Фенсалира» — вход store_customers. */
    static void materialize(Path mini, Path full, List<Dataset> datasets) throws Exception {
        // клиентов «Кременъ» N — наибольший номер клиента (в full номера подряд: N = строк); люди 1…N — клиенты
        long storeCustomers = 0;
        for (String l : lines(mini.resolve("sto").resolve("customers.tsv")).subList(1, lines(mini.resolve("sto").resolve("customers.tsv")).size())) {
            storeCustomers = Math.max(storeCustomers, Long.parseLong(l.substring(0, l.indexOf('\t'))));
        }
        for (Dataset d : datasets) {
            Path src = mini.resolve(d.code()), dst = full.resolve(d.code());
            Files.createDirectories(dst);
            List<Object> files = new ArrayList<>();
            for (Table t : d.schema().tables()) {
                Path f = src.resolve(t.name() + ".tsv");
                byte[] text = Files.isRegularFile(f) ? Files.readAllBytes(f) : (t.header() + "\n").getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(dst.resolve(t.name() + ".tsv.gz")))) {
                    out.write(text);
                }
                long rows = -1;
                for (byte b : text) if (b == '\n') rows++;
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("name", t.name() + ".tsv.gz");
                e.put("table", t.name());
                e.put("rows", rows);
                e.put("sha256_tsv", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text)));
                files.add(e);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("version", d.version());
            m.put("profile", "full");
            m.put("scale", "1.0");
            Path period = src.resolve("period.json");
            m.put("period", Files.isRegularFile(period) ? Json.parse(Files.readString(period, StandardCharsets.UTF_8))
                    : Map.of("now", "2027-09-01T00:00:00Z"));
            if (d.code().equals("sup")) m.put("inputs", List.of(Map.of("input", "store_customers", "rows", storeCustomers)));
            m.put("files", files);
            Files.writeString(dst.resolve("manifest.json"), Json.write(m), StandardCharsets.UTF_8);
            for (String x : List.of("schema-tables.sql", "schema-constraints.sql", "load-postgres.psql", "LICENSE")) {
                Files.writeString(dst.resolve(x), "-- " + d.version() + "\n", StandardCharsets.UTF_8);
            }
        }
    }

    static List<String> lines(Path f) throws IOException {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(f.toString().endsWith(".gz")
                ? new GZIPInputStream(Files.newInputStream(f)) : Files.newInputStream(f), StandardCharsets.UTF_8))) {
            for (String l = r.readLine(); l != null; l = r.readLine()) out.add(l);
        }
        return out;
    }

    @Test
    @SuppressWarnings("unchecked")
    void slicesTheMiniWorld(@TempDir Path tmp) throws Exception {
        Path mini = mini();
        assumeTrue(Files.isDirectory(mini), "нет мини-мира " + mini);
        List<Dataset> datasets = Main.datasets();
        Map<String, Dataset> byCode = new LinkedHashMap<>();
        for (Dataset d : datasets) {
            assumeTrue(Files.isRegularFile(SliceCli.root().resolve(d.code()).resolve(RoleFile.NAME)), "нет ролей " + d.code());
            byCode.put(d.code(), d);
        }
        Path full = tmp.resolve("full"), state = tmp.resolve("state"), out = tmp.resolve("out");
        materialize(mini, full, datasets);
        Set<String> active = new LinkedHashSet<>(byCode.keySet());
        active.remove("hld");
        Plan plan = SliceCli.plan(byCode, SliceCli.root(), SliceCli.root().resolve("world").resolve("links.csv").toString(), active);
        SliceRun run = new SliceRun(plan, SliceProfile.ALL, state, full + "/{code}", s -> { });
        run.copyTruth(full.resolve("sup"));
        for (String c : plan.visitOrder()) SliceCli.visit(run, c);
        List<String> rev = new ArrayList<>(plan.order);
        java.util.Collections.reverse(rev);
        for (String c : rev) if (active.contains(c) && run.needsRevisit(c)) SliceCli.revisit(run, c);
        for (String c : plan.order) if (active.contains(c)) SliceCli.assemble(run, c, out);
        boolean ok = SliceCli.report(run, out);
        for (SliceProfile p : SliceProfile.ALL) {
            Map<String, Object> doc = (Map<String, Object>) Json.parse(Files.readString(out.resolve(p.name()).resolve("slice.json"), StandardCharsets.UTF_8));
            assertEquals(Boolean.TRUE, doc.get("ok"), p.name() + ": " + doc.get("checks"));
            // зёрна — как у мини-мира (его жребий — тот же RandomStreams)
            Path exp = mini.resolve("expected").resolve(p.name());
            Set<String> want = new LinkedHashSet<>(), got = new LinkedHashSet<>();
            for (String l : lines(exp.resolve("slice_persons.tsv")).subList(1, lines(exp.resolve("slice_persons.tsv")).size())) {
                if (l.endsWith("\tseed")) want.add(l);
            }
            for (String l : lines(out.resolve(p.name()).resolve("slice").resolve("slice_persons.tsv.gz"))) if (l.endsWith("\tseed")) got.add(l);
            assertEquals(want, got, p.name() + ": зёрна");
            Set<String> wantRec = new LinkedHashSet<>(), gotRec = new LinkedHashSet<>();
            for (String l : lines(exp.resolve("slice_records.tsv"))) if (l.endsWith("\tseed")) wantRec.add(l);
            for (String l : lines(out.resolve(p.name()).resolve("slice").resolve("slice_records.tsv.gz"))) if (l.endsWith("\tseed")) gotRec.add(l);
            assertTrue(gotRec.containsAll(wantRec), p.name() + ": записи зёрен — нет " + diff(wantRec, gotRec));
            // эталон среза мини-мира: строк и sha256_tsv каждой таблицы (SLICE_MINI_WRITE=1 — записать заново)
            List<String> tables = new ArrayList<>();
            Map<String, Object> ds = (Map<String, Object>) doc.get("datasets");
            for (Map.Entry<String, Object> e : ds.entrySet()) {
                Map<String, Object> tt = (Map<String, Object>) ((Map<String, Object>) e.getValue()).get("tables");
                for (Map.Entry<String, Object> t : tt.entrySet()) {
                    Map<String, Object> v = (Map<String, Object>) t.getValue();
                    tables.add(e.getKey() + "\t" + t.getKey() + "\t" + v.get("rows") + "\t" + v.get("sha256_tsv"));
                }
            }
            Path ref = exp.resolve("tables.txt");
            if (System.getenv("SLICE_MINI_WRITE") != null) {
                Files.writeString(ref, String.join("\n", tables) + "\n", StandardCharsets.UTF_8);
            } else if (Files.isRegularFile(ref)) {
                assertEquals(lines(ref), tables, p.name() + ": таблицы среза мини-мира — не как эталон " + ref);
            }
        }
        assertTrue(ok, "самопроверки среза");
    }

    private static Set<String> diff(Set<String> a, Set<String> b) {
        Set<String> d = new LinkedHashSet<>(a);
        d.removeAll(b);
        return d;
    }
}
