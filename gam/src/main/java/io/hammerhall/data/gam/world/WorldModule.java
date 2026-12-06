package io.hammerhall.data.gam.world;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.GameInputs;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Модуль {@code world}: справочник мира игры и каталог магазина — одинаковые во всех профилях. Регионы и сервера,
 * задержки от городов «Мира» до дата-центров (формула), герои и правки баланса (сила героя по времени), карты, сезоны,
 * патчи и окна работ, события, инциденты, предметы, предложения, цены и витрина.
 */
public final class WorldModule implements Module {
    public static final String NAME = "world";

    /** Открытие регионов: код → индекс сетки патчей (null — при выходе игры; khv — до окна, 05.03.2025). */
    static final java.util.Map<String, Integer> OPEN_GRID = java.util.Map.of("dxb", 9, "sao", 19);
    static final LocalDate KHV_OPEN = LocalDate.of(2025, 3, 5);
    /** Сервера региона: при открытии и добавленные в окне. */
    static final int[][] SERVERS = {{60, 10}, {10, 2}, {6, 2}, {26, 4}, {10, 2}, {15, 3}, {6, 2}, {8, 2}, {8, 2}, {18, 4}};
    /** Выход героев 31–40 до окна (сетка), 41–48 — в окне. */
    static final int[] HERO_GRID_PRE = {-20, -17, -15, -13, -11, -9, -7, -5, -3, -1};
    static final int[] HERO_GRID_NEW = {3, 10, 16, 23, 29, 36, 43, 49};
    /** Сезоны: 1 — выход игры; 2–13 — сетка патчей; конец 13-го — сетка 60. */
    static final int[] SEASON_GRID = {-18, -12, -6, 0, 8, 14, 20, 26, 34, 40, 46, 52, 60};
    static final int LAST_GRID = 54;
    /** Срочные патчи — на следующий день после планового (сетка). */
    static final int[] HOTFIX_GRID = {3, 9, 16, 21, 29, 36, 43, 49};

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> tables() {
        return List.of("regions", "servers", "region_latency", "heroes", "maps", "seasons", "patches", "balance_changes",
                "events", "incidents", "items", "offers", "offer_prices", "shop_rotations");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        GameInputs.Loaded in = GameInputs.load(ctx.config());
        RandomStreams rs = ctx.streams();
        long now = ctx.period().nowEpoch();
        World w = new World();
        regions(w, in);
        servers(w, rs);
        latency(w, in);
        seasons(w);
        List<Object[]> balance = heroes(w, rs, now);
        maps(w);
        events(w, now);
        incidents(w, rs, now);
        Catalog.build(w, rs, now);
        ctx.put(World.KEY, w);
        write(ctx, w, balance);
        ctx.log("world: регионов 10, серверов " + w.servers.size() + ", городов задержек " + w.latCity.length + ", героев "
                + w.heroes + ", патчей " + w.patches + ", событий " + w.events.size() + ", инцидентов " + w.incidents.size()
                + ", предметов " + w.items.size() + ", предложений " + w.offers.size());
    }

    // ---------------------------------------------------------------- построение

    private static long at(LocalDate d, int hour) {
        return World.epoch(d) + hour * 3600L;
    }

    private static void regions(World w, GameInputs.Loaded in) {
        for (int r = 0; r < World.REGIONS; r++) {
            Names.RegionName n = Names.REGIONS.get(r);
            GameInputs.City c = in.cityById.get(n.cityId());
            if (c == null) throw new IllegalStateException("нет города дата-центра " + n.cityId() + " во входе cities");
            w.regionCode[r] = n.code();
            w.regionCity[r] = n.cityId();
            w.regionLat[r] = c.lat();
            w.regionLon[r] = c.lon();
            w.regionSmall[r] = n.small();
            Integer g = OPEN_GRID.get(n.code());
            w.regionOpen[r] = g != null ? at(World.grid(g), 5) : n.code().equals("khv") ? at(KHV_OPEN, 5) : World.LAUNCH;
        }
    }

