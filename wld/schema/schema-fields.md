# wld-data-v1 — поля

### Мир: страны, города, языки, соседство, ряды по годам

#### `countries` — Страны и территории: коды ISO, названия, часть света, регион ООН, площадь, население, продолжительность жизни, ВНП, столица

Ключ — `code`; строки упорядочены по `code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `code` | text |  | Код ISO 3166-1 alpha-3 | GeoNames, как есть |
| `code2` | text |  | Код ISO 3166-1 alpha-2 | GeoNames, как есть |
| `name` | text |  | Название по-английски | Unicode CLDR, как есть |
| `name_ru` | text | да | Название по-русски | Unicode CLDR, как есть |
| `local_name` | text | да | Название на главном официальном языке страны | Unicode CLDR, как есть |
| `continent` | text |  | Часть света: `Africa`, `Antarctica`, `Asia`, `Europe`, `North America`, `Oceania`, `South America` | GeoNames |
| `region` | text | да | Подрегион ООН (M49) по-английски | Unicode CLDR, как есть |
| `region_ru` | text | да | Подрегион ООН (M49) по-русски | Unicode CLDR, как есть |
| `surface_area` | decimal | да | Площадь, км², последний год с данными | World Bank, иначе GeoNames |
| `population` | bigint | да | Население, последний год с данными | World Bank, иначе GeoNames |
| `life_expectancy` | decimal | да | Ожидаемая продолжительность жизни при рождении, лет, последний год с данными | World Bank |
| `gnp` | decimal | да | ВНП (GNI), млн долларов США в текущих ценах, последний год с данными | World Bank |
| `gnp_old` | decimal | да | ВНП (GNI) за год до последнего, млн долларов США | World Bank |
| `capital` | int → `cities` | да | Столица | GeoNames |

#### `cities` — Города: населённые пункты GeoNames от порога населения профиля и все столицы

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | int |  | Город — geonameid GeoNames | GeoNames |
| `name` | text |  | Название (GeoNames, латиница) | GeoNames, как есть |
| `name_ru` | text | да | Название по-русски | Wikidata, как есть |
| `country_code` | text → `countries` |  | Страна | GeoNames, как есть |
| `district` | text | да | Регион первого уровня (GeoNames admin1) | GeoNames, как есть |
| `population` | int |  | Население | GeoNames |
| `latitude` | decimal |  | Широта, градусы (WGS 84), как в источнике | GeoNames |
| `longitude` | decimal |  | Долгота, градусы (WGS 84), как в источнике | GeoNames |
| `timezone` | text → `timezones` | да | Часовой пояс (IANA) | GeoNames, как есть |

Составная ссылка: `(country_code, district)` → `subdivisions`.

#### `country_languages` — Языки стран: доля населения и официальный статус (CLDR); языки без английского названия не берутся

Ключ — `country_code, language_code`; строки упорядочены по `country_code, language_code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `country_code` | text → `countries` |  | Страна | GeoNames, как есть |
| `language_code` | text → `languages` |  | Код языка CLDR (ISO 639; с письменностью — через дефис: zh-Hant) | Unicode CLDR, как есть |
| `language` | text |  | Язык по-английски | Unicode CLDR, иначе Wikidata, как есть |
| `language_ru` | text | да | Язык по-русски | Unicode CLDR, иначе Wikidata, как есть |
| `official` | bool |  | Официальный: статус CLDR official или de_facto_official | Unicode CLDR |
| `percentage` | decimal |  | Доля населения страны, % | Unicode CLDR |

#### `country_borders` — Соседство стран: пара в обе стороны (GeoNames)

