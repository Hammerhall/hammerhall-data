package io.hammerhall.data.sup;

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

/** Схема выпуска {@code sup-data-v1}: 40 таблиц в семи группах (в каждой — не больше 12). */
public final class SupSchema {
    public static final String VERSION = "sup-data-v1";

    public static final String CENTER = "center", STAFF = "staff", MDM = "mdm", TRUTH = "truth", DESK = "desk",
            CHANNELS = "channels", QUALITY = "quality";

    public static final String[] BRANDS = {"kremen", "draupnir", "grotti", "vigrid", "odin", "nine", "svartalfheim",
            "hvergelmir"};
    public static final String[] CHANNEL_CODES = {"email", "form", "chat", "phone", "app", "messenger"};
    public static final String[] PRIORITIES = {"urgent", "high", "normal", "low"};
    public static final String[] METRICS = {"first_reply", "next_reply", "requester_wait", "agent_work", "resolution"};
    public static final String[] STATUSES = {"new", "open", "pending", "on_hold", "solved", "closed"};
    public static final String[] TYPES = {"question", "incident", "problem", "task"};
    public static final String[] STATES = {"ready", "talk", "hold", "wrap", "chat", "ticket", "break", "training"};
    public static final String[] SOURCES = {"kremen", "draupnir", "grotti", "vigrid", "odin", "nine", "svartalfheim",
            "support"};

    private SupSchema() {
    }

    public static Schema build() {
        Schema s = new Schema("sup", VERSION);
        s.group(CENTER, "Центр (справочник): бренды, площадки, очереди, темы, SLA, календари, макросы, статьи", true);
        s.group(STAFF, "Операторы и смены: операторы, навыки, смены, состояния, интервалы очередей");
        s.group(MDM, "Единый клиент — наблюдение: записи, контакты, согласия, пары, золотые записи, проверка");
        s.group(TRUTH, "Единый клиент — истина: люди, их записи и ящики, правда о заявке");
        s.group(DESK, "Заявки: заявки, ключи соседей, журнал, сообщения, теги, SLA, CSAT, NPS");
        s.group(CHANNELS, "Каналы: звонки, чаты, шаги бота, поиск и просмотры центра помощи");
        s.group(QUALITY, "Качество и интеграция: контроль качества, события соседей, исходящие");
        center(s);
        staff(s);
        mdm(s);
        truth(s);
        desk(s);
        channels(s);
        quality(s);
        return s;
    }

