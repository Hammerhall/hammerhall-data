package io.hammerhall.data.bnk;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.*;

final class BankSchema {
    private BankSchema() {
    }

    static Schema build() {
        Schema schema = new Schema("bnk", BankDataset.VERSION).group("ledger", "Банки и расчёты");
        schema.add(Table.of("banks", "ledger", "Банки").title("Банки")
                .col("id", INT, "Банк").col("country_code", TEXT, "Страна банка, ISO alpha-2")
                .col("name", TEXT, "Вымышленное название").col("currency", TEXT, "Валюта банка")
                .col("currency_scale", SMALLINT, "Десятичные знаки минимальной единицы валюты")
                .pk("id").unique("country_code"));
        schema.add(Table.of("clients", "ledger", "Клиенты").title("Клиенты")
                .col("id", INT, "Клиент").col("bank_id", INT, "Банк")
                .col("name", TEXT, "Имя и фамилия").col("patronymic", TEXT, "Отчество").nullable()
                .col("gender", TEXT, "Пол").values("f", "m")
                .col("birth_date", DATE, "Дата рождения").col("city_id", INT, "Город World")
                .col("channel", TEXT, "Канал привлечения").values("app", "branch", "partner", "referral")
                .col("segment", TEXT, "Роль банка").values("primary", "shopping")
                .col("joined_at", MOMENT, "Вступление").col("left_at", MOMENT, "Уход").nullable()
                .pk("id").fk(List.of("bank_id"), "banks")
                .index("bank_id", "city_id").check("timeline", "left_at IS NULL OR left_at > joined_at"));
        schema.add(Table.of("accounts", "ledger", "Счета").title("Счета")
                .col("id", INT, "Счёт").col("bank_id", INT, "Банк")
                .col("client_id", INT, "Владелец").col("mask", TEXT, "Маска номера счёта")
                .col("kind", TEXT, "Тип").values("card", "current", "savings")
                .col("currency", TEXT, "Валюта счёта")
                .col("opened_at", MOMENT, "Открыт").col("closed_at", MOMENT, "Закрыт").nullable()
                .col("balance_minor", BIGINT, "Остаток в минимальных единицах валюты")
                .pk("id").fk(List.of("bank_id"), "banks").fk(List.of("client_id"), "clients")
                .index("client_id").check("balance", "balance_minor >= 0")
                .check("timeline", "closed_at IS NULL OR closed_at > opened_at"));
        schema.add(Table.of("cards", "ledger", "Дебетовые карты").title("Дебетовые карты")
                .col("id", INT, "Карта").col("bank_id", INT, "Выпускающий банк")
                .col("account_id", INT, "Счёт").col("mask", TEXT, "Маска номера карты")
                .col("network", TEXT, "Платёжная система").values("MIR", "Mastercard", "Visa", "UnionPay")
                .col("virtual", BOOL, "Виртуальная").col("issued_at", MOMENT, "Выпуск")
                .col("expires_at", MOMENT, "Конец срока действия, не включается")
                .col("blocked_at", MOMENT, "Момент блокировки").nullable()
                .col("replaces_id", INT, "Предыдущая карта при перевыпуске").nullable()
                .pk("id").fk(List.of("bank_id"), "banks").fk(List.of("account_id"), "accounts")
                .fk(List.of("replaces_id"), "cards").index("account_id", "issued_at")
                .check("timeline", "issued_at < expires_at AND (blocked_at IS NULL OR blocked_at >= issued_at)"));
        schema.add(Table.of("merchants", "ledger", "Торговые точки").title("Торговые точки")
                .col("id", INT, "Точка").col("country_code", TEXT, "Страна")
                .col("name", TEXT, "Название").col("mcc", INT, "Категория торговой точки")
                .col("city_id", INT, "Город World для офлайн-точки").nullable()
                .col("online", BOOL, "Онлайн").pk("id").index("country_code", "mcc")

                .check("location", "online = (city_id IS NULL)"));
        schema.add(Table.of("card_operations", "ledger", "Операции по карте").title("Операции по карте")
                .col("id", BIGINT, "Операция").col("bank_id", INT, "Банк")
                .col("card_id", INT, "Карта").col("merchant_id", INT, "Торговая точка").nullable()
                .col("occurred_at", MOMENT, "Момент операции")
                .col("kind", TEXT, "Вид операции").values("purchase", "refund", "withdrawal", "reversal")
                .col("status", TEXT, "Результат").values("approved", "declined")
                .col("reason", TEXT, "Причина отказа").nullable()
                .col("amount_minor", BIGINT, "Сумма в минимальных единицах валюты счёта")
                .col("currency", TEXT, "Валюта счёта")
                .col("amount_rub_kop", BIGINT, "Исходная сумма авиаброни в копейках").nullable()
                .col("fx_rub_per_unit", DECIMAL, "Рублей за единицу валюты на дату брони UTC").scale(16, 8).nullable()
                .col("source", TEXT, "Набор-источник").values("sto", "mov", "air").nullable()
                .col("reference", TEXT, "Номер заказа, оплаты или брони").nullable()
                .col("source_payment_id", BIGINT, "Номер платежа у магазина или кинотеатра").nullable()
                .col("related_operation_id", BIGINT, "Исходная операция при отмене").nullable()
                .pk("id").fk(List.of("bank_id"), "banks").fk(List.of("card_id"), "cards")
                .fk(List.of("merchant_id"), "merchants").fk(List.of("related_operation_id"), "card_operations")
                .index("source", "reference").index("card_id", "occurred_at")
                .check("amount", "amount_minor > 0").check("reason", "(reason IS NOT NULL) = (status = 'declined')"));
        schema.add(Table.of("transfers", "ledger", "Переводы и поступления").title("Переводы и поступления")
                .col("id", BIGINT, "Перевод").col("bank_id", INT, "Банк инициатора или получателя")
                .col("sender_account_id", INT, "Счёт списания").nullable()
                .col("recipient_account_id", INT, "Счёт зачисления").nullable()
                .col("merchant_id", INT, "Торговая точка").nullable()
                .col("counterparty", TEXT, "Вымышленный внешний контрагент").nullable()
                .col("occurred_at", MOMENT, "Момент перевода")
                .col("kind", TEXT, "Вид перевода")
                .values("opening", "salary", "advance", "income", "closure", "sbp_self", "sbp_p2p", "sbp_c2b", "sbp_c2b_refund",
                        "internal", "faster_payments", "sepa", "sepa_instant", "ach", "wire", "swift")
                .col("status", TEXT, "Результат").values("approved", "declined")
                .col("reason", TEXT, "Причина отказа").nullable()
                .col("amount_minor", BIGINT, "Сумма в минимальных единицах исходной валюты")
                .col("currency", TEXT, "Исходная валюта")
                .col("recipient_amount_minor", BIGINT, "Сумма зачисления при переводе между счетами").nullable()
                .col("recipient_currency", TEXT, "Валюта зачисления при переводе между счетами").nullable()
                .col("fee_minor", BIGINT, "Комиссия в минимальных единицах исходной валюты")
                .col("source", TEXT, "Набор-источник").values("sto", "mov").nullable()
                .col("reference", TEXT, "Номер заказа или оплаты").nullable()
                .col("source_payment_id", BIGINT, "Номер платежа у источника").nullable()
                .pk("id").fk(List.of("bank_id"), "banks").fk(List.of("sender_account_id"), "accounts")
                .fk(List.of("recipient_account_id"), "accounts").fk(List.of("merchant_id"), "merchants")
                .index("source", "reference").index("sender_account_id", "occurred_at")
                .check("amounts", "amount_minor > 0 AND fee_minor >= 0")
                .check("accounts", "sender_account_id IS NOT NULL OR recipient_account_id IS NOT NULL")
                .check("reason", "(reason IS NOT NULL) = (status = 'declined')"));
        schema.add(Table.of("account_entries", "ledger", "Проводки по счетам").title("Проводки по счетам")
                .col("id", BIGINT, "Проводка").col("account_id", INT, "Счёт")
                .col("card_operation_id", BIGINT, "Карточная операция").nullable()
                .col("transfer_id", BIGINT, "Перевод").nullable()
                .col("occurred_at", MOMENT, "Момент проводки")
                .col("kind", TEXT, "Вид проводки").values("debit", "credit", "fee")
                .col("amount_minor", BIGINT, "Изменение остатка со знаком")
                .col("balance_minor", BIGINT, "Остаток сразу после проводки")
                .pk("id").fk(List.of("account_id"), "accounts").fk(List.of("card_operation_id"), "card_operations")
                .fk(List.of("transfer_id"), "transfers").index("account_id", "occurred_at", "id")
                .check("operation", "(card_operation_id IS NULL) <> (transfer_id IS NULL)")
                .check("balance", "balance_minor >= 0")
                .check("sign", "((kind = 'credit') AND amount_minor > 0) OR (kind <> 'credit' AND amount_minor < 0)"));
        CreditSchema.addTo(schema);
        LoanSchema.addTo(schema);
        SavingsSchema.addTo(schema);
        CnySchema.addTo(schema);
        SecuritySchema.addTo(schema);
        CashbackSchema.addTo(schema);
        return schema;
    }
}
