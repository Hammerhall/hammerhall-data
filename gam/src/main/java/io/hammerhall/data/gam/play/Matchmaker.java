package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Подбор — по региону и режиму. Заявка ждёт, пока найдётся состав в окне рейтинга и пинга; окно расширяется с
 * ожиданием: шаг 0 (до 15 с) — рейтинг ±100, пинг ≤ 60 мс; шаг 1 (до 30 с) — ±200, ≤ 100; шаг 2 (до 60 с) — ±350,
 * ≤ 150; шаг 3 — любые. Якорь матча — самая старая заявка (момент, затем номер); каждая заявка матча на момент подбора
 * в своём окне: пинг ≤ P(шаг), |рейтинг − рейтинг якоря| ≤ R(шаг). Команды 5 × 5 — группы целиком, жадно по очереди;
 * у одиночек — «змейкой» по рейтингу. Боты (только casual): якорь ждёт 4 минуты, или якорь — новичок (лидер сыграл
 * меньше 10 матчей) и ждёт минуту. Заявка снимается: терпение игрока (отмена) или 10 минут (timeout).
 */
final class Matchmaker {
    static final int[] R = {100, 200, 350, Integer.MAX_VALUE};
    static final int[] P = {60, 100, 150, Integer.MAX_VALUE};
    static final long TIMEOUT = 600, BOTS_AFTER = 240, BOTS_NEWBIE = 60;

    static int step(long wait) {
        return wait < 15 ? 0 : wait < 30 ? 1 : wait < 60 ? 2 : 3;
    }

    /** Заявка подбора. */
    static final class Ticket {
        long id;
        int leader;
        int[] members;
        long party;
        int mode, region, ping;
        double rating;
        long queued, giveUp;
        boolean newbie, timeout;
        /** Пинг каждого члена (для участий). */
        int[] pings;
    }

    private final Engine e;
    private final List<List<List<Ticket>>> pools = new ArrayList<>();
    private final Map<Long, Ticket> active = new HashMap<>();
    long ticketSeq = 1;

    Matchmaker(Engine e) {
        this.e = e;
        for (int r = 0; r < World.REGIONS; r++) {
            List<List<Ticket>> l = new ArrayList<>();
            for (int m = 0; m < 4; m++) l.add(new ArrayList<>());
            pools.add(l);
        }
    }

    int step(Ticket x, long t) {
        return step(t - x.queued);
    }

    boolean eligible(Ticket c, Ticket anchor, long t) {
        int s = step(c, t);
        return c.ping <= P[s] && (s == 3 || Math.abs(c.rating - anchor.rating) <= R[s] + 1e-9);
    }

    void enqueue(long t, int leader, Engine.Party pt, int mode, Rng r) throws IOException {
        Ticket x = new Ticket();
        x.id = ticketSeq++;
        x.leader = leader;
        List<Integer> mem = pt == null ? List.of(leader) : pt.active();
        x.members = mem.stream().mapToInt(Integer::intValue).toArray();
        x.party = pt == null ? 0 : pt.id;
        x.mode = mode;
        x.region = e.sessRegion[leader];
        x.pings = new int[x.members.length];
        double sum = 0;
        for (int k = 0; k < x.members.length; k++) {
            int m = x.members[k];
            x.pings[k] = ping(m, x.region, t);
            x.ping = Math.max(x.ping, x.pings[k]);
            sum += e.mt.mmr(m, mode);
        }
        x.rating = Glicko.round2(sum / x.members.length);
        x.queued = t;
        x.newbie = e.mt.newbie(leader);
        double patience = 360 * StrictMath.exp(0.6 * r.gaussian());
        if (e.sessKind[leader] == Engine.L_FARM || e.sessKind[leader] == Engine.L_NIGHT) patience = 900;
        x.timeout = patience >= TIMEOUT;
        x.giveUp = t + Math.min(TIMEOUT, Math.max(20, Math.round(patience)));
        for (int m : x.members) {
            e.state[m] = Engine.QUEUED;
            e.ticket[m] = x.id;
        }
        active.put(x.id, x);
        pools.get(x.region).get(mode).add(x);
        for (long d : new long[]{15, 30, 60}) if (t + d < x.giveUp) e.q.push(t + d, Engine.TICKET, 1, x.id);
        if (mode == Engine.CASUAL) {
            if (x.newbie && t + BOTS_NEWBIE < x.giveUp) e.q.push(t + BOTS_NEWBIE, Engine.TICKET, 1, x.id);
            if (t + BOTS_AFTER < x.giveUp) e.q.push(t + BOTS_AFTER, Engine.TICKET, 1, x.id);
        }
        e.q.push(x.giveUp, Engine.TICKET, 1, x.id);
        attempt(t, x);
    }

    /** Пинг игрока до региона: по городу входа. */
    int ping(int i, int region, long t) {
        return e.w.rtt(e.sessCity[i], region);
    }

    void check(long t, long id) throws IOException {
        Ticket x = active.get(id);
        if (x == null) return;
        if (t >= x.giveUp) {
            resolve(t, x, x.timeout ? "timeout" : "cancelled", 0, true);
            return;
        }
        attempt(t, x);
    }

