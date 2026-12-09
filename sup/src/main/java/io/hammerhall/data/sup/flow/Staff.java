package io.hammerhall.data.sup.flow;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.people.People;
import io.hammerhall.data.sup.world.Persons;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Планирование штата (WFM): прогноз нагрузки по очередям × 15 минут (по обращениям всего мира) → Erlang C (80 % за
 * 20 с у звонков и чатов; почта — по часам работы) → нужно операторов по группам навыков → штат с наймом волнами
 * (перед ноябрём) и текучестью ≈ 35 % в год → смены на каждый день (и на 2 недели после «сейчас»). Новички — медленнее
 * (× 1,4 первый месяц). Штат — по прогнозу (±10 %), праздники 31.12–08.01 — штат −30 %.
 */
public final class Staff {
    /** Группа навыков: очереди, площадки, ночная смена — у Новосибирска. */
    public record Team(int id, String code, int brand, int line, int[] queues, boolean live, boolean en) {
    }

    public record Agent(int id, String tab, String first, String lastInitial, String role, int site, int line, String languages,
                        LocalDate hired, LocalDate left, int team) {
        public String display() {
            return first + " " + lastInitial + ".";
        }
    }

    /** Смена: оператор, плановые начало и конец, факт (0 — неявка или план), перерыв, минут. */
    public record Shift(long id, int agent, long plannedStart, long plannedEnd, long actualStart, long actualEnd, int breakMin,
                        String status) {
    }

    public static final int INTERVAL = 900;
    /** Время обработки, с: звонок (разговор + удержание + постобработка), чат (с учётом 2–3 диалогов сразу), заявка. */
    public static final double AHT_CALL = 6 * 60 + 25 + 90, AHT_CHAT = 12 * 60 / 2.4, AHT_TICKET = 11 * 60;
    public static final double SHRINK = 0.32, ATTRITION = 0.35;

    public final List<Team> teams = new ArrayList<>();
    public final int[] teamOfQueue;
    public final List<Agent> agents = new ArrayList<>();
    public final List<Shift> shifts = new ArrayList<>();
    /** Прогноз и нужно операторов: очередь × интервал (живые очереди). */
    public final Map<Integer, float[]> forecast = new TreeMap<>();
    public final Map<Integer, short[]> required = new TreeMap<>();
    public final long t0, tEnd, now;
    public final int nIntervals;
    /** Смены по оператору — индексы в {@link #shifts}. */
    public int[][] shiftsOfAgent;

    public Staff(People pe, Catalog cat, long seed, LocalDate from, LocalDate to, long now) {
        this.t0 = Period.epochOf(from.atStartOfDay(), Period.MOSCOW);
        this.tEnd = Period.epochOf(to.plusDays(1).atStartOfDay(), Period.MOSCOW);
        this.now = now;
        this.nIntervals = (int) ((tEnd - t0) / INTERVAL);
        teamOfQueue = new int[cat.queues.size() + 1];
        teams(cat);
        load(pe, cat);
        roster(pe, cat, seed, from, to);
        shifts(cat, seed, from, to);
        index();
    }

    private int[][] teamShifts;
    private long[][] teamStarts;

    private void index() {
        List<List<Integer>> by = new ArrayList<>();
        for (int t = 0; t < teams.size(); t++) by.add(new ArrayList<>());
        for (int k = 0; k < shifts.size(); k++) {
            Shift sh = shifts.get(k);
            Agent a = agents.get(sh.agent() - 1);
            if (a.team() >= 0 && sh.status().equals("worked")) by.get(a.team()).add(k);
        }
        teamShifts = new int[teams.size()][];
        teamStarts = new long[teams.size()][];
        for (int t = 0; t < teams.size(); t++) {
            List<Integer> l = by.get(t);
            l.sort((x, y) -> Long.compare(shifts.get(x).actualStart(), shifts.get(y).actualStart()));
            teamShifts[t] = l.stream().mapToInt(Integer::intValue).toArray();
            teamStarts[t] = new long[teamShifts[t].length];
            for (int k = 0; k < teamShifts[t].length; k++) teamStarts[t][k] = shifts.get(teamShifts[t][k]).actualStart();
        }
    }

