package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.gam.GameInputs;
import io.hammerhall.data.gam.people.Activity;
import io.hammerhall.data.gam.people.People;
import io.hammerhall.data.gam.world.World;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Прогон по времени — одна очередь событий на всё окно: сутки за сутками игроки входят (по своему поясу), встают в
 * подбор (одни или группой друзей), играют матчи, получают награды, тратят и покупают, жалуются и попадают под санкции;
 * обрывы регионов, окна работ, концы сезонов и волны банов — события той же очереди. Случайность — от {@code seed} и
 * ключа (игрок и день, заявка, матч), порядок — момент события и номер постановки: два прогона — одно содержимое.
 */
final class Engine {
    // виды событий
    static final int DAY = 1, LOGIN = 2, QUEUE = 3, TICKET = 4, MATCH_END = 5, LEAVE = 6, LOGOUT = 7, INC_START = 8,
            INC_END = 9, COMPENSATE = 10, MAINT = 11, SEASON_END = 12, WAVE = 13, PURCHASE = 14, PURCHASE_DONE = 15,
            CHARGEBACK = 16, REFUND = 17, RENAME = 18, SHADOW = 19, GRANT2 = 20, FRAUD_BAN = 21;
    // состояния игрока
    static final byte OFFLINE = 0, IDLE = 1, QUEUED = 2, IN_MATCH = 3;
    // виды входа
    static final int L_NORMAL = 0, L_CALLED = 1, L_NIGHT = 2, L_FARM = 3, L_FIRST = 4;
    static final String[] MODES = {"ranked", "casual", "duel", "event", "custom"};
    static final String[] PLATFORMS = {"pc", "console", "mobile", "tv"};
    static final int RANKED = 0, CASUAL = 1, DUEL = 2, EVENT = 3, CUSTOM = 4;

    final GenContext ctx;
    final World w;
    final People p;
    final Activity act;
    final GameInputs.Loaded in;
    final RandomStreams rs;
    final long start, now;
    final int n;
    final double scale;
    final EventQueue q = new EventQueue();
    final Out out;
    final Matchmaker mm;
    final Matches mt;
    final Economy eco;
    final Fair fair;
    final Checks checks;

    // ---------------------------------------------------------------- состояние игроков
    final byte[] state;
    final long[] sess, sessLogin, intentEnd;
    final int[] sessCount;
    final byte[] sessRegion, sessPlatform;
    final int[] sessDevice, sessCity, sessPatch;
    final long[] sessCityId;
    final byte[] sessKind;
    final long[] party, ticket, busyUntil, lastMatchEnd, calledAt;
    final int[] matchesPlayed;
    final long[] devFirst, devLast;

    long sessionSeq = 1, partySeq = 1;
    int online;
    final Map<Long, Party> parties = new HashMap<>();

    /** Группа: id, лидер, члены (порядок входа), вошли и вышли (0 — в группе). */
    static final class Party {
        final long id;
        int leader;
        final List<int[]> members = new ArrayList<>();
        final List<long[]> times = new ArrayList<>();

        Party(long id, int leader) {
            this.id = id;
            this.leader = leader;
        }

        int size() {
            int s = 0;
            for (long[] t : times) if (t[1] == 0) s++;
            return s;
        }

        List<Integer> active() {
            List<Integer> a = new ArrayList<>();
            for (int k = 0; k < members.size(); k++) if (times.get(k)[1] == 0) a.add(members.get(k)[0]);
            return a;
        }
    }

    // календарь активных дней: местный день → игроки
    final Map<Long, IntList> calendar = new HashMap<>();

    // потоки случайности
    final RandomStreams.Stream sDay, sLogin, sQueue, sParty, sIntent;

