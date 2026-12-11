package io.hammerhall.data.mov.cdc;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * История строк {@code subscriptions}, {@code ratings} и {@code collection_items} — для журнала изменений: какая строка
 * когда и какой была. Всё — из опубликованных таблиц прогона; моменты и значения, которых в выпуске нет, — свои (потоки
 * {@code cdc.*}) и только между выпущенными, так что история кончается выпущенной строкой.
 *
 * <ul>
 *   <li><b>Подписка</b> — вставка в {@code started_at} (с пробным периодом — {@code trial}, доступ до его конца; без
 *       него — {@code active}); у шедших на начало окна — строка снимка на 01.10.2025 (оплаченный период, в который оно
 *       попадает). Каждый новый период — изменение в его начало: {@code active}, {@code ends_at} — конец периода
 *       (периоды — от конца пробного или начала, по московскому календарю, месяцами тарифа); отмена, переход, истечение
 *       после трёх неудачных списаний, удаление учётной записи — изменение в {@code cancelled_at} в строку выпуска.</li>
 *   <li><b>Оценка</b> — вставка в момент первой оценки и ровно {@code changes} изменений: {@code rating},
 *       {@code rated_at} = момент правки, {@code changes} = номер правки; последняя — строка выпуска. Первый момент у
 *       правленых — между соседями по id (id — по первой оценке), после регистрации и не позже рецензии − 2 мин;
 *       промежуточные значения — шаги ±1, ±2, а на момент рецензии — оценка рецензии.</li>
 *   <li><b>Фильм подборки</b> — вставка в {@code added_at} в конец подборки; заложено: убранные фильмы (вставка и
 *       удаление, места следующих — на одно выше), перестановки — фильм поднят на первое место и позже подборка снова
 *       отсортирована по дате добавления. Итог — места выпуска.</li>
 * </ul>
 */
final class History {
    static final byte SUBS = 0, RATINGS = 1, ITEMS = 2;
    static final String[] TABLES = {"subscriptions", "ratings", "collection_items"};
    static final long DAY = 86_400, HOUR = 3_600, MIN = 60;

    /**
     * Изменение строки: секунда, таблица, группа транзакции (подписка, оценка, подборка), ключ, порядок, операция
     * ({@code c}, {@code u}, {@code d}, {@code r} — снимок на начало окна), образ после (TSV; у {@code d} — образ до) и до.
     */
    record Change(int t, byte type, long group, long key, long seq, byte op, String image, String before) {
    }

    final long w0, cutoff;
    /** Потеря слота журнала [g0, g1): удаления фильмов подборок в неё не попадают (снимок удаления не восстановит). */
    final long g0, g1;
    final List<Change> changes = new ArrayList<>();
    long seq;
    /** Расхождения итога истории со строкой выпуска (должно быть 0) и примеры. */
    long mismatches;
    final List<String> mismatchExamples = new ArrayList<>();
    /** Счётчики заложенного и правил: убранные фильмы, перестановки, сортировки, ограничения оценок. */
    long removedItems, moves, sorts, reviewPinned, ratingFallback;

    History(long w0, long cutoff, long g0, long g1) {
        this.w0 = w0;
        this.cutoff = cutoff;
        this.g0 = g0;
        this.g1 = g1;
    }

    /** Строки одного ключа: последнее изменение (и его место в списке) — для склейки изменений одной секунды. */
    private final class KeyLog {
        final byte type;
        final long group, key;
        Change last;
        int lastIdx = -1;

        KeyLog(byte type, long group, long key) {
            this.type = type;
            this.group = group;
            this.key = key;
        }

        /** Изменение в секунду {@code t}: в ту же секунду — склейка с прежним; то же, что было, — пропуск. */
        void emit(long t, byte op, String image) {
            if (last != null && last.image().equals(image) && op != 'd' && last.op() != 'd') return;
            if (last != null && last.t() == t && op != 'd' && last.op() != 'd') {
                last = new Change((int) t, type, group, key, last.seq(), last.op(), image, last.before());
                changes.set(lastIdx, last);
                return;
            }
            String before = last == null ? null : last.image();
            last = new Change((int) t, type, group, key, seq++, op, op == 'd' ? before : image, before);
            lastIdx = changes.size();
            changes.add(last);
        }
    }

