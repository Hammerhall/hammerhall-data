package io.hammerhall.data.mov.source;

import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.mov.site.StoreCodes;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * Вход «Кременъ» и авиа для синтетики «Свартальвхейма»: коды активации ({@code activation_codes.tsv.gz}), клиенты
 * ({@code customers.tsv.gz}) и города ({@code cities.tsv.gz}) выпуска {@code sto-data-v1}, аэропорты
 * ({@code airports.tsv.gz}) выпуска {@code air-data-v1}. Из клиентов берутся только покупатели кодов (пол, год
 * рождения, организация, город); город покупателя — город World аэропорта его города ({@code cities.airport_code} →
 * {@code airports.city_id}), если такой есть в справочнике городов кинотеатра, иначе — ближайший город справочника той
 * же страны (по координатам города магазина, большой круг). У каждого файла — sha256 разжатого содержимого
 * ({@code sha256_tsv}, как в манифестах наборов) и число строк.
 */
public final class StoreSource {
    private StoreSource() {
    }

    /** Файлы входа. */
    public record Files4(Path codes, Path customers, Path storeCities, Path airports) {
    }

    /** Прочитанный вход: коды с покупателями; суммы и строки файлов — по имени входа. */
    public record Read(StoreCodes codes, Map<String, String> sha256Tsv, Map<String, Long> rows) {
    }

    /**
     * Прочитать вход.
     *
     * @param viewerCities id городов World справочника кинотеатра и их страны (ISO 3166-1 alpha-3) — по порядку
     * @param world        города «Мира» — координаты городов справочника
     */
    public static Read read(Files4 f, int[] viewerCities, String[] viewerCountry, WorldCities world) throws IOException {
        Map<String, String> sums = new LinkedHashMap<>();
        Map<String, Long> rows = new LinkedHashMap<>();
        // города магазина: id → аэропорт, страна, координаты
        Map<Integer, Object[]> sc = new HashMap<>();
        long[] n = new long[1];
        sums.put("store_cities", read(f.storeCities(), List.of("id", "lat", "lon", "airport_code"), c -> {
            sc.put(Integer.parseInt(c[0]), new Object[]{c[3], Double.parseDouble(c[1]), Double.parseDouble(c[2])});
            n[0]++;
        }));
        rows.put("store_cities", n[0]);
        // аэропорты: код → город World, страна
        Map<String, String[]> ap = new HashMap<>();
        n[0] = 0;
        sums.put("airports", read(f.airports(), List.of("airport_code", "country_code", "city_id"), c -> {
            ap.put(c[0], new String[]{c[2], c[1]});
            n[0]++;
        }));
        rows.put("airports", n[0]);
        // справочник кинотеатра: id → страна; координаты — из «Мира»
        Map<Integer, String> viewer = new HashMap<>();
        for (int i = 0; i < viewerCities.length; i++) viewer.put(viewerCities[i], viewerCountry[i]);
        Map<Integer, int[]> cityOf = new HashMap<>(); // город магазина → {город World, 1 — по аэропорту}
        for (Map.Entry<Integer, Object[]> e : sc.entrySet()) {
            String[] a = ap.get((String) e.getValue()[0]);
            String iso3 = a == null ? "RUS" : a[1];
            if (a != null && !a[0].isEmpty() && viewer.containsKey(Integer.parseInt(a[0]))) {
                cityOf.put(e.getKey(), new int[]{Integer.parseInt(a[0]), 1});
                continue;
            }
            double la = (Double) e.getValue()[1], lo = (Double) e.getValue()[2];
            int best = -1;
            double bestKm = 0;
            for (int i = 0; i < viewerCities.length; i++) {
                if (!viewerCountry[i].equals(iso3)) continue;
                double[] xy = world.coords(viewerCities[i]);
                if (xy == null) continue;
                double km = GeoMath.haversineKm(la, lo, xy[0], xy[1]);
                if (best < 0 || km < bestKm || (km == bestKm && viewerCities[i] < viewerCities[best])) {
                    best = i;
                    bestKm = km;
                }
            }
            if (best < 0) throw new IOException("город магазина " + e.getKey() + ": нет города кинотеатра в стране " + iso3);
            cityOf.put(e.getKey(), new int[]{viewerCities[best], 0});
        }
        // коды
        List<String[]> raw = new ArrayList<>();
        sums.put("codes", read(f.codes(), List.of("id", "code", "order_id", "customer_id", "kind", "months", "issued_at",
                "valid_to", "cancelled_at"), raw::add));
        rows.put("codes", (long) raw.size());
        Map<Integer, short[]> buyer = new HashMap<>(); // клиент → {пол, год, организация, город магазина}
        for (String[] c : raw) buyer.put(Integer.parseInt(c[3]), null);
        n[0] = 0;
        sums.put("customers", read(f.customers(), List.of("id", "gender", "birth_year", "city_id", "is_b2b"), c -> {
            n[0]++;
            int id = Integer.parseInt(c[0]);
            if (!buyer.containsKey(id)) return;
            short g = switch (c[1]) {
                case "f" -> 1;
                case "m" -> 0;
                default -> throw new IllegalStateException("клиент " + id + ": пол «" + c[1] + "»");
            };
            buyer.put(id, new short[]{g, c[2].isEmpty() ? 0 : Short.parseShort(c[2]), (short) ("t".equals(c[4]) ? 1 : 0),
                    (short) Integer.parseInt(c[3])});
        }));
        rows.put("customers", n[0]);
        List<StoreCodes.Code> out = new ArrayList<>(raw.size());
        for (String[] c : raw) {
            int cust = Integer.parseInt(c[3]);
            short[] b = buyer.get(cust);
            if (b == null) throw new IOException("код " + c[0] + ": клиента " + cust + " нет в customers");
            int[] city = cityOf.get((int) b[3]);
            if (city == null) throw new IOException("клиент " + cust + ": города " + b[3] + " нет в cities");
            out.add(new StoreCodes.Code(Integer.parseInt(c[0]), c[1], Integer.parseInt(c[2]), cust, StoreCodes.kindIndex(c[4]),
                    Integer.parseInt(c[5]), Long.parseLong(c[6]), Long.parseLong(c[7]), c[8].isEmpty() ? -1 : Long.parseLong(c[8]),
                    (byte) b[0], b[1], b[2] == 1, city[0], city[1] == 1));
        }
        for (int i = 1; i < out.size(); i++) {
            if (out.get(i).id() <= out.get(i - 1).id()) throw new IOException("activation_codes: id не по возрастанию у " + out.get(i).id());
        }
        return new Read(new StoreCodes(out), sums, rows);
    }

