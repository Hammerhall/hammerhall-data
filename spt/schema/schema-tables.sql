-- spt-data-v1 — таблицы. Сгенерировано из описания схемы; руками не править.
-- Порядок развёртывания: schema-tables.sql → загрузка TSV (COPY) → schema-constraints.sql.
-- Моменты — timestamptz; в TSV они — секунды Unix (UTC): загрузчик переводит to_timestamp(...).
-- Деньги — numeric(14,2), рубли; пустое поле TSV — NULL.
-- Сырые нагрузки — jsonb; в TSV они — компактный JSON одной строкой (без пробелов и обратной косой).

-- ======================================================================
-- Лига: соревнования, сезоны, стадионы, клубы, тренеры, судьи

CREATE TABLE competitions (
    id      integer NOT NULL,
    code    text NOT NULL,
    name_ru text NOT NULL,
    name_en text NOT NULL,
    kind    text NOT NULL,
    level   smallint
);
COMMENT ON TABLE competitions IS 'Соревнования лиги «Девять миров»: два дивизиона, кубок, Суперкубок и стыки';
COMMENT ON COLUMN competitions.id IS 'Соревнование';
COMMENT ON COLUMN competitions.code IS 'Код: asgard, midgard, cup, supercup, playoff';
COMMENT ON COLUMN competitions.name_ru IS 'Название по-русски';
COMMENT ON COLUMN competitions.name_en IS 'Название по-английски';
COMMENT ON COLUMN competitions.kind IS 'Вид: дивизион (league), кубок на выбывание (cup), Суперкубок (supercup), стыки (playoff): league, cup, supercup, playoff';
COMMENT ON COLUMN competitions.level IS 'Уровень дивизиона: 1 — «Асгард», 2 — «Мидгард»';

CREATE TABLE seasons (
    id             integer NOT NULL,
    competition_id integer NOT NULL,
    season         text NOT NULL,
    starts_on      date NOT NULL,
    ends_on        date NOT NULL,
    teams          smallint NOT NULL,
    rounds         smallint NOT NULL,
    points_win     smallint,
    points_draw    smallint,
    tiebreak       text,
    max_subs       smallint NOT NULL,
    sub_windows    smallint NOT NULL,
    extra_time     boolean NOT NULL,
    penalties      boolean NOT NULL,
    foreign_squad  smallint NOT NULL,
    foreign_field  smallint NOT NULL,
    promoted       smallint,
    relegated      smallint,
    playoff_places smallint
);
COMMENT ON TABLE seasons IS 'Сезоны соревнований: даты и правила — очки, порядок при равенстве, замены, лимит иностранцев, обмен между дивизионами';
COMMENT ON COLUMN seasons.id IS 'Сезон соревнования';
COMMENT ON COLUMN seasons.competition_id IS 'Соревнование';
COMMENT ON COLUMN seasons.season IS 'Сезон: 2025/26, 2026/27, 2027/28: 2025/26, 2026/27, 2027/28';
COMMENT ON COLUMN seasons.starts_on IS 'Первый день первого тура (местная дата)';
COMMENT ON COLUMN seasons.ends_on IS 'Последний день последнего тура или финала';
COMMENT ON COLUMN seasons.teams IS 'Участников';
COMMENT ON COLUMN seasons.rounds IS 'Туров (у кубка — стадий)';
COMMENT ON COLUMN seasons.points_win IS 'Очков за победу (у дивизионов)';
COMMENT ON COLUMN seasons.points_draw IS 'Очков за ничью (у дивизионов)';
COMMENT ON COLUMN seasons.tiebreak IS 'Порядок при равенстве очков через запятую: h2h_points, h2h_wins, h2h_goal_diff, h2h_goals — в личных встречах, затем wins, goal_diff, goals — во всех матчах';
COMMENT ON COLUMN seasons.max_subs IS 'Замен в основное время';
COMMENT ON COLUMN seasons.sub_windows IS 'Окон для замен в игре (перерывы не считаются)';
COMMENT ON COLUMN seasons.extra_time IS 'Дополнительное время при ничьей (кубок; у стыков — по сумме двух матчей)';
COMMENT ON COLUMN seasons.penalties IS 'Серия пенальти при ничьей';
COMMENT ON COLUMN seasons.foreign_squad IS 'Лимит иностранцев в заявке клуба';
COMMENT ON COLUMN seasons.foreign_field IS 'Лимит иностранцев на поле одновременно';
COMMENT ON COLUMN seasons.promoted IS 'Мест, поднимающихся напрямую (у «Мидгарда»)';
COMMENT ON COLUMN seasons.relegated IS 'Мест, вылетающих напрямую';
COMMENT ON COLUMN seasons.playoff_places IS 'Мест, играющих стыки';

CREATE TABLE stadiums (
    id        integer NOT NULL,
    name_ru   text NOT NULL,
    name_en   text NOT NULL,
    city_id   integer NOT NULL,
    latitude  numeric(9,6) NOT NULL,
    longitude numeric(9,6) NOT NULL,
    timezone  text NOT NULL,
    capacity  integer NOT NULL,
    turf      text NOT NULL,
    heated    boolean NOT NULL,
    opened    smallint NOT NULL
);
COMMENT ON TABLE stadiums IS 'Стадионы клубов: координаты, пояс, вместимость (сумма мест секторов), газон';
COMMENT ON COLUMN stadiums.id IS 'Стадион';
COMMENT ON COLUMN stadiums.name_ru IS 'Название по-русски';
COMMENT ON COLUMN stadiums.name_en IS 'Название по-английски';
COMMENT ON COLUMN stadiums.city_id IS 'Город — cities.id набора «Мир» (wld-data-v1), мягкая ссылка';
COMMENT ON COLUMN stadiums.latitude IS 'Широта, градусы';
COMMENT ON COLUMN stadiums.longitude IS 'Долгота, градусы';
COMMENT ON COLUMN stadiums.timezone IS 'Часовой пояс (IANA) — местное время матча';
COMMENT ON COLUMN stadiums.capacity IS 'Вместимость: сумма мест всех секторов';
COMMENT ON COLUMN stadiums.turf IS 'Газон: natural — натуральный, hybrid — гибридный, artificial — искусственный: natural, hybrid, artificial';
COMMENT ON COLUMN stadiums.heated IS 'Подогрев поля';
COMMENT ON COLUMN stadiums.opened IS 'Год открытия';

