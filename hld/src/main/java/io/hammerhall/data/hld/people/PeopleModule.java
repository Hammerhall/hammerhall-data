package io.hammerhall.data.hld.people;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.GroupModule;
import io.hammerhall.data.hld.group.Refs;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Names;
import io.hammerhall.data.hld.model.Src;
import io.hammerhall.data.hld.verify.SourceRefs;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Люди и оргструктура: дерево подразделений юрлиц (с источниками — склады «Кременъ», офисы и отделы аукциона, команды
 * и ЦОДы сети, площадки «Фенсалира»), должности, сотрудники из соседей как есть (аукцион, сеть, «Фенсалир», группа кино
 * и судьи — ГПХ) и порождённые по нагрузке (склады — отправления, курьеры — доставки перевозчика 1, модерация — жалобы
 * игры), кадровая история (SCD2), отпуска, больничные, командировки рейсами авиа.
 */
public final class PeopleModule implements Module {
    static final LocalDate WINDOW = LocalDate.of(2025, 10, 1);
    static final LocalDate NOW = LocalDate.of(2027, 8, 31);
    static final LocalDate PLAN_END = LocalDate.of(2027, 10, 30);
    static final int MONTHS = 23; // окт. 2025 … авг. 2027

    @Override
    public String name() {
        return "people";
    }

    @Override
    public List<String> requires() {
        return List.of("group");
    }

    @Override
    public List<String> tables() {
        return List.of("org_units", "positions", "employees", "employment_history");
    }

    private Staff st;
    private Refs refs;
    private GenContext ctx;
    private final Map<String, Integer> posIndex = new HashMap<>();
    private final Map<String, String[]> posDef = new LinkedHashMap<>();
    private long order;
    private RandomStreams.Stream rsPeople, rsHist, rsAbs;

    @Override
    public void generate(GenContext ctx) throws IOException {
        this.ctx = ctx;
        st = new Staff();
        refs = ctx.get(Refs.KEY);
        rsPeople = ctx.stream("people.people");
        rsHist = ctx.stream("people.history");
        rsAbs = ctx.stream("people.absences");
        for (String l : Catalog.POSITIONS.strip().split("\n")) {
            String[] p = l.strip().split("\\|");
            posDef.put(p[0], p);
        }
        Load in = load();
        units(in);
        people(in);
        assignIds();
        histories();
        absences(in);
        roles();
        write();
        ctx.put(Staff.KEY, st);
        long abs = 0;
        for (Staff.Emp e : st.all) abs += e.absences.size();
        ctx.log("подразделений " + st.units.size() + ", должностей " + st.positions.size() + ", карточек " + st.all.size()
                + ", отсутствий " + abs);
    }

    // ---------------------------------------------------------------- входы

    static final class Load {
        final List<String[]> aucOffices = new ArrayList<>(), aucDepts = new ArrayList<>(), aucStaff = new ArrayList<>();
        final List<String[]> netTeams = new ArrayList<>(), netEngineers = new ArrayList<>(), netDcs = new ArrayList<>();
        final List<String[]> supSites = new ArrayList<>(), supAgents = new ArrayList<>();
        final List<String[]> crew = new ArrayList<>(), referees = new ArrayList<>();
        final Map<Integer, LocalDate[]> originalSpan = new HashMap<>();
        final List<String[]> warehouses = new ArrayList<>();
        /** Отправления: склад → по месяцам окна; курьерские (перевозчик 1): город → по месяцам. */
        final Map<Long, long[]> whMonth = new HashMap<>();
        final Map<Integer, long[]> courierMonth = new TreeMap<>();
        final long[] reportsMonth = new long[MONTHS];
        /** Рейсы из аэропортов городов: (город, день) → id рейсов. */
        final Map<Long, List<Integer>> flights = new HashMap<>();
        boolean sup;
    }

    private static int mi(LocalDate d) {
        return (int) (YearMonth.from(WINDOW).until(YearMonth.from(d), java.time.temporal.ChronoUnit.MONTHS));
    }

