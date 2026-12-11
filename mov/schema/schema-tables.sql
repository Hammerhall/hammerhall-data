-- mov-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.
-- Сырые нагрузки — jsonb; в TSV они — компактный JSON одной строкой (без пробелов и обратной косой).

-- ======================================================================
-- Кино: фильмы и жанры, актёры и роли, режиссёры, страны и языки фильмов

CREATE TABLE genres (
    id   integer NOT NULL,
    name text NOT NULL
);
COMMENT ON TABLE genres IS 'Жанры: словарь из 24 жанров (id и названия — как в прежнем наборе фильмов)';
COMMENT ON COLUMN genres.id IS 'Жанр';
COMMENT ON COLUMN genres.name IS 'Название по-английски';

CREATE TABLE movies (
    id             integer NOT NULL,
    title          text NOT NULL,
    title_ru       text,
    year           smallint NOT NULL,
    release_date   date,
    runtime        integer,
    rank           numeric(3,1) NOT NULL,
    budget_usd     bigint,
    box_office_usd bigint
);
COMMENT ON TABLE movies IS 'Фильмы Wikidata: художественные, короткометражные, анимационные, документальные, телефильмы, немые — без фильмов для взрослых; с годом выхода и названием';
COMMENT ON COLUMN movies.id IS 'Фильм — номер элемента Wikidata (Q42 → 42)';
COMMENT ON COLUMN movies.title IS 'Название: метка en, иначе mul, иначе P1476, иначе метка запасного языка, иначе метка ru, иначе метка на любом языке';
COMMENT ON COLUMN movies.title_ru IS 'Название по-русски (метка ru)';
COMMENT ON COLUMN movies.year IS 'Год выхода: самая ранняя дата P577 с точностью не ниже года; нет — P1191, P571, P2754';
COMMENT ON COLUMN movies.release_date IS 'Дата выхода: самая ранняя дата P577 с точностью до дня';
COMMENT ON COLUMN movies.runtime IS 'Хронометраж, минуты (P2047)';
COMMENT ON COLUMN movies.rank IS 'Рейтинг 1.0–9.9 — синтетический: из открытых признаков Wikidata и шума от seed, не оценка качества';
COMMENT ON COLUMN movies.budget_usd IS 'Бюджет, долларов США (P2130 в долларах США, наибольший из лучшего ранга)';
COMMENT ON COLUMN movies.box_office_usd IS 'Сборы, долларов США (P2142 в долларах США, наибольшие из лучшего ранга)';

CREATE TABLE actors (
    id         integer NOT NULL,
    first_name text,
    last_name  text NOT NULL,
    gender     text NOT NULL,
    name_ru    text
);
COMMENT ON TABLE actors IS 'Актёры: люди из состава (P161, P725) фильмов профиля';
COMMENT ON COLUMN actors.id IS 'Актёр — номер элемента Wikidata (он же — в people)';
COMMENT ON COLUMN actors.first_name IS 'Имя (у мононима — пусто)';
COMMENT ON COLUMN actors.last_name IS 'Фамилия (у мононима — имя целиком)';
COMMENT ON COLUMN actors.gender IS 'Пол: по P21, иначе по первому имени P735, иначе от seed и id: M, F';
COMMENT ON COLUMN actors.name_ru IS 'Имя по-русски (метка ru целиком)';

CREATE TABLE directors (
    id         integer NOT NULL,
    first_name text,
    last_name  text NOT NULL,
    name_ru    text
);
COMMENT ON TABLE directors IS 'Режиссёры: люди из P57 фильмов профиля';
COMMENT ON COLUMN directors.id IS 'Режиссёр — номер элемента Wikidata (он же — в people)';
COMMENT ON COLUMN directors.first_name IS 'Имя (у мононима — пусто)';
COMMENT ON COLUMN directors.last_name IS 'Фамилия (у мононима — имя целиком)';
COMMENT ON COLUMN directors.name_ru IS 'Имя по-русски (метка ru целиком)';

CREATE TABLE roles (
    actor_id integer NOT NULL,
    movie_id integer NOT NULL,
    role     text
);
COMMENT ON TABLE roles IS 'Роли: актёр в фильме; несколько ролей актёра в фильме — одной строкой через « / »';
COMMENT ON COLUMN roles.actor_id IS 'Актёр';
COMMENT ON COLUMN roles.movie_id IS 'Фильм';
COMMENT ON COLUMN roles.role IS 'Роль: P4633, иначе метка персонажа P453; нет — пусто';

CREATE TABLE movies_directors (
    director_id integer NOT NULL,
    movie_id    integer NOT NULL
);
COMMENT ON TABLE movies_directors IS 'Режиссёры фильмов (P57)';
COMMENT ON COLUMN movies_directors.director_id IS 'Режиссёр';
COMMENT ON COLUMN movies_directors.movie_id IS 'Фильм';

CREATE TABLE movies_genres (
    movie_id integer NOT NULL,
    genre_id integer NOT NULL
);
COMMENT ON TABLE movies_genres IS 'Жанры фильмов: по классу P31, хронометражу и P136 через якоря словаря';
COMMENT ON COLUMN movies_genres.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_genres.genre_id IS 'Жанр';

CREATE TABLE directors_genres (
    director_id integer NOT NULL,
    genre_id    integer NOT NULL,
    prob        numeric(5,4) NOT NULL
);
COMMENT ON TABLE directors_genres IS 'Жанры режиссёров: доля его фильмов профиля с жанром среди его фильмов с жанрами';
COMMENT ON COLUMN directors_genres.director_id IS 'Режиссёр';
COMMENT ON COLUMN directors_genres.genre_id IS 'Жанр';
COMMENT ON COLUMN directors_genres.prob IS 'Доля фильмов режиссёра с этим жанром, 4 знака';

CREATE TABLE movies_countries (
    movie_id     integer NOT NULL,
    country_code text NOT NULL
);
COMMENT ON TABLE movies_countries IS 'Страны фильмов (P495): код ISO 3166-1 alpha-3';
COMMENT ON COLUMN movies_countries.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_countries.country_code IS 'Страна — ISO 3166-1 alpha-3';

CREATE TABLE movies_languages (
    movie_id      integer NOT NULL,
    language_code text NOT NULL
);
COMMENT ON TABLE movies_languages IS 'Языки фильмов (P364): код ISO 639-1, иначе ISO 639-3';
COMMENT ON COLUMN movies_languages.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_languages.language_code IS 'Язык — ISO 639-1, иначе ISO 639-3';

-- ======================================================================
-- Люди: все люди фильмов профиля, их гражданство и съёмочные группы фильмов

CREATE TABLE people (
    id             integer NOT NULL,
    first_name     text,
    last_name      text NOT NULL,
    name_ru        text,
    gender         text,
    birth_date     date,
    birth_year     smallint,
    death_date     date,
    death_year     smallint,
    birth_city_id  integer,
    birth_place_id integer
);
COMMENT ON TABLE people IS 'Люди: актёры, режиссёры и съёмочная группа фильмов профиля — каждый один раз';
COMMENT ON COLUMN people.id IS 'Человек — номер элемента Wikidata';
COMMENT ON COLUMN people.first_name IS 'Имя (у мононима — пусто)';
COMMENT ON COLUMN people.last_name IS 'Фамилия (у мононима — имя целиком)';
COMMENT ON COLUMN people.name_ru IS 'Имя по-русски (метка ru целиком)';
COMMENT ON COLUMN people.gender IS 'Пол: по P21 (иное значение — пусто), иначе по первому имени P735, иначе от seed и id; у актёра — как в actors: M, F';
COMMENT ON COLUMN people.birth_date IS 'Дата рождения: самая ранняя P569 с точностью до дня';
COMMENT ON COLUMN people.birth_year IS 'Год рождения: самая ранняя P569 с точностью не ниже года';
COMMENT ON COLUMN people.death_date IS 'Дата смерти (P570) — при дате рождения не позже';
COMMENT ON COLUMN people.death_year IS 'Год смерти (P570) — при годе рождения не больше';
COMMENT ON COLUMN people.birth_city_id IS 'Город рождения — город места рождения (places.city_id): id города набора «Мир» (wld-data-v1, cities.id); связь мягкая, без внешнего ключа';
COMMENT ON COLUMN people.birth_place_id IS 'Место рождения — первое по номеру место P19 (с названием)';

