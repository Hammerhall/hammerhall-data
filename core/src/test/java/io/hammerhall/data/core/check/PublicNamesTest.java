package io.hammerhall.data.core.check;

import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Отпечатки внутренних имён: проверка механизма на подставных словах — сами имена в тестах тоже не пишем. */
class PublicNamesTest {
    static final Set<String> LAT = Set.of(PublicNames.fingerprint("qwex"), PublicNames.fingerprint("zorbix"));
    static final Set<String> CYR = Set.of(PublicNames.fingerprint("пробник"));

    @Test
    void fingerprintIsShortSha256() {
        assertEquals("2cf24dba5fb0a30e", PublicNames.fingerprint("hello"));
        assertEquals(16, PublicNames.fingerprint("x").length());
    }

    @Test
    void latinIsFoundInsideWords() {
        assertTrue(PublicNames.contains("Phone Qwex 8", LAT, CYR));
        assertTrue(PublicNames.contains("ООО «Zorbixa Рус»", LAT, CYR));
        assertTrue(PublicNames.contains("aqwexb", LAT, CYR));
        assertFalse(PublicNames.contains("Qwe x", LAT, CYR));
    }

    @Test
    void cyrillicOnlyAsWholeWord() {
        assertTrue(PublicNames.contains("новый Пробник!", LAT, CYR));
        assertFalse(PublicNames.contains("пробники", LAT, CYR));
    }

    @Test
    void realFingerprintsAreWellFormed() {
        assertEquals(8, PublicNames.LATIN.size());
        assertEquals(11, PublicNames.CYRILLIC.size());
        assertFalse(PublicNames.isInternal("Воронеж, воронка, Forge, Flint, Kremen"));
    }

