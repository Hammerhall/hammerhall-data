package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Таблицы модуля {@code chat}: чат матчей и кланов (группа «Чат»). */
public final class ChatSchema {
    public static final String GROUP = "chat";
    public static final List<String> TABLES = List.of("chat_messages", "clan_messages");

    private ChatSchema() {
    }

    public static void addTo(Schema s) {
        s.group(GROUP, "Чат: матчи и кланы — реплики, быстрый чат, фильтр и немота");
        s.add(Table.of("chat_messages", GROUP, "Чат матчей: реплики людей матча (боты не пишут) с начала до конца матча, у "
                        + "ушедшего — до ухода; набранный текст (team — своей команде, all — всем) и быстрый чат (фразы колеса и "
                        + "насмешки); фильтр по оценке классификатора, немота (chat_mute) глушит набранное, но не быстрый чат")
                .title("Чат матчей").rows("≈ 72 млн")
                .col("match_id", BIGINT, "Матч").ref("matches")
                .col("seq", SMALLINT, "Номер строки в матче — по моменту, с 1")
                .col("player_id", INT, "Автор — игрок матча (не бот)").ref("players")
                .col("team", SMALLINT, "Команда автора: 1 или 2")
                .col("channel", TEXT, "Канал: team — набранное своей команде, all — набранное всем, quick_team и quick_all — "
                        + "фраза колеса быстрого чата или насмешка (своей команде, всем)").values(Evidence.CHANNELS)
                .col("at", MOMENT, "Момент — по часам сервера матча: started_at ≤ at < ended_at, у ушедшего — раньше "
                        + "started_at + left_minute минут")
                .col("ms", SMALLINT, "Миллисекунды момента, 0–999")
                .col("language", TEXT, "Язык клиента автора — ISO 639-1 (как players.language)")
                .col("text", TEXT, "Текст. Мягкая грубость — выдуманным словарём мира как есть; тяжёлое и спам — только "
                        + "метками [оскорбление], [мат], [угроза], [дискриминация], [ссылка], [телефон] (настоящих слов, ссылок и "
                        + "номеров нет); не на русском — только gg, wp, glhf, ?, ok")
                .col("filter", TEXT, "Фильтр: none — пропущено, masked — показано со звёздочками, blocked — не доставлено "
                        + "(оценка от 900, ссылка или телефон); быстрый чат и не русский текст не фильтруются").values(Evidence.FILTERS)
                .col("status", TEXT, "Доставка: delivered — показано (как есть или со звёздочками), filtered — не доставлено "
                        + "фильтром, blocked_muted — набрано под немотой автора (видит только модерация)").values(Evidence.STATUSES)
                .col("score", SMALLINT, "Оценка классификатора токсичности, 0–1000 (masked — от 600, blocked — от 900); NULL — "
                        + "текст не на русском (классификатор понимает только русский)").nullable()
                .pk("match_id", "seq").index("player_id").orderBy("match_id", "seq"));
        s.add(Table.of("clan_messages", GROUP, "Чат кланов: пишет член клана в момент сообщения, внутри своей сессии, клан не "
                        + "распущен; фильтр и немота — как в чате матчей")
                .title("Чат кланов").rows("≈ 5 млн")
                .col("id", BIGINT, "Сообщение — по моменту")
                .col("clan_id", INT, "Клан").ref("clans")
                .col("player_id", INT, "Автор — член клана").ref("players")
                .col("session_id", BIGINT, "Сессия автора, внутри которой сообщение").ref("sessions")
                .col("at", MOMENT, "Момент")
                .col("ms", SMALLINT, "Миллисекунды момента, 0–999")
                .col("language", TEXT, "Язык текста — ISO 639-1 (обычно язык клиента автора)")
                .col("text", TEXT, "Текст — как в чате матчей (метки вместо тяжёлого и спама)")
                .col("filter", TEXT, "Фильтр: none, masked, blocked — как в чате матчей").values(Evidence.FILTERS)
                .col("status", TEXT, "Доставка: delivered, filtered, blocked_muted — как в чате матчей").values(Evidence.STATUSES)
                .col("score", SMALLINT, "Оценка классификатора, 0–1000; NULL — текст не на русском").nullable()
                .pk("id").index("clan_id").index("player_id").orderBy("id"));
    }
}