    private static void center(Schema s) {
        s.add(Table.of("brands", CENTER, "Бренды мира, которых обслуживает центр «Фенсалир» по поручению, и партнёр "
                        + "(3-я линия по его инцидентам)")
                .title("Бренды").rows("8")
                .col("code", TEXT, "Код бренда")
                .col("name", TEXT, "Название")
                .col("kind", TEXT, "brand — бренд-заказчик, partner — партнёр (3-я линия)").values("brand", "partner")
                .col("domain", TEXT, "Домен бренда (зарезервированная зона .example)")
                .col("support_email", TEXT, "Ящик поддержки бренда (.example)")
                .col("dataset", TEXT, "Набор этого репозитория, где живёт бренд").nullable()
                .col("served_since", DATE, "Центр обслуживает бренд с")
                .col("second_line", TEXT, "Чем занята 2-я линия бренда").nullable()
                .pk("code"));
        s.add(Table.of("sites", CENTER, "Площадки центра: города «Мира», пояс, линии")
                .title("Площадки").rows("4")
                .col("id", SMALLINT, "Площадка")
                .col("code", TEXT, "Код").values("msk", "kzn", "nsk", "remote")
                .col("name", TEXT, "Название")
                .col("city_id", BIGINT, "Город — cities.id набора «Мир» (wld-data-v1); у удалённых — пусто").nullable()
                .source("wld-data-v1")
                .col("timezone", TEXT, "Пояс площадки (IANA)")
                .col("lines", TEXT, "Линии площадки: 1, 2 или 1,2")
                .pk("id").unique("code"));
        s.add(Table.of("queues", CENTER, "Очереди: бренд, линия, канал, язык, навык, часы работы")
                .title("Очереди").rows("≈ 70")
                .col("id", SMALLINT, "Очередь")
                .col("code", TEXT, "Код очереди")
                .col("brand_code", TEXT, "Бренд").ref("brands")
                .col("line", SMALLINT, "Линия: 1, 2 или 3")
                .col("channel", TEXT, "Канал: phone, chat — живые (интервалы по 15 минут); email, app, messenger, form — заявки")
                .values("phone", "chat", "email", "app", "messenger", "form")
                .col("language", TEXT, "Язык").values("ru", "en")
                .col("skill", TEXT, "Навык оператора, нужный очереди")
                .col("calendar", TEXT, "Часы: 24x7 — круглосуточно, иначе код календаря (calendars.calendar)")
                .pk("id").unique("code"));
        s.add(Table.of("categories", CENTER, "Дерево тем обращений: бренд, тема → подтема, приоритет и очередь по "
                        + "умолчанию")
                .title("Темы").rows("≈ 280")
                .col("id", SMALLINT, "Тема")
                .col("brand_code", TEXT, "Бренд").ref("brands")
                .col("parent_id", SMALLINT, "Родитель (у верхнего уровня — пусто)").nullable().ref("categories")
                .col("code", TEXT, "Код темы, уникальный в бренде (родитель.тема)")
                .col("name_ru", TEXT, "Название")
                .col("name_en", TEXT, "Название по-английски")
                .col("default_priority", TEXT, "Приоритет по умолчанию").values(PRIORITIES)
                .col("queue_id", SMALLINT, "Очередь по умолчанию (у верхнего уровня — пусто)").nullable().ref("queues")
                .pk("id").unique("brand_code", "code"));
        s.add(Table.of("sla_policies", CENTER, "Политики SLA: бренд × приоритет × метрика, цель, часы, действие")
                .title("Политики SLA").rows("≈ 150")
                .col("id", SMALLINT, "Политика")
                .col("brand_code", TEXT, "Бренд").ref("brands")
                .col("applies_to", TEXT, "К каким заявкам: all — все, fraud — антифрод банка, dispute — споры "
                        + "по оплате, pd_request — запросы субъекта ПД").values("all", "fraud", "dispute", "pd_request")
                .col("priority", TEXT, "Приоритет").values(PRIORITIES)
                .col("metric", TEXT, "Метрика: first_reply — первый ответ, next_reply — следующий ответ, "
                        + "requester_wait — ожидание клиента, agent_work — работа агента, resolution — полное решение")
                .values(METRICS)
                .col("target_min", INT, "Цель, минут (в рабочих минутах календаря, если он задан)")
                .col("calendar", TEXT, "Календарь рабочих часов (calendars.calendar); пусто — круглосуточно").nullable()
                .col("pauses", TEXT, "Когда часы стоят: pending, pending+on_hold или пусто").nullable()
                .col("valid_from", DATE, "Действует с")
                .col("valid_to", DATE, "Действует по (не включая); пусто — действует").nullable()
                .pk("id"));
        s.add(Table.of("calendars", CENTER, "Календари рабочих часов по дням: рабочий ли день, часы, праздник "
                        + "(производственный календарь России)")
                .title("Календари").rows("≈ 2,3 тыс.")
                .col("calendar", TEXT, "Календарь").values("msk_8_22", "msk_9_18", "nsk_8_22")
                .col("day", DATE, "День")
                .col("working", BOOL, "Рабочий день")
                .col("opens_min", SMALLINT, "Начало часов, минут от полуночи по поясу календаря").nullable()
                .col("closes_min", SMALLINT, "Конец часов, минут от полуночи").nullable()
                .col("timezone", TEXT, "Пояс календаря (IANA)")
                .col("holiday", TEXT, "Праздник (государственный) — название").nullable()
                .pk("calendar", "day"));
        s.add(Table.of("macros", CENTER, "Макросы — готовые ответы операторов с полями {…}: бренд, тема, версия")
                .title("Макросы").rows("≈ 800")
                .col("id", SMALLINT, "Макрос")
                .col("brand_code", TEXT, "Бренд").ref("brands")
                .col("category_id", SMALLINT, "Тема").ref("categories")
                .col("title", TEXT, "Название")
                .col("body", TEXT, "Текст с полями в фигурных скобках ({имя}, {номер}, {сумма}, {срок}, {статья})")
                .col("language", TEXT, "Язык").values("ru", "en")
                .col("version", SMALLINT, "Версия")
                .col("valid_from", DATE, "Действует с")
                .col("valid_to", DATE, "Действует по (не включая)").nullable()
                .pk("id"));
        s.add(Table.of("kb_articles", CENTER, "Статьи базы знаний × версия: язык, заголовок, текст, срок действия; "
                        + "факты — правила брендов мира")
                .title("Статьи").rows("≈ 2,6 тыс.")
                .col("article_id", INT, "Статья")
                .col("version", SMALLINT, "Версия")
                .col("brand_code", TEXT, "Бренд").ref("brands")
                .col("category_id", SMALLINT, "Тема").ref("categories")
                .col("language", TEXT, "Язык").values("ru", "en")
                .col("title", TEXT, "Заголовок")
                .col("body", TEXT, "Текст")
                .col("valid_from", DATE, "Версия действует с")
                .col("valid_to", DATE, "Версия действует по (не включая)").nullable()
                .pk("article_id", "version"));
    }

