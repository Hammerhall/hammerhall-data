package io.hammerhall.data.crp.people;

import io.hammerhall.data.core.random.Rng;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Имена своих пользователей биржи: имя и фамилия — из частот клиентов «Драупнира» (входа банка; сочетания — новые),
 * отчество — от имени отца; фамилия на заданную букву — для мерчантов, чьё «Имя Ф.» стоит в переводах банка. Швы
 * сопоставления («ё/е», опечатка) — у клиентов «Драупнира».
 */
public final class Names {
    static final String[][] FATHERS = {
            {"Александр", "Александрович", "Александровна"}, {"Алексей", "Алексеевич", "Алексеевна"},
            {"Андрей", "Андреевич", "Андреевна"}, {"Борис", "Борисович", "Борисовна"},
            {"Вадим", "Вадимович", "Вадимовна"}, {"Виктор", "Викторович", "Викторовна"},
            {"Владимир", "Владимирович", "Владимировна"}, {"Дмитрий", "Дмитриевич", "Дмитриевна"},
            {"Евгений", "Евгеньевич", "Евгеньевна"}, {"Иван", "Иванович", "Ивановна"},
            {"Игорь", "Игоревич", "Игоревна"}, {"Константин", "Константинович", "Константиновна"},
            {"Максим", "Максимович", "Максимовна"}, {"Михаил", "Михайлович", "Михайловна"},
            {"Николай", "Николаевич", "Николаевна"}, {"Олег", "Олегович", "Олеговна"},
            {"Павел", "Павлович", "Павловна"}, {"Пётр", "Петрович", "Петровна"},
            {"Роман", "Романович", "Романовна"}, {"Сергей", "Сергеевич", "Сергеевна"},
            {"Юрий", "Юрьевич", "Юрьевна"}, {"Артём", "Артёмович", "Артёмовна"}};

    /** Запасные фамилии на букву (мужская форма), если в пулах банка такой нет. */
    static final String SPARE = "Абрамов,Белов,Васильев,Гусев,Давыдов,Егоров,Жуков,Зайцев,Ильин,Ковалёв,Лебедев,Морозов,"
            + "Никитин,Орлов,Павлов,Романов,Соколов,Титов,Ульянов,Фёдоров,Холодов,Чернов,Шубин,Яковлев,Щукин,Эминов,Юдин,Цветков";

    /** Пул с частотами: выбор по весу, порядок — по имени. */
    public static final class Pool {
        final String[] names;
        final double[] cum;

        Pool(Map<String, Integer> counts) {
            names = counts.keySet().toArray(new String[0]);
            cum = new double[names.length];
            double s = 0;
            for (int i = 0; i < names.length; i++) {
                s += counts.get(names[i]);
                cum[i] = s;
            }
        }

        public boolean empty() {
            return names.length == 0;
        }

        public String pick(Rng r) {
            double x = r.nextDouble() * cum[cum.length - 1];
            int lo = 0, hi = cum.length - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (cum[mid] > x) hi = mid;
                else lo = mid + 1;
            }
            return names[lo];
        }
    }

    private final Map<String, Pool> first = new TreeMap<>();
    private final Map<String, Pool> last = new TreeMap<>();
    /** Фамилии по полу и первой букве. */
    private final Map<String, Pool> lastByLetter = new TreeMap<>();

    public Names(Map<String, TreeMap<String, Integer>> firstNames, Map<String, TreeMap<String, Integer>> lastNames) {
        for (String sex : List.of("m", "f")) {
            first.put(sex, new Pool(firstNames.getOrDefault(sex, new TreeMap<>())));
            TreeMap<String, Integer> ln = lastNames.getOrDefault(sex, new TreeMap<>());
            last.put(sex, new Pool(ln));
            Map<Character, TreeMap<String, Integer>> byL = new TreeMap<>();
            for (Map.Entry<String, Integer> e : ln.entrySet()) {
                byL.computeIfAbsent(e.getKey().charAt(0), k -> new TreeMap<>()).put(e.getKey(), e.getValue());
            }
            for (Map.Entry<Character, TreeMap<String, Integer>> e : byL.entrySet()) {
                lastByLetter.put(sex + e.getKey(), new Pool(e.getValue()));
            }
        }
        if (first.get("m").empty() || first.get("f").empty() || last.get("m").empty() || last.get("f").empty()) {
            throw new IllegalStateException("пулы имён клиентов банка пусты");
        }
    }

    public String first(String sex, Rng r) {
        return first.get(sex).pick(r);
    }

    public String last(String sex, Rng r) {
        return last.get(sex).pick(r);
    }

    /** Фамилия на букву: из пула банка, иначе — запасная (в женском роде — по окончанию). */
    public String lastStarting(String sex, char letter, Rng r) {
        Pool p = lastByLetter.get(sex + letter);
        if (p != null) return p.pick(r);
        List<String> spare = new ArrayList<>();
        for (String s : SPARE.split(",")) if (s.charAt(0) == letter) spare.add(s);
        String m = spare.isEmpty() ? letter + "ов" : spare.get(r.nextInt(spare.size()));
        return sex.equals("f") ? feminine(m) : m;
    }

    static String feminine(String m) {
        if (m.endsWith("ий")) return m.substring(0, m.length() - 2) + "ая";
        if (m.endsWith("ов") || m.endsWith("ев") || m.endsWith("ёв") || m.endsWith("ин")) return m + "а";
        return m;
    }

    public static String middle(String sex, Rng r) {
        String[] f = FATHERS[r.nextInt(FATHERS.length)];
        return sex.equals("m") ? f[1] : f[2];
    }

    /** Шов сопоставления: «ё» → «е» (если есть), иначе — опечатка (две соседние буквы местами). */
    public static String seam(String s, Rng r) {
        if (s.indexOf('ё') >= 0) return s.replace('ё', 'е');
        if (s.length() < 5) return s;
        int i = 1 + r.nextInt(s.length() - 3);
        char[] c = s.toCharArray();
        char t = c[i];
        c[i] = c[i + 1];
        c[i + 1] = t;
        return new String(c);
    }
}
