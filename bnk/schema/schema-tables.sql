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

-- ======================================================================
-- Кредитные карты, выписки и погашение

CREATE TABLE credit_cards (
    id                integer NOT NULL,
    client_id         integer NOT NULL,
    bank_id           integer NOT NULL,
    mask              text NOT NULL,
    issued_at         timestamptz NOT NULL,
    credit_limit_kop  bigint NOT NULL,
    annual_rate_bps   integer NOT NULL,
    minimum_bps       integer NOT NULL,
    minimum_floor_kop bigint NOT NULL,
    grace_days        integer NOT NULL,
    principal_kop     bigint NOT NULL,
    interest_kop      bigint NOT NULL
);
COMMENT ON TABLE credit_cards IS 'Учебные кредитные линии «Драупнира»';
COMMENT ON COLUMN credit_cards.id IS 'Кредитная карта';
COMMENT ON COLUMN credit_cards.client_id IS 'Клиент банка';
COMMENT ON COLUMN credit_cards.bank_id IS 'Банк';
COMMENT ON COLUMN credit_cards.mask IS 'Маска карты';
COMMENT ON COLUMN credit_cards.issued_at IS 'Выпуск (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN credit_cards.credit_limit_kop IS 'Лимит основного долга, копейки';
COMMENT ON COLUMN credit_cards.annual_rate_bps IS 'Учебная годовая ставка в базисных пунктах';
COMMENT ON COLUMN credit_cards.minimum_bps IS 'Минимальный платёж как доля долга в базисных пунктах';
COMMENT ON COLUMN credit_cards.minimum_floor_kop IS 'Нижняя граница минимального платежа, копейки';
COMMENT ON COLUMN credit_cards.grace_days IS 'Дней от выписки до срока платежа';
COMMENT ON COLUMN credit_cards.principal_kop IS 'Основной долг на срезе, копейки';
COMMENT ON COLUMN credit_cards.interest_kop IS 'Начисленные непогашенные проценты на срезе, копейки';

CREATE TABLE credit_card_statements (
    id                   bigint NOT NULL,
    credit_card_id       integer NOT NULL,
    period_start         date NOT NULL,
    issued_at            timestamptz NOT NULL,
    due_at               timestamptz NOT NULL,
    opening_debt_kop     bigint NOT NULL,
    purchases_kop        bigint NOT NULL,
    statement_debt_kop   bigint NOT NULL,
    minimum_payment_kop  bigint NOT NULL,
    paid_kop             bigint NOT NULL,
    interest_charged_kop bigint,
    outcome              text NOT NULL
);
COMMENT ON TABLE credit_card_statements IS 'Выписки по расчётным периодам';
COMMENT ON COLUMN credit_card_statements.id IS 'Выписка';
COMMENT ON COLUMN credit_card_statements.credit_card_id IS 'Кредитная карта';
COMMENT ON COLUMN credit_card_statements.period_start IS 'Первый день расчётного месяца';
COMMENT ON COLUMN credit_card_statements.issued_at IS 'Выписка сформирована (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN credit_card_statements.due_at IS 'Срок обязательного платежа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN credit_card_statements.opening_debt_kop IS 'Долг до покупок расчётного месяца, копейки';
COMMENT ON COLUMN credit_card_statements.purchases_kop IS 'Одобренные покупки расчётного месяца, копейки';
COMMENT ON COLUMN credit_card_statements.statement_debt_kop IS 'Долг по выписке, копейки';
COMMENT ON COLUMN credit_card_statements.minimum_payment_kop IS 'Обязательный платёж, копейки';
COMMENT ON COLUMN credit_card_statements.paid_kop IS 'Погашено по этой выписке к сроку или срезу, копейки';
COMMENT ON COLUMN credit_card_statements.interest_charged_kop IS 'Проценты на дату платежа, копейки';
COMMENT ON COLUMN credit_card_statements.outcome IS 'Исполнение выписки: pending, paid_in_grace, minimum_paid, overdue';