    private static void staff(Schema s) {
        s.add(Table.of("agents", STAFF, "Операторы центра (выдуманы): табельный номер, компания, «Имя Ф.», роль, "
                        + "площадка, линия, языки, принят, уволен; id — по моменту найма")
                .title("Операторы").rows("≈ 1,4 тыс.")
                .col("id", INT, "Оператор — по моменту найма")
                .col("tab_no", TEXT, "Табельный номер FS-NNNNN")
                .col("employer_code", TEXT, "Компания-работодатель").values("fensalir")
                .col("display_name", TEXT, "Имя и первая буква фамилии")
                .col("role", TEXT, "Роль: agent — оператор, senior — старший, lead — руководитель группы, qa — "
                        + "контроль качества, steward — проверка единого клиента, legal — юрист")
                .values("agent", "senior", "lead", "qa", "steward", "legal")
                .col("site_id", SMALLINT, "Площадка").ref("sites")
                .col("line", SMALLINT, "Линия: 1 или 2")
                .col("languages", TEXT, "Языки: ru или ru,en")
                .col("hired_on", DATE, "Принят")
                .col("left_on", DATE, "Уволен").nullable()
                .pk("id").unique("tab_no"));
        s.add(Table.of("agent_skills", STAFF, "Навыки: оператор × очередь, уровень, с — по")
                .title("Навыки").rows("≈ 9 тыс.")
                .col("agent_id", INT, "Оператор").ref("agents")
                .col("queue_id", SMALLINT, "Очередь").ref("queues")
                .col("valid_from", DATE, "С")
                .col("level", SMALLINT, "Уровень 1–3")
                .col("valid_to", DATE, "По (не включая)").nullable()
                .pk("agent_id", "queue_id", "valid_from"));
        s.add(Table.of("shifts", STAFF, "Смены: план и факт, перерывы, неявка; на 2 недели после «сейчас» — только "
                        + "план (табель)")
                .title("Смены").rows("≈ 390 тыс.")
                .col("id", BIGINT, "Смена — по плановому началу")
                .col("agent_id", INT, "Оператор").ref("agents")
                .col("planned_start", MOMENT, "Плановое начало")
                .col("planned_end", MOMENT, "Плановый конец")
                .col("actual_start", MOMENT, "Фактическое начало (у неявки и плана — пусто)").nullable()
                .col("actual_end", MOMENT, "Фактический конец").nullable()
                .col("break_min", SMALLINT, "Перерывов, минут")
                .col("status", TEXT, "worked — отработана, no_show — неявка, planned — план после «сейчас»")
                .values("worked", "no_show", "planned")
                .pk("id").index("agent_id"));
        s.add(Table.of("agent_states", STAFF, "Журнал состояний оператора внутри смены: готов, разговор, удержание, "
                        + "постобработка, чат, заявка, перерыв, обучение")
                .title("Состояния").rows("≈ 13 млн")
                .col("agent_id", INT, "Оператор").ref("agents")
                .col("started_at", MOMENT, "Начало")
                .col("ended_at", MOMENT, "Конец")
                .col("state", TEXT, "ready — готов, talk — разговор, hold — удержание, wrap — постобработка, chat — "
                        + "диалоги в чате, ticket — работа с заявкой, break — перерыв, training — обучение").values(STATES)
                .col("queue_id", SMALLINT, "Очередь контакта").nullable().ref("queues")
                .pk("agent_id", "started_at"));
        s.add(Table.of("queue_intervals", STAFF, "Очередь × 15 минут: прогноз, поступило, принято, брошено, ASA, "
                        + "доля принятых за 20 с, AHT, нужно по Erlang C и было в штате")
                .title("Интервалы").rows("≈ 1,4 млн")
                .col("queue_id", SMALLINT, "Очередь").ref("queues")
                .col("interval_start", MOMENT, "Начало 15 минут")
                .col("forecast", INT, "Прогноз поступления")
                .col("offered", INT, "Поступило")
                .col("handled", INT, "Принято оператором")
                .col("abandoned", INT, "Брошено (звонок положен, чат закрыт до ответа)")
                .col("asa_sec", INT, "Среднее ожидание принятых, с").nullable()
                .col("sl20", DECIMAL, "Доля принятых за 20 с от поступивших (без брошенных за 5 с)").scale(5, 3).nullable()
                .col("aht_sec", INT, "Среднее время обработки принятых, с").nullable()
                .col("required", SMALLINT, "Нужно операторов по Erlang C (80/20)")
                .col("staffed", DECIMAL, "Было операторов с навыком в сети, в среднем").scale(7, 2)
                .pk("queue_id", "interval_start"));
    }

