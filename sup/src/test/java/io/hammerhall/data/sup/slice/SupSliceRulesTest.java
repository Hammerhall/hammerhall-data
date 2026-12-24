package io.hammerhall.data.sup.slice;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.RoleFile;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.world.WorldSlice;
import io.hammerhall.data.sup.SupSchema;
import io.hammerhall.data.sup.causes.RefKeys;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила среза «Фенсалира» на поддельных строках: заявки, события соседей, состояния операторов; файл ролей. */
class SupSliceRulesTest {
    static final Instant NOW = Instant.parse("2027-09-01T00:00:00Z");

    static SliceRule bound(SliceRule r, FakeSlice.Ctx ctx) {
        r.bind(ctx);
        return r;
    }

    // ---------------------------------------------------------------- заявки

    @Test
    void ticketOfOwnRecordOnly() {
        FakeSlice.Ctx ctx = new FakeSlice.Ctx("tickets", 0.005, NOW).own("mdm_records", "100000249", "900000003");
        SliceRule r = bound(new SupTickets(), ctx);
        Table t = ctx.table();
        assertTrue(r.keep(FakeSlice.row(t, "id=10", "requester_id=100000249", "type=question")));
        assertTrue(r.keep(FakeSlice.row(t, "id=11", "requester_id=900000003", "type=incident")), "профиль поддержки — тоже запись человека");
        assertFalse(r.keep(FakeSlice.row(t, "id=12", "requester_id=200000034", "type=question")));
        assertTrue(ctx.declared.contains("mdm_records"));
    }

    @Test
    void problemsWholeSpamByGeneratorDraw() {
        RandomStreams.Stream gen = new RandomStreams(0).stream("sup.desk.profile");
        for (double share : new double[]{0.005, 0.01, 0.02}) {
            FakeSlice.Ctx ctx = new FakeSlice.Ctx("tickets", share, NOW);
            SliceRule r = bound(new SupTickets(), ctx);
            Table t = ctx.table();
            assertTrue(r.keep(FakeSlice.row(t, "id=11788", "type=problem", "brand_code=hvergelmir")));
            int kept = 0;
            for (long id = 1; id <= 20_000; id++) {
                boolean k = r.keep(FakeSlice.row(t, "id=" + id, "type=question"));
                assertEquals(gen.unit(id - 1) < share, k, "спам: жребий генератора по номеру слота, заявка " + id);
                if (k) kept++;
            }
            assertTrue(Math.abs(kept - 20_000 * share) < 4 * Math.sqrt(20_000 * share), "доля спама " + kept + " при " + share);
        }
        // спам выпуска small (у него нет человека) — в срезе доли 1 % весь
        FakeSlice.Ctx ctx = new FakeSlice.Ctx("tickets", 0.01, NOW);
        SliceRule r = bound(new SupTickets(), ctx);
        for (long id : new long[]{31, 621, 5883, 16517}) assertTrue(r.keep(FakeSlice.row(ctx.table(), "id=" + id, "type=question")), "спам small " + id);
    }

    @Test
    void spamNested() {
        FakeSlice.Ctx a = new FakeSlice.Ctx("tickets", 0.005, NOW), b = new FakeSlice.Ctx("tickets", 0.02, NOW);
        SliceRule ra = bound(new SupTickets(), a), rb = bound(new SupTickets(), b);
        for (long id = 1; id <= 5_000; id++) {
            if (ra.keep(FakeSlice.row(a.table(), "id=" + id, "type=question"))) {
                assertTrue(rb.keep(FakeSlice.row(b.table(), "id=" + id, "type=question")), "срез small ⊂ medium: заявка " + id);
            }
        }
    }

    // ---------------------------------------------------------------- события соседей

