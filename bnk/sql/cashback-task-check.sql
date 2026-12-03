\set ON_ERROR_STOP on
BEGIN;

CREATE TEMP TABLE cashback_months (client_id integer, month_start date, net_kop bigint);
INSERT INTO cashback_months VALUES (1, '2026-03-01', 1700), (1, '2026-04-01', 175), (2, '2026-03-01', 800);
CREATE TEMP TABLE cashback_events (client_id integer, month_start date, occurred_at timestamptz, delta_kop bigint);
INSERT INTO cashback_events VALUES
    (1, '2026-03-01', '2026-03-22 12:00+00', 2000),
    (1, '2026-03-01', '2026-04-03 12:00+00', -300),
    (1, '2026-04-01', '2026-04-15 12:00+00', 100),
    (3, '2026-03-01', '2026-03-07 12:00+00', 900);

\ir cashback-reference.sql

DO $$
BEGIN
    IF (SELECT jsonb_agg(to_jsonb(result) ORDER BY client_id, month_start) FROM task_cashback_discrepancies result)
       IS DISTINCT FROM '[
         {"client_id": 1, "month_start": "2026-04-01", "recorded_kop": 175, "calculated_kop": 100},
         {"client_id": 2, "month_start": "2026-03-01", "recorded_kop": 800, "calculated_kop": null},
         {"client_id": 3, "month_start": "2026-03-01", "recorded_kop": null, "calculated_kop": 900}
       ]'::jsonb
    THEN
        RAISE EXCEPTION 'задача сверки кешбэка: ожидались три расхождения';
    END IF;
END
$$;
ROLLBACK;

SELECT 'задача SQL по кешбэку: проверка пройдена';