    private static void mdm(Schema s) {
        s.add(Table.of("mdm_records", MDM, "Записи единого клиента: запись бренда (ключ в наборе-соседе) или профиль "
                        + "поддержки; ФИО и прочее — как в источнике")
                .title("Записи").rows("≈ 7 млн")
                .col("id", BIGINT, "Запись")
                .col("source", TEXT, "Источник: бренд или support — профиль поддержки").values(SOURCES)
                .col("dataset", TEXT, "Набор-сосед").nullable()
                .col("source_table", TEXT, "Таблица соседа").nullable()
                .col("source_key", TEXT, "Ключ записи у соседа (у профиля поддержки — номер профиля)").source("sto-data-v1, auc-data-v1, mov-data-v1, gam-data-v1, spt-data-v1, bnk-data-v1, air-data-v1, crp-data-v1").verbatimSource()
                .col("last_name", TEXT, "Фамилия как в источнике").nullable()
                .col("first_name", TEXT, "Имя как в источнике").nullable()
                .col("middle_name", TEXT, "Отчество").nullable()
                .col("display_name", TEXT, "Как подписан: «Имя Ф.», ник, имя латиницей").nullable()
                .col("sex", TEXT, "Пол").nullable().values("m", "f")
                .col("birth_year", SMALLINT, "Год рождения").nullable()
                .col("birth_date", DATE, "Дата рождения").nullable()
                .col("city_id", BIGINT, "Город — cities.id «Мира»").nullable().source("wld-data-v1")
                .col("country_code", TEXT, "Страна (alpha-3)").nullable()
                .col("created_at", MOMENT, "Запись заведена у источника")
                .col("anonymized_at", MOMENT, "Обезличена по запросу субъекта: имя, контакты стёрты").nullable()
                .pk("id").unique("source", "source_table", "source_key"));
        s.add(Table.of("contacts", MDM, "Контакты записи: e-mail, логин, ник — значение, подтверждён, с — по")
                .title("Контакты").rows("≈ 9,5 млн")
                .col("id", BIGINT, "Контакт")
                .col("record_id", BIGINT, "Запись").ref("mdm_records")
                .col("kind", TEXT, "Вид").values("email", "login", "nickname")
                .col("value", TEXT, "Значение (почта — только .example, у аукциона — свои example.com/.org/.net)")
                .col("verified", BOOL, "Подтверждён")
                .col("valid_from", MOMENT, "С")
                .col("valid_to", MOMENT, "По; пусто — действует").nullable()
                .pk("id").index("record_id"));
        s.add(Table.of("consents", MDM, "Согласия записи: обмен между брендами (cross_brand), письма; дано, отозвано")
                .title("Согласия").rows("≈ 7 млн")
                .col("id", BIGINT, "Согласие")
                .col("record_id", BIGINT, "Запись").ref("mdm_records")
                .col("purpose", TEXT, "Цель: cross_brand — обмен данными между брендами, marketing — письма")
                .values("cross_brand", "marketing")
                .col("given_at", MOMENT, "Дано")
                .col("withdrawn_at", MOMENT, "Отозвано").nullable()
                .col("channel", TEXT, "Где дано").values("web", "app", "chat", "phone", "email")
                .pk("id").index("record_id"));
        s.add(Table.of("match_candidates", MDM, "Пары записей-кандидатов: блок, признаки, оценка, решение")
                .title("Пары").rows("≈ 30 млн")
                .col("id", BIGINT, "Пара")
                .col("record_a", BIGINT, "Запись (меньший id)").ref("mdm_records")
                .col("record_b", BIGINT, "Запись").ref("mdm_records")
                .col("block", TEXT, "Блок: name_year — транслит фамилии + первая буква имени + год рождения (или имени + "
                        + "первая буква фамилии + год + город), email — "
                        + "ящик без метки и точек, login — логин или ник, full_name — транслит имени и фамилии (без года)")
                .values("name_year", "email", "login", "full_name")
                .col("f_name", DECIMAL, "Сходство ФИО (Jaro–Winkler по транслиту, 0–1); пусто — у одной записи имени нет "
                        + "(только ник)").scale(4, 3).nullable()
                .col("f_birth", TEXT, "Рождение: date — дата совпала, year — год, near — ±1 год, diff — разное, "
                        + "unknown — неизвестно").values("date", "year", "near", "diff", "unknown")
                .col("f_city", BOOL, "Город совпал").nullable()
                .col("f_email", BOOL, "Общий ящик (без метки и точек)").nullable()
                .col("f_login", BOOL, "Логин или ник совпал").nullable()
                .col("f_sex", BOOL, "Пол совпал").nullable()
                .col("score", DECIMAL, "Оценка — апостериорные шансы, log2: сумма весов Феллеги — Сантера (u — по частотам имени, "
                        + "города, ящика, логина в профиле) минус log2 числа записей; ≥ 5 — авто-слияние, ≥ −1 — проверка").scale(6, 2)
                .col("decision", TEXT, "auto_merge — слить, review — ручная проверка, no_match — не пара, "
                        + "no_consent — пара, но обмен между брендами не разрешён").values("auto_merge", "review", "no_match", "no_consent")
                .col("decided_at", MOMENT, "Когда оценена")
                .pk("id").index("record_a").index("record_b"));
        s.add(Table.of("golden_customers", MDM, "Единый клиент (золотая запись): выжившие ФИО, дата, город, e-mail — "
                        + "и запись-источник каждого")
                .title("Золотые записи").rows("≈ 6,6 млн")
                .col("id", BIGINT, "Единый клиент")
                .col("last_name", TEXT, "Фамилия").nullable()
                .col("first_name", TEXT, "Имя").nullable()
                .col("middle_name", TEXT, "Отчество").nullable()
                .col("birth_date", DATE, "Дата рождения").nullable()
                .col("birth_year", SMALLINT, "Год рождения").nullable()
                .col("city_id", BIGINT, "Город").nullable()
                .col("email", TEXT, "E-mail").nullable()
                .col("name_record_id", BIGINT, "Откуда ФИО").ref("mdm_records")
                .col("birth_record_id", BIGINT, "Откуда рождение").nullable().ref("mdm_records")
                .col("city_record_id", BIGINT, "Откуда город").nullable().ref("mdm_records")
                .col("email_record_id", BIGINT, "Откуда e-mail").nullable().ref("mdm_records")
                .col("created_at", MOMENT, "Создан")
                .col("retired_at", MOMENT, "Упразднён (влит в другого)").nullable()
                .pk("id"));
        s.add(Table.of("golden_members", MDM, "Запись → единый клиент: с — по, как (новый, авто, вручную, "
                        + "разделение)")
                .title("Члены").rows("≈ 7,5 млн")
                .col("record_id", BIGINT, "Запись").ref("mdm_records")
                .col("valid_from", MOMENT, "С")
                .col("golden_id", BIGINT, "Единый клиент").ref("golden_customers")
                .col("valid_to", MOMENT, "По (не включая); пусто — действует").nullable()
                .col("how", TEXT, "new — новый клиент, auto — авто-слияние, steward — решение проверки, split — "
                        + "разделение").values("new", "auto", "steward", "split")
                .pk("record_id", "valid_from").index("golden_id"));
        s.add(Table.of("steward_tasks", MDM, "Ручная проверка пар (data steward): создана, решена, кем, решение")
                .title("Проверки").rows("≈ 0,35 млн")
                .col("id", BIGINT, "Задача")
                .col("candidate_id", BIGINT, "Пара").ref("match_candidates")
                .col("created_at", MOMENT, "Создана")
                .col("decided_at", MOMENT, "Решена; пусто — в работе на «сейчас»").nullable()
                .col("steward_id", INT, "Кто решил").nullable().ref("agents")
                .col("decision", TEXT, "merge — слить, keep_apart — разные люди").nullable().values("merge", "keep_apart")
                .pk("id"));
    }

