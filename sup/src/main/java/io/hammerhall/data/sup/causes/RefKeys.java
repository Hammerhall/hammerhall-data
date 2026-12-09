package io.hammerhall.data.sup.causes;

import java.util.Map;
import java.util.TreeMap;

/**
 * Где лежит ключ ссылки на соседа ({@code ticket_refs}, {@code inbound_events}, {@code ticket_truth}): набор и таблица →
 * вход набора и столбец-ключ этой таблицы. Ключ — {@code id} строки; у броней авиа — {@code book_ref}, у счетов
 * аукциона и покупок игры — номер ({@code number}), у попыток активации кино — код ({@code code}: клиент называет код,
 * а не номер попытки). Самопроверка сверяет каждую ссылку с входом этой таблицы.
 */
public final class RefKeys {
    /** Вход набора (имя из паспорта) и столбец, в котором ключ. */
    public record Key(String input, String column) {
    }

    private static final Map<String, Key> KEYS = new TreeMap<>();

    static {
        put("sto-data-v1", "orders", "store_orders", "id");
        put("sto-data-v1", "returns", "store_returns", "id");
        put("auc-data-v1", "registrations", "auction_registrations", "id");
        put("auc-data-v1", "invoices", "auction_invoices", "number");
        put("auc-data-v1", "payments", "auction_payments", "id");
        put("auc-data-v1", "settlements", "auction_settlements", "id");
        put("auc-data-v1", "notifications", "auction_notifications", "id");
        put("mov-data-v1", "payments", "movie_payments", "id");
        put("mov-data-v1", "subscriptions", "movie_subscriptions", "id");
        put("mov-data-v1", "activation_attempts", "movie_attempts", "code");
        put("gam-data-v1", "sanctions", "game_sanctions", "id");
        put("gam-data-v1", "purchases", "game_purchases", "number");
        put("gam-data-v1", "incidents", "game_incidents", "id");
        put("gam-data-v1", "reports", "game_reports", "id");
        put("spt-data-v1", "ticket_orders", "sport_orders", "id");
        put("spt-data-v1", "schedule_changes", "sport_changes", "id");
        put("spt-data-v1", "entries", "sport_entries", "id");
        put("air-data-v1", "bookings", "bookings", "book_ref");
        put("bnk-data-v1", "card_operations", "bank_operations", "id");
        put("bnk-data-v1", "fraud_checks", "bank_fraud_checks", "id");
        put("bnk-data-v1", "cards", "bank_cards", "id");
        put("bnk-data-v1", "logins", "bank_logins", "id");
        put("net-data-v1", "http_requests", "net_requests", "id");
        put("net-data-v1", "incidents", "net_incidents", "id");
        put("crp-data-v1", "p2p_orders", "crypto_p2p", "id");
        put("crp-data-v1", "kyc_checks", "crypto_kyc", "id");
        put("crp-data-v1", "withdrawals", "crypto_withdrawals", "id");
        put("crp-data-v1", "fiat_transfers", "crypto_fiat", "id");
        put("crp-data-v1", "aml_alerts", "crypto_aml", "id");
        put("crp-data-v1", "deposits", "crypto_deposits", "id");
    }

    private static void put(String dataset, String table, String input, String column) {
        KEYS.put(dataset + "|" + table, new Key(input, column));
    }

    private RefKeys() {
    }

    /** Вход и столбец ключа для набора и таблицы; {@code null} — таблица не из перечня. */
    public static Key of(String dataset, String table) {
        return KEYS.get(dataset + "|" + table);
    }

    /** Все пары «набор|таблица» перечня. */
    public static Map<String, Key> all() {
        return KEYS;
    }
}
