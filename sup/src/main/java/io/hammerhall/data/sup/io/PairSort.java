package io.hammerhall.data.sup.io;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Внешняя сортировка пар long (a, b) по (a, b): в памяти — отрезок до {@code run} пар, полный отрезок сортируется и
 * уходит на диск ({@code -Ddata.tmpdir} или системная папка), в конце отрезки сливаются. Память — 16 байт на пару отрезка.
 */
public final class PairSort implements AutoCloseable {
    /** Приёмник пары. */
    public interface Sink {
        void accept(long a, long b) throws IOException;
    }

    private final int run;
    private long[] buf;
    private int n;
    private final List<Path> runs = new ArrayList<>();
    private long total;

    public PairSort(int run) {
        this.run = run;
        this.buf = new long[2 * Math.min(run, 1 << 16)];
    }

    public void add(long a, long b) {
        if (n == run) spill();
        if (2 * n == buf.length) buf = java.util.Arrays.copyOf(buf, 2 * Math.min(run, n * 2));
        buf[2 * n] = a;
        buf[2 * n + 1] = b;
        n++;
        total++;
    }

    public long size() {
        return total;
    }

    private void sortBuf() {
        quick(buf, 0, n - 1);
    }

    private static boolean less(long[] x, int i, int j) {
        long a = x[2 * i], b = x[2 * j];
        return a != b ? a < b : x[2 * i + 1] < x[2 * j + 1];
    }

    private static void swap(long[] x, int i, int j) {
        long t = x[2 * i];
        x[2 * i] = x[2 * j];
        x[2 * j] = t;
        t = x[2 * i + 1];
        x[2 * i + 1] = x[2 * j + 1];
        x[2 * j + 1] = t;
    }

    /** Быстрая сортировка пар на месте (медиана трёх, вставками — мелкие отрезки). */
    private static void quick(long[] x, int lo, int hi) {
        while (hi - lo > 16) {
            int mid = (lo + hi) >>> 1;
            if (less(x, mid, lo)) swap(x, mid, lo);
            if (less(x, hi, lo)) swap(x, hi, lo);
            if (less(x, hi, mid)) swap(x, hi, mid);
            long pa = x[2 * mid], pb = x[2 * mid + 1];
            int i = lo, j = hi;
            while (i <= j) {
                while (x[2 * i] < pa || (x[2 * i] == pa && x[2 * i + 1] < pb)) i++;
                while (x[2 * j] > pa || (x[2 * j] == pa && x[2 * j + 1] > pb)) j--;
                if (i <= j) swap(x, i++, j--);
            }
            if (j - lo < hi - i) {
                quick(x, lo, j);
                lo = i;
            } else {
                quick(x, i, hi);
                hi = j;
            }
        }
        for (int i = lo + 1; i <= hi; i++) for (int j = i; j > lo && less(x, j, j - 1); j--) swap(x, j, j - 1);
    }

    private void spill() {
        sortBuf();
        try {
            String dir = System.getProperty("data.tmpdir");
            Path f = dir == null ? Files.createTempFile("sup-pairs-", ".bin") : Files.createTempFile(Path.of(dir), "sup-pairs-", ".bin");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(f), 1 << 16))) {
                for (int i = 0; i < 2 * n; i++) out.writeLong(buf[i]);
            }
            runs.add(f);
            n = 0;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Все пары по порядку; после — память и файлы освобождены. */
    public void drain(Sink sink) throws IOException {
        if (runs.isEmpty()) {
            sortBuf();
            for (int i = 0; i < n; i++) sink.accept(buf[2 * i], buf[2 * i + 1]);
            n = 0;
            buf = new long[0];
            return;
        }
        if (n > 0) spill();
        buf = new long[0];
        List<DataInputStream> in = new ArrayList<>();
        // голова отрезка: a, b, номер отрезка
        PriorityQueue<long[]> heads = new PriorityQueue<>((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0])
                : x[1] != y[1] ? Long.compare(x[1], y[1]) : Long.compare(x[2], y[2]));
        try {
            for (int k = 0; k < runs.size(); k++) {
                DataInputStream d = new DataInputStream(new BufferedInputStream(Files.newInputStream(runs.get(k)), 1 << 16));
                in.add(d);
                long[] h = next(d, k);
                if (h != null) heads.add(h);
            }
            while (!heads.isEmpty()) {
                long[] h = heads.poll();
                sink.accept(h[0], h[1]);
                long[] nx = next(in.get((int) h[2]), (int) h[2]);
                if (nx != null) heads.add(nx);
            }
        } finally {
            for (DataInputStream d : in) d.close();
            for (Path f : runs) Files.deleteIfExists(f);
            runs.clear();
        }
    }

    private static long[] next(DataInputStream d, int k) throws IOException {
        try {
            long a = d.readLong();
            long b = d.readLong();
            return new long[]{a, b, k};
        } catch (EOFException e) {
            return null;
        }
    }

    @Override
    public void close() throws IOException {
        for (Path f : runs) Files.deleteIfExists(f);
        runs.clear();
    }
}
