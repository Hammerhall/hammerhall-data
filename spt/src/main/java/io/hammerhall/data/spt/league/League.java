package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.spt.SptInputs;
import io.hammerhall.data.spt.people.Names;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Мир лиги — итог симуляции {@link Sim}: справочник, игроки и их движения, расписание, матчи с событиями, таблица,
 * санкции, поездки, награды. Один во всех профилях (профиль отбирает только болельщиков и зрителей). Сущности —
 * простые классы с полями: их заполняет симуляция, модули пишут таблицы.
 */
public final class League {
    public static final Key<League> KEY = Key.of("spt.league");

    // ---------------------------------------------------------------- справочник

    public static final class Competition {
        public int id;
        public String code, nameRu, nameEn, kind;
        public Integer level;
    }

    public static final class Season {
        public int id;
        public Competition comp;
        /** Год начала: 2025 — сезон 2025/26. */
        public int year;
        public String label;
        public LocalDate startsOn, endsOn;
        public int teams, rounds;
        public int foreignSquad, foreignField;
        public final List<Club> clubs = new ArrayList<>();
        public final List<Round> roundList = new ArrayList<>();

        public boolean league() {
            return comp.kind.equals("league");
        }
    }

    public static final class Stadium {
        public int id;
        public String nameRu, nameEn, turf;
        public SptInputs.City city;
        public ZoneId zone;
        public double lat, lon;
        public int capacity, opened;
        public boolean heated;
        public final List<Sector> sectors = new ArrayList<>();
    }

    public static final class Sector {
        public int id;
        public Stadium stadium;
        public String code, stand, kind, gate;
        public int rows, seatsPerRow;

        public int seats() {
            return rows * seatsPerRow;
        }
    }

    public static final class Club {
        public int id;
        public Clubs.Def def;
        public Stadium stadium;
        public SptInputs.ClubCity city;
        public ZoneId zone;
        /** Сила (скрытая): база клуба 0..1; меняется только составом и тренером. */
        public double strength;
        /** Популярность: средняя посещаемость дома в 2025/26 (скрытая). */
        public int attendance;
        public Coach coach;
        /** Бонус «нового тренера»: матчей осталось и величина. */
        public int bumpLeft;
        public double bump;
        public final List<Player> roster = new ArrayList<>();
        /** Результаты дивизиона в сезоне: 3/1/0 по порядку матчей. */
        public final List<Integer> form = new ArrayList<>();
        public boolean inLeague;
        public char division;

        public String name() {
            return def.nameRu();
        }
    }

    public static final class Coach {
        public int id;
        public Names.Name name;
        public LocalDate birth;
        public String country;
        /** Мастерство (скрытое) — прибавка к силе клуба. */
        public double skill;
        public Club club;
    }

    public static final class Spell {
        public int id;
        public Coach coach;
        public Club club;
        public LocalDate from, to;
        public String reason;
    }

    public static final class Referee {
        public int id;
        public String first, last, category;
        public int birthYear, cityId;
        /** Строгость (скрытая): множитель карточек. */
        public double strictness;
    }

    // ---------------------------------------------------------------- игроки

    public static final class Player {
        public int id;
        public Names.Name name;
        public LocalDate birth;
        public String country, pos, foot;
        public int height;
        /** Мастерство (скрытое), 40..90. */
        public double rating;
        /** Клуб, в заявке которого игрок (или null). */
        public Club club;
        public Registration reg;
        public Contract main, loan;
        public LocalDate injuredUntil;
        public int shirt;

        public boolean foreign() {
            return !country.equals("RUS");
        }

        public int age(LocalDate on) {
            return java.time.Period.between(birth, on).getYears();
        }
    }

    public static final class Contract {
        public int id;
        public Player player;
        public Club club;
        public String kind;
        public LocalDate startsOn, endsOn, terminatedOn;
    }

    public static final class Transfer {
        public int id;
        public Player player;
        public Club from, to;
        public long at;
        public String kind;
        /** Сумма, копейки; 0 — нет. */
        public long fee;
    }

    public static final class Registration {
        public int id;
        public Player player;
        public Club club;
        public Season season;
        public int shirt;
        public LocalDate from, to;
        public boolean foreign;
    }

    public static final class Injury {
        public int id;
        public Player player;
        public Match match;
        public LocalDate started;
        public String kind;
        public int expectedDays;
        public LocalDate returned;
    }

    public static final class Suspension {
        public int id;
        public Player player;
        public String reason;
        public Match match;
        public LocalDate decided;
        public int games;
        /** Турнир, где отбывается: league или cup (стыки и Суперкубок — как дивизион). */
        public String scope;
        public Club club;
        public final List<Match> missed = new ArrayList<>();
        public boolean planted;
    }

    // ---------------------------------------------------------------- матчи

    public static final class Round {
        public int id;
        public Season season;
        public int no;
        public String stage;
        public LocalDate from, to;
    }

    public static final class Weather {
        public double temp, wind;
        public String precip, pitch;
    }

