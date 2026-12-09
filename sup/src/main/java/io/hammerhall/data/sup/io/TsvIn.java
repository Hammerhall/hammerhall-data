package io.hammerhall.data.sup.io;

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
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Чтение входа — {@code .tsv.gz} выпуска другого набора: заголовок, строки по одной, sha256 разжатого содержимого (для
 * сверки с паспортом). Формат выпусков: TAB, без кавычек и экранирования, пустое поле — NULL. Поля строки режутся
 * лениво: большие входы (операции банка, запросы на краю) читаются, не создавая строк для ненужных полей.
 */
public final class TsvIn {
    /** Строка входа: поля по имени столбца (номер столбца — {@link #col}). */
    public static final class Row {
        private final Map<String, Integer> index;
        private String line;
        private final int[] start;
        private final int[] end;
        private int n;

        Row(Map<String, Integer> index) {
            this.index = index;
            this.start = new int[index.size() + 1];
            this.end = new int[index.size() + 1];
        }

        void set(String l) {
            line = l;
            n = 0;
            int from = 0, len = l.length();
            while (n < start.length) {
                int t = l.indexOf('\t', from);
                start[n] = from;
                end[n] = t < 0 ? len : t;
                n++;
                if (t < 0) break;
                from = t + 1;
            }
        }

        /** Номер столбца (для быстрых обращений в цикле). */
        public int col(String name) {
            Integer i = index.get(name);
            if (i == null) throw new IllegalArgumentException("нет столбца «" + name + "»; есть " + index.keySet());
            return i;
        }

        public String get(int i) {
            return i < n ? line.substring(start[i], end[i]) : "";
        }

        public String get(String col) {
            return get(col(col));
        }

        public boolean isNull(int i) {
            return i >= n || start[i] == end[i];
        }

        public boolean isNull(String col) {
            return isNull(col(col));
        }

        /** Поле равно строке {@code s} (без создания подстроки). */
        public boolean is(int i, String s) {
            return i < n && end[i] - start[i] == s.length() && line.startsWith(s, start[i]);
        }

        public long getLong(int i) {
            long v = 0;
            int a = start[i], b = end[i];
            boolean neg = line.charAt(a) == '-';
            if (neg) a++;
            if (a >= b) throw new NumberFormatException("пустое число: " + line);
            for (int k = a; k < b; k++) {
                char c = line.charAt(k);
                if (c < '0' || c > '9') throw new NumberFormatException("не число: «" + get(i) + "»");
                v = v * 10 + (c - '0');
            }
            return neg ? -v : v;
        }

        public long getLong(String col) {
            return getLong(col(col));
        }

        public int getInt(int i) {
            return (int) getLong(i);
        }

        public int getInt(String col) {
            return getInt(col(col));
        }

        /** Деньги «123.45» → сотые (123 45). */
        public long getMinor(int i) {
            String s = get(i);
            int dot = s.indexOf('.');
            if (dot < 0) return Long.parseLong(s) * 100;
            String frac = (s.substring(dot + 1) + "00").substring(0, 2);
            long whole = Long.parseLong(s.substring(0, dot));
            long f2 = Long.parseLong(frac);
            return s.startsWith("-") ? whole * 100 - f2 : whole * 100 + f2;
        }

        public long getMinor(String col) {
            return getMinor(col(col));
        }

        /** Момент или 0, если пусто. */
        public long moment(int i) {
            return isNull(i) ? 0 : getLong(i);
        }
    }

    public interface RowHandler {
        void row(Row r) throws IOException;
    }

    /** Итог чтения: строк данных и sha256 разжатого содержимого. */
    public record Result(long rows, String sha256Tsv) {
    }

    private TsvIn() {
    }

    public static Result read(Path gz, RowHandler handler) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        long rows = 0;
        try (InputStream raw = Files.newInputStream(gz);
             DigestInputStream in = new DigestInputStream(new GZIPInputStream(raw, 1 << 16), md);
             BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 16)) {
            String header = br.readLine();
            if (header == null) throw new IOException(gz + ": пустой файл");
            String[] h = header.split("\t", -1);
            Map<String, Integer> index = new HashMap<>();
            for (int i = 0; i < h.length; i++) index.put(h[i], i);
            Row row = new Row(index);
            String line;
            while ((line = br.readLine()) != null) {
                row.set(line);
                handler.row(row);
                rows++;
            }
            byte[] buf = new byte[8192];
            while (in.read(buf) >= 0) {
                // сумма копится в DigestInputStream
            }
        }
        return new Result(rows, HexFormat.of().formatHex(md.digest()));
    }
}
