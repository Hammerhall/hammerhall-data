# hld-data-v1 — поля

### Группа: юрлица, доли, счета, подразделения, контрагенты, договоры

#### `entities` — Юрлица группы: код, название, форма, набор соседей, роль, реквизиты (заведомо ненастоящие), режим налогообложения, город, дата регистрации, уставный капитал

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Юрлицо | генератор |
| `code` | text |  | Код: `bilskirnir`, `kremen`, `kremen_delivery`, `draupnir`, `svartalfheim`, `svart_prod`, `vigrid`, `odin`, `nine`, `hvergelmir`, `grotti`, `fensalir` | генератор |
| `name` | text |  | Полное название | генератор |
| `legal_form` | text |  | Организационно-правовая форма: `АО`, `ООО` | генератор |
| `role` | text |  | Роль в группе: `holding`, `retail`, `delivery`, `bank`, `streaming`, `production`, `games`, `auction`, `league`, `cloud`, `exchange`, `shared_services` | генератор |
| `dataset` | text | да | Набор этого репозитория, чьи операции — книга юрлица | генератор |
| `inn` | text |  | ИНН (10 цифр; код региона и инспекции 00, контрольная цифра неверна) | генератор |
| `kpp` | text |  | КПП (код инспекции 0000) | генератор |
| `ogrn` | text |  | ОГРН (13 цифр; код региона 00, контрольная цифра неверна) | генератор |
| `tax_regime` | text |  | Режим: osn — общий, osn_it — аккредитованная IT-компания: `osn`, `osn_it` | генератор |
| `city_id` | int |  | Город регистрации — cities.id набора «Мир» (wld-data-v1) | wld-data-v1 |
| `address` | text |  | Адрес (город «Мира» и улица из словаря) | генератор |
| `registered_on` | date |  | Зарегистрировано | генератор |
| `charter_capital` | money |  | Уставный капитал, ₽ | генератор |
| `doc_prefix` | text |  | Префикс номеров документов | генератор |

#### `ownership` — Доли в капитале: кто, кого, %, с — по, стоимость вложения; владелец вне группы — неконтролирующая доля

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Доля | генератор |
| `owner_id` | smallint → `entities` | да | Владелец — юрлицо группы; пусто — участник вне группы | генератор |
| `owner_name` | text | да | Владелец вне группы | генератор |
| `owned_id` | smallint → `entities` |  | Чья доля | генератор |
| `share_pct` | decimal |  | Доля, % | генератор |
| `valid_from` | date |  | С | генератор |
| `valid_to` | date | да | По (пусто — действует) | генератор |
| `investment_cost` | money |  | Стоимость вложения у владельца, ₽ | генератор |

#### `bank_accounts` — Счета юрлиц: банк, БИК, номер (20 цифр, ключ неверен), валюта, вид, счёт плана, открыт, закрыт

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Счёт | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `bank_id` | smallint | да | Банк — banks.id банка «Драупнир» (bnk-data-v1); пусто — расчётный центр (корсчёт «Драупнира») | bnk-data-v1 |
| `bank_name` | text |  | Банк: название как в bnk-data-v1 (banks.name) или расчётный центр | генератор |
| `bik` | text |  | БИК (начинается с 00 — ненастоящий) | генератор |
| `number` | text |  | Номер счёта | генератор |
| `currency` | text |  | Валюта: `RUB`, `USD`, `EUR`, `CNY` | генератор |
| `kind` | text |  | Вид: settlement — расчётный, currency — валютный, special — специальный, correspondent — корреспондентский: `settlement`, `currency`, `special`, `correspondent` | генератор |
| `gl_account` | text → `gl_accounts` |  | Счёт плана | генератор |
| `opened_on` | date |  | Открыт | генератор |
| `closed_on` | date | да | Закрыт | генератор |

#### `org_units` — Подразделения: дерево по юрлицу (дирекция → департамент → отдел → группа; склад, офис, отделение, ЦОД, площадка) с видом ЦФО; источник — ключ соседа

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Подразделение | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `parent_id` | int → `org_units` | да | Родитель (пусто — корень юрлица) | генератор |
| `kind` | text |  | Вид: `company`, `directorate`, `department`, `division`, `team`, `warehouse`, `office`, `branch`, `data_center`, `contact_site`, `studio` | генератор |
| `code` | text |  | Код | генератор |
| `name` | text |  | Название | генератор |
| `cfo_kind` | text |  | Вид ЦФО: revenue — доходов, cost — затрат, profit — прибыли, investment — инвестиций: `revenue`, `cost`, `profit`, `investment` | генератор |
| `city_id` | int | да | Город — cities.id «Мира» | wld-data-v1 |
| `dataset` | text | да | Набор-источник: склад «Кременъ», офис и отдел аукциона, команда и ЦОД сети, площадка центра поддержки: `sto-data-v1`, `auc-data-v1`, `net-data-v1`, `sup-data-v1` | генератор |
| `source_table` | text | да | Таблица источника: `warehouses`, `offices`, `departments`, `teams`, `sites` | генератор |
| `source_key` | text | да | Ключ у источника — id строки | генератор |
| `valid_from` | date |  | С | генератор |
| `valid_to` | date | да | По | генератор |
| `head_id` | int → `employees` | да | Руководитель | генератор |

