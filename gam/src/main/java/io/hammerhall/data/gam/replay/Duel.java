package io.hammerhall.data.gam.replay;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Поединок с записью: сервер — 50 тиков в секунду (20 мс), арена 4 000 × 4 000 см, старт — (1000, 2000) и (3000, 2000),
 * здоровье 100. Правила — одни для генератора, самопроверки и {@code pg-check.sql}:
 * <ol>
 *   <li>клиент шлёт команду каждые 2 тика (место 2 — со сдвигом на тик): движение по x и y (−1, 0, 1) и, может быть,
 *       выстрел — промах прицела (aim_x, aim_y, см) от соперника, каким тот был на тике клиента;</li>
 *   <li>почтовый ящик: команда применяется на первом тике {@code T} не раньше доставки ({@code T·20 ≥ delivered_ms});
 *       если {@code (T − client_tick)·20 > 200} — истекает; повтор уже доставленной (то же место и номер) — duplicate;
 *       нет тика после доставки — не применена (истекла); порядок в тике — доставка, место, номер;</li>
 *   <li>команды тика — до шага мира: движение задаёт направление; выстрел живого в живого: попал, если
 *       {@code aim_x² + aim_y² ≤ 50²} (в голову — ≤ 15²): урон 25 (в голову — 50), здоровье не ниже 0; убитый не стреляет и
 *       не ходит; «попал бы без отката» — точка прицела (позиция соперника на тике клиента + промах) не дальше 50 см от
 *       позиции соперника после тика {@code T − 1};</li>
 *   <li>шаг мира: живой сдвигается на 10 см по каждой оси направления;</li>
 *   <li>раунд кончается на тике, где кто-то убит, или через 4 500 тиков (90 с): победа — у живого, по времени — у кого
 *       больше здоровья, поровну — ничья раунда; пауза 150 тиков без записи, затем позиции и здоровье — стартовые;
 *       матч — до двух побед в раундах, не больше трёх раундов;</li>
 *   <li>снимок мира — каждый чётный тик обоим; получен — {@code tick·20} + задержка (или потерян).</li>
 * </ol>
 * Контрольная сумма состояния после тика — FNV-1a 64 по 28 байтам: tick, x1, y1, hp1, x2, y2, hp2 — каждое int32
 * little-endian; знаковое 64-битное.
 */
public final class Duel {
    public static final int TICK_MS = 20, SPEED = 10, ARENA = 4000, HIT = 50, HEAD = 15, DMG = 25, DMG_HEAD = 50,
            ROUND_TICKS = 4500, PAUSE = 150, EXPIRE_MS = 200;
    static final int[][] SPAWN = {{1000, 2000}, {3000, 2000}};

    private Duel() {
    }

    /** Итог: раунды, длительность (с), по местам — убийства, урон, выстрелы, попадания, в голову. */
    public record Result(int rounds1, int rounds2, long durationSec, int[] kills, int[] damage, int[] shots, int[] hits,
                         int[] heads) {
    }

    /** Строки записи (для модуля {@code replay}); {@code null} — только итог. */
    public interface Rows {
        void tick(int tick, int round, int x1, int y1, int hp1, int x2, int y2, int hp2, long hash) throws IOException;

        void input(int arrival, int seat, int seq, int clientTick, int deliveredMs, Integer appliedTick, String outcome,
                   int mx, int my, Integer ax, Integer ay) throws IOException;

        void snapshot(int tick, int seat, Integer receivedMs) throws IOException;

        void shot(int seat, int seq, int clientTick, int serverTick, int rollbackMs, boolean hit, boolean hitNoRollback)
                throws IOException;
    }

    /** FNV-1a 64 по int32 little-endian. */
    public static long hash(int... v) {
        long h = 0xcbf29ce484222325L;
        for (int x : v) {
            for (int b = 0; b < 4; b++) {
                h ^= (x >>> (8 * b)) & 0xff;
                h *= 0x100000001b3L;
            }
        }
        return h;
    }

