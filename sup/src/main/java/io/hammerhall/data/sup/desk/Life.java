package io.hammerhall.data.sup.desk;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.causes.Ev;
import io.hammerhall.data.sup.causes.Kinds;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.center.Kb;
import io.hammerhall.data.sup.flow.Queues;
import io.hammerhall.data.sup.flow.Staff;
import io.hammerhall.data.sup.flow.Tickets;
import io.hammerhall.data.sup.people.People;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Жизнь заявки — детерминированно от seed и номера заявки: {@code new → open → pending} (ждём клиента) /
 * {@code on_hold} (ждём третью сторону) {@code → solved → closed}; ответ на решённую — снова {@code open}; решённая
 * закрывается сама через 4 дня; закрытую не открыть — только продолжение. Вторая линия — по теме, в часах своего
 * календаря; развязка у соседа (решение антифрода, итог спора, снятие санкции) — не раньше её момента; жалобы на сбой
 * провайдера привязаны к заявке-проблеме и решаются массовым ответом в момент устранения.
 */
public final class Life {
    /** Событие журнала. */
    public record E(long at, String actor, int agent, String kind, String old, String now) {
    }

    /** Сообщение: момент, автор, оператор, публичное, вид (для текста), макрос. */
    public record M(long at, String author, int agent, boolean pub, String kind, int macro) {
    }

    /** Строка SLA. */
    public record S(int metric, long start, int policy, long target, long paused, long achieved, Boolean breached) {
    }

    public static final String[] TAGS_BY_KIND = {};
    public static final long STALE_FROM = Period.epochOf(LocalDate.of(2026, 12, 1).atStartOfDay(), Period.MOSCOW);
    /** Заложено: месяц, когда часы Новосибирска считались по Москве. */
    public static final long TZ_FROM = Period.epochOf(LocalDate.of(2027, 2, 1).atStartOfDay(), Period.MOSCOW),
            TZ_TO = Period.epochOf(LocalDate.of(2027, 3, 1).atStartOfDay(), Period.MOSCOW);

    public final int slot, intent;
    public final boolean dup;
    public long created, firstReply, solved, closed;
    public int queue, agent, priority, category, trueCategory, brand, type, channel;
    public String status;
    public final List<E> ev = new ArrayList<>(12);
    public final List<M> msg = new ArrayList<>(8);
    public final List<S> sla = new ArrayList<>(5);
    public final List<String> tags = new ArrayList<>(4);
    public boolean reopened, breached, escalated, misrouted, staleAnswer, gaming, loop, tz;
    public long problemSlot = -1, mergedSlot = -1, followSlot = -1;

    /** Общие данные для жизни заявок. */
    public static final class Ctx {
        public final People pe;
        public final Catalog cat;
        public final Kb kb;
        public final Staff staff;
        public final Queues q;
        public final Tickets tk;
        public final long now, seed;
        public final RandomStreams.Stream st;
        public final int[] problemOf, mergedInto, followUpOf;
        /** Операторы, ставящие «ждём клиента» без вопроса (заложено). */
        public final int[] gamers;

        public Ctx(People pe, Catalog cat, Kb kb, Staff staff, Queues q, Tickets tk, long now, long seed, int[] problemOf,
                   int[] mergedInto, int[] followUpOf, int[] gamers) {
            this.pe = pe;
            this.cat = cat;
            this.kb = kb;
            this.staff = staff;
            this.q = q;
            this.tk = tk;
            this.now = now;
            this.seed = seed;
            this.st = new RandomStreams(seed).stream("sup.desk.life");
            this.problemOf = problemOf;
            this.mergedInto = mergedInto;
            this.followUpOf = followUpOf;
            this.gamers = gamers;
        }
    }

    private final Ctx c;
    private String st = null;
    private int curQueue, curAgent;
    private long pausedPending, pausedHold, pendingSince = -1, holdSince = -1;

    private Life(Ctx c, int slot) {
        this.c = c;
        this.slot = slot;
        int w = c.tk.intentOf[slot];
        this.dup = w < 0;
        this.intent = dup ? -w - 1 : w;
    }