    /**
     * Оператор группы {@code team} на смене в момент {@code t} или позже: {оператор, момент}. Среди идущих смен — по
     * хешу; нет идущих — первая следующая смена (через минуту после её начала); нет вовсе — {0, t}.
     */
    public long[] onShift(int team, long t, long hash) {
        long[] st = teamStarts[team];
        int[] sh = teamShifts[team];
        int hi = java.util.Arrays.binarySearch(st, t);
        if (hi < 0) hi = -hi - 2;
        int found = 0;
        int[] cand = new int[64];
        for (int k = hi; k >= 0 && k > hi - 400 && found < cand.length; k--) {
            Shift s = shifts.get(sh[k]);
            if (s.actualEnd() > t + 600 && s.actualStart() <= t) cand[found++] = sh[k];
        }
        if (found > 0) {
            Shift s = shifts.get(cand[(int) Math.floorMod(hash, (long) found)]);
            return new long[]{s.agent(), t};
        }
        int next = hi + 1;
        if (next < sh.length) {
            Shift s = shifts.get(sh[next]);
            return new long[]{s.agent(), s.actualStart() + 60};
        }
        return new long[]{0, t};
    }

    private void teams(Catalog cat) {
        for (Catalog.Brand b : cat.brands) {
            if (b.partner()) continue;
            team(cat, b.code() + "_voice", b.idx(), 1, true, false, b.code() + "_phone", b.code() + "_chat", b.code() + "_messenger", b.code() + "_app");
            team(cat, b.code() + "_digital", b.idx(), 1, false, false, b.code() + "_email", b.code() + "_form");
        }
        team(cat, "vigrid_en", 3, 1, true, true, "vigrid_chat_en", "vigrid_email_en", "vigrid_app_en");
        team(cat, "kremen_l2", 0, 2, false, false, "kremen_l2_returns", "kremen_legal");
        team(cat, "draupnir_l2", 1, 2, false, false, "draupnir_l2_disputes", "draupnir_legal");
        team(cat, "draupnir_fraud", 1, 2, true, false, "draupnir_l2_fraud");
        team(cat, "grotti_l2", 2, 2, true, false, "grotti_l2_p2p", "grotti_l2_kyc");
        team(cat, "vigrid_l2", 3, 2, false, false, "vigrid_l2_appeals");
        team(cat, "odin_l2", 4, 2, false, false, "odin_l2_settlements");
        List<String> pd = new ArrayList<>();
        for (Catalog.Brand b : cat.brands) if (!b.partner()) pd.add(b.code() + "_pd");
        team(cat, "legal_pd", -1, 2, false, false, pd.toArray(new String[0]));
        team(cat, "l3", 7, 3, false, false, "hvergelmir_l3_problems");
    }

    private void team(Catalog cat, String code, int brand, int line, boolean live, boolean en, String... queues) {
        int[] q = new int[queues.length];
        for (int i = 0; i < q.length; i++) {
            q[i] = cat.queue(queues[i]).id();
            teamOfQueue[q[i]] = teams.size();
        }
        teams.add(new Team(teams.size(), code, brand, line, q, live, en));
    }

    // ---------------------------------------------------------------- нагрузка

    /** Работа группы по часам (часы операторов), без живых очередей — почта и заявки. */
    double[][] teamHours;

    private void load(People pe, Catalog cat) {
        Plan p = pe.plan;
        int hours = nIntervals / 4;
        teamHours = new double[teams.size()][hours];
        float[][] arr = new float[cat.queues.size() + 1][];
        for (Catalog.Queue q : cat.queues) if (q.live()) arr[q.id()] = new float[nIntervals];
        for (int i = 0; i < p.n; i++) {
            if (p.attach[i] >= 0) continue;
            int iv = (int) ((p.at[i] - t0) / INTERVAL);
            if (iv < 0 || iv >= nIntervals) continue;
            Catalog.Category c = cat.categories.get(p.cat[i] - 1);
            String lang = pe.world.recs.en.length > 0 && p.rec[i] >= 0 && pe.world.recs.en[p.rec[i]] == 1 ? "en" : "ru";
            Catalog.Queue l1 = cat.l1(p.brand[i], Plan.CHANNELS[p.channel[i]], lang);
            if (l1.live()) arr[l1.id()][iv] += 1;
            else teamHours[teamOfQueue[l1.id()]][iv / 4] += AHT_TICKET / 3600.0;
            if (!c.route().equals("l1")) {
                Catalog.Queue q2 = cat.queues.get(c.queue() - 1);
                int h = Math.min(hours - 1, iv / 4 + 2);
                teamHours[teamOfQueue[q2.id()]][h] += 2 * AHT_TICKET / 3600.0;
            }
        }
        // прогноз: среднее того же дня недели и часа за 4 прошлые недели × тренд (без знания о всплесках)
        for (Catalog.Queue q : cat.queues) {
            if (!q.live()) continue;
            float[] a = arr[q.id()];
            float[] f = new float[nIntervals];
            int week = 7 * 96;
            for (int i = 0; i < nIntervals; i++) {
                double s = 0;
                int k = 0;
                for (int w = 1; w <= 4; w++) {
                    int j = i - w * week;
                    if (j >= 0) {
                        s += a[j];
                        k++;
                    }
                }
                f[i] = k == 0 ? a[i] : (float) (s / k);
            }
            forecast.put(q.id(), f);
            double aht = q.channel().equals("phone") ? AHT_CALL : AHT_CHAT;
            short[] req = new short[nIntervals];
            for (int i = 0; i < nIntervals; i++) req[i] = (short) erlangAgents(f[i] * 1.0, aht);
            required.put(q.id(), req);
            Team t = teams.get(teamOfQueue[q.id()]);
            for (int i = 0; i < nIntervals; i++) teamHours[t.id()][i / 4] += req[i] * 0.25;
        }
    }

