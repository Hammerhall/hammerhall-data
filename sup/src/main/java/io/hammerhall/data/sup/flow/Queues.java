package io.hammerhall.data.sup.flow;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.people.People;
import io.hammerhall.data.sup.world.Recs;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Событийная модель очереди — на всех обращениях мира: звонок проходит меню, встаёт в очередь живой группы и ждёт
 * свободного оператора на смене (не на перерыве); ждать дольше терпения — бросает трубку (часть просит обратный
 * звонок). Чат сначала у бота (решает 15 → 35 % за окно, новый бот 01.03.2027 — S-кривая), затем у оператора — по
 * 2–3 диалога сразу. Почта, форма, приложение и мессенджер — заявка, первый ответ — когда оператор группы взял её из
 * очереди (срочные — вперёд). Нарушения SLA и брошенные — следствие нехватки штата во всплеск, а не жребий.
 */
public final class Queues {
    public static final byte TICKET = 0, BOT = 1, ABANDONED = 2, ATTACHED = 3, CALLBACK = 4, PROBLEM = 5;
    public static final long NEW_BOT = Period.epochOf(LocalDate.of(2027, 3, 1).atStartOfDay(), Period.MOSCOW);

    public final int n;
    public final byte[] outcome;
    /** Моменты (эпоха, секунды — до 2038 в int): заведено, первый ответ, принят, передан, конец чата, перезвон, в очереди. */
    public final int[] created, reply1, answered, handed, chatEnd, callbackAt, queuedAt;
    public final int[] agent1, queue1, queue2, wait, talk, hold, wrap, concurrent;
    public final short[] transfers, botTurns;
    public final byte[] callback;
    /** Сегменты работы операторов: оператор, начало, конец, состояние, очередь. */
    public final Segs segs = new Segs();

    /** Сегменты состояний операторов (столбцами). */
    public static final class Segs {
        public int n;
        public int[] agent = new int[1024];
        public int[] from = new int[1024], to = new int[1024];
        public byte[] state = new byte[1024];
        public short[] queue = new short[1024];

        void add(int a, long f, long t, int s, int q) {
            if (t <= f) return;
            if (n == agent.length) {
                int c = n * 2;
                agent = Arrays.copyOf(agent, c);
                from = Arrays.copyOf(from, c);
                to = Arrays.copyOf(to, c);
                state = Arrays.copyOf(state, c);
                queue = Arrays.copyOf(queue, c);
            }
            agent[n] = a;
            from[n] = (int) f;
            to[n] = (int) t;
            state[n] = (byte) s;
            queue[n] = (short) q;
            n++;
        }
    }

    /** Смены группы по началу и занятость их операторов. */
    static final class Pool {
        final int[] shift;
        final long[] start, end, brk;
        final int[] agent;
        final long[][] free;
        int lo;

        Pool(Staff s, List<Integer> idx, int slots) {
            int m = idx.size();
            shift = new int[m];
            start = new long[m];
            end = new long[m];
            brk = new long[m];
            agent = new int[m];
            free = new long[m][slots];
            for (int k = 0; k < m; k++) {
                Staff.Shift sh = s.shifts.get(idx.get(k));
                shift[k] = idx.get(k);
                start[k] = sh.actualStart();
                end[k] = sh.actualEnd();
                brk[k] = sh.actualStart() + (sh.actualEnd() - sh.actualStart()) / 2 - sh.breakMin() * 30L;
                agent[k] = sh.agent();
                Arrays.fill(free[k], sh.actualStart());
            }
        }
    }