Ключ — `country_code, neighbour_code`; строки упорядочены по `country_code, neighbour_code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `country_code` | text → `countries` |  | Страна | GeoNames, как есть |
| `neighbour_code` | text → `countries` |  | Соседняя страна | GeoNames, как есть |

#### `country_years` — Страны по годам: население, ВНП, ВВП, продолжительность жизни (World Bank)

Ключ — `country_code, year`; строки упорядочены по `country_code, year`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `country_code` | text → `countries` |  | Страна | World Bank, как есть |
| `year` | smallint |  | Год | World Bank |
| `population` | bigint | да | Население | World Bank |
| `gnp` | decimal | да | ВНП (GNI), млн долларов США в текущих ценах | World Bank |
| `gdp` | decimal | да | ВВП (GDP), млн долларов США в текущих ценах | World Bank |
| `life_expectancy` | decimal | да | Ожидаемая продолжительность жизни при рождении, лет | World Bank |

#### `languages` — Языки: весь ISO 639-3 (код — ISO 639-1, иначе 639-3) с выведенными кодами и коды языков стран с письменностью

Ключ — `code`; строки упорядочены по `code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `code` | text |  | Код языка: ISO 639-1, иначе ISO 639-3; с письменностью — через дефис (zh-Hant) | ISO 639-3 (iso-codes), как есть |
| `base_code` | text → `languages` |  | Код языка без письменности | ISO 639-3 (iso-codes), как есть |
| `script` | text | да | Письменность (ISO 15924) | Unicode CLDR, как есть |
| `iso639_1` | text | да | Код ISO 639-1 | ISO 639-3 (iso-codes), как есть |
| `iso639_2b` | text | да | Код ISO 639-2/B, если отличается от ISO 639-3 | ISO 639-3 (iso-codes), как есть |
| `iso639_3` | text | да | Код ISO 639-3 | ISO 639-3 (iso-codes), как есть |
| `scope` | text | да | Охват ISO 639-3: отдельный язык, макроязык, специальный код: `individual`, `macrolanguage`, `special` | ISO 639-3 (iso-codes) |
| `type` | text | да | Тип ISO 639-3: живой, вымерший, древний, исторический, искусственный, специальный: `living`, `extinct`, `ancient`, `historical`, `constructed`, `special` | ISO 639-3 (iso-codes) |
| `retired` | bool |  | Код выведен из ISO 639-3: нет в действующей таблице, известен по Wikidata | Wikidata |
| `name` | text |  | Название по-английски | Unicode CLDR, иначе Wikidata, иначе ISO 639-3, как есть |
| `name_ru` | text | да | Название по-русски | Unicode CLDR, иначе Wikidata, иначе ISO 639-3, как есть |

### Страны и деньги: реквизиты, коды, валюты, регионы, федеральные округа

#### `country_details` — Реквизиты стран: числовой код, основная валюта, телефонный код, домен, формат индекса, неделя, система мер, формат бумаги, флаг

Ключ — `country_code`; строки упорядочены по `country_code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `country_code` | text → `countries` |  | Страна | GeoNames, как есть |
| `numeric_code` | text | да | Числовой код ISO 3166-1 (три цифры) | GeoNames, как есть |
| `currency_code` | text → `currencies` | да | Основная валюта: первая действующая в списке CLDR | Unicode CLDR, как есть |
| `phone_code` | text | да | Телефонный код страны | GeoNames, как есть |
| `tld` | text | да | Домен верхнего уровня | GeoNames, как есть |
| `postal_code_format` | text | да | Формат почтового индекса: # — цифра, @ — буква | GeoNames, как есть |
| `first_day` | text |  | Первый день недели: `mon`, `tue`, `wed`, `thu`, `fri`, `sat`, `sun` | Unicode CLDR |
| `weekend_start` | text |  | Первый день выходных: `mon`, `tue`, `wed`, `thu`, `fri`, `sat`, `sun` | Unicode CLDR |
| `weekend_end` | text |  | Последний день выходных: `mon`, `tue`, `wed`, `thu`, `fri`, `sat`, `sun` | Unicode CLDR |
| `measurement_system` | text |  | Система мер: `metric`, `UK`, `US` | Unicode CLDR |
| `paper_size` | text |  | Формат бумаги: `A4`, `US-Letter` | Unicode CLDR |
| `flag` | text |  | Флаг — эмодзи из кода alpha-2 | GeoNames |

#### `country_codes` — Коды стран ISO 3166: нынешние (страны набора) и бывшие (ISO 3166-3)

Ключ — `code`; строки упорядочены по `code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `code` | text |  | Код ISO 3166-1 alpha-3 | ISO 3166-3 (iso-codes), как есть |
| `code2` | text | да | Код alpha-2 (у бывших стран может совпадать с нынешним) | ISO 3166-3 (iso-codes), как есть |
| `code4` | text | да | Код ISO 3166-3 (четыре буквы) — у бывших | ISO 3166-3 (iso-codes), как есть |
| `numeric_code` | text | да | Числовой код | ISO 3166-3 (iso-codes), как есть |
| `kind` | text |  | Нынешняя страна набора или бывшая: `current`, `former` | ISO 3166-3 (iso-codes) |
| `name` | text |  | Название по-английски | ISO 3166-3 (iso-codes), как есть |
| `name_ru` | text | да | Название по-русски | ISO 3166-3 (iso-codes), как есть |
| `withdrawn` | smallint | да | Год исключения из ISO 3166-1 — у бывших | ISO 3166-3 (iso-codes) |

