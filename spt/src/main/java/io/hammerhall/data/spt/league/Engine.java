package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.spt.league.League.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Модель матча (скрытая): владения — цепочки передач и ведений; цепочка кончается ударом, отбором, перехватом, фолом,
 * аутом или офсайдом. Сила команды на поле (оценки игроков, тренер, своё поле, усталость, дальний выезд, погода)
 * сдвигает точность передач, частоту и качество ударов. xG удара — учебная модель (расстояние, угол, часть тела,
 * розыгрыш; пенальти — 0,79); настоящая вероятность гола — xG с шумом и поправкой на бьющего и вратаря, поэтому за
 * сезон Σ xG ≈ голам. Голов больше во втором тайме, всплески — в добавленное время. Добавленное время — из остановок
 * (голы, замены, карточки, VAR, травмы). Замены — до пяти в три окна плюс перерывы (+1 в дополнительное время).
 *
 * <p>Координаты — метры на поле 105 × 68, у каждого события — в сторону атаки его команды (x — от своих ворот к чужим).
 */
public final class Engine {
    // виды событий — индексы в KINDS
    public static final String[] KINDS = {"pass", "carry", "shot", "goal", "own_goal", "foul", "yellow", "second_yellow",
            "red", "substitution", "corner", "free_kick", "throw_in", "goal_kick", "offside", "tackle", "interception",
            "clearance", "save", "var", "period_start", "period_end"};
    public static final byte PASS = 0, CARRY = 1, SHOT = 2, GOAL = 3, OWN_GOAL = 4, FOUL = 5, YELLOW = 6,
            SECOND_YELLOW = 7, RED = 8, SUB = 9, CORNER = 10, FREE_KICK = 11, THROW_IN = 12, GOAL_KICK = 13,
            OFFSIDE = 14, TACKLE = 15, INTERCEPTION = 16, CLEARANCE = 17, SAVE = 18, VAR = 19, P_START = 20, P_END = 21;
    public static final String[] OUTCOMES = {null, "complete", "incomplete", "goal", "saved", "blocked", "off_target",
            "post", "own_goal", "cancelled", "won", "lost", "goal_cancelled", "penalty_awarded", "no_change"};
    public static final byte O_NONE = 0, O_COMPLETE = 1, O_INCOMPLETE = 2, O_GOAL = 3, O_SAVED = 4, O_BLOCKED = 5,
            O_OFF = 6, O_POST = 7, O_OWN = 8, O_CANCELLED = 9, O_WON = 10, O_LOST = 11, O_VAR_CANCEL = 12,
            O_VAR_PEN = 13, O_VAR_NONE = 14;
    public static final String[] BODY = {"right_foot", "left_foot", "head", "other"};
    public static final String[] SITUATION = {"open_play", "counter", "set_piece", "penalty"};

    static final double LEN = 105, WID = 68;

    // ---------------------------------------------------------------- вход

    /** Команда на матч: старт (11, позиции), запас, сила и поправки. */
    public static final class Team {
        public League.Club club;
        public final List<Player> starters = new ArrayList<>();
        public final List<String> startPos = new ArrayList<>();
        public final List<Player> bench = new ArrayList<>();
        public Player captain;
        /** Сила на поле — в единицах «σ оценок» (0 — середина лиги). */
        public double power;
        public int foreignLimit;
        /** Бросающая матч сторона (заложено): ошибки, промахи. */
        public boolean thrower;
    }

    public static final class Spec {
        public long key;
        public long kickoffMs;
        public Team home, away;
        public double strictness = 1, cardMul = 1, goalMul = 1;
        public boolean closedDoors;
        /** Ничья после 90 минут → дополнительное время и пенальти (кубок; у второго стыка — по сумме). */
        public boolean knockout;
        /** Ничья → сразу пенальти (Суперкубок). */
        public boolean pensOnly;
        /** Второй матч стыков: голы хозяев и гостей ЭТОГО матча в первом матче. */
        public int aggHome = -1, aggAway = -1;
    }

    // ---------------------------------------------------------------- выход

    /** Строка игрока в матче. */
    public static final class Line {
        public Player player;
        public int team, shirt;
        public String pos;
        public boolean start, captain;
        public int onMin = -1, offMin = -1, minutes;
        public double rating = -1;
        public int goals, assists, pens, ownGoals, yellows, shotsOn, passOk, passBad, tackles, inter, clear, fouls, saves;
        public boolean red, penMissed;
    }

    public record Card(Player player, int team, boolean red, int minute) {
    }

    public record Hurt(Player player, int team, int minute) {
    }

    public static final class Result {
        public int n;
        public byte[] period, kind, outcome;
        public int[] periodMs, team, player, player2, related;
        public long[] occurred, received;
        public short[] x, y, ex, ey;
        /** Удары: индекс события, часть тела, розыгрыш, расстояние ×10, угол ×10, xG ×1000, исход, вратарь. */
        public final List<int[]> shots = new ArrayList<>();
        public final List<Line> lines = new ArrayList<>();
        public final List<Card> cards = new ArrayList<>();
        public final List<Hurt> hurts = new ArrayList<>();
        public int hg, ag, hgHt, agHt, hgEt = -1, agEt = -1, hPens = -1, aPens = -1, added1, added2;
        public boolean extraTime;
        public long endMs;
        /** Начало и конец периодов, мс Unix: [p][0..1]. */
        public long[][] periods = new long[5][2];
        /** Голы: момент (мс Unix) и команда (0 — хозяева). */
        public final List<long[]> goals = new ArrayList<>();
        public double xgHome, xgAway;

        public Line line(Player p) {
            for (Line l : lines) if (l.player == p) return l;
            return null;
        }
    }

