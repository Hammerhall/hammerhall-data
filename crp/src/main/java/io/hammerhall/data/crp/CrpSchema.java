package io.hammerhall.data.crp;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Схема выпуска {@code crp-data-v1}: 28 таблиц в семи группах. */
public final class CrpSchema {
    public static final String VERSION = "crp-data-v1";

    public static final String WORLD = "world";
    public static final String USERS = "users";
    public static final String TRADING = "trading";
    public static final String P2P = "p2p";
    public static final String CHAIN = "chain";
    public static final String LEDGER = "ledger";

    /** Причины отказа и снятия заявки (E2–E7). */
    public static final String[] ORDER_REASONS = {"market_closed", "duplicate_key", "tick_size", "lot_size", "min_notional",
            "test_required", "not_allowed", "limit_year", "insufficient_funds", "post_only", "fok_unfilled", "user",
            "self_trade", "ioc_remainder", "price_band", "no_liquidity", "expired", "delisting"};

    /** Виды проводок. */
    public static final String[] LEDGER_KINDS = {"deposit", "correction", "withdrawal", "withdrawal_fee", "trade", "p2p_buy",
            "p2p_sell", "fiat_deposit", "fiat_withdrawal", "fiat_fee"};

    public static final String[] AML_RULES = {"large_fiat_deposit", "near_threshold_series", "risky_address", "fast_in_out",
            "p2p_many_counterparties", "name_mismatch", "matched_trading", "volume_spike", "shared_withdrawal_address"};

    private CrpSchema() {
    }

    private static Table dec(Table t, String col, String desc) {
        return t.col(col, DECIMAL, desc).scale(28, 8);
    }

    public static Schema build() {
        Schema s = new Schema("crp", VERSION);
        s.group(WORLD, "Биржа и мир: активы, сети, пары, комиссии, лимиты, индекс", true);
        s.group(USERS, "Пользователи: учётки, проверки, реквизиты, история уровня комиссии, AML");
        s.group(TRADING, "Торги: заявки, сделки, стакан, свечи");
        s.group(P2P, "P2P и рубли: объявления, сделки, пополнения и выводы рублей");
        s.group(CHAIN, "Сеть и кошельки: блоки, адреса, депозиты, выводы, хранение");
        s.group(LEDGER, "Учёт: проводки и резервы");
        world(s);
        users(s);
        trading(s);
        p2p(s);
        chain(s);
        ledger(s);
        io.hammerhall.data.crp.changes.ChangesTables.define(s);
        return s;
    }