#### `counterparties` — Контрагенты: вид, название, реквизиты (ненастоящие), адрес, банк и счёт, источник и ключ соседа, юрлицо группы (ВГО)

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Контрагент | генератор |
| `kind` | text |  | Вид: `group`, `supplier`, `seller`, `carrier`, `pickup_partner`, `club`, `b2b_customer`, `retail`, `landlord`, `licensor`, `platform`, `hosting`, `airline`, `telecom`, `advertising`, `audit`, `utilities`, `software`, `equipment`, `minority`, `authority`, `unidentified` | генератор |
| `name` | text |  | Название | генератор |
| `legal_form` | text |  | Форма: `АО`, `ООО`, `ИП`, `foreign`, `other` | генератор |
| `inn` | text | да | ИНН (ненастоящий; у ИП — 12 цифр) | генератор |
| `kpp` | text | да | КПП | генератор |
| `ogrn` | text | да | ОГРН или ОГРНИП (ненастоящий) | генератор |
| `country_code` | text |  | Страна ISO 3166-1 alpha-3 | генератор |
| `city_id` | int | да | Город — cities.id «Мира» | wld-data-v1 |
| `address` | text | да | Адрес | генератор |
| `bank_name` | text | да | Банк | генератор |
| `bik` | text | да | БИК банка (ненастоящий) | генератор |
| `bank_account` | text | да | Счёт (20 цифр, ключ неверен) | генератор |
| `dataset` | text | да | Набор-источник (поставщики, продавцы, перевозчики, пункты выдачи, покупатели B2B «Кременъ»; клубы лиги; авиакомпания — точка банка): `sto-data-v1`, `spt-data-v1`, `bnk-data-v1` | генератор |
| `source_table` | text | да | Таблица источника: `suppliers`, `sellers`, `carriers`, `warehouses`, `customers`, `clubs`, `merchants` | генератор |
| `source_key` | text | да | Ключ у источника — id строки | генератор |
| `entity_id` | smallint → `entities` | да | Если это юрлицо группы — какое | генератор |

#### `contracts` — Договоры: юрлицо, контрагент, вид, номер, срок, валюта, отсрочка, тариф, лимит, статус

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Договор | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `counterparty_id` | int → `counterparties` |  | Контрагент | генератор |
| `kind` | text |  | Вид: `supply`, `agency_seller`, `carriage`, `pickup`, `agency_clubs`, `lease`, `license`, `services`, `ic_services`, `ic_loan`, `sale_b2b`, `platform`, `acquiring`, `hosting`, `advertising`, `audit`, `telecom`, `software`, `utilities`, `travel`, `charter` | генератор |
| `number` | text |  | Номер | генератор |
| `signed_on` | date |  | Подписан | генератор |
| `valid_to` | date | да | Действует по (пусто — бессрочно) | генератор |
| `currency` | text |  | Валюта: `RUB`, `USD`, `EUR`, `CNY`, `GBP`, `KZT`, `AED`, `BRL`, `TRY`, `BYN`, `UZS`, `AMD`, `SEK`, `BTC`, `ETH`, `USDT`, `LINK`, `UNI`, `SHIB`, `MKR`, `AAVE` | генератор |
| `payment_days` | smallint |  | Отсрочка оплаты, дней | генератор |
| `rate_pct` | decimal | да | Тариф, % (комиссия, ставка) | генератор |
| `credit_limit` | money | да | Лимит, ₽ | генератор |
| `status` | text |  | Статус на «сейчас»: `active`, `expired`, `terminated` | генератор |

### Учёт: план счетов, строки отчётности, статьи, периоды, курсы, ставки

#### `gl_accounts` — План счетов группы (94н, субсчета; банковские — внутри): код, название, активный или пассивный, раздел, виды субконто, валютный, количественный

