package io.hammerhall.data.hld.model;

import io.hammerhall.data.core.random.Rng;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Словарь имён порождённых людей — частоты имён и фамилий клиентов «Кременъ» (они сами выдуманы) по полу; улицы —
 * нейтральный словарь.
 */
public final class Names {
    private final List<String> fm = new ArrayList<>(), ff = new ArrayList<>(), lm = new ArrayList<>(), lf = new ArrayList<>();
    private final List<Integer> wfm = new ArrayList<>(), wff = new ArrayList<>(), wlm = new ArrayList<>(), wlf = new ArrayList<>();
    private long tfm, tff, tlm, tlf;

    public static final String[] STREETS = {"ул. Лесная", "ул. Садовая", "ул. Набережная", "ул. Луговая", "ул. Полевая",
            "ул. Школьная", "ул. Речная", "ул. Солнечная", "ул. Сосновая", "ул. Берёзовая", "ул. Кленовая", "ул. Рябиновая",
            "ул. Заречная", "ул. Озёрная", "ул. Вишнёвая", "ул. Молодёжная", "ул. Центральная", "ул. Новая", "ул. Северная",
            "ул. Южная", "ул. Восточная", "ул. Западная", "ул. Зелёная", "ул. Тихая", "ул. Липовая", "пр. Строителей",
            "пр. Ремесленников", "пер. Почтовый", "пер. Каменный", "пер. Тополиный", "бул. Яблоневый", "ш. Окружное",
            "наб. Старая", "ул. Мастеровая", "ул. Кузнечная", "ул. Литейная", "ул. Гончарная", "ул. Слободская",
            "ул. Звёздная", "ул. Весенняя"};

    /** Добавить человека из словаря (пол m или f). */
    public void add(String sex, String first, String last) {
        boolean m = !"f".equalsIgnoreCase(sex) && !"F".equals(sex);
        bump(m ? fm : ff, m ? wfm : wff, first);
        bump(m ? lm : lf, m ? wlm : wlf, last);
    }

    private final Map<String, Integer> idx = new TreeMap<>();

    private void bump(List<String> names, List<Integer> w, String n) {
        String key = (names == fm ? "fm:" : names == ff ? "ff:" : names == lm ? "lm:" : "lf:") + n;
        Integer i = idx.get(key);
        if (i == null) {
            idx.put(key, names.size());
            names.add(n);
            w.add(1);
        } else {
            w.set(i, w.get(i) + 1);
        }
    }

    public void freeze() {
        tfm = total(wfm);
        tff = total(wff);
        tlm = total(wlm);
        tlf = total(wlf);
        if (tfm == 0 || tff == 0) throw new IllegalStateException("словарь имён пуст");
    }

    private static long total(List<Integer> w) {
        long s = 0;
        for (int x : w) s += x;
        return s;
    }

    private static String pick(List<String> names, List<Integer> w, long total, Rng r) {
        long x = (long) (r.nextDouble() * total);
        for (int i = 0; i < names.size(); i++) {
            x -= w.get(i);
            if (x < 0) return names.get(i);
        }
        return names.getLast();
    }

    /** {имя, фамилия}. */
    public String[] person(boolean male, Rng r) {
        return male ? new String[]{pick(fm, wfm, tfm, r), pick(lm, wlm, tlm, r)}
                : new String[]{pick(ff, wff, tff, r), pick(lf, wlf, tlf, r)};
    }

    public static String street(Rng r) {
        return STREETS[r.nextInt(STREETS.length)] + ", д. " + (1 + r.nextInt(120));
    }

    // слоги выдуманных компаний
    private static final String[] S1 = {"Тор", "Вер", "Сев", "Гран", "Мир", "Яр", "Лад", "Бор", "Кам", "Свет", "Рус", "Вол",
            "Дол", "Стро", "Тех", "Пром", "Инт", "Мега", "Ал", "Ор", "Зар", "Слав", "Кедр", "Лён", "Сол"};
    private static final String[] S2 = {"ен", "ан", "ос", "ит", "ол", "ар", "ем", "ив", "ур", "ин", "от", "ал", "ек", "ум"};
    private static final String[] S3 = {"Трейд", "Сервис", "Групп", "Систем", "Плюс", "Лайн", "Снаб", "Торг", "Проект",
            "Инвест", "Ресурс", "Логистик", "Медиа", "Софт", "Консалт", "Энерго", "Телеком", "Строй", "Холдинг", "Студио"};

    /** Выдуманное название компании по слогам («Торенсервис»). */
    public static String company(Rng r) {
        return S1[r.nextInt(S1.length)] + S2[r.nextInt(S2.length)] + S3[r.nextInt(S3.length)].toLowerCase(java.util.Locale.ROOT);
    }

    // организационно-правовая форма отдельным словом: «ООО «…»», «ИП Фамилия …», «Банк «…» (АО)»; «АО» внутри «ПАО» — нет
    private static final Pattern FORM = Pattern.compile("(?<![\\p{L}\\d])(ООО|ОАО|ЗАО|ПАО|АО|ИП)(?![\\p{L}\\d])");
    private static final Pattern LEADING = Pattern.compile("^(ООО|ОАО|ЗАО|ПАО|АО|ИП) ");

    /**
     * Название юрлица с формой ровно один раз: у соседа название уже с формой («ООО «Арелно Рус»», «ИП Краснов Михаил
     * Сергеевич») — как есть; иначе — «ООО «Верстовой»», «ИП …». Форма — по названию ({@code ПАО}, {@code ЗАО},
     * {@code ОАО} — это {@code АО}), иначе {@code form}.
     *
     * @return {название, форма}
     */
    public static String[] legal(String name, String form) {
        Matcher m = LEADING.matcher(name);
        if (m.find()) return new String[]{name, base(m.group(1))};
        return new String[]{form.equals("ИП") ? "ИП " + name : form + " «" + name + "»", form};
    }

    private static String base(String form) {
        return switch (form) {
            case "ПАО", "ЗАО", "ОАО" -> "АО";
            default -> form;
        };
    }

    /** Формы в названии по порядку (для проверки «форма одна»): «ООО «ООО «X»»» → [ООО, ООО]. */
    public static List<String> forms(String name) {
        List<String> out = new ArrayList<>(2);
        Matcher m = FORM.matcher(name);
        while (m.find()) out.add(base(m.group(1)));
        return out;
    }
}
