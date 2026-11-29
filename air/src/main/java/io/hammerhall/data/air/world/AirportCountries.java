package io.hammerhall.data.air.world;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Страна аэропорта — код ISO 3166-1 alpha-2 из справочника аэропортов демобазы ({@code airports_data.dat}, колонка 4;
 * MIT © 2025 Postgres Professional): в выгрузке кода страны нет, только названия. Ресурс {@value #RESOURCE} — пары «код
 * аэропорта — код страны» из того файла до правок как есть, по коду аэропорта: в нём и аэропорты, убранные из
 * справочника генератора {@code air/gen}, — так разбирается и выгрузка первого выпуска (тест сверяет ресурс с файлом
 * генератора, когда тот рядом). Поправки к источнику — {@link #FIXES}.
 */
public final class AirportCountries {
    public static final String RESOURCE = "/io/hammerhall/data/air/airport-countries.tsv";

    /**
     * Поправки кода страны: у аэропорта ACF в справочнике генератора код {@code CH}, а страна — China и координаты — в
     * Китае (у остальных аэропортов страны China — {@code CN}).
     */
    public static final Map<String, String> FIXES = Map.of("ACF", "CN");

    private static volatile Map<String, String> loaded;

    private AirportCountries() {
    }

    /** Код аэропорта → код страны ISO 3166-1 alpha-2 как в справочнике генератора (без поправок). */
    public static Map<String, String> source() {
        Map<String, String> m = loaded;
        if (m == null) {
            synchronized (AirportCountries.class) {
                if (loaded == null) loaded = read();
                m = loaded;
            }
        }
        return m;
    }

    /** Код страны аэропорта (alpha-2) с поправками {@link #FIXES}; нет аэропорта в справочнике — {@code null}. */
    public static String of(String airportCode) {
        String fix = FIXES.get(airportCode);
        return fix != null ? fix : source().get(airportCode);
    }

    private static Map<String, String> read() {
        Map<String, String> m = new LinkedHashMap<>();
        try (InputStream in = AirportCountries.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IOException("нет ресурса " + RESOURCE);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String header = r.readLine();
            if (!"airport_code\tcountry2".equals(header)) throw new IOException(RESOURCE + ": заголовок не тот: " + header);
            int line = 1;
            String prev = null;
            for (String s; (s = r.readLine()) != null; ) {
                line++;
                String[] f = s.split("\t", -1);
                if (f.length != 2 || !f[0].matches("[A-Z0-9]{3}") || !f[1].matches("[A-Z]{2}")) {
                    throw new IOException(RESOURCE + ":" + line + ": не «код аэропорта, код страны»: " + s);
                }
                if (prev != null && prev.compareTo(f[0]) >= 0) throw new IOException(RESOURCE + ":" + line + ": не по порядку кодов");
                prev = f[0];
                m.put(f[0], f[1]);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Collections.unmodifiableMap(m);
    }
}
