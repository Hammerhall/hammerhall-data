package io.hammerhall.data.wld;

import io.hammerhall.data.core.gen.Cli;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.wld.TinySnapshot.utf8;

/**
 * Крошечный снимок справочника (часть {@code reference} снимка {@code wld-source-*}) — вместо настоящего: тесты идут и
 * без него. Всё выдумано, как в {@link TinySnapshot} (страны {@code QM} … {@code QT}): валюты (две валюты с переходным
 * периодом, валюта не законное средство, страна без валюты, знаки по умолчанию и свои, в наличных — свои), неделя и меры
 * (общее и своё значение, ключ {@code -alt-}), пояса (без переходов, правило конца файла северное и южное, переходы в
 * таблице файла, цифровое обозначение, старое имя и имя CLDR через старое имя, пояс страны вне набора и исключённый
 * пояс), ISO 639-3 (с alpha-2 и без, название только ISO, перевод на русский), ISO 3166-3 (бывшая страна, чей код alpha-3
 * — у нынешней), праздники пакета (перенесённый, оценочный, страна вне набора).
 */
public final class TinyNsi {
    private TinyNsi() {
    }

    private static Path file;

    /** Вход набора для тестов: настоящий снимок справочника, если он есть; иначе — этот ({@code -Dwld.nsi}). */
    static synchronized void useIfNoSnapshot() throws IOException {
        Path real = Cli.inputPath(new WldDataset(), WldDataset.NSI, Map.of());
        if (Files.isRegularFile(real) && !real.equals(file)) return;
        System.setProperty("wld.nsi", path().toString());
    }

    static synchronized Path path() throws IOException {
        if (file == null) {
            Path dir = Files.createTempDirectory("wld-tiny-nsi-");
            Path f = dir.resolve(WldDataset.NSI_SNAPSHOT + ".zip");
            TinySnapshot.write(f, entries());
            f.toFile().deleteOnExit();
            dir.toFile().deleteOnExit();
            file = f;
        }
        return file;
    }

    /** Снимок справочника с правками ({@code null} — убрать запись). */
    static Path with(Path dir, Map<String, byte[]> changes) throws IOException {
        Map<String, byte[]> e = entries();
        for (Map.Entry<String, byte[]> c : changes.entrySet()) {
            if (c.getValue() == null) e.remove(c.getKey());
            else e.put(c.getKey(), c.getValue());
        }
        Path f = dir.resolve("nsi-" + System.nanoTime() + ".zip");
        TinySnapshot.write(f, e);
        return f;
    }

    // ---------------------------------------------------------------- TZif и .mo

    /** Тип времени для {@link #tzif}: смещение (с), летнее, обозначение. */
    record T(int offset, boolean dst, String abbr) {
    }

