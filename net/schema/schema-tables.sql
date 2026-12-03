-- net-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.

-- ======================================================================
-- Сеть и серверы

CREATE TABLE services (
    id   integer NOT NULL,
    name text NOT NULL
);
COMMENT ON TABLE services IS 'Справочник наблюдаемых сервисов';
COMMENT ON COLUMN services.id IS 'Код сервиса';
COMMENT ON COLUMN services.name IS 'Короткое имя сервиса';

CREATE TABLE nodes (
    id         integer NOT NULL,
    service_id integer NOT NULL,
    name       text NOT NULL,
    zone       text NOT NULL
);
COMMENT ON TABLE nodes IS 'Узлы сервиса в зонах';
COMMENT ON COLUMN nodes.id IS 'Код узла';
COMMENT ON COLUMN nodes.service_id IS 'Сервис узла';
COMMENT ON COLUMN nodes.name IS 'Имя узла';
COMMENT ON COLUMN nodes.zone IS 'Зона узла: north, central, south';

CREATE TABLE incidents (
    id          integer NOT NULL,
    node_id     integer NOT NULL,
    started_at  timestamptz NOT NULL,
    resolved_at timestamptz NOT NULL,
    cause       text NOT NULL
);
COMMENT ON TABLE incidents IS 'Интервалы деградации или потери ответа';
COMMENT ON COLUMN incidents.id IS 'Код инцидента';
COMMENT ON COLUMN incidents.node_id IS 'Узел сбоя';
COMMENT ON COLUMN incidents.started_at IS 'Первая проблемная проверка (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.resolved_at IS 'Первая успешная проверка после сбоя (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.cause IS 'Причина сбоя: queue_saturation, process_restart';

CREATE TABLE checks (
    node_id     integer NOT NULL,
    checked_at  timestamptz NOT NULL,
    status      text NOT NULL,
    latency_ms  integer,
    incident_id integer
);
COMMENT ON TABLE checks IS 'Периодические опросы узлов';
COMMENT ON COLUMN checks.node_id IS 'Проверяемый узел';
COMMENT ON COLUMN checks.checked_at IS 'Время опроса (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN checks.status IS 'Результат: ok, slow, timeout';
COMMENT ON COLUMN checks.latency_ms IS 'Время ответа, мс';
COMMENT ON COLUMN checks.incident_id IS 'Активный инцидент';

CREATE TABLE logs (
    node_id     integer NOT NULL,
    logged_at   timestamptz NOT NULL,
    level       text NOT NULL,
    event       text NOT NULL,
    incident_id integer
);
COMMENT ON TABLE logs IS 'Записи журнала с привязкой к опросу узла';
COMMENT ON COLUMN logs.node_id IS 'Узел записи';
COMMENT ON COLUMN logs.logged_at IS 'Время записи (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN logs.level IS 'Уровень: info, warn, error';
COMMENT ON COLUMN logs.event IS 'Тип события: heartbeat, slow_response, probe_timeout, recovered';
COMMENT ON COLUMN logs.incident_id IS 'Связанный инцидент';

CREATE TABLE probe_attempts (
    node_id     integer NOT NULL,
    checked_at  timestamptz NOT NULL,
    attempt     integer NOT NULL,
    offset_ms   integer NOT NULL,
    duration_ms integer,
    status      text NOT NULL
);
COMMENT ON TABLE probe_attempts IS 'Попытки опроса с повторами и общим дедлайном';
COMMENT ON COLUMN probe_attempts.node_id IS 'Опрос узла';
COMMENT ON COLUMN probe_attempts.checked_at IS 'Время начала серии попыток (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN probe_attempts.attempt IS 'Номер попытки';
COMMENT ON COLUMN probe_attempts.offset_ms IS 'Смещение от начала серии, мс';
COMMENT ON COLUMN probe_attempts.duration_ms IS 'Длительность, мс';
COMMENT ON COLUMN probe_attempts.status IS 'Результат попытки: ok, slow, timeout, cancelled';

CREATE TABLE node_metrics (
    node_id     integer NOT NULL,
    sampled_at  timestamptz NOT NULL,
    cpu_pct     integer NOT NULL,
    queue_depth integer NOT NULL,
    memory_pct  integer NOT NULL
);
COMMENT ON TABLE node_metrics IS 'Метрики узла с пропусками во время перезапусков';
COMMENT ON COLUMN node_metrics.node_id IS 'Узел';
COMMENT ON COLUMN node_metrics.sampled_at IS 'Время замера (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN node_metrics.cpu_pct IS 'Загрузка CPU, проценты';
COMMENT ON COLUMN node_metrics.queue_depth IS 'Глубина очереди';
COMMENT ON COLUMN node_metrics.memory_pct IS 'Использование памяти, проценты';

-- ======================================================================
-- Адресация и сетевые события

CREATE TABLE subnets (
    id            integer NOT NULL,
    parent_id     integer,
    cidr          text NOT NULL,
    prefix_length integer NOT NULL,
    first_ip_u32  bigint NOT NULL,
    last_ip_u32   bigint NOT NULL
);
COMMENT ON TABLE subnets IS 'Диапазоны маршрутизации с вложенными префиксами';
COMMENT ON COLUMN subnets.id IS 'Код подсети';
COMMENT ON COLUMN subnets.parent_id IS 'Родительский префикс';
COMMENT ON COLUMN subnets.cidr IS 'Префикс IPv4 в записи CIDR';
COMMENT ON COLUMN subnets.prefix_length IS 'Длина префикса в битах';
COMMENT ON COLUMN subnets.first_ip_u32 IS 'Начало диапазона';
COMMENT ON COLUMN subnets.last_ip_u32 IS 'Конец включительно';

CREATE TABLE node_addresses (
    node_id   integer NOT NULL,
    ipv4      text NOT NULL,
    ipv4_u32  bigint NOT NULL,
    subnet_id integer NOT NULL
);
COMMENT ON TABLE node_addresses IS 'IPv4 узлов и наиболее точные маршруты';
COMMENT ON COLUMN node_addresses.node_id IS 'Узел';
COMMENT ON COLUMN node_addresses.ipv4 IS 'Адрес IPv4';
COMMENT ON COLUMN node_addresses.ipv4_u32 IS 'Адрес как беззнаковое 32-битное число';
COMMENT ON COLUMN node_addresses.subnet_id IS 'Самая точная подсеть';

CREATE TABLE network_events (
    node_id      integer NOT NULL,
    id           integer NOT NULL,
    event_at     timestamptz NOT NULL,
    received_at  timestamptz NOT NULL,
    transport    text NOT NULL,
    src_ipv4_u32 bigint NOT NULL,
    src_port     integer NOT NULL,
    dst_ipv4_u32 bigint NOT NULL,
    dst_port     integer NOT NULL,
    event        text NOT NULL,
    bytes        integer NOT NULL,
    dns_name     text
);
COMMENT ON TABLE network_events IS 'Синтетические события TCP и DNS с временем получения';
COMMENT ON COLUMN network_events.node_id IS 'Узел наблюдения';
COMMENT ON COLUMN network_events.id IS 'Номер записи на узле';
COMMENT ON COLUMN network_events.event_at IS 'Время события (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN network_events.received_at IS 'Время получения записи (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN network_events.transport IS 'Транспортный протокол: tcp, udp';
COMMENT ON COLUMN network_events.src_ipv4_u32 IS 'Адрес отправителя, unsigned IPv4';
COMMENT ON COLUMN network_events.src_port IS 'Порт отправителя';
COMMENT ON COLUMN network_events.dst_ipv4_u32 IS 'Адрес получателя, unsigned IPv4';
COMMENT ON COLUMN network_events.dst_port IS 'Порт получателя';
COMMENT ON COLUMN network_events.event IS 'Тип события: syn, syn_ack, ack, data, fin, reset, dns_query, dns_reply';
COMMENT ON COLUMN network_events.bytes IS 'Объём условного пакета в байтах';
COMMENT ON COLUMN network_events.dns_name IS 'Имя в DNS-запросе или ответе';

-- ======================================================================
-- Доставка видео

CREATE TABLE cdn_edges (
    node_id   integer NOT NULL,
    city_id   integer NOT NULL,
    city_name text NOT NULL
);
COMMENT ON TABLE cdn_edges IS 'Узлы доставки видео с городом из выпуска World';
COMMENT ON COLUMN cdn_edges.node_id IS 'Узел доставки';
COMMENT ON COLUMN cdn_edges.city_id IS 'Город World (GeoNames)';
COMMENT ON COLUMN cdn_edges.city_name IS 'Название города из World';

CREATE TABLE cdn_requests (
    node_id         integer NOT NULL,
    requested_at    timestamptz NOT NULL,
    received_at     timestamptz NOT NULL,
    client_ipv4_u32 bigint NOT NULL,
    video_id        integer NOT NULL,
    segment_no      integer NOT NULL,
    cache           text NOT NULL,
    http_status     integer NOT NULL,
    latency_ms      integer NOT NULL,
    bytes_sent      integer NOT NULL
);
COMMENT ON TABLE cdn_requests IS 'Запросы сегментов видео на пограничных узлах';
COMMENT ON COLUMN cdn_requests.node_id IS 'Пограничный узел';
COMMENT ON COLUMN cdn_requests.requested_at IS 'Время обращения (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cdn_requests.received_at IS 'Время получения записи о запросе (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cdn_requests.client_ipv4_u32 IS 'Адрес клиента из документационного диапазона';
COMMENT ON COLUMN cdn_requests.video_id IS 'Учебный идентификатор видео';
COMMENT ON COLUMN cdn_requests.segment_no IS 'Номер сегмента видео';
COMMENT ON COLUMN cdn_requests.cache IS 'Результат поиска в кэше: hit, miss';
COMMENT ON COLUMN cdn_requests.http_status IS 'HTTP-статус ответа';
COMMENT ON COLUMN cdn_requests.latency_ms IS 'Задержка ответа, мс';
COMMENT ON COLUMN cdn_requests.bytes_sent IS 'Отправлено байтов';
