DO $$
BEGIN
    IF (SELECT count(*) FROM banks) <> 14 THEN
        RAISE EXCEPTION 'ожидаются 14 банков';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM (
            SELECT balance_minor, sum(amount_minor) OVER (
                PARTITION BY account_id ORDER BY occurred_at, id ROWS UNBOUNDED PRECEDING
            ) AS running_balance
            FROM account_entries
        ) e
        WHERE balance_minor <> running_balance
    ) OR EXISTS (
        SELECT 1
        FROM accounts a
        LEFT JOIN (SELECT account_id, sum(amount_minor) AS total FROM account_entries GROUP BY account_id) e
            ON a.id = e.account_id
        WHERE a.balance_minor <> coalesce(e.total, 0)
           OR (a.closed_at IS NOT NULL AND a.balance_minor <> 0)
    ) THEN
        RAISE EXCEPTION 'остаток счёта или проводки не совпадает с суммой движений';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM card_operations o
        JOIN cards c ON c.id = o.card_id
        JOIN accounts a ON a.id = c.account_id
        WHERE o.bank_id <> a.bank_id OR c.bank_id <> a.bank_id OR o.currency <> a.currency
           OR o.occurred_at < greatest(a.opened_at, c.issued_at)
           OR o.occurred_at >= least(c.expires_at, c.blocked_at, a.closed_at)
    ) THEN
        RAISE EXCEPTION 'операция проведена по чужой, ещё не выпущенной или недействующей карте';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM card_operations o
        LEFT JOIN account_entries e ON e.card_operation_id = o.id
        JOIN cards c ON c.id = o.card_id
        GROUP BY o.id, c.account_id
        HAVING (o.status = 'declined' AND count(e.id) <> 0)
            OR (o.status = 'approved' AND (
                count(e.id) <> 1
                OR NOT bool_and(e.account_id = c.account_id AND e.occurred_at = o.occurred_at)
                OR sum(e.amount_minor) <> CASE WHEN o.kind IN ('refund','reversal') THEN o.amount_minor ELSE -o.amount_minor END
            ))
    ) THEN
        RAISE EXCEPTION 'направление, сумма или число проводок по карте неверны';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM transfers t
        LEFT JOIN account_entries e ON e.transfer_id = t.id
        GROUP BY t.id
        HAVING (t.status = 'declined' AND (count(e.id) <> 0 OR t.fee_minor <> 0))
            OR (t.status = 'approved' AND (
                count(e.id) <> (t.sender_account_id IS NOT NULL)::int + (t.recipient_account_id IS NOT NULL)::int
                    + (t.fee_minor > 0)::int
                OR coalesce(sum(e.amount_minor) FILTER (WHERE e.kind = 'fee'), 0) <> -t.fee_minor
                OR coalesce(sum(e.amount_minor) FILTER (WHERE e.kind = 'debit'), 0)
                    <> CASE WHEN t.sender_account_id IS NULL THEN 0 ELSE -t.amount_minor END
                OR coalesce(sum(e.amount_minor) FILTER (WHERE e.kind = 'credit'), 0)
                    <> CASE WHEN t.recipient_account_id IS NULL THEN 0 ELSE coalesce(t.recipient_amount_minor, t.amount_minor) END
                OR NOT bool_and(e.occurred_at = t.occurred_at AND e.account_id = CASE
                    WHEN e.kind = 'credit' THEN t.recipient_account_id ELSE t.sender_account_id END)
            ))
            OR (t.kind <> 'sbp_p2p' AND t.fee_minor <> 0)
            OR t.fee_minor > 150000
    ) THEN
        RAISE EXCEPTION 'суммы, счета, моменты или комиссии переводов не сошлись с проводками';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM card_operations o JOIN banks b ON b.id = o.bank_id
        WHERE o.source = 'air'
          AND (o.amount_rub_kop IS NULL OR o.fx_rub_per_unit IS NULL OR o.fx_rub_per_unit <= 0
            OR o.amount_minor <> round(o.amount_rub_kop * power(10::numeric, b.currency_scale - 2) / o.fx_rub_per_unit))
    ) THEN
        RAISE EXCEPTION 'неверный валютный пересчёт авиаброни';
    END IF;
END
$$;
SELECT 'банковские инварианты: пройдены';

\ir sql/check.sql
\ir sql/credit-check.sql
\ir sql/loans-check.sql
\ir sql/savings-check.sql
\ir sql/cny-check.sql
\ir sql/security-check.sql
\ir sql/cashback-check.sql
\ir sql/cashback-task-check.sql
