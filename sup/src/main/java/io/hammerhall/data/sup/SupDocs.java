package io.hammerhall.data.sup;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaDot;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.sup.flow.ContactModule;
import io.hammerhall.data.sup.flow.Tickets;
import io.hammerhall.data.sup.mdm.MdmModule;
import io.hammerhall.data.sup.people.People;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** SOURCE.md и LICENSE выпуска {@code sup-data-v1}. */
final class SupDocs implements Release.Docs {

    /** Поля манифеста: связи истины по доказательствам, обращений мира, качество единого клиента профиля. */
    static Map<String, Object> manifestFields(GenContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (ctx.has(People.KEY)) {
            People pe = ctx.get(People.KEY);
            Map<String, Object> truth = new TreeMap<>();
            for (Map.Entry<String, Long> e : pe.world.stats.entrySet()) {
                if (e.getKey().startsWith("truth.")) truth.put(e.getKey().substring(6), e.getValue());
            }
            m.put("truth_links", truth);
            m.put("world_persons", (long) pe.persons.n);
            m.put("world_records", (long) pe.world.recs.n);
            m.put("world_support_profiles", (long) pe.profiles.size());
        }
        if (ctx.has(ContactModule.TICKETS)) {
            Tickets tk = ctx.get(ContactModule.TICKETS);
            m.put("world_tickets", (long) tk.n);
        }
        if (ctx.has(MdmModule.KEY)) {
            MdmModule.Mdm mdm = ctx.get(MdmModule.KEY);
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("precision", String.format(Locale.ROOT, "%.4f", mdm.precision));
            q.put("recall", String.format(Locale.ROOT, "%.4f", mdm.recall));
            q.put("recall_allowed", String.format(Locale.ROOT, "%.4f", mdm.recallAllowed));
            q.put("profiles_linked", String.format(Locale.ROOT, "%.4f", mdm.profileShare));
            q.put("allowed_pairs", mdm.allowedPairs);
            q.put("true_pairs", mdm.truePairs);
            q.put("predicted_pairs", mdm.predictedPairs);
            m.put("mdm_pairs", q);
        }
        return m;
    }