    @Test
    void inboundTargetsAreRefKeys() {
        Set<String> all = new HashSet<>(InboundEvents.PERSON_TARGETS.keySet());
        for (String w : InboundEvents.WORLD_TARGETS) assertTrue(all.add(w), "цель дважды: " + w);
        assertEquals(RefKeys.all().keySet(), all, "цели событий без заявки — ровно перечень ключей соседей");
        for (Map.Entry<String, InboundEvents.Target> e : InboundEvents.PERSON_TARGETS.entrySet()) {
            String col = RefKeys.all().get(e.getKey()).column();
            String[] p = e.getValue().target().split("\\.");
            String table = e.getKey().split("\\|")[1];
            assertEquals(table, p[1], e.getKey());
            if (p.length == 3) assertEquals(col, p[2], e.getKey());
            else assertTrue(col.equals("id") || col.equals("book_ref"), e.getKey() + ": цель по первичному ключу, а ключ — " + col);
            assertEquals(col.equals("id"), e.getValue().integral(), e.getKey() + ": вид ключа");
        }
    }

    @Test
    void inboundByTicketThenNeighbourRowThenDraw() {
        FakeSlice.Ctx ctx = new FakeSlice.Ctx("inbound_events", 0.02, NOW).own("tickets", "77")
                .own("sto.orders", "1913979").own("auc.invoices.number", "INV-2026-000123").own("air.bookings", "VK5WKJ");
        SliceRule r = bound(new InboundEvents(), ctx);
        Table t = ctx.table();
        assertTrue(r.keep(FakeSlice.row(t, "id=1", "ticket_id=77", "dataset=sto-data-v1", "source_table=orders", "source_key=5")));
        assertFalse(r.keep(FakeSlice.row(t, "id=2", "ticket_id=78", "dataset=sto-data-v1", "source_table=orders", "source_key=1913979")),
                "есть заявка — решает заявка");
        assertTrue(r.keep(FakeSlice.row(t, "id=3", "dataset=sto-data-v1", "source_table=orders", "source_key=1913979", "outcome=attached")));
        assertFalse(r.keep(FakeSlice.row(t, "id=4", "dataset=sto-data-v1", "source_table=orders", "source_key=1913980", "outcome=attached")));
        assertTrue(r.keep(FakeSlice.row(t, "id=5", "dataset=auc-data-v1", "source_table=invoices", "source_key=INV-2026-000123", "outcome=duplicate")));
        assertTrue(r.keep(FakeSlice.row(t, "id=6", "dataset=air-data-v1", "source_table=bookings", "source_key=VK5WKJ", "outcome=attached")));
        assertFalse(r.keep(FakeSlice.row(t, "id=7", "dataset=sto-data-v1", "source_table=returns", "source_key=x1", "outcome=attached")));
        int kept = 0;
        for (long id = 1; id <= 10_000; id++) {
            boolean k = r.keep(FakeSlice.row(t, "id=" + id, "dataset=gam-data-v1", "source_table=incidents", "source_key=42", "outcome=attached"));
            assertEquals(WorldSlice.pickOwn(InboundEvents.WORLD_STREAM, WorldSlice.SEED, id, 0.02), k);
            if (k) kept++;
        }
        assertTrue(kept > 120 && kept < 280, "ряд мира — жребием: " + kept);
        assertTrue(ctx.declared.contains("tickets") && ctx.declared.containsAll(List.of("sto.orders", "crp.deposits", "mov.activation_attempts.code")));
    }

    // ---------------------------------------------------------------- состояния операторов

    static long at(String iso) {
        return Instant.parse(iso).getEpochSecond();
    }