    private static void servers(World w, RandomStreams rs) {
        record S(long open, int region, int idx, int slots, long close) {
        }
        List<S> list = new ArrayList<>();
        RandomStreams.Stream st = rs.stream("world.servers");
        for (int r = 0; r < World.REGIONS; r++) {
            int base = SERVERS[r][0], extra = SERVERS[r][1];
            for (int i = 0; i < base + extra; i++) {
                Rng q = st.at(r, i);
                long open = i < base ? w.regionOpen[r] : at(World.grid(2 + q.nextInt(40)), 5);
                if (open < w.regionOpen[r]) open = w.regionOpen[r];
                long close = Long.MAX_VALUE;
                if (i < base && q.chance(0.05)) close = at(World.grid(10 + q.nextInt(40)), 3);
                if (close <= open) close = Long.MAX_VALUE;
                list.add(new S(open, r, i, 12 + 2 * q.nextInt(7), close));
            }
        }
        list.sort((a, b) -> a.open != b.open ? Long.compare(a.open, b.open) : a.region != b.region
                ? Integer.compare(a.region, b.region) : Integer.compare(a.idx, b.idx));
        int[] counter = new int[World.REGIONS];
        List<List<Integer>> by = new ArrayList<>();
        for (int r = 0; r < World.REGIONS; r++) by.add(new ArrayList<>());
        for (S s : list) {
            int id = w.servers.size() + 1;
            String host = "vg-" + w.regionCode[s.region] + "-" + String.format("%02d", ++counter[s.region]);
            w.servers.add(new World.Server(id, s.region, host, s.slots, s.open, s.close));
            by.get(s.region).add(id - 1);
        }
        w.serversByRegion = new int[World.REGIONS][];
        for (int r = 0; r < World.REGIONS; r++) w.serversByRegion[r] = by.get(r).stream().mapToInt(Integer::intValue).toArray();
        // заложено: седьмой сервер Москвы — неделю отстающие часы
        w.driftServer = w.serversByRegion[0][6];
        w.driftFrom = World.epoch(LocalDate.of(2026, 5, 12));
        w.driftTo = w.driftFrom + 7L * World.DAY;
    }

    private static void latency(World w, GameInputs.Loaded in) {
        TreeSet<Long> ids = new TreeSet<>();
        for (GameInputs.City c : in.cities) {
            if (Geo.COUNTRIES.containsKey(c.country()) && c.population() >= Geo.CITY_MIN_POPULATION) ids.add(c.id());
        }
        for (String code : Geo.COUNTRIES.keySet()) {
            GameInputs.Country c = in.countries.get(code);
            if (c != null && c.capital() != 0 && in.cityById.containsKey(c.capital())) ids.add(c.capital());
        }
        for (long c : w.regionCity) ids.add(c);
        for (GameInputs.MovieUser u : in.movieUsers) if (in.cityById.containsKey(u.cityId())) ids.add(u.cityId());
        w.latCity = ids.stream().mapToLong(Long::longValue).toArray();
        w.rtt = new short[w.latCity.length * World.REGIONS];
        for (int i = 0; i < w.latCity.length; i++) {
            GameInputs.City c = in.cityById.get(w.latCity[i]);
            int lastMile = 10 + (int) Math.floorMod(io.hammerhall.data.core.random.Rng.mix64(c.id() * 0x9e3779b97f4a7c15L), 21L);
            for (int r = 0; r < World.REGIONS; r++) {
                double km = GeoMath.haversineKm(c.lat(), c.lon(), w.regionLat[r], w.regionLon[r]);
                w.rtt[i * World.REGIONS + r] = (short) Math.round(km / 100.0 * 1.4 + lastMile);
            }
        }
    }

