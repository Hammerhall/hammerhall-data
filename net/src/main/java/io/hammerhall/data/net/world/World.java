package io.hammerhall.data.net.world;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Мир провайдера — модель для следующих модулей: площадки, парк, адреса, сервисы и маршруты, люди, правила. Справочники
 * одинаковы во всех профилях; профиль решает только, каких людей писать строками и какие узлы — в парке выпуска.
 *
 * <p><b>Профиль и вес строки.</b> Сводки провайдера (ряды, тревоги, инциденты) считают всех людей входов — они одни во
 * всех профилях. Строками пишутся люди профиля: человек (зритель, покупатель, клиент банка, анонимный посетитель) входит
 * в профиль, если доля хеша его ключа меньше масштаба профиля; чтения — ещё и выборкой по посетителю
 * ({@link #READ_SHARE}). Вес строки ({@code sample_rate}) — сколько запросов она представляет.
 */
public final class World {
    public static final Key<World> KEY = Key.of("net.world");

    /** Доля посетителей, чьи чтения пишутся строками (в full): 2 %, вес 50. */
    public static final double READ_SHARE = 0.02;
    public static final int READ_WEIGHT = 50;

    /** Вид ключа человека: старшие биты. */
    public static final long STORE = 1L << 40, MOVIE = 2L << 40, BANK = 3L << 40, ANON = 4L << 40, BOT = 5L << 40,
            VISIT = 6L << 40;

    public final Clock clock;
    public final Profile profile;
    public final NetInputs.Loaded in;
    public final List<Places.Site> sites;
    public final List<Places.Site> pops = new ArrayList<>();
    public final List<Places.Site> dcs = new ArrayList<>();
    public final List<Places.Site> probeSites = new ArrayList<>();
    public final List<Fleet.Host> hosts;
    public final boolean[] hostIncluded;
    public final Addresses addresses;
    public final List<Staff.Engineer> engineers;
    public final List<Staff.Shift> shifts;
    public final List<Rules.Slo> slos;
    public final List<Rules.Rule> rules;
    public final List<Rules.Cert> certs;
    /** Вес строки человека профиля: 1 / масштаб. */
    public final int personWeight;
    private final RandomStreams.Stream pickPerson, pickVisit;
    private final Map<Long, Places.Site[]> popCache = new HashMap<>();
    private final long[] popEpochs;

    public World(NetInputs.Loaded in, Clock clock, Profile profile, RandomStreams rs) {
        this.in = in;
        this.clock = clock;
        this.profile = profile;
        this.sites = Places.build(in, rs);
        for (Places.Site s : sites) {
            if (s.pop()) pops.add(s);
            else if (s.dc()) dcs.add(s);
            else probeSites.add(s);
        }
        this.hosts = Fleet.build(sites, clock, rs);
        this.hostIncluded = Fleet.select(hosts, profile, clock, rs);
        this.addresses = Addresses.build(in, clock, rs, sites);
        this.engineers = Staff.engineers(clock, rs);
        this.shifts = Staff.shifts(engineers, clock);
        this.slos = Rules.slos();
        this.rules = Rules.rules(slos, clock, rs);
        this.certs = Rules.certs(clock, rs);
        this.personWeight = (int) Math.round(1.0 / profile.scale());
        this.pickPerson = rs.stream("people.profile");
        this.pickVisit = rs.stream("people.reads");
        List<Long> e = new ArrayList<>();
        for (Places.Site s : pops) if (Clock.utc(s.opened()) > clock.from) e.add(Clock.utc(s.opened()));
        e.sort(null);
        popEpochs = new long[e.size()];
        for (int i = 0; i < e.size(); i++) popEpochs[i] = e.get(i);
    }

    // ---------------------------------------------------------------- профиль

    /** Человек входит в профиль (строки пишутся). */
    public boolean person(long key) {
        return pickPerson.unit(key) < profile.scale();
    }

    /** Чтения посещения пишутся строками (выборка по посетителю; человек — в профиле). */
    public boolean readsSampled(long person, long visit) {
        return person(person) && pickVisit.unit(visit) < READ_SHARE;
    }

    public int readWeight() {
        return personWeight * READ_WEIGHT;
    }

    // ---------------------------------------------------------------- точки CDN

    /** Ближайшая открытая точка CDN к городу World в момент {@code t}. */
    public Places.Site pop(long city, long t) {
        int epoch = 0;
        while (epoch < popEpochs.length && t >= popEpochs[epoch]) epoch++;
        Places.Site[] cached = popCache.computeIfAbsent(city, c -> new Places.Site[popEpochs.length + 1]);
        Places.Site p = cached[epoch];
        if (p == null) {
            NetInputs.City c = in.cities.get(city);
            double lat = c == null ? 55.75 : c.lat(), lon = c == null ? 37.62 : c.lon();
            LocalDate d = Clock.mskDate(epoch == 0 ? clock.from : popEpochs[epoch - 1]);
            p = Places.nearestPop(pops, lat, lon, d);
            cached[epoch] = p;
        }
        return p;
    }

    private final Map<Long, Places.Site[]> popRuCache = new HashMap<>();

    /** Ближайшая открытая точка CDN в России (файлы «Кременъ» — только из России). */
    public Places.Site popRu(long city, long t) {
        int epoch = 0;
        while (epoch < popEpochs.length && t >= popEpochs[epoch]) epoch++;
        Places.Site[] cached = popRuCache.computeIfAbsent(city, c -> new Places.Site[popEpochs.length + 1]);
        Places.Site p = cached[epoch];
        if (p == null) {
            NetInputs.City c = in.cities.get(city);
            double lat = c == null ? 55.75 : c.lat(), lon = c == null ? 37.62 : c.lon();
            LocalDate d = Clock.mskDate(epoch == 0 ? clock.from : popEpochs[epoch - 1]);
            List<Places.Site> ru = new ArrayList<>();
            for (Places.Site s : pops) if (s.country().equals("RUS")) ru.add(s);
            p = Places.nearestPop(ru, lat, lon, d);
            cached[epoch] = p;
        }
        return p;
    }

    /** Вход ЦОДа для города: Северо-Запад — LED1, прочие — SVO1 и SVO2 по ключу человека. */
    public Places.Site dcFor(long city, long person) {
        NetInputs.City c = in.cities.get(city);
        if (c != null && c.lat() > 57.5 && c.lon() < 45 && c.country().equals("RUS")) return dcs.get(2);
        return (pickPerson.hash(person ^ 0x5bd1e995L) & 1) == 0 ? dcs.get(0) : dcs.get(1);
    }

    public Places.Site site(int id) {
        return sites.get(id - 1);
    }

    public Fleet.Host host(int id) {
        return hosts.get(id - 1);
    }

    public Places.Site site(String code) {
        for (Places.Site s : sites) if (s.code().equals(code)) return s;
        throw new IllegalArgumentException("нет площадки " + code);
    }

    /** Город World покупателя «Кременъ» (через город магазина и аэропорт); 0 — нет. */
    public long customerCity(int customer) {
        if (customer <= 0 || customer >= in.customerCity.length) return 0;
        int sc = in.customerCity[customer];
        return sc > 0 && sc < in.storeCityWorld.length ? in.storeCityWorld[sc] : 0;
    }

    public long storeCity(int storeCity) {
        return storeCity > 0 && storeCity < in.storeCityWorld.length ? in.storeCityWorld[storeCity] : 0;
    }

    /** Дежурный команды в момент: роль primary или secondary; −1 — нет смены. */
    public int onCall(int team, String role, long t) {
        long first = shifts.isEmpty() ? 0 : Staff.firstHandover(clock);
        int week = (int) Math.floorDiv(t - first, 7 * 86_400L);
        int perWeek = Catalog.TEAMS.size() * 2;
        int base = week * perWeek;
        for (int i = Math.max(0, base); i < Math.min(shifts.size(), base + perWeek); i++) {
            Staff.Shift s = shifts.get(i);
            if (s.team() == team && s.role().equals(role) && t >= s.starts() && t < s.ends()) return s.engineer();
        }
        for (Staff.Shift s : shifts) if (s.team() == team && s.role().equals(role) && t >= s.starts() && t < s.ends()) return s.engineer();
        return -1;
    }
}
