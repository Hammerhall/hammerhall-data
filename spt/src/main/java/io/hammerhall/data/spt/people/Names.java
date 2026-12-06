package io.hammerhall.data.spt.people;

import io.hammerhall.data.core.random.Rng;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Имена: русские — из словаря клиентов «Кременъ» (имя и фамилия с частотой, как у банка), иностранные — по стране
 * (справочник {@code foreign-names.tsv}: пары «латиница = кириллица»), транслитерация русских имён в латиницу, швы
 * сопоставления болельщиков с клиентами «Кременъ» («ё/е», опечатка).
 */
public final class Names {
    /** Пул с частотами: выбор по весу, порядок — по имени (без порядка HashMap). */
    static final class Pool {
        final String[] names;
        final double[] cumulative;

        Pool(TreeMap<String, Integer> counts) {
            names = counts.keySet().toArray(new String[0]);
            cumulative = new double[names.length];
            double s = 0;
            int i = 0;
            for (int c : counts.values()) {
                s += c;
                cumulative[i++] = s;
            }
        }

        String pick(Rng r) {
            double x = r.nextDouble() * cumulative[cumulative.length - 1];
            int lo = 0, hi = cumulative.length - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (cumulative[mid] > x) hi = mid;
                else lo = mid + 1;
            }
            return names[lo];
        }
    }

    /** Имя: по-русски и латиницей. */
    public record Name(String first, String last, String firstEn, String lastEn) {
    }

    private final Map<String, Pool> ruFirst = new TreeMap<>();
    private final Map<String, Pool> ruLast = new TreeMap<>();
    /** Страна → first/last → пары [латиница, кириллица]. */
    private final Map<String, Map<String, String[][]>> foreign = new TreeMap<>();

    public Names(Map<String, TreeMap<String, Integer>> first, Map<String, TreeMap<String, Integer>> last) {
        for (String sex : List.of("m", "f")) {
            ruFirst.put(sex, new Pool(first.getOrDefault(sex, new TreeMap<>(Map.of(sex.equals("m") ? "Иван" : "Анна", 1)))));
            ruLast.put(sex, new Pool(last.getOrDefault(sex, new TreeMap<>(Map.of(sex.equals("m") ? "Петров" : "Петрова", 1)))));
        }
        for (String line : lines("foreign-names.tsv")) {
            String[] f = line.split("\t");
            String[] pairs = f[2].split(",");
            String[][] out = new String[pairs.length][];
            for (int i = 0; i < pairs.length; i++) out[i] = pairs[i].split("=");
            foreign.computeIfAbsent(f[0], k -> new TreeMap<>()).put(f[1], out);
        }
    }

    private static List<String> lines(String resource) {
        List<String> out = new ArrayList<>();
        try (InputStream in = Names.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("нет ресурса " + resource);
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String l;
            while ((l = br.readLine()) != null) if (!l.isBlank() && !l.startsWith("#")) out.add(l);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    public String ruFirst(String sex, Rng r) {
        return ruFirst.get(sex).pick(r);
    }

    public String ruLast(String sex, Rng r) {
        return ruLast.get(sex).pick(r);
    }

    /** Страны справочника иностранных имён. */
    public boolean hasCountry(String iso3) {
        return foreign.containsKey(iso3);
    }

    /** Мужское имя игрока, тренера или судьи страны: у России — из словаря «Кременъ» с транслитерацией. */
    public Name male(String country, Rng r) {
        if (country.equals("RUS")) {
            String f = ruFirst("m", r), l = ruLast("m", r);
            return new Name(f, l, latin(f), latin(l));
        }
        Map<String, String[][]> c = foreign.get(country);
        if (c == null) throw new IllegalArgumentException("нет имён страны " + country);
        String[] f = c.get("first")[r.nextInt(c.get("first").length)];
        String[] l = c.get("last")[r.nextInt(c.get("last").length)];
        return new Name(f[1], l[1], f[0], l[0]);
    }

    /**
     * Транслитерация, как у имён пассажиров авиа: ё → yo, ь и ъ — без следа, е и и после них → ye и yi, й и ы → y, х →
     * kh, ц → ts, я → ya, ю → yu.
     */
    public static String latin(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            char lo = Character.toLowerCase(ch);
            char prev = i > 0 ? Character.toLowerCase(s.charAt(i - 1)) : 0;
            String t = switch (lo) {
                case 'а' -> "a";
                case 'б' -> "b";
                case 'в' -> "v";
                case 'г' -> "g";
                case 'д' -> "d";
                case 'е' -> prev == 'ь' || prev == 'ъ' ? "ye" : "e";
                case 'ё' -> "yo";
                case 'э' -> "e";
                case 'ж' -> "zh";
                case 'з' -> "z";
                case 'и' -> prev == 'ь' || prev == 'ъ' ? "yi" : "i";
                case 'й', 'ы' -> "y";
                case 'к' -> "k";
                case 'л' -> "l";
                case 'м' -> "m";
                case 'н' -> "n";
                case 'о' -> "o";
                case 'п' -> "p";
                case 'р' -> "r";
                case 'с' -> "s";
                case 'т' -> "t";
                case 'у' -> "u";
                case 'ф' -> "f";
                case 'х' -> "kh";
                case 'ц' -> "ts";
                case 'ч' -> "ch";
                case 'ш' -> "sh";
                case 'щ' -> "shch";
                case 'ь', 'ъ' -> "";
                case 'ю' -> "yu";
                case 'я' -> "ya";
                default -> String.valueOf(lo);
            };
            if (Character.isUpperCase(ch) && !t.isEmpty()) t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
            b.append(t);
        }
        return b.toString();
    }

    /** Шов «ё/е»: «Семёнов» → «Семенов»; без «ё» — {@code null}. */
    public static String yo(String s) {
        if (s.indexOf('ё') < 0 && s.indexOf('Ё') < 0) return null;
        return s.replace('ё', 'е').replace('Ё', 'Е');
    }

    /** Шов «опечатка»: соседние буквы фамилии меняются местами или одна буква удваивается. */
    public static String typo(String s, Rng r) {
        if (s.length() < 4) return s + s.charAt(s.length() - 1);
        int i = 1 + r.nextInt(s.length() - 2);
        if (r.chance(0.5) && s.charAt(i) != s.charAt(i + 1)) {
            char[] c = s.toCharArray();
            char t = c[i];
            c[i] = c[i + 1];
            c[i + 1] = t;
            return new String(c);
        }
        return s.substring(0, i + 1) + s.charAt(i) + s.substring(i + 1);
    }
}
