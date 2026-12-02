-- bnk-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.

-- ======================================================================
-- Банки и расчёты

CREATE TABLE banks (
    id             integer NOT NULL,
    country_code   text NOT NULL,
    name           text NOT NULL,
    currency       text NOT NULL,
    currency_scale smallint NOT NULL
);
COMMENT ON TABLE banks IS 'Банки';
COMMENT ON COLUMN banks.id IS 'Банк';
COMMENT ON COLUMN banks.country_code IS 'Страна банка, ISO alpha-2';
COMMENT ON COLUMN banks.name IS 'Вымышленное название';
COMMENT ON COLUMN banks.currency IS 'Валюта банка';
COMMENT ON COLUMN banks.currency_scale IS 'Десятичные знаки минимальной единицы валюты';

CREATE TABLE clients (
    id         integer NOT NULL,
    bank_id    integer NOT NULL,
    name       text NOT NULL,
    patronymic text,
    gender     text NOT NULL,
    birth_date date NOT NULL,
    city_id    integer NOT NULL,
    channel    text NOT NULL,
    segment    text NOT NULL,
    joined_at  timestamptz NOT NULL,
    left_at    timestamptz
);
COMMENT ON TABLE clients IS 'Клиенты';
COMMENT ON COLUMN clients.id IS 'Клиент';
COMMENT ON COLUMN clients.bank_id IS 'Банк';
COMMENT ON COLUMN clients.name IS 'Имя и фамилия';
COMMENT ON COLUMN clients.patronymic IS 'Отчество';
COMMENT ON COLUMN clients.gender IS 'Пол: f, m';
COMMENT ON COLUMN clients.birth_date IS 'Дата рождения';
COMMENT ON COLUMN clients.city_id IS 'Город World';
COMMENT ON COLUMN clients.channel IS 'Канал привлечения: app, branch, partner, referral';
COMMENT ON COLUMN clients.segment IS 'Роль банка: primary, shopping';
COMMENT ON COLUMN clients.joined_at IS 'Вступление (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN clients.left_at IS 'Уход (в TSV — секунды Unix, UTC)';

