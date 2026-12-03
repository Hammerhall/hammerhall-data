DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM bank_devices d
        JOIN clients client ON client.id = d.client_id
        JOIN banks bank ON bank.id = client.bank_id
        LEFT JOIN LATERAL (
            SELECT min(occurred_at) AS first_attempt, min(occurred_at) FILTER (WHERE outcome = 'success') AS first_success
            FROM bank_logins WHERE device_id = d.id
        ) attempts ON true
        WHERE bank.country_code <> 'RU' OR d.first_seen_at < client.joined_at
           OR d.first_seen_at IS DISTINCT FROM attempts.first_attempt
           OR d.trusted_at IS DISTINCT FROM attempts.first_success
    ) OR EXISTS (
        SELECT 1
        FROM bank_logins login
        JOIN bank_devices d ON d.id = login.device_id
        JOIN clients client ON client.id = d.client_id
        WHERE login.occurred_at < d.first_seen_at OR login.occurred_at >= client.left_at
           OR (login.outcome = 'success' AND (d.trusted_at IS NULL OR login.occurred_at < d.trusted_at
               OR login.occurred_at >= d.revoked_at))
           OR (login.outcome = 'device_revoked' AND (d.revoked_at IS NULL OR login.occurred_at < d.revoked_at))
    ) THEN
        RAISE EXCEPTION 'журнал входов не совпадает с историей доверия устройств';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fraud_cases f
        JOIN accounts sender ON sender.id = f.sender_account_id
        JOIN accounts recipient ON recipient.id = f.recipient_account_id
        JOIN bank_logins login ON login.id = f.login_id
        JOIN bank_devices d ON d.id = login.device_id
        LEFT JOIN fraud_watchlist list ON list.id = f.watchlist_id
        LEFT JOIN transfers t ON t.id = f.settled_transfer_id
        WHERE sender.client_id <> d.client_id OR login.outcome <> 'success' OR login.occurred_at > f.requested_at
           OR sender.client_id = recipient.client_id OR sender.currency <> 'RUB' OR recipient.currency <> 'RUB'
           OR EXISTS (
                SELECT 1
                FROM bank_logins later JOIN bank_devices other ON other.id = later.device_id
                WHERE other.client_id = d.client_id AND later.outcome = 'success'
                  AND later.occurred_at > login.occurred_at AND later.occurred_at <= f.requested_at
           )
           OR f.requested_at < greatest(sender.opened_at, recipient.opened_at)
           OR f.requested_at >= sender.closed_at OR f.requested_at >= recipient.closed_at
           OR (list.id IS NOT NULL AND (list.recipient_account_id <> recipient.id OR f.requested_at < list.listed_at))
           OR (t.id IS NOT NULL AND (
                t.status <> 'approved' OR t.amount_minor <> f.amount_kop
                OR t.sender_account_id IS DISTINCT FROM sender.id OR t.recipient_account_id IS DISTINCT FROM recipient.id
                OR t.occurred_at <> CASE WHEN f.status = 'released' THEN f.resolved_at ELSE f.requested_at END
           ))
    ) THEN
        RAISE EXCEPTION 'кейс связан с чужим входом, неактивным счётом, неверным переводом или записью наблюдения';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM fraud_case_evidence evidence
        JOIN fraud_cases f ON f.id = evidence.case_id
        JOIN transfers t ON t.id = evidence.transfer_id
        LEFT JOIN accounts sender ON sender.id = t.sender_account_id
        LEFT JOIN accounts receiver ON receiver.id = t.recipient_account_id
        WHERE f.status <> 'flagged' OR t.status <> 'approved'
           OR sender.id IS NULL OR receiver.id IS NULL OR t.kind NOT IN ('sbp_p2p', 'internal')
           OR t.recipient_account_id IS DISTINCT FROM f.sender_account_id
           OR t.occurred_at >= f.requested_at OR t.occurred_at < f.requested_at - interval '336 hours'
           OR EXISTS (
                SELECT 1
                FROM transfers previous
                JOIN accounts a ON a.id = previous.sender_account_id
                JOIN accounts b ON b.id = previous.recipient_account_id
                WHERE previous.status = 'approved' AND previous.kind IN ('sbp_p2p', 'internal')
                  AND (previous.occurred_at, previous.id) < (t.occurred_at, t.id)
                  AND ((a.client_id = sender.client_id AND b.client_id = receiver.client_id)
                    OR (a.client_id = receiver.client_id AND b.client_id = sender.client_id))
           )
    ) OR EXISTS (
        SELECT 1
        FROM fraud_cases f
        LEFT JOIN LATERAL (
            SELECT count(DISTINCT a.client_id) AS senders, sum(t.amount_minor) AS incoming, max(t.occurred_at) AS newest
            FROM fraud_case_evidence e
            JOIN transfers t ON t.id = e.transfer_id
            JOIN accounts a ON a.id = t.sender_account_id
            WHERE e.case_id = f.id
        ) evidence ON true
        WHERE f.status = 'flagged' AND (evidence.senders < 2 OR evidence.incoming < f.amount_kop
            OR evidence.newest < f.requested_at - interval '48 hours')
    ) THEN
        RAISE EXCEPTION 'наблюдение не подтверждено входящими переводами новых контрагентов';
    END IF;
END
$$;
SELECT 'антифрод: устройство, история входов и связи кейсов сошлись';