    private Load load() throws IOException {
        Load l = new Load();
        var cfg = ctx.config();
        rows(HldInputs.open(cfg, "auc_offices"), l.aucOffices, "id", "code", "kind", "city_id", "name_ru");
        rows(HldInputs.open(cfg, "auc_departments"), l.aucDepts, "id", "code", "name_ru");
        rows(HldInputs.open(cfg, "auc_staff"), l.aucStaff, "id", "office_id", "department_id", "role", "first_name", "last_name",
                "hired_on", "left_on");
        rows(HldInputs.open(cfg, "net_teams"), l.netTeams, "id", "code", "name", "tenant_id", "kind");
        rows(HldInputs.open(cfg, "net_engineers"), l.netEngineers, "id", "team_id", "name", "role", "joined_on", "left_on");
        Tsv.Reader sites = HldInputs.open(cfg, "net_sites");
        int sk = sites.col("kind"), sid = sites.col("id"), scode = sites.col("code"), scity = sites.col("city_id");
        sites.each(r -> {
            if (r.get(sk).equals("dc")) l.netDcs.add(new String[]{r.get(sid), r.get(scode), r.get(scity)});
        });
        l.sup = HldInputs.hasSup(cfg);
        if (l.sup) {
            rows(HldInputs.open(cfg, "sup_sites"), l.supSites, "id", "code", "name", "city_id");
            rows(HldInputs.open(cfg, "sup_agents"), l.supAgents, "id", "tab_no", "employer_code", "display_name", "role", "site_id",
                    "line", "hired_on", "left_on");
        }
        rows(HldInputs.open(cfg, "mov_crew"), l.crew, "id", "original_id", "role", "name", "gender", "birth_year", "city_id");
        Tsv.Reader sb = HldInputs.open(cfg, "mov_shoot_blocks");
        int bo = sb.col("original_id"), bs = sb.col("starts_on"), be = sb.col("ends_on");
        sb.each(r -> l.originalSpan.merge(r.getInt(bo), new LocalDate[]{r.getDate(bs), r.getDate(be)},
                (a, b) -> new LocalDate[]{a[0].isBefore(b[0]) ? a[0] : b[0], a[1].isAfter(b[1]) ? a[1] : b[1]}));
        rows(HldInputs.open(cfg, "spt_referees"), l.referees, "id", "first_name", "last_name", "birth_year", "category", "city_id");
        Tsv.Reader w = HldInputs.open(cfg, "sto_warehouses");
        int wid = w.col("id"), wk = w.col("kind"), wc = w.col("code"), wn = w.col("name_ru"), wcity = w.col("city_id"),
                wo = w.col("opened_on"), wx = w.col("closed_on");
        w.each(r -> {
            if (!r.get(wk).equals("pickup_point")) {
                l.warehouses.add(new String[]{r.get(wid), r.get(wk), r.get(wc), r.get(wn), r.get(wcity), r.get(wo), r.get(wx)});
            }
        });
        Map<Long, Integer> whCity = new HashMap<>();
        for (String[] x : l.warehouses) whCity.put(Long.parseLong(x[0]), refs.storeCity.getOrDefault(Integer.parseInt(x[4]), Group.MOSCOW));
        Tsv.Reader sh = HldInputs.open(cfg, "sto_shipments");
        int hc = sh.col("carrier_id"), hw = sh.col("warehouse_id"), hs = sh.col("shipped_at"), hd = sh.col("delivered_at");
        sh.each(r -> {
            if (r.isNull(hs)) return;
            LocalDate d = Journal.date(r.getLong(hs));
            int m = mi(d);
            if (m < 0 || m >= MONTHS) return;
            long wh = r.getLong(hw);
            l.whMonth.computeIfAbsent(wh, k -> new long[MONTHS])[m]++;
            if (r.getInt(hc) == 1 && !r.isNull(hd)) {
                int city = whCity.getOrDefault(wh, Group.MOSCOW);
                l.courierMonth.computeIfAbsent(city, k -> new long[MONTHS])[m]++;
            }
        });
        Tsv.Reader rep = HldInputs.open(cfg, "gam_reports");
        int ra = rep.col("reported_at");
        rep.each(r -> {
            int m = mi(Journal.date(r.getLong(ra)));
            if (m >= 0 && m < MONTHS) l.reportsMonth[m]++;
        });
        // рейсы: из какого города и в какой день
        Map<String, Integer> airportCity = new HashMap<>();
        Tsv.Reader ap = HldInputs.open(cfg, "air_airports");
        int ac = ap.col("airport_code"), aci = ap.col("city_id"), acc = ap.col("country_code");
        ap.each(r -> {
            if (!r.isNull(aci) && r.get(acc).equals("RUS")) airportCity.put(r.get(ac), r.getInt(aci));
        });
        Map<String, String> routeFrom = new HashMap<>();
        Tsv.Reader rt = HldInputs.open(cfg, "air_routes");
        int rn = rt.col("route_no"), rd = rt.col("departure_airport"), ra2 = rt.col("arrival_airport");
        rt.each(r -> {
            if (airportCity.containsKey(r.get(rd)) && airportCity.containsKey(r.get(ra2))) routeFrom.put(r.get(rn), r.get(rd));
        });
        Tsv.Reader fl = HldInputs.open(cfg, "air_flights");
        int fid = fl.col("flight_id"), frn = fl.col("route_no"), fdep = fl.col("scheduled_departure"), fst = fl.col("status");
        fl.each(r -> {
            String from = routeFrom.get(r.get(frn));
            if (from == null || r.get(fst).equals("Cancelled")) return;
            LocalDate d = Journal.date(r.getLong(fdep));
            if (d.isBefore(WINDOW) || d.isAfter(PLAN_END)) return;
            long key = (long) airportCity.get(from) * 100_000 + d.toEpochDay();
            l.flights.computeIfAbsent(key, k -> new ArrayList<>()).add(r.getInt(fid));
        });
        for (List<Integer> v : l.flights.values()) v.sort(Integer::compare);
        return l;
    }

    private static void rows(Tsv.Reader r, List<String[]> out, String... cols) throws IOException {
        int[] idx = new int[cols.length];
        for (int i = 0; i < cols.length; i++) idx[i] = r.col(cols[i]);
        r.each(row -> {
            String[] v = new String[cols.length];
            for (int i = 0; i < cols.length; i++) v[i] = row.get(idx[i]);
            out.add(v);
        });
    }

    // ---------------------------------------------------------------- подразделения

    private int unit(int entity, Integer parent, String kind, String code, String name, String cfo, int city, Src source,
                     LocalDate from, LocalDate to) {
        int id = st.units.size() + 1;
        st.units.add(new Staff.Unit(id, entity, parent == null ? 0 : parent, kind, code, name, cfo, city, source,
                from == null ? Group.get(entity).registered() : from, to));
        st.dept.computeIfAbsent(entity, k -> new LinkedHashMap<>()).put(code, id);
        return id;
    }

    /** Цели по месяцам для порождённых: подразделение → штат по месяцам, должность, текучесть, роль. */
    private record Target(int unit, int entity, int[] staff, String position, double turnover, String role, int city) {
    }

    private final List<Target> targets = new ArrayList<>();

