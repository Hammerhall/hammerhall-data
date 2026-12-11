package io.hammerhall.data.net;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Схема выпуска {@code net-data-v1}: 36 таблиц в семи группах. Описание — единственное: из него TSV, DDL, ER-диаграмма,
 * картинки схемы и поля в SOURCE.md. Порядок групп и таблиц — порядок сборки модулей.
 */
public final class NetSchema {
    public static final String VERSION = "net-data-v1";

    public static final String WORLD = "world";
    public static final String RULES = "rules";
    public static final String CHANGE = "change";
    public static final String METRICS = "metrics";
    public static final String TRAFFIC = "traffic";
    public static final String RESPONSE = "response";

    private NetSchema() {
    }

    public static Schema build() {
        Schema s = new Schema("net", VERSION);
        world(s);
        rules(s);
        change(s);
        metrics(s);
        traffic(s);
        response(s);
        io.hammerhall.data.net.changes.ChangesTables.define(s);
        return s;
    }

    // ---------------------------------------------------------------- мир и узлы

    private static void world(Schema s) {
        s.group(WORLD, "Мир: клиенты провайдера, команды, площадки, адреса, узлы, сервисы", true);
        s.add(Table.of("tenants", WORLD, "Клиенты провайдера «Хвергельмир» и он сам: у каждого — домен и набор-сосед")
                .title("Клиенты провайдера").rows("4")
                .col("id", INT, "Клиент")
                .col("code", TEXT, "Код")
                .col("name", TEXT, "Название")
                .col("kind", TEXT, "provider — сам провайдер (платформа), customer — клиент").values("provider", "customer")
                .col("domain", TEXT, "Домен (только .example)")
                .col("dataset", TEXT, "Набор-сосед, чьи события этот клиент обслуживает на краю").nullable()
                .col("since", DATE, "Клиент провайдера с")
                .pk("id").unique("code"));
        s.add(Table.of("teams", WORLD, "Команды: продуктовые — у клиентов, платформенные — у провайдера; у каждой — неделя дежурства")
                .title("Команды").rows("14")
                .col("id", INT, "Команда")
                .col("code", TEXT, "Код")
                .col("name", TEXT, "Название")
                .col("tenant_id", INT, "Чья команда").ref("tenants")
                .col("kind", TEXT, "product — сервисы клиента, platform — платформа провайдера").values("product", "platform")
                .col("ack_target_min", SMALLINT, "Цель подтверждения вызова, мин: 5 — у пользовательских сервисов, 30 — у прочих")
                .pk("id").unique("code"));
        s.add(Table.of("engineers", WORLD, "Инженеры — выдуманные, «Имя Ф.»; телефонов и почты нет")
                .title("Инженеры").rows("≈ 150")
                .col("id", INT, "Инженер")
                .col("team_id", INT, "Команда").ref("teams")
                .col("name", TEXT, "Имя и первая буква фамилии")
                .col("role", TEXT, "Роль").values("engineer", "senior", "lead")
                .col("joined_on", DATE, "Пришёл")
                .col("left_on", DATE, "Ушёл").nullable()
                .pk("id").index("team_id"));
        s.add(Table.of("sites", WORLD, "Площадки: ЦОДы (код — ИАТА аэропорта города и номер), точки CDN (код ИАТА), точки "
                        + "внешнего опроса (номер 9); город — World, аэропорт — авиа")
                .title("Площадки").rows("≈ 36")
                .col("id", INT, "Площадка")
                .col("code", TEXT, "Код: SVO1 — ЦОД, KZN — точка CDN, KHV9 — точка опроса")
                .col("kind", TEXT, "dc — ЦОД, pop — точка CDN, probe — точка внешнего опроса").values("dc", "pop", "probe")
                .col("city_id", BIGINT, "Город — cities.id набора World (wld-data-v1); мягкая ссылка").source("wld-data-v1")
                .col("airport_code", TEXT, "Главный аэропорт города — airports.airport_code авиа (air-data-v1); мягкая ссылка").source("air-data-v1")
                .col("country_code", TEXT, "Страна — ISO 3166-1 alpha-3")
                .col("serves", TEXT, "Что обслуживает: all — всё, video — только видео (точки за рубежом), monitoring — опрос")
                .values("all", "video", "monitoring")
                .col("opened_on", DATE, "Открыта")
                .col("closed_on", DATE, "Закрыта").nullable()
                .col("uplink", TEXT, "Канал: ix — точка обмена трафиком, transit — транзит, private — свой").values("ix", "transit", "private")
                .col("capacity_gbps", INT, "Ёмкость канала, Гбит/с")
                .col("public_prefix", TEXT, "Публичные адреса площадки — из сетей документации (CIDR)")
                .col("internal_prefix", TEXT, "Внутренние адреса площадки — 10.0.0.0/8 (CIDR)")
                .pk("id").unique("code"));
        s.add(Table.of("isps", WORLD, "Операторы связи — выдуманные, номера AS — из диапазонов документации (RFC 5398)")
                .title("Операторы").rows("32")
                .col("id", INT, "Оператор")
                .col("asn", INT, "Номер AS: 64496–64511 и 65536–65551")
                .col("name", TEXT, "Название")
                .col("country_code", TEXT, "Страна регистрации — ISO 3166-1 alpha-3")
                .col("kind", TEXT, "Вид").values("provider", "mobile", "broadband", "business", "hosting")
                .pk("id").unique("asn"));
        s.add(Table.of("subnets", WORLD, "Геобаза: префиксы операторов с городом и сроком действия (история переездов); "
                        + "IPv4 — 198.18.0.0/15 и сети документации, IPv6 — 2001:db8::/32")
                .title("Префиксы").rows("≈ 2,6 тыс.")
                .col("id", INT, "Префикс")
                .col("cidr", TEXT, "Префикс (CIDR)")
                .col("family", SMALLINT, "4 или 6")
                .col("start_num", BIGINT, "Первый адрес числом (только IPv4)").nullable()
                .col("end_num", BIGINT, "Последний адрес числом (только IPv4)").nullable()
                .col("parent_id", INT, "Объемлющий префикс (блок оператора); NULL — верхний").nullable().ref("subnets")
                .col("isp_id", INT, "Оператор").ref("isps")
                .col("city_id", BIGINT, "Город по геобазе — cities.id World; NULL — блок оператора без города").nullable().source("wld-data-v1")
                .col("country_code", TEXT, "Страна по геобазе — ISO 3166-1 alpha-3")
                .col("valid_from", MOMENT, "Запись действует с")
                .col("valid_to", MOMENT, "Запись действует по (исключая); NULL — действует").nullable()
                .pk("id").index("isp_id"));
        s.add(Table.of("hosts", WORLD, "Узлы: серверы ЦОДов (Kubernetes, базы, кэши, хранилища, очередь, бастионы, мониторинг, "
                        + "вход) и точек CDN; ввод и вывод — внутри окна. В каждом профиле — все; ряды и журналы — у парка профиля")
                .title("Узлы").rows("≈ 580")
                .col("id", INT, "Узел")
                .col("site_id", INT, "Площадка").ref("sites")
                .col("name", TEXT, "Имя: роль, площадка, номер (k8s-svo1-0412)")
                .col("role", TEXT, "Роль").values("k8s", "db", "cache", "storage", "queue", "bastion", "monitoring", "ingress", "edge", "probe")
                .col("cores", SMALLINT, "Ядер")
                .col("memory_gb", INT, "Память, ГБ")
                .col("disk_gb", INT, "Диск, ГБ")
                .col("ip", TEXT, "Адрес во внутренней сети 10.0.0.0/8")
                .col("rack", TEXT, "Стойка")
                .col("commissioned_at", MOMENT, "Введён")
                .col("decommissioned_at", MOMENT, "Выведен").nullable()
                .pk("id").unique("name").index("site_id"));
        s.add(Table.of("services", WORLD, "Сервисы клиентов и платформы; имена — без настоящих продуктов")
                .title("Сервисы").rows("≈ 55")
                .col("id", INT, "Сервис")
                .col("code", TEXT, "Код")
                .col("tenant_id", INT, "Чей сервис").ref("tenants")
                .col("team_id", INT, "Команда-владелец").ref("teams")
                .col("tier", SMALLINT, "Уровень: 1 — ключевой, 3 — вспомогательный")
                .col("kind", TEXT, "Вид").values("web", "api", "worker", "edge", "data", "infra")
                .col("public_host", TEXT, "Публичное имя (только .example); NULL — внутренний").nullable()
                .col("min_instances", SMALLINT, "Экземпляров не меньше (автомасштабирование)")
                .col("max_instances", SMALLINT, "Экземпляров не больше")
                .col("latency_slo_ms", INT, "Порог «медленного» запроса, мс (service_metrics.slow)")
                .pk("id").unique("code"));
        s.add(Table.of("service_deps", WORLD, "Граф вызовов: кто кого вызывает — синхронно или очередью; кругов нет")
                .title("Зависимости сервисов").rows("≈ 130")
                .col("caller_id", INT, "Кто вызывает").ref("services")
                .col("callee_id", INT, "Кого вызывает").ref("services")
                .col("mode", TEXT, "sync — запросом, async — через очередь").values("sync", "async")
                .col("critical", BOOL, "Без него вызывающий отвечает ошибкой")
                .pk("caller_id", "callee_id"));
        s.add(Table.of("routes", WORLD, "Маршруты сервисов: метод и шаблон пути; что подставлено в {id} — в http_requests.ref; "
                        + "проверочные адреса внешнего опроса — тоже здесь (kind = probe)")
                .title("Маршруты").rows("≈ 240")
                .col("id", INT, "Маршрут")
                .col("service_id", INT, "Сервис").ref("services")
                .col("host", TEXT, "Имя хоста (только .example)")
                .col("method", TEXT, "Метод HTTP").values("GET", "POST", "PUT", "DELETE")
                .col("path", TEXT, "Шаблон пути: /api/orders/{id}/pay")
                .col("ref_kind", TEXT, "Что в {id} или в заголовке — деловой номер соседа или каталога; NULL — ничего")
                .nullable().values("view", "order", "login", "product", "category", "title", "original")
                .col("kind", TEXT, "write — меняет состояние, read — чтение, static — файлы, probe — проверочный адрес, internal — служебный")
                .values("write", "read", "static", "probe", "internal")
                .col("sampled", BOOL, "Пишется выборкой (чтения — по посетителю целиком); ошибки 5xx и 429 — всегда целиком")
                .col("base_ms", INT, "Типичное время ответа (медиана без нагрузки), мс")
                .pk("id").unique("host", "method", "path").index("service_id"));
    }

