package io.hammerhall.data.spt.raw;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.JSON;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Сырые нагрузки (модуль {@code raw}, {@code spt-gen 0.2.0}): тела сообщений ленты поставщиков как пришли — JSON двух
 * форм. Таблица дописывается в конец схемы: прежние таблицы и их порядок не меняются.
 */
public final class RawTables {
    public static final String G_RAW = "raw";
    public static final List<String> TABLES = List.of("feed_payloads");

    private RawTables() {
    }

    public static void define(Schema s) {
        s.group(G_RAW, "Сырые нагрузки: тела сообщений ленты поставщиков");
        s.add(Table.of("feed_payloads", G_RAW, "Тела сообщений ленты как пришли (JSON) — 1 : 1 с feed_messages: у «руны» — "
                        + "плоский объект camelCase (минута и добавленное время), у «скальда» — вложенный event, период и "
                        + "часы матча «ММ:СС»; поля тела совпадают с полями строки ленты")
                .title("Тела ленты").rows("≈ 0,36 млн")
                .col("feed_message_id", BIGINT, "Сообщение ленты (feed_messages.id)").ref("feed_messages")
                .col("provider", TEXT, "Поставщик (feed_messages.provider): форма тела").values("runa", "skald")
                .col("match_id", INT, "Матч (feed_messages.match_id)").ref("matches")
                .col("body", JSON, "Тело сообщения (JSON): runa — eventId, matchId, action, type, minute, addedTime, "
                        + "teamId, playerId, sentAt; skald — feed, msg_type, fixture_id, event {id, category, period, clock, "
                        + "team, player}, sent_ts")
                .pk("feed_message_id").index("match_id"));
    }
}
