package io.hammerhall.data.crp.slice;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.crp.CrpSchema;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила среза {@code crp} на поддельных строках. */
class CrpSliceRulesTest {
    static final Schema S = CrpSchema.build();
    static final Instant NOW = Instant.parse("2027-09-01T00:00:00Z");

    /** Учётки: 1 — маркетмейкер, 19 — алгоритм, 100 и 101 — люди, 200 — мерчант. */
    static Map<String, Map<String, Map<String, String>>> users() {
        Map<String, Map<String, String>> u = new HashMap<>();
        u.put("1", Map.of("kind", "market_maker"));
        u.put("19", Map.of("kind", "algo"));
        u.put("100", Map.of("kind", "person"));
        u.put("101", Map.of("kind", "person"));
        u.put("200", Map.of("kind", "merchant"));
        Map<String, Map<String, Map<String, String>>> l = new HashMap<>();
        l.put("users", u);
        return l;
    }

    /** «Свои» учётки: зерно 100 и 200 и партнёры (запасное правило корня all). */
    static Map<String, OwnKeys> own() {
        return Map.of("users", FakeSlice.keys(1L, 19L, 100L, 200L));
    }

    static SliceRule rule(String name, Table t) {
        SliceRule r = new SliceRules().rules().get(name);
        r.bind(FakeSlice.context("crp", t, own(), users(), 0.005, NOW));
        return r;
    }

    static String order(long id, long user) {
        return id + "\t1\t" + id + "\t" + user + "\tbuy\tlimit\tpost_only\t100.00\t1.0\t\t1800000000\t0\tk" + id
                + "\tapi\tcancelled\t0\t1800000100\t0\t" + (id + 1) + "\tuser";
    }

    @Test
    void ordersOfSeedsOnlyPartnersComeByTouch() {
        Table t = S.table("orders");
        SliceRule r = rule("CrpOrders", t);
        assertTrue(r.keep(FakeSlice.row(t, order(1, 100))));
        assertTrue(r.keep(FakeSlice.row(t, order(2, 200))));
        assertFalse(r.keep(FakeSlice.row(t, order(3, 1))), "лесенка маркетмейкера — только касанием");
        assertFalse(r.keep(FakeSlice.row(t, order(4, 19))), "заявка алгоритма — только касанием");
        assertFalse(r.keep(FakeSlice.row(t, order(5, 101))), "чужой человек");
    }

    static String address(long id, String owner, String user) {
        return id + "\tbitcoin\thh1abcdhammerhall0123456789abcdef012345\t" + owner + "\t" + user + "\t\t1800000000";
    }

    @Test
    void addressesDepositBehindOwnerWalletsWholeExternalByTouch() {
        Table t = S.table("addresses");
        SliceRule r = rule("CrpAddresses", t);
        assertTrue(r.keep(FakeSlice.row(t, address(1, "user_deposit", "100"))));
        assertTrue(r.keep(FakeSlice.row(t, address(2, "user_deposit", "1"))), "депозитный адрес партнёра — с его жизнью");
        assertFalse(r.keep(FakeSlice.row(t, address(3, "user_deposit", "101"))));
        assertTrue(r.keep(FakeSlice.row(t, address(4, "hot", ""))));
        assertTrue(r.keep(FakeSlice.row(t, address(5, "cold", ""))));
        assertTrue(r.keep(FakeSlice.row(t, address(6, "treasury", ""))));
        assertFalse(r.keep(FakeSlice.row(t, address(7, "external", ""))), "внешний — касанием депозита или вывода");
    }
}
