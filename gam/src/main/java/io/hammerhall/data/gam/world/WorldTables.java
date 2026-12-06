package io.hammerhall.data.gam.world;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблицы модуля {@code world}: справочник мира игры (группа {@code world}) и каталог магазина (группа
 * {@code economy}: предметы, предложения, цены, ротация витрины).
 */
public final class WorldTables {
    public static final String GROUP = "world";
    public static final String ECONOMY = "economy";
    static final String WLD = "wld-data-v1";

    /** Валюты цен — ISO 4217; у KZT, UZS и AMD цены целые. */
    public static final String[] CURRENCIES = {"RUB", "KZT", "BYN", "UZS", "AMD", "EUR", "GBP", "SEK", "USD", "BRL", "TRY", "AED"};

    private WorldTables() {
    }

    public static void define(Schema s) {
        s.add(Table.of("regions", GROUP, "Регионы игры: дата-центр в городе «Мира»; игрок выбирает регион входа, подбор — внутри региона")
                .title("Регионы").rows("10")
                .col("id", INT, "Регион")
                .col("code", TEXT, "Короткий код").values("msk", "nsk", "khv", "fra", "sth", "ist", "dxb", "sin", "sao", "nyc")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название по-английски")
                .col("city_id", BIGINT, "Город дата-центра — cities.id набора wld-data-v1; мягкая ссылка").source(WLD)
                .col("opened_on", DATE, "Открыт (до этого игроки играют в соседнем регионе)")
                .pk("id").unique("code").orderBy("id"));
        s.add(Table.of("servers", GROUP, "Сервера (хосты) регионов: сколько матчей держат одновременно, когда открыты и закрыты")
                .title("Сервера").rows("≈ 200")
                .col("id", INT, "Сервер")
                .col("region_id", INT, "Регион").ref("regions")
                .col("host", TEXT, "Имя хоста")
                .col("slots", SMALLINT, "Матчей одновременно")
                .col("opened_on", DATE, "Введён в строй")
                .col("closed_on", DATE, "Выведен; NULL — работает").nullable()
                .pk("id").unique("host").orderBy("id"));
        s.add(Table.of("region_latency", GROUP, "Задержка (RTT) от города игрока до дата-центра региона — формула генератора, "
                        + "не замер: расстояние / 100 км × 1,4 + 10–30 мс «последней мили» города")
                .title("Задержки до регионов").rows("≈ 200 тыс.")
                .col("city_id", BIGINT, "Город — cities.id набора wld-data-v1; мягкая ссылка").source(WLD)
                .col("region_id", INT, "Регион").ref("regions")
                .col("rtt_ms", SMALLINT, "Задержка туда и обратно, мс")
                .pk("city_id", "region_id").orderBy("city_id", "region_id"));
        s.add(Table.of("heroes", GROUP, "Герои: имена — нарицательные мира викингов (без имён богов), роль, выход и уход")
                .title("Герои").rows("48")
                .col("id", INT, "Герой — по выходу")
                .col("name_ru", TEXT, "Имя по-русски")
                .col("name_en", TEXT, "Имя по-английски")
                .col("role", TEXT, "Роль: shield — щит, strike — удар, support — поддержка").values("shield", "strike", "support")
                .col("released_on", DATE, "Вышел (новые — с патчем этого дня)")
                .col("retired_on", DATE, "Убран из игры; NULL — в игре").nullable()
                .pk("id").orderBy("id"));
        s.add(Table.of("maps", GROUP, "Карты: командные (5 × 5 — ranked, casual, event, custom) и арены поединков")
                .title("Карты").rows("12")
                .col("id", INT, "Карта")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название по-английски")
                .col("kind", TEXT, "Для чего: team — командные режимы 5 × 5, duel — поединок 1 × 1").values("team", "duel")
                .col("released_on", DATE, "Вышла")
                .col("retired_on", DATE, "Убрана; NULL — в ротации").nullable()
                .pk("id").orderBy("id"));
        s.add(Table.of("seasons", GROUP, "Сезоны: начало и конец, коэффициент сброса рейтинга (с первого сезона игры; в окне "
                        + "— с пятого; последний — назначен после «сейчас»)")
                .title("Сезоны").rows("≈ 13")
                .col("id", INT, "Номер сезона")
                .col("starts_at", MOMENT, "Начало — выход сезонного патча")
                .col("ends_at", MOMENT, "Конец — начало следующего сезона")
                .col("reset_factor", DECIMAL, "Сброс рейтинга на старте сезона: r' = 1500 + (r − 1500) × k, RD → max(RD, 200)").scale(3, 2)
                .pk("id").orderBy("id"));
        s.add(Table.of("patches", GROUP, "Патчи: сезонные и плановые — по средам раз в две недели с окном работ 2 ч (матчей "
                        + "нет), срочные — без окна; после «сейчас» — только назначенные")
                .title("Патчи").rows("≈ 65")
                .col("id", INT, "Патч — по выходу")
                .col("version", TEXT, "Версия клиента: «сезон.номер», у срочных — «сезон.номер.правка»")
                .col("kind", TEXT, "Вид: season — сезонный, planned — плановый, hotfix — срочный").values("season", "planned", "hotfix")
                .col("season_id", INT, "Сезон").ref("seasons")
                .col("released_at", MOMENT, "Вышел (конец окна работ)")
                .col("maintenance_from", MOMENT, "Окно работ — с; NULL — без окна (срочный, перезапуск по очереди)").nullable()
                .col("maintenance_to", MOMENT, "Окно работ — по (исключая); NULL — без окна").nullable()
                .pk("id").unique("version").orderBy("id"));
        s.add(Table.of("balance_changes", GROUP, "Правки баланса героев в патчах: параметр, было и стало")
                .title("Правки баланса").rows("≈ 700")
                .col("id", INT, "Правка")
                .col("patch_id", INT, "Патч").ref("patches")
                .col("hero_id", INT, "Герой").ref("heroes")
                .col("parameter", TEXT, "Параметр").values("damage", "health", "speed", "cooldown", "healing", "range")
                .col("old_value", DECIMAL, "Было").scale(8, 2)
                .col("new_value", DECIMAL, "Стало").scale(8, 2)
                .pk("id").orderBy("id"));
        s.add(Table.of("events", GROUP, "События: праздники (свой режим event), выходные двойного опыта, распродажи")
                .title("События").rows("≈ 40")
                .col("id", INT, "Событие — по началу")
                .col("kind", TEXT, "Вид: holiday — праздник, double_xp — двойной опыт, sale — распродажа").values("holiday", "double_xp", "sale")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название по-английски")
                .col("mode", TEXT, "Свой режим праздника — event; NULL — без своего режима").nullable().values("event")
                .col("multiplier", DECIMAL, "Множитель: holiday — серебра за задания, double_xp — опыта, sale — цены в "
                        + "витрине (0.7 — скидка 30 %)").scale(4, 2)
                .col("starts_at", MOMENT, "С")
                .col("ends_at", MOMENT, "По (исключая)")
                .pk("id").orderBy("id"));
        s.add(Table.of("incidents", GROUP, "Инциденты регионов: обрыв, атака, деградация; в окне инцидента матчей в регионе "
                        + "нет, идущие прерваны")
                .title("Инциденты").rows("≈ 25")
                .col("id", INT, "Инцидент — по началу")
                .col("region_id", INT, "Регион").ref("regions")
                .col("kind", TEXT, "Вид: outage — обрыв, ddos — атака, degraded — деградация (без обрыва сессий)")
                .values("outage", "ddos", "degraded")
                .col("starts_at", MOMENT, "С")
                .col("ends_at", MOMENT, "По (исключая)")
                .col("compensation_silver", INT, "Компенсация серебром каждому, у кого была сессия в регионе в окне "
                        + "инцидента; NULL — без компенсации").nullable()
                .pk("id").orderBy("id"));
    }

