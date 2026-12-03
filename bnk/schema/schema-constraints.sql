-- bnk-data-v1 — ключи, проверки, внешние ключи, индексы. Выполнять после загрузки данных.
-- Сгенерировано из описания схемы; руками не править.

-- первичные ключи
ALTER TABLE banks ADD CONSTRAINT banks_pkey PRIMARY KEY (id);
ALTER TABLE clients ADD CONSTRAINT clients_pkey PRIMARY KEY (id);
ALTER TABLE accounts ADD CONSTRAINT accounts_pkey PRIMARY KEY (id);
ALTER TABLE cards ADD CONSTRAINT cards_pkey PRIMARY KEY (id);
ALTER TABLE merchants ADD CONSTRAINT merchants_pkey PRIMARY KEY (id);
ALTER TABLE card_operations ADD CONSTRAINT card_operations_pkey PRIMARY KEY (id);
ALTER TABLE transfers ADD CONSTRAINT transfers_pkey PRIMARY KEY (id);
ALTER TABLE account_entries ADD CONSTRAINT account_entries_pkey PRIMARY KEY (id);
ALTER TABLE credit_cards ADD CONSTRAINT credit_cards_pkey PRIMARY KEY (id);
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_pkey PRIMARY KEY (id);
ALTER TABLE credit_card_events ADD CONSTRAINT credit_card_events_pkey PRIMARY KEY (id);
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_pkey PRIMARY KEY (id);
ALTER TABLE loan_installments ADD CONSTRAINT loan_installments_pkey PRIMARY KEY (loan_id, installment_no);
ALTER TABLE loan_repayments ADD CONSTRAINT loan_repayments_pkey PRIMARY KEY (id);
ALTER TABLE bank_key_rates ADD CONSTRAINT bank_key_rates_pkey PRIMARY KEY (effective_on);
ALTER TABLE term_deposits ADD CONSTRAINT term_deposits_pkey PRIMARY KEY (id);
ALTER TABLE deposit_events ADD CONSTRAINT deposit_events_pkey PRIMARY KEY (id);
ALTER TABLE savings_balances ADD CONSTRAINT savings_balances_pkey PRIMARY KEY (account_id);
ALTER TABLE savings_interest_periods ADD CONSTRAINT savings_interest_periods_pkey PRIMARY KEY (account_id, period_start);
ALTER TABLE cny_fx_rates ADD CONSTRAINT cny_fx_rates_pkey PRIMARY KEY (rate_on);
ALTER TABLE cny_accounts ADD CONSTRAINT cny_accounts_pkey PRIMARY KEY (id);
ALTER TABLE cny_operations ADD CONSTRAINT cny_operations_pkey PRIMARY KEY (id);
ALTER TABLE bank_devices ADD CONSTRAINT bank_devices_pkey PRIMARY KEY (id);
ALTER TABLE bank_logins ADD CONSTRAINT bank_logins_pkey PRIMARY KEY (id);
ALTER TABLE fraud_watchlist ADD CONSTRAINT fraud_watchlist_pkey PRIMARY KEY (id);
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_pkey PRIMARY KEY (id);
ALTER TABLE fraud_case_evidence ADD CONSTRAINT fraud_case_evidence_pkey PRIMARY KEY (case_id, transfer_id);
ALTER TABLE cashback_rules ADD CONSTRAINT cashback_rules_pkey PRIMARY KEY (mcc);
ALTER TABLE cashback_months ADD CONSTRAINT cashback_months_pkey PRIMARY KEY (client_id, month_start);
ALTER TABLE cashback_events ADD CONSTRAINT cashback_events_pkey PRIMARY KEY (id);

-- уникальность
ALTER TABLE banks ADD CONSTRAINT banks_country_code_key UNIQUE (country_code);
ALTER TABLE credit_cards ADD CONSTRAINT credit_cards_client_id_key UNIQUE (client_id);
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_credit_card_id_period_start_key UNIQUE (credit_card_id, period_start);
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_client_id_key UNIQUE (client_id);
ALTER TABLE loan_repayments ADD CONSTRAINT loan_repayments_loan_id_payment_no_installment_no_key UNIQUE (loan_id, payment_no, installment_no);
ALTER TABLE term_deposits ADD CONSTRAINT term_deposits_client_id_key UNIQUE (client_id);
ALTER TABLE deposit_events ADD CONSTRAINT deposit_events_deposit_id_kind_key UNIQUE (deposit_id, kind);
ALTER TABLE cny_accounts ADD CONSTRAINT cny_accounts_client_id_key UNIQUE (client_id);
ALTER TABLE fraud_watchlist ADD CONSTRAINT fraud_watchlist_recipient_account_id_key UNIQUE (recipient_account_id);
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_settled_transfer_id_key UNIQUE (settled_transfer_id);
ALTER TABLE cashback_events ADD CONSTRAINT cashback_events_card_operation_id_purchase_id_key UNIQUE (card_operation_id, purchase_id);