    // ---------------------------------------------------------------- прогон

    private Engine() {
    }

    public static Result play(Spec spec, Rng rng) {
        return new Run(spec, rng).go();
    }

    /** xG учебной модели: логистическая по расстоянию и углу, поправки на голову и стандарт; пенальти — 0,79. */
    public static double xg(double dist, double angleDeg, int body, int situation) {
        if (situation == 3) return 0.79;
        double z = -1.15 - 0.105 * dist + 0.022 * angleDeg;
        if (body == 2) z -= 0.75;
        if (situation == 2) z -= 0.15;
        if (situation == 1) z += 0.25;
        double v = 1 / (1 + StrictMath.exp(-z));
        return StrictMath.max(0.005, StrictMath.min(0.95, v));
    }

    /** Угол обзора ворот (7,32 м) из точки, градусы. */
    public static double angle(double x, double y) {
        double dx = LEN - x;
        double a1 = StrictMath.atan2(34 + 3.66 - y, dx), a2 = StrictMath.atan2(34 - 3.66 - y, dx);
        return StrictMath.toDegrees(StrictMath.abs(a1 - a2));
    }

    public static double distance(double x, double y) {
        double dx = LEN - x, dy = 34 - y;
        return StrictMath.sqrt(dx * dx + dy * dy);
    }

    /** Состояние матча. */
    private static final class Run {
        final Spec s;
        final Rng r;
        final Result res = new Result();
        final Team[] teams;
        final List<Slot>[] on;
        final List<Player>[] bench;
        final Map<Player, Line> lines = new HashMap<>();
        final int[] subsLeft = new int[2], windowsLeft = new int[2], subsMade = new int[2];
        final List<int[]>[] subPlan;
        int cap = 2400;
        int period;
        long periodStart;
        int ms;
        int periodLen, nominalMs;
        boolean announced;
        final int[] kickoffTeam = new int[5];
        double stoppage;
        boolean ended;
        final int[] goals = new int[2], ftGoals = new int[2];
        int lastPassEv = -1;
        int lastPassTeam = -1;
        int setPieceUntil = -1;
        boolean counter;
        final double[] pow = new double[2];

        @SuppressWarnings({"unchecked", "rawtypes"})
        Run(Spec s, Rng r) {
            this.s = s;
            this.r = r;
            teams = new Team[]{s.home, s.away};
            on = new List[]{new ArrayList<>(), new ArrayList<>()};
            bench = new List[]{new ArrayList<>(s.home.bench), new ArrayList<>(s.away.bench)};
            subPlan = new List[]{new ArrayList<>(), new ArrayList<>()};
            alloc(cap);
            for (int t = 0; t < 2; t++) {
                Team tm = teams[t];
                for (int i = 0; i < tm.starters.size(); i++) {
                    Player p = tm.starters.get(i);
                    on[t].add(new Slot(p, tm.startPos.get(i), t));
                    Line l = line(p, t, tm.startPos.get(i), true);
                    l.onMin = 0;
                    l.captain = p == tm.captain;
                }
                for (Player p : tm.bench) line(p, t, p.pos, false);
                pow[t] = tm.power;
                subsLeft[t] = 5;
                windowsLeft[t] = 3;
                planSubs(t);
            }
        }

        Line line(Player p, int t, String pos, boolean start) {
            Line l = new Line();
            l.player = p;
            l.team = t;
            l.pos = pos;
            l.start = start;
            l.shirt = p.shirt;
            lines.put(p, l);
            res.lines.add(l);
            return l;
        }

        void alloc(int c) {
            res.period = res.period == null ? new byte[c] : Arrays.copyOf(res.period, c);
            res.kind = res.kind == null ? new byte[c] : Arrays.copyOf(res.kind, c);
            res.outcome = res.outcome == null ? new byte[c] : Arrays.copyOf(res.outcome, c);
            res.periodMs = res.periodMs == null ? new int[c] : Arrays.copyOf(res.periodMs, c);
            res.team = res.team == null ? new int[c] : Arrays.copyOf(res.team, c);
            res.player = res.player == null ? new int[c] : Arrays.copyOf(res.player, c);
            res.player2 = res.player2 == null ? new int[c] : Arrays.copyOf(res.player2, c);
            res.related = res.related == null ? new int[c] : Arrays.copyOf(res.related, c);
            res.occurred = res.occurred == null ? new long[c] : Arrays.copyOf(res.occurred, c);
            res.received = res.received == null ? new long[c] : Arrays.copyOf(res.received, c);
            res.x = res.x == null ? new short[c] : Arrays.copyOf(res.x, c);
            res.y = res.y == null ? new short[c] : Arrays.copyOf(res.y, c);
            res.ex = res.ex == null ? new short[c] : Arrays.copyOf(res.ex, c);
            res.ey = res.ey == null ? new short[c] : Arrays.copyOf(res.ey, c);
            cap = c;
        }

        /** Событие; team −1 — без клуба; p, p2 — игроки или null; координаты — во фрейме команды, NaN — нет. */
        int ev(byte kind, int team, Player p, byte outcome, double x, double y, double ex, double ey, Player p2, int related) {
            if (res.n == cap) alloc(cap * 2);
            int i = res.n++;
            res.period[i] = (byte) period;
            res.periodMs[i] = ms;
            res.kind[i] = kind;
            res.outcome[i] = outcome;
            res.team[i] = team;
            res.player[i] = p == null ? 0 : p.id;
            res.player2[i] = p2 == null ? 0 : p2.id;
            res.related[i] = related;
            res.x[i] = c(x);
            res.y[i] = c(y);
            res.ex[i] = c(ex);
            res.ey[i] = c(ey);
            long occ = periodStart + ms;
            res.occurred[i] = occ;
            // задержка протокола: обычно ровная (≈ 0,8 с), иногда — секунды, редко — больше минуты
            double u = r.nextDouble();
            long delay = u < 0.97 ? 650 + r.nextInt(400) : u < 0.997 ? 2_000 + r.nextInt(10_000)
                    : u < 0.9993 ? 12_000 + r.nextInt(48_000) : 60_000 + r.nextInt(180_000);
            res.received[i] = occ + delay;
            return i;
        }

