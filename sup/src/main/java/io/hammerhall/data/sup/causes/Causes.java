package io.hammerhall.data.sup.causes;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.world.Persons;
import io.hammerhall.data.sup.world.Recs;
import io.hammerhall.data.sup.world.World;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Поводы обращений: событие соседа (решение «обратится» принято при разборе по доле вида) → задержка → канал;
 * несколько событий одного человека у бренда за трое суток — одна заявка; сверх того — фон (вопросы и «как сделать»,
 * смена контактов, запросы ПД, жалобы, спам), чаще у того, кто активнее у соседа. Доли брендов — по каталогу (≈ 5,1 млн
 * заявок в {@code full}).
 */
public final class Causes {
    /** Обращений всего мира в {@code full}: заявки (≈ 5,1 млн при масштабе × 1,5) и чаты, решённые ботом. */
    public static final long TOTAL = 5_650_000L;
    /** Доля людей, приславших запрос о своих данных; из них — об удалении. */
    static final double PD_SHARE = 0.003, PD_DELETE = 0.3;

    private Causes() {
    }

    /** Итог: обращения и даты обезличивания записей (запрос на удаление). */
    public record Result(Plan plan, Map<Integer, Long> anonymized, Map<String, Long> stats) {
    }

    public static Result plan(World w, Persons ps, Catalog cat, long seed) {
        Recs r = w.recs;
        RandomStreams rs = new RandomStreams(seed);
        RandomStreams.Stream chSt = rs.stream("sup.causes.channel"), delaySt = rs.stream("sup.causes.delay"),
                bgSt = rs.stream("sup.causes.background"), tSt = rs.stream("sup.causes.time");
        Plan p = new Plan();
        Map<String, Long> stats = new java.util.TreeMap<>();
        long from = w.from(), now = w.now();
        long[] perBrand = new long[cat.brands.size()];

        // ---- события соседей
        for (int e = 0; e < w.events.size(); e++) {
            Ev v = w.events.get(e);
            Kinds.Kind k = v.k();
            int brand = v.brand >= 0 ? v.brand : cat.brandIdx.get(k.brand());
            Catalog.Category c = cat.category(cat.brands.get(brand).code(), v.category());
            Rng d = delaySt.at(e, RandomStreams.fnv64(v.key));
            long t = v.at + (long) (60 * (k.delayMin() + d.nextDouble() * (k.delayMax() - k.delayMin())));
            if (k.id() == Kinds.STO_LATE && v.until > 0 && t >= v.until) continue;
            if (t < from || t >= now) continue;
            int person = v.rec < 0 ? -1 : ps.personOf[v.rec];
            int ch = k.id() == Kinds.NET_PROBLEM ? 2 : channel(k.chan(), person < 0 ? 1985 : year(ps, person), brand, t, from, now, chSt.at(e));
            int type = typeIdx(k.type());
            int i = p.add(person, v.rec, brand, c.id(), t, ch, k.id(), e, c.priority(), type);
            if (k.id() == Kinds.STO_RETURN_REJECTED && v.flag == 1) p.cat[i] = (short) cat.category("kremen", "returns.claim").id();
            perBrand[brand]++;
        }
        stats.put("intents.events", (long) p.n);

        // ---- смена контактов и запросы ПД — от людей
        Map<Integer, Long> anonymized = new HashMap<>();
        RandomStreams.Stream pdSt = rs.stream("sup.causes.pd");
        int fromDay = (int) w.config().period().from().toEpochDay();
        for (int pi = 0; pi < ps.n; pi++) {
            Rng pr = pdSt.at(ps.id(pi));
            int change = ps.boxChangeAfter(pi, fromDay);
            for (int q = ps.recStart[pi]; q < ps.recStart[pi + 1]; q++) {
                int rec = ps.recList[q];
                int b = Recs.BRAND[r.src[rec]];
                if (b < 0 || r.src[rec] == Recs.AIR) continue;
                if (change != Integer.MAX_VALUE && r.created[rec] < change * 86_400L && pr.chance(0.35)) {
                    long t = change * 86_400L + (long) (pr.exponential(30) * 86_400);
                    if (t >= from && t < now) {
                        Catalog.Category c = cat.category(cat.brands.get(b).code(), "account.contacts");
                        long at = t + hour(pr, 2);
                        int ch = pr.chance(0.6) ? 2 : 3;
                        if (at < now) {
                            p.add(pi, rec, b, c.id(), at, ch, Kinds.BG, -1, c.priority(), 0);
                            perBrand[b]++;
                        }
                    }
                }
                if (pr.chance(PD_SHARE)) {
                    long t = Math.max(from, r.created[rec]) + (long) (pr.nextDouble() * (now - Math.max(from, r.created[rec])));
                    boolean del = pr.chance(PD_DELETE);
                    // запись, заведённая после «сейчас», запроса ещё не прислала
                    if (r.created[rec] >= now || t >= now) continue;
                    Catalog.Category c = cat.category(cat.brands.get(b).code(), del ? "account.delete" : "account.pd");
                    p.add(pi, rec, b, c.id(), t, 2, Kinds.BG, -1, c.priority(), 3);
                    perBrand[b]++;
                    if (del) anonymized.put(rec, t + 14 * 86_400L + pr.nextInt(5 * 86_400));
                }
            }
        }
        stats.put("intents.people", (long) p.n - stats.get("intents.events"));

        // ---- фон: по брендам до доли каталога, по записям — по весу активности
        double[] target = new double[cat.brands.size()];
        for (Catalog.Brand b : cat.brands) target[b.idx()] = TOTAL * b.share();
        double[] bgNeed = new double[cat.brands.size()];
        for (int b = 0; b < bgNeed.length; b++) bgNeed[b] = Math.max(0.12 * target[b], target[b] - perBrand[b]);
        double[] weightSum = new double[cat.brands.size()];
        float[] wgt = new float[r.n];
        for (int i = 0; i < r.n; i++) {
            int b = Recs.BRAND[r.src[i]];
            if (b < 0 || r.src[i] == Recs.AIR) continue;
            Rng g = bgSt.at(r.id(i));
            double span = Math.max(0, now - Math.max(from, r.created[i])) / (730.0 * 86_400);
            double wv = span * Math.sqrt(1 + r.activity[i]) * Math.exp(1.1 * g.gaussian());
            wgt[i] = (float) wv;
            weightSum[b] += wv;
        }
        List<List<double[]>> bgCats = backgroundCategories(cat);
        for (int i = 0; i < r.n; i++) {
            if (wgt[i] <= 0) continue;
            int b = Recs.BRAND[r.src[i]];
            Rng g = bgSt.at(r.id(i), 1);
            double lambda = bgNeed[b] * wgt[i] / weightSum[b];
            int k = g.poisson(lambda);
            long lo = Math.max(from, r.created[i]);
            for (int j = 0; j < k; j++) {
                long t = time(b, lo, now, tSt.at(r.id(i), j));
                List<double[]> cs = bgCats.get(b);
                int ci = pickCum(cs, g.nextDouble());
                Catalog.Category c = cat.categories.get((int) cs.get(ci)[0] - 1);
                int person = ps.personOf[i];
                int ch = channel(new double[]{0.76, 0.30, 0.28, 0.10, 0.04, 0.04}, year(ps, person), b, t, from, now, chSt.at(r.id(i), j + 100));
                int pi2 = p.add(person, i, b, c.id(), t, ch, Kinds.BG, -1, c.priority(), c.leaf().equals("complaint") ? 1 : 0);
                if (c.leaf().equals("autoreply")) p.flags[pi2] |= Plan.F_AUTOREPLY;
            }
        }
        // спам: ≈ 2 % почты, без человека
        RandomStreams.Stream spamSt = rs.stream("sup.causes.spam");
        long emails = 0;
        for (int i = 0; i < p.n; i++) if (p.channel[i] == 2) emails++;
        long spam = Math.round(emails * 0.02);
        for (long s = 0; s < spam; s++) {
            Rng g = spamSt.at(s);
            int b = g.nextInt(7);
            Catalog.Category c = cat.category(cat.brands.get(b).code(), "other.spam");
            int i = p.add(-1, -1, b, c.id(), from + (long) (g.nextDouble() * (now - from)), 2, Kinds.BG, -1, c.priority(), 0);
            p.flags[i] |= Plan.F_SPAM;
        }
        stats.put("intents.background", (long) p.n - stats.get("intents.events") - stats.get("intents.people") - spam);
        stats.put("intents.spam", spam);

        // ---- порядок: по моменту, затем по человеку и поводу
        // по моменту, затем по порядку добавления (события, люди, фон, спам) — упаковка без объектов
        long[] packed = new long[p.n];
        for (int i = 0; i < p.n; i++) packed[i] = (p.at[i] << 24) | i;
        Arrays.sort(packed);
        int[] order = new int[p.n];
        for (int i = 0; i < p.n; i++) order[i] = (int) (packed[i] & 0xffffff);
        p.permute(order);

        // ---- несколько событий одного человека у бренда за трое суток — одна заявка
        Map<Long, Integer> open = new HashMap<>();
        long attached = 0;
        for (int i = 0; i < p.n; i++) {
            if (p.ev[i] < 0 || p.person[i] < 0 || Kinds.get(p.kind[i]).proactive()) continue;
            long key = (long) p.person[i] * 16 + p.brand[i];
            Integer prev = open.get(key);
            if (prev != null && p.at[i] - p.at[prev] < 3 * 86_400L && p.ev[prev] >= 0) {
                p.attach[i] = prev;
                attached++;
            } else {
                open.put(key, i);
            }
        }
        stats.put("intents.attached", attached);
        stats.put("intents.total", (long) p.n);
        for (int b = 0; b < perBrand.length; b++) stats.put("intents.events_brand." + cat.brands.get(b).code(), perBrand[b]);
        return new Result(p, anonymized, stats);
    }

