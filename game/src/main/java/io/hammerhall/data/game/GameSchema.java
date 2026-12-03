package io.hammerhall.data.game;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class GameSchema {
    private GameSchema() {
    }

    static Schema build() {
        Schema schema = new Schema(GameDataset.CODE, GameDataset.VERSION)
                .group("arena", "Игры и участники")
                .group("simulation", "Тики, команды и репликация");
        return schema
                .add(Table.of("games", "arena", "Две учебные арены").title("Игры")
                        .col("id", INT, "Код игры").col("title", TEXT, "Название арены").pk("id").unique("title"))
                .add(Table.of("players", "arena", "Игроки с действующей подпиской").title("Игроки")
                        .col("id", INT, "Код игрока")
                        .col("movie_user_id", BIGINT, "Идентификатор пользователя Movie")
                        .col("movie_subscription_id", BIGINT, "Идентификатор подписки Movie")
                        .col("access_from", MOMENT, "Начало доступа")
                        .col("access_until", MOMENT, "Конец доступа, исключительно")
                        .pk("id").unique("movie_user_id").unique("movie_subscription_id")
                        .check("access", "access_from < access_until"))
                .add(Table.of("matches", "arena", "Матчи на логических шардах").title("Матчи")
                        .col("id", INT, "Код матча")
                        .col("game_id", INT, "Арена").ref("games")
                        .col("shard_no", INT, "Номер шарда")
                        .col("started_at", MOMENT, "Начальное время матча")
                        .col("tick_ms", INT, "Длительность тика в миллисекундах")
                        .col("tick_count", INT, "Количество тиков")
                        .pk("id").index("started_at")
                        .check("clock", "tick_ms > 0 AND tick_count > 0"))
                .add(Table.of("participants", "arena", "Игроки и начальные позиции на арене").title("Участники")
                        .col("match_id", INT, "Матч").ref("matches")
                        .col("seat", INT, "Место в матче")
                        .col("player_id", INT, "Игрок").ref("players")
                        .col("spawn_x", INT, "Начальная координата X")
                        .col("spawn_y", INT, "Начальная координата Y")
                        .pk("match_id", "seat").unique("match_id", "player_id")
                        .check("position", "spawn_x BETWEEN 0 AND 31 AND spawn_y BETWEEN 0 AND 31"))
                .add(Table.of("ticks", "simulation", "Авторитетное состояние после обработки тика").title("Тики")
                        .col("match_id", INT, "Матч").ref("matches")
                        .col("tick_no", INT, "Номер серверного тика с нуля")
                        .col("elapsed_ms", INT, "Смещение от начала матча, мс")
                        .col("state_code", BIGINT, "Четыре идущие подряд 10-битные позиции в порядке мест")
                        .pk("match_id", "tick_no"))
                .add(Table.of("tick_positions", "simulation", "Авторитетные позиции игроков на каждом тике").title("Позиции")
                        .col("match_id", INT, "Матч")
                        .col("tick_no", INT, "Тик")
                        .col("seat", INT, "Участник")
                        .col("x", INT, "Координата X")
                        .col("y", INT, "Координата Y")
                        .pk("match_id", "tick_no", "seat")
                        .fk(List.of("match_id", "tick_no"), "ticks")
                        .fk(List.of("match_id", "seat"), "participants")
                        .check("grid", "x BETWEEN 0 AND 31 AND y BETWEEN 0 AND 31"))
                .add(Table.of("mailbox_messages", "simulation", "Очереди команд с задержкой и предельным возрастом").title("Команды")
                        .col("match_id", INT, "Матч")
                        .col("seat", INT, "Отправитель")
                        .col("seq", INT, "Номер команды отправителя")
                        .col("client_tick", INT, "Тик возникновения команды у клиента")
                        .col("arrival_ms", INT, "Время доставки с начала матча, мс")
                        .col("applied_tick", INT, "Тик применения, если команда принята").nullable()
                        .col("status", TEXT, "Состояние команды").values("applied", "expired")
                        .col("dx", INT, "Сдвиг по X")
                        .col("dy", INT, "Сдвиг по Y")
                        .pk("match_id", "seat", "seq")
                        .fk(List.of("match_id", "seat"), "participants")
                        .fk(List.of("match_id", "client_tick"), "ticks")
                        .fk(List.of("match_id", "applied_tick"), "ticks")
                        .check("movement", "abs(dx) + abs(dy) = 1")
                        .check("applied", "(status = 'applied') = (applied_tick IS NOT NULL)"))
                .add(Table.of("replication_frames", "simulation", "Снимки авторитетного мира и доставка клиентам").title("Репликация")
                        .col("match_id", INT, "Матч")
                        .col("tick_no", INT, "Тик отправки")
                        .col("seat", INT, "Получатель")
                        .col("received_ms", INT, "Время получения от начала матча, мс").nullable()
                        .col("status", TEXT, "Доставка").values("received", "lost")
                        .col("state_code", BIGINT, "Упакованное состояние мира на тике отправки")
                        .pk("match_id", "tick_no", "seat")
                        .fk(List.of("match_id", "tick_no"), "ticks")
                        .fk(List.of("match_id", "seat"), "participants")
                        .check("delivery", "(status = 'received') = (received_ms IS NOT NULL)"));
    }
}
