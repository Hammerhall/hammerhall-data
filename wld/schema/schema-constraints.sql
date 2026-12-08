-- wld-data-v1 — ключи, проверки, внешние ключи, индексы. Выполнять после загрузки данных.
-- Сгенерировано из описания схемы; руками не править.

-- первичные ключи
ALTER TABLE countries ADD CONSTRAINT countries_pkey PRIMARY KEY (code);
ALTER TABLE cities ADD CONSTRAINT cities_pkey PRIMARY KEY (id);
ALTER TABLE country_languages ADD CONSTRAINT country_languages_pkey PRIMARY KEY (country_code, language_code);
ALTER TABLE country_borders ADD CONSTRAINT country_borders_pkey PRIMARY KEY (country_code, neighbour_code);
ALTER TABLE country_years ADD CONSTRAINT country_years_pkey PRIMARY KEY (country_code, year);
ALTER TABLE languages ADD CONSTRAINT languages_pkey PRIMARY KEY (code);
ALTER TABLE country_details ADD CONSTRAINT country_details_pkey PRIMARY KEY (country_code);
ALTER TABLE country_codes ADD CONSTRAINT country_codes_pkey PRIMARY KEY (code);
ALTER TABLE currencies ADD CONSTRAINT currencies_pkey PRIMARY KEY (code);
ALTER TABLE country_currencies ADD CONSTRAINT country_currencies_pkey PRIMARY KEY (country_code, position);
ALTER TABLE subdivisions ADD CONSTRAINT subdivisions_pkey PRIMARY KEY (country_code, name);
ALTER TABLE federal_districts ADD CONSTRAINT federal_districts_pkey PRIMARY KEY (code);
ALTER TABLE timezones ADD CONSTRAINT timezones_pkey PRIMARY KEY (id);
ALTER TABLE timezone_transitions ADD CONSTRAINT timezone_transitions_pkey PRIMARY KEY (zone, at);
ALTER TABLE holidays ADD CONSTRAINT holidays_pkey PRIMARY KEY (country_code, date, name);
ALTER TABLE work_calendar ADD CONSTRAINT work_calendar_pkey PRIMARY KEY (country_code, date);

-- уникальность
ALTER TABLE countries ADD CONSTRAINT countries_code2_key UNIQUE (code2);
ALTER TABLE subdivisions ADD CONSTRAINT subdivisions_code_key UNIQUE (code);

-- допустимые значения и проверки
ALTER TABLE countries ADD CONSTRAINT countries_continent_check CHECK (continent IN ('Africa', 'Antarctica', 'Asia', 'Europe', 'North America', 'Oceania', 'South America'));
ALTER TABLE cities ADD CONSTRAINT cities_latitude_check CHECK (latitude BETWEEN -90 AND 90);
ALTER TABLE cities ADD CONSTRAINT cities_longitude_check CHECK (longitude BETWEEN -180 AND 180);
ALTER TABLE country_borders ADD CONSTRAINT country_borders_not_self_check CHECK (country_code <> neighbour_code);
ALTER TABLE country_years ADD CONSTRAINT country_years_any_value_check CHECK (population IS NOT NULL OR gnp IS NOT NULL OR gdp IS NOT NULL OR life_expectancy IS NOT NULL);
ALTER TABLE languages ADD CONSTRAINT languages_scope_check CHECK (scope IN ('individual', 'macrolanguage', 'special'));
ALTER TABLE languages ADD CONSTRAINT languages_type_check CHECK (type IN ('living', 'extinct', 'ancient', 'historical', 'constructed', 'special'));
ALTER TABLE country_details ADD CONSTRAINT country_details_first_day_check CHECK (first_day IN ('mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'));
ALTER TABLE country_details ADD CONSTRAINT country_details_weekend_start_check CHECK (weekend_start IN ('mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'));
ALTER TABLE country_details ADD CONSTRAINT country_details_weekend_end_check CHECK (weekend_end IN ('mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'));
ALTER TABLE country_details ADD CONSTRAINT country_details_measurement_system_check CHECK (measurement_system IN ('metric', 'UK', 'US'));
ALTER TABLE country_details ADD CONSTRAINT country_details_paper_size_check CHECK (paper_size IN ('A4', 'US-Letter'));
ALTER TABLE country_codes ADD CONSTRAINT country_codes_kind_check CHECK (kind IN ('current', 'former'));
ALTER TABLE currencies ADD CONSTRAINT currencies_minor_units_check CHECK (minor_units >= 0 AND minor_units <= 4 AND cash_minor_units >= 0 AND cash_minor_units <= 4);
ALTER TABLE country_currencies ADD CONSTRAINT country_currencies_period_check CHECK (valid_to IS NULL OR valid_from IS NULL OR valid_from <= valid_to);
ALTER TABLE timezones ADD CONSTRAINT timezones_offsets_check CHECK (offset_jan >= -720 AND offset_jan <= 840 AND offset_jul >= -720 AND offset_jul <= 840 AND offset_jan % 15 = 0 AND offset_jul % 15 = 0);
ALTER TABLE holidays ADD CONSTRAINT holidays_source_check CHECK (source IN ('rules', 'holidays'));
ALTER TABLE work_calendar ADD CONSTRAINT work_calendar_kind_check CHECK (kind IN ('working', 'weekend', 'holiday', 'day_off', 'working_weekend'));
ALTER TABLE work_calendar ADD CONSTRAINT work_calendar_hours_check CHECK (hours IN (0, 7, 8));

