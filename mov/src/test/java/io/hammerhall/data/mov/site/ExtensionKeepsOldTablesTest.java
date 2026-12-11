package io.hammerhall.data.mov.site;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.mov.MovDataset;
import io.hammerhall.data.mov.MovSchema;
import io.hammerhall.data.mov.player.PlayerSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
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
 * Расширение набора новым модулем {@code player} не трогает прежние таблицы: прогон только прежних модулей ({@code cinema},
 * {@code site}), прогон со всеми модулями и прогон со всеми модулями и {@code --modules cinema,site} дают те же байты
 * прежних таблиц (sha256 содержимого); имена потоков случайности нового модуля — только {@code player.*} и с прежними не
 * пересекаются (по исходникам).
 */
class ExtensionKeepsOldTablesTest {
    static Path root;
    static Release.Result old, all, only, withCdc;

    @BeforeAll
    static void build() throws IOException {
        root = Files.createTempDirectory("mov-player-ext-");
        SiteInput in = StubInput.build(7, true);
        StoreCodes codes = StubInput.codes(5, 45_000);
        old = SiteOnlyDataset.run(new SiteOnlyDataset(in, codes), "small", root.resolve("old"), null);
        all = SiteOnlyDataset.run(new SiteOnlyDataset(in, codes).withPlayer(), "small", root.resolve("all"), null);
        Map<String, String> opt = new LinkedHashMap<>();
        opt.put("profile", "small");
        opt.put("out", root.resolve("only").toString());
        opt.put("modules", "cinema,site");
        only = Cli.run(new SiteOnlyDataset(in, codes).withPlayer(), opt);
        withCdc = SiteOnlyDataset.run(new SiteOnlyDataset(in, codes).withCdc(), "small", root.resolve("cdc"), null);
    }

    @AfterAll
    static void clean() throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> sums(Path dir) throws IOException {
        Map<String, Object> m = (Map<String, Object>) Json.parse(Files.readString(dir.resolve("manifest.json"), StandardCharsets.UTF_8));
        Map<String, String> out = new LinkedHashMap<>();
        for (Map<String, Object> f : (List<Map<String, Object>>) m.get("files")) out.put((String) f.get("table"), (String) f.get("sha256_tsv"));
        return out;
    }

    @Test
    @DisplayName("Прежние таблицы — те же байты: только прежние модули, все модули, все модули с --modules cinema,site")
    void oldTablesAreByteIdentical() throws IOException {
        assertTrue(old.ok(), SiteReleaseTest.failures(old));
        assertTrue(all.ok(), SiteReleaseTest.failures(all));
        assertTrue(only.ok(), SiteReleaseTest.failures(only));
        Map<String, String> a = sums(root.resolve("old")), b = sums(root.resolve("all")), c = sums(root.resolve("only"));
        assertEquals(a, c, "--modules cinema,site — те же таблицы и суммы");
        List<String> oldTables = new ArrayList<>(a.keySet());
        assertTrue(oldTables.containsAll(SiteSchema.TABLES), "прежние таблицы синтетики записаны");
        for (String t : oldTables) assertEquals(a.get(t), b.get(t), "таблица " + t + " изменилась с модулем player");
        for (String t : PlayerSchema.TABLES) {
            assertFalse(a.containsKey(t), t + " — без модуля player");
            assertTrue(b.containsKey(t), t + " — с модулем player");
        }
        // порядок файлов: прежние — как были, новые — в конце
        assertEquals(oldTables, new ArrayList<>(b.keySet()).subList(0, oldTables.size()));
    }

