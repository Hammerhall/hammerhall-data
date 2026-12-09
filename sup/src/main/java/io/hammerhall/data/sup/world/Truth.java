package io.hammerhall.data.sup.world;

import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.core.world.BankPeople;
import io.hammerhall.data.core.world.MovieCodes;
import io.hammerhall.data.core.world.StoreFans;
import io.hammerhall.data.sup.causes.Ev;
import io.hammerhall.data.sup.causes.Kinds;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Истина «кто есть кто» (Фригг): связи, которые знают генераторы соседей, — по общим правилам мира
 * ({@code core.world}: {@link BankPeople}, {@link MovieCodes}, {@link StoreFans}, {@code ExchangeUsers}) и
 * подтверждённые ключом во входах. Правило называет человека у соседа; кто он у другого соседа — по доказательству:
 * ключ соседа в {@code reference} операции банка, код «Кременъ» в активации, привязка игры, ФИО и рождение (у правил
 * без общего ключа — с учётом швов «ё/е» и опечатки; тёзки разводятся исключением уже занятых).
 */
public final class Truth {
    private Truth() {
    }

    // ---------------------------------------------------------------- Movie ← «Кременъ»

    /**
     * Кто активировал код сам (правило {@link MovieCodes}): план кода — первая попытка с этим кодом (пользователь,
     * зарегистрированный под код); планы — по моменту регистрации пользователя, затем по коду; покупатель активирует
     * сам не больше одного кода.
     */
    static void movieCodes(World w, Map<String, long[]> firstAttempt) {
        Recs r = w.recs;
        List<Object[]> plans = new ArrayList<>();
        for (Map.Entry<String, long[]> e : firstAttempt.entrySet()) {
            long[] c = w.codes.get(e.getKey());
            if (c == null) continue;
            int user = w.movieRec(e.getValue()[2]);
            if (user < 0) continue;
            plans.add(new Object[]{r.created[user], e.getKey(), user, c});
        }
        plans.sort(Comparator.comparingLong((Object[] o) -> (long) o[0]).thenComparing(o -> (String) o[1]));
        Set<Long> used = new HashSet<>();
        long buyers = 0, mismatch = 0;
        for (Object[] o : plans) {
            String code = (String) o[1];
            long[] c = (long[]) o[3];
            if (!MovieCodes.buyerDraw(code, (int) c[1])) continue;
            int cust = w.storeRec(c[0]);
            if (cust < 0) continue;
            boolean b2b = r.display[cust] != null;
            int age = Period.localDate((long) o[0], Period.MOSCOW).getYear() - r.year[cust];
            if (!MovieCodes.buyerMay(b2b, age) || !used.add(c[0])) continue;
            int user = (int) o[2];
            if (r.sex[user] != r.sex[cust] || r.year[user] != r.year[cust]) mismatch++;
            w.links.add(new World.Link(cust, user, "movie_code", code));
            buyers++;
        }
        w.stat("truth.movie_code", buyers);
        w.stat("truth.movie_code_attr_mismatch", mismatch);
    }

    // ---------------------------------------------------------------- «Вигрид»: сбои регионов

    /** Сбой региона: обращается доля игроков ближайшего к их городу региона, заведённых до сбоя. */
    static void gameOutages(World w, List<long[]> incidents) {
        Recs r = w.recs;
        int nReg = w.regions.size();
        double[] lat = new double[nReg], lon = new double[nReg];
        Map<Integer, Integer> regIdx = new HashMap<>();
        for (int i = 0; i < nReg; i++) {
            World.City c = w.cities.get(w.regions.get(i).cityId());
            lat[i] = c == null ? 0 : c.lat();
            lon[i] = c == null ? 0 : c.lon();
            regIdx.put(w.regions.get(i).id(), i);
        }
        Map<Integer, Integer> cityRegion = new HashMap<>();
        List<List<Integer>> players = new ArrayList<>();
        for (int i = 0; i < nReg; i++) players.add(new ArrayList<>());
        for (int i = r.start[Recs.GAM]; i < r.end[Recs.GAM]; i++) {
            int city = r.city[i];
            Integer reg = cityRegion.get(city);
            if (reg == null) {
                World.City c = w.cities.get((long) city);
                reg = 0;
                double best = Double.MAX_VALUE;
                for (int k = 0; k < nReg && c != null; k++) {
                    double d = sq(c.lat() - lat[k]) + sq((c.lon() - lon[k]) * Math.cos(Math.toRadians(c.lat())));
                    if (d < best) {
                        best = d;
                        reg = k;
                    }
                }
                cityRegion.put(city, reg);
            }
            players.get(reg).add(i);
        }
        for (long[] inc : incidents) {
            Integer reg = regIdx.get((int) inc[1]);
            if (reg == null || inc[2] < w.from() || inc[2] >= w.now()) continue;
            for (int p : players.get(reg)) {
                if (r.created[p] >= inc[2]) continue;
                long key = inc[0] * 10_000_000L + r.key[p];
                if (!w.pick(Kinds.GAM_OUTAGE, key)) continue;
                Ev v = w.ev(Kinds.GAM_OUTAGE, p, inc[2], Long.toString(inc[0]));
                v.until = inc[3];
            }
        }
    }

