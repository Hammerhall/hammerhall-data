\set ON_ERROR_STOP on
BEGIN;
SET LOCAL TIME ZONE 'America/New_York';

CREATE TEMP TABLE transfers (
    occurred_at timestamptz, status text, sender_account_id integer, recipient_account_id integer,
    amount_minor bigint, currency text, recipient_amount_minor bigint, recipient_currency text
);
INSERT INTO transfers VALUES
    ('2027-01-15 00:00:00+00', 'approved', 1, 2, 500, 'RUB', 500, 'RUB'),
    ('2027-01-15 23:59:59+00', 'approved', 1, 3, 800, 'RUB', NULL, NULL),
    ('2027-01-15 01:00:00+00', 'approved', 1, 4, 6000, 'RUB', 70, 'USD'),
    ('2027-01-16 00:00:00+00', 'approved', 1, 2, 100, 'RUB', 100, 'RUB'),
    ('2027-01-15 12:00:00+00', 'declined', 1, 2, 100, 'RUB', 100, 'RUB'),
    ('2027-01-15 12:00:00+00', 'approved', NULL, 2, 100, 'RUB', NULL, NULL),
    ('2027-01-15 12:00:00+00', 'approved', 1, NULL, 100, 'RUB', NULL, NULL);

CREATE TEMP TABLE accounts (id integer, balance_minor bigint);
INSERT INTO accounts VALUES (1, 120), (2, 0), (3, 190), (4, 100), (5, 0), (6, 25);
CREATE TEMP TABLE cards (id integer, account_id integer);
INSERT INTO cards VALUES (1, 1), (2, 2);
CREATE TEMP TABLE card_operations (
    id bigint, card_id integer, status text, kind text, amount_minor bigint, occurred_at timestamptz
);
INSERT INTO card_operations VALUES
    (1, 1, 'approved', 'purchase', 80, '2027-01-15 10:00:00+00'),
    (2, 1, 'approved', 'purchase', 60, '2027-01-15 10:00:00+00'),
    (3, 1, 'declined', 'purchase', 10, '2027-01-15 10:00:00+00'),
    (4, 1, 'approved', 'refund', 90, '2027-01-15 10:00:00+00'),
    (5, 1, 'approved', 'purchase', 10, '2027-01-15 10:00:00+00'),
    (6, 2, 'approved', 'refund', 50, '2027-01-15 10:00:00+00'),
    (7, 2, 'declined', 'withdrawal', 90, '2027-01-15 10:00:00+00'),
    (8, 2, 'approved', 'refund', 40, '2027-01-15 10:00:00+00'),
    (9, 1, 'approved', 'withdrawal', 20, '2027-01-15 10:00:00+00');

CREATE TEMP TABLE account_entries (
    id bigint, account_id integer, card_operation_id bigint, amount_minor bigint, occurred_at timestamptz
);
INSERT INTO account_entries VALUES
    (1, 1, NULL, 250, '2027-01-15 08:00:00+00'),
    (2, 1, 1, -80, '2027-01-15 10:00:00+00'),
    (3, 1, 2, -30, '2027-01-15 10:00:00+00'),
    (4, 1, 2, -30, '2027-01-15 10:00:00+00'),
    (5, 1, 3, -10, '2027-01-15 10:00:00+00'),
    (6, 1, 4, 90, '2027-01-15 10:00:01+00'),
    (7, 2, 5, -10, '2027-01-15 10:00:00+00'),
    (8, 2, 8, 40, '2027-01-15 10:00:00+00'),
    (9, 1, 9, -20, '2027-01-15 10:00:00+00'),
    (10, 3, NULL, 300, '2027-01-15 09:00:00+00'),
    (11, 3, NULL, -100, '2027-01-15 10:00:00+00'),
    (12, 4, NULL, 100, '2027-01-15 10:00:00+00');

\ir reference.sql

DO $$
BEGIN
    IF (SELECT jsonb_agg(to_jsonb(t) ORDER BY currency) FROM task_daily_transfers t) IS DISTINCT FROM
        '[{"currency":"RUB","transfer_count":2,"total_minor":1300},{"currency":"USD","transfer_count":1,"total_minor":70}]'::jsonb
    THEN
        RAISE EXCEPTION 'Задача 1: не сошлись переводы по валютам';
    END IF;
    IF (SELECT jsonb_agg(to_jsonb(t) ORDER BY account_id) FROM task_balance_discrepancies t) IS DISTINCT FROM
        '[{"account_id":1,"recorded_minor":120,"computed_minor":170},{"account_id":2,"recorded_minor":0,"computed_minor":30},{"account_id":3,"recorded_minor":190,"computed_minor":200},{"account_id":6,"recorded_minor":25,"computed_minor":0}]'::jsonb
    THEN
        RAISE EXCEPTION 'Задача 2: не сошлись расхождения по остаткам';
    END IF;
    IF (SELECT array_agg(operation_id ORDER BY operation_id) FROM task_card_discrepancies)
        IS DISTINCT FROM ARRAY[2,3,4,5,6]::bigint[]
    THEN
        RAISE EXCEPTION 'Задача 3: не сошлись расхождения по карточным проводкам';
    END IF;
END
$$;
ROLLBACK;

SELECT 'первые три задачи SQL: проверки пройдены';