-- допустимые значения и проверки
ALTER TABLE clients ADD CONSTRAINT clients_gender_check CHECK (gender IN ('f', 'm'));
ALTER TABLE clients ADD CONSTRAINT clients_channel_check CHECK (channel IN ('app', 'branch', 'partner', 'referral'));
ALTER TABLE clients ADD CONSTRAINT clients_segment_check CHECK (segment IN ('primary', 'shopping'));
ALTER TABLE clients ADD CONSTRAINT clients_timeline_check CHECK (left_at IS NULL OR left_at > joined_at);
ALTER TABLE accounts ADD CONSTRAINT accounts_kind_check CHECK (kind IN ('card', 'current', 'savings'));
ALTER TABLE accounts ADD CONSTRAINT accounts_balance_check CHECK (balance_minor >= 0);
ALTER TABLE accounts ADD CONSTRAINT accounts_timeline_check CHECK (closed_at IS NULL OR closed_at > opened_at);
ALTER TABLE cards ADD CONSTRAINT cards_network_check CHECK (network IN ('MIR', 'Mastercard', 'Visa', 'UnionPay'));
ALTER TABLE cards ADD CONSTRAINT cards_timeline_check CHECK (issued_at < expires_at AND (blocked_at IS NULL OR blocked_at >= issued_at));
ALTER TABLE merchants ADD CONSTRAINT merchants_location_check CHECK (online = (city_id IS NULL));
ALTER TABLE card_operations ADD CONSTRAINT card_operations_kind_check CHECK (kind IN ('purchase', 'refund', 'withdrawal', 'reversal'));
ALTER TABLE card_operations ADD CONSTRAINT card_operations_status_check CHECK (status IN ('approved', 'declined'));
ALTER TABLE card_operations ADD CONSTRAINT card_operations_source_check CHECK (source IN ('sto', 'mov', 'air'));
ALTER TABLE card_operations ADD CONSTRAINT card_operations_amount_check CHECK (amount_minor > 0);
ALTER TABLE card_operations ADD CONSTRAINT card_operations_reason_check CHECK ((reason IS NOT NULL) = (status = 'declined'));
ALTER TABLE transfers ADD CONSTRAINT transfers_kind_check CHECK (kind IN ('opening', 'salary', 'advance', 'income', 'closure', 'sbp_self', 'sbp_p2p', 'sbp_c2b', 'sbp_c2b_refund', 'internal', 'faster_payments', 'sepa', 'sepa_instant', 'ach', 'wire', 'swift'));
ALTER TABLE transfers ADD CONSTRAINT transfers_status_check CHECK (status IN ('approved', 'declined'));
ALTER TABLE transfers ADD CONSTRAINT transfers_source_check CHECK (source IN ('sto', 'mov'));
ALTER TABLE transfers ADD CONSTRAINT transfers_amounts_check CHECK (amount_minor > 0 AND fee_minor >= 0);
ALTER TABLE transfers ADD CONSTRAINT transfers_accounts_check CHECK (sender_account_id IS NOT NULL OR recipient_account_id IS NOT NULL);
ALTER TABLE transfers ADD CONSTRAINT transfers_reason_check CHECK ((reason IS NOT NULL) = (status = 'declined'));
ALTER TABLE account_entries ADD CONSTRAINT account_entries_kind_check CHECK (kind IN ('debit', 'credit', 'fee'));
ALTER TABLE account_entries ADD CONSTRAINT account_entries_operation_check CHECK ((card_operation_id IS NULL) <> (transfer_id IS NULL));
ALTER TABLE account_entries ADD CONSTRAINT account_entries_balance_check CHECK (balance_minor >= 0);
ALTER TABLE account_entries ADD CONSTRAINT account_entries_sign_check CHECK (((kind = 'credit') AND amount_minor > 0) OR (kind <> 'credit' AND amount_minor < 0));
ALTER TABLE credit_cards ADD CONSTRAINT credit_cards_limits_check CHECK (credit_limit_kop > 0 AND principal_kop BETWEEN 0 AND credit_limit_kop AND interest_kop >= 0);
ALTER TABLE credit_cards ADD CONSTRAINT credit_cards_terms_check CHECK (annual_rate_bps > 0 AND minimum_bps BETWEEN 1 AND 10000 AND minimum_floor_kop > 0 AND grace_days > 0);
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_outcome_check CHECK (outcome IN ('pending', 'paid_in_grace', 'minimum_paid', 'overdue'));
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_debt_check CHECK (opening_debt_kop >= 0 AND purchases_kop >= 0 AND statement_debt_kop = opening_debt_kop + purchases_kop AND statement_debt_kop > 0);
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_payment_check CHECK (minimum_payment_kop BETWEEN 1 AND statement_debt_kop AND paid_kop BETWEEN 0 AND statement_debt_kop);
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_due_check CHECK (issued_at < due_at AND (outcome = 'pending') = (interest_charged_kop IS NULL));
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_settlement_check CHECK ((outcome = 'pending') OR
(outcome = 'paid_in_grace' AND paid_kop = statement_debt_kop AND interest_charged_kop = 0) OR
(outcome = 'minimum_paid' AND paid_kop >= minimum_payment_kop AND paid_kop < statement_debt_kop AND interest_charged_kop >= 0) OR
(outcome = 'overdue' AND paid_kop < minimum_payment_kop AND interest_charged_kop >= 0));
ALTER TABLE credit_card_events ADD CONSTRAINT credit_card_events_kind_check CHECK (kind IN ('purchase', 'payment', 'interest'));
ALTER TABLE credit_card_events ADD CONSTRAINT credit_card_events_status_check CHECK (status IN ('approved', 'declined'));
ALTER TABLE credit_card_events ADD CONSTRAINT credit_card_events_balance_check CHECK (amount_kop > 0 AND principal_after_kop >= 0 AND interest_after_kop >= 0);
ALTER TABLE credit_card_events ADD CONSTRAINT credit_card_events_statement_check CHECK ((kind = 'purchase') = (statement_id IS NULL));
ALTER TABLE credit_card_events ADD CONSTRAINT credit_card_events_movement_check CHECK ((kind = 'purchase' AND interest_delta_kop = 0
  AND principal_delta_kop = CASE WHEN status = 'approved' THEN amount_kop ELSE 0 END) OR
(kind = 'interest' AND status = 'approved' AND principal_delta_kop = 0 AND interest_delta_kop = amount_kop) OR
(kind = 'payment' AND status = 'approved' AND principal_delta_kop <= 0 AND interest_delta_kop <= 0
  AND principal_delta_kop + interest_delta_kop = -amount_kop));
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_status_check CHECK (status IN ('active', 'overdue', 'repaid'));
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_terms_check CHECK (term_months > 0 AND annual_rate_bps >= 0 AND principal_kop > 0 AND regular_payment_kop > 0);
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_dates_check CHECK (issued_at < matures_at AND (closed_at IS NULL OR closed_at >= issued_at));
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_balance_check CHECK (principal_outstanding_kop BETWEEN 0 AND principal_kop AND overdue_kop >= 0);
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_settlement_check CHECK ((status = 'repaid' AND closed_at IS NOT NULL AND principal_outstanding_kop = 0 AND overdue_kop = 0) OR
(status = 'active' AND closed_at IS NULL AND principal_outstanding_kop > 0 AND overdue_kop = 0) OR
(status = 'overdue' AND closed_at IS NULL AND principal_outstanding_kop > 0 AND overdue_kop > 0));
ALTER TABLE loan_installments ADD CONSTRAINT loan_installments_status_check CHECK (status IN ('pending', 'paid_on_time', 'paid_late', 'overdue', 'partial_overdue'));
ALTER TABLE loan_installments ADD CONSTRAINT loan_installments_amounts_check CHECK (installment_no > 0 AND principal_due_kop > 0 AND interest_due_kop >= 0
AND amount_due_kop = principal_due_kop + interest_due_kop
AND principal_paid_kop BETWEEN 0 AND principal_due_kop AND interest_paid_kop BETWEEN 0 AND interest_due_kop);
ALTER TABLE loan_installments ADD CONSTRAINT loan_installments_settlement_check CHECK ((status = 'pending' AND settled_at IS NULL AND days_past_due = 0 AND principal_paid_kop < principal_due_kop) OR
(status = 'paid_on_time' AND settled_at <= due_at AND settled_at IS NOT NULL AND days_past_due = 0
  AND principal_paid_kop = principal_due_kop AND interest_paid_kop = interest_due_kop) OR
(status = 'paid_late' AND settled_at > due_at AND settled_at IS NOT NULL AND days_past_due > 0
  AND principal_paid_kop = principal_due_kop AND interest_paid_kop = interest_due_kop) OR
(status = 'overdue' AND settled_at IS NULL AND days_past_due > 0 AND principal_paid_kop = 0 AND interest_paid_kop = 0) OR
(status = 'partial_overdue' AND settled_at IS NULL AND days_past_due > 0
  AND principal_paid_kop + interest_paid_kop > 0 AND principal_paid_kop < principal_due_kop));