    /** Файл TZif версии 2: переходы (моменты и индексы типов), типы, строка POSIX TZ в конце. */
    static byte[] tzif(long[] times, int[] idx, List<T> types, String footer) {
        ByteArrayOutputStream chars = new ByteArrayOutputStream();
        int[] desig = new int[types.size()];
        for (int i = 0; i < types.size(); i++) {
            desig[i] = chars.size();
            byte[] b = types.get(i).abbr().getBytes(StandardCharsets.US_ASCII);
            chars.write(b, 0, b.length);
            chars.write(0);
        }
        byte[] ch = chars.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // блок версии 1: без переходов, один тип
        header(out, 0, 1, ch.length);
        ByteBuffer b1 = ByteBuffer.allocate(6 + ch.length).order(ByteOrder.BIG_ENDIAN);
        b1.putInt(types.getFirst().offset()).put((byte) (types.getFirst().dst() ? 1 : 0)).put((byte) 0).put(ch);
        out.writeBytes(b1.array());
        header(out, times.length, types.size(), ch.length);
        ByteBuffer b = ByteBuffer.allocate(times.length * 9 + types.size() * 6 + ch.length).order(ByteOrder.BIG_ENDIAN);
        for (long t : times) b.putLong(t);
        for (int i : idx) b.put((byte) i);
        for (int i = 0; i < types.size(); i++) {
            b.putInt(types.get(i).offset()).put((byte) (types.get(i).dst() ? 1 : 0)).put((byte) desig[i]);
        }
        b.put(ch);
        out.writeBytes(b.array());
        out.writeBytes(("\n" + footer + "\n").getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    /** Пояс без переходов в таблице: только правило в конце файла. */
    static byte[] tzif(String footer, T type) {
        return tzif(new long[0], new int[0], List.of(type), footer);
    }

    private static void header(ByteArrayOutputStream out, int timecnt, int typecnt, int charcnt) {
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.BIG_ENDIAN);
        h.put("TZif".getBytes(StandardCharsets.US_ASCII)).put((byte) '2').put(new byte[15]);
        h.putInt(0).putInt(0).putInt(0).putInt(timecnt).putInt(typecnt).putInt(charcnt);
        out.writeBytes(h.array());
    }

    /** Каталог gettext {@code .mo} (младший байт первым), с заголовком. */
    static byte[] mo(Map<String, String> m) {
        Map<String, String> all = new java.util.TreeMap<>(m);
        all.put("", "Content-Type: text/plain; charset=UTF-8\n");
        List<byte[]> keys = new ArrayList<>(), values = new ArrayList<>();
        for (Map.Entry<String, String> e : all.entrySet()) {
            keys.add(e.getKey().getBytes(StandardCharsets.UTF_8));
            values.add(e.getValue().getBytes(StandardCharsets.UTF_8));
        }
        int n = keys.size(), o = 28, t = o + 8 * n, data = t + 8 * n;
        ByteArrayOutputStream strings = new ByteArrayOutputStream();
        ByteBuffer tables = ByteBuffer.allocate(16 * n).order(ByteOrder.LITTLE_ENDIAN);
        int[] koff = new int[n], voff = new int[n];
        for (int i = 0; i < n; i++) {
            koff[i] = data + strings.size();
            strings.writeBytes(keys.get(i));
            strings.write(0);
        }
        for (int i = 0; i < n; i++) {
            voff[i] = data + strings.size();
            strings.writeBytes(values.get(i));
            strings.write(0);
        }
        for (int i = 0; i < n; i++) tables.putInt(keys.get(i).length).putInt(koff[i]);
        for (int i = 0; i < n; i++) tables.putInt(values.get(i).length).putInt(voff[i]);
        ByteBuffer head = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN);
        head.putInt(0x950412de).putInt(0).putInt(n).putInt(o).putInt(t).putInt(0).putInt(0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(head.array());
        out.writeBytes(tables.array());
        out.writeBytes(strings.toByteArray());
        return out.toByteArray();
    }

    static long utc(String isoDateTime) {
        return java.time.LocalDateTime.parse(isoDateTime).toEpochSecond(java.time.ZoneOffset.UTC);
    }

    // ---------------------------------------------------------------- записи

    static final String CURRENCY_DATA = """
            {"supplemental": {"currencyData": {
              "fractions": {"DEFAULT": {"_digits": "2", "_rounding": "0"}, "JPY": {"_digits": "0", "_rounding": "0"},
                            "XPP": {"_digits": "3", "_rounding": "0", "_cashDigits": "0", "_cashRounding": "0"}},
              "region": {
                "QM": [{"EUR": {"_from": "2026-01-01"}}, {"QMX": {"_from": "1999-01-01", "_to": "2026-01-31"}}],
                "QN": [{"JPY": {"_from": "1950-01-01"}}, {"QNF": {"_tender": "false"}}],
                "QP": [{"XPP": {"_from": "2000-01-01"}}],
                "QR": [{"XRR": {"_from": "1960-01-01", "_to": "1990-01-01"}}, {"USD": {"_from": "1990-01-01"}}],
                "QT": [{"XXX": {"_tender": "false"}}],
                "EH": [{"MAD": {"_from": "1976-01-01"}}]
              }}}}
            """;

    static String currencies(String loc, Map<String, String[]> m) {
        StringBuilder sb = new StringBuilder("{\"main\": {\"" + loc + "\": {\"numbers\": {\"currencies\": {");
        boolean first = true;
        for (Map.Entry<String, String[]> e : m.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            String[] v = e.getValue();
            sb.append('"').append(e.getKey()).append("\": {\"displayName\": \"").append(v[0]).append('"');
            if (v.length > 1 && v[1] != null) sb.append(", \"symbol\": \"").append(v[1]).append('"');
            if (v.length > 2 && v[2] != null) sb.append(", \"symbol-alt-narrow\": \"").append(v[2]).append('"');
            sb.append('}');
        }
        return sb.append("}}}}}\n").toString();
    }

    static Map<String, String[]> m(Object... kv) {
        Map<String, String[]> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) out.put((String) kv[i], (String[]) kv[i + 1]);
        return out;
    }

