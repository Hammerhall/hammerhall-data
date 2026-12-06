package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.DECIMAL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблицы лиги: справочник (соревнования, сезоны, стадионы, клубы, тренеры, судьи), игроки, матчи, события матча,
 * награды. Пишут модули {@code league}, {@code players}, {@code matches}, {@code events}, {@code awards}.
 */
public final class LeagueTables {
    public static final String G_LEAGUE = "league";
    public static final String G_PLAYERS = "players";
    public static final String G_MATCHES = "matches";
    public static final String G_EVENTS = "events";
    public static final String G_AWARDS = "awards";

    /** Таблицы модулей — в порядке описания. */
    public static final List<String> LEAGUE = List.of("competitions", "seasons", "stadiums", "stadium_sectors", "clubs",
            "coaches", "coach_spells", "referees");
    public static final List<String> PLAYERS = List.of("players", "contracts", "transfers", "registrations", "injuries",
            "suspensions", "suspension_matches");
    public static final List<String> MATCHES = List.of("rounds", "matches", "schedule_changes", "squads", "standings",
            "sanctions", "team_trips");
    public static final List<String> EVENTS = List.of("match_events", "shots", "feed_messages");
    public static final List<String> AWARDS = List.of("awards", "scorer_standings", "best_elevens");

    static final String WLD = "wld-data-v1";
    static final String AIR = "air-data-v1";

    private LeagueTables() {
    }

    public static void define(Schema s) {
        league(s);
        players(s);
        matches(s);
        events(s);
        awards(s);
    }

