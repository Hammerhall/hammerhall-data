-- crypto-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.

-- ======================================================================
-- Активы и расчёты

CREATE TABLE assets (
    code     text NOT NULL,
    decimals integer NOT NULL
);
COMMENT ON TABLE assets IS 'Рубли и торгуемые цифровые активы';
COMMENT ON COLUMN assets.code IS 'Код актива';
COMMENT ON COLUMN assets.decimals IS 'Разрядность минимальной единицы';

-- ======================================================================
-- Торги

CREATE TABLE markets (
    id             integer NOT NULL,
    symbol         text NOT NULL,
    base_asset     text NOT NULL,
    quote_asset    text NOT NULL,
    lot_size_minor bigint NOT NULL
);
COMMENT ON TABLE markets IS 'Торговые пары с ценой в копейках за лот';
COMMENT ON COLUMN markets.id IS 'Код пары';
COMMENT ON COLUMN markets.symbol IS 'Обозначение пары';
COMMENT ON COLUMN markets.base_asset IS 'Покупаемый базовый актив';
COMMENT ON COLUMN markets.quote_asset IS 'Валюта цены';
COMMENT ON COLUMN markets.lot_size_minor IS 'Размер лота в минимальных единицах базового актива';

-- ======================================================================
-- Активы и расчёты

CREATE TABLE exchange_accounts (
    id              integer NOT NULL,
    bank_account_id bigint NOT NULL,
    bank_client_id  bigint NOT NULL
);
COMMENT ON TABLE exchange_accounts IS 'Участники биржи со ссылкой на банковский счёт';
COMMENT ON COLUMN exchange_accounts.id IS 'Код счёта биржи';
COMMENT ON COLUMN exchange_accounts.bank_account_id IS 'Код рублёвого счёта в наборе банка';
COMMENT ON COLUMN exchange_accounts.bank_client_id IS 'Код владельца счёта в наборе банка';

CREATE TABLE fiat_transfers (
    id             integer NOT NULL,
    account_id     integer NOT NULL,
    bank_reference text NOT NULL,
    occurred_at    timestamptz NOT NULL,
    direction      text NOT NULL,
    amount_minor   bigint NOT NULL
);
COMMENT ON TABLE fiat_transfers IS 'Учебное движение рублей между банком и биржей';
COMMENT ON COLUMN fiat_transfers.id IS 'Код операции на бирже';
COMMENT ON COLUMN fiat_transfers.account_id IS 'Счёт биржи';
COMMENT ON COLUMN fiat_transfers.bank_reference IS 'Синтетический идентификатор расчёта';
COMMENT ON COLUMN fiat_transfers.occurred_at IS 'Время расчёта (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fiat_transfers.direction IS 'Направление относительно биржи: deposit, withdrawal';
COMMENT ON COLUMN fiat_transfers.amount_minor IS 'Сумма в копейках';

CREATE TABLE balances (
    account_id    integer NOT NULL,
    asset_code    text NOT NULL,
    opening_minor bigint NOT NULL,
    closing_minor bigint NOT NULL
);
COMMENT ON TABLE balances IS 'Остатки до начала и после всех расчётов';
COMMENT ON COLUMN balances.account_id IS 'Счёт биржи';
COMMENT ON COLUMN balances.asset_code IS 'Актив';
COMMENT ON COLUMN balances.opening_minor IS 'Начальный остаток';
COMMENT ON COLUMN balances.closing_minor IS 'Конечный остаток';

-- ======================================================================
-- Торги

CREATE TABLE orders (
    id           integer NOT NULL,
    round_no     integer NOT NULL,
    market_id    integer NOT NULL,
    account_id   integer NOT NULL,
    submitted_at timestamptz NOT NULL,
    side         text NOT NULL,
    price_minor  bigint NOT NULL,
    lots         integer NOT NULL,
    filled_lots  integer NOT NULL,
    status       text NOT NULL
);
COMMENT ON TABLE orders IS 'Лимитные заявки и выполненный объём';
COMMENT ON COLUMN orders.id IS 'Код заявки';
COMMENT ON COLUMN orders.round_no IS 'Раунд независимого стакана';
COMMENT ON COLUMN orders.market_id IS 'Торговая пара';
COMMENT ON COLUMN orders.account_id IS 'Участник';
COMMENT ON COLUMN orders.submitted_at IS 'Момент подачи (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN orders.side IS 'Сторона заявки: buy, sell';
COMMENT ON COLUMN orders.price_minor IS 'Лимитная цена в копейках за лот';
COMMENT ON COLUMN orders.lots IS 'Запрошено лотов';
COMMENT ON COLUMN orders.filled_lots IS 'Исполнено лотов до снятия остатка';
COMMENT ON COLUMN orders.status IS 'Итог заявки: filled, cancelled';

CREATE TABLE trades (
    id             integer NOT NULL,
    market_id      integer NOT NULL,
    maker_order_id integer NOT NULL,
    taker_order_id integer NOT NULL,
    executed_at    timestamptz NOT NULL,
    price_minor    bigint NOT NULL,
    lots           integer NOT NULL,
    quote_minor    bigint NOT NULL
);
COMMENT ON TABLE trades IS 'Исполнения на пересечении лимитных цен';
COMMENT ON COLUMN trades.id IS 'Код исполнения';
COMMENT ON COLUMN trades.market_id IS 'Торговая пара';
COMMENT ON COLUMN trades.maker_order_id IS 'Ранее стоявшая заявка';
COMMENT ON COLUMN trades.taker_order_id IS 'Входящая заявка';
COMMENT ON COLUMN trades.executed_at IS 'Время исполнения (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN trades.price_minor IS 'Цена за лот в копейках';
COMMENT ON COLUMN trades.lots IS 'Исполнено лотов';
COMMENT ON COLUMN trades.quote_minor IS 'Сумма сделки в копейках';

CREATE TABLE book_levels (
    market_id   integer NOT NULL,
    round_no    integer NOT NULL,
    side        text NOT NULL,
    price_minor bigint NOT NULL,
    snapshot_at timestamptz NOT NULL,
    lots        integer NOT NULL
);
COMMENT ON TABLE book_levels IS 'Стакан после исполнения и до снятия остатка';
COMMENT ON COLUMN book_levels.market_id IS 'Торговая пара';
COMMENT ON COLUMN book_levels.round_no IS 'Раунд торгов';
COMMENT ON COLUMN book_levels.side IS 'Сторона стакана: buy, sell';
COMMENT ON COLUMN book_levels.price_minor IS 'Цена за лот';
COMMENT ON COLUMN book_levels.snapshot_at IS 'Момент снимка (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN book_levels.lots IS 'Сумма оставшихся лотов';

-- ======================================================================
-- Учебная цепочка блоков

CREATE TABLE blocks (
    id            integer NOT NULL,
    parent_id     integer,
    height        integer NOT NULL,
    observed_at   timestamptz NOT NULL,
    branch_status text NOT NULL
);
COMMENT ON TABLE blocks IS 'Синтетические блоки основной ветви и конкурирующие блоки';
COMMENT ON COLUMN blocks.id IS 'Синтетический ID блока';
COMMENT ON COLUMN blocks.parent_id IS 'Родитель';
COMMENT ON COLUMN blocks.height IS 'Высота начиная с нуля';
COMMENT ON COLUMN blocks.observed_at IS 'Время наблюдения (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN blocks.branch_status IS 'Положение блока: canonical, orphan';
