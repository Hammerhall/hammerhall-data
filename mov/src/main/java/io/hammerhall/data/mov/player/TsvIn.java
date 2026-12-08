package io.hammerhall.data.mov.player;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * Чтение готовой таблицы выпуска ({@code <таблица>.tsv.gz} из папки прогона) построчно: поля — по именам заголовка, в
 * переиспользуемом массиве; пустое поле — пустая строка. Свой код модуля {@code player} (вход — опубликованные таблицы).
 */
final class TsvIn {
    private TsvIn() {
    }

    interface Row {
        void row(String[] f) throws IOException;
    }

    /** Строки таблицы: {@code cols} — нужные поля по имени (в массиве строки — в этом порядке); число строк. */
    static long read(Path dir, String table, List<String> cols, Row row) throws IOException {
        Path p = dir.resolve(table + ".tsv.gz");
        if (!Files.isRegularFile(p)) throw new IOException("нет таблицы " + p);
        long n = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(p), 1 << 16),
                StandardCharsets.UTF_8), 1 << 20)) {
            String head = r.readLine();
            if (head == null) throw new IOException(table + ": нет заголовка");
            List<String> h = Arrays.asList(head.split("\t", -1));
            int width = h.size();
            int[] at = new int[cols.size()];
            for (int i = 0; i < at.length; i++) {
                at[i] = h.indexOf(cols.get(i));
                if (at[i] < 0) throw new IOException(table + ": нет поля " + cols.get(i) + " в заголовке " + h);
            }
            String[] all = new String[width];
            String[] f = new String[at.length];
            for (String line; (line = r.readLine()) != null; ) {
                int k = 0, from = 0;
                for (int i = 0; i <= line.length() && k < width; i++) {
                    if (i == line.length() || line.charAt(i) == '\t') {
                        all[k++] = line.substring(from, i);
                        from = i + 1;
                    }
                }
                if (k != width) throw new IOException(table + ": строка " + (n + 2) + " — полей " + k);
                for (int i = 0; i < at.length; i++) f[i] = all[at[i]];
                row.row(f);
                n++;
            }
        }
        return n;
    }

    static int i(String s) {
        return s.isEmpty() ? -1 : Integer.parseInt(s);
    }

    static long l(String s) {
        return s.isEmpty() ? -1 : Long.parseLong(s);
    }

    static int index(String[] values, String v) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(v)) return i;
        throw new IllegalArgumentException("«" + v + "» не из " + Arrays.toString(values));
    }
}
