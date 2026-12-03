DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM cashback_events e
        JOIN card_operations actual ON actual.id = e.card_operation_id
        JOIN card_operations purchase ON purchase.id = e.purchase_id
        JOIN cards original_card ON original_card.id = purchase.card_id
        JOIN accounts original_account ON original_account.id = original_card.account_id
        JOIN cards actual_card ON actual_card.id = actual.card_id
        JOIN accounts actual_account ON actual_account.id = actual_card.account_id
        JOIN merchants m ON m.id = purchase.merchant_id
        WHERE original_account.client_id <> e.client_id OR actual_account.client_id <> e.client_id
           OR purchase.status <> 'approved' OR purchase.kind <> 'purchase' OR purchase.currency <> 'RUB'
           OR actual.status <> 'approved' OR actual.currency <> 'RUB' OR actual.occurred_at <> e.occurred_at
           OR date_trunc('month', purchase.occurred_at AT TIME ZONE 'Europe/Moscow')::date <> e.month_start
           OR m.mcc <> e.mcc
           OR (e.kind = 'earned' AND e.purchase_amount_kop <> purchase.amount_minor)
           OR (e.kind = 'reversed' AND (
                actual.kind NOT IN ('refund', 'reversal') OR actual.merchant_id IS DISTINCT FROM purchase.merchant_id
                OR (actual.occurred_at, actual.id) <= (purchase.occurred_at, purchase.id)
                OR CASE WHEN actual.related_operation_id IS NOT NULL THEN actual.related_operation_id <> purchase.id
                     ELSE actual.source IS NULL OR actual.source NOT IN ('sto', 'mov')
                       OR actual.source IS DISTINCT FROM purchase.source OR actual.reference IS DISTINCT FROM purchase.reference END
           ))
    ) THEN
        RAISE EXCEPTION 'кешбэк связан с неподходящей покупкой, возвратом или месяцем';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM (
            SELECT e.*,
                   coalesce(sum(e.delta_kop) OVER (
                       PARTITION BY e.client_id, e.month_start ORDER BY e.id
                       ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
                   ), 0) AS previous_net
            FROM cashback_events e
        ) e
        JOIN cashback_rules rule ON rule.mcc = e.mcc
        JOIN cashback_months m USING (client_id, month_start)
        WHERE e.previous_net + e.delta_kop NOT BETWEEN 0 AND m.cap_kop
           OR (e.kind = 'earned' AND e.delta_kop <> least(
                m.cap_kop - e.previous_net, round(e.purchase_amount_kop::numeric * rule.rate_bps / 10000)))
    ) THEN
        RAISE EXCEPTION 'начисление не соответствует ставке категории или месячному лимиту';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM (
            SELECT purchase_id, id, purchase_amount_kop, delta_kop,
                   sum(purchase_amount_kop) OVER (PARTITION BY purchase_id ORDER BY id) AS refunded
            FROM cashback_events
            WHERE kind = 'reversed'
        ) correction
        LEFT JOIN cashback_events earn
            ON earn.purchase_id = correction.purchase_id AND earn.card_operation_id = correction.purchase_id
        WHERE earn.id IS NULL OR earn.id >= correction.id OR correction.refunded > earn.purchase_amount_kop
           OR -correction.delta_kop <> round(earn.delta_kop::numeric * correction.refunded / earn.purchase_amount_kop)
              - round(earn.delta_kop::numeric * (correction.refunded - correction.purchase_amount_kop) / earn.purchase_amount_kop)
    ) OR EXISTS (
        SELECT 1
        FROM cashback_events e
        JOIN card_operations payment ON payment.id = e.card_operation_id
        WHERE e.kind = 'reversed'
        GROUP BY payment.id, payment.amount_minor
        HAVING sum(e.purchase_amount_kop) > payment.amount_minor
    ) THEN
        RAISE EXCEPTION 'возврат дважды учтён или сторнирован сверх начисленной суммы';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM cashback_months m
        FULL JOIN (
            SELECT client_id, month_start,
                   coalesce(sum(delta_kop) FILTER (WHERE kind = 'earned'), 0) AS earned,
                   -coalesce(sum(delta_kop) FILTER (WHERE kind = 'reversed'), 0) AS reversed,
                   sum(delta_kop) AS net
            FROM cashback_events
            GROUP BY client_id, month_start
        ) journal USING (client_id, month_start)
        WHERE (m.earned_kop, m.reversed_kop, m.net_kop)
           IS DISTINCT FROM (journal.earned, journal.reversed, journal.net)
    ) THEN
        RAISE EXCEPTION 'итоги кешбэка не совпадают с движениями регистра';
    END IF;
END
$$;
SELECT 'кешбэк: категории, лимиты, возвраты и месячные итоги сошлись';