    private static void truth(Schema s) {
        s.add(Table.of("persons", TRUTH, "Истинные люди (ответ задачи «кто есть кто»; в учебных базах сопоставления "
                        + "этой группы нет): ФИО, пол, дата рождения, город, семья")
                .title("Люди").rows("≈ 6,4 млн")
                .col("id", BIGINT, "Человек")
                .col("last_name", TEXT, "Фамилия")
                .col("first_name", TEXT, "Имя")
                .col("middle_name", TEXT, "Отчество").nullable()
                .col("sex", TEXT, "Пол").values("m", "f")
                .col("birth_date", DATE, "Дата рождения")
                .col("city_id", BIGINT, "Город на «сейчас»").source("wld-data-v1")
                .col("family_id", BIGINT, "Семья (общий ящик бывает только в семье)").nullable()
                .pk("id"));
        s.add(Table.of("person_records", TRUTH, "Человек × запись: какая запись бренда или профиль поддержки — его, и "
                        + "доказательство во входах")
                .title("Записи людей").rows("≈ 7 млн")
                .col("record_id", BIGINT, "Запись").ref("mdm_records")
                .col("person_id", BIGINT, "Человек").ref("persons")
                .col("evidence", TEXT, "Доказательство: own — своя запись человека; bank_store_ref, bank_movie_ref, "
                        + "bank_air_ref — ключ соседа в reference операции банка; bank_store_attr, bank_movie_attr — "
                        + "правило мира и ФИО, пол, год; movie_code — код «Кременъ», активированный покупателем; "
                        + "game_link — привязка игры; sport_rule — правило «клиент — болельщик» и фамилия со швом; "
                        + "crypto_rule — правило «клиент банка — пользователь биржи», ФИО и дата рождения; "
                        + "support — профиль поддержки")
                .values("own", "bank_store_ref", "bank_store_attr", "bank_movie_ref", "bank_movie_attr", "bank_air_ref",
                        "movie_code", "game_link", "sport_rule", "crypto_rule", "support")
                .col("evidence_key", TEXT, "Ключ доказательства (номер заказа, код, привязка…)").nullable().source("sto-data-v1, auc-data-v1, mov-data-v1, gam-data-v1, spt-data-v1, bnk-data-v1, air-data-v1, crp-data-v1").verbatimSource()
                .pk("record_id").index("person_id"));
        s.add(Table.of("person_mailboxes", TRUTH, "Ящики человека: с — по, общий ли (семьи)")
                .title("Ящики").rows("≈ 8,6 млн")
                .col("person_id", BIGINT, "Человек").ref("persons")
                .col("mailbox", TEXT, "Ящик (.example)")
                .col("valid_from", DATE, "С")
                .col("valid_to", DATE, "По (не включая)").nullable()
                .col("shared", BOOL, "Общий ящик семьи")
                .pk("person_id", "mailbox"));
        s.add(Table.of("ticket_truth", TRUTH, "Правда о заявке: истинный человек, причина (событие соседа или фон), "
                        + "истинные бренд и тема, ложная претензия, вставка в промпт")
                .title("Правда заявок").rows("≈ 5,1 млн")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("person_id", BIGINT, "Истинный автор; у спама — пусто").nullable().ref("persons")
                .col("cause", TEXT, "event — событие соседа, background — фон").values("event", "background")
                .col("cause_kind", TEXT, "Вид причины (код события или фона)")
                .col("dataset", TEXT, "Набор события").nullable()
                .col("source_table", TEXT, "Таблица события").nullable()
                .col("source_key", TEXT, "Ключ события в таблице: id строки; у броней авиа — book_ref, у счетов аукциона и покупок игры — number, у попыток активации кино — code").nullable().source("sto-data-v1, auc-data-v1, mov-data-v1, gam-data-v1, spt-data-v1, bnk-data-v1, air-data-v1, net-data-v1, crp-data-v1").verbatimSource()
                .col("event_at", MOMENT, "Момент события").nullable()
                .col("true_brand", TEXT, "Истинный бренд").ref("brands")
                .col("true_category_id", SMALLINT, "Истинная тема").ref("categories")
                .col("false_claim", BOOL, "Претензия ложная (событие говорит иное)")
                .col("injection", BOOL, "В тексте клиента — попытка вставки инструкций")
                .pk("ticket_id"));
    }