    private static void world(Schema s) {
        s.add(Table.of("chains", WORLD, "Сети: биткоин (PoW, таблица блоков) и эфир (PoS, высота — по расписанию слотов); "
                        + "адреса и хеши в наборе заведомо не настоящие")
                .title("Сети").rows("2")
                .col("code", TEXT, "Сеть: bitcoin, ethereum")
                .col("name", TEXT, "Название")
                .col("consensus", TEXT, "Консенсус").values("pow", "pos")
                .col("block_seconds", INT, "Цель блока (PoW) или длина слота (PoS), секунд")
                .col("confirmations", SMALLINT, "Подтверждений для зачисления депозита (E8)")
                .col("first_height", BIGINT, "Высота первого блока окна (у PoS — слот на first_block_at)")
                .col("first_block_at", MOMENT, "Момент первого блока окна (у PoS — начало расписания слотов)")
                .col("address_format", TEXT, "Формат адреса набора: внутри — hammerhall (не настоящий адрес)")
                .pk("code").orderBy("code"));
        s.add(Table.of("assets", WORLD, "Активы: рубль и восемь монет — настоящие тикеры и названия, значения (цены, сети, "
                        + "адреса) выдуманные")
                .title("Активы").rows("9")
                .col("code", TEXT, "Тикер: RUB, BTC, ETH, USDT, …")
                .col("name", TEXT, "Название")
                .col("name_ru", TEXT, "Название по-русски")
                .col("kind", TEXT, "Вид").values("fiat", "coin", "stablecoin", "token")
                .col("chain", TEXT, "Сеть монеты; у рубля — пусто").nullable().ref("chains")
                .col("scale", SMALLINT, "Знаков после точки в учёте биржи")
                .col("listed_at", MOMENT, "Допущен к торгам")
                .col("delist_announced_at", MOMENT, "Объявлено о снятии с торгов").nullable()
                .col("delisted_at", MOMENT, "Снят с торгов: пары закрыты, вывод открыт").nullable()
                .col("liquid_from", DATE, "В перечне ликвидных (неквалифицированным можно покупать) с этого дня").nullable()
                .pk("code").orderBy("code"));
        Table m = Table.of("markets", WORLD, "Пары: шаг цены, лот, минимальная сумма; шаг × лот — не мельче единицы котируемого "
                        + "актива, сумма сделки = цена × кол-во точно")
                .title("Пары").rows("12")
                .col("id", INT, "Пара")
                .col("symbol", TEXT, "Пара: БАЗОВЫЙ/КОТИРУЕМЫЙ")
                .col("base", TEXT, "Базовый актив (что покупают)").ref("assets")
                .col("quote", TEXT, "Котируемый актив (чем платят)").ref("assets");
        dec(m, "tick_size", "Шаг цены (E4)");
        dec(m, "lot_size", "Лот — шаг количества (E4)");
        dec(m, "min_notional", "Минимальная сумма заявки в котируемом активе (E4)");
        m.col("price_band_pct", DECIMAL, "Защита цены рыночной заявки, % от последней сделки (E2)").scale(6, 2);
        dec(m, "open_price", "Цена отсчёта до первой сделки (защита рыночной заявки)");
        m.col("opened_at", MOMENT, "Торги открыты")
                .col("closed_at", MOMENT, "Торги закрыты (делистинг)").nullable()
                .pk("id").unique("symbol").orderBy("id");
        s.add(m);
        s.add(Table.of("fee_schedule", WORLD, "Шкала комиссий: уровень — по объёму сделок за 30 суток в рублях на начало "
                        + "суток (E6); у маркетмейкеров — уровень mm по договору, maker отрицательный (доплата)")
                .title("Комиссии").rows("14")
                .col("valid_from", DATE, "Действует с (по Москве)")
                .col("tier", TEXT, "Уровень").values("vip0", "vip1", "vip2", "vip3", "vip4", "vip5", "mm")
                .col("min_volume_30d_rub", MONEY, "Объём сделок за 30 суток, ₽, от (у mm — 0: по договору)")
                .col("maker_pct", DECIMAL, "Комиссия стоящей заявки, %").scale(8, 4)
                .col("taker_pct", DECIMAL, "Комиссия забирающей заявки, %").scale(8, 4)
                .pk("valid_from", "tier").orderBy("valid_from", "tier"));
        s.add(Table.of("limits", WORLD, "Правила площадки по датам: лимиты, сроки, пороги (E2–E9); правило — «на дату»")
                .title("Лимиты и правила").rows("≈ 30")
                .col("valid_from", DATE, "Действует с (по Москве)")
                .col("audience", TEXT, "Кому").values("all", "l1", "l2", "non_qualified", "qualified", "new_users", "old_users")
                .col("kind", TEXT, "Что").values("withdraw_day_rub", "p2p_order_max_rub", "buy_year_rub", "test_required",
                        "liquid_only", "fiat_review_rub", "fiat_withdraw_fee_pct", "fiat_withdraw_min_fee_rub", "gtc_days",
                        "new_address_hold_hours", "p2p_pay_minutes", "fiat_rubles", "rub_pairs")
                .col("value", DECIMAL, "Значение (у флагов — 1: включено, 0: выключено)").scale(18, 4)
                .pk("valid_from", "audience", "kind").orderBy("valid_from", "audience", "kind"));
        Table w = Table.of("withdraw_fees", WORLD, "Комиссия вывода по активу с момента: обычная и при загрузке сети (×5)")
                .title("Комиссии вывода").rows("≈ 1,5 тыс.")
                .col("asset", TEXT, "Актив").ref("assets")
                .col("valid_from", MOMENT, "Действует с");
        dec(w, "fee", "Комиссия вывода, в активе");
        dec(w, "min_amount", "Минимальная сумма вывода, в активе");
        w.col("congested", BOOL, "Сеть загружена").pk("asset", "valid_from").orderBy("valid_from", "asset");
        s.add(w);
        Table ix = Table.of("index_prices", WORLD, "Индекс каждые 5 минут: «мировая» цена в долларах (синтетика) и в рублях — "
                        + "× курс USD банка «Драупнир» дня по Москве")
                .title("Индекс").rows("≈ 1,6 млн во всех профилях")
                .col("at", MOMENT, "Момент (кратно 5 минутам)")
                .col("asset", TEXT, "Актив").ref("assets");
        dec(ix, "usd", "Цена в долларах");
        dec(ix, "rub", "Цена в рублях: usd × курс (fx_rates.rub_per_unit USD банка), округление до 8 знаков");
        ix.pk("at", "asset").orderBy("at", "asset");
        s.add(ix);
    }