    static int year(Persons ps, int person) {
        return LocalDate.ofEpochDay(ps.bday[person]).getYear();
    }

    /** Тип заявки по коду вида. */
    static int typeIdx(String t) {
        return switch (t) {
            case "incident" -> 1;
            case "problem" -> 2;
            case "task" -> 3;
            default -> 0;
        };
    }

    /**
     * Канал: веса вида, возраст (старшие — чаще звонят), игра — без телефона, телефон за окно — 35 → 25 % (доля
     * звонков падает к концу окна).
     */
    static int channel(double[] chan, int birthYear, int brand, long t, long from, long now, Rng r) {
        double[] w = chan.clone();
        double x = (t - from) / (double) (now - from);
        w[0] *= 1.0 - 0.5 * x;
        w[1] *= 1.0 + 0.3 * x;
        int age = 2026 - birthYear;
        if (age > 55) w[0] *= 1.8;
        else if (age < 30) {
            w[0] *= 0.6;
            w[4] *= 1.6;
        }
        if (brand == 3) w[0] *= 0.05;
        return r.weighted(w);
    }

    /** Темы фона бренда: накопленные веса (Зипф по перемешанному порядку; темы событий — реже). */
    static List<List<double[]>> backgroundCategories(Catalog cat) {
        java.util.Set<String> eventCats = new java.util.HashSet<>();
        for (Kinds.Kind k : Kinds.ALL) if (k.category() != null) eventCats.add(k.brand() + "/" + k.category());
        List<List<double[]>> out = new ArrayList<>();
        RandomStreams.Stream st = new RandomStreams(20261207L).stream("sup.causes.zipf");
        for (Catalog.Brand b : cat.brands) {
            List<Catalog.Category> leaves = new ArrayList<>();
            for (Catalog.Category c : cat.categories) {
                if (c.brand() != b.idx() || c.parent() < 0) continue;
                String l = c.leaf();
                if (l.equals("pd") || l.equals("delete") || l.equals("spam") || c.route().equals("l3")) continue;
                leaves.add(c);
            }
            Rng r = st.at(b.idx());
            List<Catalog.Category> sh = new ArrayList<>(leaves);
            r.shuffle(sh);
            List<double[]> cum = new ArrayList<>();
            double s = 0;
            for (int i = 0; i < sh.size(); i++) {
                Catalog.Category c = sh.get(i);
                double wv = 1.0 / Math.pow(i + 1, 1.15);
                if (eventCats.contains(b.code() + "/" + c.code())) wv *= 0.25;
                if (c.leaf().equals("autoreply")) wv = 0.004;
                s += wv;
                cum.add(new double[]{c.id(), s});
            }
            for (double[] c : cum) c[1] /= s;
            out.add(cum);
        }
        return out;
    }

