package io.hammerhall.data.air;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.Dataset;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPOutputStream;

/**
 * Крошечная выгрузка в формате pg_dump (COPY text, gzip) — вместо гигабайтов настоящей: тесты набора идут и без неё;
 * к ней — крошечные страны и города «Мира» ({@link #world}). Названия выдуманы («Airport NN», «City NN»), коды
 * аэропортов — настоящие (страна аэропорта — по справочнику генератора): по два в странах модели, по одному-два в
 * странах, которых модель не знает (регион — по рынку), один — в стране «Мира» без рынка, один — в стране, которой нет в
 * «Мире»; аэропорты с кодами исключённых — с выдуманными названиями. Рейсы — вокруг праздничных окон, брони с
 * билетами, перелётами и талонами; есть брони без билетов и перелёты на несуществующий рейс; номер одного маршрута —
 * пятизначный. Время — с разными смещениями и долями секунды, блоки — не по алфавиту, строки — не по порядку, у рейсов
 * поля в заголовке COPY переставлены; в начале и в конце — команды psql pg_dump 16.10+ ({@code \restrict} …) и
 * {@code SET transaction_timeout} pg_dump 17. Та же выгрузка частями — {@link #parts()}.
 *
 * <p>{@link #model()} — то же в виде значений выпуска, для независимого счёта отбора в тестах.
 */
final class TinyDump {
    private TinyDump() {
    }

    /** Аэропорт: код, страна (как в выгрузке), рынок (ожидаемый), пояс, широта, долгота. */
    record Airport(String code, String country, String market, String zone, double lat, double lon) {
        /** Код страны ISO 3166-1 alpha-3 крошечного «Мира»; страны там нет — {@code null}. */
        String countryCode() {
            for (String[] k : COUNTRIES) if (k[2].equals(country)) return k[0];
            return null;
        }

        /** Подрегион ООН страны в крошечном «Мире»; страны нет или подрегион пуст — {@code null}. */
        String subregion() {
            for (String[] k : COUNTRIES) if (k[2].equals(country)) return k[4].isEmpty() ? null : k[4];
            return null;
        }
    }

    record Flight(int id, String routeNo, long dep, long arr, String depAirport) {
    }

    record Ticket(String no, String book, List<Integer> flights) {
    }

    record Model(Map<String, Airport> airports, List<Flight> flights, List<String> bookings, List<Ticket> tickets) {
    }

    /** Город «Мира» крошечного набора. */
    record City(int id, String name, String nameRu, String country, double lat, double lon) {
    }

    private static Model model;
    private static Path file, cities, countries;
    private static List<Path> parts;