CREATE TABLE accounts (
    id            integer NOT NULL,
    bank_id       integer NOT NULL,
    client_id     integer NOT NULL,
    mask          text NOT NULL,
    kind          text NOT NULL,
    currency      text NOT NULL,
    opened_at     timestamptz NOT NULL,
    closed_at     timestamptz,
    balance_minor bigint NOT NULL
);
COMMENT ON TABLE accounts IS 'Счета';
COMMENT ON COLUMN accounts.id IS 'Счёт';
COMMENT ON COLUMN accounts.bank_id IS 'Банк';
COMMENT ON COLUMN accounts.client_id IS 'Владелец';
COMMENT ON COLUMN accounts.mask IS 'Маска номера счёта';
COMMENT ON COLUMN accounts.kind IS 'Тип: card, current, savings';
COMMENT ON COLUMN accounts.currency IS 'Валюта счёта';
COMMENT ON COLUMN accounts.opened_at IS 'Открыт (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN accounts.closed_at IS 'Закрыт (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN accounts.balance_minor IS 'Остаток в минимальных единицах валюты';

CREATE TABLE cards (
    id          integer NOT NULL,
    bank_id     integer NOT NULL,
    account_id  integer NOT NULL,
    mask        text NOT NULL,
    network     text NOT NULL,
    virtual     boolean NOT NULL,
    issued_at   timestamptz NOT NULL,
    expires_at  timestamptz NOT NULL,
    blocked_at  timestamptz,
    replaces_id integer
);
COMMENT ON TABLE cards IS 'Дебетовые карты';
COMMENT ON COLUMN cards.id IS 'Карта';
COMMENT ON COLUMN cards.bank_id IS 'Выпускающий банк';
COMMENT ON COLUMN cards.account_id IS 'Счёт';
COMMENT ON COLUMN cards.mask IS 'Маска номера карты';
COMMENT ON COLUMN cards.network IS 'Платёжная система: MIR, Mastercard, Visa, UnionPay';
COMMENT ON COLUMN cards.virtual IS 'Виртуальная';
COMMENT ON COLUMN cards.issued_at IS 'Выпуск (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cards.expires_at IS 'Конец срока действия, не включается (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cards.blocked_at IS 'Момент блокировки (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cards.replaces_id IS 'Предыдущая карта при перевыпуске';

CREATE TABLE merchants (
    id           integer NOT NULL,
    country_code text NOT NULL,
    name         text NOT NULL,
    mcc          integer NOT NULL,
    city_id      integer,
    online       boolean NOT NULL
);
COMMENT ON TABLE merchants IS 'Торговые точки';
COMMENT ON COLUMN merchants.id IS 'Точка';
COMMENT ON COLUMN merchants.country_code IS 'Страна';
COMMENT ON COLUMN merchants.name IS 'Название';
COMMENT ON COLUMN merchants.mcc IS 'Категория торговой точки';
COMMENT ON COLUMN merchants.city_id IS 'Город World для офлайн-точки';
COMMENT ON COLUMN merchants.online IS 'Онлайн';

CREATE TABLE card_operations (
    id                   bigint NOT NULL,
    bank_id              integer NOT NULL,
    card_id              integer NOT NULL,
    merchant_id          integer,
    occurred_at          timestamptz NOT NULL,
    kind                 text NOT NULL,
    status               text NOT NULL,
    reason               text,
    amount_minor         bigint NOT NULL,
    currency             text NOT NULL,
    amount_rub_kop       bigint,
    fx_rub_per_unit      numeric(16,8),
    source               text,
    reference            text,
    source_payment_id    bigint,
    related_operation_id bigint
);
COMMENT ON TABLE card_operations IS 'Операции по карте';
COMMENT ON COLUMN card_operations.id IS 'Операция';
COMMENT ON COLUMN card_operations.bank_id IS 'Банк';
COMMENT ON COLUMN card_operations.card_id IS 'Карта';
COMMENT ON COLUMN card_operations.merchant_id IS 'Торговая точка';
COMMENT ON COLUMN card_operations.occurred_at IS 'Момент операции (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN card_operations.kind IS 'Вид операции: purchase, refund, withdrawal, reversal';
COMMENT ON COLUMN card_operations.status IS 'Результат: approved, declined';
COMMENT ON COLUMN card_operations.reason IS 'Причина отказа';
COMMENT ON COLUMN card_operations.amount_minor IS 'Сумма в минимальных единицах валюты счёта';
COMMENT ON COLUMN card_operations.currency IS 'Валюта счёта';
COMMENT ON COLUMN card_operations.amount_rub_kop IS 'Исходная сумма авиаброни в копейках';
COMMENT ON COLUMN card_operations.fx_rub_per_unit IS 'Рублей за единицу валюты на дату брони UTC';
COMMENT ON COLUMN card_operations.source IS 'Набор-источник: sto, mov, air';
COMMENT ON COLUMN card_operations.reference IS 'Номер заказа, оплаты или брони';
COMMENT ON COLUMN card_operations.source_payment_id IS 'Номер платежа у магазина или кинотеатра';
COMMENT ON COLUMN card_operations.related_operation_id IS 'Исходная операция при отмене';

CREATE TABLE transfers (
    id                     bigint NOT NULL,
    bank_id                integer NOT NULL,
    sender_account_id      integer,
    recipient_account_id   integer,
    merchant_id            integer,
    counterparty           text,
    occurred_at            timestamptz NOT NULL,
    kind                   text NOT NULL,
    status                 text NOT NULL,
    reason                 text,
    amount_minor           bigint NOT NULL,
    currency               text NOT NULL,
    recipient_amount_minor bigint,
    recipient_currency     text,
    fee_minor              bigint NOT NULL,
    source                 text,
    reference              text,
    source_payment_id      bigint
);
COMMENT ON TABLE transfers IS 'Переводы и поступления';
COMMENT ON COLUMN transfers.id IS 'Перевод';
COMMENT ON COLUMN transfers.bank_id IS 'Банк инициатора или получателя';
COMMENT ON COLUMN transfers.sender_account_id IS 'Счёт списания';
COMMENT ON COLUMN transfers.recipient_account_id IS 'Счёт зачисления';
COMMENT ON COLUMN transfers.merchant_id IS 'Торговая точка';
COMMENT ON COLUMN transfers.counterparty IS 'Вымышленный внешний контрагент';
COMMENT ON COLUMN transfers.occurred_at IS 'Момент перевода (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN transfers.kind IS 'Вид перевода: opening, salary, advance, income, closure, sbp_self, sbp_p2p, sbp_c2b, sbp_c2b_refund, internal, faster_payments, sepa, sepa_instant, ach, wire, swift';
COMMENT ON COLUMN transfers.status IS 'Результат: approved, declined';
COMMENT ON COLUMN transfers.reason IS 'Причина отказа';
COMMENT ON COLUMN transfers.amount_minor IS 'Сумма в минимальных единицах исходной валюты';
COMMENT ON COLUMN transfers.currency IS 'Исходная валюта';
COMMENT ON COLUMN transfers.recipient_amount_minor IS 'Сумма зачисления при переводе между счетами';
COMMENT ON COLUMN transfers.recipient_currency IS 'Валюта зачисления при переводе между счетами';
COMMENT ON COLUMN transfers.fee_minor IS 'Комиссия в минимальных единицах исходной валюты';
COMMENT ON COLUMN transfers.source IS 'Набор-источник: sto, mov';
COMMENT ON COLUMN transfers.reference IS 'Номер заказа или оплаты';
COMMENT ON COLUMN transfers.source_payment_id IS 'Номер платежа у источника';

CREATE TABLE account_entries (
    id                bigint NOT NULL,
    account_id        integer NOT NULL,
    card_operation_id bigint,
    transfer_id       bigint,
    occurred_at       timestamptz NOT NULL,
    kind              text NOT NULL,
    amount_minor      bigint NOT NULL,
    balance_minor     bigint NOT NULL
);
COMMENT ON TABLE account_entries IS 'Проводки по счетам';
COMMENT ON COLUMN account_entries.id IS 'Проводка';
COMMENT ON COLUMN account_entries.account_id IS 'Счёт';
COMMENT ON COLUMN account_entries.card_operation_id IS 'Карточная операция';
COMMENT ON COLUMN account_entries.transfer_id IS 'Перевод';
COMMENT ON COLUMN account_entries.occurred_at IS 'Момент проводки (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN account_entries.kind IS 'Вид проводки: debit, credit, fee';
COMMENT ON COLUMN account_entries.amount_minor IS 'Изменение остатка со знаком';
COMMENT ON COLUMN account_entries.balance_minor IS 'Остаток сразу после проводки';