CREATE TABLE stadium_sectors (
    id            integer NOT NULL,
    stadium_id    integer NOT NULL,
    code          text NOT NULL,
    stand         text NOT NULL,
    kind          text NOT NULL,
    gate          text NOT NULL,
    row_count     smallint NOT NULL,
    seats_per_row smallint NOT NULL
);
COMMENT ON TABLE stadium_sectors IS 'Секторы стадиона: трибуна, вид, ворота, ряды и места в ряду';
COMMENT ON COLUMN stadium_sectors.id IS 'Сектор';
COMMENT ON COLUMN stadium_sectors.stadium_id IS 'Стадион';
COMMENT ON COLUMN stadium_sectors.code IS 'Номер сектора на стадионе, например A3';
COMMENT ON COLUMN stadium_sectors.stand IS 'Трибуна: west — западная (главная), east — восточная, north, south — за воротами: west, east, north, south';
COMMENT ON COLUMN stadium_sectors.kind IS 'Вид: center — центр, behind_goal — за воротами, away — гостевой, vip: center, behind_goal, away, vip';
COMMENT ON COLUMN stadium_sectors.gate IS 'Ворота входа на стадион для сектора';
COMMENT ON COLUMN stadium_sectors.row_count IS 'Рядов';
COMMENT ON COLUMN stadium_sectors.seats_per_row IS 'Мест в ряду';

CREATE TABLE clubs (
    id         integer NOT NULL,
    name_ru    text NOT NULL,
    name_en    text NOT NULL,
    city_id    integer NOT NULL,
    founded    smallint NOT NULL,
    stadium_id integer NOT NULL
);
COMMENT ON TABLE clubs IS 'Клубы лиги за окно: 34 на старте и 4, пришедшие снизу; названия — звери, оружие и кузнецы скандинавских мифов';
COMMENT ON COLUMN clubs.id IS 'Клуб';
COMMENT ON COLUMN clubs.name_ru IS 'Название по-русски';
COMMENT ON COLUMN clubs.name_en IS 'Название латиницей';
COMMENT ON COLUMN clubs.city_id IS 'Город — cities.id набора «Мир» (wld-data-v1), мягкая ссылка';
COMMENT ON COLUMN clubs.founded IS 'Год основания';
COMMENT ON COLUMN clubs.stadium_id IS 'Домашний стадион';

CREATE TABLE coaches (
    id            integer NOT NULL,
    first_name    text NOT NULL,
    last_name     text NOT NULL,
    first_name_en text NOT NULL,
    last_name_en  text NOT NULL,
    birth_date    date NOT NULL,
    country_code  text NOT NULL
);
COMMENT ON TABLE coaches IS 'Главные тренеры';
COMMENT ON COLUMN coaches.id IS 'Тренер';
COMMENT ON COLUMN coaches.first_name IS 'Имя';
COMMENT ON COLUMN coaches.last_name IS 'Фамилия';
COMMENT ON COLUMN coaches.first_name_en IS 'Имя латиницей';
COMMENT ON COLUMN coaches.last_name_en IS 'Фамилия латиницей';
COMMENT ON COLUMN coaches.birth_date IS 'Дата рождения';
COMMENT ON COLUMN coaches.country_code IS 'Гражданство — ISO 3166-1 alpha-3 (countries.code набора «Мир»)';

CREATE TABLE coach_spells (
    id         integer NOT NULL,
    coach_id   integer NOT NULL,
    club_id    integer NOT NULL,
    started_on date NOT NULL,
    ended_on   date,
    end_reason text
);
COMMENT ON TABLE coach_spells IS 'Сроки тренеров в клубах: назначение, уход и его причина';
COMMENT ON COLUMN coach_spells.id IS 'Срок';
COMMENT ON COLUMN coach_spells.coach_id IS 'Тренер';
COMMENT ON COLUMN coach_spells.club_id IS 'Клуб';
COMMENT ON COLUMN coach_spells.started_on IS 'Назначен';
COMMENT ON COLUMN coach_spells.ended_on IS 'Ушёл (последний день); пусто — работает на «сейчас»';
COMMENT ON COLUMN coach_spells.end_reason IS 'Причина ухода: sacked — отставка, resigned — сам, contract_end — истёк договор: sacked, resigned, contract_end';

CREATE TABLE referees (
    id         integer NOT NULL,
    first_name text NOT NULL,
    last_name  text NOT NULL,
    birth_year smallint NOT NULL,
    category   text NOT NULL,
    city_id    integer NOT NULL
);
COMMENT ON TABLE referees IS 'Судьи матчей';
COMMENT ON COLUMN referees.id IS 'Судья';
COMMENT ON COLUMN referees.first_name IS 'Имя';
COMMENT ON COLUMN referees.last_name IS 'Фамилия';
COMMENT ON COLUMN referees.birth_year IS 'Год рождения';
COMMENT ON COLUMN referees.category IS 'Категория: fifa — международная, national — всероссийская, first — первая: fifa, national, first';
COMMENT ON COLUMN referees.city_id IS 'Город — cities.id набора «Мир» (wld-data-v1), мягкая ссылка';

-- ======================================================================
-- Игроки: контракты, переходы, заявки, травмы, дисквалификации

CREATE TABLE players (
    id            integer NOT NULL,
    first_name    text NOT NULL,
    last_name     text NOT NULL,
    first_name_en text NOT NULL,
    last_name_en  text NOT NULL,
    birth_date    date NOT NULL,
    country_code  text NOT NULL,
    position      text NOT NULL,
    foot          text NOT NULL,
    height_cm     smallint NOT NULL
);
COMMENT ON TABLE players IS 'Игроки, побывавшие в заявках клубов лиги за окно (выдуманы)';
COMMENT ON COLUMN players.id IS 'Игрок — по появлению в лиге';
COMMENT ON COLUMN players.first_name IS 'Имя';
COMMENT ON COLUMN players.last_name IS 'Фамилия';
COMMENT ON COLUMN players.first_name_en IS 'Имя латиницей';
COMMENT ON COLUMN players.last_name_en IS 'Фамилия латиницей';
COMMENT ON COLUMN players.birth_date IS 'Дата рождения';
COMMENT ON COLUMN players.country_code IS 'Гражданство — ISO 3166-1 alpha-3 (countries.code набора «Мир»)';
COMMENT ON COLUMN players.position IS 'Амплуа: GK — вратарь, DF — защитник, MF — полузащитник, FW — нападающий: GK, DF, MF, FW';
COMMENT ON COLUMN players.foot IS 'Ведущая нога: right, left, both';
COMMENT ON COLUMN players.height_cm IS 'Рост, см';

CREATE TABLE contracts (
    id            integer NOT NULL,
    player_id     integer NOT NULL,
    club_id       integer NOT NULL,
    kind          text NOT NULL,
    starts_on     date NOT NULL,
    ends_on       date NOT NULL,
    terminated_on date
);
COMMENT ON TABLE contracts IS 'Контракты игроков: основной или аренда; досрочный конец — переход, аренда, продление, расторжение';
COMMENT ON COLUMN contracts.id IS 'Контракт';
COMMENT ON COLUMN contracts.player_id IS 'Игрок';
COMMENT ON COLUMN contracts.club_id IS 'Клуб';
COMMENT ON COLUMN contracts.kind IS 'Вид: main — основной, loan — аренда: main, loan';
COMMENT ON COLUMN contracts.starts_on IS 'Начало';
COMMENT ON COLUMN contracts.ends_on IS 'Конец по договору (последний день)';
COMMENT ON COLUMN contracts.terminated_on IS 'Закончился раньше (последний день)';