    static int pickCum(List<double[]> cum, double u) {
        for (int i = 0; i < cum.size(); i++) if (u < cum.get(i)[1]) return i;
        return cum.size() - 1;
    }

    /** Вес дня бренда: неделя, распродажи и январь у магазина, зарплата у банка, правила биржи, выходные у игры и лиги. */
    public static double dayWeight(int brand, LocalDate d) {
        double w = switch (d.getDayOfWeek()) {
            case MONDAY -> 1.25;
            case TUESDAY -> 1.1;
            case FRIDAY -> 0.95;
            case SATURDAY -> 0.7;
            case SUNDAY -> 0.75;
            default -> 1.0;
        };
        int m = d.getMonthValue(), day = d.getDayOfMonth();
        if ((m == 12 && day >= 31) || (m == 1 && day <= 8)) w *= 0.7;
        switch (brand) {
            case 0 -> {
                if (m == 11 && day >= 11 && day <= 17) w *= 1.8;
                LocalDate bf = io.hammerhall.data.core.time.RuCalendar.blackFriday(d.getYear());
                if (!d.isBefore(bf) && d.isBefore(bf.plusDays(5))) w *= 1.8;
                if (m == 1 && day >= 9) w *= 1.4;
            }
            case 1 -> {
                if (day == 5 || day == 20 || day == 6 || day == 21) w *= 1.3;
            }
            case 2 -> {
                if (d.getYear() == 2026 && m == 12 && day <= 10) w *= 2.5;
                if (d.getYear() == 2027 && m == 7 && day <= 7) w *= 2.0;
            }
            case 3, 5 -> {
                if (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) w *= 1.8;
            }
            default -> {
            }
        }
        return w;
    }