    /** TSV.gz с заголовком: нужные поля по порядку {@code cols} — в {@code row}; возврат — sha256 разжатого содержимого. */
    static String read(Path gz, List<String> cols, Consumer<String[]> row) throws IOException {
        String name = gz.getFileName().toString();
        if (!Files.isRegularFile(gz)) throw new IOException("нет входа: " + gz);
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (InputStream raw = Files.newInputStream(gz);
             DigestInputStream in = new DigestInputStream(new GZIPInputStream(raw, 1 << 16), md);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8.newDecoder()
                     .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)), 1 << 16)) {
            String header = r.readLine();
            if (header == null) throw new IOException(name + ": нет заголовка");
            List<String> h = List.of(header.split("\t", -1));
            int[] at = new int[cols.size()];
            for (int i = 0; i < at.length; i++) {
                at[i] = h.indexOf(cols.get(i));
                if (at[i] < 0) throw new IOException(name + ": в заголовке нет " + cols.get(i) + ": " + h);
            }
            int line = 1;
            String[] v = new String[at.length];
            for (String s; (s = r.readLine()) != null; ) {
                line++;
                String[] fl = s.split("\t", -1);
                if (fl.length != h.size()) throw new IOException(name + ":" + line + ": полей " + fl.length + ", в заголовке " + h.size());
                for (int i = 0; i < at.length; i++) v[i] = fl[at[i]];
                try {
                    row.accept(Arrays.copyOf(v, v.length));
                } catch (RuntimeException e) {
                    throw new IOException(name + ":" + line + ": " + e.getMessage(), e);
                }
            }
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(md.digest());
    }
}
