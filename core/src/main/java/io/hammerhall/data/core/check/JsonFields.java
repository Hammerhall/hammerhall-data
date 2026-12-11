package io.hammerhall.data.core.check;

import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * Самопроверка ядра для полей JSON (тип схемы {@code JSON}): по тексту готового файла выпуска, а не по тому, что модуль
 * передал приёмнику. В каждой строке таблицы с полями JSON — ровно столько полей, сколько в описании, а каждое непустое
 * значение поля JSON разбирается ({@link Json#parse}) и компактная запись разобранного ({@link Json#compact}) даёт те
 * же байты: ни пробелов, ни экранирования, ни повторов ключей, ни TAB, перевода строки и обратной косой. Таблицы без
 * полей JSON не читаются — у прежних наборов отчёт сборки не меняется.
 */
public final class JsonFields {
    private JsonFields() {
    }

    /** Поля JSON таблицы, по порядку описания. */
    public static List<String> columns(Table t) {
        List<String> out = new ArrayList<>();
        for (Column c : t.columns()) if (c.type() == ColType.JSON) out.add(c.name());
        return out;
    }

    /** Проверить файлы {@code tables} в папке выпуска {@code dir}: по строке отчёта на таблицу с полями JSON. */
    public static void check(Path dir, Schema schema, List<String> tables, CheckReport report) throws IOException {
        for (String name : tables) {
            Table t = schema.table(name);
            List<String> cols = columns(t);
            if (cols.isEmpty()) continue;
            Path f = dir.resolve(name + ".tsv.gz");
            if (!Files.isRegularFile(f)) continue;
            Stats s = file(f, t);
            report.expectNone("JSON " + name + ": разбор и запись обратно — те же байты", s.bad, s.examples,
                    "значений " + s.values + " в полях " + String.join(", ", cols) + ", строк " + s.rows);
        }
    }

    /** Итог по файлу: строк, непустых значений JSON, нарушений и первые примеры. */
    public record Stats(long rows, long values, long bad, List<String> examples) {
    }

    /** Прочитать файл таблицы и проверить её поля JSON. */
    public static Stats file(Path gz, Table t) throws IOException {
        int width = t.width();
        boolean[] json = new boolean[width];
        for (int i = 0; i < width; i++) json[i] = t.columns().get(i).type() == ColType.JSON;
        long rows = 0, values = 0, bad = 0;
        List<String> examples = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(gz), 1 << 16),
                StandardCharsets.UTF_8), 1 << 16)) {
            String header = r.readLine();
            if (!t.header().equals(header)) {
                return new Stats(0, 0, 1, List.of("заголовок «" + header + "» ≠ описанию «" + t.header() + "»"));
            }
            for (String line; (line = r.readLine()) != null; ) {
                rows++;
                String[] v = line.split("\t", -1);
                if (v.length != width) {
                    bad++;
                    if (examples.size() < 5) examples.add("строка " + rows + ": полей " + v.length + ", а в описании " + width);
                    continue;
                }
                for (int i = 0; i < width; i++) {
                    if (!json[i] || v[i].isEmpty()) continue;
                    values++;
                    try {
                        Json.canonical(v[i]);
                    } catch (IllegalArgumentException e) {
                        bad++;
                        if (examples.size() < 5) examples.add("строка " + rows + ", " + t.columns().get(i).name() + ": " + e.getMessage());
                    }
                }
            }
        }
        return new Stats(rows, values, bad, examples);
    }
}