    /** Момент фонового обращения в [lo, hi): день — по весу дня бренда, час — по суточному ходу. */
    static long time(int brand, long lo, long hi, Rng r) {
        if (hi <= lo + 3_600) return lo;
        for (int t = 0; t < 30; t++) {
            long x = lo + (long) (r.nextDouble() * (hi - lo));
            LocalDate d = Period.localDate(x, Period.MOSCOW);
            if (r.nextDouble() * 4.5 < dayWeight(brand, d)) {
                long mid = Period.epochOf(d.atStartOfDay(), Period.MOSCOW);
                long y = mid + hour(r, 2);
                if (y >= lo && y < hi) return y;
            }
        }
        return lo + (long) (r.nextDouble() * (hi - lo));
    }

    /** Секунда суток по Москве для канала: звонки — пик 10–12, чаты — вечер, почта — день; ночь ≈ 15 %. */
    public static long hour(Rng r, int channel) {
        double[] w = switch (channel) {
            case 0 -> new double[]{0.2, 0.1, 0.1, 0.1, 0.1, 0.2, 0.5, 1.0, 1.6, 2.2, 3.0, 3.0, 2.5, 2.3, 2.2, 2.1, 2.0, 1.9, 1.6, 1.3, 1.0, 0.8, 0.5, 0.3};
            case 1, 4 -> new double[]{0.6, 0.4, 0.3, 0.2, 0.2, 0.3, 0.5, 0.8, 1.1, 1.4, 1.6, 1.7, 1.7, 1.6, 1.6, 1.6, 1.7, 1.9, 2.2, 2.6, 2.8, 2.7, 2.1, 1.2};
            default -> new double[]{0.5, 0.3, 0.2, 0.2, 0.2, 0.3, 0.6, 1.2, 1.9, 2.3, 2.4, 2.3, 2.1, 2.1, 2.1, 2.0, 1.9, 1.7, 1.5, 1.4, 1.3, 1.2, 1.0, 0.7};
        };
        return r.weighted(w) * 3_600L + r.nextInt(3_600);
    }
}
