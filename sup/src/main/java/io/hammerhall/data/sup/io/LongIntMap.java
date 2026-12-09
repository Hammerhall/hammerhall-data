package io.hammerhall.data.sup.io;

import java.util.Arrays;

/** Словарь long → int без объектов (открытая адресация): для миллионов ключей вместо {@code HashMap<Long, Integer>}. */
public final class LongIntMap {
    private static final long EMPTY = Long.MIN_VALUE;
    private long[] keys;
    private int[] vals;
    private int size, mask;

    public LongIntMap(int expected) {
        int cap = Integer.highestOneBit(Math.max(16, expected * 2 - 1)) << 1;
        keys = new long[cap];
        vals = new int[cap];
        Arrays.fill(keys, EMPTY);
        mask = cap - 1;
    }

    private static int mix(long k) {
        k ^= k >>> 33;
        k *= 0xff51afd7ed558ccdL;
        k ^= k >>> 33;
        return (int) k;
    }

    /** Значение ключа или {@code missing}. */
    public int get(long k, int missing) {
        if (k == EMPTY) throw new IllegalArgumentException("ключ Long.MIN_VALUE не поддерживается");
        int i = mix(k) & mask;
        while (true) {
            long x = keys[i];
            if (x == EMPTY) return missing;
            if (x == k) return vals[i];
            i = (i + 1) & mask;
        }
    }

    public void put(long k, int v) {
        if (k == EMPTY) throw new IllegalArgumentException("ключ Long.MIN_VALUE не поддерживается");
        if ((size + 1) * 2 > keys.length) grow();
        int i = mix(k) & mask;
        while (true) {
            long x = keys[i];
            if (x == EMPTY) {
                keys[i] = k;
                vals[i] = v;
                size++;
                return;
            }
            if (x == k) {
                vals[i] = v;
                return;
            }
            i = (i + 1) & mask;
        }
    }

    public int size() {
        return size;
    }

    private void grow() {
        long[] ok = keys;
        int[] ov = vals;
        keys = new long[ok.length * 2];
        vals = new int[ok.length * 2];
        Arrays.fill(keys, EMPTY);
        mask = keys.length - 1;
        size = 0;
        for (int i = 0; i < ok.length; i++) if (ok[i] != EMPTY) put(ok[i], ov[i]);
    }
}