    /**
     * Аэропорты: код, страна по-английски и по-русски, рынок страны (по правилу набора), пояс, широта, долгота. Страны
     * модели — по два аэропорта; Испания, Бразилия, Аргентина, Вьетнам, Турция, Мексика, ЮАР — регион по подрегиону
     * ООН (у Аргентины и Вьетнама — канонические имена поясов), Беларусь — по коду страны; Антарктида — страна «Мира»
     * без рынка и подрегиона модели, Нидерландские Антилы — страны нет в «Мире»: брони с первым вылетом оттуда не
     * остаются.
     */
    static final String[][] PLACES = {
            {"SVO", "Russia", "Россия", "EUR", "Europe/Moscow", "55.9726", "37.4146"},
            {"LED", "Russia", "Россия", "EUR", "Europe/Moscow", "59.8003", "30.2625"},
            {"FRA", "Germany", "Германия", "EUR", "Europe/Berlin", "50.0333", "8.5706"},
            {"MUC", "Germany", "Германия", "EUR", "Europe/Berlin", "48.3538", "11.7861"},
            {"JFK", "United States", "США", "NAM", "America/New_York", "40.6398", "-74"},
            {"LAX", "United States", "США", "NAM", "America/Los_Angeles", "33.9425", "-118.408"},
            {"PEK", "China", "Китай", "FEA", "Asia/Shanghai", "40.0801", "116.585"},
            {"PVG", "China", "Китай", "FEA", "Asia/Shanghai", "31.1434", "121.805"},
            {"NRT", "Japan", "Япония", "FEA", "Asia/Tokyo", "35.7647", "140.386"},
            {"HND", "Japan", "Япония", "FEA", "Asia/Tokyo", "35.5523", "139.78"},
            {"DEL", "India", "Индия", "ASI", "Asia/Kolkata", "28.5665", "77.1031"},
            {"BOM", "India", "Индия", "ASI", "Asia/Kolkata", "19.0887", "72.8679"},
            {"SCL", "Chile", "Чили", "LAM", "America/Santiago", "-33.393", "-70.7858"},
            {"PUQ", "Chile", "Чили", "LAM", "America/Punta_Arenas", "-53.0026", "-70.8546"},
            {"AKL", "New Zealand", "Новая Зеландия", "PAC", "Pacific/Auckland", "-37.0081", "174.792"},
            {"WLG", "New Zealand", "Новая Зеландия", "PAC", "Pacific/Auckland", "-41.3272", "174.805"},
            {"YYZ", "Canada", "Канада", "NAM", "America/Toronto", "43.6772", "-79.6306"},
            {"YVR", "Canada", "Канада", "NAM", "America/Vancouver", "49.1939", "-123.184"},
            {"MAD", "Spain", "Испания", "EUR", "Europe/Madrid", "40.4936", "-3.5668"},
            {"BCN", "Spain", "Испания", "EUR", "Europe/Madrid", "41.2971", "2.0785"},
            {"GRU", "Brazil", "Бразилия", "LAM", "America/Sao_Paulo", "-23.4356", "-46.4731"},
            {"AEP", "Argentina", "Аргентина", "LAM", "America/Argentina/Buenos_Aires", "-34.5592", "-58.4156"},
            {"SGN", "Vietnam", "Вьетнам", "ASI", "Asia/Ho_Chi_Minh", "10.8188", "106.652"},
            {"TNM", "Antarctica", "Антарктида", null, "Antarctica/South_Pole", "-62.1908", "-58.9867"},
            {"CUR", "Netherlands Antilles", "Нидерландские Антилы", null, "America/Curacao", "12.1889", "-68.9598"},
            {"SAW", "Turkey", "Турция", "ASI", "Europe/Istanbul", "40.8986", "29.3092"},
            {"MEX", "Mexico", "Мексика", "LAM", "America/Mexico_City", "19.4363", "-99.0721"},
            {"JNB", "South Africa", "ЮАР", "AFR", "Africa/Johannesburg", "-26.1392", "28.246"},
            {"MSQ", "Belarus", "Беларусь", "EUR", "Europe/Minsk", "53.8825", "28.0307"}};
    /** Страны «Мира»: code, code2, name, continent, region. */
    static final String[][] COUNTRIES = {
            {"RUS", "RU", "Russia", "Europe", "Eastern Europe"}, {"DEU", "DE", "Germany", "Europe", "Western Europe"},
            {"USA", "US", "United States", "North America", "Northern America"}, {"CHN", "CN", "China", "Asia", "Eastern Asia"},
            {"JPN", "JP", "Japan", "Asia", "Eastern Asia"}, {"IND", "IN", "India", "Asia", "Southern Asia"},
            {"CHL", "CL", "Chile", "South America", "South America"}, {"NZL", "NZ", "New Zealand", "Oceania", "Australasia"},
            {"CAN", "CA", "Canada", "North America", "Northern America"}, {"ESP", "ES", "Spain", "Europe", "Southern Europe"},
            {"BRA", "BR", "Brazil", "South America", "South America"}, {"ARG", "AR", "Argentina", "South America", "South America"},
            {"VNM", "VN", "Vietnam", "Asia", "Southeast Asia"}, {"ATA", "AQ", "Antarctica", "Antarctica", "Outlying Oceania"},
            {"MEX", "MX", "Mexico", "North America", "Central America"}, {"TUR", "TR", "Turkey", "Asia", "Western Asia"},
            {"ZAF", "ZA", "South Africa", "Africa", "Southern Africa"}, {"BLR", "BY", "Belarus", "Europe", "Eastern Europe"}};
    static final String[] OFFSETS = {"+00", "+03", "-05", "+05:30", "-03:30"};
    static final int[] OFFSET_SEC = {0, 10800, -18000, 19800, -12600};
    /** Номер пятизначного маршрута (номера больше 9999 генератор пишет пятью цифрами). */
    static final String FIVE_DIGIT_ROUTE = "PG10000";