        static short c(double v) {
            return Double.isNaN(v) ? -1 : (short) StrictMath.round(StrictMath.max(0, v) * 10);
        }

        // ------------------------------------------------------------ ход матча

        Result go() {
            long t0 = s.kickoffMs;
            playPeriod(1, t0, 45);
            res.hgHt = goals[0];
            res.agHt = goals[1];
            long p2 = res.periods[0][1] + 15 * 60_000L + r.nextInt(90_000);
            playPeriod(2, p2, 45);
            long end = res.periods[1][1];
            ftGoals[0] = goals[0];
            ftGoals[1] = goals[1];
            boolean level = goals[0] == goals[1];
            if (s.aggHome >= 0) level = goals[0] + s.aggHome == goals[1] + s.aggAway;
            if (s.knockout && level) {
                res.extraTime = true;
                subsLeft[0]++;
                subsLeft[1]++;
                windowsLeft[0]++;
                windowsLeft[1]++;
                long e1 = end + 5 * 60_000L + r.nextInt(60_000);
                playPeriod(3, e1, 15);
                long e2 = res.periods[2][1] + 60_000L + r.nextInt(60_000);
                playPeriod(4, e2, 15);
                end = res.periods[3][1];
                res.hgEt = goals[0] - ftGoals[0];
                res.agEt = goals[1] - ftGoals[1];
                level = s.aggHome >= 0 ? goals[0] + s.aggHome == goals[1] + s.aggAway : goals[0] == goals[1];
            }
            if ((s.knockout || s.pensOnly) && level) {
                long p5 = end + 4 * 60_000L + r.nextInt(120_000);
                shootout(p5);
                end = res.periods[4][1];
            }
            res.hg = goals[0];
            res.ag = goals[1];
            res.endMs = end;
            finishLines();
            return res;
        }

        void playPeriod(int p, long start, int nominal) {
            period = p;
            periodStart = start;
            ms = 0;
            stoppage = 0;
            periodLen = nominal * 60_000;
            nominalMs = periodLen;
            announced = false;
            res.periods[p - 1][0] = start;
            ev(P_START, -1, null, O_NONE, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, -1);
            if (p == 2 || p == 3) halftimeSubs();
            int kick = p == 1 || p == 3 ? (r.chance(0.5) ? 0 : 1) : 1 - kickoffTeam[p - 2];
            kickoffTeam[p - 1] = kick;
            int team = kick;
            int startType = KICKOFF;
            double sx = 52.5, sy = 34;
            while (true) {
                if (clockOver()) break;
                Next n = chain(team, sx, sy, startType);
                if (n == null) break;
                team = n.team;
                sx = n.x;
                sy = n.y;
                startType = n.type;
                maybeSubs();
            }
            ev(P_END, -1, null, O_NONE, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, -1);
            res.periods[p - 1][1] = start + ms;
        }

        /** Часы периода: на номинальном конце объявляется добавленное время; true — период кончился. */
        boolean clockOver() {
            if (!announced && ms >= nominalMs) {
                announced = true;
                int add = addedMinutes(period);
                if (period == 1) res.added1 = add;
                if (period == 2) res.added2 = add;
                periodLen = nominalMs + add * 60_000 + r.nextInt(40_000);
            }
            return announced && ms >= periodLen;
        }

        int addedMinutes(int p) {
            double base = p == 1 ? 1.2 : p == 2 ? 3.2 : 0.6;
            int add = (int) StrictMath.round(base + stoppage / 60.0 * 0.45 + r.uniform(-0.4, 0.6));
            int lo = p == 1 ? 1 : p == 2 ? 3 : 0, hi = p == 1 ? 6 : p == 2 ? 10 : 3;
            return StrictMath.max(lo, StrictMath.min(hi, add));
        }

        /** Минута игры (для составов): номинальная, добавленное время — в последнюю минуту периода. */
        int minute() {
            int base = switch (period) {
                case 1 -> 0;
                case 2 -> 45;
                case 3 -> 90;
                default -> 105;
            };
            int len = period <= 2 ? 45 : 15;
            return base + StrictMath.min(len, ms / 60_000);
        }

        /** Множитель атаки от времени: второй тайм острее, добавленное время — всплеск. */
        double urgency() {
            double m = minute();
            double u = 0.9 + 0.25 * StrictMath.min(1, m / 90.0);
            if (ms > (period <= 2 ? 45 : 15) * 60_000) u *= 1.45;
            return u;
        }

        void tick(int lo, int hi) {
            ms += lo + r.nextInt(StrictMath.max(1, hi - lo));
        }

        void dead(int lo, int hi) {
            int d = lo + r.nextInt(StrictMath.max(1, hi - lo));
            ms += d;
        }

        // ------------------------------------------------------------ цепочка

        static final int KICKOFF = 0, GOALKICK = 1, THROW = 2, FREEKICK = 3, CORNER_T = 4, TURNOVER = 5, SAVED = 6;

        record Next(int team, double x, double y, int type) {
        }

