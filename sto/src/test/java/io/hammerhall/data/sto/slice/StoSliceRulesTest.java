package io.hammerhall.data.sto.slice;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.slice.Role;
import io.hammerhall.data.core.slice.RoleFile;
import io.hammerhall.data.core.slice.SliceCli;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.slice.TableRole;
import io.hammerhall.data.core.world.Productions;
import io.hammerhall.data.core.world.WorldSlice;
import io.hammerhall.data.sto.StoDataset;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Роли среза «Кременъ» и правила кода — на поддельных строках таблиц набора. */
class StoSliceRulesTest {
    static final Schema SCHEMA = new StoDataset().schema();
    static final Instant NOW = Instant.parse("2027-09-01T00:00:00Z");

    static SliceRule bind(String rule, String table, Map<String, Set<Long>> own, double share) {
        SliceRule r = new SliceRules().rules().get(rule);
        r.bind(new FakeSlice.Context(SCHEMA.table(table), own, share, NOW));
        return r;
    }

    /** Файл репозитория: от корня {@code -Ddata.root} (срез) или вверх от текущей папки (сборка набора). */
    static Path repo(String path) {
        Path r = SliceCli.root().resolve(path);
        for (Path c = Path.of("").toAbsolutePath(); !Files.exists(r) && c != null; c = c.getParent()) r = c.resolve(path);
        return Files.exists(r) ? r : SliceCli.root().resolve(path);
    }

    @Test
    void rolesFileCoversSchemaAndRulesExist() throws Exception {
        RoleFile.Roles roles = RoleFile.read("sto", repo("sto/slice-roles.csv"));
        List<String> errors = RoleFile.validate(roles, c -> {
            if (!c.equals("sto")) throw new IllegalArgumentException("нет набора " + c);
            return SCHEMA;
        }, List.of("sto"), new SliceRules().rules().keySet());
        assertEquals(List.of(), errors);
        assertEquals(SCHEMA.tables().size(), roles.tables().size());
        assertEquals(Role.ROOT, roles.of("customers").role());
        assertEquals("id=person", roles.of("customers").root().toString());
        assertEquals("Sessions", roles.of("sessions").rule());
        assertEquals("StockMovements", roles.of("stock_movements").rule());
        assertEquals("CdcEvents", roles.of("cdc_events").rule());
        // покупатель группы — «свой» всегда: hld --slice без его заказов не собирается
        assertEquals(List.of(new TableRole.Also("company_name", Productions.COMPANY)), roles.of("customers").also());
    }