    /** Каталог магазина: предметы, предложения, цены, ротация витрины (группа «Экономика»). */
    public static void defineCatalog(Schema s) {
        s.add(Table.of("items", ECONOMY, "Предметы: облики героев, эмоции, знамёна, рамки; цена в рунах или серебре; награды "
                        + "«Саги» не продаются")
                .title("Предметы").rows("≈ 3,5 тыс.")
                .col("id", INT, "Предмет")
                .col("kind", TEXT, "Вид: skin — облик героя, emote — эмоция, banner — знамя, frame — рамка")
                .values("skin", "emote", "banner", "frame")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название по-английски")
                .col("hero_id", INT, "Герой облика; NULL — для всех героев").nullable().ref("heroes")
                .col("rarity", TEXT, "Редкость").values("common", "rare", "epic", "legendary")
                .col("price_runes", INT, "Цена в рунах; NULL — не за руны").nullable()
                .col("price_silver", INT, "Цена в серебре; NULL — не за серебро (оба NULL — не продаётся)").nullable()
                .col("season_id", INT, "Сезон «Саги», чья это награда; NULL — не награда «Саги»").nullable().ref("seasons")
                .col("released_on", DATE, "Появился")
                .pk("id").orderBy("id"));
        s.add(Table.of("offers", ECONOMY, "Предложения: пакеты рун (за деньги), «Сага» сезона (за руны), наборы (за деньги: "
                        + "руны и предмет)")
                .title("Предложения").rows("≈ 100")
                .col("id", INT, "Предложение")
                .col("kind", TEXT, "Вид: runes — пакет рун, saga — «Сага» сезона, bundle — набор").values("runes", "saga", "bundle")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название по-английски")
                .col("runes", INT, "Рун в пакете (без бонуса); у «Саги» — 0")
                .col("bonus_runes", INT, "Бонус рунами сверх пакета")
                .col("first_time_only", BOOL, "Только для первой покупки игрока")
                .col("item_id", INT, "Предмет набора; NULL — без предмета").nullable().ref("items")
                .col("price_runes", INT, "Цена в рунах («Сага» — 950); NULL — за деньги (цены — offer_prices)").nullable()
                .col("season_id", INT, "Сезон «Саги»; NULL — не «Сага»").nullable().ref("seasons")
                .col("starts_at", MOMENT, "Продаётся с")
                .col("ends_at", MOMENT, "Продаётся по (исключая); NULL — без срока").nullable()
                .pk("id").orderBy("id"));
        s.add(Table.of("offer_prices", ECONOMY, "Цены предложений за деньги — в валюте страны игрока своими ступенями (не по "
                        + "курсу), с даты; у KZT, UZS и AMD — целые")
                .title("Цены предложений").rows("≈ 1,3 тыс.")
                .col("offer_id", INT, "Предложение").ref("offers")
                .col("currency", TEXT, "Валюта — ISO 4217").values(CURRENCIES)
                .col("valid_from", DATE, "Действует с (по UTC)")
                .col("price", MONEY, "Цена")
                .pk("offer_id", "currency", "valid_from").orderBy("offer_id", "currency", "valid_from"));
        s.add(Table.of("shop_rotations", ECONOMY, "Витрина дня: слоты, предмет, цена и скидка; смена — в 00:00 UTC; на 7 "
                        + "дней после «сейчас» — назначенная")
                .title("Витрина").rows("≈ 7,7 тыс.")
                .col("day", DATE, "День (UTC)")
                .col("slot", SMALLINT, "Слот витрины, 1–11")
                .col("item_id", INT, "Предмет").ref("items")
                .col("price_runes", INT, "Цена в рунах со скидкой; NULL — за серебро").nullable()
                .col("price_silver", INT, "Цена в серебре со скидкой; NULL — за руны").nullable()
                .col("discount_pct", SMALLINT, "Скидка, %")
                .pk("day", "slot").orderBy("day", "slot"));
    }
}