Ключ — `code`; строки упорядочены по `code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `code` | text |  | Код счёта | генератор |
| `parent_code` | text → `gl_accounts` | да | Родитель | генератор |
| `name` | text |  | Название | генератор |
| `nature` | text |  | Вид: `active`, `passive`, `active_passive` | генератор |
| `section` | text |  | Раздел плана: `I`, `II`, `III`, `IV`, `V`, `VI`, `VII`, `VIII`, `off_balance` | генератор |
| `subconto1` | text | да | Субконто 1: `asset`, `cfo`, `prod`, `cp`, `ct`, `doc`, `item`, `emp` | генератор |
| `subconto2` | text | да | Субконто 2: `asset`, `cfo`, `prod`, `cp`, `ct`, `doc`, `item`, `emp` | генератор |
| `subconto3` | text | да | Субконто 3: `asset`, `cfo`, `prod`, `cp`, `ct`, `doc`, `item`, `emp` | генератор |
| `is_currency` | bool |  | Валютный | генератор |
| `is_quantity` | bool |  | Количественный | генератор |
| `is_bank` | bool |  | Банковский субсчёт | генератор |
| `postable` | bool |  | Для проводок (нет субсчетов, не забалансовый) | генератор |

#### `report_lines` — Строки отчётности: РСБУ (коды 1110 … 2400), МСФО группы, налоговые формы (итоги) — деревом

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Строка | генератор |
| `framework` | text |  | Рамка: `ras_bs`, `ras_pl`, `ifrs_bs`, `ifrs_pl`, `tax_vat`, `tax_profit`, `tax_ndfl`, `tax_rsv` | генератор |
| `code` | text |  | Код строки | генератор |
| `parent_id` | smallint → `report_lines` | да | Родитель | генератор |
| `name` | text |  | Название | генератор |
| `is_total` | bool |  | Итог по детям | генератор |

#### `account_mapping` — Счёт → строка отчётности по каждой рамке; у счетов с двусторонним сальдо — по строке на знак

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Правило | генератор |
| `account` | text → `gl_accounts` |  | Счёт | генератор |
| `framework` | text |  | Рамка: `ras_bs`, `ras_pl`, `ifrs_bs`, `ifrs_pl` | генератор |
| `balance` | text | да | При каком сальдо (пусто — при любом): `debit`, `credit` | генератор |
| `report_line_id` | smallint → `report_lines` |  | Строка | генератор |

#### `budget_items` — Статьи бюджета (БДР и БДДС) деревом; статья — субконто проводок

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Статья | генератор |
| `parent_id` | smallint → `budget_items` | да | Родитель | генератор |
| `code` | text |  | Код | генератор |
| `name` | text |  | Название | генератор |
| `kind` | text |  | Вид: `group`, `bdr_income`, `bdr_expense`, `bdds_in`, `bdds_out` | генератор |

#### `fx_rates` — Курсы: день × валюта, ₽ за единицу — банка «Драупнир» как есть; пять валют игры — свои

Ключ — `day, currency`; строки упорядочены по `day, currency`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `day` | date |  | День | генератор |
| `currency` | text |  | Валюта | генератор |
| `rub_per_unit` | decimal |  | Рублей за единицу | генератор |
| `source` | text |  | Откуда: bnk — bnk-data-v1 (fx_rates), own — свой ряд: `bnk`, `own` | генератор |

#### `tax_rates` — Ставки и пороги: налог × вариант × порог — ставка, сумма, с — по, основание

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Ставка | генератор |
| `tax` | text |  | Налог: `vat`, `profit`, `ndfl`, `contributions`, `contributions_it`, `injury`, `contribution_base`, `mrot`, `acquiring` | генератор |
| `variant` | text |  | Вариант | генератор |
| `threshold` | money | да | Порог (с какой суммы в год), ₽ | генератор |
| `rate_pct` | decimal | да | Ставка, % | генератор |
| `amount` | money | да | Сумма (база, МРОТ), ₽ | генератор |
| `valid_from` | date |  | С | генератор |
| `valid_to` | date | да | По | генератор |
| `basis` | text |  | Основание | генератор |

### Книга: документы, проводки, журнал документов

#### `documents` — Документы: вид, юрлицо, номер, дата, момент проведения, период, статус, контрагент, договор, сумма, НДС, валюта, источник (набор, таблица, ключ), автор, исправляет, сводный (за сколько документов)

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Документ — по периоду и дате | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `kind` | text |  | Вид: `opening`, `sale`, `sale_b2b`, `payment_in`, `refund`, `customer_return`, `acquiring`, `goods_receipt`, `service_receipt`, `payment_out`, `agent_report`, `consignor_report`, `auction_invoice`, `writeoff`, `revenue_recognition`, `code_report`, `royalty`, `production_cost`, `asset_commissioning`, `game_sale`, `platform_report`, `ticket_order`, `bank_day`, `bank_mirror`, `bank_interest`, `bank_reserve`, `exchange_day`, `exchange_fiat`, `ic_sale`, `ic_purchase`, `payroll`, `payroll_payment`, `gph_act`, `advance_report`, `tax_payment`, `depreciation`, `fx_revaluation`, `vat_close`, `month_close`, `year_close`, `dividend`, `loan`, `loan_interest`, `manual`, `correction`, `currency_purchase` | генератор |
| `number` | text |  | Номер (серия юрлица и вида, год) | генератор |
| `doc_date` | date |  | Дата документа (учётная) | генератор |
| `event_at` | moment |  | Момент события у источника | генератор |
| `posted_at` | moment | да | Проведён | генератор |
| `period` | date |  | Период (первый день месяца) | генератор |
| `status` | text |  | Статус: `posted`, `unposted`, `deleted` | генератор |
| `counterparty_id` | int → `counterparties` | да | Контрагент | генератор |
| `contract_id` | int → `contracts` | да | Договор | генератор |
| `amount` | money |  | Сумма документа, ₽ | генератор |
| `vat` | money | да | НДС, ₽ | генератор |
| `currency` | text |  | Валюта документа: `RUB`, `USD`, `EUR`, `CNY`, `GBP`, `KZT`, `AED`, `BRL`, `TRY`, `BYN`, `UZS`, `AMD`, `SEK`, `BTC`, `ETH`, `USDT`, `LINK`, `UNI`, `SHIB`, `MKR`, `AAVE` | генератор |
| `currency_amount` | decimal | да | Сумма в валюте документа | генератор |
| `dataset` | text | да | Набор-источник: `sto-data-v1`, `auc-data-v1`, `mov-data-v1`, `gam-data-v1`, `spt-data-v1`, `bnk-data-v1`, `crp-data-v1` | генератор |
| `source_table` | text | да | Таблица источника: `orders`, `payments`, `returns`, `sellers`, `stock_movements`, `invoices`, `settlements`, `purchases`, `ticket_orders`, `clubs`, `account_entries`, `trades`, `withdrawals`, `custody_moves`, `fiat_transfers` | генератор |
| `source_key` | text | да | Ключ у источника — id строки (пусто — сводный документ) | генератор |
| `author_kind` | text |  | Кто провёл: integration — обмен с системой бизнеса, user — сотрудник, routine — регламентная операция: `integration`, `user`, `routine` | генератор |
| `author_id` | int → `employees` | да | Сотрудник-автор | генератор |
| `corrects_id` | bigint → `documents` | да | Исправляет документ | генератор |
| `summary_count` | int | да | Сводный: за сколько документов источника (пусто — по одному) | генератор |
| `comment` | text | да | Комментарий | генератор |

#### `gl_lines` — Проводки построчно: у проводки (entry_no) одна сторона — одна строка; юрлицо, дата, счёт, Дт или Кт, сумма ₽, валюта, количество, субконто, партнёр ВГО, строка источника (набор, таблица, ключ)

Ключ — `document_id, line_no`; строки упорядочены по `document_id, line_no`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `document_id` | bigint → `documents` |  | Документ | генератор |
| `line_no` | int |  | Строка документа | генератор |
| `entry_no` | smallint |  | Проводка внутри документа | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `line_date` | date |  | Дата | генератор |
| `account` | text → `gl_accounts` |  | Счёт | генератор |
| `side` | text |  | D — дебет, C — кредит: `D`, `C` | генератор |
| `amount` | money |  | Сумма, ₽ (сторно — с минусом) | генератор |
| `currency` | text | да | Валюта (у валютных и количественных): `RUB`, `USD`, `EUR`, `CNY`, `GBP`, `KZT`, `AED`, `BRL`, `TRY`, `BYN`, `UZS`, `AMD`, `SEK`, `BTC`, `ETH`, `USDT`, `LINK`, `UNI`, `SHIB`, `MKR`, `AAVE` | генератор |
| `currency_amount` | decimal | да | Сумма в валюте | генератор |
| `quantity` | decimal | да | Количество | генератор |
| `counterparty_id` | int → `counterparties` | да | Контрагент | генератор |
| `contract_id` | int → `contracts` | да | Договор | генератор |
| `org_unit_id` | int → `org_units` | да | Подразделение (ЦФО) | генератор |
| `employee_id` | int → `employees` | да | Сотрудник | генератор |
| `budget_item_id` | smallint → `budget_items` | да | Статья | генератор |
| `asset_id` | int → `fixed_assets` | да | ОС или НМА | генератор |
| `ic_entity_id` | smallint → `entities` | да | Партнёр ВГО — юрлицо группы | генератор |
| `dataset` | text | да | Набор строки источника: `sto-data-v1`, `auc-data-v1`, `mov-data-v1`, `gam-data-v1`, `spt-data-v1`, `bnk-data-v1`, `crp-data-v1` | генератор |
| `source_table` | text | да | Таблица строки источника: заказ у оплаты, продавец 3P и товар у реализации, счёт аукциона у оплаты, …: `orders`, `products`, `sellers`, `returns`, `payments`, `invoices`, `settlements`, `purchases`, `ticket_orders` | генератор |
| `source_key` | text | да | Ключ строки источника — id строки | генератор |

#### `document_events` — Журнал документа: создан, проведён, распроведён, изменён, помечен на удаление; кто, когда, статус периода — у ручных, закупочных, ВГО, зарплатных и регламентных

Ключ — `document_id, seq`; строки упорядочены по `document_id, seq`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `document_id` | bigint → `documents` |  | Документ | генератор |
| `seq` | smallint |  | Номер события | генератор |
| `event` | text |  | Событие: `created`, `posted`, `unposted`, `changed`, `deleted` | генератор |
| `at` | moment |  | Когда | генератор |
| `employee_id` | int → `employees` | да | Кто (пусто — регламентное задание) | генератор |
| `period_status` | text |  | Статус периода документа в этот момент: `open`, `soft_closed`, `closed` | генератор |

### Расчёты: счета поставщиков и покупателям, выписки, заявки, согласования

#### `supplier_invoices` — Счета и УПД поставщиков: входящий номер, дата, получен, сумма, НДС, срок, заказ, заявка, статус, документ поступления

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Счёт поставщика | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо-покупатель | генератор |
| `counterparty_id` | int → `counterparties` |  | Поставщик | генератор |
| `contract_id` | int → `contracts` |  | Договор | генератор |
| `kind` | text |  | Что поставлено: `goods`, `services`, `rent`, `intragroup`, `assets`, `travel` | генератор |
| `number` | text |  | Входящий номер (как у поставщика) | генератор |
| `invoice_date` | date |  | Дата счёта | генератор |
| `received_at` | moment |  | Получен | генератор |
| `amount` | money |  | Сумма с НДС, ₽ | генератор |
| `vat` | money |  | НДС, ₽ | генератор |
| `currency` | text |  | Валюта: `RUB`, `USD`, `EUR`, `CNY`, `GBP`, `KZT`, `AED`, `BRL`, `TRY`, `BYN`, `UZS`, `AMD`, `SEK`, `BTC`, `ETH`, `USDT`, `LINK`, `UNI`, `SHIB`, `MKR`, `AAVE` | генератор |
| `due_on` | date |  | Срок оплаты | генератор |
| `purchase_order` | text | да | Заказ поставщику у источника (sto-data-v1 purchase_orders.id) | генератор |
| `request_id` | int → `purchase_requests` | да | Заявка на закупку | генератор |
| `status` | text |  | Статус на «сейчас»: `open`, `paid`, `part_paid`, `overpaid`, `cancelled` | генератор |
| `document_id` | bigint → `documents` | да | Документ поступления | генератор |

#### `supplier_invoice_lines` — Строки счёта поставщика: товар (sto-data-v1 products.id) или услуга, количество, цена, ставка НДС, статья, подразделение

Ключ — `invoice_id, line_no`; строки упорядочены по `invoice_id, line_no`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `invoice_id` | int → `supplier_invoices` |  | Счёт | генератор |
| `line_no` | smallint |  | Строка | генератор |
| `product_id` | int | да | Товар — products.id «Кременъ» (sto-data-v1) | sto-data-v1 |
| `batch_id` | int | да | Партия у источника (sto-data-v1 batches.id) | sto-data-v1 |
| `description` | text |  | Товар или услуга | генератор |
| `quantity` | decimal |  | Количество | генератор |
| `price` | money |  | Цена без НДС, ₽ | генератор |
| `amount` | money |  | Сумма без НДС, ₽ | генератор |
| `vat_rate` | smallint |  | Ставка НДС, % | генератор |
| `vat` | money |  | НДС, ₽ | генератор |
| `budget_item_id` | smallint → `budget_items` |  | Статья | генератор |
| `org_unit_id` | int → `org_units` | да | Подразделение | генератор |

#### `customer_invoices` — Документы покупателям: УПД B2B, акты ВГО, отчёты агента клубам, корректировочные

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Документ покупателю | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо-продавец | генератор |
| `counterparty_id` | int → `counterparties` |  | Покупатель | генератор |
| `contract_id` | int → `contracts` | да | Договор | генератор |
| `kind` | text |  | Вид: `upd_b2b`, `ic_act`, `agent_report`, `correction` | генератор |
| `number` | text |  | Номер | генератор |
| `invoice_date` | date |  | Дата | генератор |
| `amount` | money |  | Сумма с НДС, ₽ | генератор |
| `vat` | money |  | НДС, ₽ | генератор |
| `currency` | text |  | Валюта: `RUB`, `USD`, `EUR`, `CNY`, `GBP`, `KZT`, `AED`, `BRL`, `TRY`, `BYN`, `UZS`, `AMD`, `SEK`, `BTC`, `ETH`, `USDT`, `LINK`, `UNI`, `SHIB`, `MKR`, `AAVE` | генератор |
| `due_on` | date | да | Срок оплаты | генератор |
| `status` | text |  | Статус на «сейчас»: `open`, `paid`, `part_paid`, `settled` | генератор |
| `corrects_id` | int → `customer_invoices` | да | Корректирует документ | генератор |
| `document_id` | bigint → `documents` | да | Документ книги | генератор |

#### `customer_invoice_lines` — Строки документа покупателю

Ключ — `invoice_id, line_no`; строки упорядочены по `invoice_id, line_no`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `invoice_id` | int → `customer_invoices` |  | Документ | генератор |
| `line_no` | smallint |  | Строка | генератор |
| `description` | text |  | Товар или услуга | генератор |
| `product_id` | int | да | Товар — products.id «Кременъ» (sto-data-v1) | sto-data-v1 |
| `quantity` | decimal |  | Количество | генератор |
| `price` | money |  | Цена без НДС, ₽ | генератор |
| `amount` | money |  | Сумма без НДС, ₽ | генератор |
| `vat_rate` | smallint |  | Ставка НДС, % | генератор |
| `vat` | money |  | НДС, ₽ | генератор |

#### `bank_statement_lines` — Выписки: счёт, дата, приход или расход, сумма, контрагент как в выписке (с ошибками), найден ли, назначение, номер в банке (ключ идемпотентности), документ, пакет загрузки

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Строка выписки | генератор |
| `bank_account_id` | smallint → `bank_accounts` |  | Счёт | генератор |
| `line_date` | date |  | Дата | генератор |
| `booked_at` | moment |  | Момент операции в банке | генератор |
| `direction` | text |  | in — поступление, out — списание: `in`, `out` | генератор |
| `amount` | money |  | Сумма в валюте счёта | генератор |
| `payer_payee` | text |  | Плательщик или получатель — как в выписке | генератор |
| `counterparty_id` | int → `counterparties` | да | Контрагент, найденный при загрузке (пусто — не найден) | генератор |
| `purpose` | text |  | Назначение платежа | генератор |
| `bank_ref` | text |  | Номер операции в банке | генератор |
| `document_id` | bigint → `documents` | да | Документ книги | генератор |
| `batch_no` | int |  | Пакет загрузки | генератор |

#### `payment_allocations` — Разноска: строка выписки ↔ счёт поставщика или документ покупателю (частично, несколько)

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Разноска | генератор |
| `statement_line_id` | int → `bank_statement_lines` |  | Строка выписки | генератор |
| `supplier_invoice_id` | int → `supplier_invoices` | да | Счёт поставщика | генератор |
| `customer_invoice_id` | int → `customer_invoices` | да | Документ покупателю | генератор |
| `amount` | money |  | Сумма, ₽ | генератор |

#### `purchase_requests` — Заявки на закупку: ЦФО, кто, статья, сумма, к сроку, статус

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Заявка | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `org_unit_id` | int → `org_units` |  | ЦФО | генератор |
| `requester_id` | int → `employees` |  | Кто подал | генератор |
| `budget_item_id` | smallint → `budget_items` |  | Статья | генератор |
| `description` | text |  | Что нужно | генератор |
| `amount` | money |  | Сумма, ₽ | генератор |
| `needed_by` | date |  | К сроку | генератор |
| `created_at` | moment |  | Подана | генератор |
| `status` | text |  | Статус: `approved`, `rejected`, `ordered`, `cancelled`, `pending` | генератор |

#### `approvals` — Согласования по матрице полномочий: объект (заявка, договор, счёт, реестр платежей, бюджет, отпуск, ручная операция), шаг, кто, роль, лимит, решение, когда

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Согласование | генератор |
| `object_kind` | text |  | Объект: `purchase_request`, `contract`, `supplier_invoice`, `payment_batch`, `budget_version`, `vacation`, `manual_entry` | генератор |
| `object_id` | bigint |  | id объекта в своей таблице (реестр платежей — номер пакета) | генератор |
| `step` | smallint |  | Шаг | генератор |
| `approver_id` | int → `employees` |  | Кто | генератор |
| `role` | text |  | Роль: `head`, `finance`, `cfo`, `ceo`, `accountant`, `treasury`, `hr` | генератор |
| `limit_amount` | money | да | Лимит роли, ₽ | генератор |
| `decision` | text |  | Решение: `approved`, `rejected`, `returned`, `pending` | генератор |
| `requested_at` | moment |  | Запрошено | генератор |
| `decided_at` | moment | да | Решено | генератор |

### Кадры и зарплата: сотрудники, должности, история, табель, отсутствия, начисления

#### `positions` — Должности юрлица: категория, грейд, вид оплаты, вилка оклада по годам

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Должность | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `code` | text |  | Код | генератор |
| `name` | text |  | Название | генератор |
| `category` | text |  | Категория: `management`, `specialist`, `worker`, `operator`, `engineer`, `courier`, `contractor` | генератор |
| `grade` | smallint |  | Грейд | генератор |
| `pay_kind` | text |  | Вид оплаты: `salary`, `hourly`, `piece`, `contract` | генератор |
| `min_2025` | money |  | Вилка 2025: от, ₽ в месяц (у почасовых — за час) | генератор |
| `max_2025` | money |  | Вилка 2025: до | генератор |
| `min_2026` | money |  | Вилка 2026: от | генератор |
| `max_2026` | money |  | Вилка 2026: до | генератор |
| `min_2027` | money |  | Вилка 2027: от | генератор |
| `max_2027` | money |  | Вилка 2027: до | генератор |

#### `employees` — Карточки: юрлицо, табельный, имя как в источнике, пол, год рождения, город, адрес, штат или ГПХ, источник и ключ соседа, принят, уволен, прежняя карточка (переход между юрлицами)

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Сотрудник (карточка) | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `tab_no` | text |  | Табельный номер | генератор |
| `name` | text |  | Имя — как в источнике («Имя Ф.» у сети и центра поддержки) | генератор |
| `sex` | text | да | Пол: `m`, `f` | генератор |
| `birth_year` | smallint | да | Год рождения | генератор |
| `city_id` | int |  | Город — cities.id «Мира» | wld-data-v1 |
| `address` | text |  | Адрес | генератор |
| `kind` | text |  | staff — штат, gph — договор ГПХ: `staff`, `gph` | генератор |
| `dataset` | text | да | Набор-источник (пусто — порождён): `auc-data-v1`, `net-data-v1`, `sup-data-v1`, `mov-data-v1`, `spt-data-v1` | генератор |
| `source_table` | text | да | Таблица источника: `staff`, `engineers`, `agents`, `crew`, `referees` | генератор |
| `source_key` | text | да | Ключ у источника — id строки | генератор |
| `hired_on` | date |  | Принят (договор с) | генератор |
| `left_on` | date | да | Уволен (договор по) | генератор |
| `previous_id` | int → `employees` | да | Прежняя карточка в другом юрлице группы | генератор |
| `salary_bank` | text |  | Банк зарплатной карты | генератор |

#### `employment_history` — Кадровая история (SCD2): с — по, подразделение, должность, ставка, оклад или час, график, причина, приказ

Ключ — `employee_id, valid_from`; строки упорядочены по `employee_id, valid_from`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `employee_id` | int → `employees` |  | Сотрудник | генератор |
| `valid_from` | date |  | С | генератор |
| `valid_to` | date | да | По (пусто — действует) | генератор |
| `org_unit_id` | int → `org_units` |  | Подразделение | генератор |
| `position_id` | smallint → `positions` |  | Должность | генератор |
| `fte` | decimal |  | Ставка | генератор |
| `salary` | money | да | Оклад в месяц, ₽ | генератор |
| `hourly_rate` | money | да | Тариф за час, ₽ | генератор |
| `piece_rate` | money | да | Сдельно: за доставку, ₽ | генератор |
| `schedule` | text |  | График: `5x2`, `2x2`, `shift`, `oncall`, `contract` | генератор |
| `reason` | text |  | Причина записи: `hire`, `transfer`, `promotion`, `indexation`, `contract` | генератор |
| `order_no` | text |  | Приказ | генератор |

#### `timesheets` — Табель Т-13 по дням: код (Я, Н, РВ, С, ОТ, Б, К, НН, ДО), часы, ночные, дежурство, источник; выходные без работы не пишутся

Ключ — `employee_id, day`; строки упорядочены по `employee_id, day`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `employee_id` | int → `employees` |  | Сотрудник | генератор |
| `day` | date |  | День | генератор |
| `code` | text |  | Код табеля: `Я`, `Н`, `РВ`, `С`, `ОТ`, `Б`, `К`, `НН`, `ДО` | генератор |
| `hours` | decimal |  | Часы | генератор |
| `night_hours` | decimal |  | Из них ночных | генератор |
| `oncall_hours` | decimal |  | Дежурство (часов) | генератор |
| `dataset` | text | да | Набор-источник: смена оператора, дежурство инженера, доставки курьера: `sup-data-v1`, `net-data-v1`, `sto-data-v1` | генератор |
| `source_table` | text | да | Таблица источника: `shifts`, `oncall_shifts`, `shipments` | генератор |
| `source_key` | text | да | Ключ у источника — id строки (пусто у дня курьера: его отправления — в courier_deliveries) | генератор |

#### `courier_deliveries` — Отправление «Кременъ» (перевозчик 1) → курьер «Кременъ Доставки», маршрутный лист, попытка

Ключ — `shipment_id`; строки упорядочены по `shipment_id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `shipment_id` | bigint |  | Отправление — shipments.id «Кременъ» (sto-data-v1) | sto-data-v1 |
| `courier_id` | int → `employees` |  | Курьер | генератор |
| `day` | date |  | День доставки | генератор |
| `route_sheet` | text |  | Маршрутный лист | генератор |
| `attempt` | smallint |  | Попытка | генератор |
| `delivered` | bool |  | Вручено | генератор |