    private static void league(Schema s) {
        s.group(G_LEAGUE, "Лига: соревнования, сезоны, стадионы, клубы, тренеры, судьи", true);
        s.add(Table.of("competitions", G_LEAGUE, "Соревнования лиги «Девять миров»: два дивизиона, кубок, Суперкубок и стыки")
                .title("Соревнования").rows("5")
                .col("id", INT, "Соревнование")
                .col("code", TEXT, "Код").values("asgard", "midgard", "cup", "supercup", "playoff")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название по-английски")
                .col("kind", TEXT, "Вид: дивизион (league), кубок на выбывание (cup), Суперкубок (supercup), стыки (playoff)")
                .values("league", "cup", "supercup", "playoff")
                .col("level", SMALLINT, "Уровень дивизиона: 1 — «Асгард», 2 — «Мидгард»").nullable()
                .pk("id").unique("code"));
        s.add(Table.of("seasons", G_LEAGUE, "Сезоны соревнований: даты и правила — очки, порядок при равенстве, замены, "
                        + "лимит иностранцев, обмен между дивизионами")
                .title("Сезоны").rows("14")
                .col("id", INT, "Сезон соревнования")
                .col("competition_id", INT, "Соревнование").ref("competitions")
                .col("season", TEXT, "Сезон: 2025/26, 2026/27, 2027/28").values("2025/26", "2026/27", "2027/28")
                .col("starts_on", DATE, "Первый день первого тура (местная дата)")
                .col("ends_on", DATE, "Последний день последнего тура или финала")
                .col("teams", SMALLINT, "Участников")
                .col("rounds", SMALLINT, "Туров (у кубка — стадий)")
                .col("points_win", SMALLINT, "Очков за победу (у дивизионов)").nullable()
                .col("points_draw", SMALLINT, "Очков за ничью (у дивизионов)").nullable()
                .col("tiebreak", TEXT, "Порядок при равенстве очков через запятую: h2h_points, h2h_wins, h2h_goal_diff, "
                        + "h2h_goals — в личных встречах, затем wins, goal_diff, goals — во всех матчах").nullable()
                .col("max_subs", SMALLINT, "Замен в основное время")
                .col("sub_windows", SMALLINT, "Окон для замен в игре (перерывы не считаются)")
                .col("extra_time", BOOL, "Дополнительное время при ничьей (кубок; у стыков — по сумме двух матчей)")
                .col("penalties", BOOL, "Серия пенальти при ничьей")
                .col("foreign_squad", SMALLINT, "Лимит иностранцев в заявке клуба")
                .col("foreign_field", SMALLINT, "Лимит иностранцев на поле одновременно")
                .col("promoted", SMALLINT, "Мест, поднимающихся напрямую (у «Мидгарда»)").nullable()
                .col("relegated", SMALLINT, "Мест, вылетающих напрямую").nullable()
                .col("playoff_places", SMALLINT, "Мест, играющих стыки").nullable()
                .pk("id").unique("competition_id", "season"));
        s.add(Table.of("stadiums", G_LEAGUE, "Стадионы клубов: координаты, пояс, вместимость (сумма мест секторов), газон")
                .title("Стадионы").rows("37")
                .col("id", INT, "Стадион")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название по-английски")
                .col("city_id", INT, "Город — cities.id набора «Мир» (wld-data-v1), мягкая ссылка").source(WLD)
                .col("latitude", DECIMAL, "Широта, градусы").scale(9, 6)
                .col("longitude", DECIMAL, "Долгота, градусы").scale(9, 6)
                .col("timezone", TEXT, "Часовой пояс (IANA) — местное время матча")
                .col("capacity", INT, "Вместимость: сумма мест всех секторов")
                .col("turf", TEXT, "Газон: natural — натуральный, hybrid — гибридный, artificial — искусственный")
                .values("natural", "hybrid", "artificial")
                .col("heated", BOOL, "Подогрев поля")
                .col("opened", SMALLINT, "Год открытия")
                .pk("id"));
        s.add(Table.of("stadium_sectors", G_LEAGUE, "Секторы стадиона: трибуна, вид, ворота, ряды и места в ряду")
                .title("Секторы стадионов").rows("≈ 1 000")
                .col("id", INT, "Сектор")
                .col("stadium_id", INT, "Стадион").ref("stadiums")
                .col("code", TEXT, "Номер сектора на стадионе, например A3")
                .col("stand", TEXT, "Трибуна: west — западная (главная), east — восточная, north, south — за воротами")
                .values("west", "east", "north", "south")
                .col("kind", TEXT, "Вид: center — центр, behind_goal — за воротами, away — гостевой, vip")
                .values("center", "behind_goal", "away", "vip")
                .col("gate", TEXT, "Ворота входа на стадион для сектора")
                .col("row_count", SMALLINT, "Рядов")
                .col("seats_per_row", SMALLINT, "Мест в ряду")
                .pk("id").unique("stadium_id", "code"));
        s.add(Table.of("clubs", G_LEAGUE, "Клубы лиги за окно: 34 на старте и 4, пришедшие снизу; названия — звери, "
                        + "оружие и кузнецы скандинавских мифов")
                .title("Клубы").rows("38")
                .col("id", INT, "Клуб")
                .col("name_ru", TEXT, "Название по-русски")
                .col("name_en", TEXT, "Название латиницей")
                .col("city_id", INT, "Город — cities.id набора «Мир» (wld-data-v1), мягкая ссылка").source(WLD)
                .col("founded", SMALLINT, "Год основания")
                .col("stadium_id", INT, "Домашний стадион").ref("stadiums")
                .pk("id").unique("name_ru"));
        s.add(Table.of("coaches", G_LEAGUE, "Главные тренеры")
                .title("Тренеры").rows("≈ 70")
                .col("id", INT, "Тренер")
                .col("first_name", TEXT, "Имя")
                .col("last_name", TEXT, "Фамилия")
                .col("first_name_en", TEXT, "Имя латиницей")
                .col("last_name_en", TEXT, "Фамилия латиницей")
                .col("birth_date", DATE, "Дата рождения")
                .col("country_code", TEXT, "Гражданство — ISO 3166-1 alpha-3 (countries.code набора «Мир»)").source(WLD)
                .pk("id"));
        s.add(Table.of("coach_spells", G_LEAGUE, "Сроки тренеров в клубах: назначение, уход и его причина")
                .title("Тренеры в клубах").rows("≈ 110")
                .col("id", INT, "Срок")
                .col("coach_id", INT, "Тренер").ref("coaches")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("started_on", DATE, "Назначен")
                .col("ended_on", DATE, "Ушёл (последний день); пусто — работает на «сейчас»").nullable()
                .col("end_reason", TEXT, "Причина ухода: sacked — отставка, resigned — сам, contract_end — истёк договор")
                .nullable().values("sacked", "resigned", "contract_end")
                .pk("id").index("club_id"));
        s.add(Table.of("referees", G_LEAGUE, "Судьи матчей")
                .title("Судьи").rows("60")
                .col("id", INT, "Судья")
                .col("first_name", TEXT, "Имя")
                .col("last_name", TEXT, "Фамилия")
                .col("birth_year", SMALLINT, "Год рождения")
                .col("category", TEXT, "Категория: fifa — международная, national — всероссийская, first — первая")
                .values("fifa", "national", "first")
                .col("city_id", INT, "Город — cities.id набора «Мир» (wld-data-v1), мягкая ссылка").source(WLD)
                .pk("id"));
    }