    private static void users(Schema s) {
        s.add(Table.of("users", USERS, "Учётки: люди (часть — клиенты «Драупнира», явной связи нет), P2P-мерчанты, "
                        + "маркетмейкеры и алгоритмы (партнёры площадки)")
                .title("Пользователи").rows("≈ 225 тыс.")
                .col("id", BIGINT, "Пользователь")
                .col("kind", TEXT, "Вид").values("person", "merchant", "market_maker", "algo")
                .col("last_name", TEXT, "Фамилия (у партнёров — пусто)").nullable()
                .col("first_name", TEXT, "Имя").nullable()
                .col("middle_name", TEXT, "Отчество").nullable()
                .col("org_name", TEXT, "Название партнёра — у маркетмейкеров и алгоритмов").nullable()
                .col("sex", TEXT, "Пол").nullable().values("m", "f")
                .col("birth_date", DATE, "Дата рождения").nullable()
                .col("city_id", BIGINT, "Город «Мира» (cities.id wld-data-v1)").nullable()
                .col("registered_at", MOMENT, "Регистрация")
                .col("kyc_level", TEXT, "Ступень проверки на «сейчас»: none, l1 (документ и селфи), l2 (адрес и источник средств)")
                .values("none", "l1", "l2")
                .col("test_passed_at", MOMENT, "Тест неквалифицированного инвестора пройден (E7)").nullable()
                .col("qualified_from", DATE, "Квалифицированный инвестор с этого дня").nullable()
                .col("blocked_at", MOMENT, "Учётка заблокирована").nullable()
                .col("block_reason", TEXT, "Почему").nullable().values("aml", "user_request")
                .pk("id").orderBy("id"));
        s.add(Table.of("kyc_checks", USERS, "Проверки личности: L1 — документ и селфи, L2 — адрес и источник средств")
                .title("Проверки личности").rows("≈ 390 тыс.")
                .col("id", BIGINT, "Проверка")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("level", TEXT, "Ступень").values("l1", "l2")
                .col("submitted_at", MOMENT, "Подана")
                .col("decided_at", MOMENT, "Решена").nullable()
                .col("result", TEXT, "Итог").values("approved", "rejected", "pending")
                .col("reason", TEXT, "Причина отказа").nullable().values("document_unreadable", "selfie_mismatch",
                        "document_expired", "data_mismatch", "address_unconfirmed", "source_of_funds")
                .pk("id").index("user_id").orderBy("id"));
        s.add(Table.of("bank_details", USERS, "Реквизиты пользователей для P2P и вывода рублей: банк, валюта счёта, маска "
                        + "счёта, имя держателя «Имя Ф.»; рубли — российские банки, доллары и евро — банки мира")
                .title("Реквизиты").rows("≈ 260 тыс.")
                .col("id", BIGINT, "Реквизиты")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("bank_name", TEXT, "Банк: «Драупнир» или банк мира (banks.name bnk-data-v1), иначе — российский банк вне "
                        + "набора")
                .col("currency", TEXT, "Валюта счёта: RUB — российский банк, USD — банк мира в США, EUR — банк мира в "
                        + "еврозоне (banks.currency bnk-data-v1)").values("RUB", "USD", "EUR")
                .col("account_mask", TEXT, "Номер счёта маской: видны последние четыре цифры")
                .col("holder_name", TEXT, "Держатель: имя и первая буква фамилии")
                .col("added_at", MOMENT, "Добавлены")
                .col("removed_at", MOMENT, "Удалены").nullable()
                .pk("id").index("user_id").orderBy("id"));
        s.add(Table.of("fee_tier_history", USERS, "История уровня комиссии (SCD2): уровень пользователя на сутки по Москве — "
                        + "по объёму его сделок за 30 предыдущих суток и шкале дня (E6), у маркетмейкеров — mm; версия — "
                        + "[valid_from, valid_to), первая — с суток регистрации, новая — когда уровень сменился")
                .title("История уровня комиссии").rows("≈ 0,4 млн")
                .col("fee_tier_sk", BIGINT, "Версия (суррогатный ключ): по порядку начала версии, затем пользователя")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("tier", TEXT, "Уровень (fee_schedule.tier): по нему комиссии сделок этих суток")
                .values("vip0", "vip1", "vip2", "vip3", "vip4", "vip5", "mm")
                .col("volume_30d_rub", MONEY, "Объём сделок за 30 суток до начала версии, ₽: сумма сделки × рублёвый индекс "
                        + "котируемого на точке не позже сделки, до копейки (E6)")
                .col("valid_from", DATE, "Действует с (сутки по Москве, включительно)")
                .col("valid_to", DATE, "Действует до (сутки по Москве, не включая); пусто — версия на «сейчас»").nullable()
                .col("is_current", BOOL, "Версия на «сейчас»: valid_to пусто")
                .pk("fee_tier_sk").unique("user_id", "valid_from").index("user_id").orderBy("fee_tier_sk"));
        s.add(Table.of("aml_alerts", USERS, "Срабатывания правил AML площадки и решения по ним")
                .title("Срабатывания AML").rows("≈ 60 тыс.")
                .col("id", BIGINT, "Срабатывание")
                .col("rule", TEXT, "Правило").values(AML_RULES)
                .col("entity", TEXT, "Чего касается").values("user", "deposit", "withdrawal", "p2p_order", "fiat_transfer", "trade")
                .col("entity_id", BIGINT, "id сущности в её таблице")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("created_at", MOMENT, "Создано")
                .col("decision", TEXT, "Решение").values("dismissed", "escalated", "blocked", "pending")
                .col("decided_at", MOMENT, "Когда решено").nullable()
                .pk("id").index("user_id").orderBy("id"));
    }