CREATE TABLE transfers (
    id           integer NOT NULL,
    player_id    integer NOT NULL,
    from_club_id integer,
    to_club_id   integer,
    at           timestamptz NOT NULL,
    kind         text NOT NULL,
    fee          numeric(14,2)
);
COMMENT ON TABLE transfers IS 'Переходы: откуда и куда (вне лиги — пусто), момент, вид, сумма; в окне регистрации, кроме свободных агентов';
COMMENT ON COLUMN transfers.id IS 'Переход — по моменту';
COMMENT ON COLUMN transfers.player_id IS 'Игрок';
COMMENT ON COLUMN transfers.from_club_id IS 'Из клуба; пусто — из-за пределов лиги';
COMMENT ON COLUMN transfers.to_club_id IS 'В клуб; пусто — за пределы лиги';
COMMENT ON COLUMN transfers.at IS 'Момент регистрации перехода (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN transfers.kind IS 'Вид: transfer — переход, loan — аренда, loan_return — возврат из аренды, free_agent — свободный агент: transfer, loan, loan_return, free_agent';
COMMENT ON COLUMN transfers.fee IS 'Сумма, ₽ (у перехода и аренды за плату)';

CREATE TABLE registrations (
    id              integer NOT NULL,
    player_id       integer NOT NULL,
    club_id         integer NOT NULL,
    season_id       integer NOT NULL,
    shirt_no        smallint NOT NULL,
    registered_on   date NOT NULL,
    deregistered_on date,
    foreign_player  boolean NOT NULL
);
COMMENT ON TABLE registrations IS 'Заявки клубов на сезон: игрок в заявке с — по (полуинтервал [registered_on, deregistered_on)); в каждый момент игрок — в одной заявке';
COMMENT ON COLUMN registrations.id IS 'Запись заявки';
COMMENT ON COLUMN registrations.player_id IS 'Игрок';
COMMENT ON COLUMN registrations.club_id IS 'Клуб';
COMMENT ON COLUMN registrations.season_id IS 'Сезон дивизиона клуба';
COMMENT ON COLUMN registrations.shirt_no IS 'Номер';
COMMENT ON COLUMN registrations.registered_on IS 'В заявке с';
COMMENT ON COLUMN registrations.deregistered_on IS 'Снят с заявки (с этого дня не в заявке); пусто — в заявке до конца сезона';
COMMENT ON COLUMN registrations.foreign_player IS 'Иностранец — в лимите';

CREATE TABLE injuries (
    id            integer NOT NULL,
    player_id     integer NOT NULL,
    match_id      integer,
    started_on    date NOT NULL,
    kind          text NOT NULL,
    expected_days smallint NOT NULL,
    returned_on   date
);
COMMENT ON TABLE injuries IS 'Травмы: в матче или на тренировке, вид, прогноз и возвращение';
COMMENT ON COLUMN injuries.id IS 'Травма — по началу';
COMMENT ON COLUMN injuries.player_id IS 'Игрок';
COMMENT ON COLUMN injuries.match_id IS 'Матч, в котором получена; пусто — тренировка';
COMMENT ON COLUMN injuries.started_on IS 'Получена';
COMMENT ON COLUMN injuries.kind IS 'Вид: muscle — мышцы, ligament — связки, fracture — перелом, concussion — сотрясение, bruise — ушиб, illness — болезнь: muscle, ligament, fracture, concussion, bruise, illness';
COMMENT ON COLUMN injuries.expected_days IS 'Прогноз, дней';
COMMENT ON COLUMN injuries.returned_on IS 'Вернулся (первый день в строю); пусто — лечится на «сейчас»';

CREATE TABLE suspensions (
    id         integer NOT NULL,
    player_id  integer NOT NULL,
    reason     text NOT NULL,
    match_id   integer,
    decided_on date NOT NULL,
    matches    smallint NOT NULL
);
COMMENT ON TABLE suspensions IS 'Дисквалификации: за удаление, за перебор жёлтых, решение КДК; отбываются в матчах того же турнира';
COMMENT ON COLUMN suspensions.id IS 'Дисквалификация — по решению';
COMMENT ON COLUMN suspensions.player_id IS 'Игрок';
COMMENT ON COLUMN suspensions.reason IS 'Причина: red — удаление (и вторая жёлтая), yellows — перебор жёлтых, committee — решение КДК: red, yellows, committee';
COMMENT ON COLUMN suspensions.match_id IS 'Матч, где заработана; у КДК — матч, по которому решение';
COMMENT ON COLUMN suspensions.decided_on IS 'Решение';
COMMENT ON COLUMN suspensions.matches IS 'Матчей пропустить';

CREATE TABLE suspension_matches (
    suspension_id integer NOT NULL,
    match_id      integer NOT NULL
);
COMMENT ON TABLE suspension_matches IS 'Матчи, которые игрок пропускает по дисквалификации';
COMMENT ON COLUMN suspension_matches.suspension_id IS 'Дисквалификация';
COMMENT ON COLUMN suspension_matches.match_id IS 'Матч клуба, пропущенный игроком';

-- ======================================================================
-- Матчи: туры, расписание, составы, таблица, санкции, поездки

CREATE TABLE rounds (
    id        integer NOT NULL,
    season_id integer NOT NULL,
    no        smallint NOT NULL,
    stage     text NOT NULL,
    starts_on date NOT NULL,
    ends_on   date NOT NULL
);
COMMENT ON TABLE rounds IS 'Туры дивизионов и стадии кубка, Суперкубка и стыков: окно дат';
COMMENT ON COLUMN rounds.id IS 'Тур';
COMMENT ON COLUMN rounds.season_id IS 'Сезон соревнования';
COMMENT ON COLUMN rounds.no IS 'Номер тура (стадии) в сезоне';
COMMENT ON COLUMN rounds.stage IS 'Стадия: round — тур дивизиона; кубок — prelim, r32 (1/16), r16, qf, sf, final; supercup; стыки — leg1, leg2: round, prelim, r32, r16, qf, sf, final, supercup, leg1, leg2';
COMMENT ON COLUMN rounds.starts_on IS 'Первый день окна';
COMMENT ON COLUMN rounds.ends_on IS 'Последний день окна';