    /** Поиск по папке: разжатый .tsv.gz, тексты, имена файлов; target/ и work/ — мимо; число слов, а не сами слова. */
    @Test
    void scanReadsReleaseAndSourcesButSkipsBuildDirs(@TempDir Path dir) throws IOException {
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("brands.tsv.gz"), 6)) {
            f.line("id\tname");
            f.line("1\tVelmara");
            f.line("2\tZorbix Рус");
        }
        Files.writeString(dir.resolve("SOURCE.md"), "# Набор\nновый Пробник и обычные слова\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("clean.txt"), "Forge, Flint, Kremen", StandardCharsets.UTF_8);
        Files.createDirectories(dir.resolve("target"));
        Files.writeString(dir.resolve("target/qwex.txt"), "qwex", StandardCharsets.UTF_8);
        Files.createDirectories(dir.resolve("src/work"));
        Files.writeString(dir.resolve("src/work/a.txt"), "qwex", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("src/qwex-notes.txt"), "имя файла тоже проверяется", StandardCharsets.UTF_8);
        PublicNames.Scan s = PublicNames.scan(dir, LAT, CYR);
        assertEquals(Map.of("SOURCE.md", 1, "brands.tsv.gz", 1, "src/qwex-notes.txt", 1), s.hits());
        assertEquals(4, s.files(), "target/ и work/ не читаются");
        assertFalse(s.clean());
        assertTrue(PublicNames.scan(dir.resolve("clean.txt"), LAT, CYR).clean());
    }

    /**
     * Поля «как есть» из внешнего источника: подставное слово в их значениях пропускается, а то же слово в
     * непомеченном поле, в заголовке файла (имя помеченного поля) и в SOURCE.md — находится. Без пометок — как раньше.
     */
    @Test
    void verbatimColumnsSkipOnlyTheirValues(@TempDir Path dir) throws IOException {
        Schema schema = new Schema("t", "t-data-v1").group("g", "Группа")
                .add(Table.of("places", "g", "Места").title("Места")
                        .col("code", ColType.TEXT, "Код").source("ext").verbatimSource()
                        .col("name", ColType.TEXT, "Название").source("ext").verbatimSource()
                        .col("note", ColType.TEXT, "Своё поле").pk("code"))
                .add(Table.of("labels", "g", "Подписи").title("Подписи")
                        .col("code", ColType.TEXT, "Код").source("ext").verbatimSource()
                        .col("qwex_name", ColType.TEXT, "Поле с подставным словом в имени").source("ext").verbatimSource()
                        .pk("code"));
        assertEquals(List.of(), schema.validate());
        Map<String, Set<String>> verbatim = PublicNames.verbatimColumns(schema);
        assertEquals(Map.of("places.tsv.gz", Set.of("code", "name"), "labels.tsv.gz", Set.of("code", "qwex_name")), verbatim);

        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("places.tsv.gz"), 6)) {
            f.line("code\tname\tnote");
            f.line("A1\tQwex Field\tобычная заметка");
            f.line("ZORBIX\tНовый Пробник\tобычная заметка");
        }
        Files.writeString(dir.resolve("SOURCE.md"), "# Набор\nобычные слова\n", StandardCharsets.UTF_8);
        PublicNames.Scan s = PublicNames.scan(dir, verbatim, LAT, CYR);
        assertEquals(Map.of(), s.hits(), "слова в значениях помеченных полей — мимо");
        assertEquals(Map.of("places.tsv.gz", List.of("code", "name")), s.skipped());
        assertTrue(s.skippedSummary().contains("2 полей в 1 таблицах") && s.skippedSummary().contains("places.tsv.gz: code, name"),
                s.skippedSummary());
        assertEquals(Map.of("places.tsv.gz", 3), PublicNames.scan(dir, LAT, CYR).hits(), "без пометок — находятся");

        // то же слово в непомеченном поле
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("places.tsv.gz"), 6)) {
            f.line("code\tname\tnote");
            f.line("A1\tQwex Field\tзаметка про qwex");
        }
        assertEquals(Map.of("places.tsv.gz", 1), PublicNames.scan(dir, verbatim, LAT, CYR).hits(), "непомеченное поле");
        Files.delete(dir.resolve("places.tsv.gz"));

        // в заголовке (имя помеченного поля) и в SOURCE.md
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("labels.tsv.gz"), 6)) {
            f.line("code\tqwex_name");
            f.line("A1\tобычно");
        }
        Files.writeString(dir.resolve("SOURCE.md"), "# Набор\nQwex — и здесь\n", StandardCharsets.UTF_8);
        assertEquals(Map.of("labels.tsv.gz", 1, "SOURCE.md", 1), PublicNames.scan(dir, verbatim, LAT, CYR).hits(),
                "заголовок и тексты выпуска проверяются всегда");

        Schema bad = new Schema("t", "t-data-v1").group("g", "Группа")
                .add(Table.of("x", "g", "X").title("X").col("code", ColType.TEXT, "Код").verbatimSource().pk("code"));
        assertTrue(bad.validate().getFirst().contains("verbatimSource без source"), bad.validate().toString());
    }
    /**
     * Поля JSON — по значениям: подставное слово в строке нагрузки находится, ключи — по частям имени (склейка двух
     * обычных частей не находка, подставное слово частью ключа — находка), числа и литералы — не слова; без пометки поле
     * читается как текст целиком (склейка в ключе тогда — находка).
     */
    @Test
    void jsonColumnsAreScannedByValues(@TempDir Path dir) throws IOException {
        Schema schema = new Schema("t", "t-data-v1").group("g", "Группа")
                .add(Table.of("hooks", "g", "Вебхуки").title("Вебхуки")
                        .col("id", ColType.INT, "Доставка")
                        .col("body", ColType.JSON, "Тело")
                        .col("raw", ColType.JSON, "Как есть").nullable().source("ext").verbatimSource()
                        .pk("id"));
        assertEquals(List.of(), schema.validate());
        Map<String, Set<String>> json = PublicNames.jsonColumns(schema);
        assertEquals(Map.of("hooks.tsv.gz", Set.of("body")), json, "помеченное «как есть» — пропускается целиком");
        Map<String, Set<String>> verbatim = PublicNames.verbatimColumns(schema);

        // ключ «quWex» — склейка частей «qu» и «Wex»: подставное «qwex» в нём не находка, а сырым текстом — находка
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("hooks.tsv.gz"), 6)) {
            f.line("id\tbody\traw");
            f.line("1\t{\"qWex\":1,\"note\":\"обычная заметка\",\"n\":[true,null,12]}\t{\"x\":\"Zorbix\"}");
        }
        assertEquals(Map.of(), PublicNames.scan(dir, verbatim, json, LAT, CYR).hits(), "по частям ключа — чисто");
        Set<String> w = new java.util.TreeSet<>();
        PublicNames.jsonWords("{\"txId\":5,\"total_order\":1,\"HTTPStatus\":\"ok\",\"s\":\"два слова\"}", w);
        assertEquals(Set.of("tx", "Id", "total", "order", "HTTP", "Status", "ok", "два", "слова", "s"), w);
        assertEquals(Map.of("hooks.tsv.gz", 2), PublicNames.scan(dir, LAT, CYR).hits(), "без пометок — текстом целиком");

        // подставное слово в строке нагрузки и частью ключа
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("hooks.tsv.gz"), 6)) {
            f.line("id\tbody\traw");
            f.line("1\t{\"note\":\"заметка про qwex\"}\t");
            f.line("2\t{\"zorbixId\":1}\t");
        }
        assertEquals(Map.of("hooks.tsv.gz", 2), PublicNames.scan(dir, verbatim, json, LAT, CYR).hits(), "значение и часть ключа");
        // не разобралось — текст целиком
        try (GzipTsvFile f = new GzipTsvFile(dir.resolve("hooks.tsv.gz"), 6)) {
            f.line("id\tbody\traw");
            f.line("1\tnot json qwex\t");
        }
        assertEquals(Map.of("hooks.tsv.gz", 1), PublicNames.scan(dir, verbatim, json, LAT, CYR).hits());
    }
}
