-- hld-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.

-- ======================================================================
-- Группа: юрлица, доли, счета, подразделения, контрагенты, договоры

CREATE TABLE entities (
    id              smallint NOT NULL,
    code            text NOT NULL,
    name            text NOT NULL,
    legal_form      text NOT NULL,
    role            text NOT NULL,
    dataset         text,
    inn             text NOT NULL,
    kpp             text NOT NULL,
    ogrn            text NOT NULL,
    tax_regime      text NOT NULL,
    city_id         integer NOT NULL,
    address         text NOT NULL,
    registered_on   date NOT NULL,
    charter_capital numeric(14,2) NOT NULL,
    doc_prefix      text NOT NULL
);
COMMENT ON TABLE entities IS 'Юрлица группы: код, название, форма, набор соседей, роль, реквизиты (заведомо ненастоящие), режим налогообложения, город, дата регистрации, уставный капитал';
COMMENT ON COLUMN entities.id IS 'Юрлицо';
COMMENT ON COLUMN entities.code IS 'Код: bilskirnir, kremen, kremen_delivery, draupnir, svartalfheim, svart_prod, vigrid, odin, nine, hvergelmir, grotti, fensalir';
COMMENT ON COLUMN entities.name IS 'Полное название';
COMMENT ON COLUMN entities.legal_form IS 'Организационно-правовая форма: АО, ООО';
COMMENT ON COLUMN entities.role IS 'Роль в группе: holding, retail, delivery, bank, streaming, production, games, auction, league, cloud, exchange, shared_services';
COMMENT ON COLUMN entities.dataset IS 'Набор этого репозитория, чьи операции — книга юрлица';
COMMENT ON COLUMN entities.inn IS 'ИНН (10 цифр; код региона и инспекции 00, контрольная цифра неверна)';
COMMENT ON COLUMN entities.kpp IS 'КПП (код инспекции 0000)';
COMMENT ON COLUMN entities.ogrn IS 'ОГРН (13 цифр; код региона 00, контрольная цифра неверна)';
COMMENT ON COLUMN entities.tax_regime IS 'Режим: osn — общий, osn_it — аккредитованная IT-компания: osn, osn_it';
COMMENT ON COLUMN entities.city_id IS 'Город регистрации — cities.id набора «Мир» (wld-data-v1)';
COMMENT ON COLUMN entities.address IS 'Адрес (город «Мира» и улица из словаря)';
COMMENT ON COLUMN entities.registered_on IS 'Зарегистрировано';
COMMENT ON COLUMN entities.charter_capital IS 'Уставный капитал, ₽';
COMMENT ON COLUMN entities.doc_prefix IS 'Префикс номеров документов';

CREATE TABLE ownership (
    id              smallint NOT NULL,
    owner_id        smallint,
    owner_name      text,
    owned_id        smallint NOT NULL,
    share_pct       numeric(5,2) NOT NULL,
    valid_from      date NOT NULL,
    valid_to        date,
    investment_cost numeric(14,2) NOT NULL
);
COMMENT ON TABLE ownership IS 'Доли в капитале: кто, кого, %, с — по, стоимость вложения; владелец вне группы — неконтролирующая доля';
COMMENT ON COLUMN ownership.id IS 'Доля';
COMMENT ON COLUMN ownership.owner_id IS 'Владелец — юрлицо группы; пусто — участник вне группы';
COMMENT ON COLUMN ownership.owner_name IS 'Владелец вне группы';
COMMENT ON COLUMN ownership.owned_id IS 'Чья доля';
COMMENT ON COLUMN ownership.share_pct IS 'Доля, %';
COMMENT ON COLUMN ownership.valid_from IS 'С';
COMMENT ON COLUMN ownership.valid_to IS 'По (пусто — действует)';
COMMENT ON COLUMN ownership.investment_cost IS 'Стоимость вложения у владельца, ₽';

CREATE TABLE bank_accounts (
    id         smallint NOT NULL,
    entity_id  smallint NOT NULL,
    bank_id    smallint,
    bank_name  text NOT NULL,
    bik        text NOT NULL,
    number     text NOT NULL,
    currency   text NOT NULL,
    kind       text NOT NULL,
    gl_account text NOT NULL,
    opened_on  date NOT NULL,
    closed_on  date
);
COMMENT ON TABLE bank_accounts IS 'Счета юрлиц: банк, БИК, номер (20 цифр, ключ неверен), валюта, вид, счёт плана, открыт, закрыт';
COMMENT ON COLUMN bank_accounts.id IS 'Счёт';
COMMENT ON COLUMN bank_accounts.entity_id IS 'Юрлицо';
COMMENT ON COLUMN bank_accounts.bank_id IS 'Банк — banks.id банка «Драупнир» (bnk-data-v1); пусто — расчётный центр (корсчёт «Драупнира»)';
COMMENT ON COLUMN bank_accounts.bank_name IS 'Банк: название как в bnk-data-v1 (banks.name) или расчётный центр';
COMMENT ON COLUMN bank_accounts.bik IS 'БИК (начинается с 00 — ненастоящий)';
COMMENT ON COLUMN bank_accounts.number IS 'Номер счёта';
COMMENT ON COLUMN bank_accounts.currency IS 'Валюта: RUB, USD, EUR, CNY';
COMMENT ON COLUMN bank_accounts.kind IS 'Вид: settlement — расчётный, currency — валютный, special — специальный, correspondent — корреспондентский: settlement, currency, special, correspondent';
COMMENT ON COLUMN bank_accounts.gl_account IS 'Счёт плана';
COMMENT ON COLUMN bank_accounts.opened_on IS 'Открыт';
COMMENT ON COLUMN bank_accounts.closed_on IS 'Закрыт';

CREATE TABLE org_units (
    id           integer NOT NULL,
    entity_id    smallint NOT NULL,
    parent_id    integer,
    kind         text NOT NULL,
    code         text NOT NULL,
    name         text NOT NULL,
    cfo_kind     text NOT NULL,
    city_id      integer,
    dataset      text,
    source_table text,
    source_key   text,
    valid_from   date NOT NULL,
    valid_to     date,
    head_id      integer
);
COMMENT ON TABLE org_units IS 'Подразделения: дерево по юрлицу (дирекция → департамент → отдел → группа; склад, офис, отделение, ЦОД, площадка) с видом ЦФО; источник — ключ соседа';
COMMENT ON COLUMN org_units.id IS 'Подразделение';
COMMENT ON COLUMN org_units.entity_id IS 'Юрлицо';
COMMENT ON COLUMN org_units.parent_id IS 'Родитель (пусто — корень юрлица)';
COMMENT ON COLUMN org_units.kind IS 'Вид: company, directorate, department, division, team, warehouse, office, branch, data_center, contact_site, studio';
COMMENT ON COLUMN org_units.code IS 'Код';
COMMENT ON COLUMN org_units.name IS 'Название';
COMMENT ON COLUMN org_units.cfo_kind IS 'Вид ЦФО: revenue — доходов, cost — затрат, profit — прибыли, investment — инвестиций: revenue, cost, profit, investment';
COMMENT ON COLUMN org_units.city_id IS 'Город — cities.id «Мира»';
COMMENT ON COLUMN org_units.dataset IS 'Набор-источник: склад «Кременъ», офис и отдел аукциона, команда и ЦОД сети, площадка центра поддержки: sto-data-v1, auc-data-v1, net-data-v1, sup-data-v1';
COMMENT ON COLUMN org_units.source_table IS 'Таблица источника: warehouses, offices, departments, teams, sites';
COMMENT ON COLUMN org_units.source_key IS 'Ключ у источника — id строки';
COMMENT ON COLUMN org_units.valid_from IS 'С';
COMMENT ON COLUMN org_units.valid_to IS 'По';
COMMENT ON COLUMN org_units.head_id IS 'Руководитель';

