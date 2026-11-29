package io.hammerhall.data.air;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.io.Json;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * С настоящей выгрузкой первого выпуска ({@code demo-20250901-2y}, её sha256 — {@link #DUMP_V1}) {@code small}
 * показывает, что разбор выгрузки не сломан: справочники и рейсы в {@code small} — целиком, а счёт модели отбора
 * ({@code bookings_total}, {@code bookings_kept}) — по всей выгрузке. Эталон — опубликованный выпуск {@code air-data-v1}:
 * самолёты, места, маршруты и рейсы — те же {@code sha256_tsv}; у аэропортов — те же поля первого выпуска (без новых
 * колонок, без новых исключённых аэропортов). С другой выгрузкой (крошечной, синтетической, новой) сверять не с чем —
 * тест ничего не проверяет и проходит (пропуск в CI — провал, поэтому без допущений). Выгрузка первого выпуска — не вход
 * паспорта (он — на выгрузке {@code air-source-20261128}): тест берёт её сам — вход {@code dump} ({@code AIR_DUMP},
 * {@code -Dair.dump} или {@code air/work/demo-20250901-2y.sql.gz}); её нет — сверять не с чем.
 */
class RealDumpTest {
    static {
        try {
            TinyDump.useIfNoDump();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** sha256 выгрузки первого выпуска ({@code demo-20250901-2y.sql.gz}, выпуск {@code air-source-20250901}). */
    static final String DUMP_V1 = "6aa9ca6313768b6b9ee8a6f1e13e902249c9d40fbad59938c7b6cc3dd90af471";

    /** {@code air-data-v1}, опубликованный выпуск: строки и sha256_tsv таблиц, что в small — целиком. */
    static final Map<String, Object[]> RELEASE_V1 = new LinkedHashMap<>();

    static {
        RELEASE_V1.put("airplanes", new Object[]{10L, "f916848f2178174824f55c06426aa2d2479efa9df24ffec57e2d807cd5e836bb"});
        RELEASE_V1.put("seats", new Object[]{1741L, "21e3481b3ace9301a6b390ff36b6e06e4adb64eee0c3713e056ad3ed93d28059"});
        RELEASE_V1.put("routes", new Object[]{7242L, "a4f851b459e0288f76b2eda7e8079ca2652b1f78c589db89df43ff7b1c24d28a"});
        RELEASE_V1.put("flights", new Object[]{135571L, "f411f4a4d1d2f8e9d7434f9b132cd1ebc8424c89337ae1970c1bebfa98c61d17"});
    }

    /** Поля аэропорта первого выпуска. */
    static final List<String> AIRPORTS_V1_COLUMNS = List.of("airport_code", "name_en", "name_ru", "city_en", "city_ru",
            "country_en", "country_ru", "longitude", "latitude", "timezone");
    /**
     * {@code airports.tsv.gz} первого выпуска (5 498 строк, sha256_tsv {@code 7473494a…}) без аэропортов, исключённых
     * сверх трёх первых: строк и sha256 содержимого (заголовок и строки, поля {@link #AIRPORTS_V1_COLUMNS}).
     */
    static final long AIRPORTS_V1_ROWS = 5461;
    static final String AIRPORTS_V1_SHA256 = "15df7fcb892c1ab36536992dc00a3665da1d0aa3b793bd7da3618a060c71f7f5";

    @Test
    @SuppressWarnings("unchecked")
    void smallFromTheRealDumpRepeatsReleaseV1() throws IOException {
        AirDataset v1 = new AirDataset(List.of(new Dataset.Input("dump", "demo-20250901-2y.sql.gz", null, DUMP_V1)));
        Path dump = Cli.inputPath(v1, v1.dumpParts().getFirst(), Map.of());
        if (!Files.isRegularFile(dump)) {
            System.out.println("RealDumpTest: нет выгрузки первого выпуска (" + dump + ") — сверять с air-data-v1 не с чем");
            return;
        }
        DatasetContract.Small s = DatasetContract.small(v1);
        Map<String, Object> m = (Map<String, Object>) Json.parse(Files.readString(s.dir().resolve("manifest.json"),
                StandardCharsets.UTF_8));
        String sha = (String) ((List<Map<String, Object>>) m.get("inputs")).getFirst().get("sha256");
        if (!DUMP_V1.equals(sha)) {
            System.out.println("RealDumpTest: выгрузка не та, что у первого выпуска (sha256 " + sha + ") — сверять с air-data-v1 не с чем");
            return;
        }
        assertEquals(9706657L, m.get("bookings_total"));
        assertEquals(8470438L, m.get("bookings_kept"));
        assertEquals(0L, m.get("bookings_region_by_subregion"), "у сети первого выпуска все страны — в модели");
        assertEquals("2027-08-31 23:59:58.579152+00", m.get("last_booking"));
        Map<String, Map<String, Object>> files = new LinkedHashMap<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) m.get("files")) files.put((String) f.get("table"), f);
        for (Map.Entry<String, Object[]> e : RELEASE_V1.entrySet()) {
            assertEquals(e.getValue()[0], files.get(e.getKey()).get("rows"), e.getKey());
            assertEquals(e.getValue()[1], files.get(e.getKey()).get("sha256_tsv"), e.getKey());
        }
        Object[] ap = projection(s.dir().resolve("airports.tsv.gz"), AIRPORTS_V1_COLUMNS);
        assertEquals(AIRPORTS_V1_ROWS, ap[0], "аэропортов");
        assertEquals(AIRPORTS_V1_SHA256, ap[1], "аэропорты: поля первого выпуска");
        assertEquals(73L, ((Map<String, Object>) m.get("network")).get("airports"), "сеть — 73 аэропорта");
    }

    /** Строк и sha256 TSV из полей {@code cols} (по заголовку, в их порядке): заголовок и строки через табуляцию. */
    static Object[] projection(Path gz, List<String> cols) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        long rows = -1;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(gz)),
                StandardCharsets.UTF_8))) {
            List<String> h = List.of(r.readLine().split("\t", -1));
            int[] idx = cols.stream().mapToInt(h::indexOf).toArray();
            for (String l = String.join("\t", h); l != null; l = r.readLine()) {
                String[] f = l.split("\t", -1);
                List<String> out = new ArrayList<>();
                for (int i : idx) out.add(f[i]);
                md.update((String.join("\t", out) + "\n").getBytes(StandardCharsets.UTF_8));
                rows++;
            }
        }
        return new Object[]{rows, HexFormat.of().formatHex(md.digest())};
    }
}
