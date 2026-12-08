package io.hammerhall.data.wld;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.wld.build.Rules;
import io.hammerhall.data.wld.build.World;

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
 * Схема {@code wld-data-v1} — единственное описание таблиц набора «Мир»: страны, города, языки стран, соседство и ряды
 * по годам (пять таблиц v1) и справочник (НСИ) — языки, реквизиты и коды стран, валюты, регионы, федеральные округа,
 * часовые пояса и их переходы, праздники, производственный календарь России. Значения — из открытых источников двух
 * снимков ({@code wld-source-*}) и официальных документов; что откуда и по какому правилу — в README набора и SOURCE.md
 * выпуска.
 *
 * <p>{@code verbatimSource()} — у полей, чьё содержание взято из источника без изменений: коды, названия стран, городов,
 * регионов и языков, часовые пояса (настоящие названия мест могут содержать любые сочетания букв — это не наши
 * слова). Без пометки — поля, которые сборка вычисляет или переводит в свои слова: часть света, числа, флаги.
 *
 * <p>У стран и городов связь в обе стороны: {@code countries.capital → cities}, {@code cities.country_code →
 * countries}. Ключи DDL ставятся после загрузки ({@code schema-constraints.sql}), ссылки проверяет ядро, когда обе
 * таблицы записаны.
 */
public final class WldSchema {
    private WldSchema() {
    }

    public static final String VERSION = "wld-data-v1";
    /** Порядок таблиц — порядок файлов в манифесте выпуска: пять таблиц v1, затем справочник. */
    public static final List<String> TABLES = List.of("countries", "cities", "country_languages", "country_borders",
            "country_years", "languages", "country_details", "country_codes", "currencies", "country_currencies",
            "subdivisions", "federal_districts", "timezones", "timezone_transitions", "holidays", "work_calendar");
    /** Таблицы v1 — их содержимое не меняется (те же строки и sha256_tsv во всех профилях). */
    public static final List<String> V1_TABLES = TABLES.subList(0, 5);

    static final String GN = "GeoNames";
    static final String WB = "World Bank";
    static final String WB_GN = "World Bank, иначе GeoNames";
    static final String CLDR = "Unicode CLDR";
    static final String WD = "Wikidata";
    static final String CLDR_WD = "Unicode CLDR, иначе Wikidata";
    static final String CLDR_WD_ISO = "Unicode CLDR, иначе Wikidata, иначе ISO 639-3";
    static final String ISO_639 = "ISO 639-3 (iso-codes)";
    static final String ISO_3166_3 = "ISO 3166-3 (iso-codes)";
    static final String TZ = "IANA tz";
    static final String HOL = "holidays; Россия — ТК РФ и постановления";
    static final String RU = "ТК РФ, постановления Правительства РФ";
    static final String RU_DOCS = "Конституция РФ, указ о федеральных округах";