CREATE TABLE people_countries (
    person_id    integer NOT NULL,
    country_code text NOT NULL
);
COMMENT ON TABLE people_countries IS 'Гражданство людей (P27): код ISO 3166-1 alpha-3';
COMMENT ON COLUMN people_countries.person_id IS 'Человек';
COMMENT ON COLUMN people_countries.country_code IS 'Страна — ISO 3166-1 alpha-3';

CREATE TABLE movies_crew (
    movie_id  integer NOT NULL,
    person_id integer NOT NULL,
    job       text NOT NULL
);
COMMENT ON TABLE movies_crew IS 'Съёмочные группы фильмов: сценаристы (P58), композиторы (P86), операторы (P344), продюсеры (P162), монтажёры (P1040)';
COMMENT ON COLUMN movies_crew.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_crew.person_id IS 'Человек';
COMMENT ON COLUMN movies_crew.job IS 'Должность: writer, composer, cinematographer, producer, editor';

-- ======================================================================
-- Студии и награды: студии и прокатчики, серии фильмов и продолжения, награды и номинации

CREATE TABLE companies (
    id           integer NOT NULL,
    name         text NOT NULL,
    name_ru      text,
    country_code text,
    hq_place_id  integer,
    hq_city_id   integer
);
COMMENT ON TABLE companies IS 'Студии (P272) и прокатчики (P750) фильмов профиля с названием';
COMMENT ON COLUMN companies.id IS 'Компания — номер элемента Wikidata';
COMMENT ON COLUMN companies.name IS 'Название: метка en, иначе mul';
COMMENT ON COLUMN companies.name_ru IS 'Название по-русски (метка ru)';
COMMENT ON COLUMN companies.country_code IS 'Страна (P17) — ISO 3166-1 alpha-3';
COMMENT ON COLUMN companies.hq_place_id IS 'Штаб-квартира — место P159 (первое по номеру, с названием)';
COMMENT ON COLUMN companies.hq_city_id IS 'Город штаб-квартиры — город места (places.city_id): id города набора «Мир» (wld-data-v1, cities.id); связь мягкая, без внешнего ключа';

CREATE TABLE movies_companies (
    movie_id   integer NOT NULL,
    company_id integer NOT NULL,
    role       text NOT NULL
);
COMMENT ON TABLE movies_companies IS 'Студии и прокатчики фильмов';
COMMENT ON COLUMN movies_companies.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_companies.company_id IS 'Компания';
COMMENT ON COLUMN movies_companies.role IS 'Роль: студия (P272) или прокатчик (P750): production, distribution';

CREATE TABLE series (
    id      integer NOT NULL,
    name    text NOT NULL,
    name_ru text
);
COMMENT ON TABLE series IS 'Серии фильмов (P179) фильмов профиля с названием';
COMMENT ON COLUMN series.id IS 'Серия — номер элемента Wikidata';
COMMENT ON COLUMN series.name IS 'Название: метка en, иначе mul';
COMMENT ON COLUMN series.name_ru IS 'Название по-русски (метка ru)';

CREATE TABLE movies_series (
    movie_id  integer NOT NULL,
    series_id integer NOT NULL,
    ordinal   integer
);
COMMENT ON TABLE movies_series IS 'Фильмы в сериях (P179) и номер в серии (P1545)';
COMMENT ON COLUMN movies_series.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_series.series_id IS 'Серия';
COMMENT ON COLUMN movies_series.ordinal IS 'Номер в серии: наименьшее целое P1545 от 1 до 10000';

CREATE TABLE movies_sequels (
    movie_id      integer NOT NULL,
    next_movie_id integer NOT NULL
);
COMMENT ON TABLE movies_sequels IS 'Продолжения: фильм и следующий за ним (P156 и обратное P155), оба — фильмы профиля';
COMMENT ON COLUMN movies_sequels.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_sequels.next_movie_id IS 'Следующий фильм';

CREATE TABLE awards (
    id      integer NOT NULL,
    name    text NOT NULL,
    name_ru text
);
COMMENT ON TABLE awards IS 'Награды (P166) и номинации (P1411) фильмов профиля с названием';
COMMENT ON COLUMN awards.id IS 'Награда — номер элемента Wikidata';
COMMENT ON COLUMN awards.name IS 'Название: метка en, иначе mul';
COMMENT ON COLUMN awards.name_ru IS 'Название по-русски (метка ru)';

CREATE TABLE movies_awards (
    movie_id integer NOT NULL,
    award_id integer NOT NULL,
    won      boolean NOT NULL,
    year     smallint
);
COMMENT ON TABLE movies_awards IS 'Награды и номинации фильмов; выиграл и был номинирован — две строки';
COMMENT ON COLUMN movies_awards.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_awards.award_id IS 'Награда';
COMMENT ON COLUMN movies_awards.won IS 'Награда получена (P166) — t, номинация (P1411) — f';
COMMENT ON COLUMN movies_awards.year IS 'Год: самый ранний год P585 с точностью не ниже года';

-- ======================================================================
-- Выход и названия: даты выхода по странам, названия на языках

CREATE TABLE movies_releases (
    movie_id     integer NOT NULL,
    country_code text NOT NULL,
    release_date date NOT NULL
);
COMMENT ON TABLE movies_releases IS 'Выход по странам: самая ранняя дата P577 с местом P291 и точностью до дня на страну';
COMMENT ON COLUMN movies_releases.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_releases.country_code IS 'Страна — ISO 3166-1 alpha-3';
COMMENT ON COLUMN movies_releases.release_date IS 'Дата выхода в стране';

CREATE TABLE movies_titles (
    movie_id integer NOT NULL,
    lang     text NOT NULL,
    title    text NOT NULL
);
COMMENT ON TABLE movies_titles IS 'Названия фильмов по языкам: метки Wikidata';
COMMENT ON COLUMN movies_titles.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_titles.lang IS 'Язык — код языка метки Wikidata';
COMMENT ON COLUMN movies_titles.title IS 'Название (метка)';

-- ======================================================================
-- Места: съёмок и действия фильмов, рождения людей, штаб-квартиры студий — с координатами и городом набора «Мир»

CREATE TABLE movies_locations (
    movie_id integer NOT NULL,
    place_id integer NOT NULL,
    city_id  integer
);
COMMENT ON TABLE movies_locations IS 'Места съёмок фильмов (P915) с названием';
COMMENT ON COLUMN movies_locations.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_locations.place_id IS 'Место';
COMMENT ON COLUMN movies_locations.city_id IS 'Город места (places.city_id): id города набора «Мир» (wld-data-v1, cities.id); связь мягкая, без внешнего ключа';