    private static void players(Schema s) {
        s.group(G_PLAYERS, "Игроки: контракты, переходы, заявки, травмы, дисквалификации");
        s.add(Table.of("players", G_PLAYERS, "Игроки, побывавшие в заявках клубов лиги за окно (выдуманы)")
                .title("Игроки").rows("≈ 1 700")
                .col("id", INT, "Игрок — по появлению в лиге")
                .col("first_name", TEXT, "Имя")
                .col("last_name", TEXT, "Фамилия")
                .col("first_name_en", TEXT, "Имя латиницей")
                .col("last_name_en", TEXT, "Фамилия латиницей")
                .col("birth_date", DATE, "Дата рождения")
                .col("country_code", TEXT, "Гражданство — ISO 3166-1 alpha-3 (countries.code набора «Мир»)").source(WLD)
                .col("position", TEXT, "Амплуа: GK — вратарь, DF — защитник, MF — полузащитник, FW — нападающий")
                .values("GK", "DF", "MF", "FW")
                .col("foot", TEXT, "Ведущая нога").values("right", "left", "both")
                .col("height_cm", SMALLINT, "Рост, см")
                .pk("id"));
        s.add(Table.of("contracts", G_PLAYERS, "Контракты игроков: основной или аренда; досрочный конец — переход, "
                        + "аренда, продление, расторжение")
                .title("Контракты").rows("≈ 2 600")
                .col("id", INT, "Контракт")
                .col("player_id", INT, "Игрок").ref("players")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("kind", TEXT, "Вид: main — основной, loan — аренда").values("main", "loan")
                .col("starts_on", DATE, "Начало")
                .col("ends_on", DATE, "Конец по договору (последний день)")
                .col("terminated_on", DATE, "Закончился раньше (последний день)").nullable()
                .pk("id").index("player_id"));
        s.add(Table.of("transfers", G_PLAYERS, "Переходы: откуда и куда (вне лиги — пусто), момент, вид, сумма; "
                        + "в окне регистрации, кроме свободных агентов")
                .title("Переходы").rows("≈ 1 400")
                .col("id", INT, "Переход — по моменту")
                .col("player_id", INT, "Игрок").ref("players")
                .col("from_club_id", INT, "Из клуба; пусто — из-за пределов лиги").nullable().ref("clubs")
                .col("to_club_id", INT, "В клуб; пусто — за пределы лиги").nullable().ref("clubs")
                .col("at", MOMENT, "Момент регистрации перехода")
                .col("kind", TEXT, "Вид: transfer — переход, loan — аренда, loan_return — возврат из аренды, "
                        + "free_agent — свободный агент").values("transfer", "loan", "loan_return", "free_agent")
                .col("fee", MONEY, "Сумма, ₽ (у перехода и аренды за плату)").nullable()
                .pk("id").index("player_id"));
        s.add(Table.of("registrations", G_PLAYERS, "Заявки клубов на сезон: игрок в заявке с — по (полуинтервал "
                        + "[registered_on, deregistered_on)); в каждый момент игрок — в одной заявке")
                .title("Заявки").rows("≈ 3 600")
                .col("id", INT, "Запись заявки")
                .col("player_id", INT, "Игрок").ref("players")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("season_id", INT, "Сезон дивизиона клуба").ref("seasons")
                .col("shirt_no", SMALLINT, "Номер")
                .col("registered_on", DATE, "В заявке с")
                .col("deregistered_on", DATE, "Снят с заявки (с этого дня не в заявке); пусто — в заявке до конца сезона")
                .nullable()
                .col("foreign_player", BOOL, "Иностранец — в лимите")
                .pk("id").index("club_id", "season_id"));
        s.add(Table.of("injuries", G_PLAYERS, "Травмы: в матче или на тренировке, вид, прогноз и возвращение")
                .title("Травмы").rows("≈ 2 500")
                .col("id", INT, "Травма — по началу")
                .col("player_id", INT, "Игрок").ref("players")
                .col("match_id", INT, "Матч, в котором получена; пусто — тренировка").nullable().ref("matches")
                .col("started_on", DATE, "Получена")
                .col("kind", TEXT, "Вид: muscle — мышцы, ligament — связки, fracture — перелом, concussion — "
                        + "сотрясение, bruise — ушиб, illness — болезнь")
                .values("muscle", "ligament", "fracture", "concussion", "bruise", "illness")
                .col("expected_days", SMALLINT, "Прогноз, дней")
                .col("returned_on", DATE, "Вернулся (первый день в строю); пусто — лечится на «сейчас»").nullable()
                .pk("id").index("player_id"));
        s.add(Table.of("suspensions", G_PLAYERS, "Дисквалификации: за удаление, за перебор жёлтых, решение КДК; "
                        + "отбываются в матчах того же турнира")
                .title("Дисквалификации").rows("≈ 900")
                .col("id", INT, "Дисквалификация — по решению")
                .col("player_id", INT, "Игрок").ref("players")
                .col("reason", TEXT, "Причина: red — удаление (и вторая жёлтая), yellows — перебор жёлтых, "
                        + "committee — решение КДК").values("red", "yellows", "committee")
                .col("match_id", INT, "Матч, где заработана; у КДК — матч, по которому решение").nullable().ref("matches")
                .col("decided_on", DATE, "Решение")
                .col("matches", SMALLINT, "Матчей пропустить")
                .pk("id").index("player_id"));
        s.add(Table.of("suspension_matches", G_PLAYERS, "Матчи, которые игрок пропускает по дисквалификации")
                .title("Пропущенные матчи").rows("≈ 1 300")
                .col("suspension_id", INT, "Дисквалификация").ref("suspensions")
                .col("match_id", INT, "Матч клуба, пропущенный игроком").ref("matches")
                .pk("suspension_id", "match_id"));
    }