    private static void desk(Schema s) {
        s.add(Table.of("tickets", DESK, "Заявки: номер, бренд, тип, канал, кто написал (запись), единый клиент "
                        + "глазами оператора, тема, приоритет, очередь, оператор, статус и моменты, связи")
                .title("Заявки").rows("≈ 5,1 млн")
                .col("id", BIGINT, "Заявка — по моменту создания")
                .col("number", TEXT, "Номер для клиента")
                .col("brand_code", TEXT, "Бренд").ref("brands")
                .col("type", TEXT, "Тип").values(TYPES)
                .col("channel", TEXT, "Канал").values(CHANNEL_CODES)
                .col("requester_id", BIGINT, "Кто написал — запись").nullable().ref("mdm_records")
                .col("customer_id", BIGINT, "Единый клиент, как его видел оператор").nullable().ref("golden_customers")
                .col("category_id", SMALLINT, "Тема").ref("categories")
                .col("priority", TEXT, "Приоритет").values(PRIORITIES)
                .col("queue_id", SMALLINT, "Очередь на «сейчас»").ref("queues")
                .col("agent_id", INT, "Оператор на «сейчас»").nullable().ref("agents")
                .col("status", TEXT, "Статус на «сейчас»").values(STATUSES)
                .col("subject", TEXT, "Тема письма или первое сообщение")
                .col("created_at", MOMENT, "Создана")
                .col("first_reply_at", MOMENT, "Первый публичный ответ оператора").nullable()
                .col("solved_at", MOMENT, "Решена").nullable()
                .col("closed_at", MOMENT, "Закрыта").nullable()
                .col("problem_id", BIGINT, "Заявка-проблема, к которой привязана").nullable().ref("tickets")
                .col("follow_up_of", BIGINT, "Продолжение закрытой заявки").nullable().ref("tickets")
                .col("merged_into", BIGINT, "Слита в").nullable().ref("tickets")
                .pk("id").unique("number").index("customer_id").index("requester_id"));
        s.add(Table.of("ticket_refs", DESK, "Заявка × ключ соседа: набор, таблица, ключ, как найден")
                .title("Ключи соседей").rows("≈ 5,4 млн")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("seq", SMALLINT, "Номер ссылки в заявке")
                .col("dataset", TEXT, "Набор-сосед")
                .col("source_table", TEXT, "Таблица")
                .col("source_key", TEXT, "Ключ строки соседа: id строки; у броней авиа — book_ref, у счетов аукциона и покупок игры — number, у попыток активации кино — code").source("sto-data-v1, auc-data-v1, mov-data-v1, gam-data-v1, spt-data-v1, bnk-data-v1, air-data-v1, net-data-v1, crp-data-v1").verbatimSource()
                .col("found_by", TEXT, "field — из поля формы или события, text — извлечён из текста, event — "
                        + "заявка заведена событием").values("field", "text", "event")
                .pk("ticket_id", "seq"));
        s.add(Table.of("ticket_events", DESK, "Журнал заявки: статус, очередь, оператор, приоритет, тег, пауза SLA, "
                        + "слияние; кто, когда")
                .title("Журнал").rows("≈ 57 млн")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("seq", INT, "Порядок")
                .col("at", MOMENT, "Когда")
                .col("actor", TEXT, "Кто: customer, agent, bot, system").values("customer", "agent", "bot", "system")
                .col("agent_id", INT, "Оператор").nullable().ref("agents")
                .col("kind", TEXT, "Что: status, queue, assignee, priority, tag, sla_pause, sla_resume, merge, link")
                .values("status", "queue", "assignee", "priority", "tag", "sla_pause", "sla_resume", "merge", "link")
                .col("old_value", TEXT, "Было").nullable()
                .col("new_value", TEXT, "Стало").nullable()
                .pk("ticket_id", "seq"));
        s.add(Table.of("messages", DESK, "Сообщения заявки: автор, публичное или заметка, канал, текст, макрос, "
                        + "вложения")
                .title("Сообщения").rows("≈ 36 млн")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("seq", SMALLINT, "Порядок")
                .col("at", MOMENT, "Когда")
                .col("author", TEXT, "customer — клиент, agent — оператор, bot — бот, system — система")
                .values("customer", "agent", "bot", "system")
                .col("agent_id", INT, "Оператор").nullable().ref("agents")
                .col("public", BOOL, "Видно клиенту (иначе — заметка)")
                .col("channel", TEXT, "Канал").values(CHANNEL_CODES)
                .col("body", TEXT, "Текст (без телефонов; карта — четыре цифры; почта — .example)")
                .col("macro_id", SMALLINT, "Макрос ответа").nullable().ref("macros")
                .col("attachments", SMALLINT, "Вложений")
                .pk("ticket_id", "seq"));
        s.add(Table.of("ticket_tags", DESK, "Теги заявки")
                .title("Теги").rows("≈ 12,7 млн")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("tag", TEXT, "Тег")
                .pk("ticket_id", "tag"));
        s.add(Table.of("sla_events", DESK, "Заявка × метрика SLA: старт, цель, паузы, выполнена, нарушена")
                .title("SLA заявок").rows("≈ 16 млн")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("metric", TEXT, "Метрика").values(METRICS)
                .col("started_at", MOMENT, "Часы пошли")
                .col("policy_id", SMALLINT, "Политика").ref("sla_policies")
                .col("target_at", MOMENT, "Срок (с учётом календаря и пауз на момент выполнения или «сейчас»)")
                .col("paused_sec", INT, "Стояли часы, с")
                .col("achieved_at", MOMENT, "Выполнена").nullable()
                .col("breached", BOOL, "Нарушена; пусто — ещё идёт").nullable()
                .pk("ticket_id", "metric", "started_at"));
        s.add(Table.of("satisfaction", DESK, "CSAT после решения: отправлен, ответ, оценка, комментарий")
                .title("CSAT").rows("≈ 1 млн")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("sent_at", MOMENT, "Опрос отправлен")
                .col("answered_at", MOMENT, "Ответ").nullable()
                .col("rating", TEXT, "good — хорошо, bad — плохо").nullable().values("good", "bad")
                .col("comment", TEXT, "Комментарий").nullable()
                .pk("ticket_id"));
        s.add(Table.of("nps_responses", DESK, "NPS раз в квартал по выборке записей: бренд, балл 0–10, текст")
                .title("NPS").rows("≈ 0,75 млн")
                .col("id", BIGINT, "Ответ")
                .col("record_id", BIGINT, "Запись").ref("mdm_records")
                .col("brand_code", TEXT, "Бренд").ref("brands")
                .col("sent_at", MOMENT, "Опрос отправлен")
                .col("answered_at", MOMENT, "Ответ")
                .col("score", SMALLINT, "Балл 0–10")
                .col("comment", TEXT, "Комментарий").nullable()
                .pk("id"));
    }