    Engine(GenContext ctx) throws IOException {
        this.ctx = ctx;
        this.w = ctx.get(World.KEY);
        this.p = ctx.get(People.KEY);
        this.act = ctx.get(Activity.KEY);
        this.in = GameInputs.load(ctx.config());
        this.rs = ctx.streams();
        this.start = ctx.period().startEpoch();
        this.now = ctx.period().nowEpoch();
        this.scale = ctx.profile().scale();
        this.n = p.n;
        state = new byte[n];
        sess = new long[n];
        sessLogin = new long[n];
        intentEnd = new long[n];
        sessCount = new int[n];
        sessRegion = new byte[n];
        sessPlatform = new byte[n];
        sessDevice = new int[n];
        sessCity = new int[n];
        sessPatch = new int[n];
        sessCityId = new long[n];
        sessKind = new byte[n];
        party = new long[n];
        ticket = new long[n];
        busyUntil = new long[n];
        lastMatchEnd = new long[n];
        calledAt = new long[n];
        matchesPlayed = new int[n];
        devFirst = new long[p.devFrom.length];
        devLast = new long[p.devFrom.length];
        sDay = rs.stream("play.day");
        sLogin = rs.stream("play.login");
        sQueue = rs.stream("play.queue");
        sParty = rs.stream("play.party");
        sIntent = rs.stream("play.intent");
        out = new Out(ctx);
        checks = new Checks(this);
        eco = new Economy(this);
        fair = new Fair(this);
        mm = new Matchmaker(this);
        mt = new Matches(this);
    }

    // ---------------------------------------------------------------- прогон

    void run() throws IOException {
        long t0 = System.nanoTime();
        initPlayers();
        eco.init();
        // события мира
        for (World.Incident x : w.incidents) {
            q.push(x.start(), INC_START, 0, x.id());
            q.push(x.end(), INC_END, 2, x.id());
        }
        for (int m = 0; m < w.maintFrom.length; m++) if (w.maintFrom[m] >= start) q.push(w.maintFrom[m], MAINT, 2, m);
        for (int s = 1; s <= w.seasons; s++) if (w.seasonEnd[s - 1] > start) q.push(w.seasonEnd[s - 1], SEASON_END, 3, s);
        fair.scheduleWaves();
        eco.schedulePurchases();
        long firstDay = Math.floorDiv(start, World.DAY), lastDay = Math.floorDiv(now - 1, World.DAY);
        for (long d = firstDay; d <= lastDay; d++) q.push(d * World.DAY, DAY, 1, d);
        // первые сутки окна: местные дни вчера и сегодня (входы до начала окна отбрасываются)
        day(firstDay - 1, true);
        long events = 0;
        long lastLog = System.nanoTime();
        long nextHour = start + 3600;
        while (q.poll()) {
            long t = q.t;
            if (t >= now) break;
            while (t >= nextHour) {
                checks.cor.online(nextHour, online);
                nextHour += 3600;
            }
            events++;
            switch (q.kind) {
                case DAY -> day(q.a, false);
                case LOGIN -> login(t, q.a);
                case QUEUE -> decide(t, (int) q.a);
                case TICKET -> mm.check(t, q.a);
                case MATCH_END -> mt.end(t, q.a);
                case LEAVE -> mt.leave(t, q.a);
                case LOGOUT -> logoutEvent(t, q.a);
                case INC_START -> incidentStart(t, (int) q.a);
                case INC_END -> q.push(t + 3600, COMPENSATE, 2, q.a);
                case COMPENSATE -> eco.compensate(t, (int) q.a);
                case MAINT -> maintenance(t);
                case SEASON_END -> seasonEnd(t, (int) q.a);
                case WAVE -> fair.wave(t, (int) q.a);
                case PURCHASE -> eco.purchase(t, (int) q.a);
                case PURCHASE_DONE -> eco.purchaseDone(t, (int) q.a);
                case CHARGEBACK -> eco.chargeback(t, (int) q.a);
                case REFUND -> eco.refund(t, (int) q.a);
                case RENAME -> eco.rename(t, (int) q.a);
                case SHADOW -> shadow(t, q.a);
                case GRANT2 -> eco.secondGrant(t, (int) q.a);
                case FRAUD_BAN -> fair.fraudBan(t, (int) q.a);
                default -> throw new IllegalStateException("событие " + q.kind);
            }
            if (System.nanoTime() - lastLog > 60_000_000_000L) {
                lastLog = System.nanoTime();
                ctx.log("play: " + LocalDate.ofEpochDay(Math.floorDiv(t, World.DAY)) + ", событий " + events + ", в очереди "
                        + q.size() + ", матчей " + mt.matchSeq + ", сессий " + sessionSeq);
            }
        }
        finish();
        ctx.log("play: событий " + events + " за " + (System.nanoTime() - t0) / 1_000_000_000 + " с");
    }

    // ---------------------------------------------------------------- начало: состояние игроков до окна