    /** Градусов широты на километр по большому кругу (радиус {@code GeoMath.EARTH_RADIUS_KM}). */
    static final double DEG_PER_KM = 180.0 / (Math.PI * io.hammerhall.data.core.geo.GeoMath.EARTH_RADIUS_KM);

    /**
     * Вход набора для тестов: настоящие выгрузка и «Мир», если их пути заданы (или лежат в {@code air/work/}); иначе —
     * крошечные ({@code -Dair.dump}, {@code -Dair.cities}, {@code -Dair.countries}).
     */
    static synchronized void useIfNoDump() throws IOException {
        AirDataset d = new AirDataset();
        boolean real = true;
        for (Dataset.Input in : d.inputs()) {
            Path p = Cli.inputPath(d, in, Map.of());
            real &= Files.isRegularFile(p) && !p.equals(file) && !p.equals(cities) && !p.equals(countries)
                    && (parts == null || !parts.contains(p));
        }
        if (real) return;
        path();
        // выгрузка паспорта — частями: крошечная тоже частями (по байтам, как split), одним файлом — одним
        List<Dataset.Input> want = d.dumpParts();
        if (want.size() == 1) {
            System.setProperty("air." + want.getFirst().name(), file.toString());
        } else {
            if (want.size() != 2) throw new IllegalStateException("крошечная выгрузка — одна или две части, а в паспорте " + want.size());
            List<Path> p = parts();
            for (int i = 0; i < 2; i++) System.setProperty("air." + want.get(i).name(), p.get(i).toString());
        }
        System.setProperty("air.cities", cities.toString());
        System.setProperty("air.countries", countries.toString());
    }

    /** Путь к крошечной выгрузке (пишется один раз на JVM, во временную папку, вместе с «Миром»). */
    static synchronized Path path() throws IOException {
        if (file == null) {
            Path dir = Files.createTempDirectory("air-tiny-dump-");
            Path f = dir.resolve("demo-20250901-2y.sql.gz");
            model = write(f);
            cities = dir.resolve("cities.tsv.gz");
            countries = dir.resolve("countries.tsv.gz");
            writeWorld(cities, countries);
            for (Path p : List.of(f, cities, countries)) p.toFile().deleteOnExit();
            dir.toFile().deleteOnExit();
            file = f;
        }
        return file;
    }

    /** Крошечные города «Мира». */
    static synchronized Path cities() throws IOException {
        path();
        return cities;
    }

    /** Крошечные страны «Мира». */
    static synchronized Path countries() throws IOException {
        path();
        return countries;
    }

    /**
     * Та же выгрузка двумя частями — байты файла {@link #path()}, разрезанные посреди потока gzip (как {@code split
     * -b}): {@code …sql.gz.part-000}, {@code …part-001}.
     */
    static synchronized List<Path> parts() throws IOException {
        if (parts == null) {
            byte[] all = Files.readAllBytes(path());
            Path dir = file.getParent();
            int cut = all.length / 2 + 7;
            Path a = dir.resolve(file.getFileName() + ".part-000"), b = dir.resolve(file.getFileName() + ".part-001");
            Files.write(a, Arrays.copyOfRange(all, 0, cut));
            Files.write(b, Arrays.copyOfRange(all, cut, all.length));
            a.toFile().deleteOnExit();
            b.toFile().deleteOnExit();
            parts = List.of(a, b);
        }
        return parts;
    }

    /**
     * Набор с крошечной выгрузкой одним файлом ({@link #path()}): вход {@code dump} — как у выгрузок одним файлом; опции
     * прогона — {@link SelectionTest#opts}.
     */
    static AirDataset oneFile() throws IOException {
        return new AirDataset(List.of(new Dataset.Input("dump", path().getFileName().toString(), null, sha256(path()))));
    }

    /** Набор с той же выгрузкой двумя частями ({@link #parts()}): входы {@code dump1}, {@code dump2} с их sha256. */
    static AirDataset twoParts() throws IOException {
        List<Dataset.Input> in = new ArrayList<>();
        List<Path> p = parts();
        for (int i = 0; i < p.size(); i++) {
            in.add(new Dataset.Input("dump" + (i + 1), p.get(i).getFileName().toString(), null, sha256(p.get(i))));
        }
        return new AirDataset(in);
    }

