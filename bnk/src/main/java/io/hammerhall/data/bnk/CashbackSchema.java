package io.hammerhall.data.bnk;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class CashbackSchema {
    private CashbackSchema() {
    }

    static void addTo(Schema schema) {
        schema.group("cashback", "Категории и регистр кешбэка");
        schema.add(Table.of("cashback_rules", "cashback", "Учебные ставки кешбэка по MCC").title("Категории кешбэка")
                .col("mcc", INT, "Код категории торговой точки")
                .col("category", TEXT, "Категория")
                .col("rate_bps", INT, "Ставка в базисных пунктах")
                .pk("mcc").check("rate", "rate_bps BETWEEN 0 AND 10000"));

        schema.add(Table.of("cashback_months", "cashback", "Кешбэк клиента за исходный расчётный месяц").title("Кешбэк по месяцам")
                .col("client_id", INT, "Клиент").ref("clients")
                .col("month_start", DATE, "Первое число месяца покупки по Москве")
                .col("cap_kop", BIGINT, "Лимит на клиента за месяц, копейки")
                .col("earned_kop", BIGINT, "Начислено, копейки")
                .col("reversed_kop", BIGINT, "Скорректировано возвратами, копейки без знака")
                .col("net_kop", BIGINT, "Итог, копейки")
                .pk("client_id", "month_start")
                .check("amounts", "cap_kop > 0 AND earned_kop >= 0 AND reversed_kop >= 0"
                        + " AND net_kop = earned_kop - reversed_kop AND net_kop BETWEEN 0 AND cap_kop"));

        schema.add(Table.of("cashback_events", "cashback", "Начисления и отмены начислений при возврате").title("Журнал кешбэка")
                .col("id", BIGINT, "Строка регистра")
                .col("client_id", INT, "Клиент")
                .col("month_start", DATE, "Месяц исходной покупки")
                .col("card_operation_id", BIGINT, "Покупка, возврат или отмена").ref("card_operations")
                .col("purchase_id", BIGINT, "Исходная покупка").ref("card_operations")
                .col("mcc", INT, "Код категории исходной покупки").ref("cashback_rules")
                .col("occurred_at", MOMENT, "Время карточной операции")
                .col("kind", TEXT, "Тип движения кешбэка").values("earned", "reversed")
                .col("purchase_amount_kop", BIGINT, "Сумма покупки либо привязанная к ней часть возврата, копейки")
                .col("delta_kop", BIGINT, "Изменение кешбэка, копейки со знаком")
                .pk("id").unique("card_operation_id", "purchase_id")
                .fk(List.of("client_id", "month_start"), "cashback_months")
                .index("purchase_id").index("client_id", "month_start", "id")
                .check("movement", "purchase_amount_kop > 0"
                        + " AND ((kind = 'earned' AND card_operation_id = purchase_id AND delta_kop >= 0)"
                        + " OR (kind = 'reversed' AND card_operation_id <> purchase_id AND delta_kop <= 0))"));
    }
}
