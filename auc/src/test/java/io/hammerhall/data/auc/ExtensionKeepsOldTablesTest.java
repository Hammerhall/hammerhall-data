package io.hammerhall.data.auc;

import io.hammerhall.data.auc.history.HistoryTables;
import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.GzipTsvFile;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Расширение {@code auc-gen 0.2.0} не трогает прежнее: модули {@code audit}, {@code scd}, {@code outbox} — в конце
 * списка, их таблицы — в конце схемы; прежние 31 таблица прогона со всеми модулями — те же байты, что у прогона только
 * прежних модулей (строки и {@code sha256_tsv} каждой); потоки новых модулей — {@code audit.*}, {@code scd.*},
 * {@code outbox.*} и с прежними не пересекаются (по исходникам).
 */
class ExtensionKeepsOldTablesTest {
    static final List<String> OLD = List.of("house", "people", "catalog", "auction", "clients", "money", "site");
    static final List<String> NEW_TABLES = new ArrayList<>();

    static {
        NEW_TABLES.addAll(HistoryTables.AUDIT);
        NEW_TABLES.addAll(HistoryTables.SCD);
        NEW_TABLES.addAll(HistoryTables.OUTBOX);
    }

    static final AucDataset AUC = new AucDataset();

    @TempDir
    static Path tmp;
    static Release.Result oldOnly, all;

    @BeforeAll
    static void build() throws IOException {
        DatasetContract.assumeInputs(AUC);
        oldOnly = Cli.run(AUC, Map.of("profile", "small", "out", tmp.resolve("old").toString(), "modules", String.join(",", OLD)));
        all = DatasetContract.small(AUC).result();
    }

    @Test
    void newModulesComeLast() {
        List<Module> m = AUC.modules();
        assertEquals(OLD, m.subList(0, OLD.size()).stream().map(Module::name).toList());
        assertEquals(List.of("audit", "scd", "outbox"), m.subList(OLD.size(), m.size()).stream().map(Module::name).toList());
        List<String> names = AUC.schema().tables().stream().map(t -> t.name()).toList();
        assertEquals(35, names.size());
        assertEquals(NEW_TABLES, names.subList(31, 35), "новые таблицы — в конце схемы");
    }

    static Map<String, GzipTsvFile.Info> byName(Release.Result r) {
        Map<String, GzipTsvFile.Info> m = new LinkedHashMap<>();
        for (GzipTsvFile.Info f : r.files()) m.put(f.name(), f);
        return m;
    }

    @Test
    void oldTablesAreByteIdentical() {
        assertTrue(oldOnly.ok(), oldOnly.report().render());
        assertTrue(all.ok(), all.report().render());
        Map<String, GzipTsvFile.Info> a = byName(oldOnly), b = byName(all);
        assertEquals(31, a.size(), "прежних таблиц");
        for (Map.Entry<String, GzipTsvFile.Info> e : a.entrySet()) {
            GzipTsvFile.Info x = e.getValue(), y = b.get(e.getKey());
            assertTrue(y != null, e.getKey());
            assertEquals(x.rows(), y.rows(), e.getKey());
            assertEquals(x.sha256Tsv(), y.sha256Tsv(), e.getKey());
        }
        for (String t : NEW_TABLES) {
            assertTrue(b.containsKey(t + ".tsv.gz") && b.get(t + ".tsv.gz").rows() > 0, "новая таблица " + t);
            assertFalse(a.containsKey(t + ".tsv.gz"), "прогон прежних — без " + t);
        }
        assertEquals(b.get("revinfo.tsv.gz").rows(), b.get("clients_aud.tsv.gz").rows(), "ревизия — ровно у одного клиента");
    }

    @Test
    void randomStreamsDoNotOverlap() throws IOException {
        Path src = Cli.dataDir(AUC).resolve("src/main/java/io/hammerhall/data/auc");
        Pattern p = Pattern.compile("stream\\(\"([^\"]+)\"\\)");
        Set<String> old = new TreeSet<>(), fresh = new TreeSet<>();
        List<Path> files;
        try (Stream<Path> s = Files.walk(src)) {
            files = s.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
        for (Path f : files) {
            boolean isNew = src.relativize(f).toString().replace('\\', '/').startsWith("history/");
            Matcher m = p.matcher(Files.readString(f, StandardCharsets.UTF_8));
            while (m.find()) (isNew ? fresh : old).add(m.group(1));
        }
        assertTrue(old.size() > 20 && fresh.size() >= 8, "потоков: прежних " + old.size() + ", новых " + fresh);
        List<String> prefixes = List.of("audit.", "scd.", "outbox.");
        for (String s : fresh) {
            assertTrue(prefixes.stream().anyMatch(s::startsWith), "поток нового модуля — со своей приставкой: " + s);
            assertFalse(old.contains(s), "поток делят прежний и новый модули: " + s);
        }
        for (String s : old) assertTrue(prefixes.stream().noneMatch(s::startsWith), "прежний поток с новой приставкой: " + s);
    }
}
