package io.hammerhall.data.sto.ext;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Чтение таблицы выпуска {@code <таблица>.tsv.gz} строка за строкой — для модулей, которые берут прежние таблицы
 * прогона из папки выпуска ({@code ctx.config().out()}), а не из моделей прежних модулей. Формат выпуска: UTF-8, TAB,
 * первая строка — заголовок, пустое поле — NULL, без кавычек и экранирования. Целые разбираются прямо из байт.
 */
public final class TsvReader implements Closeable {
    private final InputStream in;
    private final Map<String, Integer> index = new HashMap<>();
    private final byte[] buf = new byte[1 << 16];
    private int bufLen, bufPos;
    private byte[] line = new byte[1024];
    private int lineLen;
    private int[] start = new int[32], end = new int[32];
    private int fields;
    private long rows;

    private TsvReader(Path gz) throws IOException {
        this.in = new GZIPInputStream(new BufferedInputStream(Files.newInputStream(gz), 1 << 16), 1 << 16);
        if (!readLine()) throw new IOException(gz + ": пустой файл");
        split();
        for (int i = 0; i < fields; i++) index.put(get(i), i);
    }

    public static TsvReader open(Path gz) throws IOException {
        return new TsvReader(gz);
    }

    /** Номер столбца по имени. */
    public int col(String name) {
        Integer i = index.get(name);
        if (i == null) throw new IllegalArgumentException("нет столбца «" + name + "»; есть " + index.keySet());
        return i;
    }

    /** Следующая строка данных; {@code false} — конец файла. */
    public boolean next() throws IOException {
        if (!readLine()) return false;
        split();
        rows++;
        return true;
    }

    public long rows() {
        return rows;
    }

    public boolean isNull(int c) {
        return start[c] == end[c];
    }

    public String get(int c) {
        return new String(line, start[c], end[c] - start[c], StandardCharsets.UTF_8);
    }

    public long getLong(int c) {
        int i = start[c], e = end[c];
        if (i == e) throw new IllegalStateException("поле " + c + " пусто");
        boolean neg = line[i] == '-';
        if (neg) i++;
        long v = 0;
        for (; i < e; i++) {
            int d = line[i] - '0';
            if (d < 0 || d > 9) throw new IllegalStateException("не целое: " + get(c));
            v = v * 10 + d;
        }
        return neg ? -v : v;
    }

    public int getInt(int c) {
        return Math.toIntExact(getLong(c));
    }

    /** Целое или {@code dflt}, если поле пусто. */
    public int getInt(int c, int dflt) {
        return isNull(c) ? dflt : getInt(c);
    }

    public boolean getBool(int c) {
        return end[c] > start[c] && line[start[c]] == 't';
    }

    /** Поле равно строке ASCII {@code s}. */
    public boolean is(int c, String s) {
        int n = end[c] - start[c];
        if (n != s.length()) return false;
        for (int i = 0; i < n; i++) if (line[start[c] + i] != s.charAt(i)) return false;
        return true;
    }

    private boolean readLine() throws IOException {
        lineLen = 0;
        while (true) {
            if (bufPos == bufLen) {
                bufLen = in.read(buf);
                bufPos = 0;
                if (bufLen <= 0) {
                    bufLen = 0;
                    return lineLen > 0;
                }
            }
            int i = bufPos;
            while (i < bufLen && buf[i] != '\n') i++;
            int n = i - bufPos;
            if (lineLen + n > line.length) line = Arrays.copyOf(line, Math.max(line.length * 2, lineLen + n));
            System.arraycopy(buf, bufPos, line, lineLen, n);
            lineLen += n;
            bufPos = i;
            if (i < bufLen) {
                bufPos++;
                return true;
            }
        }
    }

    private void split() {
        fields = 0;
        int s = 0;
        for (int i = 0; i <= lineLen; i++) {
            if (i == lineLen || line[i] == '\t') {
                if (fields == start.length) {
                    start = Arrays.copyOf(start, fields * 2);
                    end = Arrays.copyOf(end, fields * 2);
                }
                start[fields] = s;
                end[fields] = i;
                fields++;
                s = i + 1;
            }
        }
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
