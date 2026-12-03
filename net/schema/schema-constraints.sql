-- net-data-v1 — ключи, проверки, внешние ключи, индексы. Выполнять после загрузки данных.
-- Сгенерировано из описания схемы; руками не править.

-- первичные ключи
ALTER TABLE services ADD CONSTRAINT services_pkey PRIMARY KEY (id);
ALTER TABLE nodes ADD CONSTRAINT nodes_pkey PRIMARY KEY (id);
ALTER TABLE incidents ADD CONSTRAINT incidents_pkey PRIMARY KEY (id);
ALTER TABLE checks ADD CONSTRAINT checks_pkey PRIMARY KEY (node_id, checked_at);
ALTER TABLE logs ADD CONSTRAINT logs_pkey PRIMARY KEY (node_id, logged_at);
ALTER TABLE probe_attempts ADD CONSTRAINT probe_attempts_pkey PRIMARY KEY (node_id, checked_at, attempt);
ALTER TABLE node_metrics ADD CONSTRAINT node_metrics_pkey PRIMARY KEY (node_id, sampled_at);
ALTER TABLE subnets ADD CONSTRAINT subnets_pkey PRIMARY KEY (id);
ALTER TABLE node_addresses ADD CONSTRAINT node_addresses_pkey PRIMARY KEY (node_id);
ALTER TABLE network_events ADD CONSTRAINT network_events_pkey PRIMARY KEY (node_id, id);
ALTER TABLE cdn_edges ADD CONSTRAINT cdn_edges_pkey PRIMARY KEY (node_id);
ALTER TABLE cdn_requests ADD CONSTRAINT cdn_requests_pkey PRIMARY KEY (node_id, requested_at);

-- уникальность
ALTER TABLE services ADD CONSTRAINT services_name_key UNIQUE (name);
ALTER TABLE nodes ADD CONSTRAINT nodes_name_key UNIQUE (name);
ALTER TABLE incidents ADD CONSTRAINT incidents_node_id_started_at_key UNIQUE (node_id, started_at);
ALTER TABLE subnets ADD CONSTRAINT subnets_cidr_key UNIQUE (cidr);
ALTER TABLE node_addresses ADD CONSTRAINT node_addresses_ipv4_u32_key UNIQUE (ipv4_u32);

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
ALTER TABLE probe_attempts ADD CONSTRAINT probe_attempts_status_check CHECK (status IN ('ok', 'slow', 'timeout', 'cancelled'));
ALTER TABLE probe_attempts ADD CONSTRAINT probe_attempts_deadline_check CHECK (attempt BETWEEN 1 AND 3 AND offset_ms >= 0 AND offset_ms + COALESCE(duration_ms, 0) <= 5000);
ALTER TABLE probe_attempts ADD CONSTRAINT probe_attempts_outcome_check CHECK ((status = 'cancelled' AND duration_ms IS NULL) OR (status <> 'cancelled' AND duration_ms IS NOT NULL AND duration_ms > 0));
ALTER TABLE node_metrics ADD CONSTRAINT node_metrics_values_check CHECK (cpu_pct BETWEEN 0 AND 100 AND memory_pct BETWEEN 0 AND 100 AND queue_depth >= 0);
ALTER TABLE subnets ADD CONSTRAINT subnets_range_check CHECK (prefix_length BETWEEN 0 AND 32 AND first_ip_u32 >= 0 AND first_ip_u32 <= last_ip_u32 AND last_ip_u32 <= 4294967295);
ALTER TABLE network_events ADD CONSTRAINT network_events_transport_check CHECK (transport IN ('tcp', 'udp'));
ALTER TABLE network_events ADD CONSTRAINT network_events_event_check CHECK (event IN ('syn', 'syn_ack', 'ack', 'data', 'fin', 'reset', 'dns_query', 'dns_reply'));
ALTER TABLE network_events ADD CONSTRAINT network_events_arrival_check CHECK (received_at >= event_at);
ALTER TABLE network_events ADD CONSTRAINT network_events_transport_dns_check CHECK ((transport = 'udp') = (dns_name IS NOT NULL));
ALTER TABLE network_events ADD CONSTRAINT network_events_endpoints_check CHECK (src_port BETWEEN 1 AND 65535 AND dst_port BETWEEN 1 AND 65535 AND src_ipv4_u32 BETWEEN 0 AND 4294967295 AND dst_ipv4_u32 BETWEEN 0 AND 4294967295);
ALTER TABLE cdn_requests ADD CONSTRAINT cdn_requests_cache_check CHECK (cache IN ('hit', 'miss'));
ALTER TABLE cdn_requests ADD CONSTRAINT cdn_requests_result_check CHECK (received_at >= requested_at AND latency_ms > 0 AND ((http_status = 200 AND bytes_sent > 0) OR (http_status = 503 AND bytes_sent = 0)));