    public static Schema build() {
        Schema s = new Schema("wld", VERSION)
                .group("world", "Мир: страны, города, языки, соседство, ряды по годам")
                .group("countries", "Страны и деньги: реквизиты, коды, валюты, регионы, федеральные округа")
                .group("time", "Время: часовые пояса и переходы, праздники, производственный календарь");

        s.add(Table.of("countries", "world", "Страны и территории: коды ISO, названия, часть света, регион ООН, площадь, "
                        + "население, продолжительность жизни, ВНП, столица").title("Страны").rows("≈ 245")
                .col("code", TEXT, "Код ISO 3166-1 alpha-3").source(GN).verbatimSource()
                .col("code2", TEXT, "Код ISO 3166-1 alpha-2").source(GN).verbatimSource()
                .col("name", TEXT, "Название по-английски").source(CLDR).verbatimSource()
                .col("name_ru", TEXT, "Название по-русски").nullable().source(CLDR).verbatimSource()
                .col("local_name", TEXT, "Название на главном официальном языке страны").nullable().source(CLDR).verbatimSource()
                .col("continent", TEXT, "Часть света").values(Rules.CONTINENTS.values().toArray(String[]::new)).source(GN)
                .col("region", TEXT, "Подрегион ООН (M49) по-английски").nullable().source(CLDR).verbatimSource()
                .col("region_ru", TEXT, "Подрегион ООН (M49) по-русски").nullable().source(CLDR).verbatimSource()
                .col("surface_area", DECIMAL, "Площадь, км², последний год с данными").scale(16, World.AREA_SCALE).nullable().source(WB_GN)
                .col("population", BIGINT, "Население, последний год с данными").nullable().source(WB_GN)
                .col("life_expectancy", DECIMAL, "Ожидаемая продолжительность жизни при рождении, лет, последний год с данными")
                .scale(6, 3).nullable().source(WB)
                .col("gnp", DECIMAL, "ВНП (GNI), млн долларов США в текущих ценах, последний год с данными").scale(16, 2).nullable().source(WB)
                .col("gnp_old", DECIMAL, "ВНП (GNI) за год до последнего, млн долларов США").scale(16, 2).nullable().source(WB)
                .col("capital", INT, "Столица").ref("cities").nullable().source(GN)
                .pk("code")
                .unique("code2"));

        s.add(Table.of("cities", "world", "Города: населённые пункты GeoNames от порога населения профиля и все столицы")
                .title("Города").rows("≈ 150 тыс.")
                .col("id", INT, "Город — geonameid GeoNames").source(GN)
                .col("name", TEXT, "Название (GeoNames, латиница)").source(GN).verbatimSource()
                .col("name_ru", TEXT, "Название по-русски").nullable().source(WD).verbatimSource()
                .col("country_code", TEXT, "Страна").ref("countries").source(GN).verbatimSource()
                .col("district", TEXT, "Регион первого уровня (GeoNames admin1)").nullable().source(GN).verbatimSource()
                .col("population", INT, "Население").source(GN)
                .col("latitude", DECIMAL, "Широта, градусы (WGS 84), как в источнике").scale(10, World.COORD_SCALE).source(GN)
                .col("longitude", DECIMAL, "Долгота, градусы (WGS 84), как в источнике").scale(10, World.COORD_SCALE).source(GN)
                .col("timezone", TEXT, "Часовой пояс (IANA)").ref("timezones").nullable().source(GN).verbatimSource()
                .pk("id")
                .fk(List.of("country_code", "district"), "subdivisions")
                .check("latitude", "latitude BETWEEN -90 AND 90")
                .check("longitude", "longitude BETWEEN -180 AND 180"));

        s.add(Table.of("country_languages", "world", "Языки стран: доля населения и официальный статус (CLDR); языки без "
                        + "английского названия не берутся")
                .title("Языки стран").rows("≈ 1,4 тыс.")
                .col("country_code", TEXT, "Страна").ref("countries").source(GN).verbatimSource()
                .col("language_code", TEXT, "Код языка CLDR (ISO 639; с письменностью — через дефис: zh-Hant)").ref("languages")
                .source(CLDR).verbatimSource()
                .col("language", TEXT, "Язык по-английски").source(CLDR_WD).verbatimSource()
                .col("language_ru", TEXT, "Язык по-русски").nullable().source(CLDR_WD).verbatimSource()
                .col("official", BOOL, "Официальный: статус CLDR official или de_facto_official").source(CLDR)
                .col("percentage", DECIMAL, "Доля населения страны, %").scale(8, World.PERCENT_SCALE).source(CLDR)
                .pk("country_code", "language_code"));

        s.add(Table.of("country_borders", "world", "Соседство стран: пара в обе стороны (GeoNames)").title("Соседство стран")
                .rows("≈ 640")
                .col("country_code", TEXT, "Страна").ref("countries").source(GN).verbatimSource()
                .col("neighbour_code", TEXT, "Соседняя страна").ref("countries").source(GN).verbatimSource()
                .pk("country_code", "neighbour_code")
                .check("not_self", "country_code <> neighbour_code"));

        s.add(Table.of("country_years", "world", "Страны по годам: население, ВНП, ВВП, продолжительность жизни (World Bank)")
                .title("Страны по годам").rows("≈ 14 тыс.")
                .col("country_code", TEXT, "Страна").ref("countries").source(WB).verbatimSource()
                .col("year", SMALLINT, "Год").source(WB)
                .col("population", BIGINT, "Население").nullable().source(WB)
                .col("gnp", DECIMAL, "ВНП (GNI), млн долларов США в текущих ценах").scale(16, 2).nullable().source(WB)
                .col("gdp", DECIMAL, "ВВП (GDP), млн долларов США в текущих ценах").scale(16, 2).nullable().source(WB)
                .col("life_expectancy", DECIMAL, "Ожидаемая продолжительность жизни при рождении, лет").scale(6, 3).nullable().source(WB)
                .pk("country_code", "year")
                .check("any_value", "population IS NOT NULL OR gnp IS NOT NULL OR gdp IS NOT NULL OR life_expectancy IS NOT NULL"));

        reference(s);
        return s;
    }

