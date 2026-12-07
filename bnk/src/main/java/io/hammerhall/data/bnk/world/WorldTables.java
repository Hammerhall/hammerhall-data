package io.hammerhall.data.bnk.world;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Таблицы модуля {@code world} — справочники банка. */
public final class WorldTables {
    public static final String GROUP = "world";

    private WorldTables() {
    }

    public static void define(Schema s) {
        s.group(GROUP, "Банки и справочники", true);
        s.add(Table.of("banks", GROUP, "Четырнадцать банков набора: «Драупнир» и по одному на тринадцать стран")
                .title("Банки").rows("14")
                .col("id", INT, "Банк; «Драупнир» — 1")
                .col("code", TEXT, "Короткий код банка")
                .col("name", TEXT, "Название (выдуманное — вещи и сокровища скандинавских мифов)")
                .col("country_code", TEXT, "Страна — ISO 3166-1 alpha-3, как countries.code набора «Мир»")
                .col("currency", TEXT, "Валюта счетов — ISO 4217")
                .col("card_schemes", TEXT, "Платёжные системы карт через запятую, первая — основная")
                .col("domestic_rail", TEXT, "Быстрые переводы внутри страны: sbp, faster_payments, sepa_instant, ach, upi, …")
                .pk("id").unique("code").orderBy("id"));
        s.add(Table.of("mcc", GROUP, "Коды категорий торговых точек (MCC) набора")
                .title("Категории точек").rows("70")
                .col("code", TEXT, "MCC — четыре цифры")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название по-английски")
                .col("category", TEXT, "Группа для кешбэка и отчётов: groceries, cafe, transport, …")
                .pk("code").orderBy("code"));
        s.add(Table.of("merchants", GROUP, "Торговые точки: выдуманные, по странам и городам; связанные — «Кременъ», "
                        + "«Свартальвхейм», авиакомпания PG (id 1–3), в конце — игра «Вигрид» и клубы лиги «Девять миров» "
                        + "(сайт и приложение, касса стадиона)")
                .title("Торговые точки").rows("≈ 60 тыс.")
                .col("id", BIGINT, "Точка")
                .col("name", TEXT, "Название на вывеске / в выписке")
                .col("mcc", TEXT, "Категория").ref("mcc")
                .col("country_code", TEXT, "Страна — ISO 3166-1 alpha-3")
                .col("city_id", BIGINT, "Город «Мира» (cities.id wld-data-v1); у онлайн-точек — пусто").nullable()
                .col("is_online", BOOL, "Онлайн-точка")
                .col("bank_id", INT, "Банк — у банкоматов (MCC 6011)").nullable().ref("banks")
                .pk("id").index("mcc").orderBy("id"));
        s.add(Table.of("organizations", GROUP, "Организации-контрагенты: работодатели и плательщики поступлений; "
                        + "бизнес-счетов в наборе нет")
                .title("Организации").rows("≈ 20 тыс.")
                .col("id", BIGINT, "Организация")
                .col("name", TEXT, "Название")
                .col("country_code", TEXT, "Страна — ISO 3166-1 alpha-3")
                .col("city_id", BIGINT, "Город «Мира»").nullable()
                .col("industry", TEXT, "Отрасль").values("construction", "logistics", "technology", "manufacturing", "trade",
                        "healthcare", "food", "energy", "transport", "media", "software", "engineering", "consulting",
                        "agriculture", "services")
                .pk("id").orderBy("id"));
        s.add(Table.of("fx_rates", GROUP, "Курс валют набора к рублю по дням — синтетический, не курс Банка России")
                .title("Курсы валют").rows("≈ 7,6 тыс.")
                .col("day", DATE, "День")
                .col("currency", TEXT, "Валюта — ISO 4217")
                .col("rub_per_unit", DECIMAL, "Рублей за единицу валюты").scale(18, 6)
                .pk("day", "currency").orderBy("day", "currency"));
        s.add(Table.of("key_rates", GROUP, "Ключевая ставка Банка России: решения совета директоров (после октября "
                        + "2026 — прогноз генератора)")
                .title("Ключевая ставка").rows("12")
                .col("valid_from", DATE, "С какого дня действует — со следующего рабочего дня после решения")
                .col("decided_on", DATE, "День решения")
                .col("rate", DECIMAL, "Ставка, % годовых").scale(6, 2)
                .col("is_forecast", BOOL, "Прогноз генератора, а не решение Банка России")
                .pk("valid_from").orderBy("valid_from"));
    }
}