    private static void matches(Schema s) {
        s.group(G_MATCHES, "Матчи: туры, расписание, составы, таблица, санкции, поездки");
        s.add(Table.of("rounds", G_MATCHES, "Туры дивизионов и стадии кубка, Суперкубка и стыков: окно дат")
                .title("Туры").rows("≈ 200")
                .col("id", INT, "Тур")
                .col("season_id", INT, "Сезон соревнования").ref("seasons")
                .col("no", SMALLINT, "Номер тура (стадии) в сезоне")
                .col("stage", TEXT, "Стадия: round — тур дивизиона; кубок — prelim, r32 (1/16), r16, qf, sf, final; "
                        + "supercup; стыки — leg1, leg2")
                .values("round", "prelim", "r32", "r16", "qf", "sf", "final", "supercup", "leg1", "leg2")
                .col("starts_on", DATE, "Первый день окна")
                .col("ends_on", DATE, "Последний день окна")
                .pk("id").unique("season_id", "no"));
        s.add(Table.of("matches", G_MATCHES, "Матчи: тур, хозяева и гости, стадион, судья, начало (план и факт), "
                        + "статус, счёт (официальный, по таймам, дополнительное время, пенальти), зрители, погода")
                .title("Матчи").rows("≈ 1 450")
                .col("id", INT, "Матч — по первоначальной дате")
                .col("round_id", INT, "Тур или стадия").ref("rounds")
                .col("home_club_id", INT, "Хозяева (у нейтрального поля — первый по жребию)").ref("clubs")
                .col("away_club_id", INT, "Гости").ref("clubs")
                .col("stadium_id", INT, "Стадион").ref("stadiums")
                .col("referee_id", INT, "Главный судья; пусто — ещё не назначен").nullable().ref("referees")
                .col("scheduled_on", DATE, "Дата матча (местная, у стадиона)")
                .col("scheduled_at", MOMENT, "Начало по расписанию; пусто — время ещё не назначено").nullable()
                .col("started_at", MOMENT, "Фактическое начало").nullable()
                .col("status", TEXT, "Статус: scheduled — впереди, played — сыгран, postponed — перенесён без новой "
                        + "даты, awarded — техническое поражение").values("scheduled", "played", "postponed", "awarded")
                .col("home_goals", SMALLINT, "Голы хозяев — официальный счёт (с дополнительным временем, без серии "
                        + "пенальти; при техническом поражении — 3:0 или 0:3)").nullable()
                .col("away_goals", SMALLINT, "Голы гостей — официальный счёт").nullable()
                .col("home_goals_ht", SMALLINT, "Голы хозяев в первом тайме").nullable()
                .col("away_goals_ht", SMALLINT, "Голы гостей в первом тайме").nullable()
                .col("home_goals_et", SMALLINT, "Голы хозяев в дополнительное время (если играли)").nullable()
                .col("away_goals_et", SMALLINT, "Голы гостей в дополнительное время").nullable()
                .col("home_pens", SMALLINT, "Серия пенальти: забили хозяева").nullable()
                .col("away_pens", SMALLINT, "Серия пенальти: забили гости").nullable()
                .col("added_1h", SMALLINT, "Добавлено к первому тайму, минут").nullable()
                .col("added_2h", SMALLINT, "Добавлено ко второму тайму, минут").nullable()
                .col("attendance", INT, "Зрителей (официально; в full — число проходов ok)").nullable()
                .col("closed_doors", BOOL, "Без зрителей (санкция)")
                .col("neutral", BOOL, "Нейтральное поле")
                .col("temperature_c", DECIMAL, "Температура к началу, °C").scale(3, 1).nullable()
                .col("precipitation", TEXT, "Осадки: none, rain, snow").nullable().values("none", "rain", "snow")
                .col("wind_ms", DECIMAL, "Ветер, м/с").scale(3, 1).nullable()
                .col("pitch", TEXT, "Поле: good — хорошее, wet — мокрое, heavy — тяжёлое, frozen — промёрзшее")
                .nullable().values("good", "wet", "heavy", "frozen")
                .pk("id").index("round_id"));
        s.add(Table.of("schedule_changes", G_MATCHES, "Журнал календаря: назначено время, перенос (ТВ, погода, "
                        + "кубок), отложен без даты")
                .title("Журнал календаря").rows("≈ 2 500")
                .col("id", INT, "Запись — по моменту")
                .col("match_id", INT, "Матч").ref("matches")
                .col("changed_at", MOMENT, "Когда объявлено")
                .col("kind", TEXT, "Вид: time_set — назначено время, tv — перенос по ТВ, weather — перенос из-за "
                        + "погоды, cup — перенос из-за кубка, postponed — отложен без новой даты")
                .values("time_set", "tv", "weather", "cup", "postponed")
                .col("old_at", MOMENT, "Прежнее начало; пусто — время не было назначено").nullable()
                .col("new_at", MOMENT, "Новое начало; пусто — без новой даты").nullable()
                .pk("id").index("match_id"));
        s.add(Table.of("squads", G_MATCHES, "Заявки на матч: старт или запас, капитан, вышел и ушёл (минута игры), "
                        + "сыграл минут, оценка за матч")
                .title("Составы на матч").rows("≈ 56 тыс.")
                .col("match_id", INT, "Матч").ref("matches")
                .col("player_id", INT, "Игрок").ref("players")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("shirt_no", SMALLINT, "Номер")
                .col("position", TEXT, "Позиция в матче").values("GK", "DF", "MF", "FW")
                .col("role", TEXT, "start — в старте, bench — в запасе").values("start", "bench")
                .col("captain", BOOL, "Капитан")
                .col("on_minute", SMALLINT, "Вышел на поле, минута игры (у стартовых — 0)").nullable()
                .col("off_minute", SMALLINT, "Ушёл с поля (замена, удаление), минута игры; пусто — до конца").nullable()
                .col("minutes", SMALLINT, "Сыграл минут: от выхода до ухода; длительность матча — 90 или 120")
                .col("rating", DECIMAL, "Оценка за матч по событиям, 3,0–10,0 (у сыгравших от 15 минут)")
                .scale(3, 1).nullable()
                .pk("match_id", "player_id").index("player_id"));
        s.add(Table.of("standings", G_MATCHES, "Официальная таблица дивизиона после каждого тура: игры, победы, "
                        + "ничьи, поражения, мячи, снятые очки, очки, место")
                .title("Таблица").rows("≈ 2 400")
                .col("round_id", INT, "Тур").ref("rounds")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("place", SMALLINT, "Место")
                .col("played", SMALLINT, "Игр")
                .col("won", SMALLINT, "Побед")
                .col("drawn", SMALLINT, "Ничьих")
                .col("lost", SMALLINT, "Поражений")
                .col("goals_for", SMALLINT, "Забито")
                .col("goals_against", SMALLINT, "Пропущено")
                .col("points_deducted", SMALLINT, "Снято очков")
                .col("points", SMALLINT, "Очки: 3 за победу, 1 за ничью, минус снятые")
                .pk("round_id", "club_id"));
        s.add(Table.of("sanctions", G_MATCHES, "Санкции: снятие очков, техническое поражение, матч без зрителей")
                .title("Санкции").rows("≈ 30")
                .col("id", INT, "Санкция — по решению")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("season_id", INT, "Сезон соревнования").ref("seasons")
                .col("match_id", INT, "Матч: технического поражения или без зрителей").nullable().ref("matches")
                .col("kind", TEXT, "Вид").values("points_deduction", "technical_defeat", "closed_doors")
                .col("points", SMALLINT, "Снято очков").nullable()
                .col("reason", TEXT, "Причина: debt — долг, ineligible_player — игрок не имел права играть, "
                        + "fan_misconduct — поведение болельщиков, pyrotechnics — пиротехника")
                .values("debt", "ineligible_player", "fan_misconduct", "pyrotechnics")
                .col("decided_at", MOMENT, "Решение")
                .pk("id"));
        s.add(Table.of("team_trips", G_MATCHES, "Выезды команд на матчи и обратно: вид, рейс авиа (мягкая ссылка), "
                        + "вылет и прилёт, человек; с 01.10.2025")
                .title("Выезды команд").rows("≈ 2 300")
                .col("id", INT, "Поездка — по отправлению")
                .col("match_id", INT, "Матч").ref("matches")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("direction", TEXT, "out — на матч, back — обратно").values("out", "back")
                .col("mode", TEXT, "Вид: flight — рейс авиа, charter — чартер, train — поезд, bus — автобус")
                .values("flight", "charter", "train", "bus")
                .col("flight_id", INT, "Рейс — flights.flight_id набора авиа (air-data-v1), мягкая ссылка")
                .nullable().source(AIR)
                .col("from_city_id", INT, "Откуда — cities.id набора «Мир»").source(WLD)
                .col("to_city_id", INT, "Куда — cities.id набора «Мир»").source(WLD)
                .col("departs_at", MOMENT, "Отправление (у рейса — фактический вылет, если есть, иначе по расписанию)")
                .col("arrives_at", MOMENT, "Прибытие")
                .col("people", SMALLINT, "Человек: игроки и штаб")
                .pk("id").index("match_id"));
    }