    private void units(Load in) {
        for (Group.Entity e : Group.ENTITIES) {
            int root = unit(e.id(), null, "company", "root", e.name(), "profit", e.cityId(), null, null, null);
            for (Catalog.Dept d : Catalog.depts(e.id())) {
                Integer parent = d.parent().isEmpty() ? root : st.dept.get(e.id()).get(d.parent());
                int city = e.cityId();
                int u = unit(e.id(), parent, d.kind(), d.code(), d.name(), d.cfo(), city, null, null, null);
                if (d.staff() > 0) targets.add(new Target(u, e.id(), flat(d.staff()), d.position(), d.turnover(), d.role(), city));
                else if (!d.code().equals("ceo")) targets.add(new Target(u, e.id(), flat(0), d.position(), d.turnover(), d.role(), city));
            }
        }
        // «Кременъ»: склады и РЦ — по отправлениям
        int ops = st.dept(Group.KREMEN, "ops");
        long totalShip = 0;
        for (long[] v : in.whMonth.values()) for (long x : v) totalShip += x;
        for (String[] w : in.warehouses) {
            long id = Long.parseLong(w[0]);
            int city = refs.storeCity.getOrDefault(Integer.parseInt(w[4]), Group.MOSCOW);
            LocalDate from = w[5].isEmpty() ? null : LocalDate.parse(w[5]), to = w[6].isEmpty() ? null : LocalDate.parse(w[6]);
            int u = unit(Group.KREMEN, ops, "warehouse", w[2], w[3], "cost", city, Src.of("sto-data-v1", "warehouses", id), from, to);
            st.warehouseUnit.put(id, u);
            st.warehouseCity.put(id, city);
            long[] vol = in.whMonth.getOrDefault(id, new long[MONTHS]);
            int[] staff = new int[MONTHS];
            for (int m = 0; m < MONTHS; m++) {
                double share = totalShip == 0 ? 1.0 / in.warehouses.size() : (double) vol[m] * MONTHS / totalShip;
                int base = (int) Math.round(4 + 650.0 * share / Math.max(1, in.warehouses.size()) * in.warehouses.size() / 39.0);
                YearMonth ym = YearMonth.from(WINDOW).plusMonths(m);
                if (ym.getMonthValue() == 11 || ym.getMonthValue() == 12) base = (int) Math.round(base * 1.25);
                staff[m] = base;
            }
            targets.add(new Target(u, Group.KREMEN, staff, "picker", 0.6, "picker", city));
        }
        // «Кременъ Доставка»: курьерские службы по городам — ≈ 30 доставок в день на курьера, график 2/2
        int droot = st.dept(Group.DELIVERY, "root");
        for (Map.Entry<Integer, long[]> c : in.courierMonth.entrySet()) {
            int city = c.getKey();
            int u = unit(Group.DELIVERY, droot, "division", "CR-" + city, "Курьерская служба: " + refs.cityName(city), "cost", city,
                    null, null, null);
            int[] staff = new int[MONTHS];
            for (int m = 0; m < MONTHS; m++) {
                YearMonth ym = YearMonth.from(WINDOW).plusMonths(m);
                double perDay = c.getValue()[m] / (double) ym.lengthOfMonth();
                staff[m] = (int) Math.ceil(perDay / 30.0 * 2.0 * 1.1);
            }
            targets.add(new Target(u, Group.DELIVERY, staff, "courier", 0.6, "courier", city));
        }
        // «Драупнир»: отделения в крупных городах
        int br = st.dept(Group.DRAUPNIR, "br");
        int nb = 0;
        List<Refs.City> big = new ArrayList<>(refs.ruCities);
        big.sort(Comparator.comparingInt(Refs.City::population).reversed().thenComparingInt(Refs.City::id));
        for (Refs.City c : big) {
            if (nb == 10) break;
            int u = unit(Group.DRAUPNIR, br, "branch", "BR-" + (++nb), "Отделение «" + c.name() + "»", "revenue", c.id(), null, null, null);
            targets.add(new Target(u, Group.DRAUPNIR, flat(c.id() == Group.MOSCOW ? 40 : 22), "teller", 0.15, "teller", c.id()));
        }
        // команды сети — у юрлица клиента
        Map<String, Integer> teamUnit = new HashMap<>();
        for (String[] t : in.netTeams) {
            int tenant = Integer.parseInt(t[3]);
            int ent = switch (tenant) {
                case 2 -> Group.SVART;
                case 3 -> Group.KREMEN;
                case 4 -> Group.DRAUPNIR;
                default -> Group.HVERGELMIR;
            };
            int parent = switch (ent) {
                case Group.SVART -> st.dept(ent, "prod");
                case Group.KREMEN, Group.DRAUPNIR -> st.dept(ent, "it");
                default -> st.dept(ent, "root");
            };
            teamUnit.put(t[0], unit(ent, parent, "team", "NET-" + t[1], t[2], "cost", Group.MOSCOW, new Src("net-data-v1", "teams", t[0]), null, null));
        }
        this.teamUnit = teamUnit;
        int dcops = st.dept(Group.HVERGELMIR, "dcops");
        for (String[] dc : in.netDcs) {
            unit(Group.HVERGELMIR, dcops, "data_center", "DC-" + dc[1], "ЦОД " + dc[1], "cost", Integer.parseInt(dc[2]),
                    new Src("net-data-v1", "sites", dc[0]), null, null);
        }
        // аукцион: офисы и отделы
        int aroot = st.dept(Group.ODIN, "root");
        for (String[] o : in.aucOffices) {
            int city = refs.storeCity.getOrDefault(Integer.parseInt(o[3]), Group.MOSCOW);
            aucOffice.put(o[0], unit(Group.ODIN, aroot, "office", "OF-" + o[1], o[4], "revenue", city, new Src("auc-data-v1", "offices", o[0]), null, null));
        }
        for (String[] d : in.aucDepts) {
            aucDept.put(d[0], unit(Group.ODIN, aroot, "department", "DP-" + d[1], d[2], "revenue", Group.MOSCOW,
                    new Src("auc-data-v1", "departments", d[0]), null, null));
        }
        // «Фенсалир»: площадки центра поддержки
        int sup = st.dept(Group.FENSALIR, "sup");
        if (in.sup) {
            for (String[] s : in.supSites) {
                int city = s[3].isEmpty() ? Group.KAZAN : Integer.parseInt(s[3]);
                supSite.put(s[0], unit(Group.FENSALIR, sup, "contact_site", "CS-" + s[1], s[2], "revenue", city, new Src("sup-data-v1", "sites", s[0]), null, null));
            }
        } else {
            // режим разработки: площадки и операторы — заглушка
            int[] cities = {Group.MOSCOW, Group.KAZAN, Group.NOVOSIBIRSK};
            String[] codes = {"msk", "kzn", "nsk"};
            int[] size = {180, 230, 110};
            for (int i = 0; i < 3; i++) {
                int u = unit(Group.FENSALIR, sup, "contact_site", "CS-" + codes[i], "Площадка «" + refs.cityName(cities[i]) + "»", "revenue",
                        cities[i], null, null, null);
                supSite.put(String.valueOf(i + 1), u);
                targets.add(new Target(u, Group.FENSALIR, flat(size[i]), "operator", 0.35, "agent", cities[i]));
            }
        }
        // «Вигрид»: модерация по жалобам — оператор на 150 жалоб в день
        int mod = st.dept(Group.VIGRID, "mod");
        int[] ms = new int[MONTHS];
        for (int m = 0; m < MONTHS; m++) {
            YearMonth ym = YearMonth.from(WINDOW).plusMonths(m);
            ms[m] = (int) Math.max(3, Math.ceil(in.reportsMonth[m] / (double) ym.lengthOfMonth() / 150.0));
        }
        targets.removeIf(t -> t.unit() == mod);
        targets.add(new Target(mod, Group.VIGRID, ms, "moderator", 0.35, "moderator", Group.MOSCOW));
    }

