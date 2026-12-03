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
