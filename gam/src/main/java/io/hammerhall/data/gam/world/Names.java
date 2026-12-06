package io.hammerhall.data.gam.world;

import java.util.List;

/**
 * Словарь проекта для мира игры: герои (нарицательные мира викингов, без имён богов), карты, темы обликов и слова
 * предметов. Имена проверяет тест на публичные имена ({@code DatasetContract}).
 */
public final class Names {
    private Names() {
    }

    /** Герой словаря: имя по-русски, по-английски, роль. */
    public record Hero(String ru, String en, String role) {
    }

    /** 48 героев: первые 40 — до окна, последние 8 выходят в окне. */
    public static final List<Hero> HEROES = List.of(
            new Hero("Берсерк", "Berserker", "strike"), new Hero("Вёльва", "Volva", "support"),
            new Hero("Скальд", "Skald", "support"), new Hero("Ульфхеднар", "Ulfhednar", "strike"),
            new Hero("Щитоносица", "Shieldmaiden", "shield"), new Hero("Кормчий", "Helmsman", "shield"),
            new Hero("Охотник", "Hunter", "strike"), new Hero("Годи", "Godi", "support"),
            new Hero("Кузнец", "Smith", "shield"), new Hero("Мореход", "Seafarer", "strike"),
            new Hero("Сейдкона", "Seidkona", "support"), new Hero("Страж", "Warden", "shield"),
            new Hero("Копейщик", "Spearman", "strike"), new Hero("Травница", "Herbalist", "support"),
            new Hero("Секирщик", "Axeman", "strike"), new Hero("Знаменосец", "Bannerman", "shield"),
            new Hero("Следопыт", "Tracker", "strike"), new Hero("Резчица рун", "Runecarver", "support"),
            new Hero("Привратник", "Gatekeeper", "shield"), new Hero("Налётчик", "Raider", "strike"),
            new Hero("Лекарь", "Healer", "support"), new Hero("Костолом", "Bonebreaker", "shield"),
            new Hero("Гарпунёр", "Harpooner", "strike"), new Hero("Сказитель", "Storyteller", "support"),
            new Hero("Дозорный", "Sentry", "shield"), new Hero("Пращник", "Slinger", "strike"),
            new Hero("Ведунья", "Wisewoman", "support"), new Hero("Каменщик", "Mason", "shield"),
            new Hero("Изгнанник", "Outlaw", "strike"), new Hero("Трубач", "Hornblower", "support"),
            new Hero("Медвежья Шкура", "Bearskin", "shield"), new Hero("Ловчий", "Huntsman", "strike"),
            new Hero("Ткачиха", "Weaver", "support"), new Hero("Защитник", "Defender", "shield"),
            new Hero("Рубака", "Brawler", "strike"), new Hero("Гадатель", "Soothsayer", "support"),
            new Hero("Сторож", "Watchman", "shield"), new Hero("Странник", "Wanderer", "strike"),
            new Hero("Кравчий", "Cupbearer", "support"), new Hero("Стенолом", "Wallbreaker", "shield"),
            // выходят в окне
            new Hero("Лучница", "Archeress", "strike"), new Hero("Сновидица", "Dreamer", "support"),
            new Hero("Тан", "Thane", "shield"), new Hero("Мститель", "Avenger", "strike"),
            new Hero("Пророчица", "Seeress", "support"), new Hero("Хранитель", "Keeper", "shield"),
            new Hero("Ночница", "Nightstalker", "strike"), new Hero("Странница", "Pilgrim", "support"));

    /** Карта словаря: название, вид (team — 5 × 5, duel — арена поединка). */
    public record MapName(String ru, String en, String kind) {
    }

    /** 12 карт: 10 — до окна, две выходят в окне (командная и арена). */
    public static final List<MapName> MAPS = List.of(
            new MapName("Идавёлль", "Idavoll", "team"), new MapName("Железный лес", "Ironwood", "team"),
            new MapName("Ледяные фьорды", "Frozen Fjords", "team"), new MapName("Пепельная пустошь", "Ashen Waste", "team"),
            new MapName("Курган", "Barrow", "team"), new MapName("Медовый зал", "Mead Hall", "team"),
            new MapName("Чёрные скалы", "Black Cliffs", "team"), new MapName("Круг поединка", "Dueling Ring", "duel"),
            new MapName("Каменный круг", "Stone Circle", "duel"), new MapName("Гавань драккаров", "Longship Harbor", "team"),
            // в окне
            new MapName("Туманный перевал", "Misty Pass", "team"), new MapName("Остров судьбы", "Isle of Fate", "duel"));

    /** Регион словаря: код, название, cities.id дата-центра (wld-data-v1), малый ли. */
    public record RegionName(String code, String ru, String en, long cityId, boolean small) {
    }

