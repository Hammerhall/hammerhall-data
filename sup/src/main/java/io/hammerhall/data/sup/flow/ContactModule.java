package io.hammerhall.data.sup.flow;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.center.CenterModule;
import io.hammerhall.data.sup.center.Kb;
import io.hammerhall.data.sup.people.People;
import io.hammerhall.data.sup.world.Persons;
import io.hammerhall.data.sup.world.Recs;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Модуль {@code contact}: каналы — звонки (меню, ожидание, ответ, брошенные, обратный звонок), чаты и шаги бота,
 * поиск и просмотры центра помощи; событийная модель очереди ({@link Queues}) на всех обращениях мира — состояния
 * операторов и интервалы очередей одни во всех профилях (у {@code small} состояния — 14 суток до «сейчас» и неделя
 * 11.11.2026).
 */
public final class ContactModule implements Module {
    public static final Key<Queues> QUEUES = Key.of("sup.queues");
    public static final Key<Tickets> TICKETS = Key.of("sup.tickets");

    @Override
    public String name() {
        return "contact";
    }

    @Override
    public List<String> requires() {
        return List.of("wfm", "mdm");
    }

    @Override
    public List<String> tables() {
        return List.of("calls", "chats", "bot_turns", "kb_searches", "kb_views", "agent_states", "queue_intervals");
    }

