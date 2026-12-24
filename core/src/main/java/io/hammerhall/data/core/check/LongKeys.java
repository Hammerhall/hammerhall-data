package io.hammerhall.data.core.check;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.LongConsumer;

/**
 * Множество 64-битных ключей без упаковки в {@code Long}: неотрицательные идентификаторы до 2³¹ — битовой картой
 * страницами по 2²⁰ бит (128 КБ; страница заводится при первом ключе в ней — память по занятым диапазонам, а не по
 * наибольшему id), остальные (хеши составных и текстовых ключей) — открытой адресацией (линейное пробирование,
 * заполнение не больше 3/4). Для проверки ключей и ссылок на десятках миллионов строк.
 */
public final class LongKeys {
    private static final long EMPTY = Long.MIN_VALUE;
    private static final int PAGE_BITS = 20, PAGE_WORDS = 1 << (PAGE_BITS - 6);
    private long[][] pages = new long[1 << (31 - PAGE_BITS)][];
    private int pagesUsed;
    private long[] table = new long[16];
    private int sparse;
    private boolean hasEmptyMarker;
    private long size;

    public LongKeys() {
        Arrays.fill(table, EMPTY);
    }

    /** Добавить; {@code false} — ключ уже был. */
    public boolean add(long k) {
        if (k >= 0 && k < Integer.MAX_VALUE) {
            int i = (int) k;
            long[] pg = pages[i >>> PAGE_BITS];
            if (pg == null) {
                pages[i >>> PAGE_BITS] = pg = new long[PAGE_WORDS];
                pagesUsed++;
            }
            int w = (i >>> 6) & (PAGE_WORDS - 1);
            long bit = 1L << (i & 63);
            if ((pg[w] & bit) != 0) return false;
            pg[w] |= bit;
            size++;
            return true;
        }
        if (k == EMPTY) {
            if (hasEmptyMarker) return false;
            hasEmptyMarker = true;
            size++;
            return true;
        }
        // заполнение до 3/4: на сотнях миллионов ключей (перелёты и талоны авиа) таблица вдвое меньше, чем при 1/2
        if ((long) (sparse + 1) * 4 > (long) table.length * 3) grow();
        if (!insert(table, k)) return false;
        sparse++;
        size++;
        return true;
    }

    private static boolean insert(long[] t, long k) {
        int mask = t.length - 1;
        int i = (int) (io.hammerhall.data.core.random.Rng.mix64(k) & mask);
        while (t[i] != EMPTY) {
            if (t[i] == k) return false;
            i = (i + 1) & mask;
        }
        t[i] = k;
        return true;
    }

    private void grow() {
        long[] n = new long[table.length * 2];
        Arrays.fill(n, EMPTY);
        for (long k : table) if (k != EMPTY) insert(n, k);
        table = n;
    }

    public boolean contains(long k) {
        if (k >= 0 && k < Integer.MAX_VALUE) {
            int i = (int) k;
            long[] pg = pages[i >>> PAGE_BITS];
            return pg != null && (pg[(i >>> 6) & (PAGE_WORDS - 1)] & (1L << (i & 63))) != 0;
        }
        if (k == EMPTY) return hasEmptyMarker;
        int mask = table.length - 1;
        int i = (int) (io.hammerhall.data.core.random.Rng.mix64(k) & mask);
        while (table[i] != EMPTY) {
            if (table[i] == k) return true;
            i = (i + 1) & mask;
        }
        return false;
    }

    public long size() {
        return size;
    }

    /** Каждый ключ по разу: плотные — по возрастанию, затем остальные (порядок таблицы). */
    public void forEach(LongConsumer c) {
        for (int p = 0; p < pages.length; p++) {
            long[] pg = pages[p];
            if (pg == null) continue;
            for (int w = 0; w < PAGE_WORDS; w++) {
                long x = pg[w];
                while (x != 0) {
                    int b = Long.numberOfTrailingZeros(x);
                    c.accept(((long) p << PAGE_BITS) | ((long) w << 6) | b);
                    x &= x - 1;
                }
            }
        }
        if (hasEmptyMarker) c.accept(EMPTY);
        for (long k : table) if (k != EMPTY) c.accept(k);
    }

    /** Добавить все ключи {@code other}. */
    public void addAll(LongKeys other) {
        other.forEach(this::add);
    }

    /** Записать множество: страницы битовой карты (номер и слова), отметка, остальные ключи списком. */
    public void write(DataOutputStream out) throws IOException {
        out.writeInt(0x4c4b5332);
        out.writeInt(pagesUsed);
        for (int p = 0; p < pages.length; p++) {
            if (pages[p] == null) continue;
            out.writeInt(p);
            for (long w : pages[p]) out.writeLong(w);
        }
        out.writeBoolean(hasEmptyMarker);
        out.writeInt(sparse);
        for (long k : table) if (k != EMPTY) out.writeLong(k);
    }

    /** Прочитать записанное {@link #write}. */
    public static LongKeys read(DataInputStream in) throws IOException {
        int magic = in.readInt();
        if (magic == 0x4c4b5331) return readWords(in);
        if (magic != 0x4c4b5332) throw new IOException("не множество ключей");
        LongKeys k = new LongKeys();
        int np = in.readInt();
        for (int i = 0; i < np; i++) {
            int p = in.readInt();
            long[] pg = new long[PAGE_WORDS];
            for (int w = 0; w < PAGE_WORDS; w++) {
                pg[w] = in.readLong();
                k.size += Long.bitCount(pg[w]);
            }
            k.pages[p] = pg;
            k.pagesUsed++;
        }
        if (in.readBoolean()) k.add(EMPTY);
        int n = in.readInt();
        for (int i = 0; i < n; i++) k.add(in.readLong());
        return k;
    }

    /** Прежняя запись: плотные ключи — словами одной битовой карты от нуля. */
    private static LongKeys readWords(DataInputStream in) throws IOException {
        LongKeys k = new LongKeys();
        int n = in.readInt();
        for (int i = 0; i < n; i++) {
            long w = in.readLong();
            while (w != 0) {
                int b = Long.numberOfTrailingZeros(w);
                k.add(((long) i << 6) | b);
                w &= w - 1;
            }
        }
        if (in.readBoolean()) k.add(EMPTY);
        int m = in.readInt();
        for (int i = 0; i < m; i++) k.add(in.readLong());
        return k;
    }

    /** Оценка занятой памяти, байт (битовая карта плотных ключей + таблица остальных). */
    public long bytes() {
        return (long) pagesUsed * PAGE_WORDS * 8 + 8L * table.length + 8L * pages.length;
    }
}
