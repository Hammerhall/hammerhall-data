# bnk-data-v1 — поля

### Банки и справочники

#### `banks` — Четырнадцать банков набора: «Драупнир» и по одному на тринадцать стран

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Банк; «Драупнир» — 1 | генератор |
| `code` | text |  | Короткий код банка | генератор |
| `name` | text |  | Название (выдуманное — вещи и сокровища скандинавских мифов) | генератор |
| `country_code` | text |  | Страна — ISO 3166-1 alpha-3, как countries.code набора «Мир» | генератор |
| `currency` | text |  | Валюта счетов — ISO 4217 | генератор |
| `card_schemes` | text |  | Платёжные системы карт через запятую, первая — основная | генератор |
| `domestic_rail` | text |  | Быстрые переводы внутри страны: sbp, faster_payments, sepa_instant, ach, upi, … | генератор |

#### `mcc` — Коды категорий торговых точек (MCC) набора

Ключ — `code`; строки упорядочены по `code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `code` | text |  | MCC — четыре цифры | генератор |
| `name_ru` | text |  | Название по-русски | генератор |
| `name_en` | text |  | Название по-английски | генератор |
| `category` | text |  | Группа для кешбэка и отчётов: groceries, cafe, transport, … | генератор |

#### `merchants` — Торговые точки: выдуманные, по странам и городам; связанные — «Кременъ», «Свартальвхейм», авиакомпания PG (id 1–3), в конце — игра «Вигрид» и клубы лиги «Девять миров» (сайт и приложение, касса стадиона)

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Точка | генератор |
| `name` | text |  | Название на вывеске / в выписке | генератор |
| `mcc` | text → `mcc` |  | Категория | генератор |
| `country_code` | text |  | Страна — ISO 3166-1 alpha-3 | генератор |
| `city_id` | bigint | да | Город «Мира» (cities.id wld-data-v1); у онлайн-точек — пусто | генератор |
| `is_online` | bool |  | Онлайн-точка | генератор |
| `bank_id` | int → `banks` | да | Банк — у банкоматов (MCC 6011) | генератор |

#### `organizations` — Организации-контрагенты: работодатели и плательщики поступлений; бизнес-счетов в наборе нет

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Организация | генератор |
| `name` | text |  | Название | генератор |
| `country_code` | text |  | Страна — ISO 3166-1 alpha-3 | генератор |
| `city_id` | bigint | да | Город «Мира» | генератор |
| `industry` | text |  | Отрасль: `construction`, `logistics`, `technology`, `manufacturing`, `trade`, `healthcare`, `food`, `energy`, `transport`, `media`, `software`, `engineering`, `consulting`, `agriculture`, `services` | генератор |

#### `fx_rates` — Курс валют набора к рублю по дням — синтетический, не курс Банка России

Ключ — `day, currency`; строки упорядочены по `day, currency`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `day` | date |  | День | генератор |
| `currency` | text |  | Валюта — ISO 4217 | генератор |
| `rub_per_unit` | decimal |  | Рублей за единицу валюты | генератор |

#### `key_rates` — Ключевая ставка Банка России: решения совета директоров (после октября 2026 — прогноз генератора)

Ключ — `valid_from`; строки упорядочены по `valid_from`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `valid_from` | date |  | С какого дня действует — со следующего рабочего дня после решения | генератор |
| `decided_on` | date |  | День решения | генератор |
| `rate` | decimal |  | Ставка, % годовых | генератор |
| `is_forecast` | bool |  | Прогноз генератора, а не решение Банка России | генератор |

### Клиенты, счета и карты

#### `clients` — Клиенты-люди четырнадцати банков; сопоставление с людьми других наборов — по имени, полу, году рождения и городу, явной связи нет

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Клиент | генератор |
| `bank_id` | int → `banks` |  | Банк | генератор |
| `last_name` | text |  | Фамилия | генератор |
| `first_name` | text |  | Имя | генератор |
| `middle_name` | text | да | Отчество — у клиентов «Драупнира» | генератор |
| `sex` | text |  | Пол: m / f: `m`, `f` | генератор |
| `birth_date` | date |  | Дата рождения | генератор |
| `city_id` | bigint |  | Город «Мира» (cities.id wld-data-v1) | генератор |
| `channel` | text |  | Как пришёл: office, app, web, partner, salary_project: `office`, `app`, `web`, `partner`, `salary_project` | генератор |
| `role` | text |  | primary — основной (зарплатный) банк, secondary — «для покупок»: `primary`, `secondary` | генератор |
| `employer_id` | bigint → `organizations` | да | Работодатель — зарплата приходит в этот банк | генератор |
| `joined_on` | date |  | Стал клиентом | генератор |
| `left_on` | date | да | Ушёл — все счета закрыты | генератор |

#### `accounts` — Счета клиентов: текущие и карточные, накопительные; у иностранных банков — в валюте банка

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Счёт | генератор |
| `client_id` | bigint → `clients` |  | Владелец | генератор |
| `bank_id` | int → `banks` |  | Банк | генератор |
| `kind` | text |  | Вид: current, card, savings, deposit, credit_card, loan, fx: `current`, `card`, `savings`, `deposit`, `credit_card`, `loan`, `fx` | генератор |
| `currency` | text |  | Валюта — ISO 4217 | генератор |
| `number_mask` | text |  | Номер счёта маской: видны последние четыре цифры | генератор |
| `opened_on` | date |  | Открыт | генератор |
| `closed_on` | date | да | Закрыт | генератор |

#### `cards` — Карты: дебетовые, виртуальные; перевыпуск по сроку и после блокировки

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Карта | генератор |
| `account_id` | bigint → `accounts` |  | Счёт карты | генератор |
| `client_id` | bigint → `clients` |  | Держатель | генератор |
| `scheme` | text |  | Платёжная система: mir, visa, mastercard, unionpay: `mir`, `visa`, `mastercard`, `unionpay` | генератор |
| `pan_mask` | text |  | Номер карты маской: первые четыре и последние четыре цифры | генератор |
| `is_virtual` | bool |  | Виртуальная — только для онлайн-покупок | генератор |
| `issued_on` | date |  | Выпущена | генератор |
| `expires_on` | date |  | Действует до (последний день месяца срока) | генератор |
| `replaces_card_id` | bigint → `cards` | да | Какую карту заменила при перевыпуске | генератор |
| `blocked_at` | moment | да | Заблокирована | генератор |
| `block_reason` | text | да | Почему: lost, stolen, compromised, client_request: `lost`, `stolen`, `compromised`, `client_request` | генератор |

### Деньги: операции, переводы, проводки

#### `card_operations` — Операции по картам: покупки, возвраты, снятие наличных, отмены; одобренные и отклонённые

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Операция | генератор |
| `card_id` | bigint → `cards` |  | Карта | генератор |
| `account_id` | bigint → `accounts` |  | Счёт карты | генератор |
| `merchant_id` | bigint → `merchants` |  | Точка | генератор |
| `kind` | text |  | purchase, refund, cash, reversal: `purchase`, `refund`, `cash`, `reversal` | генератор |
| `status` | text |  | approved / declined: `approved`, `declined` | генератор |
| `decline_reason` | text | да | Причина отказа: `insufficient_funds`, `card_blocked`, `card_expired`, `invalid_cvv`, `limit_exceeded`, `suspected_fraud`, `merchant_declined` | генератор |
| `amount` | money |  | Сумма в валюте счёта | генератор |
| `currency` | text |  | Валюта счёта | генератор |
| `original_amount` | money | да | Сумма в валюте точки, если она другая | генератор |
| `original_currency` | text | да | Валюта точки, если она другая | генератор |
| `operated_at` | moment |  | Момент операции | генератор |
| `reference` | text | да | Ключ точки: номер заказа «Кременъ», id платежа «Свартальвхейма», номер брони авиа, номер покупки «Вигрида» (VG-…), номер заказа билетов «Девяти миров» | sto-data-v1, mov-data-v1, air-data-v1, gam-data-v1, spt-data-v1, как есть |
| `parent_id` | bigint → `card_operations` | да | Какую операцию возвращает или отменяет | генератор |

#### `transfers` — Переводы: себе, людям, по QR в точку (C2B), зарплата и поступления; внутри банка, по СБП и платёжным системам других стран, SWIFT

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Перевод | генератор |
| `kind` | text |  | self, p2p, c2b, salary, advance, income, …: `self`, `p2p`, `c2b`, `refund`, `salary`, `advance`, `income`, `cashback`, `interest`, `loan_disbursement`, `loan_payment`, `card_repayment`, `deposit`, `withdrawal`, `closing`, `fx` | генератор |
| `rail` | text |  | Как шёл: internal, sbp, sepa, swift, …: `internal`, `sbp`, `faster_payments`, `sepa`, `sepa_instant`, `ach`, `wire`, `swift`, `pix`, `ibps`, `upi`, `zengin`, `kftc`, `fast`, `aani`, `payroll` | генератор |
| `sender_account_id` | bigint → `accounts` | да | Счёт отправителя — если он клиент набора | генератор |
| `recipient_account_id` | bigint → `accounts` | да | Счёт получателя — если он клиент набора | генератор |
| `organization_id` | bigint → `organizations` | да | Организация-плательщик (зарплата, поступления) | генератор |
| `merchant_id` | bigint → `merchants` | да | Точка: получатель оплаты по QR (C2B) или плательщик её возврата | генератор |
| `external_bank` | text | да | Банк стороны вне набора | генератор |
| `external_name` | text | да | Сторона вне набора: имя и первая буква фамилии | генератор |
| `amount` | money |  | Сумма в валюте счёта отправителя (у поступлений — получателя) | генератор |
| `currency` | text |  | Валюта суммы | генератор |
| `recipient_amount` | money | да | Зачислено получателю в его валюте, если она другая | генератор |
| `recipient_currency` | text | да | Валюта получателя, если она другая | генератор |
| `fee` | money |  | Комиссия отправителя | генератор |
| `status` | text |  | completed / declined: `completed`, `declined` | генератор |
| `created_at` | moment |  | Момент запроса перевода | генератор |
| `completed_at` | moment | да | Момент зачисления (у приостановленных антифродом — позже запроса); у отклонённых — пусто | генератор |
| `reference` | text | да | Назначение — ключ точки (номер заказа «Кременъ», id платежа «Свартальвхейма», номер покупки «Вигрида», номер заказа билетов «Девяти миров») или номер договора | генератор |

#### `account_entries` — Проводки: каждое движение денег по счёту и остаток после него

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Проводка | генератор |
| `account_id` | bigint → `accounts` |  | Счёт | генератор |
| `posted_at` | moment |  | Момент | генератор |
| `amount` | money |  | Сумма: приход — плюс, расход — минус | генератор |
| `balance_after` | money |  | Остаток после проводки | генератор |
| `kind` | text |  | Что за движение: `opening`, `purchase`, `refund`, `cash`, `reversal`, `transfer_out`, `transfer_in`, `fee`, `income`, `interest`, `cashback`, `loan`, `repayment`, `closing` | генератор |
| `operation_id` | bigint → `card_operations` | да | Операция по карте | генератор |
| `transfer_id` | bigint → `transfers` | да | Перевод | генератор |

### Кредиты: кредитные карты и потребкредиты

#### `credit_cards` — Условия кредитных карт: лимит, льготный период, ставка, минимальный платёж

Ключ — `account_id`; строки упорядочены по `account_id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `account_id` | bigint → `accounts` |  | Счёт кредитной карты (accounts.kind = credit_card) | генератор |
| `client_id` | bigint → `clients` |  | Клиент | генератор |
| `credit_limit` | money |  | Кредитный лимит | генератор |
| `grace_days` | int |  | Льготный период, дней (от начала расчётного периода до срока платежа) | генератор |
| `rate_pct` | decimal |  | Ставка вне льготного периода, % годовых | генератор |
| `min_payment_pct` | decimal |  | Минимальный платёж, % задолженности | генератор |
| `opened_on` | date |  | Открыта | генератор |
| `closed_on` | date | да | Закрыта | генератор |

