package io.hammerhall.data.core.geo;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * Справочник аэропортов {@code airports.tsv.gz} из выпуска {@code air-data-v1} (MIT © 2025 Postgres Professional):
 * поля {@link #COLUMNS} — по заголовку, в любом порядке; другие поля файла (у пересобранного выпуска — ещё страна,
 * рынок и город «Мира») не читаются. Для повторяемости — sha256 разжатого содержимого (он же {@code sha256_tsv} в
 * манифесте авиа).
 */
public final class Airports {
    /** sha256 содержимого {@code airports.tsv.gz} выпуска {@code air-data-v1} (как в его манифесте). */
    public static final String AIR_DATA_V1_SHA256_TSV = "97cc510bc0c24e7eb14abf0c44b9f0cae875e4bcec66cf8cf46e2d0eca89aa10";

    public record Airport(String code, String nameEn, String nameRu, String cityEn, String cityRu, String countryEn,
                          String countryRu, double lon, double lat, String timezone) {
    }

    /** Поля, которые читаются (в порядке полей {@link Airport}); в файле — по заголовку, в любом порядке. */
    public static final List<String> COLUMNS = List.of("airport_code", "name_en", "name_ru", "city_en", "city_ru",
            "country_en", "country_ru", "longitude", "latitude", "timezone");

    private final List<Airport> airports;
    private final String sha256Tsv;

    private Airports(List<Airport> airports, String sha256Tsv) {
        this.airports = airports;
        this.sha256Tsv = sha256Tsv;
    }

    public static Airports load(Path gz) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        List<Airport> out = new ArrayList<>();
        try (InputStream in = new DigestInputStream(new GZIPInputStream(Files.newInputStream(gz), 1 << 16), md);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String header = r.readLine();
            if (header == null) throw new IOException(gz + ": нет заголовка");
            List<String> h = List.of(header.split("\t", -1));
            int[] c = new int[COLUMNS.size()];
            for (int i = 0; i < c.length; i++) {
                c[i] = h.indexOf(COLUMNS.get(i));
                if (c[i] < 0 || h.lastIndexOf(COLUMNS.get(i)) != c[i]) {
                    throw new IOException(gz + ": в заголовке нужно ровно одно поле " + COLUMNS.get(i) + ": " + header);
                }
            }
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.split("\t", -1);
                if (f.length != h.size()) throw new IOException(gz + ": полей " + f.length + " (в заголовке " + h.size() + ") в «" + line + "»");
                out.add(new Airport(f[c[0]], f[c[1]], f[c[2]], f[c[3]], f[c[4]], f[c[5]], f[c[6]], Double.parseDouble(f[c[7]]),
                        Double.parseDouble(f[c[8]]), f[c[9]]));
            }
            // дочитать хвост для хеша (readLine мог не дойти до конца буфера — дочитываем поток)
            while (in.read() >= 0) {
                // ничего
            }
        }
        return new Airports(List.copyOf(out), HexFormat.of().formatHex(md.digest()));
    }

    public List<Airport> all() {
        return airports;
    }

    public List<Airport> inCountry(String countryEn) {
        List<Airport> out = new ArrayList<>();
        for (Airport a : airports) if (a.countryEn().equals(countryEn)) out.add(a);
        return out;
    }

    public String sha256Tsv() {
        return sha256Tsv;
    }
}
