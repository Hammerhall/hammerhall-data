package io.hammerhall.data.hld.io;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Чтение входа — {@code .tsv.gz} выпуска соседнего набора потоком: заголовок, строки по одной (поля — без кавычек и
 * экранирования, пустое — NULL). Поле берётся по номеру столбца ({@link Reader#col}) — без поиска по имени на каждой
 * строке: входы бывают в сотни миллионов строк.
 */
public final class Tsv {
    private Tsv() {
    }

    /** Строка входа: поля по номеру столбца. */
    public static final class Row {
        private String[] f = new String[16];
        private int n;

        void set(String line) {
            int count = 1;
            for (int i = 0; i < line.length(); i++) if (line.charAt(i) == '\t') count++;
            if (f.length < count) f = new String[count * 2];
            int start = 0, k = 0;
            for (int i = 0; i <= line.length(); i++) {
                if (i == line.length() || line.charAt(i) == '\t') {
                    f[k++] = line.substring(start, i);
                    start = i + 1;
                }
            }
            n = k;
        }

        public String get(int c) {
            return c < n ? f[c] : "";
        }

        public boolean isNull(int c) {
            return get(c).isEmpty();
        }

        public long getLong(int c) {
            return Long.parseLong(get(c));
        }

        public int getInt(int c) {
            return Integer.parseInt(get(c));
        }

        public long getLongOr(int c, long dflt) {
            String s = get(c);
            return s.isEmpty() ? dflt : Long.parseLong(s);
        }

        public int getIntOr(int c, int dflt) {
            String s = get(c);
            return s.isEmpty() ? dflt : Integer.parseInt(s);
        }

        public double getDouble(int c) {
            return Double.parseDouble(get(c));
        }

        public LocalDate getDate(int c) {
            String s = get(c);
            return s.isEmpty() ? null : LocalDate.parse(s);
        }

        public boolean getBool(int c) {
            return "t".equals(get(c));
        }

        /** Деньги «123.45» → копейки (сотые). */
        public long getMinor(int c) {
            return minor(get(c));
        }

        public long getMinorOr(int c, long dflt) {
            String s = get(c);
            return s.isEmpty() ? dflt : minor(s);
        }
    }

    /** «123.45» → 12345; «-0.5» → -50; «7» → 700. Больше двух знаков — округление половины вверх. */
    public static long minor(String s) {
        boolean neg = s.startsWith("-");
        String a = neg ? s.substring(1) : s;
        int dot = a.indexOf('.');
        long whole = Long.parseLong(dot < 0 ? a : a.substring(0, dot));
        long frac = 0;
        if (dot >= 0) {
            String fr = a.substring(dot + 1);
            String two = (fr + "00").substring(0, 2);
            frac = Long.parseLong(two);
            if (fr.length() > 2 && fr.charAt(2) >= '5') frac++;
        }
        long v = whole * 100 + frac;
        return neg ? -v : v;
    }

    public interface Handler {
        void row(Row r) throws IOException;
    }

    /** Открытый вход: номера столбцов по заголовку и обход строк. */
    public static final class Reader {
        private final Path path;
        private final Map<String, Integer> index = new HashMap<>();

        public Reader(Path path) throws IOException {
            this.path = path;
            try (BufferedReader br = open(path)) {
                String h = br.readLine();
                if (h == null) throw new IOException(path + ": пустой файл");
                String[] cols = h.split("\t", -1);
                for (int i = 0; i < cols.length; i++) index.put(cols[i], i);
            }
        }

        public int col(String name) {
            Integer i = index.get(name);
            if (i == null) throw new IllegalArgumentException(path.getFileName() + ": нет столбца «" + name + "»; есть " + index.keySet());
            return i;
        }

        public boolean has(String name) {
            return index.containsKey(name);
        }

        public long each(Handler h) throws IOException {
            long rows = 0;
            Row row = new Row();
            try (BufferedReader br = open(path)) {
                br.readLine();
                String line;
                while ((line = br.readLine()) != null) {
                    row.set(line);
                    h.row(row);
                    rows++;
                }
            }
            return rows;
        }

        /** Обход одного целого столбца без разбора остальных полей (ключи на десятках миллионов строк); пустое — пропуск. */
        public long eachLong(int col, java.util.function.LongConsumer h) throws IOException {
            long rows = 0;
            try (BufferedReader br = open(path)) {
                br.readLine();
                String line;
                while ((line = br.readLine()) != null) {
                    rows++;
                    int i = 0, k = 0, n = line.length();
                    while (k < col && i < n) if (line.charAt(i++) == '\t') k++;
                    if (k < col || i >= n || line.charAt(i) == '\t') continue;
                    boolean neg = line.charAt(i) == '-';
                    if (neg) i++;
                    long v = 0;
                    for (; i < n && line.charAt(i) != '\t'; i++) {
                        char c = line.charAt(i);
                        if (c < '0' || c > '9') throw new IOException(path.getFileName() + ": в столбце " + col + " не целое: " + line);
                        v = v * 10 + (c - '0');
                    }
                    h.accept(neg ? -v : v);
                }
            }
            return rows;
        }

        public Path path() {
            return path;
        }

        /** Обход строк по одной (для слияния двух отсортированных входов); строка курсора переиспользуется. */
        public Cursor cursor() throws IOException {
            BufferedReader br = open(path);
            br.readLine();
            return new Cursor(br);
        }
    }

    /** Курсор по строкам входа: {@link #next()} — следующая строка в {@link #row()}. */
    public static final class Cursor implements AutoCloseable {
        private final BufferedReader br;
        private final Row row = new Row();

        Cursor(BufferedReader br) {
            this.br = br;
        }

        public boolean next() throws IOException {
            String line = br.readLine();
            if (line == null) return false;
            row.set(line);
            return true;
        }

        public Row row() {
            return row;
        }

        @Override
        public void close() throws IOException {
            br.close();
        }
    }

    public static Reader open(Path p, String... required) throws IOException {
        Reader r = new Reader(p);
        for (String c : required) r.col(c);
        return r;
    }

    private static BufferedReader open(Path gz) throws IOException {
        InputStream in = new GZIPInputStream(Files.newInputStream(gz), 1 << 16);
        return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 17);
    }

    /** Итог сверки: строк данных и sha256 разжатого содержимого. */
    public record Digest(long rows, String sha256Tsv) {
    }

    /** sha256 разжатого содержимого и число строк данных (без заголовка). */
    public static Digest digest(Path gz) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        long lines = 0;
        try (InputStream in = new DigestInputStream(new GZIPInputStream(Files.newInputStream(gz), 1 << 16), md)) {
            byte[] buf = new byte[1 << 17];
            int n;
            while ((n = in.read(buf)) > 0) for (int i = 0; i < n; i++) if (buf[i] == '\n') lines++;
        }
        return new Digest(Math.max(0, lines - 1), HexFormat.of().formatHex(md.digest()));
    }
}