    static Long requester(People pe, int i) {
        Plan p = pe.plan;
        if (p.support[i] >= 0) return pe.profiles.get(p.support[i]).id();
        if (p.rec[i] >= 0) return pe.world.recs.id(p.rec[i]);
        return null;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        People pe = ctx.get(People.KEY);
        CenterModule.Center center = ctx.get(CenterModule.KEY);
        Catalog cat = center.catalog();
        Staff staff = ctx.get(WfmModule.KEY);
        long seed = ctx.config().seed(), now = ctx.period().nowEpoch();
        double scale = ctx.profile().scale();
        Queues q = new Queues(pe, cat, staff, seed, now);
        Tickets tk = new Tickets(pe.plan, q, seed, now);
        ctx.put(QUEUES, q);
        ctx.put(TICKETS, tk);
        io.hammerhall.data.sup.Mem.log(ctx, "очередь");
        Plan p = pe.plan;
        Persons ps = pe.persons;
        RandomStreams rs = new RandomStreams(seed);
        long[] stat = new long[8];
        for (int i = 0; i < p.n; i++) stat[q.outcome[i]]++;
        ctx.log("очередь: заявок " + tk.n + ", чатов у бота " + stat[Queues.BOT] + ", брошено " + stat[Queues.ABANDONED]
                + ", обратных звонков " + stat[Queues.CALLBACK] + ", приложено к заявке " + stat[Queues.ATTACHED]);

        // ---- звонки: номер — по началу (всего мира)
        TableSink calls = ctx.streamSink("calls");
        long cid = 0;
        RandomStreams.Stream ivr = rs.stream("sup.contact.ivr");
        for (int i = 0; i < p.n; i++) {
            if (p.channel[i] != 0 || q.outcome[i] == Queues.ATTACHED) continue;
            cid++;
            if (p.person[i] < 0 || !ps.selected(p.person[i], scale)) continue;
            Catalog.Category c = cat.categories.get(p.cat[i] - 1);
            Rng g = ivr.at(i);
            String path = (g.chance(0.5) ? "язык>" : "") + cat.categories.get(c.parent() - 1).nameRu() + (g.chance(0.4) ? ">" + c.nameRu() : "")
                    + (g.chance(0.2) ? ">оператор" : "");
            boolean ab = q.outcome[i] == Queues.ABANDONED || q.outcome[i] == Queues.CALLBACK;
            if (q.callback[i] == 2) ctx.planted().add("lost_callback", cid);
            long tid = tk.id[i];
            calls.add(cid, (short) q.queue1[i], requester(pe, i), tid == 0 ? null : tid, p.at[i], path, (long) q.queuedAt[i],
                    ab ? null : Long.valueOf(q.answered[i]), ab, ab ? null : q.agent1[i], ab ? null : q.talk[i], ab ? null : q.hold[i],
                    ab ? null : q.wrap[i], ab ? (short) 0 : q.transfers[i], q.callback[i] > 0, q.callbackAt[i] == 0 ? null : Long.valueOf(q.callbackAt[i]));
        }
        ctx.close("calls");

        // ---- чаты и шаги бота
        TableSink chats = ctx.streamSink("chats"), bot = ctx.streamSink("bot_turns");
        long chid = 0;
        RandomStreams.Stream bs = rs.stream("sup.contact.bot");
        for (int i = 0; i < p.n; i++) {
            if (p.channel[i] != 1 || q.outcome[i] == Queues.ATTACHED) continue;
            chid++;
            if (p.person[i] < 0 || !ps.selected(p.person[i], scale)) continue;
            boolean botOk = q.outcome[i] == Queues.BOT, ab = q.outcome[i] == Queues.ABANDONED;
            boolean ans = q.answered[i] > 0;
            long end = Math.min(now - 1, q.chatEnd[i] > 0 ? q.chatEnd[i] : Math.max(q.queuedAt[i], p.at[i]) + 60);
            long tid = tk.id[i];
            chats.add(chid, (short) q.queue1[i], requester(pe, i), tid == 0 ? null : tid, p.at[i], botOk,
                    botOk ? null : q.handed[i] == 0 ? null : Long.valueOf(q.handed[i]), ans ? Long.valueOf(q.answered[i]) : null, ab, ans ? q.agent1[i] : null,
                    ans ? (short) q.concurrent[i] : null, end);
            Catalog.Category c = cat.categories.get(p.cat[i] - 1);
            Rng g = bs.at(i);
            int turns = Math.max(1, q.botTurns[i]);
            long t = p.at[i];
            for (int k = 1; k <= turns; k++) {
                t += 5 + g.nextInt(30);
                boolean last = k == turns;
                String outcome = last ? (botOk ? "resolved" : "handoff") : k == 1 ? "clarify" : g.chance(0.5) ? "article" : "answer";
                String intent = k == 1 ? "greeting" : c.code();
                double conf = last && !botOk ? 0.3 + 0.3 * g.nextDouble() : 0.55 + 0.44 * g.nextDouble();
                bot.add(chid, (short) k, Math.min(t, end), intent, BigDecimal.valueOf(conf).setScale(3, RoundingMode.HALF_UP), outcome);
            }
        }
        ctx.close("chats");
        ctx.close("bot_turns");

        kb(ctx, pe, center, tk, q, scale, seed, now);
        states(ctx, staff, q, scale, now);
        intervals(ctx, cat, staff, q, p, now);
        io.hammerhall.data.sup.Mem.log(ctx, "contact");
    }

    // ---------------------------------------------------------------- центр помощи

    private static final String KEYS = "йцукенгшщзхъфывапролджэячсмитьбю";

    /** Опечатка соседней клавиши (детерминированно). */
    static String typo(String s, Rng r) {
        if (s.length() < 4) return s;
        int i = 1 + r.nextInt(s.length() - 2);
        char c = s.charAt(i);
        int k = KEYS.indexOf(c);
        if (k < 0) return s;
        char nb = KEYS.charAt(Math.min(KEYS.length() - 1, k + (r.chance(0.5) ? 1 : -1 + (k == 0 ? 2 : 0))));
        return s.substring(0, i) + nb + s.substring(i + 1);
    }

