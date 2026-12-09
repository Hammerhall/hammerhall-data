package io.hammerhall.data.sup.causes;

import java.util.Arrays;

/**
 * Обращения всего мира (у всех профилей одни): кто, по какому бренду и теме, когда, каким каналом, по какому поводу.
 * Столбцами — их миллионы. Индекс обращения — по моменту (затем по человеку и поводу); профиль режет по человеку.
 */
public final class Plan {
    public static final int F_FALSE_CLAIM = 1, F_INJECTION = 2, F_DUP_EVENT = 4, F_MISROUTED = 8, F_REOPEN_LOOP = 16,
            F_WRONG_MERGE = 32, F_SLA_GAMING = 64, F_ORPHAN_REF = 128, F_LOST_CALLBACK = 256, F_SPAM = 512,
            F_AUTOREPLY = 1024, F_ANON = 2048, F_UNKNOWN_BOX = 4096, F_FAMILY_BOX = 8192, F_STALE_KB = 16384,
            F_FOLLOW_UP = 32768, F_REPEAT = 65536, F_REFUND_FRAUD = 131072;

    public int n;
    public int[] person = new int[0];
    /** Запись автора у бренда (−1 — профиль поддержки или неизвестный отправитель). */
    public int[] rec = new int[0];
    public byte[] brand = new byte[0];
    public short[] cat = new short[0];
    public long[] at = new long[0];
    /** Канал: 0 phone, 1 chat, 2 email, 3 app, 4 messenger, 5 form. */
    public byte[] channel = new byte[0];
    public short[] kind = new short[0];
    /** Событие соседа (индекс в мире) или −1 — фон. */
    public int[] ev = new int[0];
    public byte[] prio = new byte[0];
    public byte[] type = new byte[0];
    public int[] flags = new int[0];
    /** Обращение, к которому событие приложено (одна заявка на несколько событий), или −1. */
    public int[] attach = new int[0];
    /** Профиль поддержки автора (номер) или −1. */
    public int[] support = new int[0];

    public static final String[] CHANNELS = {"phone", "chat", "email", "app", "messenger", "form"};

    void ensure(int need) {
        if (need <= person.length) return;
        int c = Math.max(need, person.length * 3 / 2 + 1024);
        person = Arrays.copyOf(person, c);
        rec = Arrays.copyOf(rec, c);
        brand = Arrays.copyOf(brand, c);
        cat = Arrays.copyOf(cat, c);
        at = Arrays.copyOf(at, c);
        channel = Arrays.copyOf(channel, c);
        kind = Arrays.copyOf(kind, c);
        ev = Arrays.copyOf(ev, c);
        prio = Arrays.copyOf(prio, c);
        type = Arrays.copyOf(type, c);
        flags = Arrays.copyOf(flags, c);
        attach = Arrays.copyOf(attach, c);
        support = Arrays.copyOf(support, c);
    }

    int add(int p, int r, int b, int c, long t, int ch, int k, int e, int pr, int ty) {
        ensure(n + 1);
        int i = n++;
        person[i] = p;
        rec[i] = r;
        brand[i] = (byte) b;
        cat[i] = (short) c;
        at[i] = t;
        channel[i] = (byte) ch;
        kind[i] = (short) k;
        ev[i] = e;
        prio[i] = (byte) pr;
        type[i] = (byte) ty;
        attach[i] = -1;
        support[i] = -1;
        return i;
    }

    /** Переставить обращения в порядке {@code order}. */
    void permute(int[] order) {
        person = take(person, order);
        rec = take(rec, order);
        brand = take(brand, order);
        cat = take(cat, order);
        at = take(at, order);
        channel = take(channel, order);
        kind = take(kind, order);
        ev = take(ev, order);
        prio = take(prio, order);
        type = take(type, order);
        flags = take(flags, order);
        int[] inv = new int[n];
        for (int i = 0; i < n; i++) inv[order[i]] = i;
        int[] a = take(attach, order);
        for (int i = 0; i < n; i++) if (a[i] >= 0) a[i] = inv[a[i]];
        attach = a;
        support = take(support, order);
    }

    private int[] take(int[] a, int[] o) {
        int[] b = new int[n];
        for (int i = 0; i < n; i++) b[i] = a[o[i]];
        return b;
    }

    private long[] take(long[] a, int[] o) {
        long[] b = new long[n];
        for (int i = 0; i < n; i++) b[i] = a[o[i]];
        return b;
    }

    private short[] take(short[] a, int[] o) {
        short[] b = new short[n];
        for (int i = 0; i < n; i++) b[i] = a[o[i]];
        return b;
    }

    private byte[] take(byte[] a, int[] o) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = a[o[i]];
        return b;
    }

    public boolean has(int i, int flag) {
        return (flags[i] & flag) != 0;
    }
}
