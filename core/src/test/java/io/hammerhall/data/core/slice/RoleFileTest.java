package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.world.WorldSlice;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoleFileTest {
    static Schema shop() {
        Schema s = new Schema("shop", "shp-data-v1").group("g", "Всё");
        s.add(Table.of("cities", "g", "Города").title("Города").col("id", ColType.BIGINT, "Город").pk("id"));
        s.add(Table.of("customers", "g", "Клиенты").title("Клиенты").col("id", ColType.BIGINT, "Клиент")
                .col("city_id", ColType.BIGINT, "Город").ref("cities").pk("id"));
        s.add(Table.of("orders", "g", "Заказы").title("Заказы").col("id", ColType.BIGINT, "Заказ")
                .col("customer_id", ColType.BIGINT, "Клиент").ref("customers")
                .col("at", ColType.MOMENT, "Момент").pk("id"));
        s.add(Table.of("transfers", "g", "Переводы").title("Переводы").col("id", ColType.BIGINT, "Перевод")
                .col("a", ColType.BIGINT, "Кто").ref("customers").col("b", ColType.BIGINT, "Кому").ref("customers").nullable()
                .col("ref", ColType.TEXT, "Номер").nullable().pk("id"));
        return s;
    }

    static final List<String> GOOD = List.of(
            "table;role;person_key;owner_path;window;fallback;touch;rule;also;notes",
            "cities;ref;;;;;;;;НСИ",
            "customers;root;id=person;;;draw:slice.shop.guests(id);;;city_id=1 | city_id=2;",
            "orders;window;;customer_id>customers;at: 30d, 2026-11-11..2026-11-18;;;;;",
            "transfers;pair;a>customers, b>customers;;;;+ref>orders.id[strip:O-];;;вторая сторона — касанием");

    @Test
    void parsesAllFields() {
        RoleFile.Roles r = RoleFile.parse("shp", GOOD, "test");
        assertEquals(4, r.tables().size());
        assertEquals(Role.ROOT, r.of("customers").role());
        assertEquals(new PersonKey("id", PersonKey.Kind.PERSON), r.of("customers").root());
        assertEquals(2, r.of("customers").also().size());
        Fallback.Draw d = (Fallback.Draw) r.of("customers").fallback();
        assertEquals("slice.shop.guests", d.stream());
        assertEquals(WorldSlice.SEED, d.seed());
        assertEquals(2, r.of("transfers").sides().size());
        Ref add = r.of("transfers").touchAdd().getFirst();
        assertArrayEquals(new String[]{"17"}, add.rule().apply("O-17"));
        assertNull(add.rule().apply("X-17"));
        Window w = r.of("orders").window();
        long[] b = w.bounds(Instant.parse("2027-09-01T00:00:00Z"));
        assertEquals(Instant.parse("2027-08-02T00:00:00Z").getEpochSecond(), b[0]);
        assertEquals(Instant.parse("2026-11-18T00:00:00Z").getEpochSecond(), b[3]);
        assertEquals(List.of(), RoleFile.validate(r, c -> shop(), List.of("shp"), Set.of()));
    }

    @Test
    void validationFindsMistakes() {
        List<String> bad = List.of("table;role;person_key;owner_path",
                "cities;own;;customers.city_id → customers.id",
                "customers;own;;city_id>cities | nope>orders",
                "orders;own;;customer_id>wld.cities");
        List<String> e = RoleFile.validate(RoleFile.parse("shp", bad, "test"), c -> c.equals("shp") ? shop() : new Schema("w", "w"),
                List.of("shp", "wld"), Set.of());
        String all = String.join("\n", e);
        assertTrue(all.contains("нет роли таблицы transfers"), all);
        assertTrue(all.contains("нет поля nope"), all);
        assertTrue(all.contains("нет таблицы wld.cities"), all);
        assertTrue(all.contains("нет поля city_id"), all);
        assertTrue(all.contains("круг владения"), all);
        assertThrows(IllegalArgumentException.class, () -> RoleFile.parse("shp", List.of("table;role", "x;own"), "t"));
    }

    @Test
    void keyRulesAndTargets() {
        assertArrayEquals(new String[]{"7", "3"}, KeyRule.parse("re:^o(\\d+)e(\\d+)$").apply("o7e3"));
        assertArrayEquals(new String[]{"b"}, KeyRule.parse("split:/:2").apply("a/b/c"));
        Target t = RoleFile.target("mov.original_episodes.(original_id,episode_no)");
        assertEquals("mov", t.dataset());
        assertEquals(List.of("original_id", "episode_no"), t.columns());
        assertNull(RoleFile.target("orders.customer_id").dataset());
        Link.When w = Link.When.parse("merchant_id>merchants.kind=store|cinema");
        assertEquals("merchants", w.conds().getFirst().lookupTable());
        assertEquals(List.of("store", "cinema"), w.conds().getFirst().values());
        assertEquals(2, Link.When.parse("dataset=sto-data-v1&source_table=customers").conds().size());
        Link.When two = Link.When.parse("dataset=sto-data-v1 source_table=orders");
        assertEquals(2, two.conds().size());
        assertEquals("source_table", two.conds().get(1).column());
        assertEquals(List.of("orders"), two.conds().get(1).values());
    }

    @Test
    void linksCsv() {
        String csv = "id,from_dataset,from_table,from_columns,to_dataset,to_table,to_columns,kind,key_rule,when,slice\n"
                + "L1,bnk-data-v1,card_operations,reference,sto-data-v1,orders,id,fk_input,,merchant_id=1,touch\n"
                + "L2,net,cdn_trace,object,mov,original_episodes,\"original_id, episode_no\",fk_input,re:^o(\\d+)e(\\d+)$,,check\n";
        List<Link> l = LinkFile.parse(csv, "t");
        assertEquals("bnk", l.get(0).fromDataset());
        assertEquals(Link.Use.TOUCH, l.get(0).use());
        assertEquals(List.of("original_id", "episode_no"), l.get(1).toColumns());
        assertEquals(2, l.get(1).rule().arity(1));
    }

    @Test
    void worldSliceIsNestedAndWeighted() {
        int n = 200_000, small = 0, medium = 0;
        for (long id = 100_000_001L; id < 100_000_001L + n; id++) {
            double d = WorldSlice.draw(id);
            boolean s = WorldSlice.seed(d, 1, WorldSlice.SMALL), m = WorldSlice.seed(d, 1, WorldSlice.MEDIUM);
            assertTrue(!s || m, "small ⊂ medium");
            assertTrue(!m || WorldSlice.seed(d, 2, WorldSlice.MEDIUM), "вес только расширяет");
            if (s) small++;
            if (m) medium++;
        }
        assertTrue(Math.abs(small - n * WorldSlice.SMALL) < 4 * Math.sqrt(n * WorldSlice.SMALL), "small " + small);
        assertTrue(Math.abs(medium - n * WorldSlice.MEDIUM) < 4 * Math.sqrt(n * WorldSlice.MEDIUM), "medium " + medium);
        assertEquals(4, WorldSlice.weight(2));
        assertEquals(1, WorldSlice.weight(1));
        assertEquals(1, WorldSlice.recordSource(200_000_034L));
        assertEquals(34, WorldSlice.recordKey(200_000_034L));
        assertEquals(Map.of(), Map.of());
    }

    @Test
    void personKeyCountsHiddenStoreCustomers() {
        // человек ≤ N — клиент «Кременъ» с тем же номером: ключ 10⁸ + P, даже если его записи в выпуске нет
        assertEquals(100_001_970L, WorldSlice.key(1_970, 200_333_284L, 2_101_561L));
        assertEquals(100_001_970L, WorldSlice.key(1_970, Long.MAX_VALUE, 2_101_561L));
        assertEquals(200_030_919L, WorldSlice.key(2_109_702L, 200_030_919L, 2_101_561L));
        assertThrows(IllegalArgumentException.class, () -> WorldSlice.key(2_109_702L, Long.MAX_VALUE, 2_101_561L));
        assertTrue(WorldSlice.storeCustomer(2_101_561L, 2_101_561L));
        assertTrue(!WorldSlice.storeCustomer(2_101_562L, 2_101_561L));
    }
}
