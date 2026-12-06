package io.hammerhall.data.spt.league;

import java.util.List;

/**
 * Клубы лиги «Девять миров» — справочник генератора: названия (звери, оружие и кузнецы скандинавских мифов), город
 * (как в {@code store_cities} «Кременъ»: у каждого есть аэропорт), дивизион на старте, скрытые сила и популярность
 * (средняя посещаемость дома в 2025/26), стадион. В выпуск сила и популярность не идут — в SOURCE.md описаны словами.
 */
public final class Clubs {
    /** Дивизион на старте окна: A — «Асгард», M — «Мидгард», N — придёт снизу (после сезона {@code joins}). */
    public record Def(String nameRu, String nameEn, String city, char division, double strength, int attendance,
                      int founded, String stadiumRu, String stadiumEn, int capacity, String turf, boolean heated,
                      int opened, int joins) {
    }

    /** Стадион «Фреки» и «Гери» — общий: «волчье» дерби. */
    public static final String SHARED_STADIUM_RU = "Волчья арена";

    public static final List<Def> ALL = List.of(
            // «Асгард»
            new Def("Фреки", "Freki", "Москва", 'A', 0.88, 36_700, 1923, SHARED_STADIUM_RU, "Wolf Arena", 45_000, "hybrid", true, 2014, 0),
            new Def("Гери", "Geri", "Москва", 'A', 0.74, 16_000, 1936, SHARED_STADIUM_RU, "Wolf Arena", 45_000, "hybrid", true, 2014, 0),
            new Def("Синдри", "Sindri", "Москва", 'A', 0.82, 24_000, 1926, "Арена «Синдри»", "Sindri Arena", 35_000, "hybrid", true, 2016, 0),
            new Def("Брокк", "Brokk", "Санкт-Петербург", 'A', 0.86, 30_000, 1925, "Арена «Брокк»", "Brokk Arena", 56_000, "hybrid", true, 2017, 0),
            new Def("Тюрфинг", "Tyrfing", "Казань", 'A', 0.76, 15_000, 1958, "Арена «Тюрфинг»", "Tyrfing Arena", 45_000, "hybrid", true, 2013, 0),
            new Def("Скёль", "Skoll", "Екатеринбург", 'A', 0.66, 11_000, 1933, "Арена «Скёль»", "Skoll Arena", 35_000, "hybrid", true, 2018, 0),
            new Def("Хати", "Hati", "Новосибирск", 'A', 0.62, 10_500, 1946, "Стадион «Хати»", "Hati Stadium", 25_000, "natural", true, 2020, 0),
            new Def("Гарм", "Garm", "Краснодар", 'A', 0.83, 22_000, 2008, "Арена «Гарм»", "Garm Arena", 34_000, "natural", true, 2016, 0),
            new Def("Нидхёгг", "Nidhogg", "Ростов-на-Дону", 'A', 0.72, 17_000, 1930, "Арена «Нидхёгг»", "Nidhogg Arena", 45_000, "hybrid", true, 2018, 0),
            new Def("Рататоск", "Ratatoskr", "Самара", 'A', 0.64, 13_000, 1942, "Арена «Рататоск»", "Ratatoskr Arena", 44_000, "hybrid", true, 2018, 0),
            new Def("Вёлунд", "Volund", "Нижний Новгород", 'A', 0.63, 11_000, 2015, "Арена «Вёлунд»", "Volund Arena", 44_000, "hybrid", true, 2018, 0),
            new Def("Скинфакси", "Skinfaxi", "Калининград", 'A', 0.58, 8_500, 1954, "Арена «Скинфакси»", "Skinfaxi Arena", 35_000, "natural", true, 2018, 0),
            new Def("Хримфакси", "Hrimfaxi", "Владивосток", 'A', 0.57, 6_500, 1950, "Стадион «Хримфакси»", "Hrimfaxi Stadium", 12_000, "natural", false, 1967, 0),
            new Def("Эйтри", "Eitri", "Красноярск", 'A', 0.56, 6_000, 1937, "Стадион «Эйтри»", "Eitri Stadium", 15_000, "artificial", false, 1967, 0),
            new Def("Сехримнир", "Saehrimnir", "Уфа", 'A', 0.60, 6_500, 2010, "Стадион «Сехримнир»", "Saehrimnir Stadium", 15_000, "natural", true, 1967, 0),
            new Def("Грам", "Gram", "Воронеж", 'A', 0.55, 9_000, 1939, "Стадион «Грам»", "Gram Stadium", 31_000, "natural", false, 1950, 0),
            // «Мидгард»
            new Def("Дайнслейф", "Dainsleif", "Москва", 'M', 0.50, 4_000, 1997, "Стадион «Дайнслейф»", "Dainsleif Stadium", 13_000, "natural", false, 1979, 0),
            new Def("Двалин", "Dvalin", "Санкт-Петербург", 'M', 0.52, 5_500, 1932, "Стадион «Двалин»", "Dvalin Stadium", 12_000, "natural", true, 1961, 0),
            new Def("Хрэсвельг", "Hraesvelg", "Омск", 'M', 0.47, 6_000, 1943, "Стадион «Хрэсвельг»", "Hraesvelg Stadium", 10_000, "artificial", false, 1973, 0),
            new Def("Тангриснир", "Tanngrisnir", "Пермь", 'M', 0.49, 5_000, 1995, "Стадион «Тангриснир»", "Tanngrisnir Stadium", 15_000, "natural", true, 1969, 0),
            new Def("Тангньост", "Tanngnjost", "Волгоград", 'M', 0.48, 7_000, 1929, "Арена «Тангньост»", "Tanngnjost Arena", 45_000, "natural", true, 2018, 0),
            new Def("Гулльфакси", "Gullfaxi", "Челябинск", 'M', 0.45, 4_500, 1977, "Стадион «Гулльфакси»", "Gullfaxi Stadium", 10_000, "natural", false, 1937, 0),
            new Def("Арвак", "Arvak", "Тюмень", 'M', 0.46, 4_500, 1961, "Стадион «Арвак»", "Arvak Stadium", 10_000, "artificial", false, 1985, 0),
            new Def("Альсвинн", "Alsvinn", "Иркутск", 'M', 0.40, 3_000, 1957, "Стадион «Альсвинн»", "Alsvinn Stadium", 8_000, "artificial", false, 1957, 0),
            new Def("Хильдисвини", "Hildisvini", "Хабаровск", 'M', 0.43, 4_000, 1946, "Стадион «Хильдисвини»", "Hildisvini Stadium", 15_000, "artificial", false, 1956, 0),
            new Def("Лэватейн", "Laevateinn", "Ярославль", 'M', 0.47, 8_000, 1965, "Стадион «Лэватейн»", "Laevateinn Stadium", 22_000, "natural", true, 1957, 0),
            new Def("Дурин", "Durin", "Томск", 'M', 0.41, 3_000, 1957, "Стадион «Дурин»", "Durin Stadium", 15_000, "artificial", false, 1929, 0),
            new Def("Фолькванг", "Folkvang", "Оренбург", 'M', 0.50, 4_000, 1976, "Стадион «Фолькванг»", "Folkvang Stadium", 10_000, "natural", false, 1966, 0),
            new Def("Ран", "Ran", "Сочи", 'M', 0.53, 6_500, 2018, "Арена «Ран»", "Ran Arena", 44_000, "natural", true, 2013, 0),
            new Def("Мимир", "Mimir", "Ижевск", 'M', 0.38, 2_500, 1960, "Стадион «Мимир»", "Mimir Stadium", 9_000, "natural", false, 1962, 0),
            new Def("Видар", "Vidar", "Киров", 'M', 0.36, 2_000, 1950, "Стадион «Видар»", "Vidar Stadium", 6_000, "artificial", false, 1970, 0),
            new Def("Имир", "Ymir", "Мурманск", 'M', 0.37, 2_500, 1958, "Стадион «Имир»", "Ymir Stadium", 6_000, "artificial", true, 1958, 0),
            new Def("Скади", "Skadi", "Архангельск", 'M', 0.35, 2_000, 1934, "Стадион «Скади»", "Skadi Stadium", 5_000, "artificial", false, 1964, 0),
            new Def("Фьялар", "Fjalar", "Барнаул", 'M', 0.39, 3_000, 1957, "Стадион «Фьялар»", "Fjalar Stadium", 12_000, "natural", false, 1959, 0),
            // придут снизу: двое после 2025/26, двое после 2026/27
            new Def("Хугин", "Huginn", "Пенза", 'N', 0.43, 4_000, 1963, "Стадион «Хугин»", "Huginn Stadium", 12_000, "natural", false, 1980, 1),
            new Def("Мунин", "Muninn", "Ульяновск", 'N', 0.42, 3_500, 1954, "Стадион «Мунин»", "Muninn Stadium", 9_000, "natural", false, 1966, 1),
            new Def("Хейдрун", "Heidrun", "Кемерово", 'N', 0.43, 3_500, 1945, "Стадион «Хейдрун»", "Heidrun Stadium", 9_000, "artificial", false, 1972, 2),
            new Def("Ивальди", "Ivaldi", "Липецк", 'N', 0.42, 4_000, 1958, "Стадион «Ивальди»", "Ivaldi Stadium", 10_000, "natural", false, 1962, 2));

    /** Дерби: пары клубов (по названию) и множитель интереса. */
    public record Derby(String a, String b, String nameRu) {
    }

    public static final List<Derby> DERBIES = List.of(
            new Derby("Фреки", "Гери", "волчье"),
            new Derby("Синдри", "Брокк", "кузнечное"),
            new Derby("Скёль", "Хати", "погоня"),
            new Derby("Скинфакси", "Хримфакси", "день и ночь"));

    /** Чемпион и обладатель кубка 2024/25 (предыстория — участники Суперкубка 2025/26). */
    public static final String CHAMPION_2025 = "Брокк";
    public static final String CUP_WINNER_2025 = "Гарм";

    private Clubs() {
    }

    /** Города клубов (русские названия, как в {@code store_cities}). */
    public static List<String> cities() {
        return ALL.stream().map(Def::city).distinct().toList();
    }
}