CREATE TABLE matches (
    id            integer NOT NULL,
    round_id      integer NOT NULL,
    home_club_id  integer NOT NULL,
    away_club_id  integer NOT NULL,
    stadium_id    integer NOT NULL,
    referee_id    integer,
    scheduled_on  date NOT NULL,
    scheduled_at  timestamptz,
    started_at    timestamptz,
    status        text NOT NULL,
    home_goals    smallint,
    away_goals    smallint,
    home_goals_ht smallint,
    away_goals_ht smallint,
    home_goals_et smallint,
    away_goals_et smallint,
    home_pens     smallint,
    away_pens     smallint,
    added_1h      smallint,
    added_2h      smallint,
    attendance    integer,
    closed_doors  boolean NOT NULL,
    neutral       boolean NOT NULL,
    temperature_c numeric(3,1),
    precipitation text,
    wind_ms       numeric(3,1),
    pitch         text
);
COMMENT ON TABLE matches IS 'Матчи: тур, хозяева и гости, стадион, судья, начало (план и факт), статус, счёт (официальный, по таймам, дополнительное время, пенальти), зрители, погода';
COMMENT ON COLUMN matches.id IS 'Матч — по первоначальной дате';
COMMENT ON COLUMN matches.round_id IS 'Тур или стадия';
COMMENT ON COLUMN matches.home_club_id IS 'Хозяева (у нейтрального поля — первый по жребию)';
COMMENT ON COLUMN matches.away_club_id IS 'Гости';
COMMENT ON COLUMN matches.stadium_id IS 'Стадион';
COMMENT ON COLUMN matches.referee_id IS 'Главный судья; пусто — ещё не назначен';
COMMENT ON COLUMN matches.scheduled_on IS 'Дата матча (местная, у стадиона)';
COMMENT ON COLUMN matches.scheduled_at IS 'Начало по расписанию; пусто — время ещё не назначено (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN matches.started_at IS 'Фактическое начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN matches.status IS 'Статус: scheduled — впереди, played — сыгран, postponed — перенесён без новой даты, awarded — техническое поражение: scheduled, played, postponed, awarded';
COMMENT ON COLUMN matches.home_goals IS 'Голы хозяев — официальный счёт (с дополнительным временем, без серии пенальти; при техническом поражении — 3:0 или 0:3)';
COMMENT ON COLUMN matches.away_goals IS 'Голы гостей — официальный счёт';
COMMENT ON COLUMN matches.home_goals_ht IS 'Голы хозяев в первом тайме';
COMMENT ON COLUMN matches.away_goals_ht IS 'Голы гостей в первом тайме';
COMMENT ON COLUMN matches.home_goals_et IS 'Голы хозяев в дополнительное время (если играли)';
COMMENT ON COLUMN matches.away_goals_et IS 'Голы гостей в дополнительное время';
COMMENT ON COLUMN matches.home_pens IS 'Серия пенальти: забили хозяева';
COMMENT ON COLUMN matches.away_pens IS 'Серия пенальти: забили гости';
COMMENT ON COLUMN matches.added_1h IS 'Добавлено к первому тайму, минут';
COMMENT ON COLUMN matches.added_2h IS 'Добавлено ко второму тайму, минут';
COMMENT ON COLUMN matches.attendance IS 'Зрителей (официально; в full — число проходов ok)';
COMMENT ON COLUMN matches.closed_doors IS 'Без зрителей (санкция)';
COMMENT ON COLUMN matches.neutral IS 'Нейтральное поле';
COMMENT ON COLUMN matches.temperature_c IS 'Температура к началу, °C';
COMMENT ON COLUMN matches.precipitation IS 'Осадки: none, rain, snow: none, rain, snow';
COMMENT ON COLUMN matches.wind_ms IS 'Ветер, м/с';
COMMENT ON COLUMN matches.pitch IS 'Поле: good — хорошее, wet — мокрое, heavy — тяжёлое, frozen — промёрзшее: good, wet, heavy, frozen';

CREATE TABLE schedule_changes (
    id         integer NOT NULL,
    match_id   integer NOT NULL,
    changed_at timestamptz NOT NULL,
    kind       text NOT NULL,
    old_at     timestamptz,
    new_at     timestamptz
);
COMMENT ON TABLE schedule_changes IS 'Журнал календаря: назначено время, перенос (ТВ, погода, кубок), отложен без даты';
COMMENT ON COLUMN schedule_changes.id IS 'Запись — по моменту';
COMMENT ON COLUMN schedule_changes.match_id IS 'Матч';
COMMENT ON COLUMN schedule_changes.changed_at IS 'Когда объявлено (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN schedule_changes.kind IS 'Вид: time_set — назначено время, tv — перенос по ТВ, weather — перенос из-за погоды, cup — перенос из-за кубка, postponed — отложен без новой даты: time_set, tv, weather, cup, postponed';
COMMENT ON COLUMN schedule_changes.old_at IS 'Прежнее начало; пусто — время не было назначено (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN schedule_changes.new_at IS 'Новое начало; пусто — без новой даты (в TSV — секунды Unix, UTC)';

CREATE TABLE squads (
    match_id   integer NOT NULL,
    player_id  integer NOT NULL,
    club_id    integer NOT NULL,
    shirt_no   smallint NOT NULL,
    position   text NOT NULL,
    role       text NOT NULL,
    captain    boolean NOT NULL,
    on_minute  smallint,
    off_minute smallint,
    minutes    smallint NOT NULL,
    rating     numeric(3,1)
);
COMMENT ON TABLE squads IS 'Заявки на матч: старт или запас, капитан, вышел и ушёл (минута игры), сыграл минут, оценка за матч';
COMMENT ON COLUMN squads.match_id IS 'Матч';
COMMENT ON COLUMN squads.player_id IS 'Игрок';
COMMENT ON COLUMN squads.club_id IS 'Клуб';
COMMENT ON COLUMN squads.shirt_no IS 'Номер';
COMMENT ON COLUMN squads.position IS 'Позиция в матче: GK, DF, MF, FW';
COMMENT ON COLUMN squads.role IS 'start — в старте, bench — в запасе: start, bench';
COMMENT ON COLUMN squads.captain IS 'Капитан';
COMMENT ON COLUMN squads.on_minute IS 'Вышел на поле, минута игры (у стартовых — 0)';
COMMENT ON COLUMN squads.off_minute IS 'Ушёл с поля (замена, удаление), минута игры; пусто — до конца';
COMMENT ON COLUMN squads.minutes IS 'Сыграл минут: от выхода до ухода; длительность матча — 90 или 120';
COMMENT ON COLUMN squads.rating IS 'Оценка за матч по событиям, 3,0–10,0 (у сыгравших от 15 минут)';