    /** Нужно операторов по Erlang C: доля принятых за 20 с ≥ 80 % (поступлений за 15 минут, время обработки, с). */
    public static int erlangAgents(double arrivals, double aht) {
        if (arrivals <= 0.05) return arrivals > 0 ? 1 : 0;
        double lambda = arrivals / INTERVAL, a = lambda * aht;
        int n = Math.max(1, (int) Math.ceil(a));
        for (; n < 2000; n++) {
            if (serviceLevel(n, a, aht, 20) >= 0.8) return n;
        }
        return n;
    }

    /** Доля принятых за {@code t} секунд при {@code n} операторах и нагрузке {@code a} Эрланг. */
    public static double serviceLevel(int n, double a, double aht, double t) {
        if (n <= a) return 0;
        // Erlang C через рекуррентный Erlang B
        double b = 1;
        for (int k = 1; k <= n; k++) b = a * b / (k + a * b);
        double c = n * b / (n - a * (1 - b));
        return 1 - c * Math.exp(-(n - a) * t / aht);
    }

    // ---------------------------------------------------------------- штат

    private static final String[] FIRST_M = {"Алексей", "Андрей", "Артём", "Владимир", "Дмитрий", "Евгений", "Иван", "Игорь",
            "Кирилл", "Максим", "Михаил", "Никита", "Николай", "Павел", "Роман", "Сергей", "Тимур", "Ильдар", "Руслан", "Егор"};
    private static final String[] FIRST_F = {"Анна", "Алина", "Валерия", "Дарья", "Екатерина", "Елена", "Ирина", "Ксения",
            "Мария", "Наталья", "Ольга", "Полина", "София", "Татьяна", "Юлия", "Гульнара", "Диляра", "Вероника", "Алёна", "Яна"};
    private static final String INITIALS = "АБВГДЕЖЗИКЛМНОПРСТУФХЦЧШЮЯ";

