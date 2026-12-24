package io.hammerhall.data.auc.slice;

import io.hammerhall.data.auc.AucDataset;
import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Role;
import io.hammerhall.data.core.slice.RoleFile;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceCli;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.world.WorldSlice;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Роли среза «Дома Одина» и правило outbox — на поддельных строках. */
class AucSliceRulesTest {
    static final Schema SCHEMA = new AucDataset().schema();

    @Test
    void rolesFileCoversSchemaAndRulesExist() throws Exception {
        RoleFile.Roles roles = RoleFile.read("auc", repo("auc/slice-roles.csv"));
        List<String> errors = RoleFile.validate(roles, c -> {
            if (!c.equals("auc")) throw new IllegalArgumentException("нет набора " + c);
            return SCHEMA;
        }, List.of("auc"), new SliceRules().rules().keySet());
        assertEquals(List.of(), errors);
        assertEquals(SCHEMA.tables().size(), roles.tables().size());
        assertEquals("id", roles.of("clients").root().toString());
        assertEquals(Role.PAIR, roles.of("bids").role());
        assertEquals(2, roles.of("bids").sides().size());
        assertEquals(Role.TOUCHED, roles.of("revinfo").role());
        assertEquals("Visits", roles.of("sessions").rule());
        assertEquals("VisitEvents", roles.of("session_events").rule());
    }

    /** Визиты full (поля sessions по порядку схемы): id, client_id, device_key, device, source, city_id, начало, конец. */
    static final List<String> SESSIONS = List.of(
            "1\t7\taaaaaaaaaaaaaaaa\tapp\tdirect\t1\t1819000000\t1819000100",     // зерно 7, устройство a
            "2\t\taaaaaaaaaaaaaaaa\tapp\tdirect\t1\t1819000200\t1819000300",      // без входа на устройстве зерна
            "3\t8\tbbbbbbbbbbbbbbbb\tdesktop\tdirect\t1\t1819000000\t1819000100", // чужой клиент 8, устройство b
            "4\t\tbbbbbbbbbbbbbbbb\tdesktop\tdirect\t1\t1819000200\t1819000300",  // без входа на устройстве чужого
            "5\t9\tcccccccccccccccc\tdesktop\tdirect\t1\t1819000000\t1819000100", // общее устройство c: 9 и зерно 7
            "6\t7\tcccccccccccccccc\tdesktop\tdirect\t1\t1819000000\t1819000100",
            "7\t\tcccccccccccccccc\tdesktop\tdirect\t1\t1819000200\t1819000300");

    @Test
    void visitsOnClientDevicesFollowClients() {
        Map<String, List<String>> full = Map.of("sessions", SESSIONS);
        SliceRule r = new SliceRules().rules().get("Visits");
        r.bind(context(SCHEMA.table("sessions"), Map.of("clients", Set.of(7L)), full, 0.5));
        assertTrue(r.keep(row(SESSIONS.get(0))));
        assertTrue(r.keep(row(SESSIONS.get(1))), "без входа на устройстве зерна — своё");
        assertFalse(r.keep(row(SESSIONS.get(2))));
        assertFalse(r.keep(row(SESSIONS.get(3))), "без входа на устройстве чужого клиента — не жребием");
        assertTrue(r.keep(row(SESSIONS.get(6))), "общее устройство — хоть один клиент зерно");
        // устройство без клиентов — анонимный посетитель: жребий slice.auc.visitors по тексту device_key
        int kept = 0;
        for (int i = 0; i < 400; i++) {
            String hex = String.format("%016x", 0x1000_0000_0000L + i * 7919L);
            boolean got = r.keep(row("10\t\t" + hex + "\tapp\tdirect\t1\t1819000200\t1819000300"));
            assertEquals(WorldSlice.drawOwn(SliceRules.VISITORS, WorldSlice.SEED, hex) < 0.5, got, hex);
            if (got) kept++;
        }
        assertTrue(kept > 150 && kept < 250, "доля посетителей ≈ s: " + kept);
    }

    @Test
    void anonymousViewsDoNotTouchLots() {
        List<String> sessions = List.of(SESSIONS.get(0), SESSIONS.get(1),
                "8\t\tdddddddddddddddd\tapp\tdirect\t1\t1819000200\t1819000300");   // анонимный посетитель
        SliceRule r = new SliceRules().rules().get("VisitEvents");
        r.bind(context(SCHEMA.table("session_events"), Map.of("sessions", Set.of(1L, 2L, 8L)),
                Map.of("sessions", sessions), 0.005));
        // поля: session_id, seq, at, kind, sale_id, lot_id, query, results, page, bid_id, bid_order_id
        assertTrue(r.keep(row("1\t1\t1819000000\tlot_view\t5\t200\t\t\t\t\t")), "визит зерна — лот касанием");
        assertTrue(r.keep(row("2\t1\t1819000200\tlot_view\t5\t200\t\t\t\t\t")), "без входа на устройстве зерна — как зерно");
        // аноним с лотом — отложен: ядро возьмёт после замыкания, если лот в срезе (if_kept = lot_id>lots)
        assertFalse(r.keep(row("8\t1\t1819000200\tlot_view\t5\t100\t\t\t\t\t")), "аноним с лотом — не сразу");
        assertTrue(r.deferred(row("8\t1\t1819000200\tlot_view\t5\t100\t\t\t\t\t")), "аноним с лотом — отложен");
        assertTrue(r.keep(row("8\t3\t1819000202\tcatalogue_page\t5\t\t\t\t2\t\t")));
        assertFalse(r.deferred(row("8\t3\t1819000202\tcatalogue_page\t5\t\t\t\t2\t\t")));
        assertFalse(r.keep(row("3\t1\t1819000000\tlot_view\t5\t100\t\t\t\t\t")), "визит не свой");
        assertFalse(r.deferred(row("3\t1\t1819000000\tlot_view\t5\t100\t\t\t\t\t")), "визит не свой — не отложен");
        assertFalse(r.deferred(row("1\t1\t1819000000\tlot_view\t5\t200\t\t\t\t\t")), "визит зерна — сразу");
    }

