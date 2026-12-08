package io.hammerhall.data.wld.source;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Снимок справочника (часть {@code reference} снимка {@code wld-source-YYYYMMDD}, вход {@code nsi}) — прочитан один раз
 * ({@link #read}). Значения — как в источниках: Unicode CLDR (валюты, коды, неделя, меры, пояса Windows, коды регионов),
 * IANA tz ({@code tzdata/zoneinfo/}), ISO 3166-3 и ISO 639-3 (iso-codes), выгрузка пакета {@code holidays}.
 *
 * @param snapshot     имя снимка из {@code fetch.json}
 * @param part         часть снимка ({@code reference} или {@code all})
 * @param versions     пакет → версия (из {@code fetch.json → downloads}: «holidays» → «0.110»), и {@code tz} → версия базы
 * @param currencyUse  ISO2 → валюты территории по порядку CLDR ({@code currencyData → region})
 * @param fractions    код валюты → знаки ({@code currencyData → fractions}; {@code DEFAULT} — по умолчанию)
 * @param currencyNumeric код валюты → числовой код ISO 4217 ({@code codeMappings}, ключи из трёх букв)
 * @param currencyNames локаль ({@code en}, {@code ru}) → код валюты → название и символы
 * @param week         {@code firstDay}, {@code weekendStart}, {@code weekendEnd} → территория → день ({@code 001} — общее;
 *                     ключи {@code -alt-…} не берутся)
 * @param measurement  {@code measurementSystem}, {@code paperSize} → территория → значение
 * @param windowsZones соответствия поясов Windows по порядку файла
 * @param subdivisionCodes ISO2 → коды регионов CLDR ({@code rumow}: ISO 3166-2 без дефиса, строчными)
 * @param zoneTab      строки {@code zone.tab}: страна и пояс, по порядку файла
 * @param links        строки {@code L} файла {@code tzdata.zi}: старое имя → куда ведёт
 * @param tzif         пояс → байты TZif ({@code tzdata/zoneinfo/<пояс>})
 * @param formerCountries записи ISO 3166-3 по порядку файла
 * @param isoLanguages записи ISO 639-3 по порядку файла
 * @param ruNames      {@code 3166-3}, {@code 639-3} → английское название → русское (gettext)
 * @param holidays     строки выгрузки {@code holidays/holidays.csv} по порядку файла
 * @param holidayCountries страны пакета ({@code holidays/countries.csv}) по порядку файла
 * @param texts        лицензии: {@code cldr}, {@code tzdata}, {@code holidays}, {@code iso-codes}
 */
public record NsiData(String snapshot, String part, Map<String, String> versions,
                      Map<String, List<CurrencyUse>> currencyUse, Map<String, Fraction> fractions,
                      Map<String, String> currencyNumeric, Map<String, Map<String, CurrencyName>> currencyNames,
                      Map<String, Map<String, String>> week, Map<String, Map<String, String>> measurement,
                      List<WindowsZone> windowsZones, Map<String, List<String>> subdivisionCodes,
                      List<ZoneTab> zoneTab, Map<String, String> links, Map<String, byte[]> tzif,
                      List<Former> formerCountries, List<IsoLanguage> isoLanguages,
                      Map<String, Map<String, String>> ruNames, List<Holiday> holidays,
                      List<HolidayCountry> holidayCountries, Map<String, String> texts) {

    /** Валюта территории в CLDR: период ({@code _from}, {@code _to} — как в файле, может не быть), законное ли средство. */
    public record CurrencyUse(String code, LocalDate from, LocalDate to, boolean tender) {
    }

    /** Знаки после запятой: {@code _digits} и {@code _cashDigits} (нет — {@code null}). */
    public record Fraction(Integer digits, Integer cashDigits) {
    }

    /** Название валюты в локали: {@code displayName}, {@code symbol}, {@code symbol-alt-narrow} (нет — {@code null}). */
    public record CurrencyName(String name, String symbol, String narrow) {
    }

    /** {@code mapZone}: пояс Windows, территория ({@code 001} — основной), пояса IANA (имена CLDR). */
    public record WindowsZone(String windows, String territory, List<String> zones) {
    }

    /** Строка {@code zone.tab}: страна ISO2 и пояс. */
    public record ZoneTab(String country, String zone) {
    }

    /** Запись ISO 3166-3: коды alpha-2, alpha-3, alpha-4, числовой, название, дата исключения (как в файле). */
    public record Former(String alpha2, String alpha3, String alpha4, String numeric, String name, String withdrawal) {
    }

    /** Запись ISO 639-3: alpha-2 (ISO 639-1), alpha-3, bibliographic (ISO 639-2/B), название, scope, type. */
    public record IsoLanguage(String alpha2, String alpha3, String bibliographic, String name, String scope, String type) {
    }

    /** Строка выгрузки holidays. */
    public record Holiday(String country, LocalDate date, String nameEn, String nameLocal, String nameRu, boolean observed,
                          boolean estimated) {
    }

    /** Страна пакета holidays: ISO2, ISO3, язык по умолчанию, языки, строк. */
    public record HolidayCountry(String country, String alpha3, String defaultLanguage, String languages, int rows) {
    }

    public static final String CLDR_CORE = "cldr/cldr-core/";
    public static final String CLDR_NUMBERS = "cldr/cldr-numbers-full/";
    public static final String TZ = "tzdata/zoneinfo/";
    public static final String ISO = "iso-codes/";
    public static final String HOLIDAYS = "holidays/";

    /** Прочитать снимок справочника. */
    public static NsiData read(Path zip) throws IOException {
        try (Snapshot s = Snapshot.open(zip)) {
            Map<String, Object> fetch = Cldr.object(Cldr.parse(s.text("fetch.json"), "fetch.json"), "fetch.json");
            String snapshot = String.valueOf(fetch.get("snapshot"));
            String part = fetch.get("part") == null ? "base" : String.valueOf(fetch.get("part"));
            if (!part.equals("reference") && !part.equals("all")) {
                throw new IOException(zip.getFileName() + ": снимок части «" + part + "», а нужна reference (справочник)");
            }
            Map<String, String> versions = new LinkedHashMap<>();
            if (fetch.get("downloads") instanceof List<?> downloads) {
                for (Object o : downloads) {
                    Map<String, Object> d = Cldr.object(o, "fetch.json: downloads");
                    String[] pv = String.valueOf(d.get("package")).split(" ", 2);
                    if (pv.length == 2) versions.put(pv[0], pv[1]);
                }
            }

            // CLDR
            String cd = CLDR_CORE + "supplemental/currencyData.json";
            Map<String, Object> currencyData = sup(s, cd, "currencyData");
            Map<String, Fraction> fractions = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : Cldr.object(currencyData.get("fractions"), cd + ": fractions").entrySet()) {
                Map<String, Object> v = Cldr.object(e.getValue(), cd + ": fractions." + e.getKey());
                fractions.put(e.getKey(), new Fraction(integer(v.get("_digits"), cd), integer(v.get("_cashDigits"), cd)));
            }
            Map<String, List<CurrencyUse>> use = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : Cldr.object(currencyData.get("region"), cd + ": region").entrySet()) {
                List<CurrencyUse> list = new ArrayList<>();
                if (!(e.getValue() instanceof List<?> l)) throw new IOException(cd + ": region." + e.getKey() + " — не список");
                for (Object o : l) {
                    Map<String, Object> one = Cldr.object(o, cd + ": region." + e.getKey());
                    for (Map.Entry<String, Object> c : one.entrySet()) {
                        Map<String, Object> v = Cldr.object(c.getValue(), cd + ": region." + e.getKey() + "." + c.getKey());
                        list.add(new CurrencyUse(c.getKey(), date(v.get("_from"), cd), date(v.get("_to"), cd),
                                !"false".equals(String.valueOf(v.get("_tender")))));
                    }
                }
                use.put(e.getKey(), List.copyOf(list));
            }
            String cm = CLDR_CORE + "supplemental/codeMappings.json";
            Map<String, String> numeric = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : sup(s, cm, "codeMappings").entrySet()) {
                if (!e.getKey().matches("[A-Z]{3}")) continue;
                Object n = Cldr.object(e.getValue(), cm + ": " + e.getKey()).get("_numeric");
                if (n != null) numeric.put(e.getKey(), String.valueOf(n));
            }
            Map<String, Map<String, CurrencyName>> names = new LinkedHashMap<>();
            for (String loc : List.of("en", "ru")) {
                String f = CLDR_NUMBERS + "main/" + loc + "/currencies.json";
                Map<String, Object> main = Cldr.object(Cldr.object(Cldr.parse(s.text(f), f), f).get("main"), f);
                Map<String, Object> cur = Cldr.object(Cldr.object(Cldr.object(main.get(loc), f).get("numbers"), f).get("currencies"), f);
                Map<String, CurrencyName> m = new LinkedHashMap<>();
                for (Map.Entry<String, Object> e : cur.entrySet()) {
                    Map<String, Object> v = Cldr.object(e.getValue(), f + ": " + e.getKey());
                    m.put(e.getKey(), new CurrencyName(str(v.get("displayName")), str(v.get("symbol")), str(v.get("symbol-alt-narrow"))));
                }
                names.put(loc, Collections.unmodifiableMap(m));
            }
            String wd = CLDR_CORE + "supplemental/weekData.json";
            Map<String, Object> weekData = sup(s, wd, "weekData");
            Map<String, Map<String, String>> week = new LinkedHashMap<>();
            for (String k : List.of("firstDay", "weekendStart", "weekendEnd")) week.put(k, strings(weekData.get(k), wd + ": " + k));
            String md = CLDR_CORE + "supplemental/measurementData.json";
            Map<String, Object> measurementData = sup(s, md, "measurementData");
            Map<String, Map<String, String>> measurement = new LinkedHashMap<>();
            for (String k : List.of("measurementSystem", "paperSize")) measurement.put(k, strings(measurementData.get(k), md + ": " + k));
            String wz = CLDR_CORE + "supplemental/windowsZones.json";
            List<WindowsZone> windows = new ArrayList<>();
            if (!(sup(s, wz, "windowsZones").get("mapTimezones") instanceof List<?> mt)) throw new IOException(wz + ": нет mapTimezones");
            for (Object o : mt) {
                Map<String, Object> z = Cldr.object(Cldr.object(o, wz).get("mapZone"), wz + ": mapZone");
                windows.add(new WindowsZone(String.valueOf(z.get("_other")), String.valueOf(z.get("_territory")),
                        List.of(String.valueOf(z.get("_type")).split(" "))));
            }
            String sc = CLDR_CORE + "supplemental/subdivisionContainment.json";
            Map<String, List<String>> subdivisions = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : sup(s, sc, "subdivisionContainment").entrySet()) {
                List<String> codes = new ArrayList<>();
                if (Cldr.object(e.getValue(), sc).get("_contains") instanceof List<?> l) for (Object o : l) codes.add(String.valueOf(o));
                subdivisions.put(e.getKey(), List.copyOf(codes));
            }

            // IANA tz
            List<ZoneTab> zoneTab = new ArrayList<>();
            for (String line : s.text(TZ + "zone.tab").split("\n")) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] f = line.split("\t");
                if (f.length < 3) throw new IOException(TZ + "zone.tab: строка «" + line + "» — меньше трёх полей");
                zoneTab.add(new ZoneTab(f[0], f[2]));
            }
            Map<String, String> links = new TreeMap<>();
            String tzVersion = null;
            for (String line : s.text(TZ + "tzdata.zi").split("\n")) {
                if (line.startsWith("# version ")) tzVersion = line.substring("# version ".length()).strip();
                if (!line.startsWith("L ")) continue;
                String[] f = line.split(" ");
                if (f.length != 3) throw new IOException(TZ + "tzdata.zi: строка «" + line + "» — не «L цель имя»");
                if (links.put(f[2], f[1]) != null) throw new IOException(TZ + "tzdata.zi: имя " + f[2] + " дважды");
            }
            if (tzVersion == null) throw new IOException(TZ + "tzdata.zi: нет строки «# version»");
            versions.put("tz", tzVersion);
            Map<String, byte[]> tzif = new TreeMap<>();
            for (String n : s.names(TZ)) {
                String zone = n.substring(TZ.length());
                if (Character.isUpperCase(zone.charAt(0))) tzif.put(zone, s.bytes(n));
            }

            // ISO 3166-3, ISO 639-3
            List<Former> former = new ArrayList<>();
            for (Map<String, Object> r : isoRows(s, ISO + "iso3166-3.json", "3166-3")) {
                former.add(new Former(str(r.get("alpha_2")), str(r.get("alpha_3")), str(r.get("alpha_4")), str(r.get("numeric")),
                        str(r.get("name")), str(r.get("withdrawal_date"))));
            }
            List<IsoLanguage> languages = new ArrayList<>();
            for (Map<String, Object> r : isoRows(s, ISO + "iso639-3.json", "639-3")) {
                languages.add(new IsoLanguage(str(r.get("alpha_2")), str(r.get("alpha_3")), str(r.get("bibliographic")),
                        str(r.get("name")), str(r.get("scope")), str(r.get("type"))));
            }
            Map<String, Map<String, String>> ru = new LinkedHashMap<>();
            for (String k : List.of("3166-3", "639-3")) {
                String f = ISO + "ru/iso" + k + ".mo";
                ru.put(k, Collections.unmodifiableMap(Gettext.read(s.bytes(f), f)));
            }

            // holidays
            List<Holiday> holidays = new ArrayList<>();
            String hf = HOLIDAYS + "holidays.csv";
            try (BufferedReader r = new BufferedReader(new StringReader(s.text(hf)))) {
                Csv.Table t = new Csv.Table(new Csv(r, hf), List.of("country", "date", "name_en", "name_local", "name_ru",
                        "observed", "estimated"));
                for (List<String> row; (row = t.next()) != null; ) {
                    holidays.add(new Holiday(t.get(row, "country"), date(t.get(row, "date"), hf + ":" + t.line()),
                            t.get(row, "name_en"), t.get(row, "name_local"), str(t.get(row, "name_ru")),
                            flag(t.get(row, "observed"), hf), flag(t.get(row, "estimated"), hf)));
                }
            }
            List<HolidayCountry> holidayCountries = new ArrayList<>();
            String hc = HOLIDAYS + "countries.csv";
            try (BufferedReader r = new BufferedReader(new StringReader(s.text(hc)))) {
                Csv.Table t = new Csv.Table(new Csv(r, hc), List.of("country", "alpha3", "default_language", "supported_languages", "rows"));
                for (List<String> row; (row = t.next()) != null; ) {
                    holidayCountries.add(new HolidayCountry(t.get(row, "country"), t.get(row, "alpha3"), t.get(row, "default_language"),
                            t.get(row, "supported_languages"), Integer.parseInt(t.get(row, "rows"))));
                }
            }

            Map<String, String> texts = new LinkedHashMap<>();
            texts.put("cldr", s.text(CLDR_CORE + "LICENSE"));
            texts.put("tzdata", s.text("tzdata/LICENSE"));
            texts.put("holidays", s.text(HOLIDAYS + "LICENSE"));
            texts.put("iso-codes", s.text(ISO + "COPYRIGHT.txt"));
            Object cldrVersion = Cldr.object(Cldr.parse(s.text(CLDR_CORE + "package.json"), CLDR_CORE + "package.json"),
                    CLDR_CORE + "package.json").get("version");
            versions.put("cldr", String.valueOf(cldrVersion));
            return new NsiData(snapshot, part, Collections.unmodifiableMap(versions), Collections.unmodifiableMap(use),
                    Collections.unmodifiableMap(fractions), Collections.unmodifiableMap(numeric), Collections.unmodifiableMap(names),
                    Collections.unmodifiableMap(week), Collections.unmodifiableMap(measurement), List.copyOf(windows),
                    Collections.unmodifiableMap(subdivisions), List.copyOf(zoneTab), Collections.unmodifiableMap(links),
                    Collections.unmodifiableMap(tzif), List.copyOf(former), List.copyOf(languages), Collections.unmodifiableMap(ru),
                    List.copyOf(holidays), List.copyOf(holidayCountries), Collections.unmodifiableMap(texts));
        }
    }

    private static Map<String, Object> sup(Snapshot s, String file, String key) throws IOException {
        Map<String, Object> sup = Cldr.object(Cldr.object(Cldr.parse(s.text(file), file), file).get("supplemental"), file);
        return Cldr.object(sup.get(key), file + ": " + key);
    }

    private static Map<String, String> strings(Object v, String where) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : Cldr.object(v, where).entrySet()) {
            if (e.getKey().contains("-alt-")) continue;
            out.put(e.getKey(), String.valueOf(e.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> isoRows(Snapshot s, String file, String key) throws IOException {
        Object list = Cldr.object(Cldr.parse(s.text(file), file), file).get(key);
        if (!(list instanceof List<?> l)) throw new IOException(file + ": нет списка «" + key + "»");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : l) out.add(Cldr.object(o, file));
        return out;
    }

    private static String str(Object v) {
        return v == null || String.valueOf(v).isEmpty() ? null : String.valueOf(v);
    }

    private static Integer integer(Object v, String file) throws IOException {
        if (v == null) return null;
        try {
            return Integer.parseInt(String.valueOf(v).strip());
        } catch (NumberFormatException e) {
            throw new IOException(file + ": «" + v + "» — не целое", e);
        }
    }

    private static LocalDate date(Object v, String file) throws IOException {
        if (v == null) return null;
        try {
            return LocalDate.parse(String.valueOf(v));
        } catch (DateTimeParseException e) {
            throw new IOException(file + ": «" + v + "» — не дата ГГГГ-ММ-ДД", e);
        }
    }

    private static boolean flag(String v, String file) throws IOException {
        return switch (v) {
            case "t" -> true;
            case "f" -> false;
            default -> throw new IOException(file + ": «" + v + "» — не t/f");
        };
    }

    /** Для манифеста: имя снимка, часть и версии. */
    public Map<String, Object> describe() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("snapshot", snapshot);
        m.put("part", part);
        m.put("versions", versions);
        return m;
    }
}