    private void initPlayers() {
        long startDay = Math.floorDiv(start, World.DAY);
        RandomStreams.Stream st = rs.stream("play.init");
        for (int i = 0; i < n; i++) {
            ZoneId z = p.zones.get(p.zone[i]);
            long localStart = Period.localDate(start, z).toEpochDay();
            if (p.created[i] < start) {
                // до окна: сколько дней играл — матчей и рейтинг на начало окна
                int days = 0;
                long last = -1;
                for (long d = p.day0[i]; d >= 0 && d < localStart; d = act.nextActive(i + 1, p.day0[i], p.life[i], p.base[i], d, localStart - 1)) {
                    days++;
                    last = d;
                }
                matchesPlayed[i] = (int) Math.round(days * 2.2);
                if (last >= 0) lastMatchEnd[i] = World.epoch(LocalDate.ofEpochDay(last)) + 20 * 3600;
                Rng r = st.at(i + 1);
                mt.initRating(i, r, last, days);
            }
            long first = p.created[i] >= start ? p.day0[i] : act.nextActive(i + 1, p.day0[i], p.life[i], p.base[i], localStart - 2, Long.MAX_VALUE);
            if (first >= 0) schedule(i, first);
        }
        if (startDay < 0) throw new IllegalStateException();
    }

    void schedule(int i, long localDay) {
        calendar.computeIfAbsent(localDay, k -> new IntList()).add(i);
    }

    /** Сутки {@code d} (UTC): планируются входы местного дня d + 1 (у первых суток — ещё и дня d). */
    private void day(long d, boolean first) {
        long[] days = first ? new long[]{d, d + 1, d + 2} : new long[]{d + 2};
        for (long ld : days) {
            IntList list = calendar.remove(ld);
            if (list == null) continue;
            for (int k = 0; k < list.size; k++) {
                int i = list.a[k];
                planDay(i, ld);
                long next = act.nextActive(i + 1, p.day0[i], p.life[i], p.base[i], ld, Long.MAX_VALUE);
                if (next >= 0) schedule(i, next);
            }
        }
    }

    /** Часы начала сессий по местному времени: пик 20–23, минимум 4–7. */
    static final double[] HOURS = {3.4, 2.5, 2.0, 1.7, 1.5, 1.4, 1.5, 1.8, 2.3, 2.8, 3.2, 3.5, 3.8, 4.0, 4.2, 4.5, 5.0, 5.7,
            6.6, 7.6, 8.4, 8.6, 7.8, 5.6};

    static double[] hours(LocalDate d) {
        double[] h = HOURS.clone();
        boolean weekend = d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
        if (weekend) for (int k = 10; k <= 18; k++) h[k] *= 1.4;
        if (d.getMonth() == Month.DECEMBER && d.getDayOfMonth() == 31) for (int k = 18; k <= 23; k++) h[k] *= 0.35;
        if (d.getMonth() == Month.JANUARY && d.getDayOfMonth() <= 8) for (int k = 11; k <= 18; k++) h[k] *= 1.5;
        return h;
    }

    private final Map<Long, double[]> hoursCache = new HashMap<>();
    /** Лишняя дневная сессия летом: +15 % дневных входов (днём — ≈ 27 % из ≈ 1,55 входа в день). */
    static final double SUMMER_EXTRA = 0.063;