    public Queues(People pe, Catalog cat, Staff staff, long seed, long now) {
        Plan p = pe.plan;
        n = p.n;
        outcome = new byte[n];
        created = new int[n];
        reply1 = new int[n];
        answered = new int[n];
        handed = new int[n];
        chatEnd = new int[n];
        callbackAt = new int[n];
        queuedAt = new int[n];
        agent1 = new int[n];
        queue1 = new int[n];
        queue2 = new int[n];
        wait = new int[n];
        talk = new int[n];
        hold = new int[n];
        wrap = new int[n];
        concurrent = new int[n];
        transfers = new short[n];
        botTurns = new short[n];
        callback = new byte[n];
        RandomStreams rs = new RandomStreams(seed);
        RandomStreams.Stream st = rs.stream("sup.queues");
        Recs r = pe.world.recs;
        // маршрут: очередь 1-й линии по каналу (у игры — язык), 2-я линия — по теме
        List<List<Integer>> byTeam = new ArrayList<>();
        for (int t = 0; t < staff.teams.size(); t++) byTeam.add(new ArrayList<>());
        for (int i = 0; i < n; i++) {
            Catalog.Category c = cat.categories.get(p.cat[i] - 1);
            String lang = p.rec[i] >= 0 && r.en[p.rec[i]] == 1 ? "en" : "ru";
            Catalog.Queue q = cat.l1(p.brand[i], Plan.CHANNELS[p.channel[i]], lang);
            if (c.route().equals("l3")) q = cat.queue("hvergelmir_l3_problems");
            else if (c.sla().equals("fraud") && p.channel[i] == 0) q = cat.queue("draupnir_l2_fraud");
            else if (c.code().startsWith("p2p.") && p.channel[i] == 1 && p.brand[i] == 2) q = cat.queue("grotti_l2_p2p");
            queue1[i] = q.id();
            queue2[i] = c.route().equals("l1") || c.queue() == q.id() ? -1 : c.queue();
            agent1[i] = 0;
            if (p.attach[i] >= 0) {
                outcome[i] = ATTACHED;
                created[i] = (int) (p.at[i]);
                continue;
            }
            byTeam.get(staff.teamOfQueue[q.id()]).add(i);
        }
        // смены групп
        List<List<Integer>> shiftsByTeam = new ArrayList<>();
        for (int t = 0; t < staff.teams.size(); t++) shiftsByTeam.add(new ArrayList<>());
        for (int k = 0; k < staff.shifts.size(); k++) {
            Staff.Shift sh = staff.shifts.get(k);
            Staff.Agent a = staff.agents.get(sh.agent() - 1);
            if (a.team() < 0 || !sh.status().equals("worked")) continue;
            shiftsByTeam.get(a.team()).add(k);
        }
        for (Staff.Team t : staff.teams) {
            List<Integer> shs = shiftsByTeam.get(t.id());
            shs.sort((x, y) -> Long.compare(staff.shifts.get(x).actualStart(), staff.shifts.get(y).actualStart()));
            simulateTeam(p, cat, staff, t, byTeam.get(t.id()), shs, st, now);
        }
    }

    /** Боту — доля решённых: 15 % → 35 % за окно, перелом — новый бот 01.03.2027. */
    static double botShare(long t) {
        double x = (t - NEW_BOT) / (86_400.0 * 45);
        return 0.15 + 0.20 / (1 + Math.exp(-x));
    }

