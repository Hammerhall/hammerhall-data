package io.hammerhall.data.bnk;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;


import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class SecuritySchema {
    private SecuritySchema() {
    }

    static void addTo(Schema schema) {
        schema.group("security", "Входы в приложение и разбор переводов");
        schema.add(Table.of("bank_devices", "security", "Синтетические устройства приложения").title("Устройства")
                .col("id", INT, "Устройство")
                .col("client_id", INT, "Владелец").ref("clients")
                .col("platform", TEXT, "Платформа").values("android", "ios", "web")
                .col("first_seen_at", MOMENT, "Первое появление")
                .col("trusted_at", MOMENT, "Подтверждение устройства").nullable()
                .col("revoked_at", MOMENT, "Отзыв доверия").nullable()
                .pk("id").index("client_id")
                .check("timeline", "(trusted_at IS NULL OR trusted_at >= first_seen_at)"
                        + " AND (revoked_at IS NULL OR (trusted_at IS NOT NULL AND revoked_at > trusted_at))"));

        schema.add(Table.of("bank_logins", "security", "Попытки входа и проверки устройства").title("Входы в приложение")
                .col("id", BIGINT, "Попытка входа")
                .col("device_id", INT, "Устройство").ref("bank_devices")
                .col("occurred_at", MOMENT, "Время попытки")
                .col("outcome", TEXT, "Итог входа").values("success", "bad_credentials", "challenge_failed", "device_revoked")
                .pk("id").index("device_id", "occurred_at"));

        schema.add(Table.of("fraud_watchlist", "security", "Учебный список получателей для проверки").title("Список наблюдения")
                .col("id", INT, "Запись в учебном списке")
                .col("recipient_account_id", INT, "Проверяемый счёт").ref("accounts")
                .col("listed_at", MOMENT, "Начало действия записи")
                .col("source", TEXT, "Происхождение записи").values("synthetic")
                .pk("id").unique("recipient_account_id"));

        schema.add(Table.of("fraud_cases", "security", "Проверки, отказы и наблюдения по переводам").title("Кейсы антифрода")
                .col("id", BIGINT, "Кейс")
                .col("sender_account_id", INT, "Счёт отправителя").ref("accounts")
                .col("recipient_account_id", INT, "Счёт получателя").ref("accounts")
                .col("login_id", BIGINT, "Последний подходящий успешный вход").ref("bank_logins")
                .col("watchlist_id", INT, "Совпадение по учебному списку").ref("fraud_watchlist").nullable()
                .col("settled_transfer_id", BIGINT, "Проведённый перевод").ref("transfers").nullable()
                .col("requested_at", MOMENT, "Поступила заявка или проведён наблюдаемый перевод")
                .col("hold_until", MOMENT, "До какого момента приостановлена заявка").nullable()
                .col("resolved_at", MOMENT, "Решение или регистрация наблюдения").nullable()
                .col("amount_kop", BIGINT, "Сумма перевода, копейки")
                .col("reason", TEXT, "Причина кейса").values("routine_review", "watchlist_match", "customer_report", "rapid_pass_through")
                .col("status", TEXT, "Состояние на срезе").values("pending", "released", "declined", "flagged")
                .pk("id").unique("settled_transfer_id").index("status", "requested_at")
                .check("amount", "amount_kop > 0 AND sender_account_id <> recipient_account_id")
                .check("chronology", "(resolved_at IS NULL OR resolved_at >= requested_at)"
                        + " AND (hold_until IS NULL OR hold_until = requested_at + interval '48 hours')")
                .check("resolution", """
                        (reason = 'routine_review' AND watchlist_id IS NULL AND hold_until IS NOT NULL AND (
                            (status = 'pending' AND resolved_at IS NULL AND settled_transfer_id IS NULL) OR
                            (status = 'released' AND resolved_at IS NOT NULL AND resolved_at >= hold_until
                              AND settled_transfer_id IS NOT NULL)
                        )) OR
                        (reason = 'watchlist_match' AND status = 'declined' AND watchlist_id IS NOT NULL
                          AND hold_until IS NULL AND resolved_at IS NOT NULL AND resolved_at = requested_at
                          AND settled_transfer_id IS NULL) OR
                        (reason = 'customer_report' AND status = 'declined' AND watchlist_id IS NULL
                          AND hold_until IS NOT NULL AND resolved_at IS NOT NULL AND resolved_at < hold_until
                          AND settled_transfer_id IS NULL) OR
                        (reason = 'rapid_pass_through' AND status = 'flagged' AND watchlist_id IS NULL
                          AND hold_until IS NULL AND resolved_at IS NOT NULL AND settled_transfer_id IS NOT NULL)
                        """.strip()));

        schema.add(Table.of("fraud_case_evidence", "security", "Проведённые входящие платежи для разбора кейса").title("Операции для разбора")
                .col("case_id", BIGINT, "Кейс").ref("fraud_cases")
                .col("transfer_id", BIGINT, "Входящий перевод").ref("transfers")
                .pk("case_id", "transfer_id").index("transfer_id"));
    }
}