    /** Сессии игрока в местный день: число, начала; у создания — первая в момент создания. */
    private void planDay(int i, long ld) {
        ZoneId z = p.zones.get(p.zone[i]);
        Rng r = sDay.at(i + 1, ld);
        if (p.planted[i] == People.BOT_FARM) {
            for (int k = 0; k < 20; k++) {
                long t = localTime(ld, 6 * 3600 + k * 3600, z);
                if (ld == p.day0[i] && t < p.created[i]) continue;
                pushLogin(t, i, L_FARM, k);
            }
            return;
        }
        double[] h = hoursCache.computeIfAbsent(ld, x -> hours(LocalDate.ofEpochDay(x)));
        int k = 1 + r.poisson(ld == p.day0[i] ? 0.45 : 0.55);
        for (int s = 0; s < k; s++) {
            long t;
            if (s == 0 && ld == p.day0[i]) t = p.created[i];
            else t = localTime(ld, r.weighted(h) * 3600 + r.nextInt(3600), z);
            if (ld == p.day0[i] && t < p.created[i]) continue;
            pushLogin(t, i, s == 0 && ld == p.day0[i] ? L_FIRST : L_NORMAL, s);
        }
        // летние каникулы: днём (10–17) на 15 % больше входов — лишняя дневная сессия
        LocalDate date = LocalDate.ofEpochDay(ld);
        boolean summer = (date.getMonth() == Month.JUNE && date.getDayOfMonth() >= 15) || date.getMonth() == Month.JULY
                || date.getMonth() == Month.AUGUST;
        if (summer && r.chance(SUMMER_EXTRA)) pushLogin(localTime(ld, (10 + r.nextInt(8)) * 3600 + r.nextInt(3600), z), i, L_NORMAL, 9);
        // торговля победами: ночная сессия поединков на двоих (у меньшего id пары — за обоих)
        if (p.planted[i] == People.WIN_TRADE && p.plantedWith[i] > i && r.chance(0.45)) {
            long t = localTime(ld, 3600 + r.nextInt(1800), z);
            pushLogin(t, i, L_NIGHT, 0);
            pushLogin(t + 20 + r.nextInt(60), p.plantedWith[i], L_NIGHT, 0);
        }
        // общая учётная запись: второй человек входит рядом по времени из далёкого города
        if (p.planted[i] == People.SHARING && r.chance(0.3)) {
            long t = localTime(ld, r.weighted(h) * 3600 + r.nextInt(3600), z) + (r.nextInt(7200) - 3600);
            q.push(Math.max(t, p.created[i] + World.DAY), SHADOW, 1, (long) i | ((long) (300 + r.nextInt(2100)) << 32));
        }
    }

    static long localTime(long localDay, int sec, ZoneId z) {
        return LocalDate.ofEpochDay(localDay).atStartOfDay().plusSeconds(sec).atZone(z).toEpochSecond();
    }

    /** Вход: игрок (биты 0–23), вид (24–31), дополнительно (32–63: номер сессии дня или лидер и регион позвавшего). */
    void pushLogin(long t, int i, int kind, long extra) {
        if (t < start || t >= now) return;
        q.push(t, LOGIN, 1, loginArg(i, kind, extra));
    }

    static long loginArg(int i, int kind, long extra) {
        return (long) i | ((long) kind << 24) | (extra << 32);
    }

    // ---------------------------------------------------------------- вход

    boolean banned(int i, long t) {
        return fair.banned(i, t);
    }

    private void login(long t, long arg) throws IOException {
        int i = (int) (arg & 0xffffff), kind = (int) ((arg >>> 24) & 0xff);
        long extra = arg >>> 32;
        if (state[i] != OFFLINE || t >= p.deleted[i] || t < p.created[i] || banned(i, t)) return;
        int m = w.maintenanceAt(t);
        if (m >= 0) {
            Rng r = sLogin.at(i + 1, t);
            q.push(w.maintTo[m] + 60 + r.nextInt(1800), LOGIN, 1, arg);
            return;
        }
        Rng r = sLogin.at(i + 1, t);
        int region;
        if (kind == L_CALLED) region = (int) (extra & 0xf);
        else region = chooseRegion(i, t, r);
        World.Incident inc = w.incidentAt(region, t);
        if (inc != null && inc.drops()) {
            q.push(inc.end() + 60 + r.nextInt(900), LOGIN, 1, arg);
            return;
        }
        // сессия
        long id = sessionSeq++;
        state[i] = IDLE;
        online++;
        sess[i] = id;
        sessCount[i]++;
        sessLogin[i] = t;
        sessRegion[i] = (byte) region;
        sessKind[i] = (byte) kind;
        int dev = chooseDevice(i, t, r);
        sessDevice[i] = dev;
        sessPlatform[i] = p.devPlatform[dev];
        if (devFirst[dev] == 0) devFirst[dev] = t;
        devLast[dev] = t;
        sessCity[i] = p.cityIdx[i];
        sessCityId[i] = p.cityId[i];
        sessPatch[i] = w.patchAt(t);
        double minutes;
        if (kind == L_FARM) minutes = 55;
        else if (kind == L_NIGHT) minutes = 40 + r.nextInt(40);
        else {
            double u;
            do {
                u = 20 * Math.pow(-StrictMath.log(1 - sIntent.at(i + 1, t).nextDouble()), 2);
            } while (u > 120 && (u = 20 * Math.pow(-StrictMath.log(1 - r.nextDouble()), 2)) > 120);
            minutes = Math.min(120, u);
        }
        intentEnd[i] = t + Math.round(minutes * 60);
        if (kind == L_FIRST) eco.starter(t, i);
        checks.login(i, region, t);
        if (inc != null) eco.incidentWitness(inc.id(), i);
        eco.onLogin(t, i, r);
        if (kind == L_CALLED) {
            // позвали друзья: в группу лидера, если он ещё ждёт
            int leader = (int) (extra >>> 4);
            joinLeader(t, i, leader);
        }
        q.push(t + 15 + r.nextInt(kind == L_FARM ? 20 : 105), QUEUE, 1, i);
    }

