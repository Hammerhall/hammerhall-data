package io.hammerhall.data.net.world;

import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Адреса клиентов: 32 выдуманных оператора (номера AS документации), их блоки в 198.18.0.0/15 и 2001:db8::/32, нарезанные
 * по городам, — это и есть геобаза {@code subnets}, с историей переездов префиксов. Адрес человека — функция ключа
 * человека, города, вида устройства и времени: оператор у человека постоянный, IPv4 меняется понедельно (мобильные — за
 * сессию, за общим NAT), доля IPv6 растёт по окну.
 *
 * <p>Заложено (п. 8): два префикса переехали (в другой город и в другую страну), а запись геобазы не обновлена.
 */
public final class Addresses {
    public record Isp(int id, int asn, String name, String country, String kind) {
    }

    public record Subnet(int id, String cidr, int family, Long start, Long end, Integer parent, int isp, Long city,
                         String country, long validFrom, Long validTo) {
    }

    /** Префикс пула: IPv4 — начало и размер; действует [from, to). */
    record Prefix(long start, long size, long from, long to, int subnetId) {
    }

    /** Пул оператора в городе: префиксы IPv4 по времени, IPv6 — /48. */
    static final class Pool {
        final Isp isp;
        final long city;
        final int ispIndex, cityIndex;
        final List<Prefix> v4 = new ArrayList<>();
        /** Абонентов (оценка) и размер IPv4-префикса. */
        double subs;
        long size;
        int v6Subnet;

        Pool(Isp isp, long city, int ispIndex, int cityIndex) {
            this.isp = isp;
            this.city = city;
            this.ispIndex = ispIndex;
            this.cityIndex = cityIndex;
        }

        double size(double k) {
            return subs * k;
        }

        long v6hi() {
            return (Ip.DOC6 << 32) | ((long) ispIndex << 24) | ((long) cityIndex << 16);
        }
    }

    /** Адрес: IPv4 — {@code lo}; IPv6 — {@code hi}, {@code lo}. */
    public record Addr(boolean v6, long hi, long lo) {
        public String text() {
            return v6 ? Ip.v6(hi, lo) : Ip.v4(lo);
        }

        public void append(StringBuilder sb) {
            if (v6) Ip.v6(sb, hi, lo);
            else Ip.v4(sb, lo);
        }
    }

    public final List<Isp> isps = new ArrayList<>();
    public final List<Subnet> subnets = new ArrayList<>();
    /** Пулы по городу пула. */
    private final Map<Long, List<Pool>> poolsByCity = new HashMap<>();
    /** Город World → город пула (тот же или ближайший с пулом в той же стране). */
    private final Map<Long, Long> poolCity = new HashMap<>();
    /** Страна → главный город пула (для входов из-за рубежа). */
    private final Map<String, Long> countryCity = new HashMap<>();
    private final NetInputs.Loaded in;
    private final Clock clock;
    private final RandomStreams.Stream pickIsp, pickHost, pick6;
    /** Хостинг для фона и следов атак: Россия и зарубежье. */
    public Isp hostingRu, crawlerRu, hostingAbroad;
    Pool hostingRuPool, crawlerRuPool, hostingAbroadPool;
    /** Заложенные устаревшие записи: id префикса → «куда переехал» (город World). */
    public final Map<Integer, Long> staleMoves = new LinkedHashMap<>();
    /** Переезд префикса: момент (для проверок). */
    public final Map<Integer, Long> staleSince = new LinkedHashMap<>();

    /** Российские операторы: четыре мобильных, три национальных проводных, три региональных (запад, Волга и Урал, Сибирь
     * и Дальний Восток), деловой, два хостинга. */
    static final String[] RU_NAMES = {"Волнорез Мобайл", "Сурьма Мобайл", "Слюда Мобайл", "Огниво Связь", "Северный Луч",
            "Бересталинк", "Ледоход Онлайн", "Брусника Нет", "Полынь Телеком", "Кедровая Сеть", "Пересвет Бизнес",
            "Тальник Хост", "Жернов Дата"};
    static final String[] RU_KINDS = {"mobile", "mobile", "mobile", "mobile", "broadband", "broadband", "broadband",
            "broadband", "broadband", "broadband", "business", "hosting", "hosting"};
    static final String[] FOREIGN_NAMES = {"Valtora Mobile", "Brenmark Net", "Ostelin Telecom", "Karuvo Link",
            "Meridal Online", "Tessaro Mobile", "Ulvenet", "Quorvan Telecom", "Seldara Net", "Imbrel Mobile", "Zentora Link",
            "Faleen Online", "Grovik Telecom", "Nessaro Mobile", "Pellar Net", "Yaskar Mobile", "Dravon Hosting",
            "Corvane Telecom"};