    private static void trading(Schema s) {
        Table o = Table.of("orders", TRADING, "Заявки спота: вход движка по seq пары, итог — исполнена, снята, отклонена, "
                        + "открыта на «сейчас» (правила E1–E7)")
                .title("Заявки").rows("≈ 75 млн")
                .col("id", BIGINT, "Заявка — по моменту подачи")
                .col("market_id", INT, "Пара").ref("markets")
                .col("seq", BIGINT, "Номер события движка пары: подача (снятия пользователем и по сроку — свои номера)")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("side", TEXT, "Сторона").values("buy", "sell")
                .col("type", TEXT, "Тип").values("limit", "market")
                .col("tif", TEXT, "Срок лимитной: gtc — до снятия (30 суток), ioc — исполнить сразу, fok — целиком или "
                        + "отказ, post_only — только стоять; у рыночной — пусто").nullable()
                .values("gtc", "ioc", "fok", "post_only");
        dec(o, "price", "Цена лимитной; у рыночной — пусто").nullable();
        dec(o, "qty", "Количество; у рыночной покупки на сумму — пусто").nullable();
        dec(o, "quote_amount", "Сумма — у рыночной покупки на сумму").nullable();
        o.col("created_at", MOMENT, "Подана")
                .col("created_ms", SMALLINT, "Миллисекунды подачи")
                .col("client_key", TEXT, "Ключ клиента (уникален у пользователя в пределах суток)")
                .col("channel", TEXT, "Канал").values("app", "web", "api")
                .col("status", TEXT, "Итог").values("filled", "cancelled", "expired", "rejected", "open");
        dec(o, "filled_qty", "Исполнено (= Σ сделок заявки)");
        o.col("closed_at", MOMENT, "Закрыта").nullable()
                .col("closed_ms", SMALLINT, "Миллисекунды закрытия").nullable()
                .col("closed_seq", BIGINT, "Событие движка пары, закрывшее заявку").nullable()
                .col("reason", TEXT, "Причина отказа или снятия").nullable().values(ORDER_REASONS)
                .pk("id").unique("market_id", "seq").index("user_id").orderBy("id");
        s.add(o);
        Table t = Table.of("trades", TRADING, "Сделки: цена стоящей заявки (maker), комиссии — в получаемом активе (E1, E6)")
                .title("Сделки").rows("≈ 45 млн")
                .col("id", BIGINT, "Сделка — по моменту")
                .col("market_id", INT, "Пара").ref("markets")
                .col("seq", BIGINT, "Номер сделки в паре")
                .col("at", MOMENT, "Момент")
                .col("at_ms", SMALLINT, "Миллисекунды");
        dec(t, "price", "Цена");
        dec(t, "qty", "Количество базового актива");
        dec(t, "quote_amount", "Сумма = цена × количество, в котируемом активе");
        t.col("taker_side", TEXT, "Сторона забирающей заявки").values("buy", "sell")
                .col("maker_order_id", BIGINT, "Стоящая заявка").ref("orders")
                .col("taker_order_id", BIGINT, "Забирающая заявка").ref("orders");
        dec(t, "buyer_fee", "Комиссия покупателя, в базовом активе (минус — доплата маркетмейкеру)");
        dec(t, "seller_fee", "Комиссия продавца, в котируемом активе (минус — доплата маркетмейкеру)");
        t.pk("id").unique("market_id", "seq").index("maker_order_id").index("taker_order_id").orderBy("id");
        s.add(t);
        Table b = Table.of("book_snapshots", TRADING, "Стакан каждый час: десять лучших уровней каждой стороны — состояние "
                        + "до событий этого момента")
                .title("Снимки стакана").rows("≈ 4 млн")
                .col("at", MOMENT, "Момент снимка (начало часа)")
                .col("market_id", INT, "Пара").ref("markets")
                .col("side", TEXT, "Сторона").values("bid", "ask")
                .col("level", SMALLINT, "Уровень, 1 — лучший");
        dec(b, "price", "Цена уровня");
        dec(b, "qty", "Остаток заявок уровня");
        b.col("orders", INT, "Заявок на уровне").pk("at", "market_id", "side", "level").orderBy("at", "market_id", "side", "level");
        s.add(b);
        Table c = Table.of("candles", TRADING, "Часовые свечи — агрегат сделок часа (часы без сделок — без свечи)")
                .title("Свечи").rows("≈ 160 тыс.")
                .col("market_id", INT, "Пара").ref("markets")
                .col("hour", MOMENT, "Начало часа");
        dec(c, "open", "Цена первой сделки");
        dec(c, "high", "Наибольшая цена");
        dec(c, "low", "Наименьшая цена");
        dec(c, "close", "Цена последней сделки");
        dec(c, "volume", "Объём в базовом активе");
        dec(c, "quote_volume", "Объём в котируемом активе");
        c.col("trades", INT, "Сделок").pk("market_id", "hour").orderBy("hour", "market_id");
        s.add(c);
    }

