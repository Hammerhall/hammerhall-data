-- sup-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.

-- ======================================================================
-- Центр (справочник): бренды, площадки, очереди, темы, SLA, календари, макросы, статьи

CREATE TABLE brands (
    code          text NOT NULL,
    name          text NOT NULL,
    kind          text NOT NULL,
    domain        text NOT NULL,
    support_email text NOT NULL,
    dataset       text,
    served_since  date NOT NULL,
    second_line   text
);
COMMENT ON TABLE brands IS 'Бренды мира, которых обслуживает центр «Фенсалир» по поручению, и партнёр (3-я линия по его инцидентам)';
COMMENT ON COLUMN brands.code IS 'Код бренда';
COMMENT ON COLUMN brands.name IS 'Название';
COMMENT ON COLUMN brands.kind IS 'brand — бренд-заказчик, partner — партнёр (3-я линия): brand, partner';
COMMENT ON COLUMN brands.domain IS 'Домен бренда (зарезервированная зона .example)';
COMMENT ON COLUMN brands.support_email IS 'Ящик поддержки бренда (.example)';
COMMENT ON COLUMN brands.dataset IS 'Набор этого репозитория, где живёт бренд';
COMMENT ON COLUMN brands.served_since IS 'Центр обслуживает бренд с';
COMMENT ON COLUMN brands.second_line IS 'Чем занята 2-я линия бренда';

CREATE TABLE sites (
    id       smallint NOT NULL,
    code     text NOT NULL,
    name     text NOT NULL,
    city_id  bigint,
    timezone text NOT NULL,
    lines    text NOT NULL
);
COMMENT ON TABLE sites IS 'Площадки центра: города «Мира», пояс, линии';
COMMENT ON COLUMN sites.id IS 'Площадка';
COMMENT ON COLUMN sites.code IS 'Код: msk, kzn, nsk, remote';
COMMENT ON COLUMN sites.name IS 'Название';
COMMENT ON COLUMN sites.city_id IS 'Город — cities.id набора «Мир» (wld-data-v1); у удалённых — пусто';
COMMENT ON COLUMN sites.timezone IS 'Пояс площадки (IANA)';
COMMENT ON COLUMN sites.lines IS 'Линии площадки: 1, 2 или 1,2';

CREATE TABLE queues (
    id         smallint NOT NULL,
    code       text NOT NULL,
    brand_code text NOT NULL,
    line       smallint NOT NULL,
    channel    text NOT NULL,
    language   text NOT NULL,
    skill      text NOT NULL,
    calendar   text NOT NULL
);
COMMENT ON TABLE queues IS 'Очереди: бренд, линия, канал, язык, навык, часы работы';
COMMENT ON COLUMN queues.id IS 'Очередь';
COMMENT ON COLUMN queues.code IS 'Код очереди';
COMMENT ON COLUMN queues.brand_code IS 'Бренд';
COMMENT ON COLUMN queues.line IS 'Линия: 1, 2 или 3';
COMMENT ON COLUMN queues.channel IS 'Канал: phone, chat — живые (интервалы по 15 минут); email, app, messenger, form — заявки: phone, chat, email, app, messenger, form';
COMMENT ON COLUMN queues.language IS 'Язык: ru, en';
COMMENT ON COLUMN queues.skill IS 'Навык оператора, нужный очереди';
COMMENT ON COLUMN queues.calendar IS 'Часы: 24x7 — круглосуточно, иначе код календаря (calendars.calendar)';

CREATE TABLE categories (
    id               smallint NOT NULL,
    brand_code       text NOT NULL,
    parent_id        smallint,
    code             text NOT NULL,
    name_ru          text NOT NULL,
    name_en          text NOT NULL,
    default_priority text NOT NULL,
    queue_id         smallint
);
COMMENT ON TABLE categories IS 'Дерево тем обращений: бренд, тема → подтема, приоритет и очередь по умолчанию';
COMMENT ON COLUMN categories.id IS 'Тема';
COMMENT ON COLUMN categories.brand_code IS 'Бренд';
COMMENT ON COLUMN categories.parent_id IS 'Родитель (у верхнего уровня — пусто)';
COMMENT ON COLUMN categories.code IS 'Код темы, уникальный в бренде (родитель.тема)';
COMMENT ON COLUMN categories.name_ru IS 'Название';
COMMENT ON COLUMN categories.name_en IS 'Название по-английски';
COMMENT ON COLUMN categories.default_priority IS 'Приоритет по умолчанию: urgent, high, normal, low';
COMMENT ON COLUMN categories.queue_id IS 'Очередь по умолчанию (у верхнего уровня — пусто)';

CREATE TABLE sla_policies (
    id         smallint NOT NULL,
    brand_code text NOT NULL,
    applies_to text NOT NULL,
    priority   text NOT NULL,
    metric     text NOT NULL,
    target_min integer NOT NULL,
    calendar   text,
    pauses     text,
    valid_from date NOT NULL,
    valid_to   date
);
COMMENT ON TABLE sla_policies IS 'Политики SLA: бренд × приоритет × метрика, цель, часы, действие';
COMMENT ON COLUMN sla_policies.id IS 'Политика';
COMMENT ON COLUMN sla_policies.brand_code IS 'Бренд';
COMMENT ON COLUMN sla_policies.applies_to IS 'К каким заявкам: all — все, fraud — антифрод банка, dispute — споры по оплате, pd_request — запросы субъекта ПД: all, fraud, dispute, pd_request';
COMMENT ON COLUMN sla_policies.priority IS 'Приоритет: urgent, high, normal, low';
COMMENT ON COLUMN sla_policies.metric IS 'Метрика: first_reply — первый ответ, next_reply — следующий ответ, requester_wait — ожидание клиента, agent_work — работа агента, resolution — полное решение: first_reply, next_reply, requester_wait, agent_work, resolution';
COMMENT ON COLUMN sla_policies.target_min IS 'Цель, минут (в рабочих минутах календаря, если он задан)';
COMMENT ON COLUMN sla_policies.calendar IS 'Календарь рабочих часов (calendars.calendar); пусто — круглосуточно';
COMMENT ON COLUMN sla_policies.pauses IS 'Когда часы стоят: pending, pending+on_hold или пусто';
COMMENT ON COLUMN sla_policies.valid_from IS 'Действует с';
COMMENT ON COLUMN sla_policies.valid_to IS 'Действует по (не включая); пусто — действует';

