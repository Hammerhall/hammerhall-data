-- wld-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.

-- ======================================================================
-- Мир: страны, города, языки, соседство, ряды по годам

CREATE TABLE countries (
    code            text NOT NULL,
    code2           text NOT NULL,
    name            text NOT NULL,
    name_ru         text,
    local_name      text,
    continent       text NOT NULL,
    region          text,
    region_ru       text,
    surface_area    numeric(16,4),
    population      bigint,
    life_expectancy numeric(6,3),
    gnp             numeric(16,2),
    gnp_old         numeric(16,2),
    capital         integer
);
COMMENT ON TABLE countries IS 'Страны и территории: коды ISO, названия, часть света, регион ООН, площадь, население, продолжительность жизни, ВНП, столица';
COMMENT ON COLUMN countries.code IS 'Код ISO 3166-1 alpha-3';
COMMENT ON COLUMN countries.code2 IS 'Код ISO 3166-1 alpha-2';
COMMENT ON COLUMN countries.name IS 'Название по-английски';
COMMENT ON COLUMN countries.name_ru IS 'Название по-русски';
COMMENT ON COLUMN countries.local_name IS 'Название на главном официальном языке страны';
COMMENT ON COLUMN countries.continent IS 'Часть света: Africa, Antarctica, Asia, Europe, North America, Oceania, South America';
COMMENT ON COLUMN countries.region IS 'Подрегион ООН (M49) по-английски';
COMMENT ON COLUMN countries.region_ru IS 'Подрегион ООН (M49) по-русски';
COMMENT ON COLUMN countries.surface_area IS 'Площадь, км², последний год с данными';
COMMENT ON COLUMN countries.population IS 'Население, последний год с данными';
COMMENT ON COLUMN countries.life_expectancy IS 'Ожидаемая продолжительность жизни при рождении, лет, последний год с данными';
COMMENT ON COLUMN countries.gnp IS 'ВНП (GNI), млн долларов США в текущих ценах, последний год с данными';
COMMENT ON COLUMN countries.gnp_old IS 'ВНП (GNI) за год до последнего, млн долларов США';
COMMENT ON COLUMN countries.capital IS 'Столица';

CREATE TABLE cities (
    id           integer NOT NULL,
    name         text NOT NULL,
    name_ru      text,
    country_code text NOT NULL,
    district     text,
    population   integer NOT NULL,
    latitude     numeric(10,7) NOT NULL,
    longitude    numeric(10,7) NOT NULL,
    timezone     text
);
COMMENT ON TABLE cities IS 'Города: населённые пункты GeoNames от порога населения профиля и все столицы';
COMMENT ON COLUMN cities.id IS 'Город — geonameid GeoNames';
COMMENT ON COLUMN cities.name IS 'Название (GeoNames, латиница)';
COMMENT ON COLUMN cities.name_ru IS 'Название по-русски';
COMMENT ON COLUMN cities.country_code IS 'Страна';
COMMENT ON COLUMN cities.district IS 'Регион первого уровня (GeoNames admin1)';
COMMENT ON COLUMN cities.population IS 'Население';
COMMENT ON COLUMN cities.latitude IS 'Широта, градусы (WGS 84), как в источнике';
COMMENT ON COLUMN cities.longitude IS 'Долгота, градусы (WGS 84), как в источнике';
COMMENT ON COLUMN cities.timezone IS 'Часовой пояс (IANA)';

CREATE TABLE country_languages (
    country_code  text NOT NULL,
    language_code text NOT NULL,
    language      text NOT NULL,
    language_ru   text,
    official      boolean NOT NULL,
    percentage    numeric(8,4) NOT NULL
);
COMMENT ON TABLE country_languages IS 'Языки стран: доля населения и официальный статус (CLDR); языки без английского названия не берутся';
COMMENT ON COLUMN country_languages.country_code IS 'Страна';
COMMENT ON COLUMN country_languages.language_code IS 'Код языка CLDR (ISO 639; с письменностью — через дефис: zh-Hant)';
COMMENT ON COLUMN country_languages.language IS 'Язык по-английски';
COMMENT ON COLUMN country_languages.language_ru IS 'Язык по-русски';
COMMENT ON COLUMN country_languages.official IS 'Официальный: статус CLDR official или de_facto_official';
COMMENT ON COLUMN country_languages.percentage IS 'Доля населения страны, %';

CREATE TABLE country_borders (
    country_code   text NOT NULL,
    neighbour_code text NOT NULL
);
COMMENT ON TABLE country_borders IS 'Соседство стран: пара в обе стороны (GeoNames)';
COMMENT ON COLUMN country_borders.country_code IS 'Страна';
COMMENT ON COLUMN country_borders.neighbour_code IS 'Соседняя страна';

