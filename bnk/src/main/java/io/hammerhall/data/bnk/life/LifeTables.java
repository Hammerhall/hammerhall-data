package io.hammerhall.data.bnk.life;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Таблицы модуля {@code life}: счета, карты, операции, переводы, проводки. */
public final class LifeTables {
    public static final String MONEY_GROUP = "money";

    public static final String[] ACCOUNT_KINDS = {"current", "card", "savings", "deposit", "credit_card", "loan", "fx"};
    public static final String[] OP_KINDS = {"purchase", "refund", "cash", "reversal"};
    public static final String[] DECLINE_REASONS = {"insufficient_funds", "card_blocked", "card_expired", "invalid_cvv",
            "limit_exceeded", "suspected_fraud", "merchant_declined"};
    public static final String[] TRANSFER_KINDS = {"self", "p2p", "c2b", "refund", "salary", "advance", "income", "cashback",
            "interest", "loan_disbursement", "loan_payment", "card_repayment", "deposit", "withdrawal", "closing", "fx"};
    public static final String[] RAILS = {"internal", "sbp", "faster_payments", "sepa", "sepa_instant", "ach", "wire",
            "swift", "pix", "ibps", "upi", "zengin", "kftc", "fast", "aani", "payroll"};
    public static final String[] ENTRY_KINDS = {"opening", "purchase", "refund", "cash", "reversal", "transfer_out",
            "transfer_in", "fee", "income", "interest", "cashback", "loan", "repayment", "closing"};

    private LifeTables() {
    }

