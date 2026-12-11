package io.hammerhall.data.hld;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Kinds;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Схема выпуска {@code hld-data-v1}: 40 таблиц в семи группах. */
public final class HldSchema {
    public static final String VERSION = "hld-data-v1";
    static final String GROUP = "group", CHART = "chart", BOOK = "book", SETTLE = "settle", PEOPLE = "people",
            ASSETS = "assets", CONS = "cons";

    static final String[] CURRENCIES = {"RUB", "USD", "EUR", "CNY", "GBP", "KZT", "AED", "BRL", "TRY", "BYN", "UZS", "AMD", "SEK",
            "BTC", "ETH", "USDT", "LINK", "UNI", "SHIB", "MKR", "AAVE"};

    /** Источник строки — три поля, как у документов: набор и таблица вместе, ключ — с ними. */
    static final String SOURCE_PAIR = "(dataset IS NULL) = (source_table IS NULL)";
    static final String SOURCE_ALL = SOURCE_PAIR + " AND (source_key IS NULL) = (source_table IS NULL)";
    /** Наборы и таблицы источников документов и строк проводок. */
    static final String[] DOC_DATASETS = {"sto-data-v1", "auc-data-v1", "mov-data-v1", "gam-data-v1", "spt-data-v1", "bnk-data-v1",
            "crp-data-v1"};
    static final String[] DOC_TABLES = {"orders", "payments", "returns", "sellers", "stock_movements", "invoices", "settlements",
            "purchases", "ticket_orders", "clubs", "account_entries", "trades", "withdrawals", "custody_moves", "fiat_transfers"};
    static final String[] LINE_TABLES = {"orders", "products", "sellers", "returns", "payments", "invoices", "settlements",
            "purchases", "ticket_orders"};

    private HldSchema() {
    }