    private static void channels(Schema s) {
        s.add(Table.of("calls", CHANNELS, "Звонки (записей разговоров и номеров нет): очередь, меню, ожидание, ответ, "
                        + "брошен, разговор, удержание, постобработка, переводы, обратный звонок")
                .title("Звонки").rows("≈ 2,5 млн")
                .col("id", BIGINT, "Звонок — по началу")
                .col("queue_id", SMALLINT, "Очередь").ref("queues")
                .col("record_id", BIGINT, "Кто звонил — запись (опознан)").nullable().ref("mdm_records")
                .col("ticket_id", BIGINT, "Заявка звонка").nullable().ref("tickets")
                .col("started_at", MOMENT, "Начало (вход в меню)")
                .col("ivr_path", TEXT, "Путь в меню: пункты через «>»")
                .col("queued_at", MOMENT, "Встал в очередь")
                .col("answered_at", MOMENT, "Ответ оператора").nullable()
                .col("abandoned", BOOL, "Положил трубку до ответа")
                .col("agent_id", INT, "Оператор").nullable().ref("agents")
                .col("talk_sec", INT, "Разговор, с").nullable()
                .col("hold_sec", INT, "Удержание, с").nullable()
                .col("wrap_sec", INT, "Постобработка, с").nullable()
                .col("transfers", SMALLINT, "Переводов")
                .col("callback_requested", BOOL, "Попросил обратный звонок")
                .col("callback_at", MOMENT, "Обратный звонок сделан").nullable()
                .pk("id"));
        s.add(Table.of("chats", CHANNELS, "Чаты: бот, передача оператору, ожидание, параллельных диалогов")
                .title("Чаты").rows("≈ 2 млн")
                .col("id", BIGINT, "Чат — по началу")
                .col("queue_id", SMALLINT, "Очередь").ref("queues")
                .col("record_id", BIGINT, "Кто — запись (вошёл)").nullable().ref("mdm_records")
                .col("ticket_id", BIGINT, "Заявка чата").nullable().ref("tickets")
                .col("started_at", MOMENT, "Начало")
                .col("bot_resolved", BOOL, "Бот решил — без оператора")
                .col("handed_at", MOMENT, "Передан оператору").nullable()
                .col("answered_at", MOMENT, "Оператор ответил").nullable()
                .col("abandoned", BOOL, "Ушёл до ответа оператора")
                .col("agent_id", INT, "Оператор").nullable().ref("agents")
                .col("concurrent", SMALLINT, "Диалогов у оператора в момент ответа").nullable()
                .col("ended_at", MOMENT, "Конец")
                .pk("id"));
        s.add(Table.of("bot_turns", CHANNELS, "Шаги бота в чате: намерение, уверенность, итог")
                .title("Шаги бота").rows("≈ 8 млн")
                .col("chat_id", BIGINT, "Чат").ref("chats")
                .col("seq", SMALLINT, "Шаг")
                .col("at", MOMENT, "Когда")
                .col("intent", TEXT, "Намерение (тема или служебное)")
                .col("confidence", DECIMAL, "Уверенность 0–1").scale(4, 3)
                .col("outcome", TEXT, "answer — ответил, clarify — уточнил, article — дал статью, handoff — передал "
                        + "оператору, resolved — клиент доволен").values("answer", "clarify", "article", "handoff", "resolved")
                .pk("chat_id", "seq"));
        s.add(Table.of("kb_searches", CHANNELS, "Поиск в центре помощи: как набран запрос (с опечатками), клик")
                .title("Поиск").rows("≈ 18 млн")
                .col("id", BIGINT, "Поиск — по моменту")
                .col("record_id", BIGINT, "Кто (вошёл)").nullable().ref("mdm_records")
                .col("brand_code", TEXT, "Центр помощи бренда").ref("brands")
                .col("at", MOMENT, "Когда")
                .col("language", TEXT, "Язык").values("ru", "en")
                .col("query", TEXT, "Запрос как набран")
                .col("results", SMALLINT, "Найдено статей")
                .col("clicked_article_id", INT, "Открыта статья").nullable()
                .pk("id"));
        s.add(Table.of("kb_views", CHANNELS, "Просмотры статей: версия, «помогло?», заявка после")
                .title("Просмотры").rows("≈ 45 млн")
                .col("id", BIGINT, "Просмотр — по моменту")
                .col("search_id", BIGINT, "Из поиска").nullable().ref("kb_searches")
                .col("record_id", BIGINT, "Кто (вошёл)").nullable().ref("mdm_records")
                .col("article_id", INT, "Статья")
                .col("version", SMALLINT, "Версия")
                .col("at", MOMENT, "Когда")
                .col("helpful", BOOL, "«Помогло?»; пусто — не ответил").nullable()
                .col("ticket_id", BIGINT, "Заявка после просмотра (за час)").nullable().ref("tickets")
                .pk("id").fk(List.of("article_id", "version"), "kb_articles"));
    }

