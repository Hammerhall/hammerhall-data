package io.hammerhall.data.bnk;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;


import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class CreditSchema {
    private CreditSchema() {
    }

    static void addTo(Schema schema) {
        schema.group("credit", "Кредитные карты, выписки и погашение");
        schema.add(Table.of("credit_cards", "credit", "Учебные кредитные линии «Драупнира»").title("Кредитные карты")
                .col("id", INT, "Кредитная карта")
                .col("client_id", INT, "Клиент банка").ref("clients")
                .col("bank_id", INT, "Банк").ref("banks")
                .col("mask", TEXT, "Маска карты")
                .col("issued_at", MOMENT, "Выпуск")
                .col("credit_limit_kop", BIGINT, "Лимит основного долга, копейки")
                .col("annual_rate_bps", INT, "Учебная годовая ставка в базисных пунктах")
                .col("minimum_bps", INT, "Минимальный платёж как доля долга в базисных пунктах")
                .col("minimum_floor_kop", BIGINT, "Нижняя граница минимального платежа, копейки")
                .col("grace_days", INT, "Дней от выписки до срока платежа")
                .col("principal_kop", BIGINT, "Основной долг на срезе, копейки")
                .col("interest_kop", BIGINT, "Начисленные непогашенные проценты на срезе, копейки")
                .pk("id").unique("client_id")
                .check("limits", "credit_limit_kop > 0 AND principal_kop BETWEEN 0 AND credit_limit_kop AND interest_kop >= 0")
                .check("terms", "annual_rate_bps > 0 AND minimum_bps BETWEEN 1 AND 10000 AND minimum_floor_kop > 0 AND grace_days > 0"));

        schema.add(Table.of("credit_card_statements", "credit", "Выписки по расчётным периодам").title("Кредитные выписки")
                .col("id", BIGINT, "Выписка")
                .col("credit_card_id", INT, "Кредитная карта").ref("credit_cards")
                .col("period_start", DATE, "Первый день расчётного месяца")
                .col("issued_at", MOMENT, "Выписка сформирована")
                .col("due_at", MOMENT, "Срок обязательного платежа")
                .col("opening_debt_kop", BIGINT, "Долг до покупок расчётного месяца, копейки")
                .col("purchases_kop", BIGINT, "Одобренные покупки расчётного месяца, копейки")
                .col("statement_debt_kop", BIGINT, "Долг по выписке, копейки")
                .col("minimum_payment_kop", BIGINT, "Обязательный платёж, копейки")
                .col("paid_kop", BIGINT, "Погашено по этой выписке к сроку или срезу, копейки")
                .col("interest_charged_kop", BIGINT, "Проценты на дату платежа, копейки").nullable()
                .col("outcome", TEXT, "Исполнение выписки").values("pending", "paid_in_grace", "minimum_paid", "overdue")
                .pk("id").unique("credit_card_id", "period_start")
                .check("debt", "opening_debt_kop >= 0 AND purchases_kop >= 0 AND statement_debt_kop = opening_debt_kop + purchases_kop AND statement_debt_kop > 0")
                .check("payment", "minimum_payment_kop BETWEEN 1 AND statement_debt_kop AND paid_kop BETWEEN 0 AND statement_debt_kop")
                .check("due", "issued_at < due_at AND (outcome = 'pending') = (interest_charged_kop IS NULL)")
                .check("settlement", """
                        (outcome = 'pending') OR
                        (outcome = 'paid_in_grace' AND paid_kop = statement_debt_kop AND interest_charged_kop = 0) OR
                        (outcome = 'minimum_paid' AND paid_kop >= minimum_payment_kop AND paid_kop < statement_debt_kop AND interest_charged_kop >= 0) OR
                        (outcome = 'overdue' AND paid_kop < minimum_payment_kop AND interest_charged_kop >= 0)
                        """.strip()));

        schema.add(Table.of("credit_card_events", "credit", "Журнал движений основного долга и процентов").title("Операции по кредиткам")
                .col("id", BIGINT, "Операция")
                .col("credit_card_id", INT, "Кредитная карта").ref("credit_cards")
                .col("statement_id", BIGINT, "Выписка для взноса или процентов").ref("credit_card_statements").nullable()
                .col("occurred_at", MOMENT, "Момент операции")
                .col("kind", TEXT, "Вид операции").values("purchase", "payment", "interest")
                .col("status", TEXT, "Итог операции").values("approved", "declined")
                .col("amount_kop", BIGINT, "Сумма, копейки")
                .col("principal_delta_kop", BIGINT, "Изменение основного долга, копейки")
                .col("interest_delta_kop", BIGINT, "Изменение остатка процентов, копейки")
                .col("principal_after_kop", BIGINT, "Основной долг после операции, копейки")
                .col("interest_after_kop", BIGINT, "Остаток процентов после операции, копейки")
                .pk("id").index("credit_card_id", "occurred_at", "id").index("statement_id")
                .check("balance", "amount_kop > 0 AND principal_after_kop >= 0 AND interest_after_kop >= 0")
                .check("statement", "(kind = 'purchase') = (statement_id IS NULL)")
                .check("movement", """
                        (kind = 'purchase' AND interest_delta_kop = 0
                          AND principal_delta_kop = CASE WHEN status = 'approved' THEN amount_kop ELSE 0 END) OR
                        (kind = 'interest' AND status = 'approved' AND principal_delta_kop = 0 AND interest_delta_kop = amount_kop) OR
                        (kind = 'payment' AND status = 'approved' AND principal_delta_kop <= 0 AND interest_delta_kop <= 0
                          AND principal_delta_kop + interest_delta_kop = -amount_kop)
                        """.strip()));
    }
}
