package io.hammerhall.data.sup.desk;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.SupSchema;
import io.hammerhall.data.sup.causes.Ev;
import io.hammerhall.data.sup.causes.Kinds;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.causes.RefKeys;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.center.CenterModule;
import io.hammerhall.data.sup.io.TsvIn;
import io.hammerhall.data.sup.flow.ContactModule;
import io.hammerhall.data.sup.flow.Queues;
import io.hammerhall.data.sup.flow.Staff;
import io.hammerhall.data.sup.flow.Tickets;
import io.hammerhall.data.sup.flow.WfmModule;
import io.hammerhall.data.sup.mdm.MdmModule;
import io.hammerhall.data.sup.people.People;
import io.hammerhall.data.sup.text.Texts;
import io.hammerhall.data.sup.world.Persons;
import io.hammerhall.data.sup.world.Recs;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Модуль {@code desk}: заявки и их жизнь ({@link Life}) — журнал, ключи соседей, теги, SLA (пересчёт из журнала,
 * политик и календаря), CSAT, NPS по выборке, контроль качества, правда о заявке. Номер заявки — по моменту создания
 * (всего мира); строки — заявок людей профиля.
 */
public final class DeskModule implements Module {
    public static final Key<Life.Ctx> KEY = Key.of("sup.desk");
    /** Ключи соседей из {@code ticket_refs} профиля (без заложенных опечаток): «набор|таблица» → ключи. */
    static final Key<Map<String, Set<String>>> REFS = Key.of("sup.desk.refs");
    static final String[] PREFIX = {"KR", "DR", "GR", "VG", "OD", "NM", "SV", "HV"};

    @Override
    public String name() {
        return "desk";
    }

    @Override
    public List<String> requires() {
        return List.of("contact");
    }

    @Override
    public List<String> tables() {
        return List.of("tickets", "ticket_refs", "ticket_events", "ticket_tags", "sla_events", "satisfaction", "nps_responses",
                "ticket_truth", "qa_reviews");
    }

