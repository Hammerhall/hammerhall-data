package io.hammerhall.data.spt.tv;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Таблицы модуля {@code tv}: эфиры матчей на «Свартальвхейме» и просмотры. */
public final class TvTables {
    public static final String GROUP = "tv";
    public static final List<String> TABLES = List.of("broadcasts", "broadcast_views");
    static final String MOV = "mov-data-v1";

    private TvTables() {
    }

    public static void define(Schema s) {
        s.group(GROUP, "Трансляции: эфиры на «Свартальвхейме» и просмотры");
        s.add(Table.of("broadcasts", GROUP, "Эфиры матчей: «Асгард» целиком, «матч тура» «Мидгарда», кубок с 1/8, "
                        + "Суперкубок и стыки; входят в подписку, реклама — у всех тарифов")
                .title("Эфиры").rows("≈ 750")
                .col("id", INT, "Эфир")
                .col("match_id", INT, "Матч").ref("matches")
                .col("starts_at", MOMENT, "Начало эфира (студия до матча)")
                .col("ends_at", MOMENT, "Конец эфира")
                .col("replay_until", MOMENT, "Повтор доступен до")
                .pk("id").unique("match_id"));
        s.add(Table.of("broadcast_views", GROUP, "Просмотры эфиров пользователями «Свартальвхейма»: пользователь и "
                        + "устройство (mov-data-v1, мягкие ссылки), начало, конец, прямой эфир или повтор, качество, "
                        + "рекламных пауз")
                .title("Просмотры эфиров").rows("≈ 1,8 млн")
                .col("id", BIGINT, "Просмотр — по началу")
                .col("broadcast_id", INT, "Эфир").ref("broadcasts")
                .col("user_id", INT, "Пользователь — users.id набора «Кино» (mov-data-v1)").source(MOV)
                .col("device_id", INT, "Устройство — devices.id набора «Кино» (mov-data-v1)").source(MOV)
                .col("started_at", MOMENT, "Начало")
                .col("ended_at", MOMENT, "Конец")
                .col("mode", TEXT, "live — прямой эфир, replay — повтор").values("live", "replay")
                .col("quality", TEXT, "Качество: не выше тарифа подписки").values("SD", "HD", "FHD", "UHD")
                .col("ad_breaks", SMALLINT, "Рекламных пауз показано")
                .pk("id").index("broadcast_id").index("user_id"));
    }
}