ALTER TABLE loan_repayments ADD CONSTRAINT loan_repayments_amounts_check CHECK (payment_no > 0 AND principal_kop >= 0 AND interest_kop >= 0 AND amount_kop > 0 AND amount_kop = principal_kop + interest_kop);
ALTER TABLE bank_key_rates ADD CONSTRAINT bank_key_rates_source_check CHECK (source IN ('published', 'scenario'));
ALTER TABLE bank_key_rates ADD CONSTRAINT bank_key_rates_positive_check CHECK (annual_rate_bps > 0);
ALTER TABLE term_deposits ADD CONSTRAINT term_deposits_terms_check CHECK (term_months > 0 AND principal_kop > 0 AND spread_bps >= 0 AND annual_rate_bps > 0);
ALTER TABLE term_deposits ADD CONSTRAINT term_deposits_balances_check CHECK (matures_on > opened_on AND accrual_end_on BETWEEN opened_on AND matures_on AND accrued_unpaid_kop >= 0 AND interest_paid_kop >= 0 AND ((closed_at IS NULL AND balance_kop = principal_kop AND interest_paid_kop = 0) OR (closed_at IS NOT NULL AND balance_kop = 0 AND accrued_unpaid_kop = 0)));
ALTER TABLE deposit_events ADD CONSTRAINT deposit_events_kind_check CHECK (kind IN ('funding', 'interest', 'payout'));
ALTER TABLE deposit_events ADD CONSTRAINT deposit_events_sign_check CHECK (balance_after_kop >= 0 AND ((kind = 'payout' AND amount_kop < 0) OR (kind <> 'payout' AND amount_kop > 0)));
ALTER TABLE savings_balances ADD CONSTRAINT savings_balances_amounts_check CHECK (spread_bps >= 0 AND principal_kop >= 0 AND capitalized_kop >= 0 AND accrued_unpaid_kop >= 0 AND paid_on_closure_kop >= 0);
ALTER TABLE savings_interest_periods ADD CONSTRAINT savings_interest_periods_dates_check CHECK (period_end > period_start AND opening_interest_kop >= 0 AND interest_kop >= 0);
ALTER TABLE cny_fx_rates ADD CONSTRAINT cny_fx_rates_positive_check CHECK (rub_per_cny > 0);
ALTER TABLE cny_accounts ADD CONSTRAINT cny_accounts_balances_check CHECK (rub_balance_kop >= 0 AND cny_balance_minor >= 0);
ALTER TABLE cny_operations ADD CONSTRAINT cny_operations_kind_check CHECK (kind IN ('rub_funding', 'buy_cny', 'sell_cny', 'cny_incoming', 'cny_outgoing'));
ALTER TABLE cny_operations ADD CONSTRAINT cny_operations_balances_check CHECK (rub_balance_after_kop >= 0 AND cny_balance_after_minor >= 0);
ALTER TABLE cny_operations ADD CONSTRAINT cny_operations_links_check CHECK ((rate_on IS NOT NULL) = (kind IN ('buy_cny', 'sell_cny')) AND (counterparty_bank_id IS NOT NULL) = (kind IN ('cny_incoming', 'cny_outgoing')));
ALTER TABLE cny_operations ADD CONSTRAINT cny_operations_movement_check CHECK ((kind = 'rub_funding' AND rub_delta_kop > 0 AND cny_delta_minor = 0) OR
(kind = 'buy_cny' AND rub_delta_kop < 0 AND cny_delta_minor > 0) OR
(kind = 'sell_cny' AND rub_delta_kop > 0 AND cny_delta_minor < 0) OR
(kind = 'cny_incoming' AND rub_delta_kop = 0 AND cny_delta_minor > 0) OR
(kind = 'cny_outgoing' AND rub_delta_kop = 0 AND cny_delta_minor < 0));
ALTER TABLE bank_devices ADD CONSTRAINT bank_devices_platform_check CHECK (platform IN ('android', 'ios', 'web'));
ALTER TABLE bank_devices ADD CONSTRAINT bank_devices_timeline_check CHECK ((trusted_at IS NULL OR trusted_at >= first_seen_at) AND (revoked_at IS NULL OR (trusted_at IS NOT NULL AND revoked_at > trusted_at)));
ALTER TABLE bank_logins ADD CONSTRAINT bank_logins_outcome_check CHECK (outcome IN ('success', 'bad_credentials', 'challenge_failed', 'device_revoked'));
ALTER TABLE fraud_watchlist ADD CONSTRAINT fraud_watchlist_source_check CHECK (source IN ('synthetic'));
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_reason_check CHECK (reason IN ('routine_review', 'watchlist_match', 'customer_report', 'rapid_pass_through'));
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_status_check CHECK (status IN ('pending', 'released', 'declined', 'flagged'));
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_amount_check CHECK (amount_kop > 0 AND sender_account_id <> recipient_account_id);
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_chronology_check CHECK ((resolved_at IS NULL OR resolved_at >= requested_at) AND (hold_until IS NULL OR hold_until = requested_at + interval '48 hours'));
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_resolution_check CHECK ((reason = 'routine_review' AND watchlist_id IS NULL AND hold_until IS NOT NULL AND (
    (status = 'pending' AND resolved_at IS NULL AND settled_transfer_id IS NULL) OR
    (status = 'released' AND resolved_at IS NOT NULL AND resolved_at >= hold_until
      AND settled_transfer_id IS NOT NULL)
)) OR
(reason = 'watchlist_match' AND status = 'declined' AND watchlist_id IS NOT NULL
  AND hold_until IS NULL AND resolved_at IS NOT NULL AND resolved_at = requested_at
  AND settled_transfer_id IS NULL) OR
(reason = 'customer_report' AND status = 'declined' AND watchlist_id IS NULL
  AND hold_until IS NOT NULL AND resolved_at IS NOT NULL AND resolved_at < hold_until
  AND settled_transfer_id IS NULL) OR
(reason = 'rapid_pass_through' AND status = 'flagged' AND watchlist_id IS NULL
  AND hold_until IS NULL AND resolved_at IS NOT NULL AND settled_transfer_id IS NOT NULL));