#### `absences` — Отсутствия: отпуск, больничный, командировка, отпуск по уходу, без сохранения; с — по, дни, средний дневной, оплачено, по графику, рейс

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Отсутствие | генератор |
| `employee_id` | int → `employees` |  | Сотрудник | генератор |
| `kind` | text |  | Вид: `vacation`, `sick`, `business_trip`, `parental`, `unpaid` | генератор |
| `date_from` | date |  | С | генератор |
| `date_to` | date |  | По | генератор |
| `days` | smallint |  | Дней (календарных) | генератор |
| `avg_daily` | money | да | Средний дневной заработок, ₽ | генератор |
| `paid` | money | да | Начислено работодателем, ₽ | генератор |
| `scheduled` | bool |  | По графику отпусков | генератор |
| `flight_id` | int | да | Рейс туда — flights.flight_id авиа (air-data-v1) | air-data-v1 |

#### `payroll_lines` — Начисления и удержания: месяц, вид, база, ставка, количество, сумма, нарастающая база года, исправляет месяц

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Строка | генератор |
| `employee_id` | int → `employees` |  | Сотрудник | генератор |
| `month` | date |  | Месяц (первый день) | генератор |
| `kind` | text |  | Вид: `salary`, `hourly`, `piece`, `night`, `holiday`, `oncall`, `bonus_month`, `bonus_quarter`, `bonus_year`, `vacation_pay`, `sick_pay`, `termination_pay`, `gph`, `ndfl`, `contributions`, `injury`, `advance`, `payout` | генератор |
| `base` | money | да | База, ₽ | генератор |
| `rate` | decimal | да | Ставка, % или тариф | генератор |
| `quantity` | decimal | да | Количество (часы, дни, доставки) | генератор |
| `amount` | money |  | Сумма, ₽ | генератор |
| `ytd_base` | money | да | База нарастающим итогом с начала года, ₽ | генератор |
| `corrects_month` | date | да | Исправляет начисление месяца | генератор |