    private void event(long at, String actor, int agent, String kind, String old, String nw) {
        if (at >= c.now) return;
        ev.add(new E(at, actor, agent, kind, old, nw));
    }

    private void status(long at, String actor, int agent, String nw) {
        if (at >= c.now || nw.equals(st)) return;
        if ("pending".equals(st)) {
            pausedPending += at - pendingSince;
            event(at, "system", 0, "sla_resume", "pending", null);
        }
        if ("on_hold".equals(st)) pausedHold += at - holdSince;
        event(at, actor, agent, "status", st, nw);
        if (nw.equals("pending")) {
            pendingSince = at;
            event(at, "system", 0, "sla_pause", null, "pending");
        }
        if (nw.equals("on_hold")) holdSince = at;
        st = nw;
    }

    private void message(long at, String author, int agent, boolean pub, String kind, int macro) {
        if (at >= c.now) return;
        msg.add(new M(at, author, agent, pub, kind, macro));
    }

    private String queueCode(int id) {
        return c.cat.queues.get(id - 1).code();
    }

    private int macro(Rng r, int cat, LocalDate day) {
        List<Kb.Macro> ms = c.kb.macrosByCategory.get(cat);
        if (ms == null || ms.isEmpty()) return 0;
        List<Kb.Macro> ok = new ArrayList<>();
        for (Kb.Macro m : ms) if (!day.isBefore(m.from()) && (m.to() == null || day.isBefore(m.to()))) ok.add(m);
        if (ok.isEmpty()) return 0;
        return ok.get(r.nextInt(ok.size())).id();
    }

    /** Оператор группы очереди на смене к моменту: {оператор, момент}. */
    private long[] agentAt(int queueId, long t, long h) {
        int team = c.staff.teamOfQueue[queueId];
        return c.staff.onShift(team, t, h);
    }

    public static Life of(Ctx c, int slot) {
        Life l = new Life(c, slot);
        l.run();
        return l;
    }