        Next chain(int a, double x, double y, int type) {
            int d = 1 - a;
            Slot actor = pickActor(a, x, type == GOALKICK || type == SAVED);
            if (actor == null) return null;
            counter = type == TURNOVER && x < 50 && r.chance(0.28);
            int steps = 0;
            setPieceUntil = (type == FREEKICK || type == CORNER_T) ? 3 : -1;
            lastPassEv = -1;
            double diff = pow[a] - pow[d];
            boolean cross = false;
            while (true) {
                if (clockOver()) return null;
                steps++;
                double central = StrictMath.abs(y - 34) < 18 ? 1 : 0.45;
                // счёт меняет игру: ведущие отходят назад, отстающие давят
                int lead = goals[a] - goals[d];
                double state = lead > 0 ? 0.68 : lead < 0 ? 1.35 : 1.0;
                double pShot = x < 72 ? 0 : (0.0048 + (x > 80 ? 0.0145 : 0) + 0.086 / (1 + StrictMath.exp(-(x - 92) / 3.5))) * central
                        * StrictMath.exp(0.30 * diff) * urgency() * (counter ? 1.4 : 1) * s.goalMul * state;
                if (setPieceUntil > 0 && x > 85) pShot *= 1.3;
                if (teams[a].thrower) pShot *= 0.8;
                boolean inBox = x >= 88.5 && StrictMath.abs(y - 34) <= 20.16;
                double pFoul = 0.017 * (x > 70 ? 1.2 : 1) * (inBox ? 0.35 : 1) * (teams[d].thrower && x > 80 ? 4 : 1);
                double pLose = 0.028 * StrictMath.exp(-0.45 * diff) * (x > 70 ? 1.7 : 1);
                if (teams[a].thrower && x < 40) pLose *= 1.6;
                double u = r.nextDouble();
                if (u < pShot) return shot(a, actor, x, y, -1, cross);
                u -= pShot;
                if (u < pFoul) {
                    Next n = foul(a, actor, x, y);
                    if (n != null) return n;
                    actor = pickActor(a, x, false);
                    setPieceUntil = 3;
                    continue;
                }
                u -= pFoul;
                if (u < pLose) {
                    Slot def = pickActor(d, LEN - x, false);
                    tick(800, 2200);
                    boolean interception = r.chance(0.45);
                    if (interception) {
                        ev(INTERCEPTION, d, def.p, O_NONE, LEN - x, WID - y, Double.NaN, Double.NaN, null, -1);
                        line(def).inter++;
                    } else {
                        ev(TACKLE, d, def.p, O_WON, LEN - x, WID - y, Double.NaN, Double.NaN, actor.p, -1);
                        line(def).tackles++;
                    }
                    return new Next(d, LEN - x, WID - y, TURNOVER);
                }
                // передача или ведение
                if (r.chance(0.40) && steps > 1) {
                    double nx = clampX(x + (x < 70 ? r.uniform(2, 11) : r.uniform(-2, 5))), ny = clampY(y + r.gaussian() * 4);
                    tick(1_400, 4_200);
                    ev(CARRY, a, actor.p, O_NONE, x, y, nx, ny, null, -1);
                    x = nx;
                    y = ny;
                    continue;
                }
                cross = x > 80 && StrictMath.abs(y - 34) > 16 && r.chance(0.35);
                double nx, ny;
                if (cross) {
                    nx = clampX(r.uniform(88, 101));
                    ny = clampY(34 + r.gaussian() * 7);
                } else {
                    double ahead = counter ? 12 : x < 35 ? 8 : x < 70 ? 5 : x < 88 ? 0.5 : -4;
                    nx = clampX(x + ahead + r.gaussian() * 9);
                    ny = clampY(y + r.gaussian() * 12);
                }
                Slot recv = pickReceiver(a, actor, nx);
                double ps = 0.885 + 0.035 * diff - 0.0030 * StrictMath.max(0, nx - 55) - (cross ? 0.25 : 0);
                if (teams[a].thrower && x < 50) ps -= 0.07;
                if (s.goalMul < 1) ps -= 0.02;
                tick(1_300, 3_300);
                if (nx > 82 && nx > x + 5 && r.chance(0.022)) {
                    // офсайд
                    ev(PASS, a, actor.p, O_INCOMPLETE, x, y, nx, ny, recv.p, -1);
                    line(actor).passBad++;
                    ev(OFFSIDE, a, recv.p, O_NONE, nx, ny, Double.NaN, Double.NaN, null, -1);
                    dead(12_000, 25_000);
                    Slot k = pickActor(d, LEN - nx, false);
                    ev(FREE_KICK, d, k.p, O_NONE, LEN - nx, WID - ny, Double.NaN, Double.NaN, null, -1);
                    return new Next(d, LEN - nx, WID - ny, FREEKICK);
                }
                if (r.nextDouble() < ps) {
                    lastPassEv = ev(PASS, a, actor.p, O_COMPLETE, x, y, nx, ny, recv.p, -1);
                    lastPassTeam = a;
                    line(actor).passOk++;
                    actor = recv;
                    x = nx;
                    y = ny;
                    if (setPieceUntil > 0) setPieceUntil--;
                    if (cross && r.chance(0.22)) return shot(a, actor, x, y, -1, true);
                    continue;
                }
                ev(PASS, a, actor.p, O_INCOMPLETE, x, y, nx, ny, recv.p, -1);
                line(actor).passBad++;
                double v = r.nextDouble();
                if (v < 0.45) {
                    Slot def = pickActor(d, LEN - nx, false);
                    tick(300, 1200);
                    ev(INTERCEPTION, d, def.p, O_NONE, LEN - nx, WID - ny, Double.NaN, Double.NaN, null, -1);
                    line(def).inter++;
                    return new Next(d, LEN - nx, WID - ny, TURNOVER);
                } else if (v < 0.72 || nx < 70) {
                    dead(6_000, 12_000);
                    double ty = ny < 34 ? 0 : WID;
                    Slot thr = pickActor(d, LEN - nx, false);
                    ev(THROW_IN, d, thr.p, O_NONE, LEN - nx, WID - ty, Double.NaN, Double.NaN, null, -1);
                    return new Next(d, LEN - nx, WID - ty, THROW);
                } else {
                    Slot def = pickActor(d, LEN - nx, false);
                    tick(300, 1200);
                    ev(CLEARANCE, d, def.p, O_NONE, LEN - nx, WID - ny, Double.NaN, Double.NaN, null, -1);
                    line(def).clear++;
                    if (r.chance(0.35)) return corner(a, ny);
                    return new Next(d, LEN - StrictMath.min(nx, 80), WID - ny, TURNOVER);
                }
            }
        }

