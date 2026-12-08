package io.hammerhall.data.wld;

import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaDot;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.wld.build.Rules;
import io.hammerhall.data.wld.source.NsiData;
import io.hammerhall.data.wld.source.NsiSource;
import io.hammerhall.data.wld.source.SnapshotSource;
import io.hammerhall.data.wld.source.SourceData;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * SOURCE.md и LICENSE выпуска: источники, их лицензии и указание авторства, снимки (имя, время, sha256), что сделано
 * с данными, профиль, файлы, схема и поля. LICENSE — лицензии всех источников; тексты лицензий Unicode, пакета holidays
 * и iso-codes — из снимков как есть.
 */
public final class WldDocs implements Release.Docs {
    private final SnapshotSource source;
    private final NsiSource nsi;

    public WldDocs(SnapshotSource source, NsiSource nsi) {
        this.source = source;
        this.nsi = nsi;
    }

    static final String GEONAMES = "https://www.geonames.org/";
    static final String WORLD_BANK = "https://data.worldbank.org/";
    static final String WORLD_BANK_TERMS = "https://www.worldbank.org/en/about/legal/terms-of-use-for-datasets";
    static final String CLDR = "https://cldr.unicode.org/";
    static final String WIKIDATA = "https://www.wikidata.org/";
    static final String CC_BY = "https://creativecommons.org/licenses/by/4.0/";
    static final String CC0 = "https://creativecommons.org/publicdomain/zero/1.0/";
    static final String IANA_TZ = "https://www.iana.org/time-zones";
    static final String HOLIDAYS = "https://github.com/vacanza/holidays";
    static final String ISO_CODES = "https://salsa.debian.org/iso-codes-team/iso-codes";
    static final String LGPL = "https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html";

    private static String sp(long x) {
        return String.format(Locale.ROOT, "%,d", x).replace(',', ' ');
    }

    private static String mb(long bytes) {
        return new BigDecimal(bytes / 1e6).setScale(1, RoundingMode.HALF_EVEN).toPlainString().replace('.', ',');
    }