    // ---------------------------------------------------------------- правила и дежурства

    private static void rules(Schema s) {
        s.group(RULES, "Правила и дежурства: SLO, правила тревог, сертификаты, смены");
        s.add(Table.of("slos", RULES, "Цели SLO: доля хороших запросов за 30 суток; бюджет ошибок — 1 − цель")
                .title("Цели SLO").rows("≈ 40")
                .col("id", INT, "SLO")
                .col("service_id", INT, "Сервис").ref("services")
                .col("kind", TEXT, "availability — без 5xx, latency — быстрее порога").values("availability", "latency")
                .col("threshold_ms", INT, "Порог задержки, мс (latency); NULL — у доступности").nullable()
                .col("objective", DECIMAL, "Цель — доля хороших запросов").scale(6, 4)
                .col("window_days", SMALLINT, "Окно, суток")
                .col("description", TEXT, "Описание")
                .pk("id").unique("service_id", "kind"));
        s.add(Table.of("alert_rules", RULES, "Правила тревог как код: метрика, сравнение, порог, for; у SLO — скорость сгорания "
                        + "бюджета двумя окнами; есть ли инструкция")
                .title("Правила тревог").rows("≈ 220")
                .col("id", INT, "Правило")
                .col("name", TEXT, "Имя правила")
                .col("team_id", INT, "Команда, которую зовёт").ref("teams")
                .col("scope", TEXT, "На чём считается").values("service", "slo", "host", "probe", "certificate")
                .col("service_id", INT, "Сервис (scope service, slo)").nullable().ref("services")
                .col("slo_id", INT, "SLO (scope slo)").nullable().ref("slos")
                .col("host_role", TEXT, "Роль узлов (scope host)").nullable()
                .values("k8s", "db", "cache", "storage", "queue", "bastion", "monitoring", "ingress", "edge", "probe")
                .col("route_id", INT, "Проверочный адрес (scope probe)").nullable().ref("routes")
                .col("metric", TEXT, "Метрика минутного ряда")
                .values("error_ratio", "p99_ms", "throttled_ratio", "instances_ratio", "burn_rate", "cpu", "mem", "disk",
                        "samples", "probe_failed", "cert_days_left")
                .col("op", TEXT, "Сравнение").values(">", "<")
                .col("threshold", DECIMAL, "Порог").scale(12, 4)
                .col("long_window_min", INT, "Длинное окно скорости сгорания, мин (scope slo)").nullable()
                .col("short_window_min", INT, "Короткое окно скорости сгорания, мин (scope slo)").nullable()
                .col("for_s", INT, "Сколько условие должно держаться, с (0 — без for)")
                .col("severity", TEXT, "page — вызов дежурному, ticket — заявка").values("page", "ticket")
                .col("runbook", TEXT, "Инструкция; NULL — её нет").nullable()
                .col("expr", TEXT, "Выражение правила")
                .col("created_at", MOMENT, "Заведено")
                .pk("id").unique("name"));
        s.add(Table.of("certificates", RULES, "Сертификаты TLS: выпуск, срок, кем заменён; после «сейчас» — сроки без замены")
                .title("Сертификаты").rows("≈ 120")
                .col("id", INT, "Сертификат")
                .col("name", TEXT, "Имя (CN): api.kremen.example, *.svartalfheim.example")
                .col("service_id", INT, "Сервис").ref("services")
                .col("issuer", TEXT, "Кто выпустил").values("public-ca", "internal-ca")
                .col("auto_renew", BOOL, "Продлевается сам")
                .col("issued_at", MOMENT, "Выпущен")
                .col("expires_at", MOMENT, "Истекает")
                .col("replaced_by", INT, "Сертификат-замена; NULL — не заменён").nullable().ref("certificates")
                .pk("id").index("service_id"));
        s.add(Table.of("oncall_shifts", RULES, "Дежурства: неделя, передача в понедельник 10:00 по Москве; основной и запасной; "
                        + "смены команды и роли — без пересечений и дыр, и после «сейчас»")
                .title("Дежурства").rows("≈ 3 тыс.")
                .col("id", INT, "Смена")
                .col("team_id", INT, "Команда").ref("teams")
                .col("engineer_id", INT, "Дежурный").ref("engineers")
                .col("role", TEXT, "primary — основной, secondary — запасной").values("primary", "secondary")
                .col("starts_at", MOMENT, "Начало")
                .col("ends_at", MOMENT, "Конец (исключая)")
                .pk("id").unique("team_id", "role", "starts_at"));
    }