CREATE TABLE standings (
    round_id        integer NOT NULL,
    club_id         integer NOT NULL,
    place           smallint NOT NULL,
    played          smallint NOT NULL,
    won             smallint NOT NULL,
    drawn           smallint NOT NULL,
    lost            smallint NOT NULL,
    goals_for       smallint NOT NULL,
    goals_against   smallint NOT NULL,
    points_deducted smallint NOT NULL,
    points          smallint NOT NULL
);
COMMENT ON TABLE standings IS 'Официальная таблица дивизиона после каждого тура: игры, победы, ничьи, поражения, мячи, снятые очки, очки, место';
COMMENT ON COLUMN standings.round_id IS 'Тур';
COMMENT ON COLUMN standings.club_id IS 'Клуб';
COMMENT ON COLUMN standings.place IS 'Место';
COMMENT ON COLUMN standings.played IS 'Игр';
COMMENT ON COLUMN standings.won IS 'Побед';
COMMENT ON COLUMN standings.drawn IS 'Ничьих';
COMMENT ON COLUMN standings.lost IS 'Поражений';
COMMENT ON COLUMN standings.goals_for IS 'Забито';
COMMENT ON COLUMN standings.goals_against IS 'Пропущено';
COMMENT ON COLUMN standings.points_deducted IS 'Снято очков';
COMMENT ON COLUMN standings.points IS 'Очки: 3 за победу, 1 за ничью, минус снятые';

CREATE TABLE sanctions (
    id         integer NOT NULL,
    club_id    integer NOT NULL,
    season_id  integer NOT NULL,
    match_id   integer,
    kind       text NOT NULL,
    points     smallint,
    reason     text NOT NULL,
    decided_at timestamptz NOT NULL
);
COMMENT ON TABLE sanctions IS 'Санкции: снятие очков, техническое поражение, матч без зрителей';
COMMENT ON COLUMN sanctions.id IS 'Санкция — по решению';
COMMENT ON COLUMN sanctions.club_id IS 'Клуб';
COMMENT ON COLUMN sanctions.season_id IS 'Сезон соревнования';
COMMENT ON COLUMN sanctions.match_id IS 'Матч: технического поражения или без зрителей';
COMMENT ON COLUMN sanctions.kind IS 'Вид: points_deduction, technical_defeat, closed_doors';
COMMENT ON COLUMN sanctions.points IS 'Снято очков';
COMMENT ON COLUMN sanctions.reason IS 'Причина: debt — долг, ineligible_player — игрок не имел права играть, fan_misconduct — поведение болельщиков, pyrotechnics — пиротехника: debt, ineligible_player, fan_misconduct, pyrotechnics';
COMMENT ON COLUMN sanctions.decided_at IS 'Решение (в TSV — секунды Unix, UTC)';