CREATE TABLE calendars (
    calendar   text NOT NULL,
    day        date NOT NULL,
    working    boolean NOT NULL,
    opens_min  smallint,
    closes_min smallint,
    timezone   text NOT NULL,
    holiday    text
);
COMMENT ON TABLE calendars IS 'Календари рабочих часов по дням: рабочий ли день, часы, праздник (производственный календарь России)';
COMMENT ON COLUMN calendars.calendar IS 'Календарь: msk_8_22, msk_9_18, nsk_8_22';
COMMENT ON COLUMN calendars.day IS 'День';
COMMENT ON COLUMN calendars.working IS 'Рабочий день';
COMMENT ON COLUMN calendars.opens_min IS 'Начало часов, минут от полуночи по поясу календаря';
COMMENT ON COLUMN calendars.closes_min IS 'Конец часов, минут от полуночи';
COMMENT ON COLUMN calendars.timezone IS 'Пояс календаря (IANA)';
COMMENT ON COLUMN calendars.holiday IS 'Праздник (государственный) — название';

CREATE TABLE macros (
    id          smallint NOT NULL,
    brand_code  text NOT NULL,
    category_id smallint NOT NULL,
    title       text NOT NULL,
    body        text NOT NULL,
    language    text NOT NULL,
    version     smallint NOT NULL,
    valid_from  date NOT NULL,
    valid_to    date
);
COMMENT ON TABLE macros IS 'Макросы — готовые ответы операторов с полями {…}: бренд, тема, версия';
COMMENT ON COLUMN macros.id IS 'Макрос';
COMMENT ON COLUMN macros.brand_code IS 'Бренд';
COMMENT ON COLUMN macros.category_id IS 'Тема';
COMMENT ON COLUMN macros.title IS 'Название';
COMMENT ON COLUMN macros.body IS 'Текст с полями в фигурных скобках ({имя}, {номер}, {сумма}, {срок}, {статья})';
COMMENT ON COLUMN macros.language IS 'Язык: ru, en';
COMMENT ON COLUMN macros.version IS 'Версия';
COMMENT ON COLUMN macros.valid_from IS 'Действует с';
COMMENT ON COLUMN macros.valid_to IS 'Действует по (не включая)';

CREATE TABLE kb_articles (
    article_id  integer NOT NULL,
    version     smallint NOT NULL,
    brand_code  text NOT NULL,
    category_id smallint NOT NULL,
    language    text NOT NULL,
    title       text NOT NULL,
    body        text NOT NULL,
    valid_from  date NOT NULL,
    valid_to    date
);
COMMENT ON TABLE kb_articles IS 'Статьи базы знаний × версия: язык, заголовок, текст, срок действия; факты — правила брендов мира';
COMMENT ON COLUMN kb_articles.article_id IS 'Статья';
COMMENT ON COLUMN kb_articles.version IS 'Версия';
COMMENT ON COLUMN kb_articles.brand_code IS 'Бренд';
COMMENT ON COLUMN kb_articles.category_id IS 'Тема';
COMMENT ON COLUMN kb_articles.language IS 'Язык: ru, en';
COMMENT ON COLUMN kb_articles.title IS 'Заголовок';
COMMENT ON COLUMN kb_articles.body IS 'Текст';
COMMENT ON COLUMN kb_articles.valid_from IS 'Версия действует с';
COMMENT ON COLUMN kb_articles.valid_to IS 'Версия действует по (не включая)';

-- ======================================================================
-- Операторы и смены: операторы, навыки, смены, состояния, интервалы очередей

CREATE TABLE agents (
    id            integer NOT NULL,
    tab_no        text NOT NULL,
    employer_code text NOT NULL,
    display_name  text NOT NULL,
    role          text NOT NULL,
    site_id       smallint NOT NULL,
    line          smallint NOT NULL,
    languages     text NOT NULL,
    hired_on      date NOT NULL,
    left_on       date
);
COMMENT ON TABLE agents IS 'Операторы центра (выдуманы): табельный номер, компания, «Имя Ф.», роль, площадка, линия, языки, принят, уволен; id — по моменту найма';
COMMENT ON COLUMN agents.id IS 'Оператор — по моменту найма';
COMMENT ON COLUMN agents.tab_no IS 'Табельный номер FS-NNNNN';
COMMENT ON COLUMN agents.employer_code IS 'Компания-работодатель: fensalir';
COMMENT ON COLUMN agents.display_name IS 'Имя и первая буква фамилии';
COMMENT ON COLUMN agents.role IS 'Роль: agent — оператор, senior — старший, lead — руководитель группы, qa — контроль качества, steward — проверка единого клиента, legal — юрист: agent, senior, lead, qa, steward, legal';
COMMENT ON COLUMN agents.site_id IS 'Площадка';
COMMENT ON COLUMN agents.line IS 'Линия: 1 или 2';
COMMENT ON COLUMN agents.languages IS 'Языки: ru или ru,en';
COMMENT ON COLUMN agents.hired_on IS 'Принят';
COMMENT ON COLUMN agents.left_on IS 'Уволен';

CREATE TABLE agent_skills (
    agent_id   integer NOT NULL,
    queue_id   smallint NOT NULL,
    valid_from date NOT NULL,
    level      smallint NOT NULL,
    valid_to   date
);
COMMENT ON TABLE agent_skills IS 'Навыки: оператор × очередь, уровень, с — по';
COMMENT ON COLUMN agent_skills.agent_id IS 'Оператор';
COMMENT ON COLUMN agent_skills.queue_id IS 'Очередь';
COMMENT ON COLUMN agent_skills.valid_from IS 'С';
COMMENT ON COLUMN agent_skills.level IS 'Уровень 1–3';
COMMENT ON COLUMN agent_skills.valid_to IS 'По (не включая)';