    /** Регион входа: ближайший открытый; у игроков малых регионов — часто ближайший большой (пинг до 150 мс). */
    int chooseRegion(int i, long t, Rng r) {
        int c = p.cityIdx[i];
        int best = -1, bigBest = -1;
        for (int g = 0; g < World.REGIONS; g++) {
            if (!w.regionOpen(g, t)) continue;
            if (best < 0 || w.rtt(c, g) < w.rtt(c, best)) best = g;
            if (!w.regionSmall[g] && (bigBest < 0 || w.rtt(c, g) < w.rtt(c, bigBest))) bigBest = g;
        }
        if (w.regionSmall[best] && bigBest >= 0 && w.rtt(c, bigBest) <= 150 && p.planted[i] != People.BOT_FARM) {
            long key = (i + 1L) * 31 + Math.floorDiv(t, World.DAY);
            if (sLogin.unit(key) < 0.35) return bigBest;
        }
        return best;
    }

    /** Устройство: основное (70 %) или любое доступное; телевизор — только у владельца приставки. */
    private int chooseDevice(int i, long t, Rng r) {
        int a = p.devStart[i], b = p.devStart[i + 1];
        int avail = 0;
        for (int d = a; d < b; d++) if (p.devFrom[d] <= t && !(p.planted[i] == People.SHARING && d == b - 1)) avail++;
        if (avail <= 1 || r.chance(0.7)) return a;
        int pick = r.nextInt(avail);
        for (int d = a; d < b; d++) {
            if (p.devFrom[d] <= t && !(p.planted[i] == People.SHARING && d == b - 1) && pick-- == 0) return d;
        }
        return a;
    }

    /** Конец последней сессии второго человека на общей учётной записи (открытая — бесконечность). */
    private final Map<Integer, Long> shadowEnd = new HashMap<>();

    /**
     * Второй человек на общей учётной записи: короткая сессия без матчей из далёкого города. Он один: пока его прошлая
     * сессия не кончилась (входы соседних суток бывают рядом около полуночи), новый вход не случается.
     */
    private void shadow(long t, long arg) throws IOException {
        int i = (int) arg;
        int minutes = (int) (arg >>> 32);
        if (t < start || t >= now || t >= p.deleted[i] || banned(i, t)) return;
        Long busy = shadowEnd.get(i);
        if (busy != null && t < busy) return;
        int dev = p.devStart[i + 1] - 1;
        if (devFirst[dev] == 0) devFirst[dev] = t;
        devLast[dev] = t;
        int c = p.sharerCity[i];
        int region = 0;
        for (int g = 1; g < World.REGIONS; g++) if (w.regionOpen(g, t) && w.rtt(c, g) < w.rtt(c, region)) region = g;
        long id = sessionSeq++;
        long end = t + minutes;
        if (w.nextMaintenance(t) < end) end = w.nextMaintenance(t);
        boolean open = end >= now;
        shadowEnd.put(i, open ? Long.MAX_VALUE : end);
        out.sessions.put(id, new Object[]{id, i + 1, PLATFORMS[p.devPlatform[dev]], region + 1, w.latCity[c], w.patchAt(t), t,
                open ? null : end, open ? null : "logout"});
        checks.shadow(i, t, open ? 0 : end, region);
        for (World.Incident x : w.incidentsByRegion.get(region)) {
            if (t < x.end() && (open || end >= x.start())) eco.incidentWitness(x.id(), i);
        }
        fair.impossibleTravel(t, i);
        ctx.planted().add("account_sharing", i + 1);
    }

