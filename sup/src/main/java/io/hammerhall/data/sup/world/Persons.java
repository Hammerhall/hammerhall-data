package io.hammerhall.data.sup.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Истинные люди: записи брендов, связанные истиной ({@link Truth}), — один человек (союз-поиск). У человека — ФИО,
 * пол, дата рождения и город «как на самом деле»: имя — из записи-первоисточника (магазин, аукцион, банк, биржа,
 * болельщик), у кого полного имени у соседей нет — из пулов имён соседей; семья (общий ящик бывает только в семье);
 * личные ящики (1–3 за окно, смена ≈ 8 % в год) у шести выдуманных почтовых служб {@code .example}.
 */
public final class Persons {
    public static final String[] MAIL = {"pochta.example", "yashik.example", "svyaz.example", "lastochka.example",
            "golub.example", "konvert.example"};

    public int n;
    /** Человек записи (индекс человека) и записи человека (через {@link #recStart}/{@link #recList}). */
    public int[] personOf;
    public int[] recStart, recList;
    /** Номер человека в выпуске: индекс + 1 (люди — по наименьшему id записи). */
    public long id(int p) {
        return p + 1L;
    }

    public int[] first, last, middle;
    public byte[] sex;
    public int[] bday;
    public int[] city;
    public long[] family;
    /**
     * Ящики: у человека — от {@link #boxStart}; ящик, с какого дня (epoch day), общий ли. Строки личных ящиков не
     * хранятся (≈ 8 млн в {@code full}) — {@link #box(int, int)} повторяет их вывод; общие ящики семей — в словаре.
     */
    public int[] boxStart;
    public int[] boxFrom;
    public boolean[] boxShared;
    private RandomStreams.Stream mailSt;
    private long mailSeed;
    private Recs mailRecs;
    private final Map<Long, String> familyBoxes = new HashMap<>();
    /** Ключ отбора профиля (хеш канонической записи). */
    public double[] profileDraw;
    public final Recs.Dict names;

    private Persons(Recs.Dict names) {
        this.names = names;
    }