    private static void seasons(World w) {
        w.seasons = 13;
        w.seasonStart = new long[13];
        w.seasonEnd = new long[13];
        w.seasonK = new double[13];
        w.seasonStart[0] = World.LAUNCH;
        for (int s = 1; s < 13; s++) w.seasonStart[s] = at(World.grid(SEASON_GRID[s - 1]), 5);
        for (int s = 0; s < 13; s++) {
            w.seasonEnd[s] = s < 12 ? w.seasonStart[s + 1] : at(World.grid(SEASON_GRID[12]), 5);
            // большой сброс — раз в год, в январском сезоне
            int month = LocalDate.ofEpochDay(w.seasonStart[s] / World.DAY).getMonthValue();
            w.seasonK[s] = s == 0 ? 1.0 : month == 1 ? 0.5 : 0.75;
        }
    }

    private record Patch(long released, String kind, Long mFrom, Long mTo) {
    }

    /** Герои, патчи и правки баланса; сила героя меняется с правкой (2–6 п. п. доли побед). */
    private static List<Object[]> heroes(World w, RandomStreams rs, long now) {
        // патчи
        List<Patch> ps = new ArrayList<>();
        for (int k = 0; k <= LAST_GRID; k++) {
            LocalDate d = World.grid(k);
            if (d.getDayOfWeek() != DayOfWeek.WEDNESDAY) throw new IllegalStateException("патч не в среду: " + d);
            boolean season = false;
            for (int g : SEASON_GRID) season |= g == k;
            ps.add(new Patch(at(d, 5), season ? "season" : "planned", at(d, 3), at(d, 5)));
        }
        for (int k : HOTFIX_GRID) ps.add(new Patch(at(World.grid(k).plusDays(1), 11), "hotfix", null, null));
        ps.sort((a, b) -> Long.compare(a.released, b.released));
        w.patches = ps.size();
        w.patchVersion = new String[w.patches];
        w.patchKind = new String[w.patches];
        w.patchSeason = new int[w.patches];
        w.patchReleased = new long[w.patches];
        w.patchMaintFrom = new long[w.patches];
        w.patchMaintTo = new long[w.patches];
        List<long[]> maint = new ArrayList<>();
        int seq = 0, fix = 0, lastSeason = 0;
        for (int i = 0; i < w.patches; i++) {
            Patch p = ps.get(i);
            int s = w.seasonAt(p.released);
            if (s != lastSeason) {
                seq = 0;
                lastSeason = s;
            } else if (!p.kind.equals("hotfix")) {
                seq++;
            }
            if (p.kind.equals("hotfix")) fix++;
            else fix = 0;
            w.patchVersion[i] = s + "." + seq + (p.kind.equals("hotfix") ? "." + fix : "");
            w.patchKind[i] = p.kind;
            w.patchSeason[i] = s;
            w.patchReleased[i] = p.released;
            w.patchMaintFrom[i] = p.mFrom == null ? 0 : p.mFrom;
            w.patchMaintTo[i] = p.mTo == null ? 0 : p.mTo;
            if (p.mFrom != null) maint.add(new long[]{p.mFrom, p.mTo});
        }
        w.maintFrom = maint.stream().mapToLong(x -> x[0]).toArray();
        w.maintTo = maint.stream().mapToLong(x -> x[1]).toArray();

        // герои
        w.heroes = Names.HEROES.size();
        w.heroRole = new String[w.heroes];
        w.heroReleased = new long[w.heroes];
        for (int h = 0; h < w.heroes; h++) {
            w.heroRole[h] = Names.HEROES.get(h).role();
            if (h < 30) w.heroReleased[h] = World.LAUNCH;
            else if (h < 40) w.heroReleased[h] = at(World.grid(HERO_GRID_PRE[h - 30]), 5);
            else w.heroReleased[h] = at(World.grid(HERO_GRID_NEW[h - 40]), 5);
        }
        RandomStreams.Stream st = rs.stream("world.balance");
        double[][] param = new double[w.heroes][6];
        String[] names = {"damage", "health", "speed", "cooldown", "healing", "range"};
        List<List<long[]>> at = new ArrayList<>();
        List<List<Double>> val = new ArrayList<>();
        double[] force = new double[w.heroes];
        for (int h = 0; h < w.heroes; h++) {
            Rng r = st.at(1, h);
            String role = w.heroRole[h];
            param[h][0] = role.equals("strike") ? r.uniform(80, 110) : role.equals("shield") ? r.uniform(45, 65) : r.uniform(30, 50);
            param[h][1] = role.equals("shield") ? r.uniform(550, 700) : role.equals("strike") ? r.uniform(300, 380) : r.uniform(250, 320);
            param[h][2] = r.uniform(5.0, 6.5);
            param[h][3] = r.uniform(6, 18);
            param[h][4] = role.equals("support") ? r.uniform(60, 100) : 0;
            param[h][5] = r.uniform(10, 40);
            for (int k = 0; k < 6; k++) param[h][k] = Math.round(param[h][k] * 100) / 100.0;
            force[h] = h >= 40 ? 25 : Math.round(r.gaussianClamped(0, 12, -25, 25));
            at.add(new ArrayList<>(List.of(new long[]{w.heroReleased[h]})));
            val.add(new ArrayList<>(List.of(force[h])));
        }
        List<Object[]> rows = new ArrayList<>();
        int id = 0;
        for (int i = 0; i < w.patches; i++) {
            if (w.patchKind[i].equals("hotfix") || w.patchReleased[i] > now) continue;
            long t = w.patchReleased[i];
            Rng r = st.at(2, i);
            List<Integer> live = new ArrayList<>();
            for (int h = 0; h < w.heroes; h++) if (w.heroReleased[h] < t) live.add(h);
            int n = 10 + r.nextInt(5);
            java.util.Set<Integer> chosen = new java.util.LinkedHashSet<>();
            // новый герой прошлого патча — почти всегда ослабляют
            for (int h : live) if (h >= 40 && force[h] > 15 && r.chance(0.8)) chosen.add(h);
            while (chosen.size() < n) chosen.add(live.get(r.nextInt(live.size())));
            for (int h : chosen) {
                boolean buff = force[h] < -10 || (force[h] <= 10 && r.chance(0.5));
                double delta = r.uniform(14, 42) * (buff ? 1 : -1);
                int k;
                do {
                    k = r.nextInt(6);
                } while (k == 4 && param[h][4] == 0);
                double rel = r.uniform(0.04, 0.12);
                // усиление: урон, здоровье, скорость, лечение, дальность — вверх; перезарядка — вниз
                double factor = (k == 3) == buff ? 1 - rel : 1 + rel;
                double old = param[h][k];
                double nw = Math.round(old * factor * 100) / 100.0;
                if (nw == old) nw = old + (factor > 1 ? 0.01 : -0.01);
                param[h][k] = nw;
                force[h] = Math.round((force[h] + delta) * 10) / 10.0;
                at.get(h).add(new long[]{t});
                val.get(h).add(force[h]);
                rows.add(new Object[]{++id, i + 1, h + 1, names[k], BigDecimal.valueOf(old), BigDecimal.valueOf(nw)});
            }
        }
        w.heroForceAt = new long[w.heroes][];
        w.heroForce = new double[w.heroes][];
        for (int h = 0; h < w.heroes; h++) {
            w.heroForceAt[h] = at.get(h).stream().mapToLong(x -> x[0]).toArray();
            w.heroForce[h] = val.get(h).stream().mapToDouble(Double::doubleValue).toArray();
        }
        return rows;
    }

