-- crp-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.
-- Сырые нагрузки — jsonb; в TSV они — компактный JSON одной строкой (без пробелов и обратной косой).

-- ======================================================================
-- Биржа и мир: активы, сети, пары, комиссии, лимиты, индекс

CREATE TABLE chains (
    code           text NOT NULL,
    name           text NOT NULL,
    consensus      text NOT NULL,
    block_seconds  integer NOT NULL,
    confirmations  smallint NOT NULL,
    first_height   bigint NOT NULL,
    first_block_at timestamptz NOT NULL,
    address_format text NOT NULL
);
COMMENT ON TABLE chains IS 'Сети: биткоин (PoW, таблица блоков) и эфир (PoS, высота — по расписанию слотов); адреса и хеши в наборе заведомо не настоящие';
COMMENT ON COLUMN chains.code IS 'Сеть: bitcoin, ethereum';
COMMENT ON COLUMN chains.name IS 'Название';
COMMENT ON COLUMN chains.consensus IS 'Консенсус: pow, pos';
COMMENT ON COLUMN chains.block_seconds IS 'Цель блока (PoW) или длина слота (PoS), секунд';
COMMENT ON COLUMN chains.confirmations IS 'Подтверждений для зачисления депозита (E8)';
COMMENT ON COLUMN chains.first_height IS 'Высота первого блока окна (у PoS — слот на first_block_at)';
COMMENT ON COLUMN chains.first_block_at IS 'Момент первого блока окна (у PoS — начало расписания слотов) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN chains.address_format IS 'Формат адреса набора: внутри — hammerhall (не настоящий адрес)';