    private static void events(Schema s) {
        s.group(G_EVENTS, "События матча: протокол, удары, лента поставщиков");
        s.add(Table.of("match_events", G_EVENTS, "Протокол матча потоком: каждое событие — период, миллисекунды от "
                        + "начала периода, момент события и момент получения, клуб, игрок, вид, исход, координаты "
                        + "(метры, поле 105 × 68, x — от своих ворот к чужим у команды события)")
                .title("События матча").rows("≈ 2,7 млн")
                .col("match_id", INT, "Матч").ref("matches")
                .col("seq", INT, "Номер события в матче — по времени события")
                .col("period", SMALLINT, "Период: 1, 2 — таймы, 3, 4 — дополнительное время, 5 — серия пенальти")
                .col("period_ms", INT, "Миллисекунды от начала периода")
                .col("occurred_at", MOMENT, "Момент события, секунды")
                .col("occurred_ms", SMALLINT, "Момент события, миллисекунды")
                .col("received_at", MOMENT, "Момент получения в протоколе (бывает позже и не по порядку), секунды")
                .col("received_ms", SMALLINT, "Момент получения, миллисекунды")
                .col("club_id", INT, "Клуб события; пусто — у начала и конца периода").nullable().ref("clubs")
                .col("player_id", INT, "Игрок").nullable().ref("players")
                .col("kind", TEXT, "Вид события")
                .values("pass", "carry", "shot", "goal", "own_goal", "foul", "yellow", "second_yellow", "red",
                        "substitution", "corner", "free_kick", "throw_in", "goal_kick", "offside", "tackle",
                        "interception", "clearance", "save", "var", "period_start", "period_end")
                .col("outcome", TEXT, "Исход: у передачи — complete/incomplete, у удара — goal, saved, blocked, "
                        + "off_target, post, own_goal, cancelled; у отбора — won/lost; у VAR — goal_cancelled, "
                        + "penalty_awarded, no_change").nullable()
                .values("complete", "incomplete", "goal", "saved", "blocked", "off_target", "post", "own_goal",
                        "cancelled", "won", "lost", "goal_cancelled", "penalty_awarded", "no_change")
                .col("x", DECIMAL, "Начало: x, м").scale(4, 1).nullable()
                .col("y", DECIMAL, "Начало: y, м").scale(4, 1).nullable()
                .col("end_x", DECIMAL, "Конец (передача, ведение, удар): x, м").scale(4, 1).nullable()
                .col("end_y", DECIMAL, "Конец: y, м").scale(4, 1).nullable()
                .col("player2_id", INT, "Второй игрок: адресат передачи, вышедший на замену, автор голевой передачи")
                .nullable().ref("players")
                .col("related_seq", INT, "Связанное событие: у гола — удар, у удара — голевая передача, у VAR — "
                        + "проверенное, у карточки — фол").nullable()
                .pk("match_id", "seq"));
        s.add(Table.of("shots", G_EVENTS, "Удары: часть тела, розыгрыш, расстояние и угол, xG учебной модели, исход, "
                        + "вратарь")
                .title("Удары").rows("≈ 35 тыс.")
                .col("match_id", INT, "Матч").ref("matches")
                .col("seq", INT, "Событие удара")
                .col("body_part", TEXT, "Часть тела").values("right_foot", "left_foot", "head", "other")
                .col("situation", TEXT, "Розыгрыш: open_play — игра, counter — контратака, set_piece — стандарт, "
                        + "penalty — пенальти (и серия)").values("open_play", "counter", "set_piece", "penalty")
                .col("distance_m", DECIMAL, "Расстояние до центра ворот, м").scale(4, 1)
                .col("angle_deg", DECIMAL, "Угол обзора ворот, градусы").scale(4, 1)
                .col("xg", DECIMAL, "Ожидаемые голы (xG) учебной модели, три знака").scale(4, 3)
                .col("outcome", TEXT, "Исход").values("goal", "saved", "blocked", "off_target", "post", "own_goal",
                        "cancelled")
                .col("goalkeeper_id", INT, "Вратарь соперника на поле").nullable().ref("players")
                .pk("match_id", "seq").fk(List.of("match_id", "seq"), "match_events"));
        s.add(Table.of("feed_messages", G_EVENTS, "Лента ключевых событий от двух выдуманных поставщиков: свой номер "
                        + "события, действие (new, update, delete), минута, игрок, отправлено и получено; дубли, "
                        + "опоздания, нарушенный порядок, поправки")
                .title("Лента поставщиков").rows("≈ 0,45 млн")
                .col("id", BIGINT, "Сообщение — по моменту получения")
                .col("provider", TEXT, "Поставщик данных: runa, skald").values("runa", "skald")
                .col("provider_event_id", TEXT, "Номер события у поставщика")
                .col("match_id", INT, "Матч").ref("matches")
                .col("action", TEXT, "Действие: new — новое, update — исправление, delete — отмена")
                .values("new", "update", "delete")
                .col("kind", TEXT, "Вид события").values("period_start", "period_end", "goal", "own_goal", "shot",
                        "corner", "foul", "free_kick", "goal_kick", "offside", "save", "yellow", "second_yellow", "red",
                        "substitution", "var")
                .col("minute", SMALLINT, "Минута игры по табло (у добавленного времени — 45 или 90, 105, 120)")
                .col("stoppage", SMALLINT, "Минута добавленного времени").nullable()
                .col("club_id", INT, "Клуб").nullable().ref("clubs")
                .col("player_id", INT, "Игрок").nullable().ref("players")
                .col("sent_at", MOMENT, "Отправлено поставщиком, секунды")
                .col("sent_ms", SMALLINT, "Отправлено, миллисекунды")
                .col("received_at", MOMENT, "Получено, секунды")
                .col("received_ms", SMALLINT, "Получено, миллисекунды")
                .pk("id").index("match_id"));
    }

