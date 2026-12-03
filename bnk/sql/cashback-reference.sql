CREATE TEMP VIEW task_cashback_discrepancies AS
WITH journal AS (
    SELECT client_id, month_start, sum(delta_kop) AS calculated_kop
    FROM cashback_events
    GROUP BY client_id, month_start
)
SELECT coalesce(m.client_id, j.client_id) AS client_id,
       coalesce(m.month_start, j.month_start) AS month_start,
       m.net_kop AS recorded_kop,
       j.calculated_kop
FROM cashback_months m
FULL JOIN journal j USING (client_id, month_start)
WHERE m.net_kop IS DISTINCT FROM j.calculated_kop;