    private static void maps(World w) {
        w.maps = Names.MAPS.size();
        w.mapKind = new String[w.maps];
        w.mapReleased = new long[w.maps];
        w.mapRetired = new long[w.maps];
        for (int m = 0; m < w.maps; m++) {
            w.mapKind[m] = Names.MAPS.get(m).kind();
            w.mapReleased[m] = m == 10 ? at(World.grid(12), 5) : m == 11 ? at(World.grid(31), 5) : World.LAUNCH;
            w.mapRetired[m] = m == 6 ? at(World.grid(40), 5) : Long.MAX_VALUE;
        }
    }

    private static void events(World w, long now) {
        record E(String kind, String ru, String en, boolean mode, double mult, LocalDate from, LocalDate toExcl) {
        }
        List<E> es = new ArrayList<>();
        for (int y = 2025; y <= 2026; y++) {
            es.add(new E("holiday", "Йоль " + y, "Yule " + y, true, 2.0, LocalDate.of(y, 12, 20), LocalDate.of(y + 1, 1, 11)));
        }
        for (int y = 2026; y <= 2027; y++) {
            es.add(new E("holiday", "Остара " + y, "Ostara " + y, true, 1.0, LocalDate.of(y, 3, 20), LocalDate.of(y, 3, 30)));
            es.add(new E("holiday", "Мидсоммар " + y, "Midsummer " + y, true, 1.0, LocalDate.of(y, 6, 19), LocalDate.of(y, 6, 29)));
        }
        for (int y = 2025; y <= 2027; y++) {
            es.add(new E("holiday", "Зимние ночи " + y, "Winter Nights " + y, true, 1.0, LocalDate.of(y, 10, 16), LocalDate.of(y, 10, 26)));
        }
        for (int y = 2025; y <= 2026; y++) {
            es.add(new E("sale", "11.11 " + y, "11.11 " + y, false, 0.70, LocalDate.of(y, 11, 11), LocalDate.of(y, 11, 12)));
            LocalDate bf = LocalDate.of(y, 11, 30);
            while (bf.getDayOfWeek() != DayOfWeek.FRIDAY) bf = bf.minusDays(1);
            es.add(new E("sale", "Чёрная пятница " + y, "Black Friday " + y, false, 0.60, bf, bf.plusDays(4)));
        }
        // выходные двойного опыта — первые полные выходные месяца
        for (LocalDate m = LocalDate.of(2025, 10, 1); !m.isAfter(LocalDate.of(2027, 10, 1)); m = m.plusMonths(1)) {
            LocalDate sat = m;
            while (sat.getDayOfWeek() != DayOfWeek.SATURDAY) sat = sat.plusDays(1);
            es.add(new E("double_xp", "Двойной опыт: " + sat, "Double XP: " + sat, false, 2.0, sat, sat.plusDays(2)));
        }
        es.sort((a, b) -> a.from.compareTo(b.from) != 0 ? a.from.compareTo(b.from) : a.kind.compareTo(b.kind));
        LocalDate end = World.GRID0.plusDays(759);
        for (E e : es) {
            if (e.from.isAfter(end) || e.toExcl.isBefore(World.GRID0)) continue;
            w.events.add(new World.Event(w.events.size() + 1, e.kind, e.ru, e.en, e.mode, e.mult, World.epoch(e.from),
                    World.epoch(e.toExcl)));
        }
        if (now <= 0) throw new IllegalStateException("now");
    }

