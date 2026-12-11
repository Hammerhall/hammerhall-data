package io.hammerhall.data.mov.cdc;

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
 * Опубликованная таблица прогона из папки выпуска — строками TSV (без разбора: строка — одна строка Java, поля — по
 * запросу). Расширение читает только готовые таблицы, модели прежних модулей не трогает.
 */
final class Released {
    final List<String> header;
    final List<String> lines = new ArrayList<>();

    private Released(List<String> header) {
        this.header = header;
    }

    static BufferedReader open(Path f) throws IOException {
        return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f), 1 << 16),
                StandardCharsets.UTF_8), 1 << 16);
    }

    static Released read(Path dir, String table) throws IOException {
        try (BufferedReader r = open(dir.resolve(table + ".tsv.gz"))) {
            Released t = new Released(List.of(r.readLine().split("\t", -1)));
            for (String line; (line = r.readLine()) != null; ) t.lines.add(line);
            return t;
        }
    }

    int col(String name) {
        int i = header.indexOf(name);
        if (i < 0) throw new IllegalArgumentException("нет столбца " + name + " в " + header);
        return i;
    }

    int size() {
        return lines.size();
    }

    String[] row(int i) {
        String[] f = lines.get(i).split("\t", -1);
        if (f.length != header.size()) throw new IllegalStateException("строка " + i + ": полей " + f.length);
        return f;
    }

    static String join(String[] f) {
        return String.join("\t", f);
    }

    static long longOr(String s, long dflt) {
        return s.isEmpty() ? dflt : Long.parseLong(s);
    }
}
