-- net-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.
-- Сырые нагрузки — jsonb; в TSV они — компактный JSON одной строкой (без пробелов и обратной косой).

-- ======================================================================
-- Мир: клиенты провайдера, команды, площадки, адреса, узлы, сервисы

CREATE TABLE tenants (
    id      integer NOT NULL,
    code    text NOT NULL,
    name    text NOT NULL,
    kind    text NOT NULL,
    domain  text NOT NULL,
    dataset text,
    since   date NOT NULL
);
COMMENT ON TABLE tenants IS 'Клиенты провайдера «Хвергельмир» и он сам: у каждого — домен и набор-сосед';
COMMENT ON COLUMN tenants.id IS 'Клиент';
COMMENT ON COLUMN tenants.code IS 'Код';
COMMENT ON COLUMN tenants.name IS 'Название';
COMMENT ON COLUMN tenants.kind IS 'provider — сам провайдер (платформа), customer — клиент: provider, customer';
COMMENT ON COLUMN tenants.domain IS 'Домен (только .example)';
COMMENT ON COLUMN tenants.dataset IS 'Набор-сосед, чьи события этот клиент обслуживает на краю';
COMMENT ON COLUMN tenants.since IS 'Клиент провайдера с';

CREATE TABLE teams (
    id             integer NOT NULL,
    code           text NOT NULL,
    name           text NOT NULL,
    tenant_id      integer NOT NULL,
    kind           text NOT NULL,
    ack_target_min smallint NOT NULL
);
COMMENT ON TABLE teams IS 'Команды: продуктовые — у клиентов, платформенные — у провайдера; у каждой — неделя дежурства';
COMMENT ON COLUMN teams.id IS 'Команда';
COMMENT ON COLUMN teams.code IS 'Код';
COMMENT ON COLUMN teams.name IS 'Название';
COMMENT ON COLUMN teams.tenant_id IS 'Чья команда';
COMMENT ON COLUMN teams.kind IS 'product — сервисы клиента, platform — платформа провайдера: product, platform';
COMMENT ON COLUMN teams.ack_target_min IS 'Цель подтверждения вызова, мин: 5 — у пользовательских сервисов, 30 — у прочих';

CREATE TABLE engineers (
    id        integer NOT NULL,
    team_id   integer NOT NULL,
    name      text NOT NULL,
    role      text NOT NULL,
    joined_on date NOT NULL,
    left_on   date
);
COMMENT ON TABLE engineers IS 'Инженеры — выдуманные, «Имя Ф.»; телефонов и почты нет';
COMMENT ON COLUMN engineers.id IS 'Инженер';
COMMENT ON COLUMN engineers.team_id IS 'Команда';
COMMENT ON COLUMN engineers.name IS 'Имя и первая буква фамилии';
COMMENT ON COLUMN engineers.role IS 'Роль: engineer, senior, lead';
COMMENT ON COLUMN engineers.joined_on IS 'Пришёл';
COMMENT ON COLUMN engineers.left_on IS 'Ушёл';

CREATE TABLE sites (
    id              integer NOT NULL,
    code            text NOT NULL,
    kind            text NOT NULL,
    city_id         bigint NOT NULL,
    airport_code    text NOT NULL,
    country_code    text NOT NULL,
    serves          text NOT NULL,
    opened_on       date NOT NULL,
    closed_on       date,
    uplink          text NOT NULL,
    capacity_gbps   integer NOT NULL,
    public_prefix   text NOT NULL,
    internal_prefix text NOT NULL
);
COMMENT ON TABLE sites IS 'Площадки: ЦОДы (код — ИАТА аэропорта города и номер), точки CDN (код ИАТА), точки внешнего опроса (номер 9); город — World, аэропорт — авиа';
COMMENT ON COLUMN sites.id IS 'Площадка';
COMMENT ON COLUMN sites.code IS 'Код: SVO1 — ЦОД, KZN — точка CDN, KHV9 — точка опроса';
COMMENT ON COLUMN sites.kind IS 'dc — ЦОД, pop — точка CDN, probe — точка внешнего опроса: dc, pop, probe';
COMMENT ON COLUMN sites.city_id IS 'Город — cities.id набора World (wld-data-v1); мягкая ссылка';
COMMENT ON COLUMN sites.airport_code IS 'Главный аэропорт города — airports.airport_code авиа (air-data-v1); мягкая ссылка';
COMMENT ON COLUMN sites.country_code IS 'Страна — ISO 3166-1 alpha-3';
COMMENT ON COLUMN sites.serves IS 'Что обслуживает: all — всё, video — только видео (точки за рубежом), monitoring — опрос: all, video, monitoring';
COMMENT ON COLUMN sites.opened_on IS 'Открыта';
COMMENT ON COLUMN sites.closed_on IS 'Закрыта';
COMMENT ON COLUMN sites.uplink IS 'Канал: ix — точка обмена трафиком, transit — транзит, private — свой: ix, transit, private';
COMMENT ON COLUMN sites.capacity_gbps IS 'Ёмкость канала, Гбит/с';
COMMENT ON COLUMN sites.public_prefix IS 'Публичные адреса площадки — из сетей документации (CIDR)';
COMMENT ON COLUMN sites.internal_prefix IS 'Внутренние адреса площадки — 10.0.0.0/8 (CIDR)';

CREATE TABLE isps (
    id           integer NOT NULL,
    asn          integer NOT NULL,
    name         text NOT NULL,
    country_code text NOT NULL,
    kind         text NOT NULL
);
COMMENT ON TABLE isps IS 'Операторы связи — выдуманные, номера AS — из диапазонов документации (RFC 5398)';
COMMENT ON COLUMN isps.id IS 'Оператор';
COMMENT ON COLUMN isps.asn IS 'Номер AS: 64496–64511 и 65536–65551';
COMMENT ON COLUMN isps.name IS 'Название';
COMMENT ON COLUMN isps.country_code IS 'Страна регистрации — ISO 3166-1 alpha-3';
COMMENT ON COLUMN isps.kind IS 'Вид: provider, mobile, broadband, business, hosting';