### Активы, аренда, бюджет, закрытие: ОС и НМА, аренда, бюджеты, задачи закрытия, акты сверки

#### `fixed_assets` — ОС и НМА: инвентарный номер, вид, источник (узлы сети, банкоматы банка, своё кино), подразделение, введён, стоимость, срок, выбыл

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Объект | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `inventory_no` | text |  | Инвентарный номер | генератор |
| `kind` | text |  | Вид: `server`, `network`, `storage`, `atm`, `warehouse_equipment`, `vehicle`, `office_equipment`, `furniture`, `film`, `software`, `studio_equipment` | генератор |
| `name` | text |  | Название | генератор |
| `dataset` | text | да | Набор-источник (пусто — порождён): `net-data-v1`, `bnk-data-v1`, `mov-data-v1` | генератор |
| `source_table` | text | да | Таблица источника: узел сети, банкомат (точка банка), своё кино: `hosts`, `merchants`, `originals` | генератор |
| `source_key` | text | да | Ключ у источника — id строки | генератор |
| `gl_account` | text → `gl_accounts` |  | Счёт | генератор |
| `org_unit_id` | int → `org_units` | да | Подразделение | генератор |
| `placed_on` | date | да | Введён в эксплуатацию (пусто — ещё создаётся: фильм до премьеры) | генератор |
| `cost` | money |  | Первоначальная стоимость, ₽ | генератор |
| `useful_life_months` | smallint |  | Срок полезного использования, месяцев | генератор |
| `disposed_on` | date | да | Выбыл | генератор |