    /**
     * Поиски и просмотры центра помощи — по месяцам (в {@code full} их десятки миллионов): поиски месяца порождаются
     * заново из тех же выборок и сортируются в месяце; просмотры ждут в куче, пока их момент не станет прошлым для
     * следующего поиска. Порядок и номера — те же, что у одной общей сортировки.
     */
    private void kb(GenContext ctx, People pe, CenterModule.Center center, Tickets tk, Queues q, double scale, long seed, long now)
            throws IOException {
        Plan p = pe.plan;
        Persons ps = pe.persons;
        Catalog cat = center.catalog();
        Kb kb = center.kb();
        Recs r = pe.world.recs;
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.contact.kb");
        long from = ctx.period().startEpoch();
        List<List<Integer>> leavesOf = new ArrayList<>();
        for (int b = 0; b < cat.brands.size(); b++) {
            List<Integer> leaves = new ArrayList<>();
            for (Catalog.Category c : cat.categories) if (c.brand() == b && c.parent() >= 0) leaves.add(c.id());
            leavesOf.add(leaves);
        }
        // границы: до окна (поиск — раньше обращения), месяцы окна по Москве, «сейчас»
        List<Long> bounds = new ArrayList<>();
        bounds.add(Long.MIN_VALUE);
        for (LocalDate d = Period.localDate(from, Period.MOSCOW).withDayOfMonth(1).plusMonths(1); ; d = d.plusMonths(1)) {
            long t = Period.epochOf(d.atStartOfDay(), Period.MOSCOW);
            if (t >= now) break;
            bounds.add(t);
        }
        bounds.add(Long.MAX_VALUE);
        // просмотр: момент, поиск (0 — из ответа), статья, обращение (−2 − i — из ответа), запись
        java.util.PriorityQueue<long[]> views = new java.util.PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0])
                : a[1] != b[1] ? Long.compare(a[1], b[1]) : a[2] != b[2] ? Long.compare(a[2], b[2]) : Long.compare(b[3], a[3]));
        TableSink ks = ctx.streamSink("kb_searches"), kv = ctx.streamSink("kb_views");
        int[][] verFrom = versions(kb);
        long[] sid = {0}, vid = {0};
        for (int bk = 0; bk + 1 < bounds.size(); bk++) {
            long b0 = bounds.get(bk), b1 = bounds.get(bk + 1);
            // прямые просмотры месяца: из ссылок ответов (после заявки)
            for (int i = 0; i < p.n; i++) {
                if (p.person[i] < 0 || !ps.selected(p.person[i], scale) || tk.id[i] == 0) continue;
                Rng g = st.at(i, 5);
                if (!g.chance(0.35)) continue;
                List<Integer> arts = kb.articlesByCategory.getOrDefault((int) p.cat[i], List.of());
                if (arts.isEmpty() || q.reply1[i] == 0) continue;
                long t = q.reply1[i] + 60 + g.nextInt(7200);
                if (t < b0 || t >= b1) continue;
                Long rec = requester(pe, i);
                views.add(new long[]{t, 0, arts.get(g.nextInt(arts.size())), -2 - i, rec == null ? 0 : rec});
            }
            // поиски месяца: перед обращением (≈ 60 % у почты и чата) и без обращения (отказ от заявки после статьи)
            List<long[]> s = new ArrayList<>();
            for (int i = 0; i < p.n; i++) {
                if (p.person[i] < 0 || !ps.selected(p.person[i], scale) || p.attach[i] >= 0) continue;
                Rng g = st.at(i);
                double pr = p.channel[i] == 0 ? 0.25 : 0.65;
                int k = g.chance(pr) ? 1 + g.nextInt(3) : 0;
                for (int j = 0; j < k; j++) {
                    long t = p.at[i] - 60 - g.nextInt(3000);
                    if (t >= b0 && t < b1) s.add(new long[]{t, i, p.cat[i], p.brand[i], j});
                }
            }
            for (int i = 0; i < r.n; i++) {
                int pi = ps.personOf[i];
                if (!ps.selected(pi, scale) || r.src[i] == Recs.AIR) continue;
                long lo = Math.max(from, r.created[i]);
                if (lo >= now || now <= b0) continue;
                Rng g = st.at(r.id(i), 3);
                int k = g.poisson(2.2);
                for (int j = 0; j < k; j++) {
                    int b = Recs.BRAND[r.src[i]];
                    List<Integer> leaves = leavesOf.get(b);
                    int c = leaves.get((int) Math.min(leaves.size() - 1, (long) (leaves.size() * Math.pow(g.nextDouble(), 2.2))));
                    long t = lo + (long) (g.nextDouble() * (now - lo));
                    if (t >= b0 && t < b1) s.add(new long[]{t, -1 - i, c, b, j});
                }
            }
            s.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : a[1] != b[1] ? Long.compare(a[1], b[1]) : Long.compare(a[4], b[4]));
            for (long[] x : s) {
                flushViews(views, x[0], kv, verFrom, tk, q, st, now, vid);
                search(x, pe, cat, kb, r, st, ks, views, ++sid[0]);
            }
            flushViews(views, b1 - 1, kv, verFrom, tk, q, st, now, vid);
        }
        ctx.close("kb_searches");
        ctx.close("kb_views");
    }

    /** Поиск: запрос как набран (часть слов, опечатка), результаты, клик — и просмотры статей после него. */
    private static void search(long[] x, People pe, Catalog cat, Kb kb, Recs r, RandomStreams.Stream st, TableSink ks,
                               java.util.PriorityQueue<long[]> views, long sid) throws IOException {
        Plan p = pe.plan;
        int i = (int) x[1];
        Long rec = i >= 0 ? requester(pe, i) : (Long) r.id(-1 - i);
        if (i >= 0 && p.channel[i] == 2 && p.support[i] >= 0) rec = null;
        Catalog.Category c = cat.categories.get((int) x[2] - 1);
        Rng g = st.at(sid, x[0]);
        boolean en = i >= 0 ? p.rec[i] >= 0 && r.en[p.rec[i]] == 1 : r.en[-1 - i] == 1;
        String text = en ? c.nameEn().toLowerCase(Locale.ROOT) : c.nameRu().toLowerCase(Locale.ROOT);
        if (g.chance(0.4)) {
            String[] w = text.split(" ");
            text = w[g.nextInt(w.length)] + (w.length > 1 && g.chance(0.5) ? " " + w[w.length - 1] : "");
        }
        if (!en && g.chance(0.25)) text = typo(text, g);
        List<Integer> arts = kb.articlesByCategory.getOrDefault(c.id(), List.of());
        int results = arts.isEmpty() ? 0 : Math.min(arts.size(), 1 + g.nextInt(arts.size()));
        Integer click = results > 0 && g.chance(0.7) ? arts.get(g.nextInt(results)) : null;
        ks.add(sid, rec, cat.brands.get((int) x[3]).code(), x[0], en ? "en" : "ru", text.isBlank() ? c.code() : text,
                (short) results, click);
        if (click != null) {
            views.add(new long[]{x[0] + 5 + g.nextInt(60), sid, click, i, rec == null ? 0 : rec});
            if (g.chance(0.5) && arts.size() > 1) views.add(new long[]{x[0] + 90 + g.nextInt(300), sid, arts.get(g.nextInt(arts.size())), i, rec == null ? 0 : rec});
        }
    }

    /** Записать просмотры с моментом не позже {@code upTo} (раньше уже никто не добавит). */
    private static void flushViews(java.util.PriorityQueue<long[]> views, long upTo, TableSink kv, int[][] verFrom, Tickets tk,
                                   Queues q, RandomStreams.Stream st, long now, long[] vid) throws IOException {
        while (!views.isEmpty() && views.peek()[0] <= upTo) {
            long[] v = views.poll();
            if (v[0] >= now) continue;
            vid[0]++;
            int i = (int) v[3];
            int art = (int) v[2];
            int ver = version(verFrom, art, (int) Period.localDate(v[0], Period.MOSCOW).toEpochDay());
            Rng g = st.at(vid[0], 7);
            Long ticket = null;
            Boolean helpful;
            if (i >= 0 && tk.id[i] > 0 && Tickets.created(q, i) - v[0] < 3600) {
                ticket = (long) tk.id[i];
                helpful = g.chance(0.4) ? Boolean.FALSE : null;
            } else if (i < -1) {
                helpful = g.chance(0.5) ? g.chance(0.7) : null;
            } else {
                helpful = g.chance(0.45) ? g.chance(0.8) : null;
            }
            kv.add(vid[0], v[1] == 0 ? null : v[1], v[4] == 0 ? null : v[4], art, (short) ver, v[0], helpful, ticket);
        }
    }

    /** Начала версий статей: [статья] → дни начала по версиям. */
    static int[][] versions(Kb kb) {
        int max = 0;
        for (Kb.Article a : kb.articles) max = Math.max(max, a.id());
        int[][] out = new int[max + 1][];
        for (Kb.Article a : kb.articles) {
            int[] v = out[a.id()] == null ? new int[0] : out[a.id()];
            v = Arrays.copyOf(v, Math.max(v.length, a.version()));
            v[a.version() - 1] = (int) a.from().toEpochDay();
            out[a.id()] = v;
        }
        return out;
    }

    static int version(int[][] vf, int art, int day) {
        int[] v = vf[art];
        int best = 1;
        for (int k = 0; k < v.length; k++) if (v[k] <= day) best = k + 1;
        return best;
    }

    // ---------------------------------------------------------------- состояния операторов

    static final int READY = 0, TALK = 1, HOLD = 2, WRAP = 3, CHAT = 4, TICKET = 5, BREAK = 6, TRAINING = 7;

    private void states(GenContext ctx, Staff staff, Queues q, double scale, long now) throws IOException {
        LocalDate nowDay = Period.localDate(now, Period.MOSCOW);
        long w1 = Period.epochOf(nowDay.minusDays(14).atStartOfDay(), Period.MOSCOW);
        long w2 = Period.epochOf(LocalDate.of(2026, 11, 9).atStartOfDay(), Period.MOSCOW), w3 = w2 + 7 * 86_400L;
        boolean small = scale < 0.05;
        Queues.Segs sg = q.segs;
        int na = staff.agents.size();
        int[] cnt = new int[na + 2];
        for (int k = 0; k < sg.n; k++) cnt[sg.agent[k] + 1]++;
        int[] start = new int[na + 2];
        for (int a = 1; a <= na + 1; a++) start[a] = start[a - 1] + cnt[a];
        int[] idx = new int[sg.n];
        int[] fill = Arrays.copyOf(start, na + 2);
        for (int k = 0; k < sg.n; k++) idx[fill[sg.agent[k]]++] = k;
        TableSink t = ctx.streamSink("agent_states");
        long rows = 0, overlapPlanted = 0;
        for (Staff.Agent a : staff.agents) {
            int id = a.id();
            int s0 = start[id], s1 = start[id + 1];
            Integer[] mine = new Integer[s1 - s0];
            for (int k = s0; k < s1; k++) mine[k - s0] = idx[k];
            Arrays.sort(mine, (x, y) -> Long.compare(sg.from[x], sg.from[y]));
            int ptr = 0;
            for (int si : staff.shiftsOfAgent[id - 1]) {
                Staff.Shift sh = staff.shifts.get(si);
                if (!sh.status().equals("worked")) continue;
                long s = sh.actualStart(), e = sh.actualEnd();
                boolean keep = !small || (e > w1 && s < now) || (e > w2 && s < w3);
                long brk = Math.max(s, s + (e - s) / 2 - sh.breakMin() * 30L), brkEnd = Math.min(e, brk + 3600);
                // занятость: контакты (без перерыва; перекрытия чатов — одним отрезком), перерыв, обучение новичка
                List<long[]> busy = new ArrayList<>();
                while (ptr < mine.length && sg.from[mine[ptr]] < s) ptr++;
                while (ptr < mine.length && sg.from[mine[ptr]] < e) {
                    int k = mine[ptr++];
                    long f = sg.from[k], to = Math.min(sg.to[k], e);
                    if (f < brk && to > brk) {
                        busy.add(new long[]{f, brk, sg.state[k], sg.queue[k]});
                        if (to > brkEnd) busy.add(new long[]{brkEnd, to, sg.state[k], sg.queue[k]});
                    } else if (f >= brk && f < brkEnd) {
                        if (to > brkEnd) busy.add(new long[]{brkEnd, to, sg.state[k], sg.queue[k]});
                    } else {
                        busy.add(new long[]{f, to, sg.state[k], sg.queue[k]});
                    }
                }
                busy.add(new long[]{brk, brkEnd, BREAK, -1});
                boolean trainee = sh.plannedStart() - Period.epochOf(a.hired().atStartOfDay(), Period.MOSCOW) < 14 * 86_400L;
                if (trainee) busy.add(new long[]{s, Math.min(brk, s + 7200), TRAINING, -1});
                busy.sort((x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[2], y[2]));
                List<long[]> out = new ArrayList<>();
                long cur = s;
                for (long[] b : busy) {
                    long f = Math.max(b[0], cur), to = b[1];
                    if (to <= f) continue;
                    add(out, cur, f, READY, -1);
                    add(out, f, to, (int) b[2], (int) b[3]);
                    cur = to;
                }
                add(out, cur, e, READY, -1);
                if (!keep) continue;
                // заложено: у одного оператора в один день состояния перекрываются
                if (id == 7 && overlapPlanted == 0 && out.size() > 3 && s > w1 && out.get(1)[1] - out.get(1)[0] > 120) {
                    long[] x = out.get(2);
                    x[0] -= 60;
                    overlapPlanted++;
                    ctx.planted().add("state_overlap", id);
                }
                for (long[] o : out) {
                    if (o[1] <= o[0]) continue;
                    t.add(id, o[0], o[1], io.hammerhall.data.sup.SupSchema.STATES[(int) o[2]], o[3] < 0 ? null : (short) o[3]);
                    rows++;
                }
            }
        }
        ctx.close("agent_states");
        ctx.log("состояния операторов: " + rows);
    }

    private static void add(List<long[]> out, long f, long t, int state, int queue) {
        if (t <= f) return;
        long[] last = out.isEmpty() ? null : out.get(out.size() - 1);
        if (last != null && last[2] == state && last[3] == queue && last[1] == f) {
            last[1] = t;
            return;
        }
        out.add(new long[]{f, t, state, queue});
    }

    // ---------------------------------------------------------------- интервалы очередей

    private void intervals(GenContext ctx, Catalog cat, Staff staff, Queues q, Plan p, long now) throws IOException {
        int ni = staff.nIntervals;
        int nq = cat.queues.size() + 1;
        int[][] offered = new int[nq][], handled = new int[nq][], abandoned = new int[nq][], within = new int[nq][], quick = new int[nq][];
        long[][] waitSum = new long[nq][], handleSum = new long[nq][];
        for (Catalog.Queue c : cat.queues) {
            if (!c.live()) continue;
            offered[c.id()] = new int[ni];
            handled[c.id()] = new int[ni];
            abandoned[c.id()] = new int[ni];
            within[c.id()] = new int[ni];
            quick[c.id()] = new int[ni];
            waitSum[c.id()] = new long[ni];
            handleSum[c.id()] = new long[ni];
        }
        for (int i = 0; i < p.n; i++) {
            if (p.channel[i] > 1 || q.outcome[i] == Queues.ATTACHED || q.outcome[i] == Queues.BOT) continue;
            int qu = q.queue1[i];
            if (offered[qu] == null || q.queuedAt[i] == 0) continue;
            int iv = (int) ((q.queuedAt[i] - staff.t0) / Staff.INTERVAL);
            if (iv < 0 || iv >= ni) continue;
            offered[qu][iv]++;
            if (q.answered[i] > 0) {
                handled[qu][iv]++;
                waitSum[qu][iv] += q.wait[i];
                if (q.wait[i] <= 20) within[qu][iv]++;
                handleSum[qu][iv] += p.channel[i] == 0 ? q.talk[i] + q.hold[i] + q.wrap[i] : q.chatEnd[i] - q.answered[i];
            } else {
                abandoned[qu][iv]++;
                if (q.wait[i] <= 5) quick[qu][iv]++;
            }
        }
        // в штате: операторы группы на отработанной смене (без перерыва) — среднее за интервал
        int nt = staff.teams.size();
        float[][] staffed = new float[nt][ni];
        for (Staff.Shift sh : staff.shifts) {
            if (!sh.status().equals("worked")) continue;
            Staff.Agent a = staff.agents.get(sh.agent() - 1);
            if (a.team() < 0) continue;
            long brk = sh.actualStart() + (sh.actualEnd() - sh.actualStart()) / 2 - sh.breakMin() * 30L;
            int i0 = (int) Math.max(0, (sh.actualStart() - staff.t0) / Staff.INTERVAL), i1 = (int) Math.min(ni - 1, (sh.actualEnd() - staff.t0) / Staff.INTERVAL);
            for (int iv = i0; iv <= i1; iv++) {
                long a0 = staff.t0 + (long) iv * Staff.INTERVAL, a1 = a0 + Staff.INTERVAL;
                long ov = Math.max(0, Math.min(a1, sh.actualEnd()) - Math.max(a0, sh.actualStart()))
                        - Math.max(0, Math.min(a1, brk + 3600) - Math.max(a0, brk));
                if (ov > 0) staffed[a.team()][iv] += ov / (float) Staff.INTERVAL;
            }
        }
        TableSink t = ctx.streamSink("queue_intervals");
        int nowIv = (int) ((now - staff.t0) / Staff.INTERVAL);
        for (Catalog.Queue c : cat.queues) {
            if (!c.live()) continue;
            float[] fc = staff.forecast.get(c.id());
            short[] req = staff.required.get(c.id());
            int team = staff.teamOfQueue[c.id()];
            for (int iv = 0; iv < Math.min(ni, nowIv); iv++) {
                int off = offered[c.id()][iv], h = handled[c.id()][iv];
                Integer asa = h == 0 ? null : (int) Math.round(waitSum[c.id()][iv] / (double) h);
                int denom = off - quick[c.id()][iv];
                BigDecimal sl = denom <= 0 ? null : BigDecimal.valueOf(within[c.id()][iv] / (double) denom).setScale(3, RoundingMode.HALF_UP);
                Integer aht = h == 0 ? null : (int) Math.round(handleSum[c.id()][iv] / (double) h);
                t.add((short) c.id(), staff.t0 + (long) iv * Staff.INTERVAL, Math.round(fc[iv]), off, h, abandoned[c.id()][iv], asa, sl, aht,
                        req[iv], BigDecimal.valueOf(staffed[team][iv]).setScale(2, RoundingMode.HALF_UP));
            }
        }
        ctx.close("queue_intervals");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Queues q = ctx.get(QUEUES);
        Staff staff = ctx.get(WfmModule.KEY);
        Plan p = ctx.get(People.KEY).plan;
        // первый ответ звонка и чата — оператор на отработанной смене в этот момент
        long bad = 0, checked = 0;
        List<String> ex = new ArrayList<>();
        for (int i = 0; i < p.n; i += 7) {
            if (q.answered[i] == 0) continue;
            checked++;
            int a = q.agent1[i];
            boolean on = false;
            for (int si : staff.shiftsOfAgent[a - 1]) {
                Staff.Shift sh = staff.shifts.get(si);
                if (sh.status().equals("worked") && sh.actualStart() <= q.answered[i] && q.answered[i] < sh.actualEnd()) on = true;
            }
            if (!on) {
                bad++;
                if (ex.size() < 3) ex.add("обращение " + i + ": оператор " + a);
            }
        }
        report.expectNone("ответ оператора — на смене", bad, ex, "проверено " + checked);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("calls", "abandoned", "t"), Aggregate.countEq("chats", "bot_resolved", "t"),
                Aggregate.sum("queue_intervals", "offered"), Aggregate.countEq("agent_states", "state", "talk"));
    }
}
