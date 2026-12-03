-- crypto-data-v1 — ключи, проверки, внешние ключи, индексы. Выполнять после загрузки данных.
-- Сгенерировано из описания схемы; руками не править.

-- первичные ключи
ALTER TABLE assets ADD CONSTRAINT assets_pkey PRIMARY KEY (code);
ALTER TABLE markets ADD CONSTRAINT markets_pkey PRIMARY KEY (id);
ALTER TABLE exchange_accounts ADD CONSTRAINT exchange_accounts_pkey PRIMARY KEY (id);
ALTER TABLE fiat_transfers ADD CONSTRAINT fiat_transfers_pkey PRIMARY KEY (id);
ALTER TABLE balances ADD CONSTRAINT balances_pkey PRIMARY KEY (account_id, asset_code);
ALTER TABLE orders ADD CONSTRAINT orders_pkey PRIMARY KEY (id);
ALTER TABLE trades ADD CONSTRAINT trades_pkey PRIMARY KEY (id);
ALTER TABLE book_levels ADD CONSTRAINT book_levels_pkey PRIMARY KEY (market_id, round_no, side, price_minor);
ALTER TABLE blocks ADD CONSTRAINT blocks_pkey PRIMARY KEY (id);

-- уникальность
ALTER TABLE markets ADD CONSTRAINT markets_symbol_key UNIQUE (symbol);
ALTER TABLE exchange_accounts ADD CONSTRAINT exchange_accounts_bank_account_id_key UNIQUE (bank_account_id);
ALTER TABLE exchange_accounts ADD CONSTRAINT exchange_accounts_bank_client_id_key UNIQUE (bank_client_id);
ALTER TABLE fiat_transfers ADD CONSTRAINT fiat_transfers_bank_reference_key UNIQUE (bank_reference);
ALTER TABLE blocks ADD CONSTRAINT blocks_height_branch_status_key UNIQUE (height, branch_status);

-- допустимые значения и проверки
ALTER TABLE markets ADD CONSTRAINT markets_lot_check CHECK (lot_size_minor > 0);
ALTER TABLE fiat_transfers ADD CONSTRAINT fiat_transfers_direction_check CHECK (direction IN ('deposit', 'withdrawal'));
ALTER TABLE fiat_transfers ADD CONSTRAINT fiat_transfers_amount_check CHECK (amount_minor > 0);
ALTER TABLE balances ADD CONSTRAINT balances_amounts_check CHECK (opening_minor >= 0 AND closing_minor >= 0);
ALTER TABLE orders ADD CONSTRAINT orders_side_check CHECK (side IN ('buy', 'sell'));
ALTER TABLE orders ADD CONSTRAINT orders_status_check CHECK (status IN ('filled', 'cancelled'));
ALTER TABLE orders ADD CONSTRAINT orders_quantity_check CHECK (lots > 0 AND filled_lots BETWEEN 0 AND lots AND price_minor > 0);
ALTER TABLE orders ADD CONSTRAINT orders_completion_check CHECK ((status = 'filled') = (filled_lots = lots));
ALTER TABLE trades ADD CONSTRAINT trades_calculation_check CHECK (lots > 0 AND price_minor > 0 AND quote_minor = price_minor * lots);
ALTER TABLE book_levels ADD CONSTRAINT book_levels_side_check CHECK (side IN ('buy', 'sell'));
ALTER TABLE book_levels ADD CONSTRAINT book_levels_positive_check CHECK (lots > 0 AND price_minor > 0);
ALTER TABLE blocks ADD CONSTRAINT blocks_branch_status_check CHECK (branch_status IN ('canonical', 'orphan'));
ALTER TABLE blocks ADD CONSTRAINT blocks_height_valid_check CHECK (height >= 0);

-- внешние ключи
ALTER TABLE markets ADD CONSTRAINT markets_base_asset_fkey FOREIGN KEY (base_asset) REFERENCES assets (code);
ALTER TABLE markets ADD CONSTRAINT markets_quote_asset_fkey FOREIGN KEY (quote_asset) REFERENCES assets (code);
ALTER TABLE fiat_transfers ADD CONSTRAINT fiat_transfers_account_id_fkey FOREIGN KEY (account_id) REFERENCES exchange_accounts (id);
ALTER TABLE balances ADD CONSTRAINT balances_account_id_fkey FOREIGN KEY (account_id) REFERENCES exchange_accounts (id);
ALTER TABLE balances ADD CONSTRAINT balances_asset_code_fkey FOREIGN KEY (asset_code) REFERENCES assets (code);
ALTER TABLE orders ADD CONSTRAINT orders_market_id_fkey FOREIGN KEY (market_id) REFERENCES markets (id);
ALTER TABLE orders ADD CONSTRAINT orders_account_id_fkey FOREIGN KEY (account_id) REFERENCES exchange_accounts (id);
ALTER TABLE trades ADD CONSTRAINT trades_market_id_fkey FOREIGN KEY (market_id) REFERENCES markets (id);
ALTER TABLE trades ADD CONSTRAINT trades_maker_order_id_fkey FOREIGN KEY (maker_order_id) REFERENCES orders (id);
ALTER TABLE trades ADD CONSTRAINT trades_taker_order_id_fkey FOREIGN KEY (taker_order_id) REFERENCES orders (id);
ALTER TABLE book_levels ADD CONSTRAINT book_levels_market_id_fkey FOREIGN KEY (market_id) REFERENCES markets (id);
ALTER TABLE blocks ADD CONSTRAINT blocks_parent_id_fkey FOREIGN KEY (parent_id) REFERENCES blocks (id);

-- индексы (внешние ключи и поиск по времени)
CREATE INDEX markets_base_asset_idx ON markets (base_asset);
CREATE INDEX markets_quote_asset_idx ON markets (quote_asset);
CREATE INDEX fiat_transfers_account_id_idx ON fiat_transfers (account_id);
CREATE INDEX balances_asset_code_idx ON balances (asset_code);
CREATE INDEX orders_market_id_idx ON orders (market_id);
CREATE INDEX orders_account_id_idx ON orders (account_id);
CREATE INDEX orders_market_id_round_no_idx ON orders (market_id, round_no);
CREATE INDEX trades_market_id_idx ON trades (market_id);
CREATE INDEX trades_maker_order_id_idx ON trades (maker_order_id);
CREATE INDEX trades_taker_order_id_idx ON trades (taker_order_id);
CREATE INDEX trades_market_id_executed_at_idx ON trades (market_id, executed_at);
CREATE INDEX blocks_parent_id_idx ON blocks (parent_id);
