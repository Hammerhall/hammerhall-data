-- bnk-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.
-- Сырые нагрузки — jsonb; в TSV они — компактный JSON одной строкой (без пробелов и обратной косой).

-- ======================================================================
-- Банки и справочники

CREATE TABLE banks (
    id            integer NOT NULL,
    code          text NOT NULL,
    name          text NOT NULL,
    country_code  text NOT NULL,
    currency      text NOT NULL,
    card_schemes  text NOT NULL,
    domestic_rail text NOT NULL
);
COMMENT ON TABLE banks IS 'Четырнадцать банков набора: «Драупнир» и по одному на тринадцать стран';
COMMENT ON COLUMN banks.id IS 'Банк; «Драупнир» — 1';
COMMENT ON COLUMN banks.code IS 'Короткий код банка';
COMMENT ON COLUMN banks.name IS 'Название (выдуманное — вещи и сокровища скандинавских мифов)';
COMMENT ON COLUMN banks.country_code IS 'Страна — ISO 3166-1 alpha-3, как countries.code набора «Мир»';
COMMENT ON COLUMN banks.currency IS 'Валюта счетов — ISO 4217';
COMMENT ON COLUMN banks.card_schemes IS 'Платёжные системы карт через запятую, первая — основная';
COMMENT ON COLUMN banks.domestic_rail IS 'Быстрые переводы внутри страны: sbp, faster_payments, sepa_instant, ach, upi, …';

CREATE TABLE mcc (
    code     text NOT NULL,
    name_ru  text NOT NULL,
    name_en  text NOT NULL,
    category text NOT NULL
);
COMMENT ON TABLE mcc IS 'Коды категорий торговых точек (MCC) набора';
COMMENT ON COLUMN mcc.code IS 'MCC — четыре цифры';
COMMENT ON COLUMN mcc.name_ru IS 'Название по-русски';
COMMENT ON COLUMN mcc.name_en IS 'Название по-английски';
COMMENT ON COLUMN mcc.category IS 'Группа для кешбэка и отчётов: groceries, cafe, transport, …';

CREATE TABLE merchants (
    id           bigint NOT NULL,
    name         text NOT NULL,
    mcc          text NOT NULL,
    country_code text NOT NULL,
    city_id      bigint,
    is_online    boolean NOT NULL,
    bank_id      integer
);
COMMENT ON TABLE merchants IS 'Торговые точки: выдуманные, по странам и городам; связанные — «Кременъ», «Свартальвхейм», авиакомпания PG (id 1–3), в конце — игра «Вигрид» и клубы лиги «Девять миров» (сайт и приложение, касса стадиона)';
COMMENT ON COLUMN merchants.id IS 'Точка';
COMMENT ON COLUMN merchants.name IS 'Название на вывеске / в выписке';
COMMENT ON COLUMN merchants.mcc IS 'Категория';
COMMENT ON COLUMN merchants.country_code IS 'Страна — ISO 3166-1 alpha-3';
COMMENT ON COLUMN merchants.city_id IS 'Город «Мира» (cities.id wld-data-v1); у онлайн-точек — пусто';
COMMENT ON COLUMN merchants.is_online IS 'Онлайн-точка';
COMMENT ON COLUMN merchants.bank_id IS 'Банк — у банкоматов (MCC 6011)';

CREATE TABLE organizations (
    id           bigint NOT NULL,
    name         text NOT NULL,
    country_code text NOT NULL,
    city_id      bigint,
    industry     text NOT NULL
);
COMMENT ON TABLE organizations IS 'Организации-контрагенты: работодатели и плательщики поступлений; бизнес-счетов в наборе нет';
COMMENT ON COLUMN organizations.id IS 'Организация';
COMMENT ON COLUMN organizations.name IS 'Название';
COMMENT ON COLUMN organizations.country_code IS 'Страна — ISO 3166-1 alpha-3';
COMMENT ON COLUMN organizations.city_id IS 'Город «Мира»';
COMMENT ON COLUMN organizations.industry IS 'Отрасль: construction, logistics, technology, manufacturing, trade, healthcare, food, energy, transport, media, software, engineering, consulting, agriculture, services';

