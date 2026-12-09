package io.hammerhall.data.sup.text;

import io.hammerhall.data.core.random.Rng;

import java.util.Map;

/**
 * Детерминированная грамматика текстов (без модели): шаблон с вариантами {@code [a|b|c]} и слотами {@code {имя}};
 * выбор варианта — от генератора текста (seed и ключ заявки). Варианты могут быть вложенными.
 */
public final class Grammar {
    private Grammar() {
    }

    /** Развернуть шаблон: {@code [a|b]} — один вариант, {@code {slot}} — значение из {@code slots} (нет — как есть). */
    public static String expand(String t, Map<String, String> slots, Rng r) {
        StringBuilder out = new StringBuilder(t.length() + 32);
        expand(t, 0, t.length(), slots, r, out);
        return out.toString();
    }

    private static void expand(String t, int from, int to, Map<String, String> slots, Rng r, StringBuilder out) {
        int i = from;
        while (i < to) {
            char c = t.charAt(i);
            if (c == '[') {
                int end = close(t, i, to);
                // варианты верхнего уровня внутри скобок
                java.util.List<int[]> parts = new java.util.ArrayList<>();
                int depth = 0, s = i + 1;
                for (int k = i + 1; k < end; k++) {
                    char d = t.charAt(k);
                    if (d == '[') depth++;
                    else if (d == ']') depth--;
                    else if (d == '|' && depth == 0) {
                        parts.add(new int[]{s, k});
                        s = k + 1;
                    }
                }
                parts.add(new int[]{s, end});
                int[] p = parts.get(r.nextInt(parts.size()));
                expand(t, p[0], p[1], slots, r, out);
                i = end + 1;
            } else if (c == '{') {
                int end = t.indexOf('}', i);
                String key = t.substring(i + 1, end);
                String v = slots == null ? null : slots.get(key);
                if (v != null) out.append(v);
                else out.append(t, i, end + 1);
                i = end + 1;
            } else {
                out.append(c);
                i++;
            }
        }
    }

    private static int close(String t, int open, int to) {
        int depth = 0;
        for (int k = open; k < to; k++) {
            char c = t.charAt(k);
            if (c == '[') depth++;
            else if (c == ']' && --depth == 0) return k;
        }
        throw new IllegalArgumentException("нет закрывающей скобки: " + t);
    }

    /** Первая буква — заглавная. */
    public static String cap(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Сумма копеек → «1 290 ₽» (целые) или «1 290,50 ₽». */
    public static String rub(long kop) {
        long r = Math.abs(kop) / 100, k = Math.abs(kop) % 100;
        String s = String.format(java.util.Locale.ROOT, "%,d", r).replace(',', ' ');
        return (k == 0 ? s : s + "," + String.format(java.util.Locale.ROOT, "%02d", k)) + " ₽";
    }
}