#### `card_statements` — Выписки по кредитным картам: долг на конец периода, минимальный платёж, срок, что заплачено, проценты, просрочка

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Выписка | генератор |
| `account_id` | bigint → `accounts` |  | Счёт кредитной карты | генератор |
| `period_from` | date |  | Начало расчётного периода | генератор |
| `period_to` | date |  | Конец расчётного периода (включительно) | генератор |
| `debt` | money |  | Долг на конец периода | генератор |
| `min_payment` | money |  | Минимальный платёж | генератор |
| `due_on` | date |  | Срок платежа | генератор |
| `paid` | money |  | Заплачено к сроку | генератор |
| `paid_in_full` | bool |  | Долг погашен к сроку — проценты не начислены | генератор |
| `interest` | money |  | Проценты, начисленные по этой выписке | генератор |
| `overdue_days` | int |  | Дней просрочки минимального платежа (0 — нет) | генератор |

#### `loans` — Потребительские кредиты: сумма, ставка, срок, выдача на текущий счёт

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Кредит | генератор |
| `account_id` | bigint → `accounts` |  | Ссудный счёт (accounts.kind = loan) | генератор |
| `client_id` | bigint → `clients` |  | Заёмщик | генератор |
| `principal` | money |  | Сумма кредита | генератор |
| `rate_pct` | decimal |  | Ставка, % годовых | генератор |
| `term_months` | int |  | Срок, месяцев | генератор |
| `issued_on` | date |  | Выдан | генератор |
| `purpose` | text |  | Цель: consumer, car, renovation, education, refinance: `consumer`, `car`, `renovation`, `education`, `refinance` | генератор |
| `status` | text |  | На «сейчас»: active, repaid, overdue, written_off: `active`, `repaid`, `overdue`, `written_off` | генератор |

