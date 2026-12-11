package io.hammerhall.data.crp.changes;

import java.util.List;
import java.util.Map;

/** Раздел SOURCE.md об ответах узлов сети; пусто, если таблицы расширения в прогоне нет. */
public final class ChangesDocs {
    private ChangesDocs() {
    }

    public static String section(List<Map<String, Object>> files) {
        boolean has = false;
        for (Map<String, Object> f : files) if ("chain_payloads".equals(f.get("table"))) has = true;
        if (!has) return "";
        return """
                ## Ответы узлов сети

                `chain_payloads` — запросы наблюдателя биржи к своим узлам о транзакциях депозитов и выводов и ответы,
                как ушли и пришли (JSON); ключевые поля ответа продублированы столбцами (`confirmations`, `block_height`,
                `block_hash`). Всё — поверх выпущенных депозитов, выводов и блоков и сходится с ними. Узел биржи —
                московский (`block_seen.node` = `msk`): по нему биржа считает подтверждения.

                * Биткоин — `gettransaction` (JSON-RPC 1.0): сумма и комиссия — числом с 8 знаками (у вывода — со знаком
                  минус, комиссия = `withdrawals.network_fee`), подтверждения, блок (`blockhash` = `blocks.hash`,
                  `blockheight`, `blocktime` = `mined_at`), адрес в `details`. Эфир — пачка `eth_getTransactionReceipt` и
                  `eth_blockNumber` (JSON-RPC 2.0): квитанция сокращена (без журналов событий), числа — строкой `0x…`,
                  у токенов `to` — адрес контракта токена; подтверждения = `eth_blockNumber` − `blockNumber` + 1, номер
                  последнего блока — по расписанию слотов по 12 с.
                * Депозит — запрос в момент, когда набрано N подтверждений (`deposits.confirmed_at`): в ответе ровно N
                  (`chains.confirmations`) и блок депозита; не набрано к «сейчас» — последний опрос (раз в минуту):
                  сколько есть, не в блоке — 0 и без блока. Депозит, побывавший в блоке-сироте (`orphaned_block_id`), —
                  ещё запрос через секунду после того, как узел увидел сироту: 1 подтверждение в **выпавшем блоке**;
                  у зачисления по ветке-сироте блок ответа — сирота (`blocks.is_main` = `f`).
                * Отправленный вывод (`withdrawals.txid` есть) — так же: в момент подтверждения или последний опрос.

                Хеши блоков эфира и адреса контрактов токенов, как и все адреса и хеши набора, — заведомо не настоящие
                (`hammerhall` внутри): ни один не проходит проверку форматов биткоина и эфира.

                """;
    }
}