ALTER TABLE cashback_rules ADD CONSTRAINT cashback_rules_rate_check CHECK (rate_bps BETWEEN 0 AND 10000);
ALTER TABLE cashback_months ADD CONSTRAINT cashback_months_amounts_check CHECK (cap_kop > 0 AND earned_kop >= 0 AND reversed_kop >= 0 AND net_kop = earned_kop - reversed_kop AND net_kop BETWEEN 0 AND cap_kop);
ALTER TABLE cashback_events ADD CONSTRAINT cashback_events_kind_check CHECK (kind IN ('earned', 'reversed'));
ALTER TABLE cashback_events ADD CONSTRAINT cashback_events_movement_check CHECK (purchase_amount_kop > 0 AND ((kind = 'earned' AND card_operation_id = purchase_id AND delta_kop >= 0) OR (kind = 'reversed' AND card_operation_id <> purchase_id AND delta_kop <= 0)));

-- внешние ключи
ALTER TABLE clients ADD CONSTRAINT clients_bank_id_fkey FOREIGN KEY (bank_id) REFERENCES banks (id);
ALTER TABLE accounts ADD CONSTRAINT accounts_bank_id_fkey FOREIGN KEY (bank_id) REFERENCES banks (id);
ALTER TABLE accounts ADD CONSTRAINT accounts_client_id_fkey FOREIGN KEY (client_id) REFERENCES clients (id);
ALTER TABLE cards ADD CONSTRAINT cards_bank_id_fkey FOREIGN KEY (bank_id) REFERENCES banks (id);
ALTER TABLE cards ADD CONSTRAINT cards_account_id_fkey FOREIGN KEY (account_id) REFERENCES accounts (id);
ALTER TABLE cards ADD CONSTRAINT cards_replaces_id_fkey FOREIGN KEY (replaces_id) REFERENCES cards (id);
ALTER TABLE card_operations ADD CONSTRAINT card_operations_bank_id_fkey FOREIGN KEY (bank_id) REFERENCES banks (id);
ALTER TABLE card_operations ADD CONSTRAINT card_operations_card_id_fkey FOREIGN KEY (card_id) REFERENCES cards (id);
ALTER TABLE card_operations ADD CONSTRAINT card_operations_merchant_id_fkey FOREIGN KEY (merchant_id) REFERENCES merchants (id);
ALTER TABLE card_operations ADD CONSTRAINT card_operations_related_operation_id_fkey FOREIGN KEY (related_operation_id) REFERENCES card_operations (id);
ALTER TABLE transfers ADD CONSTRAINT transfers_bank_id_fkey FOREIGN KEY (bank_id) REFERENCES banks (id);
ALTER TABLE transfers ADD CONSTRAINT transfers_sender_account_id_fkey FOREIGN KEY (sender_account_id) REFERENCES accounts (id);
ALTER TABLE transfers ADD CONSTRAINT transfers_recipient_account_id_fkey FOREIGN KEY (recipient_account_id) REFERENCES accounts (id);
ALTER TABLE transfers ADD CONSTRAINT transfers_merchant_id_fkey FOREIGN KEY (merchant_id) REFERENCES merchants (id);
ALTER TABLE account_entries ADD CONSTRAINT account_entries_account_id_fkey FOREIGN KEY (account_id) REFERENCES accounts (id);
ALTER TABLE account_entries ADD CONSTRAINT account_entries_card_operation_id_fkey FOREIGN KEY (card_operation_id) REFERENCES card_operations (id);
ALTER TABLE account_entries ADD CONSTRAINT account_entries_transfer_id_fkey FOREIGN KEY (transfer_id) REFERENCES transfers (id);
ALTER TABLE credit_cards ADD CONSTRAINT credit_cards_client_id_fkey FOREIGN KEY (client_id) REFERENCES clients (id);
ALTER TABLE credit_cards ADD CONSTRAINT credit_cards_bank_id_fkey FOREIGN KEY (bank_id) REFERENCES banks (id);
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_credit_card_id_fkey FOREIGN KEY (credit_card_id) REFERENCES credit_cards (id);
ALTER TABLE credit_card_events ADD CONSTRAINT credit_card_events_credit_card_id_fkey FOREIGN KEY (credit_card_id) REFERENCES credit_cards (id);
ALTER TABLE credit_card_events ADD CONSTRAINT credit_card_events_statement_id_fkey FOREIGN KEY (statement_id) REFERENCES credit_card_statements (id);
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_client_id_fkey FOREIGN KEY (client_id) REFERENCES clients (id);
ALTER TABLE consumer_loans ADD CONSTRAINT consumer_loans_bank_id_fkey FOREIGN KEY (bank_id) REFERENCES banks (id);
ALTER TABLE loan_installments ADD CONSTRAINT loan_installments_loan_id_fkey FOREIGN KEY (loan_id) REFERENCES consumer_loans (id);
ALTER TABLE loan_repayments ADD CONSTRAINT loan_repayments_loan_id_installment_no_fkey FOREIGN KEY (loan_id, installment_no) REFERENCES loan_installments (loan_id, installment_no);
ALTER TABLE term_deposits ADD CONSTRAINT term_deposits_client_id_fkey FOREIGN KEY (client_id) REFERENCES clients (id);
ALTER TABLE term_deposits ADD CONSTRAINT term_deposits_key_rate_on_fkey FOREIGN KEY (key_rate_on) REFERENCES bank_key_rates (effective_on);
ALTER TABLE deposit_events ADD CONSTRAINT deposit_events_deposit_id_fkey FOREIGN KEY (deposit_id) REFERENCES term_deposits (id);
ALTER TABLE savings_balances ADD CONSTRAINT savings_balances_account_id_fkey FOREIGN KEY (account_id) REFERENCES accounts (id);
ALTER TABLE savings_interest_periods ADD CONSTRAINT savings_interest_periods_account_id_fkey FOREIGN KEY (account_id) REFERENCES savings_balances (account_id);
ALTER TABLE cny_accounts ADD CONSTRAINT cny_accounts_client_id_fkey FOREIGN KEY (client_id) REFERENCES clients (id);
ALTER TABLE cny_accounts ADD CONSTRAINT cny_accounts_bank_id_fkey FOREIGN KEY (bank_id) REFERENCES banks (id);
ALTER TABLE cny_operations ADD CONSTRAINT cny_operations_cny_account_id_fkey FOREIGN KEY (cny_account_id) REFERENCES cny_accounts (id);
ALTER TABLE cny_operations ADD CONSTRAINT cny_operations_rate_on_fkey FOREIGN KEY (rate_on) REFERENCES cny_fx_rates (rate_on);
ALTER TABLE cny_operations ADD CONSTRAINT cny_operations_counterparty_bank_id_fkey FOREIGN KEY (counterparty_bank_id) REFERENCES banks (id);
ALTER TABLE bank_devices ADD CONSTRAINT bank_devices_client_id_fkey FOREIGN KEY (client_id) REFERENCES clients (id);
ALTER TABLE bank_logins ADD CONSTRAINT bank_logins_device_id_fkey FOREIGN KEY (device_id) REFERENCES bank_devices (id);
ALTER TABLE fraud_watchlist ADD CONSTRAINT fraud_watchlist_recipient_account_id_fkey FOREIGN KEY (recipient_account_id) REFERENCES accounts (id);
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_sender_account_id_fkey FOREIGN KEY (sender_account_id) REFERENCES accounts (id);
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_recipient_account_id_fkey FOREIGN KEY (recipient_account_id) REFERENCES accounts (id);
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_login_id_fkey FOREIGN KEY (login_id) REFERENCES bank_logins (id);
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_watchlist_id_fkey FOREIGN KEY (watchlist_id) REFERENCES fraud_watchlist (id);
ALTER TABLE fraud_cases ADD CONSTRAINT fraud_cases_settled_transfer_id_fkey FOREIGN KEY (settled_transfer_id) REFERENCES transfers (id);
ALTER TABLE fraud_case_evidence ADD CONSTRAINT fraud_case_evidence_case_id_fkey FOREIGN KEY (case_id) REFERENCES fraud_cases (id);
ALTER TABLE fraud_case_evidence ADD CONSTRAINT fraud_case_evidence_transfer_id_fkey FOREIGN KEY (transfer_id) REFERENCES transfers (id);
ALTER TABLE cashback_months ADD CONSTRAINT cashback_months_client_id_fkey FOREIGN KEY (client_id) REFERENCES clients (id);
ALTER TABLE cashback_events ADD CONSTRAINT cashback_events_card_operation_id_fkey FOREIGN KEY (card_operation_id) REFERENCES card_operations (id);
ALTER TABLE cashback_events ADD CONSTRAINT cashback_events_purchase_id_fkey FOREIGN KEY (purchase_id) REFERENCES card_operations (id);
ALTER TABLE cashback_events ADD CONSTRAINT cashback_events_mcc_fkey FOREIGN KEY (mcc) REFERENCES cashback_rules (mcc);
ALTER TABLE cashback_events ADD CONSTRAINT cashback_events_client_id_month_start_fkey FOREIGN KEY (client_id, month_start) REFERENCES cashback_months (client_id, month_start);

