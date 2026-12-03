-- game-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.

-- ======================================================================
-- Игры и участники

CREATE TABLE games (
    id    integer NOT NULL,
    title text NOT NULL
);
COMMENT ON TABLE games IS 'Две учебные арены';
COMMENT ON COLUMN games.id IS 'Код игры';
COMMENT ON COLUMN games.title IS 'Название арены';

CREATE TABLE players (
    id                    integer NOT NULL,
    movie_user_id         bigint NOT NULL,
    movie_subscription_id bigint NOT NULL,
    access_from           timestamptz NOT NULL,
    access_until          timestamptz NOT NULL
);
COMMENT ON TABLE players IS 'Игроки с действующей подпиской';
COMMENT ON COLUMN players.id IS 'Код игрока';
COMMENT ON COLUMN players.movie_user_id IS 'Идентификатор пользователя Movie';
COMMENT ON COLUMN players.movie_subscription_id IS 'Идентификатор подписки Movie';
COMMENT ON COLUMN players.access_from IS 'Начало доступа (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN players.access_until IS 'Конец доступа, исключительно (в TSV — секунды Unix, UTC)';

CREATE TABLE matches (
    id         integer NOT NULL,
    game_id    integer NOT NULL,
    shard_no   integer NOT NULL,
    started_at timestamptz NOT NULL,
    tick_ms    integer NOT NULL,
    tick_count integer NOT NULL
);
COMMENT ON TABLE matches IS 'Матчи на логических шардах';
COMMENT ON COLUMN matches.id IS 'Код матча';
COMMENT ON COLUMN matches.game_id IS 'Арена';
COMMENT ON COLUMN matches.shard_no IS 'Номер шарда';
COMMENT ON COLUMN matches.started_at IS 'Начальное время матча (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN matches.tick_ms IS 'Длительность тика в миллисекундах';
COMMENT ON COLUMN matches.tick_count IS 'Количество тиков';

CREATE TABLE participants (
    match_id  integer NOT NULL,
    seat      integer NOT NULL,
    player_id integer NOT NULL,
    spawn_x   integer NOT NULL,
    spawn_y   integer NOT NULL
);
COMMENT ON TABLE participants IS 'Игроки и начальные позиции на арене';
COMMENT ON COLUMN participants.match_id IS 'Матч';
COMMENT ON COLUMN participants.seat IS 'Место в матче';
COMMENT ON COLUMN participants.player_id IS 'Игрок';
COMMENT ON COLUMN participants.spawn_x IS 'Начальная координата X';
COMMENT ON COLUMN participants.spawn_y IS 'Начальная координата Y';

-- ======================================================================
-- Тики, команды и репликация

CREATE TABLE ticks (
    match_id   integer NOT NULL,
    tick_no    integer NOT NULL,
    elapsed_ms integer NOT NULL,
    state_code bigint NOT NULL
);
COMMENT ON TABLE ticks IS 'Авторитетное состояние после обработки тика';
COMMENT ON COLUMN ticks.match_id IS 'Матч';
COMMENT ON COLUMN ticks.tick_no IS 'Номер серверного тика с нуля';
COMMENT ON COLUMN ticks.elapsed_ms IS 'Смещение от начала матча, мс';
COMMENT ON COLUMN ticks.state_code IS 'Четыре идущие подряд 10-битные позиции в порядке мест';

CREATE TABLE tick_positions (
    match_id integer NOT NULL,
    tick_no  integer NOT NULL,
    seat     integer NOT NULL,
    x        integer NOT NULL,
    y        integer NOT NULL
);
COMMENT ON TABLE tick_positions IS 'Авторитетные позиции игроков на каждом тике';
COMMENT ON COLUMN tick_positions.match_id IS 'Матч';
COMMENT ON COLUMN tick_positions.tick_no IS 'Тик';
COMMENT ON COLUMN tick_positions.seat IS 'Участник';
COMMENT ON COLUMN tick_positions.x IS 'Координата X';
COMMENT ON COLUMN tick_positions.y IS 'Координата Y';

CREATE TABLE mailbox_messages (
    match_id     integer NOT NULL,
    seat         integer NOT NULL,
    seq          integer NOT NULL,
    client_tick  integer NOT NULL,
    arrival_ms   integer NOT NULL,
    applied_tick integer,
    status       text NOT NULL,
    dx           integer NOT NULL,
    dy           integer NOT NULL
);
COMMENT ON TABLE mailbox_messages IS 'Очереди команд с задержкой и предельным возрастом';
COMMENT ON COLUMN mailbox_messages.match_id IS 'Матч';
COMMENT ON COLUMN mailbox_messages.seat IS 'Отправитель';
COMMENT ON COLUMN mailbox_messages.seq IS 'Номер команды отправителя';
COMMENT ON COLUMN mailbox_messages.client_tick IS 'Тик возникновения команды у клиента';
COMMENT ON COLUMN mailbox_messages.arrival_ms IS 'Время доставки с начала матча, мс';
COMMENT ON COLUMN mailbox_messages.applied_tick IS 'Тик применения, если команда принята';
COMMENT ON COLUMN mailbox_messages.status IS 'Состояние команды: applied, expired';
COMMENT ON COLUMN mailbox_messages.dx IS 'Сдвиг по X';
COMMENT ON COLUMN mailbox_messages.dy IS 'Сдвиг по Y';

CREATE TABLE replication_frames (
    match_id    integer NOT NULL,
    tick_no     integer NOT NULL,
    seat        integer NOT NULL,
    received_ms integer,
    status      text NOT NULL,
    state_code  bigint NOT NULL
);
COMMENT ON TABLE replication_frames IS 'Снимки авторитетного мира и доставка клиентам';
COMMENT ON COLUMN replication_frames.match_id IS 'Матч';
COMMENT ON COLUMN replication_frames.tick_no IS 'Тик отправки';
COMMENT ON COLUMN replication_frames.seat IS 'Получатель';
COMMENT ON COLUMN replication_frames.received_ms IS 'Время получения от начала матча, мс';
COMMENT ON COLUMN replication_frames.status IS 'Доставка: received, lost';
COMMENT ON COLUMN replication_frames.state_code IS 'Упакованное состояние мира на тике отправки';