    private void run() {
        Plan p = c.pe.plan;
        Queues q = c.q;
        int i = intent;
        Rng r = c.st.at(slot);
        created = c.tk.createdOf[slot];
        brand = p.brand[i];
        channel = p.channel[i];
        trueCategory = p.cat[i];
        category = trueCategory;
        priority = p.prio[i];
        type = p.type[i];
        Catalog.Category cat = c.cat.categories.get(category - 1);
        Kinds.Kind kind = Kinds.get(p.kind[i]);
        Ev e = p.ev[i] >= 0 ? c.pe.world.events.get(p.ev[i]) : null;
        boolean spam = p.has(i, Plan.F_SPAM);
        curQueue = q.queue1[i];
        LocalDate day = Period.localDate(created, Period.MOSCOW);
        // заложено: бот путает «перевод» (банк ↔ биржа) — заявка ходит между очередями
        misrouted = channel == 1 && (cat.code().startsWith("transfers.") || cat.code().startsWith("rubles.")) && r.chance(0.08);
        if (misrouted) {
            category = c.cat.category(brand == 1 ? "grotti" : "draupnir", brand == 1 ? "rubles.rejected" : "transfers.sbp").id();
            curQueue = c.cat.queue((brand == 1 ? "grotti" : "draupnir") + "_chat").id();
        }
        status(created, channel <= 1 ? "agent" : "system", 0, "new");
        event(created, "system", 0, "queue", null, queueCode(curQueue));
        if (!dup) {
            message(created, channel == 0 ? "agent" : "customer", 0, channel != 0, channel == 0 ? "call_note" : "first", 0);
            if (channel == 1 && q.botTurns[i] > 0) message(created + 20, "bot", 0, true, "bot", 0);
            if (channel >= 2 && channel != 3) message(created + 30, "system", 0, true, "ack", 0);
        } else {
            message(created, "customer", 0, true, "first", 0);
        }
        tags.add(cat.top());
        tags.add(Plan.CHANNELS[channel]);
        if (e != null) tags.add("event");
        if (spam) tags.add("spam");
        if (dup && c.mergedInto[slot] >= 0) {
            mergedSlot = c.mergedInto[slot];
            long t = created + 600 + r.nextInt(7200);
            int a = (int) agentAt(curQueue, t, slot)[0];
            event(t, "agent", a, "merge", null, "в заявку");
            status(t, "agent", a, "closed");
            closed = t < c.now ? t : 0;
            tags.add("merged");
            finish();
            return;
        }
        if (c.mergedInto[slot] >= 0) {
            mergedSlot = c.mergedInto[slot];
            long t = created + 300 + r.nextInt(3600);
            int a = (int) agentAt(curQueue, t, slot)[0];
            event(t, "agent", a, "merge", null, "в заявку");
            status(t, "agent", a, "closed");
            closed = t < c.now ? t : 0;
            tags.add("merged");
            finish();
            return;
        }
        // первый ответ
        long r1 = dup ? 0 : q.reply1[i];
        int a1 = dup ? 0 : q.agent1[i];
        if (spam) {
            long t = created + 1800 + r.nextInt(6 * 3600);
            long[] ag = agentAt(curQueue, t, slot);
            event(ag[1], "agent", (int) ag[0], "tag", null, "spam");
            status(ag[1], "agent", (int) ag[0], "solved");
            solved = ag[1] < c.now ? ag[1] : 0;
            close(r, false);
            finish();
            return;
        }
        if (r1 == 0 || r1 >= c.now) {
            if (channel >= 2) status(created + 60, "system", 0, "open");
            finish();
            return;
        }
        curAgent = a1;
        event(r1, "agent", a1, "assignee", null, Integer.toString(a1));
        status(r1, "agent", a1, "open");
        firstReply = r1;
        gaming = a1 == c.gamers[0] || a1 == c.gamers[1];
        if (misrouted) {
            long t1 = r1 + 120 + r.nextInt(600);
            int back = c.cat.l1(brand, Plan.CHANNELS[channel], "ru").id();
            event(t1, "agent", a1, "queue", queueCode(curQueue), queueCode(back));
            long t2 = t1 + 300 + r.nextInt(1800);
            event(t2, "agent", a1, "queue", queueCode(back), queueCode(curQueue));
            event(t2 + 600, "agent", a1, "queue", queueCode(curQueue), queueCode(back));
            curQueue = back;
            category = trueCategory;
            tags.add("misrouted");
        }
        boolean stale = brand == 2 && cat.code().equals("rubles.limits") && created >= STALE_FROM;
        int mac = macro(r, category, day);
        if (stale) staleAnswer = true;
        message(r1, "agent", a1, true, channel == 0 ? "call_summary" : "reply", mac);
        if (r.chance(0.3)) message(r1 + 45, "agent", a1, false, "note", 0);
        // жалоба на сбой провайдера — к заявке-проблеме, решение массовым ответом
        long until = e != null ? e.until : 0;
        if (c.problemOf[slot] >= 0) {
            problemSlot = c.problemOf[slot];
            event(r1 + 60, "agent", a1, "link", null, "проблема");
            status(r1 + 60, "agent", a1, "on_hold");
            long res = Math.max(until > 0 ? until : r1 + 3600, r1 + 180);
            message(res, "agent", 0, true, "mass_reply", 0);
            status(res, "system", 0, "solved");
            solved = res < c.now ? res : 0;
            close(r, false);
            finish();
            return;
        }
        long t = r1;
        // эскалация на 2-ю линию
        int q2 = q.queue2[i];
        if (q2 > 0) {
            escalated = true;
            tags.add("escalated");
            long h = t + 120 + r.nextInt(900);
            event(h, "agent", curAgent, "queue", queueCode(curQueue), queueCode(q2));
            curQueue = q2;
            Catalog.Queue qq = c.cat.queues.get(q2 - 1);
            String cal = qq.calendar().equals("24x7") ? null : qq.calendar();
            long pick = Biz.add(cal, h, 20 + r.nextInt(cal == null ? 120 : 600));
            long[] ag = agentAt(q2, pick, slot * 31L);
            if (ag[0] == 0 || ag[1] >= c.now) {
                status(h + 30, "agent", curAgent, "open");
                finish();
                return;
            }
            curAgent = (int) ag[0];
            event(ag[1], "agent", curAgent, "assignee", Integer.toString(a1), Integer.toString(curAgent));
            message(ag[1], "agent", curAgent, true, "reply", macro(r, category, day));
            t = ag[1];
        }
        // развязка у соседа или третья сторона: ждём (on_hold)
        boolean third = cat.sla().equals("dispute") || cat.code().startsWith("sanctions.appeal") || kind.id() == Kinds.NET_PROBLEM
                || (until > t && (kind.id() == Kinds.CRP_DEPOSIT || kind.id() == Kinds.AUC_PAYOUT_LATE || kind.id() == Kinds.CRP_DISPUTE));
        if (third) {
            status(t + 60, "agent", curAgent, "on_hold");
            long res = until > t ? until : cat.sla().equals("dispute") ? t + (long) (r.uniform(5, 32) * 86_400) : t + (long) (r.uniform(1, 10) * 86_400);
            if (kind.id() == Kinds.NET_PROBLEM) message(res, "agent", curAgent, true, "mass_reply", 0);
            t = res;
            if (t >= c.now) {
                finish();
                return;
            }
            long[] ag = agentAt(curQueue, t, slot * 7L);
            curAgent = (int) ag[0];
            t = ag[1];
            status(t, "agent", curAgent, "open");
            message(t, "agent", curAgent, true, "solution", macro(r, category, day));
        }
        // круги с клиентом: вопрос → ждём → ответ клиента → ответ оператора
        int rounds = 0;
        double pRound = type == 1 ? 0.7 : 0.5;
        if (gaming) {
            status(t + 30, "agent", curAgent, "pending");
            long back = t + (long) (r.exponential(20) * 3600);
            status(back, "system", 0, "open");
            t = back;
        }
        while (rounds < 5 && r.chance(pRound)) {
            rounds++;
            status(t + 20, "agent", curAgent, "pending");
            long cr = t + (long) (r.logNormal(6, 1.1) * 3600);
            if (cr >= c.now) {
                finish();
                return;
            }
            message(cr, "customer", 0, true, "reply_customer", 0);
            status(cr, "customer", 0, "open");
            Catalog.Queue qq = c.cat.queues.get(curQueue - 1);
            String cal = qq.calendar().equals("24x7") ? null : qq.calendar();
            long ar = Biz.add(cal, cr, (long) r.logNormal(priority <= 1 ? 30 : 180, 0.8));
            long[] ag = agentAt(curQueue, ar, slot * 13L + rounds);
            if (ag[1] >= c.now) {
                finish();
                return;
            }
            if (ag[0] != curAgent) event(ag[1], "agent", (int) ag[0], "assignee", Integer.toString(curAgent), Long.toString(ag[0]));
            curAgent = (int) ag[0];
            t = ag[1];
            message(t, "agent", curAgent, true, "reply", macro(r, category, day));
            if (r.chance(0.25)) message(t + 30, "agent", curAgent, false, "note", 0);
            pRound *= 0.75;
        }
        if (cat.sla().equals("pd_request")) t = Math.max(t, Biz.add("msk_9_18", created, 4L * 540 + r.nextInt(5 * 540)));
        // решение
        long sv = t + 60 + r.nextInt(600);
        if (sv >= c.now) {
            finish();
            return;
        }
        message(sv, "agent", curAgent, true, "solution", macro(r, category, day));
        status(sv, "agent", curAgent, "solved");
        solved = sv;
        close(r, stale);
        finish();
    }