    // ---------------------------------------------------------------- подбор и группы

    /** Игрок свободен: в группу, в очередь, в свою комнату или к выходу. */
    void decide(long t, int i) throws IOException {
        if (state[i] != IDLE) return;
        Party pt = party[i] == 0 ? null : parties.get(party[i]);
        if (pt != null && pt.leader != i) return;
        Rng r = sQueue.at(i + 1, t);
        long maint = w.nextMaintenance(t);
        if (t >= intentEnd[i] - 180 || banned(i, t)) {
            logout(t + 5 + r.nextInt(40), i, "logout");
            return;
        }
        if (maint - t < 40 * 60) {
            // перед окном работ подбор закрыт: ждёт окна (выход — по окну работ) или уходит, когда наиграется
            if (pt != null) dissolve(t, pt);
            if (intentEnd[i] < maint) logout(Math.max(t + 5, intentEnd[i]), i, "logout");
            return;
        }
        int region = sessRegion[i];
        World.Incident inc = w.incidentAt(region, t);
        if (inc != null) {
            q.push(inc.end() + 30 + r.nextInt(300), QUEUE, 1, i);
            return;
        }
        if (sessKind[i] == L_FARM) {
            mm.enqueue(t, i, null, CASUAL, r);
            return;
        }
        if (sessKind[i] == L_NIGHT) {
            mm.enqueue(t, i, null, DUEL, r);
            return;
        }
        // группа друзей
        if (pt == null && matchesPlayed[i] >= 3 && r.chance(0.42 * (0.25 + p.social[i]))) {
            pt = formParty(t, i, r);
            if (pt == null && t - calledAt[i] > 3600 && r.chance(0.45)) {
                if (callFriends(t, i, r)) {
                    calledAt[i] = t;
                    q.push(t + 230 + r.nextInt(60), QUEUE, 1, i);
                    return;
                }
            }
        }
        // своя комната клана
        if (pt == null && p.clan[i] != 0 && r.chance(0.025) && mt.custom(t, i, r)) return;
        int mode = chooseMode(t, i, pt, r);
        mm.enqueue(t, i, pt, mode, r);
    }

    private int chooseMode(long t, int i, Party pt, Rng r) {
        boolean newbie = matchesPlayed[i] < 10;
        boolean eventOn = w.eventAt("holiday", t) != null;
        boolean rankedOk = !newbie && !fair.rankedBanned(i, t);
        if (pt != null) {
            for (int m : pt.active()) if (matchesPlayed[m] < 10 || fair.rankedBanned(m, t)) rankedOk = false;
        }
        double ranked = rankedOk ? 40 : 0, casual = newbie ? 75 : 32, duel = pt != null ? 0 : (newbie ? 10 : 13);
        double event = eventOn ? (newbie ? 12 : 22) : 0;
        int s = w.seasonAt(t);
        if (w.seasonEnd[s - 1] - t < 7L * World.DAY) ranked *= 1.6;
        int k = r.weighted(new double[]{ranked, casual, duel, event});
        return k;
    }

    /** Группа из друзей, свободных сейчас в том же регионе (до 4). */
    private Party formParty(long t, int i, Rng r) {
        List<Integer> free = new ArrayList<>();
        int rel = (int) (t - World.LAUNCH);
        for (int k = p.friendStart[i]; k < p.friendStart[i + 1]; k++) {
            int f = p.friendId[k];
            if (p.friendSince[k] > rel || p.friendUntil[k] <= rel) continue;
            if (state[f] != IDLE || party[f] != 0 || sessRegion[f] != sessRegion[i] || sessKind[f] == L_FARM
                    || sessKind[f] == L_NIGHT || matchesPlayed[f] < 3) continue;
            free.add(f);
        }
        if (free.isEmpty()) return null;
        r.shuffle(free);
        int want = 1 + r.weighted(new double[]{50, 25, 10, 15});
        Party pt = new Party(partySeq++, i);
        parties.put(pt.id, pt);
        addMember(pt, i, t);
        for (int k = 0; k < Math.min(want, free.size()); k++) addMember(pt, free.get(k), t);
        return pt;
    }