    private Addresses(NetInputs.Loaded in, Clock clock, RandomStreams rs) {
        this.in = in;
        this.clock = clock;
        this.pickIsp = rs.stream("world.addr.isp");
        this.pickHost = rs.stream("world.addr.host");
        this.pick6 = rs.stream("world.addr.v6");
    }

    // ---------------------------------------------------------------- построение

    public static Addresses build(NetInputs.Loaded in, Clock clock, RandomStreams rs, List<Places.Site> sites) {
        Addresses a = new Addresses(in, clock, rs);
        a.make(rs, sites);
        return a;
    }

    private void make(RandomStreams rs, List<Places.Site> sites) {
        // люди по городам World
        Map<Long, Double> people = new HashMap<>();
        for (int c = 1; c < in.customerCity.length; c++) {
            int sc = in.customerCity[c];
            if (sc > 0 && sc < in.storeCityWorld.length && in.storeCityWorld[sc] != 0) people.merge(in.storeCityWorld[sc], 1.0, Double::sum);
        }
        for (long c : in.userCity) if (c != 0) people.merge(c, 1.0, Double::sum);
        for (long c : in.clientCity) if (c != 0) people.merge(c, 1.0, Double::sum);
        Map<String, Double> byCountry = new HashMap<>();
        for (Map.Entry<Long, Double> e : people.entrySet()) {
            NetInputs.City c = in.cities.get(e.getKey());
            if (c != null) byCountry.merge(c.country(), e.getValue(), Double::sum);
        }
        // страны входов «Драупнира» из-за рубежа — у каждой должен быть пул
        int[] loginsByCountry = new int[in.countries.size()];
        for (int i = 0; i < in.logins; i++) loginsByCountry[in.loginCountry[i]]++;
        for (int i = 0; i < in.countries.size(); i++) byCountry.merge(in.countries.get(i), loginsByCountry[i] * 0.02, Double::sum);
        byCountry.remove("RUS");
        List<String> foreign = new ArrayList<>(byCountry.keySet());
        foreign.sort(Comparator.comparingDouble((String c) -> -byCountry.get(c)).thenComparing(c -> c));

        // операторы: провайдер, 13 российских, 18 зарубежных
        int[] asns = new int[32];
        for (int i = 0; i < 16; i++) {
            asns[i] = 64496 + i;
            asns[16 + i] = 65536 + i;
        }
        isps.add(new Isp(1, asns[0], "Хвергельмир", "RUS", "provider"));
        for (int i = 0; i < RU_NAMES.length; i++) isps.add(new Isp(isps.size() + 1, asns[isps.size()], RU_NAMES[i], "RUS", RU_KINDS[i]));
        hostingRu = isps.get(12);
        crawlerRu = isps.get(13);
        // зарубежные: по оператору на страну, сколько хватит; прочие страны — у общих операторов (по три)
        int ownSlots = FOREIGN_NAMES.length - 1 - 3;
        Map<String, Isp> countryIsp = new HashMap<>();
        Map<String, List<Isp>> extraIsps = new HashMap<>();
        for (int i = 0; i < foreign.size(); i++) {
            String cc = foreign.get(i);
            if (i < ownSlots) {
                Isp x = new Isp(isps.size() + 1, asns[isps.size()], FOREIGN_NAMES[i], cc, i % 2 == 0 ? "mobile" : "broadband");
                isps.add(x);
                countryIsp.put(cc, x);
            }
        }
        List<Isp> shared = new ArrayList<>();
        for (int j = 0; j < 3; j++) {
            String home = foreign.size() > ownSlots + j ? foreign.get(ownSlots + j) : foreign.get(j);
            Isp x = new Isp(isps.size() + 1, asns[isps.size()], FOREIGN_NAMES[ownSlots + j], home, "mobile");
            isps.add(x);
            shared.add(x);
        }
        for (int i = ownSlots; i < foreign.size(); i++) countryIsp.put(foreign.get(i), shared.get((i - ownSlots) % 3));
        // у первых стран — ещё и общий оператор (роуминг и международные сети)
        for (int i = 0; i < Math.min(ownSlots, foreign.size()); i++) extraIsps.computeIfAbsent(foreign.get(i), k -> new ArrayList<>()).add(shared.get(i % 3));
        hostingAbroad = new Isp(isps.size() + 1, asns[isps.size()], FOREIGN_NAMES[FOREIGN_NAMES.length - 1],
                foreign.isEmpty() ? "DEU" : foreign.get(Math.min(2, foreign.size() - 1)), "hosting");
        isps.add(hostingAbroad);
        if (isps.size() != 32) throw new IllegalStateException("операторов " + isps.size() + ", а номеров AS документации 32");

        // города пулов: Россия — до 150 по числу людей, зарубежье — по 1–2
        Map<String, List<Long>> citiesByCountry = new HashMap<>();
        for (Map.Entry<Long, Double> e : people.entrySet()) {
            NetInputs.City c = in.cities.get(e.getKey());
            if (c != null) citiesByCountry.computeIfAbsent(c.country(), k -> new ArrayList<>()).add(e.getKey());
        }
        for (List<Long> l : citiesByCountry.values()) {
            l.sort(Comparator.comparingDouble((Long c) -> -people.get(c)).thenComparingLong(c -> c));
        }
        // страны входов без людей в World — столица по населению
        for (String cc : foreign) {
            if (citiesByCountry.containsKey(cc)) continue;
            long best = 0;
            int pop = -1;
            for (NetInputs.City c : in.cities.values()) {
                if (c.country().equals(cc) && (c.population() > pop || (c.population() == pop && c.id() < best))) {
                    pop = c.population();
                    best = c.id();
                }
            }
            if (best != 0) {
                citiesByCountry.put(cc, new ArrayList<>(List.of(best)));
                people.put(best, 1.0);
            }
        }
        List<Long> ruPools = citiesByCountry.getOrDefault("RUS", List.of());
        ruPools = new ArrayList<>(ruPools.subList(0, Math.min(150, ruPools.size())));
        for (Places.Site s : sites) if (s.country().equals("RUS") && !ruPools.contains(s.cityId())) ruPools.add(s.cityId());
        Map<String, List<Long>> foreignPools = new HashMap<>();
        for (String cc : foreign) {
            List<Long> l = citiesByCountry.get(cc);
            if (l == null) continue;
            foreignPools.put(cc, new ArrayList<>(l.subList(0, Math.min(people.get(l.getFirst()) > 2000 ? 2 : 1, l.size()))));
            countryCity.put(cc, l.getFirst());
        }
        countryCity.put("RUS", in.airportCity.get("SVO"));

        // пулы: оператор × город; доли абонентов по виду оператора
        Map<Isp, List<Pool>> byIsp = new LinkedHashMap<>();
        Map<Isp, Integer> cityIdx = new HashMap<>();
        List<Isp> ruMobile = new ArrayList<>(), ruBroad = new ArrayList<>();
        for (Isp x : isps) {
            if (!x.country().equals("RUS")) continue;
            if (x.kind().equals("mobile")) ruMobile.add(x);
            if (x.kind().equals("broadband")) ruBroad.add(x);
        }
        Isp business = isps.get(11);
        int rank = 0;
        for (long c : ruPools) {
            rank++;
            NetInputs.City city = in.cities.get(c);
            double ppl = people.getOrDefault(c, 1.0);
            for (Isp x : ruMobile) addPool(byIsp, cityIdx, x, c, ppl * 0.16);
            // национальные проводные — в крупных городах все, в прочих — два; региональные — по долготе
            for (int i = 0; i < ruBroad.size(); i++) {
                Isp x = ruBroad.get(i);
                boolean national = i < 3;
                boolean here;
                if (national) here = rank <= 60 || i < 2;
                else {
                    int band = city.lon() < 45 ? 0 : city.lon() < 70 ? 1 : 2;
                    here = (i - 3) % 3 == band;
                }
                if (here) addPool(byIsp, cityIdx, x, c, ppl * (national ? 0.14 : 0.20));
            }
            if (rank <= 15) addPool(byIsp, cityIdx, business, c, ppl * 0.03);
        }
        long moscow = in.airportCity.get("SVO");
        hostingRuPool = addPool(byIsp, cityIdx, hostingRu, moscow, 400);
        crawlerRuPool = addPool(byIsp, cityIdx, crawlerRu, moscow, 200);
        for (String cc : foreign) {
            List<Long> l = foreignPools.get(cc);
            if (l == null) continue;
            for (long c : l) {
                double ppl = people.getOrDefault(c, 1.0);
                addPool(byIsp, cityIdx, countryIsp.get(cc), c, ppl * 0.5 + 40);
                for (Isp x : extraIsps.getOrDefault(cc, List.of())) addPool(byIsp, cityIdx, x, c, ppl * 0.15 + 20);
            }
        }
        long hostCity = countryCity.getOrDefault(hostingAbroad.country(), moscow);
        hostingAbroadPool = addPool(byIsp, cityIdx, hostingAbroad, hostCity, 400);

        // размеры: абонентов на адрес — как за общим NAT; подбор масштаба, чтобы всё влезло в 198.18.0.0/15
        double k = 1.0 / 24;
        long budget = 1L << 17;
        Map<Isp, Long> blockSize = new HashMap<>();
        for (int iter = 0; iter < 30; iter++) {
            long total = 0;
            blockSize.clear();
            for (Map.Entry<Isp, List<Pool>> e : byIsp.entrySet()) {
                long sum = 0;
                for (Pool p : e.getValue()) {
                    p.size = pow2(Math.max(16, Math.min(4096, (long) Math.ceil(p.size(k)))));
                    sum += p.size;
                }
                long b = pow2((long) Math.ceil(sum * 1.3));
                blockSize.put(e.getKey(), b);
                total += b;
            }
            if (total <= budget * 0.97) break;
            k *= 0.8;
        }
        // раскладка: блоки операторов по убыванию размера — выравнивание держится само
        List<Isp> order = new ArrayList<>(byIsp.keySet());
        order.sort(Comparator.comparingLong((Isp x) -> -blockSize.get(x)).thenComparingInt(Isp::id));
        long cursor = Ip.BENCH;
        long before = Clock.utc(LocalDate.of(2024, 1, 1));
        RandomStreams.Stream hist = rs.stream("world.addr.history");
        // провайдер: сети документации и префиксы площадок
        int provider = subnets.size() + 1;
        Isp prov = isps.getFirst();
        String[] docs = {"192.0.2.0/24", "198.51.100.0/24", "203.0.113.0/24"};
        long[] docStart = {Ip.parse4("192.0.2.0"), Ip.parse4("198.51.100.0"), Ip.parse4("203.0.113.0")};
        for (int i = 0; i < 3; i++) {
            subnets.add(new Subnet(subnets.size() + 1, docs[i], 4, docStart[i], docStart[i] + 255, null, prov.id(), null,
                    "RUS", before, null));
        }
        for (Places.Site s : sites) {
            String[] p = s.publicPrefix().split("/");
            long st = Ip.parse4(p[0]);
            int len = Integer.parseInt(p[1]);
            int parent = st >= docStart[2] ? provider + 2 : st >= docStart[1] ? provider + 1 : provider;
            subnets.add(new Subnet(subnets.size() + 1, s.publicPrefix(), 4, st, st + (1L << (32 - len)) - 1, parent,
                    prov.id(), s.cityId(), s.country(), Math.max(before, Clock.utc(s.opened())), null));
        }
        for (Isp x : order) {
            long bs = blockSize.get(x);
            int blockId = subnets.size() + 1;
            subnets.add(new Subnet(blockId, Ip.cidr4(cursor, Ip.len4(bs)), 4, cursor, cursor + bs - 1, null, x.id(), null,
                    x.country(), before, null));
            int ispIdx = x.id();
            long v6block = (Ip.DOC6 << 32) | ((long) ispIdx << 24);
            int block6 = subnets.size() + 1;
            subnets.add(new Subnet(block6, Ip.cidr6(v6block, 40), 6, null, null, null, x.id(), null, x.country(), before, null));
            List<Pool> pools = new ArrayList<>(byIsp.get(x));
            pools.sort(Comparator.comparingLong((Pool p) -> -p.size).thenComparingLong(p -> p.city));
            long inner = cursor;
            for (Pool p : pools) {
                NetInputs.City c = in.cities.get(p.city);
                int id = subnets.size() + 1;
                subnets.add(new Subnet(id, Ip.cidr4(inner, Ip.len4(p.size)), 4, inner, inner + p.size - 1, blockId, x.id(),
                        p.city, c.country(), before, null));
                p.v4.add(new Prefix(inner, p.size, Long.MIN_VALUE, Long.MAX_VALUE, id));
                inner += p.size;
                p.v6Subnet = subnets.size() + 1;
                subnets.add(new Subnet(p.v6Subnet, Ip.cidr6(p.v6hi(), 48), 6, null, null, block6, x.id(), p.city,
                        c.country(), before, null));
            }
            // история: часть пулов переехала в другой город того же оператора; освободившийся город получил новый префикс
            long spare = inner;
            long blockEnd = cursor + bs;
            List<Pool> movable = new ArrayList<>();
            for (Pool p : pools) if (p.size <= 256 && !x.kind().equals("hosting")) movable.add(p);
            int moves = x.kind().equals("provider") ? 0 : Math.max(1, movable.size() / 16);
            for (int i = 0; i < moves && movable.size() >= 2; i++) {
                Rng r = hist.at(x.id(), i);
                Pool a = movable.get(r.nextInt(movable.size()));
                Pool b = nearest(movable, a);
                // новый префикс — выровнен по своему размеру
                long aligned = ((spare - Ip.BENCH + a.size - 1) / a.size) * a.size + Ip.BENCH;
                if (b == null || a.v4.size() != 1 || aligned + a.size > blockEnd) continue;
                spare = aligned;
                Prefix old = a.v4.getFirst();
                long at = clock.from + 86_400L * (30 + r.nextInt(Math.max(1, clock.days - 60)));
                // переехавший префикс теперь у города b; у города a — новый
                boolean stale = staleMoves.isEmpty() && x.country().equals("RUS") && x.kind().equals("broadband");
                a.v4.set(0, new Prefix(old.start, old.size, old.from, at, old.subnetId));
                int newId = subnets.size() + 1;
                subnets.add(new Subnet(newId, Ip.cidr4(spare, Ip.len4(a.size)), 4, spare, spare + a.size - 1, blockId,
                        x.id(), a.city, in.cities.get(a.city).country(), at, null));
                a.v4.add(new Prefix(spare, a.size, at, Long.MAX_VALUE, newId));
                spare += a.size;
                Subnet s = subnets.get(old.subnetId - 1);
                if (stale) {
                    // заложено: запись геобазы не обновлена — префикс «всё ещё» в городе a
                    staleMoves.put(old.subnetId, b.city);
                    staleSince.put(old.subnetId, at);
                } else {
                    subnets.set(old.subnetId - 1, new Subnet(s.id(), s.cidr(), 4, s.start(), s.end(), s.parent(), s.isp(),
                            s.city(), s.country(), s.validFrom(), at));
                    subnets.add(new Subnet(subnets.size() + 1, s.cidr(), 4, s.start(), s.end(), blockId, x.id(), b.city,
                            in.cities.get(b.city).country(), at, null));
                }
                b.v4.add(new Prefix(old.start, old.size, at, Long.MAX_VALUE, stale ? old.subnetId : subnets.size()));
                movable.remove(a);
                movable.remove(b);
            }
            for (Pool p : byIsp.get(x)) poolsByCity.computeIfAbsent(p.city, z -> new ArrayList<>()).add(p);
            cursor += bs;
        }
        // заложено: префикс общего оператора переехал в другую страну, запись не обновлена
        plantCountryMove(shared, before);
        for (List<Pool> l : poolsByCity.values()) l.sort(Comparator.comparingInt((Pool p) -> p.isp.id()));
        if (cursor > Ip.BENCH + budget) throw new IllegalStateException("адреса не влезли в 198.18.0.0/15");
    }