#### `loan_payments` — График платежей по кредитам — аннуитет; оплата, просрочка; будущие строки — без оплаты

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Строка графика | генератор |
| `loan_id` | bigint → `loans` |  | Кредит | генератор |
| `n` | int |  | Номер платежа | генератор |
| `due_on` | date |  | Срок | генератор |
| `principal` | money |  | Основной долг | генератор |
| `interest` | money |  | Проценты | генератор |
| `total` | money |  | Платёж | генератор |
| `paid_at` | moment | да | Оплачен | генератор |
| `transfer_id` | bigint → `transfers` | да | Перевод в погашение | генератор |
| `overdue_days` | int |  | Дней просрочки (0 — вовремя) | генератор |

### Сбережения и валюта

#### `deposits` — Вклады: сумма, ставка от ключевой, срок, капитализация; накопительные счета — без строки здесь, проценты — переводами вида interest

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Вклад | генератор |
| `account_id` | bigint → `accounts` |  | Счёт вклада (accounts.kind = deposit) | генератор |
| `client_id` | bigint → `clients` |  | Вкладчик | генератор |
| `amount` | money |  | Сумма вклада | генератор |
| `rate_pct` | decimal |  | Ставка, % годовых | генератор |
| `term_months` | int |  | Срок, месяцев | генератор |
| `opened_on` | date |  | Открыт | генератор |
| `matures_on` | date |  | Срок окончания | генератор |
| `capitalization` | bool |  | Проценты прибавляются ко вкладу ежемесячно | генератор |
| `status` | text |  | На «сейчас»: active, matured, closed_early: `active`, `matured`, `closed_early` | генератор |