    private void simulateTeam(Plan p, Catalog cat, Staff staff, Staff.Team team, List<Integer> items, List<Integer> shs,
                              RandomStreams.Stream st, long now) {
        // живые: звонки и чаты — по моменту входа в очередь; прочее — заявки по моменту с поправкой на приоритет
        int m = items.size();
        long[] key = new long[m];
        for (int k = 0; k < m; k++) {
            int i = items.get(k);
            Rng g = st.at(i, 1);
            int ch = p.channel[i];
            long q;
            if (ch == 0) {
                q = p.at[i] + 20 + g.nextInt(70);
            } else if (ch == 1) {
                int turns = 2 + g.nextInt(4);
                botTurns[i] = (short) turns;
                q = p.at[i] + turns * (15 + g.nextInt(30));
                Catalog.Category c = cat.categories.get(p.cat[i] - 1);
                double bs = botShare(p.at[i]) * (c.priority() <= Catalog.HIGH ? 0.3 : 1.2) * (p.ev[i] >= 0 ? 0.6 : 1.0);
                if (p.person[i] >= 0 && g.nextDouble() < bs && (p.flags[i] & Plan.F_INJECTION) == 0) {
                    outcome[i] = BOT;
                    created[i] = (int) (p.at[i]);
                    chatEnd[i] = (int) (q + 30 + g.nextInt(120));
                    queuedAt[i] = 0;
                    key[k] = Long.MAX_VALUE;
                    continue;
                }
                handed[i] = (int) (q);
            } else {
                q = p.at[i];
            }
            queuedAt[i] = (int) (q);
            created[i] = (int) (p.at[i]);
            int prio = p.prio[i];
            key[k] = ch <= 1 ? q : q - (prio == 0 ? 7200 : prio == 1 ? 3600 : 0);
        }
        Integer[] ord = new Integer[m];
        for (int k = 0; k < m; k++) ord[k] = k;
        Arrays.sort(ord, (x, y) -> key[x] != key[y] ? Long.compare(key[x], key[y]) : Integer.compare(items.get(x), items.get(y)));
        int slots = team.live() ? 3 : 1;
        Pool pool = new Pool(staff, shs, slots);
        int sn = pool.start.length;
        for (int o = 0; o < m; o++) {
            int k = ord[o];
            if (key[k] == Long.MAX_VALUE) continue;
            int i = items.get(k);
            int ch = p.channel[i];
            long q = queuedAt[i];
            Rng g = st.at(i, 2);
            double patience = ch == 0 ? g.exponential(150) + 15 : ch == 1 ? g.exponential(300) + 30 : Double.MAX_VALUE;
            long dur;
            if (ch == 0) {
                talk[i] = (int) Math.min(3600, g.logNormal(330, 0.55));
                hold[i] = g.chance(0.3) ? 30 + g.nextInt(120) : 0;
                wrap[i] = (int) Math.min(900, g.logNormal(80, 0.4));
                dur = talk[i] + hold[i] + wrap[i];
            } else if (ch == 1) {
                dur = (long) Math.min(5400, g.logNormal(640, 0.5));
            } else {
                dur = (long) Math.min(3600, g.logNormal(420, 0.6));
            }
            // свободный оператор с самым ранним освобождением среди смен, идущих к моменту
            while (pool.lo < sn && pool.end[pool.lo] <= q - 7200) pool.lo++;
            long best = Long.MAX_VALUE;
            int bk = -1, bs = -1;
            for (int s = pool.lo; s < sn; s++) {
                if (pool.start[s] > q + (ch <= 1 ? (long) Math.min(patience, 7200) : 3 * 86_400L)) break;
                if (pool.end[s] - 300 <= q) continue;
                for (int z = 0; z < slots && (z == 0 || ch == 1); z++) {
                    long av = Math.max(Math.max(pool.free[s][z], q), pool.start[s]);
                    if (av < pool.brk[s] + 3600 && av + Math.min(dur, 900) > pool.brk[s]) av = pool.brk[s] + 3600;
                    if (av + 60 > pool.end[s]) continue;
                    if (av < best || (av == best && pool.agent[s] < pool.agent[bk])) {
                        best = av;
                        bk = s;
                        bs = z;
                    }
                }
            }
            long w = best == Long.MAX_VALUE ? Long.MAX_VALUE : best - q;
            if (bk < 0 || w > patience || best >= now) {
                if (ch <= 1 && (bk < 0 || w > patience)) {
                    outcome[i] = ABANDONED;
                    wait[i] = (int) Math.min(patience, 7200);
                    if (ch == 0 && g.chance(0.25)) {
                        callback[i] = (byte) (g.chance(0.03) ? 2 : 1);
                        if (callback[i] == 1) {
                            callbackAt[i] = (int) (q + wait[i] + 1800 + g.nextInt(4 * 3600));
                            if (callbackAt[i] >= now) {
                                callback[i] = 2;
                                callbackAt[i] = 0;
                            } else {
                                outcome[i] = CALLBACK;
                            }
                        }
                    }
                    if (ch == 1) chatEnd[i] = (int) (q + wait[i]);
                } else {
                    outcome[i] = TICKET;
                }
                continue;
            }
            outcome[i] = TICKET;
            int a = pool.agent[bk];
            // новичок первый месяц — медленнее (× 1,4)
            if (best - Period.epochOf(staff.agents.get(a - 1).hired().atStartOfDay(), Period.MOSCOW) < 30 * 86_400L) {
                talk[i] = (int) (talk[i] * 1.4);
                wrap[i] = (int) (wrap[i] * 1.4);
                dur = (long) (dur * 1.4);
            }
            agent1[i] = a;
            wait[i] = (int) w;
            if (ch == 0) {
                answered[i] = (int) (best);
                reply1[i] = (int) (best);
                long e = best + talk[i];
                segs.add(a, best, best + talk[i] - hold[i] / 2, 1, queue1[i]);
                if (hold[i] > 0) segs.add(a, best + talk[i] - hold[i] / 2, best + talk[i] + hold[i] / 2, 2, queue1[i]);
                segs.add(a, best + talk[i] + hold[i] / 2, e + hold[i] / 2 + wrap[i], 3, queue1[i]);
                pool.free[bk][0] = e + hold[i] / 2 + wrap[i];
                transfers[i] = (short) (g.chance(0.05) ? 1 : 0);
            } else if (ch == 1) {
                answered[i] = (int) (best);
                reply1[i] = (int) (best);
                int busy = 1;
                for (int z = 0; z < slots; z++) if (z != bs && pool.free[bk][z] > best) busy++;
                concurrent[i] = busy;
                chatEnd[i] = (int) (best + dur);
                pool.free[bk][bs] = best + dur;
                segs.add(a, best, best + dur, 4, queue1[i]);
            } else {
                reply1[i] = (int) (best + 60 + g.nextInt(240));
                segs.add(a, best, best + dur, 5, queue1[i]);
                pool.free[bk][0] = best + dur;
            }
        }
    }
}