    private Map<String, Integer> teamUnit = new HashMap<>();
    private final Map<String, Integer> aucOffice = new HashMap<>(), aucDept = new HashMap<>(), supSite = new HashMap<>();

    private static int[] flat(int n) {
        int[] a = new int[MONTHS];
        java.util.Arrays.fill(a, n);
        return a;
    }

    // ---------------------------------------------------------------- должности

    private int position(int entity, String code) {
        String k = entity + ":" + code;
        Integer id = posIndex.get(k);
        if (id != null) return id;
        String[] p = posDef.get(code);
        if (p == null) throw new IllegalArgumentException("нет должности " + code);
        id = st.positions.size() + 1;
        st.positions.add(new Staff.Position(id, entity, code, p[1], p[2], Integer.parseInt(p[3]), p[4],
                Long.parseLong(p[5]) * 100, Long.parseLong(p[6]) * 100));
        posIndex.put(k, id);
        return id;
    }

    // ---------------------------------------------------------------- люди

    private Staff.Emp emp(int entity, String name, String sex, int birth, int city, boolean gph, Src source,
                          LocalDate hired, LocalDate left, String role) {
        Staff.Emp e = new Staff.Emp();
        e.entity = entity;
        e.name = name;
        e.sex = sex;
        e.birthYear = birth;
        e.city = city;
        e.gph = gph;
        e.source = source;
        e.hired = hired;
        e.left = left;
        e.role = role;
        e.order = order++;
        st.all.add(e);
        return e;
    }

    private Staff.Emp generated(int entity, int unit, int city, String position, String role, LocalDate hired, LocalDate left, long salt) {
        Rng r = rsPeople.at(salt);
        boolean male = position.equals("courier") || position.equals("picker") ? r.chance(0.8) : r.chance(0.5);
        String[] nm = refs.names.person(male, r);
        int age = position.equals("courier") || position.equals("picker") ? r.between(19, 45) : r.between(23, 58);
        Staff.Emp e = emp(entity, nm[0] + " " + nm[1], male ? "m" : "f", 2026 - age, city, false, null, hired, left, role);
        Staff.Hist h = new Staff.Hist();
        h.from = hired;
        h.unit = unit;
        h.position = position(entity, position);
        e.hist.add(h);
        return e;
    }

    private LocalDate preHire(Rng r, double turnover) {
        // стаж на начало окна: экспонента со средним 1/текучесть лет (не больше 12 лет)
        double years = Math.min(12, r.exponential(1.0 / Math.max(0.05, turnover)));
        LocalDate d = WINDOW.minusDays(1 + (long) (years * 365));
        return d;
    }