    private static double sq(double x) {
        return x * x;
    }

    // ---------------------------------------------------------------- банк

    /** Зритель Movie в банке: «зритель» — свой клиент; «покупатель» — часть клиента «Кременъ» (правило банка). */
    static final class BankViewers {
        final Map<Long, Long> merged = new TreeMap<>();
        final Set<Long> own = new java.util.TreeSet<>();
    }

    private static BankViewers bv;

    /**
     * Зрители — клиенты банка, как их выбирает банк: по правилу {@link BankPeople#movieClient}; активатор кода, у
     * которого пол и год — как у покупателя, — тот же человек: в банке он, только если выбран покупатель.
     */
    static Set<Long> bankViewers(World w) {
        Recs r = w.recs;
        BankViewers v = new BankViewers();
        Set<Long> removed = new HashSet<>();
        for (Map.Entry<Long, Long> e : w.activatorBuyer.entrySet()) {
            int user = w.movieRec(e.getKey()), cust = w.storeRec(e.getValue());
            if (user < 0 || cust < 0 || r.display[cust] != null) continue;
            if (r.sex[user] != r.sex[cust] || r.year[user] != r.year[cust]) continue;
            if (w.storePicked.get((int) (long) e.getValue())) v.merged.put(e.getKey(), e.getValue());
            else removed.add(e.getKey());
        }
        for (int i = r.start[Recs.MOV]; i < r.end[Recs.MOV]; i++) {
            long u = r.key[i];
            if (BankPeople.movieClient(u, 1.0) && !v.merged.containsKey(u) && !removed.contains(u)) v.own.add(u);
        }
        bv = v;
        Set<Long> all = new HashSet<>(v.own);
        all.addAll(v.merged.keySet());
        w.stat("bank.viewers_own", v.own.size());
        w.stat("bank.viewers_merged", v.merged.size());
        return all;
    }

    /** Доказательства по {@code reference}: запись соседа → клиент банка (первый найденный) и расхождения. */
    private static final Map<Integer, int[]> evidence = new HashMap<>();
    private static final Map<Integer, String> evidenceKey = new HashMap<>();
    private static final Map<Integer, String> evidenceKind = new HashMap<>();
    private static long evidenceConflicts;

    static synchronized void bankEvidence(World w, int source, int bank, String kind, String ref) {
        int[] e = evidence.get(source);
        if (e == null) {
            evidence.put(source, new int[]{bank, 1});
            evidenceKey.put(source, ref);
            evidenceKind.put(source, kind);
        } else if (e[0] != bank) {
            evidenceConflicts++;
        } else {
            e[1]++;
        }
    }

    // ---------------------------------------------------------------- все связи

