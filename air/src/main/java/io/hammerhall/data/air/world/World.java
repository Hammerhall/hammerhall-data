package io.hammerhall.data.air.world;

import io.hammerhall.data.core.geo.GeoMath;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Страны и города набора «Мир» — входы сборки ({@code countries.tsv.gz} и {@code cities.tsv.gz} выпуска
 * {@code wld-data-v1}): TSV с заголовком, поля — по имени. У стран нужны {@code code} (ISO 3166-1 alpha-3),
 * {@code code2} (alpha-2), {@code continent}, {@code region}; у городов — {@code id} (geonameid), {@code name},
 * {@code name_ru}, {@code country_code}, {@code latitude}, {@code longitude}; прочие поля не читаются. Для повторяемости
 * — sha256 разжатого содержимого каждого файла ({@code sha256_tsv}, как в манифесте «Мира»).
 *
 * <p>Город аэропорта — {@link #city}: расстояние — {@link GeoMath#haversineKm} (по большому кругу, {@link StrictMath}).
 */
public final class World {
    public static final String CITIES_FILE = "cities.tsv.gz";
    public static final String COUNTRIES_FILE = "countries.tsv.gz";
    /** Город аэропорта — не дальше стольких километров. */
    public static final double MAX_KM = 50.0;
    /**
     * Полоса широт для поиска: расстояние по большому кругу не меньше дуги разности широт, так что город дальше
     * {@code km / (π R / 180)} градусов по широте не ближе {@code km} — с запасом.
     */
    static final double DEG_PER_KM = 180.0 / (StrictMath.PI * GeoMath.EARTH_RADIUS_KM);

    /** Страна «Мира»: коды ISO, часть света (GeoNames), подрегион ООН (по-английски). */
    public record Country(String code, String code2, String continent, String region) {
    }

    /** Города одной страны по возрастанию широты (затем id); названия — для сравнения ({@link #fold}). */
    private record Cities(int[] id, double[] lat, double[] lon, String[] name, String[] nameRu) {
    }

    /** Как найден город аэропорта. */
    public enum How {
        /** Совпало название (по-английски или по-русски): ближайший из таких. */
        NAME,
        /** Названия не совпали: ближайший город страны. */
        NEAREST
    }

    /** Город аэропорта: id, расстояние, км (как посчитано, без округления), как найден. */
    public record City(int id, double km, How how) {
    }

    private final Map<String, Country> byCode2;
    private final Map<String, Cities> cities;
    private final int cityCount;
    private final String citiesSha256Tsv, countriesSha256Tsv;

    private World(Map<String, Country> byCode2, Map<String, Cities> cities, int cityCount, String citiesSha256Tsv,
                  String countriesSha256Tsv) {
        this.byCode2 = byCode2;
        this.cities = cities;
        this.cityCount = cityCount;
        this.citiesSha256Tsv = citiesSha256Tsv;
        this.countriesSha256Tsv = countriesSha256Tsv;
    }

    /** Страна по коду ISO 3166-1 alpha-2; нет в «Мире» — {@code null}. */
    public Country country(String code2) {
        return code2 == null ? null : byCode2.get(code2);
    }

    /** Страны по alpha-2 (в порядке файла). */
    public Map<String, Country> countries() {
        return Collections.unmodifiableMap(byCode2);
    }

    public int cityCount() {
        return cityCount;
    }

    public String citiesSha256Tsv() {
        return citiesSha256Tsv;
    }

    public String countriesSha256Tsv() {
        return countriesSha256Tsv;
    }

    /** Знаки, которые снимаются с букв при сравнении названий (общая категория Unicode M: Mn, Mc, Me). */
    private static final java.util.regex.Pattern MARKS = java.util.regex.Pattern.compile("\\p{M}+");

    /**
     * Название для сравнения без учёта регистра и диакритики: разложение NFD, без комбинируемых знаков (категория
     * Unicode M), затем {@code toLowerCase(Locale.ROOT)} — «Medellín» = «medellin», «Ёлки» = «елки»; пусто —
     * {@code null}.
     */
    static String fold(String s) {
        if (s == null) return null;
        String f = MARKS.matcher(Normalizer.normalize(s, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
        return f.isBlank() ? null : f;
    }

    /**
     * Город аэропорта среди городов страны {@code iso3}: среди городов с тем же названием (город аэропорта по-английски
     * = {@code cities.name} или по-русски = {@code cities.name_ru}, без учёта регистра и диакритики, {@link #fold}) —
     * ближайший не дальше
     * {@link #MAX_KM}; такого нет — ближайший город страны не дальше {@link #MAX_KM}; при равных расстояниях — меньший
     * id. Нет страны или все города дальше — {@code null}.
     */
    public City city(String iso3, double lat, double lon, String cityEn, String cityRu) {
        Cities c = iso3 == null ? null : cities.get(iso3);
        if (c == null) return null;
        String en = fold(cityEn), ru = fold(cityRu);
        double band = MAX_KM * DEG_PER_KM * 1.01 + 1e-9;
        int i = lowerBound(c.lat(), lat - band);
        int bestName = -1, best = -1;
        double bestNameKm = 0, bestKm = 0;
        for (; i < c.lat().length && c.lat()[i] <= lat + band; i++) {
            double d = GeoMath.haversineKm(lat, lon, c.lat()[i], c.lon()[i]);
            if (d > MAX_KM) continue;
            if (best < 0 || d < bestKm || (d == bestKm && c.id()[i] < c.id()[best])) {
                best = i;
                bestKm = d;
            }
            boolean named = (en != null && en.equals(c.name()[i])) || (ru != null && ru.equals(c.nameRu()[i]));
            if (named && (bestName < 0 || d < bestNameKm || (d == bestNameKm && c.id()[i] < c.id()[bestName]))) {
                bestName = i;
                bestNameKm = d;
            }
        }
        if (bestName >= 0) return new City(c.id()[bestName], bestNameKm, How.NAME);
        return best < 0 ? null : new City(c.id()[best], bestKm, How.NEAREST);
    }

    private static int lowerBound(double[] a, double v) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid] < v) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    // ---------------------------------------------------------------- чтение

    /** Разжатый TSV: заголовок и строки (поля через табуляцию), sha256 содержимого. */
    private interface Rows {
        void header(String file, List<String> h) throws IOException;

        void row(String file, int line, String[] f) throws IOException;
    }

    private static String readTsv(Path gz, String what, Rows rows) throws IOException {
        if (!Files.isRegularFile(gz)) throw new IOException("нет " + what + " (из wld-data-v1): " + gz);
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        String name = gz.getFileName().toString();
        try (InputStream raw = Files.newInputStream(gz);
             DigestInputStream in = new DigestInputStream(new GZIPInputStream(raw, 1 << 16), md);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8.newDecoder()
                     .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)), 1 << 16)) {
            String header = r.readLine();
            if (header == null) throw new IOException(name + ": нет заголовка");
            List<String> h = List.of(header.split("\t", -1));
            rows.header(name, h);
            int line = 1;
            for (String s; (s = r.readLine()) != null; ) {
                line++;
                String[] f = s.split("\t", -1);
                if (f.length != h.size()) throw new IOException(name + ":" + line + ": полей " + f.length + ", в заголовке " + h.size());
                rows.row(name, line, f);
            }
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static int[] columns(String file, List<String> h, String... want) throws IOException {
        int[] idx = new int[want.length];
        for (int i = 0; i < want.length; i++) {
            idx[i] = h.indexOf(want[i]);
            if (idx[i] < 0) throw new IOException(file + ": в заголовке нужны " + List.of(want) + ", есть " + h);
        }
        return idx;
    }

    /** Прочитать страны и города «Мира»; ошибка — с именем файла и номером строки. */
    public static World read(Path citiesGz, Path countriesGz) throws IOException {
        Map<String, Country> byCode2 = new LinkedHashMap<>();
        Map<String, Country> byCode = new HashMap<>();
        int[][] cc = new int[1][];
        String countriesSha = readTsv(countriesGz, "стран «Мира» " + COUNTRIES_FILE, new Rows() {
            @Override
            public void header(String file, List<String> h) throws IOException {
                cc[0] = columns(file, h, "code", "code2", "continent", "region");
            }

            @Override
            public void row(String file, int line, String[] f) throws IOException {
                int[] c = cc[0];
                Country k = new Country(f[c[0]], f[c[1]], f[c[2]], f[c[3]].isEmpty() ? null : f[c[3]]);
                if (byCode2.put(k.code2(), k) != null || byCode.put(k.code(), k) != null) {
                    throw new IOException(file + ":" + line + ": страна дважды: " + k.code() + " " + k.code2());
                }
            }
        });
        Map<String, List<Object[]>> acc = new HashMap<>();
        int[][] ci = new int[1][];
        int[] count = {0};
        String citiesSha = readTsv(citiesGz, "городов «Мира» " + CITIES_FILE, new Rows() {
            @Override
            public void header(String file, List<String> h) throws IOException {
                ci[0] = columns(file, h, "id", "name", "name_ru", "country_code", "latitude", "longitude");
            }

            @Override
            public void row(String file, int line, String[] f) throws IOException {
                int[] c = ci[0];
                int id;
                double la, lo;
                try {
                    id = Integer.parseInt(f[c[0]]);
                    la = Double.parseDouble(f[c[4]]);
                    lo = Double.parseDouble(f[c[5]]);
                } catch (NumberFormatException e) {
                    throw new IOException(file + ":" + line + ": id, широта, долгота — числа: " + String.join("\t", f));
                }
                acc.computeIfAbsent(f[c[3]], k -> new ArrayList<>()).add(new Object[]{id, la, lo, fold(f[c[1]]), fold(f[c[2]])});
                count[0]++;
            }
        });
        Map<String, Cities> byCountry = new HashMap<>();
        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (Map.Entry<String, List<Object[]>> e : acc.entrySet()) {
            List<Object[]> l = e.getValue();
            l.sort((a, b) -> {
                int k = Double.compare((double) a[1], (double) b[1]);
                return k != 0 ? k : Integer.compare((int) a[0], (int) b[0]);
            });
            int n = l.size();
            int[] id = new int[n];
            double[] lat = new double[n], lon = new double[n];
            String[] nm = new String[n], ru = new String[n];
            for (int i = 0; i < n; i++) {
                Object[] x = l.get(i);
                id[i] = (int) x[0];
                if (!ids.add(id[i])) throw new IOException(CITIES_FILE + ": город дважды: " + id[i]);
                lat[i] = (double) x[1];
                lon[i] = (double) x[2];
                nm[i] = (String) x[3];
                ru[i] = (String) x[4];
            }
            byCountry.put(e.getKey(), new Cities(id, lat, lon, nm, ru));
        }
        return new World(byCode2, byCountry, count[0], citiesSha, countriesSha);
    }
}