    static final String WINDOWS = """
            {"supplemental": {"windowsZones": {"mapTimezones": [
              {"mapZone": {"_other": "W. Europe Standard Time", "_type": "Europe/Old_Berlin", "_territory": "001"}},
              {"mapZone": {"_other": "W. Europe Standard Time", "_type": "Europe/Old_Berlin Europe/Busingen", "_territory": "QM"}},
              {"mapZone": {"_other": "Tokyo Standard Time", "_type": "Asia/Tokyo", "_territory": "001"}},
              {"mapZone": {"_other": "Tokyo Standard Time", "_type": "Asia/Tokyo", "_territory": "XX"}},
              {"mapZone": {"_other": "New Zealand Standard Time", "_type": "Pacific/Auckland", "_territory": "QP"}}
            ]}}}
            """;

    /** Праздники пакета: у каждой страны три в год, у QN — ещё перенесённый и оценочный; у EH (вне набора) — тоже. */
    static String holidays() {
        StringBuilder sb = new StringBuilder("country,date,name_en,name_local,name_ru,observed,estimated\n");
        for (String cc : List.of("EH", "QM", "QN", "QP", "QR", "QT")) {
            for (int y = 2025; y <= 2030; y++) {
                sb.append(cc).append(',').append(y).append("-01-01,New Year's Day,").append(cc.equals("QM") ? "Neujahr" : "New Year's Day")
                        .append(',').append(cc.equals("QN") ? "Новый год" : "").append(",f,f\n");
                if (cc.equals("QN") && y == 2026) sb.append("QN,2026-03-20,\"Eid al-Fitr, day 1 (estimated)\",Eid,,f,t\n");
                sb.append(cc).append(',').append(y).append("-05-01,Labour Day,Labour Day,,f,f\n");
                if (cc.equals("QN") && y == 2027) sb.append("QN,2027-05-03,Labour Day (observed),Labour Day (observed),,t,f\n");
                sb.append(cc).append(',').append(y).append("-12-25,Christmas Day,Christmas Day,,f,f\n");
            }
        }
        return sb.toString();
    }

    static final String ISO_639 = """
            {"639-3": [
              {"alpha_2": "ar", "alpha_3": "ara", "name": "Arabic", "scope": "M", "type": "L"},
              {"alpha_2": "de", "alpha_3": "deu", "bibliographic": "ger", "name": "German", "scope": "I", "type": "L"},
              {"alpha_2": "en", "alpha_3": "eng", "name": "English", "scope": "I", "type": "L"},
              {"alpha_2": "fr", "alpha_3": "fra", "bibliographic": "fre", "name": "French", "scope": "I", "type": "L"},
              {"alpha_2": "it", "alpha_3": "ita", "name": "Italian", "scope": "I", "type": "L"},
              {"alpha_3": "qiz", "name": "Qizish", "scope": "I", "type": "C"},
              {"alpha_3": "qne", "name": "Qnelish", "scope": "S", "type": "S"},
              {"alpha_2": "ru", "alpha_3": "rus", "name": "Russian", "scope": "I", "type": "L"},
              {"alpha_2": "sr", "alpha_3": "srp", "name": "Serbian", "scope": "I", "type": "L"},
              {"alpha_3": "xxa", "name": "Xxa (ISO)", "scope": "I", "type": "E"},
              {"alpha_2": "zh", "alpha_3": "zho", "bibliographic": "chi", "name": "Chinese", "scope": "M", "type": "L"}
            ]}
            """;

    static final String ISO_3166_3 = """
            {"3166-3": [
              {"alpha_2": "QM", "alpha_3": "QMA", "alpha_4": "QMHH", "name": "Qumland, Old Kingdom", "withdrawal_date": "1975"},
              {"alpha_2": "QO", "alpha_3": "QOL", "alpha_4": "QOHH", "name": "Old Qumland", "numeric": "901", "withdrawal_date": "1990-10-03"},
              {"alpha_2": "QX", "alpha_3": "QXA", "alpha_4": "QXQM", "name": "Xland", "withdrawal_date": "1980"}
            ]}
            """;

