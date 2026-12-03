package io.hammerhall.data.bnk;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class SavingsSchema {
    private SavingsSchema() {
    }

    static void addTo(Schema schema) {
        schema.group("savings", "Вклады и накопительные счета");
        schema.add(Table.of("bank_key_rates", "savings", "Историческая ключевая ставка и учебный сценарий").title("Ключевые ставки")
                .col("effective_on", DATE, "Первый день действия ставки по Москве")
                .col("annual_rate_bps", INT, "Годовая ставка в базисных пунктах")
                .col("source", TEXT, "Происхождение").values("published", "scenario")
                .pk("effective_on").check("positive", "annual_rate_bps > 0"));

        schema.add(Table.of("term_deposits", "savings", "Срочные вклады с фиксированной ставкой").title("Срочные вклады")
                .col("id", INT, "Вклад").col("client_id", INT, "Вкладчик").ref("clients")
                .col("opened_on", DATE, "День открытия")
                .col("matures_on", DATE, "День договорного окончания")
                .col("closed_at", MOMENT, "Время выплаты при закрытии").nullable()
                .col("accrual_end_on", DATE, "Следующий день после последнего в расчёте процентов")
                .col("term_months", INT, "Срок в месяцах")
                .col("principal_kop", BIGINT, "Начальная сумма вклада, копейки")
                .col("key_rate_on", DATE, "Дата действия ключевой ставки на открытие").ref("bank_key_rates")
                .col("spread_bps", INT, "Сколько базисных пунктов вычитается из ключевой ставки при открытии")
                .col("annual_rate_bps", INT, "Фиксированная годовая ставка в базисных пунктах")
                .col("accrued_unpaid_kop", BIGINT, "Начисленные к срезу, но не выплаченные проценты, копейки")
                .col("interest_paid_kop", BIGINT, "Выплаченные проценты, копейки")
                .col("balance_kop", BIGINT, "Проведённый остаток вклада, копейки")
                .pk("id").unique("client_id")
                .check("terms", "term_months > 0 AND principal_kop > 0 AND spread_bps >= 0 AND annual_rate_bps > 0")
                .check("balances", "matures_on > opened_on AND accrual_end_on BETWEEN opened_on AND matures_on AND accrued_unpaid_kop >= 0 AND interest_paid_kop >= 0"
                        + " AND ((closed_at IS NULL AND balance_kop = principal_kop AND interest_paid_kop = 0)"
                        + " OR (closed_at IS NOT NULL AND balance_kop = 0 AND accrued_unpaid_kop = 0))"));

        schema.add(Table.of("deposit_events", "savings", "Открытие, начисление и выплата по вкладу").title("Операции по вкладам")
                .col("id", BIGINT, "Операция").col("deposit_id", INT, "Вклад").ref("term_deposits")
                .col("occurred_at", MOMENT, "Момент проводки")
                .col("kind", TEXT, "Операция").values("funding", "interest", "payout")
                .col("amount_kop", BIGINT, "Изменение остатка со знаком, копейки")
                .col("balance_after_kop", BIGINT, "Остаток после операции, копейки")
                .pk("id").unique("deposit_id", "kind")
                .check("sign", "balance_after_kop >= 0 AND ((kind = 'payout' AND amount_kop < 0) OR (kind <> 'payout' AND amount_kop > 0))"));

        schema.add(Table.of("savings_balances", "savings", "Остатки рублёвых накопительных счетов").title("Накопительные остатки")
                .col("account_id", INT, "Накопительный счёт").ref("accounts")
                .col("spread_bps", INT, "Скидка к действующей ключевой ставке в базисных пунктах")
                .col("principal_kop", BIGINT, "Основной остаток из банковского журнала, копейки")
                .col("capitalized_kop", BIGINT, "Капитализированные проценты на срезе, копейки")
                .col("accrued_unpaid_kop", BIGINT, "Некапитализированные проценты, копейки")
                .col("paid_on_closure_kop", BIGINT, "Проценты, выплаченные при закрытии, копейки")
                .pk("account_id")
                .check("amounts", "spread_bps >= 0 AND principal_kop >= 0 AND capitalized_kop >= 0"
                        + " AND accrued_unpaid_kop >= 0 AND paid_on_closure_kop >= 0"));

        schema.add(Table.of("savings_interest_periods", "savings", "Проценты за неперекрывающиеся периоды").title("Проценты накопительных счетов")
                .col("account_id", INT, "Накопительный счёт").ref("savings_balances")
                .col("period_start", DATE, "Первый включённый день расчёта по Москве")
                .col("period_end", DATE, "Следующий день после последнего в расчёте")
                .col("opening_interest_kop", BIGINT, "Капитализированные проценты на начало периода, копейки")
                .col("interest_kop", BIGINT, "Доход за период, копейки")
                .col("credited_at", MOMENT, "Капитализация или выплата при закрытии").nullable()
                .pk("account_id", "period_start")
                .check("dates", "period_end > period_start AND opening_interest_kop >= 0 AND interest_kop >= 0"));
    }
}
