package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблицы модуля {@code play}: игра (сессии, группы, заявки, матчи, участия, сезонный рейтинг), экономика (покупки,
 * журнал кошелька, инвентарь, «Сага») и честная игра (жалобы, сигналы, санкции) — всё, что рождается сутки за сутками
 * в одном прогоне по времени.
 */
public final class PlayTables {
    public static final String GROUP = "play";
    public static final String ECONOMY = "economy";
    public static final String FAIR = "fair";
    static final String WLD = "wld-data-v1";

    /** Ранги снизу вверх: шесть слоёв общества по 4 деления (4 — нижнее) и вершина. */
    public static final List<String> RANKS = ranks();

    private static List<String> ranks() {
        List<String> out = new java.util.ArrayList<>();
        for (String tier : new String[]{"thrall", "karl", "huskarl", "hirdman", "jarl", "konung"}) {
            for (int d = 4; d >= 1; d--) out.add(tier + "_" + d);
        }
        out.add("einherjar");
        return List.copyOf(out);
    }

    private PlayTables() {
    }

    public static void define(Schema s) {
        String[] ranks = RANKS.toArray(new String[0]);
        s.add(Table.of("sessions", GROUP, "Сессии: вход и выход игрока, платформа, регион входа, город входа, версия клиента; "
                        + "сессии игрока не пересекаются")
                .title("Сессии").rows("≈ 38 млн")
                .col("id", BIGINT, "Сессия — по входу")
                .col("player_id", INT, "Игрок").ref("players")
                .col("platform", TEXT, "Платформа").values("pc", "console", "mobile", "tv")
                .col("region_id", INT, "Регион входа — в нём заявки и матчи сессии").ref("regions")
                .col("city_id", BIGINT, "Город входа — итог определения по адресу, cities.id набора wld-data-v1 (мягкая "
                        + "ссылка); NULL — не определён").nullable().source(WLD)
                .col("patch_id", INT, "Версия клиента — патч, действовавший при входе").ref("patches")
                .col("login_at", MOMENT, "Вход")
                .col("logout_at", MOMENT, "Выход; NULL — в игре на срез").nullable()
                .col("end_reason", TEXT, "Причина конца: logout — вышел, timeout — простой, disconnect — обрыв (и обрыв "
                        + "региона), maintenance — окно работ, ban — блокировка; NULL — в игре на срез").nullable()
                .values("logout", "timeout", "disconnect", "maintenance", "ban")
                .pk("id").index("player_id").orderBy("id"));
        s.add(Table.of("party_members", GROUP, "Группы: игроки, вставшие в подбор вместе (друзья), с — по")
                .title("Группы").rows("≈ 9 млн")
                .col("party_id", BIGINT, "Группа — по созданию")
                .col("player_id", INT, "Игрок").ref("players")
                .col("joined_at", MOMENT, "Вошёл в группу")
                .col("left_at", MOMENT, "Вышел; NULL — в группе на срез").nullable()
                .pk("party_id", "player_id").orderBy("party_id", "player_id"));
        s.add(Table.of("tickets", GROUP, "Заявки подбора: лидер (и группа), режим, рейтинг заявки, ожидание, шаг ослабления "
                        + "окна, регион и пинг, матч. Окно: шаг 0 — рейтинг ±100, пинг ≤ 60 мс; через 15 с — ±200, ≤ 100 мс; "
                        + "через 30 с — ±350, ≤ 150 мс; через 60 с — любой; рейтинг — от рейтинга самой старой заявки матча")
                .title("Заявки").rows("≈ 48 млн")
                .col("id", BIGINT, "Заявка — по постановке в очередь")
                .col("leader_id", INT, "Лидер группы или игрок-одиночка").ref("players")
                .col("party_id", BIGINT, "Группа; NULL — один").nullable()
                .col("mode", TEXT, "Режим").values("ranked", "casual", "duel", "event")
                .col("rating", DECIMAL, "Рейтинг заявки — среднее рейтинга группы в режиме (casual и event — по рейтингу "
                        + "ranked)").scale(7, 2)
                .col("queued_at", MOMENT, "В очереди с")
                .col("resolved_at", MOMENT, "Найден матч или заявка снята; ожидание = resolved_at − queued_at")
                .col("outcome", TEXT, "Итог: matched — найден, cancelled — отменена игроком (или окном работ, инцидентом), "
                        + "timeout — 10 минут без матча").values("matched", "cancelled", "timeout")
                .col("relax_step", SMALLINT, "Шаг ослабления окна на момент итога: 0 — до 15 с, 1 — до 30 с, 2 — до 60 с, 3 — дольше")
                .col("region_id", INT, "Регион очереди (регион сессии)").ref("regions")
                .col("ping_ms", SMALLINT, "Пинг заявки до региона — наибольший в группе, мс")
                .col("match_id", BIGINT, "Матч; NULL — не найден (у matched — сбой запуска матча)").nullable().ref("matches")
                .link(List.of("party_id"), "party_members")
                .pk("id").index("match_id").orderBy("id"));
        s.add(Table.of("matches", GROUP, "Матчи: режим, карта, сервер, патч, сезон, начало и конец по часам сервера, итог и "
                        + "счёт; 5 × 5 — до 7 раундов (6:6 — ничья), поединок — до 2 раундов из 3")
                .title("Матчи").rows("≈ 8 млн")
                .col("id", BIGINT, "Матч — по моменту, когда найден")
                .col("mode", TEXT, "Режим: ranked, casual, event — 5 × 5 по подбору, duel — 1 × 1, custom — своя комната "
                        + "(команды по 1–5, без подбора и рейтинга)").values("ranked", "casual", "duel", "event", "custom")
                .col("map_id", INT, "Карта").ref("maps")
                .col("server_id", INT, "Сервер").ref("servers")
                .col("patch_id", INT, "Патч").ref("patches")
                .col("season_id", INT, "Сезон").ref("seasons")
                .col("started_at", MOMENT, "Начало — по часам сервера")
                .col("ended_at", MOMENT, "Конец — по часам сервера (у прерванного — начало инцидента)")
                .col("result", TEXT, "Итог: победа команды 1 или 2, ничья, прерван инцидентом").values("team1", "team2", "draw", "aborted")
                .col("score1", SMALLINT, "Раундов у команды 1")
                .col("score2", SMALLINT, "Раундов у команды 2")
                .pk("id").orderBy("id"));
        s.add(Table.of("participants", GROUP, "Участия в матчах: игрок (или бот), герой, статистика, награды, рейтинг Glicko-2 "
                        + "до и после (ranked и duel)")
                .title("Участия").rows("≈ 66 млн")
                .col("match_id", BIGINT, "Матч").ref("matches")
                .col("team", SMALLINT, "Команда: 1 или 2")
                .col("slot", SMALLINT, "Место в команде: 1–5")
                .col("player_id", INT, "Игрок; NULL — бот-заполнитель").nullable().ref("players")
                .col("ticket_id", BIGINT, "Заявка; NULL — бот или своя комната (custom)").nullable().ref("tickets")
                .col("hero_id", INT, "Герой").ref("heroes")
                .col("kills", SMALLINT, "Убийства")
                .col("deaths", SMALLINT, "Смерти")
                .col("assists", SMALLINT, "Помощь")
                .col("damage", INT, "Урон")
                .col("healing", INT, "Лечение")
                .col("accuracy", SMALLINT, "Точность — попаданий на 1000 выстрелов, ‰")
                .col("headshots", SMALLINT, "Попаданий в голову на 1000 попаданий, ‰")
                .col("left_minute", SMALLINT, "Ушёл из матча на минуте; NULL — доиграл").nullable()
                .col("result", TEXT, "Итог для команды участника").values("win", "loss", "draw", "aborted")
                .col("silver", INT, "Серебро за задания дня, выполненные этим матчем (первый матч дня, первая победа дня; "
                        + "в «Йоль» — вдвое); строка журнала — reason quest")
                .col("xp", INT, "Опыт «Саги» за матч")
                .col("rating_before", DECIMAL, "Рейтинг до матча (после роста RD за простой и сброса сезона); NULL — без "
                        + "рейтинга (casual, event, custom, бот, прерванный матч)").nullable().scale(7, 2)
                .col("rating_after", DECIMAL, "Рейтинг после; NULL — без рейтинга").nullable().scale(7, 2)
                .col("rd_before", DECIMAL, "Отклонение RD до матча; NULL — без рейтинга").nullable().scale(6, 2)
                .col("rd_after", DECIMAL, "Отклонение RD после; NULL — без рейтинга").nullable().scale(6, 2)
                .col("volatility", DECIMAL, "Волатильность после; NULL — без рейтинга").nullable().scale(8, 6)
                .col("ping_ms", SMALLINT, "Пинг игрока до региона, мс; NULL — бот").nullable()
                .pk("match_id", "team", "slot").index("player_id").orderBy("match_id", "team", "slot"));
        s.add(Table.of("season_ratings", GROUP, "Итоги сезона по режимам с рейтингом: калибровка (5 матчей), рейтинг и ранг "
                        + "на конец сезона (у идущего — на срез), пик; ранг — деление по 50 очков от 1000, «Эйнхерий» — 500 "
                        + "лучших «Конунгов» региона")
                .title("Сезонный рейтинг").rows("≈ 1,2 млн")
                .col("season_id", INT, "Сезон").ref("seasons")
                .col("player_id", INT, "Игрок").ref("players")
                .col("mode", TEXT, "Режим").values("ranked", "duel")
                .col("placement", SMALLINT, "Сыграно калибровочных матчей (0–5; ранг — после пятого)")
                .col("matches", INT, "Матчей с рейтингом в сезоне")
                .col("rating", DECIMAL, "Рейтинг на конец сезона (у идущего — на срез)").scale(7, 2)
                .col("rank", TEXT, "Ранг на конец; NULL — не откалиброван или сброшен").nullable().values(ranks)
                .col("peak_rank", TEXT, "Наивысший ранг сезона (без «Эйнхерия» — он только на конец); NULL — не откалиброван")
                .nullable().values(ranks)
                .col("outcome", TEXT, "Итог: active — играл, decayed — 28+ дней без игр к концу сезона, ранг ниже на два "
                        + "деления, reset_banned — заблокирован навсегда, ранг снят").values("active", "decayed", "reset_banned")
                .pk("season_id", "player_id", "mode").orderBy("season_id", "player_id", "mode"));
    }

