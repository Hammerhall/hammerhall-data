DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM credit_cards card
        JOIN clients client ON card.client_id = client.id
        JOIN banks bank ON bank.id = card.bank_id
        WHERE bank.currency <> 'RUB' OR card.bank_id <> client.bank_id OR card.issued_at < client.joined_at
           OR client.left_at IS NOT NULL
    ) THEN
        RAISE EXCEPTION 'кредитная карта вне договора клиента или рублёвого банка';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM (
            SELECT event.*,
                   card.credit_limit_kop,
                   card.issued_at,
                   sum(event.principal_delta_kop) OVER history AS running_principal,
                   sum(event.interest_delta_kop) OVER history AS running_interest,
                   lag(event.interest_after_kop, 1, 0) OVER history AS prior_interest,
                   lag(event.principal_after_kop, 1, 0) OVER history AS prior_principal
            FROM credit_card_events event
            JOIN credit_cards card ON card.id = event.credit_card_id
            WINDOW history AS (PARTITION BY event.credit_card_id ORDER BY event.occurred_at, event.id
                               ROWS UNBOUNDED PRECEDING)
        ) ledger
        WHERE principal_after_kop <> running_principal OR interest_after_kop <> running_interest
           OR principal_after_kop > credit_limit_kop OR occurred_at < issued_at
           OR (kind = 'payment' AND -interest_delta_kop <> least(amount_kop, prior_interest))
           OR (kind = 'purchase' AND (status = 'declined') <> (prior_principal + amount_kop > credit_limit_kop))
    ) OR EXISTS (
        SELECT 1
        FROM credit_cards card
        LEFT JOIN (
            SELECT credit_card_id, sum(principal_delta_kop) AS principal, sum(interest_delta_kop) AS interest
            FROM credit_card_events
            GROUP BY credit_card_id
        ) movement ON movement.credit_card_id = card.id
        WHERE card.principal_kop <> coalesce(movement.principal, 0)
           OR card.interest_kop <> coalesce(movement.interest, 0)
    ) THEN
        RAISE EXCEPTION 'журнал, лимиты или остатки по кредиткам не сошлись';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM credit_card_events e
        JOIN credit_card_statements s ON e.statement_id = s.id
        WHERE e.credit_card_id <> s.credit_card_id OR e.occurred_at < s.issued_at OR e.occurred_at > s.due_at
           OR (e.kind = 'interest' AND e.occurred_at <> s.due_at)
    ) THEN
        RAISE EXCEPTION 'погашение или проценты связаны с неверной выпиской';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM credit_card_statements s
        JOIN credit_cards card ON card.id = s.credit_card_id
        LEFT JOIN LATERAL (
            SELECT principal_after_kop, interest_after_kop
            FROM credit_card_events
            WHERE credit_card_id = s.credit_card_id AND occurred_at < s.issued_at
            ORDER BY occurred_at DESC, id DESC
            LIMIT 1
        ) billed ON true
        LEFT JOIN LATERAL (
            SELECT coalesce(sum(amount_kop), 0) AS total
            FROM credit_card_events
            WHERE credit_card_id = s.credit_card_id AND kind = 'purchase' AND status = 'approved'
              AND occurred_at >= (s.period_start::timestamp AT TIME ZONE 'Europe/Moscow')
              AND occurred_at < s.issued_at
        ) purchases ON true
        LEFT JOIN LATERAL (
            SELECT count(*) FILTER (WHERE kind = 'interest') AS accrual_count,
                   coalesce(sum(amount_kop) FILTER (WHERE kind = 'payment'), 0) AS paid,
                   coalesce(sum(amount_kop) FILTER (WHERE kind = 'interest'), 0) AS accrued,
                   coalesce(sum(principal_delta_kop) FILTER (WHERE kind = 'payment'), 0) AS principal_repaid
            FROM credit_card_events
            WHERE statement_id = s.id
        ) movement ON true
        WHERE billed.principal_after_kop IS NULL
           OR s.statement_debt_kop <> billed.principal_after_kop + billed.interest_after_kop
           OR s.purchases_kop <> purchases.total
           OR s.minimum_payment_kop <> least(s.statement_debt_kop,
                greatest(card.minimum_floor_kop, ceil(s.statement_debt_kop::numeric * card.minimum_bps / 10000)))
           OR s.paid_kop <> movement.paid
           OR movement.accrual_count <> (coalesce(s.interest_charged_kop, 0) > 0)::integer
           OR coalesce(s.interest_charged_kop, 0) <> movement.accrued
           OR s.due_at AT TIME ZONE 'Europe/Moscow' <> (s.issued_at AT TIME ZONE 'Europe/Moscow')
                                                       + make_interval(days => card.grace_days, hours => 18)
           OR (s.outcome <> 'pending' AND s.interest_charged_kop <> round(
                (billed.principal_after_kop + movement.principal_repaid) * card.annual_rate_bps
                * ((s.issued_at AT TIME ZONE 'Europe/Moscow')::date - s.period_start) / 3650000::numeric))
    ) THEN
        RAISE EXCEPTION 'выписка, минимальный платёж или проценты рассчитаны неверно';
    END IF;
END
$$;
SELECT 'кредитные карты: выписки и остатки сошлись';