    public static void define(Schema s) {
        s.add(Table.of("accounts", "clients", "Счета клиентов: текущие и карточные, накопительные; у иностранных банков — "
                        + "в валюте банка")
                .title("Счета").rows("≈ 800 тыс.")
                .col("id", BIGINT, "Счёт")
                .col("client_id", BIGINT, "Владелец").ref("clients")
                .col("bank_id", INT, "Банк").ref("banks")
                .col("kind", TEXT, "Вид: current, card, savings, deposit, credit_card, loan, fx").values(ACCOUNT_KINDS)
                .col("currency", TEXT, "Валюта — ISO 4217")
                .col("number_mask", TEXT, "Номер счёта маской: видны последние четыре цифры")
                .col("opened_on", DATE, "Открыт")
                .col("closed_on", DATE, "Закрыт").nullable()
                .pk("id").index("client_id").orderBy("id"));
        s.add(Table.of("cards", "clients", "Карты: дебетовые, виртуальные; перевыпуск по сроку и после блокировки")
                .title("Карты").rows("≈ 850 тыс.")
                .col("id", BIGINT, "Карта")
                .col("account_id", BIGINT, "Счёт карты").ref("accounts")
                .col("client_id", BIGINT, "Держатель").ref("clients")
                .col("scheme", TEXT, "Платёжная система: mir, visa, mastercard, unionpay")
                .values("mir", "visa", "mastercard", "unionpay")
                .col("pan_mask", TEXT, "Номер карты маской: первые четыре и последние четыре цифры")
                .col("is_virtual", BOOL, "Виртуальная — только для онлайн-покупок")
                .col("issued_on", DATE, "Выпущена")
                .col("expires_on", DATE, "Действует до (последний день месяца срока)")
                .col("replaces_card_id", BIGINT, "Какую карту заменила при перевыпуске").nullable().ref("cards")
                .col("blocked_at", MOMENT, "Заблокирована").nullable()
                .col("block_reason", TEXT, "Почему: lost, stolen, compromised, client_request").nullable()
                .values("lost", "stolen", "compromised", "client_request")
                .pk("id").index("account_id").orderBy("id"));
        s.group(MONEY_GROUP, "Деньги: операции, переводы, проводки");
        s.add(Table.of("card_operations", MONEY_GROUP, "Операции по картам: покупки, возвраты, снятие наличных, отмены; "
                        + "одобренные и отклонённые")
                .title("Операции по картам").rows("≈ 97 млн")
                .col("id", BIGINT, "Операция")
                .col("card_id", BIGINT, "Карта").ref("cards")
                .col("account_id", BIGINT, "Счёт карты").ref("accounts")
                .col("merchant_id", BIGINT, "Точка").ref("merchants")
                .col("kind", TEXT, "purchase, refund, cash, reversal").values(OP_KINDS)
                .col("status", TEXT, "approved / declined").values("approved", "declined")
                .col("decline_reason", TEXT, "Причина отказа").nullable().values(DECLINE_REASONS)
                .col("amount", MONEY, "Сумма в валюте счёта")
                .col("currency", TEXT, "Валюта счёта")
                .col("original_amount", MONEY, "Сумма в валюте точки, если она другая").nullable()
                .col("original_currency", TEXT, "Валюта точки, если она другая").nullable()
                .col("operated_at", MOMENT, "Момент операции")
                .col("reference", TEXT, "Ключ точки: номер заказа «Кременъ», id платежа «Свартальвхейма», номер брони авиа, "
                        + "номер покупки «Вигрида» (VG-…), номер заказа билетов «Девяти миров»")
                .nullable().source("sto-data-v1, mov-data-v1, air-data-v1, gam-data-v1, spt-data-v1").verbatimSource()
                .col("parent_id", BIGINT, "Какую операцию возвращает или отменяет").nullable().ref("card_operations")
                .pk("id").index("account_id").index("reference").orderBy("id"));
        s.add(Table.of("transfers", MONEY_GROUP, "Переводы: себе, людям, по QR в точку (C2B), зарплата и поступления; "
                        + "внутри банка, по СБП и платёжным системам других стран, SWIFT")
                .title("Переводы").rows("≈ 39 млн")
                .col("id", BIGINT, "Перевод")
                .col("kind", TEXT, "self, p2p, c2b, salary, advance, income, …").values(TRANSFER_KINDS)
                .col("rail", TEXT, "Как шёл: internal, sbp, sepa, swift, …").values(RAILS)
                .col("sender_account_id", BIGINT, "Счёт отправителя — если он клиент набора").nullable().ref("accounts")
                .col("recipient_account_id", BIGINT, "Счёт получателя — если он клиент набора").nullable().ref("accounts")
                .col("organization_id", BIGINT, "Организация-плательщик (зарплата, поступления)").nullable().ref("organizations")
                .col("merchant_id", BIGINT, "Точка: получатель оплаты по QR (C2B) или плательщик её возврата").nullable()
                .ref("merchants")
                .col("external_bank", TEXT, "Банк стороны вне набора").nullable()
                .col("external_name", TEXT, "Сторона вне набора: имя и первая буква фамилии").nullable()
                .col("amount", MONEY, "Сумма в валюте счёта отправителя (у поступлений — получателя)")
                .col("currency", TEXT, "Валюта суммы")
                .col("recipient_amount", MONEY, "Зачислено получателю в его валюте, если она другая").nullable()
                .col("recipient_currency", TEXT, "Валюта получателя, если она другая").nullable()
                .col("fee", MONEY, "Комиссия отправителя")
                .col("status", TEXT, "completed / declined").values("completed", "declined")
                .col("created_at", MOMENT, "Момент запроса перевода")
                .col("completed_at", MOMENT, "Момент зачисления (у приостановленных антифродом — позже запроса); "
                        + "у отклонённых — пусто").nullable()
                .col("reference", TEXT, "Назначение — ключ точки (номер заказа «Кременъ», id платежа «Свартальвхейма», "
                        + "номер покупки «Вигрида», номер заказа билетов «Девяти миров») или номер договора").nullable()
                .pk("id").index("sender_account_id").index("recipient_account_id").orderBy("id"));
        s.add(Table.of("account_entries", MONEY_GROUP, "Проводки: каждое движение денег по счёту и остаток после него")
                .title("Проводки").rows("≈ 144 млн")
                .col("id", BIGINT, "Проводка")
                .col("account_id", BIGINT, "Счёт").ref("accounts")
                .col("posted_at", MOMENT, "Момент")
                .col("amount", MONEY, "Сумма: приход — плюс, расход — минус")
                .col("balance_after", MONEY, "Остаток после проводки")
                .col("kind", TEXT, "Что за движение").values(ENTRY_KINDS)
                .col("operation_id", BIGINT, "Операция по карте").nullable().ref("card_operations")
                .col("transfer_id", BIGINT, "Перевод").nullable().ref("transfers")
                .pk("id").index("account_id").orderBy("id"));
    }
}
