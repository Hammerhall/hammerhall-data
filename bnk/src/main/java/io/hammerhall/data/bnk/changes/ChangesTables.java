package io.hammerhall.data.bnk.changes;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.JSON;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблицы расширения (модули {@code scd} и {@code raw}): история сегмента клиента (SCD2) и сырые запросы и ответы
 * антифрода (JSON). Группа схемы — последняя: прежние таблицы и их порядок не меняются.
 */
public final class ChangesTables {
    public static final String GROUP = "changes";
    public static final String[] SEGMENTS = {"mass", "affluent", "premium", "private"};

    private ChangesTables() {
    }

    public static void define(Schema s) {
        s.group(GROUP, "История сегментов и ответы антифрода");
        s.add(Table.of("client_segments", GROUP, "История сегмента клиента (SCD2): сегмент на 1-е число месяца по среднему "
                        + "дневному остатку прошлого месяца в валюте банка; версия — сутки [valid_from, valid_to)")
                .title("Сегменты клиентов").rows("≈ 1 млн")
                .col("segment_sk", BIGINT, "Суррогатный ключ версии: по началу действия, затем по клиенту")
                .col("client_id", BIGINT, "Клиент").ref("clients")
                .col("version", SMALLINT, "Номер версии клиента: 1, 2, …")
                .col("segment", TEXT, "Сегмент — по среднему остатку и порогам валюты банка (README)")
                .values(SEGMENTS)
                .col("avg_balance", MONEY, "Средний дневной остаток прошлого месяца, по которому назначен сегмент, в валюте "
                        + "банка: остатки на конец суток по Москве текущих, накопительных, вкладных и валютных счетов (кредиты — "
                        + "нет), валютные — по курсу дня; NULL — версия 1 нового клиента (mass до первого пересчёта)")
                .nullable()
                .col("currency", TEXT, "Валюта банка (banks.currency) — валюта остатка и порогов")
                .col("valid_from", DATE, "Действует с (включительно): у версии 1 — день, когда стал клиентом (joined_on), "
                        + "дальше — 1-е число месяца")
                .col("valid_to", DATE, "Действует до (не включая); NULL — версия на «сейчас»").nullable()
                .col("is_current", BOOL, "Версия на «сейчас»: valid_to пусто")
                .pk("segment_sk").unique("client_id", "version").unique("client_id", "valid_from").index("client_id")
                .orderBy("segment_sk")
                .check("interval", "valid_to IS NULL OR valid_to > valid_from")
                .check("current", "is_current = (valid_to IS NULL)")
                .check("balance", "avg_balance IS NULL OR avg_balance >= 0")
                .check("first", "version = 1 OR avg_balance IS NOT NULL"));
        s.add(Table.of("fraud_payloads", GROUP, "Запрос к антифроду и его ответ — как ушли и пришли (JSON): 1 : 1 с "
                        + "fraud_checks; признаки перевода, сработавшие правила, оценка")
                .title("Ответы антифрода").rows("≈ 7,3 тыс.")
                .col("fraud_check_id", BIGINT, "Проверка (fraud_checks.id)").ref("fraud_checks")
                .col("transfer_id", BIGINT, "Перевод (fraud_checks.transfer_id)").ref("transfers")
                .col("request_id", TEXT, "Номер запроса (request_id в обоих телах)")
                .col("requested_at", MOMENT, "Запрос — в момент запроса перевода (transfers.created_at = fraud_checks.decided_at)")
                .col("requested_ms", SMALLINT, "Миллисекунды запроса (0–999)")
                .col("latency_ms", INT, "Время ответа, мс")
                .col("score", SMALLINT, "Оценка риска 0–1000 (score ответа): 900 и выше — отказ, ниже — приостановка")
                .col("request", JSON, "Тело запроса (JSON): перевод, получатель, клиент, счёт, признаки")
                .col("response", JSON, "Тело ответа (JSON): решение, оценка, сработавшее правило, сигналы, срок удержания")
                .pk("fraud_check_id").unique("request_id").index("transfer_id").orderBy("fraud_check_id")
                .check("ms", "requested_ms >= 0 AND requested_ms <= 999 AND latency_ms > 0")
                .check("score", "score >= 0 AND score <= 1000"));
    }
}