#### `leases` — Договоры аренды (МСФО 16): арендодатель, объект, площадь, срок, платёж, ставка дисконтирования; право пользования и обязательство на начало

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Аренда | генератор |
| `entity_id` | smallint → `entities` |  | Арендатор | генератор |
| `counterparty_id` | int → `counterparties` |  | Арендодатель | генератор |
| `contract_id` | int → `contracts` |  | Договор | генератор |
| `object` | text |  | Объект: `office`, `warehouse`, `data_center`, `contact_center`, `stadium_premises`, `studio`, `bank_branch` | генератор |
| `org_unit_id` | int → `org_units` | да | Подразделение | генератор |
| `city_id` | int |  | Город — cities.id «Мира» | wld-data-v1 |
| `area_m2` | int |  | Площадь, м² | генератор |
| `start_on` | date |  | Начало | генератор |
| `end_on` | date |  | Окончание | генератор |
| `monthly_payment` | money |  | Платёж в месяц без НДС, ₽ | генератор |
| `discount_rate_pct` | decimal |  | Ставка дисконтирования, % годовых | генератор |
| `liability_initial` | money |  | Обязательство на дату начала (или перехода), ₽ | генератор |
| `rou_initial` | money |  | Право пользования на дату начала, ₽ | генератор |

#### `lease_schedule` — График аренды по месяцам: платёж, проценты, основной долг, обязательство на конец, амортизация права пользования, остаток права