    static void links(World w) {
        Recs r = w.recs;
        Map<Integer, Integer> taken = new HashMap<>();
        // авиа: ключ брони в reference — всегда
        long airMissing = 0;
        for (int i = r.start[Recs.AIR]; i < r.end[Recs.AIR]; i++) {
            int[] e = evidence.get(i);
            if (e == null) {
                airMissing++;
                continue;
            }
            take(w, taken, i, e[0], evidenceKind.get(i), evidenceKey.get(i));
        }
        w.stat("truth.bank_air", r.end[Recs.AIR] - r.start[Recs.AIR] - airMissing);
        w.stat("truth.bank_air_missing", airMissing);
        // «Кременъ» и зрители — сначала по ключу, потом по ФИО и году с исключением занятых
        List<Integer> storeLeft = new ArrayList<>(), movieLeft = new ArrayList<>();
        long storeRef = 0, movieRef = 0;
        for (int c = w.storePicked.nextSetBit(0); c >= 0; c = w.storePicked.nextSetBit(c + 1)) {
            int s = w.storeRec(c);
            int[] e = evidence.get(s);
            if (e != null) {
                take(w, taken, s, e[0], "bank_store_ref", evidenceKey.get(s));
                storeRef++;
            } else {
                storeLeft.add(s);
            }
        }
        for (long u : bv.own) {
            int s = w.movieRec(u);
            int[] e = evidence.get(s);
            if (e != null) {
                take(w, taken, s, e[0], "bank_movie_ref", evidenceKey.get(s));
                movieRef++;
            } else {
                movieLeft.add(s);
            }
        }
        // покупатель-зритель (банк слил их в одного клиента): ключи оплат Movie — у клиента покупателя
        long viewerNotBuyer = 0;
        Map<Integer, Integer> bankOfStore = new HashMap<>();
        for (World.Link l : w.links) if (r.src[l.b()] == Recs.BNK && r.src[l.a()] == Recs.STO) bankOfStore.put(l.a(), l.b());
        w.stat("truth.bank_store_ref", storeRef);
        w.stat("truth.bank_movie_ref", movieRef);
        // кандидаты по ФИО: клиенты «Драупнира», ещё не связанные
        Map<Long, List<Integer>> byName = new HashMap<>();
        for (int i = r.start[Recs.BNK]; i < r.end[Recs.BNK]; i++) {
            if (taken.containsKey(i)) continue;
            byName.computeIfAbsent(nameKey(r, i, true), k -> new ArrayList<>()).add(i);
        }
        Matcher m = new Matcher();
        for (int s : storeLeft) {
            for (int b : byName.getOrDefault(nameKey(r, s, true), List.of())) {
                if (Seams.compat(r.last(s), r.last(b))) m.add(s, b, score(r, s, b));
            }
        }
        for (int s : movieLeft) {
            for (int b : byName.getOrDefault(nameKey(r, s, true), List.of())) {
                String dn = r.display[s];
                char initial = dn != null && dn.length() >= 2 ? dn.charAt(dn.length() - 2) : 0;
                String ln = r.last(b);
                if (ln != null && !ln.isEmpty() && Seams.norm(ln).charAt(0) == Seams.norm(String.valueOf(initial)).charAt(0)) m.add(s, b, score(r, s, b));
            }
        }
        Map<Integer, Integer> got = m.solve(taken.keySet(), w, "bank_attr");
        long storeAttr = 0, movieAttr = 0;
        for (int s : storeLeft) {
            Integer b = got.get(s);
            if (b == null) continue;
            take(w, taken, s, b, "bank_store_attr", null);
            storeAttr++;
        }
        for (int s : movieLeft) {
            Integer b = got.get(s);
            if (b == null) continue;
            take(w, taken, s, b, "bank_movie_attr", null);
            movieAttr++;
        }
        w.stat("truth.bank_store_attr", storeAttr);
        w.stat("truth.bank_movie_attr", movieAttr);
        w.stat("truth.bank_store_missing", storeLeft.size() - storeAttr);
        w.stat("truth.bank_movie_missing", movieLeft.size() - movieAttr);
        for (World.Link l : w.links) if (r.src[l.b()] == Recs.BNK && r.src[l.a()] == Recs.STO) bankOfStore.put(l.a(), l.b());
        for (Map.Entry<Long, Long> e : bv.merged.entrySet()) {
            int viewer = w.movieRec(e.getKey());
            int[] ev = evidence.get(viewer);
            Integer storeBank = bankOfStore.get(w.storeRec(e.getValue()));
            if (ev != null && storeBank != null && ev[0] != storeBank) viewerNotBuyer++;
        }
        w.stat("truth.bank_evidence_conflicts", evidenceConflicts + viewerNotBuyer);
        sport(w);
        crypto(w);
        evidence.clear();
        evidenceKey.clear();
        evidenceKind.clear();
        evidenceConflicts = 0;
        bv = null;
    }

    private static void take(World w, Map<Integer, Integer> taken, int source, int bank, String kind, String key) {
        Integer prev = taken.putIfAbsent(bank, source);
        if (prev != null && prev != source) {
            w.stat("truth.bank_taken_twice", 1);
            return;
        }
        w.links.add(new World.Link(source, bank, kind, key));
    }

