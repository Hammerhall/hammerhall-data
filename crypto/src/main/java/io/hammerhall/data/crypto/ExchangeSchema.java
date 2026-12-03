package io.hammerhall.data.crypto;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class ExchangeSchema {
    private ExchangeSchema() {
    }

    static Schema build() {
        return new Schema(CryptoDataset.CODE, CryptoDataset.VERSION)
                .group("money", "Активы и расчёты")
                .group("market", "Торги")
                .group("chain", "Учебная цепочка блоков")
                .add(Table.of("assets", "money", "Рубли и торгуемые цифровые активы").title("Активы")
                        .col("code", TEXT, "Код актива")
                        .col("decimals", INT, "Разрядность минимальной единицы").pk("code"))
                .add(Table.of("markets", "market", "Торговые пары с ценой в копейках за лот").title("Торговые пары")
                        .col("id", INT, "Код пары").col("symbol", TEXT, "Обозначение пары")
                        .col("base_asset", TEXT, "Покупаемый базовый актив").ref("assets")
                        .col("quote_asset", TEXT, "Валюта цены").ref("assets")
                        .col("lot_size_minor", BIGINT, "Размер лота в минимальных единицах базового актива")
                        .pk("id").unique("symbol").check("lot", "lot_size_minor > 0"))
                .add(Table.of("exchange_accounts", "money", "Участники биржи со ссылкой на банковский счёт").title("Счета биржи")
                        .col("id", INT, "Код счёта биржи")
                        .col("bank_account_id", BIGINT, "Код рублёвого счёта в наборе банка")
                        .col("bank_client_id", BIGINT, "Код владельца счёта в наборе банка")
                        .pk("id").unique("bank_account_id").unique("bank_client_id"))
                .add(Table.of("fiat_transfers", "money", "Учебное движение рублей между банком и биржей").title("Переводы")
                        .col("id", INT, "Код операции на бирже")
                        .col("account_id", INT, "Счёт биржи").ref("exchange_accounts")
                        .col("bank_reference", TEXT, "Синтетический идентификатор расчёта")
                        .col("occurred_at", MOMENT, "Время расчёта")
                        .col("direction", TEXT, "Направление относительно биржи").values("deposit", "withdrawal")
                        .col("amount_minor", BIGINT, "Сумма в копейках")
                        .pk("id").unique("bank_reference").check("amount", "amount_minor > 0"))
                .add(Table.of("balances", "money", "Остатки до начала и после всех расчётов").title("Остатки")
                        .col("account_id", INT, "Счёт биржи").ref("exchange_accounts")
                        .col("asset_code", TEXT, "Актив").ref("assets")
                        .col("opening_minor", BIGINT, "Начальный остаток")
                        .col("closing_minor", BIGINT, "Конечный остаток")
                        .pk("account_id", "asset_code").check("amounts", "opening_minor >= 0 AND closing_minor >= 0"))
                .add(Table.of("orders", "market", "Лимитные заявки и выполненный объём").title("Заявки")
                        .col("id", INT, "Код заявки")
                        .col("round_no", INT, "Раунд независимого стакана")
                        .col("market_id", INT, "Торговая пара").ref("markets")
                        .col("account_id", INT, "Участник").ref("exchange_accounts")
                        .col("submitted_at", MOMENT, "Момент подачи")
                        .col("side", TEXT, "Сторона заявки").values("buy", "sell")
                        .col("price_minor", BIGINT, "Лимитная цена в копейках за лот")
                        .col("lots", INT, "Запрошено лотов")
                        .col("filled_lots", INT, "Исполнено лотов до снятия остатка")
                        .col("status", TEXT, "Итог заявки").values("filled", "cancelled")
                        .pk("id").index("market_id", "round_no")
                        .check("quantity", "lots > 0 AND filled_lots BETWEEN 0 AND lots AND price_minor > 0")
                        .check("completion", "(status = 'filled') = (filled_lots = lots)"))
                .add(Table.of("trades", "market", "Исполнения на пересечении лимитных цен").title("Сделки")
                        .col("id", INT, "Код исполнения")
                        .col("market_id", INT, "Торговая пара").ref("markets")
                        .col("maker_order_id", INT, "Ранее стоявшая заявка").ref("orders")
                        .col("taker_order_id", INT, "Входящая заявка").ref("orders")
                        .col("executed_at", MOMENT, "Время исполнения")
                        .col("price_minor", BIGINT, "Цена за лот в копейках")
                        .col("lots", INT, "Исполнено лотов")
                        .col("quote_minor", BIGINT, "Сумма сделки в копейках")
                        .pk("id").index("market_id", "executed_at")
                        .check("calculation", "lots > 0 AND price_minor > 0 AND quote_minor = price_minor * lots"))
                .add(Table.of("book_levels", "market", "Стакан после исполнения и до снятия остатка").title("Уровни стакана")
                        .col("market_id", INT, "Торговая пара").ref("markets")
                        .col("round_no", INT, "Раунд торгов")
                        .col("side", TEXT, "Сторона стакана").values("buy", "sell")
                        .col("price_minor", BIGINT, "Цена за лот")
                        .col("snapshot_at", MOMENT, "Момент снимка")
                        .col("lots", INT, "Сумма оставшихся лотов")
                        .pk("market_id", "round_no", "side", "price_minor")
                        .check("positive", "lots > 0 AND price_minor > 0"))
                .add(Table.of("blocks", "chain", "Синтетические блоки основной ветви и конкурирующие блоки").title("Блоки")
                        .col("id", INT, "Синтетический ID блока")
                        .col("parent_id", INT, "Родитель").ref("blocks").nullable()
                        .col("height", INT, "Высота начиная с нуля")
                        .col("observed_at", MOMENT, "Время наблюдения")
                        .col("branch_status", TEXT, "Положение блока").values("canonical", "orphan")
                        .pk("id").unique("height", "branch_status").check("height_valid", "height >= 0"));
    }
}
