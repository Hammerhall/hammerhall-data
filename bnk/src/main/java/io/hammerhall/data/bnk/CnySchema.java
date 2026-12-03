package io.hammerhall.data.bnk;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class CnySchema {
    private CnySchema() {
    }

    static void addTo(Schema schema) {
        schema.group("cny", "Юаневые счета и валютные операции");
        schema.add(Table.of("cny_fx_rates", "cny", "Синтетический ежедневный курс RUB за CNY").title("Курс юаня")
                .col("rate_on", DATE, "Дата котировки по UTC")
                .col("rub_per_cny", DECIMAL, "Рублей за юань").scale(14, 6)
                .pk("rate_on").check("positive", "rub_per_cny > 0"));

        schema.add(Table.of("cny_accounts", "cny", "Учебные юаневые счета «Драупнира»").title("Юаневые счета")
                .col("id", INT, "Юаневый счёт")
                .col("client_id", INT, "Клиент").ref("clients")
                .col("bank_id", INT, "Банк").ref("banks")
                .col("mask", TEXT, "Маска счёта")
                .col("opened_at", MOMENT, "Время открытия")
                .col("rub_balance_kop", BIGINT, "Рублёвый расчётный остаток, копейки")
                .col("cny_balance_minor", BIGINT, "Остаток в сотых долях юаня")
                .pk("id").unique("client_id")
                .check("balances", "rub_balance_kop >= 0 AND cny_balance_minor >= 0"));

        schema.add(Table.of("cny_operations", "cny", "Парные валютные движения и переводы в юанях").title("Операции с юанями")
                .col("id", BIGINT, "Операция")
                .col("cny_account_id", INT, "Юаневый счёт").ref("cny_accounts")
                .col("occurred_at", MOMENT, "Время операции")
                .col("kind", TEXT, "Операция").values("rub_funding", "buy_cny", "sell_cny", "cny_incoming", "cny_outgoing")
                .col("rate_on", DATE, "Котировка для конвертации").ref("cny_fx_rates").nullable()
                .col("counterparty_bank_id", INT, "Банк второй стороны перевода").ref("banks").nullable()
                .col("rub_delta_kop", BIGINT, "Изменение рублёвого остатка, копейки")
                .col("cny_delta_minor", BIGINT, "Изменение валютного остатка, сотые доли юаня")
                .col("rub_balance_after_kop", BIGINT, "Рублёвый остаток сразу после операции")
                .col("cny_balance_after_minor", BIGINT, "Юаневый остаток сразу после операции")
                .pk("id").index("cny_account_id", "occurred_at", "id").index("kind", "occurred_at")
                .check("balances", "rub_balance_after_kop >= 0 AND cny_balance_after_minor >= 0")
                .check("links", "(rate_on IS NOT NULL) = (kind IN ('buy_cny', 'sell_cny'))"
                        + " AND (counterparty_bank_id IS NOT NULL) = (kind IN ('cny_incoming', 'cny_outgoing'))")
                .check("movement", """
                        (kind = 'rub_funding' AND rub_delta_kop > 0 AND cny_delta_minor = 0) OR
                        (kind = 'buy_cny' AND rub_delta_kop < 0 AND cny_delta_minor > 0) OR
                        (kind = 'sell_cny' AND rub_delta_kop > 0 AND cny_delta_minor < 0) OR
                        (kind = 'cny_incoming' AND rub_delta_kop = 0 AND cny_delta_minor > 0) OR
                        (kind = 'cny_outgoing' AND rub_delta_kop = 0 AND cny_delta_minor < 0)
                        """.strip()));
    }
}
