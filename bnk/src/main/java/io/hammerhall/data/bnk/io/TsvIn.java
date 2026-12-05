package io.hammerhall.data.bnk.io;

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
 * сверки с паспортом). Формат выпусков: TAB, без кавычек и экранирования, пустое поле — NULL.
 */
public final class TsvIn {
    /** Строка входа: поля по имени столбца. */
    public static final class Row {
        private final Map<String, Integer> index;
        private String[] f;

        Row(Map<String, Integer> index) {
            this.index = index;
        }

        public String get(String col) {
            Integer i = index.get(col);
            if (i == null) throw new IllegalArgumentException("нет столбца «" + col + "»; есть " + index.keySet());
            return i < f.length ? f[i] : "";
        }

        public boolean isNull(String col) {
            return get(col).isEmpty();
        }

        public long getLong(String col) {
            return Long.parseLong(get(col));
        }

        public int getInt(String col) {
            return Integer.parseInt(get(col));
        }

        /** Деньги «123.45» → сотые (123 45). */
        public long getMinor(String col) {
            String s = get(col);
            int dot = s.indexOf('.');
            if (dot < 0) return Long.parseLong(s) * 100;
            String frac = (s.substring(dot + 1) + "00").substring(0, 2);
            long whole = Long.parseLong(s.substring(0, dot));
            long f2 = Long.parseLong(frac);
            return s.startsWith("-") ? whole * 100 - f2 : whole * 100 + f2;
        }

        public boolean has(String col) {
            return index.containsKey(col);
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
                row.f = line.split("\t", -1);
                handler.row(row);
                rows++;
            }
            // дочитать хвост (пустые строки и т. п.) — сумма считается по всему содержимому
            byte[] buf = new byte[8192];
            while (in.read(buf) >= 0) {
                // сумма копится в DigestInputStream
            }
        }
        return new Result(rows, HexFormat.of().formatHex(md.digest()));
    }
}
