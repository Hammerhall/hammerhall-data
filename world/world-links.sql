-- world-db-v1 — внешние ключи между схемами, мосты, единый клиент, срез и каталог общей базы мира.
-- Сгенерировано tools/world_db.py из world/links.csv и DDL двенадцати наборов; руками не править.
-- Части — переменной psql part, по порядку, каждая ровно раз (так вызывает world/load-world.sh):
--   psql -X -v ON_ERROR_STOP=1 -d world -v part=prepare -f world-links.sql
--   select meta.start('slice' | 'full' | 'profile', '<профиль>');  (и meta.register_slice — у среза)
--   по набору в порядке графа (wld air sto auc mov gam spt bnk crp net sup hld): схема, три файла выпуска,
--     select meta.register_release('<код>', manifest, manifest full);  затем -v part=<код>
--   строки slice.slice_persons, slice.slice_records;  затем -v part=world;  ANALYZE
-- опись: links.csv, sha256 ed2761cdc9fd02d9c177f66aef1cb6b3cef2596d7fe96b6d17c60a7233801cf1; world_db.py 1.0.0
\set ON_ERROR_STOP 1
\if :{?part}
\else
DO $$ BEGIN RAISE EXCEPTION 'world-links.sql: нужна часть — psql -v part=prepare | <код набора> | world'; END $$;
\endif
SELECT :'part' = 'prepare' AS part_prepare, :'part' = 'wld' AS part_wld, :'part' = 'air' AS part_air, :'part' = 'sto' AS part_sto, :'part' = 'auc' AS part_auc, :'part' = 'mov' AS part_mov, :'part' = 'gam' AS part_gam, :'part' = 'spt' AS part_spt, :'part' = 'bnk' AS part_bnk, :'part' = 'crp' AS part_crp, :'part' = 'net' AS part_net, :'part' = 'sup' AS part_sup, :'part' = 'hld' AS part_hld, :'part' = 'world' AS part_world, :'part' IN ('prepare', 'wld', 'air', 'sto', 'auc', 'mov', 'gam', 'spt', 'bnk', 'crp', 'net', 'sup', 'hld', 'world') AS part_known \gset
\if :part_known
\else
\echo 'world-links.sql: нет части' :'part' '— бывают prepare, wld, air, sto, auc, mov, gam, spt, bnk, crp, net, sup, hld, world'
DO $$ BEGIN RAISE EXCEPTION 'world-links.sql: неизвестная часть'; END $$;
\endif
SET client_min_messages = warning;

\if :part_prepare
BEGIN;
-- ======================================================================
-- Схемы и каталог
CREATE SCHEMA meta;
COMMENT ON SCHEMA meta IS 'Каталог общей базы: выпуски наборов, таблицы, опись связей и отчёт по ним';
CREATE SCHEMA bridge;
COMMENT ON SCHEMA bridge IS 'Мосты полиморфных ссылок: строка на строку источника, столбец (дуга) на каждую цель со своим внешним ключом, заполнена ровно одна';
CREATE SCHEMA mdm;
COMMENT ON SCHEMA mdm IS 'Единый клиент: истина «кто есть кто» и золотые записи «Фенсалира» ↔ записи брендов, таблица на набор записи';
CREATE SCHEMA slice;
COMMENT ON SCHEMA slice IS 'Члены среза мира: люди и их записи (у базы из профилей и full — пусто)';

CREATE TABLE meta.settings (key text PRIMARY KEY, value text NOT NULL);
COMMENT ON TABLE meta.settings IS 'Как собрана база: режим (slice — срез мира, full — полные выпуски, profile — профили наборов, терпимо), профиль, опись, инструмент';
INSERT INTO meta.settings VALUES ('links_sha256', 'ed2761cdc9fd02d9c177f66aef1cb6b3cef2596d7fe96b6d17c60a7233801cf1'), ('tool', 'world_db.py 1.0.0');

CREATE TABLE meta.datasets (code text PRIMARY KEY, version text NOT NULL, title text NOT NULL, graph_order smallint NOT NULL UNIQUE, tables smallint NOT NULL);
COMMENT ON TABLE meta.datasets IS 'Двенадцать наборов: схема = код, версия выпуска, место в графе входов, таблиц по DDL выпуска';
INSERT INTO meta.datasets VALUES
    ('wld', 'wld-data-v1', 'Мир', 1, 16),
    ('air', 'air-data-v1', 'Авиаперевозки', 2, 10),
    ('sto', 'sto-data-v1', 'Магазин «Кременъ»', 3, 43),
    ('auc', 'auc-data-v1', 'Дом Одина', 4, 35),
    ('mov', 'mov-data-v1', 'Кино', 5, 59),
    ('gam', 'gam-data-v1', 'Игровой сервер «Вигрид»', 6, 46),
    ('spt', 'spt-data-v1', 'Спорт: лига «Девять миров»', 7, 37),
    ('bnk', 'bnk-data-v1', 'Банки «Драупнир» и тринадцать иностранных', 8, 23),
    ('crp', 'crp-data-v1', 'Криптобиржа «Гротти»', 9, 28),
    ('net', 'net-data-v1', 'Сеть «Хвергельмир»: узлы, журналы, инциденты', 10, 36),
    ('sup', 'sup-data-v1', 'Служба поддержки «Фенсалир»', 11, 40),
    ('hld', 'hld-data-v1', 'Холдинг «Бильскирнир»: учёт, кадры, бюджеты, консолидация', 12, 40);

CREATE TABLE meta.releases (code text PRIMARY KEY REFERENCES meta.datasets, version text NOT NULL, profile text NOT NULL, generator text, tables smallint NOT NULL, rows bigint NOT NULL);
COMMENT ON TABLE meta.releases IS 'Загруженные выпуски: версия, профиль (world-small, small, full …), генератор, таблиц и строк — из manifest.json';
CREATE TABLE meta.tables (schema_name text NOT NULL REFERENCES meta.datasets, table_name text NOT NULL, rows bigint NOT NULL, sha256_tsv text NOT NULL, full_rows bigint, full_sha256_tsv text, same_as_full boolean, PRIMARY KEY (schema_name, table_name));
COMMENT ON TABLE meta.tables IS 'Таблицы наборов: строк и sha256_tsv загруженного (сверено с count(*)), то же у full; same_as_full — таблица как в full (терпимый режим ставит ключи только на такие)';

CREATE TABLE meta.links (id text PRIMARY KEY, from_dataset text NOT NULL, from_table text NOT NULL, from_columns text[] NOT NULL, to_dataset text NOT NULL, to_table text NOT NULL, to_columns text[] NOT NULL, kind text NOT NULL, key_rule text, "when" text, slice text NOT NULL, cardinality text, world text NOT NULL, object text, arc text[] NOT NULL, orphans text, note text NOT NULL);
COMMENT ON TABLE meta.links IS 'Опись связей наборов (world/links.csv): откуда, куда, вид, правило разбора ключа, что ставит база, допуск сирот';
INSERT INTO meta.links VALUES
    ('air.airports.city_id>wld.cities', 'air', 'airports', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_air_airports_city_id__wld_cities', '{}'::text[], '0', 'город «Мира» той же страны по названию или ближайший; city_km — расстояние; NULL — нет города'),
    ('air.airports.country_code>wld.countries', 'air', 'airports', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_air_airports_country_code__wld_countries', '{}'::text[], '0', 'alpha-2 справочника генератора → alpha-3 «Мира»; market — по подрегиону ООН countries.region (правило, не ключ)'),
    ('air.bookings.first_passenger_country_code>wld.countries', 'air', 'bookings', ARRAY['first_passenger_country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_air_bookings_first_passenger_country_code__wld_countries', '{}'::text[], '0', 'страна документа первого пассажира, alpha-3'),
    ('air.airports.timezone>wld.timezones', 'air', 'airports', ARRAY['timezone']::text[], 'wld', 'timezones', ARRAY['id']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_air_airports_timezone__wld_timezones', '{}'::text[], '0', 'пояс демобазы; 102 из 308 — ссылки IANA (Africa/Accra → Africa/Abidjan, Asia/Rangoon): в timezones есть, сравнивать по canonical'),
    ('sto.cities.airport_code>air.airports', 'sto', 'cities', ARRAY['airport_code']::text[], 'air', 'airports', ARRAY['airport_code']::text[], 'fk_input', NULL, NULL, 'touch', '1:1', 'fk', 'x_sto_cities_airport_code__air_airports', '{}'::text[], '0', 'главный аэропорт города; город «Кременъ» к «Миру» — только через air.airports.city_id (своего city_id → wld нет)'),
    ('sto.cities.name_ru>air.airports~copy', 'sto', 'cities', ARRAY['name_ru', 'name_en', 'timezone']::text[], 'air', 'airports', ARRAY['city_ru', 'city_en', 'timezone']::text[], 'verbatim', NULL, NULL, 'none', 'N:1', 'check', NULL, '{}'::text[], NULL, 'откуда: name_ru, name_en, timezone; куда: airports (city_ru, city_en, timezone); название и пояс — из аэропортов города (name_en — с исправленными опечатками); lat/lon — среднее аэропортов города'),
    ('sto.cities.airport_code>wld.cities~rule', 'sto', 'cities', ARRAY['airport_code']::text[], 'wld', 'cities', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'откуда: airport_code → air.airports.city_id; тот же город: sto.cities ⋈ air.airports ON airport_code ⋈ wld.cities ON city_id; так делают mov, spt, bnk, net, sup, hld'),
    ('sto.cities.timezone>wld.timezones', 'sto', 'cities', ARRAY['timezone']::text[], 'wld', 'timezones', ARRAY['id']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sto_cities_timezone__wld_timezones', '{}'::text[], '0', 'пояс IANA (TZ_FIX Балаково в коде)'),
    ('sto.cities.region_ru>wld.subdivisions~nsi', 'sto', 'cities', ARRAY['region_ru', 'region_en']::text[], 'wld', 'subdivisions', ARRAY['name_ru', 'name']::text[], 'future_wld', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'откуда: region_ru, region_en; куда: subdivisions (name_ru, name); субъект РФ набран руками (cities-ru.tsv); в wld — subdivisions (GeoNames admin1 + Wikidata); ключа нет — по названию'),
    ('sto.cities.federal_district>wld.federal_districts', 'sto', 'cities', ARRAY['federal_district']::text[], 'wld', 'federal_districts', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sto_cities_federal_district__wld_federal_districts', '{}'::text[], '0', 'коды central … far_east совпадают с wld.federal_districts.code'),
    ('sto.brands.origin_country>wld.countries', 'sto', 'brands', ARRAY['origin_country']::text[], 'wld', 'countries', ARRAY['code2']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sto_brands_origin_country__wld_countries', '{}'::text[], 'full', '2 бренда — страна TW, её нет в «Мире» (исключение справочника); alpha-2 (CN, RU, DE…), не alpha-3 как у остальных наборов — соединять по countries.code2 (UNIQUE есть)'),
    ('sto.activation_codes.plan_code>mov.plans~rule', 'sto', 'activation_codes', ARRAY['plan_code']::text[], 'mov', 'plans', ARRAY['code']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'тариф кода «Свартальвхейма» (сейчас только standard); код совпадает по значению'),
    ('sto.orders.customer_id>mov.shoot_blocks~rule', 'sto', 'orders', ARRAY['customer_id', 'delivered_at']::text[], 'mov', 'shoot_blocks', ARRAY['city_id', 'starts_on']::text[], 'semantic', NULL, NULL, 'none', '1:N', 'task', NULL, '{}'::text[], NULL, 'откуда: customer_id (ООО «Свартальвхейм Продакшн»), delivered_at, город адреса; куда: shoot_blocks (city_id, starts_on); core.world.Productions: заказы компании-покупателя с доставкой в город съёмок перед каждым блоком; город — через sto.cities → air → wld'),
    ('sto.order_items.product_id>mov.devices~rule', 'sto', 'order_items', ARRAY['product_id']::text[], 'mov', 'devices', ARRAY['model']::text[], 'semantic', NULL, NULL, 'none', '1:0..1', 'task', NULL, '{}'::text[], NULL, 'откуда: product_id (Svartalfheim Box / Box Pro); приставка из заказа → устройство зрителя; мост — sto.activation_codes(order_id, line_no) → mov.activations(code, device_id)'),
    ('auc.cities.id>sto.cities', 'auc', 'cities', ARRAY['id']::text[], 'sto', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', '1:1', 'fk', 'x_auc_cities_id__sto_cities', '{}'::text[], '0', 'вся таблица sto.cities с теми же id (149)'),
    ('auc.cities.name_ru>sto.cities~copy', 'auc', 'cities', ARRAY['name_ru', 'name_en', 'region_ru', 'federal_district', 'lat', 'lon', 'timezone', 'population']::text[], 'sto', 'cities', '{}'::text[], 'verbatim', NULL, NULL, 'none', '1:1', 'check', NULL, '{}'::text[], NULL, 'откуда: name_ru, name_en, region_ru, federal_district, lat, lon, timezone, population; куда: cities (те же поля); копия «как есть»; region_en и airport_code не взяты'),
    ('auc.clients.city_id>sto.cities', 'auc', 'clients', ARRAY['city_id']::text[], 'sto', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_auc_clients_city_id__sto_cities', '{}'::text[], '0', 'FK внутри auc → auc.cities (копия sto.cities); так же offices.city_id, sessions.city_id; к «Миру» — через sto.cities.airport_code → air'),
    ('auc.clients_aud.city_id>sto.cities', 'auc', 'clients_aud', ARRAY['city_id']::text[], 'sto', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_auc_clients_aud_city_id__sto_cities', '{}'::text[], '0', 'город клиента на ревизию (clients_aud, auc-gen 0.2.0)'),
    ('auc.client_history_dwh.city_id>sto.cities', 'auc', 'client_history_dwh', ARRAY['city_id']::text[], 'sto', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_auc_client_history_dwh_city_id__sto_cities', '{}'::text[], '0', 'город версии SCD2 «грязной» истории хранилища (auc-gen 0.2.0)'),
    ('auc.makers.country>wld.countries', 'auc', 'makers', ARRAY['country']::text[], 'wld', 'countries', ARRAY['code2']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_auc_makers_country__wld_countries', '{}'::text[], '0', '17 стран кодом alpha-2 (Country в коде); вне ISO-кода — нет'),
    ('auc.cities.timezone>wld.timezones', 'auc', 'cities', ARRAY['timezone']::text[], 'wld', 'timezones', ARRAY['id']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_auc_cities_timezone__wld_timezones', '{}'::text[], '0', 'пояс из sto.cities'),
    ('auc.cities.federal_district>wld.federal_districts', 'auc', 'cities', ARRAY['federal_district']::text[], 'wld', 'federal_districts', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_auc_cities_federal_district__wld_federal_districts', '{}'::text[], '0', 'как у sto'),
    ('mov.people.birth_city_id>wld.cities', 'mov', 'people', ARRAY['birth_city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_people_birth_city_id__wld_cities', '{}'::text[], '0', 'город места рождения'),
    ('mov.companies.hq_city_id>wld.cities', 'mov', 'companies', ARRAY['hq_city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_companies_hq_city_id__wld_cities', '{}'::text[], '0', 'город штаб-квартиры'),
    ('mov.places.city_id>wld.cities', 'mov', 'places', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_places_city_id__wld_cities', '{}'::text[], '0', 'GeoNames ID места или ближайший город ≤ 30 км; city_km'),
    ('mov.movies_locations.city_id>wld.cities', 'mov', 'movies_locations', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_movies_locations_city_id__wld_cities', '{}'::text[], '0', 'город места съёмок фильма'),
    ('mov.movies_settings.city_id>wld.cities', 'mov', 'movies_settings', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_movies_settings_city_id__wld_cities', '{}'::text[], '0', 'город места действия'),
    ('mov.crew.city_id>wld.cities', 'mov', 'crew', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_crew_city_id__wld_cities', '{}'::text[], '0', 'где живёт член группы своего кино'),
    ('mov.shoot_blocks.city_id>wld.cities', 'mov', 'shoot_blocks', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_shoot_blocks_city_id__wld_cities', '{}'::text[], '0', 'город съёмок (core.world.Productions)'),
    ('mov.users.city_id>wld.cities', 'mov', 'users', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_users_city_id__wld_cities', '{}'::text[], '0', 'город зрителя; у канала partner — город покупателя кода через sto.cities → air.airports'),
    ('mov.cdn_edges.city_id>wld.cities', 'mov', 'cdn_edges', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_cdn_edges_city_id__wld_cities', '{}'::text[], '0', 'город точки CDN кинотеатра'),
    ('mov.movies_countries.country_code>wld.countries~rule', 'mov', 'movies_countries', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'внешний ключ — на wld.country_codes (строка future_wld); бывшие страны (SUN, DDR, CSK, YUG, …) в countries нет — в 2027 через wld.country_codes'),
    ('mov.movies_countries.country_code>wld.country_codes', 'mov', 'movies_countries', ARRAY['country_code']::text[], 'wld', 'country_codes', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_movies_countries_country_code__wld_country_codes', '{}'::text[], '0', 'country_codes = 244 текущих + бывшие ISO 3166-3'),
    ('mov.people_countries.country_code>wld.countries~rule', 'mov', 'people_countries', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'внешний ключ — на wld.country_codes (строка future_wld); бывшие страны (SUN, DDR, CSK, YUG, …) в countries нет — в 2027 через wld.country_codes'),
    ('mov.people_countries.country_code>wld.country_codes', 'mov', 'people_countries', ARRAY['country_code']::text[], 'wld', 'country_codes', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_people_countries_country_code__wld_country_codes', '{}'::text[], '0', 'country_codes = 244 текущих + бывшие ISO 3166-3'),
    ('mov.companies.country_code>wld.countries~rule', 'mov', 'companies', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'внешний ключ — на wld.country_codes (строка future_wld); бывшие страны (SUN, DDR, CSK, YUG, …) в countries нет — в 2027 через wld.country_codes'),
    ('mov.companies.country_code>wld.country_codes', 'mov', 'companies', ARRAY['country_code']::text[], 'wld', 'country_codes', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_companies_country_code__wld_country_codes', '{}'::text[], '0', 'country_codes = 244 текущих + бывшие ISO 3166-3'),
    ('mov.movies_releases.country_code>wld.countries~rule', 'mov', 'movies_releases', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'внешний ключ — на wld.country_codes (строка future_wld); бывшие страны (SUN, DDR, CSK, YUG, …) в countries нет — в 2027 через wld.country_codes'),
    ('mov.movies_releases.country_code>wld.country_codes', 'mov', 'movies_releases', ARRAY['country_code']::text[], 'wld', 'country_codes', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_movies_releases_country_code__wld_country_codes', '{}'::text[], '0', 'country_codes = 244 текущих + бывшие ISO 3166-3'),
    ('mov.places.country_code>wld.countries~rule', 'mov', 'places', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'внешний ключ — на wld.country_codes (строка future_wld); бывшие страны (SUN, DDR, CSK, YUG, …) в countries нет — в 2027 через wld.country_codes'),
    ('mov.places.country_code>wld.country_codes', 'mov', 'places', ARRAY['country_code']::text[], 'wld', 'country_codes', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_places_country_code__wld_country_codes', '{}'::text[], '0', 'country_codes = 244 текущих + бывшие ISO 3166-3'),
    ('mov.cdn_edges.country_code>wld.countries', 'mov', 'cdn_edges', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_cdn_edges_country_code__wld_countries', '{}'::text[], '0', 'страна точки CDN (из города «Мира»)'),
    ('mov.movies_languages.language_code>wld.languages', 'mov', 'movies_languages', ARRAY['language_code']::text[], 'wld', 'languages', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_movies_languages_language_code__wld_languages', '{}'::text[], 'full', 'ISO 639-1, иначе 639-3 (cmn, sh, zxx…) — wld.languages строится под коды mov'),
    ('mov.movies_titles.lang>wld.languages', 'mov', 'movies_titles', ARRAY['lang']::text[], 'wld', 'languages', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_movies_titles_lang__wld_languages', '{}'::text[], 'full', 'код языка метки Wikidata (бывают варианты вроде en-gb, zh-hans)'),
    ('mov.activations.code>sto.activation_codes', 'mov', 'activations', ARRAY['code']::text[], 'sto', 'activation_codes', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', '1:1', 'fk', 'x_mov_activations_code__sto_activation_codes', '{}'::text[], '0', 'код подписки, проданный «Кременъ»; сам покупатель или получатель подарка (core.world.MovieCodes)'),
    ('mov.activation_attempts.code>sto.activation_codes', 'mov', 'activation_attempts', ARRAY['code']::text[], 'sto', 'activation_codes', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:0..1', 'fk', 'x_mov_activation_attempts_code__sto_activation_codes', '{}'::text[], 'full', 'попытки активации с опечаткой в коде — по построению (≈ 4 %); попытки с опечаткой или чужим кодом — без пары (итог result ≠ ok)'),
    ('mov.production_trips.flight_id>air.flights', 'mov', 'production_trips', ARRAY['flight_id']::text[], 'air', 'flights', ARRAY['flight_id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_mov_production_trips_flight_id__air_flights', '{}'::text[], '0', 'перелёт группы рейсом авиа'),
    ('mov.cdn_edges.code>air.airports~copy', 'mov', 'cdn_edges', ARRAY['code']::text[], 'air', 'airports', ARRAY['airport_code']::text[], 'verbatim', NULL, NULL, 'none', 'N:1', 'check', NULL, '{}'::text[], NULL, 'откуда: code (первые 3 буквы); код точки = ИАТА главного аэропорта города + номер (OSF1); ключ внутри текста'),
    ('mov.users.id>sto.customers~rule', 'mov', 'users', ARRAY['id']::text[], 'sto', 'customers', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', '0..1:0..1', 'task', NULL, '{}'::text[], NULL, 'зритель канала partner, активировавший код сам, — покупатель кода; мост: activations.code → activation_codes.customer_id (без правила MovieCodes — и получатели подарков)'),
    ('mov.users.gender>sto.customers~copy', 'mov', 'users', ARRAY['gender', 'birth_year', 'city_id']::text[], 'sto', 'customers', ARRAY['gender', 'birth_year', 'city_id']::text[], 'verbatim', NULL, NULL, 'none', '0..1:1', 'check', NULL, '{}'::text[], NULL, 'откуда: gender, birth_year, city_id; куда: customers (gender, birth_year, city_id); у зрителя-покупателя пол и год — как у клиента; город — город «Мира» аэропорта города клиента'),
    ('mov.users.id>sto.customers~truth', 'mov', 'users', ARRAY['id']::text[], 'sto', 'customers', ARRAY['id']::text[], 'truth_sup', NULL, NULL, 'none', '0..1:0..1', 'mdm', 'mdm.truth_mov mdm.truth_sto', '{}'::text[], NULL, 'один человек — запись mov.users и запись sto.customers: mdm.truth_mov ⋈ mdm.truth_sto по person_id'),
    ('gam.regions.city_id>wld.cities', 'gam', 'regions', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_regions_city_id__wld_cities', '{}'::text[], '0', 'город дата-центра'),
    ('gam.region_latency.city_id>wld.cities', 'gam', 'region_latency', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_region_latency_city_id__wld_cities', '{}'::text[], '0', 'город × регион: задержка'),
    ('gam.players.city_id>wld.cities', 'gam', 'players', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_players_city_id__wld_cities', '{}'::text[], '0', 'город игрока; у привязанных к зрителю — город зрителя'),
    ('gam.sessions.city_id>wld.cities', 'gam', 'sessions', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_sessions_city_id__wld_cities', '{}'::text[], '0', 'город входа по адресу'),
    ('gam.players.country_code>wld.countries', 'gam', 'players', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_players_country_code__wld_countries', '{}'::text[], '0', 'страна игрока alpha-3'),
    ('gam.purchases.country_code>wld.countries', 'gam', 'purchases', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_purchases_country_code__wld_countries', '{}'::text[], '0', 'страна покупки — валюта цены'),
    ('gam.account_links.movie_user_id>mov.users', 'gam', 'account_links', ARRAY['movie_user_id']::text[], 'mov', 'users', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_account_links_movie_user_id__mov_users', '{}'::text[], '0', '≈ 18 % зрителей; явная привязка — тот же человек'),
    ('gam.perk_claims.movie_subscription_id>mov.subscriptions', 'gam', 'perk_claims', ARRAY['movie_subscription_id']::text[], 'mov', 'subscriptions', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:0..1', 'fk', 'x_gam_perk_claims_movie_subscription_id__mov_subscriptions', '{}'::text[], '0', 'NULL — отказ no_subscription'),
    ('gam.players.city_id>mov.users~copy', 'gam', 'players', ARRAY['city_id', 'birth_year']::text[], 'mov', 'users', ARRAY['city_id', 'birth_year']::text[], 'verbatim', NULL, NULL, 'none', '0..1:1', 'check', NULL, '{}'::text[], NULL, 'откуда: city_id, birth_year; куда: users (city_id, birth_year); у привязанных игроков город и год рождения — зрителя (через account_links)'),
    ('gam.platforms.platform>mov.devices~rule', 'gam', 'platforms', ARRAY['platform']::text[], 'mov', 'devices', ARRAY['model']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'откуда: platform = tv; куда: devices (model (Svartalfheim Box*)); телевизор — только у владельца приставки и не раньше её first_seen_at; мост — account_links'),
    ('gam.players.id>mov.users~truth', 'gam', 'players', ARRAY['id']::text[], 'mov', 'users', ARRAY['id']::text[], 'truth_sup', NULL, NULL, 'none', '0..1:0..1', 'mdm', 'mdm.truth_gam mdm.truth_mov', '{}'::text[], NULL, 'один человек — запись gam.players и запись mov.users: mdm.truth_gam ⋈ mdm.truth_mov по person_id'),
    ('gam.purchases.currency>wld.currencies', 'gam', 'purchases', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_purchases_currency__wld_currencies', '{}'::text[], '0', '12 валют цены (Geo.CURRENCIES); знаки — currencies.minor_units'),
    ('gam.offer_prices.currency>wld.currencies', 'gam', 'offer_prices', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_offer_prices_currency__wld_currencies', '{}'::text[], '0', 'цена предложения по валютам'),
    ('gam.players.language>wld.languages', 'gam', 'players', ARRAY['language']::text[], 'wld', 'languages', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_players_language__wld_languages', '{}'::text[], '0', 'язык клиента игры (ru/en…)'),
    ('gam.chat_messages.language>wld.languages', 'gam', 'chat_messages', ARRAY['language']::text[], 'wld', 'languages', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_chat_messages_language__wld_languages', '{}'::text[], '0', 'язык клиента автора, ISO 639-1 (как players.language)'),
    ('gam.clan_messages.language>wld.languages', 'gam', 'clan_messages', ARRAY['language']::text[], 'wld', 'languages', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_clan_messages_language__wld_languages', '{}'::text[], '0', 'язык текста, ISO 639-1'),
    ('gam.moderators.language>wld.languages', 'gam', 'moderators', ARRAY['language']::text[], 'wld', 'languages', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_gam_moderators_language__wld_languages', '{}'::text[], '0', 'язык работы модератора: ru, en'),
    ('spt.stadiums.city_id>wld.cities', 'spt', 'stadiums', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_stadiums_city_id__wld_cities', '{}'::text[], '0', 'город стадиона'),
    ('spt.clubs.city_id>wld.cities', 'spt', 'clubs', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_clubs_city_id__wld_cities', '{}'::text[], '0', 'город клуба'),
    ('spt.referees.city_id>wld.cities', 'spt', 'referees', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_referees_city_id__wld_cities', '{}'::text[], '0', 'город судьи'),
    ('spt.fans.city_id>wld.cities', 'spt', 'fans', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_fans_city_id__wld_cities', '{}'::text[], '0', 'город болельщика (у клиентов «Кременъ» — город магазина → аэропорт → «Мир»)'),
    ('spt.team_trips.from_city_id>wld.cities', 'spt', 'team_trips', ARRAY['from_city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_team_trips_from_city_id__wld_cities', '{}'::text[], '0', 'выезд: откуда'),
    ('spt.team_trips.to_city_id>wld.cities', 'spt', 'team_trips', ARRAY['to_city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_team_trips_to_city_id__wld_cities', '{}'::text[], '0', 'выезд: куда'),
    ('spt.players.country_code>wld.countries', 'spt', 'players', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_players_country_code__wld_countries', '{}'::text[], '0', 'гражданство alpha-3'),
    ('spt.coaches.country_code>wld.countries', 'spt', 'coaches', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_coaches_country_code__wld_countries', '{}'::text[], '0', 'гражданство alpha-3'),
    ('spt.team_trips.flight_id>air.flights', 'spt', 'team_trips', ARRAY['flight_id']::text[], 'air', 'flights', ARRAY['flight_id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:0..1', 'fk', 'x_spt_team_trips_flight_id__air_flights', '{}'::text[], '0', 'NULL — автобус/поезд; «Мидгард» — с пересадкой в Москве'),
    ('spt.broadcast_views.user_id>mov.users', 'spt', 'broadcast_views', ARRAY['user_id']::text[], 'mov', 'users', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_broadcast_views_user_id__mov_users', '{}'::text[], '0', 'зритель эфира — пользователь «Свартальвхейма»'),
    ('spt.broadcast_views.device_id>mov.devices', 'spt', 'broadcast_views', ARRAY['device_id']::text[], 'mov', 'devices', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_broadcast_views_device_id__mov_devices', '{}'::text[], '0', 'устройство — своё (devices.user_id = user_id)'),
    ('spt.broadcast_views.user_id>mov.subscriptions~rule', 'spt', 'broadcast_views', ARRAY['user_id', 'started_at']::text[], 'mov', 'subscriptions', ARRAY['user_id', 'started_at', 'ends_at']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'откуда: user_id, started_at; куда: subscriptions (user_id, [started_at, ends_at)); эфир — только при действующей подписке; потоков не больше plans.max_streams вместе с mov.views'),
    ('spt.fans.id>sto.customers~rule', 'spt', 'fans', ARRAY['id']::text[], 'sto', 'customers', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', '0..1:0..1', 'task', NULL, '{}'::text[], NULL, 'core.world.StoreFans: ≈ 10 % болельщиков — клиенты «Кременъ» из города клуба; ключа нет: имя, пол, год, фамилия со швом малой долей'),
    ('spt.fans.first_name>sto.customers~copy', 'spt', 'fans', ARRAY['first_name', 'last_name', 'sex', 'birth_year']::text[], 'sto', 'customers', ARRAY['first_name', 'last_name', 'gender', 'birth_year']::text[], 'verbatim', NULL, NULL, 'none', '0..1:1', 'check', NULL, '{}'::text[], NULL, 'откуда: first_name, last_name, sex, birth_year; куда: customers (first_name, last_name, gender, birth_year); имя, пол, год — как у клиента; фамилия — со швом «ё/е»/опечаткой малой долей'),
    ('spt.fans.id>sto.customers~truth', 'spt', 'fans', ARRAY['id']::text[], 'sto', 'customers', ARRAY['id']::text[], 'truth_sup', NULL, NULL, 'none', '0..1:0..1', 'mdm', 'mdm.truth_spt mdm.truth_sto', '{}'::text[], NULL, 'один человек — запись spt.fans и запись sto.customers: mdm.truth_spt ⋈ mdm.truth_sto по person_id'),
    ('spt.stadiums.timezone>wld.timezones', 'spt', 'stadiums', ARRAY['timezone']::text[], 'wld', 'timezones', ARRAY['id']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_spt_stadiums_timezone__wld_timezones', '{}'::text[], '0', 'пояс стадиона (из города «Мира»)'),
    ('bnk.clients.city_id>wld.cities', 'bnk', 'clients', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_clients_city_id__wld_cities', '{}'::text[], '0', 'город клиента (у клиентов «Кременъ» — через аэропорт)'),
    ('bnk.merchants.city_id>wld.cities', 'bnk', 'merchants', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_merchants_city_id__wld_cities', '{}'::text[], '0', 'город точки; онлайн — NULL'),
    ('bnk.organizations.city_id>wld.cities', 'bnk', 'organizations', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_organizations_city_id__wld_cities', '{}'::text[], '0', 'город организации'),
    ('bnk.banks.country_code>wld.countries', 'bnk', 'banks', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_banks_country_code__wld_countries', '{}'::text[], '0', 'страна банка'),
    ('bnk.merchants.country_code>wld.countries', 'bnk', 'merchants', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_merchants_country_code__wld_countries', '{}'::text[], '0', 'страна точки'),
    ('bnk.organizations.country_code>wld.countries', 'bnk', 'organizations', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_organizations_country_code__wld_countries', '{}'::text[], '0', 'страна организации'),
    ('bnk.logins.country_code>wld.countries', 'bnk', 'logins', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_logins_country_code__wld_countries', '{}'::text[], '0', 'страна входа (из-за рубежа)'),
    ('bnk.card_operations.reference>sto.orders', 'bnk', 'card_operations', ARRAY['reference']::text[], 'sto', 'orders', ARRAY['id']::text[], 'fk_input', NULL, 'merchant_id=1', 'touch', 'N:1', 'bridge', 'bridge.bnk_card_operations', ARRAY['sto_orders_id']::text[], 'full', 'заложенная опечатка в номере заказа (цифра удвоена, ≈ 0,2 %); номер заказа «Кременъ» (точка 1); число — пересекается с id платежей Movie и заказов лиги; verbatimSource'),
    ('bnk.transfers.reference>sto.orders', 'bnk', 'transfers', ARRAY['reference']::text[], 'sto', 'orders', ARRAY['id']::text[], 'fk_input', NULL, 'merchant_id=1', 'touch', 'N:1', 'bridge', 'bridge.bnk_transfers', ARRAY['sto_orders_id']::text[], '0', 'переводы C2B и возвраты (kind c2b, refund) — только у них есть точка и ключ; СБП C2B и возвраты; у прочих переводов reference — D-…, LN-… (свои договоры)'),
    ('bnk.card_operations.reference>mov.payments', 'bnk', 'card_operations', ARRAY['reference']::text[], 'mov', 'payments', ARRAY['id']::text[], 'fk_input', NULL, 'merchant_id=2', 'touch', 'N:1', 'bridge', 'bridge.bnk_card_operations', ARRAY['mov_payments_id']::text[], '0', 'id оплаты «Свартальвхейма» (точка 2); число; verbatimSource'),
    ('bnk.transfers.reference>mov.payments', 'bnk', 'transfers', ARRAY['reference']::text[], 'mov', 'payments', ARRAY['id']::text[], 'fk_input', NULL, 'merchant_id=2', 'touch', 'N:1', 'bridge', 'bridge.bnk_transfers', ARRAY['mov_payments_id']::text[], '0', 'переводы C2B и возвраты (kind c2b, refund) — только у них есть точка и ключ; СБП C2B и возвраты; у прочих переводов reference — D-…, LN-… (свои договоры)'),
    ('bnk.card_operations.reference>air.bookings', 'bnk', 'card_operations', ARRAY['reference']::text[], 'air', 'bookings', ARRAY['book_ref']::text[], 'fk_input', NULL, 'merchant_id=3', 'touch', 'N:1', 'bridge', 'bridge.bnk_card_operations', ARRAY['air_bookings_book_ref']::text[], '0', 'book_ref брони (точка 3 «PG Airlines»); текст 6 знаков; verbatimSource'),
    ('bnk.card_operations.reference>gam.purchases', 'bnk', 'card_operations', ARRAY['reference']::text[], 'gam', 'purchases', ARRAY['number']::text[], 'fk_input', NULL, 'merchant_id=59807', 'touch', 'N:1', 'bridge', 'bridge.bnk_card_operations', ARRAY['gam_purchases_number']::text[], '0', 'номер покупки VG-… (точка «Вигрид»); не purchases.id; verbatimSource'),
    ('bnk.transfers.reference>gam.purchases', 'bnk', 'transfers', ARRAY['reference']::text[], 'gam', 'purchases', ARRAY['number']::text[], 'fk_input', NULL, 'merchant_id=59807', 'touch', 'N:1', 'bridge', 'bridge.bnk_transfers', ARRAY['gam_purchases_number']::text[], '0', 'переводы C2B и возвраты (kind c2b, refund) — только у них есть точка и ключ; СБП C2B и возвраты; у прочих переводов reference — D-…, LN-… (свои договоры)'),
    ('bnk.card_operations.reference>spt.ticket_orders', 'bnk', 'card_operations', ARRAY['reference']::text[], 'spt', 'ticket_orders', ARRAY['id']::text[], 'fk_input', NULL, 'merchant_id>merchants.mcc=7941', 'touch', 'N:1', 'bridge', 'bridge.bnk_card_operations', ARRAY['spt_ticket_orders_id']::text[], '0', 'точки клубов лиги (MCC 7941, «ФК «…»» и «ФК «…», касса стадиона») — ключ в reference есть только у них: у прочих точек MCC 7941 он пуст; номер заказа билетов (точки клубов «ФК «…»» и касс стадионов); число; verbatimSource'),
    ('bnk.transfers.reference>spt.ticket_orders', 'bnk', 'transfers', ARRAY['reference']::text[], 'spt', 'ticket_orders', ARRAY['id']::text[], 'fk_input', NULL, 'merchant_id>merchants.mcc=7941', 'touch', 'N:1', 'bridge', 'bridge.bnk_transfers', ARRAY['spt_ticket_orders_id']::text[], '0', 'точки клубов лиги (MCC 7941, «ФК «…»» и «ФК «…», касса стадиона») — ключ в reference есть только у них: у прочих точек MCC 7941 он пуст; переводы C2B и возвраты (kind c2b, refund) — только у них есть точка и ключ; СБП C2B и возвраты; у прочих переводов reference — D-…, LN-… (свои договоры)'),
    ('bnk.card_operations.reference>sto.payments~rule', 'bnk', 'card_operations', ARRAY['reference', 'amount', 'operated_at']::text[], 'sto', 'payments', ARRAY['order_id', 'amount', 'at']::text[], 'semantic', NULL, NULL, 'none', '1:1', 'task', NULL, '{}'::text[], NULL, 'откуда: reference, amount, operated_at [merchant 1]; куда: payments (order_id, amount, at); оплата/отказ/отмена/возврат — операция с той же суммой и моментом'),
    ('bnk.clients.id>sto.customers~rule', 'bnk', 'clients', ARRAY['id']::text[], 'sto', 'customers', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', '0..1:0..1', 'task', NULL, '{}'::text[], NULL, 'core.world.BankPeople.storeClient: 6,5 % клиентов-людей; ключа нет — доказательство reference операций = номер заказа клиента'),
    ('bnk.clients.last_name>sto.customers~copy', 'bnk', 'clients', ARRAY['last_name', 'first_name', 'sex', 'birth_date']::text[], 'sto', 'customers', ARRAY['last_name', 'first_name', 'gender', 'birth_year']::text[], 'verbatim', NULL, NULL, 'none', '0..1:1', 'check', NULL, '{}'::text[], NULL, 'откуда: last_name, first_name, sex, birth_date; куда: customers (last_name, first_name, gender, birth_year); имя, фамилия, пол, год — из клиента «Кременъ» (дата рождения — внутри года); отчество — своё'),
    ('bnk.clients.id>sto.customers~truth', 'bnk', 'clients', ARRAY['id']::text[], 'sto', 'customers', ARRAY['id']::text[], 'truth_sup', NULL, NULL, 'none', '0..1:0..1', 'mdm', 'mdm.truth_bnk mdm.truth_sto', '{}'::text[], NULL, 'один человек — запись bnk.clients и запись sto.customers: mdm.truth_bnk ⋈ mdm.truth_sto по person_id'),
    ('bnk.clients.id>mov.users~rule', 'bnk', 'clients', ARRAY['id']::text[], 'mov', 'users', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', '0..1:0..1', 'task', NULL, '{}'::text[], NULL, 'BankPeople.movieClient: 8 % зрителей; «Имя Ф.» → полное имя; зритель-покупатель кода — часть клиента «Кременъ»'),
    ('bnk.clients.id>mov.users~truth', 'bnk', 'clients', ARRAY['id']::text[], 'mov', 'users', ARRAY['id']::text[], 'truth_sup', NULL, NULL, 'none', '0..1:0..1', 'mdm', 'mdm.truth_bnk mdm.truth_mov', '{}'::text[], NULL, 'один человек — запись bnk.clients и запись mov.users: mdm.truth_bnk ⋈ mdm.truth_mov по person_id'),
    ('bnk.clients.id>air.bookings~rule', 'bnk', 'clients', ARRAY['id']::text[], 'air', 'bookings', ARRAY['book_ref']::text[], 'semantic', NULL, NULL, 'none', '0..1:1', 'task', NULL, '{}'::text[], NULL, 'куда: bookings (book_ref (первый пассажир)); первый пассажир брони со страной документа банка → клиент; имя латиницей ↔ кириллица'),
    ('bnk.clients.id>air.bookings~truth', 'bnk', 'clients', ARRAY['id']::text[], 'air', 'bookings', ARRAY['book_ref']::text[], 'truth_sup', NULL, NULL, 'none', '0..1:1', 'mdm', 'mdm.truth_bnk mdm.truth_air', '{}'::text[], NULL, 'один человек — запись bnk.clients и запись air.bookings: mdm.truth_bnk ⋈ mdm.truth_air по person_id'),
    ('bnk.merchants.name>spt.clubs~copy', 'bnk', 'merchants', ARRAY['name']::text[], 'spt', 'clubs', ARRAY['name_ru']::text[], 'verbatim', NULL, NULL, 'none', '2:1', 'check', NULL, '{}'::text[], NULL, '«ФК «<name_ru>»» и «…, касса стадиона» — по две точки на клуб; city_id кассы = clubs.city_id'),
    ('bnk.merchants.id>spt.clubs~rule', 'bnk', 'merchants', ARRAY['id']::text[], 'spt', 'clubs', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', '2:1', 'task', NULL, '{}'::text[], NULL, 'ключа клуба у точки нет — только по названию'),
    ('bnk.merchants.id>any.any~rule', 'bnk', 'merchants', ARRAY['id']::text[], '*', '(набор-бренд)', '{}'::text[], 'semantic', NULL, NULL, 'none', '1:1', 'task', NULL, '{}'::text[], NULL, 'откуда: id (1, 2, 3, 59807); куда: *.(набор-бренд); 1 — «Кременъ» (sto), 2 — «Свартальвхейм» (mov), 3 — PG Airlines (air), 59807 — «Вигрид» (gam): номер зашит в генераторе'),
    ('bnk.clients.id>gam.players~rule', 'bnk', 'clients', ARRAY['id']::text[], 'gam', 'players', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', '0..1:0..1', 'task', NULL, '{}'::text[], NULL, 'покупки игры у учётных записей, привязанных к зрителям банка; reference = VG-…'),
    ('bnk.clients.id>spt.fans~rule', 'bnk', 'clients', ARRAY['id']::text[], 'spt', 'fans', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', '0..1:0..1', 'task', NULL, '{}'::text[], NULL, 'клиент «Кременъ» в банке, который по StoreFans — болельщик; тёзки — заказы не связаны'),
    ('bnk.banks.currency>wld.currencies', 'bnk', 'banks', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_banks_currency__wld_currencies', '{}'::text[], '0', 'ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units'),
    ('bnk.accounts.currency>wld.currencies', 'bnk', 'accounts', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_accounts_currency__wld_currencies', '{}'::text[], '0', 'ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units'),
    ('bnk.card_operations.currency>wld.currencies', 'bnk', 'card_operations', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_card_operations_currency__wld_currencies', '{}'::text[], '0', 'ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units'),
    ('bnk.card_operations.original_currency>wld.currencies', 'bnk', 'card_operations', ARRAY['original_currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_card_operations_original_currency__wld_currencies', '{}'::text[], '0', 'ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units'),
    ('bnk.transfers.currency>wld.currencies', 'bnk', 'transfers', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_transfers_currency__wld_currencies', '{}'::text[], '0', 'ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units'),
    ('bnk.transfers.recipient_currency>wld.currencies', 'bnk', 'transfers', ARRAY['recipient_currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_transfers_recipient_currency__wld_currencies', '{}'::text[], '0', 'ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units'),
    ('bnk.fx_rates.currency>wld.currencies', 'bnk', 'fx_rates', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_fx_rates_currency__wld_currencies', '{}'::text[], '0', 'ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units'),
    ('bnk.client_segments.currency>wld.currencies', 'bnk', 'client_segments', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_bnk_client_segments_currency__wld_currencies', '{}'::text[], '0', 'валюта банка (banks.currency) — валюта остатка и порогов'),
    ('net.sites.city_id>wld.cities', 'net', 'sites', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_net_sites_city_id__wld_cities', '{}'::text[], '0', 'город площадки'),
    ('net.subnets.city_id>wld.cities', 'net', 'subnets', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_net_subnets_city_id__wld_cities', '{}'::text[], '0', 'город по геобазе; NULL — блок без города'),
    ('net.sites.country_code>wld.countries', 'net', 'sites', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'touch', 'N:1', 'fk', 'x_net_sites_country_code__wld_countries', '{}'::text[], '0', 'alpha-3 (страна города)'),
    ('net.isps.country_code>wld.countries', 'net', 'isps', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'touch', 'N:1', 'fk', 'x_net_isps_country_code__wld_countries', '{}'::text[], '0', 'alpha-3 (страна города)'),
    ('net.subnets.country_code>wld.countries', 'net', 'subnets', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'semantic', NULL, NULL, 'touch', 'N:1', 'fk', 'x_net_subnets_country_code__wld_countries', '{}'::text[], '0', 'alpha-3 (страна города)'),
    ('net.sites.airport_code>air.airports', 'net', 'sites', ARRAY['airport_code']::text[], 'air', 'airports', ARRAY['airport_code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_net_sites_airport_code__air_airports', '{}'::text[], '0', 'ИАТА главного аэропорта города; code площадки — от него (SVO1)'),
    ('net.http_requests.ref>mov.views', 'net', 'http_requests', ARRAY['ref']::text[], 'mov', 'views', ARRAY['id']::text[], 'fk_input', NULL, 'route_id>routes.ref_kind=view', 'touch', 'N:1', 'bridge', 'bridge.net_http_requests', ARRAY['mov_views_id']::text[], '0', 'просмотр Movie; bigint, тот же момент, что у соседа'),
    ('net.http_requests.ref>sto.orders', 'net', 'http_requests', ARRAY['ref']::text[], 'sto', 'orders', ARRAY['id']::text[], 'fk_input', NULL, 'route_id>routes.ref_kind=order', 'touch', 'N:1', 'bridge', 'bridge.net_http_requests', ARRAY['sto_orders_id']::text[], '0', 'заказ «Кременъ»; bigint, тот же момент, что у соседа'),
    ('net.http_requests.ref>bnk.logins', 'net', 'http_requests', ARRAY['ref']::text[], 'bnk', 'logins', ARRAY['id']::text[], 'fk_input', NULL, 'route_id>routes.ref_kind=login', 'touch', 'N:1', 'bridge', 'bridge.net_http_requests', ARRAY['bnk_logins_id']::text[], '0', 'вход «Драупнира»; bigint, тот же момент, что у соседа'),
    ('net.http_requests.ref>sto.products', 'net', 'http_requests', ARRAY['ref']::text[], 'sto', 'products', ARRAY['id']::text[], 'fk_input', NULL, 'route_id>routes.ref_kind=product', 'touch', 'N:1', 'bridge', 'bridge.net_http_requests', ARRAY['sto_products_id']::text[], '0', 'товар «Кременъ»; bigint, тот же момент, что у соседа'),
    ('net.http_requests.ref>sto.categories', 'net', 'http_requests', ARRAY['ref']::text[], 'sto', 'categories', ARRAY['id']::text[], 'fk_input', NULL, 'route_id>routes.ref_kind=category', 'touch', 'N:1', 'bridge', 'bridge.net_http_requests', ARRAY['sto_categories_id']::text[], '0', 'категория (таблица не во входах — из products.category_id); bigint, тот же момент, что у соседа'),
    ('net.http_requests.ref>mov.movies', 'net', 'http_requests', ARRAY['ref']::text[], 'mov', 'movies', ARRAY['id']::text[], 'fk_input', NULL, 'route_id>routes.ref_kind=title', 'touch', 'N:1', 'bridge', 'bridge.net_http_requests', ARRAY['mov_movies_id']::text[], 'full', 'фильм (movies не во входах — из views.movie_id); bigint, тот же момент, что у соседа'),
    ('net.http_requests.ref>mov.originals', 'net', 'http_requests', ARRAY['ref']::text[], 'mov', 'originals', ARRAY['id']::text[], 'fk_input', NULL, 'route_id>routes.ref_kind=original', 'touch', 'N:1', 'bridge', 'bridge.net_http_requests', ARRAY['mov_originals_id']::text[], '0', 'свой проект (originals не во входах — из original_episodes); bigint, тот же момент, что у соседа'),
    ('net.playback_sessions.view_id>mov.views', 'net', 'playback_sessions', ARRAY['view_id']::text[], 'mov', 'views', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', '0..1:1', 'fk', 'x_net_playback_sessions_view_id__mov_views', '{}'::text[], '0', 'kind = view; NULL — abandoned/failed/preview'),
    ('net.cdn_trace.object>mov.movies', 'net', 'cdn_trace', ARRAY['object']::text[], 'mov', 'movies', ARRAY['id']::text[], 'fk_input', 'strip:m', NULL, 'touch', 'N:1', 'bridge', 'bridge.net_cdn_trace', ARRAY['mov_movies_id']::text[], 'full', 'ключ внутри текста с префиксом'),
    ('net.cdn_trace.object>mov.original_episodes', 'net', 'cdn_trace', ARRAY['object']::text[], 'mov', 'original_episodes', ARRAY['original_id', 'episode_no']::text[], 'fk_input', 're:^o([0-9]{1,9})e([0-9]{1,9})$', NULL, 'touch', 'N:1', 'bridge', 'bridge.net_cdn_trace', ARRAY['mov_original_episodes_original_id', 'mov_original_episodes_episode_no']::text[], '0', 'составной ключ внутри текста'),
    ('net.playback_sessions.view_id>mov.player_sessions~rule', 'net', 'playback_sessions', ARRAY['view_id']::text[], 'mov', 'player_sessions', ARRAY['view_id']::text[], 'semantic', NULL, NULL, 'none', '0..1:0..1', 'task', NULL, '{}'::text[], NULL, 'две стороны одного просмотра: CDN (net) и телеметрия плеера (mov, расширение); независимы — моменты и качество могут расходиться'),
    ('net.sites.city_id>mov.cdn_edges~rule', 'net', 'sites', ARRAY['city_id', 'code']::text[], 'mov', 'cdn_edges', ARRAY['city_id', 'code']::text[], 'semantic', NULL, NULL, 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'откуда: city_id, code; куда: cdn_edges (city_id, code); точки CDN кино в двух наборах (net.sites kind=pop и mov.cdn_edges) построены независимо: коды и списки не совпадают'),
    ('net.tenants.dataset>any.any~rule', 'net', 'tenants', ARRAY['dataset']::text[], '*', '(набор)', '{}'::text[], 'semantic', NULL, NULL, 'none', '1:1', 'task', NULL, '{}'::text[], NULL, 'куда: (набор) (код выпуска); svartalfheim → mov-data-v1, kremen → sto-data-v1, draupnir → bnk-data-v1'),
    ('net.http_requests.at>sto.sessions~rule', 'net', 'http_requests', ARRAY['at', 'client_ip', 'user_agent']::text[], 'sto', 'sessions', ARRAY['started_at', 'device']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'откуда: at, client_ip, user_agent; куда: sessions (started_at, device); запросы сайта — по сессиям «Кременъ» (посетитель, устройство, время); id сессии не хранится'),
    ('net.http_requests.user_agent>mov.devices~rule', 'net', 'http_requests', ARRAY['user_agent']::text[], 'mov', 'devices', ARRAY['kind', 'os']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'куда: devices (kind, os); тип и ОС устройства зрителя → клиент запроса; так же bnk.devices.platform'),
    ('crp.users.city_id>wld.cities', 'crp', 'users', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_crp_users_city_id__wld_cities', '{}'::text[], '0', 'город пользователя'),
    ('crp.block_seen.city_id>wld.cities', 'crp', 'block_seen', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_crp_block_seen_city_id__wld_cities', '{}'::text[], '0', 'город узла сети'),
    ('crp.users.id>bnk.clients~rule', 'crp', 'users', ARRAY['id']::text[], 'bnk', 'clients', ARRAY['id']::text[], 'semantic', NULL, NULL, 'none', '0..1:0..1', 'task', NULL, '{}'::text[], NULL, 'core.world.ExchangeUsers: ≈ 12 % клиентов «Драупнира» (25 тыс. full); свой номер, ФИО и дата рождения — со швом малой долей'),
    ('crp.users.last_name>bnk.clients~copy', 'crp', 'users', ARRAY['last_name', 'first_name', 'middle_name', 'sex', 'birth_date']::text[], 'bnk', 'clients', '{}'::text[], 'verbatim', NULL, NULL, 'none', '0..1:1', 'check', NULL, '{}'::text[], NULL, 'откуда: last_name, first_name, middle_name, sex, birth_date; куда: clients (те же); ФИО и дата рождения — из клиента банка (шов «ё/е», опечатка, переезд — малой долей)'),
    ('crp.users.id>bnk.clients~truth', 'crp', 'users', ARRAY['id']::text[], 'bnk', 'clients', ARRAY['id']::text[], 'truth_sup', NULL, NULL, 'none', '0..1:0..1', 'mdm', 'mdm.truth_crp mdm.truth_bnk', '{}'::text[], NULL, 'один человек — запись crp.users и запись bnk.clients: mdm.truth_crp ⋈ mdm.truth_bnk по person_id'),
    ('crp.bank_details.bank_name>bnk.banks~copy', 'crp', 'bank_details', ARRAY['bank_name']::text[], 'bnk', 'banks', ARRAY['name']::text[], 'verbatim', NULL, NULL, 'none', 'N:0..1', 'check', NULL, '{}'::text[], NULL, '«Драупнир» или банк мира; прочие (Банк «Видар»…) — вне набора'),
    ('crp.bank_details.account_mask>bnk.accounts~copy', 'crp', 'bank_details', ARRAY['account_mask', 'holder_name']::text[], 'bnk', 'accounts', ARRAY['number_mask']::text[], 'verbatim', NULL, NULL, 'none', '1:1', 'task', NULL, '{}'::text[], NULL, 'откуда: account_mask, holder_name; куда: accounts (number_mask (+ clients)); у клиентов «Драупнира» маска = маска счёта банка; мост — маска + ФИО (масок мало: ********)'),
    ('crp.p2p_orders.amount>bnk.transfers~rule', 'crp', 'p2p_orders', ARRAY['amount', 'paid_at']::text[], 'bnk', 'transfers', ARRAY['amount', 'created_at']::text[], 'semantic', NULL, NULL, 'none', '1:1', 'task', NULL, '{}'::text[], NULL, 'откуда: amount, paid_at (сделки клиентов «Драупнира»); куда: transfers (amount, created_at); сделка P2P = перевод банка человеку вне набора ровно по сумме и моменту (покупка — исходящий, продажа — входящий); id перевода не хранится'),
    ('crp.p2p_ads.row>bnk.transfers~copy', 'crp', 'p2p_ads', '{}'::text[], 'bnk', 'transfers', ARRAY['external_name', 'external_bank']::text[], 'verbatim', NULL, NULL, 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'откуда: merchant «Имя Ф.» и банк; куда: transfers (external_name, external_bank); мерчанты P2P — те же маски «Имя Ф.» и банки сторон, что в переводах банка'),
    ('crp.p2p_orders.amount_rub>bnk.fx_rates~rule', 'crp', 'p2p_orders', ARRAY['amount_rub']::text[], 'bnk', 'fx_rates', ARRAY['day', 'currency', 'rub_per_unit']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'откуда: amount_rub (USD, EUR); куда: fx_rates (day, currency, rub_per_unit); рублёвый эквивалент = сумма × курс банка дня создания (по Москве)'),
    ('crp.index_prices.rub>bnk.fx_rates~rule', 'crp', 'index_prices', ARRAY['rub']::text[], 'bnk', 'fx_rates', ARRAY['rub_per_unit']::text[], 'semantic', NULL, NULL, 'none', 'N:1', 'task', NULL, '{}'::text[], NULL, 'куда: fx_rates (rub_per_unit [USD]); рублёвый индекс = доллары × курс USD банка'),
    ('crp.users.blocked_at>bnk.fraud_checks~rule', 'crp', 'users', ARRAY['blocked_at', 'block_reason']::text[], 'bnk', 'fraud_checks', ARRAY['client_id', 'rule']::text[], 'semantic', NULL, NULL, 'none', '0..1:N', 'task', NULL, '{}'::text[], NULL, 'откуда: blocked_at, block_reason; куда: fraud_checks (client_id, rule = dropper_pattern / база ЦБ); дропперы банка и отказы «база ЦБ» — заложенные случаи; связь — через crp.users ↔ bnk.clients'),
    ('crp.bank_details.currency>wld.currencies', 'crp', 'bank_details', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_crp_bank_details_currency__wld_currencies', '{}'::text[], '0', 'RUB, USD, EUR; актив RUB набран руками'),
    ('crp.p2p_ads.fiat>wld.currencies', 'crp', 'p2p_ads', ARRAY['fiat']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_crp_p2p_ads_fiat__wld_currencies', '{}'::text[], '0', 'RUB, USD, EUR; актив RUB набран руками'),
    ('crp.p2p_orders.fiat>wld.currencies', 'crp', 'p2p_orders', ARRAY['fiat']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_crp_p2p_orders_fiat__wld_currencies', '{}'::text[], '0', 'RUB, USD, EUR; актив RUB набран руками'),
    ('crp.assets.code>wld.currencies~nsi', 'crp', 'assets', ARRAY['code']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'none', 'N:1', 'check', NULL, '{}'::text[], NULL, 'в assets — монеты и RUB вместе: ключ на wld.currencies только у фиата (RUB); откуда: code (RUB); RUB, USD, EUR; актив RUB набран руками'),
    ('sup.sites.city_id>wld.cities', 'sup', 'sites', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sup_sites_city_id__wld_cities', '{}'::text[], '0', 'площадка центра'),
    ('sup.mdm_records.city_id>wld.cities', 'sup', 'mdm_records', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sup_mdm_records_city_id__wld_cities', '{}'::text[], '0', 'город записи бренда'),
    ('sup.persons.city_id>wld.cities', 'sup', 'persons', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sup_persons_city_id__wld_cities', '{}'::text[], '0', 'город истинного человека'),
    ('sup.golden_customers.city_id>wld.cities', 'sup', 'golden_customers', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sup_golden_customers_city_id__wld_cities', '{}'::text[], '0', 'город золотой записи'),
    ('sup.mdm_records.country_code>wld.countries', 'sup', 'mdm_records', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sup_mdm_records_country_code__wld_countries', '{}'::text[], '0', 'страна игрока → язык поддержки'),
    ('sup.sites.timezone>wld.timezones', 'sup', 'sites', ARRAY['timezone']::text[], 'wld', 'timezones', ARRAY['id']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_sup_sites_timezone__wld_timezones', '{}'::text[], '0', 'пояс площадки'),
    ('sup.calendars.day>wld.work_calendar~nsi', 'sup', 'calendars', ARRAY['day', 'working', 'holiday']::text[], 'wld', 'work_calendar', ARRAY['date', 'kind']::text[], 'future_wld', NULL, NULL, 'none', '1:1', 'task', NULL, '{}'::text[], NULL, 'откуда: day, working, holiday; куда: work_calendar (date, kind); календари SLA — RuCalendar; сверка с wld.work_calendar по дням'),
    ('sup.brands.dataset>any.any~rule', 'sup', 'brands', ARRAY['dataset']::text[], '*', '(набор)', '{}'::text[], 'semantic', NULL, NULL, 'none', '1:1', 'task', NULL, '{}'::text[], NULL, 'куда: (набор) (код выпуска); 7 брендов + hvergelmir; авиакомпания — не бренд'),
    ('sup.mdm_records.source_key>sto.customers', 'sup', 'mdm_records', ARRAY['source_key']::text[], 'sto', 'customers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=customers', 'touch', '1:1', 'bridge', 'bridge.sup_mdm_records', ARRAY['sto_customers_id']::text[], '0', 'запись бренда; source_key — text'),
    ('sup.mdm_records.source_key>bnk.clients', 'sup', 'mdm_records', ARRAY['source_key']::text[], 'bnk', 'clients', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=clients', 'touch', '1:1', 'bridge', 'bridge.sup_mdm_records', ARRAY['bnk_clients_id']::text[], '0', 'запись бренда; source_key — text'),
    ('sup.mdm_records.source_key>crp.users', 'sup', 'mdm_records', ARRAY['source_key']::text[], 'crp', 'users', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=users', 'touch', '1:1', 'bridge', 'bridge.sup_mdm_records', ARRAY['crp_users_id']::text[], '0', 'запись бренда; source_key — text'),
    ('sup.mdm_records.source_key>gam.players', 'sup', 'mdm_records', ARRAY['source_key']::text[], 'gam', 'players', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=players', 'touch', '1:1', 'bridge', 'bridge.sup_mdm_records', ARRAY['gam_players_id']::text[], '0', 'запись бренда; source_key — text'),
    ('sup.mdm_records.source_key>auc.clients', 'sup', 'mdm_records', ARRAY['source_key']::text[], 'auc', 'clients', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=clients', 'touch', '1:1', 'bridge', 'bridge.sup_mdm_records', ARRAY['auc_clients_id']::text[], '0', 'запись бренда; source_key — text'),
    ('sup.mdm_records.source_key>spt.fans', 'sup', 'mdm_records', ARRAY['source_key']::text[], 'spt', 'fans', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=fans', 'touch', '1:1', 'bridge', 'bridge.sup_mdm_records', ARRAY['spt_fans_id']::text[], '0', 'запись бренда; source_key — text'),
    ('sup.mdm_records.source_key>mov.users', 'sup', 'mdm_records', ARRAY['source_key']::text[], 'mov', 'users', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=users', 'touch', '1:1', 'bridge', 'bridge.sup_mdm_records', ARRAY['mov_users_id']::text[], '0', 'запись бренда; source_key — text'),
    ('sup.mdm_records.source_key>air.bookings', 'sup', 'mdm_records', ARRAY['source_key']::text[], 'air', 'bookings', ARRAY['book_ref']::text[], 'fk_input', NULL, 'dataset=air-data-v1 source_table=bookings', 'touch', '1:1', 'bridge', 'bridge.sup_mdm_records', ARRAY['air_bookings_book_ref']::text[], '0', 'запись бренда; source_key — text (book_ref — пассажир брони «Драупнира»)'),
    ('sup.person_records.bank_store_ref>bnk.clients', 'sup', 'person_records', ARRAY['record_id', 'person_id', 'evidence', 'evidence_key']::text[], 'bnk', 'clients', ARRAY['id']::text[], 'truth_sup', NULL, 'evidence=bank_store_ref|bank_store_attr', 'none', '1:1', 'mdm', 'mdm.truth_bnk mdm.truth_sto', '{}'::text[], NULL, 'запись bnk.clients с доказательством bank_store_ref или bank_store_attr — у того же человека есть запись sto; пара — mdm.truth_bnk ⋈ mdm.truth_sto по person_id'),
    ('sup.person_records.bank_movie_ref>bnk.clients', 'sup', 'person_records', ARRAY['record_id', 'person_id', 'evidence', 'evidence_key']::text[], 'bnk', 'clients', ARRAY['id']::text[], 'truth_sup', NULL, 'evidence=bank_movie_ref|bank_movie_attr', 'none', '1:1', 'mdm', 'mdm.truth_bnk mdm.truth_mov', '{}'::text[], NULL, 'запись bnk.clients с доказательством bank_movie_ref или bank_movie_attr — у того же человека есть запись mov; пара — mdm.truth_bnk ⋈ mdm.truth_mov по person_id'),
    ('sup.person_records.bank_air_ref>bnk.clients', 'sup', 'person_records', ARRAY['record_id', 'person_id', 'evidence', 'evidence_key']::text[], 'bnk', 'clients', ARRAY['id']::text[], 'truth_sup', NULL, 'evidence=bank_air_ref', 'none', '1:1', 'mdm', 'mdm.truth_bnk mdm.truth_air', '{}'::text[], NULL, 'запись bnk.clients с доказательством bank_air_ref — у того же человека есть запись air; пара — mdm.truth_bnk ⋈ mdm.truth_air по person_id'),
    ('sup.person_records.movie_code>mov.users', 'sup', 'person_records', ARRAY['record_id', 'person_id', 'evidence', 'evidence_key']::text[], 'mov', 'users', ARRAY['id']::text[], 'truth_sup', NULL, 'evidence=movie_code', 'none', '1:1', 'mdm', 'mdm.truth_mov mdm.truth_sto', '{}'::text[], NULL, 'запись mov.users с доказательством movie_code — у того же человека есть запись sto; пара — mdm.truth_mov ⋈ mdm.truth_sto по person_id'),
    ('sup.person_records.game_link>gam.players', 'sup', 'person_records', ARRAY['record_id', 'person_id', 'evidence', 'evidence_key']::text[], 'gam', 'players', ARRAY['id']::text[], 'truth_sup', NULL, 'evidence=game_link', 'none', '1:1', 'mdm', 'mdm.truth_gam mdm.truth_mov', '{}'::text[], NULL, 'запись gam.players с доказательством game_link — у того же человека есть запись mov; пара — mdm.truth_gam ⋈ mdm.truth_mov по person_id'),
    ('sup.person_records.sport_rule>spt.fans', 'sup', 'person_records', ARRAY['record_id', 'person_id', 'evidence', 'evidence_key']::text[], 'spt', 'fans', ARRAY['id']::text[], 'truth_sup', NULL, 'evidence=sport_rule', 'none', '1:1', 'mdm', 'mdm.truth_spt mdm.truth_sto', '{}'::text[], NULL, 'запись spt.fans с доказательством sport_rule — у того же человека есть запись sto; пара — mdm.truth_spt ⋈ mdm.truth_sto по person_id'),
    ('sup.person_records.crypto_rule>crp.users', 'sup', 'person_records', ARRAY['record_id', 'person_id', 'evidence', 'evidence_key']::text[], 'crp', 'users', ARRAY['id']::text[], 'truth_sup', NULL, 'evidence=crypto_rule', 'none', '1:1', 'mdm', 'mdm.truth_crp mdm.truth_bnk', '{}'::text[], NULL, 'запись crp.users с доказательством crypto_rule — у того же человека есть запись bnk; пара — mdm.truth_crp ⋈ mdm.truth_bnk по person_id'),
    ('sup.ticket_refs.source_key>sto.orders', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'sto', 'orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=orders', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['sto_orders_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>sto.returns', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'sto', 'returns', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=returns', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['sto_returns_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>auc.registrations', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'auc', 'registrations', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=registrations', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['auc_registrations_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>auc.invoices', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'auc', 'invoices', ARRAY['number']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=invoices', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['auc_invoices_number']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text); ключ — бизнес-номер number, не id'),
    ('sup.ticket_refs.source_key>auc.payments', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'auc', 'payments', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['auc_payments_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>auc.settlements', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'auc', 'settlements', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=settlements', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['auc_settlements_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>auc.notifications', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'auc', 'notifications', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=notifications', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['auc_notifications_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>mov.payments', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'mov', 'payments', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['mov_payments_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>mov.subscriptions', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'mov', 'subscriptions', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=subscriptions', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['mov_subscriptions_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>mov.activation_attempts', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'mov', 'activation_attempts', ARRAY['code']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=activation_attempts', 'touch', 'N:1', 'task', NULL, '{}'::text[], NULL, 'ключ — код попытки активации; у попыток код не уникален (попыток с одним кодом бывает несколько) — моста и внешнего ключа нет: соединение по коду даёт все попытки с этим кодом'),
    ('sup.ticket_refs.source_key>gam.incidents', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'gam', 'incidents', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=incidents', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['gam_incidents_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>gam.reports', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'gam', 'reports', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=reports', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['gam_reports_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>gam.sanctions', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'gam', 'sanctions', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=sanctions', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['gam_sanctions_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>gam.purchases', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'gam', 'purchases', ARRAY['number']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=purchases', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['gam_purchases_number']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text); ключ — бизнес-номер number, не id'),
    ('sup.ticket_refs.source_key>spt.ticket_orders', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'spt', 'ticket_orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=ticket_orders', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['spt_ticket_orders_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>spt.schedule_changes', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'spt', 'schedule_changes', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=schedule_changes', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['spt_schedule_changes_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>spt.entries', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'spt', 'entries', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=entries', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['spt_entries_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>bnk.card_operations', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'bnk', 'card_operations', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=card_operations', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['bnk_card_operations_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>bnk.cards', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'bnk', 'cards', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=cards', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['bnk_cards_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>bnk.fraud_checks', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'bnk', 'fraud_checks', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=fraud_checks', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['bnk_fraud_checks_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>bnk.logins', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'bnk', 'logins', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=logins', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['bnk_logins_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>crp.kyc_checks', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'crp', 'kyc_checks', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=kyc_checks', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['crp_kyc_checks_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>crp.p2p_orders', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'crp', 'p2p_orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=p2p_orders', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['crp_p2p_orders_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>crp.withdrawals', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'crp', 'withdrawals', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=withdrawals', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['crp_withdrawals_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>crp.deposits', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'crp', 'deposits', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=deposits', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['crp_deposits_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>crp.fiat_transfers', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'crp', 'fiat_transfers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=fiat_transfers', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['crp_fiat_transfers_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>crp.aml_alerts', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'crp', 'aml_alerts', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=aml_alerts', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['crp_aml_alerts_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>net.incidents', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'net', 'incidents', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=incidents', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['net_incidents_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)'),
    ('sup.ticket_refs.source_key>net.http_requests', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'net', 'http_requests', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=http_requests', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['net_http_requests_id']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; заявка «не воспроизводится» (net_edge_error, бренд «Свартальвхейм») — запрос края; в описи 08.12 не было'),
    ('sup.ticket_refs.source_key>air.bookings', 'sup', 'ticket_refs', ARRAY['source_key']::text[], 'air', 'bookings', ARRAY['book_ref']::text[], 'fk_input', NULL, 'dataset=air-data-v1 source_table=bookings', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_refs', ARRAY['air_bookings_book_ref']::text[], 'full', 'номер из текста клиента (found_by = text) может быть с опечаткой — по построению; сорванный рейс (air_flight_disrupted) — бронь по book_ref; дефект 08.12 (source_table = flights) исправлен до выпуска'),
    ('hld.entities.city_id>wld.cities', 'hld', 'entities', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_entities_city_id__wld_cities', '{}'::text[], '0', 'город юрлица'),
    ('hld.org_units.city_id>wld.cities', 'hld', 'org_units', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_org_units_city_id__wld_cities', '{}'::text[], '0', 'город подразделения'),
    ('hld.counterparties.city_id>wld.cities', 'hld', 'counterparties', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_counterparties_city_id__wld_cities', '{}'::text[], '0', 'город контрагента'),
    ('hld.employees.city_id>wld.cities', 'hld', 'employees', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_employees_city_id__wld_cities', '{}'::text[], '0', 'город сотрудника'),
    ('hld.leases.city_id>wld.cities', 'hld', 'leases', ARRAY['city_id']::text[], 'wld', 'cities', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_leases_city_id__wld_cities', '{}'::text[], '0', 'город объекта аренды'),
    ('hld.counterparties.country_code>wld.countries', 'hld', 'counterparties', ARRAY['country_code']::text[], 'wld', 'countries', ARRAY['code']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_counterparties_country_code__wld_countries', '{}'::text[], '0', 'страна контрагента'),
    ('hld.entities.dataset>any.any~rule', 'hld', 'entities', ARRAY['dataset']::text[], '*', '(набор)', '{}'::text[], 'semantic', NULL, NULL, 'none', '1:1', 'task', NULL, '{}'::text[], NULL, 'куда: (набор) (код выпуска); 12 юрлиц; Бильскирнир — без набора; svart_prod — mov и sto'),
    ('hld.documents.source_key>sto.orders', 'hld', 'documents', ARRAY['source_key']::text[], 'sto', 'orders', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=orders', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['sto_orders_id']::text[], '0', 'реализация по заказу; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>sto.payments', 'hld', 'documents', ARRAY['source_key']::text[], 'sto', 'payments', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['sto_payments_id']::text[], '0', 'оплата; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>sto.returns', 'hld', 'documents', ARRAY['source_key']::text[], 'sto', 'returns', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=returns', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['sto_returns_id']::text[], '0', 'возврат; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>sto.sellers', 'hld', 'documents', ARRAY['source_key']::text[], 'sto', 'sellers', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=sellers', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['sto_sellers_id']::text[], '0', 'отчёт продавцу 3P за неделю; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>auc.invoices', 'hld', 'documents', ARRAY['source_key']::text[], 'auc', 'invoices', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=auc-data-v1 source_table=invoices', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['auc_invoices_id']::text[], '0', 'счёт; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>auc.payments', 'hld', 'documents', ARRAY['source_key']::text[], 'auc', 'payments', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=auc-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['auc_payments_id']::text[], '0', 'оплата, выплата; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>auc.settlements', 'hld', 'documents', ARRAY['source_key']::text[], 'auc', 'settlements', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=auc-data-v1 source_table=settlements', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['auc_settlements_id']::text[], '0', 'отчёт комитенту; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>mov.payments', 'hld', 'documents', ARRAY['source_key']::text[], 'mov', 'payments', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=mov-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['mov_payments_id']::text[], '0', 'оплата подписки, проката; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>gam.purchases', 'hld', 'documents', ARRAY['source_key']::text[], 'gam', 'purchases', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=gam-data-v1 source_table=purchases', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['gam_purchases_id']::text[], '0', 'продажа; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>spt.ticket_orders', 'hld', 'documents', ARRAY['source_key']::text[], 'spt', 'ticket_orders', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=spt-data-v1 source_table=ticket_orders', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['spt_ticket_orders_id']::text[], '0', 'приём денег агентом клубов; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.source_key>spt.clubs', 'hld', 'documents', ARRAY['source_key']::text[], 'spt', 'clubs', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=spt-data-v1 source_table=clubs', 'touch', 'N:1', 'bridge', 'bridge.hld_documents', ARRAY['spt_clubs_id']::text[], '0', 'отчёт агента клубу; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»'),
    ('hld.documents.summary_count>sto.stock_movements~ledger', 'hld', 'documents', ARRAY['dataset', 'source_table', 'summary_count']::text[], 'sto', 'stock_movements', '{}'::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=stock_movements', 'none', '1:N', 'task', NULL, '{}'::text[], NULL, 'суточное списание склада — сводный документ (summary_count), ключа строки нет: сверка по дню и складу'),
    ('hld.documents.summary_count>bnk.account_entries~ledger', 'hld', 'documents', ARRAY['dataset', 'source_table', 'summary_count']::text[], 'bnk', 'account_entries', '{}'::text[], 'ledger_hld', NULL, 'dataset=bnk-data-v1 source_table=account_entries', 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'сводный документ за сутки (summary_count), ключа строки нет: сверка — сумма строк соседа за день против документа'),
    ('hld.documents.summary_count>crp.trades~ledger', 'hld', 'documents', ARRAY['dataset', 'source_table', 'summary_count']::text[], 'crp', 'trades', '{}'::text[], 'ledger_hld', NULL, 'dataset=crp-data-v1 source_table=trades', 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'сводный документ за сутки (summary_count), ключа строки нет: сверка — сумма строк соседа за день против документа'),
    ('hld.documents.summary_count>crp.withdrawals~ledger', 'hld', 'documents', ARRAY['dataset', 'source_table', 'summary_count']::text[], 'crp', 'withdrawals', '{}'::text[], 'ledger_hld', NULL, 'dataset=crp-data-v1 source_table=withdrawals', 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'сводный документ за сутки (summary_count), ключа строки нет: сверка — сумма строк соседа за день против документа'),
    ('hld.documents.summary_count>crp.custody_moves~ledger', 'hld', 'documents', ARRAY['dataset', 'source_table', 'summary_count']::text[], 'crp', 'custody_moves', '{}'::text[], 'ledger_hld', NULL, 'dataset=crp-data-v1 source_table=custody_moves', 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'сводный документ за сутки (summary_count), ключа строки нет: сверка — сумма строк соседа за день против документа'),
    ('hld.documents.summary_count>crp.fiat_transfers~ledger', 'hld', 'documents', ARRAY['dataset', 'source_table', 'summary_count']::text[], 'crp', 'fiat_transfers', '{}'::text[], 'ledger_hld', NULL, 'dataset=crp-data-v1 source_table=fiat_transfers', 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'сводный документ за сутки (summary_count), ключа строки нет: сверка — сумма строк соседа за день против документа'),
    ('hld.gl_lines.source_key>sto.orders', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'sto', 'orders', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=orders', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['sto_orders_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>sto.sellers', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'sto', 'sellers', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=sellers', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['sto_sellers_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>sto.returns', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'sto', 'returns', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=returns', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['sto_returns_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>auc.invoices', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'auc', 'invoices', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=auc-data-v1 source_table=invoices', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['auc_invoices_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>auc.settlements', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'auc', 'settlements', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=auc-data-v1 source_table=settlements', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['auc_settlements_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>auc.payments', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'auc', 'payments', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=auc-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['auc_payments_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>mov.payments', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'mov', 'payments', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=mov-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['mov_payments_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>gam.purchases', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'gam', 'purchases', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=gam-data-v1 source_table=purchases', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['gam_purchases_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>spt.ticket_orders', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'spt', 'ticket_orders', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=spt-data-v1 source_table=ticket_orders', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['spt_ticket_orders_id']::text[], '0', 'строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе'),
    ('hld.gl_lines.source_key>sto.products', 'hld', 'gl_lines', ARRAY['source_key']::text[], 'sto', 'products', ARRAY['id']::text[], 'ledger_hld', NULL, 'dataset=sto-data-v1 source_table=products', 'touch', 'N:1', 'bridge', 'bridge.hld_gl_lines', ARRAY['sto_products_id']::text[], '0', 'себестоимость/выручка по товару'),
    ('hld.counterparties.source_key>sto.suppliers', 'hld', 'counterparties', ARRAY['source_key']::text[], 'sto', 'suppliers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=suppliers', 'touch', '1:1', 'bridge', 'bridge.hld_counterparties', ARRAY['sto_suppliers_id']::text[], '0', 'контрагент из соседа'),
    ('hld.counterparties.source_key>sto.sellers', 'hld', 'counterparties', ARRAY['source_key']::text[], 'sto', 'sellers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=sellers', 'touch', '1:1', 'bridge', 'bridge.hld_counterparties', ARRAY['sto_sellers_id']::text[], '0', 'контрагент из соседа'),
    ('hld.counterparties.source_key>sto.carriers', 'hld', 'counterparties', ARRAY['source_key']::text[], 'sto', 'carriers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=carriers', 'touch', '1:1', 'bridge', 'bridge.hld_counterparties', ARRAY['sto_carriers_id']::text[], '0', 'контрагент из соседа'),
    ('hld.counterparties.source_key>sto.warehouses', 'hld', 'counterparties', ARRAY['source_key']::text[], 'sto', 'warehouses', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=warehouses', 'touch', '1:1', 'bridge', 'bridge.hld_counterparties', ARRAY['sto_warehouses_id']::text[], '0', 'пункты выдачи — партнёры-ИП'),
    ('hld.counterparties.source_key>sto.customers', 'hld', 'counterparties', ARRAY['source_key']::text[], 'sto', 'customers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=customers', 'touch', '1:1', 'bridge', 'bridge.hld_counterparties', ARRAY['sto_customers_id']::text[], '0', 'B2B-покупатели (и «Свартальвхейм Продакшн»)'),
    ('hld.counterparties.source_key>spt.clubs', 'hld', 'counterparties', ARRAY['source_key']::text[], 'spt', 'clubs', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=clubs', 'touch', '1:1', 'bridge', 'bridge.hld_counterparties', ARRAY['spt_clubs_id']::text[], '0', 'контрагент из соседа'),
    ('hld.counterparties.source_key>bnk.merchants', 'hld', 'counterparties', ARRAY['source_key']::text[], 'bnk', 'merchants', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=merchants', 'touch', '1:1', 'bridge', 'bridge.hld_counterparties', ARRAY['bnk_merchants_id']::text[], '0', 'PG Airlines — точка 3'),
    ('hld.counterparties.name>sto.suppliers~copy', 'hld', 'counterparties', ARRAY['name']::text[], 'sto', 'suppliers', ARRAY['name_ru']::text[], 'verbatim', NULL, NULL, 'none', '1:1', 'check', NULL, '{}'::text[], NULL, '08.12 — дефект: имя обёрнуто ещё раз («ООО «ООО «…»»»); в выпуске — название как у соседа, форма один раз (самопроверка: форма в названии = legal_form)'),
    ('hld.employees.source_key>auc.staff', 'hld', 'employees', ARRAY['source_key']::text[], 'auc', 'staff', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=staff', 'touch', '1:1', 'bridge', 'bridge.hld_employees', ARRAY['auc_staff_id']::text[], '0', 'сотрудник (ГПХ у crew, referees); имя — как в источнике'),
    ('hld.employees.source_key>net.engineers', 'hld', 'employees', ARRAY['source_key']::text[], 'net', 'engineers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=engineers', 'touch', '1:1', 'bridge', 'bridge.hld_employees', ARRAY['net_engineers_id']::text[], '0', 'сотрудник (ГПХ у crew, referees); имя — как в источнике'),
    ('hld.employees.source_key>mov.crew', 'hld', 'employees', ARRAY['source_key']::text[], 'mov', 'crew', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=crew', 'touch', '1:1', 'bridge', 'bridge.hld_employees', ARRAY['mov_crew_id']::text[], '0', 'сотрудник (ГПХ у crew, referees); имя — как в источнике'),
    ('hld.employees.source_key>spt.referees', 'hld', 'employees', ARRAY['source_key']::text[], 'spt', 'referees', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=referees', 'touch', '1:1', 'bridge', 'bridge.hld_employees', ARRAY['spt_referees_id']::text[], '0', 'сотрудник (ГПХ у crew, referees); имя — как в источнике'),
    ('hld.employees.source_key>sup.agents', 'hld', 'employees', ARRAY['source_key']::text[], 'sup', 'agents', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sup-data-v1 source_table=agents', 'touch', '1:1', 'bridge', 'bridge.hld_employees', ARRAY['sup_agents_id']::text[], '0', 'сотрудник (ГПХ у crew, referees); имя — как в источнике; sup — вход hld (ключ стабилен, FS-…)'),
    ('hld.org_units.source_key>sto.warehouses', 'hld', 'org_units', ARRAY['source_key']::text[], 'sto', 'warehouses', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=warehouses', 'touch', '1:1', 'bridge', 'bridge.hld_org_units', ARRAY['sto_warehouses_id']::text[], '0', 'набор, таблица и ключ — одной строкой'),
    ('hld.org_units.source_key>net.teams', 'hld', 'org_units', ARRAY['source_key']::text[], 'net', 'teams', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=teams', 'touch', '1:1', 'bridge', 'bridge.hld_org_units', ARRAY['net_teams_id']::text[], '0', 'набор, таблица и ключ — одной строкой'),
    ('hld.org_units.source_key>net.sites', 'hld', 'org_units', ARRAY['source_key']::text[], 'net', 'sites', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=sites', 'touch', '1:1', 'bridge', 'bridge.hld_org_units', ARRAY['net_sites_id']::text[], '0', 'набор, таблица и ключ — одной строкой'),
    ('hld.org_units.source_key>auc.offices', 'hld', 'org_units', ARRAY['source_key']::text[], 'auc', 'offices', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=offices', 'touch', '1:1', 'bridge', 'bridge.hld_org_units', ARRAY['auc_offices_id']::text[], '0', 'набор, таблица и ключ — одной строкой'),
    ('hld.org_units.source_key>auc.departments', 'hld', 'org_units', ARRAY['source_key']::text[], 'auc', 'departments', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=departments', 'touch', '1:1', 'bridge', 'bridge.hld_org_units', ARRAY['auc_departments_id']::text[], '0', 'набор, таблица и ключ — одной строкой'),
    ('hld.org_units.source_key>sup.sites', 'hld', 'org_units', ARRAY['source_key']::text[], 'sup', 'sites', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sup-data-v1 source_table=sites', 'touch', '1:1', 'bridge', 'bridge.hld_org_units', ARRAY['sup_sites_id']::text[], '0', 'набор, таблица и ключ — одной строкой'),
    ('hld.fixed_assets.source_key>net.hosts', 'hld', 'fixed_assets', ARRAY['source_key']::text[], 'net', 'hosts', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=hosts', 'touch', '1:1', 'bridge', 'bridge.hld_fixed_assets', ARRAY['net_hosts_id']::text[], '0', 'серверы ЦОД — ОС'),
    ('hld.fixed_assets.source_key>bnk.merchants', 'hld', 'fixed_assets', ARRAY['source_key']::text[], 'bnk', 'merchants', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=merchants', 'touch', '1:1', 'bridge', 'bridge.hld_fixed_assets', ARRAY['bnk_merchants_id']::text[], '0', 'банкоматы — ОС «Драупнира»'),
    ('hld.fixed_assets.source_key>mov.originals', 'hld', 'fixed_assets', ARRAY['source_key']::text[], 'mov', 'originals', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=originals', 'touch', '1:1', 'bridge', 'bridge.hld_fixed_assets', ARRAY['mov_originals_id']::text[], '0', 'своё кино — НМА'),
    ('hld.courier_deliveries.shipment_id>sto.shipments', 'hld', 'courier_deliveries', ARRAY['shipment_id']::text[], 'sto', 'shipments', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', '1:1', 'fk', 'x_hld_courier_deliveries_shipment_id__sto_shipments', '{}'::text[], '0', 'отправление перевозчика 1 → курьер'),
    ('hld.absences.flight_id>air.flights', 'hld', 'absences', ARRAY['flight_id']::text[], 'air', 'flights', ARRAY['flight_id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:0..1', 'fk', 'x_hld_absences_flight_id__air_flights', '{}'::text[], '0', 'командировка — рейсом авиа'),
    ('hld.supplier_invoice_lines.product_id>sto.products', 'hld', 'supplier_invoice_lines', ARRAY['product_id']::text[], 'sto', 'products', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_supplier_invoice_lines_product_id__sto_products', '{}'::text[], '0', 'строка накладной — товар'),
    ('hld.supplier_invoice_lines.batch_id>sto.batches', 'hld', 'supplier_invoice_lines', ARRAY['batch_id']::text[], 'sto', 'batches', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_supplier_invoice_lines_batch_id__sto_batches', '{}'::text[], '0', 'партия поступления'),
    ('hld.customer_invoice_lines.product_id>sto.products', 'hld', 'customer_invoice_lines', ARRAY['product_id']::text[], 'sto', 'products', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_customer_invoice_lines_product_id__sto_products', '{}'::text[], '0', 'УПД B2B — товар'),
    ('hld.timesheets.source_key>net.oncall_shifts', 'hld', 'timesheets', ARRAY['source_key']::text[], 'net', 'oncall_shifts', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=oncall_shifts', 'touch', 'N:1', 'bridge', 'bridge.hld_timesheets', ARRAY['net_oncall_shifts_id']::text[], '0', 'дежурство инженера — доплата в табеле'),
    ('hld.timesheets.source_key>sup.shifts', 'hld', 'timesheets', ARRAY['source_key']::text[], 'sup', 'shifts', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sup-data-v1 source_table=shifts', 'touch', 'N:1', 'bridge', 'bridge.hld_timesheets', ARRAY['sup_shifts_id']::text[], '0', 'табель операторов — факт смен sup (в s1 sup не подключён — не измерено)'),
    ('hld.customer_invoices.row>net.service_metrics~ledger', 'hld', 'customer_invoices', '{}'::text[], 'net', 'service_metrics playback_sessions pop_metrics incidents', '{}'::text[], 'ledger_hld', NULL, NULL, 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'откуда: акты ВГО «Хвергельмира» (сумма за месяц); куда: service_metrics playback_sessions pop_metrics incidents (service_id × месяц; bytes; site × месяц; severity); агрегат: за млн запросов, экземпляро-час, ТБ; скидка за SEV1–2 — ключа строки соседа нет'),
    ('hld.customer_invoices.row>sup.tickets~ledger', 'hld', 'customer_invoices', '{}'::text[], 'sup', 'tickets', ARRAY['brand_code']::text[], 'ledger_hld', NULL, NULL, 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'откуда: акты ВГО «Фенсалира» (бренд × месяц); куда: tickets (brand_code × месяц); база распределения услуг ОЦО — число заявок бренда; затраты + 5 %'),
    ('hld.documents.row>sto.activation_codes~ledger', 'hld', 'documents', '{}'::text[], 'sto', 'activation_codes', '{}'::text[], 'ledger_hld', NULL, NULL, 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'отчёт «Кременъ» о проданных кодах и признание выручки у кино (mov.activations) — код × месяц, ключа строки нет'),
    ('hld.documents.row>spt.broadcasts~ledger', 'hld', 'documents', '{}'::text[], 'spt', 'broadcasts', '{}'::text[], 'ledger_hld', NULL, NULL, 'none', 'N:M', 'task', NULL, '{}'::text[], NULL, 'откуда: права на эфиры (счёт × квартал); куда: broadcasts (квартал); фикс за сезон поквартально — без ключа эфира'),
    ('hld.fx_rates.day>bnk.fx_rates~copy', 'hld', 'fx_rates', ARRAY['day', 'currency', 'rub_per_unit', 'source']::text[], 'bnk', 'fx_rates', ARRAY['day', 'currency', 'rub_per_unit']::text[], 'verbatim', NULL, NULL, 'none', '1:1', 'check', NULL, '{}'::text[], NULL, 'откуда: day, currency, rub_per_unit [source = bnk]; куда: fx_rates (day, currency, rub_per_unit); курсы банка как есть; пять валют игры — свои (помечены source)'),
    ('hld.bank_accounts.bank_name>bnk.banks~copy', 'hld', 'bank_accounts', ARRAY['bank_name']::text[], 'bnk', 'banks', ARRAY['name']::text[], 'verbatim', NULL, NULL, 'none', 'N:1', 'check', NULL, '{}'::text[], NULL, 'в выпуске bank_name = bnk.banks.name («Драупнир») или расчётный центр; 08.12 — «Банк «Драупнир» (АО)» ≠ name'),
    ('hld.bank_accounts.bank_id>bnk.banks', 'hld', 'bank_accounts', ARRAY['bank_id']::text[], 'bnk', 'banks', ARRAY['id']::text[], 'fk_input', NULL, NULL, 'touch', 'N:0..1', 'fk', 'x_hld_bank_accounts_bank_id__bnk_banks', '{}'::text[], '0', 'банк счёта юрлица — banks.id «Драупнира»; пусто — расчётный центр (корсчёт); мост 08.12 больше не нужен'),
    ('hld.periods.month>wld.work_calendar~nsi', 'hld', 'periods', ARRAY['month', 'work_days', 'work_hours']::text[], 'wld', 'work_calendar', ARRAY['date', 'hours']::text[], 'future_wld', NULL, NULL, 'none', '1:N', 'task', NULL, '{}'::text[], NULL, 'откуда: month, work_days, work_hours; куда: work_calendar (date, hours); норма дней и часов месяца'),
    ('hld.documents.currency>wld.currencies', 'hld', 'documents', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_documents_currency__wld_currencies', '{}'::text[], '0', 'RUB, USD, EUR, CNY + валюты игры'),
    ('hld.contracts.currency>wld.currencies', 'hld', 'contracts', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_contracts_currency__wld_currencies', '{}'::text[], '0', 'RUB, USD, EUR, CNY + валюты игры'),
    ('hld.bank_accounts.currency>wld.currencies', 'hld', 'bank_accounts', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_bank_accounts_currency__wld_currencies', '{}'::text[], '0', 'RUB, USD, EUR, CNY + валюты игры'),
    ('hld.fx_rates.currency>wld.currencies', 'hld', 'fx_rates', ARRAY['currency']::text[], 'wld', 'currencies', ARRAY['code']::text[], 'future_wld', NULL, NULL, 'touch', 'N:1', 'fk', 'x_hld_fx_rates_currency__wld_currencies', '{}'::text[], '0', 'RUB, USD, EUR, CNY + валюты игры'),
    ('sup.inbound_events.source_key>sto.orders', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'sto', 'orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=orders', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['sto_orders_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>sto.returns', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'sto', 'returns', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=returns', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['sto_returns_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>auc.registrations', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'auc', 'registrations', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=registrations', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['auc_registrations_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>auc.invoices', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'auc', 'invoices', ARRAY['number']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=invoices', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['auc_invoices_number']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>auc.payments', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'auc', 'payments', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['auc_payments_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>auc.settlements', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'auc', 'settlements', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=settlements', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['auc_settlements_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>auc.notifications', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'auc', 'notifications', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=notifications', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['auc_notifications_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>mov.payments', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'mov', 'payments', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['mov_payments_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>mov.subscriptions', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'mov', 'subscriptions', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=subscriptions', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['mov_subscriptions_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>mov.activation_attempts', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'mov', 'activation_attempts', ARRAY['code']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=activation_attempts', 'touch', 'N:1', 'task', NULL, '{}'::text[], NULL, 'ключ — код попытки активации; у попыток код не уникален (попыток с одним кодом бывает несколько) — моста и внешнего ключа нет: соединение по коду даёт все попытки с этим кодом'),
    ('sup.inbound_events.source_key>gam.incidents', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'gam', 'incidents', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=incidents', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['gam_incidents_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>gam.reports', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'gam', 'reports', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=reports', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['gam_reports_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>gam.sanctions', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'gam', 'sanctions', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=sanctions', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['gam_sanctions_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>gam.purchases', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'gam', 'purchases', ARRAY['number']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=purchases', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['gam_purchases_number']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>spt.ticket_orders', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'spt', 'ticket_orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=ticket_orders', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['spt_ticket_orders_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>spt.schedule_changes', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'spt', 'schedule_changes', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=schedule_changes', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['spt_schedule_changes_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>spt.entries', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'spt', 'entries', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=entries', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['spt_entries_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>bnk.card_operations', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'bnk', 'card_operations', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=card_operations', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['bnk_card_operations_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>bnk.cards', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'bnk', 'cards', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=cards', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['bnk_cards_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>bnk.fraud_checks', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'bnk', 'fraud_checks', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=fraud_checks', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['bnk_fraud_checks_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>bnk.logins', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'bnk', 'logins', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=logins', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['bnk_logins_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>crp.kyc_checks', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'crp', 'kyc_checks', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=kyc_checks', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['crp_kyc_checks_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>crp.p2p_orders', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'crp', 'p2p_orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=p2p_orders', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['crp_p2p_orders_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>crp.withdrawals', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'crp', 'withdrawals', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=withdrawals', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['crp_withdrawals_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>crp.deposits', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'crp', 'deposits', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=deposits', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['crp_deposits_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>crp.fiat_transfers', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'crp', 'fiat_transfers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=fiat_transfers', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['crp_fiat_transfers_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>crp.aml_alerts', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'crp', 'aml_alerts', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=aml_alerts', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['crp_aml_alerts_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>net.incidents', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'net', 'incidents', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=incidents', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['net_incidents_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>net.http_requests', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'net', 'http_requests', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=http_requests', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['net_http_requests_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.inbound_events.source_key>air.bookings', 'sup', 'inbound_events', ARRAY['source_key']::text[], 'air', 'bookings', ARRAY['book_ref']::text[], 'fk_input', NULL, 'dataset=air-data-v1 source_table=bookings', 'touch', 'N:1', 'bridge', 'bridge.sup_inbound_events', ARRAY['air_bookings_book_ref']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром'),
    ('sup.ticket_truth.source_key>sto.orders', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'sto', 'orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=orders', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['sto_orders_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>sto.returns', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'sto', 'returns', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=sto-data-v1 source_table=returns', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['sto_returns_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>auc.registrations', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'auc', 'registrations', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=registrations', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['auc_registrations_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>auc.invoices', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'auc', 'invoices', ARRAY['number']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=invoices', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['auc_invoices_number']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>auc.payments', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'auc', 'payments', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['auc_payments_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>auc.settlements', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'auc', 'settlements', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=settlements', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['auc_settlements_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>auc.notifications', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'auc', 'notifications', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=auc-data-v1 source_table=notifications', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['auc_notifications_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>mov.payments', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'mov', 'payments', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=payments', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['mov_payments_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>mov.subscriptions', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'mov', 'subscriptions', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=subscriptions', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['mov_subscriptions_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>mov.activation_attempts', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'mov', 'activation_attempts', ARRAY['code']::text[], 'fk_input', NULL, 'dataset=mov-data-v1 source_table=activation_attempts', 'touch', 'N:1', 'task', NULL, '{}'::text[], NULL, 'ключ — код попытки активации; у попыток код не уникален (попыток с одним кодом бывает несколько) — моста и внешнего ключа нет: соединение по коду даёт все попытки с этим кодом'),
    ('sup.ticket_truth.source_key>gam.incidents', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'gam', 'incidents', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=incidents', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['gam_incidents_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>gam.reports', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'gam', 'reports', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=reports', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['gam_reports_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>gam.sanctions', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'gam', 'sanctions', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=sanctions', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['gam_sanctions_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>gam.purchases', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'gam', 'purchases', ARRAY['number']::text[], 'fk_input', NULL, 'dataset=gam-data-v1 source_table=purchases', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['gam_purchases_number']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>spt.ticket_orders', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'spt', 'ticket_orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=ticket_orders', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['spt_ticket_orders_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>spt.schedule_changes', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'spt', 'schedule_changes', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=schedule_changes', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['spt_schedule_changes_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>spt.entries', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'spt', 'entries', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=spt-data-v1 source_table=entries', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['spt_entries_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>bnk.card_operations', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'bnk', 'card_operations', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=card_operations', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['bnk_card_operations_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>bnk.cards', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'bnk', 'cards', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=cards', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['bnk_cards_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>bnk.fraud_checks', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'bnk', 'fraud_checks', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=fraud_checks', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['bnk_fraud_checks_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>bnk.logins', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'bnk', 'logins', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=bnk-data-v1 source_table=logins', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['bnk_logins_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>crp.kyc_checks', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'crp', 'kyc_checks', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=kyc_checks', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['crp_kyc_checks_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>crp.p2p_orders', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'crp', 'p2p_orders', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=p2p_orders', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['crp_p2p_orders_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>crp.withdrawals', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'crp', 'withdrawals', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=withdrawals', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['crp_withdrawals_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>crp.deposits', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'crp', 'deposits', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=deposits', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['crp_deposits_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>crp.fiat_transfers', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'crp', 'fiat_transfers', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=fiat_transfers', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['crp_fiat_transfers_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>crp.aml_alerts', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'crp', 'aml_alerts', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=crp-data-v1 source_table=aml_alerts', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['crp_aml_alerts_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>net.incidents', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'net', 'incidents', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=incidents', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['net_incidents_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>net.http_requests', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'net', 'http_requests', ARRAY['id']::text[], 'fk_input', NULL, 'dataset=net-data-v1 source_table=http_requests', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['net_http_requests_id']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки'),
    ('sup.ticket_truth.source_key>air.bookings', 'sup', 'ticket_truth', ARRAY['source_key']::text[], 'air', 'bookings', ARRAY['book_ref']::text[], 'fk_input', NULL, 'dataset=air-data-v1 source_table=bookings', 'touch', 'N:1', 'bridge', 'bridge.sup_ticket_truth', ARRAY['air_bookings_book_ref']::text[], '0', 'та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки');

CREATE TABLE meta.link_expected (link_id text PRIMARY KEY REFERENCES meta.links, orphans bigint NOT NULL);
COMMENT ON TABLE meta.link_expected IS 'Сирот по связи в срезе — из slice.json (висят и в full: заложенное)';
CREATE TABLE meta.link_report (link_id text PRIMARY KEY REFERENCES meta.links, status text NOT NULL CHECK (status IN ('pending', 'validated', 'not_valid', 'bridge', 'mdm', 'not_linked', 'check', 'task')), rows_from bigint, found bigint, orphans bigint, expected bigint, constraint_name text, detail text);
COMMENT ON TABLE meta.link_report IS 'Отчёт по каждой связи описи: строк «откуда» с ключом, найдено, сирот, ждали; статус — validated (ключ проверенный), not_valid (NOT VALID: сироты — заложенные), bridge, mdm, not_linked (цель — не full, ключ не ставится), check, task';
INSERT INTO meta.link_report (link_id, status) SELECT id, CASE world WHEN 'check' THEN 'check' WHEN 'task' THEN 'task' ELSE 'pending' END FROM meta.links;
CREATE TABLE meta.link_orphans (link_id text NOT NULL REFERENCES meta.links, key text NOT NULL, PRIMARY KEY (link_id, key));
COMMENT ON TABLE meta.link_orphans IS 'Ключи сирот по связи (если их меньше 10 000)';
CREATE TABLE meta.bridge_report (bridge text PRIMARY KEY, source text NOT NULL, rows_total bigint NOT NULL, rows_in_arcs bigint NOT NULL, rows_no_arc bigint NOT NULL);
COMMENT ON TABLE meta.bridge_report IS 'Мосты: строк источника с заполненной ссылкой, из них подошли хоть одной дуге (условию when и правилу ключа) и не подошли ни одной — ссылка не на цели этого моста; сироты дуг — в meta.link_report';
CREATE TABLE meta.slice (doc jsonb NOT NULL);
COMMENT ON TABLE meta.slice IS 'slice.json среза мира: доли, усиление, seed, входы, строки по таблицам, самопроверки';

CREATE TABLE slice.slice_persons (person_id bigint PRIMARY KEY, draw double precision NOT NULL, weight smallint NOT NULL, brands smallint NOT NULL, role text NOT NULL CHECK (role IN ('seed', 'touch')));
COMMENT ON TABLE slice.slice_persons IS 'Люди среза: человек sup.persons, жребий, вес (4 — записи в двух брендах и больше), брендов, роль (seed — зерно, touch — только касанием)';
CREATE TABLE slice.slice_records (record_id bigint PRIMARY KEY, dataset text, source_table text, source_key text NOT NULL, person_id bigint NOT NULL, role text NOT NULL CHECK (role IN ('seed', 'touch')), CONSTRAINT slice_records_dataset_check CHECK ((dataset IS NULL) = (source_table IS NULL)));
COMMENT ON TABLE slice.slice_records IS 'Записи людей среза (sup.mdm_records): набор, таблица, ключ строки бренда, человек, роль; у профиля поддержки (source = support) набора и таблицы нет — NULL, как в sup.mdm_records';

-- ======================================================================
-- Функции: режим, регистрация выпусков и среза, «сначала отчёт, потом ключ»
CREATE FUNCTION meta.mode() RETURNS text LANGUAGE sql STABLE AS $$ SELECT value FROM meta.settings WHERE key = 'mode' $$;
COMMENT ON FUNCTION meta.mode() IS 'Режим сборки базы: slice, full или profile';

CREATE FUNCTION meta.start(p_mode text, p_profile text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
  IF p_mode IS NULL OR p_mode NOT IN ('slice', 'full', 'profile') THEN
    RAISE EXCEPTION 'режим «%» — нужен slice (срез мира), full (полные выпуски) или profile (профили наборов, терпимо)', p_mode;
  END IF;
  IF meta.mode() IS NOT NULL THEN
    RAISE EXCEPTION 'режим уже задан: %', meta.mode();
  END IF;
  INSERT INTO meta.settings VALUES ('mode', p_mode), ('profile', coalesce(p_profile, p_mode));
END $$;
COMMENT ON FUNCTION meta.start(text, text) IS 'Начало сборки: режим и профиль (до первого набора)';

CREATE FUNCTION meta.register_slice(p_doc jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE v_unknown text;
BEGIN
  IF meta.mode() IS DISTINCT FROM 'slice' THEN
    RAISE EXCEPTION 'slice.json — только в режиме slice (сейчас — %)', coalesce(meta.mode(), 'не задан');
  END IF;
  IF jsonb_typeof(p_doc -> 'links') IS DISTINCT FROM 'object' THEN
    RAISE EXCEPTION 'slice.json: нет объекта links (id связи описи → rows, found, orphans)';
  END IF;
  SELECT string_agg(k, ', ' ORDER BY k) INTO v_unknown FROM jsonb_object_keys(p_doc -> 'links') k
   WHERE k NOT IN (SELECT id FROM meta.links);
  IF v_unknown IS NOT NULL THEN
    RAISE EXCEPTION 'slice.json: связей нет в описи: %', v_unknown;
  END IF;
  INSERT INTO meta.slice VALUES (p_doc);
  INSERT INTO meta.link_expected
  SELECT k, (v ->> 'orphans')::bigint FROM jsonb_each(p_doc -> 'links') e(k, v) WHERE v ? 'orphans';
END $$;
COMMENT ON FUNCTION meta.register_slice(jsonb) IS 'slice.json среза: документ — в meta.slice, сирот по связям — в meta.link_expected';

CREATE FUNCTION meta.register_release(p_code text, p_manifest jsonb, p_full jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE
  d meta.datasets;
  r record;
  v_n bigint;
  v_bad text;
BEGIN
  IF meta.mode() IS NULL THEN
    RAISE EXCEPTION 'режим не задан — сначала select meta.start(…)';
  END IF;
  SELECT * INTO d FROM meta.datasets WHERE code = p_code;
  IF d.code IS NULL THEN
    RAISE EXCEPTION 'набор «%» — не из двенадцати', p_code;
  END IF;
  IF p_manifest ->> 'version' IS DISTINCT FROM d.version OR p_full ->> 'version' IS DISTINCT FROM d.version THEN
    RAISE EXCEPTION 'набор %: версии в manifest.json — % и % (full), ждали %', p_code, p_manifest ->> 'version',
      p_full ->> 'version', d.version;
  END IF;
  IF p_code = 'wld' AND coalesce(p_manifest ->> 'profile', 'full') <> 'full' THEN
    RAISE EXCEPTION 'wld — всегда full (читатели берут full во всех профилях), а загружен %', p_manifest ->> 'profile';
  END IF;
  INSERT INTO meta.tables (schema_name, table_name, rows, sha256_tsv)
  SELECT p_code, coalesce(f ->> 'table', regexp_replace(f ->> 'name', '\.tsv\.gz$', '')), (f ->> 'rows')::bigint,
         f ->> 'sha256_tsv'
    FROM jsonb_array_elements(p_manifest -> 'files') f;
  UPDATE meta.tables m SET full_rows = (f ->> 'rows')::bigint, full_sha256_tsv = f ->> 'sha256_tsv'
    FROM jsonb_array_elements(p_full -> 'files') f
   WHERE m.schema_name = p_code AND m.table_name = coalesce(f ->> 'table', regexp_replace(f ->> 'name', '\.tsv\.gz$', ''));
  UPDATE meta.tables SET same_as_full = (sha256_tsv = full_sha256_tsv) WHERE schema_name = p_code;
  SELECT string_agg(x, ', ' ORDER BY x) INTO v_bad FROM (
    SELECT c.relname::text x FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname = p_code AND c.relkind IN ('r', 'p')
       AND c.relname NOT IN (SELECT table_name FROM meta.tables WHERE schema_name = p_code)
    UNION ALL
    SELECT table_name || ' (нет в базе)' FROM meta.tables WHERE schema_name = p_code
       AND table_name NOT IN (SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                               WHERE n.nspname = p_code AND c.relkind IN ('r', 'p'))) z;
  IF v_bad IS NOT NULL THEN
    RAISE EXCEPTION 'набор %: таблицы схемы и manifest.json расходятся: %', p_code, v_bad;
  END IF;
  IF (SELECT count(*) FROM meta.tables WHERE schema_name = p_code) <> d.tables THEN
    RAISE EXCEPTION 'набор %: таблиц %, по DDL выпуска — %', p_code,
      (SELECT count(*) FROM meta.tables WHERE schema_name = p_code), d.tables;
  END IF;
  FOR r IN SELECT table_name, rows FROM meta.tables WHERE schema_name = p_code ORDER BY table_name LOOP
    EXECUTE format('SELECT count(*) FROM %I.%I', p_code, r.table_name) INTO v_n;
    IF v_n <> r.rows THEN
      RAISE EXCEPTION 'набор %: в %.% строк %, в manifest.json — %', p_code, p_code, r.table_name, v_n, r.rows;
    END IF;
  END LOOP;
  INSERT INTO meta.releases
  SELECT p_code, d.version, coalesce(p_manifest ->> 'profile', 'full'), p_manifest ->> 'generator',
         count(*), sum(rows) FROM meta.tables WHERE schema_name = p_code;
END $$;
COMMENT ON FUNCTION meta.register_release(text, jsonb, jsonb) IS 'Выпуск набора загружен: таблицы и строки — как в manifest.json (сверка count(*)), суммы full — для терпимого режима';

CREATE FUNCTION meta.target_linked(p_link text) RETURNS boolean LANGUAGE sql STABLE AS $$
  SELECT meta.mode() <> 'profile' OR EXISTS (
    SELECT 1 FROM meta.links l JOIN meta.tables t ON t.schema_name = l.to_dataset AND t.table_name = l.to_table
     WHERE l.id = p_link AND t.same_as_full)
$$;
COMMENT ON FUNCTION meta.target_linked(text) IS 'Ставить ли ключ связи: в режимах slice и full — всегда; в profile — только на таблицу, равную full (иначе номера совпадут с чужими людьми)';

CREATE FUNCTION meta.allowed(p_link text, p_orphans bigint) RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
  v_policy text;
  v_exp bigint;
  v_mode text := meta.mode();
BEGIN
  SELECT orphans INTO v_policy FROM meta.links WHERE id = p_link;
  SELECT orphans INTO v_exp FROM meta.link_expected WHERE link_id = p_link;
  IF v_mode = 'profile' THEN
    RETURN v_exp;
  END IF;
  IF v_policy = '0' AND p_orphans > 0 THEN
    RAISE EXCEPTION 'связь %: сирот % — по описи их не бывает (orphans = 0)', p_link, p_orphans;
  END IF;
  IF v_mode = 'slice' THEN
    IF v_policy = 'full' AND v_exp IS NULL THEN
      RAISE EXCEPTION 'связь %: сирот % — в slice.json числа нет (заложенные швы сверяются с ним)', p_link, p_orphans;
    END IF;
    IF coalesce(v_exp, 0) <> p_orphans THEN
      RAISE EXCEPTION 'связь %: сирот %, в slice.json — % (висеть должно столько же, сколько в full)', p_link,
        p_orphans, coalesce(v_exp, 0);
    END IF;
    RETURN coalesce(v_exp, 0);
  END IF;
  RETURN NULL;
END $$;
COMMENT ON FUNCTION meta.allowed(text, bigint) IS 'Допуск сирот связи по режиму: больше допуска — ошибка; итог — сколько ждали';

CREATE FUNCTION meta.not_linked(p_link text) RETURNS text LANGUAGE plpgsql AS $$
BEGIN
  UPDATE meta.link_report SET status = 'not_linked',
         detail = 'терпимый режим: ' || (SELECT l.to_dataset || '.' || l.to_table FROM meta.links l WHERE l.id = p_link)
                  || ' — не как в full, ключ не ставится'
   WHERE link_id = p_link;
  RETURN 'not_linked';
END $$;

CREATE FUNCTION meta.fk(p_link text, p_ddl text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
  l meta.links;
  v_on text;
  v_nn text;
  v_key text;
  v_rows bigint;
  v_orph bigint;
  v_exp bigint;
  v_status text;
BEGIN
  SELECT * INTO STRICT l FROM meta.links WHERE id = p_link AND world = 'fk';
  IF NOT meta.target_linked(p_link) THEN
    RETURN meta.not_linked(p_link);
  END IF;
  SELECT string_agg(format('t.%I = s.%I', tc, fc), ' AND ' ORDER BY i),
         string_agg(format('s.%I IS NOT NULL', fc), ' AND ' ORDER BY i),
         string_agg(format('s.%I::text', fc), ' || '' '' || ' ORDER BY i)
    INTO v_on, v_nn, v_key
    FROM unnest(l.to_columns, l.from_columns) WITH ORDINALITY u(tc, fc, i);
  EXECUTE format('SELECT count(*), count(*) FILTER (WHERE NOT EXISTS (SELECT 1 FROM %I.%I t WHERE %s)) FROM %I.%I s WHERE %s',
                 l.to_dataset, l.to_table, v_on, l.from_dataset, l.from_table, v_nn) INTO v_rows, v_orph;
  v_exp := meta.allowed(p_link, v_orph);
  IF v_orph > 0 AND v_orph < 10000 THEN
    EXECUTE format('INSERT INTO meta.link_orphans SELECT DISTINCT %L, %s FROM %I.%I s WHERE %s AND NOT EXISTS (SELECT 1 FROM %I.%I t WHERE %s)',
                   p_link, v_key, l.from_dataset, l.from_table, v_nn, l.to_dataset, l.to_table, v_on);
  END IF;
  IF v_orph = 0 THEN
    EXECUTE p_ddl;
    v_status := 'validated';
  ELSE
    EXECUTE p_ddl || ' NOT VALID';
    v_status := 'not_valid';
  END IF;
  UPDATE meta.link_report SET status = v_status, rows_from = v_rows, found = v_rows - v_orph, orphans = v_orph,
         expected = v_exp, constraint_name = l.object,
         detail = CASE WHEN v_orph > 0 THEN 'NOT VALID: старые строки с сиротами не проверяются, новые — да' END
   WHERE link_id = p_link;
  RETURN v_status;
END $$;
COMMENT ON FUNCTION meta.fk(text, text) IS 'Сначала отчёт, потом ключ: сирот 0 — FK проверенный; сколько допущено — NOT VALID; больше — ошибка';

CREATE FUNCTION meta.bridge_arc(p_link text, p_count text, p_insert text, p_orphans text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
  l meta.links;
  v_rows bigint;
  v_found bigint;
  v_orph bigint;
  v_exp bigint;
BEGIN
  SELECT * INTO STRICT l FROM meta.links WHERE id = p_link AND world = 'bridge';
  IF NOT meta.target_linked(p_link) THEN
    RETURN meta.not_linked(p_link);
  END IF;
  EXECUTE p_count INTO v_rows;
  EXECUTE p_insert;
  GET DIAGNOSTICS v_found = ROW_COUNT;
  v_orph := v_rows - v_found;
  v_exp := meta.allowed(p_link, v_orph);
  IF v_orph > 0 AND v_orph < 10000 THEN
    EXECUTE format('INSERT INTO meta.link_orphans SELECT DISTINCT %L, k FROM (%s) o(k)', p_link, p_orphans);
  END IF;
  UPDATE meta.link_report SET status = 'bridge', rows_from = v_rows, found = v_found, orphans = v_orph,
         expected = v_exp, constraint_name = l.object || '.' || array_to_string(l.arc, ', ')
   WHERE link_id = p_link;
  RETURN 'bridge';
END $$;
COMMENT ON FUNCTION meta.bridge_arc(text, text, text, text) IS 'Дуга моста: строк с ключом, вставка найденных, сироты — по допуску связи';

CREATE FUNCTION meta.bridge_rest(p_bridge text, p_source text, p_count text) RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
  v_total bigint;
  v_no_arc bigint;
BEGIN
  EXECUTE p_count INTO v_total, v_no_arc;
  INSERT INTO meta.bridge_report VALUES (p_bridge, p_source, v_total, v_total - v_no_arc, v_no_arc);
  RETURN v_no_arc;
END $$;
COMMENT ON FUNCTION meta.bridge_rest(text, text, text) IS 'Мост: строк с заполненной ссылкой и сколько из них не подошли ни одной дуге';

CREATE FUNCTION meta.count_link(p_link text, p_rows text, p_found text) RETURNS text LANGUAGE plpgsql AS $$
DECLARE
  v_rows bigint;
  v_found bigint;
BEGIN
  IF NOT meta.target_linked(p_link) THEN
    RETURN meta.not_linked(p_link);
  END IF;
  EXECUTE p_rows INTO v_rows;
  EXECUTE p_found INTO v_found;
  UPDATE meta.link_report SET status = 'mdm', rows_from = v_rows, found = v_found,
         constraint_name = (SELECT object FROM meta.links WHERE id = p_link)
   WHERE link_id = p_link;
  RETURN 'mdm';
END $$;
COMMENT ON FUNCTION meta.count_link(text, text, text) IS 'Связь через mdm: строк «откуда» и сколько из них с записью цели у того же человека';

CREATE FUNCTION meta.finish() RETURNS void LANGUAGE plpgsql AS $$
DECLARE v_left text;
BEGIN
  SELECT string_agg(link_id, ', ' ORDER BY link_id) INTO v_left FROM meta.link_report WHERE status = 'pending';
  IF v_left IS NOT NULL THEN
    RAISE EXCEPTION 'связи без итога (pending): %', v_left;
  END IF;
  IF (SELECT count(*) FROM meta.releases) <> (SELECT count(*) FROM meta.datasets) THEN
    RAISE EXCEPTION 'загружено наборов %, ждали %', (SELECT count(*) FROM meta.releases), (SELECT count(*) FROM meta.datasets);
  END IF;
END $$;
COMMENT ON FUNCTION meta.finish() IS 'Конец сборки: у каждой связи — итог, загружены все наборы';

COMMIT;
\endif

\if :part_wld
BEGIN;
-- ======================================================================
-- wld: внешние ключи на соседей (0) и индексы под них
COMMIT;
\endif

\if :part_air
BEGIN;
-- ======================================================================
-- air: внешние ключи на соседей (4) и индексы под них
-- air.airports.city_id>wld.cities · fk_input · город «Мира» той же страны по названию или ближайший; city_km — расстояние; NULL — нет города
SELECT meta.fk('air.airports.city_id>wld.cities', 'ALTER TABLE air.airports ADD CONSTRAINT x_air_airports_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- air.airports.country_code>wld.countries · fk_input · alpha-2 справочника генератора → alpha-3 «Мира»; market — по подрегиону ООН countries.region (правило, не ключ)
SELECT meta.fk('air.airports.country_code>wld.countries', 'ALTER TABLE air.airports ADD CONSTRAINT x_air_airports_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- air.bookings.first_passenger_country_code>wld.countries · fk_input · страна документа первого пассажира, alpha-3
SELECT meta.fk('air.bookings.first_passenger_country_code>wld.countries', 'ALTER TABLE air.bookings ADD CONSTRAINT x_air_bookings_first_passenger_country_code__wld_countries FOREIGN KEY (first_passenger_country_code) REFERENCES wld.countries (code)');
-- air.airports.timezone>wld.timezones · future_wld · пояс демобазы; 102 из 308 — ссылки IANA (Africa/Accra → Africa/Abidjan, Asia/Rangoon): в timezones есть, сравнивать по canonical
SELECT meta.fk('air.airports.timezone>wld.timezones', 'ALTER TABLE air.airports ADD CONSTRAINT x_air_airports_timezone__wld_timezones FOREIGN KEY (timezone) REFERENCES wld.timezones (id)');
CREATE INDEX xi_air_airports_city_id ON air.airports (city_id);
CREATE INDEX xi_air_airports_country_code ON air.airports (country_code);
CREATE INDEX xi_air_bookings_first_passenger_country_code ON air.bookings (first_passenger_country_code);
CREATE INDEX xi_air_airports_timezone ON air.airports (timezone);
COMMIT;
\endif

\if :part_sto
BEGIN;
-- ======================================================================
-- sto: внешние ключи на соседей (4) и индексы под них
-- sto.cities.airport_code>air.airports · fk_input · главный аэропорт города; город «Кременъ» к «Миру» — только через air.airports.city_id (своего city_id → wld нет)
SELECT meta.fk('sto.cities.airport_code>air.airports', 'ALTER TABLE sto.cities ADD CONSTRAINT x_sto_cities_airport_code__air_airports FOREIGN KEY (airport_code) REFERENCES air.airports (airport_code)');
-- sto.cities.timezone>wld.timezones · future_wld · пояс IANA (TZ_FIX Балаково в коде)
SELECT meta.fk('sto.cities.timezone>wld.timezones', 'ALTER TABLE sto.cities ADD CONSTRAINT x_sto_cities_timezone__wld_timezones FOREIGN KEY (timezone) REFERENCES wld.timezones (id)');
-- sto.cities.federal_district>wld.federal_districts · future_wld · коды central … far_east совпадают с wld.federal_districts.code
SELECT meta.fk('sto.cities.federal_district>wld.federal_districts', 'ALTER TABLE sto.cities ADD CONSTRAINT x_sto_cities_federal_district__wld_federal_districts FOREIGN KEY (federal_district) REFERENCES wld.federal_districts (code)');
-- sto.brands.origin_country>wld.countries · future_wld · 2 бренда — страна TW, её нет в «Мире» (исключение справочника); alpha-2 (CN, RU, DE…), не alpha-3 как у остальных наборов — соединять по countries.code2 (UNIQUE есть)
SELECT meta.fk('sto.brands.origin_country>wld.countries', 'ALTER TABLE sto.brands ADD CONSTRAINT x_sto_brands_origin_country__wld_countries FOREIGN KEY (origin_country) REFERENCES wld.countries (code2)');
CREATE INDEX xi_sto_cities_airport_code ON sto.cities (airport_code);
CREATE INDEX xi_sto_cities_timezone ON sto.cities (timezone);
CREATE INDEX xi_sto_cities_federal_district ON sto.cities (federal_district);
CREATE INDEX xi_sto_brands_origin_country ON sto.brands (origin_country);
COMMIT;
\endif

\if :part_auc
BEGIN;
-- ======================================================================
-- auc: внешние ключи на соседей (7) и индексы под них
-- auc.cities.id>sto.cities · fk_input · вся таблица sto.cities с теми же id (149)
SELECT meta.fk('auc.cities.id>sto.cities', 'ALTER TABLE auc.cities ADD CONSTRAINT x_auc_cities_id__sto_cities FOREIGN KEY (id) REFERENCES sto.cities (id)');
-- auc.clients.city_id>sto.cities · fk_input · FK внутри auc → auc.cities (копия sto.cities); так же offices.city_id, sessions.city_id; к «Миру» — через sto.cities.airport_code → air
SELECT meta.fk('auc.clients.city_id>sto.cities', 'ALTER TABLE auc.clients ADD CONSTRAINT x_auc_clients_city_id__sto_cities FOREIGN KEY (city_id) REFERENCES sto.cities (id)');
-- auc.clients_aud.city_id>sto.cities · fk_input · город клиента на ревизию (clients_aud, auc-gen 0.2.0)
SELECT meta.fk('auc.clients_aud.city_id>sto.cities', 'ALTER TABLE auc.clients_aud ADD CONSTRAINT x_auc_clients_aud_city_id__sto_cities FOREIGN KEY (city_id) REFERENCES sto.cities (id)');
-- auc.client_history_dwh.city_id>sto.cities · fk_input · город версии SCD2 «грязной» истории хранилища (auc-gen 0.2.0)
SELECT meta.fk('auc.client_history_dwh.city_id>sto.cities', 'ALTER TABLE auc.client_history_dwh ADD CONSTRAINT x_auc_client_history_dwh_city_id__sto_cities FOREIGN KEY (city_id) REFERENCES sto.cities (id)');
-- auc.makers.country>wld.countries · future_wld · 17 стран кодом alpha-2 (Country в коде); вне ISO-кода — нет
SELECT meta.fk('auc.makers.country>wld.countries', 'ALTER TABLE auc.makers ADD CONSTRAINT x_auc_makers_country__wld_countries FOREIGN KEY (country) REFERENCES wld.countries (code2)');
-- auc.cities.timezone>wld.timezones · future_wld · пояс из sto.cities
SELECT meta.fk('auc.cities.timezone>wld.timezones', 'ALTER TABLE auc.cities ADD CONSTRAINT x_auc_cities_timezone__wld_timezones FOREIGN KEY (timezone) REFERENCES wld.timezones (id)');
-- auc.cities.federal_district>wld.federal_districts · future_wld · как у sto
SELECT meta.fk('auc.cities.federal_district>wld.federal_districts', 'ALTER TABLE auc.cities ADD CONSTRAINT x_auc_cities_federal_district__wld_federal_districts FOREIGN KEY (federal_district) REFERENCES wld.federal_districts (code)');
CREATE INDEX xi_auc_makers_country ON auc.makers (country);
CREATE INDEX xi_auc_cities_timezone ON auc.cities (timezone);
CREATE INDEX xi_auc_cities_federal_district ON auc.cities (federal_district);
COMMIT;
\endif

\if :part_mov
BEGIN;
-- ======================================================================
-- mov: внешние ключи на соседей (20) и индексы под них
-- mov.people.birth_city_id>wld.cities · fk_input · город места рождения
SELECT meta.fk('mov.people.birth_city_id>wld.cities', 'ALTER TABLE mov.people ADD CONSTRAINT x_mov_people_birth_city_id__wld_cities FOREIGN KEY (birth_city_id) REFERENCES wld.cities (id)');
-- mov.companies.hq_city_id>wld.cities · fk_input · город штаб-квартиры
SELECT meta.fk('mov.companies.hq_city_id>wld.cities', 'ALTER TABLE mov.companies ADD CONSTRAINT x_mov_companies_hq_city_id__wld_cities FOREIGN KEY (hq_city_id) REFERENCES wld.cities (id)');
-- mov.places.city_id>wld.cities · fk_input · GeoNames ID места или ближайший город ≤ 30 км; city_km
SELECT meta.fk('mov.places.city_id>wld.cities', 'ALTER TABLE mov.places ADD CONSTRAINT x_mov_places_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- mov.movies_locations.city_id>wld.cities · fk_input · город места съёмок фильма
SELECT meta.fk('mov.movies_locations.city_id>wld.cities', 'ALTER TABLE mov.movies_locations ADD CONSTRAINT x_mov_movies_locations_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- mov.movies_settings.city_id>wld.cities · fk_input · город места действия
SELECT meta.fk('mov.movies_settings.city_id>wld.cities', 'ALTER TABLE mov.movies_settings ADD CONSTRAINT x_mov_movies_settings_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- mov.crew.city_id>wld.cities · fk_input · где живёт член группы своего кино
SELECT meta.fk('mov.crew.city_id>wld.cities', 'ALTER TABLE mov.crew ADD CONSTRAINT x_mov_crew_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- mov.shoot_blocks.city_id>wld.cities · fk_input · город съёмок (core.world.Productions)
SELECT meta.fk('mov.shoot_blocks.city_id>wld.cities', 'ALTER TABLE mov.shoot_blocks ADD CONSTRAINT x_mov_shoot_blocks_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- mov.users.city_id>wld.cities · fk_input · город зрителя; у канала partner — город покупателя кода через sto.cities → air.airports
SELECT meta.fk('mov.users.city_id>wld.cities', 'ALTER TABLE mov.users ADD CONSTRAINT x_mov_users_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- mov.cdn_edges.city_id>wld.cities · fk_input · город точки CDN кинотеатра
SELECT meta.fk('mov.cdn_edges.city_id>wld.cities', 'ALTER TABLE mov.cdn_edges ADD CONSTRAINT x_mov_cdn_edges_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- mov.movies_countries.country_code>wld.country_codes · future_wld · country_codes = 244 текущих + бывшие ISO 3166-3
SELECT meta.fk('mov.movies_countries.country_code>wld.country_codes', 'ALTER TABLE mov.movies_countries ADD CONSTRAINT x_mov_movies_countries_country_code__wld_country_codes FOREIGN KEY (country_code) REFERENCES wld.country_codes (code)');
-- mov.people_countries.country_code>wld.country_codes · future_wld · country_codes = 244 текущих + бывшие ISO 3166-3
SELECT meta.fk('mov.people_countries.country_code>wld.country_codes', 'ALTER TABLE mov.people_countries ADD CONSTRAINT x_mov_people_countries_country_code__wld_country_codes FOREIGN KEY (country_code) REFERENCES wld.country_codes (code)');
-- mov.companies.country_code>wld.country_codes · future_wld · country_codes = 244 текущих + бывшие ISO 3166-3
SELECT meta.fk('mov.companies.country_code>wld.country_codes', 'ALTER TABLE mov.companies ADD CONSTRAINT x_mov_companies_country_code__wld_country_codes FOREIGN KEY (country_code) REFERENCES wld.country_codes (code)');
-- mov.movies_releases.country_code>wld.country_codes · future_wld · country_codes = 244 текущих + бывшие ISO 3166-3
SELECT meta.fk('mov.movies_releases.country_code>wld.country_codes', 'ALTER TABLE mov.movies_releases ADD CONSTRAINT x_mov_movies_releases_country_code__wld_country_codes FOREIGN KEY (country_code) REFERENCES wld.country_codes (code)');
-- mov.places.country_code>wld.country_codes · future_wld · country_codes = 244 текущих + бывшие ISO 3166-3
SELECT meta.fk('mov.places.country_code>wld.country_codes', 'ALTER TABLE mov.places ADD CONSTRAINT x_mov_places_country_code__wld_country_codes FOREIGN KEY (country_code) REFERENCES wld.country_codes (code)');
-- mov.cdn_edges.country_code>wld.countries · semantic · страна точки CDN (из города «Мира»)
SELECT meta.fk('mov.cdn_edges.country_code>wld.countries', 'ALTER TABLE mov.cdn_edges ADD CONSTRAINT x_mov_cdn_edges_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- mov.movies_languages.language_code>wld.languages · future_wld · ISO 639-1, иначе 639-3 (cmn, sh, zxx…) — wld.languages строится под коды mov
SELECT meta.fk('mov.movies_languages.language_code>wld.languages', 'ALTER TABLE mov.movies_languages ADD CONSTRAINT x_mov_movies_languages_language_code__wld_languages FOREIGN KEY (language_code) REFERENCES wld.languages (code)');
-- mov.movies_titles.lang>wld.languages · future_wld · код языка метки Wikidata (бывают варианты вроде en-gb, zh-hans)
SELECT meta.fk('mov.movies_titles.lang>wld.languages', 'ALTER TABLE mov.movies_titles ADD CONSTRAINT x_mov_movies_titles_lang__wld_languages FOREIGN KEY (lang) REFERENCES wld.languages (code)');
-- mov.activations.code>sto.activation_codes · fk_input · код подписки, проданный «Кременъ»; сам покупатель или получатель подарка (core.world.MovieCodes)
SELECT meta.fk('mov.activations.code>sto.activation_codes', 'ALTER TABLE mov.activations ADD CONSTRAINT x_mov_activations_code__sto_activation_codes FOREIGN KEY (code) REFERENCES sto.activation_codes (code)');
-- mov.activation_attempts.code>sto.activation_codes · fk_input · попытки активации с опечаткой в коде — по построению (≈ 4 %); попытки с опечаткой или чужим кодом — без пары (итог result ≠ ok)
SELECT meta.fk('mov.activation_attempts.code>sto.activation_codes', 'ALTER TABLE mov.activation_attempts ADD CONSTRAINT x_mov_activation_attempts_code__sto_activation_codes FOREIGN KEY (code) REFERENCES sto.activation_codes (code)');
-- mov.production_trips.flight_id>air.flights · fk_input · перелёт группы рейсом авиа
SELECT meta.fk('mov.production_trips.flight_id>air.flights', 'ALTER TABLE mov.production_trips ADD CONSTRAINT x_mov_production_trips_flight_id__air_flights FOREIGN KEY (flight_id) REFERENCES air.flights (flight_id)');
CREATE INDEX xi_mov_people_birth_city_id ON mov.people (birth_city_id);
CREATE INDEX xi_mov_companies_hq_city_id ON mov.companies (hq_city_id);
CREATE INDEX xi_mov_places_city_id ON mov.places (city_id);
CREATE INDEX xi_mov_movies_locations_city_id ON mov.movies_locations (city_id);
CREATE INDEX xi_mov_movies_settings_city_id ON mov.movies_settings (city_id);
CREATE INDEX xi_mov_crew_city_id ON mov.crew (city_id);
CREATE INDEX xi_mov_shoot_blocks_city_id ON mov.shoot_blocks (city_id);
CREATE INDEX xi_mov_cdn_edges_city_id ON mov.cdn_edges (city_id);
CREATE INDEX xi_mov_movies_countries_country_code ON mov.movies_countries (country_code);
CREATE INDEX xi_mov_people_countries_country_code ON mov.people_countries (country_code);
CREATE INDEX xi_mov_companies_country_code ON mov.companies (country_code);
CREATE INDEX xi_mov_movies_releases_country_code ON mov.movies_releases (country_code);
CREATE INDEX xi_mov_places_country_code ON mov.places (country_code);
CREATE INDEX xi_mov_cdn_edges_country_code ON mov.cdn_edges (country_code);
CREATE INDEX xi_mov_movies_languages_language_code ON mov.movies_languages (language_code);
CREATE INDEX xi_mov_movies_titles_lang ON mov.movies_titles (lang);
COMMIT;
\endif

\if :part_gam
BEGIN;
-- ======================================================================
-- gam: внешние ключи на соседей (14) и индексы под них
-- gam.regions.city_id>wld.cities · fk_input · город дата-центра
SELECT meta.fk('gam.regions.city_id>wld.cities', 'ALTER TABLE gam.regions ADD CONSTRAINT x_gam_regions_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- gam.region_latency.city_id>wld.cities · fk_input · город × регион: задержка
SELECT meta.fk('gam.region_latency.city_id>wld.cities', 'ALTER TABLE gam.region_latency ADD CONSTRAINT x_gam_region_latency_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- gam.players.city_id>wld.cities · fk_input · город игрока; у привязанных к зрителю — город зрителя
SELECT meta.fk('gam.players.city_id>wld.cities', 'ALTER TABLE gam.players ADD CONSTRAINT x_gam_players_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- gam.sessions.city_id>wld.cities · fk_input · город входа по адресу
SELECT meta.fk('gam.sessions.city_id>wld.cities', 'ALTER TABLE gam.sessions ADD CONSTRAINT x_gam_sessions_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- gam.players.country_code>wld.countries · fk_input · страна игрока alpha-3
SELECT meta.fk('gam.players.country_code>wld.countries', 'ALTER TABLE gam.players ADD CONSTRAINT x_gam_players_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- gam.purchases.country_code>wld.countries · fk_input · страна покупки — валюта цены
SELECT meta.fk('gam.purchases.country_code>wld.countries', 'ALTER TABLE gam.purchases ADD CONSTRAINT x_gam_purchases_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- gam.account_links.movie_user_id>mov.users · fk_input · ≈ 18 % зрителей; явная привязка — тот же человек
SELECT meta.fk('gam.account_links.movie_user_id>mov.users', 'ALTER TABLE gam.account_links ADD CONSTRAINT x_gam_account_links_movie_user_id__mov_users FOREIGN KEY (movie_user_id) REFERENCES mov.users (id)');
-- gam.perk_claims.movie_subscription_id>mov.subscriptions · fk_input · NULL — отказ no_subscription
SELECT meta.fk('gam.perk_claims.movie_subscription_id>mov.subscriptions', 'ALTER TABLE gam.perk_claims ADD CONSTRAINT x_gam_perk_claims_movie_subscription_id__mov_subscriptions FOREIGN KEY (movie_subscription_id) REFERENCES mov.subscriptions (id)');
-- gam.purchases.currency>wld.currencies · future_wld · 12 валют цены (Geo.CURRENCIES); знаки — currencies.minor_units
SELECT meta.fk('gam.purchases.currency>wld.currencies', 'ALTER TABLE gam.purchases ADD CONSTRAINT x_gam_purchases_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- gam.offer_prices.currency>wld.currencies · future_wld · цена предложения по валютам
SELECT meta.fk('gam.offer_prices.currency>wld.currencies', 'ALTER TABLE gam.offer_prices ADD CONSTRAINT x_gam_offer_prices_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- gam.players.language>wld.languages · future_wld · язык клиента игры (ru/en…)
SELECT meta.fk('gam.players.language>wld.languages', 'ALTER TABLE gam.players ADD CONSTRAINT x_gam_players_language__wld_languages FOREIGN KEY (language) REFERENCES wld.languages (code)');
-- gam.chat_messages.language>wld.languages · future_wld · язык клиента автора, ISO 639-1 (как players.language)
SELECT meta.fk('gam.chat_messages.language>wld.languages', 'ALTER TABLE gam.chat_messages ADD CONSTRAINT x_gam_chat_messages_language__wld_languages FOREIGN KEY (language) REFERENCES wld.languages (code)');
-- gam.clan_messages.language>wld.languages · future_wld · язык текста, ISO 639-1
SELECT meta.fk('gam.clan_messages.language>wld.languages', 'ALTER TABLE gam.clan_messages ADD CONSTRAINT x_gam_clan_messages_language__wld_languages FOREIGN KEY (language) REFERENCES wld.languages (code)');
-- gam.moderators.language>wld.languages · future_wld · язык работы модератора: ru, en
SELECT meta.fk('gam.moderators.language>wld.languages', 'ALTER TABLE gam.moderators ADD CONSTRAINT x_gam_moderators_language__wld_languages FOREIGN KEY (language) REFERENCES wld.languages (code)');
CREATE INDEX xi_gam_regions_city_id ON gam.regions (city_id);
CREATE INDEX xi_gam_players_city_id ON gam.players (city_id);
CREATE INDEX xi_gam_sessions_city_id ON gam.sessions (city_id);
CREATE INDEX xi_gam_players_country_code ON gam.players (country_code);
CREATE INDEX xi_gam_purchases_country_code ON gam.purchases (country_code);
CREATE INDEX xi_gam_perk_claims_movie_subscription_id ON gam.perk_claims (movie_subscription_id);
CREATE INDEX xi_gam_purchases_currency ON gam.purchases (currency);
CREATE INDEX xi_gam_offer_prices_currency ON gam.offer_prices (currency);
CREATE INDEX xi_gam_players_language ON gam.players (language);
CREATE INDEX xi_gam_chat_messages_language ON gam.chat_messages (language);
CREATE INDEX xi_gam_clan_messages_language ON gam.clan_messages (language);
CREATE INDEX xi_gam_moderators_language ON gam.moderators (language);
COMMIT;
\endif

\if :part_spt
BEGIN;
-- ======================================================================
-- spt: внешние ключи на соседей (12) и индексы под них
-- spt.stadiums.city_id>wld.cities · fk_input · город стадиона
SELECT meta.fk('spt.stadiums.city_id>wld.cities', 'ALTER TABLE spt.stadiums ADD CONSTRAINT x_spt_stadiums_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- spt.clubs.city_id>wld.cities · fk_input · город клуба
SELECT meta.fk('spt.clubs.city_id>wld.cities', 'ALTER TABLE spt.clubs ADD CONSTRAINT x_spt_clubs_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- spt.referees.city_id>wld.cities · fk_input · город судьи
SELECT meta.fk('spt.referees.city_id>wld.cities', 'ALTER TABLE spt.referees ADD CONSTRAINT x_spt_referees_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- spt.fans.city_id>wld.cities · fk_input · город болельщика (у клиентов «Кременъ» — город магазина → аэропорт → «Мир»)
SELECT meta.fk('spt.fans.city_id>wld.cities', 'ALTER TABLE spt.fans ADD CONSTRAINT x_spt_fans_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- spt.team_trips.from_city_id>wld.cities · fk_input · выезд: откуда
SELECT meta.fk('spt.team_trips.from_city_id>wld.cities', 'ALTER TABLE spt.team_trips ADD CONSTRAINT x_spt_team_trips_from_city_id__wld_cities FOREIGN KEY (from_city_id) REFERENCES wld.cities (id)');
-- spt.team_trips.to_city_id>wld.cities · fk_input · выезд: куда
SELECT meta.fk('spt.team_trips.to_city_id>wld.cities', 'ALTER TABLE spt.team_trips ADD CONSTRAINT x_spt_team_trips_to_city_id__wld_cities FOREIGN KEY (to_city_id) REFERENCES wld.cities (id)');
-- spt.players.country_code>wld.countries · fk_input · гражданство alpha-3
SELECT meta.fk('spt.players.country_code>wld.countries', 'ALTER TABLE spt.players ADD CONSTRAINT x_spt_players_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- spt.coaches.country_code>wld.countries · fk_input · гражданство alpha-3
SELECT meta.fk('spt.coaches.country_code>wld.countries', 'ALTER TABLE spt.coaches ADD CONSTRAINT x_spt_coaches_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- spt.team_trips.flight_id>air.flights · fk_input · NULL — автобус/поезд; «Мидгард» — с пересадкой в Москве
SELECT meta.fk('spt.team_trips.flight_id>air.flights', 'ALTER TABLE spt.team_trips ADD CONSTRAINT x_spt_team_trips_flight_id__air_flights FOREIGN KEY (flight_id) REFERENCES air.flights (flight_id)');
-- spt.broadcast_views.user_id>mov.users · fk_input · зритель эфира — пользователь «Свартальвхейма»
SELECT meta.fk('spt.broadcast_views.user_id>mov.users', 'ALTER TABLE spt.broadcast_views ADD CONSTRAINT x_spt_broadcast_views_user_id__mov_users FOREIGN KEY (user_id) REFERENCES mov.users (id)');
-- spt.broadcast_views.device_id>mov.devices · fk_input · устройство — своё (devices.user_id = user_id)
SELECT meta.fk('spt.broadcast_views.device_id>mov.devices', 'ALTER TABLE spt.broadcast_views ADD CONSTRAINT x_spt_broadcast_views_device_id__mov_devices FOREIGN KEY (device_id) REFERENCES mov.devices (id)');
-- spt.stadiums.timezone>wld.timezones · future_wld · пояс стадиона (из города «Мира»)
SELECT meta.fk('spt.stadiums.timezone>wld.timezones', 'ALTER TABLE spt.stadiums ADD CONSTRAINT x_spt_stadiums_timezone__wld_timezones FOREIGN KEY (timezone) REFERENCES wld.timezones (id)');
CREATE INDEX xi_spt_stadiums_city_id ON spt.stadiums (city_id);
CREATE INDEX xi_spt_clubs_city_id ON spt.clubs (city_id);
CREATE INDEX xi_spt_referees_city_id ON spt.referees (city_id);
CREATE INDEX xi_spt_fans_city_id ON spt.fans (city_id);
CREATE INDEX xi_spt_team_trips_from_city_id ON spt.team_trips (from_city_id);
CREATE INDEX xi_spt_team_trips_to_city_id ON spt.team_trips (to_city_id);
CREATE INDEX xi_spt_players_country_code ON spt.players (country_code);
CREATE INDEX xi_spt_coaches_country_code ON spt.coaches (country_code);
CREATE INDEX xi_spt_team_trips_flight_id ON spt.team_trips (flight_id);
CREATE INDEX xi_spt_broadcast_views_device_id ON spt.broadcast_views (device_id);
CREATE INDEX xi_spt_stadiums_timezone ON spt.stadiums (timezone);
COMMIT;
\endif

\if :part_bnk
BEGIN;
-- ======================================================================
-- bnk: внешние ключи на соседей (15) и индексы под них
-- bnk.clients.city_id>wld.cities · fk_input · город клиента (у клиентов «Кременъ» — через аэропорт)
SELECT meta.fk('bnk.clients.city_id>wld.cities', 'ALTER TABLE bnk.clients ADD CONSTRAINT x_bnk_clients_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- bnk.merchants.city_id>wld.cities · fk_input · город точки; онлайн — NULL
SELECT meta.fk('bnk.merchants.city_id>wld.cities', 'ALTER TABLE bnk.merchants ADD CONSTRAINT x_bnk_merchants_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- bnk.organizations.city_id>wld.cities · fk_input · город организации
SELECT meta.fk('bnk.organizations.city_id>wld.cities', 'ALTER TABLE bnk.organizations ADD CONSTRAINT x_bnk_organizations_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- bnk.banks.country_code>wld.countries · fk_input · страна банка
SELECT meta.fk('bnk.banks.country_code>wld.countries', 'ALTER TABLE bnk.banks ADD CONSTRAINT x_bnk_banks_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- bnk.merchants.country_code>wld.countries · fk_input · страна точки
SELECT meta.fk('bnk.merchants.country_code>wld.countries', 'ALTER TABLE bnk.merchants ADD CONSTRAINT x_bnk_merchants_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- bnk.organizations.country_code>wld.countries · fk_input · страна организации
SELECT meta.fk('bnk.organizations.country_code>wld.countries', 'ALTER TABLE bnk.organizations ADD CONSTRAINT x_bnk_organizations_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- bnk.logins.country_code>wld.countries · fk_input · страна входа (из-за рубежа)
SELECT meta.fk('bnk.logins.country_code>wld.countries', 'ALTER TABLE bnk.logins ADD CONSTRAINT x_bnk_logins_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- bnk.banks.currency>wld.currencies · future_wld · ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units
SELECT meta.fk('bnk.banks.currency>wld.currencies', 'ALTER TABLE bnk.banks ADD CONSTRAINT x_bnk_banks_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- bnk.accounts.currency>wld.currencies · future_wld · ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units
SELECT meta.fk('bnk.accounts.currency>wld.currencies', 'ALTER TABLE bnk.accounts ADD CONSTRAINT x_bnk_accounts_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- bnk.card_operations.currency>wld.currencies · future_wld · ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units
SELECT meta.fk('bnk.card_operations.currency>wld.currencies', 'ALTER TABLE bnk.card_operations ADD CONSTRAINT x_bnk_card_operations_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- bnk.card_operations.original_currency>wld.currencies · future_wld · ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units
SELECT meta.fk('bnk.card_operations.original_currency>wld.currencies', 'ALTER TABLE bnk.card_operations ADD CONSTRAINT x_bnk_card_operations_original_currency__wld_currencies FOREIGN KEY (original_currency) REFERENCES wld.currencies (code)');
-- bnk.transfers.currency>wld.currencies · future_wld · ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units
SELECT meta.fk('bnk.transfers.currency>wld.currencies', 'ALTER TABLE bnk.transfers ADD CONSTRAINT x_bnk_transfers_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- bnk.transfers.recipient_currency>wld.currencies · future_wld · ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units
SELECT meta.fk('bnk.transfers.recipient_currency>wld.currencies', 'ALTER TABLE bnk.transfers ADD CONSTRAINT x_bnk_transfers_recipient_currency__wld_currencies FOREIGN KEY (recipient_currency) REFERENCES wld.currencies (code)');
-- bnk.fx_rates.currency>wld.currencies · future_wld · ISO 4217; знаки JPY/KRW — World.wholeUnits → currencies.minor_units
SELECT meta.fk('bnk.fx_rates.currency>wld.currencies', 'ALTER TABLE bnk.fx_rates ADD CONSTRAINT x_bnk_fx_rates_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- bnk.client_segments.currency>wld.currencies · future_wld · валюта банка (banks.currency) — валюта остатка и порогов
SELECT meta.fk('bnk.client_segments.currency>wld.currencies', 'ALTER TABLE bnk.client_segments ADD CONSTRAINT x_bnk_client_segments_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
CREATE INDEX xi_bnk_clients_city_id ON bnk.clients (city_id);
CREATE INDEX xi_bnk_merchants_city_id ON bnk.merchants (city_id);
CREATE INDEX xi_bnk_organizations_city_id ON bnk.organizations (city_id);
CREATE INDEX xi_bnk_banks_country_code ON bnk.banks (country_code);
CREATE INDEX xi_bnk_merchants_country_code ON bnk.merchants (country_code);
CREATE INDEX xi_bnk_organizations_country_code ON bnk.organizations (country_code);
CREATE INDEX xi_bnk_logins_country_code ON bnk.logins (country_code);
CREATE INDEX xi_bnk_banks_currency ON bnk.banks (currency);
CREATE INDEX xi_bnk_accounts_currency ON bnk.accounts (currency);
CREATE INDEX xi_bnk_card_operations_currency ON bnk.card_operations (currency);
CREATE INDEX xi_bnk_card_operations_original_currency ON bnk.card_operations (original_currency);
CREATE INDEX xi_bnk_transfers_currency ON bnk.transfers (currency);
CREATE INDEX xi_bnk_transfers_recipient_currency ON bnk.transfers (recipient_currency);
CREATE INDEX xi_bnk_fx_rates_currency ON bnk.fx_rates (currency);
CREATE INDEX xi_bnk_client_segments_currency ON bnk.client_segments (currency);
COMMIT;
\endif

\if :part_crp
BEGIN;
-- ======================================================================
-- crp: внешние ключи на соседей (5) и индексы под них
-- crp.users.city_id>wld.cities · fk_input · город пользователя
SELECT meta.fk('crp.users.city_id>wld.cities', 'ALTER TABLE crp.users ADD CONSTRAINT x_crp_users_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- crp.block_seen.city_id>wld.cities · fk_input · город узла сети
SELECT meta.fk('crp.block_seen.city_id>wld.cities', 'ALTER TABLE crp.block_seen ADD CONSTRAINT x_crp_block_seen_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- crp.bank_details.currency>wld.currencies · future_wld · RUB, USD, EUR; актив RUB набран руками
SELECT meta.fk('crp.bank_details.currency>wld.currencies', 'ALTER TABLE crp.bank_details ADD CONSTRAINT x_crp_bank_details_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- crp.p2p_ads.fiat>wld.currencies · future_wld · RUB, USD, EUR; актив RUB набран руками
SELECT meta.fk('crp.p2p_ads.fiat>wld.currencies', 'ALTER TABLE crp.p2p_ads ADD CONSTRAINT x_crp_p2p_ads_fiat__wld_currencies FOREIGN KEY (fiat) REFERENCES wld.currencies (code)');
-- crp.p2p_orders.fiat>wld.currencies · future_wld · RUB, USD, EUR; актив RUB набран руками
SELECT meta.fk('crp.p2p_orders.fiat>wld.currencies', 'ALTER TABLE crp.p2p_orders ADD CONSTRAINT x_crp_p2p_orders_fiat__wld_currencies FOREIGN KEY (fiat) REFERENCES wld.currencies (code)');
CREATE INDEX xi_crp_users_city_id ON crp.users (city_id);
CREATE INDEX xi_crp_block_seen_city_id ON crp.block_seen (city_id);
CREATE INDEX xi_crp_bank_details_currency ON crp.bank_details (currency);
CREATE INDEX xi_crp_p2p_ads_fiat ON crp.p2p_ads (fiat);
CREATE INDEX xi_crp_p2p_orders_fiat ON crp.p2p_orders (fiat);
COMMIT;
\endif

\if :part_net
BEGIN;
-- ======================================================================
-- net: внешние ключи на соседей (7) и индексы под них
-- net.sites.city_id>wld.cities · fk_input · город площадки
SELECT meta.fk('net.sites.city_id>wld.cities', 'ALTER TABLE net.sites ADD CONSTRAINT x_net_sites_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- net.subnets.city_id>wld.cities · fk_input · город по геобазе; NULL — блок без города
SELECT meta.fk('net.subnets.city_id>wld.cities', 'ALTER TABLE net.subnets ADD CONSTRAINT x_net_subnets_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- net.sites.country_code>wld.countries · semantic · alpha-3 (страна города)
SELECT meta.fk('net.sites.country_code>wld.countries', 'ALTER TABLE net.sites ADD CONSTRAINT x_net_sites_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- net.isps.country_code>wld.countries · semantic · alpha-3 (страна города)
SELECT meta.fk('net.isps.country_code>wld.countries', 'ALTER TABLE net.isps ADD CONSTRAINT x_net_isps_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- net.subnets.country_code>wld.countries · semantic · alpha-3 (страна города)
SELECT meta.fk('net.subnets.country_code>wld.countries', 'ALTER TABLE net.subnets ADD CONSTRAINT x_net_subnets_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- net.sites.airport_code>air.airports · fk_input · ИАТА главного аэропорта города; code площадки — от него (SVO1)
SELECT meta.fk('net.sites.airport_code>air.airports', 'ALTER TABLE net.sites ADD CONSTRAINT x_net_sites_airport_code__air_airports FOREIGN KEY (airport_code) REFERENCES air.airports (airport_code)');
-- net.playback_sessions.view_id>mov.views · fk_input · kind = view; NULL — abandoned/failed/preview
SELECT meta.fk('net.playback_sessions.view_id>mov.views', 'ALTER TABLE net.playback_sessions ADD CONSTRAINT x_net_playback_sessions_view_id__mov_views FOREIGN KEY (view_id) REFERENCES mov.views (id)');
CREATE INDEX xi_net_sites_city_id ON net.sites (city_id);
CREATE INDEX xi_net_subnets_city_id ON net.subnets (city_id);
CREATE INDEX xi_net_sites_country_code ON net.sites (country_code);
CREATE INDEX xi_net_isps_country_code ON net.isps (country_code);
CREATE INDEX xi_net_subnets_country_code ON net.subnets (country_code);
CREATE INDEX xi_net_sites_airport_code ON net.sites (airport_code);
COMMIT;
\endif

\if :part_sup
BEGIN;
-- ======================================================================
-- sup: внешние ключи на соседей (6) и индексы под них
-- sup.sites.city_id>wld.cities · fk_input · площадка центра
SELECT meta.fk('sup.sites.city_id>wld.cities', 'ALTER TABLE sup.sites ADD CONSTRAINT x_sup_sites_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- sup.mdm_records.city_id>wld.cities · fk_input · город записи бренда
SELECT meta.fk('sup.mdm_records.city_id>wld.cities', 'ALTER TABLE sup.mdm_records ADD CONSTRAINT x_sup_mdm_records_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- sup.persons.city_id>wld.cities · fk_input · город истинного человека
SELECT meta.fk('sup.persons.city_id>wld.cities', 'ALTER TABLE sup.persons ADD CONSTRAINT x_sup_persons_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- sup.golden_customers.city_id>wld.cities · fk_input · город золотой записи
SELECT meta.fk('sup.golden_customers.city_id>wld.cities', 'ALTER TABLE sup.golden_customers ADD CONSTRAINT x_sup_golden_customers_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- sup.mdm_records.country_code>wld.countries · fk_input · страна игрока → язык поддержки
SELECT meta.fk('sup.mdm_records.country_code>wld.countries', 'ALTER TABLE sup.mdm_records ADD CONSTRAINT x_sup_mdm_records_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- sup.sites.timezone>wld.timezones · future_wld · пояс площадки
SELECT meta.fk('sup.sites.timezone>wld.timezones', 'ALTER TABLE sup.sites ADD CONSTRAINT x_sup_sites_timezone__wld_timezones FOREIGN KEY (timezone) REFERENCES wld.timezones (id)');
CREATE INDEX xi_sup_sites_city_id ON sup.sites (city_id);
CREATE INDEX xi_sup_mdm_records_city_id ON sup.mdm_records (city_id);
CREATE INDEX xi_sup_persons_city_id ON sup.persons (city_id);
CREATE INDEX xi_sup_golden_customers_city_id ON sup.golden_customers (city_id);
CREATE INDEX xi_sup_mdm_records_country_code ON sup.mdm_records (country_code);
CREATE INDEX xi_sup_sites_timezone ON sup.sites (timezone);
COMMIT;
\endif

\if :part_hld
BEGIN;
-- ======================================================================
-- hld: внешние ключи на соседей (16) и индексы под них
-- hld.entities.city_id>wld.cities · fk_input · город юрлица
SELECT meta.fk('hld.entities.city_id>wld.cities', 'ALTER TABLE hld.entities ADD CONSTRAINT x_hld_entities_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- hld.org_units.city_id>wld.cities · fk_input · город подразделения
SELECT meta.fk('hld.org_units.city_id>wld.cities', 'ALTER TABLE hld.org_units ADD CONSTRAINT x_hld_org_units_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- hld.counterparties.city_id>wld.cities · fk_input · город контрагента
SELECT meta.fk('hld.counterparties.city_id>wld.cities', 'ALTER TABLE hld.counterparties ADD CONSTRAINT x_hld_counterparties_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- hld.employees.city_id>wld.cities · fk_input · город сотрудника
SELECT meta.fk('hld.employees.city_id>wld.cities', 'ALTER TABLE hld.employees ADD CONSTRAINT x_hld_employees_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- hld.leases.city_id>wld.cities · fk_input · город объекта аренды
SELECT meta.fk('hld.leases.city_id>wld.cities', 'ALTER TABLE hld.leases ADD CONSTRAINT x_hld_leases_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');
-- hld.counterparties.country_code>wld.countries · fk_input · страна контрагента
SELECT meta.fk('hld.counterparties.country_code>wld.countries', 'ALTER TABLE hld.counterparties ADD CONSTRAINT x_hld_counterparties_country_code__wld_countries FOREIGN KEY (country_code) REFERENCES wld.countries (code)');
-- hld.courier_deliveries.shipment_id>sto.shipments · fk_input · отправление перевозчика 1 → курьер
SELECT meta.fk('hld.courier_deliveries.shipment_id>sto.shipments', 'ALTER TABLE hld.courier_deliveries ADD CONSTRAINT x_hld_courier_deliveries_shipment_id__sto_shipments FOREIGN KEY (shipment_id) REFERENCES sto.shipments (id)');
-- hld.absences.flight_id>air.flights · fk_input · командировка — рейсом авиа
SELECT meta.fk('hld.absences.flight_id>air.flights', 'ALTER TABLE hld.absences ADD CONSTRAINT x_hld_absences_flight_id__air_flights FOREIGN KEY (flight_id) REFERENCES air.flights (flight_id)');
-- hld.supplier_invoice_lines.product_id>sto.products · fk_input · строка накладной — товар
SELECT meta.fk('hld.supplier_invoice_lines.product_id>sto.products', 'ALTER TABLE hld.supplier_invoice_lines ADD CONSTRAINT x_hld_supplier_invoice_lines_product_id__sto_products FOREIGN KEY (product_id) REFERENCES sto.products (id)');
-- hld.supplier_invoice_lines.batch_id>sto.batches · fk_input · партия поступления
SELECT meta.fk('hld.supplier_invoice_lines.batch_id>sto.batches', 'ALTER TABLE hld.supplier_invoice_lines ADD CONSTRAINT x_hld_supplier_invoice_lines_batch_id__sto_batches FOREIGN KEY (batch_id) REFERENCES sto.batches (id)');
-- hld.customer_invoice_lines.product_id>sto.products · fk_input · УПД B2B — товар
SELECT meta.fk('hld.customer_invoice_lines.product_id>sto.products', 'ALTER TABLE hld.customer_invoice_lines ADD CONSTRAINT x_hld_customer_invoice_lines_product_id__sto_products FOREIGN KEY (product_id) REFERENCES sto.products (id)');
-- hld.bank_accounts.bank_id>bnk.banks · fk_input · банк счёта юрлица — banks.id «Драупнира»; пусто — расчётный центр (корсчёт); мост 08.12 больше не нужен
SELECT meta.fk('hld.bank_accounts.bank_id>bnk.banks', 'ALTER TABLE hld.bank_accounts ADD CONSTRAINT x_hld_bank_accounts_bank_id__bnk_banks FOREIGN KEY (bank_id) REFERENCES bnk.banks (id)');
-- hld.documents.currency>wld.currencies · future_wld · RUB, USD, EUR, CNY + валюты игры
SELECT meta.fk('hld.documents.currency>wld.currencies', 'ALTER TABLE hld.documents ADD CONSTRAINT x_hld_documents_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- hld.contracts.currency>wld.currencies · future_wld · RUB, USD, EUR, CNY + валюты игры
SELECT meta.fk('hld.contracts.currency>wld.currencies', 'ALTER TABLE hld.contracts ADD CONSTRAINT x_hld_contracts_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- hld.bank_accounts.currency>wld.currencies · future_wld · RUB, USD, EUR, CNY + валюты игры
SELECT meta.fk('hld.bank_accounts.currency>wld.currencies', 'ALTER TABLE hld.bank_accounts ADD CONSTRAINT x_hld_bank_accounts_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
-- hld.fx_rates.currency>wld.currencies · future_wld · RUB, USD, EUR, CNY + валюты игры
SELECT meta.fk('hld.fx_rates.currency>wld.currencies', 'ALTER TABLE hld.fx_rates ADD CONSTRAINT x_hld_fx_rates_currency__wld_currencies FOREIGN KEY (currency) REFERENCES wld.currencies (code)');
CREATE INDEX xi_hld_entities_city_id ON hld.entities (city_id);
CREATE INDEX xi_hld_org_units_city_id ON hld.org_units (city_id);
CREATE INDEX xi_hld_counterparties_city_id ON hld.counterparties (city_id);
CREATE INDEX xi_hld_employees_city_id ON hld.employees (city_id);
CREATE INDEX xi_hld_leases_city_id ON hld.leases (city_id);
CREATE INDEX xi_hld_counterparties_country_code ON hld.counterparties (country_code);
CREATE INDEX xi_hld_absences_flight_id ON hld.absences (flight_id);
CREATE INDEX xi_hld_supplier_invoice_lines_product_id ON hld.supplier_invoice_lines (product_id);
CREATE INDEX xi_hld_supplier_invoice_lines_batch_id ON hld.supplier_invoice_lines (batch_id);
CREATE INDEX xi_hld_customer_invoice_lines_product_id ON hld.customer_invoice_lines (product_id);
CREATE INDEX xi_hld_bank_accounts_bank_id ON hld.bank_accounts (bank_id);
CREATE INDEX xi_hld_documents_currency ON hld.documents (currency);
CREATE INDEX xi_hld_contracts_currency ON hld.contracts (currency);
CREATE INDEX xi_hld_bank_accounts_currency ON hld.bank_accounts (currency);
CREATE INDEX xi_hld_fx_rates_currency ON hld.fx_rates (currency);
COMMIT;
\endif

\if :part_world
BEGIN;
-- ======================================================================
-- Мосты (15): исключающие дуги — по столбцу на цель, заполнен ровно один

-- bridge.bnk_card_operations — bnk.card_operations.reference: 5 целей
CREATE TABLE bridge.bnk_card_operations (
    id bigint NOT NULL,
    sto_orders_id integer,
    mov_payments_id integer,
    air_bookings_book_ref text,
    gam_purchases_number text,
    spt_ticket_orders_id bigint
);
COMMENT ON TABLE bridge.bnk_card_operations IS 'Мост bnk.card_operations.reference: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.bnk_card_operations.id IS 'Ключ строки bnk.card_operations';
COMMENT ON COLUMN bridge.bnk_card_operations.sto_orders_id IS 'sto.orders.id: заложенная опечатка в номере заказа (цифра удвоена, ≈ 0,2 %); номер заказа «Кременъ» (точка 1); число — пересекается с id платежей Movie и заказов лиги; verbatimSource';
COMMENT ON COLUMN bridge.bnk_card_operations.mov_payments_id IS 'mov.payments.id: id оплаты «Свартальвхейма» (точка 2); число; verbatimSource';
COMMENT ON COLUMN bridge.bnk_card_operations.air_bookings_book_ref IS 'air.bookings.book_ref: book_ref брони (точка 3 «PG Airlines»); текст 6 знаков; verbatimSource';
COMMENT ON COLUMN bridge.bnk_card_operations.gam_purchases_number IS 'gam.purchases.number: номер покупки VG-… (точка «Вигрид»); не purchases.id; verbatimSource';
COMMENT ON COLUMN bridge.bnk_card_operations.spt_ticket_orders_id IS 'spt.ticket_orders.id: точки клубов лиги (MCC 7941, «ФК «…»» и «ФК «…», касса стадиона») — ключ в reference есть только у них: у прочих точек MCC 7941 он пуст; номер заказа билетов (точки клубов «ФК «…»» и касс стадионов); число; verbatimSource';
-- bnk.card_operations.reference>sto.orders · fk_input · when merchant_id=1
SELECT meta.bridge_arc('bnk.card_operations.reference>sto.orders',
  $q$SELECT count(*) FROM bnk.card_operations s WHERE s.merchant_id = 1 AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_card_operations (id, sto_orders_id) SELECT s.id, t.id FROM bnk.card_operations s JOIN sto.orders t ON t.id = CASE WHEN s.reference ~ '^[0-9]{1,18}$' THEN s.reference::bigint END WHERE s.merchant_id = 1 AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.card_operations s WHERE s.merchant_id = 1 AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_card_operations x WHERE x.id = s.id AND x.sto_orders_id IS NOT NULL)$q$);
-- bnk.card_operations.reference>mov.payments · fk_input · when merchant_id=2
SELECT meta.bridge_arc('bnk.card_operations.reference>mov.payments',
  $q$SELECT count(*) FROM bnk.card_operations s WHERE s.merchant_id = 2 AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_card_operations (id, mov_payments_id) SELECT s.id, t.id FROM bnk.card_operations s JOIN mov.payments t ON t.id = CASE WHEN s.reference ~ '^[0-9]{1,18}$' THEN s.reference::bigint END WHERE s.merchant_id = 2 AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.card_operations s WHERE s.merchant_id = 2 AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_card_operations x WHERE x.id = s.id AND x.mov_payments_id IS NOT NULL)$q$);
-- bnk.card_operations.reference>air.bookings · fk_input · when merchant_id=3
SELECT meta.bridge_arc('bnk.card_operations.reference>air.bookings',
  $q$SELECT count(*) FROM bnk.card_operations s WHERE s.merchant_id = 3 AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_card_operations (id, air_bookings_book_ref) SELECT s.id, t.book_ref FROM bnk.card_operations s JOIN air.bookings t ON t.book_ref = s.reference WHERE s.merchant_id = 3 AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.card_operations s WHERE s.merchant_id = 3 AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_card_operations x WHERE x.id = s.id AND x.air_bookings_book_ref IS NOT NULL)$q$);
-- bnk.card_operations.reference>gam.purchases · fk_input · when merchant_id=59807
SELECT meta.bridge_arc('bnk.card_operations.reference>gam.purchases',
  $q$SELECT count(*) FROM bnk.card_operations s WHERE s.merchant_id = 59807 AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_card_operations (id, gam_purchases_number) SELECT s.id, t.number FROM bnk.card_operations s JOIN gam.purchases t ON t.number = s.reference WHERE s.merchant_id = 59807 AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.card_operations s WHERE s.merchant_id = 59807 AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_card_operations x WHERE x.id = s.id AND x.gam_purchases_number IS NOT NULL)$q$);
-- bnk.card_operations.reference>spt.ticket_orders · fk_input · when merchant_id>merchants.mcc=7941
SELECT meta.bridge_arc('bnk.card_operations.reference>spt.ticket_orders',
  $q$SELECT count(*) FROM bnk.card_operations s JOIN bnk.merchants v1 ON v1.id = s.merchant_id WHERE v1.mcc = '7941' AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_card_operations (id, spt_ticket_orders_id) SELECT s.id, t.id FROM bnk.card_operations s JOIN bnk.merchants v1 ON v1.id = s.merchant_id JOIN spt.ticket_orders t ON t.id = CASE WHEN s.reference ~ '^[0-9]{1,18}$' THEN s.reference::bigint END WHERE v1.mcc = '7941' AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.card_operations s JOIN bnk.merchants v1 ON v1.id = s.merchant_id WHERE v1.mcc = '7941' AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_card_operations x WHERE x.id = s.id AND x.spt_ticket_orders_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('bnk_card_operations', 'bnk.card_operations.reference', $q$SELECT count(*), count(*) FILTER (WHERE (s.merchant_id = 1 AND s.reference IS NOT NULL) IS NOT TRUE AND (s.merchant_id = 2 AND s.reference IS NOT NULL) IS NOT TRUE AND (s.merchant_id = 3 AND s.reference IS NOT NULL) IS NOT TRUE AND (s.merchant_id = 59807 AND s.reference IS NOT NULL) IS NOT TRUE AND (EXISTS (SELECT 1 FROM bnk.merchants v1 WHERE v1.id = s.merchant_id AND v1.mcc = '7941' AND s.reference IS NOT NULL)) IS NOT TRUE) FROM bnk.card_operations s WHERE s.reference IS NOT NULL$q$);
ALTER TABLE bridge.bnk_card_operations ADD CONSTRAINT bnk_card_operations_pkey PRIMARY KEY (id);
ALTER TABLE bridge.bnk_card_operations ADD CONSTRAINT x_bridge_bnk_card_operations__bnk_card_operations FOREIGN KEY (id) REFERENCES bnk.card_operations (id);
ALTER TABLE bridge.bnk_card_operations ADD CONSTRAINT x_bridge_bnk_card_operations_sto_orders_id__sto_orders FOREIGN KEY (sto_orders_id) REFERENCES sto.orders (id);
ALTER TABLE bridge.bnk_card_operations ADD CONSTRAINT x_bridge_bnk_card_operations_mov_payments_id__mov_payments FOREIGN KEY (mov_payments_id) REFERENCES mov.payments (id);
ALTER TABLE bridge.bnk_card_operations ADD CONSTRAINT x_bridge_bnk_card_operations_air_bookings_book_ref__ai_2c9d08ff FOREIGN KEY (air_bookings_book_ref) REFERENCES air.bookings (book_ref);
ALTER TABLE bridge.bnk_card_operations ADD CONSTRAINT x_bridge_bnk_card_operations_gam_purchases_number__gam_fab421a3 FOREIGN KEY (gam_purchases_number) REFERENCES gam.purchases (number);
ALTER TABLE bridge.bnk_card_operations ADD CONSTRAINT x_bridge_bnk_card_operations_spt_ticket_orders_id__spt_63dfec2c FOREIGN KEY (spt_ticket_orders_id) REFERENCES spt.ticket_orders (id);
ALTER TABLE bridge.bnk_card_operations ADD CONSTRAINT bnk_card_operations_one_check CHECK (num_nonnulls(sto_orders_id, mov_payments_id, air_bookings_book_ref, gam_purchases_number, spt_ticket_orders_id) = 1);
CREATE INDEX xi_bridge_bnk_card_operations_sto_orders_id ON bridge.bnk_card_operations (sto_orders_id) WHERE sto_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_bnk_card_operations_mov_payments_id ON bridge.bnk_card_operations (mov_payments_id) WHERE mov_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_bnk_card_operations_air_bookings_book_ref ON bridge.bnk_card_operations (air_bookings_book_ref) WHERE air_bookings_book_ref IS NOT NULL;
CREATE INDEX xi_bridge_bnk_card_operations_gam_purchases_number ON bridge.bnk_card_operations (gam_purchases_number) WHERE gam_purchases_number IS NOT NULL;
CREATE INDEX xi_bridge_bnk_card_operations_spt_ticket_orders_id ON bridge.bnk_card_operations (spt_ticket_orders_id) WHERE spt_ticket_orders_id IS NOT NULL;

-- bridge.bnk_transfers — bnk.transfers.reference: 4 целей
CREATE TABLE bridge.bnk_transfers (
    id bigint NOT NULL,
    sto_orders_id integer,
    mov_payments_id integer,
    gam_purchases_number text,
    spt_ticket_orders_id bigint
);
COMMENT ON TABLE bridge.bnk_transfers IS 'Мост bnk.transfers.reference: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.bnk_transfers.id IS 'Ключ строки bnk.transfers';
COMMENT ON COLUMN bridge.bnk_transfers.sto_orders_id IS 'sto.orders.id: переводы C2B и возвраты (kind c2b, refund) — только у них есть точка и ключ; СБП C2B и возвраты; у прочих переводов reference — D-…, LN-… (свои договоры)';
COMMENT ON COLUMN bridge.bnk_transfers.mov_payments_id IS 'mov.payments.id: переводы C2B и возвраты (kind c2b, refund) — только у них есть точка и ключ; СБП C2B и возвраты; у прочих переводов reference — D-…, LN-… (свои договоры)';
COMMENT ON COLUMN bridge.bnk_transfers.gam_purchases_number IS 'gam.purchases.number: переводы C2B и возвраты (kind c2b, refund) — только у них есть точка и ключ; СБП C2B и возвраты; у прочих переводов reference — D-…, LN-… (свои договоры)';
COMMENT ON COLUMN bridge.bnk_transfers.spt_ticket_orders_id IS 'spt.ticket_orders.id: точки клубов лиги (MCC 7941, «ФК «…»» и «ФК «…», касса стадиона») — ключ в reference есть только у них: у прочих точек MCC 7941 он пуст; переводы C2B и возвраты (kind c2b, refund) — только у них есть точка и ключ; СБП C2B и возвраты; у прочих переводов reference — D-…, LN-… (свои договоры)';
-- bnk.transfers.reference>sto.orders · fk_input · when merchant_id=1
SELECT meta.bridge_arc('bnk.transfers.reference>sto.orders',
  $q$SELECT count(*) FROM bnk.transfers s WHERE s.merchant_id = 1 AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_transfers (id, sto_orders_id) SELECT s.id, t.id FROM bnk.transfers s JOIN sto.orders t ON t.id = CASE WHEN s.reference ~ '^[0-9]{1,18}$' THEN s.reference::bigint END WHERE s.merchant_id = 1 AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.transfers s WHERE s.merchant_id = 1 AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_transfers x WHERE x.id = s.id AND x.sto_orders_id IS NOT NULL)$q$);
-- bnk.transfers.reference>mov.payments · fk_input · when merchant_id=2
SELECT meta.bridge_arc('bnk.transfers.reference>mov.payments',
  $q$SELECT count(*) FROM bnk.transfers s WHERE s.merchant_id = 2 AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_transfers (id, mov_payments_id) SELECT s.id, t.id FROM bnk.transfers s JOIN mov.payments t ON t.id = CASE WHEN s.reference ~ '^[0-9]{1,18}$' THEN s.reference::bigint END WHERE s.merchant_id = 2 AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.transfers s WHERE s.merchant_id = 2 AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_transfers x WHERE x.id = s.id AND x.mov_payments_id IS NOT NULL)$q$);
-- bnk.transfers.reference>gam.purchases · fk_input · when merchant_id=59807
SELECT meta.bridge_arc('bnk.transfers.reference>gam.purchases',
  $q$SELECT count(*) FROM bnk.transfers s WHERE s.merchant_id = 59807 AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_transfers (id, gam_purchases_number) SELECT s.id, t.number FROM bnk.transfers s JOIN gam.purchases t ON t.number = s.reference WHERE s.merchant_id = 59807 AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.transfers s WHERE s.merchant_id = 59807 AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_transfers x WHERE x.id = s.id AND x.gam_purchases_number IS NOT NULL)$q$);
-- bnk.transfers.reference>spt.ticket_orders · fk_input · when merchant_id>merchants.mcc=7941
SELECT meta.bridge_arc('bnk.transfers.reference>spt.ticket_orders',
  $q$SELECT count(*) FROM bnk.transfers s JOIN bnk.merchants v1 ON v1.id = s.merchant_id WHERE v1.mcc = '7941' AND s.reference IS NOT NULL$q$,
  $q$INSERT INTO bridge.bnk_transfers (id, spt_ticket_orders_id) SELECT s.id, t.id FROM bnk.transfers s JOIN bnk.merchants v1 ON v1.id = s.merchant_id JOIN spt.ticket_orders t ON t.id = CASE WHEN s.reference ~ '^[0-9]{1,18}$' THEN s.reference::bigint END WHERE v1.mcc = '7941' AND s.reference IS NOT NULL$q$,
  $q$SELECT s.reference::text FROM bnk.transfers s JOIN bnk.merchants v1 ON v1.id = s.merchant_id WHERE v1.mcc = '7941' AND s.reference IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.bnk_transfers x WHERE x.id = s.id AND x.spt_ticket_orders_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('bnk_transfers', 'bnk.transfers.reference', $q$SELECT count(*), count(*) FILTER (WHERE (s.merchant_id = 1 AND s.reference IS NOT NULL) IS NOT TRUE AND (s.merchant_id = 2 AND s.reference IS NOT NULL) IS NOT TRUE AND (s.merchant_id = 59807 AND s.reference IS NOT NULL) IS NOT TRUE AND (EXISTS (SELECT 1 FROM bnk.merchants v1 WHERE v1.id = s.merchant_id AND v1.mcc = '7941' AND s.reference IS NOT NULL)) IS NOT TRUE) FROM bnk.transfers s WHERE s.reference IS NOT NULL$q$);
ALTER TABLE bridge.bnk_transfers ADD CONSTRAINT bnk_transfers_pkey PRIMARY KEY (id);
ALTER TABLE bridge.bnk_transfers ADD CONSTRAINT x_bridge_bnk_transfers__bnk_transfers FOREIGN KEY (id) REFERENCES bnk.transfers (id);
ALTER TABLE bridge.bnk_transfers ADD CONSTRAINT x_bridge_bnk_transfers_sto_orders_id__sto_orders FOREIGN KEY (sto_orders_id) REFERENCES sto.orders (id);
ALTER TABLE bridge.bnk_transfers ADD CONSTRAINT x_bridge_bnk_transfers_mov_payments_id__mov_payments FOREIGN KEY (mov_payments_id) REFERENCES mov.payments (id);
ALTER TABLE bridge.bnk_transfers ADD CONSTRAINT x_bridge_bnk_transfers_gam_purchases_number__gam_purchases FOREIGN KEY (gam_purchases_number) REFERENCES gam.purchases (number);
ALTER TABLE bridge.bnk_transfers ADD CONSTRAINT x_bridge_bnk_transfers_spt_ticket_orders_id__spt_ticket_orders FOREIGN KEY (spt_ticket_orders_id) REFERENCES spt.ticket_orders (id);
ALTER TABLE bridge.bnk_transfers ADD CONSTRAINT bnk_transfers_one_check CHECK (num_nonnulls(sto_orders_id, mov_payments_id, gam_purchases_number, spt_ticket_orders_id) = 1);
CREATE INDEX xi_bridge_bnk_transfers_sto_orders_id ON bridge.bnk_transfers (sto_orders_id) WHERE sto_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_bnk_transfers_mov_payments_id ON bridge.bnk_transfers (mov_payments_id) WHERE mov_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_bnk_transfers_gam_purchases_number ON bridge.bnk_transfers (gam_purchases_number) WHERE gam_purchases_number IS NOT NULL;
CREATE INDEX xi_bridge_bnk_transfers_spt_ticket_orders_id ON bridge.bnk_transfers (spt_ticket_orders_id) WHERE spt_ticket_orders_id IS NOT NULL;

-- bridge.net_cdn_trace — net.cdn_trace.object: 2 целей
CREATE TABLE bridge.net_cdn_trace (
    id bigint NOT NULL,
    mov_movies_id integer,
    mov_original_episodes_original_id integer,
    mov_original_episodes_episode_no smallint
);
COMMENT ON TABLE bridge.net_cdn_trace IS 'Мост net.cdn_trace.object: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.net_cdn_trace.id IS 'Ключ строки net.cdn_trace';
COMMENT ON COLUMN bridge.net_cdn_trace.mov_movies_id IS 'mov.movies.id: ключ внутри текста с префиксом';
COMMENT ON COLUMN bridge.net_cdn_trace.mov_original_episodes_original_id IS 'mov.original_episodes.original_id: составной ключ внутри текста';
COMMENT ON COLUMN bridge.net_cdn_trace.mov_original_episodes_episode_no IS 'mov.original_episodes.episode_no: составной ключ внутри текста';
-- net.cdn_trace.object>mov.movies · fk_input · key_rule strip:m
SELECT meta.bridge_arc('net.cdn_trace.object>mov.movies',
  $q$SELECT count(*) FROM net.cdn_trace s WHERE s.object IS NOT NULL AND left(s.object, 1) = 'm' AND length(s.object) > 1$q$,
  $q$INSERT INTO bridge.net_cdn_trace (id, mov_movies_id) SELECT s.id, t.id FROM net.cdn_trace s JOIN mov.movies t ON t.id = CASE WHEN left(s.object, 1) = 'm' AND substr(s.object, 2) ~ '^[0-9]{1,18}$' THEN substr(s.object, 2)::bigint END WHERE s.object IS NOT NULL AND left(s.object, 1) = 'm' AND length(s.object) > 1$q$,
  $q$SELECT s.object::text FROM net.cdn_trace s WHERE s.object IS NOT NULL AND left(s.object, 1) = 'm' AND length(s.object) > 1 AND NOT EXISTS (SELECT 1 FROM bridge.net_cdn_trace x WHERE x.id = s.id AND x.mov_movies_id IS NOT NULL)$q$);
-- net.cdn_trace.object>mov.original_episodes · fk_input · key_rule re:^o([0-9]{1,9})e([0-9]{1,9})$
SELECT meta.bridge_arc('net.cdn_trace.object>mov.original_episodes',
  $q$SELECT count(*) FROM net.cdn_trace s WHERE s.object IS NOT NULL AND s.object ~ '^o([0-9]{1,9})e([0-9]{1,9})$'$q$,
  $q$INSERT INTO bridge.net_cdn_trace (id, mov_original_episodes_original_id, mov_original_episodes_episode_no) SELECT s.id, t.original_id, t.episode_no FROM net.cdn_trace s JOIN mov.original_episodes t ON t.original_id = (regexp_match(s.object, '^o([0-9]{1,9})e([0-9]{1,9})$'))[1]::bigint AND t.episode_no = (regexp_match(s.object, '^o([0-9]{1,9})e([0-9]{1,9})$'))[2]::bigint WHERE s.object IS NOT NULL AND s.object ~ '^o([0-9]{1,9})e([0-9]{1,9})$'$q$,
  $q$SELECT s.object::text FROM net.cdn_trace s WHERE s.object IS NOT NULL AND s.object ~ '^o([0-9]{1,9})e([0-9]{1,9})$' AND NOT EXISTS (SELECT 1 FROM bridge.net_cdn_trace x WHERE x.id = s.id AND x.mov_original_episodes_original_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('net_cdn_trace', 'net.cdn_trace.object', $q$SELECT count(*), count(*) FILTER (WHERE (s.object IS NOT NULL AND left(s.object, 1) = 'm' AND length(s.object) > 1) IS NOT TRUE AND (s.object IS NOT NULL AND s.object ~ '^o([0-9]{1,9})e([0-9]{1,9})$') IS NOT TRUE) FROM net.cdn_trace s WHERE s.object IS NOT NULL$q$);
ALTER TABLE bridge.net_cdn_trace ADD CONSTRAINT net_cdn_trace_pkey PRIMARY KEY (id);
ALTER TABLE bridge.net_cdn_trace ADD CONSTRAINT x_bridge_net_cdn_trace__net_cdn_trace FOREIGN KEY (id) REFERENCES net.cdn_trace (id);
ALTER TABLE bridge.net_cdn_trace ADD CONSTRAINT x_bridge_net_cdn_trace_mov_movies_id__mov_movies FOREIGN KEY (mov_movies_id) REFERENCES mov.movies (id);
ALTER TABLE bridge.net_cdn_trace ADD CONSTRAINT x_bridge_net_cdn_trace_mov_original_episodes_original_eeb957ed FOREIGN KEY (mov_original_episodes_original_id, mov_original_episodes_episode_no) REFERENCES mov.original_episodes (original_id, episode_no);
ALTER TABLE bridge.net_cdn_trace ADD CONSTRAINT net_cdn_trace_one_check CHECK (num_nonnulls(mov_movies_id, mov_original_episodes_original_id) = 1);
ALTER TABLE bridge.net_cdn_trace ADD CONSTRAINT net_cdn_trace_mov_original_episodes_original_id_check CHECK ((mov_original_episodes_original_id IS NULL) = (mov_original_episodes_episode_no IS NULL));
CREATE INDEX xi_bridge_net_cdn_trace_mov_movies_id ON bridge.net_cdn_trace (mov_movies_id) WHERE mov_movies_id IS NOT NULL;
CREATE INDEX xi_bridge_net_cdn_trace_mov_original_episodes_original_a93b73d7 ON bridge.net_cdn_trace (mov_original_episodes_original_id, mov_original_episodes_episode_no) WHERE mov_original_episodes_original_id IS NOT NULL;

-- bridge.net_http_requests — net.http_requests.ref: 7 целей
CREATE TABLE bridge.net_http_requests (
    id bigint NOT NULL,
    mov_views_id integer,
    sto_orders_id integer,
    bnk_logins_id bigint,
    sto_products_id integer,
    sto_categories_id integer,
    mov_movies_id integer,
    mov_originals_id integer
);
COMMENT ON TABLE bridge.net_http_requests IS 'Мост net.http_requests.ref: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.net_http_requests.id IS 'Ключ строки net.http_requests';
COMMENT ON COLUMN bridge.net_http_requests.mov_views_id IS 'mov.views.id: просмотр Movie; bigint, тот же момент, что у соседа';
COMMENT ON COLUMN bridge.net_http_requests.sto_orders_id IS 'sto.orders.id: заказ «Кременъ»; bigint, тот же момент, что у соседа';
COMMENT ON COLUMN bridge.net_http_requests.bnk_logins_id IS 'bnk.logins.id: вход «Драупнира»; bigint, тот же момент, что у соседа';
COMMENT ON COLUMN bridge.net_http_requests.sto_products_id IS 'sto.products.id: товар «Кременъ»; bigint, тот же момент, что у соседа';
COMMENT ON COLUMN bridge.net_http_requests.sto_categories_id IS 'sto.categories.id: категория (таблица не во входах — из products.category_id); bigint, тот же момент, что у соседа';
COMMENT ON COLUMN bridge.net_http_requests.mov_movies_id IS 'mov.movies.id: фильм (movies не во входах — из views.movie_id); bigint, тот же момент, что у соседа';
COMMENT ON COLUMN bridge.net_http_requests.mov_originals_id IS 'mov.originals.id: свой проект (originals не во входах — из original_episodes); bigint, тот же момент, что у соседа';
-- net.http_requests.ref>mov.views · fk_input · when route_id>routes.ref_kind=view
SELECT meta.bridge_arc('net.http_requests.ref>mov.views',
  $q$SELECT count(*) FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'view' AND s.ref IS NOT NULL$q$,
  $q$INSERT INTO bridge.net_http_requests (id, mov_views_id) SELECT s.id, t.id FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id JOIN mov.views t ON t.id = s.ref WHERE v1.ref_kind = 'view' AND s.ref IS NOT NULL$q$,
  $q$SELECT s.ref::text FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'view' AND s.ref IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.net_http_requests x WHERE x.id = s.id AND x.mov_views_id IS NOT NULL)$q$);
-- net.http_requests.ref>sto.orders · fk_input · when route_id>routes.ref_kind=order
SELECT meta.bridge_arc('net.http_requests.ref>sto.orders',
  $q$SELECT count(*) FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'order' AND s.ref IS NOT NULL$q$,
  $q$INSERT INTO bridge.net_http_requests (id, sto_orders_id) SELECT s.id, t.id FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id JOIN sto.orders t ON t.id = s.ref WHERE v1.ref_kind = 'order' AND s.ref IS NOT NULL$q$,
  $q$SELECT s.ref::text FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'order' AND s.ref IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.net_http_requests x WHERE x.id = s.id AND x.sto_orders_id IS NOT NULL)$q$);
-- net.http_requests.ref>bnk.logins · fk_input · when route_id>routes.ref_kind=login
SELECT meta.bridge_arc('net.http_requests.ref>bnk.logins',
  $q$SELECT count(*) FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'login' AND s.ref IS NOT NULL$q$,
  $q$INSERT INTO bridge.net_http_requests (id, bnk_logins_id) SELECT s.id, t.id FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id JOIN bnk.logins t ON t.id = s.ref WHERE v1.ref_kind = 'login' AND s.ref IS NOT NULL$q$,
  $q$SELECT s.ref::text FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'login' AND s.ref IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.net_http_requests x WHERE x.id = s.id AND x.bnk_logins_id IS NOT NULL)$q$);
-- net.http_requests.ref>sto.products · fk_input · when route_id>routes.ref_kind=product
SELECT meta.bridge_arc('net.http_requests.ref>sto.products',
  $q$SELECT count(*) FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'product' AND s.ref IS NOT NULL$q$,
  $q$INSERT INTO bridge.net_http_requests (id, sto_products_id) SELECT s.id, t.id FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id JOIN sto.products t ON t.id = s.ref WHERE v1.ref_kind = 'product' AND s.ref IS NOT NULL$q$,
  $q$SELECT s.ref::text FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'product' AND s.ref IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.net_http_requests x WHERE x.id = s.id AND x.sto_products_id IS NOT NULL)$q$);
-- net.http_requests.ref>sto.categories · fk_input · when route_id>routes.ref_kind=category
SELECT meta.bridge_arc('net.http_requests.ref>sto.categories',
  $q$SELECT count(*) FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'category' AND s.ref IS NOT NULL$q$,
  $q$INSERT INTO bridge.net_http_requests (id, sto_categories_id) SELECT s.id, t.id FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id JOIN sto.categories t ON t.id = s.ref WHERE v1.ref_kind = 'category' AND s.ref IS NOT NULL$q$,
  $q$SELECT s.ref::text FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'category' AND s.ref IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.net_http_requests x WHERE x.id = s.id AND x.sto_categories_id IS NOT NULL)$q$);
-- net.http_requests.ref>mov.movies · fk_input · when route_id>routes.ref_kind=title
SELECT meta.bridge_arc('net.http_requests.ref>mov.movies',
  $q$SELECT count(*) FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'title' AND s.ref IS NOT NULL$q$,
  $q$INSERT INTO bridge.net_http_requests (id, mov_movies_id) SELECT s.id, t.id FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id JOIN mov.movies t ON t.id = s.ref WHERE v1.ref_kind = 'title' AND s.ref IS NOT NULL$q$,
  $q$SELECT s.ref::text FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'title' AND s.ref IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.net_http_requests x WHERE x.id = s.id AND x.mov_movies_id IS NOT NULL)$q$);
-- net.http_requests.ref>mov.originals · fk_input · when route_id>routes.ref_kind=original
SELECT meta.bridge_arc('net.http_requests.ref>mov.originals',
  $q$SELECT count(*) FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'original' AND s.ref IS NOT NULL$q$,
  $q$INSERT INTO bridge.net_http_requests (id, mov_originals_id) SELECT s.id, t.id FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id JOIN mov.originals t ON t.id = s.ref WHERE v1.ref_kind = 'original' AND s.ref IS NOT NULL$q$,
  $q$SELECT s.ref::text FROM net.http_requests s JOIN net.routes v1 ON v1.id = s.route_id WHERE v1.ref_kind = 'original' AND s.ref IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.net_http_requests x WHERE x.id = s.id AND x.mov_originals_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('net_http_requests', 'net.http_requests.ref', $q$SELECT count(*), count(*) FILTER (WHERE (EXISTS (SELECT 1 FROM net.routes v1 WHERE v1.id = s.route_id AND v1.ref_kind = 'view' AND s.ref IS NOT NULL)) IS NOT TRUE AND (EXISTS (SELECT 1 FROM net.routes v1 WHERE v1.id = s.route_id AND v1.ref_kind = 'order' AND s.ref IS NOT NULL)) IS NOT TRUE AND (EXISTS (SELECT 1 FROM net.routes v1 WHERE v1.id = s.route_id AND v1.ref_kind = 'login' AND s.ref IS NOT NULL)) IS NOT TRUE AND (EXISTS (SELECT 1 FROM net.routes v1 WHERE v1.id = s.route_id AND v1.ref_kind = 'product' AND s.ref IS NOT NULL)) IS NOT TRUE AND (EXISTS (SELECT 1 FROM net.routes v1 WHERE v1.id = s.route_id AND v1.ref_kind = 'category' AND s.ref IS NOT NULL)) IS NOT TRUE AND (EXISTS (SELECT 1 FROM net.routes v1 WHERE v1.id = s.route_id AND v1.ref_kind = 'title' AND s.ref IS NOT NULL)) IS NOT TRUE AND (EXISTS (SELECT 1 FROM net.routes v1 WHERE v1.id = s.route_id AND v1.ref_kind = 'original' AND s.ref IS NOT NULL)) IS NOT TRUE) FROM net.http_requests s WHERE s.ref IS NOT NULL$q$);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT net_http_requests_pkey PRIMARY KEY (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT x_bridge_net_http_requests__net_http_requests FOREIGN KEY (id) REFERENCES net.http_requests (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT x_bridge_net_http_requests_mov_views_id__mov_views FOREIGN KEY (mov_views_id) REFERENCES mov.views (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT x_bridge_net_http_requests_sto_orders_id__sto_orders FOREIGN KEY (sto_orders_id) REFERENCES sto.orders (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT x_bridge_net_http_requests_bnk_logins_id__bnk_logins FOREIGN KEY (bnk_logins_id) REFERENCES bnk.logins (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT x_bridge_net_http_requests_sto_products_id__sto_products FOREIGN KEY (sto_products_id) REFERENCES sto.products (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT x_bridge_net_http_requests_sto_categories_id__sto_categories FOREIGN KEY (sto_categories_id) REFERENCES sto.categories (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT x_bridge_net_http_requests_mov_movies_id__mov_movies FOREIGN KEY (mov_movies_id) REFERENCES mov.movies (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT x_bridge_net_http_requests_mov_originals_id__mov_originals FOREIGN KEY (mov_originals_id) REFERENCES mov.originals (id);
ALTER TABLE bridge.net_http_requests ADD CONSTRAINT net_http_requests_one_check CHECK (num_nonnulls(mov_views_id, sto_orders_id, bnk_logins_id, sto_products_id, sto_categories_id, mov_movies_id, mov_originals_id) = 1);
CREATE INDEX xi_bridge_net_http_requests_mov_views_id ON bridge.net_http_requests (mov_views_id) WHERE mov_views_id IS NOT NULL;
CREATE INDEX xi_bridge_net_http_requests_sto_orders_id ON bridge.net_http_requests (sto_orders_id) WHERE sto_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_net_http_requests_bnk_logins_id ON bridge.net_http_requests (bnk_logins_id) WHERE bnk_logins_id IS NOT NULL;
CREATE INDEX xi_bridge_net_http_requests_sto_products_id ON bridge.net_http_requests (sto_products_id) WHERE sto_products_id IS NOT NULL;
CREATE INDEX xi_bridge_net_http_requests_sto_categories_id ON bridge.net_http_requests (sto_categories_id) WHERE sto_categories_id IS NOT NULL;
CREATE INDEX xi_bridge_net_http_requests_mov_movies_id ON bridge.net_http_requests (mov_movies_id) WHERE mov_movies_id IS NOT NULL;
CREATE INDEX xi_bridge_net_http_requests_mov_originals_id ON bridge.net_http_requests (mov_originals_id) WHERE mov_originals_id IS NOT NULL;

-- bridge.sup_inbound_events — sup.inbound_events.source_key: 29 целей
CREATE TABLE bridge.sup_inbound_events (
    id bigint NOT NULL,
    sto_orders_id integer,
    sto_returns_id integer,
    auc_registrations_id integer,
    auc_invoices_number text,
    auc_payments_id integer,
    auc_settlements_id integer,
    auc_notifications_id bigint,
    mov_payments_id integer,
    mov_subscriptions_id integer,
    gam_incidents_id integer,
    gam_reports_id bigint,
    gam_sanctions_id bigint,
    gam_purchases_number text,
    spt_ticket_orders_id bigint,
    spt_schedule_changes_id integer,
    spt_entries_id bigint,
    bnk_card_operations_id bigint,
    bnk_cards_id bigint,
    bnk_fraud_checks_id bigint,
    bnk_logins_id bigint,
    crp_kyc_checks_id bigint,
    crp_p2p_orders_id bigint,
    crp_withdrawals_id bigint,
    crp_deposits_id bigint,
    crp_fiat_transfers_id bigint,
    crp_aml_alerts_id bigint,
    net_incidents_id integer,
    net_http_requests_id bigint,
    air_bookings_book_ref text
);
COMMENT ON TABLE bridge.sup_inbound_events IS 'Мост sup.inbound_events.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.sup_inbound_events.id IS 'Ключ строки sup.inbound_events';
COMMENT ON COLUMN bridge.sup_inbound_events.sto_orders_id IS 'sto.orders.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.sto_returns_id IS 'sto.returns.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.auc_registrations_id IS 'auc.registrations.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.auc_invoices_number IS 'auc.invoices.number: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.auc_payments_id IS 'auc.payments.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.auc_settlements_id IS 'auc.settlements.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.auc_notifications_id IS 'auc.notifications.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.mov_payments_id IS 'mov.payments.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.mov_subscriptions_id IS 'mov.subscriptions.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.gam_incidents_id IS 'gam.incidents.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.gam_reports_id IS 'gam.reports.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.gam_sanctions_id IS 'gam.sanctions.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.gam_purchases_number IS 'gam.purchases.number: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.spt_ticket_orders_id IS 'spt.ticket_orders.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.spt_schedule_changes_id IS 'spt.schedule_changes.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.spt_entries_id IS 'spt.entries.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.bnk_card_operations_id IS 'bnk.card_operations.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.bnk_cards_id IS 'bnk.cards.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.bnk_fraud_checks_id IS 'bnk.fraud_checks.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.bnk_logins_id IS 'bnk.logins.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.crp_kyc_checks_id IS 'crp.kyc_checks.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.crp_p2p_orders_id IS 'crp.p2p_orders.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.crp_withdrawals_id IS 'crp.withdrawals.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.crp_deposits_id IS 'crp.deposits.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.crp_fiat_transfers_id IS 'crp.fiat_transfers.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.crp_aml_alerts_id IS 'crp.aml_alerts.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.net_incidents_id IS 'net.incidents.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.net_http_requests_id IS 'net.http_requests.id: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
COMMENT ON COLUMN bridge.sup_inbound_events.air_bookings_book_ref IS 'air.bookings.book_ref: та же тройка (набор, таблица, ключ), что у ticket_refs: событие соседа, принятое центром';
-- sup.inbound_events.source_key>sto.orders · fk_input · when dataset=sto-data-v1 source_table=orders
SELECT meta.bridge_arc('sup.inbound_events.source_key>sto.orders',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, sto_orders_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN sto.orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.sto_orders_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>sto.returns · fk_input · when dataset=sto-data-v1 source_table=returns
SELECT meta.bridge_arc('sup.inbound_events.source_key>sto.returns',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, sto_returns_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN sto.returns t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.sto_returns_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>auc.registrations · fk_input · when dataset=auc-data-v1 source_table=registrations
SELECT meta.bridge_arc('sup.inbound_events.source_key>auc.registrations',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, auc_registrations_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN auc.registrations t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.auc_registrations_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>auc.invoices · fk_input · when dataset=auc-data-v1 source_table=invoices
SELECT meta.bridge_arc('sup.inbound_events.source_key>auc.invoices',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, auc_invoices_number) SELECT s.id, t.number FROM sup.inbound_events s JOIN auc.invoices t ON t.number = s.source_key WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.auc_invoices_number IS NOT NULL)$q$);
-- sup.inbound_events.source_key>auc.payments · fk_input · when dataset=auc-data-v1 source_table=payments
SELECT meta.bridge_arc('sup.inbound_events.source_key>auc.payments',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, auc_payments_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN auc.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.auc_payments_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>auc.settlements · fk_input · when dataset=auc-data-v1 source_table=settlements
SELECT meta.bridge_arc('sup.inbound_events.source_key>auc.settlements',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, auc_settlements_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN auc.settlements t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.auc_settlements_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>auc.notifications · fk_input · when dataset=auc-data-v1 source_table=notifications
SELECT meta.bridge_arc('sup.inbound_events.source_key>auc.notifications',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, auc_notifications_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN auc.notifications t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.auc_notifications_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>mov.payments · fk_input · when dataset=mov-data-v1 source_table=payments
SELECT meta.bridge_arc('sup.inbound_events.source_key>mov.payments',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, mov_payments_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN mov.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.mov_payments_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>mov.subscriptions · fk_input · when dataset=mov-data-v1 source_table=subscriptions
SELECT meta.bridge_arc('sup.inbound_events.source_key>mov.subscriptions',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, mov_subscriptions_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN mov.subscriptions t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.mov_subscriptions_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>gam.incidents · fk_input · when dataset=gam-data-v1 source_table=incidents
SELECT meta.bridge_arc('sup.inbound_events.source_key>gam.incidents',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, gam_incidents_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN gam.incidents t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.gam_incidents_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>gam.reports · fk_input · when dataset=gam-data-v1 source_table=reports
SELECT meta.bridge_arc('sup.inbound_events.source_key>gam.reports',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, gam_reports_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN gam.reports t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.gam_reports_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>gam.sanctions · fk_input · when dataset=gam-data-v1 source_table=sanctions
SELECT meta.bridge_arc('sup.inbound_events.source_key>gam.sanctions',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, gam_sanctions_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN gam.sanctions t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.gam_sanctions_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>gam.purchases · fk_input · when dataset=gam-data-v1 source_table=purchases
SELECT meta.bridge_arc('sup.inbound_events.source_key>gam.purchases',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, gam_purchases_number) SELECT s.id, t.number FROM sup.inbound_events s JOIN gam.purchases t ON t.number = s.source_key WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.gam_purchases_number IS NOT NULL)$q$);
-- sup.inbound_events.source_key>spt.ticket_orders · fk_input · when dataset=spt-data-v1 source_table=ticket_orders
SELECT meta.bridge_arc('sup.inbound_events.source_key>spt.ticket_orders',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, spt_ticket_orders_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN spt.ticket_orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.spt_ticket_orders_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>spt.schedule_changes · fk_input · when dataset=spt-data-v1 source_table=schedule_changes
SELECT meta.bridge_arc('sup.inbound_events.source_key>spt.schedule_changes',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, spt_schedule_changes_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN spt.schedule_changes t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.spt_schedule_changes_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>spt.entries · fk_input · when dataset=spt-data-v1 source_table=entries
SELECT meta.bridge_arc('sup.inbound_events.source_key>spt.entries',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, spt_entries_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN spt.entries t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.spt_entries_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>bnk.card_operations · fk_input · when dataset=bnk-data-v1 source_table=card_operations
SELECT meta.bridge_arc('sup.inbound_events.source_key>bnk.card_operations',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, bnk_card_operations_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN bnk.card_operations t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.bnk_card_operations_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>bnk.cards · fk_input · when dataset=bnk-data-v1 source_table=cards
SELECT meta.bridge_arc('sup.inbound_events.source_key>bnk.cards',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, bnk_cards_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN bnk.cards t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.bnk_cards_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>bnk.fraud_checks · fk_input · when dataset=bnk-data-v1 source_table=fraud_checks
SELECT meta.bridge_arc('sup.inbound_events.source_key>bnk.fraud_checks',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, bnk_fraud_checks_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN bnk.fraud_checks t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.bnk_fraud_checks_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>bnk.logins · fk_input · when dataset=bnk-data-v1 source_table=logins
SELECT meta.bridge_arc('sup.inbound_events.source_key>bnk.logins',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, bnk_logins_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN bnk.logins t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.bnk_logins_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>crp.kyc_checks · fk_input · when dataset=crp-data-v1 source_table=kyc_checks
SELECT meta.bridge_arc('sup.inbound_events.source_key>crp.kyc_checks',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, crp_kyc_checks_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN crp.kyc_checks t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.crp_kyc_checks_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>crp.p2p_orders · fk_input · when dataset=crp-data-v1 source_table=p2p_orders
SELECT meta.bridge_arc('sup.inbound_events.source_key>crp.p2p_orders',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, crp_p2p_orders_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN crp.p2p_orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.crp_p2p_orders_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>crp.withdrawals · fk_input · when dataset=crp-data-v1 source_table=withdrawals
SELECT meta.bridge_arc('sup.inbound_events.source_key>crp.withdrawals',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, crp_withdrawals_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN crp.withdrawals t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.crp_withdrawals_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>crp.deposits · fk_input · when dataset=crp-data-v1 source_table=deposits
SELECT meta.bridge_arc('sup.inbound_events.source_key>crp.deposits',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, crp_deposits_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN crp.deposits t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.crp_deposits_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>crp.fiat_transfers · fk_input · when dataset=crp-data-v1 source_table=fiat_transfers
SELECT meta.bridge_arc('sup.inbound_events.source_key>crp.fiat_transfers',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, crp_fiat_transfers_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN crp.fiat_transfers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.crp_fiat_transfers_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>crp.aml_alerts · fk_input · when dataset=crp-data-v1 source_table=aml_alerts
SELECT meta.bridge_arc('sup.inbound_events.source_key>crp.aml_alerts',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, crp_aml_alerts_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN crp.aml_alerts t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.crp_aml_alerts_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>net.incidents · fk_input · when dataset=net-data-v1 source_table=incidents
SELECT meta.bridge_arc('sup.inbound_events.source_key>net.incidents',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, net_incidents_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN net.incidents t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.net_incidents_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>net.http_requests · fk_input · when dataset=net-data-v1 source_table=http_requests
SELECT meta.bridge_arc('sup.inbound_events.source_key>net.http_requests',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, net_http_requests_id) SELECT s.id, t.id FROM sup.inbound_events s JOIN net.http_requests t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.net_http_requests_id IS NOT NULL)$q$);
-- sup.inbound_events.source_key>air.bookings · fk_input · when dataset=air-data-v1 source_table=bookings
SELECT meta.bridge_arc('sup.inbound_events.source_key>air.bookings',
  $q$SELECT count(*) FROM sup.inbound_events s WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_inbound_events (id, air_bookings_book_ref) SELECT s.id, t.book_ref FROM sup.inbound_events s JOIN air.bookings t ON t.book_ref = s.source_key WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.inbound_events s WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_inbound_events x WHERE x.id = s.id AND x.air_bookings_book_ref IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('sup_inbound_events', 'sup.inbound_events.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM sup.inbound_events s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT sup_inbound_events_pkey PRIMARY KEY (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events__sup_inbound_events FOREIGN KEY (id) REFERENCES sup.inbound_events (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_sto_orders_id__sto_orders FOREIGN KEY (sto_orders_id) REFERENCES sto.orders (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_sto_returns_id__sto_returns FOREIGN KEY (sto_returns_id) REFERENCES sto.returns (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_auc_registrations_id__auc_13b49625 FOREIGN KEY (auc_registrations_id) REFERENCES auc.registrations (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_auc_invoices_number__auc_invoices FOREIGN KEY (auc_invoices_number) REFERENCES auc.invoices (number);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_auc_payments_id__auc_payments FOREIGN KEY (auc_payments_id) REFERENCES auc.payments (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_auc_settlements_id__auc_settlements FOREIGN KEY (auc_settlements_id) REFERENCES auc.settlements (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_auc_notifications_id__auc_072ec8b2 FOREIGN KEY (auc_notifications_id) REFERENCES auc.notifications (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_mov_payments_id__mov_payments FOREIGN KEY (mov_payments_id) REFERENCES mov.payments (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_mov_subscriptions_id__mov_ef547de6 FOREIGN KEY (mov_subscriptions_id) REFERENCES mov.subscriptions (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_gam_incidents_id__gam_incidents FOREIGN KEY (gam_incidents_id) REFERENCES gam.incidents (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_gam_reports_id__gam_reports FOREIGN KEY (gam_reports_id) REFERENCES gam.reports (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_gam_sanctions_id__gam_sanctions FOREIGN KEY (gam_sanctions_id) REFERENCES gam.sanctions (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_gam_purchases_number__gam_purchases FOREIGN KEY (gam_purchases_number) REFERENCES gam.purchases (number);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_spt_ticket_orders_id__spt_31598414 FOREIGN KEY (spt_ticket_orders_id) REFERENCES spt.ticket_orders (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_spt_schedule_changes_id__s_14c246fe FOREIGN KEY (spt_schedule_changes_id) REFERENCES spt.schedule_changes (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_spt_entries_id__spt_entries FOREIGN KEY (spt_entries_id) REFERENCES spt.entries (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_bnk_card_operations_id__bn_082233bc FOREIGN KEY (bnk_card_operations_id) REFERENCES bnk.card_operations (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_bnk_cards_id__bnk_cards FOREIGN KEY (bnk_cards_id) REFERENCES bnk.cards (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_bnk_fraud_checks_id__bnk_f_a4dc9678 FOREIGN KEY (bnk_fraud_checks_id) REFERENCES bnk.fraud_checks (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_bnk_logins_id__bnk_logins FOREIGN KEY (bnk_logins_id) REFERENCES bnk.logins (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_crp_kyc_checks_id__crp_kyc_checks FOREIGN KEY (crp_kyc_checks_id) REFERENCES crp.kyc_checks (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_crp_p2p_orders_id__crp_p2p_orders FOREIGN KEY (crp_p2p_orders_id) REFERENCES crp.p2p_orders (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_crp_withdrawals_id__crp_withdrawals FOREIGN KEY (crp_withdrawals_id) REFERENCES crp.withdrawals (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_crp_deposits_id__crp_deposits FOREIGN KEY (crp_deposits_id) REFERENCES crp.deposits (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_crp_fiat_transfers_id__crp_06373c7c FOREIGN KEY (crp_fiat_transfers_id) REFERENCES crp.fiat_transfers (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_crp_aml_alerts_id__crp_aml_alerts FOREIGN KEY (crp_aml_alerts_id) REFERENCES crp.aml_alerts (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_net_incidents_id__net_incidents FOREIGN KEY (net_incidents_id) REFERENCES net.incidents (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_net_http_requests_id__net_f0d8383a FOREIGN KEY (net_http_requests_id) REFERENCES net.http_requests (id);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT x_bridge_sup_inbound_events_air_bookings_book_ref__air_bookings FOREIGN KEY (air_bookings_book_ref) REFERENCES air.bookings (book_ref);
ALTER TABLE bridge.sup_inbound_events ADD CONSTRAINT sup_inbound_events_one_check CHECK (num_nonnulls(sto_orders_id, sto_returns_id, auc_registrations_id, auc_invoices_number, auc_payments_id, auc_settlements_id, auc_notifications_id, mov_payments_id, mov_subscriptions_id, gam_incidents_id, gam_reports_id, gam_sanctions_id, gam_purchases_number, spt_ticket_orders_id, spt_schedule_changes_id, spt_entries_id, bnk_card_operations_id, bnk_cards_id, bnk_fraud_checks_id, bnk_logins_id, crp_kyc_checks_id, crp_p2p_orders_id, crp_withdrawals_id, crp_deposits_id, crp_fiat_transfers_id, crp_aml_alerts_id, net_incidents_id, net_http_requests_id, air_bookings_book_ref) = 1);
CREATE INDEX xi_bridge_sup_inbound_events_sto_orders_id ON bridge.sup_inbound_events (sto_orders_id) WHERE sto_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_sto_returns_id ON bridge.sup_inbound_events (sto_returns_id) WHERE sto_returns_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_auc_registrations_id ON bridge.sup_inbound_events (auc_registrations_id) WHERE auc_registrations_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_auc_invoices_number ON bridge.sup_inbound_events (auc_invoices_number) WHERE auc_invoices_number IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_auc_payments_id ON bridge.sup_inbound_events (auc_payments_id) WHERE auc_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_auc_settlements_id ON bridge.sup_inbound_events (auc_settlements_id) WHERE auc_settlements_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_auc_notifications_id ON bridge.sup_inbound_events (auc_notifications_id) WHERE auc_notifications_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_mov_payments_id ON bridge.sup_inbound_events (mov_payments_id) WHERE mov_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_mov_subscriptions_id ON bridge.sup_inbound_events (mov_subscriptions_id) WHERE mov_subscriptions_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_gam_incidents_id ON bridge.sup_inbound_events (gam_incidents_id) WHERE gam_incidents_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_gam_reports_id ON bridge.sup_inbound_events (gam_reports_id) WHERE gam_reports_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_gam_sanctions_id ON bridge.sup_inbound_events (gam_sanctions_id) WHERE gam_sanctions_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_gam_purchases_number ON bridge.sup_inbound_events (gam_purchases_number) WHERE gam_purchases_number IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_spt_ticket_orders_id ON bridge.sup_inbound_events (spt_ticket_orders_id) WHERE spt_ticket_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_spt_schedule_changes_id ON bridge.sup_inbound_events (spt_schedule_changes_id) WHERE spt_schedule_changes_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_spt_entries_id ON bridge.sup_inbound_events (spt_entries_id) WHERE spt_entries_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_bnk_card_operations_id ON bridge.sup_inbound_events (bnk_card_operations_id) WHERE bnk_card_operations_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_bnk_cards_id ON bridge.sup_inbound_events (bnk_cards_id) WHERE bnk_cards_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_bnk_fraud_checks_id ON bridge.sup_inbound_events (bnk_fraud_checks_id) WHERE bnk_fraud_checks_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_bnk_logins_id ON bridge.sup_inbound_events (bnk_logins_id) WHERE bnk_logins_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_crp_kyc_checks_id ON bridge.sup_inbound_events (crp_kyc_checks_id) WHERE crp_kyc_checks_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_crp_p2p_orders_id ON bridge.sup_inbound_events (crp_p2p_orders_id) WHERE crp_p2p_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_crp_withdrawals_id ON bridge.sup_inbound_events (crp_withdrawals_id) WHERE crp_withdrawals_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_crp_deposits_id ON bridge.sup_inbound_events (crp_deposits_id) WHERE crp_deposits_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_crp_fiat_transfers_id ON bridge.sup_inbound_events (crp_fiat_transfers_id) WHERE crp_fiat_transfers_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_crp_aml_alerts_id ON bridge.sup_inbound_events (crp_aml_alerts_id) WHERE crp_aml_alerts_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_net_incidents_id ON bridge.sup_inbound_events (net_incidents_id) WHERE net_incidents_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_net_http_requests_id ON bridge.sup_inbound_events (net_http_requests_id) WHERE net_http_requests_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_inbound_events_air_bookings_book_ref ON bridge.sup_inbound_events (air_bookings_book_ref) WHERE air_bookings_book_ref IS NOT NULL;

-- bridge.sup_mdm_records — sup.mdm_records.source_key: 8 целей
CREATE TABLE bridge.sup_mdm_records (
    id bigint NOT NULL,
    sto_customers_id integer,
    bnk_clients_id bigint,
    crp_users_id bigint,
    gam_players_id integer,
    auc_clients_id integer,
    spt_fans_id integer,
    mov_users_id integer,
    air_bookings_book_ref text
);
COMMENT ON TABLE bridge.sup_mdm_records IS 'Мост sup.mdm_records.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.sup_mdm_records.id IS 'Ключ строки sup.mdm_records';
COMMENT ON COLUMN bridge.sup_mdm_records.sto_customers_id IS 'sto.customers.id: запись бренда; source_key — text';
COMMENT ON COLUMN bridge.sup_mdm_records.bnk_clients_id IS 'bnk.clients.id: запись бренда; source_key — text';
COMMENT ON COLUMN bridge.sup_mdm_records.crp_users_id IS 'crp.users.id: запись бренда; source_key — text';
COMMENT ON COLUMN bridge.sup_mdm_records.gam_players_id IS 'gam.players.id: запись бренда; source_key — text';
COMMENT ON COLUMN bridge.sup_mdm_records.auc_clients_id IS 'auc.clients.id: запись бренда; source_key — text';
COMMENT ON COLUMN bridge.sup_mdm_records.spt_fans_id IS 'spt.fans.id: запись бренда; source_key — text';
COMMENT ON COLUMN bridge.sup_mdm_records.mov_users_id IS 'mov.users.id: запись бренда; source_key — text';
COMMENT ON COLUMN bridge.sup_mdm_records.air_bookings_book_ref IS 'air.bookings.book_ref: запись бренда; source_key — text (book_ref — пассажир брони «Драупнира»)';
-- sup.mdm_records.source_key>sto.customers · fk_input · when dataset=sto-data-v1 source_table=customers
SELECT meta.bridge_arc('sup.mdm_records.source_key>sto.customers',
  $q$SELECT count(*) FROM sup.mdm_records s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'customers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_mdm_records (id, sto_customers_id) SELECT s.id, t.id FROM sup.mdm_records s JOIN sto.customers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'customers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.mdm_records s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'customers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_mdm_records x WHERE x.id = s.id AND x.sto_customers_id IS NOT NULL)$q$);
-- sup.mdm_records.source_key>bnk.clients · fk_input · when dataset=bnk-data-v1 source_table=clients
SELECT meta.bridge_arc('sup.mdm_records.source_key>bnk.clients',
  $q$SELECT count(*) FROM sup.mdm_records s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'clients' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_mdm_records (id, bnk_clients_id) SELECT s.id, t.id FROM sup.mdm_records s JOIN bnk.clients t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'clients' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.mdm_records s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'clients' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_mdm_records x WHERE x.id = s.id AND x.bnk_clients_id IS NOT NULL)$q$);
-- sup.mdm_records.source_key>crp.users · fk_input · when dataset=crp-data-v1 source_table=users
SELECT meta.bridge_arc('sup.mdm_records.source_key>crp.users',
  $q$SELECT count(*) FROM sup.mdm_records s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'users' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_mdm_records (id, crp_users_id) SELECT s.id, t.id FROM sup.mdm_records s JOIN crp.users t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'users' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.mdm_records s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'users' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_mdm_records x WHERE x.id = s.id AND x.crp_users_id IS NOT NULL)$q$);
-- sup.mdm_records.source_key>gam.players · fk_input · when dataset=gam-data-v1 source_table=players
SELECT meta.bridge_arc('sup.mdm_records.source_key>gam.players',
  $q$SELECT count(*) FROM sup.mdm_records s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'players' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_mdm_records (id, gam_players_id) SELECT s.id, t.id FROM sup.mdm_records s JOIN gam.players t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'players' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.mdm_records s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'players' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_mdm_records x WHERE x.id = s.id AND x.gam_players_id IS NOT NULL)$q$);
-- sup.mdm_records.source_key>auc.clients · fk_input · when dataset=auc-data-v1 source_table=clients
SELECT meta.bridge_arc('sup.mdm_records.source_key>auc.clients',
  $q$SELECT count(*) FROM sup.mdm_records s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'clients' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_mdm_records (id, auc_clients_id) SELECT s.id, t.id FROM sup.mdm_records s JOIN auc.clients t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'clients' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.mdm_records s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'clients' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_mdm_records x WHERE x.id = s.id AND x.auc_clients_id IS NOT NULL)$q$);
-- sup.mdm_records.source_key>spt.fans · fk_input · when dataset=spt-data-v1 source_table=fans
SELECT meta.bridge_arc('sup.mdm_records.source_key>spt.fans',
  $q$SELECT count(*) FROM sup.mdm_records s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'fans' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_mdm_records (id, spt_fans_id) SELECT s.id, t.id FROM sup.mdm_records s JOIN spt.fans t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'fans' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.mdm_records s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'fans' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_mdm_records x WHERE x.id = s.id AND x.spt_fans_id IS NOT NULL)$q$);
-- sup.mdm_records.source_key>mov.users · fk_input · when dataset=mov-data-v1 source_table=users
SELECT meta.bridge_arc('sup.mdm_records.source_key>mov.users',
  $q$SELECT count(*) FROM sup.mdm_records s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'users' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_mdm_records (id, mov_users_id) SELECT s.id, t.id FROM sup.mdm_records s JOIN mov.users t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'users' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.mdm_records s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'users' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_mdm_records x WHERE x.id = s.id AND x.mov_users_id IS NOT NULL)$q$);
-- sup.mdm_records.source_key>air.bookings · fk_input · when dataset=air-data-v1 source_table=bookings
SELECT meta.bridge_arc('sup.mdm_records.source_key>air.bookings',
  $q$SELECT count(*) FROM sup.mdm_records s WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_mdm_records (id, air_bookings_book_ref) SELECT s.id, t.book_ref FROM sup.mdm_records s JOIN air.bookings t ON t.book_ref = s.source_key WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.mdm_records s WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_mdm_records x WHERE x.id = s.id AND x.air_bookings_book_ref IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('sup_mdm_records', 'sup.mdm_records.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'sto-data-v1' AND s.source_table = 'customers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'clients' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'users' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'players' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'clients' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'fans' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'users' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM sup.mdm_records s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT sup_mdm_records_pkey PRIMARY KEY (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records__sup_mdm_records FOREIGN KEY (id) REFERENCES sup.mdm_records (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records_sto_customers_id__sto_customers FOREIGN KEY (sto_customers_id) REFERENCES sto.customers (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records_bnk_clients_id__bnk_clients FOREIGN KEY (bnk_clients_id) REFERENCES bnk.clients (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records_crp_users_id__crp_users FOREIGN KEY (crp_users_id) REFERENCES crp.users (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records_gam_players_id__gam_players FOREIGN KEY (gam_players_id) REFERENCES gam.players (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records_auc_clients_id__auc_clients FOREIGN KEY (auc_clients_id) REFERENCES auc.clients (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records_spt_fans_id__spt_fans FOREIGN KEY (spt_fans_id) REFERENCES spt.fans (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records_mov_users_id__mov_users FOREIGN KEY (mov_users_id) REFERENCES mov.users (id);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT x_bridge_sup_mdm_records_air_bookings_book_ref__air_bookings FOREIGN KEY (air_bookings_book_ref) REFERENCES air.bookings (book_ref);
ALTER TABLE bridge.sup_mdm_records ADD CONSTRAINT sup_mdm_records_one_check CHECK (num_nonnulls(sto_customers_id, bnk_clients_id, crp_users_id, gam_players_id, auc_clients_id, spt_fans_id, mov_users_id, air_bookings_book_ref) = 1);
CREATE INDEX xi_bridge_sup_mdm_records_sto_customers_id ON bridge.sup_mdm_records (sto_customers_id) WHERE sto_customers_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_mdm_records_bnk_clients_id ON bridge.sup_mdm_records (bnk_clients_id) WHERE bnk_clients_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_mdm_records_crp_users_id ON bridge.sup_mdm_records (crp_users_id) WHERE crp_users_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_mdm_records_gam_players_id ON bridge.sup_mdm_records (gam_players_id) WHERE gam_players_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_mdm_records_auc_clients_id ON bridge.sup_mdm_records (auc_clients_id) WHERE auc_clients_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_mdm_records_spt_fans_id ON bridge.sup_mdm_records (spt_fans_id) WHERE spt_fans_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_mdm_records_mov_users_id ON bridge.sup_mdm_records (mov_users_id) WHERE mov_users_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_mdm_records_air_bookings_book_ref ON bridge.sup_mdm_records (air_bookings_book_ref) WHERE air_bookings_book_ref IS NOT NULL;

-- bridge.sup_ticket_refs — sup.ticket_refs.source_key: 29 целей
CREATE TABLE bridge.sup_ticket_refs (
    ticket_id bigint NOT NULL,
    seq smallint NOT NULL,
    sto_orders_id integer,
    sto_returns_id integer,
    auc_registrations_id integer,
    auc_invoices_number text,
    auc_payments_id integer,
    auc_settlements_id integer,
    auc_notifications_id bigint,
    mov_payments_id integer,
    mov_subscriptions_id integer,
    gam_incidents_id integer,
    gam_reports_id bigint,
    gam_sanctions_id bigint,
    gam_purchases_number text,
    spt_ticket_orders_id bigint,
    spt_schedule_changes_id integer,
    spt_entries_id bigint,
    bnk_card_operations_id bigint,
    bnk_cards_id bigint,
    bnk_fraud_checks_id bigint,
    bnk_logins_id bigint,
    crp_kyc_checks_id bigint,
    crp_p2p_orders_id bigint,
    crp_withdrawals_id bigint,
    crp_deposits_id bigint,
    crp_fiat_transfers_id bigint,
    crp_aml_alerts_id bigint,
    net_incidents_id integer,
    net_http_requests_id bigint,
    air_bookings_book_ref text
);
COMMENT ON TABLE bridge.sup_ticket_refs IS 'Мост sup.ticket_refs.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.sup_ticket_refs.ticket_id IS 'Ключ строки sup.ticket_refs';
COMMENT ON COLUMN bridge.sup_ticket_refs.seq IS 'Ключ строки sup.ticket_refs';
COMMENT ON COLUMN bridge.sup_ticket_refs.sto_orders_id IS 'sto.orders.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.sto_returns_id IS 'sto.returns.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.auc_registrations_id IS 'auc.registrations.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.auc_invoices_number IS 'auc.invoices.number: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text); ключ — бизнес-номер number, не id';
COMMENT ON COLUMN bridge.sup_ticket_refs.auc_payments_id IS 'auc.payments.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.auc_settlements_id IS 'auc.settlements.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.auc_notifications_id IS 'auc.notifications.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.mov_payments_id IS 'mov.payments.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.mov_subscriptions_id IS 'mov.subscriptions.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.gam_incidents_id IS 'gam.incidents.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.gam_reports_id IS 'gam.reports.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.gam_sanctions_id IS 'gam.sanctions.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.gam_purchases_number IS 'gam.purchases.number: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text); ключ — бизнес-номер number, не id';
COMMENT ON COLUMN bridge.sup_ticket_refs.spt_ticket_orders_id IS 'spt.ticket_orders.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.spt_schedule_changes_id IS 'spt.schedule_changes.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.spt_entries_id IS 'spt.entries.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.bnk_card_operations_id IS 'bnk.card_operations.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.bnk_cards_id IS 'bnk.cards.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.bnk_fraud_checks_id IS 'bnk.fraud_checks.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.bnk_logins_id IS 'bnk.logins.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.crp_kyc_checks_id IS 'crp.kyc_checks.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.crp_p2p_orders_id IS 'crp.p2p_orders.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.crp_withdrawals_id IS 'crp.withdrawals.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.crp_deposits_id IS 'crp.deposits.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.crp_fiat_transfers_id IS 'crp.fiat_transfers.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.crp_aml_alerts_id IS 'crp.aml_alerts.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.net_incidents_id IS 'net.incidents.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; ticket_refs (так же inbound_events, ticket_truth — та же тройка dataset, source_table, source_key text)';
COMMENT ON COLUMN bridge.sup_ticket_refs.net_http_requests_id IS 'net.http_requests.id: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; заявка «не воспроизводится» (net_edge_error, бренд «Свартальвхейм») — запрос края; в описи 08.12 не было';
COMMENT ON COLUMN bridge.sup_ticket_refs.air_bookings_book_ref IS 'air.bookings.book_ref: номер из текста клиента (found_by = text) может быть с опечаткой — по построению; сорванный рейс (air_flight_disrupted) — бронь по book_ref; дефект 08.12 (source_table = flights) исправлен до выпуска';
-- sup.ticket_refs.source_key>sto.orders · fk_input · when dataset=sto-data-v1 source_table=orders
SELECT meta.bridge_arc('sup.ticket_refs.source_key>sto.orders',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, sto_orders_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN sto.orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.sto_orders_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>sto.returns · fk_input · when dataset=sto-data-v1 source_table=returns
SELECT meta.bridge_arc('sup.ticket_refs.source_key>sto.returns',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, sto_returns_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN sto.returns t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.sto_returns_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>auc.registrations · fk_input · when dataset=auc-data-v1 source_table=registrations
SELECT meta.bridge_arc('sup.ticket_refs.source_key>auc.registrations',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, auc_registrations_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN auc.registrations t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.auc_registrations_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>auc.invoices · fk_input · when dataset=auc-data-v1 source_table=invoices
SELECT meta.bridge_arc('sup.ticket_refs.source_key>auc.invoices',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, auc_invoices_number) SELECT s.ticket_id, s.seq, t.number FROM sup.ticket_refs s JOIN auc.invoices t ON t.number = s.source_key WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.auc_invoices_number IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>auc.payments · fk_input · when dataset=auc-data-v1 source_table=payments
SELECT meta.bridge_arc('sup.ticket_refs.source_key>auc.payments',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, auc_payments_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN auc.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.auc_payments_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>auc.settlements · fk_input · when dataset=auc-data-v1 source_table=settlements
SELECT meta.bridge_arc('sup.ticket_refs.source_key>auc.settlements',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, auc_settlements_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN auc.settlements t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.auc_settlements_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>auc.notifications · fk_input · when dataset=auc-data-v1 source_table=notifications
SELECT meta.bridge_arc('sup.ticket_refs.source_key>auc.notifications',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, auc_notifications_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN auc.notifications t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.auc_notifications_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>mov.payments · fk_input · when dataset=mov-data-v1 source_table=payments
SELECT meta.bridge_arc('sup.ticket_refs.source_key>mov.payments',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, mov_payments_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN mov.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.mov_payments_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>mov.subscriptions · fk_input · when dataset=mov-data-v1 source_table=subscriptions
SELECT meta.bridge_arc('sup.ticket_refs.source_key>mov.subscriptions',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, mov_subscriptions_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN mov.subscriptions t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.mov_subscriptions_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>gam.incidents · fk_input · when dataset=gam-data-v1 source_table=incidents
SELECT meta.bridge_arc('sup.ticket_refs.source_key>gam.incidents',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, gam_incidents_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN gam.incidents t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.gam_incidents_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>gam.reports · fk_input · when dataset=gam-data-v1 source_table=reports
SELECT meta.bridge_arc('sup.ticket_refs.source_key>gam.reports',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, gam_reports_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN gam.reports t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.gam_reports_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>gam.sanctions · fk_input · when dataset=gam-data-v1 source_table=sanctions
SELECT meta.bridge_arc('sup.ticket_refs.source_key>gam.sanctions',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, gam_sanctions_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN gam.sanctions t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.gam_sanctions_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>gam.purchases · fk_input · when dataset=gam-data-v1 source_table=purchases
SELECT meta.bridge_arc('sup.ticket_refs.source_key>gam.purchases',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, gam_purchases_number) SELECT s.ticket_id, s.seq, t.number FROM sup.ticket_refs s JOIN gam.purchases t ON t.number = s.source_key WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.gam_purchases_number IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>spt.ticket_orders · fk_input · when dataset=spt-data-v1 source_table=ticket_orders
SELECT meta.bridge_arc('sup.ticket_refs.source_key>spt.ticket_orders',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, spt_ticket_orders_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN spt.ticket_orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.spt_ticket_orders_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>spt.schedule_changes · fk_input · when dataset=spt-data-v1 source_table=schedule_changes
SELECT meta.bridge_arc('sup.ticket_refs.source_key>spt.schedule_changes',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, spt_schedule_changes_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN spt.schedule_changes t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.spt_schedule_changes_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>spt.entries · fk_input · when dataset=spt-data-v1 source_table=entries
SELECT meta.bridge_arc('sup.ticket_refs.source_key>spt.entries',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, spt_entries_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN spt.entries t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.spt_entries_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>bnk.card_operations · fk_input · when dataset=bnk-data-v1 source_table=card_operations
SELECT meta.bridge_arc('sup.ticket_refs.source_key>bnk.card_operations',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, bnk_card_operations_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN bnk.card_operations t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.bnk_card_operations_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>bnk.cards · fk_input · when dataset=bnk-data-v1 source_table=cards
SELECT meta.bridge_arc('sup.ticket_refs.source_key>bnk.cards',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, bnk_cards_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN bnk.cards t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.bnk_cards_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>bnk.fraud_checks · fk_input · when dataset=bnk-data-v1 source_table=fraud_checks
SELECT meta.bridge_arc('sup.ticket_refs.source_key>bnk.fraud_checks',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, bnk_fraud_checks_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN bnk.fraud_checks t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.bnk_fraud_checks_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>bnk.logins · fk_input · when dataset=bnk-data-v1 source_table=logins
SELECT meta.bridge_arc('sup.ticket_refs.source_key>bnk.logins',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, bnk_logins_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN bnk.logins t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.bnk_logins_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>crp.kyc_checks · fk_input · when dataset=crp-data-v1 source_table=kyc_checks
SELECT meta.bridge_arc('sup.ticket_refs.source_key>crp.kyc_checks',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, crp_kyc_checks_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN crp.kyc_checks t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.crp_kyc_checks_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>crp.p2p_orders · fk_input · when dataset=crp-data-v1 source_table=p2p_orders
SELECT meta.bridge_arc('sup.ticket_refs.source_key>crp.p2p_orders',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, crp_p2p_orders_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN crp.p2p_orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.crp_p2p_orders_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>crp.withdrawals · fk_input · when dataset=crp-data-v1 source_table=withdrawals
SELECT meta.bridge_arc('sup.ticket_refs.source_key>crp.withdrawals',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, crp_withdrawals_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN crp.withdrawals t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.crp_withdrawals_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>crp.deposits · fk_input · when dataset=crp-data-v1 source_table=deposits
SELECT meta.bridge_arc('sup.ticket_refs.source_key>crp.deposits',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, crp_deposits_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN crp.deposits t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.crp_deposits_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>crp.fiat_transfers · fk_input · when dataset=crp-data-v1 source_table=fiat_transfers
SELECT meta.bridge_arc('sup.ticket_refs.source_key>crp.fiat_transfers',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, crp_fiat_transfers_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN crp.fiat_transfers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.crp_fiat_transfers_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>crp.aml_alerts · fk_input · when dataset=crp-data-v1 source_table=aml_alerts
SELECT meta.bridge_arc('sup.ticket_refs.source_key>crp.aml_alerts',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, crp_aml_alerts_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN crp.aml_alerts t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.crp_aml_alerts_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>net.incidents · fk_input · when dataset=net-data-v1 source_table=incidents
SELECT meta.bridge_arc('sup.ticket_refs.source_key>net.incidents',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, net_incidents_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN net.incidents t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.net_incidents_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>net.http_requests · fk_input · when dataset=net-data-v1 source_table=http_requests
SELECT meta.bridge_arc('sup.ticket_refs.source_key>net.http_requests',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, net_http_requests_id) SELECT s.ticket_id, s.seq, t.id FROM sup.ticket_refs s JOIN net.http_requests t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.net_http_requests_id IS NOT NULL)$q$);
-- sup.ticket_refs.source_key>air.bookings · fk_input · when dataset=air-data-v1 source_table=bookings
SELECT meta.bridge_arc('sup.ticket_refs.source_key>air.bookings',
  $q$SELECT count(*) FROM sup.ticket_refs s WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_refs (ticket_id, seq, air_bookings_book_ref) SELECT s.ticket_id, s.seq, t.book_ref FROM sup.ticket_refs s JOIN air.bookings t ON t.book_ref = s.source_key WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_refs s WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_refs x WHERE x.ticket_id = s.ticket_id AND x.seq = s.seq AND x.air_bookings_book_ref IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('sup_ticket_refs', 'sup.ticket_refs.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM sup.ticket_refs s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT sup_ticket_refs_pkey PRIMARY KEY (ticket_id, seq);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs__sup_ticket_refs FOREIGN KEY (ticket_id, seq) REFERENCES sup.ticket_refs (ticket_id, seq);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_sto_orders_id__sto_orders FOREIGN KEY (sto_orders_id) REFERENCES sto.orders (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_sto_returns_id__sto_returns FOREIGN KEY (sto_returns_id) REFERENCES sto.returns (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_auc_registrations_id__auc_reg_d79dd8f8 FOREIGN KEY (auc_registrations_id) REFERENCES auc.registrations (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_auc_invoices_number__auc_invoices FOREIGN KEY (auc_invoices_number) REFERENCES auc.invoices (number);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_auc_payments_id__auc_payments FOREIGN KEY (auc_payments_id) REFERENCES auc.payments (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_auc_settlements_id__auc_settlements FOREIGN KEY (auc_settlements_id) REFERENCES auc.settlements (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_auc_notifications_id__auc_not_16fc5ce3 FOREIGN KEY (auc_notifications_id) REFERENCES auc.notifications (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_mov_payments_id__mov_payments FOREIGN KEY (mov_payments_id) REFERENCES mov.payments (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_mov_subscriptions_id__mov_sub_0f524b66 FOREIGN KEY (mov_subscriptions_id) REFERENCES mov.subscriptions (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_gam_incidents_id__gam_incidents FOREIGN KEY (gam_incidents_id) REFERENCES gam.incidents (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_gam_reports_id__gam_reports FOREIGN KEY (gam_reports_id) REFERENCES gam.reports (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_gam_sanctions_id__gam_sanctions FOREIGN KEY (gam_sanctions_id) REFERENCES gam.sanctions (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_gam_purchases_number__gam_purchases FOREIGN KEY (gam_purchases_number) REFERENCES gam.purchases (number);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_spt_ticket_orders_id__spt_tic_3084358d FOREIGN KEY (spt_ticket_orders_id) REFERENCES spt.ticket_orders (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_spt_schedule_changes_id__spt_46339fc0 FOREIGN KEY (spt_schedule_changes_id) REFERENCES spt.schedule_changes (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_spt_entries_id__spt_entries FOREIGN KEY (spt_entries_id) REFERENCES spt.entries (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_bnk_card_operations_id__bnk_c_9d5c354a FOREIGN KEY (bnk_card_operations_id) REFERENCES bnk.card_operations (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_bnk_cards_id__bnk_cards FOREIGN KEY (bnk_cards_id) REFERENCES bnk.cards (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_bnk_fraud_checks_id__bnk_fraud_checks FOREIGN KEY (bnk_fraud_checks_id) REFERENCES bnk.fraud_checks (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_bnk_logins_id__bnk_logins FOREIGN KEY (bnk_logins_id) REFERENCES bnk.logins (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_crp_kyc_checks_id__crp_kyc_checks FOREIGN KEY (crp_kyc_checks_id) REFERENCES crp.kyc_checks (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_crp_p2p_orders_id__crp_p2p_orders FOREIGN KEY (crp_p2p_orders_id) REFERENCES crp.p2p_orders (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_crp_withdrawals_id__crp_withdrawals FOREIGN KEY (crp_withdrawals_id) REFERENCES crp.withdrawals (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_crp_deposits_id__crp_deposits FOREIGN KEY (crp_deposits_id) REFERENCES crp.deposits (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_crp_fiat_transfers_id__crp_fi_c1ef8a0f FOREIGN KEY (crp_fiat_transfers_id) REFERENCES crp.fiat_transfers (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_crp_aml_alerts_id__crp_aml_alerts FOREIGN KEY (crp_aml_alerts_id) REFERENCES crp.aml_alerts (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_net_incidents_id__net_incidents FOREIGN KEY (net_incidents_id) REFERENCES net.incidents (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_net_http_requests_id__net_htt_f4559604 FOREIGN KEY (net_http_requests_id) REFERENCES net.http_requests (id);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT x_bridge_sup_ticket_refs_air_bookings_book_ref__air_bookings FOREIGN KEY (air_bookings_book_ref) REFERENCES air.bookings (book_ref);
ALTER TABLE bridge.sup_ticket_refs ADD CONSTRAINT sup_ticket_refs_one_check CHECK (num_nonnulls(sto_orders_id, sto_returns_id, auc_registrations_id, auc_invoices_number, auc_payments_id, auc_settlements_id, auc_notifications_id, mov_payments_id, mov_subscriptions_id, gam_incidents_id, gam_reports_id, gam_sanctions_id, gam_purchases_number, spt_ticket_orders_id, spt_schedule_changes_id, spt_entries_id, bnk_card_operations_id, bnk_cards_id, bnk_fraud_checks_id, bnk_logins_id, crp_kyc_checks_id, crp_p2p_orders_id, crp_withdrawals_id, crp_deposits_id, crp_fiat_transfers_id, crp_aml_alerts_id, net_incidents_id, net_http_requests_id, air_bookings_book_ref) = 1);
CREATE INDEX xi_bridge_sup_ticket_refs_sto_orders_id ON bridge.sup_ticket_refs (sto_orders_id) WHERE sto_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_sto_returns_id ON bridge.sup_ticket_refs (sto_returns_id) WHERE sto_returns_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_auc_registrations_id ON bridge.sup_ticket_refs (auc_registrations_id) WHERE auc_registrations_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_auc_invoices_number ON bridge.sup_ticket_refs (auc_invoices_number) WHERE auc_invoices_number IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_auc_payments_id ON bridge.sup_ticket_refs (auc_payments_id) WHERE auc_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_auc_settlements_id ON bridge.sup_ticket_refs (auc_settlements_id) WHERE auc_settlements_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_auc_notifications_id ON bridge.sup_ticket_refs (auc_notifications_id) WHERE auc_notifications_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_mov_payments_id ON bridge.sup_ticket_refs (mov_payments_id) WHERE mov_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_mov_subscriptions_id ON bridge.sup_ticket_refs (mov_subscriptions_id) WHERE mov_subscriptions_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_gam_incidents_id ON bridge.sup_ticket_refs (gam_incidents_id) WHERE gam_incidents_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_gam_reports_id ON bridge.sup_ticket_refs (gam_reports_id) WHERE gam_reports_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_gam_sanctions_id ON bridge.sup_ticket_refs (gam_sanctions_id) WHERE gam_sanctions_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_gam_purchases_number ON bridge.sup_ticket_refs (gam_purchases_number) WHERE gam_purchases_number IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_spt_ticket_orders_id ON bridge.sup_ticket_refs (spt_ticket_orders_id) WHERE spt_ticket_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_spt_schedule_changes_id ON bridge.sup_ticket_refs (spt_schedule_changes_id) WHERE spt_schedule_changes_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_spt_entries_id ON bridge.sup_ticket_refs (spt_entries_id) WHERE spt_entries_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_bnk_card_operations_id ON bridge.sup_ticket_refs (bnk_card_operations_id) WHERE bnk_card_operations_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_bnk_cards_id ON bridge.sup_ticket_refs (bnk_cards_id) WHERE bnk_cards_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_bnk_fraud_checks_id ON bridge.sup_ticket_refs (bnk_fraud_checks_id) WHERE bnk_fraud_checks_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_bnk_logins_id ON bridge.sup_ticket_refs (bnk_logins_id) WHERE bnk_logins_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_crp_kyc_checks_id ON bridge.sup_ticket_refs (crp_kyc_checks_id) WHERE crp_kyc_checks_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_crp_p2p_orders_id ON bridge.sup_ticket_refs (crp_p2p_orders_id) WHERE crp_p2p_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_crp_withdrawals_id ON bridge.sup_ticket_refs (crp_withdrawals_id) WHERE crp_withdrawals_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_crp_deposits_id ON bridge.sup_ticket_refs (crp_deposits_id) WHERE crp_deposits_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_crp_fiat_transfers_id ON bridge.sup_ticket_refs (crp_fiat_transfers_id) WHERE crp_fiat_transfers_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_crp_aml_alerts_id ON bridge.sup_ticket_refs (crp_aml_alerts_id) WHERE crp_aml_alerts_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_net_incidents_id ON bridge.sup_ticket_refs (net_incidents_id) WHERE net_incidents_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_net_http_requests_id ON bridge.sup_ticket_refs (net_http_requests_id) WHERE net_http_requests_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_refs_air_bookings_book_ref ON bridge.sup_ticket_refs (air_bookings_book_ref) WHERE air_bookings_book_ref IS NOT NULL;

-- bridge.sup_ticket_truth — sup.ticket_truth.source_key: 29 целей
CREATE TABLE bridge.sup_ticket_truth (
    ticket_id bigint NOT NULL,
    sto_orders_id integer,
    sto_returns_id integer,
    auc_registrations_id integer,
    auc_invoices_number text,
    auc_payments_id integer,
    auc_settlements_id integer,
    auc_notifications_id bigint,
    mov_payments_id integer,
    mov_subscriptions_id integer,
    gam_incidents_id integer,
    gam_reports_id bigint,
    gam_sanctions_id bigint,
    gam_purchases_number text,
    spt_ticket_orders_id bigint,
    spt_schedule_changes_id integer,
    spt_entries_id bigint,
    bnk_card_operations_id bigint,
    bnk_cards_id bigint,
    bnk_fraud_checks_id bigint,
    bnk_logins_id bigint,
    crp_kyc_checks_id bigint,
    crp_p2p_orders_id bigint,
    crp_withdrawals_id bigint,
    crp_deposits_id bigint,
    crp_fiat_transfers_id bigint,
    crp_aml_alerts_id bigint,
    net_incidents_id integer,
    net_http_requests_id bigint,
    air_bookings_book_ref text
);
COMMENT ON TABLE bridge.sup_ticket_truth IS 'Мост sup.ticket_truth.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.sup_ticket_truth.ticket_id IS 'Ключ строки sup.ticket_truth';
COMMENT ON COLUMN bridge.sup_ticket_truth.sto_orders_id IS 'sto.orders.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.sto_returns_id IS 'sto.returns.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.auc_registrations_id IS 'auc.registrations.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.auc_invoices_number IS 'auc.invoices.number: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.auc_payments_id IS 'auc.payments.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.auc_settlements_id IS 'auc.settlements.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.auc_notifications_id IS 'auc.notifications.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.mov_payments_id IS 'mov.payments.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.mov_subscriptions_id IS 'mov.subscriptions.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.gam_incidents_id IS 'gam.incidents.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.gam_reports_id IS 'gam.reports.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.gam_sanctions_id IS 'gam.sanctions.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.gam_purchases_number IS 'gam.purchases.number: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.spt_ticket_orders_id IS 'spt.ticket_orders.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.spt_schedule_changes_id IS 'spt.schedule_changes.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.spt_entries_id IS 'spt.entries.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.bnk_card_operations_id IS 'bnk.card_operations.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.bnk_cards_id IS 'bnk.cards.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.bnk_fraud_checks_id IS 'bnk.fraud_checks.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.bnk_logins_id IS 'bnk.logins.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.crp_kyc_checks_id IS 'crp.kyc_checks.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.crp_p2p_orders_id IS 'crp.p2p_orders.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.crp_withdrawals_id IS 'crp.withdrawals.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.crp_deposits_id IS 'crp.deposits.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.crp_fiat_transfers_id IS 'crp.fiat_transfers.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.crp_aml_alerts_id IS 'crp.aml_alerts.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.net_incidents_id IS 'net.incidents.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.net_http_requests_id IS 'net.http_requests.id: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
COMMENT ON COLUMN bridge.sup_ticket_truth.air_bookings_book_ref IS 'air.bookings.book_ref: та же тройка (набор, таблица, ключ), что у ticket_refs: истинная причина заявки';
-- sup.ticket_truth.source_key>sto.orders · fk_input · when dataset=sto-data-v1 source_table=orders
SELECT meta.bridge_arc('sup.ticket_truth.source_key>sto.orders',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, sto_orders_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN sto.orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.sto_orders_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>sto.returns · fk_input · when dataset=sto-data-v1 source_table=returns
SELECT meta.bridge_arc('sup.ticket_truth.source_key>sto.returns',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, sto_returns_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN sto.returns t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.sto_returns_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>auc.registrations · fk_input · when dataset=auc-data-v1 source_table=registrations
SELECT meta.bridge_arc('sup.ticket_truth.source_key>auc.registrations',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, auc_registrations_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN auc.registrations t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.auc_registrations_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>auc.invoices · fk_input · when dataset=auc-data-v1 source_table=invoices
SELECT meta.bridge_arc('sup.ticket_truth.source_key>auc.invoices',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, auc_invoices_number) SELECT s.ticket_id, t.number FROM sup.ticket_truth s JOIN auc.invoices t ON t.number = s.source_key WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.auc_invoices_number IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>auc.payments · fk_input · when dataset=auc-data-v1 source_table=payments
SELECT meta.bridge_arc('sup.ticket_truth.source_key>auc.payments',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, auc_payments_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN auc.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.auc_payments_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>auc.settlements · fk_input · when dataset=auc-data-v1 source_table=settlements
SELECT meta.bridge_arc('sup.ticket_truth.source_key>auc.settlements',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, auc_settlements_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN auc.settlements t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.auc_settlements_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>auc.notifications · fk_input · when dataset=auc-data-v1 source_table=notifications
SELECT meta.bridge_arc('sup.ticket_truth.source_key>auc.notifications',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, auc_notifications_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN auc.notifications t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.auc_notifications_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>mov.payments · fk_input · when dataset=mov-data-v1 source_table=payments
SELECT meta.bridge_arc('sup.ticket_truth.source_key>mov.payments',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, mov_payments_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN mov.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.mov_payments_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>mov.subscriptions · fk_input · when dataset=mov-data-v1 source_table=subscriptions
SELECT meta.bridge_arc('sup.ticket_truth.source_key>mov.subscriptions',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, mov_subscriptions_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN mov.subscriptions t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.mov_subscriptions_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>gam.incidents · fk_input · when dataset=gam-data-v1 source_table=incidents
SELECT meta.bridge_arc('sup.ticket_truth.source_key>gam.incidents',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, gam_incidents_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN gam.incidents t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.gam_incidents_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>gam.reports · fk_input · when dataset=gam-data-v1 source_table=reports
SELECT meta.bridge_arc('sup.ticket_truth.source_key>gam.reports',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, gam_reports_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN gam.reports t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.gam_reports_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>gam.sanctions · fk_input · when dataset=gam-data-v1 source_table=sanctions
SELECT meta.bridge_arc('sup.ticket_truth.source_key>gam.sanctions',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, gam_sanctions_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN gam.sanctions t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.gam_sanctions_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>gam.purchases · fk_input · when dataset=gam-data-v1 source_table=purchases
SELECT meta.bridge_arc('sup.ticket_truth.source_key>gam.purchases',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, gam_purchases_number) SELECT s.ticket_id, t.number FROM sup.ticket_truth s JOIN gam.purchases t ON t.number = s.source_key WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.gam_purchases_number IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>spt.ticket_orders · fk_input · when dataset=spt-data-v1 source_table=ticket_orders
SELECT meta.bridge_arc('sup.ticket_truth.source_key>spt.ticket_orders',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, spt_ticket_orders_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN spt.ticket_orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.spt_ticket_orders_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>spt.schedule_changes · fk_input · when dataset=spt-data-v1 source_table=schedule_changes
SELECT meta.bridge_arc('sup.ticket_truth.source_key>spt.schedule_changes',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, spt_schedule_changes_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN spt.schedule_changes t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.spt_schedule_changes_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>spt.entries · fk_input · when dataset=spt-data-v1 source_table=entries
SELECT meta.bridge_arc('sup.ticket_truth.source_key>spt.entries',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, spt_entries_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN spt.entries t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.spt_entries_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>bnk.card_operations · fk_input · when dataset=bnk-data-v1 source_table=card_operations
SELECT meta.bridge_arc('sup.ticket_truth.source_key>bnk.card_operations',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, bnk_card_operations_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN bnk.card_operations t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.bnk_card_operations_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>bnk.cards · fk_input · when dataset=bnk-data-v1 source_table=cards
SELECT meta.bridge_arc('sup.ticket_truth.source_key>bnk.cards',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, bnk_cards_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN bnk.cards t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.bnk_cards_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>bnk.fraud_checks · fk_input · when dataset=bnk-data-v1 source_table=fraud_checks
SELECT meta.bridge_arc('sup.ticket_truth.source_key>bnk.fraud_checks',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, bnk_fraud_checks_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN bnk.fraud_checks t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.bnk_fraud_checks_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>bnk.logins · fk_input · when dataset=bnk-data-v1 source_table=logins
SELECT meta.bridge_arc('sup.ticket_truth.source_key>bnk.logins',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, bnk_logins_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN bnk.logins t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.bnk_logins_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>crp.kyc_checks · fk_input · when dataset=crp-data-v1 source_table=kyc_checks
SELECT meta.bridge_arc('sup.ticket_truth.source_key>crp.kyc_checks',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, crp_kyc_checks_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN crp.kyc_checks t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.crp_kyc_checks_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>crp.p2p_orders · fk_input · when dataset=crp-data-v1 source_table=p2p_orders
SELECT meta.bridge_arc('sup.ticket_truth.source_key>crp.p2p_orders',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, crp_p2p_orders_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN crp.p2p_orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.crp_p2p_orders_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>crp.withdrawals · fk_input · when dataset=crp-data-v1 source_table=withdrawals
SELECT meta.bridge_arc('sup.ticket_truth.source_key>crp.withdrawals',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, crp_withdrawals_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN crp.withdrawals t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.crp_withdrawals_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>crp.deposits · fk_input · when dataset=crp-data-v1 source_table=deposits
SELECT meta.bridge_arc('sup.ticket_truth.source_key>crp.deposits',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, crp_deposits_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN crp.deposits t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.crp_deposits_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>crp.fiat_transfers · fk_input · when dataset=crp-data-v1 source_table=fiat_transfers
SELECT meta.bridge_arc('sup.ticket_truth.source_key>crp.fiat_transfers',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, crp_fiat_transfers_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN crp.fiat_transfers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.crp_fiat_transfers_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>crp.aml_alerts · fk_input · when dataset=crp-data-v1 source_table=aml_alerts
SELECT meta.bridge_arc('sup.ticket_truth.source_key>crp.aml_alerts',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, crp_aml_alerts_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN crp.aml_alerts t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.crp_aml_alerts_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>net.incidents · fk_input · when dataset=net-data-v1 source_table=incidents
SELECT meta.bridge_arc('sup.ticket_truth.source_key>net.incidents',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, net_incidents_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN net.incidents t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.net_incidents_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>net.http_requests · fk_input · when dataset=net-data-v1 source_table=http_requests
SELECT meta.bridge_arc('sup.ticket_truth.source_key>net.http_requests',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, net_http_requests_id) SELECT s.ticket_id, t.id FROM sup.ticket_truth s JOIN net.http_requests t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.net_http_requests_id IS NOT NULL)$q$);
-- sup.ticket_truth.source_key>air.bookings · fk_input · when dataset=air-data-v1 source_table=bookings
SELECT meta.bridge_arc('sup.ticket_truth.source_key>air.bookings',
  $q$SELECT count(*) FROM sup.ticket_truth s WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.sup_ticket_truth (ticket_id, air_bookings_book_ref) SELECT s.ticket_id, t.book_ref FROM sup.ticket_truth s JOIN air.bookings t ON t.book_ref = s.source_key WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM sup.ticket_truth s WHERE s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.sup_ticket_truth x WHERE x.ticket_id = s.ticket_id AND x.air_bookings_book_ref IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('sup_ticket_truth', 'sup.ticket_truth.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'registrations' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'notifications' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'subscriptions' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'reports' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'sanctions' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'schedule_changes' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'entries' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'card_operations' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'cards' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'fraud_checks' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'logins' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'kyc_checks' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'p2p_orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'withdrawals' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'deposits' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'fiat_transfers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'crp-data-v1' AND s.source_table = 'aml_alerts' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'incidents' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'http_requests' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'air-data-v1' AND s.source_table = 'bookings' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM sup.ticket_truth s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT sup_ticket_truth_pkey PRIMARY KEY (ticket_id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth__sup_ticket_truth FOREIGN KEY (ticket_id) REFERENCES sup.ticket_truth (ticket_id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_sto_orders_id__sto_orders FOREIGN KEY (sto_orders_id) REFERENCES sto.orders (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_sto_returns_id__sto_returns FOREIGN KEY (sto_returns_id) REFERENCES sto.returns (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_auc_registrations_id__auc_re_15c29aca FOREIGN KEY (auc_registrations_id) REFERENCES auc.registrations (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_auc_invoices_number__auc_invoices FOREIGN KEY (auc_invoices_number) REFERENCES auc.invoices (number);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_auc_payments_id__auc_payments FOREIGN KEY (auc_payments_id) REFERENCES auc.payments (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_auc_settlements_id__auc_settlements FOREIGN KEY (auc_settlements_id) REFERENCES auc.settlements (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_auc_notifications_id__auc_no_c4bf4875 FOREIGN KEY (auc_notifications_id) REFERENCES auc.notifications (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_mov_payments_id__mov_payments FOREIGN KEY (mov_payments_id) REFERENCES mov.payments (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_mov_subscriptions_id__mov_su_1ff0c671 FOREIGN KEY (mov_subscriptions_id) REFERENCES mov.subscriptions (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_gam_incidents_id__gam_incidents FOREIGN KEY (gam_incidents_id) REFERENCES gam.incidents (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_gam_reports_id__gam_reports FOREIGN KEY (gam_reports_id) REFERENCES gam.reports (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_gam_sanctions_id__gam_sanctions FOREIGN KEY (gam_sanctions_id) REFERENCES gam.sanctions (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_gam_purchases_number__gam_purchases FOREIGN KEY (gam_purchases_number) REFERENCES gam.purchases (number);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_spt_ticket_orders_id__spt_ti_45cd5f91 FOREIGN KEY (spt_ticket_orders_id) REFERENCES spt.ticket_orders (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_spt_schedule_changes_id__spt_8eba877c FOREIGN KEY (spt_schedule_changes_id) REFERENCES spt.schedule_changes (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_spt_entries_id__spt_entries FOREIGN KEY (spt_entries_id) REFERENCES spt.entries (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_bnk_card_operations_id__bnk_2ecb4a97 FOREIGN KEY (bnk_card_operations_id) REFERENCES bnk.card_operations (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_bnk_cards_id__bnk_cards FOREIGN KEY (bnk_cards_id) REFERENCES bnk.cards (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_bnk_fraud_checks_id__bnk_fraud_checks FOREIGN KEY (bnk_fraud_checks_id) REFERENCES bnk.fraud_checks (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_bnk_logins_id__bnk_logins FOREIGN KEY (bnk_logins_id) REFERENCES bnk.logins (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_crp_kyc_checks_id__crp_kyc_checks FOREIGN KEY (crp_kyc_checks_id) REFERENCES crp.kyc_checks (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_crp_p2p_orders_id__crp_p2p_orders FOREIGN KEY (crp_p2p_orders_id) REFERENCES crp.p2p_orders (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_crp_withdrawals_id__crp_withdrawals FOREIGN KEY (crp_withdrawals_id) REFERENCES crp.withdrawals (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_crp_deposits_id__crp_deposits FOREIGN KEY (crp_deposits_id) REFERENCES crp.deposits (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_crp_fiat_transfers_id__crp_f_0d7a5d5f FOREIGN KEY (crp_fiat_transfers_id) REFERENCES crp.fiat_transfers (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_crp_aml_alerts_id__crp_aml_alerts FOREIGN KEY (crp_aml_alerts_id) REFERENCES crp.aml_alerts (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_net_incidents_id__net_incidents FOREIGN KEY (net_incidents_id) REFERENCES net.incidents (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_net_http_requests_id__net_ht_2a9f0a5e FOREIGN KEY (net_http_requests_id) REFERENCES net.http_requests (id);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT x_bridge_sup_ticket_truth_air_bookings_book_ref__air_bookings FOREIGN KEY (air_bookings_book_ref) REFERENCES air.bookings (book_ref);
ALTER TABLE bridge.sup_ticket_truth ADD CONSTRAINT sup_ticket_truth_one_check CHECK (num_nonnulls(sto_orders_id, sto_returns_id, auc_registrations_id, auc_invoices_number, auc_payments_id, auc_settlements_id, auc_notifications_id, mov_payments_id, mov_subscriptions_id, gam_incidents_id, gam_reports_id, gam_sanctions_id, gam_purchases_number, spt_ticket_orders_id, spt_schedule_changes_id, spt_entries_id, bnk_card_operations_id, bnk_cards_id, bnk_fraud_checks_id, bnk_logins_id, crp_kyc_checks_id, crp_p2p_orders_id, crp_withdrawals_id, crp_deposits_id, crp_fiat_transfers_id, crp_aml_alerts_id, net_incidents_id, net_http_requests_id, air_bookings_book_ref) = 1);
CREATE INDEX xi_bridge_sup_ticket_truth_sto_orders_id ON bridge.sup_ticket_truth (sto_orders_id) WHERE sto_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_sto_returns_id ON bridge.sup_ticket_truth (sto_returns_id) WHERE sto_returns_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_auc_registrations_id ON bridge.sup_ticket_truth (auc_registrations_id) WHERE auc_registrations_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_auc_invoices_number ON bridge.sup_ticket_truth (auc_invoices_number) WHERE auc_invoices_number IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_auc_payments_id ON bridge.sup_ticket_truth (auc_payments_id) WHERE auc_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_auc_settlements_id ON bridge.sup_ticket_truth (auc_settlements_id) WHERE auc_settlements_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_auc_notifications_id ON bridge.sup_ticket_truth (auc_notifications_id) WHERE auc_notifications_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_mov_payments_id ON bridge.sup_ticket_truth (mov_payments_id) WHERE mov_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_mov_subscriptions_id ON bridge.sup_ticket_truth (mov_subscriptions_id) WHERE mov_subscriptions_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_gam_incidents_id ON bridge.sup_ticket_truth (gam_incidents_id) WHERE gam_incidents_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_gam_reports_id ON bridge.sup_ticket_truth (gam_reports_id) WHERE gam_reports_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_gam_sanctions_id ON bridge.sup_ticket_truth (gam_sanctions_id) WHERE gam_sanctions_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_gam_purchases_number ON bridge.sup_ticket_truth (gam_purchases_number) WHERE gam_purchases_number IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_spt_ticket_orders_id ON bridge.sup_ticket_truth (spt_ticket_orders_id) WHERE spt_ticket_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_spt_schedule_changes_id ON bridge.sup_ticket_truth (spt_schedule_changes_id) WHERE spt_schedule_changes_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_spt_entries_id ON bridge.sup_ticket_truth (spt_entries_id) WHERE spt_entries_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_bnk_card_operations_id ON bridge.sup_ticket_truth (bnk_card_operations_id) WHERE bnk_card_operations_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_bnk_cards_id ON bridge.sup_ticket_truth (bnk_cards_id) WHERE bnk_cards_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_bnk_fraud_checks_id ON bridge.sup_ticket_truth (bnk_fraud_checks_id) WHERE bnk_fraud_checks_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_bnk_logins_id ON bridge.sup_ticket_truth (bnk_logins_id) WHERE bnk_logins_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_crp_kyc_checks_id ON bridge.sup_ticket_truth (crp_kyc_checks_id) WHERE crp_kyc_checks_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_crp_p2p_orders_id ON bridge.sup_ticket_truth (crp_p2p_orders_id) WHERE crp_p2p_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_crp_withdrawals_id ON bridge.sup_ticket_truth (crp_withdrawals_id) WHERE crp_withdrawals_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_crp_deposits_id ON bridge.sup_ticket_truth (crp_deposits_id) WHERE crp_deposits_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_crp_fiat_transfers_id ON bridge.sup_ticket_truth (crp_fiat_transfers_id) WHERE crp_fiat_transfers_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_crp_aml_alerts_id ON bridge.sup_ticket_truth (crp_aml_alerts_id) WHERE crp_aml_alerts_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_net_incidents_id ON bridge.sup_ticket_truth (net_incidents_id) WHERE net_incidents_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_net_http_requests_id ON bridge.sup_ticket_truth (net_http_requests_id) WHERE net_http_requests_id IS NOT NULL;
CREATE INDEX xi_bridge_sup_ticket_truth_air_bookings_book_ref ON bridge.sup_ticket_truth (air_bookings_book_ref) WHERE air_bookings_book_ref IS NOT NULL;

-- bridge.hld_counterparties — hld.counterparties.source_key: 7 целей
CREATE TABLE bridge.hld_counterparties (
    id integer NOT NULL,
    sto_suppliers_id integer,
    sto_sellers_id integer,
    sto_carriers_id integer,
    sto_warehouses_id integer,
    sto_customers_id integer,
    spt_clubs_id integer,
    bnk_merchants_id bigint
);
COMMENT ON TABLE bridge.hld_counterparties IS 'Мост hld.counterparties.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.hld_counterparties.id IS 'Ключ строки hld.counterparties';
COMMENT ON COLUMN bridge.hld_counterparties.sto_suppliers_id IS 'sto.suppliers.id: контрагент из соседа';
COMMENT ON COLUMN bridge.hld_counterparties.sto_sellers_id IS 'sto.sellers.id: контрагент из соседа';
COMMENT ON COLUMN bridge.hld_counterparties.sto_carriers_id IS 'sto.carriers.id: контрагент из соседа';
COMMENT ON COLUMN bridge.hld_counterparties.sto_warehouses_id IS 'sto.warehouses.id: пункты выдачи — партнёры-ИП';
COMMENT ON COLUMN bridge.hld_counterparties.sto_customers_id IS 'sto.customers.id: B2B-покупатели (и «Свартальвхейм Продакшн»)';
COMMENT ON COLUMN bridge.hld_counterparties.spt_clubs_id IS 'spt.clubs.id: контрагент из соседа';
COMMENT ON COLUMN bridge.hld_counterparties.bnk_merchants_id IS 'bnk.merchants.id: PG Airlines — точка 3';
-- hld.counterparties.source_key>sto.suppliers · fk_input · when dataset=sto-data-v1 source_table=suppliers
SELECT meta.bridge_arc('hld.counterparties.source_key>sto.suppliers',
  $q$SELECT count(*) FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'suppliers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_counterparties (id, sto_suppliers_id) SELECT s.id, t.id FROM hld.counterparties s JOIN sto.suppliers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'suppliers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'suppliers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_counterparties x WHERE x.id = s.id AND x.sto_suppliers_id IS NOT NULL)$q$);
-- hld.counterparties.source_key>sto.sellers · fk_input · when dataset=sto-data-v1 source_table=sellers
SELECT meta.bridge_arc('hld.counterparties.source_key>sto.sellers',
  $q$SELECT count(*) FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_counterparties (id, sto_sellers_id) SELECT s.id, t.id FROM hld.counterparties s JOIN sto.sellers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_counterparties x WHERE x.id = s.id AND x.sto_sellers_id IS NOT NULL)$q$);
-- hld.counterparties.source_key>sto.carriers · fk_input · when dataset=sto-data-v1 source_table=carriers
SELECT meta.bridge_arc('hld.counterparties.source_key>sto.carriers',
  $q$SELECT count(*) FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'carriers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_counterparties (id, sto_carriers_id) SELECT s.id, t.id FROM hld.counterparties s JOIN sto.carriers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'carriers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'carriers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_counterparties x WHERE x.id = s.id AND x.sto_carriers_id IS NOT NULL)$q$);
-- hld.counterparties.source_key>sto.warehouses · fk_input · when dataset=sto-data-v1 source_table=warehouses
SELECT meta.bridge_arc('hld.counterparties.source_key>sto.warehouses',
  $q$SELECT count(*) FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'warehouses' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_counterparties (id, sto_warehouses_id) SELECT s.id, t.id FROM hld.counterparties s JOIN sto.warehouses t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'warehouses' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'warehouses' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_counterparties x WHERE x.id = s.id AND x.sto_warehouses_id IS NOT NULL)$q$);
-- hld.counterparties.source_key>sto.customers · fk_input · when dataset=sto-data-v1 source_table=customers
SELECT meta.bridge_arc('hld.counterparties.source_key>sto.customers',
  $q$SELECT count(*) FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'customers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_counterparties (id, sto_customers_id) SELECT s.id, t.id FROM hld.counterparties s JOIN sto.customers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'customers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.counterparties s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'customers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_counterparties x WHERE x.id = s.id AND x.sto_customers_id IS NOT NULL)$q$);
-- hld.counterparties.source_key>spt.clubs · fk_input · when dataset=spt-data-v1 source_table=clubs
SELECT meta.bridge_arc('hld.counterparties.source_key>spt.clubs',
  $q$SELECT count(*) FROM hld.counterparties s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'clubs' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_counterparties (id, spt_clubs_id) SELECT s.id, t.id FROM hld.counterparties s JOIN spt.clubs t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'clubs' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.counterparties s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'clubs' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_counterparties x WHERE x.id = s.id AND x.spt_clubs_id IS NOT NULL)$q$);
-- hld.counterparties.source_key>bnk.merchants · fk_input · when dataset=bnk-data-v1 source_table=merchants
SELECT meta.bridge_arc('hld.counterparties.source_key>bnk.merchants',
  $q$SELECT count(*) FROM hld.counterparties s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'merchants' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_counterparties (id, bnk_merchants_id) SELECT s.id, t.id FROM hld.counterparties s JOIN bnk.merchants t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'merchants' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.counterparties s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'merchants' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_counterparties x WHERE x.id = s.id AND x.bnk_merchants_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('hld_counterparties', 'hld.counterparties.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'sto-data-v1' AND s.source_table = 'suppliers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'carriers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'warehouses' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'customers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'clubs' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'merchants' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM hld.counterparties s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT hld_counterparties_pkey PRIMARY KEY (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT x_bridge_hld_counterparties__hld_counterparties FOREIGN KEY (id) REFERENCES hld.counterparties (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT x_bridge_hld_counterparties_sto_suppliers_id__sto_suppliers FOREIGN KEY (sto_suppliers_id) REFERENCES sto.suppliers (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT x_bridge_hld_counterparties_sto_sellers_id__sto_sellers FOREIGN KEY (sto_sellers_id) REFERENCES sto.sellers (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT x_bridge_hld_counterparties_sto_carriers_id__sto_carriers FOREIGN KEY (sto_carriers_id) REFERENCES sto.carriers (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT x_bridge_hld_counterparties_sto_warehouses_id__sto_warehouses FOREIGN KEY (sto_warehouses_id) REFERENCES sto.warehouses (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT x_bridge_hld_counterparties_sto_customers_id__sto_customers FOREIGN KEY (sto_customers_id) REFERENCES sto.customers (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT x_bridge_hld_counterparties_spt_clubs_id__spt_clubs FOREIGN KEY (spt_clubs_id) REFERENCES spt.clubs (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT x_bridge_hld_counterparties_bnk_merchants_id__bnk_merchants FOREIGN KEY (bnk_merchants_id) REFERENCES bnk.merchants (id);
ALTER TABLE bridge.hld_counterparties ADD CONSTRAINT hld_counterparties_one_check CHECK (num_nonnulls(sto_suppliers_id, sto_sellers_id, sto_carriers_id, sto_warehouses_id, sto_customers_id, spt_clubs_id, bnk_merchants_id) = 1);
CREATE INDEX xi_bridge_hld_counterparties_sto_suppliers_id ON bridge.hld_counterparties (sto_suppliers_id) WHERE sto_suppliers_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_counterparties_sto_sellers_id ON bridge.hld_counterparties (sto_sellers_id) WHERE sto_sellers_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_counterparties_sto_carriers_id ON bridge.hld_counterparties (sto_carriers_id) WHERE sto_carriers_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_counterparties_sto_warehouses_id ON bridge.hld_counterparties (sto_warehouses_id) WHERE sto_warehouses_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_counterparties_sto_customers_id ON bridge.hld_counterparties (sto_customers_id) WHERE sto_customers_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_counterparties_spt_clubs_id ON bridge.hld_counterparties (spt_clubs_id) WHERE spt_clubs_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_counterparties_bnk_merchants_id ON bridge.hld_counterparties (bnk_merchants_id) WHERE bnk_merchants_id IS NOT NULL;

-- bridge.hld_documents — hld.documents.source_key: 11 целей
CREATE TABLE bridge.hld_documents (
    id bigint NOT NULL,
    sto_orders_id integer,
    sto_payments_id integer,
    sto_returns_id integer,
    sto_sellers_id integer,
    auc_invoices_id integer,
    auc_payments_id integer,
    auc_settlements_id integer,
    mov_payments_id integer,
    gam_purchases_id bigint,
    spt_ticket_orders_id bigint,
    spt_clubs_id integer
);
COMMENT ON TABLE bridge.hld_documents IS 'Мост hld.documents.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.hld_documents.id IS 'Ключ строки hld.documents';
COMMENT ON COLUMN bridge.hld_documents.sto_orders_id IS 'sto.orders.id: реализация по заказу; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.sto_payments_id IS 'sto.payments.id: оплата; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.sto_returns_id IS 'sto.returns.id: возврат; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.sto_sellers_id IS 'sto.sellers.id: отчёт продавцу 3P за неделю; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.auc_invoices_id IS 'auc.invoices.id: счёт; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.auc_payments_id IS 'auc.payments.id: оплата, выплата; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.auc_settlements_id IS 'auc.settlements.id: отчёт комитенту; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.mov_payments_id IS 'mov.payments.id: оплата подписки, проката; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.gam_purchases_id IS 'gam.purchases.id: продажа; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.spt_ticket_orders_id IS 'spt.ticket_orders.id: приём денег агентом клубов; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
COMMENT ON COLUMN bridge.hld_documents.spt_clubs_id IS 'spt.clubs.id: отчёт агента клубу; в small/medium массовые потоки — сводными документами дня (summary_count) с пустым source_key и без ключа в gl_lines; у возвратов ключ «<id>:refund»';
-- hld.documents.source_key>sto.orders · ledger_hld · when dataset=sto-data-v1 source_table=orders
SELECT meta.bridge_arc('hld.documents.source_key>sto.orders',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, sto_orders_id) SELECT s.id, t.id FROM hld.documents s JOIN sto.orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.sto_orders_id IS NOT NULL)$q$);
-- hld.documents.source_key>sto.payments · ledger_hld · when dataset=sto-data-v1 source_table=payments
SELECT meta.bridge_arc('hld.documents.source_key>sto.payments',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, sto_payments_id) SELECT s.id, t.id FROM hld.documents s JOIN sto.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.sto_payments_id IS NOT NULL)$q$);
-- hld.documents.source_key>sto.returns · ledger_hld · when dataset=sto-data-v1 source_table=returns
SELECT meta.bridge_arc('hld.documents.source_key>sto.returns',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, sto_returns_id) SELECT s.id, t.id FROM hld.documents s JOIN sto.returns t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.sto_returns_id IS NOT NULL)$q$);
-- hld.documents.source_key>sto.sellers · ledger_hld · when dataset=sto-data-v1 source_table=sellers
SELECT meta.bridge_arc('hld.documents.source_key>sto.sellers',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, sto_sellers_id) SELECT s.id, t.id FROM hld.documents s JOIN sto.sellers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.sto_sellers_id IS NOT NULL)$q$);
-- hld.documents.source_key>auc.invoices · ledger_hld · when dataset=auc-data-v1 source_table=invoices
SELECT meta.bridge_arc('hld.documents.source_key>auc.invoices',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, auc_invoices_id) SELECT s.id, t.id FROM hld.documents s JOIN auc.invoices t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.auc_invoices_id IS NOT NULL)$q$);
-- hld.documents.source_key>auc.payments · ledger_hld · when dataset=auc-data-v1 source_table=payments
SELECT meta.bridge_arc('hld.documents.source_key>auc.payments',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, auc_payments_id) SELECT s.id, t.id FROM hld.documents s JOIN auc.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.auc_payments_id IS NOT NULL)$q$);
-- hld.documents.source_key>auc.settlements · ledger_hld · when dataset=auc-data-v1 source_table=settlements
SELECT meta.bridge_arc('hld.documents.source_key>auc.settlements',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, auc_settlements_id) SELECT s.id, t.id FROM hld.documents s JOIN auc.settlements t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.auc_settlements_id IS NOT NULL)$q$);
-- hld.documents.source_key>mov.payments · ledger_hld · when dataset=mov-data-v1 source_table=payments
SELECT meta.bridge_arc('hld.documents.source_key>mov.payments',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, mov_payments_id) SELECT s.id, t.id FROM hld.documents s JOIN mov.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.mov_payments_id IS NOT NULL)$q$);
-- hld.documents.source_key>gam.purchases · ledger_hld · when dataset=gam-data-v1 source_table=purchases
SELECT meta.bridge_arc('hld.documents.source_key>gam.purchases',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, gam_purchases_id) SELECT s.id, t.id FROM hld.documents s JOIN gam.purchases t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.gam_purchases_id IS NOT NULL)$q$);
-- hld.documents.source_key>spt.ticket_orders · ledger_hld · when dataset=spt-data-v1 source_table=ticket_orders
SELECT meta.bridge_arc('hld.documents.source_key>spt.ticket_orders',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, spt_ticket_orders_id) SELECT s.id, t.id FROM hld.documents s JOIN spt.ticket_orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.spt_ticket_orders_id IS NOT NULL)$q$);
-- hld.documents.source_key>spt.clubs · ledger_hld · when dataset=spt-data-v1 source_table=clubs
SELECT meta.bridge_arc('hld.documents.source_key>spt.clubs',
  $q$SELECT count(*) FROM hld.documents s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'clubs' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_documents (id, spt_clubs_id) SELECT s.id, t.id FROM hld.documents s JOIN spt.clubs t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'clubs' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.documents s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'clubs' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_documents x WHERE x.id = s.id AND x.spt_clubs_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('hld_documents', 'hld.documents.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'clubs' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM hld.documents s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT hld_documents_pkey PRIMARY KEY (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents__hld_documents FOREIGN KEY (id) REFERENCES hld.documents (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_sto_orders_id__sto_orders FOREIGN KEY (sto_orders_id) REFERENCES sto.orders (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_sto_payments_id__sto_payments FOREIGN KEY (sto_payments_id) REFERENCES sto.payments (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_sto_returns_id__sto_returns FOREIGN KEY (sto_returns_id) REFERENCES sto.returns (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_sto_sellers_id__sto_sellers FOREIGN KEY (sto_sellers_id) REFERENCES sto.sellers (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_auc_invoices_id__auc_invoices FOREIGN KEY (auc_invoices_id) REFERENCES auc.invoices (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_auc_payments_id__auc_payments FOREIGN KEY (auc_payments_id) REFERENCES auc.payments (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_auc_settlements_id__auc_settlements FOREIGN KEY (auc_settlements_id) REFERENCES auc.settlements (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_mov_payments_id__mov_payments FOREIGN KEY (mov_payments_id) REFERENCES mov.payments (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_gam_purchases_id__gam_purchases FOREIGN KEY (gam_purchases_id) REFERENCES gam.purchases (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_spt_ticket_orders_id__spt_ticket_orders FOREIGN KEY (spt_ticket_orders_id) REFERENCES spt.ticket_orders (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT x_bridge_hld_documents_spt_clubs_id__spt_clubs FOREIGN KEY (spt_clubs_id) REFERENCES spt.clubs (id);
ALTER TABLE bridge.hld_documents ADD CONSTRAINT hld_documents_one_check CHECK (num_nonnulls(sto_orders_id, sto_payments_id, sto_returns_id, sto_sellers_id, auc_invoices_id, auc_payments_id, auc_settlements_id, mov_payments_id, gam_purchases_id, spt_ticket_orders_id, spt_clubs_id) = 1);
CREATE INDEX xi_bridge_hld_documents_sto_orders_id ON bridge.hld_documents (sto_orders_id) WHERE sto_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_sto_payments_id ON bridge.hld_documents (sto_payments_id) WHERE sto_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_sto_returns_id ON bridge.hld_documents (sto_returns_id) WHERE sto_returns_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_sto_sellers_id ON bridge.hld_documents (sto_sellers_id) WHERE sto_sellers_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_auc_invoices_id ON bridge.hld_documents (auc_invoices_id) WHERE auc_invoices_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_auc_payments_id ON bridge.hld_documents (auc_payments_id) WHERE auc_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_auc_settlements_id ON bridge.hld_documents (auc_settlements_id) WHERE auc_settlements_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_mov_payments_id ON bridge.hld_documents (mov_payments_id) WHERE mov_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_gam_purchases_id ON bridge.hld_documents (gam_purchases_id) WHERE gam_purchases_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_spt_ticket_orders_id ON bridge.hld_documents (spt_ticket_orders_id) WHERE spt_ticket_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_documents_spt_clubs_id ON bridge.hld_documents (spt_clubs_id) WHERE spt_clubs_id IS NOT NULL;

-- bridge.hld_employees — hld.employees.source_key: 5 целей
CREATE TABLE bridge.hld_employees (
    id integer NOT NULL,
    auc_staff_id integer,
    net_engineers_id integer,
    mov_crew_id integer,
    spt_referees_id integer,
    sup_agents_id integer
);
COMMENT ON TABLE bridge.hld_employees IS 'Мост hld.employees.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.hld_employees.id IS 'Ключ строки hld.employees';
COMMENT ON COLUMN bridge.hld_employees.auc_staff_id IS 'auc.staff.id: сотрудник (ГПХ у crew, referees); имя — как в источнике';
COMMENT ON COLUMN bridge.hld_employees.net_engineers_id IS 'net.engineers.id: сотрудник (ГПХ у crew, referees); имя — как в источнике';
COMMENT ON COLUMN bridge.hld_employees.mov_crew_id IS 'mov.crew.id: сотрудник (ГПХ у crew, referees); имя — как в источнике';
COMMENT ON COLUMN bridge.hld_employees.spt_referees_id IS 'spt.referees.id: сотрудник (ГПХ у crew, referees); имя — как в источнике';
COMMENT ON COLUMN bridge.hld_employees.sup_agents_id IS 'sup.agents.id: сотрудник (ГПХ у crew, referees); имя — как в источнике; sup — вход hld (ключ стабилен, FS-…)';
-- hld.employees.source_key>auc.staff · fk_input · when dataset=auc-data-v1 source_table=staff
SELECT meta.bridge_arc('hld.employees.source_key>auc.staff',
  $q$SELECT count(*) FROM hld.employees s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'staff' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_employees (id, auc_staff_id) SELECT s.id, t.id FROM hld.employees s JOIN auc.staff t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'staff' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.employees s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'staff' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_employees x WHERE x.id = s.id AND x.auc_staff_id IS NOT NULL)$q$);
-- hld.employees.source_key>net.engineers · fk_input · when dataset=net-data-v1 source_table=engineers
SELECT meta.bridge_arc('hld.employees.source_key>net.engineers',
  $q$SELECT count(*) FROM hld.employees s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'engineers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_employees (id, net_engineers_id) SELECT s.id, t.id FROM hld.employees s JOIN net.engineers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'engineers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.employees s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'engineers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_employees x WHERE x.id = s.id AND x.net_engineers_id IS NOT NULL)$q$);
-- hld.employees.source_key>mov.crew · fk_input · when dataset=mov-data-v1 source_table=crew
SELECT meta.bridge_arc('hld.employees.source_key>mov.crew',
  $q$SELECT count(*) FROM hld.employees s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'crew' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_employees (id, mov_crew_id) SELECT s.id, t.id FROM hld.employees s JOIN mov.crew t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'crew' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.employees s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'crew' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_employees x WHERE x.id = s.id AND x.mov_crew_id IS NOT NULL)$q$);
-- hld.employees.source_key>spt.referees · fk_input · when dataset=spt-data-v1 source_table=referees
SELECT meta.bridge_arc('hld.employees.source_key>spt.referees',
  $q$SELECT count(*) FROM hld.employees s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'referees' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_employees (id, spt_referees_id) SELECT s.id, t.id FROM hld.employees s JOIN spt.referees t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'referees' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.employees s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'referees' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_employees x WHERE x.id = s.id AND x.spt_referees_id IS NOT NULL)$q$);
-- hld.employees.source_key>sup.agents · fk_input · when dataset=sup-data-v1 source_table=agents
SELECT meta.bridge_arc('hld.employees.source_key>sup.agents',
  $q$SELECT count(*) FROM hld.employees s WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'agents' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_employees (id, sup_agents_id) SELECT s.id, t.id FROM hld.employees s JOIN sup.agents t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'agents' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.employees s WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'agents' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_employees x WHERE x.id = s.id AND x.sup_agents_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('hld_employees', 'hld.employees.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'auc-data-v1' AND s.source_table = 'staff' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'engineers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'crew' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'referees' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sup-data-v1' AND s.source_table = 'agents' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM hld.employees s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.hld_employees ADD CONSTRAINT hld_employees_pkey PRIMARY KEY (id);
ALTER TABLE bridge.hld_employees ADD CONSTRAINT x_bridge_hld_employees__hld_employees FOREIGN KEY (id) REFERENCES hld.employees (id);
ALTER TABLE bridge.hld_employees ADD CONSTRAINT x_bridge_hld_employees_auc_staff_id__auc_staff FOREIGN KEY (auc_staff_id) REFERENCES auc.staff (id);
ALTER TABLE bridge.hld_employees ADD CONSTRAINT x_bridge_hld_employees_net_engineers_id__net_engineers FOREIGN KEY (net_engineers_id) REFERENCES net.engineers (id);
ALTER TABLE bridge.hld_employees ADD CONSTRAINT x_bridge_hld_employees_mov_crew_id__mov_crew FOREIGN KEY (mov_crew_id) REFERENCES mov.crew (id);
ALTER TABLE bridge.hld_employees ADD CONSTRAINT x_bridge_hld_employees_spt_referees_id__spt_referees FOREIGN KEY (spt_referees_id) REFERENCES spt.referees (id);
ALTER TABLE bridge.hld_employees ADD CONSTRAINT x_bridge_hld_employees_sup_agents_id__sup_agents FOREIGN KEY (sup_agents_id) REFERENCES sup.agents (id);
ALTER TABLE bridge.hld_employees ADD CONSTRAINT hld_employees_one_check CHECK (num_nonnulls(auc_staff_id, net_engineers_id, mov_crew_id, spt_referees_id, sup_agents_id) = 1);
CREATE INDEX xi_bridge_hld_employees_auc_staff_id ON bridge.hld_employees (auc_staff_id) WHERE auc_staff_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_employees_net_engineers_id ON bridge.hld_employees (net_engineers_id) WHERE net_engineers_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_employees_mov_crew_id ON bridge.hld_employees (mov_crew_id) WHERE mov_crew_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_employees_spt_referees_id ON bridge.hld_employees (spt_referees_id) WHERE spt_referees_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_employees_sup_agents_id ON bridge.hld_employees (sup_agents_id) WHERE sup_agents_id IS NOT NULL;

-- bridge.hld_fixed_assets — hld.fixed_assets.source_key: 3 целей
CREATE TABLE bridge.hld_fixed_assets (
    id integer NOT NULL,
    net_hosts_id integer,
    bnk_merchants_id bigint,
    mov_originals_id integer
);
COMMENT ON TABLE bridge.hld_fixed_assets IS 'Мост hld.fixed_assets.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.hld_fixed_assets.id IS 'Ключ строки hld.fixed_assets';
COMMENT ON COLUMN bridge.hld_fixed_assets.net_hosts_id IS 'net.hosts.id: серверы ЦОД — ОС';
COMMENT ON COLUMN bridge.hld_fixed_assets.bnk_merchants_id IS 'bnk.merchants.id: банкоматы — ОС «Драупнира»';
COMMENT ON COLUMN bridge.hld_fixed_assets.mov_originals_id IS 'mov.originals.id: своё кино — НМА';
-- hld.fixed_assets.source_key>net.hosts · fk_input · when dataset=net-data-v1 source_table=hosts
SELECT meta.bridge_arc('hld.fixed_assets.source_key>net.hosts',
  $q$SELECT count(*) FROM hld.fixed_assets s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'hosts' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_fixed_assets (id, net_hosts_id) SELECT s.id, t.id FROM hld.fixed_assets s JOIN net.hosts t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'hosts' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.fixed_assets s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'hosts' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_fixed_assets x WHERE x.id = s.id AND x.net_hosts_id IS NOT NULL)$q$);
-- hld.fixed_assets.source_key>bnk.merchants · fk_input · when dataset=bnk-data-v1 source_table=merchants
SELECT meta.bridge_arc('hld.fixed_assets.source_key>bnk.merchants',
  $q$SELECT count(*) FROM hld.fixed_assets s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'merchants' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_fixed_assets (id, bnk_merchants_id) SELECT s.id, t.id FROM hld.fixed_assets s JOIN bnk.merchants t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'merchants' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.fixed_assets s WHERE s.dataset = 'bnk-data-v1' AND s.source_table = 'merchants' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_fixed_assets x WHERE x.id = s.id AND x.bnk_merchants_id IS NOT NULL)$q$);
-- hld.fixed_assets.source_key>mov.originals · fk_input · when dataset=mov-data-v1 source_table=originals
SELECT meta.bridge_arc('hld.fixed_assets.source_key>mov.originals',
  $q$SELECT count(*) FROM hld.fixed_assets s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'originals' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_fixed_assets (id, mov_originals_id) SELECT s.id, t.id FROM hld.fixed_assets s JOIN mov.originals t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'originals' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.fixed_assets s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'originals' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_fixed_assets x WHERE x.id = s.id AND x.mov_originals_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('hld_fixed_assets', 'hld.fixed_assets.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'net-data-v1' AND s.source_table = 'hosts' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'bnk-data-v1' AND s.source_table = 'merchants' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'originals' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM hld.fixed_assets s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.hld_fixed_assets ADD CONSTRAINT hld_fixed_assets_pkey PRIMARY KEY (id);
ALTER TABLE bridge.hld_fixed_assets ADD CONSTRAINT x_bridge_hld_fixed_assets__hld_fixed_assets FOREIGN KEY (id) REFERENCES hld.fixed_assets (id);
ALTER TABLE bridge.hld_fixed_assets ADD CONSTRAINT x_bridge_hld_fixed_assets_net_hosts_id__net_hosts FOREIGN KEY (net_hosts_id) REFERENCES net.hosts (id);
ALTER TABLE bridge.hld_fixed_assets ADD CONSTRAINT x_bridge_hld_fixed_assets_bnk_merchants_id__bnk_merchants FOREIGN KEY (bnk_merchants_id) REFERENCES bnk.merchants (id);
ALTER TABLE bridge.hld_fixed_assets ADD CONSTRAINT x_bridge_hld_fixed_assets_mov_originals_id__mov_originals FOREIGN KEY (mov_originals_id) REFERENCES mov.originals (id);
ALTER TABLE bridge.hld_fixed_assets ADD CONSTRAINT hld_fixed_assets_one_check CHECK (num_nonnulls(net_hosts_id, bnk_merchants_id, mov_originals_id) = 1);
CREATE INDEX xi_bridge_hld_fixed_assets_net_hosts_id ON bridge.hld_fixed_assets (net_hosts_id) WHERE net_hosts_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_fixed_assets_bnk_merchants_id ON bridge.hld_fixed_assets (bnk_merchants_id) WHERE bnk_merchants_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_fixed_assets_mov_originals_id ON bridge.hld_fixed_assets (mov_originals_id) WHERE mov_originals_id IS NOT NULL;

-- bridge.hld_gl_lines — hld.gl_lines.source_key: 10 целей
CREATE TABLE bridge.hld_gl_lines (
    document_id bigint NOT NULL,
    line_no integer NOT NULL,
    sto_orders_id integer,
    sto_sellers_id integer,
    sto_returns_id integer,
    auc_invoices_id integer,
    auc_settlements_id integer,
    auc_payments_id integer,
    mov_payments_id integer,
    gam_purchases_id bigint,
    spt_ticket_orders_id bigint,
    sto_products_id integer
);
COMMENT ON TABLE bridge.hld_gl_lines IS 'Мост hld.gl_lines.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.hld_gl_lines.document_id IS 'Ключ строки hld.gl_lines';
COMMENT ON COLUMN bridge.hld_gl_lines.line_no IS 'Ключ строки hld.gl_lines';
COMMENT ON COLUMN bridge.hld_gl_lines.sto_orders_id IS 'sto.orders.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.sto_sellers_id IS 'sto.sellers.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.sto_returns_id IS 'sto.returns.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.auc_invoices_id IS 'auc.invoices.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.auc_settlements_id IS 'auc.settlements.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.auc_payments_id IS 'auc.payments.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.mov_payments_id IS 'mov.payments.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.gam_purchases_id IS 'gam.purchases.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.spt_ticket_orders_id IS 'spt.ticket_orders.id: строка проводки → строка источника по тройке (набор, таблица, id); самопроверка выпуска hld: каждый ключ есть во входе';
COMMENT ON COLUMN bridge.hld_gl_lines.sto_products_id IS 'sto.products.id: себестоимость/выручка по товару';
-- hld.gl_lines.source_key>sto.orders · ledger_hld · when dataset=sto-data-v1 source_table=orders
SELECT meta.bridge_arc('hld.gl_lines.source_key>sto.orders',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, sto_orders_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN sto.orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.sto_orders_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>sto.sellers · ledger_hld · when dataset=sto-data-v1 source_table=sellers
SELECT meta.bridge_arc('hld.gl_lines.source_key>sto.sellers',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, sto_sellers_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN sto.sellers t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.sto_sellers_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>sto.returns · ledger_hld · when dataset=sto-data-v1 source_table=returns
SELECT meta.bridge_arc('hld.gl_lines.source_key>sto.returns',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, sto_returns_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN sto.returns t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.sto_returns_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>auc.invoices · ledger_hld · when dataset=auc-data-v1 source_table=invoices
SELECT meta.bridge_arc('hld.gl_lines.source_key>auc.invoices',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, auc_invoices_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN auc.invoices t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.auc_invoices_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>auc.settlements · ledger_hld · when dataset=auc-data-v1 source_table=settlements
SELECT meta.bridge_arc('hld.gl_lines.source_key>auc.settlements',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, auc_settlements_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN auc.settlements t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.auc_settlements_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>auc.payments · ledger_hld · when dataset=auc-data-v1 source_table=payments
SELECT meta.bridge_arc('hld.gl_lines.source_key>auc.payments',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, auc_payments_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN auc.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.auc_payments_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>mov.payments · ledger_hld · when dataset=mov-data-v1 source_table=payments
SELECT meta.bridge_arc('hld.gl_lines.source_key>mov.payments',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, mov_payments_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN mov.payments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.mov_payments_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>gam.purchases · ledger_hld · when dataset=gam-data-v1 source_table=purchases
SELECT meta.bridge_arc('hld.gl_lines.source_key>gam.purchases',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, gam_purchases_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN gam.purchases t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.gam_purchases_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>spt.ticket_orders · ledger_hld · when dataset=spt-data-v1 source_table=ticket_orders
SELECT meta.bridge_arc('hld.gl_lines.source_key>spt.ticket_orders',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, spt_ticket_orders_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN spt.ticket_orders t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.spt_ticket_orders_id IS NOT NULL)$q$);
-- hld.gl_lines.source_key>sto.products · ledger_hld · when dataset=sto-data-v1 source_table=products
SELECT meta.bridge_arc('hld.gl_lines.source_key>sto.products',
  $q$SELECT count(*) FROM hld.gl_lines s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'products' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_gl_lines (document_id, line_no, sto_products_id) SELECT s.document_id, s.line_no, t.id FROM hld.gl_lines s JOIN sto.products t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'products' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.gl_lines s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'products' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_gl_lines x WHERE x.document_id = s.document_id AND x.line_no = s.line_no AND x.sto_products_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('hld_gl_lines', 'hld.gl_lines.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'sto-data-v1' AND s.source_table = 'orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'sellers' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'returns' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'invoices' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'settlements' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'mov-data-v1' AND s.source_table = 'payments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'gam-data-v1' AND s.source_table = 'purchases' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'spt-data-v1' AND s.source_table = 'ticket_orders' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sto-data-v1' AND s.source_table = 'products' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM hld.gl_lines s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT hld_gl_lines_pkey PRIMARY KEY (document_id, line_no);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines__hld_gl_lines FOREIGN KEY (document_id, line_no) REFERENCES hld.gl_lines (document_id, line_no);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_sto_orders_id__sto_orders FOREIGN KEY (sto_orders_id) REFERENCES sto.orders (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_sto_sellers_id__sto_sellers FOREIGN KEY (sto_sellers_id) REFERENCES sto.sellers (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_sto_returns_id__sto_returns FOREIGN KEY (sto_returns_id) REFERENCES sto.returns (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_auc_invoices_id__auc_invoices FOREIGN KEY (auc_invoices_id) REFERENCES auc.invoices (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_auc_settlements_id__auc_settlements FOREIGN KEY (auc_settlements_id) REFERENCES auc.settlements (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_auc_payments_id__auc_payments FOREIGN KEY (auc_payments_id) REFERENCES auc.payments (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_mov_payments_id__mov_payments FOREIGN KEY (mov_payments_id) REFERENCES mov.payments (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_gam_purchases_id__gam_purchases FOREIGN KEY (gam_purchases_id) REFERENCES gam.purchases (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_spt_ticket_orders_id__spt_ticket_orders FOREIGN KEY (spt_ticket_orders_id) REFERENCES spt.ticket_orders (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT x_bridge_hld_gl_lines_sto_products_id__sto_products FOREIGN KEY (sto_products_id) REFERENCES sto.products (id);
ALTER TABLE bridge.hld_gl_lines ADD CONSTRAINT hld_gl_lines_one_check CHECK (num_nonnulls(sto_orders_id, sto_sellers_id, sto_returns_id, auc_invoices_id, auc_settlements_id, auc_payments_id, mov_payments_id, gam_purchases_id, spt_ticket_orders_id, sto_products_id) = 1);
CREATE INDEX xi_bridge_hld_gl_lines_sto_orders_id ON bridge.hld_gl_lines (sto_orders_id) WHERE sto_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_sto_sellers_id ON bridge.hld_gl_lines (sto_sellers_id) WHERE sto_sellers_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_sto_returns_id ON bridge.hld_gl_lines (sto_returns_id) WHERE sto_returns_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_auc_invoices_id ON bridge.hld_gl_lines (auc_invoices_id) WHERE auc_invoices_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_auc_settlements_id ON bridge.hld_gl_lines (auc_settlements_id) WHERE auc_settlements_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_auc_payments_id ON bridge.hld_gl_lines (auc_payments_id) WHERE auc_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_mov_payments_id ON bridge.hld_gl_lines (mov_payments_id) WHERE mov_payments_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_gam_purchases_id ON bridge.hld_gl_lines (gam_purchases_id) WHERE gam_purchases_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_spt_ticket_orders_id ON bridge.hld_gl_lines (spt_ticket_orders_id) WHERE spt_ticket_orders_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_gl_lines_sto_products_id ON bridge.hld_gl_lines (sto_products_id) WHERE sto_products_id IS NOT NULL;

-- bridge.hld_org_units — hld.org_units.source_key: 6 целей
CREATE TABLE bridge.hld_org_units (
    id integer NOT NULL,
    sto_warehouses_id integer,
    net_teams_id integer,
    net_sites_id integer,
    auc_offices_id smallint,
    auc_departments_id smallint,
    sup_sites_id smallint
);
COMMENT ON TABLE bridge.hld_org_units IS 'Мост hld.org_units.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.hld_org_units.id IS 'Ключ строки hld.org_units';
COMMENT ON COLUMN bridge.hld_org_units.sto_warehouses_id IS 'sto.warehouses.id: набор, таблица и ключ — одной строкой';
COMMENT ON COLUMN bridge.hld_org_units.net_teams_id IS 'net.teams.id: набор, таблица и ключ — одной строкой';
COMMENT ON COLUMN bridge.hld_org_units.net_sites_id IS 'net.sites.id: набор, таблица и ключ — одной строкой';
COMMENT ON COLUMN bridge.hld_org_units.auc_offices_id IS 'auc.offices.id: набор, таблица и ключ — одной строкой';
COMMENT ON COLUMN bridge.hld_org_units.auc_departments_id IS 'auc.departments.id: набор, таблица и ключ — одной строкой';
COMMENT ON COLUMN bridge.hld_org_units.sup_sites_id IS 'sup.sites.id: набор, таблица и ключ — одной строкой';
-- hld.org_units.source_key>sto.warehouses · fk_input · when dataset=sto-data-v1 source_table=warehouses
SELECT meta.bridge_arc('hld.org_units.source_key>sto.warehouses',
  $q$SELECT count(*) FROM hld.org_units s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'warehouses' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_org_units (id, sto_warehouses_id) SELECT s.id, t.id FROM hld.org_units s JOIN sto.warehouses t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'warehouses' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.org_units s WHERE s.dataset = 'sto-data-v1' AND s.source_table = 'warehouses' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_org_units x WHERE x.id = s.id AND x.sto_warehouses_id IS NOT NULL)$q$);
-- hld.org_units.source_key>net.teams · fk_input · when dataset=net-data-v1 source_table=teams
SELECT meta.bridge_arc('hld.org_units.source_key>net.teams',
  $q$SELECT count(*) FROM hld.org_units s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'teams' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_org_units (id, net_teams_id) SELECT s.id, t.id FROM hld.org_units s JOIN net.teams t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'teams' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.org_units s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'teams' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_org_units x WHERE x.id = s.id AND x.net_teams_id IS NOT NULL)$q$);
-- hld.org_units.source_key>net.sites · fk_input · when dataset=net-data-v1 source_table=sites
SELECT meta.bridge_arc('hld.org_units.source_key>net.sites',
  $q$SELECT count(*) FROM hld.org_units s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'sites' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_org_units (id, net_sites_id) SELECT s.id, t.id FROM hld.org_units s JOIN net.sites t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'sites' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.org_units s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'sites' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_org_units x WHERE x.id = s.id AND x.net_sites_id IS NOT NULL)$q$);
-- hld.org_units.source_key>auc.offices · fk_input · when dataset=auc-data-v1 source_table=offices
SELECT meta.bridge_arc('hld.org_units.source_key>auc.offices',
  $q$SELECT count(*) FROM hld.org_units s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'offices' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_org_units (id, auc_offices_id) SELECT s.id, t.id FROM hld.org_units s JOIN auc.offices t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'offices' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.org_units s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'offices' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_org_units x WHERE x.id = s.id AND x.auc_offices_id IS NOT NULL)$q$);
-- hld.org_units.source_key>auc.departments · fk_input · when dataset=auc-data-v1 source_table=departments
SELECT meta.bridge_arc('hld.org_units.source_key>auc.departments',
  $q$SELECT count(*) FROM hld.org_units s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'departments' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_org_units (id, auc_departments_id) SELECT s.id, t.id FROM hld.org_units s JOIN auc.departments t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'departments' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.org_units s WHERE s.dataset = 'auc-data-v1' AND s.source_table = 'departments' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_org_units x WHERE x.id = s.id AND x.auc_departments_id IS NOT NULL)$q$);
-- hld.org_units.source_key>sup.sites · fk_input · when dataset=sup-data-v1 source_table=sites
SELECT meta.bridge_arc('hld.org_units.source_key>sup.sites',
  $q$SELECT count(*) FROM hld.org_units s WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'sites' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_org_units (id, sup_sites_id) SELECT s.id, t.id FROM hld.org_units s JOIN sup.sites t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'sites' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.org_units s WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'sites' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_org_units x WHERE x.id = s.id AND x.sup_sites_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('hld_org_units', 'hld.org_units.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'sto-data-v1' AND s.source_table = 'warehouses' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'teams' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'net-data-v1' AND s.source_table = 'sites' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'offices' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'auc-data-v1' AND s.source_table = 'departments' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sup-data-v1' AND s.source_table = 'sites' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM hld.org_units s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT hld_org_units_pkey PRIMARY KEY (id);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT x_bridge_hld_org_units__hld_org_units FOREIGN KEY (id) REFERENCES hld.org_units (id);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT x_bridge_hld_org_units_sto_warehouses_id__sto_warehouses FOREIGN KEY (sto_warehouses_id) REFERENCES sto.warehouses (id);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT x_bridge_hld_org_units_net_teams_id__net_teams FOREIGN KEY (net_teams_id) REFERENCES net.teams (id);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT x_bridge_hld_org_units_net_sites_id__net_sites FOREIGN KEY (net_sites_id) REFERENCES net.sites (id);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT x_bridge_hld_org_units_auc_offices_id__auc_offices FOREIGN KEY (auc_offices_id) REFERENCES auc.offices (id);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT x_bridge_hld_org_units_auc_departments_id__auc_departments FOREIGN KEY (auc_departments_id) REFERENCES auc.departments (id);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT x_bridge_hld_org_units_sup_sites_id__sup_sites FOREIGN KEY (sup_sites_id) REFERENCES sup.sites (id);
ALTER TABLE bridge.hld_org_units ADD CONSTRAINT hld_org_units_one_check CHECK (num_nonnulls(sto_warehouses_id, net_teams_id, net_sites_id, auc_offices_id, auc_departments_id, sup_sites_id) = 1);
CREATE INDEX xi_bridge_hld_org_units_sto_warehouses_id ON bridge.hld_org_units (sto_warehouses_id) WHERE sto_warehouses_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_org_units_net_teams_id ON bridge.hld_org_units (net_teams_id) WHERE net_teams_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_org_units_net_sites_id ON bridge.hld_org_units (net_sites_id) WHERE net_sites_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_org_units_auc_offices_id ON bridge.hld_org_units (auc_offices_id) WHERE auc_offices_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_org_units_auc_departments_id ON bridge.hld_org_units (auc_departments_id) WHERE auc_departments_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_org_units_sup_sites_id ON bridge.hld_org_units (sup_sites_id) WHERE sup_sites_id IS NOT NULL;

-- bridge.hld_timesheets — hld.timesheets.source_key: 2 целей
CREATE TABLE bridge.hld_timesheets (
    employee_id integer NOT NULL,
    day date NOT NULL,
    net_oncall_shifts_id integer,
    sup_shifts_id bigint
);
COMMENT ON TABLE bridge.hld_timesheets IS 'Мост hld.timesheets.source_key: строка источника → строка цели; дуга — столбец на цель; строки нет — цель не найдена (число — в meta.link_report)';
COMMENT ON COLUMN bridge.hld_timesheets.employee_id IS 'Ключ строки hld.timesheets';
COMMENT ON COLUMN bridge.hld_timesheets.day IS 'Ключ строки hld.timesheets';
COMMENT ON COLUMN bridge.hld_timesheets.net_oncall_shifts_id IS 'net.oncall_shifts.id: дежурство инженера — доплата в табеле';
COMMENT ON COLUMN bridge.hld_timesheets.sup_shifts_id IS 'sup.shifts.id: табель операторов — факт смен sup (в s1 sup не подключён — не измерено)';
-- hld.timesheets.source_key>net.oncall_shifts · fk_input · when dataset=net-data-v1 source_table=oncall_shifts
SELECT meta.bridge_arc('hld.timesheets.source_key>net.oncall_shifts',
  $q$SELECT count(*) FROM hld.timesheets s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'oncall_shifts' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_timesheets (employee_id, day, net_oncall_shifts_id) SELECT s.employee_id, s.day, t.id FROM hld.timesheets s JOIN net.oncall_shifts t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'net-data-v1' AND s.source_table = 'oncall_shifts' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.timesheets s WHERE s.dataset = 'net-data-v1' AND s.source_table = 'oncall_shifts' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_timesheets x WHERE x.employee_id = s.employee_id AND x.day = s.day AND x.net_oncall_shifts_id IS NOT NULL)$q$);
-- hld.timesheets.source_key>sup.shifts · fk_input · when dataset=sup-data-v1 source_table=shifts
SELECT meta.bridge_arc('hld.timesheets.source_key>sup.shifts',
  $q$SELECT count(*) FROM hld.timesheets s WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'shifts' AND s.source_key IS NOT NULL$q$,
  $q$INSERT INTO bridge.hld_timesheets (employee_id, day, sup_shifts_id) SELECT s.employee_id, s.day, t.id FROM hld.timesheets s JOIN sup.shifts t ON t.id = CASE WHEN s.source_key ~ '^[0-9]{1,18}$' THEN s.source_key::bigint END WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'shifts' AND s.source_key IS NOT NULL$q$,
  $q$SELECT s.source_key::text FROM hld.timesheets s WHERE s.dataset = 'sup-data-v1' AND s.source_table = 'shifts' AND s.source_key IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bridge.hld_timesheets x WHERE x.employee_id = s.employee_id AND x.day = s.day AND x.sup_shifts_id IS NOT NULL)$q$);
-- строк с заполненной ссылкой и из них — не подошли ни одной дуге
SELECT meta.bridge_rest('hld_timesheets', 'hld.timesheets.source_key', $q$SELECT count(*), count(*) FILTER (WHERE (s.dataset = 'net-data-v1' AND s.source_table = 'oncall_shifts' AND s.source_key IS NOT NULL) IS NOT TRUE AND (s.dataset = 'sup-data-v1' AND s.source_table = 'shifts' AND s.source_key IS NOT NULL) IS NOT TRUE) FROM hld.timesheets s WHERE s.source_key IS NOT NULL$q$);
ALTER TABLE bridge.hld_timesheets ADD CONSTRAINT hld_timesheets_pkey PRIMARY KEY (employee_id, day);
ALTER TABLE bridge.hld_timesheets ADD CONSTRAINT x_bridge_hld_timesheets__hld_timesheets FOREIGN KEY (employee_id, day) REFERENCES hld.timesheets (employee_id, day);
ALTER TABLE bridge.hld_timesheets ADD CONSTRAINT x_bridge_hld_timesheets_net_oncall_shifts_id__net_oncall_shifts FOREIGN KEY (net_oncall_shifts_id) REFERENCES net.oncall_shifts (id);
ALTER TABLE bridge.hld_timesheets ADD CONSTRAINT x_bridge_hld_timesheets_sup_shifts_id__sup_shifts FOREIGN KEY (sup_shifts_id) REFERENCES sup.shifts (id);
ALTER TABLE bridge.hld_timesheets ADD CONSTRAINT hld_timesheets_one_check CHECK (num_nonnulls(net_oncall_shifts_id, sup_shifts_id) = 1);
CREATE INDEX xi_bridge_hld_timesheets_net_oncall_shifts_id ON bridge.hld_timesheets (net_oncall_shifts_id) WHERE net_oncall_shifts_id IS NOT NULL;
CREATE INDEX xi_bridge_hld_timesheets_sup_shifts_id ON bridge.hld_timesheets (sup_shifts_id) WHERE sup_shifts_id IS NOT NULL;

-- ======================================================================
-- mdm: истина «кто есть кто» (sup.person_records) и золотые записи (sup.golden_members) ↔ запись бренда

CREATE TABLE mdm.truth_sto (record_id bigint NOT NULL, person_id bigint NOT NULL, sto_customers_id integer NOT NULL, evidence text NOT NULL, evidence_key text);
COMMENT ON TABLE mdm.truth_sto IS 'Истина: человек sup.persons ↔ запись sto.customers (через sup.mdm_records), с доказательством';
INSERT INTO mdm.truth_sto SELECT p.record_id, p.person_id, b.sto_customers_id, p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id WHERE b.sto_customers_id IS NOT NULL;
ALTER TABLE mdm.truth_sto ADD CONSTRAINT truth_sto_pkey PRIMARY KEY (record_id);
ALTER TABLE mdm.truth_sto ADD CONSTRAINT x_mdm_truth_sto_record_id__sup_mdm_records FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);
ALTER TABLE mdm.truth_sto ADD CONSTRAINT x_mdm_truth_sto_person_id__sup_persons FOREIGN KEY (person_id) REFERENCES sup.persons (id);
ALTER TABLE mdm.truth_sto ADD CONSTRAINT x_mdm_truth_sto_sto_customers_id__sto_customers FOREIGN KEY (sto_customers_id) REFERENCES sto.customers (id);
CREATE INDEX xi_mdm_truth_sto_person_id ON mdm.truth_sto (person_id);
CREATE INDEX xi_mdm_truth_sto_sto_customers_id ON mdm.truth_sto (sto_customers_id);
CREATE TABLE mdm.golden_sto (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, sto_customers_id integer NOT NULL);
COMMENT ON TABLE mdm.golden_sto IS 'Наблюдение: золотая запись sup.golden_customers ↔ запись sto.customers (sup.golden_members: с, по, как)';
INSERT INTO mdm.golden_sto SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, b.sto_customers_id FROM sup.golden_members g JOIN bridge.sup_mdm_records b ON b.id = g.record_id WHERE b.sto_customers_id IS NOT NULL;
ALTER TABLE mdm.golden_sto ADD CONSTRAINT golden_sto_pkey PRIMARY KEY (record_id, valid_from);
ALTER TABLE mdm.golden_sto ADD CONSTRAINT x_mdm_golden_sto_record_id_valid_from__sup_golden_members FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);
ALTER TABLE mdm.golden_sto ADD CONSTRAINT x_mdm_golden_sto_golden_id__sup_golden_customers FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);
ALTER TABLE mdm.golden_sto ADD CONSTRAINT x_mdm_golden_sto_sto_customers_id__sto_customers FOREIGN KEY (sto_customers_id) REFERENCES sto.customers (id);
CREATE INDEX xi_mdm_golden_sto_golden_id ON mdm.golden_sto (golden_id);
CREATE INDEX xi_mdm_golden_sto_sto_customers_id ON mdm.golden_sto (sto_customers_id);

CREATE TABLE mdm.truth_bnk (record_id bigint NOT NULL, person_id bigint NOT NULL, bnk_clients_id bigint NOT NULL, evidence text NOT NULL, evidence_key text);
COMMENT ON TABLE mdm.truth_bnk IS 'Истина: человек sup.persons ↔ запись bnk.clients (через sup.mdm_records), с доказательством';
INSERT INTO mdm.truth_bnk SELECT p.record_id, p.person_id, b.bnk_clients_id, p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id WHERE b.bnk_clients_id IS NOT NULL;
ALTER TABLE mdm.truth_bnk ADD CONSTRAINT truth_bnk_pkey PRIMARY KEY (record_id);
ALTER TABLE mdm.truth_bnk ADD CONSTRAINT x_mdm_truth_bnk_record_id__sup_mdm_records FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);
ALTER TABLE mdm.truth_bnk ADD CONSTRAINT x_mdm_truth_bnk_person_id__sup_persons FOREIGN KEY (person_id) REFERENCES sup.persons (id);
ALTER TABLE mdm.truth_bnk ADD CONSTRAINT x_mdm_truth_bnk_bnk_clients_id__bnk_clients FOREIGN KEY (bnk_clients_id) REFERENCES bnk.clients (id);
CREATE INDEX xi_mdm_truth_bnk_person_id ON mdm.truth_bnk (person_id);
CREATE INDEX xi_mdm_truth_bnk_bnk_clients_id ON mdm.truth_bnk (bnk_clients_id);
CREATE TABLE mdm.golden_bnk (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, bnk_clients_id bigint NOT NULL);
COMMENT ON TABLE mdm.golden_bnk IS 'Наблюдение: золотая запись sup.golden_customers ↔ запись bnk.clients (sup.golden_members: с, по, как)';
INSERT INTO mdm.golden_bnk SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, b.bnk_clients_id FROM sup.golden_members g JOIN bridge.sup_mdm_records b ON b.id = g.record_id WHERE b.bnk_clients_id IS NOT NULL;
ALTER TABLE mdm.golden_bnk ADD CONSTRAINT golden_bnk_pkey PRIMARY KEY (record_id, valid_from);
ALTER TABLE mdm.golden_bnk ADD CONSTRAINT x_mdm_golden_bnk_record_id_valid_from__sup_golden_members FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);
ALTER TABLE mdm.golden_bnk ADD CONSTRAINT x_mdm_golden_bnk_golden_id__sup_golden_customers FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);
ALTER TABLE mdm.golden_bnk ADD CONSTRAINT x_mdm_golden_bnk_bnk_clients_id__bnk_clients FOREIGN KEY (bnk_clients_id) REFERENCES bnk.clients (id);
CREATE INDEX xi_mdm_golden_bnk_golden_id ON mdm.golden_bnk (golden_id);
CREATE INDEX xi_mdm_golden_bnk_bnk_clients_id ON mdm.golden_bnk (bnk_clients_id);

CREATE TABLE mdm.truth_crp (record_id bigint NOT NULL, person_id bigint NOT NULL, crp_users_id bigint NOT NULL, evidence text NOT NULL, evidence_key text);
COMMENT ON TABLE mdm.truth_crp IS 'Истина: человек sup.persons ↔ запись crp.users (через sup.mdm_records), с доказательством';
INSERT INTO mdm.truth_crp SELECT p.record_id, p.person_id, b.crp_users_id, p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id WHERE b.crp_users_id IS NOT NULL;
ALTER TABLE mdm.truth_crp ADD CONSTRAINT truth_crp_pkey PRIMARY KEY (record_id);
ALTER TABLE mdm.truth_crp ADD CONSTRAINT x_mdm_truth_crp_record_id__sup_mdm_records FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);
ALTER TABLE mdm.truth_crp ADD CONSTRAINT x_mdm_truth_crp_person_id__sup_persons FOREIGN KEY (person_id) REFERENCES sup.persons (id);
ALTER TABLE mdm.truth_crp ADD CONSTRAINT x_mdm_truth_crp_crp_users_id__crp_users FOREIGN KEY (crp_users_id) REFERENCES crp.users (id);
CREATE INDEX xi_mdm_truth_crp_person_id ON mdm.truth_crp (person_id);
CREATE INDEX xi_mdm_truth_crp_crp_users_id ON mdm.truth_crp (crp_users_id);
CREATE TABLE mdm.golden_crp (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, crp_users_id bigint NOT NULL);
COMMENT ON TABLE mdm.golden_crp IS 'Наблюдение: золотая запись sup.golden_customers ↔ запись crp.users (sup.golden_members: с, по, как)';
INSERT INTO mdm.golden_crp SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, b.crp_users_id FROM sup.golden_members g JOIN bridge.sup_mdm_records b ON b.id = g.record_id WHERE b.crp_users_id IS NOT NULL;
ALTER TABLE mdm.golden_crp ADD CONSTRAINT golden_crp_pkey PRIMARY KEY (record_id, valid_from);
ALTER TABLE mdm.golden_crp ADD CONSTRAINT x_mdm_golden_crp_record_id_valid_from__sup_golden_members FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);
ALTER TABLE mdm.golden_crp ADD CONSTRAINT x_mdm_golden_crp_golden_id__sup_golden_customers FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);
ALTER TABLE mdm.golden_crp ADD CONSTRAINT x_mdm_golden_crp_crp_users_id__crp_users FOREIGN KEY (crp_users_id) REFERENCES crp.users (id);
CREATE INDEX xi_mdm_golden_crp_golden_id ON mdm.golden_crp (golden_id);
CREATE INDEX xi_mdm_golden_crp_crp_users_id ON mdm.golden_crp (crp_users_id);

CREATE TABLE mdm.truth_gam (record_id bigint NOT NULL, person_id bigint NOT NULL, gam_players_id integer NOT NULL, evidence text NOT NULL, evidence_key text);
COMMENT ON TABLE mdm.truth_gam IS 'Истина: человек sup.persons ↔ запись gam.players (через sup.mdm_records), с доказательством';
INSERT INTO mdm.truth_gam SELECT p.record_id, p.person_id, b.gam_players_id, p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id WHERE b.gam_players_id IS NOT NULL;
ALTER TABLE mdm.truth_gam ADD CONSTRAINT truth_gam_pkey PRIMARY KEY (record_id);
ALTER TABLE mdm.truth_gam ADD CONSTRAINT x_mdm_truth_gam_record_id__sup_mdm_records FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);
ALTER TABLE mdm.truth_gam ADD CONSTRAINT x_mdm_truth_gam_person_id__sup_persons FOREIGN KEY (person_id) REFERENCES sup.persons (id);
ALTER TABLE mdm.truth_gam ADD CONSTRAINT x_mdm_truth_gam_gam_players_id__gam_players FOREIGN KEY (gam_players_id) REFERENCES gam.players (id);
CREATE INDEX xi_mdm_truth_gam_person_id ON mdm.truth_gam (person_id);
CREATE INDEX xi_mdm_truth_gam_gam_players_id ON mdm.truth_gam (gam_players_id);
CREATE TABLE mdm.golden_gam (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, gam_players_id integer NOT NULL);
COMMENT ON TABLE mdm.golden_gam IS 'Наблюдение: золотая запись sup.golden_customers ↔ запись gam.players (sup.golden_members: с, по, как)';
INSERT INTO mdm.golden_gam SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, b.gam_players_id FROM sup.golden_members g JOIN bridge.sup_mdm_records b ON b.id = g.record_id WHERE b.gam_players_id IS NOT NULL;
ALTER TABLE mdm.golden_gam ADD CONSTRAINT golden_gam_pkey PRIMARY KEY (record_id, valid_from);
ALTER TABLE mdm.golden_gam ADD CONSTRAINT x_mdm_golden_gam_record_id_valid_from__sup_golden_members FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);
ALTER TABLE mdm.golden_gam ADD CONSTRAINT x_mdm_golden_gam_golden_id__sup_golden_customers FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);
ALTER TABLE mdm.golden_gam ADD CONSTRAINT x_mdm_golden_gam_gam_players_id__gam_players FOREIGN KEY (gam_players_id) REFERENCES gam.players (id);
CREATE INDEX xi_mdm_golden_gam_golden_id ON mdm.golden_gam (golden_id);
CREATE INDEX xi_mdm_golden_gam_gam_players_id ON mdm.golden_gam (gam_players_id);

CREATE TABLE mdm.truth_auc (record_id bigint NOT NULL, person_id bigint NOT NULL, auc_clients_id integer NOT NULL, evidence text NOT NULL, evidence_key text);
COMMENT ON TABLE mdm.truth_auc IS 'Истина: человек sup.persons ↔ запись auc.clients (через sup.mdm_records), с доказательством';
INSERT INTO mdm.truth_auc SELECT p.record_id, p.person_id, b.auc_clients_id, p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id WHERE b.auc_clients_id IS NOT NULL;
ALTER TABLE mdm.truth_auc ADD CONSTRAINT truth_auc_pkey PRIMARY KEY (record_id);
ALTER TABLE mdm.truth_auc ADD CONSTRAINT x_mdm_truth_auc_record_id__sup_mdm_records FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);
ALTER TABLE mdm.truth_auc ADD CONSTRAINT x_mdm_truth_auc_person_id__sup_persons FOREIGN KEY (person_id) REFERENCES sup.persons (id);
ALTER TABLE mdm.truth_auc ADD CONSTRAINT x_mdm_truth_auc_auc_clients_id__auc_clients FOREIGN KEY (auc_clients_id) REFERENCES auc.clients (id);
CREATE INDEX xi_mdm_truth_auc_person_id ON mdm.truth_auc (person_id);
CREATE INDEX xi_mdm_truth_auc_auc_clients_id ON mdm.truth_auc (auc_clients_id);
CREATE TABLE mdm.golden_auc (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, auc_clients_id integer NOT NULL);
COMMENT ON TABLE mdm.golden_auc IS 'Наблюдение: золотая запись sup.golden_customers ↔ запись auc.clients (sup.golden_members: с, по, как)';
INSERT INTO mdm.golden_auc SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, b.auc_clients_id FROM sup.golden_members g JOIN bridge.sup_mdm_records b ON b.id = g.record_id WHERE b.auc_clients_id IS NOT NULL;
ALTER TABLE mdm.golden_auc ADD CONSTRAINT golden_auc_pkey PRIMARY KEY (record_id, valid_from);
ALTER TABLE mdm.golden_auc ADD CONSTRAINT x_mdm_golden_auc_record_id_valid_from__sup_golden_members FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);
ALTER TABLE mdm.golden_auc ADD CONSTRAINT x_mdm_golden_auc_golden_id__sup_golden_customers FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);
ALTER TABLE mdm.golden_auc ADD CONSTRAINT x_mdm_golden_auc_auc_clients_id__auc_clients FOREIGN KEY (auc_clients_id) REFERENCES auc.clients (id);
CREATE INDEX xi_mdm_golden_auc_golden_id ON mdm.golden_auc (golden_id);
CREATE INDEX xi_mdm_golden_auc_auc_clients_id ON mdm.golden_auc (auc_clients_id);

CREATE TABLE mdm.truth_spt (record_id bigint NOT NULL, person_id bigint NOT NULL, spt_fans_id integer NOT NULL, evidence text NOT NULL, evidence_key text);
COMMENT ON TABLE mdm.truth_spt IS 'Истина: человек sup.persons ↔ запись spt.fans (через sup.mdm_records), с доказательством';
INSERT INTO mdm.truth_spt SELECT p.record_id, p.person_id, b.spt_fans_id, p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id WHERE b.spt_fans_id IS NOT NULL;
ALTER TABLE mdm.truth_spt ADD CONSTRAINT truth_spt_pkey PRIMARY KEY (record_id);
ALTER TABLE mdm.truth_spt ADD CONSTRAINT x_mdm_truth_spt_record_id__sup_mdm_records FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);
ALTER TABLE mdm.truth_spt ADD CONSTRAINT x_mdm_truth_spt_person_id__sup_persons FOREIGN KEY (person_id) REFERENCES sup.persons (id);
ALTER TABLE mdm.truth_spt ADD CONSTRAINT x_mdm_truth_spt_spt_fans_id__spt_fans FOREIGN KEY (spt_fans_id) REFERENCES spt.fans (id);
CREATE INDEX xi_mdm_truth_spt_person_id ON mdm.truth_spt (person_id);
CREATE INDEX xi_mdm_truth_spt_spt_fans_id ON mdm.truth_spt (spt_fans_id);
CREATE TABLE mdm.golden_spt (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, spt_fans_id integer NOT NULL);
COMMENT ON TABLE mdm.golden_spt IS 'Наблюдение: золотая запись sup.golden_customers ↔ запись spt.fans (sup.golden_members: с, по, как)';
INSERT INTO mdm.golden_spt SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, b.spt_fans_id FROM sup.golden_members g JOIN bridge.sup_mdm_records b ON b.id = g.record_id WHERE b.spt_fans_id IS NOT NULL;
ALTER TABLE mdm.golden_spt ADD CONSTRAINT golden_spt_pkey PRIMARY KEY (record_id, valid_from);
ALTER TABLE mdm.golden_spt ADD CONSTRAINT x_mdm_golden_spt_record_id_valid_from__sup_golden_members FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);
ALTER TABLE mdm.golden_spt ADD CONSTRAINT x_mdm_golden_spt_golden_id__sup_golden_customers FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);
ALTER TABLE mdm.golden_spt ADD CONSTRAINT x_mdm_golden_spt_spt_fans_id__spt_fans FOREIGN KEY (spt_fans_id) REFERENCES spt.fans (id);
CREATE INDEX xi_mdm_golden_spt_golden_id ON mdm.golden_spt (golden_id);
CREATE INDEX xi_mdm_golden_spt_spt_fans_id ON mdm.golden_spt (spt_fans_id);

CREATE TABLE mdm.truth_mov (record_id bigint NOT NULL, person_id bigint NOT NULL, mov_users_id integer NOT NULL, evidence text NOT NULL, evidence_key text);
COMMENT ON TABLE mdm.truth_mov IS 'Истина: человек sup.persons ↔ запись mov.users (через sup.mdm_records), с доказательством';
INSERT INTO mdm.truth_mov SELECT p.record_id, p.person_id, b.mov_users_id, p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id WHERE b.mov_users_id IS NOT NULL;
ALTER TABLE mdm.truth_mov ADD CONSTRAINT truth_mov_pkey PRIMARY KEY (record_id);
ALTER TABLE mdm.truth_mov ADD CONSTRAINT x_mdm_truth_mov_record_id__sup_mdm_records FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);
ALTER TABLE mdm.truth_mov ADD CONSTRAINT x_mdm_truth_mov_person_id__sup_persons FOREIGN KEY (person_id) REFERENCES sup.persons (id);
ALTER TABLE mdm.truth_mov ADD CONSTRAINT x_mdm_truth_mov_mov_users_id__mov_users FOREIGN KEY (mov_users_id) REFERENCES mov.users (id);
CREATE INDEX xi_mdm_truth_mov_person_id ON mdm.truth_mov (person_id);
CREATE INDEX xi_mdm_truth_mov_mov_users_id ON mdm.truth_mov (mov_users_id);
CREATE TABLE mdm.golden_mov (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, mov_users_id integer NOT NULL);
COMMENT ON TABLE mdm.golden_mov IS 'Наблюдение: золотая запись sup.golden_customers ↔ запись mov.users (sup.golden_members: с, по, как)';
INSERT INTO mdm.golden_mov SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, b.mov_users_id FROM sup.golden_members g JOIN bridge.sup_mdm_records b ON b.id = g.record_id WHERE b.mov_users_id IS NOT NULL;
ALTER TABLE mdm.golden_mov ADD CONSTRAINT golden_mov_pkey PRIMARY KEY (record_id, valid_from);
ALTER TABLE mdm.golden_mov ADD CONSTRAINT x_mdm_golden_mov_record_id_valid_from__sup_golden_members FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);
ALTER TABLE mdm.golden_mov ADD CONSTRAINT x_mdm_golden_mov_golden_id__sup_golden_customers FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);
ALTER TABLE mdm.golden_mov ADD CONSTRAINT x_mdm_golden_mov_mov_users_id__mov_users FOREIGN KEY (mov_users_id) REFERENCES mov.users (id);
CREATE INDEX xi_mdm_golden_mov_golden_id ON mdm.golden_mov (golden_id);
CREATE INDEX xi_mdm_golden_mov_mov_users_id ON mdm.golden_mov (mov_users_id);

CREATE TABLE mdm.truth_air (record_id bigint NOT NULL, person_id bigint NOT NULL, air_bookings_book_ref text NOT NULL, evidence text NOT NULL, evidence_key text);
COMMENT ON TABLE mdm.truth_air IS 'Истина: человек sup.persons ↔ запись air.bookings (через sup.mdm_records), с доказательством';
INSERT INTO mdm.truth_air SELECT p.record_id, p.person_id, b.air_bookings_book_ref, p.evidence, p.evidence_key FROM sup.person_records p JOIN bridge.sup_mdm_records b ON b.id = p.record_id WHERE b.air_bookings_book_ref IS NOT NULL;
ALTER TABLE mdm.truth_air ADD CONSTRAINT truth_air_pkey PRIMARY KEY (record_id);
ALTER TABLE mdm.truth_air ADD CONSTRAINT x_mdm_truth_air_record_id__sup_mdm_records FOREIGN KEY (record_id) REFERENCES sup.mdm_records (id);
ALTER TABLE mdm.truth_air ADD CONSTRAINT x_mdm_truth_air_person_id__sup_persons FOREIGN KEY (person_id) REFERENCES sup.persons (id);
ALTER TABLE mdm.truth_air ADD CONSTRAINT x_mdm_truth_air_air_bookings_book_ref__air_bookings FOREIGN KEY (air_bookings_book_ref) REFERENCES air.bookings (book_ref);
CREATE INDEX xi_mdm_truth_air_person_id ON mdm.truth_air (person_id);
CREATE INDEX xi_mdm_truth_air_air_bookings_book_ref ON mdm.truth_air (air_bookings_book_ref);
CREATE TABLE mdm.golden_air (record_id bigint NOT NULL, valid_from timestamptz NOT NULL, golden_id bigint NOT NULL, valid_to timestamptz, how text NOT NULL, air_bookings_book_ref text NOT NULL);
COMMENT ON TABLE mdm.golden_air IS 'Наблюдение: золотая запись sup.golden_customers ↔ запись air.bookings (sup.golden_members: с, по, как)';
INSERT INTO mdm.golden_air SELECT g.record_id, g.valid_from, g.golden_id, g.valid_to, g.how, b.air_bookings_book_ref FROM sup.golden_members g JOIN bridge.sup_mdm_records b ON b.id = g.record_id WHERE b.air_bookings_book_ref IS NOT NULL;
ALTER TABLE mdm.golden_air ADD CONSTRAINT golden_air_pkey PRIMARY KEY (record_id, valid_from);
ALTER TABLE mdm.golden_air ADD CONSTRAINT x_mdm_golden_air_record_id_valid_from__sup_golden_members FOREIGN KEY (record_id, valid_from) REFERENCES sup.golden_members (record_id, valid_from);
ALTER TABLE mdm.golden_air ADD CONSTRAINT x_mdm_golden_air_golden_id__sup_golden_customers FOREIGN KEY (golden_id) REFERENCES sup.golden_customers (id);
ALTER TABLE mdm.golden_air ADD CONSTRAINT x_mdm_golden_air_air_bookings_book_ref__air_bookings FOREIGN KEY (air_bookings_book_ref) REFERENCES air.bookings (book_ref);
CREATE INDEX xi_mdm_golden_air_golden_id ON mdm.golden_air (golden_id);
CREATE INDEX xi_mdm_golden_air_air_bookings_book_ref ON mdm.golden_air (air_bookings_book_ref);

-- отчёт по строкам описи world = mdm: строк «откуда», найдено (у человека есть запись цели)
-- mov.users.id>sto.customers~truth · truth_sup
SELECT meta.count_link('mov.users.id>sto.customers~truth', $q$SELECT count(*) FROM mdm.truth_mov$q$, $q$SELECT count(*) FROM mdm.truth_mov a WHERE EXISTS (SELECT 1 FROM mdm.truth_sto b WHERE b.person_id = a.person_id)$q$);
-- gam.players.id>mov.users~truth · truth_sup
SELECT meta.count_link('gam.players.id>mov.users~truth', $q$SELECT count(*) FROM mdm.truth_gam$q$, $q$SELECT count(*) FROM mdm.truth_gam a WHERE EXISTS (SELECT 1 FROM mdm.truth_mov b WHERE b.person_id = a.person_id)$q$);
-- spt.fans.id>sto.customers~truth · truth_sup
SELECT meta.count_link('spt.fans.id>sto.customers~truth', $q$SELECT count(*) FROM mdm.truth_spt$q$, $q$SELECT count(*) FROM mdm.truth_spt a WHERE EXISTS (SELECT 1 FROM mdm.truth_sto b WHERE b.person_id = a.person_id)$q$);
-- bnk.clients.id>sto.customers~truth · truth_sup
SELECT meta.count_link('bnk.clients.id>sto.customers~truth', $q$SELECT count(*) FROM mdm.truth_bnk$q$, $q$SELECT count(*) FROM mdm.truth_bnk a WHERE EXISTS (SELECT 1 FROM mdm.truth_sto b WHERE b.person_id = a.person_id)$q$);
-- bnk.clients.id>mov.users~truth · truth_sup
SELECT meta.count_link('bnk.clients.id>mov.users~truth', $q$SELECT count(*) FROM mdm.truth_bnk$q$, $q$SELECT count(*) FROM mdm.truth_bnk a WHERE EXISTS (SELECT 1 FROM mdm.truth_mov b WHERE b.person_id = a.person_id)$q$);
-- bnk.clients.id>air.bookings~truth · truth_sup
SELECT meta.count_link('bnk.clients.id>air.bookings~truth', $q$SELECT count(*) FROM mdm.truth_bnk$q$, $q$SELECT count(*) FROM mdm.truth_bnk a WHERE EXISTS (SELECT 1 FROM mdm.truth_air b WHERE b.person_id = a.person_id)$q$);
-- crp.users.id>bnk.clients~truth · truth_sup
SELECT meta.count_link('crp.users.id>bnk.clients~truth', $q$SELECT count(*) FROM mdm.truth_crp$q$, $q$SELECT count(*) FROM mdm.truth_crp a WHERE EXISTS (SELECT 1 FROM mdm.truth_bnk b WHERE b.person_id = a.person_id)$q$);
-- sup.person_records.bank_store_ref>bnk.clients · truth_sup
SELECT meta.count_link('sup.person_records.bank_store_ref>bnk.clients', $q$SELECT count(*) FROM sup.person_records p WHERE p.evidence IN ('bank_store_ref', 'bank_store_attr')$q$, $q$SELECT count(*) FROM sup.person_records p JOIN mdm.truth_bnk t ON t.record_id = p.record_id WHERE p.evidence IN ('bank_store_ref', 'bank_store_attr')$q$);
-- sup.person_records.bank_movie_ref>bnk.clients · truth_sup
SELECT meta.count_link('sup.person_records.bank_movie_ref>bnk.clients', $q$SELECT count(*) FROM sup.person_records p WHERE p.evidence IN ('bank_movie_ref', 'bank_movie_attr')$q$, $q$SELECT count(*) FROM sup.person_records p JOIN mdm.truth_bnk t ON t.record_id = p.record_id WHERE p.evidence IN ('bank_movie_ref', 'bank_movie_attr')$q$);
-- sup.person_records.bank_air_ref>bnk.clients · truth_sup
SELECT meta.count_link('sup.person_records.bank_air_ref>bnk.clients', $q$SELECT count(*) FROM sup.person_records p WHERE p.evidence IN ('bank_air_ref')$q$, $q$SELECT count(*) FROM sup.person_records p JOIN mdm.truth_bnk t ON t.record_id = p.record_id WHERE p.evidence IN ('bank_air_ref')$q$);
-- sup.person_records.movie_code>mov.users · truth_sup
SELECT meta.count_link('sup.person_records.movie_code>mov.users', $q$SELECT count(*) FROM sup.person_records p WHERE p.evidence IN ('movie_code')$q$, $q$SELECT count(*) FROM sup.person_records p JOIN mdm.truth_mov t ON t.record_id = p.record_id WHERE p.evidence IN ('movie_code')$q$);
-- sup.person_records.game_link>gam.players · truth_sup
SELECT meta.count_link('sup.person_records.game_link>gam.players', $q$SELECT count(*) FROM sup.person_records p WHERE p.evidence IN ('game_link')$q$, $q$SELECT count(*) FROM sup.person_records p JOIN mdm.truth_gam t ON t.record_id = p.record_id WHERE p.evidence IN ('game_link')$q$);
-- sup.person_records.sport_rule>spt.fans · truth_sup
SELECT meta.count_link('sup.person_records.sport_rule>spt.fans', $q$SELECT count(*) FROM sup.person_records p WHERE p.evidence IN ('sport_rule')$q$, $q$SELECT count(*) FROM sup.person_records p JOIN mdm.truth_spt t ON t.record_id = p.record_id WHERE p.evidence IN ('sport_rule')$q$);
-- sup.person_records.crypto_rule>crp.users · truth_sup
SELECT meta.count_link('sup.person_records.crypto_rule>crp.users', $q$SELECT count(*) FROM sup.person_records p WHERE p.evidence IN ('crypto_rule')$q$, $q$SELECT count(*) FROM sup.person_records p JOIN mdm.truth_crp t ON t.record_id = p.record_id WHERE p.evidence IN ('crypto_rule')$q$);

-- ======================================================================
-- Срез: люди среза и их записи (истина sup — только у зёрен; у касаний строк sup.persons нет)
ALTER TABLE slice.slice_records ADD CONSTRAINT x_slice_slice_records_person_id__slice_slice_persons FOREIGN KEY (person_id) REFERENCES slice.slice_persons (person_id);
CREATE INDEX xi_slice_slice_records_person_id ON slice.slice_records (person_id);

SELECT meta.finish();
COMMIT;
\endif