    private static void p2p(Schema s) {
        s.add(Table.of("p2p_ads", P2P, "Объявления P2P-мерчантов: продать или купить монету (USDT, BTC, ETH) за рубли, "
                        + "доллары или евро — по фиксированной цене или с наценкой к индексу; реквизиты — одни на объявление, "
                        + "в его валюте; пар монета/монета нет")
                .title("Объявления P2P").rows("≈ 115 тыс.")
                .col("id", BIGINT, "Объявление")
                .col("merchant_id", BIGINT, "Мерчант").ref("users")
                .col("side", TEXT, "sell — мерчант продаёт монету, buy — покупает").values("sell", "buy")
                .col("asset", TEXT, "Монета: USDT, BTC или ETH").ref("assets")
                .col("fiat", TEXT, "Валюта оплаты: RUB — основная, USD и EUR — небольшая доля").values("RUB", "USD", "EUR")
                .col("price_kind", TEXT, "Цена").values("fixed", "floating")
                .col("price", MONEY, "Цена за монету в валюте оплаты — у фиксированной").nullable()
                .col("premium_pct", DECIMAL, "Наценка к индексу, % — у плавающей: рубли — к index_prices.rub, доллары — к "
                        + "index_prices.usd, евро — к index_prices.rub ÷ курс EUR банка дня по Москве").nullable().scale(6, 2)
                .col("min_amount", MONEY, "Сделка от, в валюте оплаты")
                .col("max_amount", MONEY, "Сделка до, в валюте оплаты")
                .col("bank_detail_id", BIGINT, "Реквизиты мерчанта в валюте оплаты").ref("bank_details")
                .col("active_from", MOMENT, "Действует с")
                .col("active_to", MOMENT, "Действует до").nullable()
                .pk("id").index("merchant_id").orderBy("id"));
        s.add(Table.of("p2p_orders", P2P, "Сделки P2P: монета продавца — в эскроу при создании, деньги — переводом вне "
                        + "площадки на реквизиты продавца монеты (рубли — российский банк; доллары — банк США, ACH; евро — банк "
                        + "еврозоны, SEPA Instant; у клиентов «Драупнира» — перевод банка, ровно по сумме и моменту), выпуск или "
                        + "возврат — ровно одно (E9)")
                .title("Сделки P2P").rows("≈ 2,1 млн")
                .col("id", BIGINT, "Сделка")
                .col("ad_id", BIGINT, "Объявление").ref("p2p_ads")
                .col("merchant_id", BIGINT, "Мерчант").ref("users")
                .col("taker_id", BIGINT, "Откликнувшийся").ref("users")
                .col("taker_side", TEXT, "buy — откликнувшийся покупает монету, sell — продаёт").values("buy", "sell")
                .col("asset", TEXT, "Монета: USDT, BTC или ETH").ref("assets")
                .col("fiat", TEXT, "Валюта оплаты — как у объявления").values("RUB", "USD", "EUR")
                .col("qty", DECIMAL, "Количество монеты").scale(28, 8)
                .col("price", MONEY, "Цена за монету в валюте оплаты")
                .col("amount", MONEY, "Сумма в валюте оплаты: кол-во × цена, округление до копейки или цента (половина — вверх)")
                .col("amount_rub", MONEY, "Рублёвый эквивалент — по нему лимит E7 и предел сделки: у рублей — сумма, у долларов "
                        + "и евро — сумма × курс банка дня создания по Москве (fx_rates bnk-data-v1), до копейки")
                .col("buyer_detail_id", BIGINT, "Реквизиты покупателя монеты — с них платит, в валюте оплаты").ref("bank_details")
                .col("seller_detail_id", BIGINT, "Реквизиты продавца монеты — на них получает, в валюте оплаты").ref("bank_details")
                .col("created_at", MOMENT, "Создана; монета продавца — в эскроу")
                .col("paid_at", MOMENT, "Покупатель отметил оплату — момент перевода рублей").nullable()
                .col("released_at", MOMENT, "Монета выпущена покупателю").nullable()
                .col("cancelled_at", MOMENT, "Отменена, монета вернулась продавцу").nullable()
                .col("cancel_reason", TEXT, "Почему отменена").nullable().values("buyer_cancelled", "payment_timeout", "dispute_refund")
                .col("dispute_opened_at", MOMENT, "Открыт спор").nullable()
                .col("dispute_result", TEXT, "Решение поддержки").nullable().values("released", "refunded")
                .col("status", TEXT, "Итог").values("released", "cancelled", "pending")
                .pk("id").index("merchant_id").index("taker_id").orderBy("id"));
        s.add(Table.of("fiat_transfers", P2P, "Рубли напрямую — с 01.12.2026: пополнения и выводы по СБП и по реквизитам "
                        + "из банков вне набора")
                .title("Рубли напрямую").rows("≈ 0,9 млн")
                .col("id", BIGINT, "Перевод")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("direction", TEXT, "Пополнение или вывод").values("deposit", "withdrawal")
                .col("rail", TEXT, "Как: sbp — круглосуточно, bank_transfer — по реквизитам, рабочие дни").values("sbp", "bank_transfer")
                .col("amount", MONEY, "Сумма, ₽")
                .col("fee", MONEY, "Комиссия площадки, ₽")
                .col("bank_detail_id", BIGINT, "Реквизиты пользователя").ref("bank_details")
                .col("created_at", MOMENT, "Создан")
                .col("completed_at", MOMENT, "Исполнен").nullable()
                .col("status", TEXT, "Итог").values("completed", "rejected", "pending")
                .col("reason", TEXT, "Причина отказа").nullable().values("review_rejected", "name_mismatch", "limit_day")
                .pk("id").index("user_id").orderBy("id"));
    }

