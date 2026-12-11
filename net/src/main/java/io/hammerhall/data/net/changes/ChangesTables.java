package io.hammerhall.data.net.changes;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.JSON;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблица расширения (модуль {@code raw}): вебхуки тревог Alertmanager — сырые тела (JSON). Группа схемы — последняя:
 * прежние таблицы и их порядок не меняются.
 */
public final class ChangesTables {
    public static final String GROUP = "changes";
    public static final String[] KINDS = {"firing", "repeat", "resolved"};
    public static final String[] REPLICAS = {"am-0", "am-1"};

    private ChangesTables() {
    }

    public static void define(Schema s) {
        s.group(GROUP, "Вебхуки тревог");
        s.add(Table.of("alert_webhooks", GROUP, "Вебхуки тревог Alertmanager (формат version 4): каждая отправка группы "
                        + "получателю — загорелась, повтор каждые 4 ч, погасла; тело — как ушло (JSON)")
                .title("Вебхуки тревог").rows("≈ 0,11 млн во всех профилях")
                .col("id", INT, "Отправка — по моменту")
                .col("alert_id", INT, "Тревога (группа — одна тревога: правило и то, на чём оно горит)").ref("alerts")
                .col("kind", TEXT, "firing — загорелась (в секунду срабатывания), repeat — повтор каждые 4 ч, пока горит, "
                        + "resolved — погасла (на ближайшем такте группы, раз в 5 мин)").values(KINDS)
                .col("receiver", TEXT, "Получатель: <команда>-pager (тревоги page) или <команда>-tickets (ticket)")
                .col("group_key", TEXT, "Ключ группы (groupKey тела): метки группировки, без кавычек")
                .col("replica", TEXT, "Реплика Alertmanager (пара высокой доступности), отправившая вебхук")
                .values(REPLICAS)
                .col("sent_at", MOMENT, "Отправлено")
                .col("sent_ms", SMALLINT, "Миллисекунды отправки (0–999)")
                .col("body", JSON, "Тело запроса как ушло (JSON): receiver, status, alerts, groupLabels, commonLabels, "
                        + "commonAnnotations, externalURL, version, groupKey, truncatedAlerts")
                .pk("id").index("alert_id").orderBy("id")
                .check("ms", "sent_ms >= 0 AND sent_ms <= 999"));
    }
}