CREATE TABLE country_years (
    country_code    text NOT NULL,
    year            smallint NOT NULL,
    population      bigint,
    gnp             numeric(16,2),
    gdp             numeric(16,2),
    life_expectancy numeric(6,3)
);
COMMENT ON TABLE country_years IS 'Страны по годам: население, ВНП, ВВП, продолжительность жизни (World Bank)';
COMMENT ON COLUMN country_years.country_code IS 'Страна';
COMMENT ON COLUMN country_years.year IS 'Год';
COMMENT ON COLUMN country_years.population IS 'Население';
COMMENT ON COLUMN country_years.gnp IS 'ВНП (GNI), млн долларов США в текущих ценах';
COMMENT ON COLUMN country_years.gdp IS 'ВВП (GDP), млн долларов США в текущих ценах';
COMMENT ON COLUMN country_years.life_expectancy IS 'Ожидаемая продолжительность жизни при рождении, лет';

CREATE TABLE languages (
    code      text NOT NULL,
    base_code text NOT NULL,
    script    text,
    iso639_1  text,
    iso639_2b text,
    iso639_3  text,
    scope     text,
    type      text,
    retired   boolean NOT NULL,
    name      text NOT NULL,
    name_ru   text
);
COMMENT ON TABLE languages IS 'Языки: весь ISO 639-3 (код — ISO 639-1, иначе 639-3) с выведенными кодами и коды языков стран с письменностью';
COMMENT ON COLUMN languages.code IS 'Код языка: ISO 639-1, иначе ISO 639-3; с письменностью — через дефис (zh-Hant)';
COMMENT ON COLUMN languages.base_code IS 'Код языка без письменности';
COMMENT ON COLUMN languages.script IS 'Письменность (ISO 15924)';
COMMENT ON COLUMN languages.iso639_1 IS 'Код ISO 639-1';
COMMENT ON COLUMN languages.iso639_2b IS 'Код ISO 639-2/B, если отличается от ISO 639-3';
COMMENT ON COLUMN languages.iso639_3 IS 'Код ISO 639-3';
COMMENT ON COLUMN languages.scope IS 'Охват ISO 639-3: отдельный язык, макроязык, специальный код: individual, macrolanguage, special';
COMMENT ON COLUMN languages.type IS 'Тип ISO 639-3: живой, вымерший, древний, исторический, искусственный, специальный: living, extinct, ancient, historical, constructed, special';
COMMENT ON COLUMN languages.retired IS 'Код выведен из ISO 639-3: нет в действующей таблице, известен по Wikidata';
COMMENT ON COLUMN languages.name IS 'Название по-английски';
COMMENT ON COLUMN languages.name_ru IS 'Название по-русски';

-- ======================================================================
-- Страны и деньги: реквизиты, коды, валюты, регионы, федеральные округа

CREATE TABLE country_details (
    country_code       text NOT NULL,
    numeric_code       text,
    currency_code      text,
    phone_code         text,
    tld                text,
    postal_code_format text,
    first_day          text NOT NULL,
    weekend_start      text NOT NULL,
    weekend_end        text NOT NULL,
    measurement_system text NOT NULL,
    paper_size         text NOT NULL,
    flag               text NOT NULL
);
COMMENT ON TABLE country_details IS 'Реквизиты стран: числовой код, основная валюта, телефонный код, домен, формат индекса, неделя, система мер, формат бумаги, флаг';
COMMENT ON COLUMN country_details.country_code IS 'Страна';
COMMENT ON COLUMN country_details.numeric_code IS 'Числовой код ISO 3166-1 (три цифры)';
COMMENT ON COLUMN country_details.currency_code IS 'Основная валюта: первая действующая в списке CLDR';
COMMENT ON COLUMN country_details.phone_code IS 'Телефонный код страны';
COMMENT ON COLUMN country_details.tld IS 'Домен верхнего уровня';
COMMENT ON COLUMN country_details.postal_code_format IS 'Формат почтового индекса: # — цифра, @ — буква';
COMMENT ON COLUMN country_details.first_day IS 'Первый день недели: mon, tue, wed, thu, fri, sat, sun';
COMMENT ON COLUMN country_details.weekend_start IS 'Первый день выходных: mon, tue, wed, thu, fri, sat, sun';
COMMENT ON COLUMN country_details.weekend_end IS 'Последний день выходных: mon, tue, wed, thu, fri, sat, sun';
COMMENT ON COLUMN country_details.measurement_system IS 'Система мер: metric, UK, US';
COMMENT ON COLUMN country_details.paper_size IS 'Формат бумаги: A4, US-Letter';
COMMENT ON COLUMN country_details.flag IS 'Флаг — эмодзи из кода alpha-2';

