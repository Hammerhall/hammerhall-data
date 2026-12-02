CREATE TEMP VIEW task_daily_transfers AS
SELECT coalesce(recipient_currency, currency) AS currency,
       count(*) AS transfer_count,
       sum(coalesce(recipient_amount_minor, amount_minor)) AS total_minor
FROM transfers
WHERE occurred_at >= TIMESTAMPTZ '2027-01-15 00:00:00+00'
  AND occurred_at < TIMESTAMPTZ '2027-01-16 00:00:00+00'
  AND status = 'approved'
  AND sender_account_id IS NOT NULL
  AND recipient_account_id IS NOT NULL
GROUP BY coalesce(recipient_currency, currency);

CREATE TEMP VIEW task_balance_discrepancies AS
WITH entry_totals AS (
    SELECT account_id, sum(amount_minor) AS computed_minor
    FROM account_entries
    GROUP BY account_id
)
SELECT a.id AS account_id, a.balance_minor AS recorded_minor, coalesce(e.computed_minor, 0) AS computed_minor
FROM accounts a
LEFT JOIN entry_totals e ON e.account_id = a.id
WHERE a.balance_minor <> coalesce(e.computed_minor, 0);

CREATE TEMP VIEW task_card_discrepancies AS
SELECT o.id AS operation_id
FROM card_operations o
JOIN cards c ON c.id = o.card_id
LEFT JOIN account_entries e ON e.card_operation_id = o.id
GROUP BY o.id, o.status, o.kind, o.amount_minor, o.occurred_at, c.account_id
HAVING (o.status = 'declined' AND count(e.id) > 0)
    OR (o.status = 'approved' AND (
        count(e.id) <> 1
        OR count(e.id) FILTER (WHERE e.account_id = c.account_id AND e.occurred_at = o.occurred_at) <> 1
        OR coalesce(sum(e.amount_minor), 0) <> CASE
            WHEN o.kind IN ('refund', 'reversal') THEN o.amount_minor ELSE -o.amount_minor
        END
    ));