CREATE TABLE counterparties (
    id           integer NOT NULL,
    kind         text NOT NULL,
    name         text NOT NULL,
    legal_form   text NOT NULL,
    inn          text,
    kpp          text,
    ogrn         text,
    country_code text NOT NULL,
    city_id      integer,
    address      text,
    bank_name    text,
    bik          text,
    bank_account text,
    dataset      text,
    source_table text,
    source_key   text,
    entity_id    smallint
);
COMMENT ON TABLE counterparties IS 'Контрагенты: вид, название, реквизиты (ненастоящие), адрес, банк и счёт, источник и ключ соседа, юрлицо группы (ВГО)';
COMMENT ON COLUMN counterparties.id IS 'Контрагент';
COMMENT ON COLUMN counterparties.kind IS 'Вид: group, supplier, seller, carrier, pickup_partner, club, b2b_customer, retail, landlord, licensor, platform, hosting, airline, telecom, advertising, audit, utilities, software, equipment, minority, authority, unidentified';
COMMENT ON COLUMN counterparties.name IS 'Название';
COMMENT ON COLUMN counterparties.legal_form IS 'Форма: АО, ООО, ИП, foreign, other';
COMMENT ON COLUMN counterparties.inn IS 'ИНН (ненастоящий; у ИП — 12 цифр)';
COMMENT ON COLUMN counterparties.kpp IS 'КПП';
COMMENT ON COLUMN counterparties.ogrn IS 'ОГРН или ОГРНИП (ненастоящий)';
COMMENT ON COLUMN counterparties.country_code IS 'Страна ISO 3166-1 alpha-3';
COMMENT ON COLUMN counterparties.city_id IS 'Город — cities.id «Мира»';
COMMENT ON COLUMN counterparties.address IS 'Адрес';
COMMENT ON COLUMN counterparties.bank_name IS 'Банк';
COMMENT ON COLUMN counterparties.bik IS 'БИК банка (ненастоящий)';
COMMENT ON COLUMN counterparties.bank_account IS 'Счёт (20 цифр, ключ неверен)';
COMMENT ON COLUMN counterparties.dataset IS 'Набор-источник (поставщики, продавцы, перевозчики, пункты выдачи, покупатели B2B «Кременъ»; клубы лиги; авиакомпания — точка банка): sto-data-v1, spt-data-v1, bnk-data-v1';
COMMENT ON COLUMN counterparties.source_table IS 'Таблица источника: suppliers, sellers, carriers, warehouses, customers, clubs, merchants';
COMMENT ON COLUMN counterparties.source_key IS 'Ключ у источника — id строки';
COMMENT ON COLUMN counterparties.entity_id IS 'Если это юрлицо группы — какое';

CREATE TABLE contracts (
    id              integer NOT NULL,
    entity_id       smallint NOT NULL,
    counterparty_id integer NOT NULL,
    kind            text NOT NULL,
    number          text NOT NULL,
    signed_on       date NOT NULL,
    valid_to        date,
    currency        text NOT NULL,
    payment_days    smallint NOT NULL,
    rate_pct        numeric(7,3),
    credit_limit    numeric(14,2),
    status          text NOT NULL
);
COMMENT ON TABLE contracts IS 'Договоры: юрлицо, контрагент, вид, номер, срок, валюта, отсрочка, тариф, лимит, статус';
COMMENT ON COLUMN contracts.id IS 'Договор';
COMMENT ON COLUMN contracts.entity_id IS 'Юрлицо';
COMMENT ON COLUMN contracts.counterparty_id IS 'Контрагент';
COMMENT ON COLUMN contracts.kind IS 'Вид: supply, agency_seller, carriage, pickup, agency_clubs, lease, license, services, ic_services, ic_loan, sale_b2b, platform, acquiring, hosting, advertising, audit, telecom, software, utilities, travel, charter';
COMMENT ON COLUMN contracts.number IS 'Номер';
COMMENT ON COLUMN contracts.signed_on IS 'Подписан';
COMMENT ON COLUMN contracts.valid_to IS 'Действует по (пусто — бессрочно)';
COMMENT ON COLUMN contracts.currency IS 'Валюта: RUB, USD, EUR, CNY, GBP, KZT, AED, BRL, TRY, BYN, UZS, AMD, SEK, BTC, ETH, USDT, LINK, UNI, SHIB, MKR, AAVE';
COMMENT ON COLUMN contracts.payment_days IS 'Отсрочка оплаты, дней';
COMMENT ON COLUMN contracts.rate_pct IS 'Тариф, % (комиссия, ставка)';
COMMENT ON COLUMN contracts.credit_limit IS 'Лимит, ₽';
COMMENT ON COLUMN contracts.status IS 'Статус на «сейчас»: active, expired, terminated';

-- ======================================================================
-- Учёт: план счетов, строки отчётности, статьи, периоды, курсы, ставки

CREATE TABLE gl_accounts (
    code        text NOT NULL,
    parent_code text,
    name        text NOT NULL,
    nature      text NOT NULL,
    section     text NOT NULL,
    subconto1   text,
    subconto2   text,
    subconto3   text,
    is_currency boolean NOT NULL,
    is_quantity boolean NOT NULL,
    is_bank     boolean NOT NULL,
    postable    boolean NOT NULL
);
COMMENT ON TABLE gl_accounts IS 'План счетов группы (94н, субсчета; банковские — внутри): код, название, активный или пассивный, раздел, виды субконто, валютный, количественный';
COMMENT ON COLUMN gl_accounts.code IS 'Код счёта';
COMMENT ON COLUMN gl_accounts.parent_code IS 'Родитель';
COMMENT ON COLUMN gl_accounts.name IS 'Название';
COMMENT ON COLUMN gl_accounts.nature IS 'Вид: active, passive, active_passive';
COMMENT ON COLUMN gl_accounts.section IS 'Раздел плана: I, II, III, IV, V, VI, VII, VIII, off_balance';
COMMENT ON COLUMN gl_accounts.subconto1 IS 'Субконто 1: asset, cfo, prod, cp, ct, doc, item, emp';
COMMENT ON COLUMN gl_accounts.subconto2 IS 'Субконто 2: asset, cfo, prod, cp, ct, doc, item, emp';
COMMENT ON COLUMN gl_accounts.subconto3 IS 'Субконто 3: asset, cfo, prod, cp, ct, doc, item, emp';
COMMENT ON COLUMN gl_accounts.is_currency IS 'Валютный';
COMMENT ON COLUMN gl_accounts.is_quantity IS 'Количественный';
COMMENT ON COLUMN gl_accounts.is_bank IS 'Банковский субсчёт';
COMMENT ON COLUMN gl_accounts.postable IS 'Для проводок (нет субсчетов, не забалансовый)';

CREATE TABLE report_lines (
    id        smallint NOT NULL,
    framework text NOT NULL,
    code      text NOT NULL,
    parent_id smallint,
    name      text NOT NULL,
    is_total  boolean NOT NULL
);
COMMENT ON TABLE report_lines IS 'Строки отчётности: РСБУ (коды 1110 … 2400), МСФО группы, налоговые формы (итоги) — деревом';
COMMENT ON COLUMN report_lines.id IS 'Строка';
COMMENT ON COLUMN report_lines.framework IS 'Рамка: ras_bs, ras_pl, ifrs_bs, ifrs_pl, tax_vat, tax_profit, tax_ndfl, tax_rsv';
COMMENT ON COLUMN report_lines.code IS 'Код строки';
COMMENT ON COLUMN report_lines.parent_id IS 'Родитель';
COMMENT ON COLUMN report_lines.name IS 'Название';
COMMENT ON COLUMN report_lines.is_total IS 'Итог по детям';

CREATE TABLE account_mapping (
    id             smallint NOT NULL,
    account        text NOT NULL,
    framework      text NOT NULL,
    balance        text,
    report_line_id smallint NOT NULL
);
COMMENT ON TABLE account_mapping IS 'Счёт → строка отчётности по каждой рамке; у счетов с двусторонним сальдо — по строке на знак';
COMMENT ON COLUMN account_mapping.id IS 'Правило';
COMMENT ON COLUMN account_mapping.account IS 'Счёт';
COMMENT ON COLUMN account_mapping.framework IS 'Рамка: ras_bs, ras_pl, ifrs_bs, ifrs_pl';
COMMENT ON COLUMN account_mapping.balance IS 'При каком сальдо (пусто — при любом): debit, credit';
COMMENT ON COLUMN account_mapping.report_line_id IS 'Строка';

CREATE TABLE budget_items (
    id        smallint NOT NULL,
    parent_id smallint,
    code      text NOT NULL,
    name      text NOT NULL,
    kind      text NOT NULL
);
COMMENT ON TABLE budget_items IS 'Статьи бюджета (БДР и БДДС) деревом; статья — субконто проводок';
COMMENT ON COLUMN budget_items.id IS 'Статья';
COMMENT ON COLUMN budget_items.parent_id IS 'Родитель';
COMMENT ON COLUMN budget_items.code IS 'Код';
COMMENT ON COLUMN budget_items.name IS 'Название';
COMMENT ON COLUMN budget_items.kind IS 'Вид: group, bdr_income, bdr_expense, bdds_in, bdds_out';

