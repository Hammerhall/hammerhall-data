package io.hammerhall.data.gam.play;

import java.util.Arrays;

/**
 * Очередь событий прогона — двоичная куча на массивах (без объектов на событие). Порядок: момент, приоритет (концы
 * матчей раньше прочего в ту же секунду, обрывы и окна работ — позже), номер постановки. Два прогона — один порядок.
 */
final class EventQueue {
    private long[] time = new long[1 << 16], seq = new long[1 << 16], arg = new long[1 << 16];
    private int[] type = new int[1 << 16];
    private byte[] prio = new byte[1 << 16];
    private int size;
    private long counter;

    // результат poll
    long t, a;
    int kind;

    int size() {
        return size;
    }

    void push(long at, int kind, int priority, long argument) {
        if (size == time.length) {
            int n = size * 2;
            time = Arrays.copyOf(time, n);
            seq = Arrays.copyOf(seq, n);
            arg = Arrays.copyOf(arg, n);
            type = Arrays.copyOf(type, n);
            prio = Arrays.copyOf(prio, n);
        }
        int i = size++;
        time[i] = at;
        seq[i] = counter++;
        arg[i] = argument;
        type[i] = kind;
        prio[i] = (byte) priority;
        while (i > 0) {
            int p = (i - 1) >>> 1;
            if (!less(i, p)) break;
            swap(i, p);
            i = p;
        }
    }

    /** Момент ближайшего события ({@link Long#MAX_VALUE} — пусто). */
    long peekTime() {
        return size == 0 ? Long.MAX_VALUE : time[0];
    }

    boolean poll() {
        if (size == 0) return false;
        t = time[0];
        a = arg[0];
        kind = type[0];
        size--;
        if (size > 0) {
            move(size, 0);
            int i = 0;
            while (true) {
                int l = 2 * i + 1, r = l + 1, m = i;
                if (l < size && less(l, m)) m = l;
                if (r < size && less(r, m)) m = r;
                if (m == i) break;
                swap(i, m);
                i = m;
            }
        }
        return true;
    }

    private boolean less(int i, int j) {
        if (time[i] != time[j]) return time[i] < time[j];
        if (prio[i] != prio[j]) return prio[i] < prio[j];
        return seq[i] < seq[j];
    }

    private void move(int from, int to) {
        time[to] = time[from];
        seq[to] = seq[from];
        arg[to] = arg[from];
        type[to] = type[from];
        prio[to] = prio[from];
    }

    private void swap(int i, int j) {
        long x = time[i];
        time[i] = time[j];
        time[j] = x;
        x = seq[i];
        seq[i] = seq[j];
        seq[j] = x;
        x = arg[i];
        arg[i] = arg[j];
        arg[j] = x;
        int y = type[i];
        type[i] = type[j];
        type[j] = y;
        byte b = prio[i];
        prio[i] = prio[j];
        prio[j] = b;
    }
}