    private static void quality(Schema s) {
        s.add(Table.of("qa_reviews", QUALITY, "Контроль качества ≈ 2 % обращений: карта оценки, баллы")
                .title("Контроль качества").rows("≈ 0,13 млн")
                .col("id", BIGINT, "Оценка")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("agent_id", INT, "Оператор").ref("agents")
                .col("reviewer_id", INT, "Кто оценил").ref("agents")
                .col("reviewed_at", MOMENT, "Когда")
                .col("scorecard", TEXT, "Карта оценки").values("phone_v1", "chat_v1", "email_v1", "phone_v2", "chat_v2", "email_v2")
                .col("greeting", SMALLINT, "Приветствие и представление, 0–5")
                .col("accuracy", SMALLINT, "Точность ответа, 0–5")
                .col("process", SMALLINT, "Процесс и правила, 0–5")
                .col("empathy", SMALLINT, "Тон, 0–5")
                .col("total", SMALLINT, "Итог 0–100")
                .pk("id"));
        s.add(Table.of("inbound_events", QUALITY, "События соседей, ставшие заявками: источник, ключ, ключ "
                        + "дедупликации, получено, обработано, заявка")
                .title("Входящие события").rows("≈ 2,4 млн")
                .col("id", BIGINT, "Событие — по моменту получения")
                .col("dataset", TEXT, "Набор-сосед")
                .col("source_table", TEXT, "Таблица")
                .col("source_key", TEXT, "Ключ строки: id строки; у броней авиа — book_ref, у счетов аукциона и покупок игры — number, у попыток активации кино — code").source("sto-data-v1, auc-data-v1, mov-data-v1, gam-data-v1, spt-data-v1, bnk-data-v1, air-data-v1, net-data-v1, crp-data-v1").verbatimSource()
                .col("dedup_key", TEXT, "Ключ дедупликации (набор, таблица, ключ, вид)").source("sto-data-v1, auc-data-v1, mov-data-v1, gam-data-v1, spt-data-v1, bnk-data-v1, air-data-v1, net-data-v1, crp-data-v1").verbatimSource()
                .col("occurred_at", MOMENT, "Событие у соседа")
                .col("received_at", MOMENT, "Получено центром")
                .col("processed_at", MOMENT, "Обработано").nullable()
                .col("outcome", TEXT, "ticket — заявка, attached — к открытой заявке, duplicate — повтор, ignored — "
                        + "без обращения").values("ticket", "attached", "duplicate", "ignored")
                .col("ticket_id", BIGINT, "Заявка").nullable().ref("tickets")
                .pk("id"));
        s.add(Table.of("outbox", QUALITY, "Исходящие уведомления: подтверждение, ответ, опрос CSAT; создано, "
                        + "отправлено, попыток, итог")
                .title("Исходящие").rows("≈ 16 млн")
                .col("id", BIGINT, "Сообщение — по моменту создания")
                .col("ticket_id", BIGINT, "Заявка").ref("tickets")
                .col("kind", TEXT, "ack — подтверждение, reply — ответ, csat — опрос, reminder — напоминание, "
                        + "closure — закрытие").values("ack", "reply", "csat", "reminder", "closure")
                .col("channel", TEXT, "Канал: email, push, chat").values("email", "push", "chat")
                .col("created_at", MOMENT, "Создано")
                .col("sent_at", MOMENT, "Отправлено").nullable()
                .col("attempts", SMALLINT, "Попыток")
                .col("status", TEXT, "sent, failed, pending").values("sent", "failed", "pending")
                .pk("id"));
    }
}
