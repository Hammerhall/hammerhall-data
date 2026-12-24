package io.hammerhall.data.world.slice;

import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.world.WorldSlice;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Жребий людей {@link WorldSlice} — тот же, что режет «Фенсалир» на профили: у каждого человека выпуска {@code small}
 * ({@code sup.profile < 0,01}) жребий по {@link WorldSlice#key} меньше 0,01. Папка выпуска — {@code SLICE_SUP_SMALL}
 * (распакованный {@code sup-data-v1-small}); нет — тест пропускается.
 */
class SupProfileDrawTest {
    @Test
    @SuppressWarnings("unchecked")
    void everySmallPersonDrawsBelowOnePercent() throws IOException {
        String d = System.getenv("SLICE_SUP_SMALL");
        assumeTrue(d != null && Files.isDirectory(Path.of(d)), "нет SLICE_SUP_SMALL");
        Path dir = Path.of(d);
        Map<String, Object> m = (Map<String, Object>) Json.parse(Files.readString(dir.resolve("manifest.json"), StandardCharsets.UTF_8));
        long stoCustomers = -1;
        for (Map<String, Object> in : (List<Map<String, Object>>) m.get("inputs")) {
            if ("store_customers".equals(in.get("input"))) stoCustomers = ((Number) in.get("rows")).longValue();
        }
        assertTrue(stoCustomers > 0, "нет входа store_customers в манифесте");
        Map<Long, Long> min = new HashMap<>();
        try (BufferedReader r = gz(dir.resolve("person_records.tsv.gz"))) {
            r.readLine();
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                String[] f = line.split("\\t", 3);
                min.merge(Long.parseLong(f[1]), Long.parseLong(f[0]), Math::min);
            }
        }
        long persons = 0, bad = 0;
        try (BufferedReader r = gz(dir.resolve("persons.tsv.gz"))) {
            r.readLine();
            for (String line = r.readLine(); line != null; line = r.readLine()) {
                long p = Long.parseLong(line.substring(0, line.indexOf('\t')));
                long key = WorldSlice.key(p, min.getOrDefault(p, Long.MAX_VALUE), stoCustomers);
                if (!(WorldSlice.draw(key) < 0.01)) bad++;
                persons++;
            }
        }
        assertTrue(persons > 1000, "людей " + persons);
        assertEquals(0, bad, "людей small с жребием ≥ 0,01 из " + persons);
    }

    private static BufferedReader gz(Path p) throws IOException {
        return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(p), 1 << 16), StandardCharsets.UTF_8));
    }
}
