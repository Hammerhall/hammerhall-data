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