    // ---------------------------------------------------------------- изменения

    private static void change(Schema s) {
        s.group(CHANGE, "Изменения: выкатки, прочие изменения, поды");
        s.add(Table.of("deploys", CHANGE, "Выкатки версий сервисов: коммит, автор, срок от первого коммита, способ, итог; "
                        + "откат — выкатка прежней версии")
                .title("Выкатки").rows("≈ 19 тыс.")
                .col("id", INT, "Выкатка")
                .col("service_id", INT, "Сервис").ref("services")
                .col("version", TEXT, "Версия")
                .col("commit", TEXT, "Коммит (выдуманный хеш)")
                .col("author_id", INT, "Автор").ref("engineers")
                .col("first_commit_at", MOMENT, "Первый коммит изменения (срок до прода — от него)")
                .col("started_at", MOMENT, "Начало")
                .col("finished_at", MOMENT, "Конец")
                .col("strategy", TEXT, "rolling — по одному, canary — канарейка, blue_green — сине-зелёная")
                .values("rolling", "canary", "blue_green")
                .col("result", TEXT, "success, failed — не встала, rolled_back — откачена позже").values("success", "failed", "rolled_back")
                .col("rollback_of", INT, "Эта выкатка — откат той (возврат к прежней версии)").nullable().ref("deploys")
                .col("hotfix", BOOL, "Срочная правка после неудачной выкатки или инцидента")
                .pk("id").index("service_id"));
        s.add(Table.of("changes", CHANGE, "Прочие изменения: DNS, правила защиты, флаги, масштаб, сертификаты, плановые работы "
                        + "(план, факт, отмена); после «сейчас» — только планы")
                .title("Изменения").rows("≈ 7 тыс.")
                .col("id", INT, "Изменение")
                .col("kind", TEXT, "Вид; prefill — заливка премьеры в кэш точек в ночь накануне")
                .values("dns", "waf_rule", "feature_flag", "scaling", "certificate", "maintenance", "config", "prefill")
                .col("service_id", INT, "Сервис").nullable().ref("services")
                .col("site_id", INT, "Площадка").nullable().ref("sites")
                .col("author_id", INT, "Автор").ref("engineers")
                .col("planned_at", MOMENT, "Запланировано на (плановые работы)").nullable()
                .col("started_at", MOMENT, "Начато; NULL — отменено или ещё в плане").nullable()
                .col("finished_at", MOMENT, "Закончено").nullable()
                .col("status", TEXT, "done, cancelled, planned").values("done", "cancelled", "planned")
                .col("summary", TEXT, "Что сделано (по-английски, как в журнале изменений)")
                .pk("id"));
        s.add(Table.of("pods", CHANGE, "Поды Kubernetes: сервис, выкатка, узел, жил с — по, почему кончился, перезапусков")
                .title("Поды").rows("≈ 250 тыс.")
                .col("id", INT, "Под")
                .col("name", TEXT, "Имя пода")
                .col("service_id", INT, "Сервис").ref("services")
                .col("deploy_id", INT, "Выкатка, чья версия в поде; NULL — версия старше окна").nullable().ref("deploys")
                .col("host_id", INT, "Узел").ref("hosts")
                .col("started_at", MOMENT, "Запущен")
                .col("ended_at", MOMENT, "Кончился; NULL — работает на «сейчас»").nullable()
                .col("end_reason", TEXT, "Почему кончился").nullable()
                .values("replaced", "scaled_down", "node_lost", "evicted", "crash_loop")
                .col("restarts", INT, "Перезапусков контейнера")
                .col("last_restart_reason", TEXT, "Причина последнего перезапуска").nullable().values("oom_killed", "error")
                .pk("id").index("service_id").index("host_id"));
    }