#### `cashback` — Кешбэк за месяц по категориям: сколько потрачено, ставка, начислено, перевод

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Начисление | генератор |
| `client_id` | bigint → `clients` |  | Клиент | генератор |
| `account_id` | bigint → `accounts` |  | Счёт, куда зачислен | генератор |
| `month` | date |  | Месяц (первое число) | генератор |
| `category` | text |  | Категория MCC (mcc.category) | генератор |
| `spent` | money |  | Покупок в категории за месяц | генератор |
| `rate_pct` | decimal |  | Ставка кешбэка, % | генератор |
| `amount` | money |  | Начислено | генератор |
| `transfer_id` | bigint → `transfers` | да | Зачисление | генератор |

### Вход и антифрод

#### `devices` — Устройства клиентов: приложение и браузер

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Устройство | генератор |
| `client_id` | bigint → `clients` |  | Клиент | генератор |
| `platform` | text |  | ios, android, web: `ios`, `android`, `web` | генератор |
| `first_seen_at` | moment |  | Первый вход | генератор |
| `trusted` | bool |  | Подтверждено клиентом | генератор |

#### `logins` — Входы в приложение и интернет-банк: успешные, неудачные, заблокированные

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Вход | генератор |
| `client_id` | bigint → `clients` |  | Клиент | генератор |
| `device_id` | bigint → `devices` |  | Устройство | генератор |
| `at` | moment |  | Момент | генератор |
| `result` | text |  | success, wrong_password, blocked: `success`, `wrong_password`, `blocked` | генератор |
| `country_code` | text |  | Страна по адресу входа — ISO 3166-1 alpha-3 | генератор |