CREATE TABLE fx_rates (
    day          date NOT NULL,
    currency     text NOT NULL,
    rub_per_unit numeric(18,6) NOT NULL
);
COMMENT ON TABLE fx_rates IS 'Курс валют набора к рублю по дням — синтетический, не курс Банка России';
COMMENT ON COLUMN fx_rates.day IS 'День';
COMMENT ON COLUMN fx_rates.currency IS 'Валюта — ISO 4217';
COMMENT ON COLUMN fx_rates.rub_per_unit IS 'Рублей за единицу валюты';

CREATE TABLE key_rates (
    valid_from  date NOT NULL,
    decided_on  date NOT NULL,
    rate        numeric(6,2) NOT NULL,
    is_forecast boolean NOT NULL
);
COMMENT ON TABLE key_rates IS 'Ключевая ставка Банка России: решения совета директоров (после октября 2026 — прогноз генератора)';
COMMENT ON COLUMN key_rates.valid_from IS 'С какого дня действует — со следующего рабочего дня после решения';
COMMENT ON COLUMN key_rates.decided_on IS 'День решения';
COMMENT ON COLUMN key_rates.rate IS 'Ставка, % годовых';
COMMENT ON COLUMN key_rates.is_forecast IS 'Прогноз генератора, а не решение Банка России';

-- ======================================================================
-- Клиенты, счета и карты

CREATE TABLE clients (
    id          bigint NOT NULL,
    bank_id     integer NOT NULL,
    last_name   text NOT NULL,
    first_name  text NOT NULL,
    middle_name text,
    sex         text NOT NULL,
    birth_date  date NOT NULL,
    city_id     bigint NOT NULL,
    channel     text NOT NULL,
    role        text NOT NULL,
    employer_id bigint,
    joined_on   date NOT NULL,
    left_on     date
);
COMMENT ON TABLE clients IS 'Клиенты-люди четырнадцати банков; сопоставление с людьми других наборов — по имени, полу, году рождения и городу, явной связи нет';
COMMENT ON COLUMN clients.id IS 'Клиент';
COMMENT ON COLUMN clients.bank_id IS 'Банк';
COMMENT ON COLUMN clients.last_name IS 'Фамилия';
COMMENT ON COLUMN clients.first_name IS 'Имя';
COMMENT ON COLUMN clients.middle_name IS 'Отчество — у клиентов «Драупнира»';
COMMENT ON COLUMN clients.sex IS 'Пол: m / f: m, f';
COMMENT ON COLUMN clients.birth_date IS 'Дата рождения';
COMMENT ON COLUMN clients.city_id IS 'Город «Мира» (cities.id wld-data-v1)';
COMMENT ON COLUMN clients.channel IS 'Как пришёл: office, app, web, partner, salary_project: office, app, web, partner, salary_project';
COMMENT ON COLUMN clients.role IS 'primary — основной (зарплатный) банк, secondary — «для покупок»: primary, secondary';
COMMENT ON COLUMN clients.employer_id IS 'Работодатель — зарплата приходит в этот банк';
COMMENT ON COLUMN clients.joined_on IS 'Стал клиентом';
COMMENT ON COLUMN clients.left_on IS 'Ушёл — все счета закрыты';

CREATE TABLE accounts (
    id          bigint NOT NULL,
    client_id   bigint NOT NULL,
    bank_id     integer NOT NULL,
    kind        text NOT NULL,
    currency    text NOT NULL,
    number_mask text NOT NULL,
    opened_on   date NOT NULL,
    closed_on   date
);
COMMENT ON TABLE accounts IS 'Счета клиентов: текущие и карточные, накопительные; у иностранных банков — в валюте банка';
COMMENT ON COLUMN accounts.id IS 'Счёт';
COMMENT ON COLUMN accounts.client_id IS 'Владелец';
COMMENT ON COLUMN accounts.bank_id IS 'Банк';
COMMENT ON COLUMN accounts.kind IS 'Вид: current, card, savings, deposit, credit_card, loan, fx: current, card, savings, deposit, credit_card, loan, fx';
COMMENT ON COLUMN accounts.currency IS 'Валюта — ISO 4217';
COMMENT ON COLUMN accounts.number_mask IS 'Номер счёта маской: видны последние четыре цифры';
COMMENT ON COLUMN accounts.opened_on IS 'Открыт';
COMMENT ON COLUMN accounts.closed_on IS 'Закрыт';