    private static void incidents(World w, RandomStreams rs, long now) {
        record I(int region, String kind, long start, long end) {
        }
        RandomStreams.Stream st = rs.stream("world.incidents");
        List<I> list = new ArrayList<>();
        String[] kinds = new String[25];
        for (int i = 0; i < 25; i++) kinds[i] = i < 12 ? "outage" : i < 18 ? "ddos" : "degraded";
        double[] weight = {40, 6, 4, 16, 6, 9, 4, 5, 5, 11};
        long from = World.epoch(World.GRID0) + World.DAY;
        for (int i = 0; i < 25; i++) {
            Rng r = st.at(i);
            for (int attempt = 0; attempt < 1000; attempt++) {
                int region = r.weighted(weight);
                long start = from + (long) (r.nextDouble() * (now - from - 2L * World.DAY));
                start -= start % 60;
                long dur = switch (kinds[i]) {
                    case "outage" -> 20 + r.nextInt(101);
                    case "ddos" -> 30 + r.nextInt(151);
                    default -> 30 + r.nextInt(211);
                } * 60L;
                long end = start + dur;
                if (!w.regionOpen(region, start)) continue;
                boolean bad = false;
                for (int m = 0; m < w.maintFrom.length; m++) {
                    if (start < w.maintTo[m] + 4 * 3600 && end > w.maintFrom[m] - 4 * 3600) bad = true;
                }
                for (I x : list) if (x.region == region && start < x.end + World.DAY && end > x.start - World.DAY) bad = true;
                if (start < w.driftTo + World.DAY && end > w.driftFrom - World.DAY && region == 0) bad = true;
                if (bad) continue;
                list.add(new I(region, kinds[i], start, end));
                break;
            }
        }
        list.sort((a, b) -> Long.compare(a.start, b.start));
        w.incidentsByRegion = new ArrayList<>();
        for (int r = 0; r < World.REGIONS; r++) w.incidentsByRegion.add(new ArrayList<>());
        for (I x : list) {
            World.Incident inc = new World.Incident(w.incidents.size() + 1, x.region, x.kind, x.start, x.end,
                    x.kind.equals("degraded") ? null : 200);
            w.incidents.add(inc);
            w.incidentsByRegion.get(x.region).add(inc);
        }
    }

