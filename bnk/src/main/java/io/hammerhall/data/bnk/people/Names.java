package io.hammerhall.data.bnk.people;

import io.hammerhall.data.core.random.Rng;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Имена клиентов: русские (имя и фамилия — из словаря клиентов «Кременъ», отчество — от имени отца), иностранные —
 * по стране (справочник {@code names.tsv}), транслитерация пассажиров авиа обратно в кириллицу, пол по имени, швы
 * сопоставления («ё/е», опечатка).
 */
public final class Names {
    /** Имя отца → отчество сына и дочери. */
    static final String[][] PATRONYMICS = {
            {"Александр", "Александрович", "Александровна", "9"}, {"Алексей", "Алексеевич", "Алексеевна", "7"},
            {"Анатолий", "Анатольевич", "Анатольевна", "3"}, {"Андрей", "Андреевич", "Андреевна", "7"},
            {"Борис", "Борисович", "Борисовна", "2"}, {"Вадим", "Вадимович", "Вадимовна", "2"},
            {"Валентин", "Валентинович", "Валентиновна", "2"}, {"Валерий", "Валерьевич", "Валерьевна", "3"},
            {"Василий", "Васильевич", "Васильевна", "4"}, {"Виктор", "Викторович", "Викторовна", "5"},
            {"Виталий", "Витальевич", "Витальевна", "3"}, {"Владимир", "Владимирович", "Владимировна", "8"},
            {"Владислав", "Владиславович", "Владиславовна", "2"}, {"Вячеслав", "Вячеславович", "Вячеславовна", "3"},
            {"Геннадий", "Геннадьевич", "Геннадьевна", "3"}, {"Георгий", "Георгиевич", "Георгиевна", "2"},
            {"Григорий", "Григорьевич", "Григорьевна", "2"}, {"Денис", "Денисович", "Денисовна", "3"},
            {"Дмитрий", "Дмитриевич", "Дмитриевна", "7"}, {"Евгений", "Евгеньевич", "Евгеньевна", "6"},
            {"Иван", "Иванович", "Ивановна", "6"}, {"Игорь", "Игоревич", "Игоревна", "5"},
            {"Ильдар", "Ильдарович", "Ильдаровна", "1"}, {"Кирилл", "Кириллович", "Кирилловна", "2"},
            {"Константин", "Константинович", "Константиновна", "3"}, {"Леонид", "Леонидович", "Леонидовна", "2"},
            {"Максим", "Максимович", "Максимовна", "3"}, {"Михаил", "Михайлович", "Михайловна", "6"},
            {"Николай", "Николаевич", "Николаевна", "6"}, {"Олег", "Олегович", "Олеговна", "4"},
            {"Павел", "Павлович", "Павловна", "4"}, {"Пётр", "Петрович", "Петровна", "4"},
            {"Роман", "Романович", "Романовна", "3"}, {"Руслан", "Русланович", "Руслановна", "2"},
            {"Сергей", "Сергеевич", "Сергеевна", "9"}, {"Станислав", "Станиславович", "Станиславовна", "2"},
            {"Степан", "Степанович", "Степановна", "1"}, {"Тимур", "Тимурович", "Тимуровна", "2"},
            {"Фёдор", "Фёдорович", "Фёдоровна", "2"}, {"Юрий", "Юрьевич", "Юрьевна", "5"},
            {"Яков", "Яковлевич", "Яковлевна", "1"}, {"Артём", "Артёмович", "Артёмовна", "2"},
            {"Илья", "Ильич", "Ильинична", "2"}, {"Эдуард", "Эдуардович", "Эдуардовна", "1"}};

    private static final double[] PATRONYMIC_W = new double[PATRONYMICS.length];

    static {
        for (int i = 0; i < PATRONYMICS.length; i++) PATRONYMIC_W[i] = Double.parseDouble(PATRONYMICS[i][3]);
    }

    /** Пул с частотами: выбор по весу, порядок — по имени (без порядка HashMap). */
    public static final class Pool {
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