Ключ — `lease_id, month`; строки упорядочены по `lease_id, month`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `lease_id` | smallint → `leases` |  | Аренда | генератор |
| `month` | date |  | Месяц | генератор |
| `payment` | money |  | Платёж без НДС, ₽ | генератор |
| `interest` | money |  | Проценты, ₽ | генератор |
| `principal` | money |  | Погашение обязательства, ₽ | генератор |
| `liability_end` | money |  | Обязательство на конец месяца, ₽ | генератор |
| `rou_depreciation` | money |  | Амортизация права пользования, ₽ | генератор |
| `rou_end` | money |  | Право пользования на конец месяца, ₽ | генератор |

#### `budget_versions` — Версии бюджета: год, вид (бюджет, прогнозы 3+9, 6+6, 9+3), кем и когда утверждена

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | smallint |  | Версия | генератор |
| `year` | smallint |  | Год | генератор |
| `kind` | text |  | Вид: `budget`, `forecast_3_9`, `forecast_6_6`, `forecast_9_3` | генератор |
| `name` | text |  | Название | генератор |
| `status` | text |  | Статус: `approved`, `draft` | генератор |
| `approved_by` | int → `employees` | да | Утвердил | генератор |
| `approved_at` | moment | да | Утверждена | генератор |

#### `budget_lines` — Строки бюджета: версия, юрлицо, ЦФО, статья, месяц, сумма