CREATE TABLE fx_rates (
    day          date NOT NULL,
    currency     text NOT NULL,
    rub_per_unit numeric(14,6) NOT NULL,
    source       text NOT NULL
);
COMMENT ON TABLE fx_rates IS 'Курсы: день × валюта, ₽ за единицу — банка «Драупнир» как есть; пять валют игры — свои';
COMMENT ON COLUMN fx_rates.day IS 'День';
COMMENT ON COLUMN fx_rates.currency IS 'Валюта';
COMMENT ON COLUMN fx_rates.rub_per_unit IS 'Рублей за единицу';
COMMENT ON COLUMN fx_rates.source IS 'Откуда: bnk — bnk-data-v1 (fx_rates), own — свой ряд: bnk, own';

CREATE TABLE tax_rates (
    id         smallint NOT NULL,
    tax        text NOT NULL,
    variant    text NOT NULL,
    threshold  numeric(14,2),
    rate_pct   numeric(6,2),
    amount     numeric(14,2),
    valid_from date NOT NULL,
    valid_to   date,
    basis      text NOT NULL
);
COMMENT ON TABLE tax_rates IS 'Ставки и пороги: налог × вариант × порог — ставка, сумма, с — по, основание';
COMMENT ON COLUMN tax_rates.id IS 'Ставка';
COMMENT ON COLUMN tax_rates.tax IS 'Налог: vat, profit, ndfl, contributions, contributions_it, injury, contribution_base, mrot, acquiring';
COMMENT ON COLUMN tax_rates.variant IS 'Вариант';
COMMENT ON COLUMN tax_rates.threshold IS 'Порог (с какой суммы в год), ₽';
COMMENT ON COLUMN tax_rates.rate_pct IS 'Ставка, %';
COMMENT ON COLUMN tax_rates.amount IS 'Сумма (база, МРОТ), ₽';
COMMENT ON COLUMN tax_rates.valid_from IS 'С';
COMMENT ON COLUMN tax_rates.valid_to IS 'По';
COMMENT ON COLUMN tax_rates.basis IS 'Основание';

-- ======================================================================
-- Книга: документы, проводки, журнал документов