    private void people(Load in) {
        // руководство: генеральный, финансовый, главный бухгалтер, руководители отделов
        for (Group.Entity e : Group.ENTITIES) {
            Map<String, Integer> d = st.dept.get(e.id());
            long salt = e.id() * 1000L;
            Rng r = rsPeople.at(salt);
            leader(e.id(), d.get("ceo"), "ceo", "ceo", r, salt + 1);
            if (e.staff() >= 100 || e.id() == Group.BILSKIRNIR) leader(e.id(), d.get("fin"), "cfo", "cfo", r, salt + 2);
            leader(e.id(), d.get("acc"), "chief_accountant", "chief_accountant", r, salt + 3);
            int k = 10;
            for (Catalog.Dept dp : Catalog.depts(e.id())) {
                if (dp.code().equals("ceo") || dp.code().equals("fin") || dp.code().equals("acc")) continue;
                if (e.id() == Group.ODIN) continue;
                leader(e.id(), d.get(dp.code()), "head", "head", r, salt + k++);
            }
        }
        // порождённые по целям
        int ti = 0;
        for (Target t : targets) simulate(t, ti++);
        // аукцион — как есть
        for (String[] s : in.aucStaff) {
            String role = s[3];
            String pos = switch (role) {
                case "specialist" -> "expert";
                case "phone_clerk", "client_service" -> "clerk";
                case "administrator" -> "admin";
                case "accountant" -> "accountant";
                case "auctioneer" -> "auctioneer";
                default -> "head";
            };
            Integer dept = aucDept.get(s[2]), office = aucOffice.get(s[1]);
            if (office == null) office = st.dept(Group.ODIN, "root");
            int u = (pos.equals("expert") || pos.equals("auctioneer") || pos.equals("head")) && dept != null ? dept : office;
            Rng r = rsPeople.at(3_000_000L + Long.parseLong(s[0]));
            int city = st.unit(office).city();
            Staff.Emp e = emp(Group.ODIN, s[4] + " " + s[5], null, 0, city, false, new Src("auc-data-v1", "staff", s[0]),
                    LocalDate.parse(s[6]), s[7].isEmpty() ? null : LocalDate.parse(s[7]), pos.equals("accountant") ? "chief_accountant" : pos);
            e.sex = r.chance(0.5) ? "m" : "f";
            e.birthYear = 2026 - r.between(24, 60);
            e.srcId = Long.parseLong(s[0]);
            Staff.Hist h = new Staff.Hist();
            h.from = e.hired;
            h.unit = u;
            h.position = position(Group.ODIN, pos);
            e.hist.add(h);
            st.aucStaff.put(e.srcId, e);
        }
        // инженеры сети — у юрлица клиента команды
        for (String[] s : in.netEngineers) {
            int u = teamUnit.get(s[1]);
            Staff.Unit unit = st.unit(u);
            String pos = switch (s[3]) {
                case "senior" -> "senior_engineer";
                case "lead" -> "lead_engineer";
                default -> "engineer";
            };
            Rng r = rsPeople.at(4_000_000L + Long.parseLong(s[0]));
            Staff.Emp e = emp(unit.entity(), s[2], null, 2026 - r.between(23, 50), Group.MOSCOW, false, new Src("net-data-v1", "engineers", s[0]),
                    LocalDate.parse(s[4]), s[5].isEmpty() ? null : LocalDate.parse(s[5]), "engineer");
            e.srcId = Long.parseLong(s[0]);
            Staff.Hist h = new Staff.Hist();
            h.from = e.hired;
            h.unit = u;
            h.position = position(unit.entity(), pos);
            h.schedule = "oncall";
            e.hist.add(h);
            st.engineer.put(e.srcId, e);
        }
        // операторы «Фенсалира» — как есть
        for (String[] s : in.supAgents) {
            String pos = switch (s[4]) {
                case "senior" -> "senior_operator";
                case "lead" -> "team_lead";
                case "qa" -> "qa";
                case "steward" -> "analyst";
                case "legal" -> "lawyer";
                default -> "operator";
            };
            int u = supSite.get(s[5]);
            Staff.Emp e = emp(Group.FENSALIR, s[3], null, 0, st.unit(u).city(), false, new Src("sup-data-v1", "agents", s[0]),
                    LocalDate.parse(s[7]), s[8].isEmpty() ? null : LocalDate.parse(s[8]), "agent");
            e.tabNo = s[1];
            e.srcId = Long.parseLong(s[0]);
            Staff.Hist h = new Staff.Hist();
            h.from = e.hired;
            h.unit = u;
            h.position = position(Group.FENSALIR, pos);
            h.schedule = "shift";
            e.hist.add(h);
            st.agent.put(e.srcId, e);
        }
        // группа своего кино — ГПХ на время проекта
        int studio = st.dept(Group.PROD, "studio");
        for (String[] s : in.crew) {
            LocalDate[] span = in.originalSpan.get(Integer.parseInt(s[1]));
            LocalDate from = span == null ? WINDOW : span[0].minusDays(21), to = span == null ? null : span[1].plusDays(14);
            if (to != null && to.isAfter(NOW)) to = null;
            Staff.Emp e = emp(Group.PROD, s[3], s[4].equalsIgnoreCase("F") ? "f" : "m", s[5].isEmpty() ? 0 : Integer.parseInt(s[5]),
                    s[6].isEmpty() ? Group.MOSCOW : Integer.parseInt(s[6]), true, new Src("mov-data-v1", "crew", s[0]), from, to, "crew:" + s[2]);
            e.srcId = Long.parseLong(s[0]);
            Staff.Hist h = new Staff.Hist();
            h.from = from;
            h.unit = studio;
            h.position = position(Group.PROD, "gph");
            h.schedule = "contract";
            h.reason = "contract";
            e.hist.add(h);
            st.crew.put(e.srcId, e);
        }
        // судьи — ГПХ на сезоны
        int ref = st.dept(Group.NINE, "ref");
        for (String[] s : in.referees) {
            Staff.Emp e = emp(Group.NINE, s[1] + " " + s[2], "m", s[3].isEmpty() ? 0 : Integer.parseInt(s[3]),
                    s[5].isEmpty() ? Group.MOSCOW : Integer.parseInt(s[5]), true, new Src("spt-data-v1", "referees", s[0]),
                    LocalDate.of(2025, 7, 1), null, "referee");
            e.srcId = Long.parseLong(s[0]);
            Staff.Hist h = new Staff.Hist();
            h.from = e.hired;
            h.unit = ref;
            h.position = position(Group.NINE, "gph");
            h.schedule = "contract";
            h.reason = "contract";
            e.hist.add(h);
            st.referee.put(e.srcId, e);
        }
        transfers();
    }

