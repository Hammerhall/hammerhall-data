package io.hammerhall.data.core.slice;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/**
 * Части таблицы среза: строки {@code full} с номером — {@code <номер>\t<строка как в full>}, gzip 1, номера по
 * возрастанию в каждой части. Сборка сливает части по номеру ({@link Merge}).
 */
public final class Parts {
    private Parts() {
    }

    /** Запись части; файл появляется под своим именем только после {@link #close} (до того — {@code .tmp}). */
    public static final class Writer implements AutoCloseable {
        private final Path path, tmp;
        private final OutputStream out;
        private final byte[] num = new byte[24];
        private long rows, last = -1;

        public Writer(Path path) throws IOException {
            this.path = path;
            this.tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.createDirectories(path.getParent());
            out = new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp), 1 << 16) {
                {
                    def.setLevel(Deflater.BEST_SPEED);
                }
            }, 1 << 16);
        }

        public void add(TsvReader.Line l) throws IOException {
            if (l.ordinal() <= last) throw new IllegalStateException(path + ": номер " + l.ordinal() + " после " + last);
            last = l.ordinal();
            long v = l.ordinal();
            int p = num.length;
            do {
                num[--p] = (byte) ('0' + v % 10);
                v /= 10;
            } while (v > 0);
            out.write(num, p, num.length - p);
            out.write('\t');
            out.write(l.bytes(), l.start(), l.end() - l.start());
            out.write('\n');
            rows++;
        }

        public long rows() {
            return rows;
        }

        @Override
        public void close() throws IOException {
            out.close();
            Disk.move(tmp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }

        /** Бросить недописанную часть. */
        public void abandon() {
            try {
                out.close();
            } catch (IOException ignored) {
                // временный файл
            }
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // временный файл
            }
        }
    }

    /** Слияние частей по номеру строки: строки без номера, по возрастанию номера, без повторов. */
    public static final class Merge implements AutoCloseable {
        private final List<TsvReaderNoHeader> in = new ArrayList<>();
        private final TsvReader.Line[] heads;
        private final boolean[] live;
        private long last = -1;

        public Merge(List<Path> parts) throws IOException {
            for (Path p : parts) in.add(new TsvReaderNoHeader(p));
            heads = new TsvReader.Line[in.size()];
            live = new boolean[in.size()];
            for (int i = 0; i < heads.length; i++) {
                heads[i] = new TsvReader.Line();
                live[i] = in.get(i).next(heads[i]);
            }
        }

        /**
         * Следующая строка: номер ({@code ordinal}) и байты строки {@code full} без номера — в {@code out}
         * ({@link TsvReader.Line#of} по байтам); {@code false} — всё.
         */
        public boolean next(TsvReader.Line out) throws IOException {
            while (true) {
                int best = -1;
                long bo = Long.MAX_VALUE;
                for (int i = 0; i < heads.length; i++) {
                    if (!live[i]) continue;
                    long o = num(heads[i]);
                    if (o < bo) {
                        bo = o;
                        best = i;
                    }
                }
                if (best < 0) return false;
                TsvReader.Line h = heads[best];
                int tab = h.to(0);
                boolean fresh = bo > last;
                if (fresh) {
                    byte[] copy = java.util.Arrays.copyOfRange(h.bytes(), tab + 1, h.end());
                    out.set(copy, 0, copy.length, bo);
                    last = bo;
                }
                live[best] = in.get(best).next(heads[best]);
                if (fresh) return true;
            }
        }

        private static long num(TsvReader.Line l) {
            return Keys.parseLong(l.bytes(), l.from(0), l.to(0));
        }

        @Override
        public void close() {
            for (TsvReaderNoHeader r : in) r.close();
        }
    }

    /** Часть без заголовка — тем же чтением, что {@link TsvReader}. */
    private static final class TsvReaderNoHeader implements AutoCloseable {
        private final java.io.InputStream in;
        private byte[] buf = new byte[1 << 20];
        private int pos, lim;
        private boolean eof;
        private long n = -1;

        TsvReaderNoHeader(Path p) throws IOException {
            in = new java.util.zip.GZIPInputStream(Files.newInputStream(p), 1 << 16);
        }

        boolean next(TsvReader.Line l) throws IOException {
            while (true) {
                for (int i = pos; i < lim; i++) {
                    if (buf[i] == '\n') {
                        l.set(buf, pos, i, ++n);
                        pos = i + 1;
                        return true;
                    }
                }
                if (eof) return false;
                if (pos > 0) {
                    System.arraycopy(buf, pos, buf, 0, lim - pos);
                    lim -= pos;
                    pos = 0;
                }
                if (lim == buf.length) buf = java.util.Arrays.copyOf(buf, buf.length * 2);
                int r = in.read(buf, lim, buf.length - lim);
                if (r < 0) eof = true;
                else lim += r;
            }
        }

        @Override
        public void close() {
            try {
                in.close();
            } catch (IOException ignored) {
                // чтение части
            }
        }
    }
}