    // ---------------------------------------------------------------- метрики и опросы

    private static void metrics(Schema s) {
        s.group(METRICS, "Метрики и опросы: ряды узлов, сервисов и точек, внешний опрос");
        s.add(Table.of("host_metrics", METRICS, "Узел × час, всё окно: сводка минутных замеров; пропуски сбора — samples < 60, "
                        + "час без замеров — без строки")
                .title("Узлы по часам").rows("≈ 9 млн")
                .col("host_id", INT, "Узел").ref("hosts")
                .col("at", MOMENT, "Начало часа")
                .col("samples", SMALLINT, "Минутных замеров в часе")
                .col("cpu_avg", DECIMAL, "Загрузка CPU, %, среднее замеров (округление до 0,01 — половина вверх)").scale(5, 2)
                .col("cpu_max", DECIMAL, "Загрузка CPU, %, максимум замеров").scale(4, 1)
                .col("mem_avg", DECIMAL, "Память, % занято, среднее").scale(5, 2)
                .col("mem_max", DECIMAL, "Память, % занято, максимум").scale(4, 1)
                .col("disk_max", DECIMAL, "Диск, % занято, максимум").scale(4, 1)
                .col("net_in_avg", DECIMAL, "Сеть, вход, Мбит/с, среднее").scale(9, 2)
                .col("net_out_avg", DECIMAL, "Сеть, выход, Мбит/с, среднее").scale(9, 2)
                .pk("host_id", "at"));
        s.add(Table.of("host_metrics_1m", METRICS, "Узел × минута — сырьё: 15 суток до «сейчас» (small — 2 суток) и окна вокруг "
                        + "SEV1–2 у задетых узлов (full); пропуск сбора — нет строки")
                .title("Узлы по минутам").rows("≈ 12,5 млн")
                .col("host_id", INT, "Узел").ref("hosts")
                .col("at", MOMENT, "Минута")
                .col("cpu", DECIMAL, "Загрузка CPU, %").scale(4, 1)
                .col("mem", DECIMAL, "Память, % занято").scale(4, 1)
                .col("disk", DECIMAL, "Диск, % занято").scale(4, 1)
                .col("net_in", DECIMAL, "Сеть, вход, Мбит/с").scale(8, 1)
                .col("net_out", DECIMAL, "Сеть, выход, Мбит/с").scale(8, 1)
                .pk("host_id", "at"));
        s.add(Table.of("service_metrics", METRICS, "Сервис × час, всё окно: все запросы без выборки (сколько видел провайдер), "
                        + "ошибки, задержка, экземпляры")
                .title("Сервисы по часам").rows("≈ 0,9 млн")
                .col("service_id", INT, "Сервис").ref("services")
                .col("at", MOMENT, "Начало часа")
                .col("requests", BIGINT, "Запросов")
                .col("writes", BIGINT, "Из них меняющих состояние (не GET)")
                .col("errors_4xx", BIGINT, "Ответов 4xx (кроме 429)")
                .col("errors_5xx", BIGINT, "Ответов 5xx")
                .col("throttled", BIGINT, "Ответов 429 — отбито ограничением частоты")
                .col("slow", BIGINT, "Медленнее порога services.latency_slo_ms")
                .col("p50_ms", INT, "Задержка, медиана часа, мс")
                .col("p95_ms", INT, "Задержка, 95-й процентиль часа, мс")
                .col("p99_ms", INT, "Задержка, 99-й процентиль часа, мс")
                .col("p99_max_ms", INT, "Худшая минута часа по 99-му процентилю, мс")
                .col("instances_avg", DECIMAL, "Экземпляров, среднее по минутам").scale(6, 2)
                .col("instances_max", SMALLINT, "Экземпляров, максимум")
                .pk("service_id", "at"));
        s.add(Table.of("service_metrics_1m", METRICS, "Сервис × минута — сырьё: 15 суток до «сейчас» (small — 2 суток) и окна "
                        + "вокруг SEV1–2 у задетых сервисов (full)")
                .title("Сервисы по минутам").rows("≈ 1,3 млн")
                .col("service_id", INT, "Сервис").ref("services")
                .col("at", MOMENT, "Минута")
                .col("requests", INT, "Запросов")
                .col("writes", INT, "Из них меняющих состояние")
                .col("errors_4xx", INT, "Ответов 4xx (кроме 429)")
                .col("errors_5xx", INT, "Ответов 5xx")
                .col("throttled", INT, "Ответов 429")
                .col("slow", INT, "Медленнее порога сервиса")
                .col("p50_ms", INT, "Медиана задержки, мс")
                .col("p95_ms", INT, "95-й процентиль, мс")
                .col("p99_ms", INT, "99-й процентиль, мс")
                .col("instances", SMALLINT, "Экземпляров")
                .pk("service_id", "at"));
        s.add(Table.of("pop_metrics", METRICS, "Точка CDN × час: запросы, отдача, доля из кэша, заливка, потоки — с фоном прочих "
                        + "клиентов провайдера")
                .title("Точки CDN по часам").rows("≈ 0,5 млн")
                .col("site_id", INT, "Точка CDN").ref("sites")
                .col("at", MOMENT, "Начало часа")
                .col("requests", BIGINT, "Запросов (сегменты, плейлисты, файлы)")
                .col("egress_avg_gbps", DECIMAL, "Отдача, Гбит/с, среднее").scale(8, 3)
                .col("egress_peak_gbps", DECIMAL, "Отдача, Гбит/с, пик минуты").scale(8, 3)
                .col("cache_hit", DECIMAL, "Доля байт из кэша").scale(5, 4)
                .col("fill_gb", DECIMAL, "Заливка в кэш заранее (окно наполнения), ГБ").scale(9, 1)
                .col("streams_peak", INT, "Потоков видео в пике")
                .col("other_share", DECIMAL, "Доля отдачи прочих клиентов провайдера").scale(5, 4)
                .pk("site_id", "at"));
        s.add(Table.of("probes", METRICS, "Внешний опрос: проверочный адрес × точка опроса × минута — сырьё 15 суток до «сейчас» "
                        + "(small — 2 суток): итог, код, задержка, попыток")
                .title("Опросы").rows("≈ 0,65 млн")
                .col("site_id", INT, "Точка опроса").ref("sites")
                .col("route_id", INT, "Проверочный адрес").ref("routes")
                .col("at", MOMENT, "Минута опроса")
                .col("result", TEXT, "Итог").values("ok", "error", "timeout")
                .col("status", SMALLINT, "Код ответа последней попытки; NULL — ответа HTTP нет (тайм-аут, ошибка TLS)").nullable()
                .col("latency_ms", INT, "Задержка удачной попытки, мс; NULL — неудача").nullable()
                .col("attempts", SMALLINT, "Попыток (повтор с отступом и разбросом, общий дедлайн 10 с)")
                .pk("site_id", "route_id", "at"));
        s.add(Table.of("probe_hourly", METRICS, "Опрос по часам, всё окно: проверок, удачных, ошибок, тайм-аутов, задержка")
                .title("Опросы по часам").rows("≈ 0,5 млн")
                .col("site_id", INT, "Точка опроса").ref("sites")
                .col("route_id", INT, "Проверочный адрес").ref("routes")
                .col("at", MOMENT, "Начало часа")
                .col("checks", SMALLINT, "Проверок")
                .col("ok", SMALLINT, "Удачных")
                .col("errors", SMALLINT, "Ошибок")
                .col("timeouts", SMALLINT, "Тайм-аутов")
                .col("latency_p50_ms", INT, "Медиана задержки удачных (нижняя), мс").nullable()
                .col("latency_max_ms", INT, "Максимум задержки удачных, мс").nullable()
                .pk("site_id", "route_id", "at"));
        s.add(Table.of("probe_attempts", METRICS, "Попытки опросов с повтором: номер, отступ от начала, длительность, итог")
                .title("Попытки опросов").rows("≈ 60 тыс.")
                .col("site_id", INT, "Точка опроса").ref("sites")
                .col("route_id", INT, "Проверочный адрес").ref("routes")
                .col("at", MOMENT, "Минута опроса")
                .col("attempt", SMALLINT, "Номер попытки")
                .col("offset_ms", INT, "Начало попытки от начала опроса, мс")
                .col("duration_ms", INT, "Длительность, мс")
                .col("result", TEXT, "Итог").values("ok", "error", "timeout")
                .col("status", SMALLINT, "Код ответа; NULL — ответа HTTP нет").nullable()
                .pk("site_id", "route_id", "at", "attempt")
                .fk(List.of("site_id", "route_id", "at"), "probes"));
    }

