package io.hammerhall.data.hld.slice;

import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.hld.HldSlice;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Src;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Самопроверка книги среза снаружи генератора — на поддельном выходе: оборотка и таблицы вне среза = ожиданиям,
 * поле slice = папке ключей, ключи документов, проводок и доставок — строки папки.
 */
class HldSliceCheckTest {
    private static final String LOG_OK = """
              OK   срез: документ «по одному» (и доставка курьера) ⇔ строка источника в срезе — ключей среза 3, дошли до книги 2, по одному — 2; прочее — сводными
              OK   срез: каждый ключ на таблицу среза (документы, проводки, доставки) — строка среза — разных ключей 2 — все в срезе
              OK   оборотка (юрлицо × счёт × месяц) по проводкам = по событиям источников (профиль не меняет книгу) — sha256 ab, строк 7
              проверок: 210, все пройдены
            """;

    private static void tsv(Path f, String... lines) throws IOException {
        Files.createDirectories(f.getParent());
        try (OutputStream o = new GZIPOutputStream(Files.newOutputStream(f))) {
            for (String l : lines) o.write((l + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    private static Map<String, Object> file(Path f, String table) throws IOException {
        Tsv.Digest d = Tsv.digest(f);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("table", table);
        m.put("rows", d.rows());
        m.put("sha256_tsv", d.sha256Tsv());
        return m;
    }

    private static Map<String, Object> book(long rows, String sha) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("trial_balance_rows", rows);
        b.put("trial_balance_sha256", sha);
        return b;
    }

    /** Папка ключей: заказы 2 и 5, платёж 7, отгрузка 9; прочие — пустые. */
    private static Path keys(Path dir) throws IOException {
        for (Src t : HldSlice.TABLES) tsv(HldSlice.file(dir, t), "id\tx");
        tsv(HldSlice.file(dir, Src.table("sto-data-v1", "orders")), "id\tcustomer_id", "2\t1", "5\t1");
        tsv(HldSlice.file(dir, Src.table("sto-data-v1", "payments")), "id\torder_id", "7\t2");
        tsv(HldSlice.file(dir, Src.table("sto-data-v1", "shipments")), "id\torder_id", "9\t2");
        return dir;
    }

    /** Выход и ожидания: документ по заказу 2 и платежу 7, сводный — без ключа, проводка по товару, доставка 9. */
    private static Path[] world(Path root, String docKey, String expectedEntitiesLine) throws IOException {
        Path slice = keys(root.resolve("keys")), out = root.resolve("out"), full = root.resolve("full");
        tsv(out.resolve("entities.tsv.gz"), "id\tname", "1\tА");
        tsv(full.resolve("entities.tsv.gz"), "id\tname", expectedEntitiesLine);
        tsv(out.resolve("document_events.tsv.gz"), "id\tdocument_id", "1\t3");
        tsv(full.resolve("document_events.tsv.gz"), "id\tdocument_id", "1\t9");
        tsv(out.resolve("documents.tsv.gz"), "id\tdataset\tsource_table\tsource_key\tsummary_count",
                "1\tsto-data-v1\torders\t" + docKey + "\t", "2\tsto-data-v1\tpayments\t7\t", "3\tsto-data-v1\torders\t\t40");
        tsv(full.resolve("documents.tsv.gz"), "id\tdataset\tsource_table\tsource_key\tsummary_count", "1\tsto-data-v1\torders\t1\t");
        tsv(out.resolve("gl_lines.tsv.gz"), "id\tdataset\tsource_table\tsource_key",
                "1\tsto-data-v1\torders\t2", "2\tsto-data-v1\tproducts\t44", "3\t\t\t");
        tsv(out.resolve("courier_deliveries.tsv.gz"), "id\tshipment_id", "1\t9");
        Map<String, Object> man = new LinkedHashMap<>();
        man.put("profile", "small");
        List<Map<String, Object>> sl = new ArrayList<>();
        for (Src t : HldSlice.TABLES) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("dataset", t.dataset());
            e.putAll(file(HldSlice.file(slice, t), t.table()));
            sl.add(e);
        }
        man.put("slice", sl);
        man.put("book", book(7, "ab"));
        man.put("files", List.of(file(out.resolve("entities.tsv.gz"), "entities"), file(out.resolve("document_events.tsv.gz"), "document_events"),
                file(out.resolve("documents.tsv.gz"), "documents")));
        Files.writeString(out.resolve("manifest.json"), Json.write(man));
        Map<String, Object> exp = new LinkedHashMap<>();
        exp.put("manifest", Map.of("book", book(7, "ab")));
        exp.put("files", List.of(file(full.resolve("entities.tsv.gz"), "entities"), file(full.resolve("document_events.tsv.gz"), "document_events"),
                file(full.resolve("documents.tsv.gz"), "documents")));
        Path expected = root.resolve("expected.json");
        Files.writeString(expected, Json.write(exp));
        Path log = root.resolve("gen.log");
        Files.writeString(log, LOG_OK);
        return new Path[]{out, slice, expected, log};
    }

    @Test
    void sliceBookPasses(@TempDir Path dir) throws IOException {
        Path[] w = world(dir, "2", "1\tА");
        HldSliceCheck.Result r = HldSliceCheck.check(w[0], w[1], w[2], w[3]);
        assertTrue(r.ok(), String.join("\n", r.lines()));
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> cover = (Map<String, Map<String, Object>>) r.numbers().get("cover");
        // заказ 5 в срезе без документа — «не дошёл до книги»; доставка 9 — по одному
        assertEquals(1L, cover.get("sto.orders").get("individual"));
        assertEquals(1L, cover.get("sto.orders").get("not_in_book"));
        assertEquals(1L, cover.get("sto.shipments").get("individual"));
    }

    @Test
    void keyOutsideSliceFails(@TempDir Path dir) throws IOException {
        Path[] w = world(dir, "3", "1\tА");
        HldSliceCheck.Result r = HldSliceCheck.check(w[0], w[1], w[2], w[3]);
        assertFalse(r.ok());
        assertTrue(r.violations().stream().anyMatch(v -> v.contains("ключи вне среза: documents → sto-data-v1|orders 1")), r.violations().toString());
    }

    @Test
    void wholeTableMustEqualFull(@TempDir Path dir) throws IOException {
        Path[] w = world(dir, "2", "1\tБ");
        HldSliceCheck.Result r = HldSliceCheck.check(w[0], w[1], w[2], w[3]);
        assertFalse(r.ok());
        assertTrue(r.violations().stream().anyMatch(v -> v.startsWith("entities:")), r.violations().toString());
    }

    @Test
    void sliceFieldMustMatchKeyFiles(@TempDir Path dir) throws IOException {
        Path[] w = world(dir, "2", "1\tА");
        tsv(HldSlice.file(w[1], Src.table("gam-data-v1", "purchases")), "id\tx", "4\t1");
        HldSliceCheck.Result r = HldSliceCheck.check(w[0], w[1], w[2], w[3]);
        assertFalse(r.ok());
        assertTrue(r.violations().stream().anyMatch(v -> v.startsWith("manifest.slice gam/purchases")), r.violations().toString());
    }

    @Test
    void generatorFailureIsReported(@TempDir Path dir) throws IOException {
        Path[] w = world(dir, "2", "1\tА");
        Files.writeString(w[3], LOG_OK.replace("дошли до книги 2", "дошли до книги 3").replace("все пройдены", "провалено: 1"));
        HldSliceCheck.Result r = HldSliceCheck.check(w[0], w[1], w[2], w[3]);
        assertFalse(r.ok());
        assertEquals(2, r.violations().size(), r.violations().toString());
        Files.delete(w[0].resolve("manifest.json"));
        assertFalse(HldSliceCheck.check(w[0], w[1], w[2], w[3]).ok());
    }
}
