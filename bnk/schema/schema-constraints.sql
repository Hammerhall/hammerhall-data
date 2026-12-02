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

-- уникальность
ALTER TABLE banks ADD CONSTRAINT banks_country_code_key UNIQUE (country_code);
ALTER TABLE credit_cards ADD CONSTRAINT credit_cards_client_id_key UNIQUE (client_id);
ALTER TABLE credit_card_statements ADD CONSTRAINT credit_card_statements_credit_card_id_period_start_key UNIQUE (credit_card_id, period_start);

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