    /** Ключ «имя + пол + год» записи. */
    static long nameKey(Recs r, int i, boolean yo) {
        String f = r.first(i);
        if (f == null) return -1;
        if (yo) f = f.replace('ё', 'е').replace('Ё', 'Е');
        return io.hammerhall.data.core.random.RandomStreams.fnv64(f) * 31 + r.sex[i] * 4099L + r.year[i];
    }

    /** Чем ближе — тем больше: город, фамилия без шва, приход в банк рядом с регистрацией у соседа. */
    static double score(Recs r, int s, int b) {
        double sc = 0;
        if (r.city[s] == r.city[b]) sc += 2;
        if (r.last[s] == r.last[b]) sc += 1;
        sc -= Math.abs(r.created[s] - r.created[b]) / (86_400.0 * 3650);
        return sc;
    }

    // ---------------------------------------------------------------- лига ← «Кременъ»

    /**
     * Клиент-человек «Кременъ» из города клуба, который по правилу {@link StoreFans#isFan} — болельщик: болельщик с тем же
     * именем, полом и годом, фамилия — та же или со швом ({@link StoreFans#sameLastName}), любимый клуб — клуб его
     * города (город болельщика мог смениться — переезд).
     */
    static void sport(World w) {
        Recs r = w.recs;
        Map<Long, List<Integer>> fans = new HashMap<>();
        for (int i = r.start[Recs.SPT]; i < r.end[Recs.SPT]; i++) fans.computeIfAbsent(nameKey(r, i, false), k -> new ArrayList<>()).add(i);
        Matcher m = new Matcher();
        long rule = 0;
        for (int s = r.start[Recs.STO]; s < r.end[Recs.STO]; s++) {
            if (r.display[s] != null || !StoreFans.isFan(r.key[s])) continue;
            Set<Integer> clubs = w.clubsByCity().get((long) r.city[s]);
            if (clubs == null) continue;
            rule++;
            for (int f : fans.getOrDefault(nameKey(r, s, false), List.of())) {
                if (!clubs.contains(r.aux[f])) continue;
                if (!StoreFans.sameLastName(r.last(s), r.last(f))) continue;
                m.add(s, f, (r.last[s] == r.last[f] ? 1 : 0) + (r.city[s] == r.city[f] ? 1 : 0));
            }
        }
        Map<Integer, Integer> got = m.solve(Set.of(), w, "sport");
        for (Map.Entry<Integer, Integer> e : new TreeMap<>(got).entrySet()) {
            w.links.add(new World.Link(e.getKey(), e.getValue(), "sport_rule", null));
        }
        w.stat("truth.sport_rule_customers", rule);
        w.stat("truth.sport_rule", got.size());
    }

    // ---------------------------------------------------------------- биржа ← банк

    /**
     * Клиент «Драупнира», которого правило {@code ExchangeUsers} делает пользователем биржи: пользователь с тем же
     * именем, полом и датой рождения, фамилия — та же или со швом биржи; реквизиты «Драупнира» — маска счёта клиента.
     */
    static void crypto(World w) {
        Recs r = w.recs;
        Map<Long, List<Integer>> users = new HashMap<>();
        for (int i = r.start[Recs.CRP]; i < r.end[Recs.CRP]; i++) {
            if (r.bday[i] == Integer.MIN_VALUE) continue;
            users.computeIfAbsent(bdayKey(r, i), k -> new ArrayList<>()).add(i);
        }
        Map<Long, Set<String>> masks = new HashMap<>();
        for (Map.Entry<Long, String> e : w.accountMask.entrySet()) {
            int rec = e.getKey() < w.accountRec.length ? w.accountRec[(int) (long) e.getKey()] : -1;
            if (rec >= 0) masks.computeIfAbsent(r.key[rec], k -> new HashSet<>()).add(e.getValue());
        }
        Matcher m = new Matcher();
        for (long[] p : w.exchangePicked) {
            int b = w.bankRec(p[0]);
            if (b < 0) continue;
            Set<String> mine = masks.getOrDefault(p[0], Set.of());
            for (int u : users.getOrDefault(bdayKey(r, b), List.of())) {
                if (!Seams.compat(r.last(b), r.last(u))) continue;
                double sc = r.last[b] == r.last[u] ? 1 : 0;
                for (String[] d : w.cryptoDetails.getOrDefault(r.key[u], List.of())) if (mine.contains(d[0])) sc += 5;
                m.add(b, u, sc);
            }
        }
        Map<Integer, Integer> got = m.solve(Set.of(), w, "crypto");
        for (Map.Entry<Integer, Integer> e : new TreeMap<>(got).entrySet()) {
            w.links.add(new World.Link(e.getKey(), e.getValue(), "crypto_rule", null));
        }
        w.stat("truth.crypto_rule_clients", w.exchangePicked.size());
        w.stat("truth.crypto_rule", got.size());
    }

