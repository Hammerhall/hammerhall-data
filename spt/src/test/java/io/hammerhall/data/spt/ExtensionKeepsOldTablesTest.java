package io.hammerhall.data.spt;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.spt.raw.FeedPayloadsModule;
import io.hammerhall.data.spt.raw.RawTables;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Расширение {@code spt-gen 0.2.0} не трогает прежнее: модуль {@code raw} — в конце списка, его таблица — в конце схемы;
 * прежние 36 таблиц прогона со всеми модулями — те же байты, что у прогона только прежних модулей (строки и
 * {@code sha256_tsv} каждой); у модуля {@code raw} случайности нет — ни одного потока (по исходникам).
 */
class ExtensionKeepsOldTablesTest {
    static final List<String> OLD_MODULES = List.of("league", "players", "matches", "events", "awards", "stadium", "tv");
    static final SptDataset SPT = new SptDataset();

    @TempDir
    static Path tmp;
    static Release.Result oldOnly;
    static Release.Result all;

    @BeforeAll
    static void build() throws IOException {
        DatasetContract.assumeInputs(SPT);
        oldOnly = Cli.run(SPT, Map.of("profile", "small", "out", tmp.resolve("old").toString(), "modules",
                String.join(",", OLD_MODULES)));
        all = DatasetContract.small(SPT).result();
    }

    @Test
    void newModuleComesLast() {
        List<Module> m = SPT.modules();
        assertEquals(OLD_MODULES, m.subList(0, m.size() - 1).stream().map(Module::name).toList());
        assertEquals(FeedPayloadsModule.NAME, m.getLast().name());
        List<String> names = SptSchema.build().tables().stream().map(t -> t.name()).toList();
        assertEquals(37, names.size());
        assertEquals(RawTables.TABLES, names.subList(36, 37), "новая таблица — в конце схемы");
    }

    static Map<String, GzipTsvFile.Info> byName(Release.Result r) {
        Map<String, GzipTsvFile.Info> m = new LinkedHashMap<>();
        for (GzipTsvFile.Info f : r.files()) m.put(f.name(), f);
        return m;
    }

    @Test
    void oldTablesAreByteIdentical() {
        assertTrue(oldOnly.ok(), "прогон прежних модулей: " + oldOnly.report().render());
        assertTrue(all.ok(), "прогон всех модулей: " + all.report().render());
        Map<String, GzipTsvFile.Info> a = byName(oldOnly), b = byName(all);
        assertEquals(36, a.size(), "прежних таблиц");
        for (Map.Entry<String, GzipTsvFile.Info> e : a.entrySet()) {
            GzipTsvFile.Info x = e.getValue(), y = b.get(e.getKey());
            assertTrue(y != null, e.getKey());
            assertEquals(x.rows(), y.rows(), e.getKey());
            assertEquals(x.sha256Tsv(), y.sha256Tsv(), e.getKey());
        }
        for (String t : RawTables.TABLES) {
            assertTrue(b.containsKey(t + ".tsv.gz") && b.get(t + ".tsv.gz").rows() > 0, "новая таблица " + t);
            assertFalse(a.containsKey(t + ".tsv.gz"), "прогон прежних — без " + t);
        }
        assertEquals(b.get("feed_messages.tsv.gz").rows(), b.get("feed_payloads.tsv.gz").rows(), "тела ленты 1 : 1 с лентой");
    }

    @Test
    void rawModuleHasNoRandomness() throws IOException {
        Path src = Cli.dataDir(SPT).resolve("src/main/java/io/hammerhall/data/spt/raw");
        assertTrue(Files.isDirectory(src), src.toString());
        Pattern p = Pattern.compile("(stream|streams)\\(");
        List<Path> files;
        try (Stream<Path> s = Files.list(src)) {
            files = s.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
        assertTrue(files.size() >= 4, "исходники raw: " + files);
        for (Path f : files) {
            assertFalse(p.matcher(Files.readString(f, StandardCharsets.UTF_8)).find(), "поток случайности в " + f.getFileName());
        }
    }
}
