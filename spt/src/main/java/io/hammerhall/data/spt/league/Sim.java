package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.SptInputs;
import io.hammerhall.data.spt.league.League.Club;
import io.hammerhall.data.spt.league.League.Coach;
import io.hammerhall.data.spt.league.League.Competition;
import io.hammerhall.data.spt.league.League.Contract;
import io.hammerhall.data.spt.league.League.Injury;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.league.League.Player;
import io.hammerhall.data.spt.league.League.Referee;
import io.hammerhall.data.spt.league.League.Registration;
import io.hammerhall.data.spt.league.League.Round;
import io.hammerhall.data.spt.league.League.Season;
import io.hammerhall.data.spt.league.League.Spell;
import io.hammerhall.data.spt.league.League.Stadium;
import io.hammerhall.data.spt.league.League.Suspension;
import io.hammerhall.data.spt.people.Names;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Симуляция лиги по дням: с июня 2025 (подготовка сезона 2025/26 — он берётся целиком, «предыстория берёт раньше только
 * начало») до конца окна. Случайность — от ключа сезона, матча, клуба и дня, поэтому продление окна историю не меняет.
 * Каждый день: переходы этого дня, травмы на тренировках, матчи по времени начала (составы, модель матча, карточки и
 * дисквалификации, травмы, отставки тренеров), жеребьёвки кубка, стыки, итоги сезона.
 */
public final class Sim {
    final League L = new League();
    final SptInputs.Loaded in;
    final RandomStreams rs;
    final Names names;
    final Period period;
    final LocalDate end;
    final long nowSec;
    final LocalDate nowDate;
    final Calendar.Busy busy = new Calendar.Busy();
    final Map<Integer, Calendar.Dates> dates = new TreeMap<>();
    /** Матчи по местной дате. */
    final TreeMap<LocalDate, List<Match>> byDate = new TreeMap<>();
    /** Переходы по дате исполнения. */
    final TreeMap<LocalDate, List<Deal>> deals = new TreeMap<>();
    /** Таблица сезона дивизиона по ходу: клуб → [игр, очков, разница, забито]. */
    final Map<Season, Map<Club, int[]>> live = new HashMap<>();
    /** Жёлтые карточки игрока в сезоне по турниру. */
    final Map<String, Integer> yellows = new HashMap<>();
    final Map<Player, List<Suspension>> activeSusp = new HashMap<>();
    final List<Coach> unemployed = new ArrayList<>();
    /** Матчей клуба в лиге при нынешнем тренере. */
    final Map<Club, Integer> coachGames = new HashMap<>();
    final Map<Club, Integer> sackedThisSeason = new HashMap<>();
    final Map<Club, LocalDate> lastPlayed = new HashMap<>();
    /** Свободные агенты (вне лиги, без клуба) — для подписаний вне окна. */
    final List<Player> freeAgents = new ArrayList<>();
    Referee unusualReferee;
    int idPlayer = 1, idContract = 1, idCoach = 1, idSpell = 1;
    boolean technicalPlanted;
    final Map<Season, Integer> unusualPlanted = new HashMap<>();

    /** Переход к исполнению в день {@code on}. */
    record Deal(LocalDate on, long at, Player player, Club from, Club to, String kind, long fee, boolean loanBack) {
    }

    Sim(SptInputs.Loaded in, RandomStreams rs, Period period) {
        this.in = in;
        this.rs = rs;
        this.period = period;
        this.names = new Names(in.firstNames, in.lastNames);
        this.end = period.to();
        this.nowSec = period.nowEpoch();
        this.nowDate = Period.localDate(nowSec, Calendar.MOSCOW);
    }

    /** Мир лиги: полная симуляция окна. */
    public static League run(SptInputs.Loaded in, RandomStreams rs, Period period) {
        Sim s = new Sim(in, rs, period);
        s.build();
        s.loop();
        s.finish();
        return s.L;
    }

    Rng rng(String stream, long... keys) {
        RandomStreams.Stream st = rs.stream("spt.league." + stream);
        return switch (keys.length) {
            case 0 -> st.at(0);
            case 1 -> st.at(keys[0]);
            case 2 -> st.at(keys[0], keys[1]);
            default -> st.at(keys[0], keys[1], keys[2]);
        };
    }

    static long epochDay(LocalDate d) {
        return d.toEpochDay();
    }

    // ================================================================ справочник

    void build() {
        String[][] comps = {{"asgard", "Асгард", "Asgard", "league", "1"}, {"midgard", "Мидгард", "Midgard", "league", "2"},
                {"cup", "Кубок Мьёльнира", "Mjolnir Cup", "cup", null},
                {"supercup", "Суперкубок «Девяти миров»", "Nine Worlds Super Cup", "supercup", null},
                {"playoff", "Стыковые матчи", "Promotion play-off", "playoff", null}};
        for (int i = 0; i < comps.length; i++) {
            Competition c = new Competition();
            c.id = i + 1;
            c.code = comps[i][0];
            c.nameRu = comps[i][1];
            c.nameEn = comps[i][2];
            c.kind = comps[i][3];
            c.level = comps[i][4] == null ? null : Integer.parseInt(comps[i][4]);
            L.competitions.add(c);
            L.compById.put(c.id, c);
        }
        for (int y = 2025; y <= 2027; y++) dates.put(y, new Calendar.Dates(y));
        for (Calendar.Dates d : dates.values()) {
            L.windows.add(new LocalDate[]{d.summerFrom, d.summerTo});
            L.windows.add(new LocalDate[]{d.winterFrom, d.winterTo});
            L.breaks.add(d.winterBreak);
            L.breaks.addAll(d.fifa);
        }
        // стадионы и клубы
        Map<String, Stadium> stadiums = new LinkedHashMap<>();
        int sid = 1, clubId = 1;
        for (Clubs.Def def : Clubs.ALL) {
            SptInputs.ClubCity cc = in.clubCities.get(def.city());
            Stadium st = stadiums.get(def.stadiumRu());
            if (st == null) {
                st = new Stadium();
                st.id = sid++;
                st.nameRu = def.stadiumRu();
                st.nameEn = def.stadiumEn();
                st.city = cc.world();
                st.zone = ZoneId.of(cc.world().zone());
                Rng r = rng("stadium", st.id);
                st.lat = StrictMath.round((cc.world().lat() + r.uniform(-0.04, 0.04)) * 1e6) / 1e6;
                st.lon = StrictMath.round((cc.world().lon() + r.uniform(-0.06, 0.06)) * 1e6) / 1e6;
                st.turf = def.turf();
                st.heated = def.heated();
                st.opened = def.opened();
                sectors(st, def.capacity(), r);
                stadiums.put(def.stadiumRu(), st);
                L.stadiums.add(st);
            }
            Club c = new Club();
            c.id = clubId++;
            c.def = def;
            c.stadium = st;
            c.city = cc;
            c.zone = st.zone;
            c.strength = def.strength();
            c.attendance = def.attendance();
            c.division = def.division();
            c.inLeague = def.division() != 'N';
            L.clubs.add(c);
            L.clubByName.put(def.nameRu(), c);
        }
        // судьи
        List<SptInputs.ClubCity> cities = new ArrayList<>(in.clubCities.values());
        for (int i = 1; i <= 60; i++) {
            Rng r = rng("referee", i);
            Referee ref = new Referee();
            ref.id = i;
            Names.Name n = names.male("RUS", r);
            ref.first = n.first();
            ref.last = n.last();
            ref.birthYear = 1974 + r.nextInt(23);
            ref.category = i <= 7 ? "fifa" : i <= 35 ? "national" : "first";
            ref.cityId = (r.chance(0.35) ? cities.get(0) : r.chance(0.25) ? cities.get(1) : cities.get(r.nextInt(cities.size())))
                    .world().id();
            ref.strictness = StrictMath.max(0.6, StrictMath.min(1.5, r.logNormal(1.0, 0.16)));
            L.referees.add(ref);
        }
        unusualReferee = L.referees.get(11);
        // тренеры и игроки клубов, играющих с начала окна
        for (Club c : L.clubs) {
            if (!c.inLeague) continue;
            hireCoach(c, LocalDate.of(2025 - rng("coach.since", c.id).nextInt(3), 6, 1), null, false);
            initialSquad(c, LocalDate.of(2025, 6, 1));
        }
    }

    /** Секторы стадиона: четыре трибуны, VIP — на западной, гостевой — на южной; вместимость — сумма мест. */
    void sectors(Stadium st, int capacity, Rng r) {
        String[][] stands = {{"west", "A", "0.32"}, {"east", "B", "0.30"}, {"north", "C", "0.19"}, {"south", "D", "0.19"}};
        for (String[] s : stands) {
            int cap = (int) (capacity * Double.parseDouble(s[2]));
            int n = StrictMath.max(2, (int) StrictMath.round(cap / 1300.0));
            int rows = StrictMath.max(8, StrictMath.min(36, (int) StrictMath.round(8 + capacity / 2500.0 + r.uniform(-2, 2))));
            if (s[0].equals("west")) {
                int vipN = capacity >= 20_000 ? 2 : 1;
                for (int v = 1; v <= vipN; v++) {
                    League.Sector sec = sector(st, "V" + v, "west", "vip", "V", StrictMath.max(4, rows / 3),
                            StrictMath.max(10, (int) (capacity * 0.012 / StrictMath.max(4, rows / 3.0))));
                    cap -= sec.seats();
                }
            }
            if (s[0].equals("south")) {
                int away = StrictMath.max(150, (int) (capacity * (capacity > 20_000 ? 0.05 : 0.08)));
                int ar = StrictMath.max(6, rows - 4);
                League.Sector sec = sector(st, "G1", "south", "away", "G", ar, (int) StrictMath.ceil(away / (double) ar));
                cap -= sec.seats();
            }
            int per = StrictMath.max(100, cap / n);
            for (int i = 1; i <= n; i++) {
                int seats = (int) StrictMath.ceil(per / (double) rows);
                String kind = s[0].equals("west") || s[0].equals("east") ? "center" : "behind_goal";
                sector(st, s[1] + i, s[0], kind, s[1] + (1 + (i - 1) / 3), rows, seats);
            }
        }
        int sum = 0;
        for (League.Sector sec : st.sectors) sum += sec.seats();
        st.capacity = sum;
    }

    League.Sector sector(Stadium st, String code, String stand, String kind, String gate, int rows, int perRow) {
        League.Sector sec = new League.Sector();
        sec.id = L.sectors.size() + 1;
        sec.stadium = st;
        sec.code = code;
        sec.stand = stand;
        sec.kind = kind;
        sec.gate = gate;
        sec.rows = rows;
        sec.seatsPerRow = perRow;
        st.sectors.add(sec);
        L.sectors.add(sec);
        return sec;
    }

    // ================================================================ тренеры

    static final String[] COACH_FOREIGN = {"SRB", "ESP", "PRT", "ITA", "HRV", "BLR", "ARM", "GEO"};