CREATE TABLE cards (
    id               bigint NOT NULL,
    account_id       bigint NOT NULL,
    client_id        bigint NOT NULL,
    scheme           text NOT NULL,
    pan_mask         text NOT NULL,
    is_virtual       boolean NOT NULL,
    issued_on        date NOT NULL,
    expires_on       date NOT NULL,
    replaces_card_id bigint,
    blocked_at       timestamptz,
    block_reason     text
);
COMMENT ON TABLE cards IS 'Карты: дебетовые, виртуальные; перевыпуск по сроку и после блокировки';
COMMENT ON COLUMN cards.id IS 'Карта';
COMMENT ON COLUMN cards.account_id IS 'Счёт карты';
COMMENT ON COLUMN cards.client_id IS 'Держатель';
COMMENT ON COLUMN cards.scheme IS 'Платёжная система: mir, visa, mastercard, unionpay: mir, visa, mastercard, unionpay';
COMMENT ON COLUMN cards.pan_mask IS 'Номер карты маской: первые четыре и последние четыре цифры';
COMMENT ON COLUMN cards.is_virtual IS 'Виртуальная — только для онлайн-покупок';
COMMENT ON COLUMN cards.issued_on IS 'Выпущена';
COMMENT ON COLUMN cards.expires_on IS 'Действует до (последний день месяца срока)';
COMMENT ON COLUMN cards.replaces_card_id IS 'Какую карту заменила при перевыпуске';
COMMENT ON COLUMN cards.blocked_at IS 'Заблокирована (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cards.block_reason IS 'Почему: lost, stolen, compromised, client_request: lost, stolen, compromised, client_request';

-- ======================================================================
-- Деньги: операции, переводы, проводки

CREATE TABLE card_operations (
    id                bigint NOT NULL,
    card_id           bigint NOT NULL,
    account_id        bigint NOT NULL,
    merchant_id       bigint NOT NULL,
    kind              text NOT NULL,
    status            text NOT NULL,
    decline_reason    text,
    amount            numeric(14,2) NOT NULL,
    currency          text NOT NULL,
    original_amount   numeric(14,2),
    original_currency text,
    operated_at       timestamptz NOT NULL,
    reference         text,
    parent_id         bigint
);
COMMENT ON TABLE card_operations IS 'Операции по картам: покупки, возвраты, снятие наличных, отмены; одобренные и отклонённые';
COMMENT ON COLUMN card_operations.id IS 'Операция';
COMMENT ON COLUMN card_operations.card_id IS 'Карта';
COMMENT ON COLUMN card_operations.account_id IS 'Счёт карты';
COMMENT ON COLUMN card_operations.merchant_id IS 'Точка';
COMMENT ON COLUMN card_operations.kind IS 'purchase, refund, cash, reversal: purchase, refund, cash, reversal';
COMMENT ON COLUMN card_operations.status IS 'approved / declined: approved, declined';
COMMENT ON COLUMN card_operations.decline_reason IS 'Причина отказа: insufficient_funds, card_blocked, card_expired, invalid_cvv, limit_exceeded, suspected_fraud, merchant_declined';
COMMENT ON COLUMN card_operations.amount IS 'Сумма в валюте счёта';
COMMENT ON COLUMN card_operations.currency IS 'Валюта счёта';
COMMENT ON COLUMN card_operations.original_amount IS 'Сумма в валюте точки, если она другая';
COMMENT ON COLUMN card_operations.original_currency IS 'Валюта точки, если она другая';
COMMENT ON COLUMN card_operations.operated_at IS 'Момент операции (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN card_operations.reference IS 'Ключ точки: номер заказа «Кременъ», id платежа «Свартальвхейма», номер брони авиа, номер покупки «Вигрида» (VG-…), номер заказа билетов «Девяти миров»';
COMMENT ON COLUMN card_operations.parent_id IS 'Какую операцию возвращает или отменяет';