    private void leader(int entity, Integer unit, String position, String role, Rng r, long salt) {
        if (unit == null) return;
        LocalDate hired = WINDOW.minusDays(200 + rsPeople.at(salt).nextInt(2500));
        Staff.Emp e = generated(entity, unit, Group.get(entity).cityId(), position, role, hired, null, salt);
        st.headOf.putIfAbsent(unit, -1);
        headCandidates.computeIfAbsent(unit, k -> new ArrayList<>()).add(e);
    }

    private final Map<Integer, List<Staff.Emp>> headCandidates = new HashMap<>();

    /** Штат подразделения по месяцам: уходы по текучести, найм до цели; сезонный найм — с октября. */
    private void simulate(Target t, int ti) {
        List<Staff.Emp> active = new ArrayList<>();
        long salt = 10_000_000L * (ti + 1);
        int n0 = t.staff()[0];
        for (int i = 0; i < n0; i++) {
            Rng r = rsPeople.at(salt + i);
            active.add(generated(t.entity(), t.unit(), t.city(), t.position(), t.role(), preHire(r, t.turnover()), null, salt + i));
        }
        int k = n0;
        for (int m = 0; m < MONTHS; m++) {
            YearMonth ym = YearMonth.from(WINDOW).plusMonths(m);
            Rng r = rsPeople.at(salt + 7_000_000, m);
            double p = 1 - Math.pow(1 - t.turnover(), 1.0 / 12);
            List<Staff.Emp> leaving = new ArrayList<>();
            for (Staff.Emp e : active) if (r.chance(p)) leaving.add(e);
            // сокращение после сезона
            int want = t.staff()[m];
            int excess = active.size() - leaving.size() - want;
            for (int i = 0; i < active.size() && excess > 0; i++) {
                Staff.Emp e = active.get(active.size() - 1 - i);
                if (!leaving.contains(e) && e.hired.isAfter(WINDOW)) {
                    leaving.add(e);
                    excess--;
                }
            }
            for (Staff.Emp e : leaving) {
                LocalDate d = ym.atDay(1 + r.nextInt(ym.lengthOfMonth()));
                if (d.isAfter(NOW)) d = NOW;
                if (!d.isAfter(e.hired)) d = e.hired.plusDays(1);
                e.left = d;
                active.remove(e);
            }
            // найм: к цели следующего месяца — заранее (сезон)
            int target = m + 1 < MONTHS ? Math.max(want, t.staff()[m + 1]) : want;
            while (active.size() < target) {
                LocalDate d = ym.atDay(1 + r.nextInt(Math.min(20, ym.lengthOfMonth())));
                if (d.isAfter(NOW)) break;
                active.add(generated(t.entity(), t.unit(), t.city(), t.position(), t.role(), d, null, salt + k++));
            }
        }
    }

    /** Переходы между юрлицами группы: новая карточка со ссылкой на прежнюю. */
    private void transfers() {
        List<Staff.Emp> office = new ArrayList<>();
        for (Staff.Emp e : st.all) {
            if (e.gph || e.source != null || e.role == null) continue;
            if (List.of("analyst", "accountant", "economist", "it", "marketer", "lawyer", "hr").contains(e.role)
                    && e.hired.isBefore(WINDOW)) office.add(e);
        }
        Rng r = rsPeople.at(99_000_001L);
        int n = Math.min(30, office.size() / 40);
        for (int i = 0; i < n; i++) {
            Staff.Emp e = office.get(r.nextInt(office.size()));
            if (e.left != null || e.previous != null) continue;
            int to = 1 + r.nextInt(12);
            if (to == e.entity || to == Group.ODIN) continue;
            Map<String, Integer> d = st.dept.get(to);
            Integer unit = d.get("acc") != null && e.role.equals("accountant") ? d.get("acc") : d.get("plan") != null ? d.get("plan") : d.get("ceo");
            LocalDate leave = WINDOW.plusDays(30 + r.nextInt(600));
            e.left = leave;
            Staff.Emp n2 = emp(to, e.name, e.sex, e.birthYear, e.city, false, null, leave.plusDays(1), null, e.role);
            n2.previous = e;
            Staff.Hist h = new Staff.Hist();
            h.from = n2.hired;
            h.unit = unit;
            h.position = position(to, e.role.equals("accountant") ? "accountant" : "analyst");
            n2.hist.add(h);
        }
    }

    private void assignIds() {
        st.all.sort(Comparator.comparing((Staff.Emp e) -> e.hired).thenComparingInt(e -> e.entity).thenComparingLong(e -> e.order));
        Map<Integer, Integer> tab = new HashMap<>();
        int id = 1;
        for (Staff.Emp e : st.all) {
            e.id = id++;
            if (e.tabNo == null) {
                int n = tab.merge(e.entity, 1, Integer::sum);
                e.tabNo = (e.entity == Group.FENSALIR ? "FB" : "T" + e.entity) + "-" + String.format("%05d", n);
            }
            Rng r = rsPeople.at(5_000_000L + e.id);
            e.address = refs.cityName(e.city) + ", " + Names.street(r) + ", кв. " + (1 + r.nextInt(250));
            e.bank = GroupModule.BANKS[r.nextInt(GroupModule.BANKS.length)];
            e.shiftPhase = r.nextInt(4);
            st.byEntity.computeIfAbsent(e.entity, k -> new ArrayList<>()).add(e);
            if ("courier".equals(e.role)) st.couriersByCity.computeIfAbsent(e.city, k -> new ArrayList<>()).add(e);
        }
    }

    // ---------------------------------------------------------------- кадровая история

