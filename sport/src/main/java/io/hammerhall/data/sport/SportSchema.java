package io.hammerhall.data.sport;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class SportSchema {
    private SportSchema() {
    }

    static Schema build() {
        Schema schema = new Schema(SportDataset.CODE, SportDataset.VERSION)
                .group("fixtures", "Соревнования и составы")
                .group("match", "События футбольного матча")
                .group("broadcast", "Трансляции и зрители");
        return schema
                .add(Table.of("competitions", "fixtures", "Соревнования футбольного сезона").title("Соревнования")
                        .col("id", INT, "Код соревнования")
                        .col("name", TEXT, "Название соревнования")
                        .col("season", INT, "Год сезона").pk("id"))
                .add(Table.of("teams", "fixtures", "Команды, участвующие в турнире").title("Команды")
                        .col("id", INT, "Код команды")
                        .col("competition_id", INT, "Соревнование").ref("competitions")
                        .col("name", TEXT, "Имя команды").pk("id").unique("name"))
                .add(Table.of("players", "fixtures", "Заявки команд с ролями и номерами игроков").title("Игроки")
                        .col("id", INT, "Код игрока")
                        .col("team_id", INT, "Команда игрока").ref("teams")
                        .col("shirt_no", INT, "Номер на футболке")
                        .col("role", TEXT, "Амплуа").values("gk", "def", "mid", "fwd")
                        .pk("id").unique("team_id", "shirt_no"))
                .add(Table.of("matches", "fixtures", "Календарь, хозяева, гости и итоговый счёт").title("Матчи")
                        .col("id", INT, "Код матча")
                        .col("competition_id", INT, "Соревнование").ref("competitions")
                        .col("round_no", INT, "Номер тура")
                        .col("home_team_id", INT, "Хозяева").ref("teams")
                        .col("away_team_id", INT, "Гости").ref("teams")
                        .col("kickoff_at", MOMENT, "Время начала матча")
                        .col("home_goals", INT, "Голы хозяев")
                        .col("away_goals", INT, "Голы гостей")
                        .pk("id").index("kickoff_at").unique("competition_id", "home_team_id", "away_team_id")
                        .check("result", "home_team_id <> away_team_id AND home_goals >= 0 AND away_goals >= 0"))
                .add(Table.of("lineups", "fixtures", "Стартовые составы матчей").title("Составы")
                        .col("match_id", INT, "Матч").ref("matches")
                        .col("player_id", INT, "Игрок").ref("players")
                        .pk("match_id", "player_id"))
                .add(Table.of("events", "match", "Журнал событий с исходным временем и временем доставки").title("События")
                        .col("match_id", INT, "Матч").ref("matches")
                        .col("seq", INT, "Порядковый номер события на поле")
                        .col("half", INT, "Тайм")
                        .col("clock_sec", INT, "Игровое время от начала тайма, секунды")
                        .col("occurred_at", MOMENT, "Когда событие произошло")
                        .col("received_at", MOMENT, "Когда получена запись")
                        .col("kind", TEXT, "Тип события").values("period_start", "pass", "shot", "goal", "period_end")
                        .col("team_id", INT, "Команда игрока").ref("teams").nullable()
                        .col("player_id", INT, "Игрок, совершивший действие").nullable()
                        .col("recipient_id", INT, "Адресат передачи").nullable()
                        .col("completed", BOOL, "Передача дошла").nullable()
                        .col("shot_seq", INT, "Удар, приведший к голу").nullable()
                        .pk("match_id", "seq").index("received_at")
                        .fk(List.of("match_id", "player_id"), "lineups")
                        .fk(List.of("match_id", "recipient_id"), "lineups")
                        .fk(List.of("match_id", "shot_seq"), "events")
                        .check("timing", "half BETWEEN 1 AND 2 AND clock_sec BETWEEN 0 AND 2700 AND received_at >= occurred_at")
                        .check("kind_fields", "(kind IN ('period_start','period_end')) = (player_id IS NULL) "
                                + "AND (player_id IS NULL) = (team_id IS NULL) "
                                + "AND (kind = 'pass') = (recipient_id IS NOT NULL AND completed IS NOT NULL) "
                                + "AND (recipient_id IS NULL) = (completed IS NULL) "
                                + "AND (kind = 'goal') = (shot_seq IS NOT NULL)"))
                .add(Table.of("shots", "match", "Удары с координатами, вероятностью гола и результатом").title("Удары")
                        .col("match_id", INT, "Матч")
                        .col("event_seq", INT, "Событие удара")
                        .col("x", INT, "X в направлении ворот, 0–100")
                        .col("y", INT, "Поперечная координата, 0–68")
                        .col("xg_permille", INT, "Ожидаемый гол в тысячных долях")
                        .col("outcome", TEXT, "Исход").values("goal", "saved", "off_target")
                        .pk("match_id", "event_seq").fk(List.of("match_id", "event_seq"), "events")
                        .check("ranges", "x BETWEEN 0 AND 100 AND y BETWEEN 0 AND 68 AND xg_permille BETWEEN 0 AND 1000"))
                .add(Table.of("viewers", "broadcast", "Зрители сервиса с подпиской Movie").title("Зрители")
                        .col("id", INT, "Код зрителя")
                        .col("movie_user_id", BIGINT, "Идентификатор пользователя Movie")
                        .col("movie_subscription_id", BIGINT, "Идентификатор подписки Movie")
                        .col("access_from", MOMENT, "Начало доступа")
                        .col("access_until", MOMENT, "Конец доступа, исключительно")
                        .pk("id").unique("movie_user_id").unique("movie_subscription_id")
                        .check("access", "access_from < access_until"))
                .add(Table.of("broadcasts", "broadcast", "Матчи в прямом эфире онлайн-кинотеатра").title("Трансляции")
                        .col("match_id", INT, "Матч").ref("matches")
                        .col("channel", TEXT, "Канал „Свартальвхейма“")
                        .col("stream_started_at", MOMENT, "Начало эфира")
                        .col("stream_ended_at", MOMENT, "Конец эфира")
                        .pk("match_id").check("period", "stream_started_at < stream_ended_at"))
                .add(Table.of("viewing_sessions", "broadcast", "Интервалы просмотра спортивного эфира").title("Просмотры")
                        .col("match_id", INT, "Трансляция").ref("broadcasts")
                        .col("viewer_id", INT, "Зритель").ref("viewers")
                        .col("joined_at", MOMENT, "Подключение")
                        .col("left_at", MOMENT, "Завершение")
                        .col("device", TEXT, "Устройство").values("tv", "mobile", "web")
                        .pk("match_id", "viewer_id").check("period", "joined_at < left_at"));
    }
}