CREATE TABLE transfers (
    id                   bigint NOT NULL,
    kind                 text NOT NULL,
    rail                 text NOT NULL,
    sender_account_id    bigint,
    recipient_account_id bigint,
    organization_id      bigint,
    merchant_id          bigint,
    external_bank        text,
    external_name        text,
    amount               numeric(14,2) NOT NULL,
    currency             text NOT NULL,
    recipient_amount     numeric(14,2),
    recipient_currency   text,
    fee                  numeric(14,2) NOT NULL,
    status               text NOT NULL,
    created_at           timestamptz NOT NULL,
    completed_at         timestamptz,
    reference            text
);
COMMENT ON TABLE transfers IS 'Переводы: себе, людям, по QR в точку (C2B), зарплата и поступления; внутри банка, по СБП и платёжным системам других стран, SWIFT';
COMMENT ON COLUMN transfers.id IS 'Перевод';
COMMENT ON COLUMN transfers.kind IS 'self, p2p, c2b, salary, advance, income, …: self, p2p, c2b, refund, salary, advance, income, cashback, interest, loan_disbursement, loan_payment, card_repayment, deposit, withdrawal, closing, fx';
COMMENT ON COLUMN transfers.rail IS 'Как шёл: internal, sbp, sepa, swift, …: internal, sbp, faster_payments, sepa, sepa_instant, ach, wire, swift, pix, ibps, upi, zengin, kftc, fast, aani, payroll';
COMMENT ON COLUMN transfers.sender_account_id IS 'Счёт отправителя — если он клиент набора';
COMMENT ON COLUMN transfers.recipient_account_id IS 'Счёт получателя — если он клиент набора';
COMMENT ON COLUMN transfers.organization_id IS 'Организация-плательщик (зарплата, поступления)';
COMMENT ON COLUMN transfers.merchant_id IS 'Точка: получатель оплаты по QR (C2B) или плательщик её возврата';
COMMENT ON COLUMN transfers.external_bank IS 'Банк стороны вне набора';
COMMENT ON COLUMN transfers.external_name IS 'Сторона вне набора: имя и первая буква фамилии';
COMMENT ON COLUMN transfers.amount IS 'Сумма в валюте счёта отправителя (у поступлений — получателя)';
COMMENT ON COLUMN transfers.currency IS 'Валюта суммы';
COMMENT ON COLUMN transfers.recipient_amount IS 'Зачислено получателю в его валюте, если она другая';
COMMENT ON COLUMN transfers.recipient_currency IS 'Валюта получателя, если она другая';
COMMENT ON COLUMN transfers.fee IS 'Комиссия отправителя';
COMMENT ON COLUMN transfers.status IS 'completed / declined: completed, declined';
COMMENT ON COLUMN transfers.created_at IS 'Момент запроса перевода (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN transfers.completed_at IS 'Момент зачисления (у приостановленных антифродом — позже запроса); у отклонённых — пусто (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN transfers.reference IS 'Назначение — ключ точки (номер заказа «Кременъ», id платежа «Свартальвхейма», номер покупки «Вигрида», номер заказа билетов «Девяти миров») или номер договора';

CREATE TABLE account_entries (
    id            bigint NOT NULL,
    account_id    bigint NOT NULL,
    posted_at     timestamptz NOT NULL,
    amount        numeric(14,2) NOT NULL,
    balance_after numeric(14,2) NOT NULL,
    kind          text NOT NULL,
    operation_id  bigint,
    transfer_id   bigint
);
COMMENT ON TABLE account_entries IS 'Проводки: каждое движение денег по счёту и остаток после него';
COMMENT ON COLUMN account_entries.id IS 'Проводка';
COMMENT ON COLUMN account_entries.account_id IS 'Счёт';
COMMENT ON COLUMN account_entries.posted_at IS 'Момент (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN account_entries.amount IS 'Сумма: приход — плюс, расход — минус';
COMMENT ON COLUMN account_entries.balance_after IS 'Остаток после проводки';
COMMENT ON COLUMN account_entries.kind IS 'Что за движение: opening, purchase, refund, cash, reversal, transfer_out, transfer_in, fee, income, interest, cashback, loan, repayment, closing';
COMMENT ON COLUMN account_entries.operation_id IS 'Операция по карте';
COMMENT ON COLUMN account_entries.transfer_id IS 'Перевод';

-- ======================================================================
-- Кредиты: кредитные карты и потребкредиты

CREATE TABLE credit_cards (
    account_id      bigint NOT NULL,
    client_id       bigint NOT NULL,
    credit_limit    numeric(14,2) NOT NULL,
    grace_days      integer NOT NULL,
    rate_pct        numeric(6,2) NOT NULL,
    min_payment_pct numeric(6,2) NOT NULL,
    opened_on       date NOT NULL,
    closed_on       date
);
COMMENT ON TABLE credit_cards IS 'Условия кредитных карт: лимит, льготный период, ставка, минимальный платёж';
COMMENT ON COLUMN credit_cards.account_id IS 'Счёт кредитной карты (accounts.kind = credit_card)';
COMMENT ON COLUMN credit_cards.client_id IS 'Клиент';
COMMENT ON COLUMN credit_cards.credit_limit IS 'Кредитный лимит';
COMMENT ON COLUMN credit_cards.grace_days IS 'Льготный период, дней (от начала расчётного периода до срока платежа)';
COMMENT ON COLUMN credit_cards.rate_pct IS 'Ставка вне льготного периода, % годовых';
COMMENT ON COLUMN credit_cards.min_payment_pct IS 'Минимальный платёж, % задолженности';
COMMENT ON COLUMN credit_cards.opened_on IS 'Открыта';
COMMENT ON COLUMN credit_cards.closed_on IS 'Закрыта';

CREATE TABLE card_statements (
    id           bigint NOT NULL,
    account_id   bigint NOT NULL,
    period_from  date NOT NULL,
    period_to    date NOT NULL,
    debt         numeric(14,2) NOT NULL,
    min_payment  numeric(14,2) NOT NULL,
    due_on       date NOT NULL,
    paid         numeric(14,2) NOT NULL,
    paid_in_full boolean NOT NULL,
    interest     numeric(14,2) NOT NULL,
    overdue_days integer NOT NULL
);
COMMENT ON TABLE card_statements IS 'Выписки по кредитным картам: долг на конец периода, минимальный платёж, срок, что заплачено, проценты, просрочка';
COMMENT ON COLUMN card_statements.id IS 'Выписка';
COMMENT ON COLUMN card_statements.account_id IS 'Счёт кредитной карты';
COMMENT ON COLUMN card_statements.period_from IS 'Начало расчётного периода';
COMMENT ON COLUMN card_statements.period_to IS 'Конец расчётного периода (включительно)';
COMMENT ON COLUMN card_statements.debt IS 'Долг на конец периода';
COMMENT ON COLUMN card_statements.min_payment IS 'Минимальный платёж';
COMMENT ON COLUMN card_statements.due_on IS 'Срок платежа';
COMMENT ON COLUMN card_statements.paid IS 'Заплачено к сроку';
COMMENT ON COLUMN card_statements.paid_in_full IS 'Долг погашен к сроку — проценты не начислены';
COMMENT ON COLUMN card_statements.interest IS 'Проценты, начисленные по этой выписке';
COMMENT ON COLUMN card_statements.overdue_days IS 'Дней просрочки минимального платежа (0 — нет)';

CREATE TABLE loans (
    id          bigint NOT NULL,
    account_id  bigint NOT NULL,
    client_id   bigint NOT NULL,
    principal   numeric(14,2) NOT NULL,
    rate_pct    numeric(6,2) NOT NULL,
    term_months integer NOT NULL,
    issued_on   date NOT NULL,
    purpose     text NOT NULL,
    status      text NOT NULL
);
COMMENT ON TABLE loans IS 'Потребительские кредиты: сумма, ставка, срок, выдача на текущий счёт';
COMMENT ON COLUMN loans.id IS 'Кредит';
COMMENT ON COLUMN loans.account_id IS 'Ссудный счёт (accounts.kind = loan)';
COMMENT ON COLUMN loans.client_id IS 'Заёмщик';
COMMENT ON COLUMN loans.principal IS 'Сумма кредита';
COMMENT ON COLUMN loans.rate_pct IS 'Ставка, % годовых';
COMMENT ON COLUMN loans.term_months IS 'Срок, месяцев';
COMMENT ON COLUMN loans.issued_on IS 'Выдан';
COMMENT ON COLUMN loans.purpose IS 'Цель: consumer, car, renovation, education, refinance: consumer, car, renovation, education, refinance';
COMMENT ON COLUMN loans.status IS 'На «сейчас»: active, repaid, overdue, written_off: active, repaid, overdue, written_off';

CREATE TABLE loan_payments (
    id           bigint NOT NULL,
    loan_id      bigint NOT NULL,
    n            integer NOT NULL,
    due_on       date NOT NULL,
    principal    numeric(14,2) NOT NULL,
    interest     numeric(14,2) NOT NULL,
    total        numeric(14,2) NOT NULL,
    paid_at      timestamptz,
    transfer_id  bigint,
    overdue_days integer NOT NULL
);
COMMENT ON TABLE loan_payments IS 'График платежей по кредитам — аннуитет; оплата, просрочка; будущие строки — без оплаты';
COMMENT ON COLUMN loan_payments.id IS 'Строка графика';
COMMENT ON COLUMN loan_payments.loan_id IS 'Кредит';
COMMENT ON COLUMN loan_payments.n IS 'Номер платежа';
COMMENT ON COLUMN loan_payments.due_on IS 'Срок';
COMMENT ON COLUMN loan_payments.principal IS 'Основной долг';
COMMENT ON COLUMN loan_payments.interest IS 'Проценты';
COMMENT ON COLUMN loan_payments.total IS 'Платёж';
COMMENT ON COLUMN loan_payments.paid_at IS 'Оплачен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN loan_payments.transfer_id IS 'Перевод в погашение';
COMMENT ON COLUMN loan_payments.overdue_days IS 'Дней просрочки (0 — вовремя)';

-- ======================================================================
-- Сбережения и валюта

CREATE TABLE deposits (
    id             bigint NOT NULL,
    account_id     bigint NOT NULL,
    client_id      bigint NOT NULL,
    amount         numeric(14,2) NOT NULL,
    rate_pct       numeric(6,2) NOT NULL,
    term_months    integer NOT NULL,
    opened_on      date NOT NULL,
    matures_on     date NOT NULL,
    capitalization boolean NOT NULL,
    status         text NOT NULL
);
COMMENT ON TABLE deposits IS 'Вклады: сумма, ставка от ключевой, срок, капитализация; накопительные счета — без строки здесь, проценты — переводами вида interest';
COMMENT ON COLUMN deposits.id IS 'Вклад';
COMMENT ON COLUMN deposits.account_id IS 'Счёт вклада (accounts.kind = deposit)';
COMMENT ON COLUMN deposits.client_id IS 'Вкладчик';
COMMENT ON COLUMN deposits.amount IS 'Сумма вклада';
COMMENT ON COLUMN deposits.rate_pct IS 'Ставка, % годовых';
COMMENT ON COLUMN deposits.term_months IS 'Срок, месяцев';
COMMENT ON COLUMN deposits.opened_on IS 'Открыт';
COMMENT ON COLUMN deposits.matures_on IS 'Срок окончания';
COMMENT ON COLUMN deposits.capitalization IS 'Проценты прибавляются ко вкладу ежемесячно';
COMMENT ON COLUMN deposits.status IS 'На «сейчас»: active, matured, closed_early: active, matured, closed_early';

CREATE TABLE cashback (
    id          bigint NOT NULL,
    client_id   bigint NOT NULL,
    account_id  bigint NOT NULL,
    month       date NOT NULL,
    category    text NOT NULL,
    spent       numeric(14,2) NOT NULL,
    rate_pct    numeric(6,2) NOT NULL,
    amount      numeric(14,2) NOT NULL,
    transfer_id bigint
);
COMMENT ON TABLE cashback IS 'Кешбэк за месяц по категориям: сколько потрачено, ставка, начислено, перевод';
COMMENT ON COLUMN cashback.id IS 'Начисление';
COMMENT ON COLUMN cashback.client_id IS 'Клиент';
COMMENT ON COLUMN cashback.account_id IS 'Счёт, куда зачислен';
COMMENT ON COLUMN cashback.month IS 'Месяц (первое число)';
COMMENT ON COLUMN cashback.category IS 'Категория MCC (mcc.category)';
COMMENT ON COLUMN cashback.spent IS 'Покупок в категории за месяц';
COMMENT ON COLUMN cashback.rate_pct IS 'Ставка кешбэка, %';
COMMENT ON COLUMN cashback.amount IS 'Начислено';
COMMENT ON COLUMN cashback.transfer_id IS 'Зачисление';

-- ======================================================================
-- Вход и антифрод

CREATE TABLE devices (
    id            bigint NOT NULL,
    client_id     bigint NOT NULL,
    platform      text NOT NULL,
    first_seen_at timestamptz NOT NULL,
    trusted       boolean NOT NULL
);
COMMENT ON TABLE devices IS 'Устройства клиентов: приложение и браузер';
COMMENT ON COLUMN devices.id IS 'Устройство';
COMMENT ON COLUMN devices.client_id IS 'Клиент';
COMMENT ON COLUMN devices.platform IS 'ios, android, web: ios, android, web';
COMMENT ON COLUMN devices.first_seen_at IS 'Первый вход (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN devices.trusted IS 'Подтверждено клиентом';

CREATE TABLE logins (
    id           bigint NOT NULL,
    client_id    bigint NOT NULL,
    device_id    bigint NOT NULL,
    at           timestamptz NOT NULL,
    result       text NOT NULL,
    country_code text NOT NULL
);
COMMENT ON TABLE logins IS 'Входы в приложение и интернет-банк: успешные, неудачные, заблокированные';
COMMENT ON COLUMN logins.id IS 'Вход';
COMMENT ON COLUMN logins.client_id IS 'Клиент';
COMMENT ON COLUMN logins.device_id IS 'Устройство';
COMMENT ON COLUMN logins.at IS 'Момент (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN logins.result IS 'success, wrong_password, blocked: success, wrong_password, blocked';
COMMENT ON COLUMN logins.country_code IS 'Страна по адресу входа — ISO 3166-1 alpha-3';

CREATE TABLE fraud_checks (
    id          bigint NOT NULL,
    transfer_id bigint NOT NULL,
    client_id   bigint NOT NULL,
    rule        text NOT NULL,
    decision    text NOT NULL,
    decided_at  timestamptz NOT NULL,
    outcome     text NOT NULL
);
COMMENT ON TABLE fraud_checks IS 'Решения антифрода по переводам: приостановка на два дня, отказ, причина (учебные правила по мотивам 161-ФЗ)';
COMMENT ON COLUMN fraud_checks.id IS 'Проверка';
COMMENT ON COLUMN fraud_checks.transfer_id IS 'Перевод';
COMMENT ON COLUMN fraud_checks.client_id IS 'Отправитель';
COMMENT ON COLUMN fraud_checks.rule IS 'Признак: cb_base, new_recipient_after_self, dropper_pattern, unusual_amount, social_engineering: cb_base, new_recipient_after_self, dropper_pattern, unusual_amount, social_engineering';
COMMENT ON COLUMN fraud_checks.decision IS 'suspend — держать два дня, refuse — отказ: suspend, refuse';
COMMENT ON COLUMN fraud_checks.decided_at IS 'Решение (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fraud_checks.outcome IS 'released — исполнен после проверки, cancelled — отменён клиентом, refused — отказ: released, cancelled, refused';

-- ======================================================================
-- История сегментов и ответы антифрода

CREATE TABLE client_segments (
    segment_sk  bigint NOT NULL,
    client_id   bigint NOT NULL,
    version     smallint NOT NULL,
    segment     text NOT NULL,
    avg_balance numeric(14,2),
    currency    text NOT NULL,
    valid_from  date NOT NULL,
    valid_to    date,
    is_current  boolean NOT NULL
);
COMMENT ON TABLE client_segments IS 'История сегмента клиента (SCD2): сегмент на 1-е число месяца по среднему дневному остатку прошлого месяца в валюте банка; версия — сутки [valid_from, valid_to)';
COMMENT ON COLUMN client_segments.segment_sk IS 'Суррогатный ключ версии: по началу действия, затем по клиенту';
COMMENT ON COLUMN client_segments.client_id IS 'Клиент';
COMMENT ON COLUMN client_segments.version IS 'Номер версии клиента: 1, 2, …';
COMMENT ON COLUMN client_segments.segment IS 'Сегмент — по среднему остатку и порогам валюты банка (README): mass, affluent, premium, private';
COMMENT ON COLUMN client_segments.avg_balance IS 'Средний дневной остаток прошлого месяца, по которому назначен сегмент, в валюте банка: остатки на конец суток по Москве текущих, накопительных, вкладных и валютных счетов (кредиты — нет), валютные — по курсу дня; NULL — версия 1 нового клиента (mass до первого пересчёта)';
COMMENT ON COLUMN client_segments.currency IS 'Валюта банка (banks.currency) — валюта остатка и порогов';
COMMENT ON COLUMN client_segments.valid_from IS 'Действует с (включительно): у версии 1 — день, когда стал клиентом (joined_on), дальше — 1-е число месяца';
COMMENT ON COLUMN client_segments.valid_to IS 'Действует до (не включая); NULL — версия на «сейчас»';
COMMENT ON COLUMN client_segments.is_current IS 'Версия на «сейчас»: valid_to пусто';

CREATE TABLE fraud_payloads (
    fraud_check_id bigint NOT NULL,
    transfer_id    bigint NOT NULL,
    request_id     text NOT NULL,
    requested_at   timestamptz NOT NULL,
    requested_ms   smallint NOT NULL,
    latency_ms     integer NOT NULL,
    score          smallint NOT NULL,
    request        jsonb NOT NULL,
    response       jsonb NOT NULL
);
COMMENT ON TABLE fraud_payloads IS 'Запрос к антифроду и его ответ — как ушли и пришли (JSON): 1 : 1 с fraud_checks; признаки перевода, сработавшие правила, оценка';
COMMENT ON COLUMN fraud_payloads.fraud_check_id IS 'Проверка (fraud_checks.id)';
COMMENT ON COLUMN fraud_payloads.transfer_id IS 'Перевод (fraud_checks.transfer_id)';
COMMENT ON COLUMN fraud_payloads.request_id IS 'Номер запроса (request_id в обоих телах)';
COMMENT ON COLUMN fraud_payloads.requested_at IS 'Запрос — в момент запроса перевода (transfers.created_at = fraud_checks.decided_at) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fraud_payloads.requested_ms IS 'Миллисекунды запроса (0–999)';
COMMENT ON COLUMN fraud_payloads.latency_ms IS 'Время ответа, мс';
COMMENT ON COLUMN fraud_payloads.score IS 'Оценка риска 0–1000 (score ответа): 900 и выше — отказ, ниже — приостановка';
COMMENT ON COLUMN fraud_payloads.request IS 'Тело запроса (JSON): перевод, получатель, клиент, счёт, признаки';
COMMENT ON COLUMN fraud_payloads.response IS 'Тело ответа (JSON): решение, оценка, сработавшее правило, сигналы, срок удержания';