    private void mismatch(String what) {
        mismatches++;
        if (mismatchExamples.size() < 5) mismatchExamples.add(what);
    }

    /** Через {@code months} месяцев по московскому календарю (день — как у опоры, в коротком месяце — последний). */
    static long plusMonths(long anchor, int months) {
        return Instant.ofEpochSecond(anchor).atZone(Period.MOSCOW).plusMonths(months).toEpochSecond();
    }

    // ---------------------------------------------------------------- подписки

    void subscriptions(Path dir, RandomStreams.Stream st) throws IOException {
        Released subs = Released.read(dir, "subscriptions"), plans = Released.read(dir, "plans"),
                acts = Released.read(dir, "activations");
        Map<String, Integer> months = new HashMap<>();
        for (int i = 0; i < plans.size(); i++) {
            String[] f = plans.row(i);
            months.put(f[plans.col("id")], Integer.parseInt(f[plans.col("period_months")]));
        }
        Map<String, Integer> codeMonths = new HashMap<>();
        for (int i = 0; i < acts.size(); i++) {
            String[] f = acts.row(i);
            codeMonths.put(f[acts.col("subscription_id")], Integer.parseInt(f[acts.col("months")]));
        }
        int cId = subs.col("id"), cPlan = subs.col("plan_id"), cS = subs.col("started_at"), cT = subs.col("trial_ends_at"),
                cE = subs.col("ends_at"), cSt = subs.col("status"), cA = subs.col("auto_renew"), cC = subs.col("cancelled_at"),
                cR = subs.col("cancel_reason");
        for (int i = 0; i < subs.size(); i++) {
            String[] fin = subs.row(i);
            long id = Long.parseLong(fin[cId]);
            int m = months.get(fin[cPlan]);
            long s = Long.parseLong(fin[cS]), t = Released.longOr(fin[cT], -1), c = Released.longOr(fin[cC], -1);
            long tOrig = t;
            if (t >= 0 && t == c && fin[cR].equals("account_deleted")) {
                // пробный период, оборванный удалением: в выпуске его конец — момент удаления; до удаления — настоящий
                Integer cm = codeMonths.get(fin[cId]);
                if (cm != null) {
                    tOrig = plusMonths(s, cm);
                } else {
                    Rng r = st.at(id, 1);
                    long[] days = {7, 14, 30};
                    int k = 0;
                    while (k < days.length - 1 && s + days[k] * DAY <= c) k++;
                    if (k < days.length - 1 && r.chance(0.5)) k++;
                    tOrig = s + days[k] * DAY;
                }
            }
            long anchor = tOrig >= 0 ? tOrig : s;
            String[] f = fin.clone();
            f[cT] = tOrig >= 0 ? Long.toString(tOrig) : "";
            f[cE] = Long.toString(tOrig >= 0 ? tOrig : s);
            f[cSt] = tOrig >= 0 ? "trial" : "active";
            f[cA] = "t";
            f[cC] = "";
            f[cR] = "";
            KeyLog log = new KeyLog(SUBS, id, id);
            int k0 = 0;
            if (s < w0) {
                int k = 0;
                while (plusMonths(anchor, (k + 1) * m) <= w0) k++;
                f[cSt] = "active";
                f[cE] = Long.toString(plusMonths(anchor, (k + 1) * m));
                log.emit(w0, (byte) 'r', Released.join(f));
                k0 = k + 1;
            } else {
                log.emit(s, (byte) 'c', Released.join(f));
            }
            long stop = c >= 0 ? c : cutoff;
            for (int k = k0; ; k++) {
                long ps = plusMonths(anchor, k * m);
                if (ps >= stop || ps >= cutoff) break;
                f[cSt] = "active";
                f[cE] = Long.toString(plusMonths(anchor, (k + 1) * m));
                log.emit(Math.max(ps, s), (byte) 'u', Released.join(f));
            }
            if (c >= 0) log.emit(c, (byte) 'u', Released.join(fin));
            if (!log.last.image().equals(Released.join(fin))) mismatch("подписка " + id + ": итог " + log.last.image());
        }
    }

    // ---------------------------------------------------------------- оценки

