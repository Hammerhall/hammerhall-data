package io.hammerhall.data.spt.slice;

import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.spt.SptSchema;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Заказ — единица компании: свой, если зерно — покупатель, держатель билета или абонемента, входящий по ним. */
class OrderUnitTest {
    /** Зёрна: болельщики 1 и 50. */
    static final Set<Long> SEEDS = Set.of(1L, 50L);

    /** Поддельный {@code full} набора: строки детей заказа (поля — как в схеме, по порядку). */
    static final Map<String, List<String>> CHILDREN = Map.of(
            "tickets", List.of(
                    // id, order_id, match_id, fan_id, sector_id, row_no, seat_no, price, barcode, status
                    "101\t10\t7\t1\t3\t1\t1\t500.00\t1000000000101\tvalid",   // заказ 10: покупатель-зерно
                    "102\t10\t7\t2\t3\t1\t2\t500.00\t1000000000102\tvalid",   //   спутник 2 — касание
                    "103\t11\t7\t1\t3\t1\t3\t500.00\t1000000000103\tvalid",   // заказ 11: платит 2, держит зерно 1
                    "104\t11\t7\t2\t3\t1\t4\t500.00\t1000000000104\tvalid",
                    "105\t12\t7\t4\t3\t1\t5\t500.00\t1000000000105\tvalid",   // заказ 12: никого из зёрен
                    "106\t12\t7\t5\t3\t1\t6\t500.00\t1000000000106\tvalid",
                    "9000107\t14\t7\t8\t3\t1\t7\t500.00\t1000009000107\tvalid"), // заказ 14: держит 8, прошёл зерно 50
            "season_tickets", List.of(
                    // id, order_id, season_id, club_id, fan_id, sector_id, row_no, seat_no, price, sold_at, channel
                    "201\t13\t2\t18\t1\t3\t2\t1\t24100.00\t1748757676\tsite",   // заказ 13: платит 6, абонемент зерна 1
                    "202\t15\t2\t18\t9\t3\t2\t2\t24100.00\t1748757676\tsite"),  // заказ 15: абонемент 9, прошёл зерно 50
            "entries", List.of(
                    // id, match_id, ticket_id, season_ticket_id, fan_id, gate, at, result
                    "301\t7\t101\t\t1\tA1\t1759480838\tok",
                    "302\t7\t105\t\t4\tA1\t1759480839\tok",
                    "303\t7\t9000107\t\t50\tA1\t1759480840\tok",               // заложено: чужой именной билет
                    "304\t7\t\t202\t50\tA1\t1759480841\tok"));                // чужой абонемент

    @Test
    void orderIsOwnWhenAnySideIsSeed() {
        SliceRule rule = new SliceRules().rules().get(OrderUnit.NAME);
        rule.bind(new Ctx());
        // id, fan_id (покупатель), kind, match_id, ordered_at, channel, amount, service_fee, method, status, refunded_at, refund_amount
        assertTrue(rule.keep(row("10\t1\tmatch\t7\t1759000000\tsite\t1000.00\t20.00\tcard\tpaid\t\t")), "покупатель — зерно");
        assertTrue(rule.keep(row("11\t2\tmatch\t7\t1759000000\tsite\t1000.00\t20.00\tcard\tpaid\t\t")), "держатель билета — зерно");
        assertEquals(false, rule.keep(row("12\t3\tmatch\t7\t1759000000\tsite\t1000.00\t20.00\tcard\tpaid\t\t")), "никого из зёрен");
        assertTrue(rule.keep(row("13\t6\tseason\t\t1748757676\tsite\t24100.00\t482.00\tcard\tpaid\t\t")), "держатель абонемента — зерно");
        assertTrue(rule.keep(row("14\t7\tmatch\t7\t1759000000\tapp\t500.00\t10.00\tsbp\tpaid\t\t")), "вошло зерно по чужому билету");
        assertTrue(rule.keep(row("15\t9\tseason\t\t1748757676\tsite\t24100.00\t482.00\tcard\tpaid\t\t")), "вошло зерно по чужому абонементу");
        assertEquals(false, rule.keep(row("16\t50000\tmatch\t7\t1759000000\tsite\t500.00\t10.00\tcard\tdeclined\t\t")), "заказ без детей");
    }