CREATE TABLE country_codes (
    code         text NOT NULL,
    code2        text,
    code4        text,
    numeric_code text,
    kind         text NOT NULL,
    name         text NOT NULL,
    name_ru      text,
    withdrawn    smallint
);
COMMENT ON TABLE country_codes IS 'Коды стран ISO 3166: нынешние (страны набора) и бывшие (ISO 3166-3)';
COMMENT ON COLUMN country_codes.code IS 'Код ISO 3166-1 alpha-3';
COMMENT ON COLUMN country_codes.code2 IS 'Код alpha-2 (у бывших стран может совпадать с нынешним)';
COMMENT ON COLUMN country_codes.code4 IS 'Код ISO 3166-3 (четыре буквы) — у бывших';
COMMENT ON COLUMN country_codes.numeric_code IS 'Числовой код';
COMMENT ON COLUMN country_codes.kind IS 'Нынешняя страна набора или бывшая: current, former';
COMMENT ON COLUMN country_codes.name IS 'Название по-английски';
COMMENT ON COLUMN country_codes.name_ru IS 'Название по-русски';
COMMENT ON COLUMN country_codes.withdrawn IS 'Год исключения из ISO 3166-1 — у бывших';

CREATE TABLE currencies (
    code             text NOT NULL,
    numeric_code     text,
    name             text NOT NULL,
    name_ru          text,
    symbol           text,
    symbol_narrow    text,
    minor_units      smallint NOT NULL,
    cash_minor_units smallint NOT NULL
);
COMMENT ON TABLE currencies IS 'Валюты: все валюты стран набора за всю историю CLDR';
COMMENT ON COLUMN currencies.code IS 'Код ISO 4217';
COMMENT ON COLUMN currencies.numeric_code IS 'Числовой код ISO 4217';
COMMENT ON COLUMN currencies.name IS 'Название по-английски';
COMMENT ON COLUMN currencies.name_ru IS 'Название по-русски';
COMMENT ON COLUMN currencies.symbol IS 'Символ (CLDR en)';
COMMENT ON COLUMN currencies.symbol_narrow IS 'Короткий символ (CLDR en)';
COMMENT ON COLUMN currencies.minor_units IS 'Знаков после запятой';
COMMENT ON COLUMN currencies.cash_minor_units IS 'Знаков после запятой в наличных';

CREATE TABLE country_currencies (
    country_code  text NOT NULL,
    position      smallint NOT NULL,
    currency_code text NOT NULL,
    valid_from    date,
    valid_to      date,
    tender        boolean NOT NULL,
    is_primary    boolean NOT NULL
);
COMMENT ON TABLE country_currencies IS 'Валюты стран: периоды хождения по порядку CLDR (первая — предпочтительная)';
COMMENT ON COLUMN country_currencies.country_code IS 'Страна';
COMMENT ON COLUMN country_currencies.position IS 'Место в списке CLDR (1 — первая)';
COMMENT ON COLUMN country_currencies.currency_code IS 'Валюта';
COMMENT ON COLUMN country_currencies.valid_from IS 'С какого дня';
COMMENT ON COLUMN country_currencies.valid_to IS 'По какой день; пусто — в ходу';
COMMENT ON COLUMN country_currencies.tender IS 'Законное средство платежа';
COMMENT ON COLUMN country_currencies.is_primary IS 'Основная валюта страны';

CREATE TABLE subdivisions (
    country_code     text NOT NULL,
    name             text NOT NULL,
    code             text NOT NULL,
    name_ascii       text,
    geonameid        integer NOT NULL,
    name_ru          text,
    iso_code         text,
    federal_district text
);
COMMENT ON TABLE subdivisions IS 'Регионы первого уровня (GeoNames admin1); у России — код ISO 3166-2, название по-русски и федеральный округ';
COMMENT ON COLUMN subdivisions.country_code IS 'Страна';
COMMENT ON COLUMN subdivisions.name IS 'Название (как cities.district)';
COMMENT ON COLUMN subdivisions.code IS 'Код региона GeoNames: CC.ADM1';
COMMENT ON COLUMN subdivisions.name_ascii IS 'Название латиницей ASCII';
COMMENT ON COLUMN subdivisions.geonameid IS 'Регион — geonameid GeoNames';
COMMENT ON COLUMN subdivisions.name_ru IS 'Название по-русски (Россия)';
COMMENT ON COLUMN subdivisions.iso_code IS 'Код ISO 3166-2 (Россия)';
COMMENT ON COLUMN subdivisions.federal_district IS 'Федеральный округ (Россия)';

CREATE TABLE federal_districts (
    code    text NOT NULL,
    name    text NOT NULL,
    name_ru text NOT NULL
);
COMMENT ON TABLE federal_districts IS 'Федеральные округа России';
COMMENT ON COLUMN federal_districts.code IS 'Код округа';
COMMENT ON COLUMN federal_districts.name IS 'Название по-английски';
COMMENT ON COLUMN federal_districts.name_ru IS 'Название по-русски';