-- внешние ключи
ALTER TABLE countries ADD CONSTRAINT countries_capital_fkey FOREIGN KEY (capital) REFERENCES cities (id);
ALTER TABLE cities ADD CONSTRAINT cities_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE cities ADD CONSTRAINT cities_timezone_fkey FOREIGN KEY (timezone) REFERENCES timezones (id);
ALTER TABLE cities ADD CONSTRAINT cities_country_code_district_fkey FOREIGN KEY (country_code, district) REFERENCES subdivisions (country_code, name);
ALTER TABLE country_languages ADD CONSTRAINT country_languages_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE country_languages ADD CONSTRAINT country_languages_language_code_fkey FOREIGN KEY (language_code) REFERENCES languages (code);
ALTER TABLE country_borders ADD CONSTRAINT country_borders_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE country_borders ADD CONSTRAINT country_borders_neighbour_code_fkey FOREIGN KEY (neighbour_code) REFERENCES countries (code);
ALTER TABLE country_years ADD CONSTRAINT country_years_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE languages ADD CONSTRAINT languages_base_code_fkey FOREIGN KEY (base_code) REFERENCES languages (code);
ALTER TABLE country_details ADD CONSTRAINT country_details_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE country_details ADD CONSTRAINT country_details_currency_code_fkey FOREIGN KEY (currency_code) REFERENCES currencies (code);
ALTER TABLE country_currencies ADD CONSTRAINT country_currencies_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE country_currencies ADD CONSTRAINT country_currencies_currency_code_fkey FOREIGN KEY (currency_code) REFERENCES currencies (code);
ALTER TABLE subdivisions ADD CONSTRAINT subdivisions_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE subdivisions ADD CONSTRAINT subdivisions_federal_district_fkey FOREIGN KEY (federal_district) REFERENCES federal_districts (code);
ALTER TABLE timezones ADD CONSTRAINT timezones_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE timezones ADD CONSTRAINT timezones_canonical_fkey FOREIGN KEY (canonical) REFERENCES timezones (id);
ALTER TABLE timezone_transitions ADD CONSTRAINT timezone_transitions_zone_fkey FOREIGN KEY (zone) REFERENCES timezones (id);
ALTER TABLE holidays ADD CONSTRAINT holidays_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);
ALTER TABLE work_calendar ADD CONSTRAINT work_calendar_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);

-- индексы (внешние ключи и поиск по времени)
CREATE INDEX countries_capital_idx ON countries (capital);
CREATE INDEX cities_country_code_idx ON cities (country_code);
CREATE INDEX cities_timezone_idx ON cities (timezone);
CREATE INDEX cities_country_code_district_idx ON cities (country_code, district);
CREATE INDEX country_languages_language_code_idx ON country_languages (language_code);
CREATE INDEX country_borders_neighbour_code_idx ON country_borders (neighbour_code);
CREATE INDEX languages_base_code_idx ON languages (base_code);
CREATE INDEX country_details_currency_code_idx ON country_details (currency_code);
CREATE INDEX country_currencies_currency_code_idx ON country_currencies (currency_code);
CREATE INDEX subdivisions_federal_district_idx ON subdivisions (federal_district);
CREATE INDEX timezones_country_code_idx ON timezones (country_code);
CREATE INDEX timezones_canonical_idx ON timezones (canonical);