    /** Общий оператор: префикс из пула одной страны отдан городу другой страны, геобаза не обновлена. */
    private void plantCountryMove(List<Isp> shared, long before) {
        for (Isp x : shared) {
            List<Pool> mine = new ArrayList<>();
            for (List<Pool> l : poolsByCity.values()) for (Pool p : l) if (p.isp == x) mine.add(p);
            mine.sort(Comparator.comparingLong((Pool p) -> p.city));
            for (Pool a : mine) {
                for (Pool b : mine) {
                    String ca = in.cities.get(a.city).country(), cb = in.cities.get(b.city).country();
                    if (ca.equals(cb) || a.v4.size() != 1 || b.v4.size() != 1) continue;
                    Prefix old = a.v4.getFirst();
                    long at = Clock.utc(LocalDate.of(2026, 9, 14));
                    // половина префикса a уходит городу b: сама запись a остаётся целой
                    long half = old.size / 2;
                    if (half < 8) continue;
                    a.v4.set(0, new Prefix(old.start, old.size, old.from, at, old.subnetId));
                    a.v4.add(new Prefix(old.start, half, at, Long.MAX_VALUE, old.subnetId));
                    b.v4.add(new Prefix(old.start + half, half, at, Long.MAX_VALUE, old.subnetId));
                    staleMoves.put(old.subnetId, b.city);
                    staleSince.put(old.subnetId, at);
                    return;
                }
            }
        }
    }