    private void roster(People pe, Catalog cat, long seed, LocalDate from, LocalDate to) {
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.staff.roster");
        int days = (int) (to.toEpochDay() - from.toEpochDay()) + 1;
        record Hire(LocalDate hired, LocalDate left, int team, String role, int line, long key) {
        }
        List<Hire> hires = new ArrayList<>();
        for (Team t : teams) {
            // нужно штата по дням: часы группы × (1 + потери) / 7,5 ч в смене × 7/5
            double[] need = new double[days];
            for (int d = 0; d < days; d++) {
                double h = 0;
                for (int k = 0; k < 24 && d * 24 + k < teamHours[t.id()].length; k++) h += teamHours[t.id()][d * 24 + k];
                need[d] = h * (1 + SHRINK) / 7.5 * 7 / 5;
            }
            // сглаживание: максимум скользящего месяца
            double[] head = new double[days];
            for (int d = 0; d < days; d++) {
                double m = 0;
                for (int k = Math.max(0, d - 14); k < Math.min(days, d + 15); k++) m = Math.max(m, need[k]);
                head[d] = Math.max(2, m * 1.05);
            }
            Rng r = st.at(t.id());
            List<Hire> active = new ArrayList<>();
            int initial = (int) Math.ceil(head[0]);
            for (int i = 0; i < initial; i++) {
                LocalDate h = from.minusDays(30 + (long) (r.exponential(500)));
                active.add(new Hire(h, null, t.id(), role(r, t), t.line(), r.nextLong()));
            }
            List<Hire> done = new ArrayList<>();
            for (int d = 0; d < days; d++) {
                LocalDate day = from.plusDays(d);
                // текучесть: каждый день — вероятность ухода (новички уходят чаще)
                for (int i = active.size() - 1; i >= 0; i--) {
                    Hire h = active.get(i);
                    long tenure = day.toEpochDay() - h.hired().toEpochDay();
                    double p = ATTRITION / 365 * (tenure < 120 ? 1.8 : 0.8);
                    if (st.at(h.key(), day.toEpochDay()).nextDouble() < p) {
                        done.add(new Hire(h.hired(), day, h.team(), h.role(), h.line(), h.key()));
                        active.remove(i);
                    }
                }
                // найм: волнами — к 1-му и 15-му числу, перед ноябрём — с запасом
                int dom = day.getDayOfMonth();
                if (dom == 1 || dom == 15) {
                    double target = 0;
                    for (int k = d; k < Math.min(days, d + 30); k++) target = Math.max(target, head[k]);
                    if (day.getMonthValue() == 10) target *= 1.15;
                    int gap = (int) Math.ceil(target - active.size());
                    for (int i = 0; i < gap; i++) active.add(new Hire(day, null, t.id(), role(r, t), t.line(), r.nextLong()));
                }
            }
            done.addAll(active);
            hires.addAll(done);
        }
        // стюарды единого клиента и контроль качества — небольшие группы на весь срок
        Rng r = st.at(999);
        for (int i = 0; i < 12; i++) hires.add(new Hire(from.minusDays(100 + r.nextInt(700)), null, -1, "steward", 2, r.nextLong()));
        for (int i = 0; i < 10; i++) hires.add(new Hire(from.minusDays(100 + r.nextInt(700)), null, -1, "qa", 2, r.nextLong()));
        // id — по моменту найма (затем по ключу)
        hires.sort((a, b) -> {
            int c = a.hired().compareTo(b.hired());
            return c != 0 ? c : Long.compare(a.key(), b.key());
        });
        int id = 0;
        for (Hire h : hires) {
            id++;
            Rng ar = st.at(h.key());
            boolean f = ar.chance(0.62);
            String first = f ? FIRST_F[ar.nextInt(FIRST_F.length)] : FIRST_M[ar.nextInt(FIRST_M.length)];
            String init = String.valueOf(INITIALS.charAt(ar.nextInt(INITIALS.length())));
            int site;
            Team t = h.team() >= 0 ? teams.get(h.team()) : null;
            if (t == null || t.line() >= 2) site = t != null && t.code().equals("grotti_l2") && ar.chance(0.5) ? 3 : 1;
            else site = 1 + ar.weighted(new double[]{0.30, 0.25, 0.30, 0.15});
            String langs = t != null && t.en() ? "ru,en" : ar.chance(0.08) ? "ru,en" : "ru";
            agents.add(new Agent(id, String.format("FS-%05d", 120 + id), first, init, h.role(), site, h.line(), langs,
                    h.hired(), h.left(), h.team()));
        }
    }

    private static String role(Rng r, Team t) {
        if (t.code().equals("legal_pd") && r.chance(0.5)) return "legal";
        double u = r.nextDouble();
        return u < 0.06 ? "lead" : u < 0.22 ? "senior" : "agent";
    }

    // ---------------------------------------------------------------- смены

