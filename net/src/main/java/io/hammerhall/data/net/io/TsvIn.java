package io.hammerhall.data.net.io;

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
 * сверки с паспортом). Формат выпусков: TAB, без кавычек и экранирования, пустое поле — NULL. Строка делится на поля
 * без регулярных выражений: входы — десятки миллионов строк.
 */
public final class TsvIn {
    /** Строка входа: поля по номеру столбца ({@link Header#col}). */
    public static final class Row {
        private final String[] f;
        private int n;
        private String line;
        private final int[] start;
        private final int[] end;

        Row(int width) {
            f = new String[width];
            start = new int[width];
            end = new int[width];
        }

        void set(String l) {
            line = l;
            n = 0;
            int s = 0;
            for (int i = 0; i <= l.length() && n < start.length; i++) {
                if (i == l.length() || l.charAt(i) == '\t') {
                    start[n] = s;
                    end[n] = i;
                    f[n] = null;
                    n++;
                    s = i + 1;
                }
            }
            for (int k = n; k < start.length; k++) {
                start[k] = 0;
                end[k] = 0;
                f[k] = "";
            }
        }

        public String get(int c) {
            String v = f[c];
            if (v == null) {
                v = line.substring(start[c], end[c]);
                f[c] = v;
            }
            return v;
        }

        public boolean isNull(int c) {
            return end[c] == start[c];
        }

        /** Целое без создания строки. */
        public long getLong(int c) {
            int s = start[c], e = end[c];
            if (s == e) throw new IllegalArgumentException("пустое поле " + c + " в «" + line + "»");
            boolean neg = line.charAt(s) == '-';
            if (neg) s++;
            long v = 0;
            for (int i = s; i < e; i++) {
                char ch = line.charAt(i);
                if (ch < '0' || ch > '9') return Long.parseLong(line.substring(start[c], end[c]));
                v = v * 10 + (ch - '0');
            }
            return neg ? -v : v;
        }

        public int getInt(int c) {
            return Math.toIntExact(getLong(c));
        }

        /** Деньги «123.45» → сотые; знак сохраняется. */
        public long getMinor(int c) {
            String s = get(c);
            int dot = s.indexOf('.');
            if (dot < 0) return Long.parseLong(s) * 100;
            String frac = (s.substring(dot + 1) + "00").substring(0, 2);
            long whole = Long.parseLong(s.substring(0, dot));
            long f2 = Long.parseLong(frac);
            return s.startsWith("-") ? whole * 100 - f2 : whole * 100 + f2;
        }
    }

    /** Заголовок: номер столбца по имени. */
    public static final class Header {
        private final Map<String, Integer> index = new HashMap<>();
        private final Path file;

        Header(Path file, String[] h) {
            this.file = file;
            for (int i = 0; i < h.length; i++) index.put(h[i], i);
        }

        public int col(String name) {
            Integer i = index.get(name);
            if (i == null) throw new IllegalArgumentException(file + ": нет столбца «" + name + "»; есть " + index.keySet());
            return i;
        }

        int width() {
            return index.size();
        }
    }

    public interface Reader {
        /** Заголовок прочитан — найти номера нужных столбцов; вернуть обработчик строк. */
        RowHandler open(Header h);
    }

    public interface RowHandler {
        void row(Row r) throws IOException;
    }

    /** Итог чтения: строк данных и sha256 разжатого содержимого. */
    public record Result(long rows, String sha256Tsv) {
    }

    private TsvIn() {
    }

    public static Result read(Path gz, Reader reader) throws IOException {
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
            Header h = new Header(gz, header.split("\t", -1));
            RowHandler handler = reader.open(h);
            Row row = new Row(h.width());
            String line;
            while ((line = br.readLine()) != null) {
                row.set(line);
                handler.row(row);
                rows++;
            }
            byte[] buf = new byte[8192];
            while (in.read(buf) >= 0) {
                // сумма копится в DigestInputStream до конца потока
            }
        }
        return new Result(rows, HexFormat.of().formatHex(md.digest()));
    }
}
