package io.hammerhall.data.bnk;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.bnk.changes.RawModule;
import io.hammerhall.data.bnk.changes.ScdModule;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Расширение не трогает прежнее (Р3.4): модули {@code scd} и {@code raw} — в конце списка модулей и схемы; прежние таблицы прогона со
 * всеми модулями — те же байты, что у прогона только прежних (строки и {@code sha256_tsv} каждой, короткое окно
 * {@code small}); потоки случайности новых модулей — свои ({@code raw.*}) и с прежними не пересекаются (по
 * исходникам). Новые модули читают прежние таблицы из папки выпуска, а не модели прежних модулей.
 */
class ExtensionKeepsOldTablesTest {
    static final String TO = "2026-02-28";
    static final int NEW_MODULES = 2;
    static final BankDataset DATASET = new BankDataset();

    @TempDir
    static Path tmp;
    static Release.Result oldOnly, all;

    @BeforeAll
    static void build() throws IOException {
        DatasetContract.assumeInputs(DATASET);
        oldOnly = Cli.run(DATASET, Map.of("profile", "small", "out", tmp.resolve("old").toString(), "to", TO,
                "modules", oldModules()));
        all = Cli.run(DATASET, Map.of("profile", "small", "out", tmp.resolve("all").toString(), "to", TO));
    }

    /** Прежние модули — все, кроме новых в конце списка. */
    static String oldModules() {
        List<Module> m = DATASET.modules();
        return String.join(",", m.subList(0, m.size() - NEW_MODULES).stream().map(Module::name).toList());
    }

    static List<String> newTables() {
        List<String> t = new ArrayList<>();
        t.addAll(ScdModule.TABLES);
        t.addAll(RawModule.TABLES);
        return t;
    }

    @Test
    void newModulesComeLast() {
        List<Module> m = DATASET.modules();
        assertEquals(List.of("scd", "raw"), m.subList(m.size() - NEW_MODULES, m.size()).stream().map(Module::name).toList());
        assertEquals(23, DATASET.schema().tables().size());
        List<String> names = DATASET.schema().tables().stream().map(t -> t.name()).toList();
        assertEquals(newTables(), names.subList(21, 23), "новые таблицы — в конце схемы");
    }

    /** Проваленные самопроверки прогона (короткое окно не годится для коридоров прежних модулей — это не про расширение). */
    static List<String> failed(Release.Result r) {
        return r.report().results().stream().filter(x -> !x.ok()).map(x -> x.name()).toList();
    }

    @Test
    void oldTablesAreByteIdentical() {
        assertEquals(failed(oldOnly), failed(all), "расширение не добавляет проваленных самопроверок");
        Map<String, GzipTsvFile.Info> a = byName(oldOnly), b = byName(all);
        assertEquals(21, a.size(), "прежних таблиц");
        for (Map.Entry<String, GzipTsvFile.Info> e : a.entrySet()) {
            GzipTsvFile.Info x = e.getValue(), y = b.get(e.getKey());
            assertTrue(y != null, e.getKey());
            assertEquals(x.rows(), y.rows(), e.getKey());
            assertEquals(x.sha256Tsv(), y.sha256Tsv(), e.getKey());
        }
        for (String t : newTables()) {
            assertTrue(b.containsKey(t + ".tsv.gz") && b.get(t + ".tsv.gz").rows() > 0, "новая таблица " + t);
            assertTrue(!a.containsKey(t + ".tsv.gz"), "прогон прежних — без " + t);
        }
    }

    static Map<String, GzipTsvFile.Info> byName(Release.Result r) {
        Map<String, GzipTsvFile.Info> m = new LinkedHashMap<>();
        for (GzipTsvFile.Info f : r.files()) m.put(f.name(), f);
        return m;
    }

    /** Имена потоков из исходников: {@code stream("…")} и {@code rng("…")} (у жизни клиента — поток {@code bnk.<имя>}) — прежние модули и новые (пакет {@code changes}). */
    @Test
    void randomStreamsDoNotOverlap() throws IOException {
        Path src = Cli.dataDir(DATASET).resolve("src/main/java/io/hammerhall/data/bnk");
        assertTrue(Files.isDirectory(src), src.toString());
        Pattern p = Pattern.compile("(stream|rng)\\(\"([^\"]+)\"");
        Set<String> old = new TreeSet<>(), fresh = new TreeSet<>();
        List<Path> files;
        try (Stream<Path> s = Files.walk(src)) {
            files = s.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
        for (Path f : files) {
            boolean isNew = src.relativize(f).toString().replace('\\', '/').startsWith("changes/");
            Matcher m = p.matcher(Files.readString(f, StandardCharsets.UTF_8));
            while (m.find()) (isNew ? fresh : old).add(m.group(1).equals("rng") ? "bnk." + m.group(2) : m.group(2));
        }
        assertTrue(old.size() > 20 && !fresh.isEmpty(), "потоков: прежних " + old.size() + ", новых " + fresh.size());
        for (String s : fresh) {
            assertTrue(s.startsWith("raw.") || s.startsWith("scd."), "поток нового модуля — со своей приставкой: " + s);
            assertTrue(!old.contains(s), "поток делят прежний и новый модули: " + s);
        }
        for (String s : old) assertTrue(!s.startsWith("raw.") && !s.startsWith("scd."), "прежний поток с новой приставкой: " + s);
    }
}