    Coach newCoach() {
        Coach co = new Coach();
        co.id = idCoach++;
        Rng r = rng("coach.new", co.id);
        co.country = r.chance(0.78) ? "RUS" : COACH_FOREIGN[r.nextInt(COACH_FOREIGN.length)];
        co.name = names.male(co.country, r);
        co.birth = LocalDate.of(1958 + r.nextInt(30), 1 + r.nextInt(12), 1 + r.nextInt(28));
        co.skill = 0.06 * r.gaussian();
        L.coaches.add(co);
        return co;
    }

    void hireCoach(Club c, LocalDate from, Rng r, boolean bump) {
        Coach co = null;
        if (r != null && !unemployed.isEmpty() && r.chance(0.3)) {
            co = unemployed.remove(r.nextInt(unemployed.size()));
        }
        if (co == null) co = newCoach();
        co.club = c;
        c.coach = co;
        Spell sp = new Spell();
        sp.id = idSpell++;
        sp.coach = co;
        sp.club = c;
        sp.from = from;
        L.spells.add(sp);
        coachGames.put(c, 0);
        if (bump) {
            c.bumpLeft = 4;
            c.bump = 0.14;
        }
    }

    void fireCoach(Club c, LocalDate last, String reason) {
        Coach co = c.coach;
        if (co == null) return;
        for (Spell sp : L.spells) if (sp.coach == co && sp.club == c && sp.to == null) {
            sp.to = last;
            sp.reason = reason;
        }
        co.club = null;
        c.coach = null;
        unemployed.add(co);
    }

    // ================================================================ игроки

    static final String[] FOREIGN_A = {"BRA", "BRA", "BRA", "ARG", "COL", "COL", "SRB", "SRB", "SRB", "HRV", "PRT", "ESP",
            "FRA", "NGA", "NGA", "GHA", "CIV", "CMR", "SEN", "BLR", "BLR", "KAZ", "ARM", "GEO", "UZB", "BIH", "PRY", "URY"};
    static final String[] FOREIGN_M = {"BLR", "BLR", "BLR", "KAZ", "KAZ", "ARM", "ARM", "GEO", "UZB", "UZB", "SRB", "BIH",
            "NGA", "GHA", "CMR"};

    /** Уровень клуба в оценках игроков. */
    static double level(Club c) {
        return 50 + 32 * c.strength;
    }

    Player newPlayer(String pos, String country, LocalDate birth, double rating, Rng r) {
        Player p = new Player();
        p.id = idPlayer++;
        p.pos = pos;
        p.country = country;
        p.name = names.male(country, r);
        p.birth = birth;
        double u = r.nextDouble();
        p.foot = u < 0.72 ? "right" : u < 0.94 ? "left" : "both";
        p.height = switch (pos) {
            case "GK" -> 184 + r.nextInt(14);
            case "DF" -> 177 + r.nextInt(17);
            case "MF" -> 168 + r.nextInt(19);
            default -> 172 + r.nextInt(20);
        };
        p.rating = StrictMath.max(40, StrictMath.min(90, rating));
        L.players.add(p);
        return p;
    }

    Contract contract(Player p, Club c, String kind, LocalDate from, LocalDate to) {
        Contract k = new Contract();
        k.id = idContract++;
        k.player = p;
        k.club = c;
        k.kind = kind;
        k.startsOn = from;
        k.endsOn = to;
        L.contracts.add(k);
        if (kind.equals("main")) p.main = k;
        else p.loan = k;
        return k;
    }

    /** Клуб, за который игрок играет: арендовавший, иначе по основному контракту. */
    static Club playsFor(Player p) {
        if (p.loan != null && p.loan.terminatedOn == null) return p.loan.club;
        return p.main == null ? null : p.main.club;
    }

    void initialSquad(Club c, LocalDate on) {
        Rng r = rng("squad.init", c.id);
        boolean top = c.division == 'A';
        int[] counts = top ? new int[]{3, 9, 10, 5} : new int[]{3, 8, 9, 5};
        String[] pos = {"GK", "DF", "MF", "FW"};
        int foreign = top ? 6 + (int) StrictMath.round(c.strength * 6) + r.nextInt(2) : r.nextInt(4);
        foreign = StrictMath.min(foreign, 12);
        double lvl = level(c);
        List<Player> made = new ArrayList<>();
        int k = 0;
        for (int pi = 0; pi < 4; pi++) {
            for (int i = 0; i < counts[pi]; i++, k++) {
                boolean young = i == counts[pi] - 1 && pi > 0 || (pi == 2 && i == counts[pi] - 2);
                int age = young ? 17 + r.nextInt(3) : 20 + (int) StrictMath.min(16, StrictMath.abs(r.gaussian() * 5) + r.nextInt(6));
                LocalDate birth = on.minusYears(age).minusDays(r.nextInt(365));
                String country = "RUS";
                double rt = lvl - 2 + r.gaussian() * 5 - (young ? 9 : 0) - (i >= counts[pi] - 2 ? 3 : 0);
                Player p = newPlayer(pos[pi], country, birth, rt, r);
                made.add(p);
            }
        }
        // иностранцы — лучшие места состава
        made.sort(Comparator.comparingDouble((Player p) -> -p.rating).thenComparingInt(p -> p.id));
        int f = 0;
        for (Player p : made) {
            if (f >= foreign) break;
            if (p.age(on) < 21) continue;
            String[] pool = top ? FOREIGN_A : FOREIGN_M;
            p.country = pool[r.nextInt(pool.length)];
            p.name = names.male(p.country, r);
            p.rating += 1.5;
            f++;
        }
        for (Player p : made) {
            LocalDate from = LocalDate.of(on.getYear() - r.nextInt(4), 7, 1);
            LocalDate to = LocalDate.of(on.getYear() + 1 + r.nextInt(4), 6, 30);
            contract(p, c, "main", from, to);
            c.roster.add(p);
        }
    }

    // ================================================================ сезоны

    Season newSeason(String comp, int y, List<Club> clubs) {
        Season s = new Season();
        s.id = L.seasons.size() + 1;
        s.comp = L.competitions.stream().filter(c -> c.code.equals(comp)).findFirst().orElseThrow();
        s.year = y;
        s.label = y + "/" + String.format("%02d", (y + 1) % 100);
        s.clubs.addAll(clubs);
        s.teams = clubs.size();
        s.foreignSquad = y >= 2026 ? 12 : 13;
        s.foreignField = y >= 2026 ? 7 : 8;
        L.seasons.add(s);
        if (s.league()) {
            Map<Club, int[]> t = new LinkedHashMap<>();
            for (Club c : clubs) t.put(c, new int[4]);
            live.put(s, t);
        }
        return s;
    }

    Round newRound(Season s, int no, String stage, LocalDate from, LocalDate to) {
        Round r = new Round();
        r.season = s;
        r.no = no;
        r.stage = stage;
        r.from = from;
        r.to = to;
        s.roundList.add(r);
        L.rounds.add(r);
        return r;
    }

    /** Подготовка сезона {@code y}: состав дивизионов, календарь, Суперкубок, предварительный раунд кубка, переходы. */
    void prepare(int y) {
        Calendar.Dates d = dates.get(y);
        List<Club> asg = new ArrayList<>(), mid = new ArrayList<>();
        for (Club c : L.clubs) {
            if (!c.inLeague) continue;
            if (c.division == 'A') asg.add(c);
            else mid.add(c);
        }
        Season sa = newSeason("asgard", y, asg);
        Season sm = newSeason("midgard", y, mid);
        List<Club> all = new ArrayList<>(asg);
        all.addAll(mid);
        Season cup = newSeason("cup", y, all);
        // Суперкубок: чемпион и обладатель кубка прошлого сезона (совпали — серебряный призёр)
        Club champ, cupWin;
        if (y == 2025) {
            champ = L.clubByName.get(Clubs.CHAMPION_2025);
            cupWin = L.clubByName.get(Clubs.CUP_WINNER_2025);
        } else {
            List<Club> prevTable = finalTable(L.season("asgard", y - 1));
            champ = prevTable.get(0);
            cupWin = cupWinner(y - 1);
            if (cupWin == null || cupWin == champ) cupWin = prevTable.get(1);
        }
        Season sc = newSeason("supercup", y, List.of(champ, cupWin));
        if (y <= 2026) newSeason("playoff", y, List.of());
        // календарь дивизионов
        schedule(sa, d, 30, d.asgardFirst);
        schedule(sm, d, 34, d.midgardFirst);
        sa.startsOn = sa.roundList.getFirst().from;
        sa.endsOn = sa.roundList.getLast().to;
        sm.startsOn = sm.roundList.getFirst().from;
        sm.endsOn = sm.roundList.getLast().to;
        // Суперкубок — на поле чемпиона
        Round rs1 = newRound(sc, 1, "supercup", d.supercup, d.supercup);
        sc.rounds = 1;
        sc.startsOn = d.supercup;
        sc.endsOn = d.supercup;
        Match smatch = match(rs1, champ, cupWin, champ.stadium, d.supercup, false);
        setTime(smatch, Calendar.pickTime(d.supercup, champ.zone, rng("time", smatch.key)), d.supercup.minusDays(30));
        // кубок: стадии и окна
        String[] stages = {"prelim", "r32", "r16", "qf", "sf", "final"};
        for (int i = 0; i < stages.length; i++) {
            LocalDate a = i < 5 ? d.cupWeeks[i] : d.cupFinal;
            LocalDate b = i < 5 ? a.plusDays(2) : d.cupFinal;
            newRound(cup, i + 1, stages[i], a, b);
        }
        cup.rounds = 6;
        cup.startsOn = cup.roundList.getFirst().from;
        cup.endsOn = d.cupFinal;
        // предварительный раунд: четверо слабейших «Мидгарда» (новички и низ прошлой таблицы)
        List<Club> weak = new ArrayList<>(mid);
        weak.sort(Comparator.comparingDouble((Club c) -> c.strength).thenComparingInt(c -> c.id));
        List<Club> pre = new ArrayList<>(weak.subList(0, 4));
        Rng r = rng("cup.draw", y, 0);
        r.shuffle(pre);
        for (int i = 0; i < 4; i += 2) cupTie(cup.roundList.getFirst(), pre.get(i), pre.get(i + 1), r);
        Season po = L.season("playoff", y);
        if (po != null) {
            newRound(po, 1, "leg1", d.playoff1, d.playoff1);
            newRound(po, 2, "leg2", d.playoff2, d.playoff2);
            po.rounds = 2;
            po.teams = 4;
            po.startsOn = d.playoff1;
            po.endsOn = d.playoff2;
        }
        ageAndRenew(y, d);
        planWindow(y, d.summerFrom, d.summerTo, true);
        summerCoaches(y, d);
    }