    /** Закрытие через 4 дня; иногда клиент отвечает на решённую — снова open; заложено — петля «спасибо» и автоответ. */
    private void close(Rng r, boolean stale) {
        Plan p = c.pe.plan;
        long sv = solved;
        if (sv == 0) return;
        boolean loop = (p.has(intent, Plan.F_AUTOREPLY) || r.chance(0.0005)) && channel == 2;
        double pReopen = stale ? 0.45 : 0.06;
        if (loop) {
            this.loop = true;
            reopened = true;
            tags.add("reopened");
            long t = sv;
            int n = 10 + r.nextInt(25);
            for (int k = 0; k < n; k++) {
                t += 5 + r.nextInt(25);
                message(t, k % 2 == 0 ? "customer" : "system", 0, true, k % 2 == 0 ? "auto_reply" : "ack", 0);
                if (k % 2 == 0) status(t, "customer", 0, "open");
                else status(t, "system", 0, "solved");
            }
            if (!"solved".equals(st)) status(t + 10, "system", 0, "solved");
            sv = t + 10;
        } else if (r.chance(pReopen)) {
            long back = sv + (long) (r.exponential(30) * 3600);
            if (back < sv + 4 * 86_400L && back < c.now) {
                reopened = true;
                tags.add("reopened");
                message(back, "customer", 0, true, r.chance(0.5) ? "thanks" : "reply_customer", 0);
                status(back, "customer", 0, "open");
                long[] ag = agentAt(curQueue, back + 600, slot * 17L);
                long t = Math.max(ag[1], back + 300);
                message(t, "agent", (int) ag[0], true, "solution", 0);
                status(t, "agent", (int) ag[0], "solved");
                curAgent = (int) ag[0];
                sv = t;
            }
        }
        solved = sv < c.now ? sv : solved;
        long cl = sv + 4 * 86_400L;
        if (cl < c.now) {
            status(cl, "system", 0, "closed");
            closed = cl;
        }
    }