        static double clampX(double v) {
            return StrictMath.max(0.5, StrictMath.min(104.5, v));
        }

        static double clampY(double v) {
            return StrictMath.max(0.5, StrictMath.min(67.5, v));
        }

        Next corner(int a, double ny) {
            dead(18_000, 34_000);
            double cy = ny < 34 ? 0.5 : 67.5;
            Slot k = pickTaker(a);
            ev(CORNER, a, k.p, O_NONE, 104.5, cy, Double.NaN, Double.NaN, null, -1);
            return new Next(a, 104.5, cy, CORNER_T);
        }

        Next foul(int a, Slot victim, double x, double y) {
            int d = 1 - a;
            Slot f = pickActor(d, LEN - x, false);
            if (f == null || f.pos.equals("GK")) return null;
            tick(300, 900);
            int fe = ev(FOUL, d, f.p, O_NONE, LEN - x, WID - y, Double.NaN, Double.NaN, victim.p, -1);
            line(f).fouls++;
            dead(8_000, 16_000);
            double card = 0.165 * s.strictness * s.cardMul * (d == 1 ? 1.08 : 0.93);
            if (line(f).yellows > 0) card *= 0.3;
            if (s.closedDoors && d == 1) card *= 0.8;
            boolean box = x >= 88.5 && StrictMath.abs(y - 34) <= 20.16;
            if (box) card *= 1.3;
            if (r.nextDouble() < 0.0025 * s.strictness) {
                sendOff(d, f, RED, fe);
            } else if (r.nextDouble() < card) {
                Line l = line(f);
                if (l.yellows > 0) {
                    sendOff(d, f, SECOND_YELLOW, fe);
                } else {
                    l.yellows++;
                    stoppage += 15;
                    ev(YELLOW, d, f.p, O_NONE, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, fe + 1);
                    res.cards.add(new Card(f.p, d, false, minute()));
                }
            }
            if (box && r.chance(teams[d].thrower ? 0.9 : 0.38)) {
                // пенальти (часть — после VAR)
                if (r.chance(0.3)) {
                    dead(40_000, 110_000);
                    stoppage += 60;
                    ev(VAR, -1, null, O_VAR_PEN, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, fe + 1);
                }
                dead(30_000, 70_000);
                Slot taker = pickTaker(a);
                return penalty(a, taker);
            }
            Slot taker = pickActor(a, x, false);
            ev(FREE_KICK, a, taker.p, O_NONE, x, y, Double.NaN, Double.NaN, null, -1);
            if (x > 74 && StrictMath.abs(y - 34) < 20 && r.chance(0.12)) return shot(a, taker, x, y, 2, false);
            return null;
        }

        void sendOff(int t, Slot f, byte kind, int fe) {
            Line l = line(f);
            l.red = true;
            l.offMin = minute();
            stoppage += 40;
            ev(kind, t, f.p, O_NONE, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, fe + 1);
            res.cards.add(new Card(f.p, t, true, minute()));
            on[t].remove(f);
        }

        // ------------------------------------------------------------ удары

        Next penalty(int a, Slot taker) {
            return shotAt(a, taker, 94, 34, 3, -1, false);
        }

        Next shot(int a, Slot shooter, double x, double y, int forceSituation, boolean cross) {
            if (shooter == null) return null;
            if (shooter.pos.equals("GK")) shooter = pickActor(a, 90, false);
            int situation = forceSituation >= 0 ? forceSituation : counter ? 1 : setPieceUntil > 0 ? 2 : 0;
            double sx = StrictMath.max(x, 70), sy = y;
            if (sx < 78 && r.chance(0.6)) sx = r.uniform(80, 100);
            if (StrictMath.abs(sy - 34) > 25) sy = 34 + StrictMath.signum(sy - 34) * r.uniform(5, 22);
            return shotAt(a, shooter, sx, sy, situation, lastPassTeam == a ? lastPassEv : -1, cross);
        }

