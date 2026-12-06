package io.hammerhall.data.spt.stadium;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.SptInputs;
import io.hammerhall.data.spt.league.Calendar;
import io.hammerhall.data.spt.league.Clubs;
import io.hammerhall.data.spt.league.League;
import io.hammerhall.data.spt.league.League.Club;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.league.League.Sector;
import io.hammerhall.data.spt.league.LeagueModules;
import io.hammerhall.data.spt.people.Names;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Стадион — мир болельщиков и продаж, один во всех профилях: болельщики, абонементы, цены, заказы, билеты и проходы
 * считаются для всего мира (≈ 1,5 млн болельщиков), а в выпуск идут строки болельщиков, выбранных по хешу «компании»
 * (друзья и семья, покупающие вместе): в {@code small} ≈ 1 %, в {@code medium} ≈ 10 %. Поэтому болельщик из
 * {@code small} есть и в {@code full} с теми же заказами, билетами, местами и номерами, а официальная посещаемость
 * матча ({@code matches.attendance}) — число проходов {@code ok} всего мира — одна во всех профилях.
 */
public final class StadiumWorld {
    public static final Key<StadiumWorld> KEY = Key.of("spt.stadium");

    /** Болельщиков во всём мире. */
    public static final int FANS = 1_500_000;
    static final byte K_CENTER = 0, K_BEHIND = 1, K_AWAY = 2, K_VIP = 3;
    static final String[] KIND = {"center", "behind_goal", "away", "vip"};
    static final String[] CHANNEL = {"site", "app", "box_office"};
    static final String[] METHOD = {"card", "sbp", "cash"};
    static final String[] STATUS = {"paid", "declined", "refunded"};

    final League L;
    final SptInputs.Loaded in;
    final RandomStreams rs;
    final Period period;
    final double scale;
    final long from, now;
    final Names names;

    // ---------------------------------------------------------------- болельщики (весь мир)
    int nCompanies, nFans;
    /** Компания: первый болельщик (индекс до перенумерации), размер, клуб (−1 — без клуба), город, интенсивность. */
    int[] coFirst, coClub;
    byte[] coSize;
    float[] coIntensity;
    long[] coKey;
    boolean[] coSelected;
    /** Болельщик: компания, пол, год рождения, город, «с какого времени» (эпоха дня), id. */
    int[] fanCompany, fanCity, fanSince, fanId;
    short[] fanBirth;
    boolean[] fanFemale;
    String[] fanFirst, fanLast;
    /** Клуб → компании (индексы) и их болельщики в городе клуба. */
    final Map<Club, int[]> clubCompanies = new HashMap<>();

    // ---------------------------------------------------------------- заказы и билеты
    final Orders orders = new Orders();
    final Tickets tickets = new Tickets();
    final List<SeasonTicket> seasonTickets = new ArrayList<>();
    /** Абонементы клуба-сезона (для проходов). */
    final Map<String, List<SeasonTicket>> seasonByClub = new HashMap<>();
    /** Билеты матча: [начало, конец) в порядке генерации. */
    final Map<Match, int[]> matchTickets = new HashMap<>();
    final Map<Match, long[]> prices = new HashMap<>();
    final Map<Match, Integer> attendance = new HashMap<>();
    /** Порядок заказов по id: индекс → id (с 1), и обратно. */
    long[] orderId;
    int[] orderByRank;
    long[] ticketId;
    /** Матчи с проходами по дням UTC. */
    final TreeMap<Long, List<Match>> entryDays = new TreeMap<>();
    final Map<String, Integer> planted = new TreeMap<>();

    /** Абонемент. */
    public static final class SeasonTicket {
        int id;
        int order;
        League.Season season;
        Club club;
        int fan;
        Sector sector;
        int row, seat;
        long price, soldAt;
        byte channel;
    }

    /** Заказы — столбцами (миллионы строк). */
    static final class Orders {
        int n;
        long[] at = new long[1 << 16], refundedAt = new long[1 << 16];
        int[] fan = new int[1 << 16], match = new int[1 << 16], amount = new int[1 << 16], fee = new int[1 << 16],
                firstTicket = new int[1 << 16], company = new int[1 << 16];
        byte[] channel = new byte[1 << 16], method = new byte[1 << 16], status = new byte[1 << 16], count = new byte[1 << 16],
                kind = new byte[1 << 16];

        int add() {
            if (n == at.length) {
                int c = n * 2;
                at = Arrays.copyOf(at, c);
                refundedAt = Arrays.copyOf(refundedAt, c);
                fan = Arrays.copyOf(fan, c);
                match = Arrays.copyOf(match, c);
                amount = Arrays.copyOf(amount, c);
                fee = Arrays.copyOf(fee, c);
                firstTicket = Arrays.copyOf(firstTicket, c);
                company = Arrays.copyOf(company, c);
                channel = Arrays.copyOf(channel, c);
                method = Arrays.copyOf(method, c);
                status = Arrays.copyOf(status, c);
                count = Arrays.copyOf(count, c);
                kind = Arrays.copyOf(kind, c);
            }
            return n++;
        }
    }

