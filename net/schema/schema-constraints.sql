-- net-data-v1 — ключи, проверки, внешние ключи, индексы. Выполнять после загрузки данных.
-- Сгенерировано из описания схемы; руками не править.

-- первичные ключи
ALTER TABLE services ADD CONSTRAINT services_pkey PRIMARY KEY (id);
ALTER TABLE nodes ADD CONSTRAINT nodes_pkey PRIMARY KEY (id);
ALTER TABLE incidents ADD CONSTRAINT incidents_pkey PRIMARY KEY (id);
ALTER TABLE checks ADD CONSTRAINT checks_pkey PRIMARY KEY (node_id, checked_at);
ALTER TABLE logs ADD CONSTRAINT logs_pkey PRIMARY KEY (node_id, logged_at);

-- уникальность
ALTER TABLE services ADD CONSTRAINT services_name_key UNIQUE (name);
ALTER TABLE nodes ADD CONSTRAINT nodes_name_key UNIQUE (name);
ALTER TABLE incidents ADD CONSTRAINT incidents_node_id_started_at_key UNIQUE (node_id, started_at);

-- допустимые значения и проверки
ALTER TABLE nodes ADD CONSTRAINT nodes_zone_check CHECK (zone IN ('north', 'central', 'south'));
ALTER TABLE incidents ADD CONSTRAINT incidents_cause_check CHECK (cause IN ('queue_saturation', 'process_restart'));
ALTER TABLE incidents ADD CONSTRAINT incidents_period_check CHECK (started_at < resolved_at);
ALTER TABLE checks ADD CONSTRAINT checks_status_check CHECK (status IN ('ok', 'slow', 'timeout'));
ALTER TABLE checks ADD CONSTRAINT checks_latency_check CHECK ((status = 'timeout' AND latency_ms IS NULL) OR (status <> 'timeout' AND latency_ms IS NOT NULL AND latency_ms > 0));
ALTER TABLE checks ADD CONSTRAINT checks_incident_check CHECK ((status = 'ok') = (incident_id IS NULL));
ALTER TABLE logs ADD CONSTRAINT logs_level_check CHECK (level IN ('info', 'warn', 'error'));
ALTER TABLE logs ADD CONSTRAINT logs_event_check CHECK (event IN ('heartbeat', 'slow_response', 'probe_timeout', 'recovered'));
ALTER TABLE logs ADD CONSTRAINT logs_incident_check CHECK ((event = 'heartbeat') = (incident_id IS NULL));

-- внешние ключи
ALTER TABLE nodes ADD CONSTRAINT nodes_service_id_fkey FOREIGN KEY (service_id) REFERENCES services (id);
ALTER TABLE incidents ADD CONSTRAINT incidents_node_id_fkey FOREIGN KEY (node_id) REFERENCES nodes (id);
ALTER TABLE checks ADD CONSTRAINT checks_node_id_fkey FOREIGN KEY (node_id) REFERENCES nodes (id);
ALTER TABLE checks ADD CONSTRAINT checks_incident_id_fkey FOREIGN KEY (incident_id) REFERENCES incidents (id);
ALTER TABLE logs ADD CONSTRAINT logs_incident_id_fkey FOREIGN KEY (incident_id) REFERENCES incidents (id);
ALTER TABLE logs ADD CONSTRAINT logs_node_id_logged_at_fkey FOREIGN KEY (node_id, logged_at) REFERENCES checks (node_id, checked_at);

-- индексы (внешние ключи и поиск по времени)
CREATE INDEX nodes_service_id_idx ON nodes (service_id);
CREATE INDEX nodes_service_id_zone_idx ON nodes (service_id, zone);
CREATE INDEX checks_incident_id_idx ON checks (incident_id);
CREATE INDEX logs_incident_id_idx ON logs (incident_id);