        Next shotAt(int a, Slot shooter, double x, double y, int situation, int assistEv, boolean cross) {
            int d = 1 - a;
            Slot gk = keeper(d);
            int body = situation == 3 ? footOf(shooter.p) : r.chance(cross ? 0.55 : situation == 2 ? 0.35 : 0.08) ? 2
                    : r.chance(0.01) ? 3 : r.chance(0.7) ? footOf(shooter.p) : 1 - footOf(shooter.p);
            // xG — по тем же (округлённым до десятых) расстоянию и углу, что в выпуске
            double dist = StrictMath.round(distance(x, y) * 10) / 10.0, ang = StrictMath.round(angle(x, y) * 10) / 10.0;
            double xg = xg(dist, ang, body, situation);
            int xg1000 = (int) StrictMath.round(xg * 1000);
            xg = xg1000 / 1000.0;
            if (a == 0) res.xgHome += period < 5 ? xg : 0;
            else res.xgAway += period < 5 ? xg : 0;
            double q = shooter.p.rating, k = gk == null ? 50 : gk.p.rating;
            double p = xg * StrictMath.exp(0.22 * r.gaussian() - 0.0242) * StrictMath.pow(q / 70.0, 0.8) * StrictMath.pow(k / 70.0, -0.6);
            if (situation != 3) p *= urgency() / 1.08;
            if (teams[a].thrower) p *= 0.35;
            p = StrictMath.max(0.003, StrictMath.min(0.93, p));
            tick(400, 1500);
            double gx = LEN, gy = 34 + r.gaussian() * 2.5;
            byte outcome;
            double u = r.nextDouble();
            if (u < p) outcome = O_GOAL;
            else {
                double v = r.nextDouble();
                if (situation == 3) outcome = v < 0.62 ? O_SAVED : v < 0.9 ? O_OFF : O_POST;
                else outcome = v < 0.33 ? O_SAVED : v < 0.60 ? O_BLOCKED : v < 0.96 ? O_OFF : O_POST;
                if (outcome == O_OFF) gy = 34 + StrictMath.signum(r.gaussian()) * r.uniform(4, 9);
                if (outcome == O_BLOCKED) {
                    gx = StrictMath.min(LEN, x + r.uniform(1, 5));
                    gy = y;
                }
            }
            // автогол: заблокированный удар или прострел в свои ворота
            boolean own = outcome == O_BLOCKED && r.chance(teams[d].thrower ? 0.08 : 0.012);
            if (own) outcome = O_OWN;
            boolean cancel = outcome == O_GOAL && situation != 3 && r.chance(0.045);
            if (cancel) outcome = O_CANCELLED;
            Player assist = null;
            if (assistEv >= 0 && res.team[assistEv] == a && res.player2[assistEv] == shooter.p.id) {
                assist = player(res.player[assistEv]);
            } else {
                assistEv = -1;
            }
            int se = ev(SHOT, a, shooter.p, outcome, x, y, gx, gy, null, assistEv < 0 ? -1 : assistEv + 1);
            res.shots.add(new int[]{se, body, situation, (int) StrictMath.round(dist * 10), (int) StrictMath.round(ang * 10),
                    xg1000, outcome, gk == null ? 0 : gk.p.id});
            Line sl = line(shooter);
            if (outcome == O_GOAL || outcome == O_SAVED || outcome == O_CANCELLED) sl.shotsOn++;
            if (situation == 3 && outcome != O_GOAL) sl.penMissed = true;
            if (outcome == O_GOAL) {
                stoppage += 50;
                ev(GOAL, a, shooter.p, O_NONE, x, y, gx, gy, assist, se + 1);
                if (r.chance(0.12)) {
                    dead(40_000, 90_000);
                    ev(VAR, -1, null, O_VAR_NONE, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, se + 1);
                }
                goals[a]++;
                sl.goals++;
                if (situation == 3) sl.pens++;
                if (assist != null) line(assist).assists++;
                res.goals.add(new long[]{periodStart + ms, a});
                dead(45_000, 80_000);
                return new Next(d, 52.5, 34, KICKOFF);
            }
            if (outcome == O_OWN) {
                Slot og = pickActor(d, LEN - x, false);
                if (og.pos.equals("GK")) og = pickActor(d, 8, false);
                stoppage += 50;
                ev(OWN_GOAL, d, og.p, O_NONE, LEN - gx, WID - gy, Double.NaN, Double.NaN, null, se + 1);
                goals[a]++;
                line(og).ownGoals++;
                res.goals.add(new long[]{periodStart + ms, a});
                dead(45_000, 80_000);
                return new Next(d, 52.5, 34, KICKOFF);
            }
            if (outcome == O_CANCELLED) {
                dead(60_000, 150_000);
                stoppage += 90;
                ev(VAR, -1, null, O_VAR_CANCEL, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, se + 1);
                Slot k2 = keeper(d);
                if (k2 == null) k2 = pickActor(d, 10, false);
                ev(FREE_KICK, d, k2.p, O_NONE, 10, 34, Double.NaN, Double.NaN, null, -1);
                return new Next(d, 10, 34, FREEKICK);
            }
            if (outcome == O_SAVED && gk != null) {
                tick(100, 600);
                ev(SAVE, d, gk.p, O_NONE, 0.5, WID - gy, Double.NaN, Double.NaN, shooter.p, se + 1);
                line(gk).saves++;
                if (r.chance(0.33)) return corner(a, y);
                dead(4_000, 12_000);
                return new Next(d, 6, 34, SAVED);
            }
            if (outcome == O_BLOCKED) {
                if (r.chance(0.40)) return corner(a, y);
                return new Next(d, LEN - x + 3, WID - y, TURNOVER);
            }
            // мимо или штанга — удар от ворот
            dead(12_000, 22_000);
            Slot k2 = keeper(d);
            if (k2 == null) k2 = pickActor(d, 5, false);
            ev(GOAL_KICK, d, k2.p, O_NONE, 5.5, 34, Double.NaN, Double.NaN, null, -1);
            return new Next(d, 5.5, 34, GOALKICK);
        }

        int footOf(Player p) {
            return p.foot.equals("left") ? 1 : 0;
        }