    public static void defineEconomy(Schema s) {
        s.add(Table.of("purchases", ECONOMY, "Покупки за деньги: в веб-магазине игры (карта, СБП, электронный кошелёк) и на "
                        + "платформах (консоль, телефон — чек платформы); номер VG-…, ключ идемпотентности, статус")
                .title("Покупки").rows("≈ 0,5 млн")
                .col("id", BIGINT, "Покупка — по созданию")
                .col("number", TEXT, "Номер покупки: VG- и 10 цифр")
                .col("player_id", INT, "Игрок").ref("players")
                .col("offer_id", INT, "Предложение").ref("offers")
                .col("channel", TEXT, "Канал: web — веб-магазин игры, platform — магазин платформы").values("web", "platform")
                .col("country_code", TEXT, "Страна игрока — ISO 3166-1 alpha-3")
                .col("currency", TEXT, "Валюта — ISO 4217").values(io.hammerhall.data.gam.world.WorldTables.CURRENCIES)
                .col("amount", MONEY, "Сумма в валюте")
                .col("method", TEXT, "Способ: card — карта, sbp — СБП (только рубли), wallet — электронный кошелёк, platform "
                        + "— магазин платформы").values("card", "sbp", "wallet", "platform")
                .col("idempotency_key", TEXT, "Ключ идемпотентности — 32 шестнадцатеричных знака")
                .col("platform_receipt", TEXT, "Чек платформы; NULL — веб-магазин").nullable()
                .col("status", TEXT, "Статус: succeeded — оплачена, failed — отказ, refunded — возвращена, chargeback — "
                        + "оспорена плательщиком").values("succeeded", "failed", "refunded", "chargeback")
                .col("created_at", MOMENT, "Создана")
                .col("completed_at", MOMENT, "Завершена (оплачена или отказ)")
                .col("refunded_at", MOMENT, "Возврат или оспаривание; NULL — нет").nullable()
                .pk("id").unique("number").index("idempotency_key").orderBy("id"));
        s.add(Table.of("ledger", ECONOMY, "Журнал кошелька: каждое изменение серебра и рун — строка с причиной, ссылкой и "
                        + "остатком после; остаток = прежний остаток валюты игрока + сумма")
                .title("Журнал кошелька").rows("≈ 33 млн")
                .col("id", BIGINT, "Строка — по моменту")
                .col("player_id", INT, "Игрок").ref("players")
                .col("currency", TEXT, "Валюта: silver — серебро, runes — руны").values("silver", "runes")
                .col("amount", BIGINT, "Сумма со знаком")
                .col("reason", TEXT, "Причина: purchase — покупка рун, shop — витрина, saga — «Сага» (покупка или награда "
                        + "дорожки), quest — задания дня, perk — набор месяца подписчику, refund — возврат покупки, "
                        + "chargeback — оспаривание, compensation — компенсация инцидента, nickname — смена ника, gift — подарок")
                .values("purchase", "shop", "saga", "quest", "perk", "refund", "chargeback", "compensation", "nickname", "gift")
                .col("ref_id", BIGINT, "Ссылка по причине: purchase, refund, chargeback — purchases.id; shop — items.id; saga — "
                        + "seasons.id; quest — matches.id; perk — perk_claims.id; compensation — incidents.id; nickname — "
                        + "nickname_changes.id; gift — игрок по другую сторону подарка")
                .col("at", MOMENT, "Момент")
                .col("balance_after", BIGINT, "Остаток валюты после")
                .pk("id").index("player_id").orderBy("id"));
        s.add(Table.of("inventory", ECONOMY, "Инвентарь: предмет у игрока, откуда (покупка — со строкой журнала, прочее — "
                        + "даром), отзыв")
                .title("Инвентарь").rows("≈ 15 млн")
                .col("id", BIGINT, "Строка — по моменту получения")
                .col("player_id", INT, "Игрок").ref("players")
                .col("item_id", INT, "Предмет").ref("items")
                .col("acquired_at", MOMENT, "Получен")
                .col("source", TEXT, "Источник: shop — витрина, bundle — набор за деньги, saga — дорожка «Саги», perk — набор "
                        + "месяца подписчику, starter — стартовый, event — награда события")
                .values("shop", "bundle", "saga", "perk", "starter", "event")
                .col("ledger_id", BIGINT, "Строка журнала покупки; NULL — даром").nullable().ref("ledger")
                .col("revoked_at", MOMENT, "Отозван (набор оспорен плательщиком); NULL — у игрока").nullable()
                .pk("id").index("player_id").orderBy("id"));
        s.add(Table.of("saga_progress", ECONOMY, "«Сага» — пропуск сезона: 60 уровней по 1 000 опыта, бесплатная и платная "
                        + "дорожки; уровень и опыт на конец сезона (у идущего — на срез)")
                .title("«Сага»").rows("≈ 2,4 млн")
                .col("season_id", INT, "Сезон").ref("seasons")
                .col("player_id", INT, "Игрок").ref("players")
                .col("paid", TEXT, "Платная дорожка: bought — куплена за 950 рун, perk — даром подписчику; NULL — только "
                        + "бесплатная").nullable().values("bought", "perk")
                .col("level", SMALLINT, "Уровень, 0–60")
                .col("xp", INT, "Опыт за сезон")
                .pk("season_id", "player_id").orderBy("season_id", "player_id"));
    }

