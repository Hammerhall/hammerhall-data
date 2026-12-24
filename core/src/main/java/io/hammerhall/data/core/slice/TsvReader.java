package io.hammerhall.data.core.slice;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

/**
 * Чтение {@code <таблица>.tsv.gz} строками, без разбора значений: распаковка — в своём потоке (на двух ядрах это почти
 * вдвое быстрее), строка — байты и границы полей ({@link Line}). Число полей строки обязано равняться заголовку.
 * Попутно — {@code sha256} разжатого содержимого ({@link #sha256Tsv()} после конца файла).
 */
public final class TsvReader implements AutoCloseable {
    private record Chunk(byte[] data, int len) {
    }

    private static final Chunk END = new Chunk(null, -1);
    private static final int CHUNK = 1 << 20;

    private final Path path;
    private final BlockingQueue<Chunk> queue = new ArrayBlockingQueue<>(8);
    private final Thread worker;
    private final MessageDigest sha;
    private volatile Throwable failure;
    private volatile boolean stop;
    private byte[] buf = new byte[1 << 22];
    private int pos, lim;
    private boolean eof;
    private final List<String> header;
    private long ordinal = -1;
    private String digest;

    public TsvReader(Path path) throws IOException {
        this.path = path;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        InputStream raw = Files.newInputStream(path);
        worker = Thread.ofPlatform().name("gunzip-" + path.getFileName()).daemon(true).unstarted(() -> {
            try (InputStream in = new GZIPInputStream(raw, 1 << 16)) {
                while (!stop) {
                    byte[] b = new byte[CHUNK];
                    int n = in.readNBytes(b, 0, CHUNK);
                    if (n <= 0) break;
                    while (!queue.offer(new Chunk(b, n), 100, TimeUnit.MILLISECONDS)) if (stop) return;
                }
                while (!queue.offer(END, 100, TimeUnit.MILLISECONDS)) if (stop) return;
            } catch (Throwable t) {
                failure = t;
                queue.clear();
                queue.offer(END);
            }
        });
        worker.start();
        Line h = new Line();
        if (!nextRaw(h)) throw new IOException(path + ": пустой файл (нет заголовка)");
        header = new ArrayList<>();
        for (int i = 0; i < h.n; i++) header.add(h.text(i));
        ordinal = -1;
    }

    public Path path() {
        return path;
    }

    public List<String> header() {
        return header;
    }

    /** Номер поля по имени заголовка. */
    public int col(String name) {
        int i = header.indexOf(name);
        if (i < 0) throw new IllegalArgumentException(path + ": нет поля " + name + " в заголовке " + header);
        return i;
    }

    /** Следующая строка в {@code l} (байты действительны до следующего вызова); {@code false} — конец файла. */
    public boolean next(Line l) throws IOException {
        if (!nextRaw(l)) return false;
        if (l.n != header.size()) {
            throw new IOException(path + ": строка " + l.ord + " — полей " + l.n + ", в заголовке " + header.size());
        }
        return true;
    }

    private boolean nextRaw(Line l) throws IOException {
        while (true) {
            for (int i = pos; i < lim; i++) {
                if (buf[i] == '\n') {
                    l.set(buf, pos, i, ++ordinal);
                    pos = i + 1;
                    return true;
                }
            }
            if (eof) {
                if (pos < lim) throw new IOException(path + ": последняя строка без перевода строки");
                return false;
            }
            fill();
        }
    }

    private void fill() throws IOException {
        if (pos > 0) {
            System.arraycopy(buf, pos, buf, 0, lim - pos);
            lim -= pos;
            pos = 0;
        }
        Chunk c;
        try {
            c = queue.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("прервано", e);
        }
        if (c == END) {
            if (failure != null) throw new IOException(path + ": распаковка упала", failure);
            eof = true;
            digest = HexFormat.of().formatHex(sha.digest());
            return;
        }
        sha.update(c.data, 0, c.len);
        if (lim + c.len > buf.length) buf = java.util.Arrays.copyOf(buf, Math.max(buf.length * 2, lim + c.len));
        System.arraycopy(c.data, 0, buf, lim, c.len);
        lim += c.len;
    }

    /** Сколько строк прочитано (без заголовка). */
    public long rows() {
        return ordinal + 1;
    }

    /** {@code sha256} разжатого содержимого — после конца файла. */
    public String sha256Tsv() {
        if (digest == null) throw new IllegalStateException(path + ": файл не дочитан");
        return digest;
    }

    @Override
    public void close() {
        stop = true;
        queue.clear();
        worker.interrupt();
    }

    /** Строка: байты и границы полей; живёт до следующего чтения. */
    public static final class Line implements Row {
        byte[] b;
        int start, end, n;
        int[] fs = new int[32], fe = new int[32];
        long ord;

        void set(byte[] buf, int s, int e, long ordinal) {
            b = buf;
            start = s;
            end = e;
            ord = ordinal;
            n = 0;
            int f = s;
            for (int i = s; i <= e; i++) {
                if (i == e || buf[i] == '\t') {
                    if (n == fs.length) {
                        fs = java.util.Arrays.copyOf(fs, n * 2);
                        fe = java.util.Arrays.copyOf(fe, n * 2);
                    }
                    fs[n] = f;
                    fe[n] = i;
                    n++;
                    f = i + 1;
                }
            }
        }

        /** Строка из текста (тесты, правила на поддельных строках). */
        public static Line of(String tsv, long ordinal) {
            Line l = new Line();
            byte[] x = tsv.getBytes(StandardCharsets.UTF_8);
            l.set(x, 0, x.length, ordinal);
            return l;
        }

        public int fields() {
            return n;
        }

        public byte[] bytes() {
            return b;
        }

        public int start() {
            return start;
        }

        public int end() {
            return end;
        }

        public int from(int c) {
            return fs[c];
        }

        public int to(int c) {
            return fe[c];
        }

        @Override
        public boolean isNull(int c) {
            return fs[c] == fe[c];
        }

        @Override
        public String text(int c) {
            return fs[c] == fe[c] ? null : new String(b, fs[c], fe[c] - fs[c], StandardCharsets.UTF_8);
        }

        @Override
        public long asLong(int c) {
            if (fs[c] == fe[c]) throw new IllegalStateException("NULL в поле " + c + " строки " + ord);
            return Keys.parseLong(b, fs[c], fe[c]);
        }

        /** Поле равно тексту {@code v} (байты UTF-8). */
        public boolean equalsBytes(int c, byte[] v) {
            int len = fe[c] - fs[c];
            if (len != v.length) return false;
            for (int i = 0; i < len; i++) if (b[fs[c] + i] != v[i]) return false;
            return true;
        }

        @Override
        public long ordinal() {
            return ord;
        }

        /** Строка целиком текстом (без перевода строки). */
        @Override
        public String toString() {
            return new String(b, start, end - start, StandardCharsets.UTF_8);
        }
    }
}