    public static String number(int brand, long id) {
        return PREFIX[brand] + "-" + (1_000_000 + id);
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        People pe = ctx.get(People.KEY);
        CenterModule.Center center = ctx.get(CenterModule.KEY);
        Catalog cat = center.catalog();
        Staff staff = ctx.get(WfmModule.KEY);
        Queues q = ctx.get(ContactModule.QUEUES);
        Tickets tk = ctx.get(ContactModule.TICKETS);
        MdmModule.Mdm mdm = ctx.get(MdmModule.KEY);
        long seed = ctx.config().seed(), now = ctx.period().nowEpoch();
        double scale = ctx.profile().scale();
        Plan p = pe.plan;
        Persons ps = pe.persons;
        RandomStreams rs = new RandomStreams(seed);

        // ---- связи между заявками: проблема, слияния
        int[] problemOf = new int[tk.n], mergedInto = new int[tk.n], followUpOf = new int[tk.n];
        Arrays.fill(problemOf, -1);
        Arrays.fill(mergedInto, -1);
        Arrays.fill(followUpOf, -1);
        Map<Integer, Integer> problemByIncident = new HashMap<>();
        for (int x = 0; x < tk.n; x++) {
            int w = tk.intentOf[x];
            if (w >= 0 && p.kind[w] == Kinds.NET_PROBLEM) problemByIncident.put(pe.world.events.get(p.ev[w]).flag, x);
        }
        RandomStreams.Stream mg = rs.stream("sup.desk.merge");
        io.hammerhall.data.sup.io.LongIntMap lastBy = new io.hammerhall.data.sup.io.LongIntMap(1 << 20);
        Map<Integer, Integer> lastOfBrand = new HashMap<>();
        int wrong = 0;
        for (int x = 0; x < tk.n; x++) {
            int w = tk.intentOf[x];
            if (w < 0) {
                int i = -w - 1;
                if (mg.at(x).chance(0.5)) mergedInto[x] = tk.id[i] - 1;
                continue;
            }
            if (p.kind[w] == Kinds.NET_EDGE) {
                Integer pr = problemByIncident.get(pe.world.events.get(p.ev[w]).flag);
                if (pr != null) problemOf[x] = pr;
            }
            if (p.person[w] < 0) continue;
            long key = ((long) p.person[w] * 8 + p.brand[w]) * 400 + p.cat[w];
            int prev = lastBy.get(key, -1);
            if (prev >= 0 && tk.createdOf[x] - tk.createdOf[prev] < 7200 && mg.at(x, 1).chance(0.5) && problemOf[x] < 0) {
                mergedInto[x] = prev;
            }
            lastBy.put(key, x);
            Integer other = lastOfBrand.get((int) p.brand[w]);
            if (wrong < 8 && other != null && ps.selected(p.person[w], 0.01) && mergedInto[x] < 0 && problemOf[x] < 0
                    && tk.intentOf[other] >= 0 && p.person[tk.intentOf[other]] >= 0 && p.person[tk.intentOf[other]] != p.person[w]
                    && ps.selected(p.person[tk.intentOf[other]], 0.01) && tk.createdOf[x] - tk.createdOf[other] < 3600 && mg.at(x, 2).chance(0.02)) {
                mergedInto[x] = other;
                wrong++;
                ctx.planted().add("wrong_merge_ticket", x + 1);
            }
            if (ps.selected(p.person[w], 0.01)) lastOfBrand.put((int) p.brand[w], x);
        }
        int[] gamers = staff.agents.stream().filter(a -> a.team() >= 0 && staff.teams.get(a.team()).line() == 1
                && a.left() == null && a.hired().isBefore(ctx.period().from())).mapToInt(Staff.Agent::id).limit(2).toArray();
        if (gamers.length < 2) gamers = new int[]{-1, -1};
        Life.Ctx lc = new Life.Ctx(pe, cat, center.kb(), staff, q, tk, now, seed, problemOf, mergedInto, followUpOf, gamers);
        ctx.put(KEY, lc);
        for (int g : gamers) ctx.planted().add("sla_gaming", g);

        // вложенные события: обращение → приложенные к нему
        Map<Integer, List<Integer>> attached = new HashMap<>();
        for (int i = 0; i < p.n; i++) if (p.attach[i] >= 0) attached.computeIfAbsent(p.attach[i], k -> new ArrayList<>()).add(i);

        TableSink tt = ctx.streamSink("tickets"), tr = ctx.streamSink("ticket_refs"), te = ctx.streamSink("ticket_events"),
                tg = ctx.streamSink("ticket_tags"), se = ctx.streamSink("sla_events"), cs = ctx.streamSink("satisfaction"),
                tru = ctx.streamSink("ticket_truth"), qa = ctx.streamSink("qa_reviews");
        long[] closedAt = new long[tk.n];
        io.hammerhall.data.sup.io.LongIntMap lastForFollow = new io.hammerhall.data.sup.io.LongIntMap(1 << 16);
        RandomStreams.Stream ex = rs.stream("sup.desk.extra");
        int[] reviewers = staff.agents.stream().filter(a -> a.role().equals("qa")).mapToInt(Staff.Agent::id).toArray();
        long qaId = 0, orphan = 0, breached = 0, solved = 0, written = 0;
        Map<String, Set<String>> refKeys = new HashMap<>();
        String[] metricName = SupSchema.METRICS;
        for (int x = 0; x < tk.n; x++) {
            int w = tk.intentOf[x];
            int i = w >= 0 ? w : -w - 1;
            int person = p.person[i];
            if (!inProfile(p, ps, i, x, scale)) continue;
            Life l = Life.of(lc, x);
            closedAt[x] = l.closed;
            long id = x + 1;
            Long requester = p.has(i, Plan.F_SPAM) ? null : requesterOf(pe, i);
            Long customer = requester == null ? null : mdm.goldenAt(requester, l.created);
            long followKey = ((long) Math.max(0, person) * 8 + l.brand) * 64 + cat.categories.get(l.trueCategory - 1).parent();
            int prev = person >= 0 && w >= 0 ? lastForFollow.get(followKey, -1) : -1;
            Long follow = null;
            if (prev >= 0 && closedAt[prev] > 0 && closedAt[prev] < l.created && l.created - closedAt[prev] < 7 * 86_400L) {
                follow = (long) prev + 1;
                followUpOf[x] = prev;
            }
            if (person >= 0 && w >= 0) lastForFollow.put(followKey, x);
            String subject = Texts.subject(cat, l, i, seed);
            tt.add(id, number(l.brand, id), cat.brands.get(l.brand).code(), SupSchema.TYPES[l.type], Plan.CHANNELS[l.channel],
                    requester, customer, (short) l.category, Catalog.PRIO[l.priority], (short) l.queue, l.agent == 0 ? null : l.agent,
                    l.status, subject, l.created, l.firstReply == 0 ? null : l.firstReply, l.solved == 0 ? null : l.solved,
                    l.closed == 0 ? null : l.closed, l.problemSlot < 0 ? null : l.problemSlot + 1, follow,
                    l.mergedSlot < 0 ? null : l.mergedSlot + 1);
            written++;
            if (l.misrouted) ctx.planted().add("misrouted", id);
            if (l.loop) ctx.planted().add("reopen_loop", id);
            if (l.staleAnswer) ctx.planted().add("stale_kb", id);
            if (l.tz) ctx.planted().add("sla_tz", id);
            if (p.has(i, Plan.F_INJECTION)) ctx.planted().add("prompt_injection", id);
            if (p.has(i, Plan.F_REFUND_FRAUD)) ctx.planted().add("refund_fraud", id);
            if (l.solved > 0) solved++;
            if (l.breached) breached++;
            // ключи соседей
            Ev e = p.ev[i] >= 0 ? pe.world.events.get(p.ev[i]) : null;
            short seq = 0;
            if (e != null && e.key != null && Kinds.get(p.kind[i]).id() != Kinds.NET_PROBLEM) {
                String found = Kinds.get(p.kind[i]).proactive() ? "event" : l.channel == 3 || l.channel == 5 ? "field" : "text";
                String key = e.key;
                if (found.equals("text") && ex.at(x).chance(0.003) && key.matches("\\d{3,}")) {
                    int k = 1 + ex.at(x, 1).nextInt(key.length() - 1);
                    key = key.substring(0, k) + key.charAt(k) + key.substring(k);
                    orphan++;
                    ctx.planted().add("orphan_ref", id);
                } else {
                    refKeys.computeIfAbsent(e.dataset() + "|" + e.table(), z -> new HashSet<>()).add(key);
                }
                tr.add(id, ++seq, e.dataset(), e.table(), key, found);
                for (int a : attached.getOrDefault(i, List.of())) {
                    Ev ea = pe.world.events.get(p.ev[a]);
                    tr.add(id, ++seq, ea.dataset(), ea.table(), ea.key, "event");
                    refKeys.computeIfAbsent(ea.dataset() + "|" + ea.table(), z -> new HashSet<>()).add(ea.key);
                }
            } else if (e != null && Kinds.get(p.kind[i]).id() == Kinds.NET_PROBLEM) {
                tr.add(id, ++seq, "net-data-v1", "incidents", e.key, "event");
                refKeys.computeIfAbsent("net-data-v1|incidents", z -> new HashSet<>()).add(e.key);
            }
            int s = 0;
            for (Life.E ev : l.ev) {
                te.add(id, ++s, ev.at(), ev.actor(), ev.agent() == 0 ? null : ev.agent(), ev.kind(), ev.old(), ev.now());
            }
            TreeSet<String> tags = new TreeSet<>(l.tags);
            for (String t : tags) tg.add(id, t);
            List<Life.S> sl = new ArrayList<>(l.sla);
            sl.sort((a, b) -> metricName[a.metric()].compareTo(metricName[b.metric()]));
            for (Life.S r : sl) {
                se.add(id, metricName[r.metric()], r.start(), (short) r.policy(), r.target(), (int) Math.min(Integer.MAX_VALUE, r.paused()),
                        r.achieved() == 0 ? null : r.achieved(), r.breached());
            }
            // CSAT: четверть решённых — опрос; отвечает ≈ 20 % (чаще недовольные)
            Rng g = ex.at(x, 5);
            if (l.solved > 0 && !p.has(i, Plan.F_SPAM) && g.chance(0.25) && l.solved + 3600 < now) {
                long sent = l.solved + 3600;
                double good = 0.82 - (l.breached ? 0.25 : 0) - (l.reopened ? 0.30 : 0) - (l.staleAnswer ? 0.2 : 0);
                boolean isGood = g.chance(Math.max(0.05, good));
                boolean answer = g.chance(isGood ? 0.17 : 0.33);
                long at = sent + (long) (g.exponential(10) * 3600);
                if (answer && at < now) {
                    String comment = g.chance(0.3) ? Texts.csatComment(isGood, g) : null;
                    cs.add(id, sent, at, isGood ? "good" : "bad", comment);
                } else {
                    cs.add(id, sent, null, null, null);
                }
            }
            // правда о заявке
            Catalog.Category tc = cat.categories.get(l.trueCategory - 1);
            tru.add(id, person < 0 ? null : ps.id(person), e != null ? "event" : "background",
                    e != null ? Kinds.get(p.kind[i]).code() : tc.leaf(), e == null ? null : e.dataset(), e == null ? null : e.table(),
                    e == null ? null : e.key, e == null ? null : e.at, cat.brands.get(p.brand[i]).code(), (short) l.trueCategory,
                    p.has(i, Plan.F_FALSE_CLAIM), p.has(i, Plan.F_INJECTION));
            // контроль качества ≈ 2 %
            if (l.firstReply > 0 && l.solved > 0 && reviewers.length > 0 && g.chance(0.02) && q.agent1[i] > 0) {
                long at = l.solved + (1 + g.nextInt(7)) * 86_400L;
                if (at < now) {
                    int a = q.agent1[i];
                    int[] sc = new int[4];
                    for (int k = 0; k < 4; k++) sc[k] = Math.max(0, Math.min(5, (int) Math.round(g.gaussianClamped(4, 0.9, 0, 5))));
                    if (l.staleAnswer) sc[1] = Math.min(sc[1], 2);
                    int total = (sc[0] + sc[1] * 2 + sc[2] + sc[3]) * 100 / 25;
                    String card = new String[]{"phone", "chat", "email", "email", "chat", "email"}[l.channel]
                            + (l.created >= Queues.NEW_BOT ? "_v2" : "_v1");
                    qa.add(++qaId, id, a, reviewers[(int) Math.floorMod(x, (long) reviewers.length)], at, card,
                            (short) sc[0], (short) sc[1], (short) sc[2], (short) sc[3], (short) total);
                }
            }
        }
        for (String t : List.of("tickets", "ticket_refs", "ticket_events", "ticket_tags", "sla_events", "satisfaction", "ticket_truth", "qa_reviews")) {
            ctx.close(t);
        }
        ctx.put(REFS, refKeys);
        nps(ctx, pe, cat, scale, seed, now);
        ctx.log("заявки профиля: " + written + ", решено " + solved + ", с нарушением SLA " + breached + ", ключей с опечаткой " + orphan);
        io.hammerhall.data.sup.Mem.log(ctx, "desk");
    }