    // ---------------------------------------------------------------- запись

    private static void write(GenContext ctx, World w, List<Object[]> balance) throws IOException {
        TableSink regions = ctx.sink("regions");
        for (int r = 0; r < World.REGIONS; r++) {
            Names.RegionName n = Names.REGIONS.get(r);
            regions.add(r + 1, n.code(), n.ru(), n.en(), n.cityId(), LocalDate.ofEpochDay(Math.floorDiv(w.regionOpen[r], World.DAY)));
        }
        ctx.close("regions");
        TableSink servers = ctx.sink("servers");
        for (World.Server s : w.servers) {
            servers.add(s.id(), s.region() + 1, s.host(), s.slots(), LocalDate.ofEpochDay(Math.floorDiv(s.open(), World.DAY)),
                    s.close() == Long.MAX_VALUE ? null : LocalDate.ofEpochDay(Math.floorDiv(s.close(), World.DAY)));
        }
        ctx.close("servers");
        TableSink lat = ctx.streamSink("region_latency");
        for (int i = 0; i < w.latCity.length; i++) {
            for (int r = 0; r < World.REGIONS; r++) lat.add(w.latCity[i], r + 1, w.rtt(i, r));
        }
        ctx.close("region_latency");
        TableSink heroes = ctx.sink("heroes");
        for (int h = 0; h < w.heroes; h++) {
            Names.Hero n = Names.HEROES.get(h);
            heroes.add(h + 1, n.ru(), n.en(), n.role(), LocalDate.ofEpochDay(Math.floorDiv(w.heroReleased[h], World.DAY)), null);
        }
        ctx.close("heroes");
        TableSink maps = ctx.sink("maps");
        for (int m = 0; m < w.maps; m++) {
            Names.MapName n = Names.MAPS.get(m);
            maps.add(m + 1, n.ru(), n.en(), n.kind(), LocalDate.ofEpochDay(Math.floorDiv(w.mapReleased[m], World.DAY)),
                    w.mapRetired[m] == Long.MAX_VALUE ? null : LocalDate.ofEpochDay(Math.floorDiv(w.mapRetired[m], World.DAY)));
        }
        ctx.close("maps");
        TableSink seasons = ctx.sink("seasons");
        for (int s = 0; s < w.seasons; s++) {
            seasons.add(s + 1, w.seasonStart[s], w.seasonEnd[s], BigDecimal.valueOf(w.seasonK[s]).setScale(2));
        }
        ctx.close("seasons");
        TableSink patches = ctx.sink("patches");
        for (int i = 0; i < w.patches; i++) {
            boolean m = w.patchMaintFrom[i] != 0;
            patches.add(i + 1, w.patchVersion[i], w.patchKind[i], w.patchSeason[i], w.patchReleased[i],
                    m ? w.patchMaintFrom[i] : null, m ? w.patchMaintTo[i] : null);
        }
        ctx.close("patches");
        TableSink bal = ctx.sink("balance_changes");
        for (Object[] row : balance) bal.add(row);
        ctx.close("balance_changes");
        TableSink events = ctx.sink("events");
        for (World.Event e : w.events) {
            events.add(e.id(), e.kind(), e.nameRu(), e.nameEn(), e.mode() ? "event" : null, BigDecimal.valueOf(e.mult()), e.start(), e.end());
        }
        ctx.close("events");
        TableSink inc = ctx.sink("incidents");
        for (World.Incident x : w.incidents) inc.add(x.id(), x.region() + 1, x.kind(), x.start(), x.end(), x.compensation());
        ctx.close("incidents");
        TableSink items = ctx.sink("items");
        for (World.Item i : w.items) {
            items.add(i.id(), i.kind(), i.nameRu(), i.nameEn(), i.heroId(), i.rarity(), i.priceRunes(), i.priceSilver(),
                    i.seasonId(), i.released());
        }
        ctx.close("items");
        TableSink offers = ctx.sink("offers");
        for (World.Offer o : w.offers) {
            offers.add(o.id(), o.kind(), o.nameRu(), o.nameEn(), o.runes(), o.bonus(), o.firstTime(), o.itemId(), o.priceRunes(),
                    o.seasonId(), o.start(), o.end());
        }
        ctx.close("offers");
        TableSink prices = ctx.sink("offer_prices");
        for (World.Price p : w.prices) prices.add(p.offerId(), p.currency(), p.from(), p.minor());
        ctx.close("offer_prices");
        TableSink rot = ctx.streamSink("shop_rotations");
        for (int d = 0; d < w.rotItem.length; d++) {
            for (int s = 0; s < 11; s++) {
                rot.add(w.rotationFrom.plusDays(d), s + 1, w.rotItem[d][s], w.rotRunes[d][s] == 0 ? null : w.rotRunes[d][s],
                        w.rotSilver[d][s] == 0 ? null : w.rotSilver[d][s], w.rotDisc[d][s]);
            }
        }
        ctx.close("shop_rotations");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        World w = ctx.get(World.KEY);
        List<String> bad = new ArrayList<>();
        // окна работ — по средам 03:00–05:00 UTC, не пересекаются с инцидентами
        for (int m = 0; m < w.maintFrom.length; m++) {
            if (w.maintTo[m] - w.maintFrom[m] != 7200) bad.add("окно работ " + m + " не 2 ч");
            for (World.Incident x : w.incidents) {
                if (x.start() < w.maintTo[m] && x.end() > w.maintFrom[m]) bad.add("инцидент " + x.id() + " в окне работ");
            }
        }
        // Москва — Франкфурт ≈ 45 мс (спецификация, §2)
        int msk = w.cityIndex(w.regionCity[0]);
        int ms = w.rtt(msk, 3);
        if (ms < 35 || ms > 60) bad.add("Москва — Франкфурт " + ms + " мс");
        long now = ctx.period().nowEpoch();
        for (World.Incident x : w.incidents) if (x.end() > now) bad.add("инцидент " + x.id() + " после «сейчас»");
        report.expectNone("world: окна работ, инциденты, задержка Москва — Франкфурт " + ms + " мс", bad,
                "окон работ " + w.maintFrom.length + ", инцидентов " + w.incidents.size());
    }
}
