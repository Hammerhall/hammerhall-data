package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.core.random.Rng;

import java.util.Map;

/**
 * Стороны переводов вне набора: выдуманные банки (те же скандинавские мифы, что у банков набора; настоящих банков с
 * такими названиями нет) и маска имени «Имя Ф.». Телефонов нет.
 */
final class Names {
    private Names() {
    }

    private static final String[] BANKS_RU = {"Банк «Хугин»", "Банк «Мунин»", "Банк «Гери»", "Банк «Рататоск»",
            "Банк «Видар»", "Банк «Улль»", "Банк «Скади»", "Банк «Фенрир»"};
    private static final String[] BANKS_EN = {"Huginn Bank", "Muninn Bank", "Geri Bank", "Ratatoskr Bank",
            "Vidar Bank", "Ullr Bank", "Skadi Bank", "Fenrir Bank"};

    static String externalBank(String country, Rng r) {
        String[] l = country.equals("RUS") ? BANKS_RU : BANKS_EN;
        return l[r.nextInt(l.length)];
    }

    private static final Map<String, String[]> FIRST = Map.ofEntries(
            Map.entry("RUS", new String[]{"Анна", "Мария", "Елена", "Ольга", "Наталья", "Татьяна", "Ирина", "Екатерина",
                    "Светлана", "Юлия", "Александр", "Сергей", "Дмитрий", "Андрей", "Алексей", "Максим", "Иван",
                    "Михаил", "Евгений", "Николай"}),
            Map.entry("USA", new String[]{"James", "Mary", "Robert", "Patricia", "John", "Jennifer", "Michael", "Linda",
                    "David", "Emily"}),
            Map.entry("GBR", new String[]{"Oliver", "Amelia", "George", "Olivia", "Harry", "Isla", "Jack", "Emily"}),
            Map.entry("DEU", new String[]{"Lukas", "Anna", "Leon", "Lea", "Finn", "Hannah", "Paul", "Mia"}),
            Map.entry("FRA", new String[]{"Lucas", "Emma", "Hugo", "Louise", "Louis", "Alice", "Jules", "Chloé"}),
            Map.entry("ITA", new String[]{"Leonardo", "Sofia", "Francesco", "Giulia", "Lorenzo", "Aurora", "Matteo",
                    "Ginevra"}),
            Map.entry("ESP", new String[]{"Hugo", "Lucía", "Martín", "Sofía", "Pablo", "Martina", "Daniel", "Julia"}),
            Map.entry("BRA", new String[]{"Miguel", "Helena", "Arthur", "Alice", "Gael", "Laura", "Heitor", "Valentina"}),
            Map.entry("CHN", new String[]{"Wei", "Fang", "Lei", "Jing", "Jun", "Min", "Yang", "Li"}),
            Map.entry("IND", new String[]{"Aarav", "Diya", "Vihaan", "Ananya", "Arjun", "Saanvi", "Rohan", "Priya"}),
            Map.entry("JPN", new String[]{"Haruto", "Yui", "Sota", "Hina", "Ren", "Aoi", "Yuto", "Mei"}),
            Map.entry("KOR", new String[]{"Minjun", "Seoyeon", "Seojun", "Jiwoo", "Doyun", "Hayun", "Jiho", "Soyeon"}),
            Map.entry("TUR", new String[]{"Yusuf", "Zeynep", "Eymen", "Elif", "Mustafa", "Defne", "Emir", "Ecrin"}),
            Map.entry("ARE", new String[]{"Mohammed", "Fatima", "Ahmed", "Mariam", "Omar", "Aisha", "Khalid", "Noura"}));

    private static final String INITIALS_RU = "АБВГДЕЖЗИКЛМНОПРСТУФХЧШЯ";
    private static final String INITIALS_LAT = "ABCDEFGHIJKLMNOPRSTVWY";

    /** «Анна К.» — получатель или отправитель вне набора. */
    static String person(String country, Rng r) {
        String[] f = FIRST.getOrDefault(country, FIRST.get("USA"));
        String ini = country.equals("RUS") ? INITIALS_RU : INITIALS_LAT;
        return f[r.nextInt(f.length)] + " " + ini.charAt(r.nextInt(ini.length())) + ".";
    }

    /** Маска своего имени — перевод себе в другой банк. */
    static String self(String first, String last) {
        return first + " " + last.charAt(0) + ".";
    }
}
