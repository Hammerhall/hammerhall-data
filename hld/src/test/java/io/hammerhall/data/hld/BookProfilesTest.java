package io.hammerhall.data.hld;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.io.Json;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Книга одна во всех профилях: отпечаток оборотки в ожиданиях small, medium и full совпадает. */
class BookProfilesTest {
    @Test
    @SuppressWarnings("unchecked")
    void trialBalanceSameInAllProfiles() throws IOException {
        Path dir = Cli.dataDir(new HldDataset()).resolve("expected");
        List<String> digests = new ArrayList<>();
        for (String p : List.of("small", "medium", "full")) {
            Path f = dir.resolve(HldSchema.VERSION + "-" + p + ".json");
            if (!Files.isRegularFile(f)) continue;
            Map<String, Object> e = (Map<String, Object>) Json.parse(Files.readString(f, StandardCharsets.UTF_8));
            Map<String, Object> m = (Map<String, Object>) e.get("manifest");
            Map<String, Object> book = (Map<String, Object>) m.get("book");
            digests.add(p + ":" + book.get("trial_balance_sha256"));
        }
        assumeTrue(digests.size() >= 2, "ожиданий меньше двух профилей");
        String first = digests.getFirst().substring(digests.getFirst().indexOf(':') + 1);
        for (String d : digests) assertEquals(first, d.substring(d.indexOf(':') + 1), "отпечаток оборотки: " + digests);
    }
}