CREATE TABLE subnets (
    id           integer NOT NULL,
    cidr         text NOT NULL,
    family       smallint NOT NULL,
    start_num    bigint,
    end_num      bigint,
    parent_id    integer,
    isp_id       integer NOT NULL,
    city_id      bigint,
    country_code text NOT NULL,
    valid_from   timestamptz NOT NULL,
    valid_to     timestamptz
);
COMMENT ON TABLE subnets IS 'Геобаза: префиксы операторов с городом и сроком действия (история переездов); IPv4 — 198.18.0.0/15 и сети документации, IPv6 — 2001:db8::/32';
COMMENT ON COLUMN subnets.id IS 'Префикс';
COMMENT ON COLUMN subnets.cidr IS 'Префикс (CIDR)';
COMMENT ON COLUMN subnets.family IS '4 или 6';
COMMENT ON COLUMN subnets.start_num IS 'Первый адрес числом (только IPv4)';
COMMENT ON COLUMN subnets.end_num IS 'Последний адрес числом (только IPv4)';
COMMENT ON COLUMN subnets.parent_id IS 'Объемлющий префикс (блок оператора); NULL — верхний';
COMMENT ON COLUMN subnets.isp_id IS 'Оператор';
COMMENT ON COLUMN subnets.city_id IS 'Город по геобазе — cities.id World; NULL — блок оператора без города';
COMMENT ON COLUMN subnets.country_code IS 'Страна по геобазе — ISO 3166-1 alpha-3';
COMMENT ON COLUMN subnets.valid_from IS 'Запись действует с (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN subnets.valid_to IS 'Запись действует по (исключая); NULL — действует (в TSV — секунды Unix, UTC)';

CREATE TABLE hosts (
    id                integer NOT NULL,
    site_id           integer NOT NULL,
    name              text NOT NULL,
    role              text NOT NULL,
    cores             smallint NOT NULL,
    memory_gb         integer NOT NULL,
    disk_gb           integer NOT NULL,
    ip                text NOT NULL,
    rack              text NOT NULL,
    commissioned_at   timestamptz NOT NULL,
    decommissioned_at timestamptz
);
COMMENT ON TABLE hosts IS 'Узлы: серверы ЦОДов (Kubernetes, базы, кэши, хранилища, очередь, бастионы, мониторинг, вход) и точек CDN; ввод и вывод — внутри окна. В каждом профиле — все; ряды и журналы — у парка профиля';
COMMENT ON COLUMN hosts.id IS 'Узел';
COMMENT ON COLUMN hosts.site_id IS 'Площадка';
COMMENT ON COLUMN hosts.name IS 'Имя: роль, площадка, номер (k8s-svo1-0412)';
COMMENT ON COLUMN hosts.role IS 'Роль: k8s, db, cache, storage, queue, bastion, monitoring, ingress, edge, probe';
COMMENT ON COLUMN hosts.cores IS 'Ядер';
COMMENT ON COLUMN hosts.memory_gb IS 'Память, ГБ';
COMMENT ON COLUMN hosts.disk_gb IS 'Диск, ГБ';
COMMENT ON COLUMN hosts.ip IS 'Адрес во внутренней сети 10.0.0.0/8';
COMMENT ON COLUMN hosts.rack IS 'Стойка';
COMMENT ON COLUMN hosts.commissioned_at IS 'Введён (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN hosts.decommissioned_at IS 'Выведен (в TSV — секунды Unix, UTC)';

CREATE TABLE services (
    id             integer NOT NULL,
    code           text NOT NULL,
    tenant_id      integer NOT NULL,
    team_id        integer NOT NULL,
    tier           smallint NOT NULL,
    kind           text NOT NULL,
    public_host    text,
    min_instances  smallint NOT NULL,
    max_instances  smallint NOT NULL,
    latency_slo_ms integer NOT NULL
);
COMMENT ON TABLE services IS 'Сервисы клиентов и платформы; имена — без настоящих продуктов';
COMMENT ON COLUMN services.id IS 'Сервис';
COMMENT ON COLUMN services.code IS 'Код';
COMMENT ON COLUMN services.tenant_id IS 'Чей сервис';
COMMENT ON COLUMN services.team_id IS 'Команда-владелец';
COMMENT ON COLUMN services.tier IS 'Уровень: 1 — ключевой, 3 — вспомогательный';
COMMENT ON COLUMN services.kind IS 'Вид: web, api, worker, edge, data, infra';
COMMENT ON COLUMN services.public_host IS 'Публичное имя (только .example); NULL — внутренний';
COMMENT ON COLUMN services.min_instances IS 'Экземпляров не меньше (автомасштабирование)';
COMMENT ON COLUMN services.max_instances IS 'Экземпляров не больше';
COMMENT ON COLUMN services.latency_slo_ms IS 'Порог «медленного» запроса, мс (service_metrics.slow)';

CREATE TABLE service_deps (
    caller_id integer NOT NULL,
    callee_id integer NOT NULL,
    mode      text NOT NULL,
    critical  boolean NOT NULL
);
COMMENT ON TABLE service_deps IS 'Граф вызовов: кто кого вызывает — синхронно или очередью; кругов нет';
COMMENT ON COLUMN service_deps.caller_id IS 'Кто вызывает';
COMMENT ON COLUMN service_deps.callee_id IS 'Кого вызывает';
COMMENT ON COLUMN service_deps.mode IS 'sync — запросом, async — через очередь: sync, async';
COMMENT ON COLUMN service_deps.critical IS 'Без него вызывающий отвечает ошибкой';

CREATE TABLE routes (
    id         integer NOT NULL,
    service_id integer NOT NULL,
    host       text NOT NULL,
    method     text NOT NULL,
    path       text NOT NULL,
    ref_kind   text,
    kind       text NOT NULL,
    sampled    boolean NOT NULL,
    base_ms    integer NOT NULL
);
COMMENT ON TABLE routes IS 'Маршруты сервисов: метод и шаблон пути; что подставлено в {id} — в http_requests.ref; проверочные адреса внешнего опроса — тоже здесь (kind = probe)';
COMMENT ON COLUMN routes.id IS 'Маршрут';
COMMENT ON COLUMN routes.service_id IS 'Сервис';
COMMENT ON COLUMN routes.host IS 'Имя хоста (только .example)';
COMMENT ON COLUMN routes.method IS 'Метод HTTP: GET, POST, PUT, DELETE';
COMMENT ON COLUMN routes.path IS 'Шаблон пути: /api/orders/{id}/pay';
COMMENT ON COLUMN routes.ref_kind IS 'Что в {id} или в заголовке — деловой номер соседа или каталога; NULL — ничего: view, order, login, product, category, title, original';
COMMENT ON COLUMN routes.kind IS 'write — меняет состояние, read — чтение, static — файлы, probe — проверочный адрес, internal — служебный: write, read, static, probe, internal';
COMMENT ON COLUMN routes.sampled IS 'Пишется выборкой (чтения — по посетителю целиком); ошибки 5xx и 429 — всегда целиком';
COMMENT ON COLUMN routes.base_ms IS 'Типичное время ответа (медиана без нагрузки), мс';

-- ======================================================================
-- Правила и дежурства: SLO, правила тревог, сертификаты, смены