CREATE TABLE shifts (
    id            bigint NOT NULL,
    agent_id      integer NOT NULL,
    planned_start timestamptz NOT NULL,
    planned_end   timestamptz NOT NULL,
    actual_start  timestamptz,
    actual_end    timestamptz,
    break_min     smallint NOT NULL,
    status        text NOT NULL
);
COMMENT ON TABLE shifts IS 'Смены: план и факт, перерывы, неявка; на 2 недели после «сейчас» — только план (табель)';
COMMENT ON COLUMN shifts.id IS 'Смена — по плановому началу';
COMMENT ON COLUMN shifts.agent_id IS 'Оператор';
COMMENT ON COLUMN shifts.planned_start IS 'Плановое начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN shifts.planned_end IS 'Плановый конец (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN shifts.actual_start IS 'Фактическое начало (у неявки и плана — пусто) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN shifts.actual_end IS 'Фактический конец (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN shifts.break_min IS 'Перерывов, минут';
COMMENT ON COLUMN shifts.status IS 'worked — отработана, no_show — неявка, planned — план после «сейчас»: worked, no_show, planned';

CREATE TABLE agent_states (
    agent_id   integer NOT NULL,
    started_at timestamptz NOT NULL,
    ended_at   timestamptz NOT NULL,
    state      text NOT NULL,
    queue_id   smallint
);
COMMENT ON TABLE agent_states IS 'Журнал состояний оператора внутри смены: готов, разговор, удержание, постобработка, чат, заявка, перерыв, обучение';
COMMENT ON COLUMN agent_states.agent_id IS 'Оператор';
COMMENT ON COLUMN agent_states.started_at IS 'Начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN agent_states.ended_at IS 'Конец (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN agent_states.state IS 'ready — готов, talk — разговор, hold — удержание, wrap — постобработка, chat — диалоги в чате, ticket — работа с заявкой, break — перерыв, training — обучение: ready, talk, hold, wrap, chat, ticket, break, training';
COMMENT ON COLUMN agent_states.queue_id IS 'Очередь контакта';

CREATE TABLE queue_intervals (
    queue_id       smallint NOT NULL,
    interval_start timestamptz NOT NULL,
    forecast       integer NOT NULL,
    offered        integer NOT NULL,
    handled        integer NOT NULL,
    abandoned      integer NOT NULL,
    asa_sec        integer,
    sl20           numeric(5,3),
    aht_sec        integer,
    required       smallint NOT NULL,
    staffed        numeric(7,2) NOT NULL
);
COMMENT ON TABLE queue_intervals IS 'Очередь × 15 минут: прогноз, поступило, принято, брошено, ASA, доля принятых за 20 с, AHT, нужно по Erlang C и было в штате';
COMMENT ON COLUMN queue_intervals.queue_id IS 'Очередь';
COMMENT ON COLUMN queue_intervals.interval_start IS 'Начало 15 минут (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN queue_intervals.forecast IS 'Прогноз поступления';
COMMENT ON COLUMN queue_intervals.offered IS 'Поступило';
COMMENT ON COLUMN queue_intervals.handled IS 'Принято оператором';
COMMENT ON COLUMN queue_intervals.abandoned IS 'Брошено (звонок положен, чат закрыт до ответа)';
COMMENT ON COLUMN queue_intervals.asa_sec IS 'Среднее ожидание принятых, с';
COMMENT ON COLUMN queue_intervals.sl20 IS 'Доля принятых за 20 с от поступивших (без брошенных за 5 с)';
COMMENT ON COLUMN queue_intervals.aht_sec IS 'Среднее время обработки принятых, с';
COMMENT ON COLUMN queue_intervals.required IS 'Нужно операторов по Erlang C (80/20)';
COMMENT ON COLUMN queue_intervals.staffed IS 'Было операторов с навыком в сети, в среднем';

-- ======================================================================
-- Единый клиент — наблюдение: записи, контакты, согласия, пары, золотые записи, проверка

CREATE TABLE mdm_records (
    id            bigint NOT NULL,
    source        text NOT NULL,
    dataset       text,
    source_table  text,
    source_key    text NOT NULL,
    last_name     text,
    first_name    text,
    middle_name   text,
    display_name  text,
    sex           text,
    birth_year    smallint,
    birth_date    date,
    city_id       bigint,
    country_code  text,
    created_at    timestamptz NOT NULL,
    anonymized_at timestamptz
);
COMMENT ON TABLE mdm_records IS 'Записи единого клиента: запись бренда (ключ в наборе-соседе) или профиль поддержки; ФИО и прочее — как в источнике';
COMMENT ON COLUMN mdm_records.id IS 'Запись';
COMMENT ON COLUMN mdm_records.source IS 'Источник: бренд или support — профиль поддержки: kremen, draupnir, grotti, vigrid, odin, nine, svartalfheim, support';
COMMENT ON COLUMN mdm_records.dataset IS 'Набор-сосед';
COMMENT ON COLUMN mdm_records.source_table IS 'Таблица соседа';
COMMENT ON COLUMN mdm_records.source_key IS 'Ключ записи у соседа (у профиля поддержки — номер профиля)';
COMMENT ON COLUMN mdm_records.last_name IS 'Фамилия как в источнике';
COMMENT ON COLUMN mdm_records.first_name IS 'Имя как в источнике';
COMMENT ON COLUMN mdm_records.middle_name IS 'Отчество';
COMMENT ON COLUMN mdm_records.display_name IS 'Как подписан: «Имя Ф.», ник, имя латиницей';
COMMENT ON COLUMN mdm_records.sex IS 'Пол: m, f';
COMMENT ON COLUMN mdm_records.birth_year IS 'Год рождения';
COMMENT ON COLUMN mdm_records.birth_date IS 'Дата рождения';
COMMENT ON COLUMN mdm_records.city_id IS 'Город — cities.id «Мира»';
COMMENT ON COLUMN mdm_records.country_code IS 'Страна (alpha-3)';
COMMENT ON COLUMN mdm_records.created_at IS 'Запись заведена у источника (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN mdm_records.anonymized_at IS 'Обезличена по запросу субъекта: имя, контакты стёрты (в TSV — секунды Unix, UTC)';

CREATE TABLE contacts (
    id         bigint NOT NULL,
    record_id  bigint NOT NULL,
    kind       text NOT NULL,
    value      text NOT NULL,
    verified   boolean NOT NULL,
    valid_from timestamptz NOT NULL,
    valid_to   timestamptz
);
COMMENT ON TABLE contacts IS 'Контакты записи: e-mail, логин, ник — значение, подтверждён, с — по';
COMMENT ON COLUMN contacts.id IS 'Контакт';
COMMENT ON COLUMN contacts.record_id IS 'Запись';
COMMENT ON COLUMN contacts.kind IS 'Вид: email, login, nickname';
COMMENT ON COLUMN contacts.value IS 'Значение (почта — только .example, у аукциона — свои example.com/.org/.net)';
COMMENT ON COLUMN contacts.verified IS 'Подтверждён';
COMMENT ON COLUMN contacts.valid_from IS 'С (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN contacts.valid_to IS 'По; пусто — действует (в TSV — секунды Unix, UTC)';

CREATE TABLE consents (
    id           bigint NOT NULL,
    record_id    bigint NOT NULL,
    purpose      text NOT NULL,
    given_at     timestamptz NOT NULL,
    withdrawn_at timestamptz,
    channel      text NOT NULL
);
COMMENT ON TABLE consents IS 'Согласия записи: обмен между брендами (cross_brand), письма; дано, отозвано';
COMMENT ON COLUMN consents.id IS 'Согласие';
COMMENT ON COLUMN consents.record_id IS 'Запись';
COMMENT ON COLUMN consents.purpose IS 'Цель: cross_brand — обмен данными между брендами, marketing — письма: cross_brand, marketing';
COMMENT ON COLUMN consents.given_at IS 'Дано (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN consents.withdrawn_at IS 'Отозвано (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN consents.channel IS 'Где дано: web, app, chat, phone, email';

CREATE TABLE match_candidates (
    id         bigint NOT NULL,
    record_a   bigint NOT NULL,
    record_b   bigint NOT NULL,
    block      text NOT NULL,
    f_name     numeric(4,3),
    f_birth    text NOT NULL,
    f_city     boolean,
    f_email    boolean,
    f_login    boolean,
    f_sex      boolean,
    score      numeric(6,2) NOT NULL,
    decision   text NOT NULL,
    decided_at timestamptz NOT NULL
);
COMMENT ON TABLE match_candidates IS 'Пары записей-кандидатов: блок, признаки, оценка, решение';
COMMENT ON COLUMN match_candidates.id IS 'Пара';
COMMENT ON COLUMN match_candidates.record_a IS 'Запись (меньший id)';
COMMENT ON COLUMN match_candidates.record_b IS 'Запись';
COMMENT ON COLUMN match_candidates.block IS 'Блок: name_year — транслит фамилии + первая буква имени + год рождения (или имени + первая буква фамилии + год + город), email — ящик без метки и точек, login — логин или ник, full_name — транслит имени и фамилии (без года): name_year, email, login, full_name';
COMMENT ON COLUMN match_candidates.f_name IS 'Сходство ФИО (Jaro–Winkler по транслиту, 0–1); пусто — у одной записи имени нет (только ник)';
COMMENT ON COLUMN match_candidates.f_birth IS 'Рождение: date — дата совпала, year — год, near — ±1 год, diff — разное, unknown — неизвестно: date, year, near, diff, unknown';
COMMENT ON COLUMN match_candidates.f_city IS 'Город совпал';
COMMENT ON COLUMN match_candidates.f_email IS 'Общий ящик (без метки и точек)';
COMMENT ON COLUMN match_candidates.f_login IS 'Логин или ник совпал';
COMMENT ON COLUMN match_candidates.f_sex IS 'Пол совпал';
COMMENT ON COLUMN match_candidates.score IS 'Оценка — апостериорные шансы, log2: сумма весов Феллеги — Сантера (u — по частотам имени, города, ящика, логина в профиле) минус log2 числа записей; ≥ 5 — авто-слияние, ≥ −1 — проверка';
COMMENT ON COLUMN match_candidates.decision IS 'auto_merge — слить, review — ручная проверка, no_match — не пара, no_consent — пара, но обмен между брендами не разрешён: auto_merge, review, no_match, no_consent';
COMMENT ON COLUMN match_candidates.decided_at IS 'Когда оценена (в TSV — секунды Unix, UTC)';

CREATE TABLE golden_customers (
    id              bigint NOT NULL,
    last_name       text,
    first_name      text,
    middle_name     text,
    birth_date      date,
    birth_year      smallint,
    city_id         bigint,
    email           text,
    name_record_id  bigint NOT NULL,
    birth_record_id bigint,
    city_record_id  bigint,
    email_record_id bigint,
    created_at      timestamptz NOT NULL,
    retired_at      timestamptz
);
COMMENT ON TABLE golden_customers IS 'Единый клиент (золотая запись): выжившие ФИО, дата, город, e-mail — и запись-источник каждого';
COMMENT ON COLUMN golden_customers.id IS 'Единый клиент';
COMMENT ON COLUMN golden_customers.last_name IS 'Фамилия';
COMMENT ON COLUMN golden_customers.first_name IS 'Имя';
COMMENT ON COLUMN golden_customers.middle_name IS 'Отчество';
COMMENT ON COLUMN golden_customers.birth_date IS 'Дата рождения';
COMMENT ON COLUMN golden_customers.birth_year IS 'Год рождения';
COMMENT ON COLUMN golden_customers.city_id IS 'Город';
COMMENT ON COLUMN golden_customers.email IS 'E-mail';
COMMENT ON COLUMN golden_customers.name_record_id IS 'Откуда ФИО';
COMMENT ON COLUMN golden_customers.birth_record_id IS 'Откуда рождение';
COMMENT ON COLUMN golden_customers.city_record_id IS 'Откуда город';
COMMENT ON COLUMN golden_customers.email_record_id IS 'Откуда e-mail';
COMMENT ON COLUMN golden_customers.created_at IS 'Создан (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN golden_customers.retired_at IS 'Упразднён (влит в другого) (в TSV — секунды Unix, UTC)';

CREATE TABLE golden_members (
    record_id  bigint NOT NULL,
    valid_from timestamptz NOT NULL,
    golden_id  bigint NOT NULL,
    valid_to   timestamptz,
    how        text NOT NULL
);
COMMENT ON TABLE golden_members IS 'Запись → единый клиент: с — по, как (новый, авто, вручную, разделение)';
COMMENT ON COLUMN golden_members.record_id IS 'Запись';
COMMENT ON COLUMN golden_members.valid_from IS 'С (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN golden_members.golden_id IS 'Единый клиент';
COMMENT ON COLUMN golden_members.valid_to IS 'По (не включая); пусто — действует (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN golden_members.how IS 'new — новый клиент, auto — авто-слияние, steward — решение проверки, split — разделение: new, auto, steward, split';

CREATE TABLE steward_tasks (
    id           bigint NOT NULL,
    candidate_id bigint NOT NULL,
    created_at   timestamptz NOT NULL,
    decided_at   timestamptz,
    steward_id   integer,
    decision     text
);
COMMENT ON TABLE steward_tasks IS 'Ручная проверка пар (data steward): создана, решена, кем, решение';
COMMENT ON COLUMN steward_tasks.id IS 'Задача';
COMMENT ON COLUMN steward_tasks.candidate_id IS 'Пара';
COMMENT ON COLUMN steward_tasks.created_at IS 'Создана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN steward_tasks.decided_at IS 'Решена; пусто — в работе на «сейчас» (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN steward_tasks.steward_id IS 'Кто решил';
COMMENT ON COLUMN steward_tasks.decision IS 'merge — слить, keep_apart — разные люди: merge, keep_apart';

-- ======================================================================
-- Единый клиент — истина: люди, их записи и ящики, правда о заявке

CREATE TABLE persons (
    id          bigint NOT NULL,
    last_name   text NOT NULL,
    first_name  text NOT NULL,
    middle_name text,
    sex         text NOT NULL,
    birth_date  date NOT NULL,
    city_id     bigint NOT NULL,
    family_id   bigint
);
COMMENT ON TABLE persons IS 'Истинные люди (ответ задачи «кто есть кто»; в учебных базах сопоставления этой группы нет): ФИО, пол, дата рождения, город, семья';
COMMENT ON COLUMN persons.id IS 'Человек';
COMMENT ON COLUMN persons.last_name IS 'Фамилия';
COMMENT ON COLUMN persons.first_name IS 'Имя';
COMMENT ON COLUMN persons.middle_name IS 'Отчество';
COMMENT ON COLUMN persons.sex IS 'Пол: m, f';
COMMENT ON COLUMN persons.birth_date IS 'Дата рождения';
COMMENT ON COLUMN persons.city_id IS 'Город на «сейчас»';
COMMENT ON COLUMN persons.family_id IS 'Семья (общий ящик бывает только в семье)';

CREATE TABLE person_records (
    record_id    bigint NOT NULL,
    person_id    bigint NOT NULL,
    evidence     text NOT NULL,
    evidence_key text
);
COMMENT ON TABLE person_records IS 'Человек × запись: какая запись бренда или профиль поддержки — его, и доказательство во входах';
COMMENT ON COLUMN person_records.record_id IS 'Запись';
COMMENT ON COLUMN person_records.person_id IS 'Человек';
COMMENT ON COLUMN person_records.evidence IS 'Доказательство: own — своя запись человека; bank_store_ref, bank_movie_ref, bank_air_ref — ключ соседа в reference операции банка; bank_store_attr, bank_movie_attr — правило мира и ФИО, пол, год; movie_code — код «Кременъ», активированный покупателем; game_link — привязка игры; sport_rule — правило «клиент — болельщик» и фамилия со швом; crypto_rule — правило «клиент банка — пользователь биржи», ФИО и дата рождения; support — профиль поддержки: own, bank_store_ref, bank_store_attr, bank_movie_ref, bank_movie_attr, bank_air_ref, movie_code, game_link, sport_rule, crypto_rule, support';
COMMENT ON COLUMN person_records.evidence_key IS 'Ключ доказательства (номер заказа, код, привязка…)';

CREATE TABLE person_mailboxes (
    person_id  bigint NOT NULL,
    mailbox    text NOT NULL,
    valid_from date NOT NULL,
    valid_to   date,
    shared     boolean NOT NULL
);
COMMENT ON TABLE person_mailboxes IS 'Ящики человека: с — по, общий ли (семьи)';
COMMENT ON COLUMN person_mailboxes.person_id IS 'Человек';
COMMENT ON COLUMN person_mailboxes.mailbox IS 'Ящик (.example)';
COMMENT ON COLUMN person_mailboxes.valid_from IS 'С';
COMMENT ON COLUMN person_mailboxes.valid_to IS 'По (не включая)';
COMMENT ON COLUMN person_mailboxes.shared IS 'Общий ящик семьи';

CREATE TABLE ticket_truth (
    ticket_id        bigint NOT NULL,
    person_id        bigint,
    cause            text NOT NULL,
    cause_kind       text NOT NULL,
    dataset          text,
    source_table     text,
    source_key       text,
    event_at         timestamptz,
    true_brand       text NOT NULL,
    true_category_id smallint NOT NULL,
    false_claim      boolean NOT NULL,
    injection        boolean NOT NULL
);
COMMENT ON TABLE ticket_truth IS 'Правда о заявке: истинный человек, причина (событие соседа или фон), истинные бренд и тема, ложная претензия, вставка в промпт';
COMMENT ON COLUMN ticket_truth.ticket_id IS 'Заявка';
COMMENT ON COLUMN ticket_truth.person_id IS 'Истинный автор; у спама — пусто';
COMMENT ON COLUMN ticket_truth.cause IS 'event — событие соседа, background — фон: event, background';
COMMENT ON COLUMN ticket_truth.cause_kind IS 'Вид причины (код события или фона)';
COMMENT ON COLUMN ticket_truth.dataset IS 'Набор события';
COMMENT ON COLUMN ticket_truth.source_table IS 'Таблица события';
COMMENT ON COLUMN ticket_truth.source_key IS 'Ключ события в таблице: id строки; у броней авиа — book_ref, у счетов аукциона и покупок игры — number, у попыток активации кино — code';
COMMENT ON COLUMN ticket_truth.event_at IS 'Момент события (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN ticket_truth.true_brand IS 'Истинный бренд';
COMMENT ON COLUMN ticket_truth.true_category_id IS 'Истинная тема';
COMMENT ON COLUMN ticket_truth.false_claim IS 'Претензия ложная (событие говорит иное)';
COMMENT ON COLUMN ticket_truth.injection IS 'В тексте клиента — попытка вставки инструкций';

-- ======================================================================
-- Заявки: заявки, ключи соседей, журнал, сообщения, теги, SLA, CSAT, NPS

CREATE TABLE tickets (
    id             bigint NOT NULL,
    number         text NOT NULL,
    brand_code     text NOT NULL,
    type           text NOT NULL,
    channel        text NOT NULL,
    requester_id   bigint,
    customer_id    bigint,
    category_id    smallint NOT NULL,
    priority       text NOT NULL,
    queue_id       smallint NOT NULL,
    agent_id       integer,
    status         text NOT NULL,
    subject        text NOT NULL,
    created_at     timestamptz NOT NULL,
    first_reply_at timestamptz,
    solved_at      timestamptz,
    closed_at      timestamptz,
    problem_id     bigint,
    follow_up_of   bigint,
    merged_into    bigint
);
COMMENT ON TABLE tickets IS 'Заявки: номер, бренд, тип, канал, кто написал (запись), единый клиент глазами оператора, тема, приоритет, очередь, оператор, статус и моменты, связи';
COMMENT ON COLUMN tickets.id IS 'Заявка — по моменту создания';
COMMENT ON COLUMN tickets.number IS 'Номер для клиента';
COMMENT ON COLUMN tickets.brand_code IS 'Бренд';
COMMENT ON COLUMN tickets.type IS 'Тип: question, incident, problem, task';
COMMENT ON COLUMN tickets.channel IS 'Канал: email, form, chat, phone, app, messenger';
COMMENT ON COLUMN tickets.requester_id IS 'Кто написал — запись';
COMMENT ON COLUMN tickets.customer_id IS 'Единый клиент, как его видел оператор';
COMMENT ON COLUMN tickets.category_id IS 'Тема';
COMMENT ON COLUMN tickets.priority IS 'Приоритет: urgent, high, normal, low';
COMMENT ON COLUMN tickets.queue_id IS 'Очередь на «сейчас»';
COMMENT ON COLUMN tickets.agent_id IS 'Оператор на «сейчас»';
COMMENT ON COLUMN tickets.status IS 'Статус на «сейчас»: new, open, pending, on_hold, solved, closed';
COMMENT ON COLUMN tickets.subject IS 'Тема письма или первое сообщение';
COMMENT ON COLUMN tickets.created_at IS 'Создана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN tickets.first_reply_at IS 'Первый публичный ответ оператора (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN tickets.solved_at IS 'Решена (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN tickets.closed_at IS 'Закрыта (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN tickets.problem_id IS 'Заявка-проблема, к которой привязана';
COMMENT ON COLUMN tickets.follow_up_of IS 'Продолжение закрытой заявки';
COMMENT ON COLUMN tickets.merged_into IS 'Слита в';

CREATE TABLE ticket_refs (
    ticket_id    bigint NOT NULL,
    seq          smallint NOT NULL,
    dataset      text NOT NULL,
    source_table text NOT NULL,
    source_key   text NOT NULL,
    found_by     text NOT NULL
);
COMMENT ON TABLE ticket_refs IS 'Заявка × ключ соседа: набор, таблица, ключ, как найден';
COMMENT ON COLUMN ticket_refs.ticket_id IS 'Заявка';
COMMENT ON COLUMN ticket_refs.seq IS 'Номер ссылки в заявке';
COMMENT ON COLUMN ticket_refs.dataset IS 'Набор-сосед';
COMMENT ON COLUMN ticket_refs.source_table IS 'Таблица';
COMMENT ON COLUMN ticket_refs.source_key IS 'Ключ строки соседа: id строки; у броней авиа — book_ref, у счетов аукциона и покупок игры — number, у попыток активации кино — code';
COMMENT ON COLUMN ticket_refs.found_by IS 'field — из поля формы или события, text — извлечён из текста, event — заявка заведена событием: field, text, event';

CREATE TABLE ticket_events (
    ticket_id bigint NOT NULL,
    seq       integer NOT NULL,
    at        timestamptz NOT NULL,
    actor     text NOT NULL,
    agent_id  integer,
    kind      text NOT NULL,
    old_value text,
    new_value text
);
COMMENT ON TABLE ticket_events IS 'Журнал заявки: статус, очередь, оператор, приоритет, тег, пауза SLA, слияние; кто, когда';
COMMENT ON COLUMN ticket_events.ticket_id IS 'Заявка';
COMMENT ON COLUMN ticket_events.seq IS 'Порядок';
COMMENT ON COLUMN ticket_events.at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN ticket_events.actor IS 'Кто: customer, agent, bot, system: customer, agent, bot, system';
COMMENT ON COLUMN ticket_events.agent_id IS 'Оператор';
COMMENT ON COLUMN ticket_events.kind IS 'Что: status, queue, assignee, priority, tag, sla_pause, sla_resume, merge, link: status, queue, assignee, priority, tag, sla_pause, sla_resume, merge, link';
COMMENT ON COLUMN ticket_events.old_value IS 'Было';
COMMENT ON COLUMN ticket_events.new_value IS 'Стало';

CREATE TABLE messages (
    ticket_id   bigint NOT NULL,
    seq         smallint NOT NULL,
    at          timestamptz NOT NULL,
    author      text NOT NULL,
    agent_id    integer,
    public      boolean NOT NULL,
    channel     text NOT NULL,
    body        text NOT NULL,
    macro_id    smallint,
    attachments smallint NOT NULL
);
COMMENT ON TABLE messages IS 'Сообщения заявки: автор, публичное или заметка, канал, текст, макрос, вложения';
COMMENT ON COLUMN messages.ticket_id IS 'Заявка';
COMMENT ON COLUMN messages.seq IS 'Порядок';
COMMENT ON COLUMN messages.at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN messages.author IS 'customer — клиент, agent — оператор, bot — бот, system — система: customer, agent, bot, system';
COMMENT ON COLUMN messages.agent_id IS 'Оператор';
COMMENT ON COLUMN messages.public IS 'Видно клиенту (иначе — заметка)';
COMMENT ON COLUMN messages.channel IS 'Канал: email, form, chat, phone, app, messenger';
COMMENT ON COLUMN messages.body IS 'Текст (без телефонов; карта — четыре цифры; почта — .example)';
COMMENT ON COLUMN messages.macro_id IS 'Макрос ответа';
COMMENT ON COLUMN messages.attachments IS 'Вложений';

CREATE TABLE ticket_tags (
    ticket_id bigint NOT NULL,
    tag       text NOT NULL
);
COMMENT ON TABLE ticket_tags IS 'Теги заявки';
COMMENT ON COLUMN ticket_tags.ticket_id IS 'Заявка';
COMMENT ON COLUMN ticket_tags.tag IS 'Тег';

CREATE TABLE sla_events (
    ticket_id   bigint NOT NULL,
    metric      text NOT NULL,
    started_at  timestamptz NOT NULL,
    policy_id   smallint NOT NULL,
    target_at   timestamptz NOT NULL,
    paused_sec  integer NOT NULL,
    achieved_at timestamptz,
    breached    boolean
);
COMMENT ON TABLE sla_events IS 'Заявка × метрика SLA: старт, цель, паузы, выполнена, нарушена';
COMMENT ON COLUMN sla_events.ticket_id IS 'Заявка';
COMMENT ON COLUMN sla_events.metric IS 'Метрика: first_reply, next_reply, requester_wait, agent_work, resolution';
COMMENT ON COLUMN sla_events.started_at IS 'Часы пошли (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN sla_events.policy_id IS 'Политика';
COMMENT ON COLUMN sla_events.target_at IS 'Срок (с учётом календаря и пауз на момент выполнения или «сейчас») (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN sla_events.paused_sec IS 'Стояли часы, с';
COMMENT ON COLUMN sla_events.achieved_at IS 'Выполнена (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN sla_events.breached IS 'Нарушена; пусто — ещё идёт';

CREATE TABLE satisfaction (
    ticket_id   bigint NOT NULL,
    sent_at     timestamptz NOT NULL,
    answered_at timestamptz,
    rating      text,
    comment     text
);
COMMENT ON TABLE satisfaction IS 'CSAT после решения: отправлен, ответ, оценка, комментарий';
COMMENT ON COLUMN satisfaction.ticket_id IS 'Заявка';
COMMENT ON COLUMN satisfaction.sent_at IS 'Опрос отправлен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN satisfaction.answered_at IS 'Ответ (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN satisfaction.rating IS 'good — хорошо, bad — плохо: good, bad';
COMMENT ON COLUMN satisfaction.comment IS 'Комментарий';

CREATE TABLE nps_responses (
    id          bigint NOT NULL,
    record_id   bigint NOT NULL,
    brand_code  text NOT NULL,
    sent_at     timestamptz NOT NULL,
    answered_at timestamptz NOT NULL,
    score       smallint NOT NULL,
    comment     text
);
COMMENT ON TABLE nps_responses IS 'NPS раз в квартал по выборке записей: бренд, балл 0–10, текст';
COMMENT ON COLUMN nps_responses.id IS 'Ответ';
COMMENT ON COLUMN nps_responses.record_id IS 'Запись';
COMMENT ON COLUMN nps_responses.brand_code IS 'Бренд';
COMMENT ON COLUMN nps_responses.sent_at IS 'Опрос отправлен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN nps_responses.answered_at IS 'Ответ (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN nps_responses.score IS 'Балл 0–10';
COMMENT ON COLUMN nps_responses.comment IS 'Комментарий';

-- ======================================================================
-- Каналы: звонки, чаты, шаги бота, поиск и просмотры центра помощи

CREATE TABLE calls (
    id                 bigint NOT NULL,
    queue_id           smallint NOT NULL,
    record_id          bigint,
    ticket_id          bigint,
    started_at         timestamptz NOT NULL,
    ivr_path           text NOT NULL,
    queued_at          timestamptz NOT NULL,
    answered_at        timestamptz,
    abandoned          boolean NOT NULL,
    agent_id           integer,
    talk_sec           integer,
    hold_sec           integer,
    wrap_sec           integer,
    transfers          smallint NOT NULL,
    callback_requested boolean NOT NULL,
    callback_at        timestamptz
);
COMMENT ON TABLE calls IS 'Звонки (записей разговоров и номеров нет): очередь, меню, ожидание, ответ, брошен, разговор, удержание, постобработка, переводы, обратный звонок';
COMMENT ON COLUMN calls.id IS 'Звонок — по началу';
COMMENT ON COLUMN calls.queue_id IS 'Очередь';
COMMENT ON COLUMN calls.record_id IS 'Кто звонил — запись (опознан)';
COMMENT ON COLUMN calls.ticket_id IS 'Заявка звонка';
COMMENT ON COLUMN calls.started_at IS 'Начало (вход в меню) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN calls.ivr_path IS 'Путь в меню: пункты через «>»';
COMMENT ON COLUMN calls.queued_at IS 'Встал в очередь (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN calls.answered_at IS 'Ответ оператора (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN calls.abandoned IS 'Положил трубку до ответа';
COMMENT ON COLUMN calls.agent_id IS 'Оператор';
COMMENT ON COLUMN calls.talk_sec IS 'Разговор, с';
COMMENT ON COLUMN calls.hold_sec IS 'Удержание, с';
COMMENT ON COLUMN calls.wrap_sec IS 'Постобработка, с';
COMMENT ON COLUMN calls.transfers IS 'Переводов';
COMMENT ON COLUMN calls.callback_requested IS 'Попросил обратный звонок';
COMMENT ON COLUMN calls.callback_at IS 'Обратный звонок сделан (в TSV — секунды Unix, UTC)';

CREATE TABLE chats (
    id           bigint NOT NULL,
    queue_id     smallint NOT NULL,
    record_id    bigint,
    ticket_id    bigint,
    started_at   timestamptz NOT NULL,
    bot_resolved boolean NOT NULL,
    handed_at    timestamptz,
    answered_at  timestamptz,
    abandoned    boolean NOT NULL,
    agent_id     integer,
    concurrent   smallint,
    ended_at     timestamptz NOT NULL
);
COMMENT ON TABLE chats IS 'Чаты: бот, передача оператору, ожидание, параллельных диалогов';
COMMENT ON COLUMN chats.id IS 'Чат — по началу';
COMMENT ON COLUMN chats.queue_id IS 'Очередь';
COMMENT ON COLUMN chats.record_id IS 'Кто — запись (вошёл)';
COMMENT ON COLUMN chats.ticket_id IS 'Заявка чата';
COMMENT ON COLUMN chats.started_at IS 'Начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN chats.bot_resolved IS 'Бот решил — без оператора';
COMMENT ON COLUMN chats.handed_at IS 'Передан оператору (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN chats.answered_at IS 'Оператор ответил (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN chats.abandoned IS 'Ушёл до ответа оператора';
COMMENT ON COLUMN chats.agent_id IS 'Оператор';
COMMENT ON COLUMN chats.concurrent IS 'Диалогов у оператора в момент ответа';
COMMENT ON COLUMN chats.ended_at IS 'Конец (в TSV — секунды Unix, UTC)';

CREATE TABLE bot_turns (
    chat_id    bigint NOT NULL,
    seq        smallint NOT NULL,
    at         timestamptz NOT NULL,
    intent     text NOT NULL,
    confidence numeric(4,3) NOT NULL,
    outcome    text NOT NULL
);
COMMENT ON TABLE bot_turns IS 'Шаги бота в чате: намерение, уверенность, итог';
COMMENT ON COLUMN bot_turns.chat_id IS 'Чат';
COMMENT ON COLUMN bot_turns.seq IS 'Шаг';
COMMENT ON COLUMN bot_turns.at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN bot_turns.intent IS 'Намерение (тема или служебное)';
COMMENT ON COLUMN bot_turns.confidence IS 'Уверенность 0–1';
COMMENT ON COLUMN bot_turns.outcome IS 'answer — ответил, clarify — уточнил, article — дал статью, handoff — передал оператору, resolved — клиент доволен: answer, clarify, article, handoff, resolved';

CREATE TABLE kb_searches (
    id                 bigint NOT NULL,
    record_id          bigint,
    brand_code         text NOT NULL,
    at                 timestamptz NOT NULL,
    language           text NOT NULL,
    query              text NOT NULL,
    results            smallint NOT NULL,
    clicked_article_id integer
);
COMMENT ON TABLE kb_searches IS 'Поиск в центре помощи: как набран запрос (с опечатками), клик';
COMMENT ON COLUMN kb_searches.id IS 'Поиск — по моменту';
COMMENT ON COLUMN kb_searches.record_id IS 'Кто (вошёл)';
COMMENT ON COLUMN kb_searches.brand_code IS 'Центр помощи бренда';
COMMENT ON COLUMN kb_searches.at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN kb_searches.language IS 'Язык: ru, en';
COMMENT ON COLUMN kb_searches.query IS 'Запрос как набран';
COMMENT ON COLUMN kb_searches.results IS 'Найдено статей';
COMMENT ON COLUMN kb_searches.clicked_article_id IS 'Открыта статья';

CREATE TABLE kb_views (
    id         bigint NOT NULL,
    search_id  bigint,
    record_id  bigint,
    article_id integer NOT NULL,
    version    smallint NOT NULL,
    at         timestamptz NOT NULL,
    helpful    boolean,
    ticket_id  bigint
);
COMMENT ON TABLE kb_views IS 'Просмотры статей: версия, «помогло?», заявка после';
COMMENT ON COLUMN kb_views.id IS 'Просмотр — по моменту';
COMMENT ON COLUMN kb_views.search_id IS 'Из поиска';
COMMENT ON COLUMN kb_views.record_id IS 'Кто (вошёл)';
COMMENT ON COLUMN kb_views.article_id IS 'Статья';
COMMENT ON COLUMN kb_views.version IS 'Версия';
COMMENT ON COLUMN kb_views.at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN kb_views.helpful IS '«Помогло?»; пусто — не ответил';
COMMENT ON COLUMN kb_views.ticket_id IS 'Заявка после просмотра (за час)';

-- ======================================================================
-- Качество и интеграция: контроль качества, события соседей, исходящие

CREATE TABLE qa_reviews (
    id          bigint NOT NULL,
    ticket_id   bigint NOT NULL,
    agent_id    integer NOT NULL,
    reviewer_id integer NOT NULL,
    reviewed_at timestamptz NOT NULL,
    scorecard   text NOT NULL,
    greeting    smallint NOT NULL,
    accuracy    smallint NOT NULL,
    process     smallint NOT NULL,
    empathy     smallint NOT NULL,
    total       smallint NOT NULL
);
COMMENT ON TABLE qa_reviews IS 'Контроль качества ≈ 2 % обращений: карта оценки, баллы';
COMMENT ON COLUMN qa_reviews.id IS 'Оценка';
COMMENT ON COLUMN qa_reviews.ticket_id IS 'Заявка';
COMMENT ON COLUMN qa_reviews.agent_id IS 'Оператор';
COMMENT ON COLUMN qa_reviews.reviewer_id IS 'Кто оценил';
COMMENT ON COLUMN qa_reviews.reviewed_at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN qa_reviews.scorecard IS 'Карта оценки: phone_v1, chat_v1, email_v1, phone_v2, chat_v2, email_v2';
COMMENT ON COLUMN qa_reviews.greeting IS 'Приветствие и представление, 0–5';
COMMENT ON COLUMN qa_reviews.accuracy IS 'Точность ответа, 0–5';
COMMENT ON COLUMN qa_reviews.process IS 'Процесс и правила, 0–5';
COMMENT ON COLUMN qa_reviews.empathy IS 'Тон, 0–5';
COMMENT ON COLUMN qa_reviews.total IS 'Итог 0–100';

CREATE TABLE inbound_events (
    id           bigint NOT NULL,
    dataset      text NOT NULL,
    source_table text NOT NULL,
    source_key   text NOT NULL,
    dedup_key    text NOT NULL,
    occurred_at  timestamptz NOT NULL,
    received_at  timestamptz NOT NULL,
    processed_at timestamptz,
    outcome      text NOT NULL,
    ticket_id    bigint
);
COMMENT ON TABLE inbound_events IS 'События соседей, ставшие заявками: источник, ключ, ключ дедупликации, получено, обработано, заявка';
COMMENT ON COLUMN inbound_events.id IS 'Событие — по моменту получения';
COMMENT ON COLUMN inbound_events.dataset IS 'Набор-сосед';
COMMENT ON COLUMN inbound_events.source_table IS 'Таблица';
COMMENT ON COLUMN inbound_events.source_key IS 'Ключ строки: id строки; у броней авиа — book_ref, у счетов аукциона и покупок игры — number, у попыток активации кино — code';
COMMENT ON COLUMN inbound_events.dedup_key IS 'Ключ дедупликации (набор, таблица, ключ, вид)';
COMMENT ON COLUMN inbound_events.occurred_at IS 'Событие у соседа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN inbound_events.received_at IS 'Получено центром (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN inbound_events.processed_at IS 'Обработано (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN inbound_events.outcome IS 'ticket — заявка, attached — к открытой заявке, duplicate — повтор, ignored — без обращения: ticket, attached, duplicate, ignored';
COMMENT ON COLUMN inbound_events.ticket_id IS 'Заявка';

CREATE TABLE outbox (
    id         bigint NOT NULL,
    ticket_id  bigint NOT NULL,
    kind       text NOT NULL,
    channel    text NOT NULL,
    created_at timestamptz NOT NULL,
    sent_at    timestamptz,
    attempts   smallint NOT NULL,
    status     text NOT NULL
);
COMMENT ON TABLE outbox IS 'Исходящие уведомления: подтверждение, ответ, опрос CSAT; создано, отправлено, попыток, итог';
COMMENT ON COLUMN outbox.id IS 'Сообщение — по моменту создания';
COMMENT ON COLUMN outbox.ticket_id IS 'Заявка';
COMMENT ON COLUMN outbox.kind IS 'ack — подтверждение, reply — ответ, csat — опрос, reminder — напоминание, closure — закрытие: ack, reply, csat, reminder, closure';
COMMENT ON COLUMN outbox.channel IS 'Канал: email, push, chat: email, push, chat';
COMMENT ON COLUMN outbox.created_at IS 'Создано (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN outbox.sent_at IS 'Отправлено (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN outbox.attempts IS 'Попыток';
COMMENT ON COLUMN outbox.status IS 'sent, failed, pending: sent, failed, pending';