        void shootout(long start) {
            period = 5;
            periodStart = start;
            ms = 0;
            res.periods[4][0] = start;
            ev(P_START, -1, null, O_NONE, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, -1);
            int[] scored = new int[2];
            int[] taken = new int[2];
            List<List<Slot>> order = new ArrayList<>();
            for (int t = 0; t < 2; t++) {
                List<Slot> l = new ArrayList<>(on[t]);
                l.sort((p1, p2) -> Double.compare(p2.p.rating + (p2.pos.equals("GK") ? -100 : 0),
                        p1.p.rating + (p1.pos.equals("GK") ? -100 : 0)));
                order.add(l);
            }
            int first = r.chance(0.5) ? 0 : 1;
            for (int round = 0; round < 30; round++) {
                for (int k = 0; k < 2; k++) {
                    int t = (first + k) % 2;
                    List<Slot> l = order.get(t);
                    Slot taker = l.get(taken[t] % l.size());
                    taken[t]++;
                    Slot gk = keeper(1 - t);
                    ms += 40_000 + r.nextInt(30_000);
                    double p = 0.76 * StrictMath.pow(taker.p.rating / 66.0, 0.5);
                    byte o = r.nextDouble() < p ? O_GOAL : r.chance(0.7) ? O_SAVED : r.chance(0.8) ? O_OFF : O_POST;
                    int se = ev(SHOT, t, taker.p, o, 94, 34, LEN, 34 + r.gaussian() * 2, null, -1);
                    res.shots.add(new int[]{se, footOf(taker.p), 3, 110, 362, 790, o, gk == null ? 0 : gk.p.id});
                    if (o == O_GOAL) scored[t]++;
                    if (o == O_SAVED && gk != null) {
                        ev(SAVE, 1 - t, gk.p, O_NONE, 0.5, 34, Double.NaN, Double.NaN, taker.p, se + 1);
                        line(gk).saves++;
                    }
                }
                if (round < 5) {
                    // досрочно: отставание больше оставшихся ударов
                    int left = 4 - round;
                    if (scored[0] > scored[1] + left || scored[1] > scored[0] + left) break;
                } else if (scored[0] != scored[1]) {
                    break;
                }
                if (round == 4 && scored[0] != scored[1]) break;
            }
            ev(P_END, -1, null, O_NONE, Double.NaN, Double.NaN, Double.NaN, Double.NaN, null, -1);
            res.periods[4][1] = start + ms;
            res.hPens = scored[0];
            res.aPens = scored[1];
        }

        // ------------------------------------------------------------ игроки

        Player player(int id) {
            for (Line l : res.lines) if (l.player.id == id) return l.player;
            return null;
        }

        Line line(Slot sl) {
            return lines.get(sl.p);
        }

        Line line(Player p) {
            return lines.get(p);
        }

        Slot keeper(int t) {
            for (Slot sl : on[t]) if (sl.pos.equals("GK")) return sl;
            return null;
        }

        Slot pickActor(int t, double x, boolean fromKeeper) {
            List<Slot> l = on[t];
            if (l.isEmpty()) return null;
            if (fromKeeper) {
                Slot k = keeper(t);
                if (k != null) return k;
            }
            double[] w = new double[l.size()];
            for (int i = 0; i < w.length; i++) w[i] = zoneWeight(l.get(i).pos, x) * star(l.get(i), x);
            return l.get(r.weighted(w));
        }

        /** У чужих ворот мяч чаще у лучших атакующих: отсюда «Парето» ударов и xG. */
        static double star(Slot s, double x) {
            if (x < 75 || s.pos.equals("GK") || s.pos.equals("DF")) return 1;
            return StrictMath.pow(s.p.rating / 66.0, 14);
        }

        Slot pickReceiver(int t, Slot from, double x) {
            List<Slot> l = on[t];
            double[] w = new double[l.size()];
            for (int i = 0; i < w.length; i++) w[i] = l.get(i) == from ? 0 : zoneWeight(l.get(i).pos, x) * star(l.get(i), x);
            double sum = 0;
            for (double v : w) sum += v;
            if (sum <= 0) return from;
            return l.get(r.weighted(w));
        }

        Slot pickTaker(int t) {
            Slot best = null;
            for (Slot sl : on[t]) {
                if (sl.pos.equals("GK")) continue;
                if (best == null || sl.p.rating > best.p.rating) best = sl;
            }
            return best == null ? on[t].getFirst() : best;
        }

        static double zoneWeight(String pos, double x) {
            return switch (pos) {
                case "GK" -> x < 20 ? 0.15 : 0.005;
                case "DF" -> x < 35 ? 0.55 : x < 70 ? 0.22 : 0.06;
                case "MF" -> x < 35 ? 0.30 : x < 70 ? 0.52 : 0.40;
                default -> x < 35 ? 0.04 : x < 70 ? 0.18 : 0.52;
            };
        }

        // ------------------------------------------------------------ замены и травмы

        void planSubs(int t) {
            double u = r.nextDouble();
            int k = u < 0.12 ? 3 : u < 0.42 ? 4 : 5;
            int half = r.chance(0.28) ? 1 : 0;
            if (half == 1 && r.chance(0.15)) half = 2;
            int rest = k - half;
            int windows = rest <= 1 ? 1 : rest <= 3 ? 2 : 3;
            int[] mins = {55 + r.nextInt(14), 68 + r.nextInt(10), 79 + r.nextInt(9)};
            if (windows == 1) mins = new int[]{62 + r.nextInt(20)};
            else if (windows == 2) mins = new int[]{58 + r.nextInt(14), 74 + r.nextInt(13)};
            if (half > 0) subPlan[t].add(new int[]{45, half});
            int left = rest;
            for (int i = 0; i < mins.length; i++) {
                int c = i == mins.length - 1 ? left : StrictMath.max(1, StrictMath.min(left - (mins.length - 1 - i), 1 + r.nextInt(2)));
                if (c <= 0) continue;
                subPlan[t].add(new int[]{mins[i], c});
                left -= c;
            }
        }

