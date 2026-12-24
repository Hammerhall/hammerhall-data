package io.hammerhall.data.spt.slice;

import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Role;
import io.hammerhall.data.core.slice.RoleFile;
import io.hammerhall.data.core.slice.TableRole;
import io.hammerhall.data.spt.SptSchema;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Файл ролей {@code spt/slice-roles.csv} — против схемы выпуска: все таблицы, владельцы, правило кода. */
class SliceRolesFileTest {
    static final List<String> ORDER = List.of("wld", "air", "sto", "auc", "mov", "gam", "spt", "bnk", "net", "crp", "sup", "hld");

    /** Файл ролей: {@code data.dir} (build.sh), {@code data.root} (slice.sh) или текущая папка. */
    static Path file(String code) {
        String dir = System.getProperty("data.dir"), root = System.getProperty("data.root");
        if (dir != null && Files.isRegularFile(Path.of(dir, RoleFile.NAME))) return Path.of(dir, RoleFile.NAME);
        if (root != null) return Path.of(root, code, RoleFile.NAME);
        Path here = Path.of(RoleFile.NAME);
        return Files.isRegularFile(here) ? here : Path.of(code, RoleFile.NAME);
    }

    /** Сосед — только таблица-владелец просмотров эфиров ({@code mov.users.id integer}). */
    static Schema mov() {
        Schema s = new Schema("mov", "mov-data-v1").group("viewers", "Зрители");
        s.add(Table.of("users", "viewers", "Пользователи").title("Пользователи").col("id", ColType.INT, "Пользователь").pk("id"));
        return s;
    }

    @Test
    void rolesMatchSchema() throws Exception {
        RoleFile.Roles roles = RoleFile.read("spt", file("spt"));
        Schema spt = SptSchema.build();
        List<String> errors = RoleFile.validate(roles, c -> switch (c) {
            case "spt" -> spt;
            case "mov" -> mov();
            default -> throw new IllegalArgumentException("нет набора " + c);
        }, ORDER, new SliceRules().rules().keySet());
        assertEquals(List.of(), errors);
        assertEquals(spt.tables().size(), roles.tables().size(), "строка на каждую таблицу");
    }

    @Test
    void peopleAndLeague() throws Exception {
        RoleFile.Roles roles = RoleFile.read("spt", file("spt"));
        Map<String, Role> people = new TreeMap<>();
        for (TableRole r : roles.tables().values()) {
            if (r.role() != Role.REF && r.role() != Role.WORLD) people.put(r.table(), r.role());
        }
        assertEquals(Map.of("fans", Role.ROOT, "ticket_orders", Role.RULE, "tickets", Role.OWN, "season_tickets", Role.OWN,
                "entries", Role.OWN, "broadcast_views", Role.OWN), people, "люди — болельщики и зрители, прочее — лига целиком");
        assertEquals("OrderUnit", roles.of("ticket_orders").rule());
        assertEquals(List.of("ticket_id", "season_ticket_id"),
                roles.of("entries").owners().stream().map(o -> o.columns().getFirst()).toList(), "проход — по билету, иначе по абонементу");
        assertTrue(roles.of("broadcast_views").owners().getFirst().target().dataset().equals("mov"), "просмотр — своё зрителя mov");
        assertEquals(Set.of(), Set.copyOf(roles.of("fans").touchAdd()), "касание — по схеме и описи, без поправок");
    }
}
