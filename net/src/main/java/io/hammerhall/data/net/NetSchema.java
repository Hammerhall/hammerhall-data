package io.hammerhall.data.net;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class NetSchema {
    private NetSchema() {
    }

    static Schema build() {
        return new Schema(NetDataset.CODE, NetDataset.VERSION)
                .group("network", "Сеть и серверы")
                .add(Table.of("services", "network", "Справочник наблюдаемых сервисов").title("Сервисы")
                        .col("id", INT, "Код сервиса")
                        .col("name", TEXT, "Короткое имя сервиса").pk("id").unique("name"))
                .add(Table.of("nodes", "network", "Узлы сервиса в зонах").title("Узлы")
                        .col("id", INT, "Код узла")
                        .col("service_id", INT, "Сервис узла").ref("services")
                        .col("name", TEXT, "Имя узла")
                        .col("zone", TEXT, "Зона узла").values("north", "central", "south")
                        .pk("id").unique("name").index("service_id", "zone"))
                .add(Table.of("incidents", "network", "Интервалы деградации или потери ответа").title("Инциденты")
                        .col("id", INT, "Код инцидента")
                        .col("node_id", INT, "Узел сбоя").ref("nodes")
                        .col("started_at", MOMENT, "Первая проблемная проверка")
                        .col("resolved_at", MOMENT, "Первая успешная проверка после сбоя")
                        .col("cause", TEXT, "Причина сбоя").values("queue_saturation", "process_restart")
                        .pk("id").unique("node_id", "started_at").check("period", "started_at < resolved_at"))
                .add(Table.of("checks", "network", "Периодические опросы узлов").title("Проверки")
                        .col("node_id", INT, "Проверяемый узел").ref("nodes")
                        .col("checked_at", MOMENT, "Время опроса")
                        .col("status", TEXT, "Результат").values("ok", "slow", "timeout")
                        .col("latency_ms", INT, "Время ответа, мс").nullable()
                        .col("incident_id", INT, "Активный инцидент").ref("incidents").nullable()
                        .pk("node_id", "checked_at").index("incident_id")
                        .check("latency", "(status = 'timeout' AND latency_ms IS NULL) OR "
                                + "(status <> 'timeout' AND latency_ms IS NOT NULL AND latency_ms > 0)")
                        .check("incident", "(status = 'ok') = (incident_id IS NULL)"))
                .add(Table.of("logs", "network", "Записи журнала с привязкой к опросу узла").title("Журналы")
                        .col("node_id", INT, "Узел записи")
                        .col("logged_at", MOMENT, "Время записи")
                        .col("level", TEXT, "Уровень").values("info", "warn", "error")
                        .col("event", TEXT, "Тип события").values("heartbeat", "slow_response", "probe_timeout", "recovered")
                        .col("incident_id", INT, "Связанный инцидент").ref("incidents").nullable()
                        .pk("node_id", "logged_at").fk(List.of("node_id", "logged_at"), "checks")
                        .check("incident", "(event = 'heartbeat') = (incident_id IS NULL)"));
    }
}