    @Override
    @SuppressWarnings("unchecked")
    public String sourceMd(Schema schema, Map<String, Object> m) {
        Map<String, Object> period = (Map<String, Object>) m.get("period");
        List<Map<String, Object>> files = (List<Map<String, Object>>) m.get("files");
        StringBuilder sb = new StringBuilder();
        sb.append("# Служба поддержки «Фенсалир» — набор данных `").append(m.get("version")).append("`\n\n");
        sb.append("Синтетические данные выдуманного общего центра обслуживания «Фенсалир», который по поручению брендов\n")
                .append("связанного мира отвечает их клиентам: магазин «Кременъ», банк «Драупнир», биржа «Гротти», игра «Вигрид»,\n")
                .append("аукционный дом «Дом Одина», лига «Девять миров», онлайн-кинотеатр «Свартальвхейм»; провайдер «Хвергельмир» —\n")
                .append("партнёр (третья линия по его сбоям). Заявки, журнал и сообщения, SLA, CSAT и NPS; контакт-центр — звонки, чаты\n")
                .append("и бот, операторы, смены, состояния, интервалы очередей; центр помощи — статьи, поиск, просмотры; единый клиент —\n")
                .append("записи брендов и профили поддержки, контакты, согласия, пары-кандидаты, золотые записи и ручная проверка; и\n")
                .append("**истина** «кто есть кто» — отдельной группой таблиц. Всё сгенерировано генератором `sup-gen` (MIT): центр,\n")
                .append("операторы и тексты **выдуманы**; люди — из выпусков соседей (тоже синтетика). Телефонов, записей разговоров,\n")
                .append("номеров карт нет; почта — только в зарезервированной зоне `.example` (у аукциона — его `example.com/.org/.net`).\n\n");
        sb.append("Период — **").append(period.get("from")).append(" … ").append(period.get("to"))
                .append("**; «сейчас» выгрузки — **").append(String.valueOf(period.get("now")), 0, 10)
                .append("**: после него — только планы (смены на две недели вперёд, сроки SLA открытых заявок). Пояс бизнеса —\n")
                .append("Москва; площадки — Москва, Казань, Новосибирск (МСК+4) и удалённые.\n\n");
        sb.append("Профиль — `").append(m.get("profile")).append("` (доля людей ").append(m.get("scale")).append(" от `full`), seed — `")
                .append(m.get("seed")).append("`, генератор — `").append(m.get("generator"))
                .append("`. Тот же seed и версия генератора дают то же содержимое (sha256 разжатых TSV — в манифесте).\n")
                .append("Профиль режет **человека целиком** — все его записи, обращения, заявки, сообщения — по хешу истинного\n")
                .append("человека; номер заявки, звонка и чата — номер всего мира (у меньшего профиля — часть номеров большего).\n")
                .append("Очередь моделируется на всех людях в каждом профиле: операторы, навыки, смены и интервалы очередей одинаковы во\n")
                .append("всех профилях (состояния операторов у `small` — 14 суток до «сейчас» и неделя 11.11.2026). Справочники центра —\n")
                .append("тоже одинаковы. Сопоставление единого клиента в профиле видит только записи профиля.\n\n");

        sb.append("## Формат\n\nTSV, UTF-8, разделитель — табуляция, первая строка — заголовок, NULL — пустое поле, gzip без отметки\n")
                .append("времени. Моменты — секунды Unix (UTC); даты — `YYYY-MM-DD`; логические — `t` / `f`; доли и оценки — десятичные.\n")
                .append("Схема — `schema-tables.sql` и `schema-constraints.sql`; ER-диаграмма — `schema.mmd`. Загрузка в Postgres:\n")
                .append("`psql -v ON_ERROR_STOP=1 -d БАЗА -f schema-tables.sql -f load-postgres.psql -f schema-constraints.sql`.\n\n");
        sb.append("## Схема\n\n").append(SchemaDot.sourceMd(schema)).append('\n');

        sb.append("## Файлы\n\n| файл | строк | МБ |\n|---|---|---|\n");
        for (Map<String, Object> f : files) {
            long rows = (Long) f.get("rows"), bytes = (Long) f.get("bytes");
            sb.append("| `").append(f.get("name")).append("` | ").append(String.format(Locale.ROOT, "%,d", rows).replace(',', ' '))
                    .append(" | ").append(String.format(Locale.ROOT, "%.1f", bytes / 1e6).replace('.', ',')).append(" |\n");
        }
        StringBuilder missing = new StringBuilder();
        for (Table t : schema.tables()) {
            boolean has = false;
            for (Map<String, Object> f : files) if (t.name().equals(f.get("table"))) has = true;
            if (!has) missing.append(missing.isEmpty() ? "" : ", ").append('`').append(t.name()).append('`');
        }
        if (!missing.isEmpty()) sb.append("\nВ этом прогоне не сгенерированы: ").append(missing).append(".\n");

        sb.append("\n## Связанный мир\n\n");
        sb.append("Входы — полные выпуски всех десяти наборов (в манифесте — суммы `sha256_tsv`). Запись единого клиента —\n")
                .append("запись бренда в наборе-соседе (`mdm_records.dataset`, `source_table`, `source_key`) или профиль поддержки\n")
                .append("(письмо с незнакомого адреса, чат без входа). Заявка по событию соседа несёт его ключ (`ticket_refs`,\n")
                .append("`inbound_events`): номер заказа, отгрузки, возврата, платежа «Кременъ»; операции, карты, входа, проверки антифрода\n")
                .append("«Драупнира»; брони авиа с отменённым или задержанным (от 2 ч) рейсом; сделки P2P, вывода, депозита, проверки личности «Гротти»; санкции,\n")
                .append("покупки, жалобы «Вигрида»; регистрации, счёта, платежа, отчёта «Дома Одина»; заказа билетов и прохода «Девяти\n")
                .append("миров»; оплаты, подписки, попытки активации «Свартальвхейма»; запроса на краю и инцидента «Хвергельмира».\n\n");
        sb.append("**Истина** (`persons`, `person_records`, `person_mailboxes`, `ticket_truth`) — связи, которые знают генераторы\n")
                .append("соседей, по общим правилам мира: клиенты «Кременъ», зрители и первые пассажиры броней — клиенты банка;\n")
                .append("покупатель кода, активировавший его сам, — зритель; привязка игры к зрителю; клиент «Кременъ» — болельщик;\n")
                .append("клиент «Драупнира» — пользователь биржи. У каждой связи — доказательство во входах (`person_records.evidence`):\n")
                .append("ключ соседа в `reference` операции банка, код в активации, привязка, ФИО и рождение со швами «ё/е» и\n")
                .append("опечатки. Где доказательства нет, связи нет: зритель без «Имя Ф.» и без платежей Movie получил в банке случайное\n")
                .append("имя — его клиент в истине отдельный человек (≈ 7 % зрителей-клиентов). У покупателя кода, активировавшего его\n")
                .append("сам, имя в кино другое, чем в магазине, — связь по коду, имена расходятся. Записи соседей, заведённые после\n")
                .append("«сейчас», в выпуск не входят.\n")
                .append("Аукцион ни с кем не связан — его тёзки — трудные отрицательные примеры. Ответ задачи сопоставления\n")
                .append("открыт (генератор открыт — любой пересоберёт); в учебных базах сопоставления и сортировки этой группы нет.\n\n");

        sb.append("## Правила\n\n");
        sb.append("* **Заявка**: `new → open → pending` (ждём клиента) / `on_hold` (ждём третью сторону) `→ solved → closed`; ответ\n")
                .append("  на решённую — снова `open`; решённая закрывается сама через 4 дня; закрытую не открыть — только\n")
                .append("  продолжение (`follow_up_of`). Журнал (`ticket_events`) — каждое изменение; пауза часов SLA — `sla_pause` /\n")
                .append("  `sla_resume`.\n");
        sb.append("* **SLA** (`sla_policies`): цель по бренду, приоритету и метрике; срочные и высокие — круглосуточно, прочие — в\n")
                .append("  часах календаря (`calendars`: 08–22 по Москве, юристы и запросы ПД — 09–18, вторая линия Новосибирска — 08–22\n")
                .append("  по его поясу); «ждём клиента» останавливает часы решения, «ждём третью сторону» — часы работы агента; антифрод\n")
                .append("  банка — 5 минут, споры по оплате — 30 дней, запросы субъекта ПД — 10 рабочих дней. `sla_events` пересчитываются\n")
                .append("  из журнала, политик и календаря.\n");
        sb.append("* **Очередь** — событийная модель: звонок проходит меню и ждёт свободного оператора группы на смене (не на\n")
                .append("  перерыве), дольше терпения — бросает (часть просит обратный звонок); чат сначала у бота, затем у оператора —\n")
                .append("  по 2–3 диалога сразу; почта и формы — заявки, срочные — вперёд. Нарушения SLA и брошенные — следствие\n")
                .append("  нехватки штата во всплеск. `queue_intervals` — агрегат звонков и чатов всего мира по 15 минут; `required` —\n")
                .append("  Erlang C (80 % за 20 с) по прогнозу, `staffed` — операторы на смене.\n");
        sb.append("* **Единый клиент**: блоки → признаки → оценка (веса Феллеги — Сантера по частотам профиля минус log2 n: в\n")
                .append("  большом профиле тёзок больше — порог выше) → авто-слияние / ручная проверка / не пара; между брендами —\n")
                .append("  только при действующем согласии `cross_brand` обеих записей; кластеры → золотая запись по правилам\n")
                .append("  выживания (ФИО — банк и биржа, затем магазин, аукцион, лига, кино; рождение — дата; город — последний; e-mail —\n")
                .append("  свежий подтверждённый); история членства — `golden_members`. Пара между брендами без согласия ждёт его;\n")
                .append("  оценка — ночью после появления записи (или согласия). Записи, заведённые у соседа после «сейчас», центру не\n")
                .append("  видны. Точность и полнота по парам профиля против истины — в манифесте (`mdm_pairs`): `recall` — по всем\n")
                .append("  истинным парам, `recall_allowed` — по разрешённым парам записей брендов (согласие), `profiles_linked` — доля\n")
                .append("  профилей поддержки с ящиком, приписанных к клиенту с записью бренда того же человека (письмо с незнакомого\n")
                .append("  или общего ящика центр узнаёт только по имени; надёжно человека выдаёт текст заявки).\n");
        sb.append("* **Тексты** — грамматики без модели: зачины, слоты, перифразы, регистр (вежливо, сухо, раздражённо), шум\n")
                .append("  (опечатки соседних клавиш, транслит, речь-в-текст в заметках к звонку, цитата); ключ соседа — в разных\n")
                .append("  записях. Ответы операторов — макросы (`macros`) с полями и правкой. Факты базы знаний — правила брендов мира\n")
                .append("  (возврат 7 и 10 дней, окно оплаты P2P 15 минут, сроки споров, виды санкций); правило сменилось — новая версия\n")
                .append("  статьи.\n\n");

        sb.append("## Узоры и особенности\n\n");
        sb.append("Заложены нарочно — для задач на окна во времени, графы, сопоставление, поиск и аномалии; доли не публикуются:\n\n");
        sb.append("* сутки и неделя по каналам, понедельничный завал почты; распродажи, январь возвратов, дни зарплаты, смена правил\n")
                .append("  биржи, выходные у игры и лиги; праздники 31.12–08.01 со штатом меньше обычного и нарушениями первой недели\n")
                .append("  января; сбой провайдера — всплеск жалоб, брошенных звонков и провал NPS;\n");
        sb.append("* доля звонков падает за окно, бот решает больше после запуска нового бота; новички медленнее; текучесть и найм\n")
                .append("  волнами перед ноябрём;\n");
        sb.append("* тёзки и общий ящик семьи слиты в одного клиента; человек разбит на несколько клиентов (смена ящика, шов,\n")
                .append("  переезд); слияние между брендами без согласия;\n");
        sb.append("* бот путает «перевод» банка и биржи — заявка ходит между очередями; «спасибо» и автоответ переоткрывают заявку;\n")
                .append("  у двух операторов «ждём клиента» без вопроса; месяц часы Новосибирска считались по Москве;\n");
        sb.append("* ложные претензии одних и тех же людей в разных брендах; слиты заявки двух разных людей; статья биржи не\n")
                .append("  обновлена после смены правил — неверные ответы и всплеск переоткрытий;\n");
        sb.append("* попытка вставки инструкций в тексте клиента (безопасным текстом, единицы); событие соседа пришло дважды —\n")
                .append("  две заявки; номер с опечаткой в ключе; обещанный обратный звонок не сделан; состояния оператора\n")
                .append("  перекрываются.\n\n");

        sb.append("## Поля\n").append(SchemaExport.fieldsMarkdown(schema));
        sb.append("\n## Происхождение\n\n");
        sb.append("Всё — генератор (MIT). Идентификаторы городов — `wld-data-v1` (GeoNames, CC BY 4.0); ключи и имена людей —\n")
                .append("из выпусков наборов этого репозитория (синтетика): `air-data-v1`, `sto-data-v1`, `auc-data-v1`, `mov-data-v1`,\n")
                .append("`gam-data-v1`, `spt-data-v1`, `bnk-data-v1`, `net-data-v1`, `crp-data-v1`. Входы и их sha256 — в `manifest.json`.\n");
        return sb.toString();
    }

    @Override
    public String license() {
        return """
                MIT License

                Copyright (c) 2026 Hammerhall

                Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the “Software”), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

                The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

                THE SOFTWARE IS PROVIDED “AS IS”, WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

                ---

                City identifiers (sites.city_id, mdm_records.city_id, persons.city_id, golden_customers.city_id) refer to
                the wld-data-v1 release: GeoNames (https://www.geonames.org/), Creative Commons Attribution 4.0
                International (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/legalcode.

                Keys and names of people, orders, payments, operations and events refer to the synthetic releases of this
                repository: air-data-v1 (MIT © 2025 Postgres Professional), sto-data-v1, auc-data-v1, gam-data-v1,
                spt-data-v1, bnk-data-v1, net-data-v1, crp-data-v1 (MIT) and mov-data-v1 (CC0 1.0 Universal,
                https://creativecommons.org/publicdomain/zero/1.0/legalcode).
                """;
    }
}