    private void finish() {
        ev.sort(java.util.Comparator.comparingLong(E::at));
        msg.sort(java.util.Comparator.comparingLong(M::at));
        status = st == null ? "new" : st;
        queue = curQueue;
        agent = curAgent;
        if (closed >= c.now) closed = 0;
        if (solved >= c.now) solved = 0;
        sla();
        if (breached) tags.add("sla_breach");
    }

    // ---------------------------------------------------------------- SLA

    private void sla() {
        Catalog.Category cat = c.cat.categories.get(trueCategory - 1);
        LocalDate day = Period.localDate(created, Period.MOSCOW);
        Catalog.Queue qq = c.cat.queues.get(curQueue - 1);
        boolean nsk = qq.calendar().equals(Catalog.CAL_NSK);
        boolean tz = nsk && created >= TZ_FROM && created < TZ_TO;
        this.tz = tz;
        long pending = pausedPending + (st != null && st.equals("pending") ? c.now - pendingSince : 0);
        long hold = pausedHold + (st != null && st.equals("on_hold") ? c.now - holdSince : 0);
        // первый ответ
        add(Catalog.FIRST_REPLY, cat, day, created, firstReply, 0, nsk && !tz);
        // следующий ответ: первый ответ клиента после первого ответа оператора → ответ оператора
        long cust = 0, next = 0;
        for (M m : msg) {
            if (firstReply == 0 || m.at() <= firstReply) continue;
            if (cust == 0 && m.author().equals("customer")) cust = m.at();
            else if (cust > 0 && next == 0 && m.author().equals("agent") && m.pub()) next = m.at();
        }
        if (cust > 0) add(Catalog.NEXT_REPLY, cat, day, cust, next, 0, nsk && !tz);
        if (pausedPending > 0 || "pending".equals(st)) add(Catalog.REQUESTER_WAIT, cat, day, created, solved, hold, nsk && !tz);
        add(Catalog.AGENT_WORK, cat, day, created, solved, pending + hold, nsk && !tz);
        add(Catalog.RESOLUTION, cat, day, created, solved, pending, nsk && !tz);
    }

    private void add(int metric, Catalog.Category cat, LocalDate day, long start, long achieved, long paused, boolean nsk) {
        Catalog.SlaPolicy pol = c.cat.policy(brand, cat.sla(), priority, metric, day);
        if (pol == null) return;
        String cal = pol.calendar();
        if (cal != null && nsk) cal = Catalog.CAL_NSK;
        long target = Biz.add(cal, start, pol.targetMin()) + paused;
        long ach = achieved > 0 && achieved < c.now ? achieved : 0;
        Boolean br = ach > 0 ? Boolean.valueOf(ach > target) : c.now > target ? Boolean.TRUE : null;
        if (Boolean.TRUE.equals(br) && metric != Catalog.REQUESTER_WAIT) breached = true;
        sla.add(new S(metric, start, pol.id(), target, paused, ach, br));
    }
}
