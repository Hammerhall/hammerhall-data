package io.hammerhall.data.mov.player;

import io.hammerhall.data.mov.source.WorldCities;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Где зрители и где точки: справочник городов кинотеатра (ресурс {@code site/cities.tsv}: город World, страна, жители,
 * пояс — читается заново, своим кодом), координаты городов World (вход набора {@code cities}) и главный аэропорт города
 * (вход {@code airports}: ближайший к городу по {@code city_km}, при равенстве — меньший код; так же выбирает сеть).
 * Нет координат или аэропорта (крошечные входы тестов) — {@code null}.
 */
final class Geo {
    /** Страны зрителей и их веса — те же, что у синтетики {@code site} (тест сверяет). */
    static final String[] COUNTRIES = {"RUS", "KAZ", "BLR", "DEU", "UZB", "ISR", "USA", "TUR", "ARE", "ARM", "GEO", "KGZ", "SRB"};
    static final double[] COUNTRY_WEIGHTS = {85, 3, 2, 2, 1.5, 1.5, 1.5, 1, 0.5, 0.5, 0.5, 0.5, 0.5};
    static final String RESOURCE = "/io/hammerhall/data/mov/site/cities.tsv";

    /** Города кинотеатра: id World, страна (индекс в {@link #COUNTRIES}), жители, пояс. */
    final int[] city;
    final int[] country;
    final long[] population;
    final ZoneId[] zone;
    private final Map<Integer, Integer> index = new HashMap<>();
    private final Map<Integer, double[]> coords;
    private final Map<Integer, String> airport;

    Geo(Map<Integer, double[]> coords, Map<Integer, String> airport) {
        this.coords = coords;
        this.airport = airport;
        List<String[]> rows = new ArrayList<>();
        try (InputStream in = Geo.class.getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("нет ресурса " + RESOURCE);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String head = r.readLine();
            if (!"id\tcountry_code\tpopulation\ttimezone".equals(head)) throw new IllegalStateException(RESOURCE + ": заголовок " + head);
            for (String line; (line = r.readLine()) != null; ) if (!line.isEmpty()) rows.add(line.split("\t", -1));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        int n = rows.size();
        city = new int[n];
        country = new int[n];
        population = new long[n];
        zone = new ZoneId[n];
        Map<String, ZoneId> zones = new HashMap<>();
        for (int i = 0; i < n; i++) {
            String[] f = rows.get(i);
            city[i] = Integer.parseInt(f[0]);
            country[i] = Arrays.asList(COUNTRIES).indexOf(f[1]);
            if (country[i] < 0) throw new IllegalStateException(RESOURCE + ": страна " + f[1]);
            population[i] = Long.parseLong(f[2]);
            zone[i] = zones.computeIfAbsent(f[3], ZoneId::of);
            index.put(city[i], i);
        }
    }

    /** Из входов набора: координаты — города World, аэропорты — файл {@code airports.tsv.gz} (air-data-v1). */
    static Geo of(WorldCities world, Path airports) {
        Map<Integer, double[]> c = new HashMap<>();
        Geo probe = new Geo(Map.of(), Map.of());
        for (int id : probe.city) {
            double[] x = world == null ? null : world.coords(id);
            if (x != null) c.put(id, x);
        }
        return new Geo(c, airports == null ? Map.of() : readAirports(airports));
    }

    /** Главный аэропорт города World: наименьший {@code city_km} (нет поля или пусто — дальше всех), затем код. */
    static Map<Integer, String> readAirports(Path p) {
        Map<Integer, String> best = new HashMap<>();
        Map<Integer, Double> km = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(p)),
                StandardCharsets.UTF_8))) {
            List<String> h = Arrays.asList(r.readLine().split("\t", -1));
            int code = h.indexOf("airport_code"), cityCol = h.indexOf("city_id"), kmCol = h.indexOf("city_km");
            if (code < 0 || cityCol < 0) throw new IllegalStateException(p + ": нет airport_code или city_id");
            for (String line; (line = r.readLine()) != null; ) {
                String[] f = line.split("\t", -1);
                if (f[cityCol].isEmpty()) continue;
                int c = Integer.parseInt(f[cityCol]);
                double d = kmCol < 0 || f[kmCol].isEmpty() ? Double.MAX_VALUE : Double.parseDouble(f[kmCol]);
                Double b = km.get(c);
                if (b == null || d < b || (d == b && f[code].compareTo(best.get(c)) < 0)) {
                    km.put(c, d);
                    best.put(c, f[code]);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return best;
    }

    int size() {
        return city.length;
    }

    /** Индекс города кинотеатра по id World; нет — {@code -1}. */
    int indexOf(int cityId) {
        Integer i = index.get(cityId);
        return i == null ? -1 : i;
    }

    double[] coords(int cityId) {
        return coords.get(cityId);
    }

    String airport(int cityId) {
        return airport.get(cityId);
    }
}