    /** Справочник (НСИ): одиннадцать таблиц, одни во всех профилях. */
    static void reference(Schema s) {
        String[] days = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
        s.add(Table.of("languages", "world", "Языки: весь ISO 639-3 (код — ISO 639-1, иначе 639-3) с выведенными кодами и коды "
                        + "языков стран с письменностью").title("Языки").rows("≈ 8,3 тыс.")
                .col("code", TEXT, "Код языка: ISO 639-1, иначе ISO 639-3; с письменностью — через дефис (zh-Hant)").source(ISO_639).verbatimSource()
                .col("base_code", TEXT, "Код языка без письменности").ref("languages").source(ISO_639).verbatimSource()
                .col("script", TEXT, "Письменность (ISO 15924)").nullable().source(CLDR).verbatimSource()
                .col("iso639_1", TEXT, "Код ISO 639-1").nullable().source(ISO_639).verbatimSource()
                .col("iso639_2b", TEXT, "Код ISO 639-2/B, если отличается от ISO 639-3").nullable().source(ISO_639).verbatimSource()
                .col("iso639_3", TEXT, "Код ISO 639-3").nullable().source(ISO_639).verbatimSource()
                .col("scope", TEXT, "Охват ISO 639-3: отдельный язык, макроязык, специальный код").nullable()
                .values("individual", "macrolanguage", "special").source(ISO_639)
                .col("type", TEXT, "Тип ISO 639-3: живой, вымерший, древний, исторический, искусственный, специальный").nullable()
                .values("living", "extinct", "ancient", "historical", "constructed", "special").source(ISO_639)
                .col("retired", BOOL, "Код выведен из ISO 639-3: нет в действующей таблице, известен по Wikidata").source(WD)
                .col("name", TEXT, "Название по-английски").source(CLDR_WD_ISO).verbatimSource()
                .col("name_ru", TEXT, "Название по-русски").nullable().source(CLDR_WD_ISO).verbatimSource()
                .pk("code"));

        s.add(Table.of("country_details", "countries", "Реквизиты стран: числовой код, основная валюта, телефонный код, домен, "
                        + "формат индекса, неделя, система мер, формат бумаги, флаг").title("Реквизиты стран").rows("244")
                .col("country_code", TEXT, "Страна").ref("countries").source(GN).verbatimSource()
                .col("numeric_code", TEXT, "Числовой код ISO 3166-1 (три цифры)").nullable().source(GN).verbatimSource()
                .col("currency_code", TEXT, "Основная валюта: первая действующая в списке CLDR").ref("currencies").nullable().source(CLDR)
                .verbatimSource()
                .col("phone_code", TEXT, "Телефонный код страны").nullable().source(GN).verbatimSource()
                .col("tld", TEXT, "Домен верхнего уровня").nullable().source(GN).verbatimSource()
                .col("postal_code_format", TEXT, "Формат почтового индекса: # — цифра, @ — буква").nullable().source(GN).verbatimSource()
                .col("first_day", TEXT, "Первый день недели").values(days).source(CLDR)
                .col("weekend_start", TEXT, "Первый день выходных").values(days).source(CLDR)
                .col("weekend_end", TEXT, "Последний день выходных").values(days).source(CLDR)
                .col("measurement_system", TEXT, "Система мер").values("metric", "UK", "US").source(CLDR)
                .col("paper_size", TEXT, "Формат бумаги").values("A4", "US-Letter").source(CLDR)
                .col("flag", TEXT, "Флаг — эмодзи из кода alpha-2").source(GN)
                .pk("country_code"));

        s.add(Table.of("country_codes", "countries", "Коды стран ISO 3166: нынешние (страны набора) и бывшие (ISO 3166-3)")
                .title("Коды стран").rows("≈ 275")
                .col("code", TEXT, "Код ISO 3166-1 alpha-3").source(ISO_3166_3).verbatimSource()
                .col("code2", TEXT, "Код alpha-2 (у бывших стран может совпадать с нынешним)").nullable().source(ISO_3166_3).verbatimSource()
                .col("code4", TEXT, "Код ISO 3166-3 (четыре буквы) — у бывших").nullable().source(ISO_3166_3).verbatimSource()
                .col("numeric_code", TEXT, "Числовой код").nullable().source(ISO_3166_3).verbatimSource()
                .col("kind", TEXT, "Нынешняя страна набора или бывшая").values("current", "former").source(ISO_3166_3)
                .col("name", TEXT, "Название по-английски").source(ISO_3166_3).verbatimSource()
                .col("name_ru", TEXT, "Название по-русски").nullable().source(ISO_3166_3).verbatimSource()
                .col("withdrawn", SMALLINT, "Год исключения из ISO 3166-1 — у бывших").nullable().source(ISO_3166_3)
                .pk("code"));

        s.add(Table.of("currencies", "countries", "Валюты: все валюты стран набора за всю историю CLDR")
                .title("Валюты").rows("≈ 285")
                .col("code", TEXT, "Код ISO 4217").source(CLDR).verbatimSource()
                .col("numeric_code", TEXT, "Числовой код ISO 4217").nullable().source(CLDR).verbatimSource()
                .col("name", TEXT, "Название по-английски").source(CLDR).verbatimSource()
                .col("name_ru", TEXT, "Название по-русски").nullable().source(CLDR).verbatimSource()
                .col("symbol", TEXT, "Символ (CLDR en)").nullable().source(CLDR).verbatimSource()
                .col("symbol_narrow", TEXT, "Короткий символ (CLDR en)").nullable().source(CLDR).verbatimSource()
                .col("minor_units", SMALLINT, "Знаков после запятой").source(CLDR)
                .col("cash_minor_units", SMALLINT, "Знаков после запятой в наличных").source(CLDR)
                .pk("code")
                // без BETWEEN: «x BETWEEN … AND y BETWEEN …» после pg_dump и pg_restore Postgres печатает иначе
                .check("minor_units", "minor_units >= 0 AND minor_units <= 4 "
                        + "AND cash_minor_units >= 0 AND cash_minor_units <= 4"));

        s.add(Table.of("country_currencies", "countries", "Валюты стран: периоды хождения по порядку CLDR (первая — предпочтительная)")
                .title("Валюты стран").rows("≈ 480")
                .col("country_code", TEXT, "Страна").ref("countries").source(CLDR).verbatimSource()
                .col("position", SMALLINT, "Место в списке CLDR (1 — первая)").source(CLDR)
                .col("currency_code", TEXT, "Валюта").ref("currencies").source(CLDR).verbatimSource()
                .col("valid_from", DATE, "С какого дня").nullable().source(CLDR)
                .col("valid_to", DATE, "По какой день; пусто — в ходу").nullable().source(CLDR)
                .col("tender", BOOL, "Законное средство платежа").source(CLDR)
                .col("is_primary", BOOL, "Основная валюта страны").source(CLDR)
                .pk("country_code", "position")
                .check("period", "valid_to IS NULL OR valid_from IS NULL OR valid_from <= valid_to"));

        s.add(Table.of("subdivisions", "countries", "Регионы первого уровня (GeoNames admin1); у России — код ISO 3166-2, "
                        + "название по-русски и федеральный округ").title("Регионы").rows("≈ 3,8 тыс.")
                .col("country_code", TEXT, "Страна").ref("countries").source(GN).verbatimSource()
                .col("name", TEXT, "Название (как cities.district)").source(GN).verbatimSource()
                .col("code", TEXT, "Код региона GeoNames: CC.ADM1").source(GN).verbatimSource()
                .col("name_ascii", TEXT, "Название латиницей ASCII").nullable().source(GN).verbatimSource()
                .col("geonameid", INT, "Регион — geonameid GeoNames").source(GN)
                .col("name_ru", TEXT, "Название по-русски (Россия)").nullable().source(RU_DOCS).verbatimSource()
                .col("iso_code", TEXT, "Код ISO 3166-2 (Россия)").nullable().source(CLDR).verbatimSource()
                .col("federal_district", TEXT, "Федеральный округ (Россия)").ref("federal_districts").nullable().source(RU_DOCS)
                .pk("country_code", "name")
                .unique("code"));

        s.add(Table.of("federal_districts", "countries", "Федеральные округа России").title("Федеральные округа").rows("8")
                .col("code", TEXT, "Код округа").source(RU_DOCS)
                .col("name", TEXT, "Название по-английски").source(RU_DOCS).verbatimSource()
                .col("name_ru", TEXT, "Название по-русски").source(RU_DOCS).verbatimSource()
                .pk("code"));

        s.add(Table.of("timezones", "time", "Часовые пояса IANA стран набора и их старые имена").title("Часовые пояса").rows("≈ 540")
                .col("id", TEXT, "Пояс IANA").source(TZ).verbatimSource()
                .col("country_code", TEXT, "Страна (zone.tab; у старого имени — страна канонического пояса)").ref("countries").nullable()
                .source(TZ).verbatimSource()
                .col("canonical", TEXT, "Канонический пояс: сам пояс или куда ведёт старое имя").ref("timezones").source(TZ).verbatimSource()
                .col("offset_jan", INT, "Смещение от UTC 1 января года снимка, минуты").source(TZ)
                .col("offset_jul", INT, "Смещение от UTC 1 июля года снимка, минуты").source(TZ)
                .col("standard_offset", INT, "Смещение без летнего времени (меньшее из двух), минуты").source(TZ)
                .col("windows_zone", TEXT, "Пояс Windows").nullable().source(CLDR).verbatimSource()
                .pk("id")
                .check("offsets", "offset_jan >= -720 AND offset_jan <= 840 AND offset_jul >= -720 AND offset_jul <= 840 "
                        + "AND offset_jan % 15 = 0 AND offset_jul % 15 = 0"));

        s.add(Table.of("timezone_transitions", "time", "Переходы канонических поясов 2025–2030 (летнее время, смена смещения)")
                .title("Переходы поясов").rows("≈ 1 тыс.")
                .col("zone", TEXT, "Пояс").ref("timezones").source(TZ).verbatimSource()
                .col("at", MOMENT, "Момент перехода").source(TZ)
                .col("offset_before", INT, "Смещение до перехода, минуты").source(TZ)
                .col("offset_after", INT, "Смещение после перехода, минуты").source(TZ)
                .col("dst", BOOL, "После перехода — летнее время").source(TZ)
                .col("abbreviation", TEXT, "Обозначение после перехода; цифровое (+03) — пусто").nullable().source(TZ).verbatimSource()
                .pk("zone", "at"));

        s.add(Table.of("holidays", "time", "Праздники стран 2025–2030: общенациональные (пакет holidays), у России — по ТК РФ "
                        + "и постановлениям").title("Праздники").rows("≈ 20 тыс.")
                .col("country_code", TEXT, "Страна").ref("countries").source(HOL).verbatimSource()
                .col("date", DATE, "Дата").source(HOL)
                .col("name", TEXT, "Название по-английски").source(HOL).verbatimSource()
                .col("name_local", TEXT, "Название на языке страны").source(HOL).verbatimSource()
                .col("name_ru", TEXT, "Название по-русски").nullable().source(HOL).verbatimSource()
                .col("observed", BOOL, "Перенесённый выходной за праздник в выходной").source(HOL)
                .col("estimated", BOOL, "Дата оценочная (лунный календарь)").source(HOL)
                .col("source", TEXT, "Откуда строка: правила ТК РФ и постановлений или пакет holidays").values("rules", "holidays")
                .source(HOL)
                .pk("country_code", "date", "name"));

        s.add(Table.of("work_calendar", "time", "Производственный календарь России 2025–2030 по дням (пятидневка): 2025–2027 — по "
                        + "постановлениям, 2028–2030 — прогноз по ТК РФ").title("Производственный календарь").rows("2 191")
                .col("country_code", TEXT, "Страна").ref("countries").source(RU).verbatimSource()
                .col("date", DATE, "Дата").source(RU)
                .col("kind", TEXT, "День: рабочий, выходной, праздник, перенесённый выходной, рабочий выходной")
                .values("working", "weekend", "holiday", "day_off", "working_weekend").source(RU)
                .col("shortened", BOOL, "Сокращённый на час предпраздничный день (ТК РФ, ст. 95)").source(RU)
                .col("hours", SMALLINT, "Часов при 40-часовой неделе").source(RU)
                .col("basis", TEXT, "Основание: статья ТК РФ или постановление").nullable().source(RU)
                .col("official", BOOL, "По постановлению (иначе — прогноз по ТК РФ)").source(RU)
                .pk("country_code", "date")
                .check("hours", "hours IN (0, 7, 8)"));
    }
}
