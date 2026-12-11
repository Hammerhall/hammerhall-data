package io.hammerhall.data.gam;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaDot;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.gam.play.PlayModule;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** SOURCE.md и LICENSE выпуска {@code gam-data-v1}. */
final class GameDocs implements Release.Docs {

    /** Поля манифеста от набора: число записанных поединков. */
    static Map<String, Object> manifestFields(GenContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (ctx.has(PlayModule.SUMMARY)) m.putAll(ctx.get(PlayModule.SUMMARY));
        return m;
    }

    @Override
    @SuppressWarnings("unchecked")
    public String sourceMd(Schema schema, Map<String, Object> m) {
        Map<String, Object> period = (Map<String, Object>) m.get("period");
        List<Map<String, Object>> files = (List<Map<String, Object>>) m.get("files");
        StringBuilder sb = new StringBuilder();
        sb.append("# Игровой сервер «Вигрид» — набор данных `").append(m.get("version")).append("`\n\n");
        sb.append("Синтетические данные бесплатной командной онлайн-арены «Вигрид» студии «Свартальвхейм Игры»: игроки и их\n")
                .append("устройства, сессии, подбор (заявки и группы), матчи 5 × 5 и поединки 1 × 1, рейтинг Glicko-2 и сезоны, экономика\n")
                .append("(предметы, витрина, покупки за деньги, журнал кошелька, инвентарь, пропуск сезона «Сага»), честная игра (жалобы,\n")
                .append("сигналы античита, санкции), записи поединков по тикам, чат матчей и кланов и модерация (дела, журнал действий,\n")
                .append("проверки чеков платформ). Всё сгенерировано генератором `gam-gen` (MIT): игра, студия, герои, карты, предметы,\n")
                .append("игроки и модераторы **выдуманы**, совпадения с настоящими случайны. У игрока — только ник: имён, почт, телефонов\n")
                .append("и адресов нет (в чате тяжёлое, ссылки и номера — только метками); город — итог определения, а не адрес.\n\n");
        sb.append("Период — **").append(period.get("from")).append(" … ").append(period.get("to"))
                .append("**; «сейчас» выгрузки — **").append(String.valueOf(period.get("now")), 0, 10)
                .append("**: сессий, матчей, покупок и строк журнала после него нет; после «сейчас» — только назначенное: конец\n")
                .append("сезона, плановые патчи и события, витрина на 7 дней вперёд. Сессия, шедшая на срез, — без выхода; матч,\n")
                .append("шедший на срез, не записан (и его заявки тоже). Пояс бизнеса — UTC: сутки сервера и смена витрины — 00:00 UTC;\n")
                .append("активность игроков — по их поясу.\n\n");
        sb.append("Профиль — `").append(m.get("profile")).append("` (доля игроков ").append(m.get("scale"))
                .append(" от `full`), seed — `").append(m.get("seed")).append("`, генератор — `").append(m.get("generator"))
                .append("`. Тот же seed и версия генератора дают то же содержимое (sha256 разжатых TSV — в манифесте).\n")
                .append("Справочники (регионы, сервера, задержки, герои, карты, патчи, сезоны, события, инциденты, предметы,\n")
                .append("предложения, цены, витрина) одинаковы во всех профилях; профиль — прогон в масштабе: игроков меньше, и подбор\n")
                .append("у меньших профилей беднее (дольше ожидание, больше ботов). Записанных поединков: ")
                .append(m.get("recorded_duels")).append(".\n\n");

        sb.append("## Формат\n\nTSV, UTF-8, разделитель — табуляция, первая строка — заголовок, NULL — пустое поле (у каждого\n")
                .append("NULL — смысл в описании поля), gzip без отметки времени. Моменты — секунды Unix (UTC), в записях поединков —\n")
                .append("миллисекунды и тики от начала матча; даты — `YYYY-MM-DD`; деньги — десятичная строка с двумя знаками в валюте\n")
                .append("строки; рейтинг — два знака, волатильность — шесть (без хвостовых нулей); логические — `t` / `f`; коды\n")
                .append("перечислений — латиницей; названия героев, карт и предметов — `name_ru` и `name_en`; поля JSON (улики дел,\n")
                .append("ответы платформ) — компактный JSON одной строкой (в Postgres — `jsonb`). Схема — `schema-tables.sql`\n")
                .append("и `schema-constraints.sql`; ER-диаграмма — `schema.mmd`. Загрузка в Postgres:\n")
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

        sb.append("\n## Связанный мир\n\n");
        sb.append("Набор связан с соседними выпусками этого репозитория **по деловым ключам**:\n\n");
        sb.append("* **«Мир»** (`wld-data-v1`): город игрока, сессии и дата-центра региона — `cities.id`; страна — ISO 3166-1\n")
                .append("  alpha-3, как `countries.code`. Задержка до регионов (`region_latency`) — формула генератора по координатам\n")
                .append("  города, а не замер.\n");
        sb.append("* **«Свартальвхейм»** (`mov-data-v1`): часть пользователей онлайн-кинотеатра привязала игру (`account_links`,\n")
                .append("  `movie_user_id` = `users.id`) — тот же человек: город и год рождения пользователя. Привязка — после\n")
                .append("  регистрации в кинотеатре и до удаления; удаление — отвязка. Награды подписчику (`perk_claims`) — только\n")
                .append("  внутри оплаченного интервала подписки (`subscriptions.started_at` … `ends_at`), номер подписки — в\n")
                .append("  `movie_subscription_id`; вне всех интервалов — отказ `no_subscription`. Телевизор (`platforms.platform = tv`)\n")
                .append("  — только у владельца приставки «Свартальвхейм Бокс» и не раньше её `first_seen_at` в `devices`.\n");
        sb.append("* Покупки в веб-магазине (`purchases`, `channel = web`) — номер `VG-…`, сумма, валюта, способ, моменты создания,\n")
                .append("  завершения и возврата: по ним покупку можно найти в выписке банка покупателя.\n\n");

        sb.append("## Правила\n\n");
        sb.append("* **Подбор** — по региону сессии и режиму. Шаг ослабления окна — по ожиданию: до 15 с — 0 (рейтинг ±100, пинг\n")
                .append("  ≤ 60 мс), до 30 с — 1 (±200, ≤ 100), до 60 с — 2 (±350, ≤ 150), дольше — 3 (любые). Якорь матча — самая старая\n")
                .append("  заявка (момент, затем номер); каждая заявка матча на момент подбора — в окне своего шага относительно рейтинга\n")
                .append("  якоря. Боты — только в `casual`: якорь ждёт 4 минуты, или якорь — новичок (учётная запись создана в окне и\n")
                .append("  сыграла меньше 10 матчей) и ждёт минуту. Заявка снимается терпением игрока (`cancelled`) или через 10\n")
                .append("  минут (`timeout`). `ranked` — после 10 матчей.\n");
        sb.append("* **Рейтинг** — Glicko-2 (τ = 0,5, ε = 0,000001), у 5 × 5 — против средней команды соперника (среднее рейтинга и\n")
                .append("  RD соперников до матча, два знака); перед матчем — рост RD за полные дни без матчей в режиме (φ² + n·σ², не\n")
                .append("  больше 350), затем сброс каждого начавшегося с тех пор сезона: r' = 1500 + (r − 1500)·k, RD → max(RD, 200);\n")
                .append("  после каждой операции — два знака у рейтинга и RD, шесть у волатильности. Первый матч новичка — 1500, 350,\n")
                .append("  0,06; у игравших до окна — от их состояния на начало окна (волатильность 0,06). Калибровка — 5 матчей сезона.\n");
        sb.append("* **Кошелёк** — журнал (`ledger`): остаток после = прежний остаток валюты игрока + сумма; на 01.10.2025 остатки\n")
                .append("  нулевые. Успешная покупка — ровно одна строка `purchase`, возврат — обратная `refund`, оспаривание —\n")
                .append("  обратная `chargeback`; предмет в инвентаре — по строке журнала (витрина, набор) или даром.\n");
        sb.append("* **Компенсация инцидента** — 200 серебра каждому, у кого была сессия в регионе в окне инцидента: вход раньше\n")
                .append("  конца, выход не раньше начала (или сессия идёт на срез). В окнах работ и инцидентов матчей нет.\n");
        sb.append("* **Записи поединков** — 50 тиков в секунду; команда применяется на первом тике не раньше доставки, старше 200 мс\n")
                .append("  — истекает, повтор — `duplicate`; порядок в тике — доставка, место, номер; команды — до шага мира; выстрел —\n")
                .append("  с откатом мира к тику клиента. Пересчёт мира по командам даёт те же позиции, здоровье и контрольную сумму\n")
                .append("  (FNV-1a 64 по `tick, x1, y1, hp1, x2, y2, hp2` — int32 little-endian) на каждом тике. Полное правило — в\n")
                .append("  описании таблиц записи и в README набора.\n\n");

        sb.append("## Узоры и особенности\n\n");
        sb.append("Заложены нарочно — для задач на окна во времени, когорты, графы и аномалии; доли не публикуются:\n\n");
        sb.append("* сутки и неделя по поясу игрока, выходные, жизнь сезона, патчи по средам с окном работ, правки баланса и\n")
                .append("  новые герои, праздники и распродажи, летние каникулы, удержание новичков, рост навыка с опытом и спад после\n")
                .append("  перерыва, группы друзей и высокий пинг, малые регионы и ночь в подборе, «киты» среди платящих, инциденты\n")
                .append("  регионов и компенсации, друзья из одного города и клана;\n");
        sb.append("* статистика прицела за пределами людей — часть поймана сигналом и заблокирована волной, часть — нет;\n");
        sb.append("* блокировка, снятая по обжалованию;\n");
        sb.append("* новая учётная запись на устройстве сильного игрока и разгромы в первых матчах;\n");
        sb.append("* входы из далёких городов в пределах часа;\n");
        sb.append("* двое в разных командах ночью, победы по очереди;\n");
        sb.append("* учётные записи, играющие почти круглые сутки с одинаковыми паузами, серебро уходит подарками;\n");
        sb.append("* один ключ идемпотентности — два успешных платежа;\n");
        sb.append("* чек платформы погашен дважды;\n");
        sb.append("* платёж оспорен после траты рун;\n");
        sb.append("* новые учётные записи с отказами карт и подарками одним и тем же;\n");
        sb.append("* часы одного сервера отстают: матч «начат» раньше, чем найдены его заявки;\n");
        sb.append("* заявка `matched` без матча.\n\n");

        sb.append(io.hammerhall.data.gam.chat.ChatDocs.section(files));
        sb.append("## Поля\n").append(SchemaExport.fieldsMarkdown(schema));
        sb.append("\n## Происхождение\n\n");
        sb.append("Всё — генератор (MIT). Идентификаторы городов и стран — `wld-data-v1` (GeoNames, CC BY 4.0); пользователи,\n")
                .append("подписки и приставки «Свартальвхейма» — `mov-data-v1` (синтетика, CC0 1.0): из них взяты только ключи,\n")
                .append("город, год рождения, интервалы подписок и момент первого появления приставки. Входы и их sha256 — в\n")
                .append("`manifest.json`.\n");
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

                City and country identifiers (players.city_id, sessions.city_id, region_latency.city_id, regions.city_id,
                country codes) refer to the wld-data-v1 release: GeoNames (https://www.geonames.org/), Creative Commons
                Attribution 4.0 International (CC BY 4.0), https://creativecommons.org/licenses/by/4.0/legalcode.

                Movie user and subscription identifiers (account_links.movie_user_id, perk_claims.movie_subscription_id)
                refer to the mov-data-v1 release; its synthetic online cinema data is distributed under CC0 1.0 Universal,
                https://creativecommons.org/publicdomain/zero/1.0/legalcode.
                """;
    }
}
