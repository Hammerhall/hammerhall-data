package io.hammerhall.data.crp.changes;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.JSON;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблица расширения (модуль {@code raw}): запросы наблюдателя биржи к узлам сетей и ответы — сырые тела (JSON).
 * Группа схемы — последняя: прежние таблицы и их порядок не меняются.
 */
public final class ChangesTables {
    public static final String GROUP = "changes";
    public static final String[] METHODS = {"gettransaction", "eth_getTransactionReceipt"};

    private ChangesTables() {
    }

    public static void define(Schema s) {
        s.group(GROUP, "Ответы узлов сети");
        s.add(Table.of("chain_payloads", GROUP, "Запросы наблюдателя биржи к своим узлам о транзакциях депозитов и выводов и "
                        + "ответы — как ушли и пришли (JSON): подтверждения, блок, выпавший блок")
                .title("Ответы узлов").rows("≈ 1,7 млн")
                .col("id", BIGINT, "Запрос — по моменту")
                .col("deposit_id", BIGINT, "Депозит — если запрос о нём").nullable().ref("deposits")
                .col("withdrawal_id", BIGINT, "Вывод — если запрос о нём").nullable().ref("withdrawals")
                .col("chain", TEXT, "Сеть узла").ref("chains")
                .col("txid", TEXT, "Транзакция (как в deposits.txid, withdrawals.txid) — не настоящая")
                .col("method", TEXT, "Метод: gettransaction (узел биткоина, JSON-RPC 1.0) или eth_getTransactionReceipt "
                        + "пачкой с eth_blockNumber (узел эфира, JSON-RPC 2.0)").values(METHODS)
                .col("called_at", MOMENT, "Запрос отправлен")
                .col("called_ms", SMALLINT, "Миллисекунды запроса (0–999)")
                .col("latency_ms", INT, "Время ответа, мс")
                .col("confirmations", INT, "Подтверждений в ответе: у эфира — eth_blockNumber − blockNumber + 1; 0 — "
                        + "транзакция ещё не в блоке")
                .col("block_height", BIGINT, "Высота блока транзакции в ответе; NULL — не в блоке").nullable()
                .col("block_hash", TEXT, "Хеш блока в ответе (у биткоина — blocks.hash, в том числе сироты); NULL — не в "
                        + "блоке").nullable()
                .col("request", JSON, "Тело запроса (JSON)")
                .col("response", JSON, "Тело ответа (JSON)")
                .pk("id").index("deposit_id").index("withdrawal_id").index("txid").orderBy("id")
                .check("one_op", "(deposit_id IS NULL) <> (withdrawal_id IS NULL)")
                .check("ms", "called_ms >= 0 AND called_ms <= 999 AND latency_ms > 0")
                .check("block", "(block_height IS NULL) = (block_hash IS NULL) AND confirmations >= 0"
                        + " AND (block_height IS NOT NULL OR confirmations = 0)"));
    }
}