    /** Дивизион: окна туров, расписание Бергера на клубы в случайном порядке, день и время каждого матча. */
    void schedule(Season s, Calendar.Dates d, int rounds, LocalDate first) {
        List<Calendar.Window> ws = Calendar.leagueWindows(d, rounds, first);
        s.rounds = rounds;
        List<Club> order = new ArrayList<>(s.clubs);
        order.sort(Comparator.comparingInt(c -> c.id));
        Rng r = rng("berger", s.comp.id, s.year);
        r.shuffle(order);
        List<List<int[]>> fx = Calendar.berger(order.size());
        for (int i = 0; i < rounds; i++) {
            Calendar.Window w = ws.get(i);
            Round rd = newRound(s, i + 1, "round", w.from(), w.to());
            for (int[] p : fx.get(i)) {
                Club h = order.get(p[0]), a = order.get(p[1]);
                Match m = match(rd, h, a, h.stadium, null, false);
                LocalDate day = Calendar.pickDay(w, m, busy, rng("day", m.key));
                if (day == null) day = fallbackDay(w, m);
                placeOn(m, day);
                m.originalDate = day;
                long at = Calendar.pickTime(day, m.stadium.zone, rng("time", m.key));
                LocalDate announced = day.minusDays(24 + rng("announce", m.key).nextInt(24));
                setTime(m, at, announced);
            }
        }
    }

    /** Нет дня без нарушений — день с наибольшим зазором (такие случаи ловит самопроверка календаря). */
    LocalDate fallbackDay(Calendar.Window w, Match m) {
        LocalDate best = w.from();
        int bestGap = -1;
        for (LocalDate x = w.from(); !x.isAfter(w.to()); x = x.plusDays(1)) {
            if (!busy.stadiumFree(m.stadium, x, m)) continue;
            int g = 99;
            for (Club c : new Club[]{m.home, m.away}) {
                for (Match o : busy.near(c, x, 3)) if (o != m) g = StrictMath.min(g, (int) StrictMath.abs(ChronoUnit.DAYS.between(o.date, x)));
            }
            if (g > bestGap) {
                bestGap = g;
                best = x;
            }
        }
        return best;
    }

    Match match(Round rd, Club h, Club a, Stadium st, LocalDate day, boolean neutral) {
        Match m = new Match();
        m.round = rd;
        m.home = h;
        m.away = a;
        m.stadium = st;
        m.neutral = neutral;
        m.key = RandomStreams.fnv64(rd.season.comp.code + "|" + rd.season.year + "|" + rd.no + "|" + h.id + "|" + a.id);
        L.matches.add(m);
        if (day != null) {
            placeOn(m, day);
            m.originalDate = day;
        }
        return m;
    }

    void placeOn(Match m, LocalDate day) {
        if (m.date != null) {
            busy.remove(m);
            List<Match> l = byDate.get(m.date);
            if (l != null) l.remove(m);
        }
        m.date = day;
        busy.put(m);
        byDate.computeIfAbsent(day, k -> new ArrayList<>()).add(m);
    }

    /**
     * Время матча: в журнал — «назначено время» (за 3–7 недель), иногда сначала другое время и перенос по ТВ. Время,
     * назначаемое после «сейчас», в выпуск не попадает (у матча — только дата).
     */
    void setTime(Match m, long finalAt, LocalDate announcedOn) {
        Rng r = rng("tv", m.key);
        long announced = LocalDateTime.of(announcedOn, LocalTime.of(10 + r.nextInt(8), r.nextInt(60))).atZone(Calendar.MOSCOW)
                .toEpochSecond();
        int moves = r.chance(0.55) ? (r.chance(0.3) ? 2 : 1) : 0;
        long cur = finalAt;
        List<Long> chain = new ArrayList<>();
        chain.add(finalAt);
        for (int i = 0; i < moves; i++) {
            long alt = Calendar.pickTime(m.date, m.stadium.zone, r);
            if (alt == cur) alt = cur + (r.chance(0.5) ? 3600 : -3600);
            chain.add(0, alt);
            cur = alt;
        }
        long t = announced;
        long old = 0;
        long kickoffGuard = finalAt - 2 * 3600;
        while (chain.size() > 1 && announced + 86_400L * 12 * (chain.size() - 1) >= kickoffGuard) chain.removeFirst();
        for (int i = 0; i < chain.size(); i++) {
            League.Change ch = new League.Change();
            ch.match = m;
            ch.at = t;
            ch.kind = i == 0 ? "time_set" : "tv";
            ch.oldAt = old;
            ch.newAt = chain.get(i);
            if (t < nowSec) L.changes.add(ch);
            old = chain.get(i);
            t += 86_400L * (3 + r.nextInt(9)) + r.nextInt(7200);
        }
        m.scheduledAt = finalAt;
    }

    void logChange(Match m, long at, String kind, long oldAt, long newAt) {
        if (at >= nowSec) return;
        League.Change ch = new League.Change();
        ch.match = m;
        ch.at = at;
        ch.kind = kind;
        ch.oldAt = oldAt;
        ch.newAt = newAt;
        L.changes.add(ch);
    }

    // ================================================================ день за днём

    void loop() {
        LocalDate start = dates.get(2025).prep;
        LocalDate last = end.isBefore(nowDate) ? end : nowDate;
        for (LocalDate day = start; !day.isAfter(last); day = day.plusDays(1)) {
            for (Calendar.Dates d : dates.values()) {
                if (day.equals(d.prep)) prepare(d.y);
                if (day.equals(d.regStart)) registerSeason(d.y, day);
                if (day.equals(d.winterFrom)) planWindow(d.y, d.winterFrom, d.winterTo, false);
                if (day.equals(d.seasonEnd)) seasonEnd(d.y);
            }
            if (day.getDayOfMonth() == 1 && day.getMonthValue() == 7) julyFirst(day);
            if (day.getMonthValue() == 3 && day.getDayOfMonth() == 17 && day.getYear() <= 2027) deductions(day.getYear() - 1);
            boolean past = day.isBefore(nowDate);
            List<Deal> ds = past ? deals.remove(day) : null;
            if (ds != null) {
                ds.sort(Comparator.comparingLong(Deal::at).thenComparingInt(x -> x.player().id));
                for (Deal x : ds) execute(x);
            }
            if (past) {
                trainingInjuries(day);
                freeAgentSignings(day);
            }
            List<Match> today = byDate.get(day);
            if (today != null) {
                List<Match> ms = new ArrayList<>(today);
                ms.sort(Comparator.comparingLong((Match m) -> m.scheduledAt).thenComparingLong(m -> m.key));
                for (Match m : ms) {
                    if (!m.date.equals(day) || !m.status.equals("scheduled")) continue;
                    long ko = m.scheduledAt;
                    if (ko >= nowSec) continue;
                    if (weatherPostpone(m)) continue;
                    play(m);
                    afterMatch(m, day);
                }
            }
            cupProgress(day);
        }
    }

    // ================================================================ матч

    static final String[][] FORMATIONS = {{"4", "3", "3"}, {"4", "4", "2"}, {"4", "5", "1"}, {"3", "5", "2"}};

    void play(Match m) {
        Rng r = rng("match", m.key);
        Season s = m.season();
        m.weather = weather(m, rng("weather", m.key, epochDay(m.date)));
        m.referee = referee(m, r);
        Engine.Spec spec = new Engine.Spec();
        spec.key = m.key;
        m.startedAt = m.scheduledAt + (r.chance(0.7) ? r.nextInt(90) : 60 + r.nextInt(240));
        spec.kickoffMs = m.startedAt * 1000 + r.nextInt(1000);
        spec.home = team(m, m.home, true, r);
        spec.away = team(m, m.away, false, r);
        spec.strictness = m.referee.strictness;
        spec.closedDoors = m.closedDoors;
        spec.cardMul = derby(m.home, m.away) ? 1.3 : 1;
        if (m.weather.temp < -5) spec.goalMul = 0.9;
        String kind = s.comp.kind;
        spec.knockout = kind.equals("cup") || kind.equals("playoff") && m.leg == 2;
        spec.pensOnly = kind.equals("supercup");
        if (kind.equals("playoff") && m.leg == 2) {
            Match f = m.firstLeg;
            // хозяева второго матча были гостями первого
            spec.aggHome = f.ag;
            spec.aggAway = f.hg;
        }
        if (m.unusual) {
            Engine.Team thrower = spec.home.club == throwerOf(m) ? spec.home : spec.away;
            thrower.thrower = true;
        }
        Engine.Result res = null;
        for (int attempt = 0; attempt < (m.unusual ? 25 : 1); attempt++) {
            res = Engine.play(spec, rng("engine", m.key, attempt));
            if (!m.unusual) break;
            boolean homeThrows = spec.home.thrower;
            if (homeThrows ? res.hg < res.ag : res.ag < res.hg) break;
        }
        trim(res);
        m.play = res;
        m.status = "played";
        m.hg = res.hg;
        m.ag = res.ag;
        m.evHg = res.hg;
        m.evAg = res.ag;
        m.hgHt = res.hgHt;
        m.agHt = res.agHt;
        m.extraTime = res.extraTime;
        m.hgEt = res.hgEt;
        m.agEt = res.agEt;
        m.hPens = res.hPens;
        m.aPens = res.aPens;
        m.added1 = res.added1;
        m.added2 = res.added2;
        m.endedAt = res.endMs / 1000;
    }

    final Map<Match, Club> throwers = new HashMap<>();

    Club throwerOf(Match m) {
        return throwers.get(m);
    }

    static void trim(Engine.Result r) {
        int n = r.n;
        r.period = java.util.Arrays.copyOf(r.period, n);
        r.kind = java.util.Arrays.copyOf(r.kind, n);
        r.outcome = java.util.Arrays.copyOf(r.outcome, n);
        r.periodMs = java.util.Arrays.copyOf(r.periodMs, n);
        r.team = java.util.Arrays.copyOf(r.team, n);
        r.player = java.util.Arrays.copyOf(r.player, n);
        r.player2 = java.util.Arrays.copyOf(r.player2, n);
        r.related = java.util.Arrays.copyOf(r.related, n);
        r.occurred = java.util.Arrays.copyOf(r.occurred, n);
        r.received = java.util.Arrays.copyOf(r.received, n);
        r.x = java.util.Arrays.copyOf(r.x, n);
        r.y = java.util.Arrays.copyOf(r.y, n);
        r.ex = java.util.Arrays.copyOf(r.ex, n);
        r.ey = java.util.Arrays.copyOf(r.ey, n);
    }

    boolean derby(Club a, Club b) {
        for (Clubs.Derby d : Clubs.DERBIES) {
            if (d.a().equals(a.name()) && d.b().equals(b.name()) || d.b().equals(a.name()) && d.a().equals(b.name())) return true;
        }
        return false;
    }

    /** Разница поясов клубов, часы. */
    static int tzDiff(Club a, Club b, long at) {
        java.time.Instant i = java.time.Instant.ofEpochSecond(at);
        return StrictMath.abs(a.zone.getRules().getOffset(i).getTotalSeconds() - b.zone.getRules().getOffset(i).getTotalSeconds()) / 3600;
    }

