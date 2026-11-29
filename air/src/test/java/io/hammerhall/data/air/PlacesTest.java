package io.hammerhall.data.air;

import io.hammerhall.data.air.load.NetworkModule;
import io.hammerhall.data.air.world.AirportCountries;
import io.hammerhall.data.air.world.Markets;
import io.hammerhall.data.air.world.World;
import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.io.Json;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Страна, рынок и город аэропорта: на крошечной выгрузке и крошечном «Мире» ({@link TinyDump}) — особые случаи
 * поиска города и независимый пересчёт по всем аэропортам; правило рынка; ресурс кодов стран — против справочника
 * генератора, когда тот рядом ({@code air/gen/airports_data.dat} или {@code -Dair.gen=ПАПКА}).
 */
class PlacesTest {
    @TempDir
    static Path tmp;
    static Path full;
    static Release.Result result;
    static Map<String, Map<String, String>> airports;

    @BeforeAll
    static void build() throws IOException {
        full = tmp.resolve("full");
        result = Cli.run(TinyDump.oneFile(), SelectionTest.opts("full", full));
        airports = new LinkedHashMap<>();
        for (Map<String, String> r : rows(full.resolve("airports.tsv.gz"))) airports.put(r.get("airport_code"), r);
    }

    static List<Map<String, String>> rows(Path gz) throws IOException {
        List<Map<String, String>> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(gz)),
                StandardCharsets.UTF_8))) {
            String[] h = r.readLine().split("\t", -1);
            for (String l; (l = r.readLine()) != null; ) {
                String[] f = l.split("\t", -1);
                Map<String, String> m = new LinkedHashMap<>();
                for (int i = 0; i < h.length; i++) m.put(h[i], f[i]);
                out.add(m);
            }
        }
        return out;
    }

    @Test
    void selfCheckPasses() {
        assertTrue(result.ok(), result.report().render());
    }

    @Test
    void newColumnsAreAppended() throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(
                Files.newInputStream(full.resolve("airports.tsv.gz"))), StandardCharsets.UTF_8))) {
            assertEquals("airport_code\tname_en\tname_ru\tcity_en\tcity_ru\tcountry_en\tcountry_ru\tlongitude\tlatitude"
                    + "\ttimezone\tcountry_code\tmarket\tcity_id\tcity_km", r.readLine(), "поля первого выпуска — на своих местах");
        }
    }

    @Test
    void countryAndMarket() {
        assertEquals("RUS", airports.get("SVO").get("country_code"));
        assertEquals("EUR", airports.get("SVO").get("market"));
        assertEquals("LAM", airports.get("AEP").get("market"));
        assertEquals("America/Argentina/Buenos_Aires", airports.get("AEP").get("timezone"), "каноническое имя пояса — как есть");
        assertEquals("Asia/Ho_Chi_Minh", airports.get("SGN").get("timezone"));
        assertEquals("ASI", airports.get("SGN").get("market"));
        assertEquals("ATA", airports.get("TNM").get("country_code"), "страна «Мира» без рынка");
        assertEquals("", airports.get("TNM").get("market"));
        assertEquals("", airports.get("CUR").get("country_code"), "страны нет в «Мире»");
        assertEquals("", airports.get("CUR").get("market"));
        assertEquals("", airports.get("CUR").get("city_id"));
        for (Map.Entry<String, Map<String, String>> a : airports.entrySet()) {
            TinyDump.Airport t = TinyDump.airport(a.getKey());
            assertEquals(t.market() == null ? "" : t.market(), a.getValue().get("market"), a.getKey());
        }
        for (String x : NetworkModule.EXCLUDED_AIRPORTS) assertTrue(!airports.containsKey(x), x);
        assertEquals(40, NetworkModule.EXCLUDED_AIRPORTS.size());
    }

    /** Особые случаи поиска города (см. {@link TinyDump#worldCities}). */
    @Test
    void cityCases() {
        assertEquals("101", airports.get("SVO").get("city_id"), "то же название дальше другого города — по названию");
        assertEquals("30", airports.get("SVO").get("city_km"));
        assertEquals("103", airports.get("LED").get("city_id"), "совпало русское название, регистр другой");
        assertEquals("106", airports.get("FRA").get("city_id"), "то же название дальше 50 км — ближайший");
        assertEquals("", airports.get("MUC").get("city_id"), "городов в 50 км нет");
        assertEquals("", airports.get("MUC").get("city_km"));
        assertEquals("108", airports.get("JFK").get("city_id"), "равное расстояние — меньший id");
        assertEquals("111", airports.get("YYZ").get("city_id"), "город другой страны ближе — не берётся");
        assertEquals("112", airports.get("GRU").get("city_id"), "название совпало без учёта диакритики");
        assertEquals("114", airports.get("AEP").get("city_id"), "русское название — без учёта комбинируемого ударения");
        assertEquals("", airports.get("TNM").get("city_id"));
    }

    /** Независимый пересчёт города всех аэропортов перебором по городам крошечного «Мира». */
    @Test
    void cityOfEveryAirportByBruteForce() throws IOException {
        List<Map<String, String>> cities = rows(TinyDump.cities());
        Map<String, String> iso3 = new HashMap<>();
        for (String[] k : TinyDump.COUNTRIES) iso3.put(k[2], k[0]);
        int named = 0, nearest = 0;
        for (Map<String, String> a : airports.values()) {
            String cc = iso3.get(a.get("country_en"));
            double lat = Double.parseDouble(a.get("latitude")), lon = Double.parseDouble(a.get("longitude"));
            double[] best = null, bestName = null;
            for (Map<String, String> c : cities) {
                if (!c.get("country_code").equals(cc)) continue;
                double d = GeoMath.haversineKm(lat, lon, Double.parseDouble(c.get("latitude")), Double.parseDouble(c.get("longitude")));
                if (d > 50) continue;
                double[] v = {d, Integer.parseInt(c.get("id"))};
                if (best == null || d < best[0] || d == best[0] && v[1] < best[1]) best = v;
                boolean same = fold(c.get("name")).equals(fold(a.get("city_en")))
                        || !c.get("name_ru").isEmpty() && fold(c.get("name_ru")).equals(fold(a.get("city_ru")));
                if (same && (bestName == null || d < bestName[0] || d == bestName[0] && v[1] < bestName[1])) bestName = v;
            }
            double[] pick = bestName != null ? bestName : best;
            if (bestName != null) named++;
            else if (best != null) nearest++;
            String id = pick == null ? "" : Integer.toString((int) pick[1]);
            String km = pick == null ? "" : trim(new BigDecimal(pick[0]).setScale(1, RoundingMode.HALF_EVEN).toPlainString());
            assertEquals(id, a.get("city_id"), a.get("airport_code"));
            assertEquals(km, a.get("city_km"), a.get("airport_code"));
        }
        assertTrue(named > 15 && nearest >= 3, "по названию " + named + ", ближайший " + nearest);
    }

    /** Без регистра и диакритики: NFD, без знаков категории M, нижний регистр. */
    private static String fold(String s) {
        StringBuilder b = new StringBuilder();
        String d = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        for (int i = 0; i < d.length(); ) {
            int cp = d.codePointAt(i);
            int t = Character.getType(cp);
            if (t != Character.NON_SPACING_MARK && t != Character.COMBINING_SPACING_MARK && t != Character.ENCLOSING_MARK) {
                b.appendCodePoint(cp);
            }
            i += Character.charCount(cp);
        }
        return b.toString().toLowerCase(Locale.ROOT);
    }

    private static String trim(String s) {
        return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s;
    }

    @Test
    @SuppressWarnings("unchecked")
    void manifestCounts() throws IOException {
        Map<String, Object> m = (Map<String, Object>) Json.parse(Files.readString(full.resolve("manifest.json")));
        Map<String, Object> p = (Map<String, Object>) m.get("airports_places");
        assertEquals((long) airports.size(), p.get("airports"));
        assertEquals(3L, p.get("no_city"), "MUC, TNM, CUR");
        assertEquals(3L, p.get("city_nearest"), "FRA, JFK, YYZ");
        assertEquals((long) airports.size() - 6, p.get("city_by_name"));
        assertEquals((long) airports.size() - 1, p.get("country_code"), "кроме CUR");
        assertEquals((long) airports.size() - 2, p.get("market"), "кроме TNM и CUR");
        Map<String, Object> net = (Map<String, Object>) m.get("network");
        assertEquals((long) airports.size(), net.get("airports"), "в маршрутах — все аэропорты крошечной выгрузки");
        assertEquals(2L, net.get("without_market"), "Антарктида и Нидерландские Антилы");
        List<Map<String, Object>> in = (List<Map<String, Object>>) m.get("inputs");
        assertEquals(List.of("demo-20250901-2y.sql.gz", "cities.tsv.gz", "countries.tsv.gz"),
                in.stream().map(x -> x.get("name")).toList());
    }

    /** Рынок страны — по части света и подрегиону ООН (то же правило, что у отбора сети генератора). */
    @Test
    void marketRule() {
        assertEquals("EUR", Markets.of("Europe", "Eastern Europe"));
        assertEquals("NAM", Markets.of("North America", "Northern America"));
        assertEquals("LAM", Markets.of("North America", "Central America"));
        assertEquals("LAM", Markets.of("North America", "Caribbean"));
        assertEquals("LAM", Markets.of("South America", "South America"));
        assertEquals("PAC", Markets.of("Oceania", "Australasia"));
        assertEquals("AFR", Markets.of("Africa", "Northern Africa"));
        assertEquals("FEA", Markets.of("Asia", "Eastern Asia"));
        assertEquals("ASI", Markets.of("Asia", "Western Asia"));
        assertEquals("ASI", Markets.of("Asia", "South-Eastern Asia"));
        assertNull(Markets.of("Antarctica", "Outlying Oceania"));
        assertNull(Markets.of("Antarctica", null));
        assertNull(Markets.of((World.Country) null));
        assertEquals(7, Markets.ALL.size());
    }

    /** Ресурс кодов стран аэропортов: все аэропорты справочника демобазы, по порядку; поправка ACF; исключённые — в нём. */
    @Test
    void airportCountriesResource() {
        Map<String, String> src = AirportCountries.source();
        assertEquals(5501, src.size());
        assertEquals("CH", src.get("ACF"), "в справочнике генератора — как есть");
        assertEquals("CN", AirportCountries.of("ACF"), "поправка");
        assertEquals("CH", AirportCountries.of("ZRH"));
        assertEquals("AN", AirportCountries.of("CUR"));
        assertNull(AirportCountries.of("ZZZ"));
        for (String x : NetworkModule.EXCLUDED_AIRPORTS) assertTrue(src.containsKey(x), x);
    }

    /** Папка генератора демобазы ({@code -Dair.gen}, иначе {@code air/gen}); нет — {@code null}. */
    static Path generatorDir() {
        String p = System.getProperty("air.gen");
        Path dir = p != null && !p.isBlank() ? Path.of(p) : Cli.dataDir(new AirDataset()).resolve("gen");
        return Files.isDirectory(dir) ? dir : null;
    }

    /** Аэропорты, убранные из справочника генератора по правилам публичных текстов ({@code air/gen/NOTICE.md}). */
    static final List<String> REMOVED_FROM_GENERATOR = List.of("DAN", "DNV", "GFR", "LKG", "RGA", "RVE", "RVT", "SON");

    /**
     * Ресурс — колонки 1 и 4 справочника демобазы до правок; справочник генератора ({@code air/gen/airports_data.dat})
     * — те же пары без {@link NetworkModule#EXCLUDED_AIRPORTS} и {@link #REMOVED_FROM_GENERATOR}. Справочника рядом нет
     * — сверять не с чем (тест проходит: пропуск в CI — провал).
     */
    @Test
    void resourceMatchesGeneratorAirports() throws IOException {
        Path dir = generatorDir();
        Path dat = dir == null ? null : dir.resolve("airports_data.dat");
        if (dat == null || !Files.isRegularFile(dat)) {
            System.out.println("PlacesTest: нет справочника генератора (air/gen/airports_data.dat, -Dair.gen) — сверять ресурс не с чем");
            return;
        }
        Map<String, String> want = new java.util.TreeMap<>(AirportCountries.source());
        for (String x : NetworkModule.EXCLUDED_AIRPORTS) assertTrue(want.remove(x) != null, x);
        for (String x : REMOVED_FROM_GENERATOR) assertTrue(want.remove(x) != null, x);
        Map<String, String> gen = new java.util.TreeMap<>();
        for (String l : Files.readAllLines(dat, StandardCharsets.UTF_8)) {
            String[] f = l.split("\t", -1);
            gen.put(f[0], f[3]);
        }
        assertEquals(want, gen);
    }

    /**
     * Рынок по правилу набора — тот же, что у сети генератора ({@code hh/network.tsv}: код аэропорта, страна, рынок),
     * по странам настоящего «Мира». Нет сети генератора или «Мира» — сверять не с чем.
     */
    @Test
    void marketMatchesGeneratorNetwork() throws IOException {
        Path dir = generatorDir();
        Path net = dir == null ? null : dir.resolve("hh").resolve("network.tsv");
        Path countries = Cli.inputPath(new AirDataset(), AirDataset.COUNTRIES, Map.of());
        if (net == null || !Files.isRegularFile(net) || countries.equals(TinyDump.countries()) || !Files.isRegularFile(countries)) {
            System.out.println("PlacesTest: нет сети генератора (air/gen/hh/network.tsv) или стран «Мира» — сверять рынки не с чем");
            return;
        }
        World w = World.read(Cli.inputPath(new AirDataset(), AirDataset.CITIES, Map.of()), countries);
        List<String> lines = Files.readAllLines(net, StandardCharsets.UTF_8);
        assertEquals("code\tcountry2\tmarket\thub\ttraffic\twhy", lines.getFirst());
        int n = 0;
        for (String l : lines.subList(1, lines.size())) {
            String[] f = l.split("\t", -1);
            assertEquals(f[1], AirportCountries.of(f[0]), f[0] + ": страна");
            assertEquals(f[2], Markets.of(w.country(f[1])), f[0] + ": рынок");
            n++;
        }
        assertTrue(n >= 300, "аэропортов сети " + n);
    }
}
