DO $$
BEGIN
    IF EXISTS (
        WITH sides AS (
            SELECT competition_id, round_no, home_team_id AS team_id FROM matches
            UNION ALL
            SELECT competition_id, round_no, away_team_id AS team_id FROM matches
        )
        SELECT 1 FROM sides GROUP BY competition_id, round_no, team_id HAVING count(*) <> 1
    ) OR EXISTS (
        SELECT 1 FROM matches AS m
        LEFT JOIN lineups AS l ON l.match_id = m.id
        LEFT JOIN players AS p ON p.id = l.player_id
        GROUP BY m.id
        HAVING count(*) FILTER (WHERE p.team_id = m.home_team_id) <> 11
            OR count(*) FILTER (WHERE p.team_id = m.away_team_id) <> 11
            OR count(l.player_id) <> 22
    ) THEN
        RAISE EXCEPTION 'Не сходятся пары команд по турам или составы матчей';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM events AS e
        JOIN matches AS m ON m.id = e.match_id
        LEFT JOIN players AS actor ON actor.id = e.player_id
        LEFT JOIN players AS recipient ON recipient.id = e.recipient_id
        WHERE e.occurred_at <> m.kickoff_at + ((e.half - 1) * 3600 + e.clock_sec) * interval '1 second'
           OR (e.player_id IS NOT NULL AND (
                e.team_id IS DISTINCT FROM actor.team_id OR e.team_id NOT IN (m.home_team_id, m.away_team_id)))
           OR (e.kind = 'pass' AND (e.player_id = e.recipient_id OR e.team_id IS DISTINCT FROM recipient.team_id))
    ) OR EXISTS (
        SELECT 1 FROM events AS e JOIN events AS later ON later.match_id = e.match_id AND later.seq = e.seq + 1
        WHERE later.occurred_at < e.occurred_at
    ) OR NOT EXISTS (
        SELECT 1 FROM events AS e JOIN events AS later ON later.match_id = e.match_id AND later.seq = e.seq + 1
        WHERE later.received_at < e.received_at
    ) THEN
        RAISE EXCEPTION 'Не сходятся время событий, составы или порядок доставки';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM events AS e LEFT JOIN shots AS s ON s.match_id = e.match_id AND s.event_seq = e.seq
        WHERE (e.kind = 'shot') IS DISTINCT FROM (s.event_seq IS NOT NULL)
    ) OR EXISTS (
        SELECT 1 FROM events AS g
        LEFT JOIN events AS e ON e.match_id = g.match_id AND e.seq = g.shot_seq
        LEFT JOIN shots AS s ON s.match_id = g.match_id AND s.event_seq = g.shot_seq
        WHERE g.kind = 'goal' AND (
            s.outcome IS DISTINCT FROM 'goal' OR g.team_id IS DISTINCT FROM e.team_id
            OR g.player_id IS DISTINCT FROM e.player_id OR g.seq <> g.shot_seq + 1
        )
    ) OR EXISTS (
        SELECT 1 FROM shots AS s LEFT JOIN events AS g ON g.match_id = s.match_id AND g.shot_seq = s.event_seq
        WHERE s.outcome = 'goal' AND g.seq IS NULL
    ) OR EXISTS (
        SELECT 1 FROM matches AS m LEFT JOIN events AS e ON e.match_id = m.id AND e.kind = 'goal'
        GROUP BY m.id
        HAVING m.home_goals <> count(*) FILTER (WHERE e.team_id = m.home_team_id)
            OR m.away_goals <> count(*) FILTER (WHERE e.team_id = m.away_team_id)
    ) THEN
        RAISE EXCEPTION 'Не сходятся удары, голы или счёт матча';
    END IF;
END
$$;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM viewing_sessions AS s JOIN viewers AS v ON v.id = s.viewer_id
        JOIN broadcasts AS b ON b.match_id = s.match_id
        WHERE s.joined_at < greatest(v.access_from, b.stream_started_at)
           OR s.left_at > least(v.access_until, b.stream_ended_at)
    ) OR EXISTS (
        SELECT 1 FROM matches AS m LEFT JOIN viewing_sessions AS s ON s.match_id = m.id
        GROUP BY m.id HAVING count(s.viewer_id) <> 24
    ) THEN
        RAISE EXCEPTION 'Не сходятся времена просмотров, подписки или число зрителей';
    END IF;
END
$$;