CREATE TABLE places (
    id           integer NOT NULL,
    name         text NOT NULL,
    name_ru      text,
    kind         text NOT NULL,
    latitude     numeric(10,7),
    longitude    numeric(10,7),
    country_code text,
    city_id      integer,
    city_km      numeric(4,1)
);
COMMENT ON TABLE places IS 'Места, на которые ссылается профиль: съёмок и действия фильмов, рождения людей, штаб-квартиры студий — с названием';
COMMENT ON COLUMN places.id IS 'Место — номер элемента Wikidata';
COMMENT ON COLUMN places.name IS 'Название: метка en, иначе mul';
COMMENT ON COLUMN places.name_ru IS 'Название по-русски (метка ru)';
COMMENT ON COLUMN places.kind IS 'Вид: country — сама страна (у элемента есть ISO3), place — место в стране: country, place';
COMMENT ON COLUMN places.latitude IS 'Широта, градусы (P625, глобус Земли), 7 знаков';
COMMENT ON COLUMN places.longitude IS 'Долгота, градусы (P625, глобус Земли), 7 знаков';
COMMENT ON COLUMN places.country_code IS 'Страна — ISO 3166-1 alpha-3: у страны — свой код, у места — код страны P17';
COMMENT ON COLUMN places.city_id IS 'Город набора «Мир» (только у места): GeoNames ID места, если он среди городов «Мира», иначе ближайший город той же страны не дальше 30 км; связь мягкая, без внешнего ключа';
COMMENT ON COLUMN places.city_km IS 'Расстояние до города, км, до 0,1 (по GeoNames ID — 0)';

CREATE TABLE movies_settings (
    movie_id integer NOT NULL,
    place_id integer NOT NULL,
    city_id  integer
);
COMMENT ON TABLE movies_settings IS 'Места действия фильмов (P840) с названием';
COMMENT ON COLUMN movies_settings.movie_id IS 'Фильм';
COMMENT ON COLUMN movies_settings.place_id IS 'Место';
COMMENT ON COLUMN movies_settings.city_id IS 'Город места (places.city_id): id города набора «Мир» (wld-data-v1, cities.id); связь мягкая, без внешнего ключа';

-- ======================================================================
-- Сервис: тарифы и цены, промокоды, каталог «Свартальвхейма»

CREATE TABLE plans (
    id            integer NOT NULL,
    code          text NOT NULL,
    name          text NOT NULL,
    monthly_rub   numeric(14,2) NOT NULL,
    period_months smallint NOT NULL,
    max_streams   smallint NOT NULL,
    max_quality   text NOT NULL,
    ads           boolean NOT NULL,
    introduced_on date NOT NULL,
    retired_on    date
);
COMMENT ON TABLE plans IS 'Тарифы онлайн-кинотеатра «Свартальвхейм» (синтетика): месячные и годовые';
COMMENT ON COLUMN plans.id IS 'Тариф';
COMMENT ON COLUMN plans.code IS 'Код тарифа';
COMMENT ON COLUMN plans.name IS 'Название по-русски';
COMMENT ON COLUMN plans.monthly_rub IS 'Цена в месяц при вводе тарифа, ₽ (у годового — цена года / 12)';
COMMENT ON COLUMN plans.period_months IS 'Период оплаты, месяцев: 1 или 12 (у бесплатного — 1)';
COMMENT ON COLUMN plans.max_streams IS 'Одновременных просмотров';
COMMENT ON COLUMN plans.max_quality IS 'Наибольшее качество: SD, HD, FHD, UHD';
COMMENT ON COLUMN plans.ads IS 'С рекламой';
COMMENT ON COLUMN plans.introduced_on IS 'Введён';
COMMENT ON COLUMN plans.retired_on IS 'Снят с продажи';

CREATE TABLE plan_prices (
    plan_id    integer NOT NULL,
    valid_from date NOT NULL,
    price_rub  numeric(14,2) NOT NULL
);
COMMENT ON TABLE plan_prices IS 'История цен тарифов: цена за период оплаты с даты (по Москве)';
COMMENT ON COLUMN plan_prices.plan_id IS 'Тариф';
COMMENT ON COLUMN plan_prices.valid_from IS 'Действует с (00:00 по Москве)';
COMMENT ON COLUMN plan_prices.price_rub IS 'Цена за период оплаты, ₽';

CREATE TABLE promo_codes (
    id         integer NOT NULL,
    code       text NOT NULL,
    kind       text NOT NULL,
    value      smallint NOT NULL,
    partner    boolean NOT NULL,
    valid_from date NOT NULL,
    valid_to   date NOT NULL,
    max_uses   integer
);
COMMENT ON TABLE promo_codes IS 'Промокоды: пробные дни или скидка на первую оплату подписки; часть — партнёрские (выдуманные коды без названий партнёров)';
COMMENT ON COLUMN promo_codes.id IS 'Промокод';
COMMENT ON COLUMN promo_codes.code IS 'Код';
COMMENT ON COLUMN promo_codes.kind IS 'Вид: пробные дни или скидка в процентах: trial_days, discount_pct';
COMMENT ON COLUMN promo_codes.value IS 'Пробных дней или процент скидки';
COMMENT ON COLUMN promo_codes.partner IS 'Партнёрский';
COMMENT ON COLUMN promo_codes.valid_from IS 'Действует с';
COMMENT ON COLUMN promo_codes.valid_to IS 'Действует по (включительно)';
COMMENT ON COLUMN promo_codes.max_uses IS 'Предел применений; пусто — без предела';

-- ======================================================================
-- Своё кино: сериалы и фильмы «Свартальвхейма», серии, группа, блоки съёмок, перелёты

CREATE TABLE originals (
    id              integer NOT NULL,
    title           text NOT NULL,
    title_en        text NOT NULL,
    kind            text NOT NULL,
    genre_id        integer NOT NULL,
    genre2_id       integer,
    episodes        smallint NOT NULL,
    runtime_min     smallint NOT NULL,
    budget_rub      numeric(14,2) NOT NULL,
    age_rating      text NOT NULL,
    greenlit_on     date NOT NULL,
    shoot_from      date,
    shoot_to        date,
    premiere_at     timestamptz,
    exclusive_until date,
    status          text NOT NULL
);
COMMENT ON TABLE originals IS 'Свои сериалы и фильмы «Свартальвхейма» (синтетика по общему плану съёмок): вид, жанры, бюджет, сроки, премьера и эксклюзив — окно своего в каталоге';
COMMENT ON COLUMN originals.id IS 'Проект';
COMMENT ON COLUMN originals.title IS 'Название по-русски';
COMMENT ON COLUMN originals.title_en IS 'Название по-английски';
COMMENT ON COLUMN originals.kind IS 'Сериал или фильм: series, film';
COMMENT ON COLUMN originals.genre_id IS 'Жанр';
COMMENT ON COLUMN originals.genre2_id IS 'Второй жанр';
COMMENT ON COLUMN originals.episodes IS 'Серий по плану (у фильма 1)';
COMMENT ON COLUMN originals.runtime_min IS 'Длительность: фильма или обычной серии, мин';
COMMENT ON COLUMN originals.budget_rub IS 'Бюджет проекта, ₽';
COMMENT ON COLUMN originals.age_rating IS 'Возрастной рейтинг: 6+, 12+, 16+, 18+';
COMMENT ON COLUMN originals.greenlit_on IS 'Проект одобрен';
COMMENT ON COLUMN originals.shoot_from IS 'Первый съёмочный день';
COMMENT ON COLUMN originals.shoot_to IS 'Последний съёмочный день; пусто — снимают на срез';
COMMENT ON COLUMN originals.premiere_at IS 'Премьера (00:00 по Москве); пусто — ещё не вышел (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN originals.exclusive_until IS 'Эксклюзив на сервисе до (24 месяца с премьеры)';
COMMENT ON COLUMN originals.status IS 'Состояние на срез: development, shooting, post_production, released';