    public static Persons build(World w, long seed) {
        Recs r = w.recs;
        Persons p = new Persons(r.names);
        int n = r.n;
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        for (World.Link l : w.links) union(parent, l.a(), l.b());
        // кластеры → люди по наименьшему id записи
        long[] minId = new long[n];
        Arrays.fill(minId, Long.MAX_VALUE);
        for (int i = 0; i < n; i++) {
            int root = find(parent, i);
            minId[root] = Math.min(minId[root], r.id(i));
        }
        int roots = 0;
        for (int i = 0; i < n; i++) if (find(parent, i) == i) roots++;
        // люди — по наименьшему id записи: (id << 23 | номер корня), сортировка без объектов
        int[] rootOf = new int[roots];
        long[] packed = new long[roots];
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (parent[i] != i) continue;
            rootOf[k] = i;
            packed[k] = (minId[i] << 23) | k;
            k++;
        }
        Arrays.sort(packed);
        int[] rankOfRoot = new int[n];
        long[] order = new long[roots];
        for (int x = 0; x < roots; x++) {
            int kk = (int) (packed[x] & ((1 << 23) - 1));
            rankOfRoot[rootOf[kk]] = x;
            order[x] = packed[x] >>> 23;
        }
        p.n = roots;
        p.personOf = new int[n];
        int[] count = new int[roots + 1];
        for (int i = 0; i < n; i++) {
            int pp = rankOfRoot[find(parent, i)];
            p.personOf[i] = pp;
            count[pp + 1]++;
        }
        p.recStart = new int[roots + 1];
        for (int i = 0; i < roots; i++) p.recStart[i + 1] = p.recStart[i] + count[i + 1];
        p.recList = new int[n];
        int[] fill = Arrays.copyOf(p.recStart, roots);
        for (int i = 0; i < n; i++) p.recList[fill[p.personOf[i]]++] = i;
        p.attributes(w, seed);
        p.families(w, seed);
        p.mailboxes(w, seed);
        RandomStreams.Stream prof = new RandomStreams(seed).stream("sup.profile");
        p.profileDraw = new double[roots];
        for (int i = 0; i < roots; i++) p.profileDraw[i] = prof.unit(order[i]);
        return p;
    }

    static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    static void union(int[] parent, int a, int b) {
        int x = find(parent, a), y = find(parent, b);
        if (x != y) parent[Math.max(x, y)] = Math.min(x, y);
    }

    public boolean selected(int person, double scale) {
        return scale >= 1.0 || profileDraw[person] < scale;
    }

    // ---------------------------------------------------------------- ФИО, пол, рождение, город

    /** Порядок записей-первоисточников имени. */
    private static final int[] NAME_ORDER = {Recs.STO, Recs.AUC, Recs.BNK, Recs.CRP, Recs.SPT, Recs.MOV, Recs.GAM, Recs.AIR, Recs.SUP};

    private void attributes(World w, long seed) {
        Recs r = w.recs;
        first = new int[n];
        last = new int[n];
        middle = new int[n];
        sex = new byte[n];
        bday = new int[n];
        city = new int[n];
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.persons");
        NamePools pools = new NamePools(w);
        for (int pi = 0; pi < n; pi++) {
            Rng rng = st.at(id(pi));
            int best = -1, bestRank = 99;
            byte sx = 0;
            int year = 0, bd = Integer.MIN_VALUE, mid = -1;
            long cityAt = Long.MIN_VALUE;
            int ct = 0;
            String country = null;
            for (int q = recStart[pi]; q < recStart[pi + 1]; q++) {
                int i = recList[q];
                int src = r.src[i];
                boolean company = (src == Recs.STO || src == Recs.AUC) && r.display[i] != null && r.first[i] < 0;
                int rk = 0;
                while (NAME_ORDER[rk] != src) rk++;
                if (r.first[i] >= 0 && r.last[i] >= 0 && !company && rk < bestRank) {
                    bestRank = rk;
                    best = i;
                }
                if (sx == 0 && r.sex[i] != 0) sx = r.sex[i];
                if (r.bday[i] != Integer.MIN_VALUE && bd == Integer.MIN_VALUE) bd = r.bday[i];
                if (year == 0 && r.year[i] != 0) year = r.year[i];
                if (mid < 0 && r.middle[i] >= 0) mid = r.middle[i];
                if (r.city[i] != 0 && r.created[i] > cityAt) {
                    cityAt = r.created[i];
                    ct = r.city[i];
                }
                if (country == null && r.country[i] >= 0) country = r.country(i);
            }
            if (sx == 0) sx = (byte) (rng.chance(0.62) ? 1 : 2);
            int s = sx == 2 ? 1 : 0;
            boolean foreign = country != null && !country.equals("RUS") && !country.equals("BLR") && !country.equals("KAZ")
                    && !country.equals("UKR") && !country.equals("UZB") && !country.equals("KGZ") && !country.equals("ARM");
            if (best >= 0) {
                first[pi] = r.first[best];
                last[pi] = r.last[best];
            } else {
                // полного имени нет: «Имя Ф.» кино (имя и первая буква фамилии), иначе — по стране, иначе — из пулов
                int one = -1;
                for (int q = recStart[pi]; q < recStart[pi + 1] && one < 0; q++) {
                    int i = recList[q];
                    String dn = r.display[i];
                    if (r.src[i] == Recs.MOV && r.first[i] >= 0 && dn != null && dn.length() >= 2 && dn.endsWith(".")) one = i;
                }
                if (one >= 0) {
                    String dn = r.display[one];
                    first[pi] = r.first[one];
                    last[pi] = names.id(pools.lastStarting(s, dn.charAt(dn.length() - 2), rng));
                } else if (foreign) {
                    String[] fn = pools.foreign(country, sx, rng);
                    first[pi] = names.id(fn[0]);
                    last[pi] = names.id(fn[1]);
                } else {
                    first[pi] = names.id(pools.first(s, rng));
                    last[pi] = names.id(pools.last(s, rng));
                }
            }
            middle[pi] = mid >= 0 ? mid : foreign ? -1 : names.id(pools.middle(s, rng));
            sex[pi] = sx;
            if (year == 0) year = 1960 + rng.nextInt(45);
            if (bd == Integer.MIN_VALUE) bd = (int) LocalDate.of(year, 1, 1).toEpochDay() + rng.nextInt(365);
            bday[pi] = bd;
            if (ct == 0) ct = w.ruCities.isEmpty() ? 0 : (int) w.ruCities.get(rng.nextInt(Math.min(40, w.ruCities.size()))).id();
            city[pi] = ct;
        }
    }

    /** Пулы имён соседей (без настоящих имён извне). */
    static final class NamePools {
        final String[][] first = new String[2][], last = new String[2][], middle = new String[2][];
        final double[][] fw = new double[2][], lw = new double[2][], mw = new double[2][];
        final Map<String, List<String[]>> foreign;
        final Map<String, List<String>> byInitial = new HashMap<>();

        NamePools(World w) {
            for (int s = 0; s < 2; s++) {
                fill(w.firstPool.get(s), first, fw, s);
                fill(w.lastPool.get(s), last, lw, s);
                fill(w.middlePool.get(s), middle, mw, s);
                for (String l : last[s]) byInitial.computeIfAbsent(s + ":" + Character.toUpperCase(l.charAt(0)), x -> new ArrayList<>()).add(l);
            }
            foreign = w.foreignNames;
        }

        private static void fill(TreeMap<String, Integer> m, String[][] names, double[][] cum, int s) {
            names[s] = m.keySet().toArray(new String[0]);
            cum[s] = new double[names[s].length];
            double t = 0;
            int i = 0;
            for (int v : m.values()) {
                t += v;
                cum[s][i++] = t;
            }
        }

        private static String pick(String[] names, double[] cum, Rng r) {
            if (names.length == 0) return "Иван";
            double x = r.nextDouble() * cum[cum.length - 1];
            int i = Arrays.binarySearch(cum, x);
            if (i < 0) i = -i - 1;
            return names[Math.min(i, names.length - 1)];
        }

        String first(int s, Rng r) {
            return pick(first[s], fw[s], r);
        }

        String last(int s, Rng r) {
            return pick(last[s], lw[s], r);
        }

        String middle(int s, Rng r) {
            return pick(middle[s], mw[s], r);
        }

        String lastStarting(int s, char c, Rng r) {
            List<String> l = byInitial.get(s + ":" + Character.toUpperCase(c));
            return l == null || l.isEmpty() ? last(s, r) : l.get(r.nextInt(l.size()));
        }

        String[] foreign(String country, byte sex, Rng r) {
            List<String[]> l = foreign.get(country);
            if (l == null || l.isEmpty()) l = foreign.getOrDefault("USA", List.of());
            if (l.isEmpty()) return new String[]{"Alex", "Morgan"};
            String want = sex == 2 ? "f" : "m";
            for (int t = 0; t < 8; t++) {
                String[] x = l.get(r.nextInt(l.size()));
                if (x[2].equals(want)) return x;
            }
            return l.get(r.nextInt(l.size()));
        }
    }

    // ---------------------------------------------------------------- семьи

    /** Семьи: люди с одной фамилией (без родового окончания) в одном городе — по двое-трое, малой долей. */
    private void families(World w, long seed) {
        family = new long[n];
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.families");
        Map<Long, List<Integer>> groups = new HashMap<>();
        for (int i = 0; i < n; i++) {
            String l = names.get(last[i]);
            if (l == null || city[i] == 0) continue;
            String stem = l.toLowerCase(Locale.ROOT).replace('ё', 'е');
            if (sex[i] == 2 && stem.endsWith("а")) stem = stem.substring(0, stem.length() - 1);
            if (sex[i] == 2 && stem.endsWith("ая")) stem = stem.substring(0, stem.length() - 2) + "ий";
            long key = RandomStreams.fnv64(stem) * 31 + city[i];
            if (!st.at(key).chance(0.5)) continue;
            groups.computeIfAbsent(key, x -> new ArrayList<>()).add(i);
        }
        for (Map.Entry<Long, List<Integer>> e : new TreeMap<>(groups).entrySet()) {
            List<Integer> g = e.getValue();
            Rng r = st.at(e.getKey(), 1);
            int i = 0;
            while (i + 1 < g.size()) {
                int size = r.chance(0.7) ? 2 : 3;
                if (i + size > g.size()) size = g.size() - i;
                if (size < 2) break;
                if (r.chance(0.35)) {
                    long fid = id(g.get(i));
                    for (int k = 0; k < size; k++) family[g.get(i + k)] = fid;
                }
                i += size;
            }
        }
    }

    // ---------------------------------------------------------------- ящики

    public static String translit(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) {
            String t = switch (c) {
                case 'а' -> "a"; case 'б' -> "b"; case 'в' -> "v"; case 'г' -> "g"; case 'д' -> "d"; case 'е', 'ё', 'э' -> "e";
                case 'ж' -> "zh"; case 'з' -> "z"; case 'и', 'й' -> "i"; case 'к' -> "k"; case 'л' -> "l"; case 'м' -> "m";
                case 'н' -> "n"; case 'о' -> "o"; case 'п' -> "p"; case 'р' -> "r"; case 'с' -> "s"; case 'т' -> "t";
                case 'у' -> "u"; case 'ф' -> "f"; case 'х' -> "kh"; case 'ц' -> "ts"; case 'ч' -> "ch"; case 'ш' -> "sh";
                case 'щ' -> "shch"; case 'ы' -> "y"; case 'ю' -> "iu"; case 'я' -> "ia"; case 'ь', 'ъ' -> "";
                default -> (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') ? String.valueOf(c) : "";
            };
            sb.append(t);
        }
        return sb.toString();
    }

    /**
     * Ящики людей: первый — до окна, смена ≈ 8 % в год (второй, изредка третий); у человека с почтой аукциона — она же
     * (своя служба аукциона); у семьи — общий ящик (у каждого члена — с тем же днём).
     */
    private void mailboxes(World w, long seed) {
        Recs r = w.recs;
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.mailboxes");
        mailSt = st;
        mailSeed = seed;
        mailRecs = r;
        int cap = n + n / 2 + 16, nb = 0;
        int[] froms = new int[cap];
        boolean[] shared = new boolean[cap];
        boxStart = new int[n + 1];
        int start = (int) w.config().period().from().toEpochDay();
        int end = (int) io.hammerhall.data.core.time.Period.localDate(w.now(), io.hammerhall.data.core.time.Period.MOSCOW).toEpochDay();
        for (int i = 0; i < n; i++) {
            boxStart[i] = nb;
            if (nb + 4 > froms.length) {
                froms = Arrays.copyOf(froms, froms.length * 3 / 2 + 4);
                shared = Arrays.copyOf(shared, froms.length);
            }
            // те же выборки, что в box(person, b): строки не хранятся
            Rng rng = mailSt.at(id(i));
            String[] fl = mailNames(i);
            if (aucHandle(i) == null) box(fl[0], fl[1], id(i), rng, 0, seed);
            froms[nb++] = start - 400 - rng.nextInt(3000);
            double yearly = 0.08;
            int d = start + (int) (-Math.log(1 - rng.nextDouble()) / yearly * 365);
            if (d < end) {
                box(fl[0], fl[1], id(i), rng, 1, seed);
                froms[nb++] = d;
                int d2 = d + (int) (-Math.log(1 - rng.nextDouble()) / yearly * 365);
                if (d2 < end) {
                    box(fl[0], fl[1], id(i), rng, 2, seed);
                    froms[nb++] = d2;
                }
            }
            if (family[i] != 0) {
                String l = fl[1];
                // хвост общего ящика — номер (семья, 4-й): с личными ящиками не совпадёт
                familyBoxes.computeIfAbsent(family[i], k -> "family." + l + "." + tail(k * 4 + 3, seed) + "@" + MAIL[(int) (k % MAIL.length)]);
                shared[nb] = true;
                froms[nb++] = start - 800 - (int) (family[i] % 900);
            }
        }
        boxStart[n] = nb;
        boxFrom = Arrays.copyOf(froms, nb);
        boxShared = Arrays.copyOf(shared, nb);
    }

    /** Имя и фамилия транслитом для ящика (пустые — заглушки). */
    private String[] mailNames(int i) {
        String f = translit(names.get(first[i])), l = translit(names.get(last[i]));
        if (f.isEmpty()) f = "user";
        if (l.isEmpty()) l = "id" + id(i);
        return new String[]{f, l};
    }

    /** Почта аукциона человека (последняя из его записей аукциона) или {@code null}. */
    private String aucHandle(int i) {
        String auc = null;
        for (int q = recStart[i]; q < recStart[i + 1]; q++) {
            int rec = recList[q];
            if (mailRecs.src[rec] == Recs.AUC && mailRecs.handle[rec] != null) auc = mailRecs.handle[rec];
        }
        return auc;
    }

    /** Ящик {@code b} человека {@code person}: общий — из словаря семей, личный — повтором выборок {@link #mailboxes}. */
    public String box(int person, int b) {
        if (boxShared[b]) return familyBoxes.get(family[person]);
        int k = b - boxStart[person];
        Rng rng = mailSt.at(id(person));
        String[] fl = mailNames(person);
        String auc = aucHandle(person);
        String b1 = auc != null ? auc : box(fl[0], fl[1], id(person), rng, 0, mailSeed);
        if (k == 0) return b1;
        rng.nextInt(3000);
        rng.nextDouble();
        String b2 = box(fl[0], fl[1], id(person), rng, 1, mailSeed);
        if (k == 1) return b2;
        rng.nextDouble();
        return box(fl[0], fl[1], id(person), rng, 2, mailSeed);
    }

    /**
     * Личный ящик: шаблон из имени и фамилии и хвост — номер (человек, по счёту ящик) через перестановку: хвосты разных
     * ящиков одного человека не похожи, ящики разных людей не совпадают.
     */
    private static String box(String f, String l, long id, Rng r, int k, long seed) {
        String local = switch (r.nextInt(5)) {
            case 0 -> f + "." + l;
            case 1 -> f.charAt(0) + "." + l;
            case 2 -> l + "." + f;
            case 3 -> f + "_" + l + (10 + r.nextInt(89));
            default -> f + l + (1960 + r.nextInt(50));
        };
        if (k > 0) local = local + "." + (k + 1) + r.nextInt(10);
        return local + "." + tail(id * 4 + k, seed) + "@" + MAIL[r.nextInt(MAIL.length)];
    }

    private static long feistelSeed = Long.MIN_VALUE;
    private static int[] feistelTable;

    /** Раундовые функции перестановки: 4 раунда × 2¹³ значений от зерна. */
    private static synchronized int[] feistel(long seed) {
        if (feistelTable == null || feistelSeed != seed) {
            Rng r = new RandomStreams(seed).stream("sup.persons.mailbox.tail").at(0);
            int[] t = new int[4 << 13];
            for (int i = 0; i < t.length; i++) t[i] = r.nextInt(8192);
            feistelTable = t;
            feistelSeed = seed;
        }
        return feistelTable;
    }

    /**
     * 36⁵ хвостов: перестановка Фейстеля на 2²⁶ с обходом цикла — взаимно однозначно на [0, 36⁵); хвост с внутренним
     * именем платформы в буквах — шестизначный (цифра «0» третьим знаком).
     */
    public static String tail(long x, long seed) {
        final long n = 60_466_176L; // 36^5
        if (x < 0 || x >= n) throw new IllegalArgumentException("хвост ящика: номер вне 36^5: " + x);
        int[] f = feistel(seed);
        long y = x;
        do {
            int a = (int) (y >>> 13), b = (int) (y & 8191);
            for (int round = 0; round < 4; round++) {
                int t = b;
                b = a ^ f[round << 13 | b];
                a = t;
            }
            y = ((long) a << 13) | b;
        } while (y >= n);
        StringBuilder sb = new StringBuilder(Long.toString(y, 36));
        while (sb.length() < 5) sb.insert(0, '0');
        String t = sb.toString();
        // в буквах хвоста случайно сложилось внутреннее имя платформы — разбить цифрой после второго знака: 6 знаков (с
        // пятизначными хвостами не совпадёт, разные хвосты останутся разными), подряд букв не больше трёх
        return letterRun(t) >= 4 && io.hammerhall.data.core.check.PublicNames.isInternal(t) ? t.substring(0, 2) + "0" + t.substring(2) : t;
    }

    /** Самый длинный отрезок букв подряд. */
    private static int letterRun(String t) {
        int best = 0, run = 0;
        for (int i = 0; i < t.length(); i++) {
            run = Character.isLetter(t.charAt(i)) ? run + 1 : 0;
            best = Math.max(best, run);
        }
        return best;
    }

    /** Личный ящик человека на день (последний начавшийся, не общий). */
    public String boxOn(int person, int epochDay) {
        int best = boxStart[person];
        int bestFrom = Integer.MIN_VALUE;
        for (int b = boxStart[person]; b < boxStart[person + 1]; b++) {
            if (boxShared[b]) continue;
            if (boxFrom[b] <= epochDay && boxFrom[b] >= bestFrom) {
                best = b;
                bestFrom = boxFrom[b];
            }
        }
        return box(person, best);
    }

    /** Общий ящик семьи человека или {@code null}. */
    public String familyBox(int person) {
        if (family[person] != 0) return familyBoxes.get(family[person]);
        return null;
    }

    /** Ящик сменился после дня {@code epochDay} (у человека есть ящик новее). */
    public int boxChangeAfter(int person, int epochDay) {
        int best = Integer.MAX_VALUE;
        for (int b = boxStart[person]; b < boxStart[person + 1]; b++) {
            if (!boxShared[b] && boxFrom[b] > epochDay) best = Math.min(best, boxFrom[b]);
        }
        return best;
    }
}