        public String pick(Rng r) {
            double x = r.nextDouble() * cumulative[cumulative.length - 1];
            int lo = 0;
            int hi = cumulative.length - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (cumulative[mid] > x) hi = mid;
                else lo = mid + 1;
            }
            return names[lo];
        }

        /** Имя на эту букву (для «Кристина Е.»), иначе любое. */
        public String pickStarting(Rng r, char first) {
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < names.length; i++) if (names[i].charAt(0) == first) idx.add(i);
            if (idx.isEmpty()) return pick(r);
            return names[idx.get(r.nextInt(idx.size()))];
        }

        public boolean isEmpty() {
            return names.length == 0;
        }
    }

    private final Map<String, Pool> ruFirst = new HashMap<>();
    private final Map<String, Pool> ruLast = new HashMap<>();
    /** Иностранные: страна → вид (m, f, last) → имена. */
    private final Map<String, Map<String, String[]>> foreign = new TreeMap<>();
    /** Пол по имени: «страна|имя» → m/f (справочник и список имён генератора авиа). */
    private final Map<String, String> sexByName = new HashMap<>();
    /** Латинское имя пассажира → русское (по словарю «Кременъ»): «m|Ivan» → «Иван». */
    private final Map<String, String> ruByLatin = new HashMap<>();

    public Names(Map<String, TreeMap<String, Integer>> storeFirst, Map<String, TreeMap<String, Integer>> storeLast) {
        for (String sex : List.of("m", "f")) {
            ruFirst.put(sex, new Pool(storeFirst.getOrDefault(sex, new TreeMap<>(Map.of(sex.equals("m") ? "Иван" : "Анна", 1)))));
            ruLast.put(sex, new Pool(storeLast.getOrDefault(sex, new TreeMap<>(Map.of(sex.equals("m") ? "Петров" : "Петрова", 1)))));
            for (String n : storeFirst.getOrDefault(sex, new TreeMap<>()).keySet()) ruByLatin.putIfAbsent(sex + "|" + latin(n), n);
            for (String n : storeLast.getOrDefault(sex, new TreeMap<>()).keySet()) ruByLatin.putIfAbsent("L" + sex + "|" + latin(n), n);
            for (String[] p : PATRONYMICS) {
                if (sex.equals("m")) ruByLatin.putIfAbsent("m|" + latin(p[0]), p[0]);
            }
        }
        readForeign();
        readAirSexes();
    }

    private void readForeign() {
        for (String line : lines("names.tsv")) {
            String[] f = line.split("\t");
            String[] names = f[2].split(",");
            foreign.computeIfAbsent(f[0], k -> new TreeMap<>()).put(f[1], names);
            if (!f[1].equals("last")) for (String n : names) sexByName.putIfAbsent(f[0] + "|" + n, f[1]);
        }
    }

    private void readAirSexes() {
        for (String line : lines("air-first-names.tsv")) {
            String[] f = line.split("\t");
            String c = f[0].equals("RU") ? "RUS" : f[0].equals("IN") ? "IND" : null;
            if (c != null) sexByName.putIfAbsent(c + "|" + f[2], f[1]);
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

    // ---------------------------------------------------------------- русские

    public String ruFirst(String sex, Rng r) {
        return ruFirst.get(sex).pick(r);
    }

    public String ruLast(String sex, Rng r) {
        return ruLast.get(sex).pick(r);
    }

    public String ruLastStarting(String sex, char c, Rng r) {
        return ruLast.get(sex).pickStarting(r, c);
    }

    public static String patronymic(String sex, Rng r) {
        String[] p = PATRONYMICS[r.weighted(PATRONYMIC_W)];
        return sex.equals("m") ? p[1] : p[2];
    }

    /**
     * Транслитерация, как у имён пассажиров авиа: ё → yo, ь и ъ — без следа, е и и после них → ye и yi, й и ы → y, х → kh,
     * ц → ts, я → ya, ю → yu.
     */
    public static String latin(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            char lo = Character.toLowerCase(ch);
            char prev = i > 0 ? Character.toLowerCase(s.charAt(i - 1)) : 0;
            String t = switch (lo) {
                case 'а' -> "a"; case 'б' -> "b"; case 'в' -> "v"; case 'г' -> "g"; case 'д' -> "d";
                case 'е' -> prev == 'ь' || prev == 'ъ' ? "ye" : "e"; case 'ё' -> "yo"; case 'э' -> "e"; case 'ж' -> "zh"; case 'з' -> "z"; case 'и' -> prev == 'ь' || prev == 'ъ' ? "yi" : "i"; case 'й' -> "y";
                case 'к' -> "k"; case 'л' -> "l"; case 'м' -> "m"; case 'н' -> "n"; case 'о' -> "o"; case 'п' -> "p";
                case 'р' -> "r"; case 'с' -> "s"; case 'т' -> "t"; case 'у' -> "u"; case 'ф' -> "f"; case 'х' -> "kh";
                case 'ц' -> "ts"; case 'ч' -> "ch"; case 'ш' -> "sh"; case 'щ' -> "shch"; case 'ы' -> "y";
                case 'ь', 'ъ' -> "";
                case 'ю' -> "yu"; case 'я' -> "ya";
                default -> String.valueOf(lo);
            };
            if (Character.isUpperCase(ch) && !t.isEmpty()) t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
            b.append(t);
        }
        return b.toString();
    }

    /**
     * Обратно в кириллицу — имя пассажира с документом RUS. Сначала словарь «Кременъ» (точная форма), иначе — по
     * правилам ({@link #cyrillic}).
     */
    public String ruFromLatin(String latinWord, String sex, boolean last) {
        String key = (last ? "L" : "") + sex + "|" + latinWord;
        String known = ruByLatin.get(key);
        return known != null ? known : cyrillic(latinWord, last);
    }

    /** Латиница → кириллица по правилам, обратным {@link #latin}; конец «-y» после согласной у имён — «-ий». */
    public static String cyrillic(String w, boolean last) {
        String s = w.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            String rest = s.substring(i);
            char prev = b.isEmpty() ? 0 : b.charAt(b.length() - 1);
            boolean afterCons = prev != 0 && "аеёиоуыэюяйь".indexOf(prev) < 0;
            if (rest.startsWith("shch")) { b.append('щ'); i += 4; continue; }
            if (rest.startsWith("zh")) { b.append('ж'); i += 2; continue; }
            if (rest.startsWith("kh")) { b.append('х'); i += 2; continue; }
            if (rest.startsWith("ts")) { b.append('ц'); i += 2; continue; }
            if (rest.startsWith("ch")) { b.append('ч'); i += 2; continue; }
            if (rest.startsWith("sh")) { b.append('ш'); i += 2; continue; }
            if (rest.startsWith("yu")) { b.append('ю'); i += 2; continue; }
            // «ya» после согласной: в начале слова — «я» (Ляшенко), дальше — «ья» (Татьяна, Дарья, Ульянова)
            if (rest.startsWith("ya")) { b.append(afterCons && b.length() >= 2 ? "ья" : "я"); i += 2; continue; }
            if (rest.startsWith("ye")) { b.append(afterCons ? "ье" : "е"); i += 2; continue; }
            if (rest.startsWith("yi")) { b.append(afterCons ? "ьи" : "йи"); i += 2; continue; }
            if (rest.startsWith("yo")) { b.append('ё'); i += 2; continue; }
            char c = s.charAt(i);
            if (c == 'y') {
                boolean end = i == s.length() - 1;
                if (end && afterCons && !last) b.append("ий");
                else if (end && afterCons && last && prev == 'к') b.append("ий");
                else if (afterCons) b.append('ы');
                else b.append('й');
                i++;
                continue;
            }
            if (c == 'e' && b.isEmpty()) {
                boolean e = s.startsWith("ed") || s.startsWith("elv") || s.startsWith("ell") || s.startsWith("emm")
                        || s.startsWith("emil") || s.startsWith("eld") || s.startsWith("erik") || s.startsWith("ern");
                b.append(e ? 'э' : 'е');
                i++;
                continue;
            }
            if (c == 'i' && i + 1 < s.length() && s.charAt(i + 1) == 'a' && i + 2 == s.length()) { b.append("ия"); i += 2; continue; }
            String t = switch (c) {
                case 'a' -> "а"; case 'b' -> "б"; case 'v' -> "в"; case 'g' -> "г"; case 'd' -> "д"; case 'e' -> "е";
                case 'z' -> "з"; case 'i' -> "и"; case 'k' -> "к"; case 'l' -> "л"; case 'm' -> "м"; case 'n' -> "н";
                case 'o' -> "о"; case 'p' -> "п"; case 'r' -> "р"; case 's' -> "с"; case 't' -> "т"; case 'u' -> "у";
                case 'f' -> "ф"; case 'h' -> "х"; case 'c' -> "к"; case 'w' -> "в"; case 'x' -> "кс"; case 'j' -> "дж";
                case 'q' -> "к";
                default -> String.valueOf(c);
            };
            b.append(t);
            i++;
        }
        if (b.isEmpty()) return w;
        return Character.toUpperCase(b.charAt(0)) + b.substring(1);
    }

    /** Пол русского пассажира: список имён генератора авиа, иначе по окончанию. */
    public String ruSexOfLatin(String first, String last) {
        String s = sexByName.get("RUS|" + first);
        if (s != null) return s;
        if (last.endsWith("a") || last.endsWith("aya")) return "f";
        return first.endsWith("a") || first.endsWith("ya") ? "f" : "m";
    }

    // ---------------------------------------------------------------- иностранные

    public String foreignFirst(String country, String sex, Rng r) {
        String[] l = foreign.get(country).get(sex);
        return l[r.nextInt(l.length)];
    }

    public String foreignLast(String country, Rng r) {
        String[] l = foreign.get(country).get("last");
        return l[r.nextInt(l.length)];
    }

    public boolean hasForeign(String country) {
        return foreign.containsKey(country);
    }

    /** Пол иностранца по имени: справочник страны, затем окончания; не узнали — по жребию {@code r}. */
    public String sexOf(String country, String first, Rng r) {
        String s = sexByName.get(country + "|" + first);
        if (s != null) return s;
        for (Map.Entry<String, Map<String, String[]>> e : foreign.entrySet()) {
            String t = sexByName.get(e.getKey() + "|" + first);
            if (t != null) return t;
        }
        String f = first.toLowerCase(Locale.ROOT);
        switch (country) {
            case "ITA", "ESP", "BRA", "DEU", "RUS", "TUR" -> {
                if (f.endsWith("a") && !f.equals("luca") && !f.equals("andrea") && !f.equals("nicola")) return "f";
                if (!f.endsWith("a")) return "m";
            }
            case "JPN" -> {
                if (f.endsWith("ko") || f.endsWith("mi") || f.endsWith("na") || f.endsWith("ka") || f.endsWith("e")) return "f";
                return "m";
            }
            case "IND" -> {
                if (f.endsWith("a") || f.endsWith("i")) return "f";
                return "m";
            }
            default -> {
            }
        }
        return r.chance(0.5) ? "m" : "f";
    }

    // ---------------------------------------------------------------- швы

    /** «ё» ↔ «е» в слове; {@code null} — если в слове нет ни «е», ни «ё». */
    public static String yo(String w, Rng r) {
        if (w.indexOf('ё') >= 0) return w.replace('ё', 'е');
        List<Integer> es = new ArrayList<>();
        for (int i = 1; i < w.length(); i++) if (w.charAt(i) == 'е') es.add(i);
        if (es.isEmpty()) return null;
        int i = es.get(r.nextInt(es.size()));
        return w.substring(0, i) + 'ё' + w.substring(i + 1);
    }

    /** Опечатка: две соседние буквы внутри слова местами или буква удвоена. */
    public static String typo(String w, Rng r) {
        if (w.length() < 4) return w + w.charAt(w.length() - 1);
        int i = 1 + r.nextInt(w.length() - 2);
        if (r.chance(0.5) && w.charAt(i) != w.charAt(i + 1) && Character.isLetter(w.charAt(i + 1))) {
            return w.substring(0, i) + w.charAt(i + 1) + w.charAt(i) + w.substring(i + 2);
        }
        return w.substring(0, i + 1) + w.charAt(i) + w.substring(i + 1);
    }
}