CREATE TABLE credit_card_events (
    id                  bigint NOT NULL,
    credit_card_id      integer NOT NULL,
    statement_id        bigint,
    occurred_at         timestamptz NOT NULL,
    kind                text NOT NULL,
    status              text NOT NULL,
    amount_kop          bigint NOT NULL,
    principal_delta_kop bigint NOT NULL,
    interest_delta_kop  bigint NOT NULL,
    principal_after_kop bigint NOT NULL,
    interest_after_kop  bigint NOT NULL
);
COMMENT ON TABLE credit_card_events IS 'Журнал движений основного долга и процентов';
COMMENT ON COLUMN credit_card_events.id IS 'Операция';
COMMENT ON COLUMN credit_card_events.credit_card_id IS 'Кредитная карта';
COMMENT ON COLUMN credit_card_events.statement_id IS 'Выписка для взноса или процентов';
COMMENT ON COLUMN credit_card_events.occurred_at IS 'Момент операции (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN credit_card_events.kind IS 'Вид операции: purchase, payment, interest';
COMMENT ON COLUMN credit_card_events.status IS 'Итог операции: approved, declined';
COMMENT ON COLUMN credit_card_events.amount_kop IS 'Сумма, копейки';
COMMENT ON COLUMN credit_card_events.principal_delta_kop IS 'Изменение основного долга, копейки';
COMMENT ON COLUMN credit_card_events.interest_delta_kop IS 'Изменение остатка процентов, копейки';
COMMENT ON COLUMN credit_card_events.principal_after_kop IS 'Основной долг после операции, копейки';
COMMENT ON COLUMN credit_card_events.interest_after_kop IS 'Остаток процентов после операции, копейки';

-- ======================================================================
-- Потребительские кредиты и графики