    private static Pool nearestPool(List<Pool> pools, Pool a, Map<Long, NetInputs.City> cities) {
        NetInputs.City ca = cities.get(a.city);
        Pool best = null;
        double bd = Double.MAX_VALUE;
        for (Pool p : pools) {
            if (p == a) continue;
            NetInputs.City c = cities.get(p.city);
            if (!c.country().equals(ca.country())) continue;
            double d = GeoMath.haversineKm(ca.lat(), ca.lon(), c.lat(), c.lon());
            if (d < bd) {
                bd = d;
                best = p;
            }
        }
        return best;
    }

    private Pool nearest(List<Pool> pools, Pool a) {
        return nearestPool(pools, a, in.cities);
    }

    private Pool addPool(Map<Isp, List<Pool>> byIsp, Map<Isp, Integer> cityIdx, Isp x, long city, double subs) {
        int ci = cityIdx.merge(x, 1, Integer::sum);
        if (ci > 255) throw new IllegalStateException("у оператора " + x.name() + " больше 255 городов");
        Pool p = new Pool(x, city, x.id(), ci);
        p.subs = Math.max(1, subs);
        byIsp.computeIfAbsent(x, k -> new ArrayList<>()).add(p);
        return p;
    }

    static long pow2(long v) {
        long p = 1;
        while (p < v) p <<= 1;
        return p;
    }

