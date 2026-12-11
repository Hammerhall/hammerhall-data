package io.hammerhall.data.sto;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.sto.changes.CdcModule;
import io.hammerhall.data.sto.changes.RawModule;
import io.hammerhall.data.sto.changes.ScdModule;
import io.hammerhall.data.sto.feedback.FeedbackModule;
import io.hammerhall.data.sto.search.SearchModule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Расширение не трогает прежнее: модули {@code search}, {@code feedback} (Р3.2) и {@code scd}, {@code cdc}, {@code raw}
 * (Р3.4) — в конце списка, прежние таблицы прогона со всеми модулями — те же байты, что у прогона только прежних
 * (строки и {@code sha256_tsv} каждой); потоки случайности новых модулей — свои ({@code search.*}, {@code feedback.*},
 * {@code scd.*}, {@code cdc.*}, {@code raw.*}) и с прежними не пересекаются (по исходникам). Плюс стабильность новых
 * таблиц при продлении окна: короткий прогон — начало длинного (у журнала изменений и вебхуков окно — последние
 * 30 и 90 суток до «сейчас»: при продлении оно сдвигается, как у темы с ограниченным хранением).
 */
class ExtensionKeepsOldTablesTest {
    static final String TO = "2025-11-20";

    @TempDir
    static Path tmp;
    static Release.Result oldOnly, all;
    static Path allDir;

    @BeforeAll
    static void build() throws IOException {
        DatasetContract.assumeInputs(StoReleaseTest.STO);
        oldOnly = Cli.run(StoReleaseTest.STO, Map.of("profile", "small", "out", tmp.resolve("old").toString(), "to", TO,
                "modules", "orders"));
        allDir = tmp.resolve("all");
        all = Cli.run(StoReleaseTest.STO, Map.of("profile", "small", "out", allDir.toString(), "to", TO));
    }

    static List<String> newTables() {
        List<String> t = new ArrayList<>(SearchModule.TABLES);
        t.addAll(FeedbackModule.TABLES);
        t.addAll(ScdModule.TABLES);
        t.addAll(CdcModule.TABLES);
        t.addAll(RawModule.TABLES);
        return t;
    }

    @Test
    void newModulesComeLast() {
        List<Module> m = StoReleaseTest.STO.modules();
        assertEquals(List.of("search", "feedback", "scd", "cdc", "raw"),
                m.subList(m.size() - 5, m.size()).stream().map(Module::name).toList());
        assertEquals(43, StoSchema.build().tables().size());
        List<String> names = StoSchema.build().tables().stream().map(t -> t.name()).toList();
        assertEquals(newTables(), names.subList(32, 43), "новые таблицы — в конце схемы");
    }

    /** Проваленные самопроверки прогона (короткое окно не годится для коридоров прежних модулей — это не про расширение). */
    static List<String> failed(Release.Result r) {
        return r.report().results().stream().filter(x -> !x.ok()).map(x -> x.name()).toList();
    }