    public static Result simulate(RandomStreams rs, long matchId, double skill1, double skill2, int ping1, int ping2) {
        try {
            return run(rs, matchId, skill1, skill2, ping1, ping2, null);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Команда клиента. */
    static final class Cmd {
        int seat, seq, clientTick, delivered, mx, my, copy;
        Integer ax, ay;
        Integer applied;
        String outcome;
    }

    public static Result run(RandomStreams rs, long matchId, double skill1, double skill2, int ping1, int ping2, Rows out)
            throws IOException {
        Rng r = rs.stream("replay.duel").at(matchId);
        double[] sd = {aimSd(skill1), aimSd(skill2)};
        int[] oneWay = {Math.max(5, ping1 / 2), Math.max(5, ping2 / 2)};
        int[] wins = new int[2], kills = new int[2], damage = new int[2], shots = new int[2], hits = new int[2], heads = new int[2];
        List<Cmd> all = new ArrayList<>();
        List<int[]> shotRows = new ArrayList<>();
        int tick = 0, round = 0, lastT = 0;
        int[] seq = new int[2];
        // история состояний текущего раунда: tick → x1, y1, hp1, x2, y2, hp2
        while (round < 3 && wins[0] < 2 && wins[1] < 2) {
            round++;
            int first = tick + 1;
            int[][] pos = {SPAWN[0].clone(), SPAWN[1].clone()};
            int[] hp = {100, 100};
            int[] dir = new int[4];
            List<int[]> hist = new ArrayList<>();
            // команды раунда — генерируются по ходу (клиент видит своё состояние), доставка — с задержкой
            List<Cmd> pending = new ArrayList<>();
            int[] cooldown = {0, 0};
            int[] wantX = new int[2], wantY = new int[2];
            int last = first;
            for (int T = first; T < first + ROUND_TICKS; T++) {
                // клиенты шлют на своём тике (до шага сервера на этом тике — доставка позже)
                for (int s = 0; s < 2; s++) {
                    if ((T - first) % 2 != s || hp[s] <= 0) continue;
                    Cmd c = new Cmd();
                    c.seat = s + 1;
                    c.seq = ++seq[s];
                    c.clientTick = T;
                    int jitter = r.nextInt(16) + (r.chance(0.02) ? 100 + r.nextInt(160) : 0);
                    c.delivered = T * TICK_MS + oneWay[s] + jitter;
                    // движение: держаться в арене, менять направление раз в полсекунды-секунду
                    if (r.chance(0.04) || (wantX[s] == 0 && wantY[s] == 0)) {
                        wantX[s] = r.nextInt(3) - 1;
                        wantY[s] = r.nextInt(3) - 1;
                    }
                    int[] me = pos[s];
                    if (me[0] < 600) wantX[s] = 1;
                    if (me[0] > 3400) wantX[s] = -1;
                    if (me[1] < 600) wantY[s] = 1;
                    if (me[1] > 3400) wantY[s] = -1;
                    c.mx = wantX[s];
                    c.my = wantY[s];
                    cooldown[s]--;
                    if (cooldown[s] <= 0 && r.chance(0.5)) {
                        c.ax = (int) Math.round(r.gaussian() * sd[s]);
                        c.ay = (int) Math.round(r.gaussian() * sd[s]);
                        c.ax = Math.max(-2000, Math.min(2000, c.ax));
                        c.ay = Math.max(-2000, Math.min(2000, c.ay));
                        cooldown[s] = 12 + r.nextInt(14);
                    }
                    pending.add(c);
                    all.add(c);
                    if (r.chance(0.015)) {
                        Cmd d = copy(c);
                        d.delivered = c.delivered + 30 + r.nextInt(51);
                        d.copy = 1;
                        pending.add(d);
                        all.add(d);
                    }
                }
                // почтовый ящик: всё доставленное к T·20 — по доставке, месту, номеру
                List<Cmd> now = new ArrayList<>();
                for (Cmd c : pending) if (c.delivered <= T * TICK_MS) now.add(c);
                pending.removeAll(now);
                now.sort(Duel::order);
                for (Cmd c : now) {
                    if (c.copy == 1) {
                        c.outcome = "duplicate";
                        continue;
                    }
                    if ((T - c.clientTick) * TICK_MS > EXPIRE_MS) {
                        c.outcome = "expired";
                        continue;
                    }
                    c.applied = T;
                    c.outcome = "applied";
                    int s = c.seat - 1, o = 1 - s;
                    if (hp[s] <= 0) continue;
                    dir[2 * s] = c.mx;
                    dir[2 * s + 1] = c.my;
                    if (c.ax != null && hp[o] > 0) {
                        int ax = c.ax, ay = c.ay;
                        boolean hit = ax * ax + ay * ay <= HIT * HIT;
                        boolean head = ax * ax + ay * ay <= HEAD * HEAD;
                        int[] seen = hist.get(c.clientTick - first), prev = hist.get(T - 1 - first);
                        int px = seen[3 * o] + ax, py = seen[3 * o + 1] + ay;
                        int dx = px - prev[3 * o], dy = py - prev[3 * o + 1];
                        boolean hitNo = (long) dx * dx + (long) dy * dy <= (long) HIT * HIT;
                        shots[s]++;
                        if (hit) {
                            hits[s]++;
                            int dmg = head ? DMG_HEAD : DMG;
                            if (head) heads[s]++;
                            damage[s] += Math.min(dmg, hp[o]);
                            hp[o] = Math.max(0, hp[o] - dmg);
                        }
                        shotRows.add(new int[]{c.seat, c.seq, c.clientTick, T, (T - c.clientTick) * TICK_MS, hit ? 1 : 0, hitNo ? 1 : 0});
                    }
                }
                // шаг мира
                for (int s = 0; s < 2; s++) {
                    if (hp[s] <= 0) continue;
                    pos[s][0] += SPEED * dir[2 * s];
                    pos[s][1] += SPEED * dir[2 * s + 1];
                }
                int[] st = {pos[0][0], pos[0][1], hp[0], pos[1][0], pos[1][1], hp[1]};
                hist.add(st);
                if (out != null) out.tick(T, round, st[0], st[1], st[2], st[3], st[4], st[5], hash(T, st[0], st[1], st[2], st[3], st[4], st[5]));
                // снимки — на чётных тиках
                if (T % 2 == 0) {
                    for (int s = 0; s < 2; s++) {
                        Integer rec = r.chance(0.02) ? null : T * TICK_MS + oneWay[s] + r.nextInt(21);
                        if (out != null) out.snapshot(T, s + 1, rec);
                    }
                }
                last = T;
                if (hp[0] <= 0 || hp[1] <= 0) break;
            }
            if (hp[0] > 0 && hp[1] <= 0) {
                wins[0]++;
                kills[0]++;
            } else if (hp[1] > 0 && hp[0] <= 0) {
                wins[1]++;
                kills[1]++;
            } else if (hp[0] > hp[1]) {
                wins[0]++;
            } else if (hp[1] > hp[0]) {
                wins[1]++;
            }
            tick = last + PAUSE;
            lastT = last;
        }
        // в пути на конец раунда: первый тик не раньше доставки — в следующем раунде (старше 200 мс) или его нет — истекла
        for (Cmd c : all) if (c.outcome == null) c.outcome = c.copy == 1 ? "duplicate" : "expired";
        if (out != null) {
            List<Cmd> arrival = new ArrayList<>(all);
            arrival.sort(Duel::order);
            for (int k = 0; k < arrival.size(); k++) {
                Cmd c = arrival.get(k);
                out.input(k + 1, c.seat, c.seq, c.clientTick, c.delivered, c.applied, c.outcome, c.mx, c.my, c.ax, c.ay);
            }
            shotRows.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
            for (int[] s : shotRows) out.shot(s[0], s[1], s[2], s[3], s[4], s[5] == 1, s[6] == 1);
        }
        long duration = (long) Math.ceil(lastT * TICK_MS / 1000.0);
        return new Result(wins[0], wins[1], duration, kills, damage, shots, hits, heads);
    }

    static int order(Cmd a, Cmd b) {
        if (a.delivered != b.delivered) return Integer.compare(a.delivered, b.delivered);
        if (a.seat != b.seat) return Integer.compare(a.seat, b.seat);
        if (a.seq != b.seq) return Integer.compare(a.seq, b.seq);
        return Integer.compare(a.copy, b.copy);
    }

    private static Cmd copy(Cmd c) {
        Cmd d = new Cmd();
        d.seat = c.seat;
        d.seq = c.seq;
        d.clientTick = c.clientTick;
        d.mx = c.mx;
        d.my = c.my;
        d.ax = c.ax;
        d.ay = c.ay;
        return d;
    }

    /** Разброс прицела (см по оси): сильнее игрок — точнее. */
    static double aimSd(double skill) {
        return Math.max(8, Math.min(300, 200 * Math.exp(-(skill - 1450) / 350)));
    }
}