    @Test
    void generatorSeedIsReleaseSeed() throws Exception {
        String full = Files.readString(repo("sto/expected/sto-data-v1-full.json"), StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("\"seed\"\\s*:\\s*(\\d+)").matcher(full);
        assertTrue(m.find());
        assertEquals(Long.parseLong(m.group(1)), new StoDataset().defaultSeed());
    }

    @Test
    void anonymousSessionVisitorIsSearchVisitor() {
        // sto-data-v1 small: сессии 2, 11, 25 без входа — их запросы поиска несут эти visitor_id
        long seed = new StoDataset().defaultSeed();
        assertEquals(1190129996371105L, SliceRules.sessionVisitor(seed, 2));
        assertEquals(6311077227752976L, SliceRules.sessionVisitor(seed, 11));
        assertEquals(5324434401258503L, SliceRules.sessionVisitor(seed, 25));
    }

    @Test
    void sessions() {
        SliceRule r = bind("Sessions", "sessions", Map.of("customers", Set.of(7L)), 0.5);
        assertTrue(r.keep(FakeSlice.row("5\t7\t1759285074\t1759285287\tapp\tpush\t")));
        assertFalse(r.keep(FakeSlice.row("6\t8\t1759285074\t1759285287\tapp\tpush\t")));
        long seed = new StoDataset().defaultSeed();
        int kept = 0;
        for (long id = 1; id <= 400; id++) {
            boolean want = WorldSlice.pickOwn(SliceRules.VISITORS, WorldSlice.SEED, SliceRules.sessionVisitor(seed, id), 0.5);
            boolean got = r.keep(FakeSlice.row(id + "\t\t1759291632\t1759291681\tmobile_web\tads\t91"));
            assertEquals(want, got, "сессия " + id);
            if (got) kept++;
        }
        assertTrue(kept > 150 && kept < 250, "доля посетителей ≈ s: " + kept);
    }

    @Test
    void stockMovements() {
        SliceRule r = bind("StockMovements", "stock_movements",
                Map.of("orders", Set.of(10L), "returns", Set.of(20L), "shipments", Set.of(30L)), 0.005);
        long old = NOW.getEpochSecond() - 200L * 86_400, inWin = NOW.getEpochSecond() - 91L * 86_400;
        long edge = NOW.getEpochSecond() - 92L * 86_400;
        // по документу покупателя — за владельцем, в любой момент
        assertTrue(r.keep(FakeSlice.row("1\t" + old + "\t1\t1\t716\t1\tpick\t-1\torder\t10")));
        assertFalse(r.keep(FakeSlice.row("2\t" + inWin + "\t1\t1\t716\t1\tpick\t-1\torder\t11")));
        assertTrue(r.keep(FakeSlice.row("3\t" + old + "\t1\t1\t716\t1\tcustomer_return\t1\treturn\t20")));
        assertTrue(r.keep(FakeSlice.row("4\t" + old + "\t1\t1\t716\t1\tship\t-1\tshipment\t30")));
        // прочие — окном 92 суток до «сейчас» (конец не включён)
        assertTrue(r.keep(FakeSlice.row("5\t" + inWin + "\t1\t1\t716\t1\treceipt\t1\tpurchase_order\t1")));
        assertTrue(r.keep(FakeSlice.row("6\t" + edge + "\t1\t1\t716\t1\ttransfer_out\t-1\ttransfer\t9")));
        assertFalse(r.keep(FakeSlice.row("7\t" + (edge - 1) + "\t1\t1\t716\t1\tinventory\t1\tinventory\t9")));
        assertFalse(r.keep(FakeSlice.row("8\t" + NOW.getEpochSecond() + "\t1\t\t716\t1\tmove\t1\t\t")));
        assertTrue(r.keep(FakeSlice.row("9\t" + inWin + "\t1\t\t716\t1\tmove\t1\t\t")));
    }

    @Test
    void cdcEvents() {
        SliceRule r = bind("CdcEvents", "cdc_events",
                Map.of("orders", Set.of(42679L), "payments", Set.of(5L), "shipments", Set.of(6L)), 0.005);
        String tail = "\t0\t27384859\tr\t";
        assertTrue(r.keep(FakeSlice.row("kremen.public.orders" + tail + "{\"id\":42679}\t\t{}\t{}\t\t1\t1\t1\t0\t1\t0")));
        assertFalse(r.keep(FakeSlice.row("kremen.public.orders" + tail + "{\"id\":5}\t\t{}\t{}\t\t1\t1\t1\t0\t1\t0")));
        assertTrue(r.keep(FakeSlice.row("kremen.public.payments" + tail + "{\"id\":5}\t\t{}\t{}\t\t1\t1\t1\t0\t1\t0")));
        assertTrue(r.keep(FakeSlice.row("kremen.public.shipments" + tail + "{\"id\":6}\t\t{}\t{}\t\t1\t1\t1\t0\t1\t0")));
        assertThrows(IllegalArgumentException.class,
                () -> r.keep(FakeSlice.row("kremen.public.returns" + tail + "{\"id\":6}\t\t{}\t{}\t\t1\t1\t1\t0\t1\t0")));
        assertThrows(IllegalArgumentException.class, () -> SliceRules.CdcEvents.keyId("{\"order_id\":6}"));
    }
}