    static String sha256(Path f) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static synchronized Model model() throws IOException {
        path();
        return model;
    }

    // ---------------------------------------------------------------- «Мир»

    /** Город в {@code northKm} к северу и {@code eastKm} к востоку от аэропорта (на сфере — приближённо, как задумано). */
    static City near(int id, String name, String nameRu, String country, String airport, double northKm, double eastKm) {
        Airport a = airport(airport);
        double lat = a.lat() + northKm * DEG_PER_KM;
        double lon = a.lon() + eastKm * DEG_PER_KM / Math.cos(Math.toRadians(a.lat()));
        return new City(id, name, nameRu, country, round5(lat), round5(lon));
    }

    static double round5(double v) {
        return Math.round(v * 100_000.0) / 100_000.0;
    }

    static Airport airport(String code) {
        for (String[] p : PLACES) {
            if (p[0].equals(code)) {
                return new Airport(p[0], p[1], p[3], p[4], Double.parseDouble(p[5]), Double.parseDouble(p[6]));
            }
        }
        throw new IllegalArgumentException(code);
    }

    /** Номер аэропорта в {@link #PLACES} с 1 — из него название города («City N»). */
    static int number(String code) {
        for (int i = 0; i < PLACES.length; i++) if (PLACES[i][0].equals(code)) return i + 1;
        throw new IllegalArgumentException(code);
    }

    /**
     * Города: у большинства аэропортов — город с тем же названием в 5–15 км. Особые случаи (их проверяет
     * {@code PlacesTest}): SVO — город с тем же названием дальше другого (берётся по названию); LED — совпало только
     * русское название, в другом регистре; FRA — город с тем же названием дальше 50 км (берётся ближайший); MUC —
     * городов в 50 км нет; JFK — два города на равном расстоянии (берётся меньший id); YYZ — ближе всех город другой
     * страны (не берётся); GRU — название совпало без учёта диакритики («Cïty»), AEP — то же у русского названия
     * (комбинируемое ударение); TNM, CUR — городов нет.
     */
    static List<City> worldCities() {
        List<City> c = new ArrayList<>();
        int id = 1000;
        for (String[] p : PLACES) {
            String code = p[0];
            int n = number(code);
            String iso3 = null;
            for (String[] k : COUNTRIES) if (k[2].equals(p[1])) iso3 = k[0];
            if (iso3 == null || code.equals("TNM")) continue;
            switch (code) {
                case "SVO" -> {
                    c.add(near(101, "City " + n, "Город " + n, iso3, code, 30, 0));
                    c.add(near(102, "Othertown", "Другой", iso3, code, 5, 0));
                }
                case "LED" -> {
                    c.add(near(103, "Gorod Dva", "ГОРОД " + n, iso3, code, 0, 20));
                    c.add(near(104, "Near", "", iso3, code, 3, 0));
                }
                case "FRA" -> {
                    c.add(near(105, "City " + n, "Город " + n, iso3, code, 60, 0));
                    c.add(near(106, "Near Three", "", iso3, code, -40, 0));
                }
                case "MUC" -> c.add(near(107, "Far Away", "", iso3, code, 0, -80));
                case "JFK" -> {
                    Airport a = airport(code);
                    c.add(new City(109, "East Side", "", iso3, a.lat(), a.lon() + 0.25));
                    c.add(new City(108, "West Side", "", iso3, a.lat(), a.lon() - 0.25));
                }
                case "GRU" -> {
                    c.add(near(112, "C\u00efty " + n, "", iso3, code, 20, 0));
                    c.add(near(113, "Near Four", "", iso3, code, 3, 0));
                }
                case "AEP" -> {
                    c.add(near(114, "Other", "\u0413\u043e\u0301\u0440\u043e\u0434 " + n, iso3, code, 15, 0));
                    c.add(near(115, "Near Five", "", iso3, code, 4, 0));
                }
                case "YYZ" -> {
                    c.add(near(110, "Border Town", "", "USA", code, 2, 0));
                    c.add(near(111, "Maple", "", iso3, code, -30, 0));
                }
                default -> c.add(near(id++, "City " + n, "Город " + n, iso3, code, 5 + n % 10, 3));
            }
        }
        return c;
    }