    private boolean callFriends(long t, int i, Rng r) {
        int rel = (int) (t - World.LAUNCH);
        int called = 0;
        int want = 1 + r.nextInt(3);
        for (int k = p.friendStart[i]; k < p.friendStart[i + 1] && called < want; k++) {
            int f = p.friendId[k];
            if (p.friendSince[k] > rel || p.friendUntil[k] <= rel || state[f] != OFFLINE) continue;
            // зовут живых: учётная запись есть, не ушёл из игры давно, не заблокирован
            long lifeEnd = World.epoch(LocalDate.ofEpochDay(p.day0[f])) + (long) Math.ceil(Math.max(1, p.life[f])) * World.DAY;
            if (lifeEnd < t || t >= p.deleted[f] || banned(f, t) || p.planted[f] != People.NONE || !r.chance(0.5)) continue;
            long at = t + 40 + r.nextInt(170);
            q.push(at, LOGIN, 1, loginArg(f, L_CALLED, (long) i << 4 | sessRegion[i]));
            called++;
        }
        return called > 0;
    }

    private void joinLeader(long t, int i, int leader) {
        if (state[leader] != IDLE || sessRegion[leader] != sessRegion[i]) return;
        Party pt = party[leader] == 0 ? null : parties.get(party[leader]);
        if (pt == null) {
            pt = new Party(partySeq++, leader);
            parties.put(pt.id, pt);
            addMember(pt, leader, t);
        }
        if (pt.leader != leader || pt.size() >= 5) return;
        addMember(pt, i, t);
    }

    private void addMember(Party pt, int i, long t) {
        pt.members.add(new int[]{i});
        pt.times.add(new long[]{t, 0});
        party[i] = pt.id;
    }

    /** Игрок выходит из группы; в группе меньше двух — распускается. */
    void leaveParty(long t, int i) throws IOException {
        if (party[i] == 0) return;
        Party pt = parties.get(party[i]);
        party[i] = 0;
        for (int k = 0; k < pt.members.size(); k++) {
            if (pt.members.get(k)[0] == i && pt.times.get(k)[1] == 0) pt.times.get(k)[1] = t;
        }
        List<Integer> act = pt.active();
        if (act.size() < 2) {
            dissolve(t, pt);
        } else if (pt.leader == i) {
            pt.leader = act.getFirst();
            if (state[pt.leader] == IDLE) q.push(t + 5 + sQueue.at(pt.leader + 1, t).nextInt(25), QUEUE, 1, pt.leader);
        }
    }

    void dissolve(long t, Party pt) throws IOException {
        for (int k = 0; k < pt.members.size(); k++) {
            int m = pt.members.get(k)[0];
            if (pt.times.get(k)[1] == 0) {
                pt.times.get(k)[1] = t;
                if (state[m] == IDLE) q.push(t + 5 + sQueue.at(m + 1, t).nextInt(25), QUEUE, 1, m);
            }
            if (party[m] == pt.id) party[m] = 0;
        }
        writeParty(pt, false);
        parties.remove(pt.id);
    }

    void writeParty(Party pt, boolean open) throws IOException {
        List<Object[]> rows = new ArrayList<>();
        List<Integer> idx = new ArrayList<>();
        for (int k = 0; k < pt.members.size(); k++) idx.add(k);
        idx.sort((a, b) -> Integer.compare(pt.members.get(a)[0], pt.members.get(b)[0]));
        for (int k : idx) {
            long[] tt = pt.times.get(k);
            rows.add(new Object[]{pt.id, pt.members.get(k)[0] + 1, tt[0], open && tt[1] == 0 ? null : tt[1]});
        }
        out.parties.put(pt.id, rows);
    }

    // ---------------------------------------------------------------- выход

    void logout(long t, int i, String reason) {
        q.push(t, LOGOUT, 1, (long) i | ((long) (sessCount[i] & 0xffffff) << 32) | ((long) reasonCode(reason) << 56));
    }

    static int reasonCode(String r) {
        return switch (r) {
            case "logout" -> 0;
            case "timeout" -> 1;
            case "disconnect" -> 2;
            case "maintenance" -> 3;
            default -> 4;
        };
    }

    static final String[] REASONS = {"logout", "timeout", "disconnect", "maintenance", "ban"};