CREATE TABLE original_episodes (
    original_id integer NOT NULL,
    episode_no  smallint NOT NULL,
    title       text NOT NULL,
    runtime_min smallint NOT NULL,
    released_at timestamptz NOT NULL
);
COMMENT ON TABLE original_episodes IS 'Серии своих сериалов: вышедшие к срезу — первые две в день премьеры, дальше по одной в неделю';
COMMENT ON COLUMN original_episodes.original_id IS 'Проект';
COMMENT ON COLUMN original_episodes.episode_no IS 'Номер серии';
COMMENT ON COLUMN original_episodes.title IS 'Название серии';
COMMENT ON COLUMN original_episodes.runtime_min IS 'Длительность, мин';
COMMENT ON COLUMN original_episodes.released_at IS 'Вышла (00:00 по Москве) (в TSV — секунды Unix, UTC)';

CREATE TABLE crew (
    id          integer NOT NULL,
    original_id integer NOT NULL,
    role        text NOT NULL,
    name        text NOT NULL,
    gender      text NOT NULL,
    birth_year  smallint NOT NULL,
    city_id     integer NOT NULL
);
COMMENT ON TABLE crew IS 'Съёмочная группа своих проектов — синтетические люди (не люди Wikidata): роль, имя, пол, год рождения, город World';
COMMENT ON COLUMN crew.id IS 'Человек проекта';
COMMENT ON COLUMN crew.original_id IS 'Проект';
COMMENT ON COLUMN crew.role IS 'Роль: director, screenwriter, producer, cinematographer, production_designer, composer, editor, sound, makeup, costume, lead_actor, actor, crew';
COMMENT ON COLUMN crew.name IS 'Имя и фамилия (выдуманы)';
COMMENT ON COLUMN crew.gender IS 'Пол: F, M';
COMMENT ON COLUMN crew.birth_year IS 'Год рождения';
COMMENT ON COLUMN crew.city_id IS 'Где живёт — город World, мягкая ссылка';

CREATE TABLE shoot_blocks (
    id          integer NOT NULL,
    original_id integer NOT NULL,
    block_no    smallint NOT NULL,
    kind        text NOT NULL,
    city_id     integer NOT NULL,
    starts_on   date NOT NULL,
    ends_on     date NOT NULL,
    shoot_days  smallint NOT NULL
);
COMMENT ON TABLE shoot_blocks IS 'Блоки съёмок: павильон в Москве или выезд в город, рабочие дни с … по; к выездам — закупки клиента «Свартальвхейм Продакшн» в магазине «Кременъ»';
COMMENT ON COLUMN shoot_blocks.id IS 'Блок';
COMMENT ON COLUMN shoot_blocks.original_id IS 'Проект';
COMMENT ON COLUMN shoot_blocks.block_no IS 'Номер блока в проекте';
COMMENT ON COLUMN shoot_blocks.kind IS 'Павильон или выезд: pavilion, location';
COMMENT ON COLUMN shoot_blocks.city_id IS 'Город съёмок — город World, мягкая ссылка';
COMMENT ON COLUMN shoot_blocks.starts_on IS 'Первый съёмочный день';
COMMENT ON COLUMN shoot_blocks.ends_on IS 'Последний съёмочный день (по плану)';
COMMENT ON COLUMN shoot_blocks.shoot_days IS 'Съёмочных дней';

CREATE TABLE production_trips (
    id         integer NOT NULL,
    block_id   integer NOT NULL,
    crew_id    integer NOT NULL,
    flight_id  integer NOT NULL,
    direction  text NOT NULL,
    departs_at timestamptz NOT NULL
);
COMMENT ON TABLE production_trips IS 'Перелёты группы на выезды и обратно: человек, рейс авиа (air-data-v1 flights.flight_id, мягкая ссылка), туда или обратно';
COMMENT ON COLUMN production_trips.id IS 'Перелёт — по вылету';
COMMENT ON COLUMN production_trips.block_id IS 'Блок';
COMMENT ON COLUMN production_trips.crew_id IS 'Человек';
COMMENT ON COLUMN production_trips.flight_id IS 'Рейс авиа — flights.flight_id набора air-data-v1';
COMMENT ON COLUMN production_trips.direction IS 'Туда или обратно: out, back';
COMMENT ON COLUMN production_trips.departs_at IS 'Вылет по расписанию (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Зрители: пользователи, устройства, подписки, оплаты, покупки, просмотры

CREATE TABLE users (
    id            integer NOT NULL,
    login         text NOT NULL,
    display_name  text NOT NULL,
    gender        text NOT NULL,
    birth_year    smallint NOT NULL,
    city_id       integer NOT NULL,
    registered_at timestamptz NOT NULL,
    channel       text NOT NULL,
    referrer_id   integer,
    promo_code_id integer,
    deleted_at    timestamptz
);
COMMENT ON TABLE users IS 'Пользователи сервиса (выдуманы): логин, имя, пол, год рождения, город World, регистрация, канал прихода; регистрация — с 2019 года';
COMMENT ON COLUMN users.id IS 'Пользователь — по порядку регистрации';
COMMENT ON COLUMN users.login IS 'Логин';
COMMENT ON COLUMN users.display_name IS 'Отображаемое имя: имя и первая буква фамилии';
COMMENT ON COLUMN users.gender IS 'Пол: M, F';
COMMENT ON COLUMN users.birth_year IS 'Год рождения';
COMMENT ON COLUMN users.city_id IS 'Город — id города World (wld-data-v1, cities.id = geonameid); мягкая ссылка';
COMMENT ON COLUMN users.registered_at IS 'Регистрация (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN users.channel IS 'Канал прихода: organic, ads, partner, referral';
COMMENT ON COLUMN users.referrer_id IS 'Пригласивший пользователь (канал referral)';
COMMENT ON COLUMN users.promo_code_id IS 'Промокод при регистрации';
COMMENT ON COLUMN users.deleted_at IS 'Учётная запись удалена (в TSV — секунды Unix, UTC)';

CREATE TABLE devices (
    id            integer NOT NULL,
    user_id       integer NOT NULL,
    kind          text NOT NULL,
    os            text NOT NULL,
    model         text,
    first_seen_at timestamptz NOT NULL,
    last_seen_at  timestamptz NOT NULL
);
COMMENT ON TABLE devices IS 'Устройства пользователей: вид, ОС, первое и последнее появление';
COMMENT ON COLUMN devices.id IS 'Устройство — по первому появлению';
COMMENT ON COLUMN devices.user_id IS 'Пользователь';
COMMENT ON COLUMN devices.kind IS 'Вид: tv, phone, tablet, browser, set_top_box';
COMMENT ON COLUMN devices.os IS 'Операционная система: android, ios, ipados, windows, macos, linux, tizen, webos, android_tv, tvos';
COMMENT ON COLUMN devices.model IS 'Модель: у приставок «Свартальвхейма» из магазина «Кременъ» — Svartalfheim Box или Box Pro; у прочих не известна: Svartalfheim Box, Svartalfheim Box Pro';
COMMENT ON COLUMN devices.first_seen_at IS 'Первое появление (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN devices.last_seen_at IS 'Последнее появление (на срез выпуска) (в TSV — секунды Unix, UTC)';