    @Test
    void outboxFollowsAggregate() {
        Table t = SCHEMA.table("outbox_events");
        Map<String, Set<Long>> own = Map.of("lots", Set.of(1L), "bids", Set.of(2L), "invoices", Set.of(3L), "payments", Set.of(4L));
        SliceRule r = new SliceRules().rules().get("Outbox");
        r.bind(context(t, own, Map.of(), 0.005));
        String head = "outbox.event.";
        String tail = "\t{}\t1819000000\t0\t1819000001\t0";
        assertTrue(r.keep(row(head + "lot\t0\t10\tu-1\tlot\t1\tLotOpened" + tail)));
        assertFalse(r.keep(row(head + "lot\t0\t11\tu-2\tlot\t2\tLotOpened" + tail)));
        assertTrue(r.keep(row(head + "bid\t0\t12\tu-3\tbid\t2\tBidPlaced" + tail)));
        assertTrue(r.keep(row(head + "invoice\t0\t13\tu-4\tinvoice\t3\tInvoiceIssued" + tail)));
        assertTrue(r.keep(row(head + "payment\t0\t14\tu-5\tpayment\t4\tPaymentReceived" + tail)));
        assertFalse(r.keep(row(head + "payment\t0\t15\tu-6\tpayment\t3\tPaymentReceived" + tail)));
        assertThrows(IllegalArgumentException.class, () -> r.keep(row(head + "client\t0\t16\tu-7\tclient\t1\tX" + tail)));
    }

    /** Файл репозитория: от корня {@code -Ddata.root} (срез) или вверх от текущей папки (сборка набора). */
    static Path repo(String path) {
        Path r = SliceCli.root().resolve(path);
        for (Path c = Path.of("").toAbsolutePath(); !Files.exists(r) && c != null; c = c.getParent()) r = c.resolve(path);
        return Files.exists(r) ? r : SliceCli.root().resolve(path);
    }

    static Row row(String tsv) {
        String[] f = tsv.split("\t", -1);
        return new Row() {
            @Override
            public boolean isNull(int col) {
                return f[col].isEmpty();
            }

            @Override
            public String text(int col) {
                return f[col].isEmpty() ? null : f[col];
            }

            @Override
            public long asLong(int col) {
                return Long.parseLong(f[col]);
            }

            @Override
            public long ordinal() {
                return 0;
            }
        };
    }

    /** Подготовка правила: «свои» ключи, строки full своих таблиц для просмотра (поля — по схеме), доля. */
    static RuleContext context(Table t, Map<String, Set<Long>> own, Map<String, List<String>> full, double share) {
        return new RuleContext() {
            @Override
            public String code() {
                return "auc";
            }

            @Override
            public Table table() {
                return t;
            }

            @Override
            public int col(String name) {
                List<Column> c = t.columns();
                for (int i = 0; i < c.size(); i++) if (c.get(i).name().equals(name)) return i;
                throw new IllegalArgumentException("нет поля " + name);
            }

            @Override
            public OwnKeys own(String target) {
                Set<Long> s = own.getOrDefault(target, Set.of());
                return new OwnKeys() {
                    @Override
                    public boolean contains(long key) {
                        return s.contains(key);
                    }

                    @Override
                    public boolean containsText(String... fields) {
                        return s.contains(Long.parseLong(fields[0]));
                    }
                };
            }

            @Override
            public Draw draw(String stream, long seed) {
                return new Draw() {
                    @Override
                    public boolean pick(long key) {
                        return WorldSlice.pickOwn(stream, seed, key, share);
                    }

                    @Override
                    public boolean pick(String key) {
                        return WorldSlice.drawOwn(stream, seed, key) < share;
                    }
                };
            }

            @Override
            public void scan(String table, List<String> columns, java.util.function.Consumer<String[]> row) {
                Table st = SCHEMA.table(table);
                for (String line : full.getOrDefault(table, List.of())) {
                    String[] f = line.split("\t", -1), v = new String[columns.size()];
                    for (int i = 0; i < v.length; i++) {
                        String x = f[st.indexOf(columns.get(i))];
                        v[i] = x.isEmpty() ? null : x;
                    }
                    row.accept(v);
                }
            }

            @Override
            public Map<String, String> lookup(String table, String keyCol, String valueCol) {
                throw new UnsupportedOperationException();
            }

            @Override
            public double share() {
                return share;
            }

            @Override
            public Instant now() {
                return Instant.parse("2027-09-01T00:00:00Z");
            }
        };
    }
}
