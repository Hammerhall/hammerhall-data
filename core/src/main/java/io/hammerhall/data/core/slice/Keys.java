package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.random.Rng;

import java.nio.charset.StandardCharsets;

/**
 * Ключ строки в 64 битах — один для «откуда» и «куда» (так ссылка находит цель): одиночное целое поле цели — число как
 * есть (плотные id — битовой картой {@link io.hammerhall.data.core.check.LongKeys}); одиночное текстовое —
 * {@code mix64(fnv64(текст))} (как у {@code Integrity}); составное — смесь частей (целое — число, прочее — {@code fnv64}
 * текста). Ложное «нашлось» при хеше практически исключено.
 */
public final class Keys {
    /** Нет ключа: поле пустое или значение не разбирается в ключ цели. */
    public static final long NONE = Long.MIN_VALUE + 1;
    private static final long FNV_BASIS = 0xcbf29ce484222325L, FNV_PRIME = 0x100000001b3L;

    private Keys() {
    }

    /** Целое из байт поля; не целое — {@link NumberFormatException}. */
    public static long parseLong(byte[] b, int s, int e) {
        if (s >= e) throw new NumberFormatException("пустое поле");
        boolean neg = b[s] == '-';
        int i = neg ? s + 1 : s;
        if (i >= e || e - i > 19) throw new NumberFormatException(new String(b, s, e - s, StandardCharsets.UTF_8));
        long v = 0;
        for (; i < e; i++) {
            int d = b[i] - '0';
            if (d < 0 || d > 9) throw new NumberFormatException(new String(b, s, e - s, StandardCharsets.UTF_8));
            v = v * 10 + d;
            if (v < 0) throw new NumberFormatException("вне long: " + new String(b, s, e - s, StandardCharsets.UTF_8));
        }
        return neg ? -v : v;
    }

    /** Целое ли поле (без исключения). */
    public static boolean isLong(byte[] b, int s, int e) {
        if (s >= e) return false;
        int i = b[s] == '-' ? s + 1 : s;
        if (i >= e || e - i > 18) return false;
        for (; i < e; i++) if (b[i] < '0' || b[i] > '9') return false;
        return true;
    }

    /** FNV-1a 64 по байтам (= {@code RandomStreams.fnv64} текста UTF-8). */
    public static long fnv(byte[] b, int s, int e) {
        long h = FNV_BASIS;
        for (int i = s; i < e; i++) {
            h ^= (b[i] & 0xff);
            h *= FNV_PRIME;
        }
        return h;
    }

    public static long fnv(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        return fnv(b, 0, b.length);
    }

    /** Одиночный текстовый ключ. */
    public static long text(byte[] b, int s, int e) {
        return Rng.mix64(fnv(b, s, e));
    }

    public static long text(String s) {
        return Rng.mix64(fnv(s));
    }

    /** Начало составного ключа. */
    public static long start() {
        return 0x243f6a8885a308d3L;
    }

    /** Добавить часть {@code i} (с 0) со значением {@code part} (целое или {@code fnv} текста). */
    public static long mix(long h, int i, long part) {
        return Rng.mix64(h ^ Rng.mix64(part + 0x9e3779b97f4a7c15L * (i + 1)));
    }

    /** Ключ из текстов полей по типам цели ({@code integral[i]} — целое поле цели); не разобралось — {@link #NONE}. */
    public static long of(String[] parts, boolean[] integral) {
        if (parts.length == 1) {
            if (parts[0] == null || parts[0].isEmpty()) return NONE;
            byte[] b = parts[0].getBytes(StandardCharsets.UTF_8);
            if (integral[0]) return isLong(b, 0, b.length) ? parseLong(b, 0, b.length) : NONE;
            return text(b, 0, b.length);
        }
        long h = start();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == null || parts[i].isEmpty()) return NONE;
            byte[] b = parts[i].getBytes(StandardCharsets.UTF_8);
            long v;
            if (integral[i]) {
                if (!isLong(b, 0, b.length)) return NONE;
                v = parseLong(b, 0, b.length);
            } else {
                v = fnv(b, 0, b.length);
            }
            h = mix(h, i, v);
        }
        return h;
    }

    /** Ключ строки по полям {@code cols} при типах цели {@code integral}; пустое поле — {@link #NONE}. */
    public static long of(TsvReader.Line l, int[] cols, boolean[] integral) {
        if (cols.length == 1) {
            int c = cols[0];
            int s = l.from(c), e = l.to(c);
            if (s == e) return NONE;
            if (integral[0]) return isLong(l.bytes(), s, e) ? parseLong(l.bytes(), s, e) : NONE;
            return text(l.bytes(), s, e);
        }
        long h = start();
        for (int i = 0; i < cols.length; i++) {
            int s = l.from(cols[i]), e = l.to(cols[i]);
            if (s == e) return NONE;
            long v;
            if (integral[i]) {
                if (!isLong(l.bytes(), s, e)) return NONE;
                v = parseLong(l.bytes(), s, e);
            } else {
                v = fnv(l.bytes(), s, e);
            }
            h = mix(h, i, v);
        }
        return h;
    }
}
