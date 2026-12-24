package io.hammerhall.data.bnk.slice;

import io.hammerhall.data.bnk.BankSchema;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Fallback;
import io.hammerhall.data.core.slice.Ref;
import io.hammerhall.data.core.slice.Role;
import io.hammerhall.data.core.slice.RoleFile;
import io.hammerhall.data.core.slice.TableRole;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Файл ролей {@code bnk/slice-roles.csv} — против схемы выпуска: все таблицы, клиенты — корень (иностранные — жребием
 * {@code slice.bnk.clients}), всё прочее о людях — цепочкой владения до клиента, перевод — на двоих.
 */
class SliceRolesFileTest {
    static final List<String> ORDER = List.of("wld", "air", "sto", "auc", "mov", "gam", "spt", "bnk", "net", "crp", "sup", "hld");
    static final Set<String> WHOLE = Set.of("banks", "mcc", "merchants", "organizations", "fx_rates", "key_rates");

    static Path file() {
        String dir = System.getProperty("data.dir"), root = System.getProperty("data.root");
        if (dir != null && Files.isRegularFile(Path.of(dir, RoleFile.NAME))) return Path.of(dir, RoleFile.NAME);
        if (root != null) return Path.of(root, "bnk", RoleFile.NAME);
        Path here = Path.of(RoleFile.NAME);
        return Files.isRegularFile(here) ? here : Path.of("bnk", RoleFile.NAME);
    }

    @Test
    void rolesMatchSchema() throws Exception {
        RoleFile.Roles roles = RoleFile.read("bnk", file());
        Schema bnk = BankSchema.build();
        List<String> errors = RoleFile.validate(roles, c -> {
            if (!c.equals("bnk")) throw new IllegalArgumentException("нет набора " + c);
            return bnk;
        }, ORDER, Set.of());
        assertEquals(List.of(), errors);
        assertEquals(bnk.tables().size(), roles.tables().size(), "строка на каждую таблицу");
    }

    @Test
    void foreignClientsByOwnDraw() throws Exception {
        TableRole clients = RoleFile.read("bnk", file()).of("clients");
        assertEquals(Role.ROOT, clients.role());
        assertEquals("id", clients.root().column());
        Fallback.Draw d = (Fallback.Draw) clients.fallback();
        assertEquals("slice.bnk.clients", d.stream());
        assertEquals(List.of("id"), d.columns());
    }

    /** Каждая таблица о людях доходит владельцами до {@code clients}; перевод — стороны-счета. */
    @Test
    void everyPeopleTableReachesClients() throws Exception {
        RoleFile.Roles roles = RoleFile.read("bnk", file());
        Schema bnk = BankSchema.build();
        for (Table t : bnk.tables()) {
            TableRole r = roles.of(t.name());
            if (WHOLE.contains(t.name())) {
                assertTrue(r.role() == Role.REF || r.role() == Role.WORLD, t.name() + " — целиком");
                continue;
            }
            Deque<String> path = new ArrayDeque<>(List.of(t.name()));
            String cur = t.name();
            while (!cur.equals("clients")) {
                TableRole x = roles.of(cur);
                List<Ref> up = x.role() == Role.PAIR ? x.sides() : x.owners();
                assertTrue(!up.isEmpty(), "у " + cur + " нет владельца: " + path);
                cur = up.getFirst().target().table();
                assertTrue(!path.contains(cur), "круг: " + path);
                path.add(cur);
            }
        }
        TableRole tr = roles.of("transfers");
        assertEquals(Role.PAIR, tr.role());
        assertEquals(List.of("sender_account_id", "recipient_account_id"), tr.sides().stream().map(s -> s.columns().getFirst()).toList());
    }
}
