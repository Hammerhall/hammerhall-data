package io.hammerhall.data.sup.slice;

import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.world.WorldSlice;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Событие соседа, ставшее заявкой ({@code inbound_events}):
 * <ol>
 *   <li>есть заявка — своё, если своя заявка;</li>
 *   <li>заявки нет (приложено к обращению без заявки, повтор) — человек события — владелец строки соседа
 *       {@code (dataset, source_table, source_key)}: своё, если та строка своя в срезе соседа (наборы — раньше
 *       {@code sup} по графу);</li>
 *   <li>заявки нет, а цель — ряд мира без человека (инцидент региона игры, перенос матча, инцидент сети) — человека
 *       в выпуске не найти: жребий {@code slice.sup.inbound_events} по номеру события.</li>
 * </ol>
 * Цели — те же, что у ключей соседей в заявках ({@code causes.RefKeys}): ключ — id строки, у счетов аукциона и покупок
 * игры — {@code number}, у попыток активации кино — {@code code}, у броней — {@code book_ref}.
 */
public final class InboundEvents implements SliceRule {
    public static final String NAME = "InboundEvents";
    /** Жребий событий без заявки и без человека (цель — ряд мира). */
    public static final String WORLD_STREAM = "slice.sup.inbound_events";

    /** Цель строки соседа по «набор|таблица»: цель в синтаксисе ролей и вид ключа (true — целое). */
    record Target(String target, boolean integral) {
    }

    /** Цели-строки людей (владелец — человек строки соседа). */
    static final Map<String, Target> PERSON_TARGETS = new LinkedHashMap<>();
    /** Цели-ряды мира: человека по строке не найти. */
    static final java.util.Set<String> WORLD_TARGETS = java.util.Set.of("gam-data-v1|incidents", "spt-data-v1|schedule_changes",
            "net-data-v1|incidents");

    static {
        put("sto-data-v1", "orders", "sto.orders", true);
        put("sto-data-v1", "returns", "sto.returns", true);
        put("auc-data-v1", "registrations", "auc.registrations", true);
        put("auc-data-v1", "invoices", "auc.invoices.number", false);
        put("auc-data-v1", "payments", "auc.payments", true);
        put("auc-data-v1", "settlements", "auc.settlements", true);
        put("auc-data-v1", "notifications", "auc.notifications", true);
        put("mov-data-v1", "payments", "mov.payments", true);
        put("mov-data-v1", "subscriptions", "mov.subscriptions", true);
        put("mov-data-v1", "activation_attempts", "mov.activation_attempts.code", false);
        put("gam-data-v1", "sanctions", "gam.sanctions", true);
        put("gam-data-v1", "purchases", "gam.purchases.number", false);
        put("gam-data-v1", "reports", "gam.reports", true);
        put("spt-data-v1", "ticket_orders", "spt.ticket_orders", true);
        put("spt-data-v1", "entries", "spt.entries", true);
        put("air-data-v1", "bookings", "air.bookings", false);
        put("bnk-data-v1", "card_operations", "bnk.card_operations", true);
        put("bnk-data-v1", "fraud_checks", "bnk.fraud_checks", true);
        put("bnk-data-v1", "cards", "bnk.cards", true);
        put("bnk-data-v1", "logins", "bnk.logins", true);
        put("net-data-v1", "http_requests", "net.http_requests", true);
        put("crp-data-v1", "p2p_orders", "crp.p2p_orders", true);
        put("crp-data-v1", "kyc_checks", "crp.kyc_checks", true);
        put("crp-data-v1", "withdrawals", "crp.withdrawals", true);
        put("crp-data-v1", "fiat_transfers", "crp.fiat_transfers", true);
        put("crp-data-v1", "aml_alerts", "crp.aml_alerts", true);
        put("crp-data-v1", "deposits", "crp.deposits", true);
    }

    private static void put(String dataset, String table, String target, boolean integral) {
        PERSON_TARGETS.put(dataset + "|" + table, new Target(target, integral));
    }

    private int id, ticket, dataset, table, key;
    private OwnKeys tickets;
    private Draw world;
    private final Map<String, OwnKeys> own = new HashMap<>();

    @Override
    public void bind(RuleContext ctx) {
        id = ctx.col("id");
        ticket = ctx.col("ticket_id");
        dataset = ctx.col("dataset");
        table = ctx.col("source_table");
        key = ctx.col("source_key");
        tickets = ctx.own("tickets");
        own.clear();
        for (Map.Entry<String, Target> e : PERSON_TARGETS.entrySet()) own.put(e.getKey(), ctx.own(e.getValue().target()));
        world = ctx.draw(WORLD_STREAM, WorldSlice.SEED);
    }

    @Override
    public boolean keep(Row row) {
        if (!row.isNull(ticket)) return tickets.contains(row.asLong(ticket));
        String where = row.text(dataset) + "|" + row.text(table);
        Target t = PERSON_TARGETS.get(where);
        if (t == null) return world.pick(row.asLong(id));
        String k = row.text(key);
        if (k == null) return false;
        if (!t.integral()) return own.get(where).containsText(k);
        long v;
        try {
            v = Long.parseLong(k);
        } catch (NumberFormatException e) {
            return false;
        }
        return own.get(where).contains(v);
    }
}