    @Test
    @DisplayName("Журнал изменений (mov-gen 0.3.0): прежние таблицы — те же байты, новая — в конце, самопроверки пройдены")
    void cdcKeepsOldTables() throws IOException {
        assertTrue(withCdc.ok(), SiteReleaseTest.failures(withCdc));
        Map<String, String> b = sums(root.resolve("all")), c = sums(root.resolve("cdc"));
        for (Map.Entry<String, String> e : b.entrySet()) assertEquals(e.getValue(), c.get(e.getKey()), "таблица " + e.getKey() + " изменилась с модулем cdc");
        assertEquals(new ArrayList<>(b.keySet()), new ArrayList<>(c.keySet()).subList(0, b.size()), "новая таблица — в конце");
        assertEquals(List.of("cdc_events"), new ArrayList<>(c.keySet()).subList(b.size(), c.size()));
        assertEquals(List.of("cdc_events"), MovSchema.build().tables().stream().map(t -> t.name()).toList()
                .subList(MovSchema.build().tables().size() - 1, MovSchema.build().tables().size()), "в схеме — последней");
    }

    @Test
    @DisplayName("Потоки случайности журнала изменений — только cdc.*, с прежними не пересекаются")
    void cdcStreamNamesAreDisjoint() throws IOException {
        Path data = Cli.dataDir(new MovDataset()).toAbsolutePath().normalize();
        Path mov = data.resolve("src/main/java/io/hammerhall/data/mov");
        Set<String> cdc = streams(mov.resolve("cdc"));
        Set<String> before = new TreeSet<>(streams(mov.resolve("site")));
        before.addAll(streams(mov.resolve("build")));
        before.addAll(streams(mov.resolve("player")));
        assertTrue(cdc.size() >= 6, "потоков cdc: " + cdc);
        for (String s : cdc) assertTrue(s.startsWith("cdc."), "поток " + s + " — не cdc.*");
        for (String s : before) assertFalse(s.startsWith("cdc."), "прежний поток " + s + " — cdc.*");
    }

    /** Имена потоков в исходниках папки: {@code stream("…")}. */
    static Set<String> streams(Path dir) throws IOException {
        Pattern p = Pattern.compile("stream\\(\"([^\"]+)\"\\)");
        Set<String> out = new TreeSet<>();
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path f : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                Matcher m = p.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (m.find()) out.add(m.group(1));
            }
        }
        return out;
    }

    @Test
    @DisplayName("Потоки случайности: у player — только player.*, с прежними модулями и ядром не пересекаются")
    void streamNamesAreDisjoint() throws IOException {
        Path data = Cli.dataDir(new MovDataset()).toAbsolutePath().normalize();
        Path mov = data.resolve("src/main/java/io/hammerhall/data/mov");
        Path core = data.getParent().resolve("core/src/main/java");
        Set<String> player = streams(mov.resolve("player"));
        Set<String> before = new TreeSet<>(streams(mov.resolve("site")));
        before.addAll(streams(mov.resolve("build")));
        if (Files.isDirectory(core)) before.addAll(streams(core));
        assertTrue(player.size() >= 8, "потоков player: " + player);
        assertTrue(before.size() >= 10, "прежних потоков: " + before);
        for (String s : player) assertTrue(s.startsWith("player."), "поток " + s + " — не player.*");
        for (String s : before) assertFalse(s.startsWith("player."), "прежний поток " + s + " — player.*");
        Set<String> both = new TreeSet<>(player);
        both.retainAll(before);
        assertEquals(Set.of(), both, "общие имена потоков");
    }

    @Test
    @DisplayName("Схема: прежние таблицы — те же и в том же порядке, дальше таблицы плеера, в конце — журнал изменений")
    void schemaAppendsOnly() {
        List<String> names = MovSchema.build().tables().stream().map(t -> t.name()).toList();
        List<String> before = new ArrayList<>(MovSchema.TABLES);
        before.addAll(SiteSchema.TABLES);
        assertEquals(before, names.subList(0, before.size()));
        List<String> after = new ArrayList<>(PlayerSchema.TABLES);
        after.addAll(io.hammerhall.data.mov.cdc.CdcSchema.TABLES);
        assertEquals(after, names.subList(before.size(), names.size()));
    }
}