CREATE TABLE subscriptions (
    id            integer NOT NULL,
    user_id       integer NOT NULL,
    plan_id       integer NOT NULL,
    started_at    timestamptz NOT NULL,
    trial_ends_at timestamptz,
    ends_at       timestamptz NOT NULL,
    status        text NOT NULL,
    auto_renew    boolean NOT NULL,
    cancelled_at  timestamptz,
    cancel_reason text
);
COMMENT ON TABLE subscriptions IS 'Подписки: тариф, пробный период (или период по коду активации магазина), текущий оплаченный период, состояние на срез; подписки пользователя не пересекаются';
COMMENT ON COLUMN subscriptions.id IS 'Подписка — по началу';
COMMENT ON COLUMN subscriptions.user_id IS 'Пользователь';
COMMENT ON COLUMN subscriptions.plan_id IS 'Тариф';
COMMENT ON COLUMN subscriptions.started_at IS 'Начало (у подписок, шедших на начало окна, — настоящее, раньше окна) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN subscriptions.trial_ends_at IS 'Конец пробного периода (7 или 14 дней) или периода, оплаченного кодом активации (activations, 3–12 месяцев); первое списание — с него; пусто — без пробного (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN subscriptions.ends_at IS 'Конец доступа: конец текущего оплаченного периода (у идущей — после среза) или момент окончания (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN subscriptions.status IS 'Состояние на срез (trial — и период по коду активации): trial, active, cancelled, expired, switched';
COMMENT ON COLUMN subscriptions.auto_renew IS 'Продлевается сама';
COMMENT ON COLUMN subscriptions.cancelled_at IS 'Отменена (или истекла после трёх неудачных списаний) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN subscriptions.cancel_reason IS 'Причина отмены: price, content, pause, technical, other, payment_failed, plan_change, account_deleted';

CREATE TABLE activations (
    id              integer NOT NULL,
    code            text NOT NULL,
    user_id         integer NOT NULL,
    activated_at    timestamptz NOT NULL,
    months          smallint NOT NULL,
    subscription_id integer NOT NULL,
    device_id       integer NOT NULL
);
COMMENT ON TABLE activations IS 'Активации кодов магазина «Кременъ» (приставка, подарочная карта, акция «Телевизор + 3 месяца»): код открывает подписку «Стандарт» на месяцы кода, без списаний';
COMMENT ON COLUMN activations.id IS 'Активация — по моменту';
COMMENT ON COLUMN activations.code IS 'Код — activation_codes.code набора sto-data-v1; мягкая ссылка';
COMMENT ON COLUMN activations.user_id IS 'Пользователь';
COMMENT ON COLUMN activations.activated_at IS 'Активирован (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN activations.months IS 'Месяцев подписки по коду';
COMMENT ON COLUMN activations.subscription_id IS 'Подписка из кода (trial_ends_at — конец оплаченного кодом периода)';
COMMENT ON COLUMN activations.device_id IS 'Устройство, на котором введён код (у приставки — она сама)';

CREATE TABLE activation_attempts (
    id           integer NOT NULL,
    code         text NOT NULL,
    user_id      integer NOT NULL,
    attempted_at timestamptz NOT NULL,
    result       text NOT NULL
);
COMMENT ON TABLE activation_attempts IS 'Попытки ввести код активации: удачные (те же, что активации) и неудачные — нет такого кода, уже использован, погашен возвратом товара, просрочен';
COMMENT ON COLUMN activation_attempts.id IS 'Попытка — по моменту';
COMMENT ON COLUMN activation_attempts.code IS 'Введённый код (как набран)';
COMMENT ON COLUMN activation_attempts.user_id IS 'Пользователь';
COMMENT ON COLUMN activation_attempts.attempted_at IS 'Попытка (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN activation_attempts.result IS 'Итог: ok, unknown_code, already_used, cancelled, expired';

CREATE TABLE payments (
    id              integer NOT NULL,
    user_id         integer NOT NULL,
    subscription_id integer,
    purchase_id     integer,
    amount_rub      numeric(14,2) NOT NULL,
    method          text NOT NULL,
    status          text NOT NULL,
    created_at      timestamptz NOT NULL,
    refunded_at     timestamptz
);
COMMENT ON TABLE payments IS 'Оплаты: списания за подписку и покупки фильмов, неудачные попытки, возвраты';
COMMENT ON COLUMN payments.id IS 'Оплата — по моменту';
COMMENT ON COLUMN payments.user_id IS 'Пользователь';
COMMENT ON COLUMN payments.subscription_id IS 'Подписка (списание за период)';
COMMENT ON COLUMN payments.purchase_id IS 'Покупка или прокат';
COMMENT ON COLUMN payments.amount_rub IS 'Сумма, ₽';
COMMENT ON COLUMN payments.method IS 'Способ оплаты: card, sbp, wallet, mobile';
COMMENT ON COLUMN payments.status IS 'Итог: succeeded, failed, refunded';
COMMENT ON COLUMN payments.created_at IS 'Попытка списания (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN payments.refunded_at IS 'Возврат (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Сервис: тарифы и цены, промокоды, каталог «Свартальвхейма»

CREATE TABLE catalog (
    movie_id          integer NOT NULL,
    added_at          timestamptz NOT NULL,
    removed_at        timestamptz,
    access            text NOT NULL,
    rent_price_rub    numeric(14,2),
    buy_price_rub     numeric(14,2),
    subscription_from timestamptz
);
COMMENT ON TABLE catalog IS 'Каталог сервиса: окна прав на фильм (приход и уход), доступ, цены проката и покупки, с какого момента фильм входит в подписку';
COMMENT ON COLUMN catalog.movie_id IS 'Фильм';
COMMENT ON COLUMN catalog.added_at IS 'Пришёл в каталог (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN catalog.removed_at IS 'Ушёл из каталога; пусто — в каталоге на срез (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN catalog.access IS 'Доступ: по подписке, прокат и покупка, бесплатно с рекламой: subscription, rent_buy, free';
COMMENT ON COLUMN catalog.rent_price_rub IS 'Прокат на 48 ч в первые 60 дней окна, ₽; позже — на 40 % дешевле (не ниже 99 ₽, «на 9»)';
COMMENT ON COLUMN catalog.buy_price_rub IS 'Покупка, ₽';
COMMENT ON COLUMN catalog.subscription_from IS 'С этого момента фильм окна rent_buy — и по подписке (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Зрители: пользователи, устройства, подписки, оплаты, покупки, просмотры

CREATE TABLE purchases (
    id         integer NOT NULL,
    user_id    integer NOT NULL,
    movie_id   integer NOT NULL,
    kind       text NOT NULL,
    price_rub  numeric(14,2) NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz
);
COMMENT ON TABLE purchases IS 'Прокат (48 ч) и покупка фильмов';
COMMENT ON COLUMN purchases.id IS 'Покупка — по моменту';
COMMENT ON COLUMN purchases.user_id IS 'Пользователь';
COMMENT ON COLUMN purchases.movie_id IS 'Фильм';
COMMENT ON COLUMN purchases.kind IS 'Прокат или покупка: rent, buy';
COMMENT ON COLUMN purchases.price_rub IS 'Цена, ₽';
COMMENT ON COLUMN purchases.created_at IS 'Момент покупки (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN purchases.expires_at IS 'Конец проката (через 48 ч); у покупки — пусто (в TSV — секунды Unix, UTC)';

CREATE TABLE views (
    id          integer NOT NULL,
    user_id     integer NOT NULL,
    device_id   integer NOT NULL,
    movie_id    integer,
    original_id integer,
    episode_no  smallint,
    started_at  timestamptz NOT NULL,
    watched_min integer NOT NULL,
    completed   boolean NOT NULL,
    quality     text NOT NULL,
    source      text NOT NULL
);
COMMENT ON TABLE views IS 'Просмотры: кто, на каком устройстве, что, когда, сколько минут, досмотрел ли, в каком качестве и по какому доступу';
COMMENT ON COLUMN views.id IS 'Просмотр — по началу';
COMMENT ON COLUMN views.user_id IS 'Пользователь';
COMMENT ON COLUMN views.device_id IS 'Устройство';
COMMENT ON COLUMN views.movie_id IS 'Фильм; пусто — своё';
COMMENT ON COLUMN views.original_id IS 'Свой сериал или фильм';
COMMENT ON COLUMN views.episode_no IS 'Серия своего сериала';
COMMENT ON COLUMN views.started_at IS 'Начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN views.watched_min IS 'Просмотрено минут (идущий на срез — до среза)';
COMMENT ON COLUMN views.completed IS 'Досмотрен';
COMMENT ON COLUMN views.quality IS 'Качество: SD, HD, FHD, UHD';
COMMENT ON COLUMN views.source IS 'Доступ: подписка, прокат, покупка, бесплатно: subscription, rent, buy, free';

-- ======================================================================
-- Сообщество: оценки, рецензии, голоса, списки, подписки на людей, подборки, теги

CREATE TABLE ratings (
    id          integer NOT NULL,
    user_id     integer NOT NULL,
    movie_id    integer,
    original_id integer,
    rating      smallint NOT NULL,
    rated_at    timestamptz NOT NULL,
    changes     smallint NOT NULL
);
COMMENT ON TABLE ratings IS 'Оценки фильмов и своих проектов: последняя оценка пользователя и число её правок';
COMMENT ON COLUMN ratings.id IS 'Оценка — по моменту первой оценки';
COMMENT ON COLUMN ratings.user_id IS 'Пользователь';
COMMENT ON COLUMN ratings.movie_id IS 'Фильм; пусто — своё';
COMMENT ON COLUMN ratings.original_id IS 'Свой сериал или фильм (оценка — целиком)';
COMMENT ON COLUMN ratings.rating IS 'Оценка 1–10';
COMMENT ON COLUMN ratings.rated_at IS 'Момент последней оценки (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN ratings.changes IS 'Сколько раз оценку меняли';

CREATE TABLE reviews (
    id          integer NOT NULL,
    user_id     integer NOT NULL,
    movie_id    integer,
    original_id integer,
    rating      smallint NOT NULL,
    title       text NOT NULL,
    body        text NOT NULL,
    created_at  timestamptz NOT NULL,
    edited_at   timestamptz,
    status      text NOT NULL
);
COMMENT ON TABLE reviews IS 'Рецензии по-русски: оценка автора на момент рецензии, заголовок, текст';
COMMENT ON COLUMN reviews.id IS 'Рецензия — по моменту';
COMMENT ON COLUMN reviews.user_id IS 'Автор';
COMMENT ON COLUMN reviews.movie_id IS 'Фильм; пусто — своё';
COMMENT ON COLUMN reviews.original_id IS 'Свой сериал или фильм';
COMMENT ON COLUMN reviews.rating IS 'Оценка автора на момент рецензии';
COMMENT ON COLUMN reviews.title IS 'Заголовок';
COMMENT ON COLUMN reviews.body IS 'Текст';
COMMENT ON COLUMN reviews.created_at IS 'Написана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN reviews.edited_at IS 'Последняя правка (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN reviews.status IS 'Видна или скрыта: published, hidden';

CREATE TABLE review_votes (
    review_id integer NOT NULL,
    user_id   integer NOT NULL,
    useful    boolean NOT NULL,
    voted_at  timestamptz NOT NULL
);
COMMENT ON TABLE review_votes IS 'Голоса за рецензии: полезна или нет';
COMMENT ON COLUMN review_votes.review_id IS 'Рецензия';
COMMENT ON COLUMN review_votes.user_id IS 'Голосующий';
COMMENT ON COLUMN review_votes.useful IS 'Полезна';
COMMENT ON COLUMN review_votes.voted_at IS 'Момент голоса (в TSV — секунды Unix, UTC)';

CREATE TABLE watchlist (
    id             integer NOT NULL,
    user_id        integer NOT NULL,
    movie_id       integer,
    original_id    integer,
    added_at       timestamptz NOT NULL,
    removed_at     timestamptz,
    removed_reason text
);
COMMENT ON TABLE watchlist IS 'Списки «посмотреть»: фильм добавлен, убран (посмотрел или передумал)';
COMMENT ON COLUMN watchlist.id IS 'Запись — по моменту добавления';
COMMENT ON COLUMN watchlist.user_id IS 'Пользователь';
COMMENT ON COLUMN watchlist.movie_id IS 'Фильм; пусто — своё';
COMMENT ON COLUMN watchlist.original_id IS 'Свой сериал или фильм';
COMMENT ON COLUMN watchlist.added_at IS 'Добавлен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN watchlist.removed_at IS 'Убран; пусто — в списке на срез (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN watchlist.removed_reason IS 'Почему убран: watched, dropped';

CREATE TABLE follows (
    follower_id   integer NOT NULL,
    followee_id   integer NOT NULL,
    followed_at   timestamptz NOT NULL,
    unfollowed_at timestamptz
);
COMMENT ON TABLE follows IS 'Подписки пользователей друг на друга';
COMMENT ON COLUMN follows.follower_id IS 'Кто подписан';
COMMENT ON COLUMN follows.followee_id IS 'На кого';
COMMENT ON COLUMN follows.followed_at IS 'Подписался (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN follows.unfollowed_at IS 'Отписался (в TSV — секунды Unix, UTC)';

CREATE TABLE collections (
    id         integer NOT NULL,
    user_id    integer NOT NULL,
    title      text NOT NULL,
    is_public  boolean NOT NULL,
    created_at timestamptz NOT NULL
);
COMMENT ON TABLE collections IS 'Подборки пользователей';
COMMENT ON COLUMN collections.id IS 'Подборка — по созданию';
COMMENT ON COLUMN collections.user_id IS 'Автор';
COMMENT ON COLUMN collections.title IS 'Название';
COMMENT ON COLUMN collections.is_public IS 'Открыта всем';
COMMENT ON COLUMN collections.created_at IS 'Создана (в TSV — секунды Unix, UTC)';

CREATE TABLE collection_items (
    collection_id integer NOT NULL,
    movie_id      integer NOT NULL,
    position      smallint NOT NULL,
    added_at      timestamptz NOT NULL
);
COMMENT ON TABLE collection_items IS 'Фильмы подборок';
COMMENT ON COLUMN collection_items.collection_id IS 'Подборка';
COMMENT ON COLUMN collection_items.movie_id IS 'Фильм';
COMMENT ON COLUMN collection_items.position IS 'Место в подборке, с 1';
COMMENT ON COLUMN collection_items.added_at IS 'Добавлен (в TSV — секунды Unix, UTC)';

CREATE TABLE tags (
    id   integer NOT NULL,
    name text NOT NULL
);
COMMENT ON TABLE tags IS 'Теги: словарь по-русски';
COMMENT ON COLUMN tags.id IS 'Тег';
COMMENT ON COLUMN tags.name IS 'Тег';

CREATE TABLE movie_tags (
    user_id   integer NOT NULL,
    movie_id  integer NOT NULL,
    tag_id    integer NOT NULL,
    tagged_at timestamptz NOT NULL
);
COMMENT ON TABLE movie_tags IS 'Теги фильмов от пользователей';
COMMENT ON COLUMN movie_tags.user_id IS 'Пользователь';
COMMENT ON COLUMN movie_tags.movie_id IS 'Фильм';
COMMENT ON COLUMN movie_tags.tag_id IS 'Тег';
COMMENT ON COLUMN movie_tags.tagged_at IS 'Момент (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Приложения и доставка: версии приложения по платформам, лестница качеств, точки CDN, версии на устройствах

CREATE TABLE app_versions (
    id            integer NOT NULL,
    platform      text NOT NULL,
    version       text NOT NULL,
    released_at   timestamptz NOT NULL,
    rollout_until timestamptz NOT NULL,
    withdrawn_at  timestamptz
);
COMMENT ON TABLE app_versions IS 'Версии приложения «Свартальвхейма» по платформам (у приставки — прошивка): выпуск, конец поэтапной раскатки, отзыв';
COMMENT ON COLUMN app_versions.id IS 'Версия — по моменту выпуска';
COMMENT ON COLUMN app_versions.platform IS 'Платформа: телефоны и планшеты Android и iOS, Android TV, приставка «Свартальвхейм Бокс» (прошивка), приставки tvOS, телевизоры Tizen и webOS, сайт: android, ios, android_tv, box, tvos, tizen, webos, web';
COMMENT ON COLUMN app_versions.version IS 'Номер: major.minor.patch';
COMMENT ON COLUMN app_versions.released_at IS 'Выпущена: начало раскатки (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN app_versions.rollout_until IS 'Конец поэтапной раскатки — с него версия доступна всем устройствам платформы (у сайта и магазинов телевизоров — сразу) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN app_versions.withdrawn_at IS 'Отозвана: новых установок нет (у сайта — откат) (в TSV — секунды Unix, UTC)';

CREATE TABLE renditions (
    id      integer NOT NULL,
    quality text NOT NULL,
    width   smallint NOT NULL,
    height  smallint NOT NULL,
    kbps    integer NOT NULL,
    codec   text NOT NULL,
    hdr     boolean NOT NULL
);
COMMENT ON TABLE renditions IS 'Лестница качеств потока: качество, кадр, битрейт, кодек, HDR — ступени SD … UHD просмотров (views.quality)';
COMMENT ON COLUMN renditions.id IS 'Ступень: сначала H.264 по битрейту, затем HEVC';
COMMENT ON COLUMN renditions.quality IS 'Качество (как views.quality): SD, HD, FHD, UHD';
COMMENT ON COLUMN renditions.width IS 'Ширина кадра, пикселей';
COMMENT ON COLUMN renditions.height IS 'Высота кадра, пикселей';
COMMENT ON COLUMN renditions.kbps IS 'Битрейт, кбит/с';
COMMENT ON COLUMN renditions.codec IS 'Кодек: H.264 (avc) или HEVC: avc, hevc';
COMMENT ON COLUMN renditions.hdr IS 'HDR';

CREATE TABLE cdn_edges (
    id            integer NOT NULL,
    code          text NOT NULL,
    city_id       integer NOT NULL,
    country_code  text NOT NULL,
    opened_at     timestamptz NOT NULL,
    closed_at     timestamptz,
    capacity_gbps smallint NOT NULL
);
COMMENT ON TABLE cdn_edges IS 'Точки CDN: 24 в России и 6 за рубежом — в городах с наибольшим числом ожидаемых зрителей; код — ИАТА главного аэропорта города и номер';
COMMENT ON COLUMN cdn_edges.id IS 'Точка: сначала Россия, затем зарубежные — по ожидаемым зрителям';
COMMENT ON COLUMN cdn_edges.code IS 'Код: ИАТА главного аэропорта города (air-data-v1) и номер точки в городе';
COMMENT ON COLUMN cdn_edges.city_id IS 'Город — id города World (wld-data-v1, cities.id = geonameid); мягкая ссылка';
COMMENT ON COLUMN cdn_edges.country_code IS 'Страна — ISO 3166-1 alpha-3';
COMMENT ON COLUMN cdn_edges.opened_at IS 'Открыта (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cdn_edges.closed_at IS 'Закрыта; пусто — работает на срез (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cdn_edges.capacity_gbps IS 'Пропускная способность, Гбит/с';

CREATE TABLE device_apps (
    device_id    integer NOT NULL,
    seq          smallint NOT NULL,
    version_id   integer NOT NULL,
    installed_at timestamptz NOT NULL
);
COMMENT ON TABLE device_apps IS 'Версия приложения на устройстве с момента: установки и обновления; у сайта — с первой сессии после выпуска';
COMMENT ON COLUMN device_apps.device_id IS 'Устройство';
COMMENT ON COLUMN device_apps.seq IS 'Номер установки на устройстве, с 1';
COMMENT ON COLUMN device_apps.version_id IS 'Версия';
COMMENT ON COLUMN device_apps.installed_at IS 'Стоит с этого момента (у устройств старше таблицы версий — первая строка — установка первой версии платформы) (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Плеер: сессии воспроизведения, события плеера, отсчёты раз в минуту

CREATE TABLE player_sessions (
    id               integer NOT NULL,
    view_id          integer,
    user_id          integer NOT NULL,
    device_id        integer NOT NULL,
    version_id       integer NOT NULL,
    edge_id          integer NOT NULL,
    movie_id         integer,
    original_id      integer,
    episode_no       smallint,
    started_at       timestamptz NOT NULL,
    startup_ms       integer,
    ended_at         timestamptz,
    outcome          text NOT NULL,
    end_reason       text,
    start_position_s integer NOT NULL,
    end_position_s   integer,
    play_s           integer NOT NULL,
    pause_s          integer NOT NULL,
    ad_s             integer NOT NULL,
    stalls           integer NOT NULL,
    stall_ms         integer NOT NULL,
    switches         integer NOT NULL,
    avg_kbps         integer,
    top_quality      text,
    mb               integer,
    network          text NOT NULL,
    error_code       text
);
COMMENT ON TABLE player_sessions IS 'Сессии плеера: у каждого просмотра (views) — ровно одна удачная (played), сверх — отказы старта (failed) и уходы до первого кадра (abandoned); версия, точка CDN, сеть, старт, игра, паузы, остановки, качество, объём';
COMMENT ON COLUMN player_sessions.id IS 'Сессия — по началу';
COMMENT ON COLUMN player_sessions.view_id IS 'Просмотр (у played); у неудачных — пусто';
COMMENT ON COLUMN player_sessions.user_id IS 'Пользователь';
COMMENT ON COLUMN player_sessions.device_id IS 'Устройство';
COMMENT ON COLUMN player_sessions.version_id IS 'Версия приложения на устройстве в момент начала';
COMMENT ON COLUMN player_sessions.edge_id IS 'Точка CDN';
COMMENT ON COLUMN player_sessions.movie_id IS 'Фильм; пусто — своё';
COMMENT ON COLUMN player_sessions.original_id IS 'Свой сериал или фильм';
COMMENT ON COLUMN player_sessions.episode_no IS 'Серия своего сериала';
COMMENT ON COLUMN player_sessions.started_at IS 'Начало — запрос воспроизведения (у played — views.started_at) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN player_sessions.startup_ms IS 'До первого кадра, мс; пусто — первого кадра не было';
COMMENT ON COLUMN player_sessions.ended_at IS 'Конец; пусто — идёт на срез (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN player_sessions.outcome IS 'Исход: сыграла, отказ старта, уход до первого кадра: played, failed, abandoned';
COMMENT ON COLUMN player_sessions.end_reason IS 'Чем кончилась: дошла до конца, закрыта на титрах, «далее», не ответили «вы ещё смотрите?», закрыл зритель, ошибка; пусто — идёт на срез: completed, credits, next_episode, still_watching, user_exit, error';
COMMENT ON COLUMN player_sessions.start_position_s IS 'Позиция в фильме или серии в начале, с (продолжение — с прежней)';
COMMENT ON COLUMN player_sessions.end_position_s IS 'Позиция в конце, с; пусто — идёт на срез';
COMMENT ON COLUMN player_sessions.play_s IS 'Секунд игры содержимого (без рекламы, пауз и остановок)';
COMMENT ON COLUMN player_sessions.pause_s IS 'Секунд на паузе';
COMMENT ON COLUMN player_sessions.ad_s IS 'Секунд рекламы (у бесплатного доступа)';
COMMENT ON COLUMN player_sessions.stalls IS 'Остановок на подгрузку';
COMMENT ON COLUMN player_sessions.stall_ms IS 'Остановки, мс';
COMMENT ON COLUMN player_sessions.switches IS 'Переключений качества';
COMMENT ON COLUMN player_sessions.avg_kbps IS 'Средний битрейт содержимого, кбит/с; пусто — без игры';
COMMENT ON COLUMN player_sessions.top_quality IS 'Верхнее качество за сессию (у played — views.quality): SD, HD, FHD, UHD';
COMMENT ON COLUMN player_sessions.mb IS 'Получено содержимого, МБ';
COMMENT ON COLUMN player_sessions.network IS 'Сеть устройства: wifi, cellular, ethernet';
COMMENT ON COLUMN player_sessions.error_code IS 'Код ошибки, которой кончилась сессия: vsf_edge_timeout, vsf_http_5xx, vsf_drm_license, vsf_decoder_init, mid_decoder_error, mid_network_lost';

CREATE TABLE player_events (
    session_id   integer NOT NULL,
    seq          smallint NOT NULL,
    kind         text NOT NULL,
    at           timestamptz NOT NULL,
    ms           smallint NOT NULL,
    received_at  timestamptz NOT NULL,
    position_s   integer NOT NULL,
    rendition_id integer,
    value        bigint,
    error_code   text
);
COMMENT ON TABLE player_events IS 'События плеера за всё окно: запрос, первый кадр, пауза и продолжение, перемотка, пропуск заставки, остановка и её конец, смена качества, реклама, ошибка, «вы ещё смотрите?», «далее», конец; момент по часам устройства и приход на сервер';
COMMENT ON COLUMN player_events.session_id IS 'Сессия';
COMMENT ON COLUMN player_events.seq IS 'Номер события в сессии, с 1';
COMMENT ON COLUMN player_events.kind IS 'Событие: request, first_frame, pause, resume, seek, skip_intro, stall_start, stall_end, quality_change, ad_start, ad_end, error, still_watching, next_episode, end';
COMMENT ON COLUMN player_events.at IS 'Момент по часам устройства (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN player_events.ms IS 'Миллисекунды момента at (0–999)';
COMMENT ON COLUMN player_events.received_at IS 'Пришло на сервер (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN player_events.position_s IS 'Позиция в фильме или серии, с';
COMMENT ON COLUMN player_events.rendition_id IS 'Ступень качества после события; пусто — до первого кадра';
COMMENT ON COLUMN player_events.value IS 'Значение: first_frame — до кадра, мс; resume — пауза, мс; seek и skip_intro — куда, с; stall_end — остановка, мс; quality_change — прежняя ступень; ad_start — блок рекламы, с; still_watching — ответ, мс (пусто — не ответили)';
COMMENT ON COLUMN player_events.error_code IS 'Код ошибки (у error): vsf_edge_timeout, vsf_http_5xx, vsf_drm_license, vsf_decoder_init, mid_decoder_error, mid_network_lost';

CREATE TABLE player_heartbeats (
    session_id     integer NOT NULL,
    seq            integer NOT NULL,
    at             timestamptz NOT NULL,
    ms             smallint NOT NULL,
    received_at    timestamptz NOT NULL,
    position_s     integer NOT NULL,
    rendition_id   integer NOT NULL,
    bandwidth_kbps integer NOT NULL,
    buffer_ms      integer NOT NULL,
    stall_ms       integer NOT NULL,
    dropped_frames integer NOT NULL
);
COMMENT ON TABLE player_heartbeats IS 'Отсчёты плеера раз в 60 с игры (и остановок, и рекламы) за всё окно: позиция, ступень, оценка канала, буфер; поздние — пачкой, копии — при повторе отправки';
COMMENT ON COLUMN player_heartbeats.session_id IS 'Сессия';
COMMENT ON COLUMN player_heartbeats.seq IS 'Номер отсчёта в сессии, с 1 (у копии — тот же)';
COMMENT ON COLUMN player_heartbeats.at IS 'Момент по часам устройства (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN player_heartbeats.ms IS 'Миллисекунды момента at (0–999)';
COMMENT ON COLUMN player_heartbeats.received_at IS 'Пришёл на сервер (копия — позже первой) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN player_heartbeats.position_s IS 'Позиция в фильме или серии, с';
COMMENT ON COLUMN player_heartbeats.rendition_id IS 'Ступень качества';
COMMENT ON COLUMN player_heartbeats.bandwidth_kbps IS 'Оценка канала плеером, кбит/с';
COMMENT ON COLUMN player_heartbeats.buffer_ms IS 'Буфер впереди позиции, мс';
COMMENT ON COLUMN player_heartbeats.stall_ms IS 'Остановки с прошлого отсчёта, мс';
COMMENT ON COLUMN player_heartbeats.dropped_frames IS 'Потерянных кадров с прошлого отсчёта';

-- ======================================================================
-- Журнал изменений: подписки, оценки и фильмы подборок в конверте Debezium

CREATE TABLE cdc_events (
    topic           text NOT NULL,
    kafka_partition smallint NOT NULL,
    kafka_offset    bigint NOT NULL,
    op              text,
    key             jsonb NOT NULL,
    before          jsonb,
    after           jsonb,
    source          jsonb,
    transaction     jsonb,
    lsn             bigint,
    tx_id           bigint,
    source_at       timestamptz,
    source_ms       smallint,
    emitted_at      timestamptz NOT NULL,
    emitted_ms      smallint NOT NULL
);
COMMENT ON TABLE cdc_events IS 'Журнал изменений (CDC) подписок, оценок и фильмов подборок за всё окно в конверте Debezium: снимок шедших на 01.10.2025 подписок, поток, инкрементальный снимок после потери слота, удаления с надгробиями';
COMMENT ON COLUMN cdc_events.topic IS 'Тема Kafka: <префикс>.<схема>.<таблица>';
COMMENT ON COLUMN cdc_events.kafka_partition IS 'Раздел темы — по хешу ключа: все события ключа — в одном разделе';
COMMENT ON COLUMN cdc_events.kafka_offset IS 'Смещение в разделе: порядок записей раздела (тема хранится ограниченно — смещения начинаются не с нуля)';
COMMENT ON COLUMN cdc_events.op IS 'Операция: c — вставка, u — изменение, d — удаление, r — чтение снимка; NULL — надгробие (ключ без значения) после удаления: c, u, d, r';
COMMENT ON COLUMN cdc_events.key IS 'Ключ записи — первичный ключ строки';
COMMENT ON COLUMN cdc_events.before IS 'Строка до изменения: при REPLICA IDENTITY FULL — вся, при DEFAULT — только ключ; у c и r — NULL';
COMMENT ON COLUMN cdc_events.after IS 'Строка после изменения — вся (у d и надгробия — NULL)';
COMMENT ON COLUMN cdc_events.source IS 'Блок source: версия, коннектор, имя, база, схема, таблица, ts_ms, txId, lsn, sequence, snapshot';
COMMENT ON COLUMN cdc_events.transaction IS 'Блок transaction: id (txId:LSN фиксации), total_order, data_collection_order; у снимка — NULL';
COMMENT ON COLUMN cdc_events.lsn IS 'LSN изменения (source.lsn); у снимка — LSN снимка';
COMMENT ON COLUMN cdc_events.tx_id IS 'Транзакция (source.txId)';
COMMENT ON COLUMN cdc_events.source_at IS 'Момент изменения в базе (source.ts_ms), секунды (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cdc_events.source_ms IS 'Миллисекунды source.ts_ms (0–999)';
COMMENT ON COLUMN cdc_events.emitted_at IS 'Запись в тему (ts_ms конверта), секунды (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cdc_events.emitted_ms IS 'Миллисекунды записи в тему (0–999)';