    private void shifts(Catalog cat, long seed, LocalDate from, LocalDate to) {
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.staff.shifts");
        int days = (int) (to.toEpochDay() - from.toEpochDay()) + 1;
        LocalDate nowDay = Period.localDate(now, Period.MOSCOW);
        LocalDate planTo = nowDay.plusDays(14);
        List<List<Integer>> byTeam = new ArrayList<>();
        for (int i = 0; i < teams.size(); i++) byTeam.add(new ArrayList<>());
        for (Agent a : agents) if (a.team() >= 0) byTeam.get(a.team()).add(a.id() - 1);
        List<long[]> raw = new ArrayList<>();
        int[] lastWork = new int[agents.size()];
        int[] streak = new int[agents.size()];
        long[] lastEnd = new long[agents.size()];
        Arrays.fill(lastWork, Integer.MIN_VALUE);
        for (int d = 0; d < days; d++) {
            LocalDate day = from.plusDays(d);
            if (day.isAfter(planTo)) break;
            boolean holiday = (day.getMonthValue() == 12 && day.getDayOfMonth() == 31) || (day.getMonthValue() == 1 && day.getDayOfMonth() <= 8);
            long mid = Period.epochOf(day.atStartOfDay(), Period.MOSCOW);
            for (Team t : teams) {
                double[] need = new double[24];
                for (int h = 0; h < 24; h++) {
                    int idx = d * 24 + h;
                    double v = idx < teamHours[t.id()].length ? teamHours[t.id()][idx] : 0;
                    double noise = 1 + 0.1 * (st.at(t.id(), day.toEpochDay(), h).nextDouble() * 2 - 1);
                    need[h] = v * (1 + SHRINK * 0.5) * noise * (holiday ? 0.7 : 1.0);
                }
                if (!t.live() && t.line() >= 2) {
                    // 2-я линия и юристы — в часах календаря (рабочие дни)
                    boolean work = !io.hammerhall.data.sup.center.CenterModule.workingDay(day);
                    for (int h = 0; h < 24; h++) need[h] = work ? 0 : h >= 8 && h < 20 ? Math.max(need[h], 1) : 0;
                } else if (!t.live()) {
                    for (int h = 0; h < 24; h++) need[h] = Math.max(need[h], h >= 8 && h < 22 ? 1 : 0);
                } else {
                    for (int h = 0; h < 24; h++) need[h] = Math.max(need[h], 1);
                }
                // жадное покрытие: смена 8 ч (ночь — 12 ч) с первого часа с недостачей
                double[] cover = new double[24];
                List<Integer> pool = byTeam.get(t.id());
                int rot = Math.floorMod(day.toEpochDay() * 7 + t.id(), Math.max(1, pool.size()));
                int used = 0;
                boolean[] taken = new boolean[pool.size()];
                for (int h = 0; h < 24; h++) {
                    while (cover[h] < need[h] - 0.25) {
                        int len = h >= 20 || h < 6 ? 12 : 8;
                        int start = h;
                        long psStart = mid + start * 3600L;
                        int ag = -1;
                        for (int k = 0; k < pool.size(); k++) {
                            int cand = pool.get((rot + used + k) % pool.size());
                            Agent a = agents.get(cand);
                            if (taken[(rot + used + k) % pool.size()]) continue;
                            if (a.hired().isAfter(day) || (a.left() != null && !a.left().isAfter(day))) continue;
                            if (lastWork[cand] == d - 1 && streak[cand] >= 5) continue;
                            if (lastWork[cand] == d) continue;
                            if (psStart < lastEnd[cand] + 11 * 3600L) continue;
                            ag = cand;
                            taken[(rot + used + k) % pool.size()] = true;
                            break;
                        }
                        if (ag < 0) break;
                        used++;
                        streak[ag] = lastWork[ag] == d - 1 ? streak[ag] + 1 : 1;
                        lastWork[ag] = d;
                        for (int k = start; k < Math.min(24, start + len); k++) cover[k] += 1;
                        long ps = mid + start * 3600L, pe2 = ps + len * 3600L;
                        lastEnd[ag] = pe2;
                        raw.add(new long[]{ps, ag, pe2});
                    }
                }
            }
            // стюарды и контроль качества — рабочие дни 09–18
            if (io.hammerhall.data.sup.center.CenterModule.workingDay(day)) {
                for (Agent a : agents) {
                    if (a.team() >= 0 || a.hired().isAfter(day) || (a.left() != null && !a.left().isAfter(day))) continue;
                    raw.add(new long[]{mid + 9 * 3600L, a.id() - 1, mid + 18 * 3600L});
                }
            }
        }
        raw.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        long sid = 0;
        List<List<Integer>> per = new ArrayList<>();
        for (int i = 0; i < agents.size(); i++) per.add(new ArrayList<>());
        for (long[] s : raw) {
            sid++;
            Rng r = st.at(sid, s[1]);
            long ps = s[0], pe2 = s[2];
            int br = (int) ((pe2 - ps) / 3600) >= 12 ? 90 : 60;
            String status;
            long as = 0, ae = 0;
            if (ps >= now) {
                status = "planned";
            } else if (r.chance(0.03)) {
                status = "no_show";
            } else {
                status = "worked";
                as = ps - 300 + r.nextInt(900);
                ae = pe2 - 300 + r.nextInt(1200);
                if (ae > now) ae = Math.max(as + 60, now);
            }
            per.get((int) s[1]).add(shifts.size());
            shifts.add(new Shift(sid, (int) s[1] + 1, ps, pe2, as, ae, br, status));
        }
        shiftsOfAgent = new int[agents.size()][];
        for (int i = 0; i < agents.size(); i++) shiftsOfAgent[i] = per.get(i).stream().mapToInt(Integer::intValue).toArray();
    }

    /** Операторы группы, работающие (смена идёт) в момент {@code t}: индексы смен. */
    public Team teamOf(int queueId) {
        return teams.get(teamOfQueue[queueId]);
    }

    /** Повод взять людей профиля: всего людей. */
    public static int persons(Persons ps) {
        return ps.n;
    }
}
