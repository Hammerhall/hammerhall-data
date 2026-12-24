package io.hammerhall.data.sto.slice;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.world.WorldSlice;
import io.hammerhall.data.sto.StoDataset;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Особые случаи среза мира у «Кременъ» (роли — {@code sto/slice-roles.csv}). Генератор набора эти правила не зовёт:
 * файлы выпуска не меняются.
 *
 * <ul>
 *   <li>{@code Sessions} — сессия вошедшего клиента — его; сессия без входа — посетителя: его {@code visitor_id}
 *       (в таблице сессий поля нет) — тот же, что у запросов поиска этой сессии, — восстанавливается потоком
 *       генератора и решается жребием {@code slice.sto.visitors}, как запросы поиска без входа;</li>
 *   <li>{@code StockMovements} — движение по заказу, возврату, отгрузке — за владельцем документа; прочие — окном
 *       92 суток до «сейчас» набора;</li>
 *   <li>{@code CdcEvents} — запись журнала изменений — за строкой заказа, платежа или отгрузки (тема и ключ JSON).</li>
 * </ul>
 *
 * <p>Клиент {@code Productions.COMPANY} — «свой» всегда без кода: поле {@code also} файла ролей (его заказы читают книга
 * «Бильскирнира» в режиме среза и съёмки «Свартальвхейма»).
 */
public final class SliceRules implements io.hammerhall.data.core.slice.SliceRules {
    /** Поток жребия посетителей без входа (вне истины людей). */
    public static final String VISITORS = "slice.sto.visitors";
    /** Поток генератора, из которого взят {@code visitor_id} сессии без входа ({@code SearchSim}). */
    static final String SESSION_VISITOR = "search.visitor.session";
    /** Окно складских движений без документа покупателя, суток. */
    public static final int STOCK_DAYS = 92;

    @Override
    public Map<String, SliceRule> rules() {
        Map<String, SliceRule> m = new LinkedHashMap<>();
        m.put("Sessions", new Sessions());
        m.put("StockMovements", new StockMovements());
        m.put("CdcEvents", new CdcEvents());
        return m;
    }

    /** {@code visitor_id} сессии без входа — как у её запросов поиска ({@code search_queries.visitor_id}). */
    public static long sessionVisitor(long seed, long sessionId) {
        return new RandomStreams(seed).stream(SESSION_VISITOR).at(sessionId).nextLong() >>> 11;
    }

    /** Сессии: клиента — по клиенту, без входа — жребием посетителя. */
    static final class Sessions implements SliceRule {
        private OwnKeys customers;
        private Draw visitors;
        private RandomStreams.Stream sessionVisitor;
        private int id, customer;

        @Override
        public void bind(RuleContext ctx) {
            customers = ctx.own("customers");
            visitors = ctx.draw(VISITORS, WorldSlice.SEED);
            sessionVisitor = new RandomStreams(new StoDataset().defaultSeed()).stream(SESSION_VISITOR);
            id = ctx.col("id");
            customer = ctx.col("customer_id");
        }

        @Override
        public boolean keep(Row row) {
            if (!row.isNull(customer)) return customers.contains(row.asLong(customer));
            return visitors.pick(sessionVisitor.at(row.asLong(id)).nextLong() >>> 11);
        }
    }

    /** Складские движения: по документу покупателя — за ним, прочие — окном. */
    static final class StockMovements implements SliceRule {
        private OwnKeys orders, returns, shipments;
        private long from, to;
        private int at, refType, refId;

        @Override
        public void bind(RuleContext ctx) {
            orders = ctx.own("orders");
            returns = ctx.own("returns");
            shipments = ctx.own("shipments");
            to = ctx.now().getEpochSecond();
            from = to - 86_400L * STOCK_DAYS;
            at = ctx.col("at");
            refType = ctx.col("ref_type");
            refId = ctx.col("ref_id");
        }

        @Override
        public boolean keep(Row row) {
            String t = row.text(refType);
            if (t != null) {
                switch (t) {
                    case "order" -> {
                        return orders.contains(row.asLong(refId));
                    }
                    case "return" -> {
                        return returns.contains(row.asLong(refId));
                    }
                    case "shipment" -> {
                        return shipments.contains(row.asLong(refId));
                    }
                    default -> {
                    }
                }
            }
            long a = row.asLong(at);
            return a >= from && a < to;
        }
    }

    /** Журнал изменений: тема {@code kremen.public.<таблица>}, ключ {@code {"id":N}} — за строкой таблицы. */
    static final class CdcEvents implements SliceRule {
        private OwnKeys orders, payments, shipments;
        private int topic, key;

        @Override
        public void bind(RuleContext ctx) {
            orders = ctx.own("orders");
            payments = ctx.own("payments");
            shipments = ctx.own("shipments");
            topic = ctx.col("topic");
            key = ctx.col("key");
        }

        @Override
        public boolean keep(Row row) {
            String t = row.text(topic);
            long id = keyId(row.text(key));
            return switch (t.substring(t.lastIndexOf('.') + 1)) {
                case "orders" -> orders.contains(id);
                case "payments" -> payments.contains(id);
                case "shipments" -> shipments.contains(id);
                default -> throw new IllegalArgumentException("журнал изменений: тема «" + t + "» — не заказы, платежи, отгрузки");
            };
        }

        /** {@code {"id":123}} → 123 (ключ записи — первичный ключ строки, одно целое поле). */
        static long keyId(String json) {
            if (json == null || !json.startsWith("{\"id\":") || !json.endsWith("}")) {
                throw new IllegalArgumentException("журнал изменений: ключ «" + json + "» — не {\"id\":N}");
            }
            return Long.parseLong(json.substring(6, json.length() - 1));
        }
    }
}