    private void histories() {
        for (Staff.Emp e : st.all) {
            Staff.Hist h0 = e.hist.getFirst();
            Staff.Position p = st.position(h0.position);
            Rng r = rsHist.at(e.id);
            double regional = e.city == Group.MOSCOW ? 1.0 : 0.82;
            int year = Math.max(2025, h0.from.getYear());
            double q = r.nextDouble();
            long base = Math.round((p.min(year) + q * (p.max(year) - p.min(year))) * regional / 100.0) * 100;
            switch (p.pay()) {
                case "hourly" -> h0.hourly = base;
                case "piece" -> h0.piece = base;
                case "salary" -> h0.salary = base;
                default -> {
                }
            }
            if (h0.schedule == null) {
                h0.schedule = switch (p.pay()) {
                    case "hourly" -> p.category().equals("worker") ? "2x2" : "shift";
                    case "piece" -> "2x2";
                    case "contract" -> "contract";
                    default -> "5x2";
                };
            }
            if (h0.reason == null) h0.reason = "hire";
            h0.order = "П-" + e.tabNo + "/" + h0.from.getYear();
            h0.fte = !e.gph && r.chance(0.03) ? 0.5 : 1.0;
            if (e.gph) continue;
            // индексация 1 апреля (+6–9 %), повышение и перевод — малой долей
            Staff.Hist cur = h0;
            for (int y = 2026; y <= 2027; y++) {
                LocalDate d = LocalDate.of(y, 4, 1);
                if (!d.isAfter(cur.from) || (e.left != null && !e.left.isAfter(d)) || e.hired.isAfter(d)) continue;
                Staff.Hist n = copy(cur, d, "indexation");
                double k = 1.06 + r.nextDouble() * 0.03;
                n.salary = round(cur.salary * k);
                n.hourly = round(cur.hourly * k);
                n.piece = round(cur.piece * k);
                n.order = "П-ИНД-" + y + "/" + e.tabNo;
                close(cur, d);
                e.hist.add(n);
                cur = n;
            }
            if (p.category().equals("specialist") || p.category().equals("engineer")) {
                if (r.chance(0.12)) {
                    LocalDate d = WINDOW.plusDays(60 + r.nextInt(600));
                    if (d.isAfter(cur.from) && (e.left == null || e.left.isAfter(d)) && !d.isAfter(NOW)) {
                        Staff.Hist n = copy(cur, d, "promotion");
                        n.salary = round(cur.salary * 1.15);
                        n.order = "П-ПОВ-" + d.getYear() + "/" + e.tabNo;
                        insert(e, n);
                    }
                }
            }
        }
    }

    private static long round(double v) {
        return Math.round(v / 100.0) * 100;
    }

    private static Staff.Hist copy(Staff.Hist h, LocalDate from, String reason) {
        Staff.Hist n = new Staff.Hist();
        n.from = from;
        n.unit = h.unit;
        n.position = h.position;
        n.fte = h.fte;
        n.salary = h.salary;
        n.hourly = h.hourly;
        n.piece = h.piece;
        n.schedule = h.schedule;
        n.reason = reason;
        return n;
    }

    private static void close(Staff.Hist h, LocalDate next) {
        h.to = next.minusDays(1);
    }

    /** Вставить запись в середину истории: следующие записи — с той же прибавкой. */
    private static void insert(Staff.Emp e, Staff.Hist n) {
        List<Staff.Hist> hs = e.hist;
        int i = 0;
        while (i < hs.size() && !hs.get(i).from.isAfter(n.from)) i++;
        Staff.Hist prev = hs.get(i - 1);
        if (prev.from.equals(n.from)) return;
        n.salary = round(prev.salary * 1.15);
        n.to = prev.to;
        prev.to = n.from.minusDays(1);
        hs.add(i, n);
        for (int k = i + 1; k < hs.size(); k++) hs.get(k).salary = round(hs.get(k).salary * 1.15);
    }

    // ---------------------------------------------------------------- отсутствия