#### `fraud_checks` — Решения антифрода по переводам: приостановка на два дня, отказ, причина (учебные правила по мотивам 161-ФЗ)

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | bigint |  | Проверка | генератор |
| `transfer_id` | bigint → `transfers` |  | Перевод | генератор |
| `client_id` | bigint → `clients` |  | Отправитель | генератор |
| `rule` | text |  | Признак: cb_base, new_recipient_after_self, dropper_pattern, unusual_amount, social_engineering: `cb_base`, `new_recipient_after_self`, `dropper_pattern`, `unusual_amount`, `social_engineering` | генератор |
| `decision` | text |  | suspend — держать два дня, refuse — отказ: `suspend`, `refuse` | генератор |
| `decided_at` | moment |  | Решение | генератор |
| `outcome` | text |  | released — исполнен после проверки, cancelled — отменён клиентом, refused — отказ: `released`, `cancelled`, `refused` | генератор |

### История сегментов и ответы антифрода

#### `client_segments` — История сегмента клиента (SCD2): сегмент на 1-е число месяца по среднему дневному остатку прошлого месяца в валюте банка; версия — сутки [valid_from, valid_to)

Ключ — `segment_sk`; строки упорядочены по `segment_sk`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `segment_sk` | bigint |  | Суррогатный ключ версии: по началу действия, затем по клиенту | генератор |
| `client_id` | bigint → `clients` |  | Клиент | генератор |
| `version` | smallint |  | Номер версии клиента: 1, 2, … | генератор |
| `segment` | text |  | Сегмент — по среднему остатку и порогам валюты банка (README): `mass`, `affluent`, `premium`, `private` | генератор |
| `avg_balance` | money | да | Средний дневной остаток прошлого месяца, по которому назначен сегмент, в валюте банка: остатки на конец суток по Москве текущих, накопительных, вкладных и валютных счетов (кредиты — нет), валютные — по курсу дня; NULL — версия 1 нового клиента (mass до первого пересчёта) | генератор |
| `currency` | text |  | Валюта банка (banks.currency) — валюта остатка и порогов | генератор |
| `valid_from` | date |  | Действует с (включительно): у версии 1 — день, когда стал клиентом (joined_on), дальше — 1-е число месяца | генератор |
| `valid_to` | date | да | Действует до (не включая); NULL — версия на «сейчас» | генератор |
| `is_current` | bool |  | Версия на «сейчас»: valid_to пусто | генератор |

#### `fraud_payloads` — Запрос к антифроду и его ответ — как ушли и пришли (JSON): 1 : 1 с fraud_checks; признаки перевода, сработавшие правила, оценка

Ключ — `fraud_check_id`; строки упорядочены по `fraud_check_id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `fraud_check_id` | bigint → `fraud_checks` |  | Проверка (fraud_checks.id) | генератор |
| `transfer_id` | bigint → `transfers` |  | Перевод (fraud_checks.transfer_id) | генератор |
| `request_id` | text |  | Номер запроса (request_id в обоих телах) | генератор |
| `requested_at` | moment |  | Запрос — в момент запроса перевода (transfers.created_at = fraud_checks.decided_at) | генератор |
| `requested_ms` | smallint |  | Миллисекунды запроса (0–999) | генератор |
| `latency_ms` | int |  | Время ответа, мс | генератор |
| `score` | smallint |  | Оценка риска 0–1000 (score ответа): 900 и выше — отказ, ниже — приостановка | генератор |
| `request` | json |  | Тело запроса (JSON): перевод, получатель, клиент, счёт, признаки | генератор |
| `response` | json |  | Тело ответа (JSON): решение, оценка, сработавшее правило, сигналы, срок удержания | генератор |