Ключ — `version_id, entity_id, org_unit_id, budget_item_id, month`; строки упорядочены по `version_id, entity_id, org_unit_id, budget_item_id, month`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `version_id` | smallint → `budget_versions` |  | Версия | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `org_unit_id` | int → `org_units` |  | ЦФО | генератор |
| `budget_item_id` | smallint → `budget_items` |  | Статья | генератор |
| `month` | date |  | Месяц | генератор |
| `amount` | money |  | Сумма, ₽ | генератор |

#### `periods` — Периоды: юрлицо × месяц — статус, мягкое и жёсткое закрытие (дата запрета изменения), переоткрытие, норма дней и часов

Ключ — `entity_id, month`; строки упорядочены по `entity_id, month`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `month` | date |  | Месяц | генератор |
| `status` | text |  | Статус на «сейчас»: `open`, `soft_closed`, `closed` | генератор |
| `soft_closed_at` | moment | да | Мягкое закрытие | генератор |
| `closed_at` | moment | да | Жёсткое закрытие (дата запрета изменения) | генератор |
| `reopened_at` | moment | да | Переоткрыт | генератор |
| `reclosed_at` | moment | да | Закрыт снова | генератор |
| `work_days` | smallint |  | Норма рабочих дней | генератор |
| `work_hours` | smallint |  | Норма часов (40-часовая неделя) | генератор |

#### `close_tasks` — Чек-лист закрытия: юрлицо, период, задача, порядок, рабочий день плана, начата, сделана, кем, зависит от

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Задача | генератор |
| `entity_id` | smallint → `entities` |  | Юрлицо | генератор |
| `period` | date |  | Период | генератор |
| `code` | text |  | Задача: `bank_statements`, `primary_docs`, `payroll`, `depreciation`, `fx_revaluation`, `reserves`, `ic_reconciliation`, `cost_close`, `vat`, `profit_tax`, `close_90_91`, `reformation`, `reporting`, `soft_close`, `hard_close` | генератор |
| `seq` | smallint |  | Порядок | генератор |
| `planned_workday` | smallint |  | Рабочий день плана (после конца месяца) | генератор |
| `started_at` | moment | да | Начата | генератор |
| `done_at` | moment | да | Сделана | генератор |
| `done_by` | int → `employees` | да | Кем | генератор |
| `depends_on` | int → `close_tasks` | да | Зависит от задачи | генератор |

#### `reconciliation_acts` — Акты сверки ВГО: стороны, на дату, наш и их остаток, статус

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Акт | генератор |
| `entity_id` | smallint → `entities` |  | Кто составил | генератор |
| `partner_id` | smallint → `entities` |  | Вторая сторона | генератор |
| `as_of` | date |  | На дату | генератор |
| `our_balance` | money |  | Наш остаток (плюс — нам должны), ₽ | генератор |
| `their_balance` | money |  | Их остаток в нашу пользу (по их книге), ₽ | генератор |
| `status` | text |  | Статус: `agreed`, `disputed`, `sent` | генератор |
| `signed_at` | moment | да | Подписан второй стороной | генератор |

### Консолидация: корректировки группы и поданные цифры

#### `consolidation_entries` — Журнал консолидационных корректировок группы (как сделала команда): период, вид, юрлица, строка МСФО, Дт или Кт, кто, когда

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Строка корректировки | генератор |
| `entry_no` | int |  | Корректировка | генератор |
| `period` | date |  | Отчётная дата (конец квартала или года) | генератор |
| `kind` | text |  | Вид: `ic_balance`, `ic_turnover`, `investment`, `nci`, `unrealized_profit`, `ifrs15`, `ifrs16`, `dividend`, `reclass` | генератор |
| `entity_id` | smallint → `entities` | да | Юрлицо | генератор |
| `partner_id` | smallint → `entities` | да | Партнёр | генератор |
| `report_line_id` | smallint → `report_lines` |  | Строка МСФО | генератор |
| `side` | text |  | D — дебет, C — кредит: `D`, `C` | генератор |
| `amount` | money |  | Сумма, ₽ | генератор |
| `author_id` | int → `employees` |  | Кто | генератор |
| `created_at` | moment |  | Когда | генератор |
| `comment` | text | да | Пояснение | генератор |

#### `reported_figures` — «Официальные цифры» как поданы: рамка, форма, юрлицо или группа, период, строка, сумма, подана, версия (уточнённые)

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Цифра | генератор |
| `framework` | text |  | Рамка: `ras`, `ifrs`, `tax` | генератор |
| `form` | text |  | Форма: `balance`, `pl`, `vat`, `profit`, `ndfl_6`, `rsv` | генератор |
| `entity_id` | smallint → `entities` | да | Юрлицо (пусто — группа) | генератор |
| `period_end` | date |  | Конец периода | генератор |
| `period_kind` | text |  | Период: `month`, `quarter`, `half`, `nine_months`, `year` | генератор |
| `report_line_id` | smallint → `report_lines` |  | Строка | генератор |
| `amount` | money |  | Сумма, ₽ | генератор |
| `filed_at` | moment |  | Подана | генератор |
| `version` | smallint |  | Версия: 0 — первичная, дальше — уточнённые | генератор |