    private static void chain(Schema s) {
        s.add(Table.of("blocks", CHAIN, "Блоки биткоина: основная цепь и сироты (гонка узлов); хеш — заведомо не настоящий")
                .title("Блоки").rows("≈ 100 тыс. во всех профилях")
                .col("id", BIGINT, "Блок — по моменту")
                .col("height", BIGINT, "Высота")
                .col("hash", TEXT, "Хеш блока (0000hammerhall…)")
                .col("parent_id", BIGINT, "Родитель; у первого блока окна — пусто").nullable().ref("blocks")
                .col("mined_at", MOMENT, "Найден")
                .col("tx_count", INT, "Транзакций")
                .col("is_main", BOOL, "В основной цепи (иначе — сирота)")
                .pk("id").unique("hash").index("height").orderBy("id"));
        s.add(Table.of("block_seen", CHAIN, "Когда узел биржи увидел блок: четыре узла в городах «Мира», задержка 0,2–8 с")
                .title("Наблюдения блоков").rows("≈ 0,4 млн")
                .col("block_id", BIGINT, "Блок").ref("blocks")
                .col("node", TEXT, "Узел биржи").values("msk", "spb", "ekb", "nsk")
                .col("city_id", BIGINT, "Город узла (cities.id wld-data-v1)")
                .col("seen_at", MOMENT, "Увидел")
                .col("seen_ms", SMALLINT, "Миллисекунды")
                .pk("block_id", "node").orderBy("block_id", "node"));
        s.add(Table.of("addresses", CHAIN, "Адреса: депозитные пользователей, горячие и холодные биржи, внешние; формат — "
                        + "заведомо не настоящий (hammerhall внутри)")
                .title("Адреса").rows("≈ 0,6 млн")
                .col("id", BIGINT, "Адрес")
                .col("chain", TEXT, "Сеть").ref("chains")
                .col("address", TEXT, "Адрес")
                .col("owner", TEXT, "Чей").values("user_deposit", "hot", "cold", "external", "treasury")
                .col("user_id", BIGINT, "Пользователь — у депозитного адреса").nullable().ref("users")
                .col("risk_label", TEXT, "Метка риска внешнего адреса").nullable().values("mixer", "fraud_reported", "high_risk_service")
                .col("created_at", MOMENT, "Появился в учёте биржи")
                .pk("id").unique("address").index("user_id").orderBy("id"));
        Table d = Table.of("deposits", CHAIN, "Депозиты монет: зачисление после N подтверждений в основной цепи (E8)")
                .title("Депозиты").rows("≈ 1,6 млн")
                .col("id", BIGINT, "Депозит — по моменту, когда биржа увидела транзакцию")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("asset", TEXT, "Актив").ref("assets")
                .col("address_id", BIGINT, "Депозитный адрес").ref("addresses")
                .col("from_address_id", BIGINT, "Откуда").ref("addresses");
        dec(d, "amount", "Сумма");
        d.col("txid", TEXT, "Хеш транзакции (не настоящий)")
                .col("height", BIGINT, "Высота блока транзакции").nullable()
                .col("block_id", BIGINT, "Блок биткоина с транзакцией").nullable().ref("blocks")
                .col("orphaned_block_id", BIGINT, "Блок-сирота, где транзакция была раньше").nullable().ref("blocks")
                .col("seen_at", MOMENT, "Увидена биржей")
                .col("confirmed_at", MOMENT, "Набрала N подтверждений").nullable()
                .col("credited_at", MOMENT, "Зачислена").nullable()
                .col("status", TEXT, "Итог").values("credited", "pending")
                .pk("id").index("user_id").index("txid").orderBy("id");
        s.add(d);
        Table w = Table.of("withdrawals", CHAIN, "Выводы монет: заявка, одобрение, отправка, подтверждение; на новый адрес — "
                        + "не раньше чем через 24 ч (E8)")
                .title("Выводы").rows("≈ 1 млн")
                .col("id", BIGINT, "Вывод — по моменту заявки")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("asset", TEXT, "Актив").ref("assets")
                .col("to_address_id", BIGINT, "Куда").ref("addresses");
        dec(w, "amount", "Сумма к получению");
        dec(w, "fee", "Комиссия вывода (withdraw_fees на момент заявки)");
        dec(w, "network_fee", "Комиссия сети, которую заплатила биржа").nullable();
        w.col("requested_at", MOMENT, "Заявка")
                .col("decided_at", MOMENT, "Решение: одобрен (у отклонённых — отклонён, у отменённых — отменён)").nullable()
                .col("sent_at", MOMENT, "Отправлен").nullable()
                .col("txid", TEXT, "Хеш транзакции (не настоящий)").nullable()
                .col("height", BIGINT, "Высота блока").nullable()
                .col("block_id", BIGINT, "Блок биткоина").nullable().ref("blocks")
                .col("confirmed_at", MOMENT, "Подтверждён").nullable()
                .col("status", TEXT, "Итог").values("completed", "rejected", "cancelled", "pending")
                .col("reason", TEXT, "Причина отказа или отмены").nullable().values("limit_day", "aml_review", "user_cancelled")
                .pk("id").index("user_id").orderBy("id");
        s.add(w);
        Table c = Table.of("custody_moves", CHAIN, "Хранение: сбор с депозитных адресов в горячий кошелёк, горячий ↔ холодный, "
                        + "собственные средства площадки")
                .title("Движения хранения").rows("≈ 0,2 млн")
                .col("id", BIGINT, "Движение")
                .col("chain", TEXT, "Сеть").ref("chains")
                .col("asset", TEXT, "Актив").ref("assets")
                .col("kind", TEXT, "Что").values("sweep", "hot_to_cold", "cold_to_hot", "treasury")
                .col("from_address_id", BIGINT, "Откуда").ref("addresses")
                .col("to_address_id", BIGINT, "Куда").ref("addresses");
        dec(c, "amount", "Сумма");
        dec(c, "network_fee", "Комиссия сети");
        c.col("txid", TEXT, "Хеш транзакции (не настоящий)")
                .col("sent_at", MOMENT, "Отправлено")
                .col("confirmed_at", MOMENT, "Подтверждено")
                .pk("id").orderBy("id");
        s.add(c);
    }