    /** Страна документа пассажира (alpha-2 крошечного «Мира») — по номерам брони и билета, без случайных чисел. */
    static String document(int booking, int ticket) {
        return COUNTRIES[(booking + ticket) % COUNTRIES.length][1];
    }

    static void writeWorld(Path citiesGz, Path countriesGz) throws IOException {
        try (Writer w = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(countriesGz)),
                StandardCharsets.UTF_8))) {
            w.write("code\tcode2\tname\tname_ru\tcontinent\tregion\tpopulation\n");
            for (String[] k : COUNTRIES) w.write(k[0] + "\t" + k[1] + "\t" + k[2] + "\t\t" + k[3] + "\t" + k[4] + "\t1000\n");
        }
        try (Writer w = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(citiesGz)),
                StandardCharsets.UTF_8))) {
            w.write("id\tname\tname_ru\tcountry_code\tdistrict\tpopulation\tlatitude\tlongitude\ttimezone\n");
            for (City c : worldCities()) {
                w.write(c.id() + "\t" + c.name() + "\t" + c.nameRu() + "\t" + c.country() + "\t\t5000\t" + c.lat() + "\t"
                        + c.lon() + "\tUTC\n");
            }
        }
    }

    // ---------------------------------------------------------------- выгрузка

    private static String ts(long t, Random r, boolean frac) {
        int k = r.nextInt(OFFSETS.length);
        long d = frac ? r.nextInt(999_999) - 499_999 : 0;
        long micros = t * 1_000_000L + d + OFFSET_SEC[k] * 1_000_000L;
        long sec = Math.floorDiv(micros, 1_000_000L), us = Math.floorMod(micros, 1_000_000L);
        LocalDateTime l = LocalDateTime.ofEpochSecond(sec, 0, ZoneOffset.UTC);
        String s = String.format(Locale.ROOT, "%04d-%02d-%02d %02d:%02d:%02d", l.getYear(), l.getMonthValue(),
                l.getDayOfMonth(), l.getHour(), l.getMinute(), l.getSecond());
        if (us != 0) s += "." + String.format(Locale.ROOT, "%06d", us).replaceAll("0+$", "");
        return s + OFFSETS[k];
    }

    private static String json(String en, String ru) {
        return "{\"en\": \"" + en + "\", \"ru\": \"" + ru + "\"}";
    }

    /** Строки блока — в обратном порядке (выгрузка не обязана быть упорядочена). */
    private static void block(Writer w, String header, List<String> rows) throws IOException {
        w.write(header + "\n");
        for (int i = rows.size() - 1; i >= 0; i--) w.write(rows.get(i) + "\n");
        w.write("\\.\n\n");
    }

    static Model write(Path f) throws IOException {
        Random r = new Random(20250901);
        Map<String, Airport> airports = new LinkedHashMap<>();
        List<String> apRows = new ArrayList<>();
        for (String[] p : PLACES) {
            int n = number(p[0]);
            Airport a = new Airport(p[0], p[1], p[3], p[4], Double.parseDouble(p[5]), Double.parseDouble(p[6]));
            airports.put(p[0], a);
            apRows.add(p[0] + "\t" + json("Airport " + n, "Аэропорт " + n) + "\t" + json("City " + n, "Город " + n)
                    + "\t" + json(p[1], p[2]) + "\t(" + p[6] + "," + p[5] + ")\t" + p[4]);
        }
        // коды исключённых аэропортов — с выдуманными названиями; в маршрутах их нет
        for (String code : io.hammerhall.data.air.load.NetworkModule.EXCLUDED_AIRPORTS) {
            apRows.add(code + "\t" + json("Spare Field " + code, "Запасное поле " + code) + "\t" + json("Nowhere", "Нигде")
                    + "\t" + json("Testland", "Тестовая страна") + "\t(0,0)\tUTC");
        }
        List<String> codes = new ArrayList<>(airports.keySet());

        // маршруты: по две версии, граница — 2026-01-01; рейсы ежедневно 2025-12-01 … 2026-01-29
        long split = LocalDate.of(2026, 1, 1).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        long from = LocalDate.of(2025, 10, 1).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        long to = LocalDate.of(2026, 3, 1).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        List<String> routeRows = new ArrayList<>(), flightRows = new ArrayList<>();
        List<Flight> flights = new ArrayList<>();
        int fid = 0;
        for (int i = 0; i < codes.size(); i++) {
            String rno = i == codes.size() - 1 ? FIVE_DIGIT_ROUTE : String.format(Locale.ROOT, "PG%04d", i + 1);
            String dep = codes.get(i), arr = codes.get((i + 7) % codes.size());
            int depMin = 60 + 37 * i % 1300, dur = 90 + 13 * i;
            routeRows.add(rno + "\t[\"" + ts(from, r, false) + "\",\"" + ts(split, r, false) + "\")\t" + dep + "\t" + arr
                    + "\tA1\t{1,2,3,4,5,6,7}\t" + String.format(Locale.ROOT, "%02d:%02d:00", depMin / 60, depMin % 60) + "\t"
                    + String.format(Locale.ROOT, "%02d:%02d:00", dur / 60, dur % 60));
            routeRows.add(rno + "\t[\"" + ts(split, r, false) + "\",\"" + ts(to, r, false) + "\")\t" + dep + "\t" + arr
                    + "\tB2\t{1,3,5}\t" + String.format(Locale.ROOT, "%02d:%02d:00", depMin / 60, depMin % 60) + "\t"
                    + String.format(Locale.ROOT, "%02d:%02d:00", (dur + 5) / 60, (dur + 5) % 60));
            for (int day = 0; day < 60; day++) {
                long d = LocalDate.of(2025, 12, 1).plusDays(day).atStartOfDay(ZoneOffset.UTC).toEpochSecond() + depMin * 60L;
                long a = d + (d < split ? dur : dur + 5) * 60L;
                fid++;
                flights.add(new Flight(fid, rno, d, a, dep));
                boolean flown = day < 40;
                flightRows.add(fid + "\t" + ts(d, r, false) + "\t" + rno + "\t" + (flown ? "Arrived" : "Scheduled") + "\t"
                        + ts(a, r, false) + "\t" + (flown ? ts(d + 300 + r.nextInt(900), r, true) : "\\N") + "\t"
                        + (flown ? ts(a + 120 + r.nextInt(900), r, true) : "\\N"));
            }
        }
        // брони: 1–3 билета, у билета — 1–2 перелёта (второй — позже), талоны — с уникальным местом и номером посадки
        List<String> bookings = new ArrayList<>(), bookRows = new ArrayList<>(), ticketRows = new ArrayList<>(),
                segRows = new ArrayList<>(), bpRows = new ArrayList<>();
        List<Ticket> tickets = new ArrayList<>();
        Map<Integer, Integer> seatsTaken = new HashMap<>();
        long ticketNo = 5_432_000_000L;
        String alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        java.util.Set<String> refs = new java.util.HashSet<>();
        for (int b = 0; b < 3000; b++) {
            String ref;
            do {
                char[] c = new char[6];
                for (int i = 0; i < 6; i++) c[i] = alphabet.charAt(r.nextInt(36));
                ref = new String(c);
            } while (!refs.add(ref));
            bookings.add(ref);
            // у каждой 97-й брони билетов нет, у каждой 41-й — только билет на несуществующий рейс: первого вылета нет
            int nt = b % 97 == 0 || b % 41 == 0 ? 0 : 1 + r.nextInt(3);
            int f1 = r.nextInt(flights.size()), f2 = f1 + 1 + r.nextInt(30);
            boolean two = r.nextInt(3) == 0 && f2 < flights.size() && flights.get(f2).dep() > flights.get(f1).dep();
            long total = 0;
            for (int t = 0; t < nt; t++) {
                String tno = String.format(Locale.ROOT, "%013d", ticketNo++);
                List<Integer> fl = new ArrayList<>();
                fl.add(flights.get(f1).id());
                if (two) fl.add(flights.get(f2).id());
                tickets.add(new Ticket(tno, ref, fl));
                ticketRows.add(tno + "\t" + ref + "\t" + document(b, t) + " " + (1_000_000 + r.nextInt(9_000_000)) + "\t" + "Passenger "
                        + (b * 3 + t) + (b % 50 == 1 ? " Ñuñez" : "") + "\t" + (t % 2 == 0 ? "t" : "f"));
                for (int id : fl) {
                    long price = 1000 + 250L * r.nextInt(40);
                    total += price;
                    segRows.add(tno + "\t" + id + "\t" + (price > 8000 ? "Business" : "Economy") + "\t" + price + ".00");
                    int seat = seatsTaken.merge(id, 1, Integer::sum);
                    Flight fl0 = flights.get(id - 1);
                    // рейсы до 10.01.2026 — посадка была (каждый десятый не пришёл: NULL), позже — ещё нет
                    boolean boarded = fl0.dep() < LocalDate.of(2026, 1, 10).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
                            && r.nextInt(10) != 0;
                    bpRows.add(tno + "\t" + id + "\t" + seat + "A\t" + (boarded ? Integer.toString(seat) : "\\N") + "\t"
                            + (boarded ? ts(fl0.dep() - 3600 + seat * 7L, r, true) : "\\N"));
                }
            }
            if (b % 41 == 0 && b % 97 != 0) {
                String tno = String.format(Locale.ROOT, "%013d", ticketNo++);
                tickets.add(new Ticket(tno, ref, List.of(999_999)));
                ticketRows.add(tno + "\t" + ref + "\t" + document(b, 9) + " 1\tPassenger X\tt");
                segRows.add(tno + "\t999999\tEconomy\t100.00");
                total += 100;
            }
            long bookDate = LocalDate.of(2025, 9, 1).atStartOfDay(ZoneOffset.UTC).toEpochSecond() + r.nextInt(80 * 86_400);
            bookRows.add(ref + "\t" + ts(bookDate, r, true) + "\t" + total + ".00");
        }
        String key = "Tq8wz3nRkF0pLm2Xv7Hc";
        try (OutputStream o = Files.newOutputStream(f);
             Writer w = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(o), StandardCharsets.UTF_8))) {
            w.write("--\n-- PostgreSQL database dump (крошечная, для тестов)\n--\n\n\\restrict " + key + "\n\n"
                    + "SET statement_timeout = 0;\nSET transaction_timeout = 0;\nSET client_encoding = 'UTF8';\n\n"
                    + "\\unrestrict " + key + "\n\\connect demo\n\\restrict " + key + "\n\n");
            block(w, "COPY bookings.segments (ticket_no, flight_id, fare_conditions, price) FROM stdin;", segRows);
            block(w, "COPY bookings.tickets (ticket_no, book_ref, passenger_id, passenger_name, outbound) FROM stdin;", ticketRows);
            block(w, "COPY bookings.flights (flight_id, scheduled_departure, route_no, status, scheduled_arrival, actual_departure, actual_arrival) FROM stdin;", flightRows);
            block(w, "COPY bookings.bookings (book_ref, book_date, total_amount) FROM stdin;", bookRows);
            block(w, "COPY bookings.boarding_passes (ticket_no, flight_id, seat_no, boarding_no, boarding_time) FROM stdin;", bpRows);
            block(w, "COPY bookings.airports_data (airport_code, airport_name, city, country, coordinates, timezone) FROM stdin;", apRows);
            block(w, "COPY bookings.routes (route_no, validity, departure_airport, arrival_airport, airplane_code, days_of_week, scheduled_time, duration) FROM stdin;", routeRows);
            block(w, "COPY bookings.airplanes_data (airplane_code, model, range, speed) FROM stdin;", List.of(
                    "A1\t" + json("Plane One", "Самолёт один") + "\t5000\t800",
                    "B2\t" + json("Plane Two", "Самолёт два") + "\t9000\t850"));
            List<String> seatRows = new ArrayList<>();
            for (String a : List.of("A1", "B2")) {
                for (int s = 1; s <= 6; s++) seatRows.add(a + "\t" + s + "A\t" + (s <= 2 ? "Business" : "Economy"));
            }
            block(w, "COPY bookings.seats (airplane_code, seat_no, fare_conditions) FROM stdin;", seatRows);
            w.write("--\n-- PostgreSQL database dump complete\n--\n\n\\unrestrict " + key + "\n");
        }
        return new Model(airports, flights, bookings, tickets);
    }

    /** Момент выпуска → местная дата в поясе. */
    static LocalDate local(long epoch, String zone) {
        return Instant.ofEpochSecond(epoch).atZone(java.time.ZoneId.of(zone)).toLocalDate();
    }
}
