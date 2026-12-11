package io.hammerhall.data.net;

import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaDot;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.schema.Table;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** SOURCE.md и LICENSE выпуска {@code net-data-v1}. */
final class NetDocs implements Release.Docs {

    @Override
    @SuppressWarnings("unchecked")
    public String sourceMd(Schema schema, Map<String, Object> m) {
        Map<String, Object> period = (Map<String, Object>) m.get("period");
        List<Map<String, Object>> files = (List<Map<String, Object>>) m.get("files");
        StringBuilder sb = new StringBuilder();
        sb.append("# Сеть «Хвергельмир»: узлы, журналы, инциденты — набор данных `").append(m.get("version")).append("`\n\n");
        sb.append("Синтетические данные выдуманного провайдера «Хвергельмир»: облако (Kubernetes, управляемые базы), сеть доставки\n")
                .append("(CDN) и защита. Его клиенты — кинотеатр «Свартальвхейм», магазин «Кременъ» и онлайн-банк «Драупнир» из соседних\n")
                .append("наборов. Площадки (три ЦОДа и ≈ 30 точек CDN в городах World с кодами аэропортов), узлы, сервисы и маршруты,\n")
                .append("операторы связи и геобаза адресов, выкатки и прочие изменения, поды, метрики узлов, сервисов и точек, внешний\n")
                .append("опрос, запросы на краю, сессии видео, сырые строки журналов, тревоги, вызовы дежурных, инциденты и разборы. Всё\n")
                .append("сгенерировано генератором `net-gen` (MIT): провайдер, операторы, инженеры и имена **выдуманы**, совпадения с\n")
                .append("настоящими случайны. Названий настоящих продуктов нет: «управляемая база», а не название СУБД.\n\n");
        sb.append("Период — **").append(period.get("from")).append(" … ").append(period.get("to"))
                .append("**; «сейчас» выгрузки — **").append(String.valueOf(period.get("now")), 0, 10)
                .append("**: до него — факты, после — только планы (дежурства, плановые работы, сроки сертификатов).\n\n");
        sb.append("Профиль — `").append(m.get("profile")).append("` (доля людей ").append(m.get("scale"))
                .append(" от `full`), seed — `").append(m.get("seed")).append("`, генератор — `").append(m.get("generator"))
                .append("`. Тот же seed и версия генератора дают то же содержимое (sha256 разжатых TSV — в манифесте).\n")
                .append("Справочники (с ними — все узлы), план отказов и поды, сводки сервисов и точек, тревоги, вызовы и инциденты —\n")
                .append("одни во всех профилях: провайдер видит всех людей соседних наборов и все свои узлы. Строками запросов,\n")
                .append("сессий и журналов пишутся люди профиля (по хешу ключа человека); ряды и журналы узлов — у парка профиля\n")
                .append("(в `small` — по узлу на площадку и роль, в `medium` — ≈ 10 %); минутные ряды и опросы — за последние сутки\n")
                .append("до «сейчас» (`small` — 2, прочие — 15; `full` — ещё окна вокруг SEV1–2).\n\n");

        sb.append("## Формат\n\nTSV, UTF-8, разделитель — табуляция, первая строка — заголовок, NULL — пустое поле, gzip без\n")
                .append("отметки времени. Моменты — секунды Unix (UTC); у журналов и запросов ещё миллисекунды отдельным полем `ms`.\n")
                .append("Даты — `YYYY-MM-DD`, логические — `t` / `f`, десятичные — точкой. Адреса — текстом (в Postgres —\n")
                .append("`client_ip::inet`, префиксы — `cidr::cidr`). Схема — `schema-tables.sql` и `schema-constraints.sql`;\n")
                .append("ER-диаграмма — `schema.mmd`. Загрузка в Postgres:\n")
                .append("`psql -v ON_ERROR_STOP=1 -d БАЗА -f schema-tables.sql -f load-postgres.psql -f schema-constraints.sql`\n")
                .append("из папки выпуска.\n\n");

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

        sb.append("\n## Как читать запросы на краю\n\n");
        sb.append("* `http_requests` — хвостовая выборка, как в жизни: **целиком** пишутся деловые записи, которые есть у соседа\n")
                .append("  (`routes.sampled = f`: старт и стоп просмотра, заказ, оплата, возврат и отмена, вход «Драупнира»), все\n")
                .append("  ответы 5xx и 429, всё отбитое защитой (`waf` ≠ `pass`) и повторы; **чтения** (каталог, карточки, поиск,\n")
                .append("  картинки, файлы) и прочие записи — выборкой по посетителю целиком. Вес строки — `sample_rate`: сколько\n")
                .append("  запросов она представляет (в `full` — 1 или 50; в `small` и `medium` — ещё × 1 / доля людей профиля).\n");
        sb.append("* Сводки сервисов (`service_metrics`, `service_metrics_1m`) считают **все** запросы без выборки; сумма\n")
                .append("  `sample_rate` строк сервиса сходится со сводкой в пределах выборки. Сервис строки — `routes.service_id`;\n")
                .append("  шлюз клиента считает запросы своего хоста (`services.public_host`), вход ЦОДа (`edge-gateway`) и точки\n")
                .append("  (`cdn-edge`) — запросы своих площадок, защита (`edge-waf`) — все. Внутренние сервисы (базы, очередь,\n")
                .append("  журналы, метрики) строк на краю не имеют — их сводка из внутреннего трафика.\n");
        sb.append("* `ref` — деловой номер из пути или заголовка: что именно — в `routes.ref_kind`. `attempt` — номер попытки\n")
                .append("  того же действия: неудачные попытки (5xx, 429) идут раньше итоговой; у неудачной попытки создания заказа и\n")
                .append("  старта просмотра номера ещё нет (`ref` пуст).\n");
        sb.append("* `id` запроса — он же `request_id` в строках журналов (`log_lines.request_id`).\n\n");

        sb.append("## Связанный мир\n\n");
        sb.append("Набор связан с соседними выпусками **по деловым ключам и моментам** — ровно моменты источника, номер — в `ref`;\n")
                .append("клиентов-людей у сети нет — только адрес и устройство:\n\n");
        sb.append("* **«Свартальвхейм»** (`mov-data-v1`): каждый просмотр (`views`) — запрос `POST /api/playback` с `ref` =\n")
                .append("  `views.id` в момент `started_at` и сессия на точке (`playback_sessions.view_id`); точка — ближайшая к городу\n")
                .append("  зрителя (`users.city_id`), качество — `views.quality`, длительность — `watched_min`. Премьеры серий\n")
                .append("  (`original_episodes.released_at`) — ночная заливка точек накануне (`changes.kind = prefill`, `pop_metrics.fill_gb`).\n");
        sb.append("* **«Кременъ»** (`sto-data-v1`): заказ сайта, приложения и телефона — `POST /api/orders` (`ref` = `orders.id`,\n")
                .append("  момент `created_at`; телефон — с адреса колл-центра в 10.0.0.0/8); онлайн-оплата (кроме наличных при\n")
                .append("  получении) — `POST /api/orders/{id}/pay` в момент `payments.at` (`failed` → 402); возвраты и отмены оплат —\n")
                .append("  вызовы бэк-офиса из 10.0.0.0/8. Город посетителя — город сессии (`sessions.city_id`), иначе покупателя; ссылки\n")
                .append("  чтений каталога — `products.id` и категории товаров, продающихся в этот день.\n");
        sb.append("* **«Драупнир»** (`bnk-data-v1`): вход клиента «Драупнира» — `POST /api/auth/login` (`ref` = `logins.id`):\n")
                .append("  `success` → 200, `wrong_password` → 401, `blocked` → 423; адрес — из пула города клиента, у входа из-за\n")
                .append("  рубежа — из пула страны `logins.country_code` (геобаза это подтверждает). Входы иностранных банков сюда не идут.\n");
        sb.append("* **World** (`wld-data-v1`) и **авиа** (`air-data-v1`): города площадок, префиксов и людей — `cities.id`; код\n")
                .append("  площадки — код главного аэропорта города (`airports.airport_code`).\n\n");
        sb.append("Отказы не спорят с соседом: события соседа во время инцидента всё равно прошли (может, со второй попытки) —\n")
                .append("отказы и повторы сверх. Полный отказ клиента — только в окне, где у источника нет ни одного его события.\n\n");

        sb.append("## Адреса и имена\n\n");
        sb.append("Только адреса, которых нет в интернете: внутри — 10.0.0.0/8; клиенты — 198.18.0.0/15 и 2001:db8::/32;\n")
                .append("публичные адреса провайдера — 192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24. Номера AS операторов — из\n")
                .append("диапазонов документации (64496–64511, 65536–65551). Имена хостов — только `.example`. Геобаза (`subnets`) —\n")
                .append("с историей: префикс переехал в другой город — у старой записи `valid_to`, у новой — `valid_from`.\n\n");

        sb.append("## Узоры и особенности\n\n");
        sb.append("Сутки и неделя — у источников, сеть их повторяет (кино — вечер и выходные; магазин — распродажи и декабрь);\n")
                .append("11.11.2026 — пик и отказ ёмкости «Кременъ»; заморозка выкаток 24.12–10.01 и неделя вокруг 11.11, после —\n")
                .append("пачка выкаток; выкаток всё больше, неудачных — всё меньше; большинство инцидентов — после выкатки или\n")
                .append("изменения; ночью инцидентов меньше, а подтверждают дольше; шумные правила — малая доля правил даёт большинство\n")
                .append("тревог; p99 ≫ p50; доля IPv6 растёт; новая версия приложения вытесняет старую S-кривой; дальние зрители —\n")
                .append("дольше старт и больше остановок; у недосмотренных остановок больше; «шумный сосед» на точке в отдельные вечера.\n\n");
        sb.append("Заложено малой долей — для задач на разбор журналов, окна во времени и аномалии; доли не публикуются:\n\n");
        sb.append("* дыра в журнале: конвейер журналов лежал — у части событий соседа нет строки на краю, а сводки их считают;\n");
        sb.append("* точка без связи — её строки приходят пачкой, часть — дважды; часы узла убежали на минуты;\n");
        sb.append("* правило без `for` — тревога мигает; правило-вызов без инструкции;\n");
        sb.append("* тихий отказ — обнаружен клиентом; инцидент закрыт раньше восстановления и открыт снова; вызов без\n")
                .append("  подтверждения — эскалация на запасного;\n");
        sb.append("* выкатка в заморозку — и инцидент после неё; правка DNS — всплеск NXDOMAIN и 5xx;\n");
        sb.append("* истёкший сертификат; сертификат, истекающий после «сейчас» без плановой замены;\n");
        sb.append("* устаревшая геобаза: префикс переехал в другой город или страну, а запись не обновлена;\n");
        sb.append("* следы перебора паролей онлайн-банка, скрейпера каталога и перебора SSH на бастион — только следы для\n")
                .append("  обнаружения;\n");
        sb.append("* узел пропал из сбора метрик — и узел упал по-настоящему; утечка памяти в одной версии; база, у которой диск\n")
                .append("  кончится вскоре после «сейчас».\n");

        String webhooks = io.hammerhall.data.net.changes.ChangesDocs.section(files);
        if (!webhooks.isEmpty()) sb.append('\n').append(webhooks.stripTrailing()).append('\n');
        sb.append("\n## Поля\n").append(SchemaExport.fieldsMarkdown(schema));
        sb.append("\n## Происхождение\n\n");
        sb.append("Всё — генератор; моменты, номера, города и устройства событий — из соседних выпусков (входы и их sha256 — в\n")
                .append("`manifest.json`): «Свартальвхейм» и «Кременъ» (MIT), банки (MIT), идентификаторы городов — `wld-data-v1`\n")
                .append("(GeoNames, CC BY 4.0), коды аэропортов — `air-data-v1` (MIT © 2025 Postgres Professional).\n");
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

                City identifiers refer to cities.tsv.gz of the wld-data-v1 release (GeoNames, CC BY 4.0). Airport codes refer
                to airports.tsv.gz of the air-data-v1 release, distributed under the MIT License, Copyright (c) 2025 Postgres
                Professional.
                """;
    }
}