    /** Билеты — столбцами. */
    static final class Tickets {
        int n;
        int[] order = new int[1 << 16], fan = new int[1 << 16], price = new int[1 << 16], match = new int[1 << 16];
        short[] sector = new short[1 << 16], row = new short[1 << 16], seat = new short[1 << 16];
        byte[] status = new byte[1 << 16];

        int add() {
            if (n == order.length) {
                int c = n * 2;
                order = Arrays.copyOf(order, c);
                fan = Arrays.copyOf(fan, c);
                price = Arrays.copyOf(price, c);
                match = Arrays.copyOf(match, c);
                sector = Arrays.copyOf(sector, c);
                row = Arrays.copyOf(row, c);
                seat = Arrays.copyOf(seat, c);
                status = Arrays.copyOf(status, c);
            }
            return n++;
        }
    }

    StadiumWorld(League L, SptInputs.Loaded in, RandomStreams rs, Period period, double scale) {
        this.L = L;
        this.in = in;
        this.rs = rs;
        this.period = period;
        this.scale = scale;
        this.from = period.startEpoch();
        this.now = period.nowEpoch();
        this.names = new Names(in.firstNames, in.lastNames);
    }

    /** Мир стадиона прогона (строится при первом обращении). */
    public static StadiumWorld get(GenContext ctx) {
        if (ctx.has(KEY)) return ctx.get(KEY);
        StadiumWorld w = new StadiumWorld(ctx.get(League.KEY), ctx.get(LeagueModules.INPUTS), ctx.streams(), ctx.period(),
                ctx.profile().scale());
        w.build(ctx);
        ctx.put(KEY, w);
        return w;
    }

    Rng rng(String s, long... k) {
        RandomStreams.Stream st = rs.stream("spt.stadium." + s);
        return switch (k.length) {
            case 1 -> st.at(k[0]);
            case 2 -> st.at(k[0], k[1]);
            default -> st.at(k[0], k[1], k[2]);
        };
    }