#### `currencies` — Валюты: все валюты стран набора за всю историю CLDR

Ключ — `code`; строки упорядочены по `code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `code` | text |  | Код ISO 4217 | Unicode CLDR, как есть |
| `numeric_code` | text | да | Числовой код ISO 4217 | Unicode CLDR, как есть |
| `name` | text |  | Название по-английски | Unicode CLDR, как есть |
| `name_ru` | text | да | Название по-русски | Unicode CLDR, как есть |
| `symbol` | text | да | Символ (CLDR en) | Unicode CLDR, как есть |
| `symbol_narrow` | text | да | Короткий символ (CLDR en) | Unicode CLDR, как есть |
| `minor_units` | smallint |  | Знаков после запятой | Unicode CLDR |
| `cash_minor_units` | smallint |  | Знаков после запятой в наличных | Unicode CLDR |

#### `country_currencies` — Валюты стран: периоды хождения по порядку CLDR (первая — предпочтительная)

Ключ — `country_code, position`; строки упорядочены по `country_code, position`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `country_code` | text → `countries` |  | Страна | Unicode CLDR, как есть |
| `position` | smallint |  | Место в списке CLDR (1 — первая) | Unicode CLDR |
| `currency_code` | text → `currencies` |  | Валюта | Unicode CLDR, как есть |
| `valid_from` | date | да | С какого дня | Unicode CLDR |
| `valid_to` | date | да | По какой день; пусто — в ходу | Unicode CLDR |
| `tender` | bool |  | Законное средство платежа | Unicode CLDR |
| `is_primary` | bool |  | Основная валюта страны | Unicode CLDR |

#### `subdivisions` — Регионы первого уровня (GeoNames admin1); у России — код ISO 3166-2, название по-русски и федеральный округ

Ключ — `country_code, name`; строки упорядочены по `country_code, name`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `country_code` | text → `countries` |  | Страна | GeoNames, как есть |
| `name` | text |  | Название (как cities.district) | GeoNames, как есть |
| `code` | text |  | Код региона GeoNames: CC.ADM1 | GeoNames, как есть |
| `name_ascii` | text | да | Название латиницей ASCII | GeoNames, как есть |
| `geonameid` | int |  | Регион — geonameid GeoNames | GeoNames |
| `name_ru` | text | да | Название по-русски (Россия) | Конституция РФ, указ о федеральных округах, как есть |
| `iso_code` | text | да | Код ISO 3166-2 (Россия) | Unicode CLDR, как есть |
| `federal_district` | text → `federal_districts` | да | Федеральный округ (Россия) | Конституция РФ, указ о федеральных округах |

#### `federal_districts` — Федеральные округа России

Ключ — `code`; строки упорядочены по `code`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `code` | text |  | Код округа | Конституция РФ, указ о федеральных округах |
| `name` | text |  | Название по-английски | Конституция РФ, указ о федеральных округах, как есть |
| `name_ru` | text |  | Название по-русски | Конституция РФ, указ о федеральных округах, как есть |

### Время: часовые пояса и переходы, праздники, производственный календарь

#### `timezones` — Часовые пояса IANA стран набора и их старые имена

Ключ — `id`; строки упорядочены по `id`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `id` | text |  | Пояс IANA | IANA tz, как есть |
| `country_code` | text → `countries` | да | Страна (zone.tab; у старого имени — страна канонического пояса) | IANA tz, как есть |
| `canonical` | text → `timezones` |  | Канонический пояс: сам пояс или куда ведёт старое имя | IANA tz, как есть |
| `offset_jan` | int |  | Смещение от UTC 1 января года снимка, минуты | IANA tz |
| `offset_jul` | int |  | Смещение от UTC 1 июля года снимка, минуты | IANA tz |
| `standard_offset` | int |  | Смещение без летнего времени (меньшее из двух), минуты | IANA tz |
| `windows_zone` | text | да | Пояс Windows | Unicode CLDR, как есть |

#### `timezone_transitions` — Переходы канонических поясов 2025–2030 (летнее время, смена смещения)

Ключ — `zone, at`; строки упорядочены по `zone, at`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `zone` | text → `timezones` |  | Пояс | IANA tz, как есть |
| `at` | moment |  | Момент перехода | IANA tz |
| `offset_before` | int |  | Смещение до перехода, минуты | IANA tz |
| `offset_after` | int |  | Смещение после перехода, минуты | IANA tz |
| `dst` | bool |  | После перехода — летнее время | IANA tz |
| `abbreviation` | text | да | Обозначение после перехода; цифровое (+03) — пусто | IANA tz, как есть |

#### `holidays` — Праздники стран 2025–2030: общенациональные (пакет holidays), у России — по ТК РФ и постановлениям

Ключ — `country_code, date, name`; строки упорядочены по `country_code, date, name`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `country_code` | text → `countries` |  | Страна | holidays; Россия — ТК РФ и постановления, как есть |
| `date` | date |  | Дата | holidays; Россия — ТК РФ и постановления |
| `name` | text |  | Название по-английски | holidays; Россия — ТК РФ и постановления, как есть |
| `name_local` | text |  | Название на языке страны | holidays; Россия — ТК РФ и постановления, как есть |
| `name_ru` | text | да | Название по-русски | holidays; Россия — ТК РФ и постановления, как есть |
| `observed` | bool |  | Перенесённый выходной за праздник в выходной | holidays; Россия — ТК РФ и постановления |
| `estimated` | bool |  | Дата оценочная (лунный календарь) | holidays; Россия — ТК РФ и постановления |
| `source` | text |  | Откуда строка: правила ТК РФ и постановлений или пакет holidays: `rules`, `holidays` | holidays; Россия — ТК РФ и постановления |

#### `work_calendar` — Производственный календарь России 2025–2030 по дням (пятидневка): 2025–2027 — по постановлениям, 2028–2030 — прогноз по ТК РФ

Ключ — `country_code, date`; строки упорядочены по `country_code, date`.

| поле | тип | NULL | что | откуда |
|---|---|---|---|---|
| `country_code` | text → `countries` |  | Страна | ТК РФ, постановления Правительства РФ, как есть |
| `date` | date |  | Дата | ТК РФ, постановления Правительства РФ |
| `kind` | text |  | День: рабочий, выходной, праздник, перенесённый выходной, рабочий выходной: `working`, `weekend`, `holiday`, `day_off`, `working_weekend` | ТК РФ, постановления Правительства РФ |
| `shortened` | bool |  | Сокращённый на час предпраздничный день (ТК РФ, ст. 95) | ТК РФ, постановления Правительства РФ |
| `hours` | smallint |  | Часов при 40-часовой неделе | ТК РФ, постановления Правительства РФ |
| `basis` | text | да | Основание: статья ТК РФ или постановление | ТК РФ, постановления Правительства РФ |
| `official` | bool |  | По постановлению (иначе — прогноз по ТК РФ) | ТК РФ, постановления Правительства РФ |