CREATE TABLE slos (
    id           integer NOT NULL,
    service_id   integer NOT NULL,
    kind         text NOT NULL,
    threshold_ms integer,
    objective    numeric(6,4) NOT NULL,
    window_days  smallint NOT NULL,
    description  text NOT NULL
);
COMMENT ON TABLE slos IS 'Цели SLO: доля хороших запросов за 30 суток; бюджет ошибок — 1 − цель';
COMMENT ON COLUMN slos.id IS 'SLO';
COMMENT ON COLUMN slos.service_id IS 'Сервис';
COMMENT ON COLUMN slos.kind IS 'availability — без 5xx, latency — быстрее порога: availability, latency';
COMMENT ON COLUMN slos.threshold_ms IS 'Порог задержки, мс (latency); NULL — у доступности';
COMMENT ON COLUMN slos.objective IS 'Цель — доля хороших запросов';
COMMENT ON COLUMN slos.window_days IS 'Окно, суток';
COMMENT ON COLUMN slos.description IS 'Описание';

CREATE TABLE alert_rules (
    id               integer NOT NULL,
    name             text NOT NULL,
    team_id          integer NOT NULL,
    scope            text NOT NULL,
    service_id       integer,
    slo_id           integer,
    host_role        text,
    route_id         integer,
    metric           text NOT NULL,
    op               text NOT NULL,
    threshold        numeric(12,4) NOT NULL,
    long_window_min  integer,
    short_window_min integer,
    for_s            integer NOT NULL,
    severity         text NOT NULL,
    runbook          text,
    expr             text NOT NULL,
    created_at       timestamptz NOT NULL
);
COMMENT ON TABLE alert_rules IS 'Правила тревог как код: метрика, сравнение, порог, for; у SLO — скорость сгорания бюджета двумя окнами; есть ли инструкция';
COMMENT ON COLUMN alert_rules.id IS 'Правило';
COMMENT ON COLUMN alert_rules.name IS 'Имя правила';
COMMENT ON COLUMN alert_rules.team_id IS 'Команда, которую зовёт';
COMMENT ON COLUMN alert_rules.scope IS 'На чём считается: service, slo, host, probe, certificate';
COMMENT ON COLUMN alert_rules.service_id IS 'Сервис (scope service, slo)';
COMMENT ON COLUMN alert_rules.slo_id IS 'SLO (scope slo)';
COMMENT ON COLUMN alert_rules.host_role IS 'Роль узлов (scope host): k8s, db, cache, storage, queue, bastion, monitoring, ingress, edge, probe';
COMMENT ON COLUMN alert_rules.route_id IS 'Проверочный адрес (scope probe)';
COMMENT ON COLUMN alert_rules.metric IS 'Метрика минутного ряда: error_ratio, p99_ms, throttled_ratio, instances_ratio, burn_rate, cpu, mem, disk, samples, probe_failed, cert_days_left';
COMMENT ON COLUMN alert_rules.op IS 'Сравнение: >, <';
COMMENT ON COLUMN alert_rules.threshold IS 'Порог';
COMMENT ON COLUMN alert_rules.long_window_min IS 'Длинное окно скорости сгорания, мин (scope slo)';
COMMENT ON COLUMN alert_rules.short_window_min IS 'Короткое окно скорости сгорания, мин (scope slo)';
COMMENT ON COLUMN alert_rules.for_s IS 'Сколько условие должно держаться, с (0 — без for)';
COMMENT ON COLUMN alert_rules.severity IS 'page — вызов дежурному, ticket — заявка: page, ticket';
COMMENT ON COLUMN alert_rules.runbook IS 'Инструкция; NULL — её нет';
COMMENT ON COLUMN alert_rules.expr IS 'Выражение правила';
COMMENT ON COLUMN alert_rules.created_at IS 'Заведено (в TSV — секунды Unix, UTC)';