    void ratings(Path dir, RandomStreams.Stream st) throws IOException {
        Released rt = Released.read(dir, "ratings"), users = Released.read(dir, "users"), reviews = Released.read(dir, "reviews");
        Map<String, Long> reg = new HashMap<>();
        for (int i = 0; i < users.size(); i++) {
            String[] f = users.row(i);
            reg.put(f[users.col("id")], Long.parseLong(f[users.col("registered_at")]));
        }
        // рецензия на тот же фильм тем же автором: момент и оценка автора на тот момент
        Map<String, long[]> rev = new HashMap<>();
        for (int i = 0; i < reviews.size(); i++) {
            String[] f = reviews.row(i);
            String k = f[reviews.col("user_id")] + "|" + f[reviews.col("movie_id")] + "|" + f[reviews.col("original_id")];
            rev.put(k, new long[]{Long.parseLong(f[reviews.col("created_at")]), Long.parseLong(f[reviews.col("rating")])});
        }
        int n = rt.size();
        int cId = rt.col("id"), cU = rt.col("user_id"), cM = rt.col("movie_id"), cO = rt.col("original_id"), cR = rt.col("rating"),
                cAt = rt.col("rated_at"), cCh = rt.col("changes");
        String[][] rows = new String[n][];
        long[] at = new long[n], up = new long[n];
        int[] ch = new int[n];
        long[][] review = new long[n][];
        for (int i = 0; i < n; i++) {
            rows[i] = rt.row(i);
            at[i] = Long.parseLong(rows[i][cAt]);
            ch[i] = Integer.parseInt(rows[i][cCh]);
            review[i] = rev.get(rows[i][cU] + "|" + rows[i][cM] + "|" + rows[i][cO]);
        }
        // верхняя граница первой оценки: не позже следующих по id (id — по первой оценке) и своих правок, рецензии − 2 мин
        long next = cutoff - 1;
        for (int i = n - 1; i >= 0; i--) {
            if (ch[i] == 0) {
                up[i] = at[i];
            } else {
                long own = at[i] - ch[i];
                if (review[i] != null) own = Math.min(own, review[i][0] - 120);
                up[i] = Math.min(own, next);
            }
            next = up[i];
        }
        long prev = w0;
        for (int i = 0; i < n; i++) {
            String[] f = rows[i].clone();
            long id = Long.parseLong(f[cId]);
            KeyLog log = new KeyLog(RATINGS, id, id);
            if (ch[i] == 0) {
                log.emit(at[i], (byte) 'c', Released.join(f));
                prev = Math.max(prev, at[i]);
                continue;
            }
            Rng r = st.at(id);
            int run = 0;
            while (i + run < n && ch[i + run] > 0) run++;
            long lo = Math.max(prev, Math.max(reg.getOrDefault(f[cU], w0), w0)), hi = up[i];
            long first;
            if (lo > hi) {
                ratingFallback++;
                first = hi;
            } else {
                first = lo + (long) ((hi - lo) * r.uniform(0.3, 1.0) / run);
            }
            prev = first;
            int c = ch[i];
            long[] t = new long[c + 1];
            t[0] = first;
            t[c] = at[i];
            if (c > 1) {
                // c − 1 различных секунд внутри (first, rated_at)
                Set<Long> pick = new HashSet<>();
                long span = at[i] - first - 1;
                while (pick.size() < c - 1) pick.add(first + 1 + (long) (r.nextDouble() * span));
                long[] mid = pick.stream().mapToLong(Long::longValue).sorted().toArray();
                System.arraycopy(mid, 0, t, 1, c - 1);
            }
            int[] v = new int[c + 1];
            v[c] = Integer.parseInt(f[cR]);
            for (int j = c - 1; j >= 0; j--) {
                int step = (r.chance(0.5) ? 1 : -1) * (r.chance(0.3) ? 2 : 1);
                v[j] = Math.max(1, Math.min(10, v[j + 1] + step));
                if (v[j] == v[j + 1]) v[j] = v[j + 1] - Integer.signum(step);
            }
            if (review[i] != null) {
                int jr = -1;
                for (int j = 0; j <= c; j++) if (t[j] <= review[i][0]) jr = j;
                if (jr >= 0 && jr < c) {
                    v[jr] = (int) review[i][1];
                    reviewPinned++;
                } else if (jr == c && v[c] != review[i][1]) {
                    mismatch("оценка " + id + ": рецензия после последней правки с другой оценкой");
                }
            }
            for (int j = 0; j <= c; j++) {
                f[cR] = Integer.toString(v[j]);
                f[cAt] = Long.toString(t[j]);
                f[cCh] = Integer.toString(j);
                log.emit(t[j], j == 0 ? (byte) 'c' : (byte) 'u', Released.join(f));
            }
            if (!log.last.image().equals(Released.join(rows[i]))) mismatch("оценка " + id + ": итог " + log.last.image());
        }
    }