    public static void defineFair(Schema s) {
        s.add(Table.of("reports", FAIR, "Жалобы игроков друг на друга после матча: только причина, текстов нет")
                .title("Жалобы").rows("≈ 3 млн")
                .col("id", BIGINT, "Жалоба — по моменту конца матча")
                .col("reporter_id", INT, "Кто жалуется").ref("players")
                .col("target_id", INT, "На кого").ref("players")
                .col("match_id", BIGINT, "Матч").ref("matches")
                .col("reason", TEXT, "Причина").values("cheating", "toxicity", "afk", "griefing", "smurf")
                .col("reported_at", MOMENT, "Когда")
                .pk("id").index("target_id").orderBy("id"));
        s.add(Table.of("detections", FAIR, "Сигналы античита: игрок, матч, сигнал, сила 0–1000")
                .title("Сигналы античита").rows("≈ 0,45 млн")
                .col("id", BIGINT, "Сигнал — по моменту")
                .col("player_id", INT, "Игрок").ref("players")
                .col("match_id", BIGINT, "Матч; NULL — сигнал по входу (impossible_travel)").nullable().ref("matches")
                .col("signal", TEXT, "Сигнал: aim_snap — рывок прицела, speed — скорость, impossible_stat — невозможная "
                        + "статистика, macro — макрос, bot_pattern — поведение бота, impossible_travel — невозможное путешествие")
                .values("aim_snap", "speed", "impossible_stat", "macro", "bot_pattern", "impossible_travel")
                .col("strength", SMALLINT, "Сила сигнала, 0–1000")
                .col("detected_at", MOMENT, "Когда")
                .pk("id").index("player_id").orderBy("id"));
        s.add(Table.of("sanctions", FAIR, "Санкции: предупреждения, немота в чате, запрет рейтинговых, блокировки (волной или "
                        + "точечно), блокировка платежей; обжалование и снятие")
                .title("Санкции").rows("≈ 0,15 млн")
                .col("id", BIGINT, "Санкция — по выдаче")
                .col("player_id", INT, "Игрок").ref("players")
                .col("kind", TEXT, "Вид").values("warning", "chat_mute", "ranked_ban", "temp_ban", "perm_ban", "payment_lock")
                .col("reason", TEXT, "Причина").values("cheating", "toxicity", "afk", "smurf", "botting", "fraud", "chargeback")
                .col("wave", SMALLINT, "Волна банов (номер); NULL — точечно").nullable()
                .col("issued_at", MOMENT, "Выдана")
                .col("until", MOMENT, "До (исключая); NULL — бессрочно (perm_ban, payment_lock) или без срока (warning)").nullable()
                .col("appealed_at", MOMENT, "Обжалована; NULL — нет").nullable()
                .col("revoked_at", MOMENT, "Снята по обжалованию; NULL — нет").nullable()
                .pk("id").index("player_id").orderBy("id"));
    }
}