CREATE TABLE team_trips (
    id           integer NOT NULL,
    match_id     integer NOT NULL,
    club_id      integer NOT NULL,
    direction    text NOT NULL,
    mode         text NOT NULL,
    flight_id    integer,
    from_city_id integer NOT NULL,
    to_city_id   integer NOT NULL,
    departs_at   timestamptz NOT NULL,
    arrives_at   timestamptz NOT NULL,
    people       smallint NOT NULL
);
COMMENT ON TABLE team_trips IS 'Выезды команд на матчи и обратно: вид, рейс авиа (мягкая ссылка), вылет и прилёт, человек; с 01.10.2025';
COMMENT ON COLUMN team_trips.id IS 'Поездка — по отправлению';
COMMENT ON COLUMN team_trips.match_id IS 'Матч';
COMMENT ON COLUMN team_trips.club_id IS 'Клуб';
COMMENT ON COLUMN team_trips.direction IS 'out — на матч, back — обратно: out, back';
COMMENT ON COLUMN team_trips.mode IS 'Вид: flight — рейс авиа, charter — чартер, train — поезд, bus — автобус: flight, charter, train, bus';
COMMENT ON COLUMN team_trips.flight_id IS 'Рейс — flights.flight_id набора авиа (air-data-v1), мягкая ссылка';
COMMENT ON COLUMN team_trips.from_city_id IS 'Откуда — cities.id набора «Мир»';
COMMENT ON COLUMN team_trips.to_city_id IS 'Куда — cities.id набора «Мир»';
COMMENT ON COLUMN team_trips.departs_at IS 'Отправление (у рейса — фактический вылет, если есть, иначе по расписанию) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN team_trips.arrives_at IS 'Прибытие (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN team_trips.people IS 'Человек: игроки и штаб';

-- ======================================================================
-- События матча: протокол, удары, лента поставщиков

CREATE TABLE match_events (
    match_id    integer NOT NULL,
    seq         integer NOT NULL,
    period      smallint NOT NULL,
    period_ms   integer NOT NULL,
    occurred_at timestamptz NOT NULL,
    occurred_ms smallint NOT NULL,
    received_at timestamptz NOT NULL,
    received_ms smallint NOT NULL,
    club_id     integer,
    player_id   integer,
    kind        text NOT NULL,
    outcome     text,
    x           numeric(4,1),
    y           numeric(4,1),
    end_x       numeric(4,1),
    end_y       numeric(4,1),
    player2_id  integer,
    related_seq integer
);
COMMENT ON TABLE match_events IS 'Протокол матча потоком: каждое событие — период, миллисекунды от начала периода, момент события и момент получения, клуб, игрок, вид, исход, координаты (метры, поле 105 × 68, x — от своих ворот к чужим у команды события)';
COMMENT ON COLUMN match_events.match_id IS 'Матч';
COMMENT ON COLUMN match_events.seq IS 'Номер события в матче — по времени события';
COMMENT ON COLUMN match_events.period IS 'Период: 1, 2 — таймы, 3, 4 — дополнительное время, 5 — серия пенальти';
COMMENT ON COLUMN match_events.period_ms IS 'Миллисекунды от начала периода';
COMMENT ON COLUMN match_events.occurred_at IS 'Момент события, секунды (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN match_events.occurred_ms IS 'Момент события, миллисекунды';
COMMENT ON COLUMN match_events.received_at IS 'Момент получения в протоколе (бывает позже и не по порядку), секунды (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN match_events.received_ms IS 'Момент получения, миллисекунды';
COMMENT ON COLUMN match_events.club_id IS 'Клуб события; пусто — у начала и конца периода';
COMMENT ON COLUMN match_events.player_id IS 'Игрок';
COMMENT ON COLUMN match_events.kind IS 'Вид события: pass, carry, shot, goal, own_goal, foul, yellow, second_yellow, red, substitution, corner, free_kick, throw_in, goal_kick, offside, tackle, interception, clearance, save, var, period_start, period_end';
COMMENT ON COLUMN match_events.outcome IS 'Исход: у передачи — complete/incomplete, у удара — goal, saved, blocked, off_target, post, own_goal, cancelled; у отбора — won/lost; у VAR — goal_cancelled, penalty_awarded, no_change: complete, incomplete, goal, saved, blocked, off_target, post, own_goal, cancelled, won, lost, goal_cancelled, penalty_awarded, no_change';
COMMENT ON COLUMN match_events.x IS 'Начало: x, м';
COMMENT ON COLUMN match_events.y IS 'Начало: y, м';
COMMENT ON COLUMN match_events.end_x IS 'Конец (передача, ведение, удар): x, м';
COMMENT ON COLUMN match_events.end_y IS 'Конец: y, м';
COMMENT ON COLUMN match_events.player2_id IS 'Второй игрок: адресат передачи, вышедший на замену, автор голевой передачи';
COMMENT ON COLUMN match_events.related_seq IS 'Связанное событие: у гола — удар, у удара — голевая передача, у VAR — проверенное, у карточки — фол';

CREATE TABLE shots (
    match_id      integer NOT NULL,
    seq           integer NOT NULL,
    body_part     text NOT NULL,
    situation     text NOT NULL,
    distance_m    numeric(4,1) NOT NULL,
    angle_deg     numeric(4,1) NOT NULL,
    xg            numeric(4,3) NOT NULL,
    outcome       text NOT NULL,
    goalkeeper_id integer
);
COMMENT ON TABLE shots IS 'Удары: часть тела, розыгрыш, расстояние и угол, xG учебной модели, исход, вратарь';
COMMENT ON COLUMN shots.match_id IS 'Матч';
COMMENT ON COLUMN shots.seq IS 'Событие удара';
COMMENT ON COLUMN shots.body_part IS 'Часть тела: right_foot, left_foot, head, other';
COMMENT ON COLUMN shots.situation IS 'Розыгрыш: open_play — игра, counter — контратака, set_piece — стандарт, penalty — пенальти (и серия): open_play, counter, set_piece, penalty';
COMMENT ON COLUMN shots.distance_m IS 'Расстояние до центра ворот, м';
COMMENT ON COLUMN shots.angle_deg IS 'Угол обзора ворот, градусы';
COMMENT ON COLUMN shots.xg IS 'Ожидаемые голы (xG) учебной модели, три знака';
COMMENT ON COLUMN shots.outcome IS 'Исход: goal, saved, blocked, off_target, post, own_goal, cancelled';
COMMENT ON COLUMN shots.goalkeeper_id IS 'Вратарь соперника на поле';

CREATE TABLE feed_messages (
    id                bigint NOT NULL,
    provider          text NOT NULL,
    provider_event_id text NOT NULL,
    match_id          integer NOT NULL,
    action            text NOT NULL,
    kind              text NOT NULL,
    minute            smallint NOT NULL,
    stoppage          smallint,
    club_id           integer,
    player_id         integer,
    sent_at           timestamptz NOT NULL,
    sent_ms           smallint NOT NULL,
    received_at       timestamptz NOT NULL,
    received_ms       smallint NOT NULL
);
COMMENT ON TABLE feed_messages IS 'Лента ключевых событий от двух выдуманных поставщиков: свой номер события, действие (new, update, delete), минута, игрок, отправлено и получено; дубли, опоздания, нарушенный порядок, поправки';
COMMENT ON COLUMN feed_messages.id IS 'Сообщение — по моменту получения';
COMMENT ON COLUMN feed_messages.provider IS 'Поставщик данных: runa, skald: runa, skald';
COMMENT ON COLUMN feed_messages.provider_event_id IS 'Номер события у поставщика';
COMMENT ON COLUMN feed_messages.match_id IS 'Матч';
COMMENT ON COLUMN feed_messages.action IS 'Действие: new — новое, update — исправление, delete — отмена: new, update, delete';
COMMENT ON COLUMN feed_messages.kind IS 'Вид события: period_start, period_end, goal, own_goal, shot, corner, foul, free_kick, goal_kick, offside, save, yellow, second_yellow, red, substitution, var';
COMMENT ON COLUMN feed_messages.minute IS 'Минута игры по табло (у добавленного времени — 45 или 90, 105, 120)';
COMMENT ON COLUMN feed_messages.stoppage IS 'Минута добавленного времени';
COMMENT ON COLUMN feed_messages.club_id IS 'Клуб';
COMMENT ON COLUMN feed_messages.player_id IS 'Игрок';
COMMENT ON COLUMN feed_messages.sent_at IS 'Отправлено поставщиком, секунды (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN feed_messages.sent_ms IS 'Отправлено, миллисекунды';
COMMENT ON COLUMN feed_messages.received_at IS 'Получено, секунды (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN feed_messages.received_ms IS 'Получено, миллисекунды';

-- ======================================================================
-- Награды и статистика: награды сезона и месяца, гонка бомбардиров, команда тура

CREATE TABLE awards (
    id           integer NOT NULL,
    season_id    integer NOT NULL,
    kind         text NOT NULL,
    month        date,
    player_id    integer,
    coach_id     integer,
    club_id      integer NOT NULL,
    value        numeric(5,2) NOT NULL,
    announced_at timestamptz NOT NULL
);
COMMENT ON TABLE awards IS 'Награды дивизионов: лучший игрок, бомбардир, вратарь и молодой игрок сезона; игрок и тренер месяца';
COMMENT ON COLUMN awards.id IS 'Награда — по объявлению';
COMMENT ON COLUMN awards.season_id IS 'Сезон дивизиона';
COMMENT ON COLUMN awards.kind IS 'Вид: season_player, season_top_scorer, season_goalkeeper, season_young, month_player, month_coach: season_player, season_top_scorer, season_goalkeeper, season_young, month_player, month_coach';
COMMENT ON COLUMN awards.month IS 'Месяц (первое число) — у наград месяца';
COMMENT ON COLUMN awards.player_id IS 'Игрок';
COMMENT ON COLUMN awards.coach_id IS 'Тренер';
COMMENT ON COLUMN awards.club_id IS 'Клуб';
COMMENT ON COLUMN awards.value IS 'Показатель: голы бомбардира, «сухие» матчи вратаря, средняя оценка, очки за матч тренера';
COMMENT ON COLUMN awards.announced_at IS 'Объявлена (в TSV — секунды Unix, UTC)';

CREATE TABLE scorer_standings (
    round_id  integer NOT NULL,
    player_id integer NOT NULL,
    place     smallint NOT NULL,
    club_id   integer NOT NULL,
    goals     smallint NOT NULL,
    penalties smallint NOT NULL,
    assists   smallint NOT NULL,
    matches   smallint NOT NULL,
    minutes   integer NOT NULL
);
COMMENT ON TABLE scorer_standings IS 'Гонка бомбардиров дивизиона: первые 20 после каждого тура (голы по событиям; при равенстве — меньше пенальти, потом меньше минут)';
COMMENT ON COLUMN scorer_standings.round_id IS 'Тур';
COMMENT ON COLUMN scorer_standings.player_id IS 'Игрок';
COMMENT ON COLUMN scorer_standings.place IS 'Место';
COMMENT ON COLUMN scorer_standings.club_id IS 'Клуб на конец тура';
COMMENT ON COLUMN scorer_standings.goals IS 'Голов';
COMMENT ON COLUMN scorer_standings.penalties IS 'Из них с пенальти';
COMMENT ON COLUMN scorer_standings.assists IS 'Голевых передач';
COMMENT ON COLUMN scorer_standings.matches IS 'Матчей сыграно';
COMMENT ON COLUMN scorer_standings.minutes IS 'Минут сыграно';

CREATE TABLE best_elevens (
    id        integer NOT NULL,
    season_id integer NOT NULL,
    round_id  integer,
    slot      smallint NOT NULL,
    position  text NOT NULL,
    player_id integer NOT NULL,
    club_id   integer NOT NULL,
    rating    numeric(3,1) NOT NULL
);
COMMENT ON TABLE best_elevens IS 'Команда тура (лучшие оценки тура) и сезона (лучшие средние оценки), схема 4-3-3';
COMMENT ON COLUMN best_elevens.id IS 'Место в команде';
COMMENT ON COLUMN best_elevens.season_id IS 'Сезон дивизиона';
COMMENT ON COLUMN best_elevens.round_id IS 'Тур; пусто — команда сезона';
COMMENT ON COLUMN best_elevens.slot IS 'Место в схеме: 1 — вратарь, 2–5 — защитники, 6–8 — полузащитники, 9–11 — нападающие';
COMMENT ON COLUMN best_elevens.position IS 'Позиция: GK, DF, MF, FW';
COMMENT ON COLUMN best_elevens.player_id IS 'Игрок';
COMMENT ON COLUMN best_elevens.club_id IS 'Клуб';
COMMENT ON COLUMN best_elevens.rating IS 'Оценка за матч тура или средняя за сезон';

-- ======================================================================
-- Стадион: болельщики, абонементы, цены, заказы, билеты, проходы

CREATE TABLE fans (
    id         integer NOT NULL,
    card_no    text NOT NULL,
    first_name text NOT NULL,
    last_name  text NOT NULL,
    sex        text NOT NULL,
    birth_year smallint NOT NULL,
    city_id    integer NOT NULL,
    since      date NOT NULL,
    club_id    integer
);
COMMENT ON TABLE fans IS 'Болельщики с картой болельщика (выдуманы; часть — те же люди, что клиенты «Кременъ»): номер карты, имя, пол, год рождения, город, с какого времени, любимый клуб';
COMMENT ON COLUMN fans.id IS 'Болельщик — по дате карты';
COMMENT ON COLUMN fans.card_no IS 'Номер карты болельщика (выдуманный)';
COMMENT ON COLUMN fans.first_name IS 'Имя';
COMMENT ON COLUMN fans.last_name IS 'Фамилия';
COMMENT ON COLUMN fans.sex IS 'Пол: m, f';
COMMENT ON COLUMN fans.birth_year IS 'Год рождения';
COMMENT ON COLUMN fans.city_id IS 'Город — cities.id набора «Мир» (wld-data-v1), мягкая ссылка';
COMMENT ON COLUMN fans.since IS 'Карта болельщика выдана';
COMMENT ON COLUMN fans.club_id IS 'Любимый клуб';

CREATE TABLE ticket_orders (
    id            bigint NOT NULL,
    fan_id        integer NOT NULL,
    kind          text NOT NULL,
    match_id      integer,
    ordered_at    timestamptz NOT NULL,
    channel       text NOT NULL,
    amount        numeric(14,2) NOT NULL,
    service_fee   numeric(14,2) NOT NULL,
    method        text NOT NULL,
    status        text NOT NULL,
    refunded_at   timestamptz,
    refund_amount numeric(14,2)
);
COMMENT ON TABLE ticket_orders IS 'Заказы: разовые билеты на матч и абонементы — покупатель, момент, канал, сумма, сервисный сбор, способ оплаты, статус, возврат; номер заказа — ключ покупки';
COMMENT ON COLUMN ticket_orders.id IS 'Заказ — по моменту';
COMMENT ON COLUMN ticket_orders.fan_id IS 'Покупатель';
COMMENT ON COLUMN ticket_orders.kind IS 'match — билеты на матч, season — абонементы: match, season';
COMMENT ON COLUMN ticket_orders.match_id IS 'Матч (у билетов)';
COMMENT ON COLUMN ticket_orders.ordered_at IS 'Момент заказа и оплаты (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN ticket_orders.channel IS 'Канал: site — сайт, app — приложение, box_office — касса: site, app, box_office';
COMMENT ON COLUMN ticket_orders.amount IS 'Сумма билетов или абонементов, ₽';
COMMENT ON COLUMN ticket_orders.service_fee IS 'Сервисный сбор, ₽ (у кассы — 0)';
COMMENT ON COLUMN ticket_orders.method IS 'Способ оплаты: card — карта, sbp — СБП, cash — наличные (касса): card, sbp, cash';
COMMENT ON COLUMN ticket_orders.status IS 'Статус: paid — оплачен, declined — оплата отклонена (билеты не выданы), refunded — возвращён: paid, declined, refunded';
COMMENT ON COLUMN ticket_orders.refunded_at IS 'Возврат (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN ticket_orders.refund_amount IS 'Возвращено, ₽ (без сервисного сбора)';

CREATE TABLE season_tickets (
    id        integer NOT NULL,
    order_id  bigint NOT NULL,
    season_id integer NOT NULL,
    club_id   integer NOT NULL,
    fan_id    integer NOT NULL,
    sector_id integer NOT NULL,
    row_no    smallint NOT NULL,
    seat_no   smallint NOT NULL,
    price     numeric(14,2) NOT NULL,
    sold_at   timestamptz NOT NULL,
    channel   text NOT NULL
);
COMMENT ON TABLE season_tickets IS 'Абонементы на домашние матчи дивизиона сезона: клуб, сезон, владелец, место, цена, продан, канал';
COMMENT ON COLUMN season_tickets.id IS 'Абонемент — по продаже';
COMMENT ON COLUMN season_tickets.order_id IS 'Заказ';
COMMENT ON COLUMN season_tickets.season_id IS 'Сезон дивизиона';
COMMENT ON COLUMN season_tickets.club_id IS 'Клуб';
COMMENT ON COLUMN season_tickets.fan_id IS 'Владелец (абонемент именной)';
COMMENT ON COLUMN season_tickets.sector_id IS 'Сектор';
COMMENT ON COLUMN season_tickets.row_no IS 'Ряд';
COMMENT ON COLUMN season_tickets.seat_no IS 'Место';
COMMENT ON COLUMN season_tickets.price IS 'Цена, ₽';
COMMENT ON COLUMN season_tickets.sold_at IS 'Продан (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN season_tickets.channel IS 'Канал: site, app, box_office';

CREATE TABLE match_prices (
    match_id    integer NOT NULL,
    sector_kind text NOT NULL,
    price       numeric(14,2) NOT NULL
);
COMMENT ON TABLE match_prices IS 'Цены матча по видам секторов: зависят от соперника, дерби и стадии';
COMMENT ON COLUMN match_prices.match_id IS 'Матч';
COMMENT ON COLUMN match_prices.sector_kind IS 'Вид сектора: center, behind_goal, away, vip';
COMMENT ON COLUMN match_prices.price IS 'Цена билета, ₽';

CREATE TABLE tickets (
    id        bigint NOT NULL,
    order_id  bigint NOT NULL,
    match_id  integer NOT NULL,
    fan_id    integer NOT NULL,
    sector_id integer NOT NULL,
    row_no    smallint NOT NULL,
    seat_no   smallint NOT NULL,
    price     numeric(14,2) NOT NULL,
    barcode   text NOT NULL,
    status    text NOT NULL
);
COMMENT ON TABLE tickets IS 'Билеты на матч (именные): заказ, матч, владелец, сектор, ряд, место, цена, штрихкод, статус';
COMMENT ON COLUMN tickets.id IS 'Билет — по заказу';
COMMENT ON COLUMN tickets.order_id IS 'Заказ';
COMMENT ON COLUMN tickets.match_id IS 'Матч';
COMMENT ON COLUMN tickets.fan_id IS 'Владелец — по карте болельщика';
COMMENT ON COLUMN tickets.sector_id IS 'Сектор';
COMMENT ON COLUMN tickets.row_no IS 'Ряд';
COMMENT ON COLUMN tickets.seat_no IS 'Место';
COMMENT ON COLUMN tickets.price IS 'Цена, ₽';
COMMENT ON COLUMN tickets.barcode IS 'Штрихкод';
COMMENT ON COLUMN tickets.status IS 'Статус: valid — действует, refunded — возвращён, void — не выдан (оплата отклонена): valid, refunded, void';

CREATE TABLE entries (
    id               bigint NOT NULL,
    match_id         integer NOT NULL,
    ticket_id        bigint,
    season_ticket_id integer,
    fan_id           integer NOT NULL,
    gate             text NOT NULL,
    at               timestamptz NOT NULL,
    result           text NOT NULL
);
COMMENT ON TABLE entries IS 'Проходы на стадион: билет или абонемент, болельщик по карте, ворота, момент, итог проверки';
COMMENT ON COLUMN entries.id IS 'Проход — по моменту';
COMMENT ON COLUMN entries.match_id IS 'Матч, на который проходят';
COMMENT ON COLUMN entries.ticket_id IS 'Билет';
COMMENT ON COLUMN entries.season_ticket_id IS 'Абонемент';
COMMENT ON COLUMN entries.fan_id IS 'Болельщик по предъявленной карте';
COMMENT ON COLUMN entries.gate IS 'Ворота';
COMMENT ON COLUMN entries.at IS 'Момент (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN entries.result IS 'Итог: ok — прошёл, duplicate — штрихкод уже прошёл, wrong_match — билет на другой матч, invalid — билет недействителен, passback — повторный вход: ok, duplicate, wrong_match, invalid, passback';

-- ======================================================================
-- Трансляции: эфиры на «Свартальвхейме» и просмотры

CREATE TABLE broadcasts (
    id           integer NOT NULL,
    match_id     integer NOT NULL,
    starts_at    timestamptz NOT NULL,
    ends_at      timestamptz NOT NULL,
    replay_until timestamptz NOT NULL
);
COMMENT ON TABLE broadcasts IS 'Эфиры матчей: «Асгард» целиком, «матч тура» «Мидгарда», кубок с 1/8, Суперкубок и стыки; входят в подписку, реклама — у всех тарифов';
COMMENT ON COLUMN broadcasts.id IS 'Эфир';
COMMENT ON COLUMN broadcasts.match_id IS 'Матч';
COMMENT ON COLUMN broadcasts.starts_at IS 'Начало эфира (студия до матча) (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN broadcasts.ends_at IS 'Конец эфира (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN broadcasts.replay_until IS 'Повтор доступен до (в TSV — секунды Unix, UTC)';

CREATE TABLE broadcast_views (
    id           bigint NOT NULL,
    broadcast_id integer NOT NULL,
    user_id      integer NOT NULL,
    device_id    integer NOT NULL,
    started_at   timestamptz NOT NULL,
    ended_at     timestamptz NOT NULL,
    mode         text NOT NULL,
    quality      text NOT NULL,
    ad_breaks    smallint NOT NULL
);
COMMENT ON TABLE broadcast_views IS 'Просмотры эфиров пользователями «Свартальвхейма»: пользователь и устройство (mov-data-v1, мягкие ссылки), начало, конец, прямой эфир или повтор, качество, рекламных пауз';
COMMENT ON COLUMN broadcast_views.id IS 'Просмотр — по началу';
COMMENT ON COLUMN broadcast_views.broadcast_id IS 'Эфир';
COMMENT ON COLUMN broadcast_views.user_id IS 'Пользователь — users.id набора «Кино» (mov-data-v1)';
COMMENT ON COLUMN broadcast_views.device_id IS 'Устройство — devices.id набора «Кино» (mov-data-v1)';
COMMENT ON COLUMN broadcast_views.started_at IS 'Начало (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN broadcast_views.ended_at IS 'Конец (в TSV — секунды Unix, UTC)';
COMMENT ON COLUMN broadcast_views.mode IS 'live — прямой эфир, replay — повтор: live, replay';
COMMENT ON COLUMN broadcast_views.quality IS 'Качество: не выше тарифа подписки: SD, HD, FHD, UHD';
COMMENT ON COLUMN broadcast_views.ad_breaks IS 'Рекламных пауз показано';

-- ======================================================================
-- Сырые нагрузки: тела сообщений ленты поставщиков

CREATE TABLE feed_payloads (
    feed_message_id bigint NOT NULL,
    provider        text NOT NULL,
    match_id        integer NOT NULL,
    body            jsonb NOT NULL
);
COMMENT ON TABLE feed_payloads IS 'Тела сообщений ленты как пришли (JSON) — 1 : 1 с feed_messages: у «руны» — плоский объект camelCase (минута и добавленное время), у «скальда» — вложенный event, период и часы матча «ММ:СС»; поля тела совпадают с полями строки ленты';
COMMENT ON COLUMN feed_payloads.feed_message_id IS 'Сообщение ленты (feed_messages.id)';
COMMENT ON COLUMN feed_payloads.provider IS 'Поставщик (feed_messages.provider): форма тела: runa, skald';
COMMENT ON COLUMN feed_payloads.match_id IS 'Матч (feed_messages.match_id)';
COMMENT ON COLUMN feed_payloads.body IS 'Тело сообщения (JSON): runa — eventId, matchId, action, type, minute, addedTime, teamId, playerId, sentAt; skald — feed, msg_type, fixture_id, event {id, category, period, clock, team, player}, sent_ts';