    @Test
    void agentStatesByShiftWindow() {
        long[] b = AgentStatesWindow.bounds(NOW);
        assertEquals(at("2027-08-17T21:00:00Z"), b[0], "14 суток до «сейчас» — от полуночи по Москве");
        assertEquals(at("2027-09-01T00:00:00Z"), b[1]);
        assertEquals(at("2026-11-08T21:00:00Z"), b[2], "неделя 09–15.11.2026 по Москве");
        assertEquals(at("2026-11-15T21:00:00Z"), b[3]);
        FakeSlice.Ctx ctx = new FakeSlice.Ctx("agent_states", 0.005, NOW)
                .row("shifts", "id=1", "agent_id=1", "status=worked", "actual_start=" + at("2027-08-20T06:00:00Z"), "actual_end=" + at("2027-08-20T14:00:00Z"))
                .row("shifts", "id=2", "agent_id=1", "status=worked", "actual_start=" + at("2027-08-01T06:00:00Z"), "actual_end=" + at("2027-08-01T14:00:00Z"))
                .row("shifts", "id=3", "agent_id=1", "status=worked", "actual_start=" + at("2027-08-17T13:00:00Z"), "actual_end=" + at("2027-08-17T21:30:00Z"))
                .row("shifts", "id=4", "agent_id=2", "status=worked", "actual_start=" + at("2026-11-10T06:00:00Z"), "actual_end=" + at("2026-11-10T14:00:00Z"))
                .row("shifts", "id=5", "agent_id=2", "status=no_show", "actual_start=", "actual_end=")
                .row("shifts", "id=6", "agent_id=2", "status=worked", "actual_start=" + at("2026-11-15T21:00:00Z"), "actual_end=" + at("2026-11-16T05:00:00Z"));
        SliceRule r = bound(new AgentStatesWindow(), ctx);
        Table t = ctx.table();
        assertTrue(r.keep(FakeSlice.row(t, "agent_id=1", "started_at=" + at("2027-08-20T06:00:00Z"))));
        assertTrue(r.keep(FakeSlice.row(t, "agent_id=1", "started_at=" + at("2027-08-20T13:59:00Z"))));
        assertFalse(r.keep(FakeSlice.row(t, "agent_id=1", "started_at=" + at("2027-08-01T08:00:00Z"))), "смена вне окна");
        assertTrue(r.keep(FakeSlice.row(t, "agent_id=1", "started_at=" + at("2027-08-17T13:00:00Z"))),
                "смена на краю окна — целиком, хотя состояние раньше границы");
        assertTrue(r.keep(FakeSlice.row(t, "agent_id=2", "started_at=" + at("2026-11-10T07:00:00Z"))));
        assertFalse(r.keep(FakeSlice.row(t, "agent_id=2", "started_at=" + at("2026-11-15T22:00:00Z"))), "смена после недели-образца");
        assertFalse(r.keep(FakeSlice.row(t, "agent_id=2", "started_at=" + at("2026-11-12T07:00:00Z"))), "вне смен");
        assertFalse(r.keep(FakeSlice.row(t, "agent_id=99", "started_at=" + at("2027-08-20T07:00:00Z"))));
    }

    // ---------------------------------------------------------------- файл ролей

    static Path rolesFile() {
        String root = System.getProperty("data.root");
        if (root != null && !root.isBlank()) return Path.of(root, "sup", RoleFile.NAME);
        Path p = Path.of("").toAbsolutePath();
        for (int i = 0; i < 4 && p != null; i++, p = p.getParent()) {
            Path f = p.resolve("sup").resolve(RoleFile.NAME);
            if (Files.isRegularFile(f)) return f;
            if (p.getFileName() != null && p.getFileName().toString().equals("sup") && Files.isRegularFile(p.resolve(RoleFile.NAME))) {
                return p.resolve(RoleFile.NAME);
            }
        }
        throw new IllegalStateException("не найден sup/" + RoleFile.NAME + " (задайте -Ddata.root)");
    }

    @Test
    void rolesFileMatchesSchemaAndRules() throws IOException {
        RoleFile.Roles roles = RoleFile.read("sup", rolesFile());
        Set<String> rules = new SliceRules().rules().keySet();
        List<String> errors = RoleFile.validate(roles, c -> SupSchema.build(), List.of("sup"), rules);
        assertEquals(List.of(), errors);
        assertEquals(SupSchema.build().tables().size(), roles.tables().size());
        Set<String> used = new HashSet<>();
        roles.tables().values().forEach(r -> {
            if (r.rule() != null) used.add(r.rule());
        });
        assertEquals(rules, used, "каждое правило кода названо в файле ролей");
    }
}
