package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.random.Rng;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Шаблоны чата — ресурсы {@code chat/phrases.tsv} (повод → шаблоны со слотами) и {@code chat/quick.tsv} (колесо быстрого
 * чата). Каждый шаблон проверяется при загрузке: без кавычек, обратной косой и табуляции (текст идёт и в TSV, и в JSON
 * улик), без внутренних имён платформы ({@link PublicNames#isInternal}). Значения слотов — имена героев и карт из
 * выпуска, ранги мира, числа. Не-{@code ru} игроки пишут только общие {@link #GENERIC}.
 */
public final class Phrases {
    /** Общие фразы игроков не на русском: классификатор их не понимает. */
    public static final String[] GENERIC = {"gg", "wp", "glhf", "?", "ok"};
    public static final String[] RANKS = {"трэлл", "карл", "хускарл", "хирдман", "ярл", "конунг", "эйнхерий"};
    static final String[] TIMES = {"19:00", "20:00", "20:30", "21:00", "21:30", "22:00", "18:00", "12:00"};

    private final Map<String, List<String>> byOccasion = new LinkedHashMap<>();
    final List<String> quick = new ArrayList<>();
    final List<String> taunts = new ArrayList<>();
    private int templates;

    /** Значения слотов шаблона. */
    static final class Slots {
        String hero, map, score;
        int minute, ping, n;

        Slots clear() {
            hero = map = score = null;
            minute = ping = n = 0;
            return this;
        }
    }

    static Phrases load() throws IOException {
        Phrases p = new Phrases();
        for (String[] f : rows("phrases.tsv")) {
            if (f.length != 2) throw new IOException("phrases.tsv: не «повод<TAB>шаблон»: " + String.join(" | ", f));
            check(f[1]);
            p.byOccasion.computeIfAbsent(f[0], k -> new ArrayList<>()).add(f[1]);
            p.templates++;
        }
        for (String[] f : rows("quick.tsv")) {
            if (f.length != 2) throw new IOException("quick.tsv: не «фраза<TAB>t|f»");
            check(f[0]);
            p.quick.add(f[0]);
            if (f[1].equals("t")) p.taunts.add(f[0]);
        }
        for (String s : GENERIC) check(s);
        for (String s : RANKS) check(s);
        if (p.quick.size() != 24) throw new IOException("quick.tsv: фраз " + p.quick.size() + ", а в колесе 24");
        return p;
    }

    /** Строка годится в выпуск: не пустая, без кавычек, обратной косой, табуляции и внутренних имён. */
    static void check(String s) throws IOException {
        if (s.isBlank()) throw new IOException("пустой шаблон");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\' || c == '\t' || c == '\n' || c == '\r' || c == '«' || c == '»') {
                throw new IOException("шаблон с недопустимым знаком: " + s);
            }
        }
        if (PublicNames.isInternal(s)) throw new IOException("шаблон с внутренним именем");
    }

    private static List<String[]> rows(String name) throws IOException {
        List<String[]> out = new ArrayList<>();
        try (InputStream in = Phrases.class.getResourceAsStream(name)) {
            if (in == null) throw new IOException("нет ресурса chat/" + name);
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                out.add(line.split("\t", -1));
            }
        }
        return out;
    }

    int templates() {
        return templates;
    }

    List<String> of(String occasion) {
        List<String> l = byOccasion.get(occasion);
        if (l == null) throw new IllegalArgumentException("нет повода " + occasion);
        return l;
    }

    /** Шаблон повода со значениями слотов. */
    String pick(String occasion, Rng r, Slots s) {
        return fill(r.pick(of(occasion)), r, s);
    }

    static String fill(String t, Rng r, Slots s) {
        if (t.indexOf('{') < 0) return t;
        StringBuilder sb = new StringBuilder(t.length() + 16);
        int i = 0;
        while (i < t.length()) {
            char c = t.charAt(i);
            if (c != '{') {
                sb.append(c);
                i++;
                continue;
            }
            int e = t.indexOf('}', i);
            String slot = t.substring(i + 1, e);
            switch (slot) {
                case "hero" -> sb.append(s.hero == null ? "щит" : s.hero);
                case "map" -> sb.append(s.map == null ? "эта карта" : s.map);
                case "minute" -> sb.append(s.minute);
                case "ping" -> sb.append(s.ping > 0 ? s.ping : 120 + r.nextInt(280));
                case "score" -> sb.append(s.score == null ? "0:0" : s.score);
                case "rank" -> sb.append(RANKS[1 + r.nextInt(RANKS.length - 1)]);
                case "n" -> sb.append(s.n > 0 ? s.n : 3 + r.nextInt(7));
                case "time" -> sb.append(TIMES[r.nextInt(TIMES.length)]);
                default -> throw new IllegalArgumentException("слот {" + slot + "} в «" + t + "»");
            }
            i = e + 1;
        }
        return sb.toString();
    }

    /** Фраза только из общих (у не-{@code ru} игроков). */
    static boolean generic(String s) {
        for (String g : GENERIC) if (g.equals(s)) return true;
        return false;
    }
}