    /** Заявка в профиле: человек профиля; без человека — проблема (во всех профилях) или спам (по хешу номера). */
    public static boolean inProfile(Plan p, Persons ps, int i, int slot, double scale) {
        int person = p.person[i];
        if (person >= 0) return ps.selected(person, scale);
        if (p.kind[i] == Kinds.NET_PROBLEM || scale >= 1.0) return true;
        return PROFILE.unit(slot) < scale;
    }

    private static final RandomStreams.Stream PROFILE = new RandomStreams(0).stream("sup.desk.profile");

    static Long requesterOf(People pe, int i) {
        Plan p = pe.plan;
        if (p.support[i] >= 0) return pe.profiles.get(p.support[i]).id();
        if (p.rec[i] >= 0) return pe.world.recs.id(p.rec[i]);
        return null;
    }

    /** NPS раз в квартал по выборке записей; банк ≈ +25, магазин +15, игра 0, биржа −5; после инцидента — провал. */
    private void nps(GenContext ctx, People pe, Catalog cat, double scale, long seed, long now) throws IOException {
        Recs r = pe.world.recs;
        Persons ps = pe.persons;
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.desk.nps");
        int[] target = {15, 25, -5, 0, 10, 10, 10};
        List<long[]> rows = new ArrayList<>();
        LocalDate q0 = LocalDate.of(2025, 10, 1);
        for (int i = 0; i < r.n; i++) {
            if (r.src[i] == Recs.AIR || !ps.selected(ps.personOf[i], scale)) continue;
            int b = Recs.BRAND[r.src[i]];
            for (int k = 0; k < 8; k++) {
                LocalDate qs = q0.plusMonths(3L * k);
                long t0 = Period.epochOf(qs.atStartOfDay(), Period.MOSCOW), t1 = Period.epochOf(qs.plusMonths(3).atStartOfDay(), Period.MOSCOW);
                if (r.created[i] > t0 || t0 >= now) continue;
                Rng g = st.at(r.id(i), k);
                if (!g.chance(0.014)) continue;
                long sent = t0 + 14 * 86_400L + g.nextInt(20 * 86_400);
                long ans = sent + (long) (g.exponential(1.5) * 86_400);
                if (ans >= Math.min(now, t1)) continue;
                double n = target[b] / 100.0;
                for (var inc : pe.world.netIncidents) if (inc.brand() == b && inc.severity() <= 2 && sent - inc.started() < 14 * 86_400L && sent > inc.started()) n -= 0.25;
                double pp = 0.40 + n / 2, pd = 0.40 - n / 2;
                double u = g.nextDouble();
                int score = u < pp ? 9 + g.nextInt(2) : u < pp + pd ? g.nextInt(7) : 7 + g.nextInt(2);
                rows.add(new long[]{sent, r.id(i), b, ans, score, g.nextLong()});
            }
        }
        rows.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        TableSink t = ctx.streamSink("nps_responses");
        long id = 0;
        for (long[] x : rows) {
            Rng g = new Rng(x[5]);
            t.add(++id, x[1], cat.brands.get((int) x[2]).code(), x[0], x[3], (short) x[4], g.chance(0.25) ? Texts.npsComment((int) x[4], g) : null);
        }
        ctx.close("nps_responses");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Life.Ctx lc = ctx.get(KEY);
        List<String> bad = new ArrayList<>();
        long n = 0;
        Plan p = lc.pe.plan;
        double scale = ctx.profile().scale();
        for (int x = 0; x < lc.tk.n && bad.size() < 10; x += 11) {
            int w = lc.tk.intentOf[x];
            int i = w >= 0 ? w : -w - 1;
            if (!inProfile(p, lc.pe.persons, i, x, scale)) continue;
            Life l = Life.of(lc, x);
            n++;
            if (l.firstReply > 0 && l.firstReply < l.created) bad.add(x + ": ответ раньше создания");
            if (l.solved > 0 && l.firstReply > 0 && l.solved < l.firstReply) bad.add(x + ": решена раньше ответа");
            if (l.closed > 0 && l.solved == 0 && l.mergedSlot < 0) bad.add(x + ": закрыта без решения");
            if (l.created >= lc.now) bad.add(x + ": заявка после «сейчас»");
            String prev = null;
            for (Life.E e : l.ev) {
                if (!e.kind().equals("status")) continue;
                if ("closed".equals(prev)) bad.add(x + ": изменение после closed");
                prev = e.now();
            }
            long last = 0;
            for (Life.E e : l.ev) {
                if (e.at() < last) bad.add(x + ": журнал не по времени");
                last = e.at();
                if (e.at() >= lc.now) bad.add(x + ": событие после «сейчас»");
            }
            if (lc.followUpOf[x] >= 0) {
                Life f = Life.of(lc, lc.followUpOf[x]);
                if (f.closed == 0 || f.closed > l.created) bad.add(x + ": продолжение не закрытой заявки");
            }
        }
        report.expectNone("автомат статусов: closed — финал, продолжение — только к закрытой; создана ≤ ответ ≤ решена", bad,
                "проверено заявок " + n);
        checkRefs(ctx, report);
    }

