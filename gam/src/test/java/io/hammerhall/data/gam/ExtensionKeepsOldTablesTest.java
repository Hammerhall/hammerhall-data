package io.hammerhall.data.gam;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.gam.chat.ChatSchema;
import io.hammerhall.data.gam.moderation.ModerationSchema;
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
 * Расширение «Вигрида» чатом и модерацией не трогает прежнее: модули {@code chat} и {@code moderation} — в конце списка,
 * их таблицы — в конце схемы; прогон только прежних модулей ({@code --modules world,people,play,replay}) и прогон со
 * всеми дают те же строки и {@code sha256_tsv} каждой из 39 прежних таблиц, и те же, что в ожиданиях выпуска
 * {@code gam-data-v1} ({@code expected/gam-data-v1-small.json}); потоки случайности новых модулей — только
 * {@code chat.*} и {@code moderation.*} и с прежними не пересекаются (по исходникам).
 */
class ExtensionKeepsOldTablesTest {
    static final GameDataset GAM = new GameDataset();
    static final List<String> OLD_MODULES = List.of("world", "people", "play", "replay");

    @TempDir
    static Path tmp;
    static Release.Result oldOnly, all;

    @BeforeAll
    static void build() throws IOException {
        DatasetContract.assumeInputs(GAM);
        all = DatasetContract.small(GAM).result();
        oldOnly = Cli.run(GAM, Map.of("profile", "small", "out", tmp.resolve("old").toString(), "modules",
                String.join(",", OLD_MODULES)));
    }

    static List<String> newTables() {
        List<String> t = new ArrayList<>(ChatSchema.TABLES);
        t.addAll(ModerationSchema.TABLES);
        return t;
    }

    @Test
    void newModulesComeLast() {
        List<String> names = GAM.modules().stream().map(Module::name).toList();
        assertEquals(OLD_MODULES, names.subList(0, 4), "прежние модули — те же и в том же порядке");
        assertEquals(List.of("chat", "moderation"), names.subList(4, names.size()), "новые модули — в конце");
        List<String> tables = GameSchema.build().tables().stream().map(t -> t.name()).toList();
        assertEquals(46, tables.size());
        assertEquals(newTables(), tables.subList(39, 46), "новые таблицы — в конце схемы");
        List<String> old = new ArrayList<>();
        for (Module m : GAM.modules()) if (OLD_MODULES.contains(m.name())) old.addAll(m.tables());
        assertEquals(new TreeSet<>(old), new TreeSet<>(tables.subList(0, 39)), "прежние 39 таблиц — у прежних модулей");
    }

    static Map<String, GzipTsvFile.Info> byName(Release.Result r) {
        Map<String, GzipTsvFile.Info> m = new LinkedHashMap<>();
        for (GzipTsvFile.Info f : r.files()) m.put(f.name(), f);
        return m;
    }

    @Test
    @SuppressWarnings("unchecked")
    void oldTablesAreByteIdentical() throws IOException {
        assertTrue(oldOnly.ok(), oldOnly.report().render());
        assertTrue(all.ok(), all.report().render());
        Map<String, GzipTsvFile.Info> a = byName(oldOnly), b = byName(all);
        assertEquals(39, a.size(), "прежних таблиц");
        // ожидания выпуска gam-data-v1 (small): прежние записи файлов — те же
        Path exp = Cli.dataDir(GAM).resolve("expected/gam-data-v1-small.json");
        Map<String, Object> e = (Map<String, Object>) Json.parse(Files.readString(exp, StandardCharsets.UTF_8));
        Map<String, Map<String, Object>> expected = new LinkedHashMap<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) e.get("files")) expected.put((String) f.get("name"), f);
        for (Map.Entry<String, GzipTsvFile.Info> x : a.entrySet()) {
            GzipTsvFile.Info o = x.getValue(), n = b.get(x.getKey());
            assertTrue(n != null, x.getKey());
            assertEquals(o.rows(), n.rows(), x.getKey());
            assertEquals(o.sha256Tsv(), n.sha256Tsv(), x.getKey() + " изменилась с модулями chat и moderation");
            Map<String, Object> f = expected.get(x.getKey());
            assertTrue(f != null, x.getKey() + " — нет в ожиданиях");
            assertEquals(f.get("rows"), o.rows(), x.getKey() + " — строк не как в gam-data-v1");
            assertEquals(f.get("sha256_tsv"), o.sha256Tsv(), x.getKey() + " — не как в gam-data-v1");
        }
        for (String t : newTables()) {
            assertTrue(b.containsKey(t + ".tsv.gz") && b.get(t + ".tsv.gz").rows() > 0, "новая таблица " + t);
            assertTrue(!a.containsKey(t + ".tsv.gz"), "прогон прежних — без " + t);
        }
        // порядок файлов: прежние — как были, новые — в конце
        assertEquals(new ArrayList<>(a.keySet()), new ArrayList<>(b.keySet()).subList(0, a.size()));
    }

    /** Имена потоков из исходников: {@code stream("…")} — прежние модули и новые (папки chat/ и moderation/). */
    @Test
    void randomStreamsDoNotOverlap() throws IOException {
        Path src = Cli.dataDir(GAM).resolve("src/main/java/io/hammerhall/data/gam");
        assertTrue(Files.isDirectory(src), src.toString());
        Pattern p = Pattern.compile("stream\\(\"([^\"]+)\"\\)");
        Set<String> old = new TreeSet<>(), fresh = new TreeSet<>();
        List<Path> files;
        try (Stream<Path> s = Files.walk(src)) {
            files = s.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
        for (Path f : files) {
            String rel = src.relativize(f).toString().replace('\\', '/');
            boolean isNew = rel.startsWith("chat/") || rel.startsWith("moderation/");
            Matcher m = p.matcher(Files.readString(f, StandardCharsets.UTF_8));
            while (m.find()) (isNew ? fresh : old).add(m.group(1));
        }
        assertTrue(old.size() > 20 && fresh.size() >= 10, "потоков: прежних " + old.size() + ", новых " + fresh.size());
        for (String s : fresh) {
            assertTrue(s.startsWith("chat.") || s.startsWith("moderation."), "поток нового модуля — со своей приставкой: " + s);
            assertTrue(!old.contains(s), "поток делят прежний и новый модули: " + s);
        }
        for (String s : old) assertTrue(!s.startsWith("chat.") && !s.startsWith("moderation."), "прежний поток с новой приставкой: " + s);
    }
}
