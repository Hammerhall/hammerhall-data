package io.hammerhall.data.sup.mdm;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.flow.Staff;
import io.hammerhall.data.sup.flow.WfmModule;
import io.hammerhall.data.sup.people.People;
import io.hammerhall.data.sup.world.Persons;
import io.hammerhall.data.sup.world.Recs;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Модуль {@code mdm}: единый клиент, как его строит команда данных центра, — только по записям профиля (истины не
 * видит): блоки (транслит фамилии + буква имени + год, имени + буква фамилии + год + город; ящик без метки и точек;
 * логин и ник; имя и фамилия без года) → признаки (Jaro–Winkler по транслиту, рождение, город, ящик, логин, пол) →
 * оценка Феллеги — Сантера → авто-слияние, ручная проверка (специалист ошибается на трудных парах), не пара; между брендами —
 * только при согласии {@code cross_brand} обеих записей → кластеры → золотая запись по правилам выживания (ФИО — банк и
 * биржа, затем магазин, аукцион, лига, кино; рождение — дата; город — последний; e-mail — свежий подтверждённый) →
 * история членства.
 *
 * <p>Оценка — ночная задача: пара оценивается ночью после появления второй записи (пара между брендами без согласия —
 * ночью после согласия второй записи), с 03:00 по Москве, записи — по порядку номеров. Память — без объектов на запись
 * и пару: ключи блоков — хеши в {@code long[]}, пара с ночью и решением — один {@code long}, признаки пересчитываются
 * при записи.
 */
public final class MdmModule implements Module {
    public static final Key<Mdm> KEY = Key.of("sup.mdm");
    public static final String[] BLOCKS = {"name_year", "email", "login", "full_name"};
    public static final String[] DECISIONS = {"auto_merge", "review", "no_match", "no_consent"};
    /**
     * Пороги апостериорных шансов (log2): авто-слияние, ручная проверка. Оценка — сумма весов Феллеги — Сантера (u — по
     * частотам имени, города, ящика и логина в профиле) минус log2 числа записей (априорно у записи одна пара из n):
     * в большом профиле тёзок больше — и порог выше сам собой. Авто — только при уверенности с запасом: признаки
     * зависимы (тёзки одной семьи и города), и шансы модели завышены — между порогами решает специалист.
     */
    static final double AUTO = 10, REVIEW = -1;
    /** Блок больше — пары только соседей по городу и номеру (окно). */
    static final int CAP = 40, WINDOW = 4;
    /**
     * Ошибка специалиста — по трудности пары для человека: чужие, похожие по всем полям (оценка ≥ 5), сливает в 8 %
     * случаев, средние (2–5) — в 3 %, явно разные — в 0,5 %; свою пару — зеркально: непохожую (оценка ≤ 2) разводит в
     * 8 %, похожую — в 0,5 %.
     */
    public static double stewardError(double score, boolean same) {
        double look = same ? 7 - score : score;
        return look < 2 ? 0.005 : look < 5 ? 0.03 : 0.08;
    }
    static final String[] BIRTH = {"date", "year", "near", "diff", "unknown"};
    static final String[] HOW = {"new", "auto", "steward", "split"};
    /** Записей профиля — меньше 2²³: номер записи занимает 23 бита ключа блока и пары. */
    static final int MAX_RECORDS = 1 << 23;
    private static final long M23 = MAX_RECORDS - 1;

    @Override
    public String name() {
        return "mdm";
    }

    @Override
    public List<String> requires() {
        return List.of("people", "wfm");
    }

    @Override
    public List<String> tables() {
        return List.of("match_candidates", "golden_customers", "golden_members", "steward_tasks");
    }

    /** Итог: золотая запись записи на момент; качество против истины. */
    public static final class Mdm {
        /** (id записи « 23 | номер), по возрастанию. */
        private final long[] byId;
        private final int[] created0, initG, finalId;
        private final Clusters.Journal journal;
        public double precision, recall, recallAllowed, profileShare;
        public long truePairs, predictedPairs, tp, allowedPairs, tpAllowed, profiles, profilesLinked;

        Mdm(long[] byId, int[] created0, int[] initG, Clusters.Journal journal, int[] finalId) {
            this.byId = byId;
            this.created0 = created0;
            this.initG = initG;
            this.journal = journal;
            this.finalId = finalId;
        }