    @Override
    @SuppressWarnings("unchecked")
    public String sourceMd(Schema schema, Map<String, Object> m) {
        List<Map<String, Object>> inputs = (List<Map<String, Object>>) m.get("inputs");
        Map<String, Object> in = inputs.getFirst();
        Map<String, Object> in2 = inputs.size() > 1 ? inputs.get(1) : null;
        Map<String, Object> versions = in2 == null ? Map.of() : (Map<String, Object>) in2.get("versions");
        Map<String, Object> cities = (Map<String, Object>) m.get("cities");
        long min = ((Number) cities.get("min_population")).longValue();
        Map<String, Map<String, Object>> files = new LinkedHashMap<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) m.get("files")) files.put((String) f.get("table"), f);

        StringBuilder sb = new StringBuilder();
        sb.append("# Мир — набор данных `").append(m.get("version")).append("`\n\n");
        sb.append("Справочник стран и городов мира для кузен Hammerhall — из открытых источников: страны и территории,\n")
                .append("города с координатами, языки стран, соседство и ряды по годам — и общая НСИ всех наборов: языки, реквизиты\n")
                .append("и коды стран, валюты, регионы, федеральные округа России, часовые пояса и их переходы, праздники стран,\n")
                .append("производственный календарь России. Названия и числа — настоящие, как в источниках на дату снимка.\n\n");
        sb.append("Снимки источников (выпуски этого репозитория): пять таблиц стран и городов — `").append(in.get("release"))
                .append("` (файл `").append(in.get("name")).append("`, снят ").append(in.get("fetched_at")).append(", sha256 `")
                .append(in.get("sha256")).append("`)");
        if (in2 != null) {
            sb.append(";\nсправочник — `").append(in2.get("release")).append("` (файл `").append(in2.get("name"))
                    .append("`, закреплённые версии пакетов, sha256 `").append(in2.get("sha256")).append("`)");
        }
        sb.append(".\n\n");

        sb.append("""
                ## Источники и лицензии

                | источник | что взято | лицензия |
                |---|---|---|
                """);
        sb.append("| GeoNames — ").append(GEONAMES).append(" | страны (`countryInfo.txt`: коды ISO, столица, площадь, ")
                .append("население, соседи), города (`cities500`: название, регион, население, координаты, пояс), регионы ")
                .append("первого уровня (`admin1CodesASCII.txt`) | CC BY 4.0 — ").append(CC_BY).append(" |\n");
        sb.append("| World Bank Open Data — ").append(WORLD_BANK).append(" | население, ВНП (GNI), ВВП, ")
                .append("продолжительность жизни, площадь — по годам | CC BY 4.0 — ").append(CC_BY).append(" (условия — ")
                .append(WORLD_BANK_TERMS).append(") |\n");
        sb.append("| Unicode CLDR ").append(cldrVersion()).append(" — ").append(CLDR).append(" | названия стран, ")
                .append("регионов ООН и языков (по-английски, по-русски, на языке страны), языки стран с долей и статусом, ")
                .append("подрегионы ООН (M49) | Unicode License v3 — текст в `LICENSE` |\n");
        sb.append("| Wikidata — ").append(WIKIDATA).append(" | русские названия городов, названия языков, которых нет в CLDR | CC0 1.0 — ")
                .append(CC0).append(" |\n");
        sb.append("| Unicode CLDR ").append(versions.getOrDefault("cldr", "")).append(" (справочник) | валюты стран с периодами, ")
                .append("знаки после запятой, названия и символы валют, числовые коды валют, первый день недели и выходные, система ")
                .append("мер, формат бумаги, пояса Windows, коды регионов ISO 3166-2 | Unicode License v3 — текст в `LICENSE` |\n");
        sb.append("| IANA Time Zone Database ").append(versions.getOrDefault("tz", "")).append(" — ").append(IANA_TZ)
                .append(" (пакет PyPI tzdata ").append(versions.getOrDefault("tzdata", "")).append(") | часовые пояса стран, старые ")
                .append("имена, смещения, переходы | общественное достояние (public domain) |\n");
        sb.append("| holidays ").append(versions.getOrDefault("holidays", "")).append(" — ").append(HOLIDAYS)
                .append(" | праздники стран, кроме России: даты, названия, перенос, оценочная дата | MIT — текст в `LICENSE` |\n");
        sb.append("| iso-codes — ").append(ISO_CODES).append(" (пакет PyPI pycountry ").append(versions.getOrDefault("pycountry", ""))
                .append(") | коды и названия языков ISO 639-3, бывшие страны ISO 3166-3 | GNU LGPL 2.1 или новее — ").append(LGPL)
                .append(" |\n");
        sb.append("| Официальные документы РФ: ТК РФ (ст. 95, 112), постановления Правительства РФ о переносе выходных (2025 — ")
                .append("№ 1335, 2026 — № 1466, 2027 — № 1187), Конституция РФ (ст. 65), указ Президента РФ № 849 о федеральных ")
                .append("округах | праздники и производственный календарь России, субъекты РФ по-русски, федеральные округа | не объект ")
                .append("авторского права (ГК РФ, ст. 1259, п. 6) |\n\n");
        sb.append("""
                Указание авторства: GeoNames (geonames.org), World Bank Open Data (data.worldbank.org), Unicode CLDR
                (unicode.org), Wikidata (wikidata.org), IANA Time Zone Database (iana.org), holidays
                (github.com/vacanza/holidays), iso-codes (Debian); данные взяты как есть, что с ними сделано — ниже.
                Метаданные и условия каждого показателя World Bank — в снимке (`worldbank/metadata/`,
                `worldbank/indicators/`).

                ## Что сделано с данными

                Значения не правятся: где источник пуст — пусто, без подстановки. Сделано вот что:

                1. **Страны** — записи `countryInfo.txt`, которые есть среди территорий CLDR (так отпадают исторические
                   записи справочника), без нескольких записей источников. Название — CLDR (английское, русское), название
                   на главном официальном языке страны — CLDR той локали; часть света — по коду GeoNames; подрегион ООН —
                   по вложенности регионов CLDR.
                2. **Числа World Bank** — последнего года с данными у каждой страны и каждого показателя: население,
                   продолжительность жизни (3 знака), ВНП (GNI) — в миллионах долларов (2 знака), и за год до него;
                   округление — половина к чётному. Площадь — World Bank, а нет у страны данных совсем — GeoNames;
                   население — так же (GeoNames — в обоих случаях, если больше нуля).
                3. **Столица** — город набора (без учёта порога населения): `PPLC` с названием столицы из
                   `countryInfo.txt`, иначе единственный `PPLC` страны, иначе город с этим названием (больше население,
                   затем меньше geonameid).
                4. **Города** — населённые пункты GeoNames (класс `P`, кроме частей городов, исторических, заброшенных и
                   разрушенных) взятых стран, без нескольких регионов и городов источников; русское название — метка
                   Wikidata (элемент с наименьшим номером), регион — `admin1CodesASCII.txt`, координаты — значение как в
                   источнике (запись — без хвостовых нулей).
                5. **Языки** — все языки страны из CLDR с долей населения; официальный — статус `official` или
                   `de_facto_official`. Название — CLDR (по коду, иначе базовый язык и письменность), иначе метка
                   Wikidata по коду ISO 639-3; языки без английского названия не берутся.
                6. **Соседство** — пара в обе стороны, если хотя бы одна страна перечисляет другую и обе в наборе.
                7. **Ряды по годам** — с 1960 года, строка — если есть хоть одно из четырёх значений.
                8. **Строки упорядочены** по ключу таблицы, файлы сжаты gzip без отметки времени. Случайности нет: те же
                   снимки и профиль — тот же выпуск.

                ### Справочник (НСИ)

                Одиннадцать таблиц — одни во всех профилях; набор стран — тот же (их строки — только у стран набора, у
                бывших стран — в кодах стран).

                9. **Языки** — весь ISO 639-3 (код — ISO 639-1, иначе ISO 639-3), выведенные из стандарта коды ISO 639-3 из
                   Wikidata (`retired`) и коды языков стран с письменностью (`zh-Hant`; поля ISO — базового языка).
                   Название — как у языков стран (CLDR, иначе Wikidata), иначе
                   Wikidata по коду ISO 639-3, иначе название ISO 639-3; по-русски — так же, последним — перевод iso-codes.
                10. **Реквизиты стран** — числовой код, телефонный код, домен, формат индекса — GeoNames как есть; основная
                    валюта — первая в списке CLDR без даты конца и законное средство платежа (у Антарктиды — нет); неделя,
                    система мер, формат бумаги — CLDR (нет своего значения — общее); флаг — эмодзи из кода alpha-2.
                11. **Валюты** — все валюты стран набора за всю историю CLDR; знаков после запятой — CLDR (нет записи —
                    общее, 2), в наличных — своё, иначе как в безналичных. **Валюты стран** — список CLDR как есть, по
                    порядку (он же — предпочтение), с датами хождения.
                12. **Коды стран** — страны набора и бывшие страны ISO 3166-3 (код alpha-3 у нынешней страны — у неё).
                13. **Регионы** — регионы первого уровня GeoNames стран набора (те же, что у `cities.district`); у России —
                    код ISO 3166-2 (сверен с CLDR), название по Конституции и федеральный округ.
                14. **Часовые пояса** — пояса `zone.tab` стран набора, их цели и все старые имена (`backward`), ведущие к
                    ним; смещения — 1 января и 1 июля года снимка справочника, 12:00 UTC, без летнего — меньшее из
                    двух; пояс Windows — CLDR. **Переходы**
                    — у канонических поясов, 2025–2030, из файлов TZif (таблица переходов и правило в конце файла);
                    цифровое обозначение (`+03`) — пусто.
                15. **Праздники** — 2025–2030, общенациональные: у России — по ТК РФ и постановлениям (с перенесёнными
                    выходными), у прочих стран — выгрузка пакета holidays как есть.
                16. **Производственный календарь России** — каждый день 2025–2030: 2025–2027 — по постановлениям
                    Правительства РФ (переносы, рабочие субботы, сокращённые дни — по календарю Минтруда), 2028–2030 —
                    прогноз по ТК РФ: праздник в выходной — следующий рабочий день, совпадения 1–8 января не переносятся,
                    сокращён рабочий день накануне праздника; часы — при 40-часовой неделе.

                """);
        sb.append("## Профиль `").append(m.get("profile")).append("`\n\nГорода — с населением от ").append(sp(min))
                .append(" и все столицы (на них ссылается `countries.capital`), какое бы ни\nбыло у них население. ")
                .append("Страны, языки, соседство, ряды по годам и справочник — одни во всех профилях. Пороги: `full` —\n")
                .append(sp(Rules.minPopulation(io.hammerhall.data.core.gen.Profile.FULL))).append(", `medium` — ")
                .append(sp(Rules.minPopulation(io.hammerhall.data.core.gen.Profile.MEDIUM))).append(", `small` — ")
                .append(sp(Rules.minPopulation(io.hammerhall.data.core.gen.Profile.SMALL))).append(".\n\n");

        sb.append("## Файлы\n\nTSV, UTF-8, разделитель — табуляция, первая строка — заголовок, NULL — пустое поле, числа — ")
                .append("с точкой, без\nхвостовых нулей, логические — `t` / `f`, gzip.\n\n| файл | строк | МБ |\n|---|---|---|\n");
        for (String t : WldSchema.TABLES) {
            Map<String, Object> f = files.get(t);
            if (f == null) continue;
            sb.append("| `").append(f.get("name")).append("` | ").append(sp(((Number) f.get("rows")).longValue()))
                    .append(" | ").append(mb(((Number) f.get("bytes")).longValue())).append(" |\n");
        }
        sb.append("\nКонтрольные суммы — в `manifest.json` (`sha256` — сжатого файла, `sha256_tsv` — содержимого).\n\n");
        sb.append("## Схема\n\n").append(SchemaDot.sourceMd(schema));
        sb.append("""

                У стран и городов связь в обе стороны: `countries.capital` → `cities`, `cities.country_code` →
                `countries`; города ссылаются на пояс (`timezones`) и регион (`subdivisions` по стране и названию), языки
                стран — на `languages`. Таблицы — `schema-tables.sql`, ключи, связи, проверки и индексы —
                `schema-constraints.sql` (после загрузки), ER-диаграмма — `schema.mmd` (Mermaid).

                ## Загрузка в Postgres

                Из папки выпуска:
                `psql -v ON_ERROR_STOP=1 -d БАЗА -f schema-tables.sql -f load-postgres.psql -f schema-constraints.sql`.

                ## Поля
                """);
        sb.append(SchemaExport.fieldsMarkdown(schema));
        return sb.toString();
    }

    private String cldrVersion() {
        SourceData d = source.isLoaded() ? source.loaded() : null;
        return d == null || d.cldrVersion() == null ? "" : d.cldrVersion();
    }

    @Override
    public String license() {
        SourceData d = source.loaded();
        NsiData n = nsi.isLoaded() ? nsi.loaded() : null;
        StringBuilder sb = new StringBuilder();
        sb.append("""
                Набор данных wld-data-v1 «Мир» (hammerhall-data) собран из открытых данных и официальных документов. У
                каждого источника — своя лицензия; при использовании набора указывайте источники, как требует их лицензия.

                """);
        sb.append("Снимок источников: ").append(d.snapshot()).append(" (").append(d.fetchedAt()).append("), sha256 ")
                .append(source.sha256()).append(".\n");
        if (n != null) {
            sb.append("Снимок справочника: ").append(n.snapshot()).append(" (закреплённые версии пакетов), sha256 ")
                    .append(nsi.sha256()).append(".\n");
        }
        sb.append('\n');
        sb.append("GeoNames — ").append(GEONAMES).append("\n  Creative Commons Attribution 4.0 International (CC BY 4.0)\n  ")
                .append(CC_BY).append("legalcode\n\n");
        sb.append("World Bank Open Data — ").append(WORLD_BANK).append("\n  Creative Commons Attribution 4.0 International ")
                .append("(CC BY 4.0)\n  ").append(CC_BY).append("legalcode\n  ").append(WORLD_BANK_TERMS).append("\n\n");
        sb.append("Wikidata — ").append(WIKIDATA).append("\n  Creative Commons CC0 1.0 Universal\n  ").append(CC0)
                .append("legalcode\n\n");
        sb.append("Unicode CLDR ").append(d.cldrVersion() == null ? "" : d.cldrVersion()).append(" — ").append(CLDR)
                .append("\n  Unicode License v3; текст — ниже, как в пакете npm cldr-core\n\n");
        if (n != null) {
            sb.append("IANA Time Zone Database ").append(n.versions().get("tz")).append(" — ").append(IANA_TZ)
                    .append("\n  общественное достояние (public domain)\n\n");
            sb.append("holidays ").append(n.versions().get("holidays")).append(" — ").append(HOLIDAYS)
                    .append("\n  MIT License; текст — ниже, как в пакете\n\n");
            sb.append("iso-codes (пакет pycountry ").append(n.versions().get("pycountry")).append(") — ").append(ISO_CODES)
                    .append("\n  GNU Lesser General Public License 2.1 или новее — ").append(LGPL)
                    .append("\n  данные: коды и названия ISO 639-3 и ISO 3166-3 (таблицы languages, country_codes)\n\n");
            sb.append("Официальные документы Российской Федерации (ТК РФ, постановления Правительства РФ, Конституция РФ, указ\n")
                    .append("Президента РФ о федеральных округах) — не объект авторского права (ГК РФ, ст. 1259, п. 6)\n\n");
        }
        sb.append("-".repeat(72)).append('\n');
        sb.append(d.cldrLicense().strip()).append('\n');
        if (!d.cldrLicenseNames().strip().equals(d.cldrLicense().strip())) {
            sb.append("-".repeat(72)).append("\nТекст из пакета npm cldr-localenames-full:\n\n").append(d.cldrLicenseNames().strip())
                    .append('\n');
        }
        if (n != null) {
            if (!n.texts().get("cldr").strip().equals(d.cldrLicense().strip())) {
                sb.append("-".repeat(72)).append("\nТекст из пакета npm cldr-core снимка справочника:\n\n")
                        .append(n.texts().get("cldr").strip()).append('\n');
            }
            sb.append("-".repeat(72)).append("\nholidays — текст лицензии из пакета:\n\n").append(n.texts().get("holidays").strip()).append('\n');
            sb.append("-".repeat(72)).append("\niso-codes (pycountry) — уведомление об авторском праве из пакета:\n\n")
                    .append(n.texts().get("iso-codes").strip()).append('\n');
        }
        return sb.toString();
    }
}
