DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM consumer_loans loan
        JOIN clients client ON client.id = loan.client_id
        JOIN banks bank ON bank.id = loan.bank_id
        LEFT JOIN LATERAL (
            SELECT count(*) AS installment_count, sum(i.principal_due_kop) AS principal,
                   sum(i.principal_due_kop - i.principal_paid_kop) AS outstanding,
                   max(i.due_at) AS final_due, max(i.settled_at) AS final_settlement,
                   coalesce(sum(i.amount_due_kop - i.principal_paid_kop - i.interest_paid_kop)
                            FILTER (WHERE i.status IN ('overdue', 'partial_overdue')), 0) AS past_due
            FROM loan_installments i
            WHERE i.loan_id = loan.id
        ) schedule ON true
        WHERE bank.currency <> 'RUB' OR loan.bank_id <> client.bank_id OR loan.issued_at < client.joined_at
           OR client.left_at IS NOT NULL OR schedule.installment_count <> loan.term_months
           OR schedule.principal IS DISTINCT FROM loan.principal_kop
           OR schedule.outstanding IS DISTINCT FROM loan.principal_outstanding_kop
           OR schedule.past_due <> loan.overdue_kop OR schedule.final_due IS DISTINCT FROM loan.matures_at
           OR (loan.status = 'repaid' AND schedule.final_settlement IS DISTINCT FROM loan.closed_at)
    ) THEN
        RAISE EXCEPTION 'кредит, статус или остатки не совпадают с графиком';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM (
            SELECT i.*,
                   coalesce(sum(i.principal_due_kop) OVER (
                       PARTITION BY i.loan_id ORDER BY i.installment_no
                       ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
                   ), 0) AS preceding_principal
            FROM loan_installments i
        ) schedule
        JOIN consumer_loans loan ON loan.id = schedule.loan_id
        WHERE schedule.installment_no > loan.term_months
           OR schedule.due_at AT TIME ZONE 'Europe/Moscow' <>
              ((loan.issued_at AT TIME ZONE 'Europe/Moscow')::date + make_interval(months => schedule.installment_no))
                  + interval '18 hours'
           OR schedule.interest_due_kop <> round(
                (loan.principal_kop - schedule.preceding_principal) * loan.annual_rate_bps / 120000::numeric)
           OR (schedule.installment_no < loan.term_months AND schedule.amount_due_kop <> loan.regular_payment_kop)
    ) THEN
        RAISE EXCEPTION 'даты или аннуитетные части взносов в графике не сошлись';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM loan_installments i
        LEFT JOIN LATERAL (
            SELECT coalesce(sum(r.principal_kop), 0) AS principal, coalesce(sum(r.interest_kop), 0) AS interest,
                   max(r.paid_at) AS last_payment
            FROM loan_repayments r
            WHERE r.loan_id = i.loan_id AND r.installment_no = i.installment_no
        ) payment ON true
        WHERE i.principal_paid_kop <> payment.principal OR i.interest_paid_kop <> payment.interest
           OR (i.settled_at IS NOT NULL AND i.settled_at IS DISTINCT FROM payment.last_payment)
    ) THEN
        RAISE EXCEPTION 'фактические взносы не совпадают с журналом погашения';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM (
            SELECT r.*,
                   coalesce(sum(r.interest_kop) OVER (
                       PARTITION BY r.loan_id, r.installment_no ORDER BY r.payment_no
                       ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
                   ), 0) AS prior_interest,
                   min(r.paid_at) OVER (PARTITION BY r.loan_id, r.payment_no) AS payment_time
            FROM loan_repayments r
        ) payment
        JOIN loan_installments i USING (loan_id, installment_no)
        JOIN consumer_loans loan ON loan.id = payment.loan_id
        WHERE payment.paid_at < loan.issued_at OR payment.paid_at <> payment.payment_time
           OR payment.interest_kop <> least(payment.amount_kop, i.interest_due_kop - payment.prior_interest)
           OR EXISTS (
                SELECT 1 FROM loan_installments earlier
                WHERE earlier.loan_id = payment.loan_id AND earlier.installment_no < payment.installment_no
                  AND (earlier.settled_at IS NULL OR earlier.settled_at > payment.paid_at)
           )
    ) THEN
        RAISE EXCEPTION 'нарушено распределение платежа по старым взносам или приоритет процентов';
    END IF;
END
$$;
SELECT 'потребкредиты: графики, погашения и просрочки сошлись';