    /** Записи крошечного снимка справочника. */
    static Map<String, byte[]> entries() {
        Map<String, byte[]> e = new LinkedHashMap<>();
        e.put("fetch.json", utf8("{\"snapshot\": \"" + WldDataset.NSI_SNAPSHOT + "\", \"part\": \"reference\", \"fetched_at\": null,"
                + " \"downloads\": [{\"url\": \"x\", \"package\": \"cldr-core 49.0.0\"}, {\"url\": \"x\", \"package\": \"holidays 0.110\"},"
                + " {\"url\": \"x\", \"package\": \"tzdata 2026.6\"}, {\"url\": \"x\", \"package\": \"pycountry 26.2.16\"}],"
                + " \"files\": {}, \"skipped\": []}\n"));
        e.put("SOURCE.md", utf8("# Снимок справочника (крошечный, для тестов)\n"));
        String c = "cldr/cldr-core/";
        e.put(c + "LICENSE", utf8(TinySnapshot.CLDR_LICENSE));
        e.put(c + "package.json", utf8("{\"name\": \"cldr-core\", \"version\": \"49.0.0\"}\n"));
        e.put(c + "supplemental/currencyData.json", utf8(CURRENCY_DATA));
        e.put(c + "supplemental/codeMappings.json", utf8("{\"supplemental\": {\"codeMappings\": {\"QM\": {\"_numeric\": \"900\", "
                + "\"_alpha3\": \"QMA\"}, \"EUR\": {\"_numeric\": \"978\"}, \"JPY\": {\"_numeric\": \"392\"}, \"USD\": {\"_numeric\": \"840\"}, "
                + "\"XXX\": {\"_numeric\": \"999\"}}}}\n"));
        e.put(c + "supplemental/weekData.json", utf8("{\"supplemental\": {\"weekData\": {\"minDays\": {\"001\": \"1\"}, "
                + "\"firstDay\": {\"001\": \"mon\", \"QN\": \"sun\", \"QM-alt-variant\": \"sun\"}, \"weekendStart\": {\"001\": \"sat\", "
                + "\"QR\": \"fri\"}, \"weekendEnd\": {\"001\": \"sun\", \"QR\": \"sat\"}}}}\n"));
        e.put(c + "supplemental/measurementData.json", utf8("{\"supplemental\": {\"measurementData\": {\"measurementSystem\": "
                + "{\"001\": \"metric\", \"QP\": \"US\"}, \"measurementSystem-category-temperature\": {\"QM\": \"US\"}, "
                + "\"paperSize\": {\"001\": \"A4\", \"QP\": \"US-Letter\"}}}}\n"));
        e.put(c + "supplemental/windowsZones.json", utf8(WINDOWS));
        e.put(c + "supplemental/subdivisionContainment.json", utf8("{\"supplemental\": {\"subdivisionContainment\": "
                + "{\"QM\": {\"_contains\": [\"qm01\", \"qm02\"]}}}}\n"));
        String n = "cldr/cldr-numbers-full/";
        e.put(n + "LICENSE", utf8(TinySnapshot.CLDR_LICENSE));
        e.put(n + "package.json", utf8("{\"name\": \"cldr-numbers-full\", \"version\": \"49.0.0\"}\n"));
        e.put(n + "main/en/currencies.json", utf8(currencies("en", m("EUR", new String[]{"Euro", "€", "€"},
                "QMX", new String[]{"Qum Mark", "QMX"}, "JPY", new String[]{"Japanese Yen", "¥", "¥"},
                "QNF", new String[]{"Nordian Fund"}, "XPP", new String[]{"Pelagian Pound", "XPP", "£"},
                "XRR", new String[]{"Rivian Real"}, "USD", new String[]{"US Dollar", "$", "$"},
                "XXX", new String[]{"Unknown Currency", "¤"}, "MAD", new String[]{"Moroccan Dirham", "MAD"}))));
        e.put(n + "main/ru/currencies.json", utf8(currencies("ru", m("EUR", new String[]{"евро", "€"},
                "JPY", new String[]{"японская иена", "¥"}, "USD", new String[]{"доллар США", "$"}))));

        // IANA tz
        String z = "tzdata/zoneinfo/";
        e.put(z + "zone.tab", utf8("""
                # tiny zone.tab
                QM\t+5230+01322\tEurope/Berlin\tmost of Qumland
                QM\t+4757+00841\tEurope/Busingen\tBusingen
                QM\t+4457+03406\tEurope/Simferopol
                QN\t+353916+1394441\tAsia/Tokyo
                QP\t-3652+17446\tPacific/Auckland
                QP\t-1400+17100\tPacific/Qumtest
                QR\t+0627+00324\tAfrica/Lagos
                QT\t-720041+0023206\tAntarctica/Troll
                EH\t+2709-01312\tAfrica/El_Aaiun
                """));
        e.put(z + "zone1970.tab", utf8("# tiny\n"));
        e.put(z + "iso3166.tab", utf8("# tiny\n"));
        e.put(z + "tzdata.zi", utf8("""
                # version 2026f
                # redo posix_only
                L Europe/Berlin Europe/Old_Berlin
                L Europe/Berlin Europe/Busingen
                L Asia/Tokyo Japan
                L Africa/El_Aaiun Africa/Old_Aaiun
                L Europe/Simferopol Europe/Old_Simferopol
                """));
        T cet = new T(3600, false, "CET");
        e.put(z + "Europe/Berlin", tzif("CET-1CEST,M3.5.0,M10.5.0/3", cet));
        e.put(z + "Europe/Simferopol", tzif("MSK-3", new T(10800, false, "MSK")));
        e.put(z + "Asia/Tokyo", tzif("JST-9", new T(32400, false, "JST")));
        e.put(z + "Pacific/Auckland", tzif("NZST-12NZDT,M9.5.0,M4.1.0/3", new T(43200, false, "NZST")));
        // таблица переходов: +12 → +13 (2025-07-01) → +14 (2026-01-01), затем правило конца файла — то же +14
        e.put(z + "Pacific/Qumtest", tzif(new long[]{utc("2025-07-01T00:00:00"), utc("2026-01-01T00:00:00")}, new int[]{1, 2},
                List.of(new T(43200, false, "+12"), new T(46800, false, "+13"), new T(50400, false, "+14")), "<+14>-14"));
        e.put(z + "Africa/Lagos", tzif("WAT-1", new T(3600, false, "WAT")));
        e.put(z + "Antarctica/Troll", tzif("<+00>0<+02>-2,M3.5.0/1,M10.5.0/3", new T(0, false, "+00")));
        e.put(z + "Africa/El_Aaiun", tzif("<+01>-1", new T(3600, false, "+01")));
        e.put("tzdata/LICENSE", utf8("Apache Software License 2.0 (test)\n"));
        e.put("tzdata/LICENSE_APACHE", utf8("Apache License (test)\n"));

        // iso-codes
        e.put("iso-codes/iso639-3.json", utf8(ISO_639));
        e.put("iso-codes/iso3166-3.json", utf8(ISO_3166_3));
        e.put("iso-codes/ru/iso639-3.mo", mo(Map.of("Qizish", "кизский", "German", "немецкий (ISO)")));
        e.put("iso-codes/ru/iso3166-3.mo", mo(Map.of("Old Qumland", "Старая Кумландия", "Xland", "Xland")));
        e.put("iso-codes/COPYRIGHT.txt", utf8("COPYRIGHT (test) — LGPL 2.1 or any later version\n"));
        e.put("iso-codes/LICENSE.txt", utf8("GNU LESSER GENERAL PUBLIC LICENSE (test)\n"));

        // holidays
        e.put("holidays/holidays.csv", utf8(holidays()));
        e.put("holidays/countries.csv", utf8("country,alpha3,default_language,supported_languages,rows\n"
                + "EH,ESH,,,18\nQM,QMA,de,de en_US,18\nQN,QNA,en_US,en_US ru,20\nQP,QPA,,,18\nQR,QRA,,,18\nQT,QTA,,,18\n"));
        e.put("holidays/LICENSE", utf8("MIT License (test)\n\nCopyright (c) holidays test\n"));
        e.put("SHA256SUMS", utf8("0".repeat(64) + "  fetch.json\n"));
        return e;
    }

    /** Дата для тестов. */
    static LocalDate d(String s) {
        return LocalDate.parse(s);
    }
}
