package io.hammerhall.data.hld.book;

import java.util.Arrays;

/** Открытая адресация long → long (ключ ≠ Long.MIN_VALUE) — для миллионов заказов без упаковки. */
public final class LongLongMap {
    private static final long EMPTY = Long.MIN_VALUE;
    private long[] keys;
    private long[] vals;
    private int size, mask;

    public LongLongMap(int expected) {
        int cap = Integer.highestOneBit(Math.max(16, expected * 2 - 1)) << 1;
        keys = new long[cap];
        vals = new long[cap];
        Arrays.fill(keys, EMPTY);
        mask = cap - 1;
    }

    private int slot(long k) {
        long h = k * 0x9E3779B97F4A7C15L;
        return (int) (h ^ (h >>> 32)) & mask;
    }

    public void add(long k, long v) {
        int i = slot(k);
        while (keys[i] != EMPTY && keys[i] != k) i = (i + 1) & mask;
        if (keys[i] == EMPTY) {
            keys[i] = k;
            vals[i] = v;
            if (++size * 2 > keys.length) grow();
        } else {
            vals[i] += v;
        }
    }

    public void put(long k, long v) {
        int i = slot(k);
        while (keys[i] != EMPTY && keys[i] != k) i = (i + 1) & mask;
        if (keys[i] == EMPTY) {
            keys[i] = k;
            vals[i] = v;
            if (++size * 2 > keys.length) grow();
        } else {
            vals[i] = v;
        }
    }

    public long get(long k, long dflt) {
        int i = slot(k);
        while (keys[i] != EMPTY) {
            if (keys[i] == k) return vals[i];
            i = (i + 1) & mask;
        }
        return dflt;
    }

    public boolean has(long k) {
        return get(k, EMPTY) != EMPTY || contains(k);
    }

    private boolean contains(long k) {
        int i = slot(k);
        while (keys[i] != EMPTY) {
            if (keys[i] == k) return true;
            i = (i + 1) & mask;
        }
        return false;
    }

    public int size() {
        return size;
    }

    private void grow() {
        long[] ok = keys, ov = vals;
        keys = new long[ok.length * 2];
        vals = new long[ok.length * 2];
        Arrays.fill(keys, EMPTY);
        mask = keys.length - 1;
        size = 0;
        for (int i = 0; i < ok.length; i++) if (ok[i] != EMPTY) put(ok[i], ov[i]);
    }
}