    void build(GenContext ctx) {
        fans();
        ctx.log("стадион: болельщиков " + nFans + " в " + nCompanies + " компаниях");
        seasonTickets();
        ctx.log("стадион: абонементов " + seasonTickets.size());
        List<Match> ticketed = new ArrayList<>();
        for (Match m : L.matches) if (ticketed(m)) ticketed.add(m);
        for (Match m : ticketed) sell(m);
        ctx.log("стадион: заказов " + orders.n + ", билетов " + tickets.n);
        number();
        for (Match m : L.matches) {
            if (!m.played()) continue;
            if (m.closedDoors) attendance.put(m, 0);
            else if (m.startedAt < from) attendance.put(m, demand(m, true));
            else entryDays.computeIfAbsent(Math.floorDiv(m.startedAt, 86_400L), k -> new ArrayList<>()).add(m);
        }
        Entries counter = new Entries(this);
        try {
            counter.run(null);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        ctx.log("стадион: проходов " + counter.total + " (ok " + counter.ok + ")");
    }

    /** Официальная посещаемость матча (всего мира). */
    public int attendance(Match m) {
        Integer a = attendance.get(m);
        return a == null ? 0 : a;
    }

    // ================================================================ болельщики

    /** Вес клуба в болельщиках — популярность. */
    static double weight(Club c) {
        return c.attendance;
    }

    void fans() {
        List<Club> clubs = new ArrayList<>(L.clubs);
        double total = 0;
        for (Club c : clubs) total += weight(c);
        // компании: сначала клиенты «Кременъ» (главы компаний), затем свои
        List<SptInputs.StorePerson> store = new ArrayList<>(in.storeFans);
        store.sort(Comparator.comparingLong(SptInputs.StorePerson::customerId));
        Map<Integer, List<Club>> clubsByCity = new HashMap<>();
        for (Club c : clubs) clubsByCity.computeIfAbsent(c.city.world().id(), k -> new ArrayList<>()).add(c);
        int cap = FANS / 2 + store.size() + 16;
        coFirst = new int[cap];
        coClub = new int[cap];
        coSize = new byte[cap];
        coIntensity = new float[cap];
        coKey = new long[cap];
        fanCompany = new int[FANS + 8];
        fanCity = new int[FANS + 8];
        fanSince = new int[FANS + 8];
        fanBirth = new short[FANS + 8];
        fanFemale = new boolean[FANS + 8];
        fanFirst = new String[FANS + 8];
        fanLast = new String[FANS + 8];
        // доли клубов среди своих болельщиков: популярность минус уже набранные клиенты «Кременъ»
        Map<Club, Double> quota = new HashMap<>();
        for (Club c : clubs) quota.put(c, FANS * weight(c) / total);
        int f = 0, co = 0;
        LocalDate cardFrom = LocalDate.of(2022, 6, 1);
        long nowDay = Math.floorDiv(now, 86_400L);
        long fromDay = cardFrom.toEpochDay();
        for (SptInputs.StorePerson p : store) {
            Rng r = rng("store", p.customerId());
            List<Club> cc = clubsByCity.get(p.cityId());
            Club club = pickClub(cc, r);
            int size = companySize(r);
            co = company(co, f, size, club, r, RandomStreams.fnv64("store|" + p.customerId()));
            // глава — сам клиент «Кременъ»; швы — малой долей
            String last = p.lastName();
            int city = p.cityId();
            double u = r.nextDouble();
            if (u < 0.015) {
                String y = Names.yo(last);
                if (y != null) last = y;
            } else if (u < 0.03) {
                last = Names.typo(last, r);
            } else if (u < 0.05 && !in.ruCities.isEmpty()) {
                city = in.ruCities.get(r.nextInt(in.ruCities.size())).id();
            }
            int since = (int) (fromDay + (long) (StrictMath.pow(r.nextDouble(), 0.8) * (nowDay - 30 - fromDay)));
            fan(f++, co - 1, p.firstName(), last, p.sex().equals("f"), p.birthYear(), city, since);
            for (int k = 1; k < size; k++) member(f++, co - 1, city, since, p.birthYear(), r);
            quota.merge(club, (double) -size, Double::sum);
        }
        // свои компании — по квотам клубов
        int synth = 0;
        List<SptInputs.ClubCity> clubCityList = new ArrayList<>(in.clubCities.values());
        for (Club c : clubs) {
            double q = quota.get(c);
            int city = c.city.world().id();
            while (q > 0 && f < FANS - 4) {
                Rng r = rng("company", c.id, synth++);
                int size = companySize(r);
                co = company(co, f, size, c, r, RandomStreams.fnv64("own|" + c.id + "|" + synth));
                int fcity = r.chance(0.88) ? city : r.chance(0.6) ? clubCityList.get(r.nextInt(clubCityList.size())).world().id()
                        : in.ruCities.get(r.nextInt(in.ruCities.size())).id();
                int since = (int) (fromDay + (long) (StrictMath.pow(r.nextDouble(), 0.75) * (nowDay - 30 - fromDay)));
                boolean female = r.chance(0.22);
                int by = 1955 + r.nextInt(52);
                String fn = names.ruFirst(female ? "f" : "m", r), ln = names.ruLast(female ? "f" : "m", r);
                fan(f++, co - 1, fn, ln, female, by, fcity, since);
                for (int k = 1; k < size; k++) member(f++, co - 1, fcity, since, by, r);
                q -= size;
            }
        }
        nCompanies = co;
        nFans = f;
        // id болельщиков — по дате карты, компании и порядку в ней
        Integer[] idx = new Integer[nFans];
        for (int i = 0; i < nFans; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.comparingInt((Integer i) -> fanSince[i]).thenComparingInt(i -> fanCompany[i]).thenComparingInt(i -> i));
        fanId = new int[nFans];
        for (int k = 0; k < nFans; k++) fanId[idx[k]] = k + 1;
        // выбор профиля — по хешу компании
        coSelected = new boolean[nCompanies];
        RandomStreams.Stream pick = rs.stream("spt.fans.profile");
        for (int i = 0; i < nCompanies; i++) coSelected[i] = scale >= 1.0 || pick.unit(coKey[i]) < scale;
        // пулы клубов
        Map<Club, List<Integer>> pools = new HashMap<>();
        for (int i = 0; i < nCompanies; i++) if (coClub[i] >= 0) pools.computeIfAbsent(L.clubs.get(coClub[i] - 1), k -> new ArrayList<>()).add(i);
        for (Map.Entry<Club, List<Integer>> e : pools.entrySet()) {
            clubCompanies.put(e.getKey(), e.getValue().stream().mapToInt(Integer::intValue).toArray());
        }
    }

    Club pickClub(List<Club> cc, Rng r) {
        double[] w = new double[cc.size()];
        for (int i = 0; i < w.length; i++) w[i] = weight(cc.get(i));
        return cc.get(r.weighted(w));
    }

    static int companySize(Rng r) {
        double u = r.nextDouble();
        return u < 0.55 ? 1 : u < 0.80 ? 2 : u < 0.92 ? 3 : 4;
    }

    int company(int co, int first, int size, Club c, Rng r, long key) {
        coFirst[co] = first;
        coSize[co] = (byte) size;
        coClub[co] = c == null ? -1 : c.id;
        coIntensity[co] = (float) StrictMath.min(12, r.logNormal(1.0, 0.85));
        coKey[co] = key;
        return co + 1;
    }

    void fan(int f, int co, String first, String last, boolean female, int birth, int city, int since) {
        fanCompany[f] = co;
        fanFirst[f] = first;
        fanLast[f] = last;
        fanFemale[f] = female;
        fanBirth[f] = (short) birth;
        fanCity[f] = city;
        fanSince[f] = since;
    }

    void member(int f, int co, int city, int since, int headBirth, Rng r) {
        boolean female = r.chance(0.45);
        int birth = r.chance(0.5) ? headBirth - 3 + r.nextInt(7) : StrictMath.min(2012, headBirth + 22 + r.nextInt(12));
        int nowDay = (int) Math.floorDiv(now, 86_400L);
        fan(f, co, names.ruFirst(female ? "f" : "m", r), names.ruLast(female ? "f" : "m", r), female, birth, city,
                StrictMath.min(nowDay - 1, since + r.nextInt(60)));
    }

    // ================================================================ абонементы

    static String key(Club c, League.Season s) {
        return c.id + "|" + s.id;
    }

    void seasonTickets() {
        for (League.Season s : L.seasons) {
            if (!s.league()) continue;
            for (Club c : s.clubs) {
                Rng r = rng("season", c.id, s.year);
                double share = s.comp.code.equals("asgard") ? (c.attendance > 15_000 ? 0.30 : 0.22) : 0.12;
                int target = (int) (c.attendance * growth(s.year) * share * r.uniform(0.85, 1.15));
                int[] pool = clubCompanies.get(c);
                if (pool == null || target <= 0) continue;
                // места: VIP, центр и за воротами — по порядку рядов
                List<Sector> secs = new ArrayList<>();
                for (Sector x : c.stadium.sectors) if (!x.kind.equals("away")) secs.add(x);
                secs.sort(Comparator.comparingInt((Sector x) -> x.kind.equals("vip") ? 0 : x.kind.equals("center") ? 1 : 2)
                        .thenComparingInt(x -> x.id));
                SeatMap seats = new SeatMap(c.stadium);
                LocalDate saleFrom = LocalDate.of(s.year, 6, 1);
                long[] keys = raceKeys(pool, r.nextLong(), null);
                int sold = 0;
                List<SeasonTicket> list = new ArrayList<>();
                for (int k = 0; k < pool.length && sold < target; k++) {
                    int co = (int) keys[k];
                    Rng q = rng("season.buy", c.id, s.year, co);
                    int size = coSize[co];
                    int n = 1 + (size > 1 && q.chance(0.5) ? q.nextInt(size) : 0);
                    LocalDate day = saleFrom.plusDays((long) (StrictMath.pow(q.nextDouble(), 1.4) * 60));
                    long at = LocalDateTime.of(day, LocalTime.of(9 + q.nextInt(14), q.nextInt(60), q.nextInt(60)))
                            .atZone(Calendar.MOSCOW).toEpochSecond();
                    int head = coFirst[co];
                    if (fanSince[head] > day.toEpochDay()) continue;
                    byte ch = (byte) (q.chance(0.5) ? 0 : q.chance(0.7) ? 1 : 2);
                    int o = orders.add();
                    orders.at[o] = at;
                    orders.fan[o] = head;
                    orders.match[o] = 0;
                    orders.kind[o] = 1;
                    orders.channel[o] = ch;
                    orders.method[o] = method(ch, at, q);
                    orders.status[o] = 0;
                    orders.company[o] = co;
                    orders.firstTicket[o] = -1;
                    long amount = 0;
                    Sector sec = null;
                    int[] pos = null;
                    for (Sector x : secs) {
                        if (x.kind.equals("vip") && !q.chance(0.06)) continue;
                        pos = seats.block(x, n);
                        if (pos != null) {
                            sec = x;
                            break;
                        }
                    }
                    for (int i = 0; i < n && pos != null; i++) {
                        SeasonTicket st = new SeasonTicket();
                        st.order = o;
                        st.season = s;
                        st.club = c;
                        st.fan = coFirst[co] + i;
                        st.sector = sec;
                        st.row = pos[0];
                        st.seat = pos[1] + i;
                        st.price = seasonPrice(c, s, sec, q);
                        st.soldAt = at;
                        st.channel = ch;
                        amount += st.price;
                        list.add(st);
                        sold++;
                    }
                    if (pos == null) {
                        orders.n--;
                        break;
                    }
                    orders.amount[o] = (int) (amount / 100);
                    orders.fee[o] = ch == 2 ? 0 : (int) StrictMath.min(1500, StrictMath.max(100, amount / 100 / 50));
                    orders.count[o] = 0;
                }
                seasonTickets.addAll(list);
                seasonByClub.put(key(c, s), list);
            }
        }
    }

    static double growth(int year) {
        return year == 2025 ? 1.0 : year == 2026 ? 1.09 : 1.18;
    }

    long seasonPrice(Club c, League.Season s, Sector sec, Rng r) {
        boolean top = s.comp.code.equals("asgard");
        double base = switch (sec.kind) {
            case "vip" -> top ? 90_000 + c.attendance * 3.5 : 25_000;
            case "center" -> top ? 6_000 + c.attendance * 0.35 : 2_500;
            default -> top ? 2_500 + c.attendance * 0.12 : 700;
        };
        base *= growth(s.year) * r.uniform(0.9, 1.1);
        long rub = StrictMath.max(700, StrictMath.min(230_000, (long) (base / 100) * 100));
        return rub * 100;
    }

    static byte method(byte channel, long at, Rng r) {
        if (channel == 2) return (byte) (r.chance(0.6) ? 0 : 2);
        double sbp = 0.22 + 0.10 * StrictMath.max(0, StrictMath.min(1, (at - 1_759_276_800L) / 63_072_000.0));
        return (byte) (r.chance(sbp) ? 1 : 0);
    }

    // ================================================================ продажи на матч

    boolean ticketed(Match m) {
        if (m.startedAt > 0 && m.startedAt < from) return false;
        if (m.scheduledAt > 0 && m.scheduledAt < from) return false;
        if (m.date.isBefore(Period.localDate(from, Calendar.MOSCOW))) return false;
        long ko = kickoff(m);
        return ko - saleDays(m) * 86_400L < now;
    }

    static long kickoff(Match m) {
        if (m.startedAt > 0) return m.startedAt;
        if (m.scheduledAt > 0) return m.scheduledAt;
        return m.date.atTime(19, 0).atZone(m.stadium.zone).toEpochSecond();
    }

    boolean derby(Match m) {
        for (Clubs.Derby d : Clubs.DERBIES) {
            String a = m.home.name(), b = m.away.name();
            if (d.a().equals(a) && d.b().equals(b) || d.a().equals(b) && d.b().equals(a)) return true;
        }
        return false;
    }

    int saleDays(Match m) {
        String st = m.round.stage;
        if (derby(m) || st.equals("final") || st.equals("supercup")) return 35;
        return 21 + (int) (Integer.toUnsignedLong((int) m.key) % 8);
    }

    /** Ожидаемая посещаемость (без абонементов и без шума продаж для предыстории — с ним). */
    int demand(Match m, boolean total) {
        Rng r = rng("demand", m.key);
        League.Season s = m.season();
        double base;
        if (m.neutral) base = 0.55 * (m.home.attendance + m.away.attendance) * 1.3;
        else base = m.home.attendance;
        base *= growth(s.year);
        String kind = s.comp.kind;
        String st = m.round.stage;
        if (kind.equals("cup")) base *= switch (st) {
            case "prelim", "r32" -> 0.45;
            case "r16" -> 0.6;
            case "qf" -> 0.8;
            case "sf" -> 1.0;
            default -> 1.0;
        };
        if (kind.equals("supercup")) base *= 0.9;
        if (kind.equals("playoff")) base *= 1.3;
        if (!m.neutral) base *= 0.85 + 0.3 * StrictMath.min(1.0, m.away.attendance / 20_000.0);
        if (derby(m)) base *= 1.6;
        if (m.weather != null && m.weather.temp < -5) base *= 0.75;
        int mo = m.date.getMonthValue(), d = m.date.getDayOfMonth();
        if (mo == 5 && d <= 11) base *= 1.15;
        int dow = m.date.getDayOfWeek().getValue();
        if (dow <= 4) base *= 0.85;
        base *= r.logNormal(1, 0.12);
        double cap = m.stadium.capacity * (derby(m) || st.equals("final") ? 0.99 : 0.96);
        return (int) StrictMath.min(cap, base);
    }

    void sell(Match m) {
        Rng r = rng("sell", m.key);
        League.Season s = m.season();
        Club h = m.home, a = m.away;
        boolean league = s.league();
        List<SeasonTicket> holders = league && !m.neutral ? seasonByClub.getOrDefault(key(h, s), List.of()) : List.of();
        long ko = kickoff(m);
        long open = StrictMath.max(from + 3600, ko - saleDays(m) * 86_400L);
        // цены
        long[] price = new long[4];
        boolean top = s.comp.code.equals("asgard") || h.division == 'A' && !s.comp.code.equals("midgard");
        double tier = top ? 1 + h.attendance / 25_000.0 : 0.35 + h.attendance / 30_000.0;
        double opp = 0.9 + 0.3 * StrictMath.min(1, a.attendance / 25_000.0) + (derby(m) ? 0.5 : 0);
        String st = m.round.stage;
        double stage = st.equals("final") ? 2.0 : st.equals("sf") ? 1.3 : st.equals("supercup") ? 1.4
                : s.comp.kind.equals("cup") ? 0.7 : s.comp.kind.equals("playoff") ? 1.2 : 1.0;
        double[] base = {1500, 700, 700, 9000};
        for (int k = 0; k < 4; k++) {
            double p = base[k] * tier * opp * stage * growth(s.year) * r.uniform(0.95, 1.05);
            price[k] = StrictMath.max(300, (long) (p / 50) * 50) * 100;
        }
        prices.put(m, price);
        // спрос: разовые билеты своих и гостей
        int want = demand(m, false);
        int held = (int) StrictMath.round(holders.size() * 0.85);
        int single = (int) StrictMath.max(0, (want - held) / 0.95);
        Sector awaySec = null;
        for (Sector x : m.stadium.sectors) if (x.kind.equals("away")) awaySec = x;
        int awayWant = 0;
        if (!m.neutral && awaySec != null) {
            double km = io.hammerhall.data.core.geo.GeoMath.haversineKm(a.city.world().lat(), a.city.world().lon(),
                    m.stadium.lat, m.stadium.lon);
            double dist = km < 50 ? 2.5 : km < 800 ? 1.0 : km < 2500 ? 0.45 : 0.2;
            awayWant = (int) StrictMath.min(awaySec.seats() * 0.97, a.attendance * 0.05 * dist * (derby(m) ? 3 : 1)
                    * r.logNormal(1, 0.25));
        }
        int homeWant = StrictMath.max(0, single - awayWant);
        // карта мест: абонементы заняты
        SeatMap map = new SeatMap(m.stadium);
        for (SeasonTicket t : holders) map.take(t.sector, t.row, t.seat);
        int start = tickets.n;
        // закрытый матч: продажи до решения — возвращены
        long closedAt = 0;
        if (m.closedDoors) {
            for (League.Sanction sn : L.sanctions) if (sn.match == m && sn.kind.equals("closed_doors")) closedAt = sn.decidedAt;
            if (closedAt <= open) {
                matchTickets.put(m, new int[]{start, start});
                return;
            }
        }
        long saleEnd = m.closedDoors ? closedAt : ko - 1800;
        long winAt = lastWin(h, ko);
        if (m.neutral) {
            sellTo(m, h, homeWant / 2, false, map, price, open, saleEnd, winAt, closedAt, r);
            sellTo(m, a, homeWant - homeWant / 2, false, map, price, open, saleEnd, lastWin(a, ko), closedAt, r);
        } else {
            if (homeWant > 0) sellTo(m, h, homeWant, false, map, price, open, saleEnd, winAt, closedAt, r);
            if (awayWant > 0) sellTo(m, a, awayWant, true, map, price, open, saleEnd, 0, closedAt, r);
        }
        // заложено: одно место продано дважды
        if (tickets.n - start > 50 && r.chance(0.006)) {
            int t2 = tickets.n - 1;
            int t1 = -1;
            for (int k = start + r.nextInt(tickets.n - start - 1); k < t2 && t1 < 0; k++) {
                if (tickets.price[k] == tickets.price[t2] && kindOf(m, tickets.sector[k]).equals(kindOf(m, tickets.sector[t2]))) t1 = k;
            }
            if (t1 >= 0 && tickets.status[t1] == 0 && tickets.status[t2] == 0) {
                tickets.sector[t2] = tickets.sector[t1];
                tickets.row[t2] = tickets.row[t1];
                tickets.seat[t2] = tickets.seat[t1];
                planted.merge("double_sale", 1, Integer::sum);
                doubleSale.add(t2);
            }
        }
        matchTickets.put(m, new int[]{start, tickets.n});
    }

    final java.util.Set<Integer> doubleSale = new java.util.HashSet<>();
    java.util.BitSet okUsed;

    static String kindOf(Match m, int sector) {
        for (Sector s : m.stadium.sectors) if (s.id == sector) return s.kind;
        return "";
    }
    /** Проходы ok: всего мира и записанные (по матчу) — для самопроверки. */
    final Map<Integer, Integer> okAll = new HashMap<>(), okWritten = new HashMap<>();
    final List<String> entryViolations = new ArrayList<>();
    final Map<String, Integer> entryPlanted = new TreeMap<>();
    long entriesAfterNow;

    /** Проход ok — по действующему билету этого матча и его владельцу или по абонементу клуба-сезона (кроме заложенного). */
    void audit(Entries.E e, Match m) {
        if (e.at >= now) entriesAfterNow++;
        if (e.result != Entries.OK) return;
        okAll.merge(e.match, 1, Integer::sum);
        String why = null;
        if (okUsed == null) okUsed = new java.util.BitSet(tickets.n);
        if (e.ticket >= 0) {
            boolean again = okUsed.get(e.ticket);
            okUsed.set(e.ticket);
            if (tickets.match[e.ticket] != e.match) why = "билет на другой матч";
            else if (again) why = "штрихкод прошёл дважды";
            else if (tickets.status[e.ticket] != 0) why = "билет недействителен";
            else if (tickets.fan[e.ticket] != e.fan) why = "чужой именной билет";
        } else if (e.season >= 0) {
            SeasonTicket st = seasonTickets.get(e.season - 1);
            if (m == null || st.club != m.home || st.season != m.season()) why = "абонемент не на этот матч";
            else if (st.fan != e.fan) why = "чужой абонемент";
        } else {
            why = "без билета";
        }
        if (why == null) return;
        if (e.planted) entryPlanted.merge(why, 1, Integer::sum);
        else if (entryViolations.size() < 1000) entryViolations.add("матч " + e.match + ": " + why);
    }

    /** Последняя победа клуба перед моментом (для всплеска продаж) — конец матча или 0. */
    long lastWin(Club c, long before) {
        long best = 0;
        for (Match x : L.matches) {
            if (!x.played() || x.endedAt >= before || x.endedAt <= best) continue;
            if (x.winner() == c) best = x.endedAt;
        }
        return best;
    }

    /** Карта занятых мест матча. */
    static final class SeatMap {
        final Map<Integer, java.util.BitSet> taken = new HashMap<>();
        final Map<Integer, int[]> cursor = new HashMap<>();

        SeatMap(League.Stadium s) {
        }

        void take(Sector s, int row, int seat) {
            taken.computeIfAbsent(s.id, k -> new java.util.BitSet()).set((row - 1) * s.seatsPerRow + seat - 1);
        }

        /** Блок из {@code k} мест подряд в ряду сектора; нет — {@code null}. Курсор идёт с последнего ряда к первому. */
        int[] block(Sector s, int k) {
            java.util.BitSet b = taken.computeIfAbsent(s.id, x -> new java.util.BitSet());
            int[] c = cursor.computeIfAbsent(s.id, x -> new int[]{s.rows - 1, 0});
            while (c[0] >= 0) {
                int base = c[0] * s.seatsPerRow;
                int seat = c[1];
                while (seat + k <= s.seatsPerRow) {
                    boolean free = true;
                    for (int i = 0; i < k; i++) if (b.get(base + seat + i)) {
                        free = false;
                        seat = seat + i + 1;
                        break;
                    }
                    if (free) {
                        for (int i = 0; i < k; i++) b.set(base + seat + i);
                        c[1] = seat + k;
                        return new int[]{c[0] + 1, seat + 1};
                    }
                }
                c[0]--;
                c[1] = 0;
            }
            return null;
        }
    }

    /**
     * Продажа {@code want} билетов болельщикам клуба {@code c}: компании — по «гонке» случайных ключей с весом
     * интенсивности (своё в городе клуба чаще), заказ — 1–4 билета на членов компании подряд в ряду. Момент — в окне
     * продаж: ≈ 40 % — за последние три дня, всплеск — сутки после победы, касса — в день матча.
     */
    void sellTo(Match m, Club c, int want, boolean away, SeatMap map, long[] price, long open, long saleEnd, long winAt,
                long closedAt, Rng r) {
        int[] pool = clubCompanies.get(c);
        if (pool == null) return;
        List<SeasonTicket> holders = m.season().league() && !m.neutral ? seasonByClub.getOrDefault(key(m.home, m.season()), List.of()) : List.of();
        java.util.Set<Integer> hasSeason = new java.util.HashSet<>();
        if (!away) for (SeasonTicket t : holders) hasSeason.add(fanCompany[t.fan]);
        int homeCity = m.stadium.city.id();
        long[] keys = raceKeys(pool, m.key ^ (away ? 0x5bd1e995L : 0x27d4eb2dL), co -> {
            double w = coIntensity[co];
            if (fanCity[coFirst[co]] != homeCity) w *= away ? 1 : 0.12;
            return w;
        });
        List<Sector> secs = new ArrayList<>();
        for (Sector x : m.stadium.sectors) if (away == x.kind.equals("away")) secs.add(x);
        secs.sort(Comparator.comparingInt(x -> x.id));
        int sold = 0;
        long kickoffDay = Math.floorDiv(kickoff(m), 86_400L);
        for (int k = 0; k < keys.length && sold < want; k++) {
            int co = (int) keys[k];
            if (hasSeason.contains(co)) continue;
            int head = coFirst[co];
            if (fanSince[head] > kickoffDay - 1) continue;
            Rng q = rng("order", m.key, co);
            int size = coSize[co];
            int n = size == 1 ? 1 : q.chance(0.65) ? size : 1 + q.nextInt(size);
            // вид сектора
            Sector sec = null;
            int[] pos = null;
            byte kind;
            if (away) {
                kind = K_AWAY;
            } else {
                double u = q.nextDouble();
                kind = u < 0.04 ? K_VIP : u < 0.48 ? K_CENTER : K_BEHIND;
            }
            for (int attempt = 0; attempt < 3 && pos == null; attempt++) {
                byte kk = attempt == 0 ? kind : attempt == 1 ? (kind == K_VIP ? K_CENTER : kind == K_CENTER ? K_BEHIND : K_CENTER) : kind;
                List<Sector> cand = new ArrayList<>();
                for (Sector x : secs) if (x.kind.equals(KIND[kk])) cand.add(x);
                if (cand.isEmpty()) continue;
                int startIdx = q.nextInt(cand.size());
                for (int j = 0; j < cand.size() && pos == null; j++) {
                    Sector x = cand.get((startIdx + j) % cand.size());
                    int[] p = map.block(x, n);
                    if (p != null) {
                        sec = x;
                        pos = p;
                        kind = kk;
                    }
                }
            }
            if (pos == null) {
                if (away) break;
                continue;
            }
            long at = orderMoment(open, saleEnd, winAt, kickoff(m), q);
            byte ch;
            if (at > kickoff(m) - 10 * 3600 && q.chance(0.55)) ch = 2;
            else ch = (byte) (q.chance(0.48) ? 0 : 1);
            if (ch == 2) at = StrictMath.max(open, StrictMath.min(at, kickoff(m) - 600));
            if (at >= now || at < from) {
                sold += n;
                continue;
            }
            int o = orders.add();
            orders.at[o] = at;
            orders.fan[o] = head;
            orders.match[o] = m.id;
            orders.kind[o] = 0;
            orders.channel[o] = ch;
            orders.method[o] = method(ch, at, q);
            orders.company[o] = co;
            orders.firstTicket[o] = tickets.n;
            orders.count[o] = (byte) n;
            double u = q.nextDouble();
            byte status = (byte) (ch != 2 && u < 0.016 ? 1 : u < 0.024 ? 2 : 0);
            long refundAt = 0;
            if (status == 2) refundAt = at + (long) ((kickoff(m) - 7200 - at) * q.uniform(0.1, 0.9));
            if (status == 2 && refundAt <= at) status = 0;
            if (closedAt > 0 && status == 0) {
                status = 2;
                refundAt = closedAt + 3600 + q.nextInt(5 * 3600);
            }
            if (refundAt >= now) {
                status = 0;
                refundAt = 0;
            }
            orders.status[o] = status;
            orders.refundedAt[o] = refundAt;
            long amount = 0;
            for (int i = 0; i < n; i++) {
                int t = tickets.add();
                tickets.order[t] = o;
                tickets.fan[t] = head + i;
                tickets.match[t] = m.id;
                tickets.sector[t] = (short) sec.id;
                tickets.row[t] = (short) pos[0];
                tickets.seat[t] = (short) (pos[1] + i);
                tickets.price[t] = (int) (price[kind] / 100);
                tickets.status[t] = status == 1 ? (byte) 2 : status == 2 ? (byte) 1 : (byte) 0;
                amount += price[kind];
            }
            orders.amount[o] = (int) (amount / 100);
            orders.fee[o] = ch == 2 ? 0 : (int) StrictMath.min(600, StrictMath.max(30, amount / 100 * 6 / 100));
            sold += n;
        }
    }

    /** Момент заказа: 40 % — последние три дня, 15 % — сутки после победы (если была), остальное — по окну. */
    static long orderMoment(long open, long end, long winAt, long ko, Rng q) {
        if (end <= open) return open;
        double u = q.nextDouble();
        long at;
        if (u < 0.40) at = StrictMath.max(open, end - 3 * 86_400L) + (long) (q.nextDouble() * StrictMath.min(3 * 86_400L, end - open));
        else if (u < 0.55 && winAt > open && winAt < end) at = winAt + 3600 + (long) (q.nextDouble() * 86_400);
        else at = open + (long) (StrictMath.pow(q.nextDouble(), 1.3) * (end - open));
        // ночью почти не покупают
        int hour = (int) Math.floorMod(at + 3 * 3600, 86_400L) / 3600;
        if (hour < 7) at += (8 - hour) * 3600L;
        return StrictMath.min(at, end - 60);
    }

    /** Ключи «гонки»: компании пула по возрастанию −ln(U)/вес; результат — индексы компаний. */
    long[] raceKeys(int[] pool, long salt, java.util.function.IntToDoubleFunction weight) {
        double[] key = new double[pool.length];
        Integer[] idx = new Integer[pool.length];
        RandomStreams.Stream st = rs.stream("spt.stadium.race");
        for (int i = 0; i < pool.length; i++) {
            int co = pool[i];
            double w = weight == null ? coIntensity[co] : weight.applyAsDouble(co);
            double u = (st.hash(salt ^ (coKey[co] * 0x9e3779b97f4a7c15L)) >>> 11) * 0x1.0p-53;
            key[i] = w <= 0 ? Double.MAX_VALUE : -StrictMath.log(1 - u) / w;
            idx[i] = i;
        }
        Arrays.sort(idx, (x, y) -> {
            int c = Double.compare(key[x], key[y]);
            return c != 0 ? c : Integer.compare(pool[x], pool[y]);
        });
        long[] out = new long[pool.length];
        for (int i = 0; i < pool.length; i++) out[i] = pool[idx[i]];
        return out;
    }

    // ================================================================ нумерация

    void number() {
        int n = orders.n;
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.comparingLong((Integer i) -> orders.at[i]).thenComparingInt(i -> orders.match[i])
                .thenComparingInt(i -> i));
        orderId = new long[n];
        orderByRank = new int[n];
        for (int k = 0; k < n; k++) {
            orderId[idx[k]] = k + 1;
            orderByRank[k] = idx[k];
        }
        ticketId = new long[tickets.n];
        long next = 1;
        for (int k = 0; k < n; k++) {
            int o = orderByRank[k];
            if (orders.kind[o] != 0) continue;
            for (int i = 0; i < orders.count[o]; i++) ticketId[orders.firstTicket[o] + i] = next++;
        }
        seasonTickets.sort(Comparator.comparingLong((SeasonTicket t) -> t.soldAt).thenComparingLong(t -> orderId[t.order])
                .thenComparingInt(t -> t.sector.id).thenComparingInt(t -> t.row).thenComparingInt(t -> t.seat));
        for (int i = 0; i < seasonTickets.size(); i++) seasonTickets.get(i).id = i + 1;
    }

    /** Штрихкод билета: 13 цифр, взаимно однозначно от id (умножение по модулю простого). */
    static String barcode(long id) {
        long p = 999_999_999_989L;
        long v = Math.floorMod(id * 486_187_739L + 7_331_337L, p);
        return String.format(java.util.Locale.ROOT, "2%012d", v);
    }

    /** Номер карты болельщика: 10 цифр, взаимно однозначно от id. */
    static String cardNo(int id) {
        long p = 9_999_999_967L;
        long v = Math.floorMod((long) id * 2_654_435_761L + 1_234_567L, p);
        return String.format(java.util.Locale.ROOT, "%010d", v);
    }

    static long dayStart(long epochDay) {
        return LocalDate.ofEpochDay(epochDay).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
    }
}