CREATE TABLE consumer_loans (
    id                        integer NOT NULL,
    client_id                 integer NOT NULL,
    bank_id                   integer NOT NULL,
    issued_at                 timestamptz NOT NULL,
    matures_at                timestamptz NOT NULL,
    closed_at                 timestamptz,
    term_months               integer NOT NULL,
    annual_rate_bps           integer NOT NULL,
    principal_kop             bigint NOT NULL,
    regular_payment_kop       bigint NOT NULL,
    principal_outstanding_kop bigint NOT NULL,
    overdue_kop               bigint NOT NULL,
    status                    text NOT NULL
);
COMMENT ON TABLE consumer_loans IS 'Учебные рублёвые потребительские кредиты';
COMMENT ON COLUMN consumer_loans.id IS 'Кредит';
COMMENT ON COLUMN consumer_loans.client_id IS 'Заёмщик';
COMMENT ON COLUMN consumer_loans.bank_id IS 'Банк';
COMMENT ON COLUMN consumer_loans.issued_at IS 'Время выдачи кредита (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN consumer_loans.matures_at IS 'Срок последнего взноса по договору (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN consumer_loans.closed_at IS 'Момент полного погашения (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN consumer_loans.term_months IS 'Срок в месяцах';
COMMENT ON COLUMN consumer_loans.annual_rate_bps IS 'Ставка годовых в базисных пунктах';
COMMENT ON COLUMN consumer_loans.principal_kop IS 'Выданная сумма, копейки';
COMMENT ON COLUMN consumer_loans.regular_payment_kop IS 'Аннуитетный взнос до корректировки последнего месяца, копейки';
COMMENT ON COLUMN consumer_loans.principal_outstanding_kop IS 'Непогашенный основной долг, копейки';
COMMENT ON COLUMN consumer_loans.overdue_kop IS 'Непогашенная сумма взносов со сроком до среза, копейки';
COMMENT ON COLUMN consumer_loans.status IS 'Статус кредита: active, overdue, repaid';

CREATE TABLE loan_installments (
    loan_id            integer NOT NULL,
    installment_no     integer NOT NULL,
    due_at             timestamptz NOT NULL,
    principal_due_kop  bigint NOT NULL,
    interest_due_kop   bigint NOT NULL,
    amount_due_kop     bigint NOT NULL,
    principal_paid_kop bigint NOT NULL,
    interest_paid_kop  bigint NOT NULL,
    settled_at         timestamptz,
    days_past_due      integer NOT NULL,
    status             text NOT NULL
);
COMMENT ON TABLE loan_installments IS 'Договорной график и его исполнение на срезе';
COMMENT ON COLUMN loan_installments.loan_id IS 'Кредит';
COMMENT ON COLUMN loan_installments.installment_no IS 'Порядковый номер взноса';
COMMENT ON COLUMN loan_installments.due_at IS 'Срок взноса (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN loan_installments.principal_due_kop IS 'Основной долг к погашению, копейки';
COMMENT ON COLUMN loan_installments.interest_due_kop IS 'Договорные проценты, копейки';
COMMENT ON COLUMN loan_installments.amount_due_kop IS 'Полная сумма по графику, копейки';
COMMENT ON COLUMN loan_installments.principal_paid_kop IS 'Погашенный основной долг, копейки';
COMMENT ON COLUMN loan_installments.interest_paid_kop IS 'Погашенные проценты, копейки';
COMMENT ON COLUMN loan_installments.settled_at IS 'Время полного погашения взноса (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN loan_installments.days_past_due IS 'Дни просрочки к погашению или срезу';
COMMENT ON COLUMN loan_installments.status IS 'Исполнение взноса: pending, paid_on_time, paid_late, overdue, partial_overdue';

CREATE TABLE loan_repayments (
    id             bigint NOT NULL,
    loan_id        integer NOT NULL,
    payment_no     integer NOT NULL,
    installment_no integer NOT NULL,
    paid_at        timestamptz NOT NULL,
    amount_kop     bigint NOT NULL,
    principal_kop  bigint NOT NULL,
    interest_kop   bigint NOT NULL
);
COMMENT ON TABLE loan_repayments IS 'Распределение фактических платежей по взносам';
COMMENT ON COLUMN loan_repayments.id IS 'Строка распределения';
COMMENT ON COLUMN loan_repayments.loan_id IS 'Кредит';
COMMENT ON COLUMN loan_repayments.payment_no IS 'Идентификатор платежа внутри кредита';
COMMENT ON COLUMN loan_repayments.installment_no IS 'Погашаемый взнос';
COMMENT ON COLUMN loan_repayments.paid_at IS 'Момент платежа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN loan_repayments.amount_kop IS 'Распределённая часть платежа, копейки';
COMMENT ON COLUMN loan_repayments.principal_kop IS 'На основной долг, копейки';
COMMENT ON COLUMN loan_repayments.interest_kop IS 'На договорные проценты, копейки';

-- ======================================================================
-- Вклады и накопительные счета

CREATE TABLE bank_key_rates (
    effective_on    date NOT NULL,
    annual_rate_bps integer NOT NULL,
    source          text NOT NULL
);
COMMENT ON TABLE bank_key_rates IS 'Историческая ключевая ставка и учебный сценарий';
COMMENT ON COLUMN bank_key_rates.effective_on IS 'Первый день действия ставки по Москве';
COMMENT ON COLUMN bank_key_rates.annual_rate_bps IS 'Годовая ставка в базисных пунктах';
COMMENT ON COLUMN bank_key_rates.source IS 'Происхождение: published, scenario';

CREATE TABLE term_deposits (
    id                 integer NOT NULL,
    client_id          integer NOT NULL,
    opened_on          date NOT NULL,
    matures_on         date NOT NULL,
    closed_at          timestamptz,
    accrual_end_on     date NOT NULL,
    term_months        integer NOT NULL,
    principal_kop      bigint NOT NULL,
    key_rate_on        date NOT NULL,
    spread_bps         integer NOT NULL,
    annual_rate_bps    integer NOT NULL,
    accrued_unpaid_kop bigint NOT NULL,
    interest_paid_kop  bigint NOT NULL,
    balance_kop        bigint NOT NULL
);
COMMENT ON TABLE term_deposits IS 'Срочные вклады с фиксированной ставкой';
COMMENT ON COLUMN term_deposits.id IS 'Вклад';
COMMENT ON COLUMN term_deposits.client_id IS 'Вкладчик';
COMMENT ON COLUMN term_deposits.opened_on IS 'День открытия';
COMMENT ON COLUMN term_deposits.matures_on IS 'День договорного окончания';
COMMENT ON COLUMN term_deposits.closed_at IS 'Время выплаты при закрытии (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN term_deposits.accrual_end_on IS 'Следующий день после последнего в расчёте процентов';
COMMENT ON COLUMN term_deposits.term_months IS 'Срок в месяцах';
COMMENT ON COLUMN term_deposits.principal_kop IS 'Начальная сумма вклада, копейки';
COMMENT ON COLUMN term_deposits.key_rate_on IS 'Дата действия ключевой ставки на открытие';
COMMENT ON COLUMN term_deposits.spread_bps IS 'Сколько базисных пунктов вычитается из ключевой ставки при открытии';
COMMENT ON COLUMN term_deposits.annual_rate_bps IS 'Фиксированная годовая ставка в базисных пунктах';
COMMENT ON COLUMN term_deposits.accrued_unpaid_kop IS 'Начисленные к срезу, но не выплаченные проценты, копейки';
COMMENT ON COLUMN term_deposits.interest_paid_kop IS 'Выплаченные проценты, копейки';
COMMENT ON COLUMN term_deposits.balance_kop IS 'Проведённый остаток вклада, копейки';

CREATE TABLE deposit_events (
    id                bigint NOT NULL,
    deposit_id        integer NOT NULL,
    occurred_at       timestamptz NOT NULL,
    kind              text NOT NULL,
    amount_kop        bigint NOT NULL,
    balance_after_kop bigint NOT NULL
);
COMMENT ON TABLE deposit_events IS 'Открытие, начисление и выплата по вкладу';
COMMENT ON COLUMN deposit_events.id IS 'Операция';
COMMENT ON COLUMN deposit_events.deposit_id IS 'Вклад';
COMMENT ON COLUMN deposit_events.occurred_at IS 'Момент проводки (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN deposit_events.kind IS 'Операция: funding, interest, payout';
COMMENT ON COLUMN deposit_events.amount_kop IS 'Изменение остатка со знаком, копейки';
COMMENT ON COLUMN deposit_events.balance_after_kop IS 'Остаток после операции, копейки';

CREATE TABLE savings_balances (
    account_id          integer NOT NULL,
    spread_bps          integer NOT NULL,
    principal_kop       bigint NOT NULL,
    capitalized_kop     bigint NOT NULL,
    accrued_unpaid_kop  bigint NOT NULL,
    paid_on_closure_kop bigint NOT NULL
);
COMMENT ON TABLE savings_balances IS 'Остатки рублёвых накопительных счетов';
COMMENT ON COLUMN savings_balances.account_id IS 'Накопительный счёт';
COMMENT ON COLUMN savings_balances.spread_bps IS 'Скидка к действующей ключевой ставке в базисных пунктах';
COMMENT ON COLUMN savings_balances.principal_kop IS 'Основной остаток из банковского журнала, копейки';
COMMENT ON COLUMN savings_balances.capitalized_kop IS 'Капитализированные проценты на срезе, копейки';
COMMENT ON COLUMN savings_balances.accrued_unpaid_kop IS 'Некапитализированные проценты, копейки';
COMMENT ON COLUMN savings_balances.paid_on_closure_kop IS 'Проценты, выплаченные при закрытии, копейки';

CREATE TABLE savings_interest_periods (
    account_id           integer NOT NULL,
    period_start         date NOT NULL,
    period_end           date NOT NULL,
    opening_interest_kop bigint NOT NULL,
    interest_kop         bigint NOT NULL,
    credited_at          timestamptz
);
COMMENT ON TABLE savings_interest_periods IS 'Проценты за неперекрывающиеся периоды';
COMMENT ON COLUMN savings_interest_periods.account_id IS 'Накопительный счёт';
COMMENT ON COLUMN savings_interest_periods.period_start IS 'Первый включённый день расчёта по Москве';
COMMENT ON COLUMN savings_interest_periods.period_end IS 'Следующий день после последнего в расчёте';
COMMENT ON COLUMN savings_interest_periods.opening_interest_kop IS 'Капитализированные проценты на начало периода, копейки';
COMMENT ON COLUMN savings_interest_periods.interest_kop IS 'Доход за период, копейки';
COMMENT ON COLUMN savings_interest_periods.credited_at IS 'Капитализация или выплата при закрытии (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Юаневые счета и валютные операции

CREATE TABLE cny_fx_rates (
    rate_on     date NOT NULL,
    rub_per_cny numeric(14,6) NOT NULL
);
COMMENT ON TABLE cny_fx_rates IS 'Синтетический ежедневный курс RUB за CNY';
COMMENT ON COLUMN cny_fx_rates.rate_on IS 'Дата котировки по UTC';
COMMENT ON COLUMN cny_fx_rates.rub_per_cny IS 'Рублей за юань';

CREATE TABLE cny_accounts (
    id                integer NOT NULL,
    client_id         integer NOT NULL,
    bank_id           integer NOT NULL,
    mask              text NOT NULL,
    opened_at         timestamptz NOT NULL,
    rub_balance_kop   bigint NOT NULL,
    cny_balance_minor bigint NOT NULL
);
COMMENT ON TABLE cny_accounts IS 'Учебные юаневые счета «Драупнира»';
COMMENT ON COLUMN cny_accounts.id IS 'Юаневый счёт';
COMMENT ON COLUMN cny_accounts.client_id IS 'Клиент';
COMMENT ON COLUMN cny_accounts.bank_id IS 'Банк';
COMMENT ON COLUMN cny_accounts.mask IS 'Маска счёта';
COMMENT ON COLUMN cny_accounts.opened_at IS 'Время открытия (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cny_accounts.rub_balance_kop IS 'Рублёвый расчётный остаток, копейки';
COMMENT ON COLUMN cny_accounts.cny_balance_minor IS 'Остаток в сотых долях юаня';

CREATE TABLE cny_operations (
    id                      bigint NOT NULL,
    cny_account_id          integer NOT NULL,
    occurred_at             timestamptz NOT NULL,
    kind                    text NOT NULL,
    rate_on                 date,
    counterparty_bank_id    integer,
    rub_delta_kop           bigint NOT NULL,
    cny_delta_minor         bigint NOT NULL,
    rub_balance_after_kop   bigint NOT NULL,
    cny_balance_after_minor bigint NOT NULL
);
COMMENT ON TABLE cny_operations IS 'Парные валютные движения и переводы в юанях';
COMMENT ON COLUMN cny_operations.id IS 'Операция';
COMMENT ON COLUMN cny_operations.cny_account_id IS 'Юаневый счёт';
COMMENT ON COLUMN cny_operations.occurred_at IS 'Время операции (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cny_operations.kind IS 'Операция: rub_funding, buy_cny, sell_cny, cny_incoming, cny_outgoing';
COMMENT ON COLUMN cny_operations.rate_on IS 'Котировка для конвертации';
COMMENT ON COLUMN cny_operations.counterparty_bank_id IS 'Банк второй стороны перевода';
COMMENT ON COLUMN cny_operations.rub_delta_kop IS 'Изменение рублёвого остатка, копейки';
COMMENT ON COLUMN cny_operations.cny_delta_minor IS 'Изменение валютного остатка, сотые доли юаня';
COMMENT ON COLUMN cny_operations.rub_balance_after_kop IS 'Рублёвый остаток сразу после операции';
COMMENT ON COLUMN cny_operations.cny_balance_after_minor IS 'Юаневый остаток сразу после операции';

-- ======================================================================
-- Входы в приложение и разбор переводов

CREATE TABLE bank_devices (
    id            integer NOT NULL,
    client_id     integer NOT NULL,
    platform      text NOT NULL,
    first_seen_at timestamptz NOT NULL,
    trusted_at    timestamptz,
    revoked_at    timestamptz
);
COMMENT ON TABLE bank_devices IS 'Синтетические устройства приложения';
COMMENT ON COLUMN bank_devices.id IS 'Устройство';
COMMENT ON COLUMN bank_devices.client_id IS 'Владелец';
COMMENT ON COLUMN bank_devices.platform IS 'Платформа: android, ios, web';
COMMENT ON COLUMN bank_devices.first_seen_at IS 'Первое появление (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN bank_devices.trusted_at IS 'Подтверждение устройства (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN bank_devices.revoked_at IS 'Отзыв доверия (в TSV — секунды Unix, UTC)';

CREATE TABLE bank_logins (
    id          bigint NOT NULL,
    device_id   integer NOT NULL,
    occurred_at timestamptz NOT NULL,
    outcome     text NOT NULL
);
COMMENT ON TABLE bank_logins IS 'Попытки входа и проверки устройства';
COMMENT ON COLUMN bank_logins.id IS 'Попытка входа';
COMMENT ON COLUMN bank_logins.device_id IS 'Устройство';
COMMENT ON COLUMN bank_logins.occurred_at IS 'Время попытки (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN bank_logins.outcome IS 'Итог входа: success, bad_credentials, challenge_failed, device_revoked';

CREATE TABLE fraud_watchlist (
    id                   integer NOT NULL,
    recipient_account_id integer NOT NULL,
    listed_at            timestamptz NOT NULL,
    source               text NOT NULL
);
COMMENT ON TABLE fraud_watchlist IS 'Учебный список получателей для проверки';
COMMENT ON COLUMN fraud_watchlist.id IS 'Запись в учебном списке';
COMMENT ON COLUMN fraud_watchlist.recipient_account_id IS 'Проверяемый счёт';
COMMENT ON COLUMN fraud_watchlist.listed_at IS 'Начало действия записи (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fraud_watchlist.source IS 'Происхождение записи: synthetic';

CREATE TABLE fraud_cases (
    id                   bigint NOT NULL,
    sender_account_id    integer NOT NULL,
    recipient_account_id integer NOT NULL,
    login_id             bigint NOT NULL,
    watchlist_id         integer,
    settled_transfer_id  bigint,
    requested_at         timestamptz NOT NULL,
    hold_until           timestamptz,
    resolved_at          timestamptz,
    amount_kop           bigint NOT NULL,
    reason               text NOT NULL,
    status               text NOT NULL
);
COMMENT ON TABLE fraud_cases IS 'Проверки, отказы и наблюдения по переводам';
COMMENT ON COLUMN fraud_cases.id IS 'Кейс';
COMMENT ON COLUMN fraud_cases.sender_account_id IS 'Счёт отправителя';
COMMENT ON COLUMN fraud_cases.recipient_account_id IS 'Счёт получателя';
COMMENT ON COLUMN fraud_cases.login_id IS 'Последний подходящий успешный вход';
COMMENT ON COLUMN fraud_cases.watchlist_id IS 'Совпадение по учебному списку';
COMMENT ON COLUMN fraud_cases.settled_transfer_id IS 'Проведённый перевод';
COMMENT ON COLUMN fraud_cases.requested_at IS 'Поступила заявка или проведён наблюдаемый перевод (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fraud_cases.hold_until IS 'До какого момента приостановлена заявка (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fraud_cases.resolved_at IS 'Решение или регистрация наблюдения (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fraud_cases.amount_kop IS 'Сумма перевода, копейки';
COMMENT ON COLUMN fraud_cases.reason IS 'Причина кейса: routine_review, watchlist_match, customer_report, rapid_pass_through';
COMMENT ON COLUMN fraud_cases.status IS 'Состояние на срезе: pending, released, declined, flagged';

CREATE TABLE fraud_case_evidence (
    case_id     bigint NOT NULL,
    transfer_id bigint NOT NULL
);
COMMENT ON TABLE fraud_case_evidence IS 'Проведённые входящие платежи для разбора кейса';
COMMENT ON COLUMN fraud_case_evidence.case_id IS 'Кейс';
COMMENT ON COLUMN fraud_case_evidence.transfer_id IS 'Входящий перевод';

-- ======================================================================
-- Категории и регистр кешбэка

CREATE TABLE cashback_rules (
    mcc      integer NOT NULL,
    category text NOT NULL,
    rate_bps integer NOT NULL
);
COMMENT ON TABLE cashback_rules IS 'Учебные ставки кешбэка по MCC';
COMMENT ON COLUMN cashback_rules.mcc IS 'Код категории торговой точки';
COMMENT ON COLUMN cashback_rules.category IS 'Категория';
COMMENT ON COLUMN cashback_rules.rate_bps IS 'Ставка в базисных пунктах';

CREATE TABLE cashback_months (
    client_id    integer NOT NULL,
    month_start  date NOT NULL,
    cap_kop      bigint NOT NULL,
    earned_kop   bigint NOT NULL,
    reversed_kop bigint NOT NULL,
    net_kop      bigint NOT NULL
);
COMMENT ON TABLE cashback_months IS 'Кешбэк клиента за исходный расчётный месяц';
COMMENT ON COLUMN cashback_months.client_id IS 'Клиент';
COMMENT ON COLUMN cashback_months.month_start IS 'Первое число месяца покупки по Москве';
COMMENT ON COLUMN cashback_months.cap_kop IS 'Лимит на клиента за месяц, копейки';
COMMENT ON COLUMN cashback_months.earned_kop IS 'Начислено, копейки';
COMMENT ON COLUMN cashback_months.reversed_kop IS 'Скорректировано возвратами, копейки без знака';
COMMENT ON COLUMN cashback_months.net_kop IS 'Итог, копейки';

CREATE TABLE cashback_events (
    id                  bigint NOT NULL,
    client_id           integer NOT NULL,
    month_start         date NOT NULL,
    card_operation_id   bigint NOT NULL,
    purchase_id         bigint NOT NULL,
    mcc                 integer NOT NULL,
    occurred_at         timestamptz NOT NULL,
    kind                text NOT NULL,
    purchase_amount_kop bigint NOT NULL,
    delta_kop           bigint NOT NULL
);
COMMENT ON TABLE cashback_events IS 'Начисления и отмены начислений при возврате';
COMMENT ON COLUMN cashback_events.id IS 'Строка регистра';
COMMENT ON COLUMN cashback_events.client_id IS 'Клиент';
COMMENT ON COLUMN cashback_events.month_start IS 'Месяц исходной покупки';
COMMENT ON COLUMN cashback_events.card_operation_id IS 'Покупка, возврат или отмена';
COMMENT ON COLUMN cashback_events.purchase_id IS 'Исходная покупка';
COMMENT ON COLUMN cashback_events.mcc IS 'Код категории исходной покупки';
COMMENT ON COLUMN cashback_events.occurred_at IS 'Время карточной операции (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cashback_events.kind IS 'Тип движения кешбэка: earned, reversed';
COMMENT ON COLUMN cashback_events.purchase_amount_kop IS 'Сумма покупки либо привязанная к ней часть возврата, копейки';
COMMENT ON COLUMN cashback_events.delta_kop IS 'Изменение кешбэка, копейки со знаком';