    // ---------------------------------------------------------------- адрес человека

    /** Город пула для города World: сам, если у него есть пул, иначе ближайший с пулом в той же стране. */
    public long poolCity(long city) {
        Long p = poolCity.get(city);
        if (p != null) return p;
        long out;
        if (poolsByCity.containsKey(city)) out = city;
        else {
            NetInputs.City c = in.cities.get(city);
            if (c == null) out = countryCity.get("RUS");
            else {
                long best = countryCity.getOrDefault(c.country(), countryCity.get("RUS"));
                double bd = Double.MAX_VALUE;
                for (long pc : poolsByCity.keySet()) {
                    NetInputs.City x = in.cities.get(pc);
                    if (!x.country().equals(c.country())) continue;
                    double d = GeoMath.haversineKm(c.lat(), c.lon(), x.lat(), x.lon());
                    if (d < bd || (d == bd && pc < best)) {
                        bd = d;
                        best = pc;
                    }
                }
                out = best;
            }
        }
        poolCity.put(city, out);
        return out;
    }

    /** Главный город пула страны (вход «Драупнира» из-за рубежа). */
    public long countryPoolCity(String country) {
        Long c = countryCity.get(country);
        if (c == null) throw new IllegalStateException("нет пула страны " + country);
        return c;
    }