CREATE TABLE certificates (
    id          integer NOT NULL,
    name        text NOT NULL,
    service_id  integer NOT NULL,
    issuer      text NOT NULL,
    auto_renew  boolean NOT NULL,
    issued_at   timestamptz NOT NULL,
    expires_at  timestamptz NOT NULL,
    replaced_by integer
);
COMMENT ON TABLE certificates IS 'Сертификаты TLS: выпуск, срок, кем заменён; после «сейчас» — сроки без замены';
COMMENT ON COLUMN certificates.id IS 'Сертификат';
COMMENT ON COLUMN certificates.name IS 'Имя (CN): api.kremen.example, *.svartalfheim.example';
COMMENT ON COLUMN certificates.service_id IS 'Сервис';
COMMENT ON COLUMN certificates.issuer IS 'Кто выпустил: public-ca, internal-ca';
COMMENT ON COLUMN certificates.auto_renew IS 'Продлевается сам';
COMMENT ON COLUMN certificates.issued_at IS 'Выпущен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN certificates.expires_at IS 'Истекает (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN certificates.replaced_by IS 'Сертификат-замена; NULL — не заменён';

CREATE TABLE oncall_shifts (
    id          integer NOT NULL,
    team_id     integer NOT NULL,
    engineer_id integer NOT NULL,
    role        text NOT NULL,
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz NOT NULL
);
COMMENT ON TABLE oncall_shifts IS 'Дежурства: неделя, передача в понедельник 10:00 по Москве; основной и запасной; смены команды и роли — без пересечений и дыр, и после «сейчас»';
COMMENT ON COLUMN oncall_shifts.id IS 'Смена';
COMMENT ON COLUMN oncall_shifts.team_id IS 'Команда';
COMMENT ON COLUMN oncall_shifts.engineer_id IS 'Дежурный';
COMMENT ON COLUMN oncall_shifts.role IS 'primary — основной, secondary — запасной: primary, secondary';
COMMENT ON COLUMN oncall_shifts.starts_at IS 'Начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN oncall_shifts.ends_at IS 'Конец (исключая) (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Изменения: выкатки, прочие изменения, поды

CREATE TABLE deploys (
    id              integer NOT NULL,
    service_id      integer NOT NULL,
    version         text NOT NULL,
    commit          text NOT NULL,
    author_id       integer NOT NULL,
    first_commit_at timestamptz NOT NULL,
    started_at      timestamptz NOT NULL,
    finished_at     timestamptz NOT NULL,
    strategy        text NOT NULL,
    result          text NOT NULL,
    rollback_of     integer,
    hotfix          boolean NOT NULL
);
COMMENT ON TABLE deploys IS 'Выкатки версий сервисов: коммит, автор, срок от первого коммита, способ, итог; откат — выкатка прежней версии';
COMMENT ON COLUMN deploys.id IS 'Выкатка';
COMMENT ON COLUMN deploys.service_id IS 'Сервис';
COMMENT ON COLUMN deploys.version IS 'Версия';
COMMENT ON COLUMN deploys.commit IS 'Коммит (выдуманный хеш)';
COMMENT ON COLUMN deploys.author_id IS 'Автор';
COMMENT ON COLUMN deploys.first_commit_at IS 'Первый коммит изменения (срок до прода — от него) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN deploys.started_at IS 'Начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN deploys.finished_at IS 'Конец (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN deploys.strategy IS 'rolling — по одному, canary — канарейка, blue_green — сине-зелёная: rolling, canary, blue_green';
COMMENT ON COLUMN deploys.result IS 'success, failed — не встала, rolled_back — откачена позже: success, failed, rolled_back';
COMMENT ON COLUMN deploys.rollback_of IS 'Эта выкатка — откат той (возврат к прежней версии)';
COMMENT ON COLUMN deploys.hotfix IS 'Срочная правка после неудачной выкатки или инцидента';

CREATE TABLE changes (
    id          integer NOT NULL,
    kind        text NOT NULL,
    service_id  integer,
    site_id     integer,
    author_id   integer NOT NULL,
    planned_at  timestamptz,
    started_at  timestamptz,
    finished_at timestamptz,
    status      text NOT NULL,
    summary     text NOT NULL
);
COMMENT ON TABLE changes IS 'Прочие изменения: DNS, правила защиты, флаги, масштаб, сертификаты, плановые работы (план, факт, отмена); после «сейчас» — только планы';
COMMENT ON COLUMN changes.id IS 'Изменение';
COMMENT ON COLUMN changes.kind IS 'Вид; prefill — заливка премьеры в кэш точек в ночь накануне: dns, waf_rule, feature_flag, scaling, certificate, maintenance, config, prefill';
COMMENT ON COLUMN changes.service_id IS 'Сервис';
COMMENT ON COLUMN changes.site_id IS 'Площадка';
COMMENT ON COLUMN changes.author_id IS 'Автор';
COMMENT ON COLUMN changes.planned_at IS 'Запланировано на (плановые работы) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN changes.started_at IS 'Начато; NULL — отменено или ещё в плане (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN changes.finished_at IS 'Закончено (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN changes.status IS 'done, cancelled, planned: done, cancelled, planned';
COMMENT ON COLUMN changes.summary IS 'Что сделано (по-английски, как в журнале изменений)';

CREATE TABLE pods (
    id                  integer NOT NULL,
    name                text NOT NULL,
    service_id          integer NOT NULL,
    deploy_id           integer,
    host_id             integer NOT NULL,
    started_at          timestamptz NOT NULL,
    ended_at            timestamptz,
    end_reason          text,
    restarts            integer NOT NULL,
    last_restart_reason text
);
COMMENT ON TABLE pods IS 'Поды Kubernetes: сервис, выкатка, узел, жил с — по, почему кончился, перезапусков';
COMMENT ON COLUMN pods.id IS 'Под';
COMMENT ON COLUMN pods.name IS 'Имя пода';
COMMENT ON COLUMN pods.service_id IS 'Сервис';
COMMENT ON COLUMN pods.deploy_id IS 'Выкатка, чья версия в поде; NULL — версия старше окна';
COMMENT ON COLUMN pods.host_id IS 'Узел';
COMMENT ON COLUMN pods.started_at IS 'Запущен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN pods.ended_at IS 'Кончился; NULL — работает на «сейчас» (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN pods.end_reason IS 'Почему кончился: replaced, scaled_down, node_lost, evicted, crash_loop';
COMMENT ON COLUMN pods.restarts IS 'Перезапусков контейнера';
COMMENT ON COLUMN pods.last_restart_reason IS 'Причина последнего перезапуска: oom_killed, error';

-- ======================================================================
-- Метрики и опросы: ряды узлов, сервисов и точек, внешний опрос

CREATE TABLE host_metrics (
    host_id     integer NOT NULL,
    at          timestamptz NOT NULL,
    samples     smallint NOT NULL,
    cpu_avg     numeric(5,2) NOT NULL,
    cpu_max     numeric(4,1) NOT NULL,
    mem_avg     numeric(5,2) NOT NULL,
    mem_max     numeric(4,1) NOT NULL,
    disk_max    numeric(4,1) NOT NULL,
    net_in_avg  numeric(9,2) NOT NULL,
    net_out_avg numeric(9,2) NOT NULL
);
COMMENT ON TABLE host_metrics IS 'Узел × час, всё окно: сводка минутных замеров; пропуски сбора — samples < 60, час без замеров — без строки';
COMMENT ON COLUMN host_metrics.host_id IS 'Узел';
COMMENT ON COLUMN host_metrics.at IS 'Начало часа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN host_metrics.samples IS 'Минутных замеров в часе';
COMMENT ON COLUMN host_metrics.cpu_avg IS 'Загрузка CPU, %, среднее замеров (округление до 0,01 — половина вверх)';
COMMENT ON COLUMN host_metrics.cpu_max IS 'Загрузка CPU, %, максимум замеров';
COMMENT ON COLUMN host_metrics.mem_avg IS 'Память, % занято, среднее';
COMMENT ON COLUMN host_metrics.mem_max IS 'Память, % занято, максимум';
COMMENT ON COLUMN host_metrics.disk_max IS 'Диск, % занято, максимум';
COMMENT ON COLUMN host_metrics.net_in_avg IS 'Сеть, вход, Мбит/с, среднее';
COMMENT ON COLUMN host_metrics.net_out_avg IS 'Сеть, выход, Мбит/с, среднее';

CREATE TABLE host_metrics_1m (
    host_id integer NOT NULL,
    at      timestamptz NOT NULL,
    cpu     numeric(4,1) NOT NULL,
    mem     numeric(4,1) NOT NULL,
    disk    numeric(4,1) NOT NULL,
    net_in  numeric(8,1) NOT NULL,
    net_out numeric(8,1) NOT NULL
);
COMMENT ON TABLE host_metrics_1m IS 'Узел × минута — сырьё: 15 суток до «сейчас» (small — 2 суток) и окна вокруг SEV1–2 у задетых узлов (full); пропуск сбора — нет строки';
COMMENT ON COLUMN host_metrics_1m.host_id IS 'Узел';
COMMENT ON COLUMN host_metrics_1m.at IS 'Минута (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN host_metrics_1m.cpu IS 'Загрузка CPU, %';
COMMENT ON COLUMN host_metrics_1m.mem IS 'Память, % занято';
COMMENT ON COLUMN host_metrics_1m.disk IS 'Диск, % занято';
COMMENT ON COLUMN host_metrics_1m.net_in IS 'Сеть, вход, Мбит/с';
COMMENT ON COLUMN host_metrics_1m.net_out IS 'Сеть, выход, Мбит/с';

CREATE TABLE service_metrics (
    service_id    integer NOT NULL,
    at            timestamptz NOT NULL,
    requests      bigint NOT NULL,
    writes        bigint NOT NULL,
    errors_4xx    bigint NOT NULL,
    errors_5xx    bigint NOT NULL,
    throttled     bigint NOT NULL,
    slow          bigint NOT NULL,
    p50_ms        integer NOT NULL,
    p95_ms        integer NOT NULL,
    p99_ms        integer NOT NULL,
    p99_max_ms    integer NOT NULL,
    instances_avg numeric(6,2) NOT NULL,
    instances_max smallint NOT NULL
);
COMMENT ON TABLE service_metrics IS 'Сервис × час, всё окно: все запросы без выборки (сколько видел провайдер), ошибки, задержка, экземпляры';
COMMENT ON COLUMN service_metrics.service_id IS 'Сервис';
COMMENT ON COLUMN service_metrics.at IS 'Начало часа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN service_metrics.requests IS 'Запросов';
COMMENT ON COLUMN service_metrics.writes IS 'Из них меняющих состояние (не GET)';
COMMENT ON COLUMN service_metrics.errors_4xx IS 'Ответов 4xx (кроме 429)';
COMMENT ON COLUMN service_metrics.errors_5xx IS 'Ответов 5xx';
COMMENT ON COLUMN service_metrics.throttled IS 'Ответов 429 — отбито ограничением частоты';
COMMENT ON COLUMN service_metrics.slow IS 'Медленнее порога services.latency_slo_ms';
COMMENT ON COLUMN service_metrics.p50_ms IS 'Задержка, медиана часа, мс';
COMMENT ON COLUMN service_metrics.p95_ms IS 'Задержка, 95-й процентиль часа, мс';
COMMENT ON COLUMN service_metrics.p99_ms IS 'Задержка, 99-й процентиль часа, мс';
COMMENT ON COLUMN service_metrics.p99_max_ms IS 'Худшая минута часа по 99-му процентилю, мс';
COMMENT ON COLUMN service_metrics.instances_avg IS 'Экземпляров, среднее по минутам';
COMMENT ON COLUMN service_metrics.instances_max IS 'Экземпляров, максимум';

CREATE TABLE service_metrics_1m (
    service_id integer NOT NULL,
    at         timestamptz NOT NULL,
    requests   integer NOT NULL,
    writes     integer NOT NULL,
    errors_4xx integer NOT NULL,
    errors_5xx integer NOT NULL,
    throttled  integer NOT NULL,
    slow       integer NOT NULL,
    p50_ms     integer NOT NULL,
    p95_ms     integer NOT NULL,
    p99_ms     integer NOT NULL,
    instances  smallint NOT NULL
);
COMMENT ON TABLE service_metrics_1m IS 'Сервис × минута — сырьё: 15 суток до «сейчас» (small — 2 суток) и окна вокруг SEV1–2 у задетых сервисов (full)';
COMMENT ON COLUMN service_metrics_1m.service_id IS 'Сервис';
COMMENT ON COLUMN service_metrics_1m.at IS 'Минута (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN service_metrics_1m.requests IS 'Запросов';
COMMENT ON COLUMN service_metrics_1m.writes IS 'Из них меняющих состояние';
COMMENT ON COLUMN service_metrics_1m.errors_4xx IS 'Ответов 4xx (кроме 429)';
COMMENT ON COLUMN service_metrics_1m.errors_5xx IS 'Ответов 5xx';
COMMENT ON COLUMN service_metrics_1m.throttled IS 'Ответов 429';
COMMENT ON COLUMN service_metrics_1m.slow IS 'Медленнее порога сервиса';
COMMENT ON COLUMN service_metrics_1m.p50_ms IS 'Медиана задержки, мс';
COMMENT ON COLUMN service_metrics_1m.p95_ms IS '95-й процентиль, мс';
COMMENT ON COLUMN service_metrics_1m.p99_ms IS '99-й процентиль, мс';
COMMENT ON COLUMN service_metrics_1m.instances IS 'Экземпляров';

CREATE TABLE pop_metrics (
    site_id          integer NOT NULL,
    at               timestamptz NOT NULL,
    requests         bigint NOT NULL,
    egress_avg_gbps  numeric(8,3) NOT NULL,
    egress_peak_gbps numeric(8,3) NOT NULL,
    cache_hit        numeric(5,4) NOT NULL,
    fill_gb          numeric(9,1) NOT NULL,
    streams_peak     integer NOT NULL,
    other_share      numeric(5,4) NOT NULL
);
COMMENT ON TABLE pop_metrics IS 'Точка CDN × час: запросы, отдача, доля из кэша, заливка, потоки — с фоном прочих клиентов провайдера';
COMMENT ON COLUMN pop_metrics.site_id IS 'Точка CDN';
COMMENT ON COLUMN pop_metrics.at IS 'Начало часа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN pop_metrics.requests IS 'Запросов (сегменты, плейлисты, файлы)';
COMMENT ON COLUMN pop_metrics.egress_avg_gbps IS 'Отдача, Гбит/с, среднее';
COMMENT ON COLUMN pop_metrics.egress_peak_gbps IS 'Отдача, Гбит/с, пик минуты';
COMMENT ON COLUMN pop_metrics.cache_hit IS 'Доля байт из кэша';
COMMENT ON COLUMN pop_metrics.fill_gb IS 'Заливка в кэш заранее (окно наполнения), ГБ';
COMMENT ON COLUMN pop_metrics.streams_peak IS 'Потоков видео в пике';
COMMENT ON COLUMN pop_metrics.other_share IS 'Доля отдачи прочих клиентов провайдера';

CREATE TABLE probes (
    site_id    integer NOT NULL,
    route_id   integer NOT NULL,
    at         timestamptz NOT NULL,
    result     text NOT NULL,
    status     smallint,
    latency_ms integer,
    attempts   smallint NOT NULL
);
COMMENT ON TABLE probes IS 'Внешний опрос: проверочный адрес × точка опроса × минута — сырьё 15 суток до «сейчас» (small — 2 суток): итог, код, задержка, попыток';
COMMENT ON COLUMN probes.site_id IS 'Точка опроса';
COMMENT ON COLUMN probes.route_id IS 'Проверочный адрес';
COMMENT ON COLUMN probes.at IS 'Минута опроса (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN probes.result IS 'Итог: ok, error, timeout';
COMMENT ON COLUMN probes.status IS 'Код ответа последней попытки; NULL — ответа HTTP нет (тайм-аут, ошибка TLS)';
COMMENT ON COLUMN probes.latency_ms IS 'Задержка удачной попытки, мс; NULL — неудача';
COMMENT ON COLUMN probes.attempts IS 'Попыток (повтор с отступом и разбросом, общий дедлайн 10 с)';

CREATE TABLE probe_hourly (
    site_id        integer NOT NULL,
    route_id       integer NOT NULL,
    at             timestamptz NOT NULL,
    checks         smallint NOT NULL,
    ok             smallint NOT NULL,
    errors         smallint NOT NULL,
    timeouts       smallint NOT NULL,
    latency_p50_ms integer,
    latency_max_ms integer
);
COMMENT ON TABLE probe_hourly IS 'Опрос по часам, всё окно: проверок, удачных, ошибок, тайм-аутов, задержка';
COMMENT ON COLUMN probe_hourly.site_id IS 'Точка опроса';
COMMENT ON COLUMN probe_hourly.route_id IS 'Проверочный адрес';
COMMENT ON COLUMN probe_hourly.at IS 'Начало часа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN probe_hourly.checks IS 'Проверок';
COMMENT ON COLUMN probe_hourly.ok IS 'Удачных';
COMMENT ON COLUMN probe_hourly.errors IS 'Ошибок';
COMMENT ON COLUMN probe_hourly.timeouts IS 'Тайм-аутов';
COMMENT ON COLUMN probe_hourly.latency_p50_ms IS 'Медиана задержки удачных (нижняя), мс';
COMMENT ON COLUMN probe_hourly.latency_max_ms IS 'Максимум задержки удачных, мс';

CREATE TABLE probe_attempts (
    site_id     integer NOT NULL,
    route_id    integer NOT NULL,
    at          timestamptz NOT NULL,
    attempt     smallint NOT NULL,
    offset_ms   integer NOT NULL,
    duration_ms integer NOT NULL,
    result      text NOT NULL,
    status      smallint
);
COMMENT ON TABLE probe_attempts IS 'Попытки опросов с повтором: номер, отступ от начала, длительность, итог';
COMMENT ON COLUMN probe_attempts.site_id IS 'Точка опроса';
COMMENT ON COLUMN probe_attempts.route_id IS 'Проверочный адрес';
COMMENT ON COLUMN probe_attempts.at IS 'Минута опроса (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN probe_attempts.attempt IS 'Номер попытки';
COMMENT ON COLUMN probe_attempts.offset_ms IS 'Начало попытки от начала опроса, мс';
COMMENT ON COLUMN probe_attempts.duration_ms IS 'Длительность, мс';
COMMENT ON COLUMN probe_attempts.result IS 'Итог: ok, error, timeout';
COMMENT ON COLUMN probe_attempts.status IS 'Код ответа; NULL — ответа HTTP нет';

-- ======================================================================
-- Трафик и журналы: запросы на краю, сессии видео, трасса точки, строки журналов

CREATE TABLE http_requests (
    id          bigint NOT NULL,
    at          timestamptz NOT NULL,
    ms          smallint NOT NULL,
    received_at timestamptz NOT NULL,
    site_id     integer NOT NULL,
    route_id    integer NOT NULL,
    ref         bigint,
    status      smallint NOT NULL,
    duration_ms integer NOT NULL,
    bytes       integer NOT NULL,
    client_ip   text NOT NULL,
    user_agent  text NOT NULL,
    waf         text NOT NULL,
    cache       text,
    attempt     smallint NOT NULL,
    sample_rate integer NOT NULL
);
COMMENT ON TABLE http_requests IS 'Запросы на краю (точка CDN или вход ЦОДа): хвостовая выборка — меняющие состояние, ошибки 5xx и 429, отбитое защитой и повторы — целиком, чтения — выборкой по посетителю; вес строки — sample_rate';
COMMENT ON COLUMN http_requests.id IS 'Запрос — по времени; он же request_id в журналах';
COMMENT ON COLUMN http_requests.at IS 'Момент (секунда) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN http_requests.ms IS 'Миллисекунды момента, 0–999';
COMMENT ON COLUMN http_requests.received_at IS 'Строка дошла до хранилища (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN http_requests.site_id IS 'Где принят: точка CDN или вход ЦОДа';
COMMENT ON COLUMN http_requests.route_id IS 'Маршрут';
COMMENT ON COLUMN http_requests.ref IS 'Деловой номер из пути или заголовка (routes.ref_kind): views.id Movie, orders.id «Кременъ», logins.id «Драупнира», products.id и категория «Кременъ», фильм или свой проект Movie';
COMMENT ON COLUMN http_requests.status IS 'Код ответа';
COMMENT ON COLUMN http_requests.duration_ms IS 'Время ответа, мс';
COMMENT ON COLUMN http_requests.bytes IS 'Байт ответа';
COMMENT ON COLUMN http_requests.client_ip IS 'Адрес клиента: 198.18.0.0/15, 2001:db8::/32 или 10.0.0.0/8 (бэк-офис, колл-центр)';
COMMENT ON COLUMN http_requests.user_agent IS 'Клиент: приложение или сайт, версия, платформа';
COMMENT ON COLUMN http_requests.waf IS 'Решение защиты: pass, block, challenge, rate_limit';
COMMENT ON COLUMN http_requests.cache IS 'Кэш края; NULL — не кэшируется: hit, miss, bypass';
COMMENT ON COLUMN http_requests.attempt IS 'Попытка: 1 — первая; повторы того же действия — 2, 3…';
COMMENT ON COLUMN http_requests.sample_rate IS 'Сколько запросов представляет строка (1 — пишется целиком; × 1/доля профиля)';

CREATE TABLE playback_sessions (
    id          bigint NOT NULL,
    view_id     bigint,
    kind        text NOT NULL,
    site_id     integer NOT NULL,
    started_at  timestamptz NOT NULL,
    client_ip   text NOT NULL,
    user_agent  text NOT NULL,
    startup_ms  integer,
    top_quality text,
    avg_kbps    integer,
    bytes       bigint NOT NULL,
    segments    integer NOT NULL,
    stalls      smallint NOT NULL,
    stall_ms    integer NOT NULL,
    cache_hit   numeric(5,4),
    error       text
);
COMMENT ON TABLE playback_sessions IS 'Сессии просмотра на точке CDN: у просмотра Movie — view_id; неудачные, брошенные старты и превью — без него';
COMMENT ON COLUMN playback_sessions.id IS 'Сессия — по началу';
COMMENT ON COLUMN playback_sessions.view_id IS 'Просмотр — views.id набора Movie (mov-data-v1); мягкая ссылка';
COMMENT ON COLUMN playback_sessions.kind IS 'view — просмотр, abandoned — брошен до минуты, failed — старт не удался, preview — превью: view, abandoned, failed, preview';
COMMENT ON COLUMN playback_sessions.site_id IS 'Точка CDN';
COMMENT ON COLUMN playback_sessions.started_at IS 'Начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN playback_sessions.client_ip IS 'Адрес зрителя';
COMMENT ON COLUMN playback_sessions.user_agent IS 'Плеер';
COMMENT ON COLUMN playback_sessions.startup_ms IS 'Время до первого кадра, мс; NULL — не начался';
COMMENT ON COLUMN playback_sessions.top_quality IS 'Верхнее качество: SD, HD, FHD, UHD';
COMMENT ON COLUMN playback_sessions.avg_kbps IS 'Средний битрейт, кбит/с';
COMMENT ON COLUMN playback_sessions.bytes IS 'Байт отдано';
COMMENT ON COLUMN playback_sessions.segments IS 'Сегментов (по 6 с)';
COMMENT ON COLUMN playback_sessions.stalls IS 'Остановок на подгрузку';
COMMENT ON COLUMN playback_sessions.stall_ms IS 'Остановки, мс всего';
COMMENT ON COLUMN playback_sessions.cache_hit IS 'Доля сегментов из кэша точки';
COMMENT ON COLUMN playback_sessions.error IS 'Ошибка старта: start_timeout, http_5xx, license_denied';

CREATE TABLE cdn_trace (
    id         bigint NOT NULL,
    at         timestamptz NOT NULL,
    ms         smallint NOT NULL,
    session_id bigint NOT NULL,
    object     text NOT NULL,
    quality    text NOT NULL,
    segment    integer NOT NULL,
    bytes      integer NOT NULL,
    cache      text NOT NULL
);
COMMENT ON TABLE cdn_trace IS 'Трасса сегментов одной точки CDN за последние сутки до «сейчас»: объект, качество, номер сегмента, байт, кэш';
COMMENT ON COLUMN cdn_trace.id IS 'Запрос сегмента — по времени';
COMMENT ON COLUMN cdn_trace.at IS 'Момент (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN cdn_trace.ms IS 'Миллисекунды';
COMMENT ON COLUMN cdn_trace.session_id IS 'Сессия';
COMMENT ON COLUMN cdn_trace.object IS 'Объект: m<id> — фильм Movie, o<id>e<номер> — серия своего сериала';
COMMENT ON COLUMN cdn_trace.quality IS 'Качество: SD, HD, FHD, UHD';
COMMENT ON COLUMN cdn_trace.segment IS 'Номер сегмента';
COMMENT ON COLUMN cdn_trace.bytes IS 'Байт';
COMMENT ON COLUMN cdn_trace.cache IS 'Из кэша точки или с источника: hit, miss';

CREATE TABLE log_lines (
    id          bigint NOT NULL,
    host_id     integer NOT NULL,
    source      text NOT NULL,
    at          timestamptz NOT NULL,
    ms          smallint NOT NULL,
    received_at timestamptz NOT NULL,
    file        text NOT NULL,
    file_offset bigint NOT NULL,
    request_id  bigint,
    line        text NOT NULL
);
COMMENT ON TABLE log_lines IS 'Сырые строки журналов узлов: access (шаблон combined) — запросы одного входа ЦОДа за последние сутки, app — ошибки с request_id, старт и стоп подов, syslog — ядро, диск, NTP, sshd, k8s — события подов';
COMMENT ON COLUMN log_lines.id IS 'Строка — по приходу в хранилище';
COMMENT ON COLUMN log_lines.host_id IS 'Узел';
COMMENT ON COLUMN log_lines.source IS 'Источник: access, app, syslog, k8s';
COMMENT ON COLUMN log_lines.at IS 'Момент по часам узла (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN log_lines.ms IS 'Миллисекунды';
COMMENT ON COLUMN log_lines.received_at IS 'Дошла до хранилища (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN log_lines.file IS 'Файл журнала на узле';
COMMENT ON COLUMN log_lines.file_offset IS 'Смещение строки в файле, байт';
COMMENT ON COLUMN log_lines.request_id IS 'Запрос на краю (http_requests.id)';
COMMENT ON COLUMN log_lines.line IS 'Строка как есть (по-английски)';

-- ======================================================================
-- Тревоги и инциденты: срабатывания, вызовы, инциденты, хронология, разборы

CREATE TABLE alerts (
    id             integer NOT NULL,
    rule_id        integer NOT NULL,
    service_id     integer,
    host_id        integer,
    site_id        integer,
    certificate_id integer,
    started_at     timestamptz NOT NULL,
    ended_at       timestamptz,
    peak           numeric(14,4) NOT NULL
);
COMMENT ON TABLE alerts IS 'Срабатывания правил: на чём, с — по; в окнах сырья воспроизводятся правилами по минутным рядам';
COMMENT ON COLUMN alerts.id IS 'Тревога — по началу';
COMMENT ON COLUMN alerts.rule_id IS 'Правило';
COMMENT ON COLUMN alerts.service_id IS 'Сервис';
COMMENT ON COLUMN alerts.host_id IS 'Узел';
COMMENT ON COLUMN alerts.site_id IS 'Точка опроса (scope probe)';
COMMENT ON COLUMN alerts.certificate_id IS 'Сертификат';
COMMENT ON COLUMN alerts.started_at IS 'Загорелась (условие продержалось for) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN alerts.ended_at IS 'Погасла; NULL — горит на «сейчас» (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN alerts.peak IS 'Худшее значение метрики за время тревоги';

CREATE TABLE notifications (
    id          integer NOT NULL,
    alert_id    integer NOT NULL,
    engineer_id integer NOT NULL,
    role        text NOT NULL,
    sent_at     timestamptz NOT NULL,
    channel     text NOT NULL,
    acked_at    timestamptz,
    escalated   boolean NOT NULL
);
COMMENT ON TABLE notifications IS 'Вызовы дежурных по тревогам page: кому, когда, канал, подтверждён; без подтверждения — эскалация на запасного';
COMMENT ON COLUMN notifications.id IS 'Вызов';
COMMENT ON COLUMN notifications.alert_id IS 'Тревога';
COMMENT ON COLUMN notifications.engineer_id IS 'Кого звали';
COMMENT ON COLUMN notifications.role IS 'Роль в смене: primary, secondary';
COMMENT ON COLUMN notifications.sent_at IS 'Отправлен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN notifications.channel IS 'Канал: push, call, sms, chat';
COMMENT ON COLUMN notifications.acked_at IS 'Подтверждён; NULL — нет (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN notifications.escalated IS 'Не подтверждён вовремя — передан запасному';

CREATE TABLE incidents (
    id              integer NOT NULL,
    severity        smallint NOT NULL,
    title           text NOT NULL,
    tenant_id       integer NOT NULL,
    service_id      integer NOT NULL,
    started_at      timestamptz NOT NULL,
    detected_at     timestamptz NOT NULL,
    detected_by     text NOT NULL,
    alert_id        integer,
    acknowledged_at timestamptz NOT NULL,
    mitigated_at    timestamptz NOT NULL,
    resolved_at     timestamptz NOT NULL,
    cause           text NOT NULL,
    deploy_id       integer,
    change_id       integer,
    commander_id    integer NOT NULL,
    postmortem_at   timestamptz
);
COMMENT ON TABLE incidents IS 'Инциденты: тяжесть, начало ущерба, обнаружение (кем), подтверждение, смягчение, решение, причина и изменение-причина, ведущий, разбор';
COMMENT ON COLUMN incidents.id IS 'Инцидент — по началу';
COMMENT ON COLUMN incidents.severity IS 'Тяжесть: 1 — лежит у всех, 2 — у части или ключевая функция, 3 — деградация с обходом, 4 — мелочь';
COMMENT ON COLUMN incidents.title IS 'Заголовок';
COMMENT ON COLUMN incidents.tenant_id IS 'Чей ущерб';
COMMENT ON COLUMN incidents.service_id IS 'Главный задетый сервис';
COMMENT ON COLUMN incidents.started_at IS 'Начало ущерба (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.detected_at IS 'Обнаружен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.detected_by IS 'Кем обнаружен: alert, probe, customer, engineer';
COMMENT ON COLUMN incidents.alert_id IS 'Тревога, по которой обнаружен';
COMMENT ON COLUMN incidents.acknowledged_at IS 'Подтверждён дежурным (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.mitigated_at IS 'Ущерб остановлен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.resolved_at IS 'Решён (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.cause IS 'Причина: deploy, config, dns, capacity, certificate, network, hardware, dependency, database, memory_leak, ddos, attack, unknown';
COMMENT ON COLUMN incidents.deploy_id IS 'Выкатка-причина';
COMMENT ON COLUMN incidents.change_id IS 'Изменение-причина';
COMMENT ON COLUMN incidents.commander_id IS 'Ведущий';
COMMENT ON COLUMN incidents.postmortem_at IS 'Разбор без поиска виноватых проведён; NULL — без разбора (в TSV — секунды Unix, UTC)';

CREATE TABLE incident_services (
    incident_id integer NOT NULL,
    service_id  integer NOT NULL,
    impact      text NOT NULL
);
COMMENT ON TABLE incident_services IS 'Задетые сервисы инцидента';
COMMENT ON COLUMN incident_services.incident_id IS 'Инцидент';
COMMENT ON COLUMN incident_services.service_id IS 'Сервис';
COMMENT ON COLUMN incident_services.impact IS 'down — не отвечает, degraded — часть ошибок, slow — медленно: down, degraded, slow';

CREATE TABLE incident_events (
    id          integer NOT NULL,
    incident_id integer NOT NULL,
    at          timestamptz NOT NULL,
    kind        text NOT NULL,
    author_id   integer NOT NULL,
    text        text NOT NULL
);
COMMENT ON TABLE incident_events IS 'Хронология инцидентов: объявлен, тяжесть сменилась, сводка, статус-страница, смягчён, решён, открыт снова, разбор';
COMMENT ON COLUMN incident_events.id IS 'Событие';
COMMENT ON COLUMN incident_events.incident_id IS 'Инцидент';
COMMENT ON COLUMN incident_events.at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incident_events.kind IS 'Что: declared, severity_changed, update, status_page, mitigated, resolved, reopened, postmortem';
COMMENT ON COLUMN incident_events.author_id IS 'Кто записал';
COMMENT ON COLUMN incident_events.text IS 'Запись';

CREATE TABLE action_items (
    id          integer NOT NULL,
    incident_id integer NOT NULL,
    assignee_id integer NOT NULL,
    title       text NOT NULL,
    due_on      date NOT NULL,
    done_on     date
);
COMMENT ON TABLE action_items IS 'Пункты разбора: кому, срок, сделан';
COMMENT ON COLUMN action_items.id IS 'Пункт';
COMMENT ON COLUMN action_items.incident_id IS 'Инцидент';
COMMENT ON COLUMN action_items.assignee_id IS 'Кому';
COMMENT ON COLUMN action_items.title IS 'Что сделать';
COMMENT ON COLUMN action_items.due_on IS 'Срок';
COMMENT ON COLUMN action_items.done_on IS 'Сделан; NULL — нет';

-- ======================================================================
-- Вебхуки тревог

CREATE TABLE alert_webhooks (
    id        integer NOT NULL,
    alert_id  integer NOT NULL,
    kind      text NOT NULL,
    receiver  text NOT NULL,
    group_key text NOT NULL,
    replica   text NOT NULL,
    sent_at   timestamptz NOT NULL,
    sent_ms   smallint NOT NULL,
    body      jsonb NOT NULL
);
COMMENT ON TABLE alert_webhooks IS 'Вебхуки тревог Alertmanager (формат version 4): каждая отправка группы получателю — загорелась, повтор каждые 4 ч, погасла; тело — как ушло (JSON)';
COMMENT ON COLUMN alert_webhooks.id IS 'Отправка — по моменту';
COMMENT ON COLUMN alert_webhooks.alert_id IS 'Тревога (группа — одна тревога: правило и то, на чём оно горит)';
COMMENT ON COLUMN alert_webhooks.kind IS 'firing — загорелась (в секунду срабатывания), repeat — повтор каждые 4 ч, пока горит, resolved — погасла (на ближайшем такте группы, раз в 5 мин): firing, repeat, resolved';
COMMENT ON COLUMN alert_webhooks.receiver IS 'Получатель: <команда>-pager (тревоги page) или <команда>-tickets (ticket)';
COMMENT ON COLUMN alert_webhooks.group_key IS 'Ключ группы (groupKey тела): метки группировки, без кавычек';
COMMENT ON COLUMN alert_webhooks.replica IS 'Реплика Alertmanager (пара высокой доступности), отправившая вебхук: am-0, am-1';
COMMENT ON COLUMN alert_webhooks.sent_at IS 'Отправлено (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN alert_webhooks.sent_ms IS 'Миллисекунды отправки (0–999)';
COMMENT ON COLUMN alert_webhooks.body IS 'Тело запроса как ушло (JSON): receiver, status, alerts, groupLabels, commonLabels, commonAnnotations, externalURL, version, groupKey, truncatedAlerts';