    // ---------------------------------------------------------------- трафик и журналы

    private static void traffic(Schema s) {
        s.group(TRAFFIC, "Трафик и журналы: запросы на краю, сессии видео, трасса точки, строки журналов");
        s.add(Table.of("http_requests", TRAFFIC, "Запросы на краю (точка CDN или вход ЦОДа): хвостовая выборка — меняющие "
                        + "состояние, ошибки 5xx и 429, отбитое защитой и повторы — целиком, чтения — выборкой по посетителю; "
                        + "вес строки — sample_rate")
                .title("Запросы на краю").rows("≈ 58 млн")
                .col("id", BIGINT, "Запрос — по времени; он же request_id в журналах")
                .col("at", MOMENT, "Момент (секунда)")
                .col("ms", SMALLINT, "Миллисекунды момента, 0–999")
                .col("received_at", MOMENT, "Строка дошла до хранилища")
                .col("site_id", INT, "Где принят: точка CDN или вход ЦОДа").ref("sites")
                .col("route_id", INT, "Маршрут").ref("routes")
                .col("ref", BIGINT, "Деловой номер из пути или заголовка (routes.ref_kind): views.id Movie, orders.id «Кременъ», "
                        + "logins.id «Драупнира», products.id и категория «Кременъ», фильм или свой проект Movie").nullable()
                .col("status", SMALLINT, "Код ответа")
                .col("duration_ms", INT, "Время ответа, мс")
                .col("bytes", INT, "Байт ответа")
                .col("client_ip", TEXT, "Адрес клиента: 198.18.0.0/15, 2001:db8::/32 или 10.0.0.0/8 (бэк-офис, колл-центр)")
                .col("user_agent", TEXT, "Клиент: приложение или сайт, версия, платформа")
                .col("waf", TEXT, "Решение защиты").values("pass", "block", "challenge", "rate_limit")
                .col("cache", TEXT, "Кэш края; NULL — не кэшируется").nullable().values("hit", "miss", "bypass")
                .col("attempt", SMALLINT, "Попытка: 1 — первая; повторы того же действия — 2, 3…")
                .col("sample_rate", INT, "Сколько запросов представляет строка (1 — пишется целиком; × 1/доля профиля)")
                .pk("id").index("route_id").index("ref"));
        s.add(Table.of("playback_sessions", TRAFFIC, "Сессии просмотра на точке CDN: у просмотра Movie — view_id; неудачные, "
                        + "брошенные старты и превью — без него")
                .title("Сессии видео").rows("≈ 2,4 млн")
                .col("id", BIGINT, "Сессия — по началу")
                .col("view_id", BIGINT, "Просмотр — views.id набора Movie (mov-data-v1); мягкая ссылка").nullable().source("mov-data-v1")
                .col("kind", TEXT, "view — просмотр, abandoned — брошен до минуты, failed — старт не удался, preview — превью")
                .values("view", "abandoned", "failed", "preview")
                .col("site_id", INT, "Точка CDN").ref("sites")
                .col("started_at", MOMENT, "Начало")
                .col("client_ip", TEXT, "Адрес зрителя")
                .col("user_agent", TEXT, "Плеер")
                .col("startup_ms", INT, "Время до первого кадра, мс; NULL — не начался").nullable()
                .col("top_quality", TEXT, "Верхнее качество").nullable().values("SD", "HD", "FHD", "UHD")
                .col("avg_kbps", INT, "Средний битрейт, кбит/с").nullable()
                .col("bytes", BIGINT, "Байт отдано")
                .col("segments", INT, "Сегментов (по 6 с)")
                .col("stalls", SMALLINT, "Остановок на подгрузку")
                .col("stall_ms", INT, "Остановки, мс всего")
                .col("cache_hit", DECIMAL, "Доля сегментов из кэша точки").nullable().scale(5, 4)
                .col("error", TEXT, "Ошибка старта").nullable().values("start_timeout", "http_5xx", "license_denied")
                .pk("id").index("view_id"));
        s.add(Table.of("cdn_trace", TRAFFIC, "Трасса сегментов одной точки CDN за последние сутки до «сейчас»: объект, качество, "
                        + "номер сегмента, байт, кэш")
                .title("Трасса точки").rows("≈ 3 млн")
                .col("id", BIGINT, "Запрос сегмента — по времени")
                .col("at", MOMENT, "Момент")
                .col("ms", SMALLINT, "Миллисекунды")
                .col("session_id", BIGINT, "Сессия").ref("playback_sessions")
                .col("object", TEXT, "Объект: m<id> — фильм Movie, o<id>e<номер> — серия своего сериала")
                .col("quality", TEXT, "Качество").values("SD", "HD", "FHD", "UHD")
                .col("segment", INT, "Номер сегмента")
                .col("bytes", INT, "Байт")
                .col("cache", TEXT, "Из кэша точки или с источника").values("hit", "miss")
                .pk("id").index("session_id"));
        s.add(Table.of("log_lines", TRAFFIC, "Сырые строки журналов узлов: access (шаблон combined) — запросы одного входа ЦОДа "
                        + "за последние сутки, app — ошибки с request_id, старт и стоп подов, syslog — ядро, диск, NTP, sshd, "
                        + "k8s — события подов")
                .title("Строки журналов").rows("≈ 8 млн")
                .col("id", BIGINT, "Строка — по приходу в хранилище")
                .col("host_id", INT, "Узел").ref("hosts")
                .col("source", TEXT, "Источник").values("access", "app", "syslog", "k8s")
                .col("at", MOMENT, "Момент по часам узла")
                .col("ms", SMALLINT, "Миллисекунды")
                .col("received_at", MOMENT, "Дошла до хранилища")
                .col("file", TEXT, "Файл журнала на узле")
                .col("file_offset", BIGINT, "Смещение строки в файле, байт")
                .col("request_id", BIGINT, "Запрос на краю (http_requests.id)").nullable()
                .col("line", TEXT, "Строка как есть (по-английски)")
                .pk("id").index("host_id").link(List.of("request_id"), "http_requests"));
    }

