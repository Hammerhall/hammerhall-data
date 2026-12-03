DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM participants AS p
        JOIN players AS u ON u.id = p.player_id
        JOIN matches AS m ON m.id = p.match_id
        WHERE m.started_at < u.access_from
           OR m.started_at + (m.tick_ms * m.tick_count) * interval '1 millisecond' > u.access_until
    ) OR EXISTS (
        SELECT 1 FROM matches AS m
        LEFT JOIN ticks AS t ON t.match_id = m.id
        GROUP BY m.id, m.tick_count
        HAVING count(t.tick_no) <> m.tick_count OR min(t.tick_no) <> 0 OR max(t.tick_no) <> m.tick_count - 1
    ) OR EXISTS (
        SELECT 1 FROM matches AS m LEFT JOIN participants AS p ON p.match_id = m.id
        GROUP BY m.id HAVING count(p.seat) <> 4 OR min(p.seat) <> 1 OR max(p.seat) <> 4
    ) THEN
        RAISE EXCEPTION 'Не сходятся подписки, участники или диапазон тиков';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM mailbox_messages AS b
        JOIN matches AS m ON m.id = b.match_id
        WHERE b.arrival_ms < b.client_tick * m.tick_ms
           OR (b.status = 'expired') IS DISTINCT FROM
                (b.arrival_ms - b.client_tick * m.tick_ms > 200
                   OR (b.arrival_ms + m.tick_ms - 1) / m.tick_ms >= m.tick_count)
           OR (b.status = 'applied' AND b.applied_tick IS DISTINCT FROM (b.arrival_ms + m.tick_ms - 1) / m.tick_ms)
    ) OR EXISTS (
        SELECT 1 FROM ticks AS t
        JOIN matches AS m ON m.id = t.match_id
        LEFT JOIN tick_positions AS p USING (match_id, tick_no)
        GROUP BY t.match_id, t.tick_no, t.elapsed_ms, t.state_code, m.tick_ms
        HAVING t.elapsed_ms <> t.tick_no * m.tick_ms OR count(p.seat) <> 4
            OR t.state_code IS DISTINCT FROM bit_or((p.x::bigint | (p.y::bigint << 5)) << (10 * (p.seat - 1)))
    ) THEN
        RAISE EXCEPTION 'Не сходятся очередь, тики или позиции игроков';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM replication_frames AS r JOIN ticks AS t USING (match_id, tick_no)
        WHERE r.tick_no % 5 <> 0 OR r.state_code <> t.state_code OR r.received_ms < t.elapsed_ms
    ) OR EXISTS (
        SELECT 1 FROM ticks AS t
        LEFT JOIN replication_frames AS r USING (match_id, tick_no)
        WHERE t.tick_no % 5 = 0
        GROUP BY t.match_id, t.tick_no HAVING count(r.seat) <> 4
    ) OR NOT EXISTS (
        SELECT 1 FROM replication_frames AS earlier JOIN replication_frames AS later
          ON earlier.match_id = later.match_id AND earlier.seat = later.seat AND earlier.tick_no + 5 = later.tick_no
        WHERE earlier.received_ms > later.received_ms
    ) THEN
        RAISE EXCEPTION 'Не сходится содержимое, расписание или порядок доставки снимков';
    END IF;
END
$$;