    @Test
    void sidesReadsChildrenInOrder() {
        List<String> seen = new ArrayList<>();
        OrderUnit.Scan scan = (table, cols, sink) -> {
            seen.add(table);
            new Ctx().scan(table, cols, sink);
        };
        var orders = OrderUnit.sides(scan, keys(SEEDS));
        assertEquals(List.of("tickets", "season_tickets", "entries"), seen, "билеты и абонементы — раньше проходов");
        Set<Integer> got = new TreeSet<>();
        orders.stream().forEach(got::add);
        assertEquals(Set.of(10, 11, 13, 14, 15), got);
    }

    @Test
    void contextWithoutScanFailsWithHint() {
        RuleContext plain = new Plain();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new OrderUnit().bind(plain));
        assertTrue(e.getMessage().contains("RuleContext.scan"), e.getMessage());
    }

    @Test
    void idMapGrowsAndRefusesHuge() {
        OrderUnit.IdMap m = new OrderUnit.IdMap("tickets");
        m.put(9_216_162, 5_965_301);
        assertEquals(5_965_301, m.get(9_216_162));
        assertEquals(-1, m.get(9_216_161));
        assertEquals(-1, m.get(-3));
        assertThrows(IllegalStateException.class, () -> m.put(OrderUnit.MAX_ID, 1));
    }

    // ---------------------------------------------------------------- поддельные строки и контекст

    static final Table ORDERS = SptSchema.build().table("ticket_orders");

    static Row row(String tsv) {
        String[] f = tsv.split("\t", -1);
        assertEquals(ORDERS.columns().size(), f.length, "полей ticket_orders");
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

    static OwnKeys keys(Set<Long> s) {
        return new OwnKeys() {
            @Override
            public boolean contains(long key) {
                return s.contains(key);
            }

            @Override
            public boolean containsText(String... fields) {
                return fields.length == 1 && s.contains(Long.parseLong(fields[0]));
            }
        };
    }

    /** Контекст без просмотра детей — как у ядра М1. */
    static class Plain implements RuleContext {
        @Override
        public String code() {
            return "spt";
        }

        @Override
        public Table table() {
            return ORDERS;
        }

        @Override
        public int col(String name) {
            List<Column> c = ORDERS.columns();
            for (int i = 0; i < c.size(); i++) if (c.get(i).name().equals(name)) return i;
            throw new IllegalArgumentException("нет поля " + name);
        }

        @Override
        public OwnKeys own(String target) {
            assertEquals("fans", target, "владелец заказа — болельщики");
            return keys(SEEDS);
        }

        @Override
        public Draw draw(String stream, long seed) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, String> lookup(String table, String keyCol, String valueCol) {
            throw new UnsupportedOperationException();
        }

        @Override
        public double share() {
            return 0.005;
        }

        @Override
        public Instant now() {
            return Instant.parse("2027-09-01T00:00:00Z");
        }
    }

    /** Контекст с просмотром детей (поля — по имени из схемы, пусто — {@code null}). */
    static final class Ctx extends Plain implements OrderUnit.Scan {
        @Override
        public void scan(String table, List<String> cols, Consumer<String[]> sink) {
            Table t = SptSchema.build().table(table);
            List<String> names = t.columns().stream().map(Column::name).toList();
            for (String line : CHILDREN.get(table)) {
                String[] f = line.split("\t", -1);
                assertEquals(names.size(), f.length, "полей " + table);
                String[] out = new String[cols.size()];
                for (int i = 0; i < out.length; i++) {
                    String v = f[names.indexOf(cols.get(i))];
                    out[i] = v.isEmpty() ? null : v;
                }
                sink.accept(out);
            }
        }
    }
}