    public static final class Match {
        public int id;
        /** Порядок до нумерации: первоначальная дата. */
        public LocalDate originalDate;
        public Round round;
        public Club home, away;
        public Stadium stadium;
        public Referee referee;
        public LocalDate date;
        /** Начало по расписанию (0 — время не назначено) и факт (0 — не начинался). */
        public long scheduledAt, startedAt;
        public String status = "scheduled";
        public int hg = -1, ag = -1, hgHt, agHt, hgEt = -1, agEt = -1, hPens = -1, aPens = -1;
        public int added1 = -1, added2 = -1;
        public int attendance = -1;
        public boolean closedDoors, neutral;
        public Weather weather;
        public boolean extraTime;
        /** Голы по событиям (до технического поражения). */
        public int evHg = -1, evAg = -1;
        /** Протокол и составы — после игры. */
        public Engine.Result play;
        public boolean unusual;
        /** Конец матча (последний свисток), секунды. */
        public long endedAt;
        /** Ключ случайности матча: сезон, соревнование, стадия, хозяева, гости. */
        public long key;
        public int leg;
        public Match firstLeg;

        public boolean played() {
            return status.equals("played") || status.equals("awarded");
        }

        public Season season() {
            return round.season;
        }

        public boolean involves(Club c) {
            return home == c || away == c;
        }

        public Club winner() {
            if (hg > ag) return home;
            if (ag > hg) return away;
            if (hPens >= 0) return hPens > aPens ? home : away;
            return null;
        }
    }

    public static final class Change {
        public int id;
        public Match match;
        public long at;
        public String kind;
        public long oldAt, newAt;
    }

    public static final class Standing {
        public Round round;
        public Club club;
        public int place, played, won, drawn, lost, gf, ga, deducted, points;
    }

    public static final class Sanction {
        public int id;
        public Club club;
        public Season season;
        public Match match;
        public String kind, reason;
        public int points;
        public long decidedAt;
    }

    public static final class Trip {
        public int id;
        public Match match;
        public Club club;
        public String direction, mode;
        public int flightId;
        public int fromCity, toCity;
        public long departs, arrives;
        public int people;
    }

    // ---------------------------------------------------------------- награды

    public static final class Award {
        public int id;
        public Season season;
        public String kind;
        public LocalDate month;
        public Player player;
        public Coach coach;
        public Club club;
        public double value;
        public long announcedAt;
    }

    public static final class ScorerRow {
        public Round round;
        public Player player;
        public Club club;
        public int place, goals, pens, assists, matches, minutes;
    }

    public static final class ElevenRow {
        public int id;
        public Season season;
        public Round round;
        public int slot;
        public String pos;
        public Player player;
        public Club club;
        public double rating;
    }

    // ---------------------------------------------------------------- всё вместе

    public final List<Competition> competitions = new ArrayList<>();
    public final List<Season> seasons = new ArrayList<>();
    public final List<Stadium> stadiums = new ArrayList<>();
    public final List<Sector> sectors = new ArrayList<>();
    public final List<Club> clubs = new ArrayList<>();
    public final List<Coach> coaches = new ArrayList<>();
    public final List<Spell> spells = new ArrayList<>();
    public final List<Referee> referees = new ArrayList<>();
    public final List<Player> players = new ArrayList<>();
    public final List<Contract> contracts = new ArrayList<>();
    public final List<Transfer> transfers = new ArrayList<>();
    public final List<Registration> registrations = new ArrayList<>();
    public final List<Injury> injuries = new ArrayList<>();
    public final List<Suspension> suspensions = new ArrayList<>();
    public final List<Round> rounds = new ArrayList<>();
    public final List<Match> matches = new ArrayList<>();
    public final List<Change> changes = new ArrayList<>();
    public final List<Standing> standings = new ArrayList<>();
    public final List<Sanction> sanctions = new ArrayList<>();
    public final List<Trip> trips = new ArrayList<>();
    public final List<Award> awards = new ArrayList<>();
    public final List<ScorerRow> scorers = new ArrayList<>();
    public final List<ElevenRow> elevens = new ArrayList<>();
    /** Окна регистрации: [начало, конец] включительно, по сезонам — летнее и зимнее. */
    public final List<LocalDate[]> windows = new ArrayList<>();
    /** Перерывы, в которые лиговых матчей нет: зимняя пауза и окна сборных, [начало, конец] включительно. */
    public final List<LocalDate[]> breaks = new ArrayList<>();
    public final Map<String, Club> clubByName = new HashMap<>();
    public final Map<Integer, Competition> compById = new HashMap<>();
    /** Ключи заложенных нарушений (сводка — в журнал сборки). */
    public final Map<String, List<Integer>> planted = new HashMap<>();

    public Season season(String comp, int year) {
        for (Season s : seasons) if (s.comp.code.equals(comp) && s.year == year) return s;
        return null;
    }

    public void plant(String code, int key) {
        planted.computeIfAbsent(code, k -> new ArrayList<>()).add(key);
    }

    public boolean isPlanted(String code, int key) {
        List<Integer> l = planted.get(code);
        return l != null && l.contains(key);
    }
}