        void halftimeSubs() {
            for (int t = 0; t < 2; t++) {
                for (int[] p : new ArrayList<>(subPlan[t])) {
                    if (p[0] == 45 && period == 2) {
                        for (int i = 0; i < p[1]; i++) doSub(t, null);
                        subPlan[t].remove(p);
                    }
                }
                if (period == 3 && subsLeft[t] > 0 && r.chance(0.45)) doSub(t, null);
            }
        }

        void maybeSubs() {
            if (period == 1 || period == 5) return;
            int m = minute();
            for (int t = 0; t < 2; t++) {
                int due = 0;
                for (int[] p : new ArrayList<>(subPlan[t])) {
                    if (p[0] != 45 && m >= p[0]) {
                        due += p[1];
                        subPlan[t].remove(p);
                    }
                }
                if (due > 0 && windowsLeft[t] > 0) {
                    tick(200, 800);
                    int made = 0;
                    for (int i = 0; i < due; i++) if (doSub(t, null)) made++;
                    if (made > 0) {
                        windowsLeft[t]--;
                        stoppage += 25;
                        dead(15_000, 30_000);
                    }
                }
            }
            // травма в игре: ≈ 0,6 на матч
            if (r.chance(0.0022)) {
                int t = r.chance(0.5) ? 0 : 1;
                List<Slot> l = on[t];
                if (!l.isEmpty()) {
                    Slot hurt = l.get(r.nextInt(l.size()));
                    dead(50_000, 140_000);
                    stoppage += 60;
                    res.hurts.add(new Hurt(hurt.p, t, minute()));
                    if (subsLeft[t] > 0 && windowsLeft[t] > 0 && doSub(t, hurt)) {
                        windowsLeft[t]--;
                        stoppage += 25;
                        dead(15_000, 30_000);
                    }
                }
            }
        }

        /** Замена: уходит {@code out} (или выбранный), выходит лучший подходящий из запаса; лимит иностранцев на поле. */
        boolean doSub(int t, Slot out) {
            if (subsLeft[t] <= 0 || bench[t].isEmpty()) return false;
            List<Slot> l = on[t];
            if (out == null) {
                double[] w = new double[l.size()];
                for (int i = 0; i < w.length; i++) {
                    Slot sl = l.get(i);
                    w[i] = sl.pos.equals("GK") ? 0 : (sl.pos.equals("FW") ? 1.6 : sl.pos.equals("MF") ? 1.3 : 0.7)
                            * (line(sl).yellows > 0 ? 1.5 : 1) * (lines.get(sl.p).onMin > 0 ? 0.1 : 1);
                }
                double sum = 0;
                for (double v : w) sum += v;
                if (sum <= 0) return false;
                out = l.get(r.weighted(w));
            }
            int foreignOn = 0;
            for (Slot sl : l) if (sl.p.foreign()) foreignOn++;
            boolean canForeign = foreignOn - (out.p.foreign() ? 1 : 0) < teams[t].foreignLimit;
            Player in = null;
            double best = -1;
            for (Player p : bench[t]) {
                if (p.foreign() && !canForeign) continue;
                if (out.pos.equals("GK") != p.pos.equals("GK")) continue;
                double sc = p.rating + (p.pos.equals(out.pos) ? 6 : 0) + r.uniform(0, 8);
                if (sc > best) {
                    best = sc;
                    in = p;
                }
            }
            if (in == null) return false;
            bench[t].remove(in);
            subsLeft[t]--;
            subsMade[t]++;
            ev(SUB, t, out.p, O_NONE, Double.NaN, Double.NaN, Double.NaN, Double.NaN, in, -1);
            int m = minute();
            line(out).offMin = m;
            Line li = lines.get(in);
            li.onMin = m;
            li.pos = out.pos;
            l.set(l.indexOf(out), new Slot(in, out.pos, t));
            return true;
        }

        // ------------------------------------------------------------ итоги

        void finishLines() {
            int dur = res.extraTime ? 120 : 90;
            int[] against = {goals[1], goals[0]};
            for (Line l : res.lines) {
                if (l.onMin < 0) {
                    l.minutes = 0;
                    continue;
                }
                int off = l.offMin < 0 ? dur : l.offMin;
                l.minutes = off - l.onMin;
                if (l.minutes < 15) continue;
                double v = 6.0 + 1.0 * l.goals + 0.6 * l.assists + 0.12 * l.shotsOn + 0.006 * l.passOk - 0.012 * l.passBad
                        + 0.12 * l.tackles + 0.10 * l.inter + 0.05 * l.clear - 0.08 * l.fouls - 0.4 * l.yellows
                        - (l.red ? 1.6 : 0) - 1.0 * l.ownGoals - (l.penMissed ? 0.6 : 0);
                int my = goals[l.team], their = against[l.team];
                if (my > their) v += 0.35;
                else if (my < their) v -= 0.3;
                if (l.pos.equals("GK")) v += 0.25 * l.saves + (their == 0 && l.minutes >= 60 ? 0.9 : 0) - 0.35 * their;
                if (l.pos.equals("DF")) v += (their == 0 && l.minutes >= 60 ? 0.45 : 0) - 0.15 * their;
                v += 0.22 * r.gaussian();
                v = StrictMath.max(3.0, StrictMath.min(10.0, v));
                l.rating = StrictMath.round(v * 10) / 10.0;
            }
        }
    }

    /** Игрок на поле: позиция в матче и команда. */
    static final class Slot {
        final Player p;
        final String pos;
        final int team;

        Slot(Player p, String pos, int team) {
            this.p = p;
            this.pos = pos;
            this.team = team;
        }
    }
}