-- ======================================================================
-- Время: часовые пояса и переходы, праздники, производственный календарь

CREATE TABLE timezones (
    id              text NOT NULL,
    country_code    text,
    canonical       text NOT NULL,
    offset_jan      integer NOT NULL,
    offset_jul      integer NOT NULL,
    standard_offset integer NOT NULL,
    windows_zone    text
);
COMMENT ON TABLE timezones IS 'Часовые пояса IANA стран набора и их старые имена';
COMMENT ON COLUMN timezones.id IS 'Пояс IANA';
COMMENT ON COLUMN timezones.country_code IS 'Страна (zone.tab; у старого имени — страна канонического пояса)';
COMMENT ON COLUMN timezones.canonical IS 'Канонический пояс: сам пояс или куда ведёт старое имя';
COMMENT ON COLUMN timezones.offset_jan IS 'Смещение от UTC 1 января года снимка, минуты';
COMMENT ON COLUMN timezones.offset_jul IS 'Смещение от UTC 1 июля года снимка, минуты';
COMMENT ON COLUMN timezones.standard_offset IS 'Смещение без летнего времени (меньшее из двух), минуты';
COMMENT ON COLUMN timezones.windows_zone IS 'Пояс Windows';

CREATE TABLE timezone_transitions (
    zone          text NOT NULL,
    at            timestamptz NOT NULL,
    offset_before integer NOT NULL,
    offset_after  integer NOT NULL,
    dst           boolean NOT NULL,
    abbreviation  text
);
COMMENT ON TABLE timezone_transitions IS 'Переходы канонических поясов 2025–2030 (летнее время, смена смещения)';
COMMENT ON COLUMN timezone_transitions.zone IS 'Пояс';
COMMENT ON COLUMN timezone_transitions.at IS 'Момент перехода (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN timezone_transitions.offset_before IS 'Смещение до перехода, минуты';
COMMENT ON COLUMN timezone_transitions.offset_after IS 'Смещение после перехода, минуты';
COMMENT ON COLUMN timezone_transitions.dst IS 'После перехода — летнее время';
COMMENT ON COLUMN timezone_transitions.abbreviation IS 'Обозначение после перехода; цифровое (+03) — пусто';

CREATE TABLE holidays (
    country_code text NOT NULL,
    date         date NOT NULL,
    name         text NOT NULL,
    name_local   text NOT NULL,
    name_ru      text,
    observed     boolean NOT NULL,
    estimated    boolean NOT NULL,
    source       text NOT NULL
);
COMMENT ON TABLE holidays IS 'Праздники стран 2025–2030: общенациональные (пакет holidays), у России — по ТК РФ и постановлениям';
COMMENT ON COLUMN holidays.country_code IS 'Страна';
COMMENT ON COLUMN holidays.date IS 'Дата';
COMMENT ON COLUMN holidays.name IS 'Название по-английски';
COMMENT ON COLUMN holidays.name_local IS 'Название на языке страны';
COMMENT ON COLUMN holidays.name_ru IS 'Название по-русски';
COMMENT ON COLUMN holidays.observed IS 'Перенесённый выходной за праздник в выходной';
COMMENT ON COLUMN holidays.estimated IS 'Дата оценочная (лунный календарь)';
COMMENT ON COLUMN holidays.source IS 'Откуда строка: правила ТК РФ и постановлений или пакет holidays: rules, holidays';

CREATE TABLE work_calendar (
    country_code text NOT NULL,
    date         date NOT NULL,
    kind         text NOT NULL,
    shortened    boolean NOT NULL,
    hours        smallint NOT NULL,
    basis        text,
    official     boolean NOT NULL
);
COMMENT ON TABLE work_calendar IS 'Производственный календарь России 2025–2030 по дням (пятидневка): 2025–2027 — по постановлениям, 2028–2030 — прогноз по ТК РФ';
COMMENT ON COLUMN work_calendar.country_code IS 'Страна';
COMMENT ON COLUMN work_calendar.date IS 'Дата';
COMMENT ON COLUMN work_calendar.kind IS 'День: рабочий, выходной, праздник, перенесённый выходной, рабочий выходной: working, weekend, holiday, day_off, working_weekend';
COMMENT ON COLUMN work_calendar.shortened IS 'Сокращённый на час предпраздничный день (ТК РФ, ст. 95)';
COMMENT ON COLUMN work_calendar.hours IS 'Часов при 40-часовой неделе';
COMMENT ON COLUMN work_calendar.basis IS 'Основание: статья ТК РФ или постановление';
COMMENT ON COLUMN work_calendar.official IS 'По постановлению (иначе — прогноз по ТК РФ)';