    /** Состав на матч: доступные игроки заявки, схема тренера, лимит иностранцев на поле, запас. */
    Engine.Team team(Match m, Club c, boolean home, Rng r) {
        Season s = m.season();
        String scope = scope(m);
        Engine.Team t = new Engine.Team();
        t.club = c;
        t.foreignLimit = leagueSeasonOf(c, s.year) == null ? 7 : leagueSeasonOf(c, s.year).foreignField;
        List<Player> avail = new ArrayList<>();
        for (Player p : c.roster) {
            if (p.reg == null || p.reg.club != c) continue;
            if (p.injuredUntil != null && m.date.isBefore(p.injuredUntil)) continue;
            if (suspendedFor(p, scope, m.date)) continue;
            avail.add(p);
        }
        String[] f = FORMATIONS[c.coach == null ? 0 : StrictMath.floorMod(c.coach.id * 7L + 3, 4)];
        int[] need = {1, Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2])};
        String[] pos = {"GK", "DF", "MF", "FW"};
        boolean rotate = s.comp.kind.equals("cup") && c.division == 'A';
        Map<Player, Double> score = new HashMap<>();
        LocalDate last = lastPlayed.get(c);
        boolean tired = last != null && ChronoUnit.DAYS.between(last, m.date) <= 3;
        for (Player p : avail) score.put(p, p.rating + r.gaussian() * (rotate ? 6 : 2.5));
        Comparator<Player> best = Comparator.comparingDouble((Player p) -> -score.get(p)).thenComparingInt(p -> p.id);
        List<Player> xi = new ArrayList<>();
        List<String> xiPos = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            List<Player> cand = new ArrayList<>();
            for (Player p : avail) if (p.pos.equals(pos[i]) && !xi.contains(p)) cand.add(p);
            cand.sort(best);
            for (int k = 0; k < need[i] && k < cand.size(); k++) {
                xi.add(cand.get(k));
                xiPos.add(pos[i]);
            }
            int miss = need[i] - StrictMath.min(need[i], cand.size());
            for (int k = 0; k < miss; k++) {
                // нехватка на позиции — ближайшая позиция (не вратарь)
                Player alt = null;
                for (Player p : avail) {
                    if (xi.contains(p) || p.pos.equals("GK") && i > 0) continue;
                    if (alt == null || best.compare(p, alt) < 0) alt = p;
                }
                if (alt != null) {
                    xi.add(alt);
                    xiPos.add(pos[i]);
                }
            }
        }
        // лимит иностранцев на поле
        int limit = t.foreignLimit;
        while (true) {
            int fc = 0;
            for (Player p : xi) if (p.foreign()) fc++;
            if (fc <= limit) break;
            Player worst = null;
            for (Player p : xi) if (p.foreign() && (worst == null || score.get(p) < score.get(worst))) worst = p;
            int idx = xi.indexOf(worst);
            Player rep = null;
            for (Player p : avail) {
                if (xi.contains(p) || p.foreign() || p.pos.equals("GK") != xiPos.get(idx).equals("GK")) continue;
                double sc = score.get(p) + (p.pos.equals(xiPos.get(idx)) ? 5 : 0);
                if (rep == null || sc > score.get(rep) + (rep.pos.equals(xiPos.get(idx)) ? 5 : 0)) rep = p;
            }
            if (rep == null) {
                xi.remove(idx);
                xiPos.remove(idx);
            } else {
                xi.set(idx, rep);
            }
        }
        t.starters.addAll(xi);
        t.startPos.addAll(xiPos);
        List<Player> rest = new ArrayList<>();
        for (Player p : avail) if (!xi.contains(p)) rest.add(p);
        rest.sort(best);
        Player gk2 = null;
        for (Player p : rest) if (p.pos.equals("GK")) {
            gk2 = p;
            break;
        }
        if (gk2 != null) t.bench.add(gk2);
        for (Player p : rest) {
            if (t.bench.size() >= 9) break;
            if (p != gk2 && !p.pos.equals("GK")) t.bench.add(p);
        }
        // капитан — старший из сильных в старте
        Player cap = null;
        for (Player p : xi) {
            if (cap == null || p.age(m.date) * 2 + p.rating > cap.age(m.date) * 2 + cap.rating) cap = p;
        }
        t.captain = cap;
        double sum = 0, w = 0;
        for (int i = 0; i < xi.size(); i++) {
            double k = xiPos.get(i).equals("GK") ? 1.5 : 1;
            sum += xi.get(i).rating * k;
            w += k;
        }
        double avg = w == 0 ? 50 : sum / w;
        double pw = (avg - 66) / 6.0 - (11 - xi.size()) * 0.3;
        if (home && !m.neutral) pw += m.closedDoors ? 0.12 : 0.27;
        if (c.coach != null) pw += c.coach.skill;
        if (c.bumpLeft > 0) pw += c.bump * c.bumpLeft / 4.0;
        if (tired) pw -= 0.07;
        if (!home && tzDiff(m.home, m.away, m.scheduledAt) >= 4) pw -= 0.14;
        pw += 0.10 * r.gaussian();
        t.power = pw;
        return t;
    }

    League.Season leagueSeasonOf(Club c, int year) {
        for (Season s : L.seasons) if (s.year == year && s.league() && s.clubs.contains(c)) return s;
        return null;
    }

    /** Турнир для дисквалификаций: кубок отдельно, остальное — как дивизион. */
    static String scope(Match m) {
        return m.season().comp.kind.equals("cup") ? "cup" : "league";
    }

    boolean suspendedFor(Player p, String scope, LocalDate on) {
        List<Suspension> l = activeSusp.get(p);
        if (l == null) return false;
        for (Suspension s : l) {
            if (s.scope.equals(scope) && s.missed.size() < s.games && s.decided.isBefore(on)) return true;
        }
        return false;
    }

    Referee referee(Match m, Rng r) {
        if (m.unusual) return unusualReferee;
        boolean top = m.season().comp.code.equals("asgard") || m.season().comp.kind.equals("supercup")
                || m.season().comp.kind.equals("cup") && m.round.no >= 4 || m.season().comp.kind.equals("playoff");
        for (int k = 0; k < 50; k++) {
            Referee ref = top ? L.referees.get(r.nextInt(35)) : L.referees.get(7 + r.nextInt(53));
            if (ref == unusualReferee && !m.unusual) continue;
            if (ref.cityId == m.home.city.world().id() || ref.cityId == m.away.city.world().id()) continue;
            return ref;
        }
        return L.referees.get(20);
    }

    /** Погода к началу: по широте, долготе и дню года; мороз, осадки, ветер, состояние поля. */
    League.Weather weather(Match m, Rng r) {
        Stadium st = m.stadium;
        double lat = st.lat, lon = st.lon;
        double east = StrictMath.max(0, lon - 30);
        double annual = 32 - 0.47 * lat - 0.035 * east;
        double amp = 8 + 0.1 * lat + 0.06 * east;
        int doy = m.date.getDayOfYear();
        double t = annual + amp * StrictMath.cos(2 * StrictMath.PI * (doy - 200) / 365.0) + 3.2 * r.gaussian();
        League.Weather w = new League.Weather();
        w.temp = StrictMath.round(t * 10) / 10.0;
        double rain = 0.22;
        if (r.chance(rain)) w.precip = t < 0.5 ? "snow" : "rain";
        else w.precip = "none";
        w.wind = StrictMath.round(StrictMath.min(19.9, r.logNormal(3.4, 0.45)) * 10) / 10.0;
        boolean natural = !st.turf.equals("artificial");
        if (t < -5 && natural && !st.heated) w.pitch = "frozen";
        else if (w.precip.equals("rain") && natural && r.chance(0.35)) w.pitch = "heavy";
        else if (!w.precip.equals("none")) w.pitch = "wet";
        else w.pitch = "good";
        return w;
    }

    /** Снегопад на поле без подогрева — перенос (малая доля); новый день — ближайший допустимый через 1–20 дней. */
    boolean weatherPostpone(Match m) {
        Rng r = rng("weather.postpone", m.key, epochDay(m.date));
        League.Weather w = weather(m, rng("weather", m.key, epochDay(m.date)));
        if (!w.precip.equals("snow") || m.stadium.heated || !r.chance(0.45)) return false;
        if (!m.season().league()) return false;
        Calendar.Dates d = dates.get(m.season().year);
        long old = m.scheduledAt;
        for (int k = 1; k <= 25; k++) {
            LocalDate nd = m.date.plusDays(k);
            if (m.season().league() && d.blocked(nd)) continue;
            if (!busy.ok(m, nd)) continue;
            if (!busy.free(m.home, nd, m, 3) || !busy.free(m.away, nd, m, 3)) continue;
            long at = Calendar.pickTime(nd, m.stadium.zone, r);
            long announced = old - 3 * 3600 - r.nextInt(5 * 3600);
            placeOn(m, nd);
            m.scheduledAt = at;
            logChange(m, announced, "weather", old, at);
            return true;
        }
        m.status = "postponed";
        logChange(m, old - 4 * 3600, "postponed", old, 0);
        return true;
    }

    // ================================================================ после матча

    void afterMatch(Match m, LocalDate day) {
        Engine.Result res = m.play;
        Season s = m.season();
        String scope = scope(m);
        lastPlayed.put(m.home, day);
        lastPlayed.put(m.away, day);
        // дисквалификации, отбытые этим матчем
        for (Club c : new Club[]{m.home, m.away}) {
            for (Player p : c.roster) {
                List<Suspension> l = activeSusp.get(p);
                if (l == null) continue;
                for (Suspension su : l) {
                    if (su.scope.equals(scope) && su.missed.size() < su.games && su.decided.isBefore(day)) su.missed.add(m);
                }
            }
        }
        // карточки → дисквалификации
        for (Engine.Card c : res.cards) {
            Player p = c.player();
            if (c.red()) {
                Rng r = rng("red", m.key, p.id);
                boolean second = false;
                for (int i = 0; i < res.n; i++) {
                    if (res.kind[i] == Engine.SECOND_YELLOW && res.player[i] == p.id) second = true;
                }
                int games = second ? 1 : r.chance(0.7) ? 1 : r.chance(0.65) ? 2 : 3;
                suspend(p, "red", m, day.plusDays(1), games, scope);
            } else {
                String key = p.id + "|" + s.year + "|" + scope;
                int n = yellows.merge(key, 1, Integer::sum);
                int every = scope.equals("cup") ? 2 : 5;
                if (n % every == 0) suspend(p, "yellows", m, day.plusDays(1), 1, scope);
            }
        }
        // травмы в матче
        for (Engine.Hurt h : res.hurts) injure(h.player(), m, day, rng("hurt", m.key, h.player().id));
        // КДК: грубость, замеченная после матча (редко, чаще в дерби)
        Rng rk = rng("committee", m.key);
        if (rk.chance(derby(m.home, m.away) ? 0.05 : 0.008)) {
            Engine.Line l = res.lines.get(rk.nextInt(res.lines.size()));
            if (l.minutes > 0) suspend(l.player, "committee", m, day.plusDays(3 + rk.nextInt(4)), 2 + rk.nextInt(2), scope);
        }
        // лига: форма, таблица по ходу, тренеры
        if (s.league()) {
            int hp = m.hg > m.ag ? 3 : m.hg == m.ag ? 1 : 0, ap = m.ag > m.hg ? 3 : m.hg == m.ag ? 1 : 0;
            m.home.form.add(hp);
            m.away.form.add(ap);
            Map<Club, int[]> t = live.get(s);
            add(t.get(m.home), hp, m.hg, m.ag);
            add(t.get(m.away), ap, m.ag, m.hg);
            for (Club c : new Club[]{m.home, m.away}) {
                coachGames.merge(c, 1, Integer::sum);
                if (c.bumpLeft > 0) c.bumpLeft--;
                maybeSack(c, s, day);
            }
            plantTechnical(m, day);
            planUnusual(s, day);
        }
        incidents(m, day);
    }

    static void add(int[] row, int pts, int gf, int ga) {
        row[0]++;
        row[1] += pts;
        row[2] += gf - ga;
        row[3] += gf;
    }

    void suspend(Player p, String reason, Match m, LocalDate decided, int games, String scope) {
        Suspension su = new Suspension();
        su.player = p;
        su.reason = reason;
        su.match = m;
        su.decided = decided;
        su.games = games;
        su.scope = scope;
        su.club = p.club;
        L.suspensions.add(su);
        activeSusp.computeIfAbsent(p, k -> new ArrayList<>()).add(su);
    }

    static final String[] INJURY_KIND = {"muscle", "muscle", "muscle", "muscle", "muscle", "ligament", "ligament", "bruise",
            "bruise", "bruise", "concussion", "fracture"};
    static final int[] INJURY_DAYS = {14, 10, 21, 7, 28, 45, 30, 7, 5, 10, 12, 60};

    void injure(Player p, Match m, LocalDate day, Rng r) {
        int k = r.nextInt(INJURY_KIND.length);
        String kind = m == null && r.chance(0.25) ? "illness" : INJURY_KIND[k];
        int expected = kind.equals("illness") ? 5 + r.nextInt(8) : (int) StrictMath.max(3, INJURY_DAYS[k] * r.logNormal(1, 0.35));
        int actual = (int) StrictMath.max(2, expected * r.logNormal(1, 0.3));
        Injury inj = new Injury();
        inj.player = p;
        inj.match = m;
        inj.started = day;
        inj.kind = kind;
        inj.expectedDays = expected;
        LocalDate back = day.plusDays(actual);
        inj.returned = back;
        p.injuredUntil = back;
        L.injuries.add(inj);
    }

    void trainingInjuries(LocalDate day) {
        int mo = day.getMonthValue();
        if (mo == 6 && day.getDayOfMonth() < 20) return;
        for (Club c : L.clubs) {
            if (!c.inLeague) continue;
            Rng r = rng("training", c.id, epochDay(day));
            if (!r.chance(0.07)) continue;
            List<Player> l = new ArrayList<>();
            for (Player p : c.roster) if (p.reg != null && p.reg.club == c && (p.injuredUntil == null || !day.isBefore(p.injuredUntil))) l.add(p);
            if (l.isEmpty()) continue;
            injure(l.get(r.nextInt(l.size())), null, day, r);
        }
    }

    /** Отставка после серии поражений (3–5 за сезон в дивизионе); новый тренер — через 2–6 дней. */
    void maybeSack(Club c, Season s, LocalDate day) {
        List<Integer> f = c.form;
        int games = coachGames.getOrDefault(c, 0);
        if (games < 6 || f.size() < 6 || c.coach == null) return;
        int losses5 = 0;
        for (int i = f.size() - 5; i < f.size(); i++) if (f.get(i) == 0) losses5++;
        int pts5 = 0;
        for (int i = f.size() - 5; i < f.size(); i++) pts5 += f.get(i);
        Rng r = rng("sack", c.id, epochDay(day));
        double p = 0;
        if (losses5 >= 4) p = 0.10;
        else if (pts5 <= 2) p = 0.04;
        if (sackedThisSeason.getOrDefault(c, 0) >= 1) p *= 0.4;
        if (!r.chance(p)) return;
        fireCoach(c, day, r.chance(0.85) ? "sacked" : "resigned");
        sackedThisSeason.merge(c, 1, Integer::sum);
        hireCoach(c, day.plusDays(2 + r.nextInt(5)), r, true);
    }

    // ================================================================ санкции и заложенное

    /** Беспорядки болельщиков: следующий домашний матч дивизиона — без зрителей (решение через 3–6 дней). */
    void incidents(Match m, LocalDate day) {
        if (m.neutral || m.closedDoors) return;
        Rng r = rng("incident", m.key);
        if (!r.chance(derby(m.home, m.away) ? 0.25 : 0.022)) return;
        Club c = r.chance(0.6) ? m.home : m.away;
        LocalDate decided = day.plusDays(3 + r.nextInt(4));
        Match next = null;
        for (Match x : L.matches) {
            if (x.home != c || !x.season().league() || !x.status.equals("scheduled") || x.neutral || x.date.isAfter(end)) continue;
            if (x.date.isBefore(decided.plusDays(8))) continue;
            if (next == null || x.date.isBefore(next.date)) next = x;
        }
        if (next == null) return;
        long at = LocalDateTime.of(decided, LocalTime.of(15, r.nextInt(60))).atZone(Calendar.MOSCOW).toEpochSecond();
        if (at >= nowSec) return;
        next.closedDoors = true;
        League.Sanction s = new League.Sanction();
        s.club = c;
        s.season = next.season();
        s.match = next;
        s.kind = "closed_doors";
        s.reason = r.chance(0.6) ? "fan_misconduct" : "pyrotechnics";
        s.decidedAt = at;
        L.sanctions.add(s);
    }

    /**
     * Техническое поражение (заложено): в 2026/27 первый матч «Асгарда» с 12-го тура, выигранный 2:1, — у победителя
     * играл игрок, дисквалифицированный решением КДК за два дня до матча. По событиям 2:1, официально 0:3.
     */
    void plantTechnical(Match m, LocalDate day) {
        if (technicalPlanted || m.season().year != 2026 || !m.season().comp.code.equals("asgard") || m.round.no < 12) return;
        Club win = m.hg == 2 && m.ag == 1 ? m.home : m.ag == 2 && m.hg == 1 ? m.away : null;
        if (win == null) return;
        Player culprit = null;
        for (Engine.Line l : m.play.lines) {
            if (l.player.club != win || !l.start || l.pos.equals("GK") || suspendedFor(l.player, "league", day.plusDays(30))) continue;
            if (culprit == null || l.player.id < culprit.id) culprit = l.player;
        }
        if (culprit == null) return;
        technicalPlanted = true;
        Suspension su = new Suspension();
        su.player = culprit;
        su.reason = "committee";
        su.match = null;
        su.decided = day.minusDays(2);
        su.games = 2;
        su.scope = "league";
        su.club = win;
        su.planted = true;
        su.missed.add(m);
        L.suspensions.add(su);
        activeSusp.computeIfAbsent(culprit, k -> new ArrayList<>()).add(su);
        m.status = "awarded";
        if (win == m.home) {
            m.hg = 0;
            m.ag = 3;
        } else {
            m.hg = 3;
            m.ag = 0;
        }
        // таблица по ходу — официальный результат
        Map<Club, int[]> t = live.get(m.season());
        Club lose = win == m.home ? m.away : m.home;
        int[] w = t.get(win), l = t.get(lose);
        w[1] -= 3;
        w[2] -= 1 + 3;
        w[3] -= 2;
        l[1] += 3;
        l[2] += 1 + 3;
        l[3] += 3 - 1;
        win.form.set(win.form.size() - 1, 0);
        lose.form.set(lose.form.size() - 1, 3);
        League.Sanction s = new League.Sanction();
        s.club = win;
        s.season = m.season();
        s.match = m;
        s.kind = "technical_defeat";
        s.reason = "ineligible_player";
        s.decidedAt = LocalDateTime.of(day.plusDays(1), LocalTime.of(16, 0)).atZone(Calendar.MOSCOW).toEpochSecond();
        L.sanctions.add(s);
        L.plant("technical_defeat", 0);
    }

    /**
     * Матчи с необычным рисунком (заложено): за три тура до конца сезона «Асгарда» — по два матча, где команда середины
     * таблицы, которой нечего терять, играет с командой из зоны вылета; судья — один и тот же.
     */
    void planUnusual(Season s, LocalDate day) {
        if (!s.comp.code.equals("asgard") || s.year > 2026 || unusualPlanted.containsKey(s)) return;
        Round cur = null;
        for (Round r : s.roundList) if (!r.to.isAfter(day)) cur = r;
        if (cur == null || cur.no != s.rounds - 4) return;
        for (Match x : L.matches) if (x.round == cur && x.status.equals("scheduled")) return;
        unusualPlanted.put(s, 0);
        List<Club> table = liveOrder(s);
        int n = 0;
        for (int no = s.rounds - 2; no <= s.rounds && n < 2; no++) {
            for (Match x : L.matches) {
                if (n >= 2 || x.season() != s || x.round.no != no) continue;
                int ph = table.indexOf(x.home) + 1, pa = table.indexOf(x.away) + 1;
                Club safe = null;
                if (ph >= 7 && ph <= 11 && pa >= 13) safe = x.home;
                else if (pa >= 7 && pa <= 11 && ph >= 13) safe = x.away;
                if (safe == null) continue;
                x.unusual = true;
                throwers.put(x, safe);
                n++;
            }
        }
        unusualPlanted.put(s, n);
    }

    List<Club> liveOrder(Season s) {
        Map<Club, int[]> t = live.get(s);
        List<Club> l = new ArrayList<>(t.keySet());
        l.sort((a, b) -> {
            int[] x = t.get(a), y = t.get(b);
            if (x[1] != y[1]) return y[1] - x[1];
            if (x[2] != y[2]) return y[2] - x[2];
            if (x[3] != y[3]) return y[3] - x[3];
            return a.id - b.id;
        });
        return l;
    }

    /** Снятие очков за долги: по одному случаю в 2025/26 («Мидгард», −3) и 2026/27 («Асгард», −6). */
    void deductions(int y) {
        String comp = y == 2025 ? "midgard" : "asgard";
        Season s = L.season(comp, y);
        if (s == null) return;
        List<Club> l = new ArrayList<>(s.clubs);
        l.sort(Comparator.comparingDouble((Club c) -> c.strength).thenComparingInt(c -> c.id));
        Club c = l.get(y == 2025 ? 2 : 1);
        League.Sanction sn = new League.Sanction();
        sn.club = c;
        sn.season = s;
        sn.kind = "points_deduction";
        sn.reason = "debt";
        sn.points = y == 2025 ? 3 : 6;
        sn.decidedAt = LocalDateTime.of(LocalDate.of(y + 1, 3, 17), LocalTime.of(14, 30)).atZone(Calendar.MOSCOW).toEpochSecond();
        L.sanctions.add(sn);
    }

    // ================================================================ кубок, стыки, итоги сезона

    void cupTie(Round rd, Club a, Club b, Rng r) {
        // хозяева — клуб низшего дивизиона, при равенстве — первый по жребию
        Club h = a, g = b;
        if (a.division == 'A' && b.division != 'A') {
            h = b;
            g = a;
        }
        boolean fin = rd.stage.equals("final");
        Stadium st = h.stadium;
        if (fin) {
            st = null;
            List<Stadium> big = new ArrayList<>(L.stadiums);
            big.sort(Comparator.comparingInt((Stadium s) -> -s.capacity).thenComparingInt(s -> s.id));
            for (Stadium s : big) if (s != h.stadium && s != g.stadium) {
                st = s;
                break;
            }
        }
        Match m = match(rd, h, g, st, null, fin);
        LocalDate day = null;
        for (LocalDate d = rd.from; !d.isAfter(rd.to); d = d.plusDays(1)) {
            if (busy.ok(m, d) && (day == null || d.getDayOfWeek() == java.time.DayOfWeek.WEDNESDAY)) day = d;
        }
        if (day == null) {
            // кубок важнее: переносим соседний лиговый матч клуба
            day = fin ? rd.from : rd.from.plusDays(1);
            for (Club c : new Club[]{h, g}) {
                for (Match o : busy.near(c, day, 2)) {
                    if (o == m || !o.season().league() || !o.status.equals("scheduled")) continue;
                    moveForCup(o, day);
                }
            }
        }
        placeOn(m, day);
        m.originalDate = day;
        long at = fin ? LocalDateTime.of(day, LocalTime.of(19, 0)).atZone(m.stadium.zone).toEpochSecond()
                : Calendar.pickTime(day, m.stadium.zone, rng("time", m.key));
        LocalDate drawDay = rd.from.minusDays(fin ? 30 : 10);
        setTime(m, at, drawDay);
    }

    void moveForCup(Match o, LocalDate cupDay) {
        Rng r = rng("cupmove", o.key);
        Calendar.Window w = new Calendar.Window(o.round.from, o.round.to, false);
        for (LocalDate d = w.from(); !d.isAfter(w.to()); d = d.plusDays(1)) {
            if (StrictMath.abs(ChronoUnit.DAYS.between(d, cupDay)) < 2) continue;
            busy.remove(o);
            boolean ok = busy.ok(o, d);
            busy.put(o);
            if (!ok) continue;
            long old = o.scheduledAt;
            placeOn(o, d);
            long at = Calendar.pickTime(d, o.stadium.zone, r);
            o.scheduledAt = at;
            logChange(o, cupDay.minusDays(9).atStartOfDay(ZoneOffset.UTC).toEpochSecond() + 36_000, "cup", old, at);
            return;
        }
    }

    final Set<Round> drawn = new HashSet<>();

    /** После каждой стадии кубка — жеребьёвка следующей; после конца дивизионов — стыки. */
    void cupProgress(LocalDate day) {
        for (Season s : L.seasons) {
            if (!s.comp.code.equals("cup")) continue;
            for (int i = 0; i < s.roundList.size() - 1; i++) {
                Round rd = s.roundList.get(i), next = s.roundList.get(i + 1);
                if (rd.to.isAfter(day) || drawn.contains(next)) continue;
                if (next.from.isAfter(end)) continue;
                List<Club> winners = new ArrayList<>();
                boolean done = true;
                int count = 0;
                for (Match m : L.matches) {
                    if (m.round != rd) continue;
                    count++;
                    if (!m.played()) done = false;
                    else winners.add(m.winner());
                }
                if (!done || count == 0) continue;
                if (i == 0) {
                    // к двум победителям — 30 остальных
                    Set<Club> pre = new HashSet<>();
                    for (Match m : L.matches) if (m.round == rd) {
                        pre.add(m.home);
                        pre.add(m.away);
                    }
                    for (Club c : s.clubs) if (!pre.contains(c)) winners.add(c);
                }
                // жеребьёвка — до «сейчас»: позже участники неизвестны
                long drawAt = LocalDateTime.of(day.plusDays(1), LocalTime.of(13, 0)).atZone(Calendar.MOSCOW).toEpochSecond();
                if (drawAt >= nowSec) continue;
                drawn.add(next);
                winners.sort(Comparator.comparingInt(c -> c.id));
                Rng r = rng("cup.draw", s.year, next.no);
                r.shuffle(winners);
                for (int k = 0; k + 1 < winners.size(); k += 2) cupTie(next, winners.get(k), winners.get(k + 1), r);
            }
        }
        for (Calendar.Dates d : dates.values()) {
            if (!day.equals(d.leagueEnd.plusDays(1))) continue;
            Season po = L.season("playoff", d.y);
            if (po == null) continue;
            List<Club> a = finalTable(L.season("asgard", d.y)), m = finalTable(L.season("midgard", d.y));
            po.clubs.add(a.get(12));
            po.clubs.add(a.get(13));
            po.clubs.add(m.get(2));
            po.clubs.add(m.get(3));
            // 13-й «Асгарда» — с 4-м «Мидгарда», 14-й — с 3-м; первый матч — у клуба «Мидгарда»
            Club[][] pairs = {{m.get(3), a.get(12)}, {m.get(2), a.get(13)}};
            for (Club[] p : pairs) {
                Round r1 = po.roundList.get(0), r2 = po.roundList.get(1);
                Match m1 = match(r1, p[0], p[1], p[0].stadium, null, false);
                m1.leg = 1;
                LocalDate d1 = r1.from;
                placeOn(m1, d1);
                m1.originalDate = d1;
                setTime(m1, LocalDateTime.of(d1, LocalTime.of(19, 0)).atZone(m1.stadium.zone).toEpochSecond(), day);
                Match m2 = match(r2, p[1], p[0], p[1].stadium, null, false);
                m2.leg = 2;
                m2.firstLeg = m1;
                placeOn(m2, r2.from);
                m2.originalDate = r2.from;
                setTime(m2, LocalDateTime.of(r2.from, LocalTime.of(18, 0)).atZone(m2.stadium.zone).toEpochSecond(), day);
            }
        }
    }

    /** Итоговая таблица дивизиона (по правилам равенства — {@link Standings}). */
    List<Club> finalTable(Season s) {
        return Standings.order(L, s, null);
    }

    Club cupWinner(int y) {
        Season s = L.season("cup", y);
        for (Match m : L.matches) if (m.season() == s && m.round.stage.equals("final") && m.played()) return m.winner();
        return null;
    }

    /** Итоги сезона: обмен между дивизионами, стыки, вылет из лиги и новички снизу. */
    void seasonEnd(int y) {
        Season sa = L.season("asgard", y), sm = L.season("midgard", y);
        if (sa == null || sm == null) return;
        List<Club> a = finalTable(sa), m = finalTable(sm);
        Set<Club> toA = new HashSet<>(List.of(m.get(0), m.get(1))), toM = new HashSet<>(List.of(a.get(14), a.get(15)));
        Season po = L.season("playoff", y);
        if (po != null) {
            for (Match x : L.matches) {
                if (x.season() != po || x.leg != 2 || !x.played()) continue;
                int midG = x.ag + x.firstLeg.hg, asgG = x.hg + x.firstLeg.ag;
                Club asg = x.home, mid = x.away;
                boolean asgWins = asgG > midG || asgG == midG && x.hPens > x.aPens;
                if (!asgWins) {
                    toA.add(mid);
                    toM.add(asg);
                }
            }
        }
        List<Club> out = List.of(m.get(16), m.get(17));
        for (Club c : toA) c.division = 'A';
        for (Club c : toM) c.division = 'M';
        for (Club c : out) {
            c.division = 'X';
            c.inLeague = false;
            fireCoach(c, dates.get(y).seasonEnd, "contract_end");
        }
        for (Club c : L.clubs) {
            if (c.def.division() == 'N' && c.def.joins() == y - 2024) {
                c.inLeague = true;
                c.division = 'M';
                hireCoach(c, LocalDate.of(y + 1, 6, 1).minusYears(rng("coach.since", c.id).nextInt(2)), null, false);
                initialSquad(c, LocalDate.of(y + 1, 6, 1));
            }
        }
        sackedThisSeason.clear();
        for (Club c : L.clubs) c.form.clear();
    }

    // ================================================================ заявки, контракты, переходы

    /** Заявки сезона: игроки под контрактом клубов дивизионов; иностранцы — в пределах лимита (лучшие). */
    void registerSeason(int y, LocalDate day) {
        for (Player p : L.players) {
            if (p.reg != null && p.reg.season.year < y) {
                if (p.reg.to == null) p.reg.to = day;
                p.reg = null;
                p.club = null;
            }
        }
        for (Season s : L.seasons) {
            if (s.year != y || !s.league()) continue;
            for (Club c : s.clubs) {
                List<Player> l = new ArrayList<>();
                for (Player p : c.roster) if (playsFor(p) == c && contractValid(p, day.plusDays(20))) l.add(p);
                l.sort(Comparator.comparingDouble((Player p) -> -p.rating).thenComparingInt(p -> p.id));
                int foreign = 0;
                Set<Integer> shirts = new HashSet<>();
                for (Player p : l) {
                    if (p.foreign()) {
                        if (foreign >= s.foreignSquad) continue;
                        foreign++;
                    }
                    register(p, c, s, day, shirts);
                }
            }
        }
    }

    boolean contractValid(Player p, LocalDate on) {
        Contract k = p.loan != null && p.loan.terminatedOn == null ? p.loan : p.main;
        return k != null && !on.isAfter(k.endsOn) && k.terminatedOn == null;
    }

    Set<Integer> shirtsOf(Club c, Season s) {
        Set<Integer> out = new HashSet<>();
        for (Player p : c.roster) if (p.reg != null && p.reg.club == c && p.reg.season == s) out.add(p.reg.shirt);
        return out;
    }

    void register(Player p, Club c, Season s, LocalDate day, Set<Integer> shirts) {
        if (p.reg != null && p.reg.to == null) p.reg.to = day;
        Registration reg = new Registration();
        reg.player = p;
        reg.club = c;
        reg.season = s;
        reg.from = day;
        reg.foreign = p.foreign();
        Rng r = rng("shirt", p.id, s.id);
        int shirt = p.shirt;
        if (shirt <= 0 || shirts.contains(shirt)) {
            if (p.pos.equals("GK")) {
                for (int g : new int[]{1, 16, 35, 30, 31, 41, 12, 13}) if (!shirts.contains(g)) {
                    shirt = g;
                    break;
                }
            } else {
                for (int k = 0; k < 200; k++) {
                    int x = k < 30 ? 2 + r.nextInt(29) : 2 + r.nextInt(97);
                    if (!shirts.contains(x) && x != 1 && x != 16) {
                        shirt = x;
                        break;
                    }
                }
            }
        }
        shirts.add(shirt);
        p.shirt = shirt;
        reg.shirt = shirt;
        p.reg = reg;
        p.club = c;
        L.registrations.add(reg);
    }

    void deregister(Player p, LocalDate day) {
        if (p.reg != null && p.reg.to == null) {
            if (p.reg.from.equals(day)) {
                L.registrations.remove(p.reg);
            } else {
                p.reg.to = day;
            }
        }
        p.reg = null;
        p.club = null;
    }

    /** Возраст и мастерство; продления и уходы по истечении контракта (решение — в начале лета). */
    void ageAndRenew(int y, Calendar.Dates d) {
        LocalDate expiry = LocalDate.of(y, 6, 30);
        for (Club c : L.clubs) {
            if (!c.inLeague) continue;
            for (Player p : new ArrayList<>(c.roster)) {
                Rng r = rng("renew", p.id, y);
                int age = p.age(LocalDate.of(y, 7, 1));
                double delta = age <= 21 ? 2.3 : age <= 25 ? 0.9 : age <= 29 ? 0.1 : age <= 32 ? -1.0 : -2.4;
                p.rating = StrictMath.max(40, StrictMath.min(90, p.rating + delta + r.gaussian()));
                if (p.main == null || p.main.club != c || !p.main.endsOn.equals(expiry)) continue;
                double med = median(c);
                boolean renew = age <= 31 && p.rating >= med - 2.5 && r.chance(0.75) || age <= 22 && r.chance(0.6);
                if (renew) {
                    contract(p, c, "main", LocalDate.of(y, 7, 1), LocalDate.of(y + 1 + r.nextInt(3), 6, 30));
                } else {
                    // уходит 1 июля свободным агентом: в другой клуб лиги или из лиги
                    Club to = r.chance(0.3) ? buyerFor(p, c, y, r) : null;
                    long at = LocalDateTime.of(LocalDate.of(y, 7, 1), LocalTime.of(11 + r.nextInt(9), r.nextInt(60)))
                            .atZone(Calendar.MOSCOW).toEpochSecond();
                    addDeal(new Deal(LocalDate.of(y, 7, 1), at, p, c, to, "free_agent", 0, false));
                }
            }
        }
    }

    static double median(Club c) {
        List<Double> l = new ArrayList<>();
        for (Player p : c.roster) if (playsFor(p) == c) l.add(p.rating);
        if (l.isEmpty()) return 60;
        l.sort(Double::compare);
        return l.get(l.size() / 2);
    }

    /** Клуб лиги, которому игрок нужен (по позиции и уровню). */
    Club buyerFor(Player p, Club from, int y, Rng r) {
        List<Club> cand = new ArrayList<>();
        for (Club c : L.clubs) {
            if (!c.inLeague || c == from) continue;
            double lvl = level(c);
            if (p.rating >= lvl - 8 && p.rating <= lvl + 6) cand.add(c);
        }
        if (cand.isEmpty()) return null;
        cand.sort(Comparator.comparingInt(c -> c.id));
        return cand.get(r.nextInt(cand.size()));
    }

    void addDeal(Deal d) {
        deals.computeIfAbsent(d.on(), k -> new ArrayList<>()).add(d);
    }

    /** 1 июля: истекли контракты и аренды — возвраты из аренды. */
    void julyFirst(LocalDate day) {
        LocalDate june30 = day.minusDays(1);
        for (Player p : new ArrayList<>(L.players)) {
            Contract loan = p.loan;
            if (loan != null && loan.terminatedOn == null && loan.endsOn.equals(june30)) {
                Club from = loan.club;
                p.loan = null;
                Club parent = p.main == null ? null : p.main.club;
                long at = LocalDateTime.of(day, LocalTime.of(10, 0)).atZone(Calendar.MOSCOW).toEpochSecond()
                        + rng("loanback", p.id).nextInt(3600);
                transfer(p, from, parent, at, "loan_return", 0);
                from.roster.remove(p);
                deregister(p, day);
                if (parent != null && p.main.endsOn.isBefore(day)) {
                    // контракт с владельцем истёк — игрок уходит свободным агентом
                    transfer(p, parent, null, at + 600, "free_agent", 0);
                    parent.roster.remove(p);
                    freeAgents.add(p);
                    continue;
                }
                if (parent != null) {
                    if (!parent.roster.contains(p)) parent.roster.add(p);
                    Season s = leagueSeasonOf(parent, day.getYear());
                    if (parent.inLeague && s != null && contractValid(p, day) && canRegister(parent, s, p)) {
                        register(p, parent, s, day, shirtsOf(parent, s));
                    }
                }
            }
        }
    }

    boolean canRegister(Club c, Season s, Player p) {
        int n = 0, f = 0;
        for (Player x : c.roster) {
            if (x.reg != null && x.reg.club == c && x.reg.season == s) {
                n++;
                if (x.foreign()) f++;
            }
        }
        if (n >= 30) return false;
        return !p.foreign() || f < s.foreignSquad;
    }

    League.Transfer transfer(Player p, Club from, Club to, long at, String kind, long fee) {
        League.Transfer t = new League.Transfer();
        t.player = p;
        t.from = from;
        t.to = to;
        t.at = at;
        t.kind = kind;
        t.fee = fee;
        L.transfers.add(t);
        return t;
    }

    /** Цена перехода, копейки: от мастерства и возраста. */
    static long fee(Player p, LocalDate on, Rng r) {
        double base = StrictMath.exp(0.17 * (p.rating - 60)) * 4_000_000;
        int age = p.age(on);
        if (age >= 30) base *= 0.55;
        if (age <= 22) base *= 1.3;
        long rub = (long) (base * r.logNormal(1, 0.35) / 100_000) * 100_000;
        return StrictMath.max(500_000, rub) * 100;
    }

    /**
     * План окна регистрации: продажи из «Мидгарда» в «Асгард», продажи за пределы лиги, аренды молодых из «Асгарда»
     * в «Мидгард», покупки извне; иностранцы сверх лимита — на продажу. Дата сделки — в окне, пик — последний день.
     */
    void planWindow(int y, LocalDate from, LocalDate to, boolean summer) {
        List<Club> clubs = new ArrayList<>();
        for (Club c : L.clubs) if (c.inLeague) clubs.add(c);
        int days = (int) ChronoUnit.DAYS.between(from, to) + 1;
        Season ref = null;
        for (Season s : L.seasons) if (s.year == y && s.league()) ref = s;
        int limit = ref == null ? 12 : ref.foreignSquad;
        Set<Player> taken = new HashSet<>();
        for (Club c : clubs) {
            Rng r = rng(summer ? "window.summer" : "window.winter", c.id, y);
            List<Player> own = new ArrayList<>();
            for (Player p : c.roster) if (playsFor(p) == c && (p.main != null && p.main.club == c)) own.add(p);
            own.sort(Comparator.comparingDouble((Player p) -> -p.rating).thenComparingInt(p -> p.id));
            int sells = summer ? 2 + r.nextInt(3) : r.nextInt(3);
            int foreign = 0;
            for (Player p : own) if (p.foreign()) foreign++;
            // иностранцы сверх лимита
            List<Player> surplusForeign = new ArrayList<>();
            if (foreign > limit) {
                for (int i = own.size() - 1; i >= 0 && surplusForeign.size() < foreign - limit; i--) {
                    if (own.get(i).foreign()) surplusForeign.add(own.get(i));
                }
            }
            for (Player p : surplusForeign) {
                if (!taken.add(p)) continue;
                Club buyer = buyerFor(p, c, y, r);
                if (buyer != null && buyer.division == 'A' && c.division == 'A') buyer = null;
                LocalDate on = dealDay(from, days, r);
                addDeal(new Deal(on, dealMoment(on, r), p, c, buyer, "transfer", fee(p, on, r), false));
            }
            for (int k = 0; k < sells && !own.isEmpty(); k++) {
                Player p = own.get(r.nextInt(StrictMath.min(own.size(), c.division == 'A' ? 6 : 4)));
                if (!taken.add(p) || p.age(from) > 33) continue;
                Club buyer;
                if (c.division == 'A') buyer = r.chance(0.35) ? strongerBuyer(c, r) : null;
                else buyer = r.chance(0.7) ? strongerBuyer(c, r) : null;
                LocalDate on = dealDay(from, days, r);
                addDeal(new Deal(on, dealMoment(on, r), p, c, buyer, "transfer", fee(p, on, r), false));
            }
            // аренды молодых: «Асгард» → «Мидгард»
            if (c.division == 'A') {
                int loans = summer ? 1 + r.nextInt(3) : r.nextInt(2);
                List<Player> young = new ArrayList<>();
                for (Player p : own) if (p.age(from) <= 22 && !taken.contains(p) && p.loan == null) young.add(p);
                young.sort(Comparator.comparingInt(p -> p.id));
                for (int k = 0; k < loans && !young.isEmpty(); k++) {
                    Player p = young.remove(r.nextInt(young.size()));
                    taken.add(p);
                    Club to2 = weakerTaker(r);
                    if (to2 == null) continue;
                    LocalDate on = dealDay(from, days, r);
                    addDeal(new Deal(on, dealMoment(on, r), p, c, to2, "loan", r.chance(0.15) ? 5_000_000_00L : 0, false));
                }
            }
            // покупки извне: игроки со стороны (иностранцы — в «Асгард» чаще)
            int buys = summer ? 3 + r.nextInt(3) : r.nextInt(3);
            for (int k = 0; k < buys; k++) {
                String[] posAll = {"GK", "DF", "DF", "MF", "MF", "MF", "FW", "FW"};
                String pos = posAll[r.nextInt(posAll.length)];
                boolean foreignBuy = c.division == 'A' ? r.chance(0.5) : r.chance(0.12);
                String country = foreignBuy ? (c.division == 'A' ? FOREIGN_A : FOREIGN_M)[r.nextInt(c.division == 'A' ? FOREIGN_A.length : FOREIGN_M.length)] : "RUS";
                LocalDate on = dealDay(from, days, r);
                int age = 20 + r.nextInt(12);
                Player p = newPlayerLater(pos, country, on.minusYears(age).minusDays(r.nextInt(365)),
                        level(c) - 1 + r.gaussian() * 4 + (foreignBuy ? 2 : 0), r);
                addDeal(new Deal(on, dealMoment(on, r), p, null, c, "transfer", fee(p, on, r), false));
            }
            // выпускники академии — летом
            if (summer) {
                int grads = r.nextInt(3);
                for (int k = 0; k < grads; k++) {
                    String pos = new String[]{"DF", "MF", "MF", "FW"}[r.nextInt(4)];
                    LocalDate on = LocalDate.of(y, 7, 1);
                    Player p = newPlayerLater(pos, "RUS", on.minusYears(17 + r.nextInt(2)).minusDays(r.nextInt(365)),
                            level(c) - 11 + r.gaussian() * 3, r);
                    addDeal(new Deal(on, 0, p, null, c, "academy", 0, false));
                }
            }
        }
    }

    /** Игрок, который появится в лиге позже (переход извне, выпускник): создаётся при исполнении сделки. */
    final Map<Player, Boolean> pending = new HashMap<>();

    Player newPlayerLater(String pos, String country, LocalDate birth, double rating, Rng r) {
        Player p = new Player();
        p.pos = pos;
        p.country = country;
        p.name = names.male(country, r);
        p.birth = birth;
        double u = r.nextDouble();
        p.foot = u < 0.72 ? "right" : u < 0.94 ? "left" : "both";
        p.height = switch (pos) {
            case "GK" -> 184 + r.nextInt(14);
            case "DF" -> 177 + r.nextInt(17);
            case "MF" -> 168 + r.nextInt(19);
            default -> 172 + r.nextInt(20);
        };
        p.rating = StrictMath.max(40, StrictMath.min(90, rating));
        pending.put(p, Boolean.TRUE);
        return p;
    }

    void materialize(Player p) {
        if (pending.remove(p) == null) return;
        p.id = idPlayer++;
        L.players.add(p);
    }

    Club strongerBuyer(Club seller, Rng r) {
        List<Club> l = new ArrayList<>();
        for (Club c : L.clubs) if (c.inLeague && c != seller && c.strength > seller.strength + 0.03) l.add(c);
        if (l.isEmpty()) return null;
        l.sort(Comparator.comparingInt(c -> c.id));
        return l.get(r.nextInt(l.size()));
    }

    Club weakerTaker(Rng r) {
        List<Club> l = new ArrayList<>();
        for (Club c : L.clubs) if (c.inLeague && c.division == 'M') l.add(c);
        if (l.isEmpty()) return null;
        l.sort(Comparator.comparingInt(c -> c.id));
        return l.get(r.nextInt(l.size()));
    }

    /** День сделки: равномерно по окну, ≈ 22 % — в последний день. */
    static LocalDate dealDay(LocalDate from, int days, Rng r) {
        if (r.chance(0.22)) return from.plusDays(days - 1);
        double u = StrictMath.pow(r.nextDouble(), 0.8);
        return from.plusDays((long) (u * (days - 1)));
    }

    static long dealMoment(LocalDate on, Rng r) {
        return LocalDateTime.of(on, LocalTime.of(9 + r.nextInt(14), r.nextInt(60), r.nextInt(60))).atZone(Calendar.MOSCOW)
                .toEpochSecond();
    }

    /** Исполнение сделки: контракт, заявка (лимит иностранцев), запись перехода. */
    void execute(Deal d) {
        Player p = d.player();
        LocalDate day = d.on();
        if (d.kind().equals("academy")) {
            materialize(p);
            Club c = d.to();
            if (!c.inLeague) return;
            contract(p, c, "main", day, LocalDate.of(day.getYear() + 3, 6, 30));
            c.roster.add(p);
            Season s = leagueSeasonOf(c, day.getYear());
            if (s != null && canRegister(c, s, p)) register(p, c, s, day, shirtsOf(c, s));
            return;
        }
        Club from = d.from(), to = d.to();
        if (from != null && !from.roster.contains(p)) return;
        if (to != null && !to.inLeague) to = null;
        if (from == null && to == null) return;
        materialize(p);
        long at = d.at();
        int year = day.getMonthValue() >= 6 ? day.getYear() : day.getYear() - 1;
        if (d.kind().equals("loan")) {
            if (to == null) return;
            from.roster.remove(p);
            deregister(p, day);
            contract(p, to, "loan", day, LocalDate.of(year + 1, 6, 30));
            to.roster.add(p);
            transfer(p, from, to, at, "loan", d.fee());
            Season s = leagueSeasonOf(to, year);
            if (s != null && canRegister(to, s, p)) register(p, to, s, day, shirtsOf(to, s));
            return;
        }
        if (from != null) {
            from.roster.remove(p);
            deregister(p, day);
            if (p.main != null && p.main.terminatedOn == null && !p.main.endsOn.isBefore(day)) {
                p.main.terminatedOn = day.minusDays(1).isBefore(p.main.startsOn) ? p.main.startsOn : day.minusDays(1);
            }
            if (p.loan != null && p.loan.terminatedOn == null) {
                p.loan.terminatedOn = day.minusDays(1).isBefore(p.loan.startsOn) ? p.loan.startsOn : day.minusDays(1);
                p.loan = null;
            }
        }
        transfer(p, from, to, at, d.kind(), d.kind().equals("free_agent") ? 0 : d.fee());
        if (to == null) {
            if (d.kind().equals("free_agent")) freeAgents.add(p);
            return;
        }
        freeAgents.remove(p);
        Rng r = rng("contract", p.id, epochDay(day));
        contract(p, to, "main", day, LocalDate.of(year + 2 + r.nextInt(3), 6, 30));
        to.roster.add(p);
        Season s = leagueSeasonOf(to, year);
        if (s != null && canRegister(to, s, p)) register(p, to, s, day, shirtsOf(to, s));
    }

    /** Свободные агенты вне окна: клуб с травмами подписывает игрока без клуба. */
    void freeAgentSignings(LocalDate day) {
        int mo = day.getMonthValue();
        if (mo != 10 && mo != 11 && mo != 3 && mo != 4) return;
        Rng r = rng("free", epochDay(day));
        if (!r.chance(0.06)) return;
        List<Club> l = new ArrayList<>();
        for (Club c : L.clubs) if (c.inLeague) l.add(c);
        l.sort(Comparator.comparingInt(c -> c.id));
        Club c = l.get(r.nextInt(l.size()));
        Season s = leagueSeasonOf(c, mo >= 7 ? day.getYear() : day.getYear() - 1);
        if (s == null) return;
        Player p;
        if (!freeAgents.isEmpty() && r.chance(0.5)) {
            freeAgents.sort(Comparator.comparingInt(x -> x.id));
            p = freeAgents.remove(r.nextInt(freeAgents.size()));
            if (p.age(day) > 35) return;
        } else {
            String pos = new String[]{"DF", "MF", "FW", "GK"}[r.nextInt(4)];
            p = newPlayerLater(pos, r.chance(0.3) ? FOREIGN_M[r.nextInt(FOREIGN_M.length)] : "RUS",
                    day.minusYears(24 + r.nextInt(9)).minusDays(r.nextInt(365)), level(c) - 3 + r.gaussian() * 3, r);
        }
        if (!canRegister(c, s, p)) return;
        materialize(p);
        long at = dealMoment(day, r);
        transfer(p, null, c, at, "free_agent", 0);
        contract(p, c, "main", day, LocalDate.of(s.year + 1, 6, 30));
        c.roster.add(p);
        register(p, c, s, day, shirtsOf(c, s));
    }

    void summerCoaches(int y, Calendar.Dates d) {
        for (Club c : L.clubs) {
            if (!c.inLeague || c.coach == null) continue;
            Rng r = rng("coach.summer", c.id, y);
            if (y == 2025 || !r.chance(0.13)) continue;
            fireCoach(c, d.prep.minusDays(1), r.chance(0.6) ? "contract_end" : "resigned");
            hireCoach(c, d.prep.plusDays(r.nextInt(10)), r, false);
        }
    }

    // ================================================================ конец

    void finish() {
        // нумерация матчей — по первоначальной дате, затем соревнование, хозяева
        L.matches.removeIf(m -> m.date == null || m.date.isAfter(end));
        L.matches.sort(Comparator.comparing((Match m) -> m.originalDate).thenComparingInt(m -> m.round.season.comp.id)
                .thenComparingInt(m -> m.home.id));
        for (int i = 0; i < L.matches.size(); i++) L.matches.get(i).id = i + 1;
        L.rounds.removeIf(r -> r.from.isAfter(end));
        L.rounds.sort(Comparator.comparingInt((Round r) -> r.season.id).thenComparingInt(r -> r.no));
        for (int i = 0; i < L.rounds.size(); i++) L.rounds.get(i).id = i + 1;
        for (Season s : L.seasons) {
            s.roundList.removeIf(r -> r.from.isAfter(end));
            if (s.startsOn == null && !s.roundList.isEmpty()) s.startsOn = s.roundList.getFirst().from;
            if (s.endsOn == null && !s.roundList.isEmpty()) s.endsOn = s.roundList.getLast().to;
        }
        L.seasons.removeIf(s -> s.roundList.isEmpty());
        for (int i = 0; i < L.seasons.size(); i++) L.seasons.get(i).id = i + 1;
        // время, назначенное после «сейчас», — неизвестно
        Map<Match, Long> lastKnown = new HashMap<>();
        List<League.Change> byTime = new ArrayList<>(L.changes);
        byTime.sort(Comparator.comparingLong(c -> c.at));
        for (League.Change c : byTime) lastKnown.put(c.match, c.newAt);
        for (Match m : L.matches) {
            if (m.status.equals("scheduled") || m.status.equals("postponed")) {
                Long k = lastKnown.get(m);
                m.scheduledAt = k == null ? 0 : k;
            }
        }
        L.changes.removeIf(c -> c.match.id == 0);
        L.changes.sort(Comparator.comparingLong((League.Change c) -> c.at).thenComparingInt(c -> c.match.id)
                .thenComparingLong(c -> c.newAt));
        for (int i = 0; i < L.changes.size(); i++) L.changes.get(i).id = i + 1;
        // травмы после «сейчас» — ещё лечатся
        LocalDate nowLocal = nowDate;
        L.injuries.removeIf(i -> !i.started.isBefore(nowLocal) || i.started.isAfter(end));
        L.injuries.sort(Comparator.comparing((Injury i) -> i.started).thenComparingInt(i -> i.player.id));
        for (int i = 0; i < L.injuries.size(); i++) {
            Injury inj = L.injuries.get(i);
            inj.id = i + 1;
            if (!inj.returned.isBefore(nowLocal)) inj.returned = null;
        }
        L.suspensions.removeIf(s -> !s.decided.isBefore(nowLocal));
        L.suspensions.sort(Comparator.comparing((Suspension s) -> s.decided).thenComparingInt(s -> s.player.id)
                .thenComparing(s -> s.reason));
        for (int i = 0; i < L.suspensions.size(); i++) L.suspensions.get(i).id = i + 1;
        L.transfers.removeIf(t -> t.at >= nowSec);
        L.transfers.sort(Comparator.comparingLong((League.Transfer t) -> t.at).thenComparingInt(t -> t.player.id));
        for (int i = 0; i < L.transfers.size(); i++) L.transfers.get(i).id = i + 1;
        L.registrations.removeIf(r -> !r.from.isBefore(nowLocal.plusDays(1)) && r.from.isAfter(nowLocal));
        L.registrations.sort(Comparator.comparing((Registration r) -> r.from).thenComparingInt(r -> r.club.id)
                .thenComparingInt(r -> r.player.id));
        for (int i = 0; i < L.registrations.size(); i++) L.registrations.get(i).id = i + 1;
        L.contracts.removeIf(k -> k.startsOn.isAfter(nowLocal));
        for (int i = 0; i < L.contracts.size(); i++) L.contracts.get(i).id = i + 1;
        L.spells.removeIf(s -> s.from.isAfter(nowLocal));
        for (League.Spell s : L.spells) if (s.to != null && !s.to.isBefore(nowLocal)) {
            s.to = null;
            s.reason = null;
        }
        L.spells.sort(Comparator.comparing((Spell s) -> s.from).thenComparingInt(s -> s.club.id));
        for (int i = 0; i < L.spells.size(); i++) L.spells.get(i).id = i + 1;
        Set<Coach> used = new HashSet<>();
        for (Spell s : L.spells) used.add(s.coach);
        L.coaches.removeIf(c -> !used.contains(c));
        for (int i = 0; i < L.coaches.size(); i++) L.coaches.get(i).id = i + 1;
        L.sanctions.sort(Comparator.comparingLong((League.Sanction s) -> s.decidedAt).thenComparingInt(s -> s.club.id));
        for (int i = 0; i < L.sanctions.size(); i++) L.sanctions.get(i).id = i + 1;
        Standings.computeAll(L);
        Awards.compute(L, nowSec);
        Trips.compute(L, in, rs, period);
    }
}
