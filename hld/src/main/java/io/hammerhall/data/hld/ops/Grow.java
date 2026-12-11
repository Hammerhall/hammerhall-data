package io.hammerhall.data.hld.ops;

import java.util.Arrays;

/** Растущие массивы по id (id источников плотные, с 1). */
final class Grow {
    private Grow() {
    }

    static final class L {
        long[] a = new long[1 << 16];

        void set(long i, long v) {
            ensure(i);
            a[(int) i] = v;
        }

        void add(long i, long v) {
            ensure(i);
            a[(int) i] += v;
        }

        long get(long i) {
            return i < a.length ? a[(int) i] : 0;
        }

        private void ensure(long i) {
            if (i >= a.length) a = Arrays.copyOf(a, (int) Math.max(i + 1, a.length * 2L));
        }
    }

    static final class I {
        int[] a = new int[1 << 16];

        void set(long i, int v) {
            if (i >= a.length) a = Arrays.copyOf(a, (int) Math.max(i + 1, a.length * 2L));
            a[(int) i] = v;
        }

        int get(long i) {
            return i < a.length ? a[(int) i] : 0;
        }
    }
}
