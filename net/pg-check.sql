DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM incidents AS i
        LEFT JOIN checks AS first_check
          ON first_check.node_id = i.node_id AND first_check.checked_at = i.started_at
        LEFT JOIN checks AS last_check
          ON last_check.node_id = i.node_id AND last_check.checked_at = i.resolved_at
        LEFT JOIN logs AS recovery
          ON recovery.node_id = i.node_id AND recovery.logged_at = i.resolved_at
        WHERE first_check.incident_id IS DISTINCT FROM i.id
           OR last_check.status IS DISTINCT FROM 'ok'
           OR recovery.event IS DISTINCT FROM 'recovered'
           OR recovery.incident_id IS DISTINCT FROM i.id
    ) THEN
        RAISE EXCEPTION 'Не сходятся начало и восстановление инцидента';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM incidents AS i
        JOIN checks AS c
          ON c.node_id = i.node_id AND c.checked_at >= i.started_at AND c.checked_at < i.resolved_at
        WHERE c.incident_id IS DISTINCT FROM i.id
           OR c.status <> CASE i.cause WHEN 'process_restart' THEN 'timeout' ELSE 'slow' END
    ) OR EXISTS (
        SELECT 1
        FROM checks AS c
        JOIN incidents AS i ON i.id = c.incident_id
        WHERE c.node_id <> i.node_id OR c.checked_at < i.started_at OR c.checked_at >= i.resolved_at
    ) THEN
        RAISE EXCEPTION 'Проверка не соответствует временному окну или причине инцидента';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM checks AS c
        LEFT JOIN logs AS l ON l.node_id = c.node_id AND l.logged_at = c.checked_at
        WHERE c.status <> 'ok' AND (
            l.incident_id IS DISTINCT FROM c.incident_id
            OR l.event IS DISTINCT FROM CASE c.status WHEN 'timeout' THEN 'probe_timeout' ELSE 'slow_response' END
            OR l.level IS DISTINCT FROM CASE c.status WHEN 'timeout' THEN 'error' ELSE 'warn' END
        )
    ) THEN
        RAISE EXCEPTION 'Проблемная проверка не совпадает с записью журнала';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM checks AS c
        LEFT JOIN probe_attempts AS p ON p.node_id = c.node_id AND p.checked_at = c.checked_at AND p.attempt = 1
        WHERE p.status IS DISTINCT FROM c.status
           OR p.duration_ms IS DISTINCT FROM COALESCE(c.latency_ms, 2000) OR p.offset_ms <> 0
    ) OR EXISTS (
        SELECT 1 FROM probe_attempts AS p JOIN checks AS c USING (node_id, checked_at)
        WHERE p.attempt > 1 AND c.status <> 'timeout'
    ) OR EXISTS (
        SELECT 1
        FROM checks AS c
        LEFT JOIN probe_attempts AS retry ON retry.node_id = c.node_id
           AND retry.checked_at = c.checked_at AND retry.attempt = 2
        LEFT JOIN probe_attempts AS last_try ON last_try.node_id = c.node_id
           AND last_try.checked_at = c.checked_at AND last_try.attempt = 3
        WHERE c.status = 'timeout' AND (
            retry.attempt IS NULL OR retry.offset_ms <> 2500 OR retry.status NOT IN ('ok', 'timeout')
            OR (retry.status = 'ok' AND last_try.attempt IS NOT NULL)
            OR (retry.status = 'timeout' AND
                (last_try.status IS DISTINCT FROM 'cancelled' OR last_try.offset_ms IS DISTINCT FROM 5000))
        )
    ) THEN
        RAISE EXCEPTION 'Попытки опроса не соответствуют результату, интервалам или дедлайну';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM checks AS c
        LEFT JOIN node_metrics AS m ON m.node_id = c.node_id AND m.sampled_at = c.checked_at
        WHERE (m.node_id IS NOT NULL) IS DISTINCT FROM
            (c.status <> 'timeout' AND mod(extract(epoch FROM c.checked_at)::bigint, 900) = 0)
           OR (m.node_id IS NOT NULL AND (m.queue_depth >= 400) IS DISTINCT FROM (c.status = 'slow'))
    ) THEN
        RAISE EXCEPTION 'Метрики не соответствуют интервалам опроса и деградации';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM subnets AS s LEFT JOIN subnets AS parent ON parent.id = s.parent_id
        WHERE s.last_ip_u32 - s.first_ip_u32 + 1 <> (1::bigint << (32 - s.prefix_length))
           OR masklen(s.cidr::cidr) <> s.prefix_length
           OR network(s.cidr::cidr) <> network(set_masklen(inet '0.0.0.0' + s.first_ip_u32, s.prefix_length))
           OR (parent.id IS NOT NULL AND NOT (s.cidr::cidr << parent.cidr::cidr))
    ) OR EXISTS (
        SELECT 1 FROM node_addresses AS address
        LEFT JOIN LATERAL (
            SELECT s.id FROM subnets AS s
            WHERE address.ipv4_u32 BETWEEN s.first_ip_u32 AND s.last_ip_u32
            ORDER BY s.prefix_length DESC LIMIT 1
        ) AS route ON true
        WHERE address.subnet_id IS DISTINCT FROM route.id OR address.ipv4::inet <> inet '0.0.0.0' + address.ipv4_u32
    ) THEN
        RAISE EXCEPTION 'Не сходится адресация или самый длинный префикс';
    END IF;

    IF EXISTS (
        SELECT 1 FROM network_events AS e JOIN node_addresses AS a USING (node_id)
        WHERE a.ipv4_u32 NOT IN (e.src_ipv4_u32, e.dst_ipv4_u32)
           OR (e.transport = 'udp' AND NOT (
               (e.event = 'dns_query' AND e.dst_port = 53)
               OR (e.event = 'dns_reply' AND e.src_port = 53)
           ))
    ) OR NOT EXISTS (
        SELECT 1 FROM network_events AS e
        JOIN network_events AS following ON following.node_id = e.node_id AND following.id = e.id + 1
        WHERE e.event_at < following.event_at AND e.received_at > following.received_at
    ) THEN
        RAISE EXCEPTION 'Не сходятся адреса сетевых событий, типы DNS или порядок доставки';
    END IF;

    IF EXISTS (
        SELECT 1 FROM cdn_edges AS e JOIN nodes AS n ON n.id = e.node_id
        JOIN services AS s ON s.id = n.service_id
        WHERE s.name <> 'gateway' OR e.city_id IS DISTINCT FROM CASE n.zone
            WHEN 'north' THEN 658225 WHEN 'central' THEN 524901 WHEN 'south' THEN 745044 END
    ) OR EXISTS (
        SELECT 1 FROM cdn_requests WHERE cache = 'hit' AND http_status <> 200
    ) OR NOT EXISTS (
        SELECT 1 FROM cdn_requests WHERE cache = 'miss' AND http_status = 503
    ) THEN
        RAISE EXCEPTION 'Не сходятся города узлов доставки или результаты обращений к кэшу';
    END IF;
END
$$;