        /** Единый клиент записи {@code recordId} на момент {@code t} (или {@code null}). */
        public Long goldenAt(long recordId, long t) {
            int lo = 0, hi = byId.length - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                long id = byId[mid] >>> 23;
                if (id < recordId) lo = mid + 1;
                else if (id > recordId) hi = mid - 1;
                else {
                    int i = (int) (byId[mid] & M23);
                    if (created0[i] > t) return null;
                    int g = initG[i];
                    for (int h = journal.start()[i]; h < journal.start()[i + 1]; h++) if (journal.t()[h] <= t) g = journal.g()[h];
                    return (long) finalId[g];
                }
            }
            return null;
        }
    }

    // ---------------------------------------------------------------- записи профиля

    /** Записи профиля столбцами: записи брендов (заведены до «сейчас»), затем профили поддержки. */
    static final class R {
        int n;
        /** Запись бренда — номер в {@link Recs}; профиль — −1 − номер профиля. */
        int[] ref;
        long[] id;
        int[] created, person, bday, city, cross, crossOff;
        byte[] src, brand, sex;
        short[] year;
        String[] first, last, middle, display;
        /** Ящики записи: хеши без метки и точек — [emStart[i], emStart[i + 1]). */
        int[] emStart;
        long[] emHash;
        boolean[] verified;
        /** Логин или ник: хеш (0 — нет). */
        long[] login;
        /** Частоты для u-вероятностей: записей с тем же именем (транслит), с именем всего; города; ящики и логины по возрастанию. */
        int[] nameFreq;
        int named, withCity;
        Map<Integer, Integer> cityFreq = new HashMap<>();
        long[] emSorted, loginSorted;
        double prior;
        final Map<String, String> tl = new HashMap<>();

        String translit(String s) {
            return tl.computeIfAbsent(s, Persons::translit);
        }
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        People pe = ctx.get(People.KEY);
        Staff staff = ctx.get(WfmModule.KEY);
        double scale = ctx.profile().scale();
        long seed = ctx.config().seed(), from = ctx.period().startEpoch(), now = ctx.period().nowEpoch();
        R r = records(pe, scale, now);
        ctx.log("единый клиент: записей профиля " + r.n);
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.mdm");
        LocalDate day0 = Period.localDate(from, Period.MOSCOW);

        // ---- блоки → пары (a « 34 | b « 2 | блок), без повторов — остаётся первый блок
        long[] pairs = pairs(r);
        int na = pairs.length;
        ctx.log("единый клиент: пар из блоков " + na);
        // ---- оценка: ночь, решение; пара — день « 50 | a « 27 | b « 4 | блок « 2 | решение; после «сейчас» — нет
        int np = 0, planted = 0;
        for (int k = 0; k < na; k++) {
            long code = pairs[k];
            int a = (int) (code >>> 34), b = (int) ((code >>> 2) & 0xffffffffL), block = (int) (code & 3);
            int day = nightDay(day0, Math.max(Math.max(r.created[a], r.created[b]), from));
            double sc = score(r, a, b, nameSim(r, a, b), features(r, a, b));
            int dec = sc >= AUTO ? 0 : sc >= REVIEW ? 1 : 2;
            if (dec < 2 && r.brand[a] != r.brand[b] && !(consent(r, a, decided(day0, day, a, r.n)) && consent(r, b, decided(day0, day, a, r.n)))) {
                int later = nightDay(day0, Math.max(r.cross[a], r.cross[b]));
                long t = decided(day0, later, a, r.n);
                if (later > day && t < now && consent(r, a, t) && consent(r, b, t)) day = later;
                else dec = 3;
            }
            if (decided(day0, day, a, r.n) >= now) continue;
            // заложено: слияние между брендами без согласия — у людей профиля small
            if (dec == 3 && sc >= AUTO && planted < 6 && pe.persons.selected(r.person[a], 0.01) && st.at(code).chance(0.5)) {
                dec = 0;
                ctx.planted().add("merge_no_consent", code);
                planted++;
            }
            pairs[np++] = (long) day << 50 | (long) a << 27 | (long) b << 4 | (long) block << 2 | dec;
        }
        pairs = Arrays.copyOf(pairs, np);
        Arrays.sort(pairs);
        ctx.log("единый клиент: пар-кандидатов " + np + " (оценены до «сейчас»)");

        // ---- пары по порядку оценки (номер — позиция), проверки, слияния
        int[] stewards = staff.agents.stream().filter(x -> x.role().equals("steward")).mapToInt(Staff.Agent::id).toArray();
        TableSink mc = ctx.streamSink("match_candidates"), stt = ctx.streamSink("steward_tasks");
        long base = from - 86_400L;
        long[] merges = new long[1024];
        int nm = 0;
        long tid = 0;
        for (int pos = 0; pos < np; pos++) {
            long key = pairs[pos];
            int day = (int) (key >>> 50), a = (int) ((key >>> 27) & M23), b = (int) ((key >>> 4) & M23);
            int block = (int) ((key >>> 2) & 3), dec = (int) (key & 3);
            long at = decided(day0, day, a, r.n);
            double sim = nameSim(r, a, b);
            int f = features(r, a, b);
            BigDecimal sc = BigDecimal.valueOf(score(r, a, b, sim, f)).setScale(2, RoundingMode.HALF_UP);
            mc.add((long) (pos + 1), r.id[a], r.id[b], BLOCKS[block], sim < 0 ? null : dec3(sim), BIRTH[f & 7],
                    tri(f >> 3), tri(f >> 5), tri(f >> 7), tri(f >> 9), sc, DECISIONS[dec], at);
            if (nm + 1 >= merges.length) merges = Arrays.copyOf(merges, merges.length * 2);
            if (dec == 0) {
                merges[nm++] = (at - base) << 32 | pos;
            } else if (dec == 1) {
                long code = (long) a << 34 | (long) b << 2 | block;
                Rng g = st.at(code);
                long done = at + (long) (g.exponential(2.5) * 86_400) + 1800;
                boolean same = r.person[a] == r.person[b];
                if (g.chance(stewardError(sc.doubleValue(), same))) same = !same;
                int stw = stewards.length == 0 ? 0 : stewards[Math.floorMod(Period.localDate(done, Period.MOSCOW).toEpochDay() + pos, stewards.length)];
                if (done >= now) {
                    stt.add(++tid, (long) (pos + 1), at, null, null, null);
                } else {
                    stt.add(++tid, (long) (pos + 1), at, done, stw == 0 ? null : stw, same ? "merge" : "keep_apart");
                    if (same) merges[nm++] = (done - base) << 32 | pos;
                }
            }
        }
        ctx.close("match_candidates");
        ctx.close("steward_tasks");
        merges = Arrays.copyOf(merges, nm);
        Arrays.sort(merges);

        // ---- кластеры с историей: слияния по времени (авто — в момент оценки, проверка — в момент решения)
        Clusters cl = new Clusters(r, from);
        for (long m : merges) {
            int pos = (int) (m & 0xffffffffL);
            long key = pairs[pos];
            int a = (int) ((key >>> 27) & M23), b = (int) ((key >>> 4) & M23);
            cl.merge(a, b, (m >>> 32) + base, (key & 3) == 0 ? "auto" : "steward");
        }
        pairs = null;
        // ложные авто-слияния: часть замечают и разделяют через 1–4 месяца
        long splits = 0;
        for (int i = 0; i < r.n; i++) {
            int g = cl.current(i);
            int root = cl.firstMember(g);
            if (root == i || r.person[root] == r.person[i]) continue;
            Rng sg = st.at(r.id[i], 9);
            if (!sg.chance(0.3)) continue;
            long t = cl.joinedAt(i) + (30 + sg.nextInt(90)) * 86_400L;
            if (t >= now) continue;
            cl.split(i, t);
            splits++;
        }
        ctx.log("единый клиент: слияний " + nm + ", разделений " + splits + ", проверок " + tid);

        // ---- золотые записи
        int[] finalId = cl.finalIds();
        TableSink gc = ctx.streamSink("golden_customers");
        for (int g : cl.order()) {
            int[] mem = cl.membersAtEnd(g);
            Survivor s = survive(r, pe, mem);
            gc.add((long) finalId[g], s.last, s.first, s.middle, s.birth, s.year, s.city, s.email, r.id[s.nameRec],
                    s.birthRec < 0 ? null : r.id[s.birthRec], s.cityRec < 0 ? null : r.id[s.cityRec],
                    s.emailRec < 0 ? null : r.id[s.emailRec], cl.createdAt(g), cl.retiredAt(g) == 0 ? null : cl.retiredAt(g));
        }
        ctx.close("golden_customers");
        // ---- члены: записи по id, строки истории
        long[] byId = new long[r.n];
        for (int i = 0; i < r.n; i++) byId[i] = (r.id[i] << 23) | i;
        Arrays.sort(byId);
        Clusters.Journal j = cl.journal();
        int[] created0 = new int[r.n], initG = new int[r.n];
        TableSink gm = ctx.streamSink("golden_members");
        for (long x : byId) {
            int i = (int) (x & M23);
            created0[i] = cl.created0(i);
            initG[i] = cl.initGolden(i);
            int rows = 1 + j.start()[i + 1] - j.start()[i];
            for (int k = 0; k < rows; k++) {
                int h = j.start()[i] + k - 1;
                long fromT = k == 0 ? cl.created0(i) : j.t()[h];
                int g = k == 0 ? cl.initGolden(i) : j.g()[h];
                int how = k == 0 ? cl.initCode(i) : j.code()[h];
                Long to = k + 1 < rows ? (long) j.t()[h + 1] : null;
                gm.add(r.id[i], fromT, (long) finalId[g], to, HOW[how]);
            }
        }
        ctx.close("golden_members");
        Mdm m = new Mdm(byId, created0, initG, j, finalId);
        quality(r, cl, m, now, ctx);
        ctx.log(String.format(Locale.ROOT, "единый клиент: точность по парам %.4f, полнота %.4f, полнота по разрешённым парам записей брендов %.4f "
                + "(истинных пар %d, разрешённых %d, найденных %d); профилей с ящиком приписано %d из %d", m.precision, m.recall,
                m.recallAllowed, m.truePairs, m.allowedPairs, m.predictedPairs, m.profilesLinked, m.profiles));
        ctx.put(KEY, m);
        io.hammerhall.data.sup.Mem.log(ctx, "mdm");
    }

    /** День ночной оценки (от начала окна): ночь после момента {@code t}. */
    static int nightDay(LocalDate day0, long t) {
        return (int) (Period.localDate(t, Period.MOSCOW).toEpochDay() + 1 - day0.toEpochDay());
    }

    /** Момент оценки: ночь {@code day} с 03:00, записи — по порядку номеров за час. */
    static long decided(LocalDate day0, int day, int a, int n) {
        return Period.epochOf(day0.plusDays(day).atTime(3, 0), Period.MOSCOW) + (long) a * 3599 / Math.max(1, n);
    }

    static Boolean tri(int v) {
        int x = v & 3;
        return x == 0 ? null : x == 1;
    }

    static BigDecimal dec3(double v) {
        return BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP);
    }

    static boolean consent(R r, int i, long t) {
        if (r.src[i] == Recs.SUP) return true;
        return r.cross[i] > 0 && r.cross[i] <= t && (r.crossOff[i] == 0 || r.crossOff[i] > t);
    }

    // ---------------------------------------------------------------- записи

    static R records(People pe, double scale, long now) {
        Recs rc = pe.world.recs;
        Persons ps = pe.persons;
        int nb = 0, npf = 0;
        for (int i = 0; i < rc.n; i++) if (ps.selected(ps.personOf[i], scale) && rc.created[i] < now) nb++;
        for (People.Profile f : pe.profiles) if (ps.selected(f.person(), scale) && f.created() < now) npf++;
        int n = nb + npf;
        if (n >= MAX_RECORDS) throw new IllegalStateException("единый клиент: записей профиля " + n + " — больше 2^23");
        R r = new R();
        r.n = n;
        r.ref = new int[n];
        r.id = new long[n];
        r.created = new int[n];
        r.person = new int[n];
        r.bday = new int[n];
        r.city = new int[n];
        r.cross = new int[n];
        r.crossOff = new int[n];
        r.src = new byte[n];
        r.brand = new byte[n];
        r.sex = new byte[n];
        r.year = new short[n];
        r.first = new String[n];
        r.last = new String[n];
        r.middle = new String[n];
        r.display = new String[n];
        r.emStart = new int[n + 1];
        r.emHash = new long[n + n / 8 + 16];
        r.verified = new boolean[n];
        r.login = new long[n];
        int k = 0, ne = 0;
        for (int i = 0; i < rc.n; i++) {
            if (!ps.selected(ps.personOf[i], scale) || rc.created[i] >= now) continue;
            r.ref[k] = i;
            r.id[k] = rc.id(i);
            r.created[k] = (int) rc.created[i];
            r.cross[k] = pe.crossGiven[i];
            r.crossOff[k] = pe.crossWithdrawn[i];
            r.person[k] = ps.personOf[i];
            r.brand[k] = (byte) Recs.BRAND[rc.src[i]];
            r.src[k] = rc.src[i];
            r.sex[k] = rc.sex[i];
            r.year[k] = rc.year[i];
            r.bday[k] = rc.bday[i];
            r.city[k] = rc.city[i];
            r.first[k] = rc.first(i);
            r.last[k] = rc.last(i);
            r.middle[k] = rc.middle(i);
            r.display[k] = rc.display[i];
            r.emStart[k] = ne;
            for (People.Contact c : pe.contacts(i)) {
                if (c.kind().equals("email")) {
                    if (ne == r.emHash.length) r.emHash = Arrays.copyOf(r.emHash, ne * 3 / 2);
                    r.emHash[ne++] = RandomStreams.fnv64(normEmail(c.value()));
                    if (c.verified()) r.verified[k] = true;
                } else {
                    r.login[k] = RandomStreams.fnv64(normLogin(c.value())) | 1;
                }
            }
            k++;
        }
        int pIdx = -1;
        for (People.Profile f : pe.profiles) {
            pIdx++;
            if (!ps.selected(f.person(), scale) || f.created() >= now) continue;
            r.ref[k] = -1 - pIdx;
            r.id[k] = f.id();
            r.created[k] = (int) f.created();
            r.person[k] = f.person();
            r.brand[k] = (byte) f.brand();
            r.src[k] = Recs.SUP;
            r.bday[k] = Integer.MIN_VALUE;
            r.first[k] = f.first();
            r.last[k] = f.last();
            r.display[k] = f.display();
            r.emStart[k] = ne;
            if (f.mailbox() != null) {
                if (ne == r.emHash.length) r.emHash = Arrays.copyOf(r.emHash, ne * 3 / 2 + 16);
                r.emHash[ne++] = RandomStreams.fnv64(normEmail(f.mailbox()));
            }
            k++;
        }
        r.emStart[n] = ne;
        r.emHash = Arrays.copyOf(r.emHash, ne);
        frequencies(r);
        return r;
    }

    /** Частоты профиля для весов: имя (транслит «имя фамилия»), город, ящик, логин; априорные шансы — log2 n. */
    static void frequencies(R r) {
        int n = r.n;
        long[] nh = new long[n];
        int nn = 0;
        for (int i = 0; i < n; i++) if (named(r, i)) nh[nn++] = (RandomStreams.fnv64(translitName(r, i)) << 23) | i;
        long[] sorted = Arrays.copyOf(nh, nn);
        Arrays.sort(sorted);
        r.nameFreq = new int[n];
        for (int s = 0, e; s < nn; s = e) {
            e = s + 1;
            while (e < nn && (sorted[e] >>> 23) == (sorted[s] >>> 23)) e++;
            for (int x = s; x < e; x++) r.nameFreq[(int) (sorted[x] & M23)] = e - s;
        }
        r.named = nn;
        for (int i = 0; i < n; i++) {
            if (r.city[i] == 0) continue;
            r.cityFreq.merge(r.city[i], 1, Integer::sum);
            r.withCity++;
        }
        r.emSorted = r.emHash.clone();
        Arrays.sort(r.emSorted);
        int nl = 0;
        for (int i = 0; i < n; i++) if (r.login[i] != 0) nl++;
        r.loginSorted = new long[nl];
        nl = 0;
        for (int i = 0; i < n; i++) if (r.login[i] != 0) r.loginSorted[nl++] = r.login[i];
        Arrays.sort(r.loginSorted);
        r.prior = Math.log(Math.max(2, n)) / Math.log(2);
    }

    /** Сколько раз значение встречается в отсортированном массиве. */
    static int count(long[] sorted, long v) {
        int at = Arrays.binarySearch(sorted, v);
        if (at < 0) return 1;
        int lo = at, hi = at;
        while (lo > 0 && sorted[lo - 1] == v) lo--;
        while (hi + 1 < sorted.length && sorted[hi + 1] == v) hi++;
        return hi - lo + 1;
    }

    /** Ящики записи (как знает бренд и поддержка), последний — свежий. */
    static String lastEmail(R r, People pe, int i) {
        if (r.ref[i] < 0) return pe.profiles.get(-1 - r.ref[i]).mailbox();
        String e = null;
        for (People.Contact c : pe.contacts(r.ref[i])) if (c.kind().equals("email")) e = c.value();
        return e;
    }

    /** Транслит «имя фамилия» (у ника и «Имя Ф.» — что есть). */
    static String translitName(R r, int i) {
        String f = r.first[i], l = r.last[i];
        if (f == null && l == null) {
            String d = r.display[i];
            if (d == null) return "";
            return Persons.translit(d.replace('.', ' ')).trim();
        }
        if (l == null && r.display[i] != null && r.display[i].endsWith(".")) {
            String d = r.display[i];
            return r.translit(f == null ? "" : f) + " " + Persons.translit(d.substring(d.length() - 2, d.length() - 1));
        }
        return (r.translit(f == null ? "" : f) + " " + r.translit(l == null ? "" : l)).trim();
    }

    static String normEmail(String e) {
        int at = e.indexOf('@');
        if (at < 0) return e.toLowerCase(Locale.ROOT);
        String local = e.substring(0, at).toLowerCase(Locale.ROOT);
        int plus = local.indexOf('+');
        if (plus >= 0) local = local.substring(0, plus);
        return local.replace(".", "") + e.substring(at).toLowerCase(Locale.ROOT);
    }

    static String normLogin(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /**
     * Ключи блоков записи: тип « 62 | хеш (39 бит) « 23 | номер; {@code out == null} — только счёт. Имя и год — двумя
     * ключами: фамилия + первая буква имени + год; имя + первая буква фамилии + год + город (ловит опечатку и шов в
     * фамилии). Имена мира повторяются: без буквы имени и города блоки в {@code full} — десятки записей.
     */
    private static int blockKeys(R r, int i, long[] out, int pos) {
        String l = r.last[i], f = r.first[i];
        int p = pos;
        if (l != null && r.year[i] > 0) {
            String fi = f != null && !f.isEmpty() ? r.translit(f.substring(0, 1)) : "";
            p = put(out, p, 0, "0" + r.translit(l) + "|" + fi + "|" + r.year[i], i);
        }
        if (f != null && r.year[i] > 0) {
            String d = r.display[i];
            String init = l != null && !l.isEmpty() ? Persons.translit(l.substring(0, 1))
                    : d != null && d.endsWith(".") ? Persons.translit(d.substring(d.length() - 2, d.length() - 1)) : null;
            if (init != null && !init.isEmpty()) {
                p = put(out, p, 0, "0~" + r.translit(f) + "." + init + "|" + r.year[i] + "|" + r.city[i], i);
            }
        }
        for (int e = r.emStart[i]; e < r.emStart[i + 1]; e++) p = putHash(out, p, 1, r.emHash[e] * 31 + 1, i);
        if (r.login[i] != 0) p = putHash(out, p, 2, r.login[i] * 31 + 2, i);
        if (r.year[i] == 0 || r.src[i] == Recs.BNK || r.src[i] == Recs.AIR) {
            String tn = translitName(r, i);
            if (tn.contains(" ")) p = put(out, p, 3, "3" + tn, i);
        }
        return p;
    }

    private static int put(long[] out, int p, int type, String key, int i) {
        return putHash(out, p, type, RandomStreams.fnv64(key), i);
    }

    private static int putHash(long[] out, int p, int type, long h, int i) {
        if (out != null) {
            long hh = h ^ (h >>> 29);
            out[p] = (long) type << 62 | (hh & ((1L << 39) - 1)) << 23 | i;
        }
        return p + 1;
    }

    /** Пары из блоков: (a « 34 | b « 2 | блок), без повторов (остаётся первый блок). Память — точно по счёту. */
    static long[] pairs(R r) {
        int nk = 0;
        for (int i = 0; i < r.n; i++) nk = blockKeys(r, i, null, nk);
        long[] keys = new long[nk];
        int p = 0;
        for (int i = 0; i < r.n; i++) p = blockKeys(r, i, keys, p);
        Arrays.sort(keys);
        // счёт пар, затем заполнение
        long count = 0;
        for (int s = 0, e; s < nk; s = e) {
            e = s + 1;
            while (e < nk && (keys[e] >>> 23) == (keys[s] >>> 23)) e++;
            int m = e - s;
            if (m < 2) continue;
            if (m <= CAP) count += (long) m * (m - 1) / 2;
            else for (int x = 0; x < m; x++) count += Math.min(WINDOW, m - 1 - x);
        }
        if (count > Integer.MAX_VALUE - 16) throw new IllegalStateException("единый клиент: пар " + count);
        long[] out = new long[(int) count];
        int n = 0;
        int[] mem = new int[64];
        for (int s = 0, e; s < nk; s = e) {
            e = s + 1;
            while (e < nk && (keys[e] >>> 23) == (keys[s] >>> 23)) e++;
            int m = e - s;
            if (m < 2) continue;
            long block = keys[s] >>> 62;
            if (mem.length < m) mem = new int[m * 2];
            for (int x = 0; x < m; x++) mem[x] = (int) (keys[s + x] & M23);
            if (m > CAP) {
                Integer[] o = new Integer[m];
                for (int x = 0; x < m; x++) o[x] = mem[x];
                Arrays.sort(o, (x, y) -> r.city[x] != r.city[y] ? Integer.compare(r.city[x], r.city[y]) : Long.compare(r.id[x], r.id[y]));
                for (int x = 0; x < m; x++) mem[x] = o[x];
            }
            for (int x = 0; x < m; x++) {
                int lim = m > CAP ? Math.min(m, x + 1 + WINDOW) : m;
                for (int y = x + 1; y < lim; y++) {
                    int a = mem[x], b = mem[y];
                    if (r.id[a] > r.id[b]) {
                        int t = a;
                        a = b;
                        b = t;
                    }
                    out[n++] = ((long) a << 34) | ((long) b << 2) | block;
                }
            }
        }
        keys = null;
        Arrays.sort(out, 0, n);
        int u = 0;
        for (int i = 0; i < n; i++) if (u == 0 || (out[i] >>> 2) != (out[u - 1] >>> 2)) out[u++] = out[i];
        return Arrays.copyOf(out, u);
    }

    // ---------------------------------------------------------------- признаки и оценка

    /** Сходство имён; {@code -1} — у одной из записей имени нет (только ник): признак неизвестен. */
    static double nameSim(R r, int a, int b) {
        if (!named(r, a) || !named(r, b)) return -1;
        return jaroWinkler(translitName(r, a), translitName(r, b));
    }

    /** Есть ли у записи имя (имя или фамилия; у «Имя Ф.» — имя). Ник игры и подпись без имени — нет. */
    static boolean named(R r, int i) {
        return r.first[i] != null || r.last[i] != null;
    }

    /** Признаки: рождение (3 бита), город, ящик, логин, пол — по 2 бита (0 — неизвестно, 1 — да, 2 — нет). */
    static int features(R r, int a, int b) {
        int birth;
        if (r.bday[a] != Integer.MIN_VALUE && r.bday[b] != Integer.MIN_VALUE) birth = r.bday[a] == r.bday[b] ? 0 : r.year[a] == r.year[b] ? 1 : 3;
        else if (r.year[a] > 0 && r.year[b] > 0) birth = r.year[a] == r.year[b] ? 1 : Math.abs(r.year[a] - r.year[b]) == 1 ? 2 : 3;
        else birth = 4;
        int city = r.city[a] == 0 || r.city[b] == 0 ? 0 : r.city[a] == r.city[b] ? 1 : 2;
        int email = 0;
        if (r.emStart[a + 1] > r.emStart[a] && r.emStart[b + 1] > r.emStart[b]) {
            email = 2;
            for (int x = r.emStart[a]; x < r.emStart[a + 1]; x++) {
                for (int y = r.emStart[b]; y < r.emStart[b + 1]; y++) if (r.emHash[x] == r.emHash[y]) email = 1;
            }
        }
        int login = r.login[a] == 0 || r.login[b] == 0 ? 0 : r.login[a] == r.login[b] ? 1 : 2;
        int sex = r.sex[a] == 0 || r.sex[b] == 0 ? 0 : r.sex[a] == r.sex[b] ? 1 : 2;
        return birth | city << 3 | email << 5 | login << 7 | sex << 9;
    }

    private static double log2(double x) {
        return Math.log(x) / Math.log(2);
    }

    /**
     * Апостериорные шансы пары (log2): веса Феллеги — Сантера log2(m/u) при совпадении (u — частота значения в профиле:
     * распространённое имя и большой город весят меньше, общий ящик семьи — меньше личного), штрафы при расхождении,
     * минус априорные log2 n.
     */
    static double score(R r, int a, int b, double jw, int f) {
        double s = 0;
        if (jw >= 0.985) s += log2(0.9 * Math.max(1, r.named) / Math.max(1, Math.max(r.nameFreq[a], r.nameFreq[b])));
        else if (jw >= 0.94) s += 3;
        else if (jw >= 0.88) s += 0;
        else if (jw >= 0.75) s -= 3;
        else if (jw >= 0) s -= 7;
        s += switch (f & 7) {
            case 0 -> log2(0.9 * 365 * 50);
            case 1 -> log2(0.95 * 50);
            case 2 -> -1.5;
            case 3 -> -9;
            default -> 0;
        };
        int city = (f >> 3) & 3, email = (f >> 5) & 3, login = (f >> 7) & 3, sex = (f >> 9) & 3;
        if (city == 1) s += log2(0.85 * Math.max(1, r.withCity) / Math.max(1, r.cityFreq.getOrDefault(r.city[a], 1)));
        else if (city == 2) s -= 2;
        if (email == 1) {
            int fr = Integer.MAX_VALUE;
            for (int x = r.emStart[a]; x < r.emStart[a + 1]; x++) {
                for (int y = r.emStart[b]; y < r.emStart[b + 1]; y++) {
                    if (r.emHash[x] == r.emHash[y]) fr = Math.min(fr, count(r.emSorted, r.emHash[x]));
                }
            }
            s += log2(0.6 * r.n / Math.max(1, fr));
        } else if (email == 2) {
            s -= 1;
        }
        if (login == 1) s += log2(0.9 * r.n / count(r.loginSorted, r.login[a]));
        else if (login == 2) s -= 1;
        if (sex == 1) s += 1;
        else if (sex == 2) s -= 9;
        return s - r.prior;
    }

    public static double jaroWinkler(String s, String t) {
        if (s.isEmpty() || t.isEmpty()) return 0;
        if (s.equals(t)) return 1;
        int sl = s.length(), tl = t.length();
        int range = Math.max(0, Math.max(sl, tl) / 2 - 1);
        boolean[] sm = new boolean[sl], tm = new boolean[tl];
        int matches = 0;
        for (int i = 0; i < sl; i++) {
            int lo = Math.max(0, i - range), hi = Math.min(tl - 1, i + range);
            for (int j = lo; j <= hi; j++) {
                if (tm[j] || s.charAt(i) != t.charAt(j)) continue;
                sm[i] = tm[j] = true;
                matches++;
                break;
            }
        }
        if (matches == 0) return 0;
        int k = 0, trans = 0;
        for (int i = 0; i < sl; i++) {
            if (!sm[i]) continue;
            while (!tm[k]) k++;
            if (s.charAt(i) != t.charAt(k)) trans++;
            k++;
        }
        double m = matches;
        double jaro = (m / sl + m / tl + (m - trans / 2.0) / m) / 3;
        int prefix = 0;
        for (int i = 0; i < Math.min(4, Math.min(sl, tl)) && s.charAt(i) == t.charAt(i); i++) prefix++;
        return jaro + prefix * 0.1 * (1 - jaro);
    }

    // ---------------------------------------------------------------- выживание

    record Survivor(String first, String last, String middle, LocalDate birth, Short year, Long city, String email,
                    int nameRec, int birthRec, int cityRec, int emailRec) {
    }

    private static final int[] NAME_RANK = {2, 0, 1, 7, 3, 4, 5, 8, 6};

    static Survivor survive(R r, People pe, int[] mem) {
        int nameRec = mem[0], birthRec = -1, cityRec = -1, emailRec = -1;
        int best = 99;
        for (int i : mem) {
            int rank = NAME_RANK[r.src[i]];
            boolean full = r.first[i] != null && r.last[i] != null;
            if (full && rank < best) {
                best = rank;
                nameRec = i;
            }
        }
        if (best == 99) for (int i : mem) if (r.first[i] != null || r.display[i] != null) {
            nameRec = i;
            break;
        }
        for (int i : mem) if (r.bday[i] != Integer.MIN_VALUE && birthRec < 0) birthRec = i;
        if (birthRec < 0) for (int i : mem) if (r.year[i] > 0 && birthRec < 0) birthRec = i;
        for (int i : mem) if (r.city[i] != 0 && (cityRec < 0 || r.created[i] > r.created[cityRec])) cityRec = i;
        for (int i : mem) if (r.emStart[i + 1] > r.emStart[i] && (emailRec < 0 || (r.verified[i] && !r.verified[emailRec])
                || (r.verified[i] == r.verified[emailRec] && r.created[i] > r.created[emailRec]))) emailRec = i;
        String first = r.first[nameRec], last = r.last[nameRec];
        if (first == null && last == null) first = r.display[nameRec];
        LocalDate birth = birthRec >= 0 && r.bday[birthRec] != Integer.MIN_VALUE ? LocalDate.ofEpochDay(r.bday[birthRec]) : null;
        Short year = birthRec >= 0 && r.year[birthRec] > 0 ? r.year[birthRec] : null;
        String email = emailRec < 0 ? null : lastEmail(r, pe, emailRec);
        return new Survivor(first, last, r.middle[nameRec], birth, year, cityRec < 0 ? null : (long) r.city[cityRec], email,
                nameRec, birthRec, cityRec, emailRec);
    }

    // ---------------------------------------------------------------- качество

    /**
     * Точность и полнота по парам на «сейчас»; полнота — по всем истинным парам и по разрешённым парам записей брендов
     * (коридор): между брендами — только записи с действующим согласием обеих (без него центр сливать не вправе).
     * Профили поддержки — отдельно: доля профилей с ящиком, которые центр приписал к клиенту с записью бренда того же
     * человека (с незнакомого ящика или общего ящика семьи — только по имени; надёжно их находит текст заявки). Счёт —
     * сортировкой упакованных ключей (человек, клиент, бренд, согласие), без словарей.
     */
    static void quality(R r, Clusters cl, Mdm m, long now, GenContext ctx) {
        int n = r.n;
        // человек « 30 | клиент « 5 | (бренд + 1) « 1 | согласие; профиль — бренд 15
        long[] k = new long[n];
        for (int i = 0; i < n; i++) {
            boolean brand = r.src[i] != Recs.SUP;
            int b = brand ? r.brand[i] + 1 : 15;
            k[i] = (long) r.person[i] << 30 | (long) cl.current(i) << 5 | (long) b << 1 | (brand && consent(r, i, now) ? 1 : 0);
        }
        Arrays.sort(k);
        int[] byB = new int[16], consB = new int[16];
        for (int s = 0, e; s < n; s = e) {
            long person = k[s] >>> 30;
            e = s;
            while (e < n && (k[e] >>> 30) == person) e++;
            // по человеку: все записи, разрешённые
            m.truePairs += pairs(e - s);
            m.allowedPairs += allowed(k, s, e, byB, consB);
            // по (человек, клиент)
            int distinct = 0;
            for (int s2 = s, e2; s2 < e; s2 = e2) {
                long g = (k[s2] >>> 5) & ((1L << 25) - 1);
                e2 = s2;
                while (e2 < e && ((k[e2] >>> 5) & ((1L << 25) - 1)) == g) e2++;
                m.tp += pairs(e2 - s2);
                m.tpAllowed += allowed(k, s2, e2, byB, consB);
                distinct++;
            }
            if (distinct > 1) ctx.planted().add("split_customer", person);
        }
        // профили с ящиком: человек с записью бренда; приписан — в клиенте есть запись бренда того же человека
        long[] pg = new long[n];
        int np = 0;
        for (int i = 0; i < n; i++) if (r.src[i] != Recs.SUP) pg[np++] = (long) r.person[i] << 30 | cl.current(i);
        long[] ps = Arrays.copyOf(pg, np);
        pg = null;
        Arrays.sort(ps);
        for (int i = 0; i < n; i++) {
            if (r.src[i] != Recs.SUP || r.emStart[i + 1] == r.emStart[i]) continue;
            long person = (long) r.person[i] << 30;
            int at = Arrays.binarySearch(ps, person);
            int ins = at >= 0 ? at : -at - 1;
            if (ins >= np || (ps[ins] >>> 30) != r.person[i]) continue;
            m.profiles++;
            if (Arrays.binarySearch(ps, person | cl.current(i)) >= 0) m.profilesLinked++;
        }
        // предсказанные пары и ложные слияния: по клиентам
        long[] gp = new long[n];
        for (int i = 0; i < n; i++) gp[i] = (long) cl.current(i) << 32 | r.person[i];
        Arrays.sort(gp);
        int[] finalId = cl.finalIds();
        for (int s = 0, e; s < n; s = e) {
            long g = gp[s] >>> 32;
            e = s;
            boolean mixed = false;
            while (e < n && (gp[e] >>> 32) == g) {
                if ((int) gp[e] != (int) gp[s]) mixed = true;
                e++;
            }
            m.predictedPairs += pairs(e - s);
            if (mixed) ctx.planted().add("false_merge", finalId[(int) g]);
        }
        m.precision = m.predictedPairs == 0 ? 1 : m.tp / (double) m.predictedPairs;
        m.recall = m.truePairs == 0 ? 1 : m.tp / (double) m.truePairs;
        m.recallAllowed = m.allowedPairs == 0 ? 1 : m.tpAllowed / (double) m.allowedPairs;
        m.profileShare = m.profiles == 0 ? 1 : m.profilesLinked / (double) m.profiles;
    }

    private static long pairs(long n) {
        return n * (n - 1) / 2;
    }

    /** Разрешённые пары группы [s, e) (записей брендов): внутри бренда — все; между брендами — у записей с согласием. */
    private static long allowed(long[] k, int s, int e, int[] byB, int[] consB) {
        Arrays.fill(byB, 0);
        Arrays.fill(consB, 0);
        int cons = 0;
        for (int x = s; x < e; x++) {
            int b = (int) ((k[x] >>> 1) & 15);
            if (b == 15) continue;
            byB[b]++;
            if ((k[x] & 1) == 1) {
                consB[b]++;
                cons++;
            }
        }
        long within = 0, consWithin = 0;
        for (int b = 0; b < 15; b++) {
            within += pairs(byB[b]);
            consWithin += pairs(consB[b]);
        }
        return within + pairs(cons) - consWithin;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Mdm m = ctx.get(KEY);
        boolean full = ctx.profile().scale() >= 1.0;
        boolean ok = full ? m.precision >= 0.95 && m.precision <= 0.998 && m.recallAllowed >= 0.80 && m.recallAllowed <= 0.97
                : m.precision >= 0.90 && m.recallAllowed >= 0.70;
        report.expect("единый клиент: точность и полнота (по разрешённым парам записей брендов) — в коридоре", ok,
                String.format(Locale.ROOT, "точность %.4f, полнота %.4f, по разрешённым %.4f", m.precision, m.recall, m.recallAllowed));
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("match_candidates", "decision", "auto_merge"),
                Aggregate.countEq("match_candidates", "decision", "review"), Aggregate.countEq("golden_members", "how", "split"),
                Aggregate.nulls("golden_customers", "retired_at"));
    }
}