    // ---------------------------------------------------------------- фильмы подборок

    /** Шаг подборки: момент, вид (0 — вставка, 1 — удаление, 2 — подъём на первое место, 3 — сортировка), фильм, доля. */
    record Step(long t, int kind, int movie, long added, double frac) {
    }

    void collectionItems(Path dir, RandomStreams.Stream st) throws IOException {
        Released ci = Released.read(dir, "collection_items"), cols = Released.read(dir, "collections"),
                users = Released.read(dir, "users"), rt = Released.read(dir, "ratings");
        Map<String, Long> deleted = new HashMap<>();
        for (int i = 0; i < users.size(); i++) {
            String[] f = users.row(i);
            if (!f[users.col("deleted_at")].isEmpty()) deleted.put(f[users.col("id")], Long.parseLong(f[users.col("deleted_at")]));
        }
        Map<String, List<Integer>> rated = new HashMap<>();
        for (int i = 0; i < rt.size(); i++) {
            String[] f = rt.row(i);
            if (!f[rt.col("movie_id")].isEmpty()) {
                rated.computeIfAbsent(f[rt.col("user_id")], k -> new ArrayList<>()).add(Integer.parseInt(f[rt.col("movie_id")]));
            }
        }
        Map<Integer, List<String[]>> items = new HashMap<>();
        for (int i = 0; i < ci.size(); i++) {
            String[] f = ci.row(i);
            items.computeIfAbsent(Integer.parseInt(f[ci.col("collection_id")]), k -> new ArrayList<>()).add(f);
        }
        int cPos = ci.col("position"), cMovie = ci.col("movie_id"), cAdded = ci.col("added_at");
        for (int ix = 0; ix < cols.size(); ix++) {
            String[] cf = cols.row(ix);
            int cid = Integer.parseInt(cf[cols.col("id")]);
            String user = cf[cols.col("user_id")];
            long created = Long.parseLong(cf[cols.col("created_at")]);
            long end = Math.min(cutoff, deleted.getOrDefault(user, Long.MAX_VALUE));
            List<String[]> fin = items.getOrDefault(cid, List.of());
            List<String[]> sorted = new ArrayList<>(fin);
            sorted.sort(Comparator.comparingInt(f -> Integer.parseInt(f[cPos])));
            Rng r = st.at(cid);
            List<Step> steps = new ArrayList<>();
            Set<Integer> inFinal = new HashSet<>();
            for (String[] f : sorted) {
                inFinal.add(Integer.parseInt(f[cMovie]));
                steps.add(new Step(Long.parseLong(f[cAdded]), 0, Integer.parseInt(f[cMovie]), Long.parseLong(f[cAdded]), 0));
            }
            // убранные фильмы: из оценённых автором, которых в подборке нет
            if (!sorted.isEmpty() && r.chance(0.22) && end - created > 2 * DAY) {
                List<Integer> cand = new ArrayList<>();
                for (int mv : rated.getOrDefault(user, List.of())) if (!inFinal.contains(mv) && !cand.contains(mv)) cand.add(mv);
                cand.sort(Integer::compare);
                int k = 1 + (r.chance(0.3) ? 1 : 0) + (r.chance(0.1) ? 1 : 0);
                for (int j = 0; j < k && !cand.isEmpty(); j++) {
                    int mv = cand.remove(r.nextInt(cand.size()));
                    long a = created + 60 + (long) (r.nextDouble() * (end - created - 2 * DAY));
                    long rm = a + HOUR + (long) (r.exponential(20) * DAY);
                    if (rm >= g0 - HOUR && rm < g1 + HOUR) rm = g1 + HOUR + (rm - g0 + HOUR);
                    if (rm >= end - MIN) continue;
                    steps.add(new Step(a, 0, mv, a, 0));
                    steps.add(new Step(rm, 1, mv, a, 0));
                    removedItems++;
                }
            }
            // перестановка: фильм — на первое место, позже — снова по дате добавления
            if (sorted.size() >= 3 && r.chance(0.12)) {
                long from = Long.parseLong(sorted.get(2)[cAdded]) + MIN;
                if (from < end - 2 * DAY) {
                    long t1 = from + (long) (r.nextDouble() * Math.min(120 * DAY, end - 2 * DAY - from));
                    long t2 = t1 + HOUR + (long) (r.exponential(10) * DAY);
                    double frac = r.nextDouble();
                    if (t2 < end - MIN) {
                        steps.add(new Step(t1, 2, 0, 0, frac));
                        steps.add(new Step(t2, 3, 0, 0, 0));
                    }
                }
            }
            steps.sort(Comparator.comparingLong(Step::t).thenComparingInt(Step::kind).thenComparingInt(Step::movie));
            simulate(cid, steps, sorted, cMovie, cPos, cAdded);
        }
    }