-- внешние ключи
ALTER TABLE nodes ADD CONSTRAINT nodes_service_id_fkey FOREIGN KEY (service_id) REFERENCES services (id);
ALTER TABLE incidents ADD CONSTRAINT incidents_node_id_fkey FOREIGN KEY (node_id) REFERENCES nodes (id);
ALTER TABLE checks ADD CONSTRAINT checks_node_id_fkey FOREIGN KEY (node_id) REFERENCES nodes (id);
ALTER TABLE checks ADD CONSTRAINT checks_incident_id_fkey FOREIGN KEY (incident_id) REFERENCES incidents (id);
ALTER TABLE logs ADD CONSTRAINT logs_incident_id_fkey FOREIGN KEY (incident_id) REFERENCES incidents (id);
ALTER TABLE logs ADD CONSTRAINT logs_node_id_logged_at_fkey FOREIGN KEY (node_id, logged_at) REFERENCES checks (node_id, checked_at);
ALTER TABLE probe_attempts ADD CONSTRAINT probe_attempts_node_id_checked_at_fkey FOREIGN KEY (node_id, checked_at) REFERENCES checks (node_id, checked_at);
ALTER TABLE node_metrics ADD CONSTRAINT node_metrics_node_id_sampled_at_fkey FOREIGN KEY (node_id, sampled_at) REFERENCES checks (node_id, checked_at);
ALTER TABLE subnets ADD CONSTRAINT subnets_parent_id_fkey FOREIGN KEY (parent_id) REFERENCES subnets (id);
ALTER TABLE node_addresses ADD CONSTRAINT node_addresses_node_id_fkey FOREIGN KEY (node_id) REFERENCES nodes (id);
ALTER TABLE node_addresses ADD CONSTRAINT node_addresses_subnet_id_fkey FOREIGN KEY (subnet_id) REFERENCES subnets (id);
ALTER TABLE network_events ADD CONSTRAINT network_events_node_id_fkey FOREIGN KEY (node_id) REFERENCES nodes (id);
ALTER TABLE cdn_edges ADD CONSTRAINT cdn_edges_node_id_fkey FOREIGN KEY (node_id) REFERENCES nodes (id);
ALTER TABLE cdn_requests ADD CONSTRAINT cdn_requests_node_id_fkey FOREIGN KEY (node_id) REFERENCES cdn_edges (node_id);

-- индексы (внешние ключи и поиск по времени)
CREATE INDEX nodes_service_id_idx ON nodes (service_id);
CREATE INDEX nodes_service_id_zone_idx ON nodes (service_id, zone);
CREATE INDEX checks_incident_id_idx ON checks (incident_id);
CREATE INDEX logs_incident_id_idx ON logs (incident_id);
CREATE INDEX subnets_parent_id_idx ON subnets (parent_id);
CREATE INDEX node_addresses_subnet_id_idx ON node_addresses (subnet_id);
CREATE INDEX network_events_event_at_idx ON network_events (event_at);
CREATE INDEX network_events_received_at_idx ON network_events (received_at);
CREATE INDEX cdn_requests_video_id_requested_at_idx ON cdn_requests (video_id, requested_at);
