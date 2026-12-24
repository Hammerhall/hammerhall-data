package io.hammerhall.data.spt.slice;

import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * Заказ билетов — единица «компании» в срезе ({@code spt.ticket_orders}, роль {@code rule}). Билеты покупает компания:
 * платит один, держатели билетов и абонементов — её члены, по ним же проходят на стадион. Срез режет по человеку
 * истины, поэтому заказ свой, если зерно — <b>хоть одна сторона</b>: покупатель ({@code fan_id}), держатель билета
 * ({@code tickets.fan_id}) или абонемента ({@code season_tickets.fan_id}), входящий по билету или абонементу заказа
 * ({@code entries.fan_id}). Билеты, абонементы и проходы — «своё» заказа (по {@code order_id}), прочие стороны —
 * касанием (строка болельщика как в {@code full}). Так заказ в срезе всегда целый (заказ = Σ билетов), а зерно —
 * со всеми своими билетами и проходами, кто бы ни платил.
 *
 * <p>Стороны — в детях заказа, поэтому правило просматривает {@code tickets}, {@code season_tickets} и
 * {@code entries} своего набора при подготовке ({@link Scan}); владелец — {@code fans} (зёрна).
 */
final class OrderUnit implements SliceRule {
    static final String NAME = "OrderUnit";
    /** Наибольший id билета и абонемента, который держим массивом (в {@code full} — ≈ 9,2 млн и 0,25 млн). */
    static final int MAX_ID = 1 << 27;

    /** Строки {@code full} своей таблицы набора: поля по имени, значения — тексты TSV (пусто — {@code null} или «»). */
    interface Scan {
        void scan(String table, List<String> columns, Consumer<String[]> row);
    }

    private OwnKeys fans;
    private BitSet viaChildren;
    private int idCol, fanCol;

    @Override
    public void bind(RuleContext ctx) {
        fans = ctx.own("fans");
        idCol = ctx.col("id");
        fanCol = ctx.col("fan_id");
        viaChildren = sides(scanOf(ctx), fans);
    }

    @Override
    public boolean keep(Row row) {
        if (fans.contains(row.asLong(fanCol))) return true;
        long id = row.asLong(idCol);
        return id >= 0 && id <= Integer.MAX_VALUE && viaChildren.get((int) id);
    }

    /**
     * Заказы, у которых зерно — держатель или входящий: {@code tickets} и {@code season_tickets} (заказ, держатель),
     * затем {@code entries} (билет или абонемент → заказ, входящий).
     */
    static BitSet sides(Scan scan, OwnKeys fans) {
        BitSet orders = new BitSet();
        IdMap ticketOrder = new IdMap("tickets"), seasonOrder = new IdMap("season_tickets");
        scan.scan("tickets", List.of("id", "order_id", "fan_id"), r -> {
            int order = order(r[1]);
            ticketOrder.put(Long.parseLong(r[0]), order);
            if (fans.contains(Long.parseLong(r[2]))) orders.set(order);
        });
        scan.scan("season_tickets", List.of("id", "order_id", "fan_id"), r -> {
            int order = order(r[1]);
            seasonOrder.put(Long.parseLong(r[0]), order);
            if (fans.contains(Long.parseLong(r[2]))) orders.set(order);
        });
        scan.scan("entries", List.of("ticket_id", "season_ticket_id", "fan_id"), r -> {
            if (!fans.contains(Long.parseLong(r[2]))) return;
            int order = present(r[0]) ? ticketOrder.get(Long.parseLong(r[0])) : present(r[1]) ? seasonOrder.get(Long.parseLong(r[1])) : -1;
            if (order >= 0) orders.set(order);
        });
        return orders;
    }

    static boolean present(String v) {
        return v != null && !v.isEmpty();
    }

    static int order(String id) {
        long v = Long.parseLong(id);
        if (v < 0 || v > Integer.MAX_VALUE) throw new IllegalStateException("spt.ticket_orders: id заказа вне int: " + id);
        return (int) v;
    }

    /** id → заказ массивом (id плотные, с 1); нет — −1. */
    static final class IdMap {
        private final String table;
        private int[] a = new int[1 << 16];

        IdMap(String table) {
            this.table = table;
            Arrays.fill(a, -1);
        }

        void put(long id, int order) {
            if (id < 0 || id >= MAX_ID) throw new IllegalStateException("spt." + table + ": id вне 0.." + MAX_ID + ": " + id);
            if (id >= a.length) {
                int n = a.length;
                while (n <= id) n <<= 1;
                int old = a.length;
                a = Arrays.copyOf(a, n);
                Arrays.fill(a, old, n, -1);
            }
            a[(int) id] = order;
        }

        int get(long id) {
            return id >= 0 && id < a.length ? a[(int) id] : -1;
        }
    }

    /**
     * Просмотр детей — {@link RuleContext#scan(String, List, Consumer)} ядра; контекст без просмотра
     * ({@link UnsupportedOperationException}) — ошибка с подсказкой.
     */
    static Scan scanOf(RuleContext ctx) {
        return (table, columns, row) -> {
            try {
                ctx.scan(table, columns, row);
            } catch (UnsupportedOperationException e) {
                throw new IllegalStateException("spt.ticket_orders (" + NAME + "): контексту нужен RuleContext.scan(таблица, поля, строка) — "
                        + "просмотр детей заказа; без него — роль own fan_id>fans", e);
            }
        };
    }
}
