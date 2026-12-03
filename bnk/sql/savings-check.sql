DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM term_deposits d
        JOIN clients client ON client.id = d.client_id
        JOIN banks bank ON bank.id = client.bank_id
        LEFT JOIN LATERAL (
            SELECT effective_on, annual_rate_bps FROM bank_key_rates
            WHERE effective_on <= d.opened_on ORDER BY effective_on DESC LIMIT 1
        ) rate ON true
        LEFT JOIN LATERAL (
            SELECT sum(amount_kop) AS balance,
                   sum(amount_kop) FILTER (WHERE kind = 'funding') AS funded,
                   coalesce(sum(amount_kop) FILTER (WHERE kind = 'interest'), 0) AS interest,
                   coalesce(sum(amount_kop) FILTER (WHERE kind = 'payout'), 0) AS payout,
                   min(occurred_at) FILTER (WHERE kind = 'funding') AS funded_at,
                   max(occurred_at) FILTER (WHERE kind = 'payout') AS payout_at,
                   max(occurred_at) FILTER (WHERE kind = 'interest') AS interest_at
            FROM deposit_events WHERE deposit_id = d.id
        ) ledger ON true
        WHERE bank.currency <> 'RUB' OR client.left_at IS NOT NULL
           OR d.opened_on < (client.joined_at AT TIME ZONE 'Europe/Moscow')::date
           OR d.key_rate_on IS DISTINCT FROM rate.effective_on OR d.annual_rate_bps <> rate.annual_rate_bps - d.spread_bps
           OR d.matures_on <> (d.opened_on + make_interval(months => d.term_months))::date
           OR d.interest_paid_kop + d.accrued_unpaid_kop <> round(
                d.principal_kop::numeric * d.annual_rate_bps * (d.accrual_end_on - d.opened_on) / 3650000)
           OR (d.closed_at IS NOT NULL AND (
                d.accrual_end_on <> d.matures_on
                OR d.closed_at <> d.matures_on::timestamp AT TIME ZONE 'Europe/Moscow'))
           OR ledger.balance IS DISTINCT FROM d.balance_kop OR ledger.funded IS DISTINCT FROM d.principal_kop
           OR ledger.interest <> d.interest_paid_kop
           OR ledger.payout <> CASE WHEN d.closed_at IS NULL THEN 0 ELSE -(d.principal_kop + d.interest_paid_kop) END
           OR ledger.funded_at IS DISTINCT FROM (d.opened_on::timestamp AT TIME ZONE 'Europe/Moscow')
           OR ledger.payout_at IS DISTINCT FROM d.closed_at OR ledger.interest_at IS DISTINCT FROM d.closed_at
    ) OR EXISTS (
        SELECT 1 FROM (
            SELECT balance_after_kop, sum(amount_kop) OVER (PARTITION BY deposit_id ORDER BY occurred_at, id) AS expected
            FROM deposit_events
        ) ledger WHERE balance_after_kop <> expected
    ) THEN
        RAISE EXCEPTION 'фиксированная ставка, проценты или проводки срочного вклада не сошлись';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM accounts a
        LEFT JOIN savings_balances s ON s.account_id = a.id
        LEFT JOIN LATERAL (
            SELECT coalesce(sum(p.interest_kop) FILTER (WHERE p.credited_at IS NOT NULL), 0) AS credited,
                   coalesce(sum(p.interest_kop) FILTER (WHERE p.credited_at IS NULL), 0) AS unpaid
            FROM savings_interest_periods p WHERE p.account_id = a.id
        ) interest ON s.account_id IS NOT NULL
        WHERE (s.account_id IS NOT NULL) <> (a.kind = 'savings' AND a.currency = 'RUB')
           OR s.principal_kop <> a.balance_minor
           OR s.capitalized_kop <> CASE WHEN a.closed_at IS NULL THEN interest.credited ELSE 0 END
           OR s.paid_on_closure_kop <> CASE WHEN a.closed_at IS NOT NULL THEN interest.credited ELSE 0 END
           OR s.accrued_unpaid_kop <> interest.unpaid
    ) THEN
        RAISE EXCEPTION 'остатки накопительного счёта не совпадают с проводками и процентами';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM (
            SELECT p.*,
                   lag(p.period_end) OVER (PARTITION BY p.account_id ORDER BY p.period_start) AS prior_end,
                   coalesce(sum(p.interest_kop) FILTER (WHERE p.credited_at IS NOT NULL) OVER (
                       PARTITION BY p.account_id ORDER BY p.period_start ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
                   ), 0) prior_interest,
                   lead(p.period_start) OVER (PARTITION BY p.account_id ORDER BY p.period_start) AS next_start
            FROM savings_interest_periods p
        ) p
        JOIN savings_balances s USING (account_id)
        JOIN accounts a ON a.id = p.account_id
        CROSS JOIN LATERAL (
            SELECT round(sum((coalesce(m.balance_minor, 0) + p.opening_interest_kop)::numeric
                          * (rate.annual_rate_bps - s.spread_bps)) / 3650000) AS expected
            FROM generate_series(p.period_start::timestamp, (p.period_end - 1)::timestamp, interval '1 day') day
            LEFT JOIN LATERAL (
                SELECT e.balance_minor FROM account_entries e
                WHERE e.account_id = p.account_id AND e.occurred_at < ((day + interval '1 day') AT TIME ZONE 'Europe/Moscow')
                ORDER BY e.occurred_at DESC, e.id DESC LIMIT 1
            ) m ON true
            CROSS JOIN LATERAL (
                SELECT annual_rate_bps FROM bank_key_rates WHERE effective_on <= day::date ORDER BY effective_on DESC LIMIT 1
            ) rate
        ) interest
        WHERE p.period_start <> coalesce(p.prior_end, (a.opened_at AT TIME ZONE 'Europe/Moscow')::date)
           OR p.opening_interest_kop <> p.prior_interest OR p.interest_kop IS DISTINCT FROM interest.expected
           OR p.period_end > (date_trunc('month', p.period_start::timestamp) + interval '1 month')::date
           OR (p.next_start IS NOT NULL AND p.credited_at IS NULL)
           OR (p.credited_at IS NOT NULL AND p.credited_at <> coalesce(
                CASE WHEN (a.closed_at AT TIME ZONE 'Europe/Moscow')::date = p.period_end THEN a.closed_at END,
                p.period_end::timestamp AT TIME ZONE 'Europe/Moscow'))
    ) THEN
        RAISE EXCEPTION 'дневная база, плавающая ставка или капитализация накопительного счёта не сошлись';
    END IF;
END
$$;
SELECT 'вклады и накопительные счета: ставки, начисления и выплаты сошлись';
