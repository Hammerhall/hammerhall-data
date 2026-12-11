-- gam-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.
-- Сырые нагрузки — jsonb; в TSV они — компактный JSON одной строкой (без пробелов и обратной косой).

-- ======================================================================
-- Мир игры: регионы, сервера, задержки, герои, карты, сезоны, патчи, баланс, события, инциденты

CREATE TABLE regions (
    id        integer NOT NULL,
    code      text NOT NULL,
    name_ru   text NOT NULL,
    name_en   text NOT NULL,
    city_id   bigint NOT NULL,
    opened_on date NOT NULL
);
COMMENT ON TABLE regions IS 'Регионы игры: дата-центр в городе «Мира»; игрок выбирает регион входа, подбор — внутри региона';
COMMENT ON COLUMN regions.id IS 'Регион';
COMMENT ON COLUMN regions.code IS 'Короткий код: msk, nsk, khv, fra, sth, ist, dxb, sin, sao, nyc';
COMMENT ON COLUMN regions.name_ru IS 'Название по-русски';
COMMENT ON COLUMN regions.name_en IS 'Название по-английски';
COMMENT ON COLUMN regions.city_id IS 'Город дата-центра — cities.id набора wld-data-v1; мягкая ссылка';
COMMENT ON COLUMN regions.opened_on IS 'Открыт (до этого игроки играют в соседнем регионе)';

CREATE TABLE servers (
    id        integer NOT NULL,
    region_id integer NOT NULL,
    host      text NOT NULL,
    slots     smallint NOT NULL,
    opened_on date NOT NULL,
    closed_on date
);
COMMENT ON TABLE servers IS 'Сервера (хосты) регионов: сколько матчей держат одновременно, когда открыты и закрыты';
COMMENT ON COLUMN servers.id IS 'Сервер';
COMMENT ON COLUMN servers.region_id IS 'Регион';
COMMENT ON COLUMN servers.host IS 'Имя хоста';
COMMENT ON COLUMN servers.slots IS 'Матчей одновременно';
COMMENT ON COLUMN servers.opened_on IS 'Введён в строй';
COMMENT ON COLUMN servers.closed_on IS 'Выведен; NULL — работает';

CREATE TABLE region_latency (
    city_id   bigint NOT NULL,
    region_id integer NOT NULL,
    rtt_ms    smallint NOT NULL
);
COMMENT ON TABLE region_latency IS 'Задержка (RTT) от города игрока до дата-центра региона — формула генератора, не замер: расстояние / 100 км × 1,4 + 10–30 мс «последней мили» города';
COMMENT ON COLUMN region_latency.city_id IS 'Город — cities.id набора wld-data-v1; мягкая ссылка';
COMMENT ON COLUMN region_latency.region_id IS 'Регион';
COMMENT ON COLUMN region_latency.rtt_ms IS 'Задержка туда и обратно, мс';

CREATE TABLE heroes (
    id          integer NOT NULL,
    name_ru     text NOT NULL,
    name_en     text NOT NULL,
    role        text NOT NULL,
    released_on date NOT NULL,
    retired_on  date
);
COMMENT ON TABLE heroes IS 'Герои: имена — нарицательные мира викингов (без имён богов), роль, выход и уход';
COMMENT ON COLUMN heroes.id IS 'Герой — по выходу';
COMMENT ON COLUMN heroes.name_ru IS 'Имя по-русски';
COMMENT ON COLUMN heroes.name_en IS 'Имя по-английски';
COMMENT ON COLUMN heroes.role IS 'Роль: shield — щит, strike — удар, support — поддержка: shield, strike, support';
COMMENT ON COLUMN heroes.released_on IS 'Вышел (новые — с патчем этого дня)';
COMMENT ON COLUMN heroes.retired_on IS 'Убран из игры; NULL — в игре';

CREATE TABLE maps (
    id          integer NOT NULL,
    name_ru     text NOT NULL,
    name_en     text NOT NULL,
    kind        text NOT NULL,
    released_on date NOT NULL,
    retired_on  date
);
COMMENT ON TABLE maps IS 'Карты: командные (5 × 5 — ranked, casual, event, custom) и арены поединков';
COMMENT ON COLUMN maps.id IS 'Карта';
COMMENT ON COLUMN maps.name_ru IS 'Название по-русски';
COMMENT ON COLUMN maps.name_en IS 'Название по-английски';
COMMENT ON COLUMN maps.kind IS 'Для чего: team — командные режимы 5 × 5, duel — поединок 1 × 1: team, duel';
COMMENT ON COLUMN maps.released_on IS 'Вышла';
COMMENT ON COLUMN maps.retired_on IS 'Убрана; NULL — в ротации';