    /** Попытки подбора, в которые может войти {@code x}: якоря — не моложе {@code x}, по очереди. */
    private void attempt(long t, Ticket x) throws IOException {
        List<Ticket> pool = pools.get(x.region).get(x.mode);
        if (!e.mt.canStart(t, x.region, x.mode)) return;
        boolean progress = true;
        while (progress && active.containsKey(x.id)) {
            progress = false;
            for (int ai = 0; ai < pool.size(); ai++) {
                Ticket a = pool.get(ai);
                if (a != x && (a.queued > x.queued || (a.queued == x.queued && a.id > x.id))) break;
                int sa = step(a, t);
                if (a.ping > P[sa]) continue;
                if (a != x && !eligible(x, a, t)) continue;
                List<Ticket> chosen = new ArrayList<>();
                List<Integer> teams = new ArrayList<>();
                int bots = build(pool, ai, a, t, chosen, teams);
                if (bots < 0) continue;
                if (!e.mt.form(t, a, chosen, teams, bots)) return;
                progress = true;
                break;
            }
        }
    }

    /**
     * Состав от якоря {@code pool[ai]}: заявки по очереди в окне якоря. Возвращает число ботов (0 — полный состав) или −1
     * — состава нет.
     */
    private int build(List<Ticket> pool, int ai, Ticket a, long t, List<Ticket> chosen, List<Integer> teams) {
        if (a.mode == Engine.DUEL) {
            for (int j = ai + 1; j < pool.size(); j++) {
                Ticket c = pool.get(j);
                if (eligible(c, a, t)) {
                    chosen.add(a);
                    chosen.add(c);
                    teams.add(1);
                    teams.add(2);
                    return 0;
                }
            }
            return -1;
        }
        int fa = 0, fb = 0;
        for (int j = ai; j < pool.size() && (fa < 5 || fb < 5); j++) {
            Ticket c = pool.get(j);
            if (j > ai && !eligible(c, a, t)) continue;
            int s = c.members.length;
            if (fa + s <= 5 && (fa <= fb || fb + s > 5)) {
                fa += s;
                chosen.add(c);
                teams.add(1);
            } else if (fb + s <= 5) {
                fb += s;
                chosen.add(c);
                teams.add(2);
            }
        }
        if (fa == 5 && fb == 5) return 0;
        long wait = t - a.queued;
        if (a.mode == Engine.CASUAL && (wait >= BOTS_AFTER || (a.newbie && wait >= BOTS_NEWBIE))) return 10 - fa - fb;
        chosen.clear();
        teams.clear();
        return -1;
    }

    /** Заявки найдены: строки заявок, игроки — в матче (или снова свободны, если матча нет). */
    void matched(long t, List<Ticket> chosen, long matchId, boolean write) throws IOException {
        for (Ticket x : chosen) {
            pools.get(x.region).get(x.mode).remove(x);
            active.remove(x.id);
            if (write) out(t, x, "matched", matchId);
            else e.out.tickets.skip(x.id);
            for (int m : x.members) e.ticket[m] = 0;
        }
    }

    private void out(long t, Ticket x, String outcome, long matchId) throws IOException {
        e.out.tickets.put(x.id, new Object[]{x.id, x.leader + 1, x.party == 0 ? null : x.party, Engine.MODES[x.mode],
                BigDecimal.valueOf(x.rating).setScale(2, java.math.RoundingMode.HALF_UP), x.queued, t, outcome,
                (short) step(t - x.queued), x.region + 1, (short) x.ping, matchId == 0 ? null : matchId});
        e.checks.ticket(x, t, outcome, matchId);
    }

    /** Снять заявку: отменена, истекла или сбой запуска (matched без матча). */
    void resolve(long t, Ticket x, String outcome, long matchId, boolean requeue) throws IOException {
        pools.get(x.region).get(x.mode).remove(x);
        active.remove(x.id);
        out(t, x, outcome, matchId);
        for (int m : x.members) {
            e.ticket[m] = 0;
            if (e.state[m] == Engine.QUEUED) e.state[m] = Engine.IDLE;
        }
        if (requeue && e.state[x.leader] == Engine.IDLE) {
            e.q.push(t + 5 + e.sQueue.at(x.leader + 1, t, 3).nextInt(40), Engine.QUEUE, 1, x.leader);
        }
    }

    /** Игрок уходит из очереди: заявка снята; лидер (если ушёл не он) решает дальше. */
    void cancelPlayer(long t, int i, String outcome) throws IOException {
        Ticket x = active.get(e.ticket[i]);
        if (x != null) resolve(t, x, outcome, 0, x.leader != i);
    }

    void cancelRegion(long t, int region) throws IOException {
        for (int m = 0; m < 4; m++) {
            for (Ticket x : new ArrayList<>(pools.get(region).get(m))) resolve(t, x, "cancelled", 0, true);
        }
    }

    void cancelAll(long t) throws IOException {
        for (int r = 0; r < World.REGIONS; r++) cancelRegion(t, r);
    }

    /** Заявки, не решённые на срез, не пишутся. */
    void finish() throws IOException {
        List<Long> ids = new ArrayList<>(active.keySet());
        java.util.Collections.sort(ids);
        for (long id : ids) e.out.tickets.skip(id);
        active.clear();
    }
}