    static long bdayKey(Recs r, int i) {
        String f = r.first(i);
        return (f == null ? 0 : io.hammerhall.data.core.random.RandomStreams.fnv64(f)) * 31 + r.sex[i] * 1_000_003L + r.bday[i];
    }

    // ---------------------------------------------------------------- сопоставление с исключением

    /**
     * Пары «источник → кандидат» с оценкой. Решение: однозначные пары занимают кандидата; у прочих занятые
     * исключаются, пока что-то меняется; оставшиеся тёзки — по наибольшей оценке (затем — по меньшему номеру), счёт
     * таких — в итоги.
     */
    static final class Matcher {
        final Map<Integer, List<double[]>> cand = new TreeMap<>();

        void add(int s, int c, double score) {
            cand.computeIfAbsent(s, k -> new ArrayList<>()).add(new double[]{c, score});
        }

        Map<Integer, Integer> solve(Set<Integer> preTaken, World w, String label) {
            Map<Integer, Integer> out = new HashMap<>();
            Set<Integer> taken = new HashSet<>(preTaken);
            boolean changed = true;
            while (changed) {
                changed = false;
                for (Map.Entry<Integer, List<double[]>> e : cand.entrySet()) {
                    if (out.containsKey(e.getKey())) continue;
                    List<double[]> live = new ArrayList<>();
                    for (double[] c : e.getValue()) if (!taken.contains((int) c[0])) live.add(c);
                    if (live.size() == 1) {
                        out.put(e.getKey(), (int) live.getFirst()[0]);
                        taken.add((int) live.getFirst()[0]);
                        changed = true;
                    }
                }
            }
            long ambiguous = 0;
            for (Map.Entry<Integer, List<double[]>> e : cand.entrySet()) {
                if (out.containsKey(e.getKey())) continue;
                List<double[]> live = new ArrayList<>();
                for (double[] c : e.getValue()) if (!taken.contains((int) c[0])) live.add(c);
                if (live.isEmpty()) continue;
                live.sort(Comparator.comparingDouble((double[] c) -> -c[1]).thenComparingDouble(c -> c[0]));
                out.put(e.getKey(), (int) live.getFirst()[0]);
                taken.add((int) live.getFirst()[0]);
                ambiguous++;
            }
            w.stat("truth." + label + "_ambiguous", ambiguous);
            return out;
        }
    }

    /** Швы имён соседей. */
    public static final class Seams {
        private Seams() {
        }

        public static String norm(String s) {
            return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT).replace('ё', 'е');
        }

        /** Та же фамилия или со швом: «ё/е», две соседние буквы местами, удвоенная буква. */
        public static boolean compat(String a, String b) {
            if (a == null || b == null) return false;
            String x = norm(a), y = norm(b);
            if (x.equals(y)) return true;
            int n = x.length();
            if (y.length() == n) {
                int i = 0;
                while (i < n && x.charAt(i) == y.charAt(i)) i++;
                return i + 1 < n && x.charAt(i) == y.charAt(i + 1) && x.charAt(i + 1) == y.charAt(i)
                        && x.regionMatches(i + 2, y, i + 2, n - i - 2);
            }
            if (y.length() == n + 1) return doubled(x, y);
            if (x.length() == y.length() + 1) return doubled(y, x);
            return false;
        }

        private static boolean doubled(String x, String y) {
            for (int i = 0; i < x.length(); i++) {
                if (y.charAt(i) != x.charAt(i)) return false;
                if (y.charAt(i + 1) == x.charAt(i) && x.regionMatches(i + 1, y, i + 2, x.length() - i - 1)) return true;
            }
            return false;
        }
    }
}