    public static Schema build() {
        Schema s = new Schema("hld", VERSION);
        s.group(GROUP, "Группа: юрлица, доли, счета, подразделения, контрагенты, договоры", true)
                .group(CHART, "Учёт: план счетов, строки отчётности, статьи, периоды, курсы, ставки", true)
                .group(BOOK, "Книга: документы, проводки, журнал документов")
                .group(SETTLE, "Расчёты: счета поставщиков и покупателям, выписки, заявки, согласования")
                .group(PEOPLE, "Кадры и зарплата: сотрудники, должности, история, табель, отсутствия, начисления")
                .group(ASSETS, "Активы, аренда, бюджет, закрытие: ОС и НМА, аренда, бюджеты, задачи закрытия, акты сверки")
                .group(CONS, "Консолидация: корректировки группы и поданные цифры");

        // ------------------------------------------------------------------ группа
        s.add(Table.of("entities", GROUP, "Юрлица группы: код, название, форма, набор соседей, роль, реквизиты "
                        + "(заведомо ненастоящие), режим налогообложения, город, дата регистрации, уставный капитал").title("Юрлица")
                .rows("12")
                .col("id", SMALLINT, "Юрлицо")
                .col("code", TEXT, "Код").values(Group.codes())
                .col("name", TEXT, "Полное название")
                .col("legal_form", TEXT, "Организационно-правовая форма").values("АО", "ООО")
                .col("role", TEXT, "Роль в группе").values("holding", "retail", "delivery", "bank", "streaming", "production",
                        "games", "auction", "league", "cloud", "exchange", "shared_services")
                .col("dataset", TEXT, "Набор этого репозитория, чьи операции — книга юрлица").nullable()
                .col("inn", TEXT, "ИНН (10 цифр; код региона и инспекции 00, контрольная цифра неверна)")
                .col("kpp", TEXT, "КПП (код инспекции 0000)")
                .col("ogrn", TEXT, "ОГРН (13 цифр; код региона 00, контрольная цифра неверна)")
                .col("tax_regime", TEXT, "Режим: osn — общий, osn_it — аккредитованная IT-компания").values("osn", "osn_it")
                .col("city_id", INT, "Город регистрации — cities.id набора «Мир» (wld-data-v1)").source("wld-data-v1")
                .col("address", TEXT, "Адрес (город «Мира» и улица из словаря)")
                .col("registered_on", DATE, "Зарегистрировано")
                .col("charter_capital", MONEY, "Уставный капитал, ₽")
                .col("doc_prefix", TEXT, "Префикс номеров документов")
                .pk("id").unique("code"));
        s.add(Table.of("ownership", GROUP, "Доли в капитале: кто, кого, %, с — по, стоимость вложения; владелец вне "
                        + "группы — неконтролирующая доля").title("Доли")
                .rows("12")
                .col("id", SMALLINT, "Доля")
                .col("owner_id", SMALLINT, "Владелец — юрлицо группы; пусто — участник вне группы").nullable().ref("entities")
                .col("owner_name", TEXT, "Владелец вне группы").nullable()
                .col("owned_id", SMALLINT, "Чья доля").ref("entities")
                .col("share_pct", DECIMAL, "Доля, %").scale(5, 2)
                .col("valid_from", DATE, "С")
                .col("valid_to", DATE, "По (пусто — действует)").nullable()
                .col("investment_cost", MONEY, "Стоимость вложения у владельца, ₽")
                .pk("id"));
        s.add(Table.of("bank_accounts", GROUP, "Счета юрлиц: банк, БИК, номер (20 цифр, ключ неверен), валюта, вид, "
                        + "счёт плана, открыт, закрыт").title("Счета юрлиц")
                .rows("≈ 40")
                .col("id", SMALLINT, "Счёт")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("bank_id", SMALLINT, "Банк — banks.id банка «Драупнир» (bnk-data-v1); пусто — расчётный центр (корсчёт "
                        + "«Драупнира»)").nullable().source("bnk-data-v1")
                .col("bank_name", TEXT, "Банк: название как в bnk-data-v1 (banks.name) или расчётный центр")
                .col("bik", TEXT, "БИК (начинается с 00 — ненастоящий)")
                .col("number", TEXT, "Номер счёта")
                .col("currency", TEXT, "Валюта").values("RUB", "USD", "EUR", "CNY")
                .col("kind", TEXT, "Вид: settlement — расчётный, currency — валютный, special — специальный, correspondent — "
                        + "корреспондентский").values("settlement", "currency", "special", "correspondent")
                .col("gl_account", TEXT, "Счёт плана").ref("gl_accounts")
                .col("opened_on", DATE, "Открыт")
                .col("closed_on", DATE, "Закрыт").nullable()
                .pk("id").unique("bik", "number"));
        s.add(Table.of("org_units", GROUP, "Подразделения: дерево по юрлицу (дирекция → департамент → отдел → группа; "
                        + "склад, офис, отделение, ЦОД, площадка) с видом ЦФО; источник — ключ соседа").title("Подразделения")
                .rows("≈ 750")
                .col("id", INT, "Подразделение")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("parent_id", INT, "Родитель (пусто — корень юрлица)").nullable().ref("org_units")
                .col("kind", TEXT, "Вид").values("company", "directorate", "department", "division", "team", "warehouse",
                        "office", "branch", "data_center", "contact_site", "studio")
                .col("code", TEXT, "Код")
                .col("name", TEXT, "Название")
                .col("cfo_kind", TEXT, "Вид ЦФО: revenue — доходов, cost — затрат, profit — прибыли, investment — "
                        + "инвестиций").values("revenue", "cost", "profit", "investment")
                .col("city_id", INT, "Город — cities.id «Мира»").nullable().source("wld-data-v1")
                .col("dataset", TEXT, "Набор-источник: склад «Кременъ», офис и отдел аукциона, команда и ЦОД сети, "
                        + "площадка центра поддержки").nullable().values("sto-data-v1", "auc-data-v1", "net-data-v1", "sup-data-v1")
                .col("source_table", TEXT, "Таблица источника").nullable().values("warehouses", "offices", "departments", "teams",
                        "sites")
                .col("source_key", TEXT, "Ключ у источника — id строки").nullable()
                .col("valid_from", DATE, "С")
                .col("valid_to", DATE, "По").nullable()
                .col("head_id", INT, "Руководитель").nullable().ref("employees")
                .pk("id").unique("entity_id", "code").index("parent_id").index("source_table", "source_key")
                .check("source", SOURCE_ALL));
        s.add(Table.of("counterparties", GROUP, "Контрагенты: вид, название, реквизиты (ненастоящие), адрес, банк и "
                        + "счёт, источник и ключ соседа, юрлицо группы (ВГО)").title("Контрагенты")
                .rows("≈ 70 тыс.")
                .col("id", INT, "Контрагент")
                .col("kind", TEXT, "Вид").values("group", "supplier", "seller", "carrier", "pickup_partner", "club",
                        "b2b_customer", "retail", "landlord", "licensor", "platform", "hosting", "airline", "telecom",
                        "advertising", "audit", "utilities", "software", "equipment", "minority", "authority", "unidentified")
                .col("name", TEXT, "Название")
                .col("legal_form", TEXT, "Форма").values("АО", "ООО", "ИП", "foreign", "other")
                .col("inn", TEXT, "ИНН (ненастоящий; у ИП — 12 цифр)").nullable()
                .col("kpp", TEXT, "КПП").nullable()
                .col("ogrn", TEXT, "ОГРН или ОГРНИП (ненастоящий)").nullable()
                .col("country_code", TEXT, "Страна ISO 3166-1 alpha-3")
                .col("city_id", INT, "Город — cities.id «Мира»").nullable().source("wld-data-v1")
                .col("address", TEXT, "Адрес").nullable()
                .col("bank_name", TEXT, "Банк").nullable()
                .col("bik", TEXT, "БИК банка (ненастоящий)").nullable()
                .col("bank_account", TEXT, "Счёт (20 цифр, ключ неверен)").nullable()
                .col("dataset", TEXT, "Набор-источник (поставщики, продавцы, перевозчики, пункты выдачи, покупатели B2B "
                        + "«Кременъ»; клубы лиги; авиакомпания — точка банка)").nullable().values("sto-data-v1", "spt-data-v1", "bnk-data-v1")
                .col("source_table", TEXT, "Таблица источника").nullable().values("suppliers", "sellers", "carriers", "warehouses",
                        "customers", "clubs", "merchants")
                .col("source_key", TEXT, "Ключ у источника — id строки").nullable()
                .col("entity_id", SMALLINT, "Если это юрлицо группы — какое").nullable().ref("entities")
                .pk("id").index("source_table", "source_key").check("source", SOURCE_ALL));
        s.add(Table.of("contracts", GROUP, "Договоры: юрлицо, контрагент, вид, номер, срок, валюта, отсрочка, тариф, "
                        + "лимит, статус").title("Договоры")
                .rows("≈ 75 тыс.")
                .col("id", INT, "Договор")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("counterparty_id", INT, "Контрагент").ref("counterparties")
                .col("kind", TEXT, "Вид").values("supply", "agency_seller", "carriage", "pickup", "agency_clubs", "lease",
                        "license", "services", "ic_services", "ic_loan", "sale_b2b", "platform", "acquiring", "hosting",
                        "advertising", "audit", "telecom", "software", "utilities", "travel", "charter")
                .col("number", TEXT, "Номер")
                .col("signed_on", DATE, "Подписан")
                .col("valid_to", DATE, "Действует по (пусто — бессрочно)").nullable()
                .col("currency", TEXT, "Валюта").values(CURRENCIES)
                .col("payment_days", SMALLINT, "Отсрочка оплаты, дней")
                .col("rate_pct", DECIMAL, "Тариф, % (комиссия, ставка)").nullable().scale(7, 3)
                .col("credit_limit", MONEY, "Лимит, ₽").nullable()
                .col("status", TEXT, "Статус на «сейчас»").values("active", "expired", "terminated")
                .pk("id").index("entity_id", "counterparty_id"));

        // ------------------------------------------------------------------ учёт
        s.add(Table.of("gl_accounts", CHART, "План счетов группы (94н, субсчета; банковские — внутри): код, название, "
                        + "активный или пассивный, раздел, виды субконто, валютный, количественный").title("План счетов")
                .rows("≈ 120")
                .col("code", TEXT, "Код счёта")
                .col("parent_code", TEXT, "Родитель").nullable().ref("gl_accounts")
                .col("name", TEXT, "Название")
                .col("nature", TEXT, "Вид").values("active", "passive", "active_passive")
                .col("section", TEXT, "Раздел плана").values("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "off_balance")
                .col("subconto1", TEXT, "Субконто 1").nullable().values("asset", "cfo", "prod", "cp", "ct", "doc", "item", "emp")
                .col("subconto2", TEXT, "Субконто 2").nullable().values("asset", "cfo", "prod", "cp", "ct", "doc", "item", "emp")
                .col("subconto3", TEXT, "Субконто 3").nullable().values("asset", "cfo", "prod", "cp", "ct", "doc", "item", "emp")
                .col("is_currency", BOOL, "Валютный")
                .col("is_quantity", BOOL, "Количественный")
                .col("is_bank", BOOL, "Банковский субсчёт")
                .col("postable", BOOL, "Для проводок (нет субсчетов, не забалансовый)")
                .pk("code"));
        s.add(Table.of("report_lines", CHART, "Строки отчётности: РСБУ (коды 1110 … 2400), МСФО группы, налоговые "
                        + "формы (итоги) — деревом").title("Строки отчётности")
                .rows("≈ 100")
                .col("id", SMALLINT, "Строка")
                .col("framework", TEXT, "Рамка").values("ras_bs", "ras_pl", "ifrs_bs", "ifrs_pl", "tax_vat", "tax_profit",
                        "tax_ndfl", "tax_rsv")
                .col("code", TEXT, "Код строки")
                .col("parent_id", SMALLINT, "Родитель").nullable().ref("report_lines")
                .col("name", TEXT, "Название")
                .col("is_total", BOOL, "Итог по детям")
                .pk("id").unique("framework", "code"));
        s.add(Table.of("account_mapping", CHART, "Счёт → строка отчётности по каждой рамке; у счетов с двусторонним "
                        + "сальдо — по строке на знак").title("Счёт → строка")
                .rows("≈ 200")
                .col("id", SMALLINT, "Правило")
                .col("account", TEXT, "Счёт").ref("gl_accounts")
                .col("framework", TEXT, "Рамка").values("ras_bs", "ras_pl", "ifrs_bs", "ifrs_pl")
                .col("balance", TEXT, "При каком сальдо (пусто — при любом)").nullable().values("debit", "credit")
                .col("report_line_id", SMALLINT, "Строка").ref("report_lines")
                .pk("id").unique("account", "framework", "balance"));
        s.add(Table.of("budget_items", CHART, "Статьи бюджета (БДР и БДДС) деревом; статья — субконто проводок")
                .title("Статьи бюджета").rows("≈ 75")
                .col("id", SMALLINT, "Статья")
                .col("parent_id", SMALLINT, "Родитель").nullable().ref("budget_items")
                .col("code", TEXT, "Код")
                .col("name", TEXT, "Название")
                .col("kind", TEXT, "Вид").values("group", "bdr_income", "bdr_expense", "bdds_in", "bdds_out")
                .pk("id").unique("code"));
        s.add(Table.of("fx_rates", CHART, "Курсы: день × валюта, ₽ за единицу — банка «Драупнир» как есть; пять валют "
                        + "игры — свои").title("Курсы")
                .rows("≈ 11,4 тыс.")
                .col("day", DATE, "День")
                .col("currency", TEXT, "Валюта")
                .col("rub_per_unit", DECIMAL, "Рублей за единицу").scale(14, 6)
                .col("source", TEXT, "Откуда: bnk — bnk-data-v1 (fx_rates), own — свой ряд").values("bnk", "own")
                .pk("day", "currency"));
        s.add(Table.of("tax_rates", CHART, "Ставки и пороги: налог × вариант × порог — ставка, сумма, с — по, основание")
                .title("Ставки").rows("≈ 45")
                .col("id", SMALLINT, "Ставка")
                .col("tax", TEXT, "Налог").values("vat", "profit", "ndfl", "contributions", "contributions_it", "injury",
                        "contribution_base", "mrot", "acquiring")
                .col("variant", TEXT, "Вариант")
                .col("threshold", MONEY, "Порог (с какой суммы в год), ₽").nullable()
                .col("rate_pct", DECIMAL, "Ставка, %").nullable().scale(6, 2)
                .col("amount", MONEY, "Сумма (база, МРОТ), ₽").nullable()
                .col("valid_from", DATE, "С")
                .col("valid_to", DATE, "По").nullable()
                .col("basis", TEXT, "Основание")
                .pk("id"));

        // ------------------------------------------------------------------ книга
        s.add(Table.of("documents", BOOK, "Документы: вид, юрлицо, номер, дата, момент проведения, период, статус, "
                        + "контрагент, договор, сумма, НДС, валюта, источник (набор, таблица, ключ), автор, исправляет, "
                        + "сводный (за сколько документов)").title("Документы")
                .rows("≈ 22 млн / 2,6 / 0,55")
                .col("id", BIGINT, "Документ — по периоду и дате")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("kind", TEXT, "Вид").values(Kinds.docKinds())
                .col("number", TEXT, "Номер (серия юрлица и вида, год)")
                .col("doc_date", DATE, "Дата документа (учётная)")
                .col("event_at", MOMENT, "Момент события у источника")
                .col("posted_at", MOMENT, "Проведён").nullable()
                .col("period", DATE, "Период (первый день месяца)")
                .col("status", TEXT, "Статус").values("posted", "unposted", "deleted")
                .col("counterparty_id", INT, "Контрагент").nullable().ref("counterparties")
                .col("contract_id", INT, "Договор").nullable().ref("contracts")
                .col("amount", MONEY, "Сумма документа, ₽")
                .col("vat", MONEY, "НДС, ₽").nullable()
                .col("currency", TEXT, "Валюта документа").values(CURRENCIES)
                .col("currency_amount", DECIMAL, "Сумма в валюте документа").nullable().scale(24, 8)
                .col("dataset", TEXT, "Набор-источник").nullable().values(DOC_DATASETS)
                .col("source_table", TEXT, "Таблица источника").nullable().values(DOC_TABLES)
                .col("source_key", TEXT, "Ключ у источника — id строки (пусто — сводный документ)").nullable()
                .col("author_kind", TEXT, "Кто провёл: integration — обмен с системой бизнеса, user — сотрудник, routine — "
                        + "регламентная операция").values("integration", "user", "routine")
                .col("author_id", INT, "Сотрудник-автор").nullable().ref("employees")
                .col("corrects_id", BIGINT, "Исправляет документ").nullable().ref("documents")
                .col("summary_count", INT, "Сводный: за сколько документов источника (пусто — по одному)").nullable()
                .col("comment", TEXT, "Комментарий").nullable()
                .pk("id").index("entity_id", "doc_date").index("source_table", "source_key")
                .check("source", SOURCE_PAIR + " AND (source_key IS NULL OR source_table IS NOT NULL)")
                .check("source_summary", "(source_table IS NULL AND summary_count IS NULL) OR (source_table IS NOT NULL "
                        + "AND (source_key IS NULL) <> (summary_count IS NULL))"));
        s.add(Table.of("gl_lines", BOOK, "Проводки построчно: у проводки (entry_no) одна сторона — одна строка; юрлицо, "
                        + "дата, счёт, Дт или Кт, сумма ₽, валюта, количество, субконто, партнёр ВГО, строка источника (набор, таблица, "
                        + "ключ)")
                .title("Проводки").rows("≈ 82 млн / 10 / 2,4")
                .col("document_id", BIGINT, "Документ").ref("documents")
                .col("line_no", INT, "Строка документа")
                .col("entry_no", SMALLINT, "Проводка внутри документа")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("line_date", DATE, "Дата")
                .col("account", TEXT, "Счёт").ref("gl_accounts")
                .col("side", TEXT, "D — дебет, C — кредит").values("D", "C")
                .col("amount", MONEY, "Сумма, ₽ (сторно — с минусом)")
                .col("currency", TEXT, "Валюта (у валютных и количественных)").nullable().values(CURRENCIES)
                .col("currency_amount", DECIMAL, "Сумма в валюте").nullable().scale(24, 8)
                .col("quantity", DECIMAL, "Количество").nullable().scale(14, 3)
                .col("counterparty_id", INT, "Контрагент").nullable().ref("counterparties")
                .col("contract_id", INT, "Договор").nullable().ref("contracts")
                .col("org_unit_id", INT, "Подразделение (ЦФО)").nullable().ref("org_units")
                .col("employee_id", INT, "Сотрудник").nullable().ref("employees")
                .col("budget_item_id", SMALLINT, "Статья").nullable().ref("budget_items")
                .col("asset_id", INT, "ОС или НМА").nullable().ref("fixed_assets")
                .col("ic_entity_id", SMALLINT, "Партнёр ВГО — юрлицо группы").nullable().ref("entities")
                .col("dataset", TEXT, "Набор строки источника").nullable().values(DOC_DATASETS)
                .col("source_table", TEXT, "Таблица строки источника: заказ у оплаты, продавец 3P и товар у реализации, счёт "
                        + "аукциона у оплаты, …").nullable().values(LINE_TABLES)
                .col("source_key", TEXT, "Ключ строки источника — id строки").nullable()
                .pk("document_id", "line_no").index("entity_id", "account", "line_date").check("source", SOURCE_ALL));
        s.add(Table.of("document_events", BOOK, "Журнал документа: создан, проведён, распроведён, изменён, помечен на "
                        + "удаление; кто, когда, статус периода — у ручных, закупочных, ВГО, зарплатных и регламентных")
                .title("Журнал документов").rows("≈ 0,9 млн")
                .col("document_id", BIGINT, "Документ").ref("documents")
                .col("seq", SMALLINT, "Номер события")
                .col("event", TEXT, "Событие").values("created", "posted", "unposted", "changed", "deleted")
                .col("at", MOMENT, "Когда")
                .col("employee_id", INT, "Кто (пусто — регламентное задание)").nullable().ref("employees")
                .col("period_status", TEXT, "Статус периода документа в этот момент").values("open", "soft_closed", "closed")
                .pk("document_id", "seq"));

        // ------------------------------------------------------------------ расчёты
        s.add(Table.of("supplier_invoices", SETTLE, "Счета и УПД поставщиков: входящий номер, дата, получен, сумма, НДС, "
                        + "срок, заказ, заявка, статус, документ поступления").title("Счета поставщиков")
                .rows("≈ 0,16 млн")
                .col("id", INT, "Счёт поставщика")
                .col("entity_id", SMALLINT, "Юрлицо-покупатель").ref("entities")
                .col("counterparty_id", INT, "Поставщик").ref("counterparties")
                .col("contract_id", INT, "Договор").ref("contracts")
                .col("kind", TEXT, "Что поставлено").values("goods", "services", "rent", "intragroup", "assets", "travel")
                .col("number", TEXT, "Входящий номер (как у поставщика)")
                .col("invoice_date", DATE, "Дата счёта")
                .col("received_at", MOMENT, "Получен")
                .col("amount", MONEY, "Сумма с НДС, ₽")
                .col("vat", MONEY, "НДС, ₽")
                .col("currency", TEXT, "Валюта").values(CURRENCIES)
                .col("due_on", DATE, "Срок оплаты")
                .col("purchase_order", TEXT, "Заказ поставщику у источника (sto-data-v1 purchase_orders.id)").nullable()
                .col("request_id", INT, "Заявка на закупку").nullable().ref("purchase_requests")
                .col("status", TEXT, "Статус на «сейчас»").values("open", "paid", "part_paid", "overpaid", "cancelled")
                .col("document_id", BIGINT, "Документ поступления").nullable().ref("documents")
                .pk("id").index("entity_id", "counterparty_id"));
        s.add(Table.of("supplier_invoice_lines", SETTLE, "Строки счёта поставщика: товар (sto-data-v1 products.id) или "
                        + "услуга, количество, цена, ставка НДС, статья, подразделение").title("Строки счетов поставщиков")
                .rows("≈ 0,75 млн")
                .col("invoice_id", INT, "Счёт").ref("supplier_invoices")
                .col("line_no", SMALLINT, "Строка")
                .col("product_id", INT, "Товар — products.id «Кременъ» (sto-data-v1)").nullable().source("sto-data-v1")
                .col("batch_id", INT, "Партия у источника (sto-data-v1 batches.id)").nullable().source("sto-data-v1")
                .col("description", TEXT, "Товар или услуга")
                .col("quantity", DECIMAL, "Количество").scale(14, 3)
                .col("price", MONEY, "Цена без НДС, ₽")
                .col("amount", MONEY, "Сумма без НДС, ₽")
                .col("vat_rate", SMALLINT, "Ставка НДС, %")
                .col("vat", MONEY, "НДС, ₽")
                .col("budget_item_id", SMALLINT, "Статья").ref("budget_items")
                .col("org_unit_id", INT, "Подразделение").nullable().ref("org_units")
                .pk("invoice_id", "line_no"));
        s.add(Table.of("customer_invoices", SETTLE, "Документы покупателям: УПД B2B, акты ВГО, отчёты агента клубам, "
                        + "корректировочные").title("Счета покупателям")
                .rows("≈ 0,12 млн / 17 тыс. / 8 тыс.")
                .col("id", INT, "Документ покупателю")
                .col("entity_id", SMALLINT, "Юрлицо-продавец").ref("entities")
                .col("counterparty_id", INT, "Покупатель").ref("counterparties")
                .col("contract_id", INT, "Договор").nullable().ref("contracts")
                .col("kind", TEXT, "Вид").values("upd_b2b", "ic_act", "agent_report", "correction")
                .col("number", TEXT, "Номер")
                .col("invoice_date", DATE, "Дата")
                .col("amount", MONEY, "Сумма с НДС, ₽")
                .col("vat", MONEY, "НДС, ₽")
                .col("currency", TEXT, "Валюта").values(CURRENCIES)
                .col("due_on", DATE, "Срок оплаты").nullable()
                .col("status", TEXT, "Статус на «сейчас»").values("open", "paid", "part_paid", "settled")
                .col("corrects_id", INT, "Корректирует документ").nullable().ref("customer_invoices")
                .col("document_id", BIGINT, "Документ книги").nullable().ref("documents")
                .pk("id").index("entity_id", "counterparty_id"));
        s.add(Table.of("customer_invoice_lines", SETTLE, "Строки документа покупателю").title("Строки счетов покупателям")
                .rows("≈ 0,3 млн / 50 тыс. / 25 тыс.")
                .col("invoice_id", INT, "Документ").ref("customer_invoices")
                .col("line_no", SMALLINT, "Строка")
                .col("description", TEXT, "Товар или услуга")
                .col("product_id", INT, "Товар — products.id «Кременъ» (sto-data-v1)").nullable().source("sto-data-v1")
                .col("quantity", DECIMAL, "Количество").scale(16, 3)
                .col("price", MONEY, "Цена без НДС, ₽")
                .col("amount", MONEY, "Сумма без НДС, ₽")
                .col("vat_rate", SMALLINT, "Ставка НДС, %")
                .col("vat", MONEY, "НДС, ₽")
                .pk("invoice_id", "line_no"));
        s.add(Table.of("bank_statement_lines", SETTLE, "Выписки: счёт, дата, приход или расход, сумма, контрагент как в "
                        + "выписке (с ошибками), найден ли, назначение, номер в банке (ключ идемпотентности), документ, "
                        + "пакет загрузки").title("Выписки")
                .rows("≈ 1,6 млн / 0,3 / 0,15")
                .col("id", INT, "Строка выписки")
                .col("bank_account_id", SMALLINT, "Счёт").ref("bank_accounts")
                .col("line_date", DATE, "Дата")
                .col("booked_at", MOMENT, "Момент операции в банке")
                .col("direction", TEXT, "in — поступление, out — списание").values("in", "out")
                .col("amount", MONEY, "Сумма в валюте счёта")
                .col("payer_payee", TEXT, "Плательщик или получатель — как в выписке")
                .col("counterparty_id", INT, "Контрагент, найденный при загрузке (пусто — не найден)").nullable().ref("counterparties")
                .col("purpose", TEXT, "Назначение платежа")
                .col("bank_ref", TEXT, "Номер операции в банке")
                .col("document_id", BIGINT, "Документ книги").nullable().ref("documents")
                .col("batch_no", INT, "Пакет загрузки")
                .pk("id").unique("bank_account_id", "bank_ref").index("bank_account_id", "line_date"));
        s.add(Table.of("payment_allocations", SETTLE, "Разноска: строка выписки ↔ счёт поставщика или документ "
                        + "покупателю (частично, несколько)").title("Разноска платежей")
                .rows("≈ 0,25 млн")
                .col("id", INT, "Разноска")
                .col("statement_line_id", INT, "Строка выписки").ref("bank_statement_lines")
                .col("supplier_invoice_id", INT, "Счёт поставщика").nullable().ref("supplier_invoices")
                .col("customer_invoice_id", INT, "Документ покупателю").nullable().ref("customer_invoices")
                .col("amount", MONEY, "Сумма, ₽")
                .pk("id").index("statement_line_id"));
        s.add(Table.of("purchase_requests", SETTLE, "Заявки на закупку: ЦФО, кто, статья, сумма, к сроку, статус")
                .title("Заявки на закупку").rows("≈ 26 тыс.")
                .col("id", INT, "Заявка")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("org_unit_id", INT, "ЦФО").ref("org_units")
                .col("requester_id", INT, "Кто подал").ref("employees")
                .col("budget_item_id", SMALLINT, "Статья").ref("budget_items")
                .col("description", TEXT, "Что нужно")
                .col("amount", MONEY, "Сумма, ₽")
                .col("needed_by", DATE, "К сроку")
                .col("created_at", MOMENT, "Подана")
                .col("status", TEXT, "Статус").values("approved", "rejected", "ordered", "cancelled", "pending")
                .pk("id"));
        s.add(Table.of("approvals", SETTLE, "Согласования по матрице полномочий: объект (заявка, договор, счёт, реестр "
                        + "платежей, бюджет, отпуск, ручная операция), шаг, кто, роль, лимит, решение, когда")
                .title("Согласования").rows("≈ 0,2 млн")
                .col("id", INT, "Согласование")
                .col("object_kind", TEXT, "Объект").values("purchase_request", "contract", "supplier_invoice", "payment_batch",
                        "budget_version", "vacation", "manual_entry")
                .col("object_id", BIGINT, "id объекта в своей таблице (реестр платежей — номер пакета)")
                .col("step", SMALLINT, "Шаг")
                .col("approver_id", INT, "Кто").ref("employees")
                .col("role", TEXT, "Роль").values("head", "finance", "cfo", "ceo", "accountant", "treasury", "hr")
                .col("limit_amount", MONEY, "Лимит роли, ₽").nullable()
                .col("decision", TEXT, "Решение").values("approved", "rejected", "returned", "pending")
                .col("requested_at", MOMENT, "Запрошено")
                .col("decided_at", MOMENT, "Решено").nullable()
                .pk("id").index("object_kind", "object_id"));

        // ------------------------------------------------------------------ кадры и зарплата
        s.add(Table.of("positions", PEOPLE, "Должности юрлица: категория, грейд, вид оплаты, вилка оклада по годам")
                .title("Должности").rows("≈ 320")
                .col("id", SMALLINT, "Должность")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("code", TEXT, "Код")
                .col("name", TEXT, "Название")
                .col("category", TEXT, "Категория").values("management", "specialist", "worker", "operator", "engineer",
                        "courier", "contractor")
                .col("grade", SMALLINT, "Грейд")
                .col("pay_kind", TEXT, "Вид оплаты").values("salary", "hourly", "piece", "contract")
                .col("min_2025", MONEY, "Вилка 2025: от, ₽ в месяц (у почасовых — за час)")
                .col("max_2025", MONEY, "Вилка 2025: до")
                .col("min_2026", MONEY, "Вилка 2026: от")
                .col("max_2026", MONEY, "Вилка 2026: до")
                .col("min_2027", MONEY, "Вилка 2027: от")
                .col("max_2027", MONEY, "Вилка 2027: до")
                .pk("id").unique("entity_id", "code"));
        s.add(Table.of("employees", PEOPLE, "Карточки: юрлицо, табельный, имя как в источнике, пол, год рождения, город, "
                        + "адрес, штат или ГПХ, источник и ключ соседа, принят, уволен, прежняя карточка (переход между "
                        + "юрлицами)").title("Сотрудники")
                .rows("≈ 8,5 тыс.")
                .col("id", INT, "Сотрудник (карточка)")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("tab_no", TEXT, "Табельный номер")
                .col("name", TEXT, "Имя — как в источнике («Имя Ф.» у сети и центра поддержки)")
                .col("sex", TEXT, "Пол").nullable().values("m", "f")
                .col("birth_year", SMALLINT, "Год рождения").nullable()
                .col("city_id", INT, "Город — cities.id «Мира»").source("wld-data-v1")
                .col("address", TEXT, "Адрес")
                .col("kind", TEXT, "staff — штат, gph — договор ГПХ").values("staff", "gph")
                .col("dataset", TEXT, "Набор-источник (пусто — порождён)").nullable().values("auc-data-v1", "net-data-v1",
                        "sup-data-v1", "mov-data-v1", "spt-data-v1")
                .col("source_table", TEXT, "Таблица источника").nullable().values("staff", "engineers", "agents", "crew", "referees")
                .col("source_key", TEXT, "Ключ у источника — id строки").nullable()
                .col("hired_on", DATE, "Принят (договор с)")
                .col("left_on", DATE, "Уволен (договор по)").nullable()
                .col("previous_id", INT, "Прежняя карточка в другом юрлице группы").nullable().ref("employees")
                .col("salary_bank", TEXT, "Банк зарплатной карты")
                .pk("id").unique("entity_id", "tab_no").index("source_table", "source_key").check("source", SOURCE_ALL));
        s.add(Table.of("employment_history", PEOPLE, "Кадровая история (SCD2): с — по, подразделение, должность, ставка, "
                        + "оклад или час, график, причина, приказ").title("Кадровая история")
                .rows("≈ 21 тыс.")
                .col("employee_id", INT, "Сотрудник").ref("employees")
                .col("valid_from", DATE, "С")
                .col("valid_to", DATE, "По (пусто — действует)").nullable()
                .col("org_unit_id", INT, "Подразделение").ref("org_units")
                .col("position_id", SMALLINT, "Должность").ref("positions")
                .col("fte", DECIMAL, "Ставка").scale(3, 2)
                .col("salary", MONEY, "Оклад в месяц, ₽").nullable()
                .col("hourly_rate", MONEY, "Тариф за час, ₽").nullable()
                .col("piece_rate", MONEY, "Сдельно: за доставку, ₽").nullable()
                .col("schedule", TEXT, "График").values("5x2", "2x2", "shift", "oncall", "contract")
                .col("reason", TEXT, "Причина записи").values("hire", "transfer", "promotion", "indexation", "contract")
                .col("order_no", TEXT, "Приказ")
                .pk("employee_id", "valid_from"));
        s.add(Table.of("timesheets", PEOPLE, "Табель Т-13 по дням: код (Я, Н, РВ, С, ОТ, Б, К, НН, ДО), часы, ночные, "
                        + "дежурство, источник; выходные без работы не пишутся").title("Табель")
                .rows("≈ 2,3 млн")
                .col("employee_id", INT, "Сотрудник").ref("employees")
                .col("day", DATE, "День")
                .col("code", TEXT, "Код табеля").values("Я", "Н", "РВ", "С", "ОТ", "Б", "К", "НН", "ДО")
                .col("hours", DECIMAL, "Часы").scale(4, 1)
                .col("night_hours", DECIMAL, "Из них ночных").scale(4, 1)
                .col("oncall_hours", DECIMAL, "Дежурство (часов)").scale(4, 1)
                .col("dataset", TEXT, "Набор-источник: смена оператора, дежурство инженера, доставки курьера").nullable()
                        .values("sup-data-v1", "net-data-v1", "sto-data-v1")
                .col("source_table", TEXT, "Таблица источника").nullable().values("shifts", "oncall_shifts", "shipments")
                .col("source_key", TEXT, "Ключ у источника — id строки (пусто у дня курьера: его отправления — в "
                        + "courier_deliveries)").nullable()
                .pk("employee_id", "day").check("source", SOURCE_PAIR + " AND (source_key IS NULL OR source_table IS NOT NULL)"));
        s.add(Table.of("courier_deliveries", PEOPLE, "Отправление «Кременъ» (перевозчик 1) → курьер «Кременъ "
                        + "Доставки», маршрутный лист, попытка").title("Доставки курьеров")
                .rows("≈ 3,9 млн / 0,39 / 39 тыс.")
                .col("shipment_id", BIGINT, "Отправление — shipments.id «Кременъ» (sto-data-v1)").source("sto-data-v1")
                .col("courier_id", INT, "Курьер").ref("employees")
                .col("day", DATE, "День доставки")
                .col("route_sheet", TEXT, "Маршрутный лист")
                .col("attempt", SMALLINT, "Попытка")
                .col("delivered", BOOL, "Вручено")
                .pk("shipment_id"));
        s.add(Table.of("absences", PEOPLE, "Отсутствия: отпуск, больничный, командировка, отпуск по уходу, без "
                        + "сохранения; с — по, дни, средний дневной, оплачено, по графику, рейс").title("Отсутствия")
                .rows("≈ 34 тыс.")
                .col("id", INT, "Отсутствие")
                .col("employee_id", INT, "Сотрудник").ref("employees")
                .col("kind", TEXT, "Вид").values("vacation", "sick", "business_trip", "parental", "unpaid")
                .col("date_from", DATE, "С")
                .col("date_to", DATE, "По")
                .col("days", SMALLINT, "Дней (календарных)")
                .col("avg_daily", MONEY, "Средний дневной заработок, ₽").nullable()
                .col("paid", MONEY, "Начислено работодателем, ₽").nullable()
                .col("scheduled", BOOL, "По графику отпусков")
                .col("flight_id", INT, "Рейс туда — flights.flight_id авиа (air-data-v1)").nullable().source("air-data-v1")
                .pk("id").index("employee_id"));
        s.add(Table.of("payroll_lines", PEOPLE, "Начисления и удержания: месяц, вид, база, ставка, количество, сумма, "
                        + "нарастающая база года, исправляет месяц").title("Начисления")
                .rows("≈ 1 млн")
                .col("id", INT, "Строка")
                .col("employee_id", INT, "Сотрудник").ref("employees")
                .col("month", DATE, "Месяц (первый день)")
                .col("kind", TEXT, "Вид").values("salary", "hourly", "piece", "night", "holiday", "oncall", "bonus_month",
                        "bonus_quarter", "bonus_year", "vacation_pay", "sick_pay", "termination_pay", "gph", "ndfl",
                        "contributions", "injury", "advance", "payout")
                .col("base", MONEY, "База, ₽").nullable()
                .col("rate", DECIMAL, "Ставка, % или тариф").nullable().scale(10, 2)
                .col("quantity", DECIMAL, "Количество (часы, дни, доставки)").nullable().scale(10, 2)
                .col("amount", MONEY, "Сумма, ₽")
                .col("ytd_base", MONEY, "База нарастающим итогом с начала года, ₽").nullable()
                .col("corrects_month", DATE, "Исправляет начисление месяца").nullable()
                .pk("id").index("employee_id", "month"));

        // ------------------------------------------------------------------ активы, аренда, бюджет, закрытие
        s.add(Table.of("fixed_assets", ASSETS, "ОС и НМА: инвентарный номер, вид, источник (узлы сети, банкоматы банка, "
                        + "своё кино), подразделение, введён, стоимость, срок, выбыл").title("ОС и НМА")
                .rows("≈ 6,5 тыс.")
                .col("id", INT, "Объект")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("inventory_no", TEXT, "Инвентарный номер")
                .col("kind", TEXT, "Вид").values("server", "network", "storage", "atm", "warehouse_equipment", "vehicle",
                        "office_equipment", "furniture", "film", "software", "studio_equipment")
                .col("name", TEXT, "Название")
                .col("dataset", TEXT, "Набор-источник (пусто — порождён)").nullable().values("net-data-v1", "bnk-data-v1",
                        "mov-data-v1")
                .col("source_table", TEXT, "Таблица источника: узел сети, банкомат (точка банка), своё кино").nullable()
                        .values("hosts", "merchants", "originals")
                .col("source_key", TEXT, "Ключ у источника — id строки").nullable()
                .col("gl_account", TEXT, "Счёт").ref("gl_accounts")
                .col("org_unit_id", INT, "Подразделение").nullable().ref("org_units")
                .col("placed_on", DATE, "Введён в эксплуатацию (пусто — ещё создаётся: фильм до премьеры)").nullable()
                .col("cost", MONEY, "Первоначальная стоимость, ₽")
                .col("useful_life_months", SMALLINT, "Срок полезного использования, месяцев")
                .col("disposed_on", DATE, "Выбыл").nullable()
                .pk("id").unique("entity_id", "inventory_no").check("source", SOURCE_ALL));
        s.add(Table.of("leases", ASSETS, "Договоры аренды (МСФО 16): арендодатель, объект, площадь, срок, платёж, ставка "
                        + "дисконтирования; право пользования и обязательство на начало").title("Аренда")
                .rows("≈ 60")
                .col("id", SMALLINT, "Аренда")
                .col("entity_id", SMALLINT, "Арендатор").ref("entities")
                .col("counterparty_id", INT, "Арендодатель").ref("counterparties")
                .col("contract_id", INT, "Договор").ref("contracts")
                .col("object", TEXT, "Объект").values("office", "warehouse", "data_center", "contact_center", "stadium_premises",
                        "studio", "bank_branch")
                .col("org_unit_id", INT, "Подразделение").nullable().ref("org_units")
                .col("city_id", INT, "Город — cities.id «Мира»").source("wld-data-v1")
                .col("area_m2", INT, "Площадь, м²")
                .col("start_on", DATE, "Начало")
                .col("end_on", DATE, "Окончание")
                .col("monthly_payment", MONEY, "Платёж в месяц без НДС, ₽")
                .col("discount_rate_pct", DECIMAL, "Ставка дисконтирования, % годовых").scale(5, 2)
                .col("liability_initial", MONEY, "Обязательство на дату начала (или перехода), ₽")
                .col("rou_initial", MONEY, "Право пользования на дату начала, ₽")
                .pk("id"));
        s.add(Table.of("lease_schedule", ASSETS, "График аренды по месяцам: платёж, проценты, основной долг, обязательство "
                        + "на конец, амортизация права пользования, остаток права").title("График аренды")
                .rows("≈ 1,5 тыс.")
                .col("lease_id", SMALLINT, "Аренда").ref("leases")
                .col("month", DATE, "Месяц")
                .col("payment", MONEY, "Платёж без НДС, ₽")
                .col("interest", MONEY, "Проценты, ₽")
                .col("principal", MONEY, "Погашение обязательства, ₽")
                .col("liability_end", MONEY, "Обязательство на конец месяца, ₽")
                .col("rou_depreciation", MONEY, "Амортизация права пользования, ₽")
                .col("rou_end", MONEY, "Право пользования на конец месяца, ₽")
                .pk("lease_id", "month"));
        s.add(Table.of("budget_versions", ASSETS, "Версии бюджета: год, вид (бюджет, прогнозы 3+9, 6+6, 9+3), кем и когда "
                        + "утверждена").title("Версии бюджета")
                .rows("9")
                .col("id", SMALLINT, "Версия")
                .col("year", SMALLINT, "Год")
                .col("kind", TEXT, "Вид").values("budget", "forecast_3_9", "forecast_6_6", "forecast_9_3")
                .col("name", TEXT, "Название")
                .col("status", TEXT, "Статус").values("approved", "draft")
                .col("approved_by", INT, "Утвердил").nullable().ref("employees")
                .col("approved_at", MOMENT, "Утверждена").nullable()
                .pk("id"));
        s.add(Table.of("budget_lines", ASSETS, "Строки бюджета: версия, юрлицо, ЦФО, статья, месяц, сумма")
                .title("Строки бюджета").rows("≈ 0,1 млн")
                .col("version_id", SMALLINT, "Версия").ref("budget_versions")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("org_unit_id", INT, "ЦФО").ref("org_units")
                .col("budget_item_id", SMALLINT, "Статья").ref("budget_items")
                .col("month", DATE, "Месяц")
                .col("amount", MONEY, "Сумма, ₽")
                .pk("version_id", "entity_id", "org_unit_id", "budget_item_id", "month"));
        s.add(Table.of("periods", ASSETS, "Периоды: юрлицо × месяц — статус, мягкое и жёсткое закрытие (дата запрета "
                        + "изменения), переоткрытие, норма дней и часов").title("Периоды")
                .rows("300")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("month", DATE, "Месяц")
                .col("status", TEXT, "Статус на «сейчас»").values("open", "soft_closed", "closed")
                .col("soft_closed_at", MOMENT, "Мягкое закрытие").nullable()
                .col("closed_at", MOMENT, "Жёсткое закрытие (дата запрета изменения)").nullable()
                .col("reopened_at", MOMENT, "Переоткрыт").nullable()
                .col("reclosed_at", MOMENT, "Закрыт снова").nullable()
                .col("work_days", SMALLINT, "Норма рабочих дней")
                .col("work_hours", SMALLINT, "Норма часов (40-часовая неделя)")
                .pk("entity_id", "month"));
        s.add(Table.of("close_tasks", ASSETS, "Чек-лист закрытия: юрлицо, период, задача, порядок, рабочий день плана, "
                        + "начата, сделана, кем, зависит от").title("Задачи закрытия")
                .rows("≈ 7 тыс.")
                .col("id", INT, "Задача")
                .col("entity_id", SMALLINT, "Юрлицо").ref("entities")
                .col("period", DATE, "Период")
                .col("code", TEXT, "Задача").values("bank_statements", "primary_docs", "payroll", "depreciation", "fx_revaluation",
                        "reserves", "ic_reconciliation", "cost_close", "vat", "profit_tax", "close_90_91", "reformation",
                        "reporting", "soft_close", "hard_close")
                .col("seq", SMALLINT, "Порядок")
                .col("planned_workday", SMALLINT, "Рабочий день плана (после конца месяца)")
                .col("started_at", MOMENT, "Начата").nullable()
                .col("done_at", MOMENT, "Сделана").nullable()
                .col("done_by", INT, "Кем").nullable().ref("employees")
                .col("depends_on", INT, "Зависит от задачи").nullable().ref("close_tasks")
                .pk("id").unique("entity_id", "period", "code"));
        s.add(Table.of("reconciliation_acts", ASSETS, "Акты сверки ВГО: стороны, на дату, наш и их остаток, статус")
                .title("Акты сверки").rows("≈ 2,5 тыс.")
                .col("id", INT, "Акт")
                .col("entity_id", SMALLINT, "Кто составил").ref("entities")
                .col("partner_id", SMALLINT, "Вторая сторона").ref("entities")
                .col("as_of", DATE, "На дату")
                .col("our_balance", MONEY, "Наш остаток (плюс — нам должны), ₽")
                .col("their_balance", MONEY, "Их остаток в нашу пользу (по их книге), ₽")
                .col("status", TEXT, "Статус").values("agreed", "disputed", "sent")
                .col("signed_at", MOMENT, "Подписан второй стороной").nullable()
                .pk("id").unique("entity_id", "partner_id", "as_of"));

        // ------------------------------------------------------------------ консолидация
        s.add(Table.of("consolidation_entries", CONS, "Журнал консолидационных корректировок группы (как сделала "
                        + "команда): период, вид, юрлица, строка МСФО, Дт или Кт, кто, когда").title("Корректировки")
                .rows("≈ 25 тыс.")
                .col("id", INT, "Строка корректировки")
                .col("entry_no", INT, "Корректировка")
                .col("period", DATE, "Отчётная дата (конец квартала или года)")
                .col("kind", TEXT, "Вид").values("ic_balance", "ic_turnover", "investment", "nci", "unrealized_profit",
                        "ifrs15", "ifrs16", "dividend", "reclass")
                .col("entity_id", SMALLINT, "Юрлицо").nullable().ref("entities")
                .col("partner_id", SMALLINT, "Партнёр").nullable().ref("entities")
                .col("report_line_id", SMALLINT, "Строка МСФО").ref("report_lines")
                .col("side", TEXT, "D — дебет, C — кредит").values("D", "C")
                .col("amount", MONEY, "Сумма, ₽")
                .col("author_id", INT, "Кто").ref("employees")
                .col("created_at", MOMENT, "Когда")
                .col("comment", TEXT, "Пояснение").nullable()
                .pk("id").index("period", "entry_no"));
        s.add(Table.of("reported_figures", CONS, "«Официальные цифры» как поданы: рамка, форма, юрлицо или группа, "
                        + "период, строка, сумма, подана, версия (уточнённые)").title("Поданные цифры")
                .rows("≈ 40 тыс.")
                .col("id", INT, "Цифра")
                .col("framework", TEXT, "Рамка").values("ras", "ifrs", "tax")
                .col("form", TEXT, "Форма").values("balance", "pl", "vat", "profit", "ndfl_6", "rsv")
                .col("entity_id", SMALLINT, "Юрлицо (пусто — группа)").nullable().ref("entities")
                .col("period_end", DATE, "Конец периода")
                .col("period_kind", TEXT, "Период").values("month", "quarter", "half", "nine_months", "year")
                .col("report_line_id", SMALLINT, "Строка").ref("report_lines")
                .col("amount", MONEY, "Сумма, ₽")
                .col("filed_at", MOMENT, "Подана")
                .col("version", SMALLINT, "Версия: 0 — первичная, дальше — уточнённые")
                .pk("id").index("entity_id", "period_end"));
        return s;
    }
}