    private void simulate(int cid, List<Step> steps, List<String[]> fin, int cMovie, int cPos, int cAdded) {
        List<long[]> list = new ArrayList<>(); // {movie, added}
        Map<Integer, KeyLog> logs = new HashMap<>();
        for (Step s : steps) {
            switch (s.kind()) {
                case 0 -> {
                    list.add(new long[]{s.movie(), s.added()});
                    put(cid, logs, s.movie(), list.size(), s.added(), s.t(), (byte) 'c');
                }
                case 1 -> {
                    int at = -1;
                    for (int j = 0; j < list.size(); j++) if (list.get(j)[0] == s.movie()) at = j;
                    if (at < 0) throw new IllegalStateException("подборка " + cid + ": удаление того, чего нет");
                    list.remove(at);
                    KeyLog lg = logs.get(s.movie());
                    lg.emit(s.t(), (byte) 'd', lg.last.image());
                    for (int j = at; j < list.size(); j++) put(cid, logs, (int) list.get(j)[0], j + 1, list.get(j)[1], s.t(), (byte) 'u');
                }
                case 2 -> {
                    if (list.size() < 2) continue;
                    int j = 1 + (int) (s.frac() * (list.size() - 1));
                    long[] e = list.remove(j);
                    list.addFirst(e);
                    moves++;
                    for (int q = 0; q <= j; q++) put(cid, logs, (int) list.get(q)[0], q + 1, list.get(q)[1], s.t(), (byte) 'u');
                }
                default -> {
                    List<long[]> was = new ArrayList<>(list);
                    list.sort(Comparator.<long[]>comparingLong(a -> a[1]).thenComparingLong(a -> a[0]));
                    sorts++;
                    for (int q = 0; q < list.size(); q++) {
                        if (was.get(q) != list.get(q)) put(cid, logs, (int) list.get(q)[0], q + 1, list.get(q)[1], s.t(), (byte) 'u');
                    }
                }
            }
        }
        for (String[] f : fin) {
            KeyLog lg = logs.get(Integer.parseInt(f[cMovie]));
            String want = Released.join(f);
            if (lg == null || !lg.last.image().equals(want)) mismatch("подборка " + cid + ": итог " + (lg == null ? "нет" : lg.last.image()));
        }
        if (logs.size() < fin.size()) mismatch("подборка " + cid + ": ключей " + logs.size());
        if (cPos < 0 || cAdded < 0) throw new IllegalStateException();
    }

    private void put(int cid, Map<Integer, KeyLog> logs, int movie, int pos, long added, long t, byte op) {
        KeyLog lg = logs.computeIfAbsent(movie, mv -> new KeyLog(ITEMS, cid, ((long) cid << 32) | mv));
        lg.emit(t, op, cid + "\t" + movie + "\t" + pos + "\t" + added);
    }

    /** Изменения — по секунде, таблице, группе и порядку появления: события одной группы в секунду — одна транзакция. */
    void sort() {
        changes.sort(Comparator.comparingInt(Change::t).thenComparingInt(Change::type).thenComparingLong(Change::group)
                .thenComparingLong(Change::seq));
    }

    static long[] counts(List<Change> l) {
        long[] c = new long[3];
        for (Change x : l) c[x.type()]++;
        return c;
    }

    @Override
    public String toString() {
        return "изменений " + changes.size() + " " + Arrays.toString(counts(changes));
    }
}
