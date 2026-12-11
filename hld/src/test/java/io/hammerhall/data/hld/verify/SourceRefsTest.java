package io.hammerhall.data.hld.verify;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.hld.model.Src;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Источник строки — тройка (набор, таблица, id): форма проверяется сразу, ключ — по входу в конце сборки. */
class SourceRefsTest {
    static void tsv(Path f, String... lines) throws IOException {
        Files.createDirectories(f.getParent());
        try (OutputStream o = new GZIPOutputStream(Files.newOutputStream(f))) {
            for (String l : lines) o.write((l + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    private static Config config(Map<String, Path> inputs) {
        return new Config(1, Profile.parse("small"), Period.common(Period.MOSCOW), Path.of("out"), inputs, 6, List.of(),
                "hld-data-v1", "hld-gen test");
    }

    private static CheckReport.Result result(CheckReport r, String prefix) {
        return r.results().stream().filter(x -> x.name().startsWith(prefix)).findFirst().orElseThrow();
    }

    @Test
    void keyIsPlainId() {
        assertEquals(42, SourceRefs.parseId("42"));
        assertEquals(0, SourceRefs.parseId("0"));
        assertEquals(-1, SourceRefs.parseId("042"));
        assertEquals(-1, SourceRefs.parseId("42:refund"));
        assertEquals(-1, SourceRefs.parseId("orders:42"));
        assertEquals(-1, SourceRefs.parseId("2025-10-01"));
        assertEquals(-1, SourceRefs.parseId("99999999999"));
    }

    @Test
    void srcNeedsReleaseAndTable() {
        assertThrows(IllegalArgumentException.class, () -> new Src("sto", "orders", "1"));
        assertThrows(IllegalArgumentException.class, () -> new Src("sto-data-v1", null, "1"));
        assertEquals("sto_orders", Src.of("sto-data-v1", "orders", 7).input());
    }

    @Test
    void everyKeyResolvesInInput(@TempDir Path dir) throws IOException {
        Path orders = dir.resolve("orders.tsv.gz");
        tsv(orders, "id\tcustomer_id", "1\t10", "2\t11", "3\t12");
        SourceRefs s = new SourceRefs();
        s.add("gl_lines", Src.of("sto-data-v1", "orders", 1), false);
        s.add("documents", "sto-data-v1", "orders", "2", false);
        s.addDocument("sto-data-v1", "orders", null, 17);
        CheckReport ok = new CheckReport();
        s.check(config(Map.of("sto_orders", orders)), ok);
        assertTrue(ok.allOk(), ok.render());

        s.add("gl_lines", Src.of("sto-data-v1", "orders", 5), false);
        CheckReport bad = new CheckReport();
        s.check(config(Map.of("sto_orders", orders)), bad);
        CheckReport.Result r = result(bad, "каждый источник");
        assertFalse(r.ok());
        assertTrue(r.detail().contains("sto-data-v1 orders 5"), r.detail());
    }

    @Test
    void shapeViolations(@TempDir Path dir) throws IOException {
        Path orders = dir.resolve("orders.tsv.gz");
        tsv(orders, "id", "1");
        SourceRefs s = new SourceRefs();
        s.add("timesheets", Src.table("sto-data-v1", "shipments"), true); // день курьера — можно без ключа
        s.add("org_units", "sto-data-v1 warehouses:7", null, null, false); // набор, таблица и ключ одной строкой
        s.add("gl_lines", null, null, "payments:5", false); // ключ без набора
        s.add("employees", Src.table("auc-data-v1", "staff"), false); // без ключа там, где нельзя
        s.add("documents", "bnk-data-v1", "account_entries", "2025-10-01", false); // ключ — дата
        s.addDocument("sto-data-v1", "orders", "3", 5); // сводный с ключом
        CheckReport r = new CheckReport();
        s.check(config(Map.of("sto_orders", orders)), r);
        CheckReport.Result shape = result(r, "источник строки");
        assertFalse(shape.ok());
        assertTrue(shape.detail().startsWith("5 нарушений"), shape.detail());
    }

    @Test
    void unknownSourceTableFails(@TempDir Path dir) throws IOException {
        SourceRefs s = new SourceRefs();
        s.add("documents", "bnk-data-v1", "acquiring", "1", false);
        CheckReport r = new CheckReport();
        s.check(config(Map.of()), r);
        assertFalse(result(r, "каждый источник").ok());
    }
}