    // ---------------------------------------------------------------- тревоги и инциденты

    private static void response(Schema s) {
        s.group(RESPONSE, "Тревоги и инциденты: срабатывания, вызовы, инциденты, хронология, разборы");
        s.add(Table.of("alerts", RESPONSE, "Срабатывания правил: на чём, с — по; в окнах сырья воспроизводятся правилами по "
                        + "минутным рядам")
                .title("Тревоги").rows("≈ 45 тыс.")
                .col("id", INT, "Тревога — по началу")
                .col("rule_id", INT, "Правило").ref("alert_rules")
                .col("service_id", INT, "Сервис").nullable().ref("services")
                .col("host_id", INT, "Узел").nullable().ref("hosts")
                .col("site_id", INT, "Точка опроса (scope probe)").nullable().ref("sites")
                .col("certificate_id", INT, "Сертификат").nullable().ref("certificates")
                .col("started_at", MOMENT, "Загорелась (условие продержалось for)")
                .col("ended_at", MOMENT, "Погасла; NULL — горит на «сейчас»").nullable()
                .col("peak", DECIMAL, "Худшее значение метрики за время тревоги").scale(14, 4)
                .pk("id").index("rule_id"));
        s.add(Table.of("notifications", RESPONSE, "Вызовы дежурных по тревогам page: кому, когда, канал, подтверждён; без "
                        + "подтверждения — эскалация на запасного")
                .title("Вызовы").rows("≈ 10 тыс.")
                .col("id", INT, "Вызов")
                .col("alert_id", INT, "Тревога").ref("alerts")
                .col("engineer_id", INT, "Кого звали").ref("engineers")
                .col("role", TEXT, "Роль в смене").values("primary", "secondary")
                .col("sent_at", MOMENT, "Отправлен")
                .col("channel", TEXT, "Канал").values("push", "call", "sms", "chat")
                .col("acked_at", MOMENT, "Подтверждён; NULL — нет").nullable()
                .col("escalated", BOOL, "Не подтверждён вовремя — передан запасному")
                .pk("id").index("alert_id"));
        s.add(Table.of("incidents", RESPONSE, "Инциденты: тяжесть, начало ущерба, обнаружение (кем), подтверждение, смягчение, "
                        + "решение, причина и изменение-причина, ведущий, разбор")
                .title("Инциденты").rows("≈ 1,2 тыс.")
                .col("id", INT, "Инцидент — по началу")
                .col("severity", SMALLINT, "Тяжесть: 1 — лежит у всех, 2 — у части или ключевая функция, 3 — деградация с обходом, 4 — мелочь")
                .col("title", TEXT, "Заголовок")
                .col("tenant_id", INT, "Чей ущерб").ref("tenants")
                .col("service_id", INT, "Главный задетый сервис").ref("services")
                .col("started_at", MOMENT, "Начало ущерба")
                .col("detected_at", MOMENT, "Обнаружен")
                .col("detected_by", TEXT, "Кем обнаружен").values("alert", "probe", "customer", "engineer")
                .col("alert_id", INT, "Тревога, по которой обнаружен").nullable().ref("alerts")
                .col("acknowledged_at", MOMENT, "Подтверждён дежурным")
                .col("mitigated_at", MOMENT, "Ущерб остановлен")
                .col("resolved_at", MOMENT, "Решён")
                .col("cause", TEXT, "Причина")
                .values("deploy", "config", "dns", "capacity", "certificate", "network", "hardware", "dependency", "database",
                        "memory_leak", "ddos", "attack", "unknown")
                .col("deploy_id", INT, "Выкатка-причина").nullable().ref("deploys")
                .col("change_id", INT, "Изменение-причина").nullable().ref("changes")
                .col("commander_id", INT, "Ведущий").ref("engineers")
                .col("postmortem_at", MOMENT, "Разбор без поиска виноватых проведён; NULL — без разбора").nullable()
                .pk("id"));
        s.add(Table.of("incident_services", RESPONSE, "Задетые сервисы инцидента")
                .title("Задетые сервисы").rows("≈ 2,3 тыс.")
                .col("incident_id", INT, "Инцидент").ref("incidents")
                .col("service_id", INT, "Сервис").ref("services")
                .col("impact", TEXT, "down — не отвечает, degraded — часть ошибок, slow — медленно").values("down", "degraded", "slow")
                .pk("incident_id", "service_id"));
        s.add(Table.of("incident_events", RESPONSE, "Хронология инцидентов: объявлен, тяжесть сменилась, сводка, статус-страница, "
                        + "смягчён, решён, открыт снова, разбор")
                .title("Хронология").rows("≈ 9 тыс.")
                .col("id", INT, "Событие")
                .col("incident_id", INT, "Инцидент").ref("incidents")
                .col("at", MOMENT, "Когда")
                .col("kind", TEXT, "Что").values("declared", "severity_changed", "update", "status_page", "mitigated", "resolved",
                        "reopened", "postmortem")
                .col("author_id", INT, "Кто записал").ref("engineers")
                .col("text", TEXT, "Запись")
                .pk("id").index("incident_id"));
        s.add(Table.of("action_items", RESPONSE, "Пункты разбора: кому, срок, сделан")
                .title("Пункты разбора").rows("≈ 500")
                .col("id", INT, "Пункт")
                .col("incident_id", INT, "Инцидент").ref("incidents")
                .col("assignee_id", INT, "Кому").ref("engineers")
                .col("title", TEXT, "Что сделать")
                .col("due_on", DATE, "Срок")
                .col("done_on", DATE, "Сделан; NULL — нет").nullable()
                .pk("id").index("incident_id"));
    }
}
