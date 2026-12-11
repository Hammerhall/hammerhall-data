package io.hammerhall.data.core.cdc;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.schema.Table;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Журнал изменений ядра: описание таблицы, образ строки по типам полей, проверка проигрыша на маленьком журнале. */
class CdcTest {
    static final Cdc.Connector C = new Cdc.Connector("shop", "shop", "2.7.4.Final");
    static final String TOPIC = C.topic("public", "items");

    static Schema schema() {
        return new Schema("t", "t-data-v1").group("g", "Группа")
                .add(Table.of("items", "g", "Строки").title("Строки")
                        .col("id", ColType.INT, "Строка")
                        .col("status", ColType.TEXT, "Статус")
                        .col("paid_at", ColType.MOMENT, "Оплачено").nullable()
                        .col("amount", ColType.MONEY, "Сумма")
                        .col("ok", ColType.BOOL, "Признак")
                        .pk("id"))
                .add(Cdc.table("g", "Журнал изменений"));
    }

    @Test
    void tableAndImage() {
        Schema s = schema();
        assertEquals(List.of(), s.validate());
        String cons = SchemaExport.constraintsSql(s);
        assertTrue(cons.contains("ALTER TABLE cdc_events ADD CONSTRAINT cdc_events_pkey PRIMARY KEY (topic, kafka_partition, kafka_offset);"));
        assertTrue(SchemaExport.tablesSql(s).contains("    after           jsonb,\n"));
        Table t = s.table("items");
        String[] row = {"7", "paid", "1817164800", "1290.50", "t"};
        assertEquals("{\"id\":7,\"status\":\"paid\",\"paid_at\":\"2027-08-02T00:00:00Z\",\"amount\":\"1290.50\",\"ok\":true}",
                Json.compact(Cdc.image(t, row)));
        assertEquals("{\"id\":7}", Json.compact(Cdc.key(t, row)));
        assertEquals("{\"id\":\"5:120\",\"total_order\":2,\"data_collection_order\":1}", Json.compact(Cdc.transaction(5, 120, 2, 1)));
        Map<String, Object> src = C.source("public", "items", 1817164800123L, 5, 100, "false", 90);
        assertEquals("{\"version\":\"2.7.4.Final\",\"connector\":\"postgresql\",\"name\":\"shop\",\"ts_ms\":1817164800123,"
                + "\"snapshot\":\"false\",\"db\":\"shop\",\"sequence\":[\"90\",\"100\"],\"schema\":\"public\",\"table\":\"items\","
                + "\"txId\":5,\"lsn\":100,\"xmin\":null}", Json.compact(src));
    }

    /** Строка журнала: тема, раздел, смещение, op, ключ, before, after, source, transaction, lsn, tx, момент, запись. */
    static String event(int off, String op, String[] before, String[] after, long lsn, long tx, long at, int total, String snap) {
        Table t = schema().table("items");
        String[] key = after != null ? after : before;
        String src = Json.compact(C.source("public", "items", at * 1000, tx, lsn, snap, lsn - 10));
        String txb = op.equals("r") ? "" : Json.compact(Cdc.transaction(tx, lsn + 5, total, total));
        return String.join("\t", TOPIC, "0", Integer.toString(off), op, Json.compact(Cdc.key(t, key)),
                before == null ? "" : Json.compact(Cdc.key(t, before)), after == null ? "" : Json.compact(Cdc.image(t, after)),
                src, txb, Long.toString(lsn), Long.toString(tx), Long.toString(at), "0", Long.toString(at + 1), "5");
    }

    static void write(Path dir, List<String> events, List<String[]> items) throws IOException {
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("cdc_events.tsv.gz"), 6)) {
            f.line(schema().table(Cdc.TABLE).header());
            for (String e : events) f.line(e);
        }
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("items.tsv.gz"), 6)) {
            f.line(schema().table("items").header());
            for (String[] r : items) f.line(String.join("\t", r));
        }
    }

    @Test
    void replayMatchesRelease(@TempDir Path dir) throws IOException {
        String[] a0 = {"1", "new", "", "10.00", "f"}, a1 = {"1", "paid", "1817164900", "10.00", "f"},
                b0 = {"2", "new", "", "5.00", "t"};
        List<String> ev = List.of(
                event(100, "r", null, a0, 1000, 1, 1817164800, 0, "last"),
                event(101, "c", null, b0, 1100, 2, 1817164850, 1, "false"),
                event(102, "u", a0, a1, 1200, 3, 1817164900, 1, "false"),
                event(103, "u", a0, a1, 1200, 3, 1817164900, 1, "false"));   // повтор после падения — тот же lsn
        write(dir, ev, List.of(a1, b0));
        CheckReport ok = new CheckReport();
        Cdc.Replay rp = Cdc.check(dir, schema(), Map.of(TOPIC, "items"), 1817164800, 1817165000, "t", ok);
        assertTrue(ok.allOk(), ok.render());
        assertEquals(2, rp.keys());
        assertTrue(rp.contains(TOPIC, "{\"id\":2}") && !rp.contains(TOPIC, "{\"id\":3}"));
        assertTrue(ok.render().contains("дублей 1"), ok.render());

        // итог проигрыша не как в выпуске; смещение с пропуском; дубль с другим содержимым
        String[] a2 = {"1", "paid", "1817164900", "11.00", "f"};
        write(dir, List.of(ev.get(0), ev.get(1), ev.get(2), event(105, "u", a0, a2, 1200, 3, 1817164900, 1, "false")),
                List.of(a1, b0));
        CheckReport bad = new CheckReport();
        Cdc.check(dir, schema(), Map.of(TOPIC, "items"), 1817164800, 1817165000, "t", bad);
        assertFalse(bad.allOk());
        String r = bad.render();
        assertTrue(r.contains("НЕТ  t: смещения раздела подряд") && r.contains("НЕТ  t: дубли (lsn + ключ) одинаковы"), r);
        assertFalse(r.contains("НЕТ  t: проигрыш"), "итог — событие с наибольшим lsn, оно сходится: " + r);

        write(dir, ev, List.of(a2, b0));
        CheckReport bad2 = new CheckReport();
        Cdc.check(dir, schema(), Map.of(TOPIC, "items"), 1817164800, 1817165000, "t", bad2);
        assertTrue(bad2.render().contains("НЕТ  t: проигрыш с отсевом дублей = выпущенные строки"), bad2.render());
    }
}