-- индексы (внешние ключи и поиск по времени)
CREATE INDEX clients_bank_id_idx ON clients (bank_id);
CREATE INDEX clients_bank_id_city_id_idx ON clients (bank_id, city_id);
CREATE INDEX accounts_bank_id_idx ON accounts (bank_id);
CREATE INDEX accounts_client_id_idx ON accounts (client_id);
CREATE INDEX cards_bank_id_idx ON cards (bank_id);
CREATE INDEX cards_account_id_idx ON cards (account_id);
CREATE INDEX cards_replaces_id_idx ON cards (replaces_id);
CREATE INDEX cards_account_id_issued_at_idx ON cards (account_id, issued_at);
CREATE INDEX merchants_country_code_mcc_idx ON merchants (country_code, mcc);
CREATE INDEX card_operations_bank_id_idx ON card_operations (bank_id);
CREATE INDEX card_operations_card_id_idx ON card_operations (card_id);
CREATE INDEX card_operations_merchant_id_idx ON card_operations (merchant_id);
CREATE INDEX card_operations_related_operation_id_idx ON card_operations (related_operation_id);
CREATE INDEX card_operations_source_reference_idx ON card_operations (source, reference);
CREATE INDEX card_operations_card_id_occurred_at_idx ON card_operations (card_id, occurred_at);
CREATE INDEX transfers_bank_id_idx ON transfers (bank_id);
CREATE INDEX transfers_sender_account_id_idx ON transfers (sender_account_id);
CREATE INDEX transfers_recipient_account_id_idx ON transfers (recipient_account_id);
CREATE INDEX transfers_merchant_id_idx ON transfers (merchant_id);
CREATE INDEX transfers_source_reference_idx ON transfers (source, reference);
CREATE INDEX transfers_sender_account_id_occurred_at_idx ON transfers (sender_account_id, occurred_at);
CREATE INDEX account_entries_account_id_idx ON account_entries (account_id);
CREATE INDEX account_entries_card_operation_id_idx ON account_entries (card_operation_id);
CREATE INDEX account_entries_transfer_id_idx ON account_entries (transfer_id);
CREATE INDEX account_entries_account_id_occurred_at_id_idx ON account_entries (account_id, occurred_at, id);
CREATE INDEX credit_cards_bank_id_idx ON credit_cards (bank_id);
CREATE INDEX credit_card_events_credit_card_id_idx ON credit_card_events (credit_card_id);
CREATE INDEX credit_card_events_statement_id_idx ON credit_card_events (statement_id);
CREATE INDEX credit_card_events_credit_card_id_occurred_at_id_idx ON credit_card_events (credit_card_id, occurred_at, id);
CREATE INDEX consumer_loans_bank_id_idx ON consumer_loans (bank_id);
CREATE INDEX loan_installments_status_due_at_idx ON loan_installments (status, due_at);
CREATE INDEX loan_repayments_loan_id_installment_no_idx ON loan_repayments (loan_id, installment_no);
CREATE INDEX term_deposits_key_rate_on_idx ON term_deposits (key_rate_on);
CREATE INDEX cny_accounts_bank_id_idx ON cny_accounts (bank_id);
CREATE INDEX cny_operations_cny_account_id_idx ON cny_operations (cny_account_id);
CREATE INDEX cny_operations_rate_on_idx ON cny_operations (rate_on);
CREATE INDEX cny_operations_counterparty_bank_id_idx ON cny_operations (counterparty_bank_id);
CREATE INDEX cny_operations_cny_account_id_occurred_at_id_idx ON cny_operations (cny_account_id, occurred_at, id);
CREATE INDEX cny_operations_kind_occurred_at_idx ON cny_operations (kind, occurred_at);
CREATE INDEX bank_devices_client_id_idx ON bank_devices (client_id);
CREATE INDEX bank_logins_device_id_idx ON bank_logins (device_id);
CREATE INDEX bank_logins_device_id_occurred_at_idx ON bank_logins (device_id, occurred_at);
CREATE INDEX fraud_cases_sender_account_id_idx ON fraud_cases (sender_account_id);
CREATE INDEX fraud_cases_recipient_account_id_idx ON fraud_cases (recipient_account_id);
CREATE INDEX fraud_cases_login_id_idx ON fraud_cases (login_id);
CREATE INDEX fraud_cases_watchlist_id_idx ON fraud_cases (watchlist_id);
CREATE INDEX fraud_cases_status_requested_at_idx ON fraud_cases (status, requested_at);
CREATE INDEX fraud_case_evidence_transfer_id_idx ON fraud_case_evidence (transfer_id);
CREATE INDEX cashback_events_purchase_id_idx ON cashback_events (purchase_id);
CREATE INDEX cashback_events_mcc_idx ON cashback_events (mcc);
CREATE INDEX cashback_events_client_id_month_start_idx ON cashback_events (client_id, month_start);
CREATE INDEX cashback_events_client_id_month_start_id_idx ON cashback_events (client_id, month_start, id);