CREATE TABLE seasons (
    id           integer NOT NULL,
    starts_at    timestamptz NOT NULL,
    ends_at      timestamptz NOT NULL,
    reset_factor numeric(3,2) NOT NULL
);
COMMENT ON TABLE seasons IS 'Сезоны: начало и конец, коэффициент сброса рейтинга (с первого сезона игры; в окне — с пятого; последний — назначен после «сейчас»)';
COMMENT ON COLUMN seasons.id IS 'Номер сезона';
COMMENT ON COLUMN seasons.starts_at IS 'Начало — выход сезонного патча (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN seasons.ends_at IS 'Конец — начало следующего сезона (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN seasons.reset_factor IS 'Сброс рейтинга на старте сезона: r'' = 1500 + (r − 1500) × k, RD → max(RD, 200)';

CREATE TABLE patches (
    id               integer NOT NULL,
    version          text NOT NULL,
    kind             text NOT NULL,
    season_id        integer NOT NULL,
    released_at      timestamptz NOT NULL,
    maintenance_from timestamptz,
    maintenance_to   timestamptz
);
COMMENT ON TABLE patches IS 'Патчи: сезонные и плановые — по средам раз в две недели с окном работ 2 ч (матчей нет), срочные — без окна; после «сейчас» — только назначенные';
COMMENT ON COLUMN patches.id IS 'Патч — по выходу';
COMMENT ON COLUMN patches.version IS 'Версия клиента: «сезон.номер», у срочных — «сезон.номер.правка»';
COMMENT ON COLUMN patches.kind IS 'Вид: season — сезонный, planned — плановый, hotfix — срочный: season, planned, hotfix';
COMMENT ON COLUMN patches.season_id IS 'Сезон';
COMMENT ON COLUMN patches.released_at IS 'Вышел (конец окна работ) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN patches.maintenance_from IS 'Окно работ — с; NULL — без окна (срочный, перезапуск по очереди) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN patches.maintenance_to IS 'Окно работ — по (исключая); NULL — без окна (в TSV — секунды Unix, UTC)';

CREATE TABLE balance_changes (
    id        integer NOT NULL,
    patch_id  integer NOT NULL,
    hero_id   integer NOT NULL,
    parameter text NOT NULL,
    old_value numeric(8,2) NOT NULL,
    new_value numeric(8,2) NOT NULL
);
COMMENT ON TABLE balance_changes IS 'Правки баланса героев в патчах: параметр, было и стало';
COMMENT ON COLUMN balance_changes.id IS 'Правка';
COMMENT ON COLUMN balance_changes.patch_id IS 'Патч';
COMMENT ON COLUMN balance_changes.hero_id IS 'Герой';
COMMENT ON COLUMN balance_changes.parameter IS 'Параметр: damage, health, speed, cooldown, healing, range';
COMMENT ON COLUMN balance_changes.old_value IS 'Было';
COMMENT ON COLUMN balance_changes.new_value IS 'Стало';

CREATE TABLE events (
    id         integer NOT NULL,
    kind       text NOT NULL,
    name_ru    text NOT NULL,
    name_en    text NOT NULL,
    mode       text,
    multiplier numeric(4,2) NOT NULL,
    starts_at  timestamptz NOT NULL,
    ends_at    timestamptz NOT NULL
);
COMMENT ON TABLE events IS 'События: праздники (свой режим event), выходные двойного опыта, распродажи';
COMMENT ON COLUMN events.id IS 'Событие — по началу';
COMMENT ON COLUMN events.kind IS 'Вид: holiday — праздник, double_xp — двойной опыт, sale — распродажа: holiday, double_xp, sale';
COMMENT ON COLUMN events.name_ru IS 'Название по-русски';
COMMENT ON COLUMN events.name_en IS 'Название по-английски';
COMMENT ON COLUMN events.mode IS 'Свой режим праздника — event; NULL — без своего режима: event';
COMMENT ON COLUMN events.multiplier IS 'Множитель: holiday — серебра за задания, double_xp — опыта, sale — цены в витрине (0.7 — скидка 30 %)';
COMMENT ON COLUMN events.starts_at IS 'С (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN events.ends_at IS 'По (исключая) (в TSV — секунды Unix, UTC)';

CREATE TABLE incidents (
    id                  integer NOT NULL,
    region_id           integer NOT NULL,
    kind                text NOT NULL,
    starts_at           timestamptz NOT NULL,
    ends_at             timestamptz NOT NULL,
    compensation_silver integer
);
COMMENT ON TABLE incidents IS 'Инциденты регионов: обрыв, атака, деградация; в окне инцидента матчей в регионе нет, идущие прерваны';
COMMENT ON COLUMN incidents.id IS 'Инцидент — по началу';
COMMENT ON COLUMN incidents.region_id IS 'Регион';
COMMENT ON COLUMN incidents.kind IS 'Вид: outage — обрыв, ddos — атака, degraded — деградация (без обрыва сессий): outage, ddos, degraded';
COMMENT ON COLUMN incidents.starts_at IS 'С (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.ends_at IS 'По (исключая) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN incidents.compensation_silver IS 'Компенсация серебром каждому, у кого была сессия в регионе в окне инцидента; NULL — без компенсации';

-- ======================================================================
-- Игроки: учётные записи, ники, устройства, привязки подписки, награды, друзья, кланы

CREATE TABLE players (
    id           integer NOT NULL,
    nickname     text NOT NULL,
    country_code text NOT NULL,
    city_id      bigint,
    language     text NOT NULL,
    birth_year   smallint NOT NULL,
    created_at   timestamptz NOT NULL,
    channel      text NOT NULL,
    inviter_id   integer,
    deleted_at   timestamptz
);
COMMENT ON TABLE players IS 'Учётные записи игроков: только ник (имён, почт, телефонов и адресов нет), страна и город «Мира», язык, год рождения, канал прихода';
COMMENT ON COLUMN players.id IS 'Игрок — по созданию учётной записи';
COMMENT ON COLUMN players.nickname IS 'Ник на срез выпуска — уникален без учёта регистра';
COMMENT ON COLUMN players.country_code IS 'Страна — ISO 3166-1 alpha-3, как countries.code набора wld-data-v1';
COMMENT ON COLUMN players.city_id IS 'Город — cities.id набора wld-data-v1 (мягкая ссылка); NULL — город не определён';
COMMENT ON COLUMN players.language IS 'Язык клиента — ISO 639-1';
COMMENT ON COLUMN players.birth_year IS 'Год рождения (игре 12+)';
COMMENT ON COLUMN players.created_at IS 'Создана — первый вход (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN players.channel IS 'Канал прихода: organic, ads — реклама, referral — пригласил игрок, svartalfheim — привязка подписки «Свартальвхейма»: organic, ads, referral, svartalfheim';
COMMENT ON COLUMN players.inviter_id IS 'Пригласивший игрок; NULL — пришёл не по приглашению';
COMMENT ON COLUMN players.deleted_at IS 'Учётная запись удалена; NULL — не удалена (в TSV — секунды Unix, UTC)';

CREATE TABLE nickname_changes (
    id           integer NOT NULL,
    player_id    integer NOT NULL,
    old_nickname text NOT NULL,
    new_nickname text NOT NULL,
    changed_at   timestamptz NOT NULL,
    paid         boolean NOT NULL
);
COMMENT ON TABLE nickname_changes IS 'Смены ника: первая — даром, дальше — 300 рун (строка журнала ledger с причиной nickname), не чаще раза в 30 дней';
COMMENT ON COLUMN nickname_changes.id IS 'Смена — по моменту';
COMMENT ON COLUMN nickname_changes.player_id IS 'Игрок';
COMMENT ON COLUMN nickname_changes.old_nickname IS 'Было';
COMMENT ON COLUMN nickname_changes.new_nickname IS 'Стало';
COMMENT ON COLUMN nickname_changes.changed_at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN nickname_changes.paid IS 'Платная (300 рун)';

CREATE TABLE platforms (
    id            integer NOT NULL,
    player_id     integer NOT NULL,
    platform      text NOT NULL,
    fingerprint   text NOT NULL,
    first_seen_at timestamptz NOT NULL,
    last_seen_at  timestamptz NOT NULL
);
COMMENT ON TABLE platforms IS 'Устройства игроков: платформа, отпечаток устройства (хеш), первый и последний вход с него; tv — телевизор с телефоном-контроллером, только у владельцев приставки «Свартальвхейм Бокс»';
COMMENT ON COLUMN platforms.id IS 'Устройство — по игроку и первому входу';
COMMENT ON COLUMN platforms.player_id IS 'Игрок';
COMMENT ON COLUMN platforms.platform IS 'Платформа: pc, console, mobile, tv';
COMMENT ON COLUMN platforms.fingerprint IS 'Отпечаток устройства — хеш, 16 шестнадцатеричных знаков';
COMMENT ON COLUMN platforms.first_seen_at IS 'Первый вход с устройства (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN platforms.last_seen_at IS 'Последний вход с устройства (до среза) (в TSV — секунды Unix, UTC)';

CREATE TABLE account_links (
    id            integer NOT NULL,
    player_id     integer NOT NULL,
    movie_user_id integer NOT NULL,
    linked_at     timestamptz NOT NULL,
    unlinked_at   timestamptz
);
COMMENT ON TABLE account_links IS 'Привязки учётной записи к пользователю онлайн-кинотеатра «Свартальвхейм» (mov-data-v1): тот же человек — город и год рождения пользователя; удаление в кинотеатре — отвязка';
COMMENT ON COLUMN account_links.id IS 'Привязка — по моменту';
COMMENT ON COLUMN account_links.player_id IS 'Игрок';
COMMENT ON COLUMN account_links.movie_user_id IS 'Пользователь — users.id набора mov-data-v1; мягкая ссылка';
COMMENT ON COLUMN account_links.linked_at IS 'Привязан (после регистрации в кинотеатре и до её удаления) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN account_links.unlinked_at IS 'Отвязан; NULL — привязан на срез (в TSV — секунды Unix, UTC)';

CREATE TABLE perk_claims (
    id                    integer NOT NULL,
    player_id             integer NOT NULL,
    kind                  text NOT NULL,
    claimed_at            timestamptz NOT NULL,
    result                text NOT NULL,
    movie_subscription_id integer
);
COMMENT ON TABLE perk_claims IS 'Награды подписчику за привязку: платная «Сага» сезона и набор месяца — только пока подписка в кинотеатре действует (момент — внутри [started_at, ends_at) подписки)';
COMMENT ON COLUMN perk_claims.id IS 'Запрос награды — по моменту';
COMMENT ON COLUMN perk_claims.player_id IS 'Игрок';
COMMENT ON COLUMN perk_claims.kind IS 'Награда: saga — платная «Сага» сезона, monthly — набор месяца: saga, monthly';
COMMENT ON COLUMN perk_claims.claimed_at IS 'Момент запроса (вход в игру) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN perk_claims.result IS 'Итог: ok — выдана, no_subscription — подписки на этот момент нет, already_claimed — уже получена в этом сезоне или месяце: ok, no_subscription, already_claimed';
COMMENT ON COLUMN perk_claims.movie_subscription_id IS 'Подписка, внутри которой момент — subscriptions.id набора mov-data-v1 (мягкая ссылка); NULL — отказ';

CREATE TABLE friendships (
    player_id integer NOT NULL,
    friend_id integer NOT NULL,
    since     timestamptz NOT NULL,
    until     timestamptz
);
COMMENT ON TABLE friendships IS 'Друзья: пара игроков (меньший id — первым), с — по; чаще из одного города и клана';
COMMENT ON COLUMN friendships.player_id IS 'Игрок (меньший id пары)';
COMMENT ON COLUMN friendships.friend_id IS 'Друг (больший id пары)';
COMMENT ON COLUMN friendships.since IS 'Дружат с (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN friendships.until IS 'Дружат по; NULL — дружат на срез (в TSV — секунды Unix, UTC)';

CREATE TABLE clans (
    id           integer NOT NULL,
    tag          text NOT NULL,
    leader_id    integer NOT NULL,
    founded_at   timestamptz NOT NULL,
    disbanded_at timestamptz
);
COMMENT ON TABLE clans IS 'Кланы: тег, глава, основан, распущен; размер — степенной закон, не больше 50';
COMMENT ON COLUMN clans.id IS 'Клан — по основанию';
COMMENT ON COLUMN clans.tag IS 'Тег — 3–5 латинских букв и цифр';
COMMENT ON COLUMN clans.leader_id IS 'Глава (основатель)';
COMMENT ON COLUMN clans.founded_at IS 'Основан (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN clans.disbanded_at IS 'Распущен; NULL — существует на срез (в TSV — секунды Unix, UTC)';

CREATE TABLE clan_members (
    clan_id   integer NOT NULL,
    player_id integer NOT NULL,
    role      text NOT NULL,
    joined_at timestamptz NOT NULL,
    left_at   timestamptz
);
COMMENT ON TABLE clan_members IS 'Члены кланов: роль, с — по';
COMMENT ON COLUMN clan_members.clan_id IS 'Клан';
COMMENT ON COLUMN clan_members.player_id IS 'Игрок';
COMMENT ON COLUMN clan_members.role IS 'Роль: leader, officer, member';
COMMENT ON COLUMN clan_members.joined_at IS 'Вступил (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN clan_members.left_at IS 'Вышел; NULL — в клане на срез (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Игра: сессии, группы, заявки, матчи, участия, сезонный рейтинг

CREATE TABLE sessions (
    id         bigint NOT NULL,
    player_id  integer NOT NULL,
    platform   text NOT NULL,
    region_id  integer NOT NULL,
    city_id    bigint,
    patch_id   integer NOT NULL,
    login_at   timestamptz NOT NULL,
    logout_at  timestamptz,
    end_reason text
);
COMMENT ON TABLE sessions IS 'Сессии: вход и выход игрока, платформа, регион входа, город входа, версия клиента; сессии игрока не пересекаются';
COMMENT ON COLUMN sessions.id IS 'Сессия — по входу';
COMMENT ON COLUMN sessions.player_id IS 'Игрок';
COMMENT ON COLUMN sessions.platform IS 'Платформа: pc, console, mobile, tv';
COMMENT ON COLUMN sessions.region_id IS 'Регион входа — в нём заявки и матчи сессии';
COMMENT ON COLUMN sessions.city_id IS 'Город входа — итог определения по адресу, cities.id набора wld-data-v1 (мягкая ссылка); NULL — не определён';
COMMENT ON COLUMN sessions.patch_id IS 'Версия клиента — патч, действовавший при входе';
COMMENT ON COLUMN sessions.login_at IS 'Вход (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN sessions.logout_at IS 'Выход; NULL — в игре на срез (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN sessions.end_reason IS 'Причина конца: logout — вышел, timeout — простой, disconnect — обрыв (и обрыв региона), maintenance — окно работ, ban — блокировка; NULL — в игре на срез: logout, timeout, disconnect, maintenance, ban';

CREATE TABLE party_members (
    party_id  bigint NOT NULL,
    player_id integer NOT NULL,
    joined_at timestamptz NOT NULL,
    left_at   timestamptz
);
COMMENT ON TABLE party_members IS 'Группы: игроки, вставшие в подбор вместе (друзья), с — по';
COMMENT ON COLUMN party_members.party_id IS 'Группа — по созданию';
COMMENT ON COLUMN party_members.player_id IS 'Игрок';
COMMENT ON COLUMN party_members.joined_at IS 'Вошёл в группу (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN party_members.left_at IS 'Вышел; NULL — в группе на срез (в TSV — секунды Unix, UTC)';

CREATE TABLE tickets (
    id          bigint NOT NULL,
    leader_id   integer NOT NULL,
    party_id    bigint,
    mode        text NOT NULL,
    rating      numeric(7,2) NOT NULL,
    queued_at   timestamptz NOT NULL,
    resolved_at timestamptz NOT NULL,
    outcome     text NOT NULL,
    relax_step  smallint NOT NULL,
    region_id   integer NOT NULL,
    ping_ms     smallint NOT NULL,
    match_id    bigint
);
COMMENT ON TABLE tickets IS 'Заявки подбора: лидер (и группа), режим, рейтинг заявки, ожидание, шаг ослабления окна, регион и пинг, матч. Окно: шаг 0 — рейтинг ±100, пинг ≤ 60 мс; через 15 с — ±200, ≤ 100 мс; через 30 с — ±350, ≤ 150 мс; через 60 с — любой; рейтинг — от рейтинга самой старой заявки матча';
COMMENT ON COLUMN tickets.id IS 'Заявка — по постановке в очередь';
COMMENT ON COLUMN tickets.leader_id IS 'Лидер группы или игрок-одиночка';
COMMENT ON COLUMN tickets.party_id IS 'Группа; NULL — один';
COMMENT ON COLUMN tickets.mode IS 'Режим: ranked, casual, duel, event';
COMMENT ON COLUMN tickets.rating IS 'Рейтинг заявки — среднее рейтинга группы в режиме (casual и event — по рейтингу ranked)';
COMMENT ON COLUMN tickets.queued_at IS 'В очереди с (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN tickets.resolved_at IS 'Найден матч или заявка снята; ожидание = resolved_at − queued_at (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN tickets.outcome IS 'Итог: matched — найден, cancelled — отменена игроком (или окном работ, инцидентом), timeout — 10 минут без матча: matched, cancelled, timeout';
COMMENT ON COLUMN tickets.relax_step IS 'Шаг ослабления окна на момент итога: 0 — до 15 с, 1 — до 30 с, 2 — до 60 с, 3 — дольше';
COMMENT ON COLUMN tickets.region_id IS 'Регион очереди (регион сессии)';
COMMENT ON COLUMN tickets.ping_ms IS 'Пинг заявки до региона — наибольший в группе, мс';
COMMENT ON COLUMN tickets.match_id IS 'Матч; NULL — не найден (у matched — сбой запуска матча)';

CREATE TABLE matches (
    id         bigint NOT NULL,
    mode       text NOT NULL,
    map_id     integer NOT NULL,
    server_id  integer NOT NULL,
    patch_id   integer NOT NULL,
    season_id  integer NOT NULL,
    started_at timestamptz NOT NULL,
    ended_at   timestamptz NOT NULL,
    result     text NOT NULL,
    score1     smallint NOT NULL,
    score2     smallint NOT NULL
);
COMMENT ON TABLE matches IS 'Матчи: режим, карта, сервер, патч, сезон, начало и конец по часам сервера, итог и счёт; 5 × 5 — до 7 раундов (6:6 — ничья), поединок — до 2 раундов из 3';
COMMENT ON COLUMN matches.id IS 'Матч — по моменту, когда найден';
COMMENT ON COLUMN matches.mode IS 'Режим: ranked, casual, event — 5 × 5 по подбору, duel — 1 × 1, custom — своя комната (команды по 1–5, без подбора и рейтинга): ranked, casual, duel, event, custom';
COMMENT ON COLUMN matches.map_id IS 'Карта';
COMMENT ON COLUMN matches.server_id IS 'Сервер';
COMMENT ON COLUMN matches.patch_id IS 'Патч';
COMMENT ON COLUMN matches.season_id IS 'Сезон';
COMMENT ON COLUMN matches.started_at IS 'Начало — по часам сервера (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN matches.ended_at IS 'Конец — по часам сервера (у прерванного — начало инцидента) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN matches.result IS 'Итог: победа команды 1 или 2, ничья, прерван инцидентом: team1, team2, draw, aborted';
COMMENT ON COLUMN matches.score1 IS 'Раундов у команды 1';
COMMENT ON COLUMN matches.score2 IS 'Раундов у команды 2';

CREATE TABLE participants (
    match_id      bigint NOT NULL,
    team          smallint NOT NULL,
    slot          smallint NOT NULL,
    player_id     integer,
    ticket_id     bigint,
    hero_id       integer NOT NULL,
    kills         smallint NOT NULL,
    deaths        smallint NOT NULL,
    assists       smallint NOT NULL,
    damage        integer NOT NULL,
    healing       integer NOT NULL,
    accuracy      smallint NOT NULL,
    headshots     smallint NOT NULL,
    left_minute   smallint,
    result        text NOT NULL,
    silver        integer NOT NULL,
    xp            integer NOT NULL,
    rating_before numeric(7,2),
    rating_after  numeric(7,2),
    rd_before     numeric(6,2),
    rd_after      numeric(6,2),
    volatility    numeric(8,6),
    ping_ms       smallint
);
COMMENT ON TABLE participants IS 'Участия в матчах: игрок (или бот), герой, статистика, награды, рейтинг Glicko-2 до и после (ranked и duel)';
COMMENT ON COLUMN participants.match_id IS 'Матч';
COMMENT ON COLUMN participants.team IS 'Команда: 1 или 2';
COMMENT ON COLUMN participants.slot IS 'Место в команде: 1–5';
COMMENT ON COLUMN participants.player_id IS 'Игрок; NULL — бот-заполнитель';
COMMENT ON COLUMN participants.ticket_id IS 'Заявка; NULL — бот или своя комната (custom)';
COMMENT ON COLUMN participants.hero_id IS 'Герой';
COMMENT ON COLUMN participants.kills IS 'Убийства';
COMMENT ON COLUMN participants.deaths IS 'Смерти';
COMMENT ON COLUMN participants.assists IS 'Помощь';
COMMENT ON COLUMN participants.damage IS 'Урон';
COMMENT ON COLUMN participants.healing IS 'Лечение';
COMMENT ON COLUMN participants.accuracy IS 'Точность — попаданий на 1000 выстрелов, ‰';
COMMENT ON COLUMN participants.headshots IS 'Попаданий в голову на 1000 попаданий, ‰';
COMMENT ON COLUMN participants.left_minute IS 'Ушёл из матча на минуте; NULL — доиграл';
COMMENT ON COLUMN participants.result IS 'Итог для команды участника: win, loss, draw, aborted';
COMMENT ON COLUMN participants.silver IS 'Серебро за задания дня, выполненные этим матчем (первый матч дня, первая победа дня; в «Йоль» — вдвое); строка журнала — reason quest';
COMMENT ON COLUMN participants.xp IS 'Опыт «Саги» за матч';
COMMENT ON COLUMN participants.rating_before IS 'Рейтинг до матча (после роста RD за простой и сброса сезона); NULL — без рейтинга (casual, event, custom, бот, прерванный матч)';
COMMENT ON COLUMN participants.rating_after IS 'Рейтинг после; NULL — без рейтинга';
COMMENT ON COLUMN participants.rd_before IS 'Отклонение RD до матча; NULL — без рейтинга';
COMMENT ON COLUMN participants.rd_after IS 'Отклонение RD после; NULL — без рейтинга';
COMMENT ON COLUMN participants.volatility IS 'Волатильность после; NULL — без рейтинга';
COMMENT ON COLUMN participants.ping_ms IS 'Пинг игрока до региона, мс; NULL — бот';

CREATE TABLE season_ratings (
    season_id integer NOT NULL,
    player_id integer NOT NULL,
    mode      text NOT NULL,
    placement smallint NOT NULL,
    matches   integer NOT NULL,
    rating    numeric(7,2) NOT NULL,
    rank      text,
    peak_rank text,
    outcome   text NOT NULL
);
COMMENT ON TABLE season_ratings IS 'Итоги сезона по режимам с рейтингом: калибровка (5 матчей), рейтинг и ранг на конец сезона (у идущего — на срез), пик; ранг — деление по 50 очков от 1000, «Эйнхерий» — 500 лучших «Конунгов» региона';
COMMENT ON COLUMN season_ratings.season_id IS 'Сезон';
COMMENT ON COLUMN season_ratings.player_id IS 'Игрок';
COMMENT ON COLUMN season_ratings.mode IS 'Режим: ranked, duel';
COMMENT ON COLUMN season_ratings.placement IS 'Сыграно калибровочных матчей (0–5; ранг — после пятого)';
COMMENT ON COLUMN season_ratings.matches IS 'Матчей с рейтингом в сезоне';
COMMENT ON COLUMN season_ratings.rating IS 'Рейтинг на конец сезона (у идущего — на срез)';
COMMENT ON COLUMN season_ratings.rank IS 'Ранг на конец; NULL — не откалиброван или сброшен: thrall_4, thrall_3, thrall_2, thrall_1, karl_4, karl_3, karl_2, karl_1, huskarl_4, huskarl_3, huskarl_2, huskarl_1, hirdman_4, hirdman_3, hirdman_2, hirdman_1, jarl_4, jarl_3, jarl_2, jarl_1, konung_4, konung_3, konung_2, konung_1, einherjar';
COMMENT ON COLUMN season_ratings.peak_rank IS 'Наивысший ранг сезона (без «Эйнхерия» — он только на конец); NULL — не откалиброван: thrall_4, thrall_3, thrall_2, thrall_1, karl_4, karl_3, karl_2, karl_1, huskarl_4, huskarl_3, huskarl_2, huskarl_1, hirdman_4, hirdman_3, hirdman_2, hirdman_1, jarl_4, jarl_3, jarl_2, jarl_1, konung_4, konung_3, konung_2, konung_1, einherjar';
COMMENT ON COLUMN season_ratings.outcome IS 'Итог: active — играл, decayed — 28+ дней без игр к концу сезона, ранг ниже на два деления, reset_banned — заблокирован навсегда, ранг снят: active, decayed, reset_banned';

-- ======================================================================
-- Экономика: предметы, предложения, цены, витрина, покупки, журнал кошелька, инвентарь, «Сага»

CREATE TABLE items (
    id           integer NOT NULL,
    kind         text NOT NULL,
    name_ru      text NOT NULL,
    name_en      text NOT NULL,
    hero_id      integer,
    rarity       text NOT NULL,
    price_runes  integer,
    price_silver integer,
    season_id    integer,
    released_on  date NOT NULL
);
COMMENT ON TABLE items IS 'Предметы: облики героев, эмоции, знамёна, рамки; цена в рунах или серебре; награды «Саги» не продаются';
COMMENT ON COLUMN items.id IS 'Предмет';
COMMENT ON COLUMN items.kind IS 'Вид: skin — облик героя, emote — эмоция, banner — знамя, frame — рамка: skin, emote, banner, frame';
COMMENT ON COLUMN items.name_ru IS 'Название по-русски';
COMMENT ON COLUMN items.name_en IS 'Название по-английски';
COMMENT ON COLUMN items.hero_id IS 'Герой облика; NULL — для всех героев';
COMMENT ON COLUMN items.rarity IS 'Редкость: common, rare, epic, legendary';
COMMENT ON COLUMN items.price_runes IS 'Цена в рунах; NULL — не за руны';
COMMENT ON COLUMN items.price_silver IS 'Цена в серебре; NULL — не за серебро (оба NULL — не продаётся)';
COMMENT ON COLUMN items.season_id IS 'Сезон «Саги», чья это награда; NULL — не награда «Саги»';
COMMENT ON COLUMN items.released_on IS 'Появился';

CREATE TABLE offers (
    id              integer NOT NULL,
    kind            text NOT NULL,
    name_ru         text NOT NULL,
    name_en         text NOT NULL,
    runes           integer NOT NULL,
    bonus_runes     integer NOT NULL,
    first_time_only boolean NOT NULL,
    item_id         integer,
    price_runes     integer,
    season_id       integer,
    starts_at       timestamptz NOT NULL,
    ends_at         timestamptz
);
COMMENT ON TABLE offers IS 'Предложения: пакеты рун (за деньги), «Сага» сезона (за руны), наборы (за деньги: руны и предмет)';
COMMENT ON COLUMN offers.id IS 'Предложение';
COMMENT ON COLUMN offers.kind IS 'Вид: runes — пакет рун, saga — «Сага» сезона, bundle — набор: runes, saga, bundle';
COMMENT ON COLUMN offers.name_ru IS 'Название по-русски';
COMMENT ON COLUMN offers.name_en IS 'Название по-английски';
COMMENT ON COLUMN offers.runes IS 'Рун в пакете (без бонуса); у «Саги» — 0';
COMMENT ON COLUMN offers.bonus_runes IS 'Бонус рунами сверх пакета';
COMMENT ON COLUMN offers.first_time_only IS 'Только для первой покупки игрока';
COMMENT ON COLUMN offers.item_id IS 'Предмет набора; NULL — без предмета';
COMMENT ON COLUMN offers.price_runes IS 'Цена в рунах («Сага» — 950); NULL — за деньги (цены — offer_prices)';
COMMENT ON COLUMN offers.season_id IS 'Сезон «Саги»; NULL — не «Сага»';
COMMENT ON COLUMN offers.starts_at IS 'Продаётся с (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN offers.ends_at IS 'Продаётся по (исключая); NULL — без срока (в TSV — секунды Unix, UTC)';

CREATE TABLE offer_prices (
    offer_id   integer NOT NULL,
    currency   text NOT NULL,
    valid_from date NOT NULL,
    price      numeric(14,2) NOT NULL
);
COMMENT ON TABLE offer_prices IS 'Цены предложений за деньги — в валюте страны игрока своими ступенями (не по курсу), с даты; у KZT, UZS и AMD — целые';
COMMENT ON COLUMN offer_prices.offer_id IS 'Предложение';
COMMENT ON COLUMN offer_prices.currency IS 'Валюта — ISO 4217: RUB, KZT, BYN, UZS, AMD, EUR, GBP, SEK, USD, BRL, TRY, AED';
COMMENT ON COLUMN offer_prices.valid_from IS 'Действует с (по UTC)';
COMMENT ON COLUMN offer_prices.price IS 'Цена';

CREATE TABLE shop_rotations (
    day          date NOT NULL,
    slot         smallint NOT NULL,
    item_id      integer NOT NULL,
    price_runes  integer,
    price_silver integer,
    discount_pct smallint NOT NULL
);
COMMENT ON TABLE shop_rotations IS 'Витрина дня: слоты, предмет, цена и скидка; смена — в 00:00 UTC; на 7 дней после «сейчас» — назначенная';
COMMENT ON COLUMN shop_rotations.day IS 'День (UTC)';
COMMENT ON COLUMN shop_rotations.slot IS 'Слот витрины, 1–11';
COMMENT ON COLUMN shop_rotations.item_id IS 'Предмет';
COMMENT ON COLUMN shop_rotations.price_runes IS 'Цена в рунах со скидкой; NULL — за серебро';
COMMENT ON COLUMN shop_rotations.price_silver IS 'Цена в серебре со скидкой; NULL — за руны';
COMMENT ON COLUMN shop_rotations.discount_pct IS 'Скидка, %';

CREATE TABLE purchases (
    id               bigint NOT NULL,
    number           text NOT NULL,
    player_id        integer NOT NULL,
    offer_id         integer NOT NULL,
    channel          text NOT NULL,
    country_code     text NOT NULL,
    currency         text NOT NULL,
    amount           numeric(14,2) NOT NULL,
    method           text NOT NULL,
    idempotency_key  text NOT NULL,
    platform_receipt text,
    status           text NOT NULL,
    created_at       timestamptz NOT NULL,
    completed_at     timestamptz NOT NULL,
    refunded_at      timestamptz
);
COMMENT ON TABLE purchases IS 'Покупки за деньги: в веб-магазине игры (карта, СБП, электронный кошелёк) и на платформах (консоль, телефон — чек платформы); номер VG-…, ключ идемпотентности, статус';
COMMENT ON COLUMN purchases.id IS 'Покупка — по созданию';
COMMENT ON COLUMN purchases.number IS 'Номер покупки: VG- и 10 цифр';
COMMENT ON COLUMN purchases.player_id IS 'Игрок';
COMMENT ON COLUMN purchases.offer_id IS 'Предложение';
COMMENT ON COLUMN purchases.channel IS 'Канал: web — веб-магазин игры, platform — магазин платформы: web, platform';
COMMENT ON COLUMN purchases.country_code IS 'Страна игрока — ISO 3166-1 alpha-3';
COMMENT ON COLUMN purchases.currency IS 'Валюта — ISO 4217: RUB, KZT, BYN, UZS, AMD, EUR, GBP, SEK, USD, BRL, TRY, AED';
COMMENT ON COLUMN purchases.amount IS 'Сумма в валюте';
COMMENT ON COLUMN purchases.method IS 'Способ: card — карта, sbp — СБП (только рубли), wallet — электронный кошелёк, platform — магазин платформы: card, sbp, wallet, platform';
COMMENT ON COLUMN purchases.idempotency_key IS 'Ключ идемпотентности — 32 шестнадцатеричных знака';
COMMENT ON COLUMN purchases.platform_receipt IS 'Чек платформы; NULL — веб-магазин';
COMMENT ON COLUMN purchases.status IS 'Статус: succeeded — оплачена, failed — отказ, refunded — возвращена, chargeback — оспорена плательщиком: succeeded, failed, refunded, chargeback';
COMMENT ON COLUMN purchases.created_at IS 'Создана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN purchases.completed_at IS 'Завершена (оплачена или отказ) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN purchases.refunded_at IS 'Возврат или оспаривание; NULL — нет (в TSV — секунды Unix, UTC)';

CREATE TABLE ledger (
    id            bigint NOT NULL,
    player_id     integer NOT NULL,
    currency      text NOT NULL,
    amount        bigint NOT NULL,
    reason        text NOT NULL,
    ref_id        bigint NOT NULL,
    at            timestamptz NOT NULL,
    balance_after bigint NOT NULL
);
COMMENT ON TABLE ledger IS 'Журнал кошелька: каждое изменение серебра и рун — строка с причиной, ссылкой и остатком после; остаток = прежний остаток валюты игрока + сумма';
COMMENT ON COLUMN ledger.id IS 'Строка — по моменту';
COMMENT ON COLUMN ledger.player_id IS 'Игрок';
COMMENT ON COLUMN ledger.currency IS 'Валюта: silver — серебро, runes — руны: silver, runes';
COMMENT ON COLUMN ledger.amount IS 'Сумма со знаком';
COMMENT ON COLUMN ledger.reason IS 'Причина: purchase — покупка рун, shop — витрина, saga — «Сага» (покупка или награда дорожки), quest — задания дня, perk — набор месяца подписчику, refund — возврат покупки, chargeback — оспаривание, compensation — компенсация инцидента, nickname — смена ника, gift — подарок: purchase, shop, saga, quest, perk, refund, chargeback, compensation, nickname, gift';
COMMENT ON COLUMN ledger.ref_id IS 'Ссылка по причине: purchase, refund, chargeback — purchases.id; shop — items.id; saga — seasons.id; quest — matches.id; perk — perk_claims.id; compensation — incidents.id; nickname — nickname_changes.id; gift — игрок по другую сторону подарка';
COMMENT ON COLUMN ledger.at IS 'Момент (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN ledger.balance_after IS 'Остаток валюты после';

CREATE TABLE inventory (
    id          bigint NOT NULL,
    player_id   integer NOT NULL,
    item_id     integer NOT NULL,
    acquired_at timestamptz NOT NULL,
    source      text NOT NULL,
    ledger_id   bigint,
    revoked_at  timestamptz
);
COMMENT ON TABLE inventory IS 'Инвентарь: предмет у игрока, откуда (покупка — со строкой журнала, прочее — даром), отзыв';
COMMENT ON COLUMN inventory.id IS 'Строка — по моменту получения';
COMMENT ON COLUMN inventory.player_id IS 'Игрок';
COMMENT ON COLUMN inventory.item_id IS 'Предмет';
COMMENT ON COLUMN inventory.acquired_at IS 'Получен (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN inventory.source IS 'Источник: shop — витрина, bundle — набор за деньги, saga — дорожка «Саги», perk — набор месяца подписчику, starter — стартовый, event — награда события: shop, bundle, saga, perk, starter, event';
COMMENT ON COLUMN inventory.ledger_id IS 'Строка журнала покупки; NULL — даром';
COMMENT ON COLUMN inventory.revoked_at IS 'Отозван (набор оспорен плательщиком); NULL — у игрока (в TSV — секунды Unix, UTC)';

CREATE TABLE saga_progress (
    season_id integer NOT NULL,
    player_id integer NOT NULL,
    paid      text,
    level     smallint NOT NULL,
    xp        integer NOT NULL
);
COMMENT ON TABLE saga_progress IS '«Сага» — пропуск сезона: 60 уровней по 1 000 опыта, бесплатная и платная дорожки; уровень и опыт на конец сезона (у идущего — на срез)';
COMMENT ON COLUMN saga_progress.season_id IS 'Сезон';
COMMENT ON COLUMN saga_progress.player_id IS 'Игрок';
COMMENT ON COLUMN saga_progress.paid IS 'Платная дорожка: bought — куплена за 950 рун, perk — даром подписчику; NULL — только бесплатная: bought, perk';
COMMENT ON COLUMN saga_progress.level IS 'Уровень, 0–60';
COMMENT ON COLUMN saga_progress.xp IS 'Опыт за сезон';

-- ======================================================================
-- Честная игра: жалобы, сигналы античита, санкции

CREATE TABLE reports (
    id          bigint NOT NULL,
    reporter_id integer NOT NULL,
    target_id   integer NOT NULL,
    match_id    bigint NOT NULL,
    reason      text NOT NULL,
    reported_at timestamptz NOT NULL
);
COMMENT ON TABLE reports IS 'Жалобы игроков друг на друга после матча: только причина, текстов нет';
COMMENT ON COLUMN reports.id IS 'Жалоба — по моменту конца матча';
COMMENT ON COLUMN reports.reporter_id IS 'Кто жалуется';
COMMENT ON COLUMN reports.target_id IS 'На кого';
COMMENT ON COLUMN reports.match_id IS 'Матч';
COMMENT ON COLUMN reports.reason IS 'Причина: cheating, toxicity, afk, griefing, smurf';
COMMENT ON COLUMN reports.reported_at IS 'Когда (в TSV — секунды Unix, UTC)';

CREATE TABLE detections (
    id          bigint NOT NULL,
    player_id   integer NOT NULL,
    match_id    bigint,
    signal      text NOT NULL,
    strength    smallint NOT NULL,
    detected_at timestamptz NOT NULL
);
COMMENT ON TABLE detections IS 'Сигналы античита: игрок, матч, сигнал, сила 0–1000';
COMMENT ON COLUMN detections.id IS 'Сигнал — по моменту';
COMMENT ON COLUMN detections.player_id IS 'Игрок';
COMMENT ON COLUMN detections.match_id IS 'Матч; NULL — сигнал по входу (impossible_travel)';
COMMENT ON COLUMN detections.signal IS 'Сигнал: aim_snap — рывок прицела, speed — скорость, impossible_stat — невозможная статистика, macro — макрос, bot_pattern — поведение бота, impossible_travel — невозможное путешествие: aim_snap, speed, impossible_stat, macro, bot_pattern, impossible_travel';
COMMENT ON COLUMN detections.strength IS 'Сила сигнала, 0–1000';
COMMENT ON COLUMN detections.detected_at IS 'Когда (в TSV — секунды Unix, UTC)';

CREATE TABLE sanctions (
    id          bigint NOT NULL,
    player_id   integer NOT NULL,
    kind        text NOT NULL,
    reason      text NOT NULL,
    wave        smallint,
    issued_at   timestamptz NOT NULL,
    until       timestamptz,
    appealed_at timestamptz,
    revoked_at  timestamptz
);
COMMENT ON TABLE sanctions IS 'Санкции: предупреждения, немота в чате, запрет рейтинговых, блокировки (волной или точечно), блокировка платежей; обжалование и снятие';
COMMENT ON COLUMN sanctions.id IS 'Санкция — по выдаче';
COMMENT ON COLUMN sanctions.player_id IS 'Игрок';
COMMENT ON COLUMN sanctions.kind IS 'Вид: warning, chat_mute, ranked_ban, temp_ban, perm_ban, payment_lock';
COMMENT ON COLUMN sanctions.reason IS 'Причина: cheating, toxicity, afk, smurf, botting, fraud, chargeback';
COMMENT ON COLUMN sanctions.wave IS 'Волна банов (номер); NULL — точечно';
COMMENT ON COLUMN sanctions.issued_at IS 'Выдана (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN sanctions.until IS 'До (исключая); NULL — бессрочно (perm_ban, payment_lock) или без срока (warning) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN sanctions.appealed_at IS 'Обжалована; NULL — нет (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN sanctions.revoked_at IS 'Снята по обжалованию; NULL — нет (в TSV — секунды Unix, UTC)';

-- ======================================================================
-- Записи поединков: тики, команды, снимки, выстрелы

CREATE TABLE replay_ticks (
    match_id   bigint NOT NULL,
    tick       integer NOT NULL,
    round      smallint NOT NULL,
    x1         integer NOT NULL,
    y1         integer NOT NULL,
    hp1        smallint NOT NULL,
    x2         integer NOT NULL,
    y2         integer NOT NULL,
    hp2        smallint NOT NULL,
    state_hash bigint NOT NULL
);
COMMENT ON TABLE replay_ticks IS 'Тики записи поединка (20 мс): позиции обоих (см), здоровье, контрольная сумма состояния — FNV-1a 64 по байтам (tick, x1, y1, hp1, x2, y2, hp2), каждое — int32 little-endian; знаковое 64-битное';
COMMENT ON COLUMN replay_ticks.match_id IS 'Матч-поединок';
COMMENT ON COLUMN replay_ticks.tick IS 'Тик от начала матча (20 мс); паузы между раундами — без тиков';
COMMENT ON COLUMN replay_ticks.round IS 'Раунд, 1–3';
COMMENT ON COLUMN replay_ticks.x1 IS 'Позиция места 1 по x, см';
COMMENT ON COLUMN replay_ticks.y1 IS 'Позиция места 1 по y, см';
COMMENT ON COLUMN replay_ticks.hp1 IS 'Здоровье места 1';
COMMENT ON COLUMN replay_ticks.x2 IS 'Позиция места 2 по x, см';
COMMENT ON COLUMN replay_ticks.y2 IS 'Позиция места 2 по y, см';
COMMENT ON COLUMN replay_ticks.hp2 IS 'Здоровье места 2';
COMMENT ON COLUMN replay_ticks.state_hash IS 'Контрольная сумма состояния после тика';

CREATE TABLE replay_inputs (
    match_id     bigint NOT NULL,
    arrival      integer NOT NULL,
    seat         smallint NOT NULL,
    seq          integer NOT NULL,
    client_tick  integer NOT NULL,
    delivered_ms integer NOT NULL,
    applied_tick integer,
    outcome      text NOT NULL,
    move_x       smallint NOT NULL,
    move_y       smallint NOT NULL,
    aim_x        smallint,
    aim_y        smallint
);
COMMENT ON TABLE replay_inputs IS 'Команды клиентов в почтовом ящике сервера: применяется на первом тике не раньше доставки, старше 200 мс — истекает; порядок в тике — доставка, место, номер';
COMMENT ON COLUMN replay_inputs.match_id IS 'Матч-поединок';
COMMENT ON COLUMN replay_inputs.arrival IS 'Порядковый номер прихода на сервер (по доставке, месту, номеру)';
COMMENT ON COLUMN replay_inputs.seat IS 'Место: 1 или 2 (команда участника)';
COMMENT ON COLUMN replay_inputs.seq IS 'Номер команды клиента';
COMMENT ON COLUMN replay_inputs.client_tick IS 'Тик клиента при отправке';
COMMENT ON COLUMN replay_inputs.delivered_ms IS 'Доставлена, мс от начала матча';
COMMENT ON COLUMN replay_inputs.applied_tick IS 'Тик применения; NULL — не применена (истекла или повтор)';
COMMENT ON COLUMN replay_inputs.outcome IS 'Итог: applied — применена, expired — старше 200 мс, duplicate — повтор уже доставленной: applied, expired, duplicate';
COMMENT ON COLUMN replay_inputs.move_x IS 'Движение по x: −1, 0, 1 (10 см за тик)';
COMMENT ON COLUMN replay_inputs.move_y IS 'Движение по y: −1, 0, 1';
COMMENT ON COLUMN replay_inputs.aim_x IS 'Выстрел: промах прицела по x от соперника, каким его видел клиент, см; NULL — без выстрела';
COMMENT ON COLUMN replay_inputs.aim_y IS 'Выстрел: промах по y, см; NULL — без выстрела';

CREATE TABLE replay_snapshots (
    match_id    bigint NOT NULL,
    tick        integer NOT NULL,
    seat        smallint NOT NULL,
    received_ms integer
);
COMMENT ON TABLE replay_snapshots IS 'Снимки мира клиентам: тик отправки, получатель, получено — с потерей и перестановкой';
COMMENT ON COLUMN replay_snapshots.match_id IS 'Матч-поединок';
COMMENT ON COLUMN replay_snapshots.tick IS 'Тик отправки (каждый второй)';
COMMENT ON COLUMN replay_snapshots.seat IS 'Получатель — место 1 или 2';
COMMENT ON COLUMN replay_snapshots.received_ms IS 'Получен, мс от начала матча; NULL — потерян';

CREATE TABLE replay_shots (
    match_id             bigint NOT NULL,
    seat                 smallint NOT NULL,
    seq                  integer NOT NULL,
    client_tick          integer NOT NULL,
    server_tick          integer NOT NULL,
    rollback_ms          smallint NOT NULL,
    hit                  boolean NOT NULL,
    hit_without_rollback boolean NOT NULL
);
COMMENT ON TABLE replay_shots IS 'Выстрелы с откатом мира: попадание проверяется по позиции соперника на тике клиента; рядом — попал бы без отката (по позиции на тике сервера)';
COMMENT ON COLUMN replay_shots.match_id IS 'Матч-поединок';
COMMENT ON COLUMN replay_shots.seat IS 'Стрелок — место 1 или 2';
COMMENT ON COLUMN replay_shots.seq IS 'Номер команды выстрела';
COMMENT ON COLUMN replay_shots.client_tick IS 'Тик клиента — что видел стрелок';
COMMENT ON COLUMN replay_shots.server_tick IS 'Тик применения на сервере';
COMMENT ON COLUMN replay_shots.rollback_ms IS 'Откат: (server_tick − client_tick) × 20, мс';
COMMENT ON COLUMN replay_shots.hit IS 'Попал с откатом: промах прицела ≤ 50 см';
COMMENT ON COLUMN replay_shots.hit_without_rollback IS 'Попал бы без отката: точка прицела у позиции соперника на тике server_tick − 1 ≤ 50 см';

-- ======================================================================
-- Чат: матчи и кланы — реплики, быстрый чат, фильтр и немота

CREATE TABLE chat_messages (
    match_id  bigint NOT NULL,
    seq       smallint NOT NULL,
    player_id integer NOT NULL,
    team      smallint NOT NULL,
    channel   text NOT NULL,
    at        timestamptz NOT NULL,
    ms        smallint NOT NULL,
    language  text NOT NULL,
    text      text NOT NULL,
    filter    text NOT NULL,
    status    text NOT NULL,
    score     smallint
);
COMMENT ON TABLE chat_messages IS 'Чат матчей: реплики людей матча (боты не пишут) с начала до конца матча, у ушедшего — до ухода; набранный текст (team — своей команде, all — всем) и быстрый чат (фразы колеса и насмешки); фильтр по оценке классификатора, немота (chat_mute) глушит набранное, но не быстрый чат';
COMMENT ON COLUMN chat_messages.match_id IS 'Матч';
COMMENT ON COLUMN chat_messages.seq IS 'Номер строки в матче — по моменту, с 1';
COMMENT ON COLUMN chat_messages.player_id IS 'Автор — игрок матча (не бот)';
COMMENT ON COLUMN chat_messages.team IS 'Команда автора: 1 или 2';
COMMENT ON COLUMN chat_messages.channel IS 'Канал: team — набранное своей команде, all — набранное всем, quick_team и quick_all — фраза колеса быстрого чата или насмешка (своей команде, всем): team, all, quick_team, quick_all';
COMMENT ON COLUMN chat_messages.at IS 'Момент — по часам сервера матча: started_at ≤ at < ended_at, у ушедшего — раньше started_at + left_minute минут (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN chat_messages.ms IS 'Миллисекунды момента, 0–999';
COMMENT ON COLUMN chat_messages.language IS 'Язык клиента автора — ISO 639-1 (как players.language)';
COMMENT ON COLUMN chat_messages.text IS 'Текст. Мягкая грубость — выдуманным словарём мира как есть; тяжёлое и спам — только метками [оскорбление], [мат], [угроза], [дискриминация], [ссылка], [телефон] (настоящих слов, ссылок и номеров нет); не на русском — только gg, wp, glhf, ?, ok';
COMMENT ON COLUMN chat_messages.filter IS 'Фильтр: none — пропущено, masked — показано со звёздочками, blocked — не доставлено (оценка от 900, ссылка или телефон); быстрый чат и не русский текст не фильтруются: none, masked, blocked';
COMMENT ON COLUMN chat_messages.status IS 'Доставка: delivered — показано (как есть или со звёздочками), filtered — не доставлено фильтром, blocked_muted — набрано под немотой автора (видит только модерация): delivered, filtered, blocked_muted';
COMMENT ON COLUMN chat_messages.score IS 'Оценка классификатора токсичности, 0–1000 (masked — от 600, blocked — от 900); NULL — текст не на русском (классификатор понимает только русский)';

CREATE TABLE clan_messages (
    id         bigint NOT NULL,
    clan_id    integer NOT NULL,
    player_id  integer NOT NULL,
    session_id bigint NOT NULL,
    at         timestamptz NOT NULL,
    ms         smallint NOT NULL,
    language   text NOT NULL,
    text       text NOT NULL,
    filter     text NOT NULL,
    status     text NOT NULL,
    score      smallint
);
COMMENT ON TABLE clan_messages IS 'Чат кланов: пишет член клана в момент сообщения, внутри своей сессии, клан не распущен; фильтр и немота — как в чате матчей';
COMMENT ON COLUMN clan_messages.id IS 'Сообщение — по моменту';
COMMENT ON COLUMN clan_messages.clan_id IS 'Клан';
COMMENT ON COLUMN clan_messages.player_id IS 'Автор — член клана';
COMMENT ON COLUMN clan_messages.session_id IS 'Сессия автора, внутри которой сообщение';
COMMENT ON COLUMN clan_messages.at IS 'Момент (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN clan_messages.ms IS 'Миллисекунды момента, 0–999';
COMMENT ON COLUMN clan_messages.language IS 'Язык текста — ISO 639-1 (обычно язык клиента автора)';
COMMENT ON COLUMN clan_messages.text IS 'Текст — как в чате матчей (метки вместо тяжёлого и спама)';
COMMENT ON COLUMN clan_messages.filter IS 'Фильтр: none, masked, blocked — как в чате матчей: none, masked, blocked';
COMMENT ON COLUMN clan_messages.status IS 'Доставка: delivered, filtered, blocked_muted — как в чате матчей: delivered, filtered, blocked_muted';
COMMENT ON COLUMN clan_messages.score IS 'Оценка классификатора, 0–1000; NULL — текст не на русском';

-- ======================================================================
-- Модерация: сотрудники, дела по жалобам, фильтру, обжалованиям, античиту и платежам, журнал действий, проверки чеков платформ

CREATE TABLE moderators (
    id        integer NOT NULL,
    code      text NOT NULL,
    call_sign text NOT NULL,
    language  text NOT NULL,
    shift     text NOT NULL,
    hired_on  date NOT NULL,
    left_on   date
);
COMMENT ON TABLE moderators IS 'Модераторы: код, выдуманный позывной, язык, смена по Москве (утро 06–14, день 10–18, вечер 14–22, ночь 22–06), приняты и ушли';
COMMENT ON COLUMN moderators.id IS 'Сотрудник — по приёму';
COMMENT ON COLUMN moderators.code IS 'Код сотрудника';
COMMENT ON COLUMN moderators.call_sign IS 'Позывной в журнале (выдуманный)';
COMMENT ON COLUMN moderators.language IS 'Язык работы: ru — русский, en — английский (дела игроков не на русском — чаще ему): ru, en';
COMMENT ON COLUMN moderators.shift IS 'Смена по Москве: morning — 06–14, day — 10–18, evening — 14–22, night — 22–06: morning, day, evening, night';
COMMENT ON COLUMN moderators.hired_on IS 'Принят';
COMMENT ON COLUMN moderators.left_on IS 'Ушёл (последний день — накануне); NULL — работает';

CREATE TABLE moderation_cases (
    id           bigint NOT NULL,
    kind         text NOT NULL,
    player_id    integer NOT NULL,
    reason       text NOT NULL,
    opened_at    timestamptz NOT NULL,
    closed_at    timestamptz,
    outcome      text,
    decided_by   text,
    moderator_id integer,
    sanction_id  bigint,
    appeal_of    bigint,
    priority     smallint NOT NULL,
    reports      integer NOT NULL,
    evidence     jsonb NOT NULL
);
COMMENT ON TABLE moderation_cases IS 'Дела модерации: по жалобам (игрок × причина: открыто первой жалобой, закрыто санкцией на пороге или истекло через 7 суток без жалоб — повтор правила игры по выпущенным reports и sanctions), проактивные (фильтр не доставил строку чата), обжалования, античит (волны и сигналы), платежи; новых санкций нет — каждая санкция выпуска закрывает ровно одно дело';
COMMENT ON COLUMN moderation_cases.id IS 'Дело — по открытию';
COMMENT ON COLUMN moderation_cases.kind IS 'Вид: reports — по жалобам, proactive — проактивно по фильтру чата, appeal — обжалование санкции, anticheat — античит, payments — платежи: reports, proactive, appeal, anticheat, payments';
COMMENT ON COLUMN moderation_cases.player_id IS 'На кого дело';
COMMENT ON COLUMN moderation_cases.reason IS 'Причина: у reports — причина жалоб; у proactive — toxicity или spam; у appeal — причина санкции; у anticheat — cheating или botting; у payments — chargeback или fraud: cheating, toxicity, afk, griefing, smurf, spam, botting, fraud, chargeback';
COMMENT ON COLUMN moderation_cases.opened_at IS 'Открыто (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN moderation_cases.closed_at IS 'Закрыто; NULL — открыто на «сейчас» (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN moderation_cases.outcome IS 'Итог: actioned — санкция, expired — истекло без санкции, dismissed — отклонено, content_removed — строка скрыта (без санкции), overturned — санкция снята; NULL — открыто: actioned, expired, dismissed, content_removed, overturned';
COMMENT ON COLUMN moderation_cases.decided_by IS 'Кем решено: rule — правило порогов, moderator — человек, anticheat — волна или сигнал, payments — платёжный контроль; NULL — открыто: rule, moderator, anticheat, payments';
COMMENT ON COLUMN moderation_cases.moderator_id IS 'Модератор решения; NULL — решено автоматически или открыто';
COMMENT ON COLUMN moderation_cases.sanction_id IS 'Санкция: у actioned — выданная этим делом (выдана в момент закрытия), у appeal — обжалованная; NULL — без санкции';
COMMENT ON COLUMN moderation_cases.appeal_of IS 'У appeal — дело, чья санкция обжалована; иначе NULL';
COMMENT ON COLUMN moderation_cases.priority IS 'Приоритет очереди: 1 — угрозы, дискриминация и ссылки, 2 — обжалования, античит, платежи и прочий фильтр, 3 — жалобы на токсичность и нечестную игру, 4 — прочие жалобы';
COMMENT ON COLUMN moderation_cases.reports IS 'Жалоб в деле (у не reports — 0)';
COMMENT ON COLUMN moderation_cases.evidence IS 'Улика — компактный JSON одной строкой (ключи в постоянном порядке): у reports — последние жалобы с обстановкой (счёт, серия поражений, друзья ли, из одного ли клана) и у toxicity — строка чата; у proactive — строки чата; у appeal — санкция; у anticheat — сигналы; у payments — покупки и подарки';

CREATE TABLE case_reports (
    report_id bigint NOT NULL,
    case_id   bigint NOT NULL,
    position  integer NOT NULL,
    counted   boolean NOT NULL
);
COMMENT ON TABLE case_reports IS 'Жалобы в делах: каждая жалоба выпуска — ровно в одном деле reports';
COMMENT ON COLUMN case_reports.report_id IS 'Жалоба';
COMMENT ON COLUMN case_reports.case_id IS 'Дело';
COMMENT ON COLUMN case_reports.position IS 'Номер жалобы в деле, с 1 — по id жалобы';
COMMENT ON COLUMN case_reports.counted IS 'Учтена в пороге: среди жалоб за 7 суток, давших санкцию (у дел без санкции — f)';

CREATE TABLE moderation_actions (
    case_id      bigint NOT NULL,
    seq          smallint NOT NULL,
    at           timestamptz NOT NULL,
    action       text NOT NULL,
    actor        text NOT NULL,
    moderator_id integer,
    report_id    bigint,
    sanction_id  bigint,
    verdict      text,
    note         text
);
COMMENT ON TABLE moderation_actions IS 'Журнал дел: открыто, жалоба, порог, санкция, назначено, просмотрено, строка скрыта, отклонено, истекло, обжалование и снятие, выборочная проверка автоматических решений с вердиктом; кто, когда, заметка шаблоном';
COMMENT ON COLUMN moderation_actions.case_id IS 'Дело';
COMMENT ON COLUMN moderation_actions.seq IS 'Номер действия в деле, с 1 — по времени';
COMMENT ON COLUMN moderation_actions.at IS 'Когда (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN moderation_actions.action IS 'Действие: opened, report — жалоба, threshold — порог достигнут, sanction — санкция, assigned — взято модератором, reviewed — просмотрено, content_removed — строка скрыта, dismissed — отклонено, expired — истекло, appeal — санкция обжалована, overturned — снята, spot_check — выборочная проверка: opened, report, threshold, sanction, assigned, reviewed, content_removed, dismissed, expired, appeal, overturned, spot_check';
COMMENT ON COLUMN moderation_actions.actor IS 'Кто: rule — правило, moderator, anticheat, payments — платёжный контроль, player — сам игрок (обжалование): rule, moderator, anticheat, payments, player';
COMMENT ON COLUMN moderation_actions.moderator_id IS 'Модератор; NULL — не человек';
COMMENT ON COLUMN moderation_actions.report_id IS 'Жалоба (у report); иначе NULL';
COMMENT ON COLUMN moderation_actions.sanction_id IS 'Санкция (у sanction и overturned); иначе NULL';
COMMENT ON COLUMN moderation_actions.verdict IS 'Вердикт выборочной проверки: correct — верно, false_positive — наказан зря, too_lenient — слишком мягко; NULL — не проверка: correct, false_positive, too_lenient';
COMMENT ON COLUMN moderation_actions.note IS 'Заметка — шаблоном; NULL — без заметки';

CREATE TABLE receipt_checks (
    id          bigint NOT NULL,
    purchase_id bigint NOT NULL,
    receipt     text NOT NULL,
    checked_at  timestamptz NOT NULL,
    result      text NOT NULL,
    response    jsonb NOT NULL
);
COMMENT ON TABLE receipt_checks IS 'Проверки чеков платформ при покупке: чек — как purchases.platform_receipt, итог и ответ платформы (JSON двух форм — консоль и телефон); повтор клиента — already_consumed, отказ платежа — invalid; чек, погашенный дважды, — два valid';
COMMENT ON COLUMN receipt_checks.id IS 'Проверка — по моменту';
COMMENT ON COLUMN receipt_checks.purchase_id IS 'Покупка';
COMMENT ON COLUMN receipt_checks.receipt IS 'Чек платформы — как purchases.platform_receipt';
COMMENT ON COLUMN receipt_checks.checked_at IS 'Момент проверки (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN receipt_checks.result IS 'Итог: valid — чек верен и погашен, already_consumed — уже погашен (повтор клиента), invalid — неверен (платёж не прошёл): valid, already_consumed, invalid';
COMMENT ON COLUMN receipt_checks.response IS 'Ответ платформы — компактный JSON одной строкой: у консоли (CN-…) — snake_case, у телефона (MB-…) — camelCase и время в мс';