    @Test
    void oldTablesAreByteIdentical() {
        assertEquals(failed(oldOnly), failed(all), "расширение не добавляет проваленных самопроверок");
        Map<String, GzipTsvFile.Info> a = byName(oldOnly), b = byName(all);
        assertEquals(32, a.size(), "прежних таблиц");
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

    /** Имена потоков из исходников: {@code stream("…")} — прежние модули и новые. */
    @Test
    void randomStreamsDoNotOverlap() throws IOException {
        Path src = Cli.dataDir(StoReleaseTest.STO).resolve("src/main/java/io/hammerhall/data/sto");
        assertTrue(Files.isDirectory(src), src.toString());
        Pattern p = Pattern.compile("stream\\(\"([^\"]+)\"\\)");
        Set<String> old = new TreeSet<>(), fresh = new TreeSet<>();
        List<Path> files;
        try (Stream<Path> s = Files.walk(src)) {
            files = s.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
        for (Path f : files) {
            String rel = src.relativize(f).toString().replace('\\', '/');
            boolean isNew = rel.startsWith("search/") || rel.startsWith("feedback/") || rel.startsWith("ext/")
                    || rel.startsWith("changes/");
            Matcher m = p.matcher(Files.readString(f, StandardCharsets.UTF_8));
            while (m.find()) (isNew ? fresh : old).add(m.group(1));
        }
        assertTrue(old.size() > 20 && fresh.size() > 10, "потоков: прежних " + old.size() + ", новых " + fresh.size());
        List<String> prefixes = List.of("search.", "feedback.", "scd.", "cdc.", "raw.");
        for (String s : fresh) {
            assertTrue(prefixes.stream().anyMatch(s::startsWith), "поток нового модуля — со своей приставкой: " + s);
            assertTrue(!old.contains(s), "поток делят прежний и новый модули: " + s);
        }
        for (String s : old) assertTrue(prefixes.stream().noneMatch(s::startsWith), "прежний поток с новой приставкой: " + s);
        assertTrue(fresh.stream().filter(s -> s.startsWith("cdc.") || s.startsWith("raw.")).count() >= 5,
                "потоки журнала и вебхуков: " + fresh);
    }

    /**
     * Продление окна: что было фактом короткого прогона до его последних суток (поиск) или за двое суток до конца
     * (отзывы и вопросы), в длинном (общий {@code small}) — то же: запросы, показы и клики — строка в строку и с теми же
     * id; поданное — те же id и поля до статуса (модерация на срезе могла быть не закончена); голоса и вопросы — те же.
     */
    @Test
    void newTablesSurviveExtension() throws IOException {
        Path longDir = DatasetContract.small(StoReleaseTest.STO).dir();
        long cutoff = LocalDate.parse(TO).plusDays(1).toEpochDay() * 86_400L, end1 = cutoff - 86_400L,
                end2 = cutoff - 2 * 86_400L;
        List<String[]> sq = StoReleaseTest.rows(allDir, "search_queries");
        Map<String, String[]> lq = StoReleaseTest.byKey(StoReleaseTest.rows(longDir, "search_queries"), 0);
        Set<String> kept = new TreeSet<>();
        for (String[] s : sq) {
            if (Long.parseLong(s[1]) >= end1) continue;
            assertArrayEquals(s, lq.get(s[0] + "|"), "запрос " + s[0]);
            kept.add(s[0]);
        }
        assertTrue(kept.size() > 1000, "запросов до среза " + kept.size());
        Map<String, String[]> li = StoReleaseTest.byKey(StoReleaseTest.rows(longDir, "search_impressions"), 0, 1);
        for (String[] s : StoReleaseTest.rows(allDir, "search_impressions")) {
            if (kept.contains(s[0])) assertArrayEquals(s, li.get(s[0] + "|" + s[1] + "|"), "показ " + s[0]);
        }
        Map<String, String[]> lc = StoReleaseTest.byKey(StoReleaseTest.rows(longDir, "search_clicks"), 0, 1);
        for (String[] s : StoReleaseTest.rows(allDir, "search_clicks")) {
            if (kept.contains(s[0]) && Long.parseLong(s[3]) < end1) assertArrayEquals(s, lc.get(s[0] + "|" + s[1] + "|"), "клик " + s[0]);
        }
        Map<String, String[]> ls = StoReleaseTest.byKey(StoReleaseTest.rows(longDir, "review_submissions"), 0);
        int subs = 0;
        for (String[] s : StoReleaseTest.rows(allDir, "review_submissions")) {
            if (Long.parseLong(s[5]) >= end2) continue;
            String[] l = ls.get(s[0] + "|");
            assertTrue(l != null, "подача " + s[0]);
            for (int c = 0; c <= 9; c++) assertEquals(s[c], l[c], "подача " + s[0] + ", поле " + c);
            subs++;
        }
        assertTrue(subs > 10, "подач до среза " + subs);
        Map<String, String[]> lv = StoReleaseTest.byKey(StoReleaseTest.rows(longDir, "review_votes"), 0, 1);
        int votes = 0;
        for (String[] s : StoReleaseTest.rows(allDir, "review_votes")) {
            if (Long.parseLong(s[2]) >= end2) continue;
            String[] l = lv.get(s[0] + "|" + s[1] + "|");
            if (l == null) continue;
            assertArrayEquals(s, l, "голос " + s[0]);
            votes++;
        }
        assertTrue(votes > 0, "голосов до среза " + votes);
        Map<String, String[]> lp = StoReleaseTest.byKey(StoReleaseTest.rows(longDir, "product_questions"), 0);
        for (String[] s : StoReleaseTest.rows(allDir, "product_questions")) {
            if (Long.parseLong(s[3]) < end2) assertArrayEquals(s, lp.get(s[0] + "|"), "вопрос " + s[0]);
        }
    }
    /**
     * Продление окна у истории клиентов: версии, начавшиеся до конца короткого прогона, в длинном — те же (суррогатный
     * ключ, клиент, номер, город, сегмент, юрлицо, начало, причина); у закрытых в коротком — тот же конец.
     */
    @Test
    void customerVersionsSurviveExtension() throws IOException {
        Path longDir = DatasetContract.small(StoReleaseTest.STO).dir();
        long cutoff = LocalDate.parse(TO).plusDays(1).toEpochDay() * 86_400L;
        Map<String, String[]> lv = StoReleaseTest.byKey(StoReleaseTest.rows(longDir, "customer_versions"), 0);
        int same = 0;
        for (String[] s : StoReleaseTest.rows(allDir, "customer_versions")) {
            if (Long.parseLong(s[6]) >= cutoff) continue;
            String[] l = lv.get(s[0] + "|");
            assertTrue(l != null, "версия " + s[0]);
            for (int c : new int[]{0, 1, 2, 3, 4, 5, 6, 9}) assertEquals(s[c], l[c], "версия " + s[0] + ", поле " + c);
            if (!s[7].isEmpty()) assertEquals(s[7], l[7], "конец версии " + s[0]);
            same++;
        }
        assertTrue(same > 1000, "версий до среза " + same);
    }
}