    private void absences(Load in) {
        var cal = ctx.calendar();
        for (Staff.Emp e : st.all) {
            if (e.gph) continue;
            Rng r = rsAbs.at(e.id);
            LocalDate from = e.hired.isBefore(WINDOW) ? WINDOW : e.hired;
            LocalDate to = e.left == null ? PLAN_END : e.left;
            if (to.isBefore(from)) continue;
            // отпуска по графику: 28 дней в год — 14 + 14 или 14 + 7 + 7; пик — июль и январь
            for (int y = 2025; y <= 2027; y++) {
                int[] parts = r.chance(0.5) ? new int[]{14, 14} : new int[]{14, 7, 7};
                for (int part : parts) {
                    int month = vacationMonth(r);
                    LocalDate s = LocalDate.of(y, month, 1 + r.nextInt(20));
                    while (!cal.isWorking(s)) s = s.plusDays(1);
                    LocalDate f = s.plusDays(part - 1);
                    if (s.isBefore(from) || f.isAfter(to) || overlaps(e, s, f)) continue;
                    add(e, "vacation", s, f, r.chance(0.9), null);
                }
            }
            // больничные: ≈ 1,2 в год, февраль ×1,6
            for (LocalDate d = from; !d.isAfter(to.isAfter(NOW) ? NOW : to); d = d.plusDays(1)) {
                double p = 1.2 / 365 * (d.getMonthValue() == 2 ? 1.6 : d.getMonthValue() >= 6 && d.getMonthValue() <= 8 ? 0.6 : 1.0);
                if (!r.chance(p)) continue;
                int len = 3 + r.nextInt(r.chance(0.2) ? 18 : 8);
                LocalDate f = d.plusDays(len - 1);
                if (f.isAfter(NOW) || overlaps(e, d, f)) continue;
                add(e, "sick", d, f, false, null);
                d = f;
            }
            // командировки — у офиса и инженеров, рейсом из своего города
            if (e.role != null && List.of("head", "ceo", "cfo", "analyst", "engineer", "it", "sales", "producer", "commerce", "buyer",
                    "manager", "content", "media", "competitions", "credit", "risk").contains(e.role)) {
                for (LocalDate d = from; !d.isAfter(to.isAfter(NOW) ? NOW : to); d = d.plusDays(1)) {
                    if (!r.chance(1.0 / 250)) continue;
                    if (!cal.isWorking(d)) continue;
                    int len = 2 + r.nextInt(4);
                    LocalDate f = d.plusDays(len - 1);
                    if (f.isAfter(NOW) || overlaps(e, d, f)) continue;
                    List<Integer> fl = in.flights.get((long) e.city * 100_000 + d.toEpochDay());
                    Integer flight = fl == null || fl.isEmpty() ? null : fl.get(r.nextInt(fl.size()));
                    add(e, "business_trip", d, f, false, flight);
                    d = f;
                }
            }
            // отпуск по уходу за ребёнком и без сохранения — малой долей
            if ("f".equals(e.sex) && e.birthYear >= 1988 && e.birthYear <= 2001 && r.chance(0.02)) {
                LocalDate s = from.plusDays(r.nextInt(400));
                if (!s.isAfter(NOW) && !s.isAfter(to)) {
                    LocalDate f = s.plusDays(540);
                    if (f.isAfter(PLAN_END)) f = PLAN_END;
                    if (e.left != null && f.isAfter(e.left)) f = e.left;
                    if (!overlaps(e, s, f)) add(e, "parental", s, f, false, null);
                }
            }
            if (r.chance(0.05)) {
                LocalDate s = from.plusDays(r.nextInt(500));
                LocalDate f = s.plusDays(1 + r.nextInt(5));
                if (!f.isAfter(NOW) && !f.isAfter(to) && !overlaps(e, s, f)) add(e, "unpaid", s, f, false, null);
            }
            e.absences.sort(Comparator.comparing(a -> a.from));
        }
    }

    private static int vacationMonth(Rng r) {
        double[] w = {14, 4, 5, 5, 10, 12, 20, 12, 6, 5, 3, 4};
        return 1 + r.weighted(w);
    }

    private static boolean overlaps(Staff.Emp e, LocalDate s, LocalDate f) {
        for (Staff.Absence a : e.absences) if (!f.isBefore(a.from.minusDays(1)) && !s.isAfter(a.to.plusDays(1))) return true;
        return false;
    }

    private void add(Staff.Emp e, String kind, LocalDate s, LocalDate f, boolean scheduled, Integer flight) {
        Staff.Absence a = new Staff.Absence();
        a.kind = kind;
        a.from = s;
        a.to = f;
        a.scheduled = scheduled;
        a.flight = flight;
        e.absences.add(a);
    }

    // ---------------------------------------------------------------- роли и руководители

    private void roles() {
        for (Staff.Emp e : st.all) {
            if (e.role == null) continue;
            st.roles.computeIfAbsent(e.entity, k -> new HashMap<>()).computeIfAbsent(e.role, k -> new ArrayList<>()).add(e);
        }
        for (Map.Entry<Integer, List<Staff.Emp>> h : headCandidates.entrySet()) st.headOf.put(h.getKey(), h.getValue().getFirst().id);
    }

    // ---------------------------------------------------------------- таблицы

    private void write() throws IOException {
        TableSink ou = ctx.sink("org_units");
        SourceRefs sources = SourceRefs.of(ctx);
        for (Staff.Unit u : st.units) {
            Integer head = st.headOf.get(u.id());
            Src s = u.source();
            ou.add(u.id(), (short) u.entity(), u.parent() == 0 ? null : u.parent(), u.kind(), u.code(), u.name(), u.cfo(),
                    u.city() == 0 ? null : u.city(), s == null ? null : s.dataset(), s == null ? null : s.table(), s == null ? null : s.key(),
                    u.from(), u.to(), head == null || head < 0 ? null : head);
            sources.add("org_units", s, false);
        }
        ou.close();
        TableSink ps = ctx.sink("positions");
        for (Staff.Position p : st.positions) {
            ps.add((short) p.id(), (short) p.entity(), p.code(), p.name(), p.category(), (short) p.grade(), p.pay(),
                    p.min(2025), p.max(2025), p.min(2026), p.max(2026), p.min(2027), p.max(2027));
        }
        ps.close();
        TableSink em = ctx.sink("employees");
        TableSink eh = ctx.sink("employment_history");
        for (Staff.Emp e : st.all) {
            Src s = e.source;
            em.add(e.id, (short) e.entity, e.tabNo, e.name, e.sex, e.birthYear == 0 ? null : (short) e.birthYear, e.city, e.address,
                    e.gph ? "gph" : "staff", s == null ? null : s.dataset(), s == null ? null : s.table(), s == null ? null : s.key(),
                    e.hired, e.left, e.previous == null ? null : e.previous.id, e.bank);
            sources.add("employees", s, false);
            for (int i = 0; i < e.hist.size(); i++) {
                Staff.Hist h = e.hist.get(i);
                if (i == e.hist.size() - 1) h.to = e.left;
                eh.add(e.id, h.from, h.to, h.unit, (short) h.position, BigDecimal.valueOf(h.fte), h.salary == 0 ? null : h.salary,
                        h.hourly == 0 ? null : h.hourly, h.piece == 0 ? null : h.piece, h.schedule, h.reason, h.order);
            }
        }
        em.close();
        eh.close();
    }

}