    /** Доля IPv6 у оператора в момент: растёт по окну. */
    double v6Share(Isp x, long t) {
        double f = Math.max(0, Math.min(1, (t - clock.from) / (double) Math.max(1, clock.now - clock.from)));
        return switch (x.kind()) {
            case "mobile" -> 0.22 + 0.22 * f;
            case "broadband" -> 0.08 + 0.20 * f;
            case "business" -> 0.04 + 0.06 * f;
            default -> 0.0;
        };
    }

    /**
     * Адрес человека: оператор — по ключу человека (мобильное устройство — чаще мобильный оператор), IPv4 — по неделе
     * (мобильные — по {@code slot}, это сессия), IPv6 — /56 абонента и интерфейс по неделе.
     *
     * @param person ключ человека (вид × номер)
     * @param city   город World (у человека) или город пула страны
     * @param slot   ключ сессии для мобильных (у проводных — не важен)
     */
    public Addr address(long person, long city, boolean mobile, long slot, long t) {
        long pc = poolCity(city);
        List<Pool> pools = poolsByCity.get(pc);
        Pool p = choose(pools, person, mobile);
        return inPool(p, person, slot, t);
    }

    private Pool choose(List<Pool> pools, long person, boolean mobile) {
        double total = 0;
        for (Pool p : pools) total += weight(p, mobile);
        double u = pickIsp.unit(person) * total;
        for (Pool p : pools) {
            u -= weight(p, mobile);
            if (u < 0) return p;
        }
        return pools.getLast();
    }

