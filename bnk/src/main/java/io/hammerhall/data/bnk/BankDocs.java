package io.hammerhall.data.bnk;

import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaDot;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.schema.Table;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** SOURCE.md и LICENSE выпуска {@code bnk-data-v1}. */
final class BankDocs implements Release.Docs {

    @Override
    @SuppressWarnings("unchecked")
    public String sourceMd(Schema schema, Map<String, Object> m) {
        Map<String, Object> period = (Map<String, Object>) m.get("period");
        List<Map<String, Object>> files = (List<Map<String, Object>>) m.get("files");
        StringBuilder sb = new StringBuilder();
        sb.append("# Банки «Драупнир» и тринадцать иностранных — набор данных `").append(m.get("version")).append("`\n\n");
        sb.append("Синтетические данные четырнадцати банков: «Драупнир» (Россия, рубли) и по одному банку в США, Великобритании,\n")
                .append("Германии, Франции, Италии, Испании, Бразилии, Китае, Индии, Японии, Южной Корее, Турции и ОАЭ — в валюте\n")
                .append("своей страны. Клиенты-люди, счета, карты, операции по картам, переводы и проводки; кредитные карты и\n")
                .append("потребкредиты, вклады, юани, кешбэк; входы в приложение и учебный антифрод. Всё сгенерировано генератором\n")
                .append("`bnk-gen` (MIT): банки, их названия, торговые точки, организации и люди **выдуманы**, совпадения с\n")
                .append("настоящими случайны. Номера карт и счетов — только маской, телефонов нет, кодов настоящих банков нет.\n\n");
        sb.append("Период — **").append(period.get("from")).append(" … ").append(period.get("to"))
                .append("**; «сейчас» выгрузки — **").append(String.valueOf(period.get("now")), 0, 10)
                .append("**: операций, переводов и проводок после него нет; в графиках платежей по кредитам будущие строки —\n")
                .append("без оплаты.\n\n");
        sb.append("Профиль — `").append(m.get("profile")).append("` (доля клиентов ").append(m.get("scale"))
                .append(" от `full`), seed — `").append(m.get("seed")).append("`, генератор — `").append(m.get("generator"))
                .append("`. Тот же seed и версия генератора дают то же содержимое (sha256 разжатых TSV — в манифесте).\n")
                .append("Справочники (банки, MCC, точки, организации, курсы, ключевая ставка) одинаковы во всех профилях; клиенты\n")
                .append("выбраны по хешу — в `small` и `medium` их меньше, а входы у всех профилей — полные выпуски соседних наборов.\n\n");

        sb.append("## Формат\n\nTSV, UTF-8, разделитель — табуляция, первая строка — заголовок, NULL — пустое поле, gzip без\n")
                .append("отметки времени. Моменты — секунды Unix (UTC), даты — `YYYY-MM-DD`, деньги — десятичная строка с двумя\n")
                .append("знаками в валюте строки (у иен и вон — всегда `.00`), логические — `t` / `f`. Схема — `schema-tables.sql`\n")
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
        sb.append("Набор связан с соседними выпусками этого репозитория **по деловым ключам**, явной таблицы «кто есть кто»\n")
                .append("нет — сопоставление людей и платежей — задача:\n\n");
        sb.append("* **«Кременъ»** (`sto-data-v1`): часть клиентов магазина — клиенты «Драупнира» (имя, пол, год рождения,\n")
                .append("  город — те же; у банка ещё отчество и дата рождения). Их платежи картой — операции в точке «Кременъ»,\n")
                .append("  по СБП — переводы C2B; `reference` — номер заказа, сумма и момент — как в магазине; неудачная оплата —\n")
                .append("  отклонённая операция; возврат денег — возврат на карту или зачисление от точки.\n");
        sb.append("* **«Свартальвхейм»** (`mov-data-v1`): часть зрителей кинотеатра — клиенты «Драупнира»; оплаты подписок и\n")
                .append("  проката — операции в точке кинотеатра (`reference` — id платежа). Зритель, активировавший код, купленный\n")
                .append("  им же в «Кременъ», — один клиент банка.\n");
        sb.append("* **Игра «Вигрид»** (`gam-data-v1`): учётная запись игры, привязанная к зрителю «Свартальвхейма»\n")
                .append("  (`account_links`), — тот же человек; если зритель — клиент «Драупнира», его покупки в веб-магазине игры\n")
                .append("  в рублях картой — операции в точке «Вигрид» (MCC 5816), по СБП — переводы C2B; `reference` — номер\n")
                .append("  покупки `VG-…`, сумма — `amount`, момент — `completed_at`; отказ картой — отклонённая операция; возврат\n")
                .append("  и оспаривание — возврат в момент `refunded_at`. Покупки на платформах и электронным кошельком, а также\n")
                .append("  оплаты до 16 лет клиента (картой родителей) в банк не идут.\n");
        sb.append("* **Лига «Девять миров»** (`spt-data-v1`): клиент «Кременъ» из города клуба — болельщик лиги по общему\n")
                .append("  правилу двух наборов (хеш номера клиента); если он клиент «Драупнира» и среди болельщиков он один\n")
                .append("  (имя, пол, год рождения, фамилия с учётом швов, любимый клуб — клуб его города), его заказы билетов и\n")
                .append("  абонементов картой — операции в точке клуба (MCC 7941: сайт и приложение или касса стадиона), по СБП —\n")
                .append("  переводы C2B; `reference` — номер заказа, сумма — билеты и сервисный сбор, момент — `ordered_at`;\n")
                .append("  отказ картой — отклонённая операция; возврат — без сбора, в момент `refunded_at`. Тёзки, которых не\n")
                .append("  различить, оплата наличными в кассе и оплаты до 16 лет клиента в банк не идут.\n");
        sb.append("* **Авиаперевозки** (`air-data-v1`): бронь платит её первый пассажир (`bookings.first_passenger_name`,\n")
                .append("  `first_passenger_country_code`) — если он клиент банка своей страны, в банке есть операция в точке\n")
                .append("  авиакомпании: `reference` — номер брони, сумма — `total_amount` (у иностранных — в валюте счёта по курсу\n")
                .append("  дня, рубли — в `original_amount`).\n");
        sb.append("* **«Мир»** (`wld-data-v1`): города клиентов, точек и организаций — `cities.id`; страны — ISO 3166-1 alpha-3,\n")
                .append("  как `countries.code`.\n\n");
        sb.append("Швы сопоставления заложены малой долей: «ё» и «е», опечатка в фамилии, переезд в другой город.\n\n");

        sb.append("## Деньги\n\n");
        sb.append("* Каждое движение денег по счёту — проводка (`account_entries`) с остатком после неё; остаток = нарастающая\n")
                .append("  сумма проводок счёта (по `id`); дебетовые счета не уходят в минус.\n");
        sb.append("* СБП «Драупнира»: людям — бесплатно до 100 тыс. ₽ в месяц (по московскому времени), сверх — 0,5 %, не\n")
                .append("  больше 1 500 ₽ за перевод (`transfers.fee`). За рубеж «Драупнир» переводит только с банками Китая, Индии,\n")
                .append("  Турции и ОАЭ.\n");
        sb.append("* Ключевая ставка (`key_rates`) — решения Банка России до ноября 2026 года; дальше — прогноз генератора\n")
                .append("  (`is_forecast`). Курсы валют (`fx_rates`) — **синтетические**, не курс Банка России.\n\n");

        sb.append("## Узоры и особенности\n\n");
        sb.append("Заложены нарочно — для задач на окна во времени, аномалии, сопоставление; доли не публикуются:\n\n");
        sb.append("* проверка украденной карты серией мелких отклонённых операций;\n");
        sb.append("* двойное списание с последующей отменой;\n");
        sb.append("* поздний возврат денег;\n");
        sb.append("* операция в «Кременъ» с номером заказа, которого в магазине нет (опечатка в номере);\n");
        sb.append("* учебный антифрод по мотивам 161-ФЗ: отказ получателю из базы Банка России, приостановка на два дня\n")
                .append("  перевода новому получателю вскоре после крупного самоперевода по СБП, «дропперы» — много входящих от\n")
                .append("  незнакомых и сразу дальше, крупный перевод вне привычек (`fraud_checks`).\n\n");

        sb.append(io.hammerhall.data.bnk.changes.ChangesDocs.section(files));

        sb.append("## Поля\n").append(SchemaExport.fieldsMarkdown(schema));
        sb.append("\n## Происхождение\n\n");
        sb.append("Всё — генератор; имена части клиентов и их города — из соседних выпусков (входы и их sha256 — в\n")
                .append("`manifest.json`): «Кременъ» и «Свартальвхейм» (MIT), имена первых пассажиров броней — из `air-data-v1`\n")
                .append("(MIT © 2025 Postgres Professional), идентификаторы городов — `wld-data-v1` (GeoNames, CC BY 4.0); номера\n")
                .append("покупок, суммы и моменты оплат игры — из `gam-data-v1` (MIT), номера заказов билетов, их суммы и моменты,\n")
                .append("названия клубов — из `spt-data-v1` (MIT).\n");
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

                Names of some clients are taken from first passengers of bookings in the air-data-v1 release, which is
                distributed under the MIT License, Copyright (c) 2025 Postgres Professional. City identifiers refer to
                cities.tsv.gz of the wld-data-v1 release (GeoNames, CC BY 4.0).
                """;
    }
}