CREATE TABLE documents (
    id              bigint NOT NULL,
    entity_id       smallint NOT NULL,
    kind            text NOT NULL,
    number          text NOT NULL,
    doc_date        date NOT NULL,
    event_at        timestamptz NOT NULL,
    posted_at       timestamptz,
    period          date NOT NULL,
    status          text NOT NULL,
    counterparty_id integer,
    contract_id     integer,
    amount          numeric(14,2) NOT NULL,
    vat             numeric(14,2),
    currency        text NOT NULL,
    currency_amount numeric(24,8),
    dataset         text,
    source_table    text,
    source_key      text,
    author_kind     text NOT NULL,
    author_id       integer,
    corrects_id     bigint,
    summary_count   integer,
    comment         text
);
COMMENT ON TABLE documents IS 'Документы: вид, юрлицо, номер, дата, момент проведения, период, статус, контрагент, договор, сумма, НДС, валюта, источник (набор, таблица, ключ), автор, исправляет, сводный (за сколько документов)';
COMMENT ON COLUMN documents.id IS 'Документ — по периоду и дате';
COMMENT ON COLUMN documents.entity_id IS 'Юрлицо';
COMMENT ON COLUMN documents.kind IS 'Вид: opening, sale, sale_b2b, payment_in, refund, customer_return, acquiring, goods_receipt, service_receipt, payment_out, agent_report, consignor_report, auction_invoice, writeoff, revenue_recognition, code_report, royalty, production_cost, asset_commissioning, game_sale, platform_report, ticket_order, bank_day, bank_mirror, bank_interest, bank_reserve, exchange_day, exchange_fiat, ic_sale, ic_purchase, payroll, payroll_payment, gph_act, advance_report, tax_payment, depreciation, fx_revaluation, vat_close, month_close, year_close, dividend, loan, loan_interest, manual, correction, currency_purchase';
COMMENT ON COLUMN documents.number IS 'Номер (серия юрлица и вида, год)';
COMMENT ON COLUMN documents.doc_date IS 'Дата документа (учётная)';
COMMENT ON COLUMN documents.event_at IS 'Момент события у источника (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN documents.posted_at IS 'Проведён (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN documents.period IS 'Период (первый день месяца)';
COMMENT ON COLUMN documents.status IS 'Статус: posted, unposted, deleted';
COMMENT ON COLUMN documents.counterparty_id IS 'Контрагент';
COMMENT ON COLUMN documents.contract_id IS 'Договор';
COMMENT ON COLUMN documents.amount IS 'Сумма документа, ₽';
COMMENT ON COLUMN documents.vat IS 'НДС, ₽';
COMMENT ON COLUMN documents.currency IS 'Валюта документа: RUB, USD, EUR, CNY, GBP, KZT, AED, BRL, TRY, BYN, UZS, AMD, SEK, BTC, ETH, USDT, LINK, UNI, SHIB, MKR, AAVE';
COMMENT ON COLUMN documents.currency_amount IS 'Сумма в валюте документа';
COMMENT ON COLUMN documents.dataset IS 'Набор-источник: sto-data-v1, auc-data-v1, mov-data-v1, gam-data-v1, spt-data-v1, bnk-data-v1, crp-data-v1';
COMMENT ON COLUMN documents.source_table IS 'Таблица источника: orders, payments, returns, sellers, stock_movements, invoices, settlements, purchases, ticket_orders, clubs, account_entries, trades, withdrawals, custody_moves, fiat_transfers';
COMMENT ON COLUMN documents.source_key IS 'Ключ у источника — id строки (пусто — сводный документ)';
COMMENT ON COLUMN documents.author_kind IS 'Кто провёл: integration — обмен с системой бизнеса, user — сотрудник, routine — регламентная операция: integration, user, routine';
COMMENT ON COLUMN documents.author_id IS 'Сотрудник-автор';
COMMENT ON COLUMN documents.corrects_id IS 'Исправляет документ';
COMMENT ON COLUMN documents.summary_count IS 'Сводный: за сколько документов источника (пусто — по одному)';
COMMENT ON COLUMN documents.comment IS 'Комментарий';

CREATE TABLE gl_lines (
    document_id     bigint NOT NULL,
    line_no         integer NOT NULL,
    entry_no        smallint NOT NULL,
    entity_id       smallint NOT NULL,
    line_date       date NOT NULL,
    account         text NOT NULL,
    side            text NOT NULL,
    amount          numeric(14,2) NOT NULL,
    currency        text,
    currency_amount numeric(24,8),
    quantity        numeric(14,3),
    counterparty_id integer,
    contract_id     integer,
    org_unit_id     integer,
    employee_id     integer,
    budget_item_id  smallint,
    asset_id        integer,
    ic_entity_id    smallint,
    dataset         text,
    source_table    text,
    source_key      text
);
COMMENT ON TABLE gl_lines IS 'Проводки построчно: у проводки (entry_no) одна сторона — одна строка; юрлицо, дата, счёт, Дт или Кт, сумма ₽, валюта, количество, субконто, партнёр ВГО, строка источника (набор, таблица, ключ)';
COMMENT ON COLUMN gl_lines.document_id IS 'Документ';
COMMENT ON COLUMN gl_lines.line_no IS 'Строка документа';
COMMENT ON COLUMN gl_lines.entry_no IS 'Проводка внутри документа';
COMMENT ON COLUMN gl_lines.entity_id IS 'Юрлицо';
COMMENT ON COLUMN gl_lines.line_date IS 'Дата';
COMMENT ON COLUMN gl_lines.account IS 'Счёт';
COMMENT ON COLUMN gl_lines.side IS 'D — дебет, C — кредит: D, C';
COMMENT ON COLUMN gl_lines.amount IS 'Сумма, ₽ (сторно — с минусом)';
COMMENT ON COLUMN gl_lines.currency IS 'Валюта (у валютных и количественных): RUB, USD, EUR, CNY, GBP, KZT, AED, BRL, TRY, BYN, UZS, AMD, SEK, BTC, ETH, USDT, LINK, UNI, SHIB, MKR, AAVE';
COMMENT ON COLUMN gl_lines.currency_amount IS 'Сумма в валюте';
COMMENT ON COLUMN gl_lines.quantity IS 'Количество';
COMMENT ON COLUMN gl_lines.counterparty_id IS 'Контрагент';
COMMENT ON COLUMN gl_lines.contract_id IS 'Договор';
COMMENT ON COLUMN gl_lines.org_unit_id IS 'Подразделение (ЦФО)';
COMMENT ON COLUMN gl_lines.employee_id IS 'Сотрудник';
COMMENT ON COLUMN gl_lines.budget_item_id IS 'Статья';
COMMENT ON COLUMN gl_lines.asset_id IS 'ОС или НМА';
COMMENT ON COLUMN gl_lines.ic_entity_id IS 'Партнёр ВГО — юрлицо группы';
COMMENT ON COLUMN gl_lines.dataset IS 'Набор строки источника: sto-data-v1, auc-data-v1, mov-data-v1, gam-data-v1, spt-data-v1, bnk-data-v1, crp-data-v1';
COMMENT ON COLUMN gl_lines.source_table IS 'Таблица строки источника: заказ у оплаты, продавец 3P и товар у реализации, счёт аукциона у оплаты, …: orders, products, sellers, returns, payments, invoices, settlements, purchases, ticket_orders';
COMMENT ON COLUMN gl_lines.source_key IS 'Ключ строки источника — id строки';

CREATE TABLE document_events (
    document_id   bigint NOT NULL,
    seq           smallint NOT NULL,
    event         text NOT NULL,
    at            timestamptz NOT NULL,
    employee_id   integer,
    period_status text NOT NULL
);
COMMENT ON TABLE document_events IS 'Журнал документа: создан, проведён, распроведён, изменён, помечен на удаление; кто, когда, статус периода — у ручных, закупочных, ВГО, зарплатных и регламентных';
COMMENT ON COLUMN document_events.document_id IS 'Документ';
COMMENT ON COLUMN document_events.seq IS 'Номер события';
COMMENT ON COLUMN document_events.event IS 'Событие: created, posted, unposted, changed, deleted';
COMMENT ON COLUMN document_events.at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN document_events.employee_id IS 'Кто (пусто — регламентное задание)';
COMMENT ON COLUMN document_events.period_status IS 'Статус периода документа в этот момент: open, soft_closed, closed';

-- ======================================================================
-- Расчёты: счета поставщиков и покупателям, выписки, заявки, согласования

CREATE TABLE supplier_invoices (
    id              integer NOT NULL,
    entity_id       smallint NOT NULL,
    counterparty_id integer NOT NULL,
    contract_id     integer NOT NULL,
    kind            text NOT NULL,
    number          text NOT NULL,
    invoice_date    date NOT NULL,
    received_at     timestamptz NOT NULL,
    amount          numeric(14,2) NOT NULL,
    vat             numeric(14,2) NOT NULL,
    currency        text NOT NULL,
    due_on          date NOT NULL,
    purchase_order  text,
    request_id      integer,
    status          text NOT NULL,
    document_id     bigint
);
COMMENT ON TABLE supplier_invoices IS 'Счета и УПД поставщиков: входящий номер, дата, получен, сумма, НДС, срок, заказ, заявка, статус, документ поступления';
COMMENT ON COLUMN supplier_invoices.id IS 'Счёт поставщика';
COMMENT ON COLUMN supplier_invoices.entity_id IS 'Юрлицо-покупатель';
COMMENT ON COLUMN supplier_invoices.counterparty_id IS 'Поставщик';
COMMENT ON COLUMN supplier_invoices.contract_id IS 'Договор';
COMMENT ON COLUMN supplier_invoices.kind IS 'Что поставлено: goods, services, rent, intragroup, assets, travel';
COMMENT ON COLUMN supplier_invoices.number IS 'Входящий номер (как у поставщика)';
COMMENT ON COLUMN supplier_invoices.invoice_date IS 'Дата счёта';
COMMENT ON COLUMN supplier_invoices.received_at IS 'Получен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN supplier_invoices.amount IS 'Сумма с НДС, ₽';
COMMENT ON COLUMN supplier_invoices.vat IS 'НДС, ₽';
COMMENT ON COLUMN supplier_invoices.currency IS 'Валюта: RUB, USD, EUR, CNY, GBP, KZT, AED, BRL, TRY, BYN, UZS, AMD, SEK, BTC, ETH, USDT, LINK, UNI, SHIB, MKR, AAVE';
COMMENT ON COLUMN supplier_invoices.due_on IS 'Срок оплаты';
COMMENT ON COLUMN supplier_invoices.purchase_order IS 'Заказ поставщику у источника (sto-data-v1 purchase_orders.id)';
COMMENT ON COLUMN supplier_invoices.request_id IS 'Заявка на закупку';
COMMENT ON COLUMN supplier_invoices.status IS 'Статус на «сейчас»: open, paid, part_paid, overpaid, cancelled';
COMMENT ON COLUMN supplier_invoices.document_id IS 'Документ поступления';

CREATE TABLE supplier_invoice_lines (
    invoice_id     integer NOT NULL,
    line_no        smallint NOT NULL,
    product_id     integer,
    batch_id       integer,
    description    text NOT NULL,
    quantity       numeric(14,3) NOT NULL,
    price          numeric(14,2) NOT NULL,
    amount         numeric(14,2) NOT NULL,
    vat_rate       smallint NOT NULL,
    vat            numeric(14,2) NOT NULL,
    budget_item_id smallint NOT NULL,
    org_unit_id    integer
);
COMMENT ON TABLE supplier_invoice_lines IS 'Строки счёта поставщика: товар (sto-data-v1 products.id) или услуга, количество, цена, ставка НДС, статья, подразделение';
COMMENT ON COLUMN supplier_invoice_lines.invoice_id IS 'Счёт';
COMMENT ON COLUMN supplier_invoice_lines.line_no IS 'Строка';
COMMENT ON COLUMN supplier_invoice_lines.product_id IS 'Товар — products.id «Кременъ» (sto-data-v1)';
COMMENT ON COLUMN supplier_invoice_lines.batch_id IS 'Партия у источника (sto-data-v1 batches.id)';
COMMENT ON COLUMN supplier_invoice_lines.description IS 'Товар или услуга';
COMMENT ON COLUMN supplier_invoice_lines.quantity IS 'Количество';
COMMENT ON COLUMN supplier_invoice_lines.price IS 'Цена без НДС, ₽';
COMMENT ON COLUMN supplier_invoice_lines.amount IS 'Сумма без НДС, ₽';
COMMENT ON COLUMN supplier_invoice_lines.vat_rate IS 'Ставка НДС, %';
COMMENT ON COLUMN supplier_invoice_lines.vat IS 'НДС, ₽';
COMMENT ON COLUMN supplier_invoice_lines.budget_item_id IS 'Статья';
COMMENT ON COLUMN supplier_invoice_lines.org_unit_id IS 'Подразделение';

CREATE TABLE customer_invoices (
    id              integer NOT NULL,
    entity_id       smallint NOT NULL,
    counterparty_id integer NOT NULL,
    contract_id     integer,
    kind            text NOT NULL,
    number          text NOT NULL,
    invoice_date    date NOT NULL,
    amount          numeric(14,2) NOT NULL,
    vat             numeric(14,2) NOT NULL,
    currency        text NOT NULL,
    due_on          date,
    status          text NOT NULL,
    corrects_id     integer,
    document_id     bigint
);
COMMENT ON TABLE customer_invoices IS 'Документы покупателям: УПД B2B, акты ВГО, отчёты агента клубам, корректировочные';
COMMENT ON COLUMN customer_invoices.id IS 'Документ покупателю';
COMMENT ON COLUMN customer_invoices.entity_id IS 'Юрлицо-продавец';
COMMENT ON COLUMN customer_invoices.counterparty_id IS 'Покупатель';
COMMENT ON COLUMN customer_invoices.contract_id IS 'Договор';
COMMENT ON COLUMN customer_invoices.kind IS 'Вид: upd_b2b, ic_act, agent_report, correction';
COMMENT ON COLUMN customer_invoices.number IS 'Номер';
COMMENT ON COLUMN customer_invoices.invoice_date IS 'Дата';
COMMENT ON COLUMN customer_invoices.amount IS 'Сумма с НДС, ₽';
COMMENT ON COLUMN customer_invoices.vat IS 'НДС, ₽';
COMMENT ON COLUMN customer_invoices.currency IS 'Валюта: RUB, USD, EUR, CNY, GBP, KZT, AED, BRL, TRY, BYN, UZS, AMD, SEK, BTC, ETH, USDT, LINK, UNI, SHIB, MKR, AAVE';
COMMENT ON COLUMN customer_invoices.due_on IS 'Срок оплаты';
COMMENT ON COLUMN customer_invoices.status IS 'Статус на «сейчас»: open, paid, part_paid, settled';
COMMENT ON COLUMN customer_invoices.corrects_id IS 'Корректирует документ';
COMMENT ON COLUMN customer_invoices.document_id IS 'Документ книги';

CREATE TABLE customer_invoice_lines (
    invoice_id  integer NOT NULL,
    line_no     smallint NOT NULL,
    description text NOT NULL,
    product_id  integer,
    quantity    numeric(16,3) NOT NULL,
    price       numeric(14,2) NOT NULL,
    amount      numeric(14,2) NOT NULL,
    vat_rate    smallint NOT NULL,
    vat         numeric(14,2) NOT NULL
);
COMMENT ON TABLE customer_invoice_lines IS 'Строки документа покупателю';
COMMENT ON COLUMN customer_invoice_lines.invoice_id IS 'Документ';
COMMENT ON COLUMN customer_invoice_lines.line_no IS 'Строка';
COMMENT ON COLUMN customer_invoice_lines.description IS 'Товар или услуга';
COMMENT ON COLUMN customer_invoice_lines.product_id IS 'Товар — products.id «Кременъ» (sto-data-v1)';
COMMENT ON COLUMN customer_invoice_lines.quantity IS 'Количество';
COMMENT ON COLUMN customer_invoice_lines.price IS 'Цена без НДС, ₽';
COMMENT ON COLUMN customer_invoice_lines.amount IS 'Сумма без НДС, ₽';
COMMENT ON COLUMN customer_invoice_lines.vat_rate IS 'Ставка НДС, %';
COMMENT ON COLUMN customer_invoice_lines.vat IS 'НДС, ₽';

CREATE TABLE bank_statement_lines (
    id              integer NOT NULL,
    bank_account_id smallint NOT NULL,
    line_date       date NOT NULL,
    booked_at       timestamptz NOT NULL,
    direction       text NOT NULL,
    amount          numeric(14,2) NOT NULL,
    payer_payee     text NOT NULL,
    counterparty_id integer,
    purpose         text NOT NULL,
    bank_ref        text NOT NULL,
    document_id     bigint,
    batch_no        integer NOT NULL
);
COMMENT ON TABLE bank_statement_lines IS 'Выписки: счёт, дата, приход или расход, сумма, контрагент как в выписке (с ошибками), найден ли, назначение, номер в банке (ключ идемпотентности), документ, пакет загрузки';
COMMENT ON COLUMN bank_statement_lines.id IS 'Строка выписки';
COMMENT ON COLUMN bank_statement_lines.bank_account_id IS 'Счёт';
COMMENT ON COLUMN bank_statement_lines.line_date IS 'Дата';
COMMENT ON COLUMN bank_statement_lines.booked_at IS 'Момент операции в банке (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN bank_statement_lines.direction IS 'in — поступление, out — списание: in, out';
COMMENT ON COLUMN bank_statement_lines.amount IS 'Сумма в валюте счёта';
COMMENT ON COLUMN bank_statement_lines.payer_payee IS 'Плательщик или получатель — как в выписке';
COMMENT ON COLUMN bank_statement_lines.counterparty_id IS 'Контрагент, найденный при загрузке (пусто — не найден)';
COMMENT ON COLUMN bank_statement_lines.purpose IS 'Назначение платежа';
COMMENT ON COLUMN bank_statement_lines.bank_ref IS 'Номер операции в банке';
COMMENT ON COLUMN bank_statement_lines.document_id IS 'Документ книги';
COMMENT ON COLUMN bank_statement_lines.batch_no IS 'Пакет загрузки';

CREATE TABLE payment_allocations (
    id                  integer NOT NULL,
    statement_line_id   integer NOT NULL,
    supplier_invoice_id integer,
    customer_invoice_id integer,
    amount              numeric(14,2) NOT NULL
);
COMMENT ON TABLE payment_allocations IS 'Разноска: строка выписки ↔ счёт поставщика или документ покупателю (частично, несколько)';
COMMENT ON COLUMN payment_allocations.id IS 'Разноска';
COMMENT ON COLUMN payment_allocations.statement_line_id IS 'Строка выписки';
COMMENT ON COLUMN payment_allocations.supplier_invoice_id IS 'Счёт поставщика';
COMMENT ON COLUMN payment_allocations.customer_invoice_id IS 'Документ покупателю';
COMMENT ON COLUMN payment_allocations.amount IS 'Сумма, ₽';

CREATE TABLE purchase_requests (
    id             integer NOT NULL,
    entity_id      smallint NOT NULL,
    org_unit_id    integer NOT NULL,
    requester_id   integer NOT NULL,
    budget_item_id smallint NOT NULL,
    description    text NOT NULL,
    amount         numeric(14,2) NOT NULL,
    needed_by      date NOT NULL,
    created_at     timestamptz NOT NULL,
    status         text NOT NULL
);
COMMENT ON TABLE purchase_requests IS 'Заявки на закупку: ЦФО, кто, статья, сумма, к сроку, статус';
COMMENT ON COLUMN purchase_requests.id IS 'Заявка';
COMMENT ON COLUMN purchase_requests.entity_id IS 'Юрлицо';
COMMENT ON COLUMN purchase_requests.org_unit_id IS 'ЦФО';
COMMENT ON COLUMN purchase_requests.requester_id IS 'Кто подал';
COMMENT ON COLUMN purchase_requests.budget_item_id IS 'Статья';
COMMENT ON COLUMN purchase_requests.description IS 'Что нужно';
COMMENT ON COLUMN purchase_requests.amount IS 'Сумма, ₽';
COMMENT ON COLUMN purchase_requests.needed_by IS 'К сроку';
COMMENT ON COLUMN purchase_requests.created_at IS 'Подана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN purchase_requests.status IS 'Статус: approved, rejected, ordered, cancelled, pending';

CREATE TABLE approvals (
    id           integer NOT NULL,
    object_kind  text NOT NULL,
    object_id    bigint NOT NULL,
    step         smallint NOT NULL,
    approver_id  integer NOT NULL,
    role         text NOT NULL,
    limit_amount numeric(14,2),
    decision     text NOT NULL,
    requested_at timestamptz NOT NULL,
    decided_at   timestamptz
);
COMMENT ON TABLE approvals IS 'Согласования по матрице полномочий: объект (заявка, договор, счёт, реестр платежей, бюджет, отпуск, ручная операция), шаг, кто, роль, лимит, решение, когда';
COMMENT ON COLUMN approvals.id IS 'Согласование';
COMMENT ON COLUMN approvals.object_kind IS 'Объект: purchase_request, contract, supplier_invoice, payment_batch, budget_version, vacation, manual_entry';
COMMENT ON COLUMN approvals.object_id IS 'id объекта в своей таблице (реестр платежей — номер пакета)';
COMMENT ON COLUMN approvals.step IS 'Шаг';
COMMENT ON COLUMN approvals.approver_id IS 'Кто';
COMMENT ON COLUMN approvals.role IS 'Роль: head, finance, cfo, ceo, accountant, treasury, hr';
COMMENT ON COLUMN approvals.limit_amount IS 'Лимит роли, ₽';
COMMENT ON COLUMN approvals.decision IS 'Решение: approved, rejected, returned, pending';
COMMENT ON COLUMN approvals.requested_at IS 'Запрошено (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN approvals.decided_at IS 'Решено (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Кадры и зарплата: сотрудники, должности, история, табель, отсутствия, начисления

CREATE TABLE positions (
    id        smallint NOT NULL,
    entity_id smallint NOT NULL,
    code      text NOT NULL,
    name      text NOT NULL,
    category  text NOT NULL,
    grade     smallint NOT NULL,
    pay_kind  text NOT NULL,
    min_2025  numeric(14,2) NOT NULL,
    max_2025  numeric(14,2) NOT NULL,
    min_2026  numeric(14,2) NOT NULL,
    max_2026  numeric(14,2) NOT NULL,
    min_2027  numeric(14,2) NOT NULL,
    max_2027  numeric(14,2) NOT NULL
);
COMMENT ON TABLE positions IS 'Должности юрлица: категория, грейд, вид оплаты, вилка оклада по годам';
COMMENT ON COLUMN positions.id IS 'Должность';
COMMENT ON COLUMN positions.entity_id IS 'Юрлицо';
COMMENT ON COLUMN positions.code IS 'Код';
COMMENT ON COLUMN positions.name IS 'Название';
COMMENT ON COLUMN positions.category IS 'Категория: management, specialist, worker, operator, engineer, courier, contractor';
COMMENT ON COLUMN positions.grade IS 'Грейд';
COMMENT ON COLUMN positions.pay_kind IS 'Вид оплаты: salary, hourly, piece, contract';
COMMENT ON COLUMN positions.min_2025 IS 'Вилка 2025: от, ₽ в месяц (у почасовых — за час)';
COMMENT ON COLUMN positions.max_2025 IS 'Вилка 2025: до';
COMMENT ON COLUMN positions.min_2026 IS 'Вилка 2026: от';
COMMENT ON COLUMN positions.max_2026 IS 'Вилка 2026: до';
COMMENT ON COLUMN positions.min_2027 IS 'Вилка 2027: от';
COMMENT ON COLUMN positions.max_2027 IS 'Вилка 2027: до';

CREATE TABLE employees (
    id           integer NOT NULL,
    entity_id    smallint NOT NULL,
    tab_no       text NOT NULL,
    name         text NOT NULL,
    sex          text,
    birth_year   smallint,
    city_id      integer NOT NULL,
    address      text NOT NULL,
    kind         text NOT NULL,
    dataset      text,
    source_table text,
    source_key   text,
    hired_on     date NOT NULL,
    left_on      date,
    previous_id  integer,
    salary_bank  text NOT NULL
);
COMMENT ON TABLE employees IS 'Карточки: юрлицо, табельный, имя как в источнике, пол, год рождения, город, адрес, штат или ГПХ, источник и ключ соседа, принят, уволен, прежняя карточка (переход между юрлицами)';
COMMENT ON COLUMN employees.id IS 'Сотрудник (карточка)';
COMMENT ON COLUMN employees.entity_id IS 'Юрлицо';
COMMENT ON COLUMN employees.tab_no IS 'Табельный номер';
COMMENT ON COLUMN employees.name IS 'Имя — как в источнике («Имя Ф.» у сети и центра поддержки)';
COMMENT ON COLUMN employees.sex IS 'Пол: m, f';
COMMENT ON COLUMN employees.birth_year IS 'Год рождения';
COMMENT ON COLUMN employees.city_id IS 'Город — cities.id «Мира»';
COMMENT ON COLUMN employees.address IS 'Адрес';
COMMENT ON COLUMN employees.kind IS 'staff — штат, gph — договор ГПХ: staff, gph';
COMMENT ON COLUMN employees.dataset IS 'Набор-источник (пусто — порождён): auc-data-v1, net-data-v1, sup-data-v1, mov-data-v1, spt-data-v1';
COMMENT ON COLUMN employees.source_table IS 'Таблица источника: staff, engineers, agents, crew, referees';
COMMENT ON COLUMN employees.source_key IS 'Ключ у источника — id строки';
COMMENT ON COLUMN employees.hired_on IS 'Принят (договор с)';
COMMENT ON COLUMN employees.left_on IS 'Уволен (договор по)';
COMMENT ON COLUMN employees.previous_id IS 'Прежняя карточка в другом юрлице группы';
COMMENT ON COLUMN employees.salary_bank IS 'Банк зарплатной карты';

CREATE TABLE employment_history (
    employee_id integer NOT NULL,
    valid_from  date NOT NULL,
    valid_to    date,
    org_unit_id integer NOT NULL,
    position_id smallint NOT NULL,
    fte         numeric(3,2) NOT NULL,
    salary      numeric(14,2),
    hourly_rate numeric(14,2),
    piece_rate  numeric(14,2),
    schedule    text NOT NULL,
    reason      text NOT NULL,
    order_no    text NOT NULL
);
COMMENT ON TABLE employment_history IS 'Кадровая история (SCD2): с — по, подразделение, должность, ставка, оклад или час, график, причина, приказ';
COMMENT ON COLUMN employment_history.employee_id IS 'Сотрудник';
COMMENT ON COLUMN employment_history.valid_from IS 'С';
COMMENT ON COLUMN employment_history.valid_to IS 'По (пусто — действует)';
COMMENT ON COLUMN employment_history.org_unit_id IS 'Подразделение';
COMMENT ON COLUMN employment_history.position_id IS 'Должность';
COMMENT ON COLUMN employment_history.fte IS 'Ставка';
COMMENT ON COLUMN employment_history.salary IS 'Оклад в месяц, ₽';
COMMENT ON COLUMN employment_history.hourly_rate IS 'Тариф за час, ₽';
COMMENT ON COLUMN employment_history.piece_rate IS 'Сдельно: за доставку, ₽';
COMMENT ON COLUMN employment_history.schedule IS 'График: 5x2, 2x2, shift, oncall, contract';
COMMENT ON COLUMN employment_history.reason IS 'Причина записи: hire, transfer, promotion, indexation, contract';
COMMENT ON COLUMN employment_history.order_no IS 'Приказ';

CREATE TABLE timesheets (
    employee_id  integer NOT NULL,
    day          date NOT NULL,
    code         text NOT NULL,
    hours        numeric(4,1) NOT NULL,
    night_hours  numeric(4,1) NOT NULL,
    oncall_hours numeric(4,1) NOT NULL,
    dataset      text,
    source_table text,
    source_key   text
);
COMMENT ON TABLE timesheets IS 'Табель Т-13 по дням: код (Я, Н, РВ, С, ОТ, Б, К, НН, ДО), часы, ночные, дежурство, источник; выходные без работы не пишутся';
COMMENT ON COLUMN timesheets.employee_id IS 'Сотрудник';
COMMENT ON COLUMN timesheets.day IS 'День';
COMMENT ON COLUMN timesheets.code IS 'Код табеля: Я, Н, РВ, С, ОТ, Б, К, НН, ДО';
COMMENT ON COLUMN timesheets.hours IS 'Часы';
COMMENT ON COLUMN timesheets.night_hours IS 'Из них ночных';
COMMENT ON COLUMN timesheets.oncall_hours IS 'Дежурство (часов)';
COMMENT ON COLUMN timesheets.dataset IS 'Набор-источник: смена оператора, дежурство инженера, доставки курьера: sup-data-v1, net-data-v1, sto-data-v1';
COMMENT ON COLUMN timesheets.source_table IS 'Таблица источника: shifts, oncall_shifts, shipments';
COMMENT ON COLUMN timesheets.source_key IS 'Ключ у источника — id строки (пусто у дня курьера: его отправления — в courier_deliveries)';

CREATE TABLE courier_deliveries (
    shipment_id bigint NOT NULL,
    courier_id  integer NOT NULL,
    day         date NOT NULL,
    route_sheet text NOT NULL,
    attempt     smallint NOT NULL,
    delivered   boolean NOT NULL
);
COMMENT ON TABLE courier_deliveries IS 'Отправление «Кременъ» (перевозчик 1) → курьер «Кременъ Доставки», маршрутный лист, попытка';
COMMENT ON COLUMN courier_deliveries.shipment_id IS 'Отправление — shipments.id «Кременъ» (sto-data-v1)';
COMMENT ON COLUMN courier_deliveries.courier_id IS 'Курьер';
COMMENT ON COLUMN courier_deliveries.day IS 'День доставки';
COMMENT ON COLUMN courier_deliveries.route_sheet IS 'Маршрутный лист';
COMMENT ON COLUMN courier_deliveries.attempt IS 'Попытка';
COMMENT ON COLUMN courier_deliveries.delivered IS 'Вручено';

CREATE TABLE absences (
    id          integer NOT NULL,
    employee_id integer NOT NULL,
    kind        text NOT NULL,
    date_from   date NOT NULL,
    date_to     date NOT NULL,
    days        smallint NOT NULL,
    avg_daily   numeric(14,2),
    paid        numeric(14,2),
    scheduled   boolean NOT NULL,
    flight_id   integer
);
COMMENT ON TABLE absences IS 'Отсутствия: отпуск, больничный, командировка, отпуск по уходу, без сохранения; с — по, дни, средний дневной, оплачено, по графику, рейс';
COMMENT ON COLUMN absences.id IS 'Отсутствие';
COMMENT ON COLUMN absences.employee_id IS 'Сотрудник';
COMMENT ON COLUMN absences.kind IS 'Вид: vacation, sick, business_trip, parental, unpaid';
COMMENT ON COLUMN absences.date_from IS 'С';
COMMENT ON COLUMN absences.date_to IS 'По';
COMMENT ON COLUMN absences.days IS 'Дней (календарных)';
COMMENT ON COLUMN absences.avg_daily IS 'Средний дневной заработок, ₽';
COMMENT ON COLUMN absences.paid IS 'Начислено работодателем, ₽';
COMMENT ON COLUMN absences.scheduled IS 'По графику отпусков';
COMMENT ON COLUMN absences.flight_id IS 'Рейс туда — flights.flight_id авиа (air-data-v1)';

CREATE TABLE payroll_lines (
    id             integer NOT NULL,
    employee_id    integer NOT NULL,
    month          date NOT NULL,
    kind           text NOT NULL,
    base           numeric(14,2),
    rate           numeric(10,2),
    quantity       numeric(10,2),
    amount         numeric(14,2) NOT NULL,
    ytd_base       numeric(14,2),
    corrects_month date
);
COMMENT ON TABLE payroll_lines IS 'Начисления и удержания: месяц, вид, база, ставка, количество, сумма, нарастающая база года, исправляет месяц';
COMMENT ON COLUMN payroll_lines.id IS 'Строка';
COMMENT ON COLUMN payroll_lines.employee_id IS 'Сотрудник';
COMMENT ON COLUMN payroll_lines.month IS 'Месяц (первый день)';
COMMENT ON COLUMN payroll_lines.kind IS 'Вид: salary, hourly, piece, night, holiday, oncall, bonus_month, bonus_quarter, bonus_year, vacation_pay, sick_pay, termination_pay, gph, ndfl, contributions, injury, advance, payout';
COMMENT ON COLUMN payroll_lines.base IS 'База, ₽';
COMMENT ON COLUMN payroll_lines.rate IS 'Ставка, % или тариф';
COMMENT ON COLUMN payroll_lines.quantity IS 'Количество (часы, дни, доставки)';
COMMENT ON COLUMN payroll_lines.amount IS 'Сумма, ₽';
COMMENT ON COLUMN payroll_lines.ytd_base IS 'База нарастающим итогом с начала года, ₽';
COMMENT ON COLUMN payroll_lines.corrects_month IS 'Исправляет начисление месяца';

-- ======================================================================
-- Активы, аренда, бюджет, закрытие: ОС и НМА, аренда, бюджеты, задачи закрытия, акты сверки

CREATE TABLE fixed_assets (
    id                 integer NOT NULL,
    entity_id          smallint NOT NULL,
    inventory_no       text NOT NULL,
    kind               text NOT NULL,
    name               text NOT NULL,
    dataset            text,
    source_table       text,
    source_key         text,
    gl_account         text NOT NULL,
    org_unit_id        integer,
    placed_on          date,
    cost               numeric(14,2) NOT NULL,
    useful_life_months smallint NOT NULL,
    disposed_on        date
);
COMMENT ON TABLE fixed_assets IS 'ОС и НМА: инвентарный номер, вид, источник (узлы сети, банкоматы банка, своё кино), подразделение, введён, стоимость, срок, выбыл';
COMMENT ON COLUMN fixed_assets.id IS 'Объект';
COMMENT ON COLUMN fixed_assets.entity_id IS 'Юрлицо';
COMMENT ON COLUMN fixed_assets.inventory_no IS 'Инвентарный номер';
COMMENT ON COLUMN fixed_assets.kind IS 'Вид: server, network, storage, atm, warehouse_equipment, vehicle, office_equipment, furniture, film, software, studio_equipment';
COMMENT ON COLUMN fixed_assets.name IS 'Название';
COMMENT ON COLUMN fixed_assets.dataset IS 'Набор-источник (пусто — порождён): net-data-v1, bnk-data-v1, mov-data-v1';
COMMENT ON COLUMN fixed_assets.source_table IS 'Таблица источника: узел сети, банкомат (точка банка), своё кино: hosts, merchants, originals';
COMMENT ON COLUMN fixed_assets.source_key IS 'Ключ у источника — id строки';
COMMENT ON COLUMN fixed_assets.gl_account IS 'Счёт';
COMMENT ON COLUMN fixed_assets.org_unit_id IS 'Подразделение';
COMMENT ON COLUMN fixed_assets.placed_on IS 'Введён в эксплуатацию (пусто — ещё создаётся: фильм до премьеры)';
COMMENT ON COLUMN fixed_assets.cost IS 'Первоначальная стоимость, ₽';
COMMENT ON COLUMN fixed_assets.useful_life_months IS 'Срок полезного использования, месяцев';
COMMENT ON COLUMN fixed_assets.disposed_on IS 'Выбыл';

CREATE TABLE leases (
    id                smallint NOT NULL,
    entity_id         smallint NOT NULL,
    counterparty_id   integer NOT NULL,
    contract_id       integer NOT NULL,
    object            text NOT NULL,
    org_unit_id       integer,
    city_id           integer NOT NULL,
    area_m2           integer NOT NULL,
    start_on          date NOT NULL,
    end_on            date NOT NULL,
    monthly_payment   numeric(14,2) NOT NULL,
    discount_rate_pct numeric(5,2) NOT NULL,
    liability_initial numeric(14,2) NOT NULL,
    rou_initial       numeric(14,2) NOT NULL
);
COMMENT ON TABLE leases IS 'Договоры аренды (МСФО 16): арендодатель, объект, площадь, срок, платёж, ставка дисконтирования; право пользования и обязательство на начало';
COMMENT ON COLUMN leases.id IS 'Аренда';
COMMENT ON COLUMN leases.entity_id IS 'Арендатор';
COMMENT ON COLUMN leases.counterparty_id IS 'Арендодатель';
COMMENT ON COLUMN leases.contract_id IS 'Договор';
COMMENT ON COLUMN leases.object IS 'Объект: office, warehouse, data_center, contact_center, stadium_premises, studio, bank_branch';
COMMENT ON COLUMN leases.org_unit_id IS 'Подразделение';
COMMENT ON COLUMN leases.city_id IS 'Город — cities.id «Мира»';
COMMENT ON COLUMN leases.area_m2 IS 'Площадь, м²';
COMMENT ON COLUMN leases.start_on IS 'Начало';
COMMENT ON COLUMN leases.end_on IS 'Окончание';
COMMENT ON COLUMN leases.monthly_payment IS 'Платёж в месяц без НДС, ₽';
COMMENT ON COLUMN leases.discount_rate_pct IS 'Ставка дисконтирования, % годовых';
COMMENT ON COLUMN leases.liability_initial IS 'Обязательство на дату начала (или перехода), ₽';
COMMENT ON COLUMN leases.rou_initial IS 'Право пользования на дату начала, ₽';

CREATE TABLE lease_schedule (
    lease_id         smallint NOT NULL,
    month            date NOT NULL,
    payment          numeric(14,2) NOT NULL,
    interest         numeric(14,2) NOT NULL,
    principal        numeric(14,2) NOT NULL,
    liability_end    numeric(14,2) NOT NULL,
    rou_depreciation numeric(14,2) NOT NULL,
    rou_end          numeric(14,2) NOT NULL
);
COMMENT ON TABLE lease_schedule IS 'График аренды по месяцам: платёж, проценты, основной долг, обязательство на конец, амортизация права пользования, остаток права';
COMMENT ON COLUMN lease_schedule.lease_id IS 'Аренда';
COMMENT ON COLUMN lease_schedule.month IS 'Месяц';
COMMENT ON COLUMN lease_schedule.payment IS 'Платёж без НДС, ₽';
COMMENT ON COLUMN lease_schedule.interest IS 'Проценты, ₽';
COMMENT ON COLUMN lease_schedule.principal IS 'Погашение обязательства, ₽';
COMMENT ON COLUMN lease_schedule.liability_end IS 'Обязательство на конец месяца, ₽';
COMMENT ON COLUMN lease_schedule.rou_depreciation IS 'Амортизация права пользования, ₽';
COMMENT ON COLUMN lease_schedule.rou_end IS 'Право пользования на конец месяца, ₽';

CREATE TABLE budget_versions (
    id          smallint NOT NULL,
    year        smallint NOT NULL,
    kind        text NOT NULL,
    name        text NOT NULL,
    status      text NOT NULL,
    approved_by integer,
    approved_at timestamptz
);
COMMENT ON TABLE budget_versions IS 'Версии бюджета: год, вид (бюджет, прогнозы 3+9, 6+6, 9+3), кем и когда утверждена';
COMMENT ON COLUMN budget_versions.id IS 'Версия';
COMMENT ON COLUMN budget_versions.year IS 'Год';
COMMENT ON COLUMN budget_versions.kind IS 'Вид: budget, forecast_3_9, forecast_6_6, forecast_9_3';
COMMENT ON COLUMN budget_versions.name IS 'Название';
COMMENT ON COLUMN budget_versions.status IS 'Статус: approved, draft';
COMMENT ON COLUMN budget_versions.approved_by IS 'Утвердил';
COMMENT ON COLUMN budget_versions.approved_at IS 'Утверждена (в TSV — секунды Unix, UTC)';

CREATE TABLE budget_lines (
    version_id     smallint NOT NULL,
    entity_id      smallint NOT NULL,
    org_unit_id    integer NOT NULL,
    budget_item_id smallint NOT NULL,
    month          date NOT NULL,
    amount         numeric(14,2) NOT NULL
);
COMMENT ON TABLE budget_lines IS 'Строки бюджета: версия, юрлицо, ЦФО, статья, месяц, сумма';
COMMENT ON COLUMN budget_lines.version_id IS 'Версия';
COMMENT ON COLUMN budget_lines.entity_id IS 'Юрлицо';
COMMENT ON COLUMN budget_lines.org_unit_id IS 'ЦФО';
COMMENT ON COLUMN budget_lines.budget_item_id IS 'Статья';
COMMENT ON COLUMN budget_lines.month IS 'Месяц';
COMMENT ON COLUMN budget_lines.amount IS 'Сумма, ₽';

CREATE TABLE periods (
    entity_id      smallint NOT NULL,
    month          date NOT NULL,
    status         text NOT NULL,
    soft_closed_at timestamptz,
    closed_at      timestamptz,
    reopened_at    timestamptz,
    reclosed_at    timestamptz,
    work_days      smallint NOT NULL,
    work_hours     smallint NOT NULL
);
COMMENT ON TABLE periods IS 'Периоды: юрлицо × месяц — статус, мягкое и жёсткое закрытие (дата запрета изменения), переоткрытие, норма дней и часов';
COMMENT ON COLUMN periods.entity_id IS 'Юрлицо';
COMMENT ON COLUMN periods.month IS 'Месяц';
COMMENT ON COLUMN periods.status IS 'Статус на «сейчас»: open, soft_closed, closed';
COMMENT ON COLUMN periods.soft_closed_at IS 'Мягкое закрытие (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN periods.closed_at IS 'Жёсткое закрытие (дата запрета изменения) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN periods.reopened_at IS 'Переоткрыт (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN periods.reclosed_at IS 'Закрыт снова (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN periods.work_days IS 'Норма рабочих дней';
COMMENT ON COLUMN periods.work_hours IS 'Норма часов (40-часовая неделя)';

CREATE TABLE close_tasks (
    id              integer NOT NULL,
    entity_id       smallint NOT NULL,
    period          date NOT NULL,
    code            text NOT NULL,
    seq             smallint NOT NULL,
    planned_workday smallint NOT NULL,
    started_at      timestamptz,
    done_at         timestamptz,
    done_by         integer,
    depends_on      integer
);
COMMENT ON TABLE close_tasks IS 'Чек-лист закрытия: юрлицо, период, задача, порядок, рабочий день плана, начата, сделана, кем, зависит от';
COMMENT ON COLUMN close_tasks.id IS 'Задача';
COMMENT ON COLUMN close_tasks.entity_id IS 'Юрлицо';
COMMENT ON COLUMN close_tasks.period IS 'Период';
COMMENT ON COLUMN close_tasks.code IS 'Задача: bank_statements, primary_docs, payroll, depreciation, fx_revaluation, reserves, ic_reconciliation, cost_close, vat, profit_tax, close_90_91, reformation, reporting, soft_close, hard_close';
COMMENT ON COLUMN close_tasks.seq IS 'Порядок';
COMMENT ON COLUMN close_tasks.planned_workday IS 'Рабочий день плана (после конца месяца)';
COMMENT ON COLUMN close_tasks.started_at IS 'Начата (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN close_tasks.done_at IS 'Сделана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN close_tasks.done_by IS 'Кем';
COMMENT ON COLUMN close_tasks.depends_on IS 'Зависит от задачи';

CREATE TABLE reconciliation_acts (
    id            integer NOT NULL,
    entity_id     smallint NOT NULL,
    partner_id    smallint NOT NULL,
    as_of         date NOT NULL,
    our_balance   numeric(14,2) NOT NULL,
    their_balance numeric(14,2) NOT NULL,
    status        text NOT NULL,
    signed_at     timestamptz
);
COMMENT ON TABLE reconciliation_acts IS 'Акты сверки ВГО: стороны, на дату, наш и их остаток, статус';
COMMENT ON COLUMN reconciliation_acts.id IS 'Акт';
COMMENT ON COLUMN reconciliation_acts.entity_id IS 'Кто составил';
COMMENT ON COLUMN reconciliation_acts.partner_id IS 'Вторая сторона';
COMMENT ON COLUMN reconciliation_acts.as_of IS 'На дату';
COMMENT ON COLUMN reconciliation_acts.our_balance IS 'Наш остаток (плюс — нам должны), ₽';
COMMENT ON COLUMN reconciliation_acts.their_balance IS 'Их остаток в нашу пользу (по их книге), ₽';
COMMENT ON COLUMN reconciliation_acts.status IS 'Статус: agreed, disputed, sent';
COMMENT ON COLUMN reconciliation_acts.signed_at IS 'Подписан второй стороной (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Консолидация: корректировки группы и поданные цифры

CREATE TABLE consolidation_entries (
    id             integer NOT NULL,
    entry_no       integer NOT NULL,
    period         date NOT NULL,
    kind           text NOT NULL,
    entity_id      smallint,
    partner_id     smallint,
    report_line_id smallint NOT NULL,
    side           text NOT NULL,
    amount         numeric(14,2) NOT NULL,
    author_id      integer NOT NULL,
    created_at     timestamptz NOT NULL,
    comment        text
);
COMMENT ON TABLE consolidation_entries IS 'Журнал консолидационных корректировок группы (как сделала команда): период, вид, юрлица, строка МСФО, Дт или Кт, кто, когда';
COMMENT ON COLUMN consolidation_entries.id IS 'Строка корректировки';
COMMENT ON COLUMN consolidation_entries.entry_no IS 'Корректировка';
COMMENT ON COLUMN consolidation_entries.period IS 'Отчётная дата (конец квартала или года)';
COMMENT ON COLUMN consolidation_entries.kind IS 'Вид: ic_balance, ic_turnover, investment, nci, unrealized_profit, ifrs15, ifrs16, dividend, reclass';
COMMENT ON COLUMN consolidation_entries.entity_id IS 'Юрлицо';
COMMENT ON COLUMN consolidation_entries.partner_id IS 'Партнёр';
COMMENT ON COLUMN consolidation_entries.report_line_id IS 'Строка МСФО';
COMMENT ON COLUMN consolidation_entries.side IS 'D — дебет, C — кредит: D, C';
COMMENT ON COLUMN consolidation_entries.amount IS 'Сумма, ₽';
COMMENT ON COLUMN consolidation_entries.author_id IS 'Кто';
COMMENT ON COLUMN consolidation_entries.created_at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN consolidation_entries.comment IS 'Пояснение';

CREATE TABLE reported_figures (
    id             integer NOT NULL,
    framework      text NOT NULL,
    form           text NOT NULL,
    entity_id      smallint,
    period_end     date NOT NULL,
    period_kind    text NOT NULL,
    report_line_id smallint NOT NULL,
    amount         numeric(14,2) NOT NULL,
    filed_at       timestamptz NOT NULL,
    version        smallint NOT NULL
);
COMMENT ON TABLE reported_figures IS '«Официальные цифры» как поданы: рамка, форма, юрлицо или группа, период, строка, сумма, подана, версия (уточнённые)';
COMMENT ON COLUMN reported_figures.id IS 'Цифра';
COMMENT ON COLUMN reported_figures.framework IS 'Рамка: ras, ifrs, tax';
COMMENT ON COLUMN reported_figures.form IS 'Форма: balance, pl, vat, profit, ndfl_6, rsv';
COMMENT ON COLUMN reported_figures.entity_id IS 'Юрлицо (пусто — группа)';
COMMENT ON COLUMN reported_figures.period_end IS 'Конец периода';
COMMENT ON COLUMN reported_figures.period_kind IS 'Период: month, quarter, half, nine_months, year';
COMMENT ON COLUMN reported_figures.report_line_id IS 'Строка';
COMMENT ON COLUMN reported_figures.amount IS 'Сумма, ₽';
COMMENT ON COLUMN reported_figures.filed_at IS 'Подана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN reported_figures.version IS 'Версия: 0 — первичная, дальше — уточнённые';