CREATE TABLE assets (
    code                text NOT NULL,
    name                text NOT NULL,
    name_ru             text NOT NULL,
    kind                text NOT NULL,
    chain               text,
    scale               smallint NOT NULL,
    listed_at           timestamptz NOT NULL,
    delist_announced_at timestamptz,
    delisted_at         timestamptz,
    liquid_from         date
);
COMMENT ON TABLE assets IS 'Активы: рубль и восемь монет — настоящие тикеры и названия, значения (цены, сети, адреса) выдуманные';
COMMENT ON COLUMN assets.code IS 'Тикер: RUB, BTC, ETH, USDT, …';
COMMENT ON COLUMN assets.name IS 'Название';
COMMENT ON COLUMN assets.name_ru IS 'Название по-русски';
COMMENT ON COLUMN assets.kind IS 'Вид: fiat, coin, stablecoin, token';
COMMENT ON COLUMN assets.chain IS 'Сеть монеты; у рубля — пусто';
COMMENT ON COLUMN assets.scale IS 'Знаков после точки в учёте биржи';
COMMENT ON COLUMN assets.listed_at IS 'Допущен к торгам (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN assets.delist_announced_at IS 'Объявлено о снятии с торгов (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN assets.delisted_at IS 'Снят с торгов: пары закрыты, вывод открыт (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN assets.liquid_from IS 'В перечне ликвидных (неквалифицированным можно покупать) с этого дня';

CREATE TABLE markets (
    id             integer NOT NULL,
    symbol         text NOT NULL,
    base           text NOT NULL,
    quote          text NOT NULL,
    tick_size      numeric(28,8) NOT NULL,
    lot_size       numeric(28,8) NOT NULL,
    min_notional   numeric(28,8) NOT NULL,
    price_band_pct numeric(6,2) NOT NULL,
    open_price     numeric(28,8) NOT NULL,
    opened_at      timestamptz NOT NULL,
    closed_at      timestamptz
);
COMMENT ON TABLE markets IS 'Пары: шаг цены, лот, минимальная сумма; шаг × лот — не мельче единицы котируемого актива, сумма сделки = цена × кол-во точно';
COMMENT ON COLUMN markets.id IS 'Пара';
COMMENT ON COLUMN markets.symbol IS 'Пара: БАЗОВЫЙ/КОТИРУЕМЫЙ';
COMMENT ON COLUMN markets.base IS 'Базовый актив (что покупают)';
COMMENT ON COLUMN markets.quote IS 'Котируемый актив (чем платят)';
COMMENT ON COLUMN markets.tick_size IS 'Шаг цены (E4)';
COMMENT ON COLUMN markets.lot_size IS 'Лот — шаг количества (E4)';
COMMENT ON COLUMN markets.min_notional IS 'Минимальная сумма заявки в котируемом активе (E4)';
COMMENT ON COLUMN markets.price_band_pct IS 'Защита цены рыночной заявки, % от последней сделки (E2)';
COMMENT ON COLUMN markets.open_price IS 'Цена отсчёта до первой сделки (защита рыночной заявки)';
COMMENT ON COLUMN markets.opened_at IS 'Торги открыты (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN markets.closed_at IS 'Торги закрыты (делистинг) (в TSV — секунды Unix, UTC)';

CREATE TABLE fee_schedule (
    valid_from         date NOT NULL,
    tier               text NOT NULL,
    min_volume_30d_rub numeric(14,2) NOT NULL,
    maker_pct          numeric(8,4) NOT NULL,
    taker_pct          numeric(8,4) NOT NULL
);
COMMENT ON TABLE fee_schedule IS 'Шкала комиссий: уровень — по объёму сделок за 30 суток в рублях на начало суток (E6); у маркетмейкеров — уровень mm по договору, maker отрицательный (доплата)';
COMMENT ON COLUMN fee_schedule.valid_from IS 'Действует с (по Москве)';
COMMENT ON COLUMN fee_schedule.tier IS 'Уровень: vip0, vip1, vip2, vip3, vip4, vip5, mm';
COMMENT ON COLUMN fee_schedule.min_volume_30d_rub IS 'Объём сделок за 30 суток, ₽, от (у mm — 0: по договору)';
COMMENT ON COLUMN fee_schedule.maker_pct IS 'Комиссия стоящей заявки, %';
COMMENT ON COLUMN fee_schedule.taker_pct IS 'Комиссия забирающей заявки, %';

CREATE TABLE limits (
    valid_from date NOT NULL,
    audience   text NOT NULL,
    kind       text NOT NULL,
    value      numeric(18,4) NOT NULL
);
COMMENT ON TABLE limits IS 'Правила площадки по датам: лимиты, сроки, пороги (E2–E9); правило — «на дату»';
COMMENT ON COLUMN limits.valid_from IS 'Действует с (по Москве)';
COMMENT ON COLUMN limits.audience IS 'Кому: all, l1, l2, non_qualified, qualified, new_users, old_users';
COMMENT ON COLUMN limits.kind IS 'Что: withdraw_day_rub, p2p_order_max_rub, buy_year_rub, test_required, liquid_only, fiat_review_rub, fiat_withdraw_fee_pct, fiat_withdraw_min_fee_rub, gtc_days, new_address_hold_hours, p2p_pay_minutes, fiat_rubles, rub_pairs';
COMMENT ON COLUMN limits.value IS 'Значение (у флагов — 1: включено, 0: выключено)';

CREATE TABLE withdraw_fees (
    asset      text NOT NULL,
    valid_from timestamptz NOT NULL,
    fee        numeric(28,8) NOT NULL,
    min_amount numeric(28,8) NOT NULL,
    congested  boolean NOT NULL
);
COMMENT ON TABLE withdraw_fees IS 'Комиссия вывода по активу с момента: обычная и при загрузке сети (×5)';
COMMENT ON COLUMN withdraw_fees.asset IS 'Актив';
COMMENT ON COLUMN withdraw_fees.valid_from IS 'Действует с (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN withdraw_fees.fee IS 'Комиссия вывода, в активе';
COMMENT ON COLUMN withdraw_fees.min_amount IS 'Минимальная сумма вывода, в активе';
COMMENT ON COLUMN withdraw_fees.congested IS 'Сеть загружена';

CREATE TABLE index_prices (
    at    timestamptz NOT NULL,
    asset text NOT NULL,
    usd   numeric(28,8) NOT NULL,
    rub   numeric(28,8) NOT NULL
);
COMMENT ON TABLE index_prices IS 'Индекс каждые 5 минут: «мировая» цена в долларах (синтетика) и в рублях — × курс USD банка «Драупнир» дня по Москве';
COMMENT ON COLUMN index_prices.at IS 'Момент (кратно 5 минутам) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN index_prices.asset IS 'Актив';
COMMENT ON COLUMN index_prices.usd IS 'Цена в долларах';
COMMENT ON COLUMN index_prices.rub IS 'Цена в рублях: usd × курс (fx_rates.rub_per_unit USD банка), округление до 8 знаков';

-- ======================================================================
-- Пользователи: учётки, проверки, реквизиты, история уровня комиссии, AML

CREATE TABLE users (
    id             bigint NOT NULL,
    kind           text NOT NULL,
    last_name      text,
    first_name     text,
    middle_name    text,
    org_name       text,
    sex            text,
    birth_date     date,
    city_id        bigint,
    registered_at  timestamptz NOT NULL,
    kyc_level      text NOT NULL,
    test_passed_at timestamptz,
    qualified_from date,
    blocked_at     timestamptz,
    block_reason   text
);
COMMENT ON TABLE users IS 'Учётки: люди (часть — клиенты «Драупнира», явной связи нет), P2P-мерчанты, маркетмейкеры и алгоритмы (партнёры площадки)';
COMMENT ON COLUMN users.id IS 'Пользователь';
COMMENT ON COLUMN users.kind IS 'Вид: person, merchant, market_maker, algo';
COMMENT ON COLUMN users.last_name IS 'Фамилия (у партнёров — пусто)';
COMMENT ON COLUMN users.first_name IS 'Имя';
COMMENT ON COLUMN users.middle_name IS 'Отчество';
COMMENT ON COLUMN users.org_name IS 'Название партнёра — у маркетмейкеров и алгоритмов';
COMMENT ON COLUMN users.sex IS 'Пол: m, f';
COMMENT ON COLUMN users.birth_date IS 'Дата рождения';
COMMENT ON COLUMN users.city_id IS 'Город «Мира» (cities.id wld-data-v1)';
COMMENT ON COLUMN users.registered_at IS 'Регистрация (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN users.kyc_level IS 'Ступень проверки на «сейчас»: none, l1 (документ и селфи), l2 (адрес и источник средств): none, l1, l2';
COMMENT ON COLUMN users.test_passed_at IS 'Тест неквалифицированного инвестора пройден (E7) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN users.qualified_from IS 'Квалифицированный инвестор с этого дня';
COMMENT ON COLUMN users.blocked_at IS 'Учётка заблокирована (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN users.block_reason IS 'Почему: aml, user_request';

CREATE TABLE kyc_checks (
    id           bigint NOT NULL,
    user_id      bigint NOT NULL,
    level        text NOT NULL,
    submitted_at timestamptz NOT NULL,
    decided_at   timestamptz,
    result       text NOT NULL,
    reason       text
);
COMMENT ON TABLE kyc_checks IS 'Проверки личности: L1 — документ и селфи, L2 — адрес и источник средств';
COMMENT ON COLUMN kyc_checks.id IS 'Проверка';
COMMENT ON COLUMN kyc_checks.user_id IS 'Пользователь';
COMMENT ON COLUMN kyc_checks.level IS 'Ступень: l1, l2';
COMMENT ON COLUMN kyc_checks.submitted_at IS 'Подана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN kyc_checks.decided_at IS 'Решена (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN kyc_checks.result IS 'Итог: approved, rejected, pending';
COMMENT ON COLUMN kyc_checks.reason IS 'Причина отказа: document_unreadable, selfie_mismatch, document_expired, data_mismatch, address_unconfirmed, source_of_funds';

CREATE TABLE bank_details (
    id           bigint NOT NULL,
    user_id      bigint NOT NULL,
    bank_name    text NOT NULL,
    currency     text NOT NULL,
    account_mask text NOT NULL,
    holder_name  text NOT NULL,
    added_at     timestamptz NOT NULL,
    removed_at   timestamptz
);
COMMENT ON TABLE bank_details IS 'Реквизиты пользователей для P2P и вывода рублей: банк, валюта счёта, маска счёта, имя держателя «Имя Ф.»; рубли — российские банки, доллары и евро — банки мира';
COMMENT ON COLUMN bank_details.id IS 'Реквизиты';
COMMENT ON COLUMN bank_details.user_id IS 'Пользователь';
COMMENT ON COLUMN bank_details.bank_name IS 'Банк: «Драупнир» или банк мира (banks.name bnk-data-v1), иначе — российский банк вне набора';
COMMENT ON COLUMN bank_details.currency IS 'Валюта счёта: RUB — российский банк, USD — банк мира в США, EUR — банк мира в еврозоне (banks.currency bnk-data-v1): RUB, USD, EUR';
COMMENT ON COLUMN bank_details.account_mask IS 'Номер счёта маской: видны последние четыре цифры';
COMMENT ON COLUMN bank_details.holder_name IS 'Держатель: имя и первая буква фамилии';
COMMENT ON COLUMN bank_details.added_at IS 'Добавлены (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN bank_details.removed_at IS 'Удалены (в TSV — секунды Unix, UTC)';

CREATE TABLE fee_tier_history (
    fee_tier_sk    bigint NOT NULL,
    user_id        bigint NOT NULL,
    tier           text NOT NULL,
    volume_30d_rub numeric(14,2) NOT NULL,
    valid_from     date NOT NULL,
    valid_to       date,
    is_current     boolean NOT NULL
);
COMMENT ON TABLE fee_tier_history IS 'История уровня комиссии (SCD2): уровень пользователя на сутки по Москве — по объёму его сделок за 30 предыдущих суток и шкале дня (E6), у маркетмейкеров — mm; версия — [valid_from, valid_to), первая — с суток регистрации, новая — когда уровень сменился';
COMMENT ON COLUMN fee_tier_history.fee_tier_sk IS 'Версия (суррогатный ключ): по порядку начала версии, затем пользователя';
COMMENT ON COLUMN fee_tier_history.user_id IS 'Пользователь';
COMMENT ON COLUMN fee_tier_history.tier IS 'Уровень (fee_schedule.tier): по нему комиссии сделок этих суток: vip0, vip1, vip2, vip3, vip4, vip5, mm';
COMMENT ON COLUMN fee_tier_history.volume_30d_rub IS 'Объём сделок за 30 суток до начала версии, ₽: сумма сделки × рублёвый индекс котируемого на точке не позже сделки, до копейки (E6)';
COMMENT ON COLUMN fee_tier_history.valid_from IS 'Действует с (сутки по Москве, включительно)';
COMMENT ON COLUMN fee_tier_history.valid_to IS 'Действует до (сутки по Москве, не включая); пусто — версия на «сейчас»';
COMMENT ON COLUMN fee_tier_history.is_current IS 'Версия на «сейчас»: valid_to пусто';

CREATE TABLE aml_alerts (
    id         bigint NOT NULL,
    rule       text NOT NULL,
    entity     text NOT NULL,
    entity_id  bigint NOT NULL,
    user_id    bigint NOT NULL,
    created_at timestamptz NOT NULL,
    decision   text NOT NULL,
    decided_at timestamptz
);
COMMENT ON TABLE aml_alerts IS 'Срабатывания правил AML площадки и решения по ним';
COMMENT ON COLUMN aml_alerts.id IS 'Срабатывание';
COMMENT ON COLUMN aml_alerts.rule IS 'Правило: large_fiat_deposit, near_threshold_series, risky_address, fast_in_out, p2p_many_counterparties, name_mismatch, matched_trading, volume_spike, shared_withdrawal_address';
COMMENT ON COLUMN aml_alerts.entity IS 'Чего касается: user, deposit, withdrawal, p2p_order, fiat_transfer, trade';
COMMENT ON COLUMN aml_alerts.entity_id IS 'id сущности в её таблице';
COMMENT ON COLUMN aml_alerts.user_id IS 'Пользователь';
COMMENT ON COLUMN aml_alerts.created_at IS 'Создано (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN aml_alerts.decision IS 'Решение: dismissed, escalated, blocked, pending';
COMMENT ON COLUMN aml_alerts.decided_at IS 'Когда решено (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Торги: заявки, сделки, стакан, свечи

CREATE TABLE orders (
    id           bigint NOT NULL,
    market_id    integer NOT NULL,
    seq          bigint NOT NULL,
    user_id      bigint NOT NULL,
    side         text NOT NULL,
    type         text NOT NULL,
    tif          text,
    price        numeric(28,8),
    qty          numeric(28,8),
    quote_amount numeric(28,8),
    created_at   timestamptz NOT NULL,
    created_ms   smallint NOT NULL,
    client_key   text NOT NULL,
    channel      text NOT NULL,
    status       text NOT NULL,
    filled_qty   numeric(28,8) NOT NULL,
    closed_at    timestamptz,
    closed_ms    smallint,
    closed_seq   bigint,
    reason       text
);
COMMENT ON TABLE orders IS 'Заявки спота: вход движка по seq пары, итог — исполнена, снята, отклонена, открыта на «сейчас» (правила E1–E7)';
COMMENT ON COLUMN orders.id IS 'Заявка — по моменту подачи';
COMMENT ON COLUMN orders.market_id IS 'Пара';
COMMENT ON COLUMN orders.seq IS 'Номер события движка пары: подача (снятия пользователем и по сроку — свои номера)';
COMMENT ON COLUMN orders.user_id IS 'Пользователь';
COMMENT ON COLUMN orders.side IS 'Сторона: buy, sell';
COMMENT ON COLUMN orders.type IS 'Тип: limit, market';
COMMENT ON COLUMN orders.tif IS 'Срок лимитной: gtc — до снятия (30 суток), ioc — исполнить сразу, fok — целиком или отказ, post_only — только стоять; у рыночной — пусто: gtc, ioc, fok, post_only';
COMMENT ON COLUMN orders.price IS 'Цена лимитной; у рыночной — пусто';
COMMENT ON COLUMN orders.qty IS 'Количество; у рыночной покупки на сумму — пусто';
COMMENT ON COLUMN orders.quote_amount IS 'Сумма — у рыночной покупки на сумму';
COMMENT ON COLUMN orders.created_at IS 'Подана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN orders.created_ms IS 'Миллисекунды подачи';
COMMENT ON COLUMN orders.client_key IS 'Ключ клиента (уникален у пользователя в пределах суток)';
COMMENT ON COLUMN orders.channel IS 'Канал: app, web, api';
COMMENT ON COLUMN orders.status IS 'Итог: filled, cancelled, expired, rejected, open';
COMMENT ON COLUMN orders.filled_qty IS 'Исполнено (= Σ сделок заявки)';
COMMENT ON COLUMN orders.closed_at IS 'Закрыта (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN orders.closed_ms IS 'Миллисекунды закрытия';
COMMENT ON COLUMN orders.closed_seq IS 'Событие движка пары, закрывшее заявку';
COMMENT ON COLUMN orders.reason IS 'Причина отказа или снятия: market_closed, duplicate_key, tick_size, lot_size, min_notional, test_required, not_allowed, limit_year, insufficient_funds, post_only, fok_unfilled, user, self_trade, ioc_remainder, price_band, no_liquidity, expired, delisting';

CREATE TABLE trades (
    id             bigint NOT NULL,
    market_id      integer NOT NULL,
    seq            bigint NOT NULL,
    at             timestamptz NOT NULL,
    at_ms          smallint NOT NULL,
    price          numeric(28,8) NOT NULL,
    qty            numeric(28,8) NOT NULL,
    quote_amount   numeric(28,8) NOT NULL,
    taker_side     text NOT NULL,
    maker_order_id bigint NOT NULL,
    taker_order_id bigint NOT NULL,
    buyer_fee      numeric(28,8) NOT NULL,
    seller_fee     numeric(28,8) NOT NULL
);
COMMENT ON TABLE trades IS 'Сделки: цена стоящей заявки (maker), комиссии — в получаемом активе (E1, E6)';
COMMENT ON COLUMN trades.id IS 'Сделка — по моменту';
COMMENT ON COLUMN trades.market_id IS 'Пара';
COMMENT ON COLUMN trades.seq IS 'Номер сделки в паре';
COMMENT ON COLUMN trades.at IS 'Момент (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN trades.at_ms IS 'Миллисекунды';
COMMENT ON COLUMN trades.price IS 'Цена';
COMMENT ON COLUMN trades.qty IS 'Количество базового актива';
COMMENT ON COLUMN trades.quote_amount IS 'Сумма = цена × количество, в котируемом активе';
COMMENT ON COLUMN trades.taker_side IS 'Сторона забирающей заявки: buy, sell';
COMMENT ON COLUMN trades.maker_order_id IS 'Стоящая заявка';
COMMENT ON COLUMN trades.taker_order_id IS 'Забирающая заявка';
COMMENT ON COLUMN trades.buyer_fee IS 'Комиссия покупателя, в базовом активе (минус — доплата маркетмейкеру)';
COMMENT ON COLUMN trades.seller_fee IS 'Комиссия продавца, в котируемом активе (минус — доплата маркетмейкеру)';

CREATE TABLE book_snapshots (
    at        timestamptz NOT NULL,
    market_id integer NOT NULL,
    side      text NOT NULL,
    level     smallint NOT NULL,
    price     numeric(28,8) NOT NULL,
    qty       numeric(28,8) NOT NULL,
    orders    integer NOT NULL
);
COMMENT ON TABLE book_snapshots IS 'Стакан каждый час: десять лучших уровней каждой стороны — состояние до событий этого момента';
COMMENT ON COLUMN book_snapshots.at IS 'Момент снимка (начало часа) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN book_snapshots.market_id IS 'Пара';
COMMENT ON COLUMN book_snapshots.side IS 'Сторона: bid, ask';
COMMENT ON COLUMN book_snapshots.level IS 'Уровень, 1 — лучший';
COMMENT ON COLUMN book_snapshots.price IS 'Цена уровня';
COMMENT ON COLUMN book_snapshots.qty IS 'Остаток заявок уровня';
COMMENT ON COLUMN book_snapshots.orders IS 'Заявок на уровне';

CREATE TABLE candles (
    market_id    integer NOT NULL,
    hour         timestamptz NOT NULL,
    open         numeric(28,8) NOT NULL,
    high         numeric(28,8) NOT NULL,
    low          numeric(28,8) NOT NULL,
    close        numeric(28,8) NOT NULL,
    volume       numeric(28,8) NOT NULL,
    quote_volume numeric(28,8) NOT NULL,
    trades       integer NOT NULL
);
COMMENT ON TABLE candles IS 'Часовые свечи — агрегат сделок часа (часы без сделок — без свечи)';
COMMENT ON COLUMN candles.market_id IS 'Пара';
COMMENT ON COLUMN candles.hour IS 'Начало часа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN candles.open IS 'Цена первой сделки';
COMMENT ON COLUMN candles.high IS 'Наибольшая цена';
COMMENT ON COLUMN candles.low IS 'Наименьшая цена';
COMMENT ON COLUMN candles.close IS 'Цена последней сделки';
COMMENT ON COLUMN candles.volume IS 'Объём в базовом активе';
COMMENT ON COLUMN candles.quote_volume IS 'Объём в котируемом активе';
COMMENT ON COLUMN candles.trades IS 'Сделок';

-- ======================================================================
-- P2P и рубли: объявления, сделки, пополнения и выводы рублей

CREATE TABLE p2p_ads (
    id             bigint NOT NULL,
    merchant_id    bigint NOT NULL,
    side           text NOT NULL,
    asset          text NOT NULL,
    fiat           text NOT NULL,
    price_kind     text NOT NULL,
    price          numeric(14,2),
    premium_pct    numeric(6,2),
    min_amount     numeric(14,2) NOT NULL,
    max_amount     numeric(14,2) NOT NULL,
    bank_detail_id bigint NOT NULL,
    active_from    timestamptz NOT NULL,
    active_to      timestamptz
);
COMMENT ON TABLE p2p_ads IS 'Объявления P2P-мерчантов: продать или купить монету (USDT, BTC, ETH) за рубли, доллары или евро — по фиксированной цене или с наценкой к индексу; реквизиты — одни на объявление, в его валюте; пар монета/монета нет';
COMMENT ON COLUMN p2p_ads.id IS 'Объявление';
COMMENT ON COLUMN p2p_ads.merchant_id IS 'Мерчант';
COMMENT ON COLUMN p2p_ads.side IS 'sell — мерчант продаёт монету, buy — покупает: sell, buy';
COMMENT ON COLUMN p2p_ads.asset IS 'Монета: USDT, BTC или ETH';
COMMENT ON COLUMN p2p_ads.fiat IS 'Валюта оплаты: RUB — основная, USD и EUR — небольшая доля: RUB, USD, EUR';
COMMENT ON COLUMN p2p_ads.price_kind IS 'Цена: fixed, floating';
COMMENT ON COLUMN p2p_ads.price IS 'Цена за монету в валюте оплаты — у фиксированной';
COMMENT ON COLUMN p2p_ads.premium_pct IS 'Наценка к индексу, % — у плавающей: рубли — к index_prices.rub, доллары — к index_prices.usd, евро — к index_prices.rub ÷ курс EUR банка дня по Москве';
COMMENT ON COLUMN p2p_ads.min_amount IS 'Сделка от, в валюте оплаты';
COMMENT ON COLUMN p2p_ads.max_amount IS 'Сделка до, в валюте оплаты';
COMMENT ON COLUMN p2p_ads.bank_detail_id IS 'Реквизиты мерчанта в валюте оплаты';
COMMENT ON COLUMN p2p_ads.active_from IS 'Действует с (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN p2p_ads.active_to IS 'Действует до (в TSV — секунды Unix, UTC)';

CREATE TABLE p2p_orders (
    id                bigint NOT NULL,
    ad_id             bigint NOT NULL,
    merchant_id       bigint NOT NULL,
    taker_id          bigint NOT NULL,
    taker_side        text NOT NULL,
    asset             text NOT NULL,
    fiat              text NOT NULL,
    qty               numeric(28,8) NOT NULL,
    price             numeric(14,2) NOT NULL,
    amount            numeric(14,2) NOT NULL,
    amount_rub        numeric(14,2) NOT NULL,
    buyer_detail_id   bigint NOT NULL,
    seller_detail_id  bigint NOT NULL,
    created_at        timestamptz NOT NULL,
    paid_at           timestamptz,
    released_at       timestamptz,
    cancelled_at      timestamptz,
    cancel_reason     text,
    dispute_opened_at timestamptz,
    dispute_result    text,
    status            text NOT NULL
);
COMMENT ON TABLE p2p_orders IS 'Сделки P2P: монета продавца — в эскроу при создании, деньги — переводом вне площадки на реквизиты продавца монеты (рубли — российский банк; доллары — банк США, ACH; евро — банк еврозоны, SEPA Instant; у клиентов «Драупнира» — перевод банка, ровно по сумме и моменту), выпуск или возврат — ровно одно (E9)';
COMMENT ON COLUMN p2p_orders.id IS 'Сделка';
COMMENT ON COLUMN p2p_orders.ad_id IS 'Объявление';
COMMENT ON COLUMN p2p_orders.merchant_id IS 'Мерчант';
COMMENT ON COLUMN p2p_orders.taker_id IS 'Откликнувшийся';
COMMENT ON COLUMN p2p_orders.taker_side IS 'buy — откликнувшийся покупает монету, sell — продаёт: buy, sell';
COMMENT ON COLUMN p2p_orders.asset IS 'Монета: USDT, BTC или ETH';
COMMENT ON COLUMN p2p_orders.fiat IS 'Валюта оплаты — как у объявления: RUB, USD, EUR';
COMMENT ON COLUMN p2p_orders.qty IS 'Количество монеты';
COMMENT ON COLUMN p2p_orders.price IS 'Цена за монету в валюте оплаты';
COMMENT ON COLUMN p2p_orders.amount IS 'Сумма в валюте оплаты: кол-во × цена, округление до копейки или цента (половина — вверх)';
COMMENT ON COLUMN p2p_orders.amount_rub IS 'Рублёвый эквивалент — по нему лимит E7 и предел сделки: у рублей — сумма, у долларов и евро — сумма × курс банка дня создания по Москве (fx_rates bnk-data-v1), до копейки';
COMMENT ON COLUMN p2p_orders.buyer_detail_id IS 'Реквизиты покупателя монеты — с них платит, в валюте оплаты';
COMMENT ON COLUMN p2p_orders.seller_detail_id IS 'Реквизиты продавца монеты — на них получает, в валюте оплаты';
COMMENT ON COLUMN p2p_orders.created_at IS 'Создана; монета продавца — в эскроу (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN p2p_orders.paid_at IS 'Покупатель отметил оплату — момент перевода рублей (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN p2p_orders.released_at IS 'Монета выпущена покупателю (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN p2p_orders.cancelled_at IS 'Отменена, монета вернулась продавцу (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN p2p_orders.cancel_reason IS 'Почему отменена: buyer_cancelled, payment_timeout, dispute_refund';
COMMENT ON COLUMN p2p_orders.dispute_opened_at IS 'Открыт спор (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN p2p_orders.dispute_result IS 'Решение поддержки: released, refunded';
COMMENT ON COLUMN p2p_orders.status IS 'Итог: released, cancelled, pending';

CREATE TABLE fiat_transfers (
    id             bigint NOT NULL,
    user_id        bigint NOT NULL,
    direction      text NOT NULL,
    rail           text NOT NULL,
    amount         numeric(14,2) NOT NULL,
    fee            numeric(14,2) NOT NULL,
    bank_detail_id bigint NOT NULL,
    created_at     timestamptz NOT NULL,
    completed_at   timestamptz,
    status         text NOT NULL,
    reason         text
);
COMMENT ON TABLE fiat_transfers IS 'Рубли напрямую — с 01.12.2026: пополнения и выводы по СБП и по реквизитам из банков вне набора';
COMMENT ON COLUMN fiat_transfers.id IS 'Перевод';
COMMENT ON COLUMN fiat_transfers.user_id IS 'Пользователь';
COMMENT ON COLUMN fiat_transfers.direction IS 'Пополнение или вывод: deposit, withdrawal';
COMMENT ON COLUMN fiat_transfers.rail IS 'Как: sbp — круглосуточно, bank_transfer — по реквизитам, рабочие дни: sbp, bank_transfer';
COMMENT ON COLUMN fiat_transfers.amount IS 'Сумма, ₽';
COMMENT ON COLUMN fiat_transfers.fee IS 'Комиссия площадки, ₽';
COMMENT ON COLUMN fiat_transfers.bank_detail_id IS 'Реквизиты пользователя';
COMMENT ON COLUMN fiat_transfers.created_at IS 'Создан (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fiat_transfers.completed_at IS 'Исполнен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN fiat_transfers.status IS 'Итог: completed, rejected, pending';
COMMENT ON COLUMN fiat_transfers.reason IS 'Причина отказа: review_rejected, name_mismatch, limit_day';

-- ======================================================================
-- Сеть и кошельки: блоки, адреса, депозиты, выводы, хранение

CREATE TABLE blocks (
    id        bigint NOT NULL,
    height    bigint NOT NULL,
    hash      text NOT NULL,
    parent_id bigint,
    mined_at  timestamptz NOT NULL,
    tx_count  integer NOT NULL,
    is_main   boolean NOT NULL
);
COMMENT ON TABLE blocks IS 'Блоки биткоина: основная цепь и сироты (гонка узлов); хеш — заведомо не настоящий';
COMMENT ON COLUMN blocks.id IS 'Блок — по моменту';
COMMENT ON COLUMN blocks.height IS 'Высота';
COMMENT ON COLUMN blocks.hash IS 'Хеш блока (0000hammerhall…)';
COMMENT ON COLUMN blocks.parent_id IS 'Родитель; у первого блока окна — пусто';
COMMENT ON COLUMN blocks.mined_at IS 'Найден (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN blocks.tx_count IS 'Транзакций';
COMMENT ON COLUMN blocks.is_main IS 'В основной цепи (иначе — сирота)';

CREATE TABLE block_seen (
    block_id bigint NOT NULL,
    node     text NOT NULL,
    city_id  bigint NOT NULL,
    seen_at  timestamptz NOT NULL,
    seen_ms  smallint NOT NULL
);
COMMENT ON TABLE block_seen IS 'Когда узел биржи увидел блок: четыре узла в городах «Мира», задержка 0,2–8 с';
COMMENT ON COLUMN block_seen.block_id IS 'Блок';
COMMENT ON COLUMN block_seen.node IS 'Узел биржи: msk, spb, ekb, nsk';
COMMENT ON COLUMN block_seen.city_id IS 'Город узла (cities.id wld-data-v1)';
COMMENT ON COLUMN block_seen.seen_at IS 'Увидел (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN block_seen.seen_ms IS 'Миллисекунды';

CREATE TABLE addresses (
    id         bigint NOT NULL,
    chain      text NOT NULL,
    address    text NOT NULL,
    owner      text NOT NULL,
    user_id    bigint,
    risk_label text,
    created_at timestamptz NOT NULL
);
COMMENT ON TABLE addresses IS 'Адреса: депозитные пользователей, горячие и холодные биржи, внешние; формат — заведомо не настоящий (hammerhall внутри)';
COMMENT ON COLUMN addresses.id IS 'Адрес';
COMMENT ON COLUMN addresses.chain IS 'Сеть';
COMMENT ON COLUMN addresses.address IS 'Адрес';
COMMENT ON COLUMN addresses.owner IS 'Чей: user_deposit, hot, cold, external, treasury';
COMMENT ON COLUMN addresses.user_id IS 'Пользователь — у депозитного адреса';
COMMENT ON COLUMN addresses.risk_label IS 'Метка риска внешнего адреса: mixer, fraud_reported, high_risk_service';
COMMENT ON COLUMN addresses.created_at IS 'Появился в учёте биржи (в TSV — секунды Unix, UTC)';

CREATE TABLE deposits (
    id                bigint NOT NULL,
    user_id           bigint NOT NULL,
    asset             text NOT NULL,
    address_id        bigint NOT NULL,
    from_address_id   bigint NOT NULL,
    amount            numeric(28,8) NOT NULL,
    txid              text NOT NULL,
    height            bigint,
    block_id          bigint,
    orphaned_block_id bigint,
    seen_at           timestamptz NOT NULL,
    confirmed_at      timestamptz,
    credited_at       timestamptz,
    status            text NOT NULL
);
COMMENT ON TABLE deposits IS 'Депозиты монет: зачисление после N подтверждений в основной цепи (E8)';
COMMENT ON COLUMN deposits.id IS 'Депозит — по моменту, когда биржа увидела транзакцию';
COMMENT ON COLUMN deposits.user_id IS 'Пользователь';
COMMENT ON COLUMN deposits.asset IS 'Актив';
COMMENT ON COLUMN deposits.address_id IS 'Депозитный адрес';
COMMENT ON COLUMN deposits.from_address_id IS 'Откуда';
COMMENT ON COLUMN deposits.amount IS 'Сумма';
COMMENT ON COLUMN deposits.txid IS 'Хеш транзакции (не настоящий)';
COMMENT ON COLUMN deposits.height IS 'Высота блока транзакции';
COMMENT ON COLUMN deposits.block_id IS 'Блок биткоина с транзакцией';
COMMENT ON COLUMN deposits.orphaned_block_id IS 'Блок-сирота, где транзакция была раньше';
COMMENT ON COLUMN deposits.seen_at IS 'Увидена биржей (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN deposits.confirmed_at IS 'Набрала N подтверждений (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN deposits.credited_at IS 'Зачислена (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN deposits.status IS 'Итог: credited, pending';

CREATE TABLE withdrawals (
    id            bigint NOT NULL,
    user_id       bigint NOT NULL,
    asset         text NOT NULL,
    to_address_id bigint NOT NULL,
    amount        numeric(28,8) NOT NULL,
    fee           numeric(28,8) NOT NULL,
    network_fee   numeric(28,8),
    requested_at  timestamptz NOT NULL,
    decided_at    timestamptz,
    sent_at       timestamptz,
    txid          text,
    height        bigint,
    block_id      bigint,
    confirmed_at  timestamptz,
    status        text NOT NULL,
    reason        text
);
COMMENT ON TABLE withdrawals IS 'Выводы монет: заявка, одобрение, отправка, подтверждение; на новый адрес — не раньше чем через 24 ч (E8)';
COMMENT ON COLUMN withdrawals.id IS 'Вывод — по моменту заявки';
COMMENT ON COLUMN withdrawals.user_id IS 'Пользователь';
COMMENT ON COLUMN withdrawals.asset IS 'Актив';
COMMENT ON COLUMN withdrawals.to_address_id IS 'Куда';
COMMENT ON COLUMN withdrawals.amount IS 'Сумма к получению';
COMMENT ON COLUMN withdrawals.fee IS 'Комиссия вывода (withdraw_fees на момент заявки)';
COMMENT ON COLUMN withdrawals.network_fee IS 'Комиссия сети, которую заплатила биржа';
COMMENT ON COLUMN withdrawals.requested_at IS 'Заявка (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN withdrawals.decided_at IS 'Решение: одобрен (у отклонённых — отклонён, у отменённых — отменён) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN withdrawals.sent_at IS 'Отправлен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN withdrawals.txid IS 'Хеш транзакции (не настоящий)';
COMMENT ON COLUMN withdrawals.height IS 'Высота блока';
COMMENT ON COLUMN withdrawals.block_id IS 'Блок биткоина';
COMMENT ON COLUMN withdrawals.confirmed_at IS 'Подтверждён (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN withdrawals.status IS 'Итог: completed, rejected, cancelled, pending';
COMMENT ON COLUMN withdrawals.reason IS 'Причина отказа или отмены: limit_day, aml_review, user_cancelled';

CREATE TABLE custody_moves (
    id              bigint NOT NULL,
    chain           text NOT NULL,
    asset           text NOT NULL,
    kind            text NOT NULL,
    from_address_id bigint NOT NULL,
    to_address_id   bigint NOT NULL,
    amount          numeric(28,8) NOT NULL,
    network_fee     numeric(28,8) NOT NULL,
    txid            text NOT NULL,
    sent_at         timestamptz NOT NULL,
    confirmed_at    timestamptz NOT NULL
);
COMMENT ON TABLE custody_moves IS 'Хранение: сбор с депозитных адресов в горячий кошелёк, горячий ↔ холодный, собственные средства площадки';
COMMENT ON COLUMN custody_moves.id IS 'Движение';
COMMENT ON COLUMN custody_moves.chain IS 'Сеть';
COMMENT ON COLUMN custody_moves.asset IS 'Актив';
COMMENT ON COLUMN custody_moves.kind IS 'Что: sweep, hot_to_cold, cold_to_hot, treasury';
COMMENT ON COLUMN custody_moves.from_address_id IS 'Откуда';
COMMENT ON COLUMN custody_moves.to_address_id IS 'Куда';
COMMENT ON COLUMN custody_moves.amount IS 'Сумма';
COMMENT ON COLUMN custody_moves.network_fee IS 'Комиссия сети';
COMMENT ON COLUMN custody_moves.txid IS 'Хеш транзакции (не настоящий)';
COMMENT ON COLUMN custody_moves.sent_at IS 'Отправлено (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN custody_moves.confirmed_at IS 'Подтверждено (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Учёт: проводки и резервы

CREATE TABLE ledger_entries (
    id               bigint NOT NULL,
    user_id          bigint NOT NULL,
    asset            text NOT NULL,
    at               timestamptz NOT NULL,
    amount           numeric(28,8) NOT NULL,
    balance_after    numeric(28,8) NOT NULL,
    kind             text NOT NULL,
    trades           integer,
    deposit_id       bigint,
    withdrawal_id    bigint,
    p2p_order_id     bigint,
    fiat_transfer_id bigint
);
COMMENT ON TABLE ledger_entries IS 'Проводки: каждое движение остатка пользователя по активу; сделки — итогом за сутки (по Москве) или до ближайшего другого движения';
COMMENT ON COLUMN ledger_entries.id IS 'Проводка';
COMMENT ON COLUMN ledger_entries.user_id IS 'Пользователь';
COMMENT ON COLUMN ledger_entries.asset IS 'Актив';
COMMENT ON COLUMN ledger_entries.at IS 'Момент (у сделок — последней сделки итога) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN ledger_entries.amount IS 'Сумма: приход — плюс, расход — минус';
COMMENT ON COLUMN ledger_entries.balance_after IS 'Остаток после проводки (нарастающая сумма по пользователю и активу, по id)';
COMMENT ON COLUMN ledger_entries.kind IS 'Что за движение: deposit, correction, withdrawal, withdrawal_fee, trade, p2p_buy, p2p_sell, fiat_deposit, fiat_withdrawal, fiat_fee';
COMMENT ON COLUMN ledger_entries.trades IS 'Сделок в итоге — у вида trade';
COMMENT ON COLUMN ledger_entries.deposit_id IS 'Депозит';
COMMENT ON COLUMN ledger_entries.withdrawal_id IS 'Вывод';
COMMENT ON COLUMN ledger_entries.p2p_order_id IS 'Сделка P2P';
COMMENT ON COLUMN ledger_entries.fiat_transfer_id IS 'Перевод рублей';

CREATE TABLE reserves_daily (
    day             date NOT NULL,
    asset           text NOT NULL,
    liabilities     numeric(28,8) NOT NULL,
    deposit_wallets numeric(28,8) NOT NULL,
    hot             numeric(28,8) NOT NULL,
    cold            numeric(28,8) NOT NULL,
    in_transit      numeric(28,8) NOT NULL
);
COMMENT ON TABLE reserves_daily IS 'Резервы на конец суток (по Москве): обязательства перед пользователями и средства площадки по местам хранения';
COMMENT ON COLUMN reserves_daily.day IS 'День';
COMMENT ON COLUMN reserves_daily.asset IS 'Актив';
COMMENT ON COLUMN reserves_daily.liabilities IS 'Σ остатков пользователей';
COMMENT ON COLUMN reserves_daily.deposit_wallets IS 'На депозитных адресах (ещё не собрано)';
COMMENT ON COLUMN reserves_daily.hot IS 'Горячий кошелёк (у рубля — расчётный счёт)';
COMMENT ON COLUMN reserves_daily.cold IS 'Холодный кошелёк';
COMMENT ON COLUMN reserves_daily.in_transit IS 'В пути: отправленные и не подтверждённые';

-- ======================================================================
-- Ответы узлов сети

CREATE TABLE chain_payloads (
    id            bigint NOT NULL,
    deposit_id    bigint,
    withdrawal_id bigint,
    chain         text NOT NULL,
    txid          text NOT NULL,
    method        text NOT NULL,
    called_at     timestamptz NOT NULL,
    called_ms     smallint NOT NULL,
    latency_ms    integer NOT NULL,
    confirmations integer NOT NULL,
    block_height  bigint,
    block_hash    text,
    request       jsonb NOT NULL,
    response      jsonb NOT NULL
);
COMMENT ON TABLE chain_payloads IS 'Запросы наблюдателя биржи к своим узлам о транзакциях депозитов и выводов и ответы — как ушли и пришли (JSON): подтверждения, блок, выпавший блок';
COMMENT ON COLUMN chain_payloads.id IS 'Запрос — по моменту';
COMMENT ON COLUMN chain_payloads.deposit_id IS 'Депозит — если запрос о нём';
COMMENT ON COLUMN chain_payloads.withdrawal_id IS 'Вывод — если запрос о нём';
COMMENT ON COLUMN chain_payloads.chain IS 'Сеть узла';
COMMENT ON COLUMN chain_payloads.txid IS 'Транзакция (как в deposits.txid, withdrawals.txid) — не настоящая';
COMMENT ON COLUMN chain_payloads.method IS 'Метод: gettransaction (узел биткоина, JSON-RPC 1.0) или eth_getTransactionReceipt пачкой с eth_blockNumber (узел эфира, JSON-RPC 2.0): gettransaction, eth_getTransactionReceipt';
COMMENT ON COLUMN chain_payloads.called_at IS 'Запрос отправлен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN chain_payloads.called_ms IS 'Миллисекунды запроса (0–999)';
COMMENT ON COLUMN chain_payloads.latency_ms IS 'Время ответа, мс';
COMMENT ON COLUMN chain_payloads.confirmations IS 'Подтверждений в ответе: у эфира — eth_blockNumber − blockNumber + 1; 0 — транзакция ещё не в блоке';
COMMENT ON COLUMN chain_payloads.block_height IS 'Высота блока транзакции в ответе; NULL — не в блоке';
COMMENT ON COLUMN chain_payloads.block_hash IS 'Хеш блока в ответе (у биткоина — blocks.hash, в том числе сироты); NULL — не в блоке';
COMMENT ON COLUMN chain_payloads.request IS 'Тело запроса (JSON)';
COMMENT ON COLUMN chain_payloads.response IS 'Тело ответа (JSON)';
