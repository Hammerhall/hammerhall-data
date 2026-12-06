package io.hammerhall.data.gam.people;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблицы группы «Игроки». Модуль {@code people} пишет учётные записи, смены ников, привязки, друзей и кланы;
 * устройства ({@code platforms}) и награды подписчиков ({@code perk_claims}) зависят от входов в игру — их пишет модуль
 * {@code play}.
 */
public final class PeopleTables {
    public static final String GROUP = "players";
    static final String WLD = "wld-data-v1";
    static final String MOV = "mov-data-v1";

    private PeopleTables() {
    }

    public static void define(Schema s) {
        s.add(Table.of("players", GROUP, "Учётные записи игроков: только ник (имён, почт, телефонов и адресов нет), страна и "
                        + "город «Мира», язык, год рождения, канал прихода")
                .title("Игроки").rows("≈ 1,8 млн")
                .col("id", INT, "Игрок — по созданию учётной записи")
                .col("nickname", TEXT, "Ник на срез выпуска — уникален без учёта регистра")
                .col("country_code", TEXT, "Страна — ISO 3166-1 alpha-3, как countries.code набора wld-data-v1").source(WLD)
                .col("city_id", BIGINT, "Город — cities.id набора wld-data-v1 (мягкая ссылка); NULL — город не определён")
                .nullable().source(WLD)
                .col("language", TEXT, "Язык клиента — ISO 639-1")
                .col("birth_year", SMALLINT, "Год рождения (игре 12+)")
                .col("created_at", MOMENT, "Создана — первый вход")
                .col("channel", TEXT, "Канал прихода: organic, ads — реклама, referral — пригласил игрок, svartalfheim — "
                        + "привязка подписки «Свартальвхейма»").values("organic", "ads", "referral", "svartalfheim")
                .col("inviter_id", INT, "Пригласивший игрок; NULL — пришёл не по приглашению").nullable().ref("players")
                .col("deleted_at", MOMENT, "Учётная запись удалена; NULL — не удалена").nullable()
                .pk("id").unique("nickname").orderBy("id"));
        s.add(Table.of("nickname_changes", GROUP, "Смены ника: первая — даром, дальше — 300 рун (строка журнала "
                        + "ledger с причиной nickname), не чаще раза в 30 дней")
                .title("Смены ников").rows("≈ 0,22 млн")
                .col("id", INT, "Смена — по моменту")
                .col("player_id", INT, "Игрок").ref("players")
                .col("old_nickname", TEXT, "Было")
                .col("new_nickname", TEXT, "Стало")
                .col("changed_at", MOMENT, "Когда")
                .col("paid", BOOL, "Платная (300 рун)")
                .pk("id").orderBy("id"));
        s.add(Table.of("platforms", GROUP, "Устройства игроков: платформа, отпечаток устройства (хеш), первый и последний "
                        + "вход с него; tv — телевизор с телефоном-контроллером, только у владельцев приставки "
                        + "«Свартальвхейм Бокс»")
                .title("Устройства").rows("≈ 2,4 млн")
                .col("id", INT, "Устройство — по игроку и первому входу")
                .col("player_id", INT, "Игрок").ref("players")
                .col("platform", TEXT, "Платформа").values("pc", "console", "mobile", "tv")
                .col("fingerprint", TEXT, "Отпечаток устройства — хеш, 16 шестнадцатеричных знаков")
                .col("first_seen_at", MOMENT, "Первый вход с устройства")
                .col("last_seen_at", MOMENT, "Последний вход с устройства (до среза)")
                .pk("id").index("fingerprint").orderBy("id"));
        s.add(Table.of("account_links", GROUP, "Привязки учётной записи к пользователю онлайн-кинотеатра «Свартальвхейм» "
                        + "(mov-data-v1): тот же человек — город и год рождения пользователя; удаление в кинотеатре — отвязка")
                .title("Привязки подписки").rows("≈ 31 тыс.")
                .col("id", INT, "Привязка — по моменту")
                .col("player_id", INT, "Игрок").ref("players")
                .col("movie_user_id", INT, "Пользователь — users.id набора mov-data-v1; мягкая ссылка").source(MOV)
                .col("linked_at", MOMENT, "Привязан (после регистрации в кинотеатре и до её удаления)")
                .col("unlinked_at", MOMENT, "Отвязан; NULL — привязан на срез").nullable()
                .pk("id").unique("player_id").unique("movie_user_id").orderBy("id"));
        s.add(Table.of("perk_claims", GROUP, "Награды подписчику за привязку: платная «Сага» сезона и набор месяца — только "
                        + "пока подписка в кинотеатре действует (момент — внутри [started_at, ends_at) подписки)")
                .title("Награды подписчикам").rows("≈ 0,2 млн")
                .col("id", INT, "Запрос награды — по моменту")
                .col("player_id", INT, "Игрок").ref("players")
                .col("kind", TEXT, "Награда: saga — платная «Сага» сезона, monthly — набор месяца").values("saga", "monthly")
                .col("claimed_at", MOMENT, "Момент запроса (вход в игру)")
                .col("result", TEXT, "Итог: ok — выдана, no_subscription — подписки на этот момент нет, already_claimed — "
                        + "уже получена в этом сезоне или месяце").values("ok", "no_subscription", "already_claimed")
                .col("movie_subscription_id", INT, "Подписка, внутри которой момент — subscriptions.id набора mov-data-v1 "
                        + "(мягкая ссылка); NULL — отказ").nullable().source(MOV)
                .pk("id").orderBy("id"));
        s.add(Table.of("friendships", GROUP, "Друзья: пара игроков (меньший id — первым), с — по; чаще из одного города и клана")
                .title("Друзья").rows("≈ 3,8 млн")
                .col("player_id", INT, "Игрок (меньший id пары)").ref("players")
                .col("friend_id", INT, "Друг (больший id пары)").ref("players")
                .col("since", MOMENT, "Дружат с")
                .col("until", MOMENT, "Дружат по; NULL — дружат на срез").nullable()
                .pk("player_id", "friend_id").orderBy("player_id", "friend_id"));
        s.add(Table.of("clans", GROUP, "Кланы: тег, глава, основан, распущен; размер — степенной закон, не больше 50")
                .title("Кланы").rows("≈ 38 тыс.")
                .col("id", INT, "Клан — по основанию")
                .col("tag", TEXT, "Тег — 3–5 латинских букв и цифр")
                .col("leader_id", INT, "Глава (основатель)").ref("players")
                .col("founded_at", MOMENT, "Основан")
                .col("disbanded_at", MOMENT, "Распущен; NULL — существует на срез").nullable()
                .pk("id").unique("tag").orderBy("id"));
        s.add(Table.of("clan_members", GROUP, "Члены кланов: роль, с — по")
                .title("Члены кланов").rows("≈ 0,45 млн")
                .col("clan_id", INT, "Клан").ref("clans")
                .col("player_id", INT, "Игрок").ref("players")
                .col("role", TEXT, "Роль").values("leader", "officer", "member")
                .col("joined_at", MOMENT, "Вступил")
                .col("left_at", MOMENT, "Вышел; NULL — в клане на срез").nullable()
                .pk("clan_id", "player_id").orderBy("clan_id", "player_id"));
    }
}
