package io.hammerhall.data.sto.ext;

import io.hammerhall.data.core.random.Rng;

/**
 * Опечатки людей — одна правка: соседняя клавиша ЙЦУКЕН, пропуск, удвоение, перестановка соседних букв, слитное
 * написание, «е» вместо «ё». Для запросов поиска и текстов отзывов и вопросов.
 */
public final class Typos {
    private static final String[] ROWS = {"йцукенгшщзхъ", "фывапролджэ", "ячсмитьбю"};

    private Typos() {
    }

    /** Одна правка во всей строке (строки короче 4 знаков — как есть). */
    public static String typo(Rng r, String s) {
        if (s.length() < 4) return s;
        int yo = s.indexOf('ё');
        if (yo >= 0 && r.chance(0.5)) return s.substring(0, yo) + 'е' + s.substring(yo + 1);
        int sp = s.indexOf(' ');
        if (sp > 0 && r.chance(0.12)) return s.substring(0, sp) + s.substring(sp + 1);
        for (int tries = 0; tries < 6; tries++) {
            int i = 1 + r.nextInt(s.length() - 2);
            char c = s.charAt(i);
            if (!Character.isLetter(c)) continue;
            switch (r.nextInt(4)) {
                case 0 -> {
                    return s.substring(0, i) + s.substring(i + 1);
                }
                case 1 -> {
                    char d = s.charAt(i + 1);
                    if (!Character.isLetter(d) || d == c) continue;
                    return s.substring(0, i) + d + c + s.substring(i + 2);
                }
                case 2 -> {
                    return s.substring(0, i) + c + s.substring(i);
                }
                default -> {
                    char n = neighbor(r, Character.toLowerCase(c));
                    if (n == 0) continue;
                    if (Character.isUpperCase(c)) n = Character.toUpperCase(n);
                    return s.substring(0, i) + n + s.substring(i + 1);
                }
            }
        }
        return s;
    }

    /** Опечатка в одном слове текста (из 4 букв и длиннее); нет такого слова — текст как есть. */
    public static String inWord(Rng r, String text) {
        String[] w = text.split(" ");
        int[] ok = new int[w.length];
        int n = 0;
        for (int i = 0; i < w.length; i++) {
            int letters = 0;
            for (int j = 0; j < w[i].length(); j++) if (Character.isLetter(w[i].charAt(j))) letters++;
            if (letters >= 4 && letters == w[i].length()) ok[n++] = i;
        }
        if (n == 0) return text;
        int k = ok[r.nextInt(n)];
        w[k] = typo(r, w[k]);
        return String.join(" ", w);
    }

    /** Соседняя клавиша в ряду ЙЦУКЕН; 0 — буквы нет в рядах. */
    public static char neighbor(Rng r, char c) {
        for (String row : ROWS) {
            int k = row.indexOf(c);
            if (k < 0) continue;
            if (k == 0) return row.charAt(1);
            if (k == row.length() - 1) return row.charAt(k - 1);
            return row.charAt(r.chance(0.5) ? k - 1 : k + 1);
        }
        return 0;
    }
}