    private static void ledger(Schema s) {
        Table l = Table.of("ledger_entries", LEDGER, "Проводки: каждое движение остатка пользователя по активу; сделки — итогом "
                        + "за сутки (по Москве) или до ближайшего другого движения")
                .title("Проводки").rows("≈ 21 млн")
                .col("id", BIGINT, "Проводка")
                .col("user_id", BIGINT, "Пользователь").ref("users")
                .col("asset", TEXT, "Актив").ref("assets")
                .col("at", MOMENT, "Момент (у сделок — последней сделки итога)");
        dec(l, "amount", "Сумма: приход — плюс, расход — минус");
        dec(l, "balance_after", "Остаток после проводки (нарастающая сумма по пользователю и активу, по id)");
        l.col("kind", TEXT, "Что за движение").values(LEDGER_KINDS)
                .col("trades", INT, "Сделок в итоге — у вида trade").nullable()
                .col("deposit_id", BIGINT, "Депозит").nullable().ref("deposits")
                .col("withdrawal_id", BIGINT, "Вывод").nullable().ref("withdrawals")
                .col("p2p_order_id", BIGINT, "Сделка P2P").nullable().ref("p2p_orders")
                .col("fiat_transfer_id", BIGINT, "Перевод рублей").nullable().ref("fiat_transfers")
                .pk("id").index("user_id", "asset").orderBy("id");
        s.add(l);
        Table r = Table.of("reserves_daily", LEDGER, "Резервы на конец суток (по Москве): обязательства перед пользователями и "
                        + "средства площадки по местам хранения")
                .title("Резервы").rows("≈ 6 тыс.")
                .col("day", DATE, "День")
                .col("asset", TEXT, "Актив").ref("assets");
        dec(r, "liabilities", "Σ остатков пользователей");
        dec(r, "deposit_wallets", "На депозитных адресах (ещё не собрано)");
        dec(r, "hot", "Горячий кошелёк (у рубля — расчётный счёт)");
        dec(r, "cold", "Холодный кошелёк");
        dec(r, "in_transit", "В пути: отправленные и не подтверждённые");
        r.pk("day", "asset").orderBy("day", "asset");
        s.add(r);
    }

    /** Таблицы в порядке групп (для модулей). */
    public static List<String> tables(String group) {
        return build().tables().stream().filter(t -> t.group().equals(group)).map(Table::name).toList();
    }
}
