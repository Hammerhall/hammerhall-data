package io.hammerhall.data.gam.chat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * Чтение готовой таблицы прогона ({@code <таблица>.tsv.gz} из папки выпуска) построчно, по байтам: поля — срезы строки
 * без лишних строк Java, числа разбираются на месте. Свой код новых модулей ({@code chat}, {@code moderation}): их вход —
 * опубликованные таблицы. Для больших таблиц ({@code participants}, {@code sessions}) — {@link #open} и {@link #next}.
 */
public final class Tsv implements AutoCloseable {
    private final String table;
    private final InputStream in;
    private final byte[] buf = new byte[1 << 16];
    private int pos, lim;
    private byte[] line = new byte[1024];
    private int len;
    private final int[] at;
    private final int[] start, end;
    private final int width;
    private long rows;

    private Tsv(Path dir, String table, List<String> cols) throws IOException {
        this.table = table;
        Path p = dir.resolve(table + ".tsv.gz");
        if (!Files.isRegularFile(p)) throw new IOException("нет таблицы " + p);
        in = new GZIPInputStream(Files.newInputStream(p), 1 << 16);
        if (!readLine()) throw new IOException(table + ": нет заголовка");
        List<String> head = Arrays.asList(new String(line, 0, len, StandardCharsets.UTF_8).split("\t", -1));
        width = head.size();
        start = new int[width];
        end = new int[width];
        at = new int[cols.size()];
        for (int i = 0; i < at.length; i++) {
            at[i] = head.indexOf(cols.get(i));
            if (at[i] < 0) throw new IOException(table + ": нет поля " + cols.get(i) + " в заголовке " + head);
        }
    }

    /** Таблица {@code table} прогона в папке {@code dir}; {@code cols} — нужные поля (дальше — по номеру в этом списке). */
    public static Tsv open(Path dir, String table, List<String> cols) throws IOException {
        return new Tsv(dir, table, cols);
    }

    public interface Row {
        void row(Tsv r) throws IOException;
    }

    /** Все строки таблицы; итог — число строк. */
    public static long read(Path dir, String table, List<String> cols, Row row) throws IOException {
        try (Tsv t = open(dir, table, cols)) {
            while (t.next()) row.row(t);
            return t.rows;
        }
    }

    private boolean readLine() throws IOException {
        len = 0;
        while (true) {
            if (pos == lim) {
                lim = in.read(buf, 0, buf.length);
                pos = 0;
                if (lim <= 0) {
                    lim = 0;
                    return len > 0;
                }
            }
            int i = pos;
            while (i < lim && buf[i] != '\n') i++;
            int n = i - pos;
            if (len + n > line.length) line = Arrays.copyOf(line, Math.max(line.length * 2, len + n));
            System.arraycopy(buf, pos, line, len, n);
            len += n;
            if (i < lim) {
                pos = i + 1;
                return true;
            }
            pos = lim;
        }
    }

    /** Следующая строка; {@code false} — таблица кончилась. */
    public boolean next() throws IOException {
        if (!readLine()) return false;
        int k = 0, from = 0;
        for (int i = 0; i < len; i++) {
            if (line[i] == '\t') {
                if (k >= width - 1) throw new IOException(table + ": строка " + (rows + 2) + " — полей больше " + width);
                start[k] = from;
                end[k++] = i;
                from = i + 1;
            }
        }
        start[k] = from;
        end[k++] = len;
        if (k != width) throw new IOException(table + ": строка " + (rows + 2) + " — полей " + k + " из " + width);
        rows++;
        return true;
    }

    public long rows() {
        return rows;
    }

    public boolean isNull(int c) {
        return start[at[c]] == end[at[c]];
    }

    /** Целое поле; NULL — {@code nullValue}. */
    public long num(int c, long nullValue) {
        int s = start[at[c]], e = end[at[c]];
        if (s == e) return nullValue;
        boolean neg = line[s] == '-';
        if (neg) s++;
        long v = 0;
        for (int i = s; i < e; i++) {
            int d = line[i] - '0';
            if (d < 0 || d > 9) throw new NumberFormatException(table + ": не целое «" + str(c) + "»");
            v = v * 10 + d;
        }
        return neg ? -v : v;
    }

    public long num(int c) {
        if (isNull(c)) throw new IllegalStateException(table + ": NULL в поле " + c);
        return num(c, 0);
    }

    public int i(int c) {
        return Math.toIntExact(num(c));
    }

    /** Деньги «123.45» → сотые; NULL — {@code nullValue}. */
    public long minor(int c, long nullValue) {
        if (isNull(c)) return nullValue;
        String s = str(c);
        int dot = s.indexOf('.');
        if (dot < 0) return Long.parseLong(s) * 100;
        String frac = (s.substring(dot + 1) + "00").substring(0, 2);
        long whole = Long.parseLong(s.substring(0, dot));
        long f2 = Long.parseLong(frac);
        return s.startsWith("-") ? whole * 100 - f2 : whole * 100 + f2;
    }

    public String str(int c) {
        int s = start[at[c]], e = end[at[c]];
        return new String(line, s, e - s, StandardCharsets.UTF_8);
    }

    /** Поле равно ASCII-строке {@code v} (без создания строки). */
    public boolean is(int c, String v) {
        int s = start[at[c]], e = end[at[c]];
        if (e - s != v.length()) return false;
        for (int i = 0; i < v.length(); i++) if (line[s + i] != v.charAt(i)) return false;
        return true;
    }

    /** Номер значения поля в списке {@code values} (ASCII); нет — исключение. */
    public int index(int c, String[] values) {
        for (int i = 0; i < values.length; i++) if (is(c, values[i])) return i;
        throw new IllegalArgumentException(table + ": «" + str(c) + "» не из " + Arrays.toString(values));
    }

    @Override
    public void close() throws IOException {
        in.close();
    }

    /** Растущий массив long (без упаковки). */
    public static final class Longs {
        long[] a = new long[1024];
        int n;

        public void add(long v) {
            if (n == a.length) a = Arrays.copyOf(a, a.length * 2);
            a[n++] = v;
        }

        public long get(int i) {
            return a[i];
        }

        public void set(int i, long v) {
            if (i >= n) throw new IndexOutOfBoundsException(i);
            a[i] = v;
        }

        public void clear() {
            n = 0;
        }

        public int size() {
            return n;
        }

        public long[] toArray() {
            return Arrays.copyOf(a, n);
        }
    }

    /** Растущий массив int. */
    public static final class Ints {
        int[] a = new int[1024];
        int n;

        public void add(int v) {
            if (n == a.length) a = Arrays.copyOf(a, a.length * 2);
            a[n++] = v;
        }

        public int get(int i) {
            return a[i];
        }

        public void set(int i, int v) {
            if (i >= n) throw new IndexOutOfBoundsException(i);
            a[i] = v;
        }

        public void clear() {
            n = 0;
        }

        public int size() {
            return n;
        }

        public int[] toArray() {
            return Arrays.copyOf(a, n);
        }
    }

    /** Строки как список (мелкие справочники). */
    public static List<String[]> all(Path dir, String table, List<String> cols) throws IOException {
        List<String[]> out = new ArrayList<>();
        read(dir, table, cols, r -> {
            String[] f = new String[cols.size()];
            for (int i = 0; i < f.length; i++) f[i] = r.str(i);
            out.add(f);
        });
        return out;
    }
}