    private static double weight(Pool p, boolean mobile) {
        return switch (p.isp.kind()) {
            case "mobile" -> mobile ? 3.0 : 0.6;
            case "broadband" -> mobile ? 0.5 : 2.0;
            case "business" -> 0.3;
            default -> 0.0;
        } * Math.max(1, p.subs);
    }

    Addr inPool(Pool p, long person, long slot, long t) {
        long week = Math.floorDiv(t - clock.from, 7 * 86_400L);
        if (pick6.at(person, week).nextDouble() < v6Share(p.isp, t)) {
            long sub = pickHost.at(person).nextLong() & 0xffffL;
            long lo = pickHost.at(person, week, 6).nextLong();
            return new Addr(true, p.v6hi() | sub, lo == 0 ? 1 : lo);
        }
        Prefix x = null;
        int active = 0;
        for (Prefix q : p.v4) if (t >= q.from && t < q.to) active++;
        int k = active <= 1 ? 0 : (int) (pickHost.at(person, 4).nextLong() >>> 1) % active;
        for (Prefix q : p.v4) {
            if (t >= q.from && t < q.to) {
                if (k-- == 0) {
                    x = q;
                    break;
                }
            }
        }
        if (x == null) x = p.v4.getLast();
        boolean dyn = p.isp.kind().equals("mobile");
        long h = dyn ? pickHost.at(person, slot, 1).nextLong() : pickHost.at(person, week, 2).nextLong();
        long host = 1 + Math.floorMod(h, x.size - 2);
        return new Addr(false, 0, x.start + host);
    }

    /** Адрес из хостинга: 0 — российский (следы атак), 1 — российский поисковый робот, 2 — зарубежный. */
    public Addr hosting(int which, long key) {
        Pool p = which == 0 ? hostingRuPool : which == 1 ? crawlerRuPool : hostingAbroadPool;
        Prefix x = p.v4.getFirst();
        long host = 1 + Math.floorMod(pickHost.at(key, 3).nextLong(), x.size - 2);
        return new Addr(false, 0, x.start + host);
    }


}
