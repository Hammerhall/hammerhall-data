package io.hammerhall.data.net;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class NetSchema {
    private NetSchema() {
    }

    static Schema build() {
        Schema schema = new Schema(NetDataset.CODE, NetDataset.VERSION)
                .group("network", "Сеть и серверы")
                .group("traffic", "Адресация и сетевые события")
                .group("cdn", "Доставка видео")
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
                        .check("incident", "(event = 'heartbeat') = (incident_id IS NULL)"))
                .add(Table.of("probe_attempts", "network", "Попытки опроса с повторами и общим дедлайном").title("Попытки опроса")
                        .col("node_id", INT, "Опрос узла")
                        .col("checked_at", MOMENT, "Время начала серии попыток")
                        .col("attempt", INT, "Номер попытки")
                        .col("offset_ms", INT, "Смещение от начала серии, мс")
                        .col("duration_ms", INT, "Длительность, мс").nullable()
                        .col("status", TEXT, "Результат попытки").values("ok", "slow", "timeout", "cancelled")
                        .pk("node_id", "checked_at", "attempt").fk(List.of("node_id", "checked_at"), "checks")
                        .check("deadline", "attempt BETWEEN 1 AND 3 AND offset_ms >= 0 "
                                + "AND offset_ms + COALESCE(duration_ms, 0) <= 5000")
                        .check("outcome", "(status = 'cancelled' AND duration_ms IS NULL) OR "
                                + "(status <> 'cancelled' AND duration_ms IS NOT NULL AND duration_ms > 0)"))
                .add(Table.of("node_metrics", "network", "Метрики узла с пропусками во время перезапусков").title("Метрики узлов")
                        .col("node_id", INT, "Узел")
                        .col("sampled_at", MOMENT, "Время замера")
                        .col("cpu_pct", INT, "Загрузка CPU, проценты")
                        .col("queue_depth", INT, "Глубина очереди")
                        .col("memory_pct", INT, "Использование памяти, проценты")
                        .pk("node_id", "sampled_at").fk(List.of("node_id", "sampled_at"), "checks")
                        .check("values", "cpu_pct BETWEEN 0 AND 100 AND memory_pct BETWEEN 0 AND 100 AND queue_depth >= 0"));
        return traffic(schema);
    }

    private static Schema traffic(Schema schema) {
        return schema
                .add(Table.of("subnets", "traffic", "Диапазоны маршрутизации с вложенными префиксами").title("Подсети")
                        .col("id", INT, "Код подсети")
                        .col("parent_id", INT, "Родительский префикс").ref("subnets").nullable()
                        .col("cidr", TEXT, "Префикс IPv4 в записи CIDR").unique("cidr")
                        .col("prefix_length", INT, "Длина префикса в битах")
                        .col("first_ip_u32", BIGINT, "Начало диапазона")
                        .col("last_ip_u32", BIGINT, "Конец включительно")
                        .pk("id")
                        .check("range", "prefix_length BETWEEN 0 AND 32 AND first_ip_u32 >= 0 "
                                + "AND first_ip_u32 <= last_ip_u32 AND last_ip_u32 <= 4294967295"))
                .add(Table.of("node_addresses", "traffic", "IPv4 узлов и наиболее точные маршруты").title("Адреса узлов")
                        .col("node_id", INT, "Узел").ref("nodes")
                        .col("ipv4", TEXT, "Адрес IPv4")
                        .col("ipv4_u32", BIGINT, "Адрес как беззнаковое 32-битное число")
                        .col("subnet_id", INT, "Самая точная подсеть").ref("subnets")
                        .pk("node_id").unique("ipv4_u32"))
                .add(Table.of("network_events", "traffic", "Синтетические события TCP и DNS с временем получения").title("Сетевые события")
                        .col("node_id", INT, "Узел наблюдения").ref("nodes")
                        .col("id", INT, "Номер записи на узле")
                        .col("event_at", MOMENT, "Время события")
                        .col("received_at", MOMENT, "Время получения записи")
                        .col("transport", TEXT, "Транспортный протокол").values("tcp", "udp")
                        .col("src_ipv4_u32", BIGINT, "Адрес отправителя, unsigned IPv4")
                        .col("src_port", INT, "Порт отправителя")
                        .col("dst_ipv4_u32", BIGINT, "Адрес получателя, unsigned IPv4")
                        .col("dst_port", INT, "Порт получателя")
                        .col("event", TEXT, "Тип события").values("syn", "syn_ack", "ack", "data", "fin", "reset", "dns_query", "dns_reply")
                        .col("bytes", INT, "Объём условного пакета в байтах")
                        .col("dns_name", TEXT, "Имя в DNS-запросе или ответе").nullable()
                        .pk("node_id", "id").index("event_at").index("received_at")
                        .check("arrival", "received_at >= event_at")
                        .check("transport_dns", "(transport = 'udp') = (dns_name IS NOT NULL)")
                        .check("endpoints", "src_port BETWEEN 1 AND 65535 AND dst_port BETWEEN 1 AND 65535 "
                                + "AND src_ipv4_u32 BETWEEN 0 AND 4294967295 AND dst_ipv4_u32 BETWEEN 0 AND 4294967295"))
                .add(Table.of("cdn_edges", "cdn", "Узлы доставки видео с городом из выпуска World").title("Узлы доставки")
                        .col("node_id", INT, "Узел доставки").ref("nodes")
                        .col("city_id", INT, "Город World (GeoNames)")
                        .col("city_name", TEXT, "Название города из World").source("GeoNames через wld-data-v1").verbatimSource()
                        .pk("node_id"))
                .add(Table.of("cdn_requests", "cdn", "Запросы сегментов видео на пограничных узлах").title("Запросы видео")
                        .col("node_id", INT, "Пограничный узел").ref("cdn_edges")
                        .col("requested_at", MOMENT, "Время обращения")
                        .col("received_at", MOMENT, "Время получения записи о запросе")
                        .col("client_ipv4_u32", BIGINT, "Адрес клиента из документационного диапазона")
                        .col("video_id", INT, "Учебный идентификатор видео")
                        .col("segment_no", INT, "Номер сегмента видео")
                        .col("cache", TEXT, "Результат поиска в кэше").values("hit", "miss")
                        .col("http_status", INT, "HTTP-статус ответа")
                        .col("latency_ms", INT, "Задержка ответа, мс")
                        .col("bytes_sent", INT, "Отправлено байтов")
                        .pk("node_id", "requested_at").index("video_id", "requested_at")
                        .check("result", "received_at >= requested_at AND latency_ms > 0 AND "
                                + "((http_status = 200 AND bytes_sent > 0) OR (http_status = 503 AND bytes_sent = 0))"));
    }
}
