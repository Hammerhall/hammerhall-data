package io.hammerhall.data.gam.slice;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.slice.Ref;
import io.hammerhall.data.core.slice.Role;
import io.hammerhall.data.core.slice.RoleFile;
import io.hammerhall.data.core.slice.SliceCli;
import io.hammerhall.data.core.slice.TableRole;
import io.hammerhall.data.gam.GameDataset;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Роли среза «Вигрида»: файл ролей против схемы и решения «матч — со стороны зерна». Кода правил у набора нет. */
class GamSliceRolesTest {
    static final Schema SCHEMA = new GameDataset().schema();
    static final List<String> ORDER = List.of("wld", "air", "sto", "auc", "mov", "gam", "spt", "bnk", "net", "crp", "sup", "hld");

    static RoleFile.Roles roles() throws IOException {
        return RoleFile.read("gam", SliceCli.root().resolve("gam").resolve(RoleFile.NAME));
    }

    static String sides(TableRole r) {
        return String.join(", ", r.ownerRefs().stream().map(Ref::toString).toList());
    }

    @Test
    void roleFileMatchesSchema() throws IOException {
        RoleFile.Roles roles = roles();
        List<String> errors = RoleFile.validate(roles, c -> {
            if (!c.equals("gam")) throw new IllegalArgumentException("ссылка на набор " + c);
            return SCHEMA;
        }, ORDER, Set.of());
        assertEquals(List.of(), errors);
        assertEquals(SCHEMA.tables().size(), roles.tables().size());
        for (TableRole r : roles.tables().values()) assertNull(r.rule(), "у «Вигрида» правил кода нет: " + r.table());
    }

    @Test
    void matchesFromSeedSide() throws IOException {
        RoleFile.Roles roles = roles();
        assertEquals(Role.ROOT, roles.of("players").role());
        assertEquals("id", roles.of("players").root().column());
        // строка матча — только касанием участия (и заявки, жалобы, сигнала, реплики) зерна
        assertEquals(Role.TOUCHED, roles.of("matches").role());
        assertEquals(Role.OWN, roles.of("participants").role());
        assertEquals("player_id>players", sides(roles.of("participants")));
        // запись поединка — целиком, если в матче есть участие зерна
        for (String t : List.of("replay_ticks", "replay_inputs", "replay_snapshots", "replay_shots")) {
            assertEquals(Role.OWN, roles.of(t).role(), t);
            assertEquals("match_id>participants.match_id", sides(roles.of(t)), t);
        }
        // заявка группы — и члена-зерна, не только лидера
        assertEquals(Role.PAIR, roles.of("tickets").role());
        assertEquals("leader_id>players, party_id>party_members.party_id", sides(roles.of("tickets")));
    }

    @Test
    void peopleEventsArePairs() throws IOException {
        RoleFile.Roles roles = roles();
        assertEquals("player_id>players, friend_id>players", sides(roles.of("friendships")));
        assertEquals("reporter_id>players, target_id>players", sides(roles.of("reports")));
        assertEquals("leader_id>players", sides(roles.of("clans")));
        assertEquals("case_id>moderation_cases", sides(roles.of("case_reports")));
        assertEquals("purchase_id>purchases", sides(roles.of("receipt_checks")));
    }

    @Test
    void worldWhole() throws IOException {
        RoleFile.Roles roles = roles();
        for (String t : List.of("regions", "servers", "region_latency", "heroes", "maps", "seasons", "patches",
                "balance_changes", "events", "incidents", "items", "offers", "offer_prices", "shop_rotations", "moderators")) {
            Role r = roles.of(t).role();
            assertTrue(r == Role.REF || r == Role.WORLD, t + " — " + r);
        }
    }
}
