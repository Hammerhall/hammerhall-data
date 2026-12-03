-- sport-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.

-- ======================================================================
-- Соревнования и составы

CREATE TABLE competitions (
    id     integer NOT NULL,
    name   text NOT NULL,
    season integer NOT NULL
);
COMMENT ON TABLE competitions IS 'Соревнования футбольного сезона';
COMMENT ON COLUMN competitions.id IS 'Код соревнования';
COMMENT ON COLUMN competitions.name IS 'Название соревнования';
COMMENT ON COLUMN competitions.season IS 'Год сезона';

CREATE TABLE teams (
    id             integer NOT NULL,
    competition_id integer NOT NULL,
    name           text NOT NULL
);
COMMENT ON TABLE teams IS 'Команды, участвующие в турнире';
COMMENT ON COLUMN teams.id IS 'Код команды';
COMMENT ON COLUMN teams.competition_id IS 'Соревнование';
COMMENT ON COLUMN teams.name IS 'Имя команды';

CREATE TABLE players (
    id       integer NOT NULL,
    team_id  integer NOT NULL,
    shirt_no integer NOT NULL,
    role     text NOT NULL
);
COMMENT ON TABLE players IS 'Заявки команд с ролями и номерами игроков';
COMMENT ON COLUMN players.id IS 'Код игрока';
COMMENT ON COLUMN players.team_id IS 'Команда игрока';
COMMENT ON COLUMN players.shirt_no IS 'Номер на футболке';
COMMENT ON COLUMN players.role IS 'Амплуа: gk, def, mid, fwd';

CREATE TABLE matches (
    id             integer NOT NULL,
    competition_id integer NOT NULL,
    round_no       integer NOT NULL,
    home_team_id   integer NOT NULL,
    away_team_id   integer NOT NULL,
    kickoff_at     timestamptz NOT NULL,
    home_goals     integer NOT NULL,
    away_goals     integer NOT NULL
);
COMMENT ON TABLE matches IS 'Календарь, хозяева, гости и итоговый счёт';
COMMENT ON COLUMN matches.id IS 'Код матча';
COMMENT ON COLUMN matches.competition_id IS 'Соревнование';
COMMENT ON COLUMN matches.round_no IS 'Номер тура';
COMMENT ON COLUMN matches.home_team_id IS 'Хозяева';
COMMENT ON COLUMN matches.away_team_id IS 'Гости';
COMMENT ON COLUMN matches.kickoff_at IS 'Время начала матча (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN matches.home_goals IS 'Голы хозяев';
COMMENT ON COLUMN matches.away_goals IS 'Голы гостей';

CREATE TABLE lineups (
    match_id  integer NOT NULL,
    player_id integer NOT NULL
);
COMMENT ON TABLE lineups IS 'Стартовые составы матчей';
COMMENT ON COLUMN lineups.match_id IS 'Матч';
COMMENT ON COLUMN lineups.player_id IS 'Игрок';

-- ======================================================================
-- События футбольного матча

CREATE TABLE events (
    match_id     integer NOT NULL,
    seq          integer NOT NULL,
    half         integer NOT NULL,
    clock_sec    integer NOT NULL,
    occurred_at  timestamptz NOT NULL,
    received_at  timestamptz NOT NULL,
    kind         text NOT NULL,
    team_id      integer,
    player_id    integer,
    recipient_id integer,
    completed    boolean,
    shot_seq     integer
);
COMMENT ON TABLE events IS 'Журнал событий с исходным временем и временем доставки';
COMMENT ON COLUMN events.match_id IS 'Матч';
COMMENT ON COLUMN events.seq IS 'Порядковый номер события на поле';
COMMENT ON COLUMN events.half IS 'Тайм';
COMMENT ON COLUMN events.clock_sec IS 'Игровое время от начала тайма, секунды';
COMMENT ON COLUMN events.occurred_at IS 'Когда событие произошло (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN events.received_at IS 'Когда получена запись (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN events.kind IS 'Тип события: period_start, pass, shot, goal, period_end';
COMMENT ON COLUMN events.team_id IS 'Команда игрока';
COMMENT ON COLUMN events.player_id IS 'Игрок, совершивший действие';
COMMENT ON COLUMN events.recipient_id IS 'Адресат передачи';
COMMENT ON COLUMN events.completed IS 'Передача дошла';
COMMENT ON COLUMN events.shot_seq IS 'Удар, приведший к голу';

CREATE TABLE shots (
    match_id    integer NOT NULL,
    event_seq   integer NOT NULL,
    x           integer NOT NULL,
    y           integer NOT NULL,
    xg_permille integer NOT NULL,
    outcome     text NOT NULL
);
COMMENT ON TABLE shots IS 'Удары с координатами, вероятностью гола и результатом';
COMMENT ON COLUMN shots.match_id IS 'Матч';
COMMENT ON COLUMN shots.event_seq IS 'Событие удара';
COMMENT ON COLUMN shots.x IS 'X в направлении ворот, 0–100';
COMMENT ON COLUMN shots.y IS 'Поперечная координата, 0–68';
COMMENT ON COLUMN shots.xg_permille IS 'Ожидаемый гол в тысячных долях';
COMMENT ON COLUMN shots.outcome IS 'Исход: goal, saved, off_target';

-- ======================================================================
-- Трансляции и зрители

CREATE TABLE viewers (
    id                    integer NOT NULL,
    movie_user_id         bigint NOT NULL,
    movie_subscription_id bigint NOT NULL,
    access_from           timestamptz NOT NULL,
    access_until          timestamptz NOT NULL
);
COMMENT ON TABLE viewers IS 'Зрители сервиса с подпиской Movie';
COMMENT ON COLUMN viewers.id IS 'Код зрителя';
COMMENT ON COLUMN viewers.movie_user_id IS 'Идентификатор пользователя Movie';
COMMENT ON COLUMN viewers.movie_subscription_id IS 'Идентификатор подписки Movie';
COMMENT ON COLUMN viewers.access_from IS 'Начало доступа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN viewers.access_until IS 'Конец доступа, исключительно (в TSV — секунды Unix, UTC)';

CREATE TABLE broadcasts (
    match_id          integer NOT NULL,
    channel           text NOT NULL,
    stream_started_at timestamptz NOT NULL,
    stream_ended_at   timestamptz NOT NULL
);
COMMENT ON TABLE broadcasts IS 'Матчи в прямом эфире онлайн-кинотеатра';
COMMENT ON COLUMN broadcasts.match_id IS 'Матч';
COMMENT ON COLUMN broadcasts.channel IS 'Канал „Свартальвхейма“';
COMMENT ON COLUMN broadcasts.stream_started_at IS 'Начало эфира (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN broadcasts.stream_ended_at IS 'Конец эфира (в TSV — секунды Unix, UTC)';

CREATE TABLE viewing_sessions (
    match_id  integer NOT NULL,
    viewer_id integer NOT NULL,
    joined_at timestamptz NOT NULL,
    left_at   timestamptz NOT NULL,
    device    text NOT NULL
);
COMMENT ON TABLE viewing_sessions IS 'Интервалы просмотра спортивного эфира';
COMMENT ON COLUMN viewing_sessions.match_id IS 'Трансляция';
COMMENT ON COLUMN viewing_sessions.viewer_id IS 'Зритель';
COMMENT ON COLUMN viewing_sessions.joined_at IS 'Подключение (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN viewing_sessions.left_at IS 'Завершение (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN viewing_sessions.device IS 'Устройство: tv, mobile, web';
