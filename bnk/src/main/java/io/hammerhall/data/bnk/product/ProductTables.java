package io.hammerhall.data.bnk.product;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблицы продуктов: кредиты, сбережения, вход и антифрод. Счёт продукта — строка {@code accounts} своего вида
 * ({@code credit_card}, {@code loan}, {@code deposit}, {@code savings}, {@code fx}); движение денег — обычные переводы и
 * проводки; здесь — условия и расписания. Пишут поведения пакета {@code product} через {@code Exec.View#row}.
 */
public final class ProductTables {
    public static final String CREDIT = "credit";
    public static final String SAVINGS = "savings";
    public static final String SECURITY = "security";

    private ProductTables() {
    }

    public static void define(Schema s) {
        s.group(CREDIT, "Кредиты: кредитные карты и потребкредиты");
        s.add(Table.of("credit_cards", CREDIT, "Условия кредитных карт: лимит, льготный период, ставка, минимальный платёж")
                .title("Кредитные карты").rows("≈ 56 тыс.")
                .col("account_id", BIGINT, "Счёт кредитной карты (accounts.kind = credit_card)").ref("accounts")
                .col("client_id", BIGINT, "Клиент").ref("clients")
                .col("credit_limit", MONEY, "Кредитный лимит")
                .col("grace_days", INT, "Льготный период, дней (от начала расчётного периода до срока платежа)")
                .col("rate_pct", DECIMAL, "Ставка вне льготного периода, % годовых").scale(6, 2)
                .col("min_payment_pct", DECIMAL, "Минимальный платёж, % задолженности").scale(6, 2)
                .col("opened_on", DATE, "Открыта")
                .col("closed_on", DATE, "Закрыта").nullable()
                .pk("account_id").index("client_id").orderBy("account_id"));
        s.add(Table.of("card_statements", CREDIT, "Выписки по кредитным картам: долг на конец периода, минимальный платёж, "
                        + "срок, что заплачено, проценты, просрочка")
                .title("Выписки по кредиткам").rows("≈ 710 тыс.")
                .col("id", BIGINT, "Выписка")
                .col("account_id", BIGINT, "Счёт кредитной карты").ref("accounts")
                .col("period_from", DATE, "Начало расчётного периода")
                .col("period_to", DATE, "Конец расчётного периода (включительно)")
                .col("debt", MONEY, "Долг на конец периода")
                .col("min_payment", MONEY, "Минимальный платёж")
                .col("due_on", DATE, "Срок платежа")
                .col("paid", MONEY, "Заплачено к сроку")
                .col("paid_in_full", BOOL, "Долг погашен к сроку — проценты не начислены")
                .col("interest", MONEY, "Проценты, начисленные по этой выписке")
                .col("overdue_days", INT, "Дней просрочки минимального платежа (0 — нет)")
                .pk("id").index("account_id").orderBy("id"));
        s.add(Table.of("loans", CREDIT, "Потребительские кредиты: сумма, ставка, срок, выдача на текущий счёт")
                .title("Кредиты").rows("≈ 45 тыс.")
                .col("id", BIGINT, "Кредит")
                .col("account_id", BIGINT, "Ссудный счёт (accounts.kind = loan)").ref("accounts")
                .col("client_id", BIGINT, "Заёмщик").ref("clients")
                .col("principal", MONEY, "Сумма кредита")
                .col("rate_pct", DECIMAL, "Ставка, % годовых").scale(6, 2)
                .col("term_months", INT, "Срок, месяцев")
                .col("issued_on", DATE, "Выдан")
                .col("purpose", TEXT, "Цель: consumer, car, renovation, education, refinance")
                .values("consumer", "car", "renovation", "education", "refinance")
                .col("status", TEXT, "На «сейчас»: active, repaid, overdue, written_off")
                .values("active", "repaid", "overdue", "written_off")
                .pk("id").index("client_id").orderBy("id"));
        s.add(Table.of("loan_payments", CREDIT, "График платежей по кредитам — аннуитет; оплата, просрочка; будущие строки — "
                        + "без оплаты")
                .title("График платежей").rows("≈ 1,5 млн")
                .col("id", BIGINT, "Строка графика")
                .col("loan_id", BIGINT, "Кредит").ref("loans")
                .col("n", INT, "Номер платежа")
                .col("due_on", DATE, "Срок")
                .col("principal", MONEY, "Основной долг")
                .col("interest", MONEY, "Проценты")
                .col("total", MONEY, "Платёж")
                .col("paid_at", MOMENT, "Оплачен").nullable()
                .col("transfer_id", BIGINT, "Перевод в погашение").nullable().ref("transfers")
                .col("overdue_days", INT, "Дней просрочки (0 — вовремя)")
                .pk("id").unique("loan_id", "n").orderBy("id"));
        s.group(SAVINGS, "Сбережения и валюта");
        s.add(Table.of("deposits", SAVINGS, "Вклады: сумма, ставка от ключевой, срок, капитализация; накопительные счета — "
                        + "без строки здесь, проценты — переводами вида interest")
                .title("Вклады").rows("≈ 24 тыс.")
                .col("id", BIGINT, "Вклад")
                .col("account_id", BIGINT, "Счёт вклада (accounts.kind = deposit)").ref("accounts")
                .col("client_id", BIGINT, "Вкладчик").ref("clients")
                .col("amount", MONEY, "Сумма вклада")
                .col("rate_pct", DECIMAL, "Ставка, % годовых").scale(6, 2)
                .col("term_months", INT, "Срок, месяцев")
                .col("opened_on", DATE, "Открыт")
                .col("matures_on", DATE, "Срок окончания")
                .col("capitalization", BOOL, "Проценты прибавляются ко вкладу ежемесячно")
                .col("status", TEXT, "На «сейчас»: active, matured, closed_early").values("active", "matured", "closed_early")
                .pk("id").index("client_id").orderBy("id"));
        s.add(Table.of("cashback", SAVINGS, "Кешбэк за месяц по категориям: сколько потрачено, ставка, начислено, перевод")
                .title("Кешбэк").rows("≈ 7,8 млн")
                .col("id", BIGINT, "Начисление")
                .col("client_id", BIGINT, "Клиент").ref("clients")
                .col("account_id", BIGINT, "Счёт, куда зачислен").ref("accounts")
                .col("month", DATE, "Месяц (первое число)")
                .col("category", TEXT, "Категория MCC (mcc.category)")
                .col("spent", MONEY, "Покупок в категории за месяц")
                .col("rate_pct", DECIMAL, "Ставка кешбэка, %").scale(6, 2)
                .col("amount", MONEY, "Начислено")
                .col("transfer_id", BIGINT, "Зачисление").nullable().ref("transfers")
                .pk("id").index("client_id").orderBy("id"));
        s.group(SECURITY, "Вход и антифрод");
        s.add(Table.of("devices", SECURITY, "Устройства клиентов: приложение и браузер")
                .title("Устройства").rows("≈ 700 тыс.")
                .col("id", BIGINT, "Устройство")
                .col("client_id", BIGINT, "Клиент").ref("clients")
                .col("platform", TEXT, "ios, android, web").values("ios", "android", "web")
                .col("first_seen_at", MOMENT, "Первый вход")
                .col("trusted", BOOL, "Подтверждено клиентом")
                .pk("id").index("client_id").orderBy("id"));
        s.add(Table.of("logins", SECURITY, "Входы в приложение и интернет-банк: успешные, неудачные, заблокированные")
                .title("Входы").rows("≈ 16 млн")
                .col("id", BIGINT, "Вход")
                .col("client_id", BIGINT, "Клиент").ref("clients")
                .col("device_id", BIGINT, "Устройство").ref("devices")
                .col("at", MOMENT, "Момент")
                .col("result", TEXT, "success, wrong_password, blocked").values("success", "wrong_password", "blocked")
                .col("country_code", TEXT, "Страна по адресу входа — ISO 3166-1 alpha-3")
                .pk("id").index("client_id").orderBy("id"));
        s.add(Table.of("fraud_checks", SECURITY, "Решения антифрода по переводам: приостановка на два дня, отказ, причина "
                        + "(учебные правила по мотивам 161-ФЗ)")
                .title("Проверки антифрода").rows("≈ 7,3 тыс.")
                .col("id", BIGINT, "Проверка")
                .col("transfer_id", BIGINT, "Перевод").ref("transfers")
                .col("client_id", BIGINT, "Отправитель").ref("clients")
                .col("rule", TEXT, "Признак: cb_base, new_recipient_after_self, dropper_pattern, unusual_amount, "
                        + "social_engineering")
                .values("cb_base", "new_recipient_after_self", "dropper_pattern", "unusual_amount", "social_engineering")
                .col("decision", TEXT, "suspend — держать два дня, refuse — отказ").values("suspend", "refuse")
                .col("decided_at", MOMENT, "Решение")
                .col("outcome", TEXT, "released — исполнен после проверки, cancelled — отменён клиентом, refused — отказ")
                .values("released", "cancelled", "refused")
                .pk("id").index("transfer_id").orderBy("id"));
    }
}