    private void logoutEvent(long t, long arg) throws IOException {
        int i = (int) arg;
        int cnt = (int) ((arg >>> 32) & 0xffffff);
        int code = (int) (arg >>> 56);
        if (state[i] == OFFLINE || (sessCount[i] & 0xffffff) != cnt) return;
        if (state[i] == IN_MATCH || state[i] == QUEUED) {
            if (state[i] == QUEUED) mm.cancelPlayer(t, i, "cancelled");
            if (state[i] == IN_MATCH) {
                // выход — после матча
                q.push(busyUntil[i] + 5, LOGOUT, 1, arg);
                return;
            }
        }
        String reason = REASONS[code];
        if (code == 0) {
            Rng r = sLogin.at(i + 1, t, 7);
            double u = r.nextDouble();
            reason = u < 0.88 ? "logout" : u < 0.97 ? "timeout" : "disconnect";
        }
        endSession(t, i, reason);
    }

    /** Конец сессии: строка сессии, выход из группы, подарок фермы. */
    void endSession(long t, int i, String reason) throws IOException {
        if (state[i] == OFFLINE) return;
        if (state[i] == QUEUED) mm.cancelPlayer(t, i, "cancelled");
        leaveParty(t, i);
        long id = sess[i];
        out.sessions.put(id, new Object[]{id, i + 1, PLATFORMS[sessPlatform[i]], sessRegion[i] + 1,
                sessCityId[i] == 0 ? null : sessCityId[i], sessPatch[i], sessLogin[i], t, reason});
        checks.logout(i, t);
        devLast[sessDevice[i]] = Math.max(devLast[sessDevice[i]], sessLogin[i]);
        state[i] = OFFLINE;
        online--;
        sess[i] = 0;
        if (sessKind[i] == L_FARM) eco.farmGift(t, i);
    }

    // ---------------------------------------------------------------- инциденты, окна работ, сезоны

    private void incidentStart(long t, int id) throws IOException {
        World.Incident x = w.incidents.get(id - 1);
        mm.cancelRegion(t, x.region());
        for (int i = 0; i < n; i++) {
            if (state[i] == OFFLINE || sessRegion[i] != x.region()) continue;
            eco.incidentWitness(id, i);
            if (x.drops()) endSession(t, i, "disconnect");
        }
    }

    private void maintenance(long t) throws IOException {
        mm.cancelAll(t);
        for (int i = 0; i < n; i++) {
            if (state[i] == OFFLINE) continue;
            if (state[i] == IN_MATCH) throw new IllegalStateException("матч в окне работ: игрок " + (i + 1));
            endSession(t, i, "maintenance");
        }
    }

    private void seasonEnd(long t, int s) throws IOException {
        mt.seasonRows(s, false);
        eco.sagaRows(s, false);
    }

    // ---------------------------------------------------------------- конец прогона

    private void finish() throws IOException {
        // сессии, идущие на срез, — без выхода; группы — без выхода; заявки в очереди — не пишутся
        for (int i = 0; i < n; i++) {
            if (state[i] == OFFLINE) continue;
            long id = sess[i];
            out.sessions.put(id, new Object[]{id, i + 1, PLATFORMS[sessPlatform[i]], sessRegion[i] + 1,
                    sessCityId[i] == 0 ? null : sessCityId[i], sessPatch[i], sessLogin[i], null, null});
            checks.logout(i, Long.MAX_VALUE);
        }
        for (Party pt : new ArrayList<>(parties.values())) writeParty(pt, true);
        mm.finish();
        eco.finish();
        int s = w.seasonAt(now - 1);
        mt.seasonRows(s, true);
        eco.sagaRows(s, true);
        mt.finish();
        for (Out.Reorder ro : List.of(out.sessions, out.parties, out.tickets, out.purchases)) {
            if (ro.pending() != 0) throw new IllegalStateException("не дописаны строки: " + ro.pending());
        }
        ctx.log("play: буферы порядка — пик сессий " + out.sessions.peak() + ", заявок " + out.tickets.peak() + ", групп "
                + out.parties.peak() + ", покупок " + out.purchases.peak() + "; заявок без строки (на срез) " + out.tickets.skipped());
    }

    /** Растущий массив int. */
    static final class IntList {
        int[] a = new int[8];
        int size;

        void add(int v) {
            if (size == a.length) a = java.util.Arrays.copyOf(a, size * 2);
            a[size++] = v;
        }
    }
}