    public static final List<RegionName> REGIONS = List.of(
            new RegionName("msk", "Москва", "Moscow", 524901, false),
            new RegionName("nsk", "Новосибирск", "Novosibirsk", 1496747, true),
            new RegionName("khv", "Хабаровск", "Khabarovsk", 2022890, true),
            new RegionName("fra", "Франкфурт-на-Майне", "Frankfurt am Main", 2925533, false),
            new RegionName("sth", "Стокгольм", "Stockholm", 2673730, false),
            new RegionName("ist", "Стамбул", "Istanbul", 745044, false),
            new RegionName("dxb", "Дубай", "Dubai", 292223, true),
            new RegionName("sin", "Сингапур", "Singapore", 1880252, true),
            new RegionName("sao", "Сан-Паулу", "Sao Paulo", 3448439, true),
            new RegionName("nyc", "Нью-Йорк", "New York", 5128581, false));

    /** Темы обликов, эмоций, знамён и рамок: по-русски и по-английски (без согласования рода). */
    public static final String[][] THEMES = {
            {"Северный ветер", "North Wind"}, {"Кровавая луна", "Blood Moon"}, {"Железная зима", "Iron Winter"},
            {"Пепел и соль", "Ash and Salt"}, {"Долгая ночь", "Long Night"}, {"Медный рассвет", "Copper Dawn"},
            {"Волчий час", "Wolf Hour"}, {"Морская пена", "Sea Foam"}, {"Каменная кожа", "Stoneskin"},
            {"Серебряный иней", "Silver Frost"}, {"Огненный шторм", "Firestorm"}, {"Белая вьюга", "White Blizzard"},
            {"Тёмный лёд", "Dark Ice"}, {"Золотой мёд", "Golden Mead"}, {"Серая чайка", "Grey Gull"},
            {"Красный щит", "Red Shield"}, {"Старый курган", "Old Barrow"}, {"Звёздный путь", "Star Road"},
            {"Полярное сияние", "Northern Lights"}, {"Туманная гавань", "Misty Harbor"}, {"Древний ясень", "Ancient Ash"},
            {"Последний поход", "Last Raid"}, {"Тихий фьорд", "Quiet Fjord"}, {"Громовой раскат", "Thunderclap"},
            {"Рунный камень", "Runestone"}, {"Ледяной трон", "Frozen Throne"}, {"Солнцеворот", "Solstice"},
            {"Морской змей", "Sea Serpent"}, {"Бронзовый век", "Bronze Age"}, {"Горный ручей", "Mountain Stream"},
            {"Охота на кабана", "Boar Hunt"}, {"Дым очага", "Hearth Smoke"}, {"Колесо года", "Wheel of the Year"},
            {"Песнь клинка", "Song of the Blade"}, {"Острый лёд", "Sharp Ice"}, {"Янтарный берег", "Amber Coast"},
            {"Свет маяка", "Lighthouse Beam"}, {"Глубокий снег", "Deep Snow"}, {"Ржавое железо", "Rusted Iron"},
            {"Лунный серп", "Crescent Moon"}, {"Утренний туман", "Morning Mist"}, {"Буря на море", "Storm at Sea"},
            {"Пламя кузни", "Forge Flame"}, {"Костяной рог", "Bone Horn"}, {"Пёстрый парус", "Striped Sail"},
            {"Ночной дозор", "Night Watch"}, {"Берёзовая роща", "Birch Grove"}, {"Медвежий след", "Bear Track"},
            {"Холодное солнце", "Cold Sun"}, {"Весенний лёд", "Spring Ice"}, {"Осенний пир", "Autumn Feast"},
            {"Зимний сон", "Winter Sleep"}, {"Летний зной", "Summer Heat"}, {"Чертог героев", "Hall of Heroes"},
            {"Девять миров", "Nine Worlds"}, {"Гребень волны", "Wave Crest"}, {"Северная звезда", "North Star"},
            {"Ветер странствий", "Wanderwind"}, {"Сломанное копьё", "Broken Spear"}, {"Тлеющие угли", "Embers"},
            {"Снежная сова", "Snowy Owl"}, {"Кованый узор", "Forged Pattern"}, {"Высокий прилив", "High Tide"},
            {"Скрытая тропа", "Hidden Trail"}};

    /** Эмоции: действие. */
    public static final String[][] EMOTES = {
            {"Боевой клич", "War Cry"}, {"Танец у костра", "Campfire Dance"}, {"Удар в щит", "Shield Bash"},
            {"Поклон", "Bow"}, {"Смех", "Laugh"}, {"Рог победы", "Victory Horn"}, {"Пир", "Feast"},
            {"Песня", "Song"}, {"Вызов", "Challenge"}, {"Насмешка", "Taunt"}, {"Отдых", "Rest"}, {"Клятва", "Oath"},
            {"Приветствие", "Greeting"}, {"Салют", "Salute"}, {"Бросок секиры", "Axe Toss"}, {"Гребля", "Rowing"},
            {"Метание камня", "Stone Throw"}, {"Медвежий рёв", "Bear Roar"}, {"Волчий вой", "Wolf Howl"},
            {"Скальдическая строфа", "Skaldic Verse"}};

    /** Слова знамён и рамок (материал, вид). */
    public static final String[][] BANNER_KINDS = {{"Знамя", "Banner"}, {"Стяг", "Standard"}, {"Вымпел", "Pennant"}};
    public static final String[][] FRAME_KINDS = {{"Рамка", "Frame"}, {"Оправа", "Border"}, {"Венец", "Crest"}};
}