    private static void awards(Schema s) {
        s.group(G_AWARDS, "Награды и статистика: награды сезона и месяца, гонка бомбардиров, команда тура");
        s.add(Table.of("awards", G_AWARDS, "Награды дивизионов: лучший игрок, бомбардир, вратарь и молодой игрок "
                        + "сезона; игрок и тренер месяца")
                .title("Награды").rows("≈ 130")
                .col("id", INT, "Награда — по объявлению")
                .col("season_id", INT, "Сезон дивизиона").ref("seasons")
                .col("kind", TEXT, "Вид: season_player, season_top_scorer, season_goalkeeper, season_young, "
                        + "month_player, month_coach")
                .values("season_player", "season_top_scorer", "season_goalkeeper", "season_young", "month_player",
                        "month_coach")
                .col("month", DATE, "Месяц (первое число) — у наград месяца").nullable()
                .col("player_id", INT, "Игрок").nullable().ref("players")
                .col("coach_id", INT, "Тренер").nullable().ref("coaches")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("value", DECIMAL, "Показатель: голы бомбардира, «сухие» матчи вратаря, средняя оценка, очки за "
                        + "матч тренера").scale(5, 2)
                .col("announced_at", MOMENT, "Объявлена")
                .pk("id"));
        s.add(Table.of("scorer_standings", G_AWARDS, "Гонка бомбардиров дивизиона: первые 20 после каждого тура "
                        + "(голы по событиям; при равенстве — меньше пенальти, потом меньше минут)")
                .title("Гонка бомбардиров").rows("≈ 3 700")
                .col("round_id", INT, "Тур").ref("rounds")
                .col("player_id", INT, "Игрок").ref("players")
                .col("place", SMALLINT, "Место")
                .col("club_id", INT, "Клуб на конец тура").ref("clubs")
                .col("goals", SMALLINT, "Голов")
                .col("penalties", SMALLINT, "Из них с пенальти")
                .col("assists", SMALLINT, "Голевых передач")
                .col("matches", SMALLINT, "Матчей сыграно")
                .col("minutes", INT, "Минут сыграно")
                .pk("round_id", "player_id"));
        s.add(Table.of("best_elevens", G_AWARDS, "Команда тура (лучшие оценки тура) и сезона (лучшие средние оценки), "
                        + "схема 4-3-3")
                .title("Команды тура и сезона").rows("≈ 2 100")
                .col("id", INT, "Место в команде")
                .col("season_id", INT, "Сезон дивизиона").ref("seasons")
                .col("round_id", INT, "Тур; пусто — команда сезона").nullable().ref("rounds")
                .col("slot", SMALLINT, "Место в схеме: 1 — вратарь, 2–5 — защитники, 6–8 — полузащитники, "
                        + "9–11 — нападающие")
                .col("position", TEXT, "Позиция").values("GK", "DF", "MF", "FW")
                .col("player_id", INT, "Игрок").ref("players")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("rating", DECIMAL, "Оценка за матч тура или средняя за сезон").scale(3, 1)
                .pk("id"));
    }
}
