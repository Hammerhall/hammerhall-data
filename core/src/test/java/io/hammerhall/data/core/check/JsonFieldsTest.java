package io.hammerhall.data.core.check;

import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.core.io.RowFormat;
import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.schema.Table;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Тип поля JSON: запись строки, описание схемы, выгрузки (DDL, загрузчик, Mermaid, поля) и самопроверка по тексту файла. */
class JsonFieldsTest {
    static Schema schema() {
        return new Schema("t", "t-data-v1").group("g", "Группа")
                .add(Table.of("hooks", "g", "Вебхуки").title("Вебхуки")
                        .col("id", ColType.INT, "Доставка")
                        .col("body", ColType.JSON, "Тело")
                        .col("extra", ColType.JSON, "Ещё").nullable()
                        .pk("id"));
    }

    static Table hooks() {
        return schema().table("hooks");
    }

    @Test
    void rowFormatWritesCompactJson() {
        Table t = hooks();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "payment.succeeded");
        body.put("amount", 129000L);
        StringBuilder sb = new StringBuilder();
        RowFormat.append(sb, t, t.column("body"), body);
        assertEquals("{\"type\":\"payment.succeeded\",\"amount\":129000}", sb.toString());
        sb.setLength(0);
        RowFormat.append(sb, t, t.column("body"), "[1,{\"a\":null}]");
        assertEquals("[1,{\"a\":null}]", sb.toString(), "готовый компактный текст — как есть");
        sb.setLength(0);
        RowFormat.append(sb, t, t.column("extra"), null);
        assertEquals("", sb.toString(), "NULL — пустое поле");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> RowFormat.append(new StringBuilder(), t, t.column("body"), "{\"a\": 1}"));
        assertTrue(e.getMessage().startsWith("hooks.body: "), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> RowFormat.append(new StringBuilder(), t, t.column("body"), Map.of("a", "x\ty")));
        assertThrows(IllegalArgumentException.class, () -> RowFormat.append(new StringBuilder(), t, t.column("body"), 5L));
        assertThrows(IllegalArgumentException.class, () -> RowFormat.append(new StringBuilder(), t, t.column("body"), null));
    }

    @Test
    void schemaKeepsJsonOutOfKeys() {
        assertEquals(List.of(), schema().validate());
        Schema bad = new Schema("t", "t-data-v1").group("g", "Группа")
                .add(Table.of("a", "g", "А").title("А")
                        .col("id", ColType.INT, "Ид")
                        .col("doc", ColType.JSON, "Документ").values("x")
                        .col("doc2", ColType.JSON, "Документ")
                        .pk("doc2").unique("doc").index("doc").orderBy("id", "doc"));
        List<String> errors = bad.validate();
        for (String want : List.of("a.doc: поле JSON не бывает перечислением", "a.doc2: поле JSON — в ключ",
                "a.doc: поле JSON — в порядок строк", "a.doc: поле JSON — в уникальность [doc]",
                "a.doc: поле JSON — в индекс [doc]")) {
            assertTrue(errors.contains(want), want + " — " + errors);
        }
    }

    @Test
    void exportsKnowJsonb() {
        Schema s = schema();
        String ddl = SchemaExport.tablesSql(s);
        assertTrue(ddl.contains("    body  jsonb NOT NULL,\n") && ddl.contains("    extra jsonb\n"), ddl);
        assertTrue(ddl.contains("-- Сырые нагрузки — jsonb;"), "строка о JSON в шапке — только у схем с JSON");
        String loader = SchemaExport.loaderPsql(s, List.of("hooks"));
        assertTrue(loader.contains("CREATE TEMP TABLE _load_hooks (id integer, body jsonb, extra jsonb);"), loader);
        assertTrue(loader.contains("WITH (FORMAT text, HEADER true, NULL '')"), loader);
        assertTrue(SchemaExport.mermaid(s).contains("        json body \"Тело\"\n"));
        assertTrue(SchemaExport.fieldsMarkdown(s).contains("| `body` | json |  | Тело | генератор |"));
        Schema plain = new Schema("t", "t-data-v1").group("g", "Группа")
                .add(Table.of("a", "g", "А").title("А").col("id", ColType.INT, "Ид").pk("id"));
        assertFalse(SchemaExport.tablesSql(plain).contains("jsonb"), "у схемы без JSON шапка DDL — прежняя");
        assertEquals(null, Aggregates.scaleOf(hooks().column("body")));
    }

    @Test
    void selfCheckReadsTheFile(@TempDir Path dir) throws IOException {
        Schema s = schema();
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("hooks.tsv.gz"), 6)) {
            f.line("id\tbody\textra");
            f.line("1\t{\"a\":1}\t");
            f.line("2\t[\"ёж\",true]\t{\"b\":{\"c\":[]}}");
        }
        CheckReport ok = new CheckReport();
        JsonFields.check(dir, s, List.of("hooks"), ok);
        assertTrue(ok.allOk(), ok.render());
        assertTrue(ok.render().contains("JSON hooks: разбор и запись обратно — те же байты — значений 3 в полях body, extra, строк 2"),
                ok.render());

        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("hooks.tsv.gz"), 6)) {
            f.line("id\tbody\textra");
            f.line("1\t{\"a\": 1}\t");
            f.line("2\t{\"a\":1,\"a\":2}\t\"строка\"");
            f.line("3\t{\"a\":\"x\\u0041\"}\t");
            f.line("4\t{}");
        }
        JsonFields.Stats st = JsonFields.file(dir.resolve("hooks.tsv.gz"), s.table("hooks"));
        assertEquals(4, st.rows());
        assertEquals(4, st.values());
        assertEquals(5, st.bad(), st.examples().toString());
        CheckReport bad = new CheckReport();
        JsonFields.check(dir, s, List.of("hooks"), bad);
        assertFalse(bad.allOk());
        assertTrue(bad.render().contains("строка 1, body: JSON поля не в компактной записи"), bad.render());
        assertTrue(bad.render().contains("строка 4: полей 2, а в описании 3"), bad.render());
    }
}
