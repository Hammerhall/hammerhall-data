package io.hammerhall.data.crp.check;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Чтение таблицы выпуска для самопроверки — по строке, поля по имени; своё, независимое от записи. Числа со шкалой —
 * в целые единицы шкалы ({@link #units}).
 */
final class Tsv implements Closeable {
    private final BufferedReader in;
    private final Map<String, Integer> index = new HashMap<>();
    private final String[] f;
    private String line;
    long rows;

    Tsv(Path dir, String table) throws IOException {
        in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(dir.resolve(table + ".tsv.gz")),
                1 << 16), StandardCharsets.UTF_8), 1 << 16);
        String[] h = in.readLine().split("\t", -1);
        for (int i = 0; i < h.length; i++) index.put(h[i], i);
        f = new String[h.length];
    }

    int col(String name) {
        Integer i = index.get(name);
        if (i == null) throw new IllegalArgumentException("нет поля " + name);
        return i;
    }

    /** Следующая строка; false — конец. */
    boolean next() throws IOException {
        line = in.readLine();
        if (line == null) return false;
        int k = 0, s = 0;
        for (int i = 0; i < line.length(); i++) {
            if (line.charAt(i) == '\t') {
                f[k++] = line.substring(s, i);
                s = i + 1;
            }
        }
        f[k] = line.substring(s);
        rows++;
        return true;
    }

    String s(int c) {
        return f[c];
    }

    boolean nul(int c) {
        return f[c].isEmpty();
    }

    long l(int c) {
        return Long.parseLong(f[c]);
    }

    long lOr(int c, long dflt) {
        return f[c].isEmpty() ? dflt : Long.parseLong(f[c]);
    }

    /** «12.5» при шкале 8 → 1 250 000 000; пусто → {@code dflt}. */
    long u(int c, int scale, long dflt) {
        return f[c].isEmpty() ? dflt : units(f[c], scale);
    }

    static long units(String s, int scale) {
        boolean neg = s.startsWith("-");
        int p = neg ? 1 : 0;
        long v = 0;
        int frac = -1;
        for (; p < s.length(); p++) {
            char ch = s.charAt(p);
            if (ch == '.') {
                frac = 0;
                continue;
            }
            v = v * 10 + (ch - '0');
            if (frac >= 0) frac++;
        }
        if (frac > scale) throw new IllegalArgumentException("знаков больше шкалы " + scale + ": " + s);
        for (int i = Math.max(frac, 0); i < scale; i++) v *= 10;
        return neg ? -v : v;
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
