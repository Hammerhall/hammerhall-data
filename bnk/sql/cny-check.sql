DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM cny_accounts a
        JOIN clients client ON client.id = a.client_id
        JOIN banks bank ON bank.id = a.bank_id
        LEFT JOIN LATERAL (
            SELECT sum(o.rub_delta_kop) AS rub, sum(o.cny_delta_minor) AS cny,
                   min(o.occurred_at) FILTER (WHERE o.kind = 'rub_funding') AS funded_at
            FROM cny_operations o WHERE o.cny_account_id = a.id
        ) ledger ON true
        WHERE bank.country_code <> 'RU' OR a.bank_id <> client.bank_id OR client.left_at IS NOT NULL
           OR a.opened_at < client.joined_at OR ledger.funded_at IS DISTINCT FROM a.opened_at
           OR ledger.rub IS DISTINCT FROM a.rub_balance_kop OR ledger.cny IS DISTINCT FROM a.cny_balance_minor
    ) OR EXISTS (
        SELECT 1
        FROM (
            SELECT o.*, sum(rub_delta_kop) OVER journal AS rub, sum(cny_delta_minor) OVER journal AS cny
            FROM cny_operations o
            WINDOW journal AS (PARTITION BY cny_account_id ORDER BY occurred_at, id ROWS UNBOUNDED PRECEDING)
        ) ledger
        JOIN cny_accounts a ON a.id = ledger.cny_account_id
        LEFT JOIN cny_fx_rates fx ON fx.rate_on = ledger.rate_on
        LEFT JOIN banks counterparty ON counterparty.id = ledger.counterparty_bank_id
        WHERE ledger.occurred_at < a.opened_at OR ledger.rub_balance_after_kop <> ledger.rub
           OR ledger.cny_balance_after_minor <> ledger.cny
           OR (ledger.rate_on IS NOT NULL AND (
                ledger.rate_on <> (ledger.occurred_at AT TIME ZONE 'UTC')::date
                OR abs(ledger.rub_delta_kop) <> round(abs(ledger.cny_delta_minor) * fx.rub_per_cny)))
           OR (ledger.counterparty_bank_id IS NOT NULL AND
               (counterparty.country_code <> 'CN' OR counterparty.currency <> 'CNY'))
    ) THEN
        RAISE EXCEPTION 'курсы, переводы или остатки юаневых счетов не сошлись';
    END IF;
END
$$;
SELECT 'юаневые счета: котировки, конвертации и остатки сошлись';