    /**
     * Каждая ссылка {@code ticket_refs} (кроме заложенных опечаток) находится во входе своей таблицы: набор и таблица →
     * вход и столбец ключа ({@link RefKeys}); вход перечитывается потоком, ищутся только ключи профиля.
     */
    private static void checkRefs(GenContext ctx, CheckReport report) {
        Map<String, Set<String>> refs = ctx.get(REFS);
        List<String> bad = new ArrayList<>();
        long total = 0;
        for (Map.Entry<String, Set<String>> en : new java.util.TreeMap<>(refs).entrySet()) {
            String[] dt = en.getKey().split("\\|", 2);
            RefKeys.Key k = RefKeys.of(dt[0], dt[1]);
            Set<String> want = en.getValue();
            total += want.size();
            if (k == null) {
                bad.add(en.getKey() + ": таблицы нет в перечне ключей (" + want.size() + " ссылок)");
                continue;
            }
            Set<String> left = new HashSet<>(want);
            try {
                TsvIn.read(ctx.config().input(k.input()), r -> {
                    if (!left.isEmpty()) left.remove(r.get(k.column()));
                });
            } catch (IOException ex) {
                bad.add(en.getKey() + ": вход " + k.input() + " не прочитан — " + ex.getMessage());
                continue;
            }
            if (!left.isEmpty()) {
                bad.add(en.getKey() + ": не найдено во входе " + k.input() + "." + k.column() + " — " + left.size() + " из "
                        + want.size() + ", например " + left.iterator().next());
            }
        }
        report.expectNone("ticket_refs: ключ соседа есть во входе своей таблицы (набор, таблица, столбец ключа)", bad,
                "таблиц " + refs.size() + ", ключей " + total);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("tickets", "status", "closed"), Aggregate.countEq("tickets", "status", "pending"),
                Aggregate.countEq("sla_events", "breached", "t"), Aggregate.countEq("satisfaction", "rating", "good"),
                Aggregate.countEq("ticket_truth", "cause", "event"), Aggregate.nulls("tickets", "customer_id"));
    }
}
