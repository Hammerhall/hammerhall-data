package io.hammerhall.data.hld.assets;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.Refs;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Items;
import io.hammerhall.data.hld.model.Src;
import io.hammerhall.data.hld.people.Staff;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Внеоборотные активы и аренда: узлы сети, банкоматы банка, своё кино, оборудование складов, машины доставки,
 * оргтехника; договоры аренды (офисы, склады, ЦОДы, отделения, площадки, студия, кассы стадионов) с графиками по МСФО
 * 16; вступительные остатки юрлиц на 30.09.2025; покупки в окне — счета поставщиков и ввод в эксплуатацию.
 */
public final class AssetsModule implements Module {
    static final LocalDate WINDOW = LocalDate.of(2025, 10, 1);
    static final LocalDate NOW = LocalDate.of(2027, 8, 31);

    @Override
    public String name() {
        return "assets";
    }

    @Override
    public List<String> requires() {
        return List.of("group", "chart", "people");
    }

    @Override
    public List<String> tables() {
        return List.of();
    }

    private Assets as;
    private Refs refs;
    private Staff staff;
    private Journal j;
    private Flows flows;
    private RandomStreams.Stream rs;
    private final Map<Integer, Integer> invSeq = new HashMap<>();

    @Override
    public void generate(GenContext ctx) throws IOException {
        as = new Assets();
        refs = ctx.get(Refs.KEY);
        staff = ctx.get(Staff.KEY);
        j = ctx.get(Journal.KEY);
        flows = ctx.get(Flows.KEY);
        rs = ctx.stream("assets.assets");
        hosts(ctx);
        atms(ctx);
        films(ctx);
        equipment();
        leases(ctx);
        ctx.put(Assets.KEY, as);
        vendors();
        opening(ctx);
        purchases();
        ctx.log("ОС и НМА " + as.all.size() + ", фильмов " + as.films.size() + ", аренд " + as.leases.size());
    }

    private Assets.Asset asset(int entity, String kind, String name, Src source, String account, int ou, LocalDate placed,
                               LocalDate disposed, long cost, int life) {
        Assets.Asset a = new Assets.Asset();
        a.id = as.all.size() + 1;
        a.entity = entity;
        a.kind = kind;
        a.name = name;
        a.source = source;
        a.account = account;
        a.ou = ou;
        a.placed = placed;
        a.disposed = disposed;
        a.cost = cost;
        a.life = life;
        a.bought = placed != null && !placed.isBefore(WINDOW) && !placed.isAfter(NOW);
        int n = invSeq.merge(entity, 1, Integer::sum);
        a.inventory = Group.get(entity).prefix() + "-" + (account.startsWith("04") || account.startsWith("08.05") ? "НМА" : "ОС") + "-"
                + String.format("%05d", n);
        as.all.add(a);
        return a;
    }

    private void hosts(GenContext ctx) throws IOException {
        Map<String, String[]> sites = new HashMap<>();
        Tsv.Reader s = HldInputs.open(ctx.config(), "net_sites");
        int sid = s.col("id"), sc = s.col("code"), sk = s.col("kind");
        s.each(r -> sites.put(r.get(sid), new String[]{r.get(sc), r.get(sk)}));
        Tsv.Reader h = HldInputs.open(ctx.config(), "net_hosts");
        int hid = h.col("id"), hs = h.col("site_id"), hn = h.col("name"), hr = h.col("role"), hc = h.col("cores"), hm = h.col("memory_gb"),
                hd = h.col("disk_gb"), ht = h.col("commissioned_at"), hx = h.col("decommissioned_at");
        h.each(r -> {
            String[] site = sites.get(r.get(hs));
            String role = r.get(hr);
            String kind = switch (role) {
                case "storage" -> "storage";
                case "ingress", "bastion", "probe" -> "network";
                default -> "server";
            };
            long cost = (300_000L + r.getLong(hc) * 9_000L + r.getLong(hm) * 1_200L + r.getLongOr(hd, 0) * 15L) * 100;
            Integer ou = staff.dept.get(Group.HVERGELMIR).get("DC-" + site[0]);
            if (ou == null) ou = staff.dept(Group.HVERGELMIR, "noc");
            LocalDate placed = Journal.date(r.getLong(ht));
            LocalDate disposed = r.isNull(hx) ? null : Journal.date(r.getLong(hx));
            if (disposed != null && disposed.isAfter(NOW)) disposed = null;
            asset(Group.HVERGELMIR, kind, "Узел " + r.get(hn), new Src("net-data-v1", "hosts", r.get(hid)), "01.01", ou, placed, disposed, cost, 60);
        });
    }

    private void atms(GenContext ctx) throws IOException {
        int[] bank = {0};
        Tsv.Reader b = HldInputs.open(ctx.config(), "bnk_banks");
        int bi = b.col("id"), bc = b.col("code");
        b.each(r -> {
            if (r.get(bc).equals("draupnir")) bank[0] = r.getInt(bi);
        });
        Tsv.Reader m = HldInputs.open(ctx.config(), "bnk_merchants");
        int mid = m.col("id"), mm = m.col("mcc"), mb = m.col("bank_id"), mcity = m.col("city_id");
        int ou = staff.dept(Group.DRAUPNIR, "ops");
        m.each(r -> {
            if (!r.get(mm).equals("6011") || r.isNull(mb) || r.getInt(mb) != bank[0]) return;
            Rng g = rs.at(7_000_000L + r.getLong(mid));
            LocalDate placed = LocalDate.of(2019, 7, 1).plusDays(g.nextInt(2200));
            String city = r.isNull(mcity) ? "" : " (" + refs.cityName(r.getInt(mcity)) + ")";
            asset(Group.DRAUPNIR, "atm", "Банкомат" + city, new Src("bnk-data-v1", "merchants", r.get(mid)), "01.01", ou, placed, null,
                    (1_500_000L + g.nextInt(600_000)) * 100, 84);
        });
    }

    private void films(GenContext ctx) throws IOException {
        Tsv.Reader o = HldInputs.open(ctx.config(), "mov_originals");
        int oid = o.col("id"), ot = o.col("title"), ob = o.col("budget_rub"), og = o.col("greenlit_on"), osf = o.col("shoot_from"),
                ost = o.col("shoot_to"), op = o.col("premiere_at");
        int studio = staff.dept(Group.PROD, "studio");
        o.each(r -> {
            Assets.Film f = new Assets.Film();
            f.original = r.getInt(oid);
            f.title = r.get(ot);
            f.budget = r.getMinor(ob);
            f.greenlit = r.getDate(og);
            f.shootFrom = r.getDate(osf);
            f.shootTo = r.getDate(ost);
            f.premiere = r.isNull(op) ? null : Journal.date(r.getLong(op));
            if (f.premiere != null && f.premiere.isAfter(NOW)) f.premiere = null;
            Assets.Asset a = asset(Group.PROD, "film", "Фильм «" + f.title + "»", Src.of("mov-data-v1", "originals", f.original),
                    f.premiere != null ? "04.01" : "08.05", studio, f.premiere, null, 0, 24);
            a.bought = false;
            f.asset = a.id;
            as.films.put(f.original, f);
        });
    }

    /** Оборудование складов, машины доставки, оргтехника подразделений, оборудование студии. */
    private void equipment() {
        for (Staff.Unit u : staff.units) {
            Rng g = rs.at(8_000_000L + u.id());
            switch (u.kind()) {
                case "warehouse" -> {
                    for (int k = 0; k < 3; k++) {
                        LocalDate placed = date(g);
                        asset(u.entity(), "warehouse_equipment", (k == 0 ? "Стеллажи" : k == 1 ? "Погрузчик" : "Конвейер") + ": " + u.name(),
                                null, "01.01", u.id(), placed, null, (800_000L + g.nextInt(2_500_000)) * 100, 96);
                    }
                }
                case "division" -> {
                    if (u.entity() != Group.DELIVERY) break;
                    for (int k = 0; k < 4; k++) {
                        asset(u.entity(), "vehicle", "Фургон доставки: " + u.name(), null, "01.01", u.id(), date(g), null,
                                (2_400_000L + g.nextInt(500_000)) * 100, 60);
                    }
                }
                case "department", "directorate", "team", "office", "branch", "contact_site" -> asset(u.entity(), "office_equipment",
                        "Оргтехника: " + u.name(), null, "01.01", u.id(), date(g), null, (400_000L + g.nextInt(1_200_000)) * 100, 36);
                case "studio" -> {
                    for (int k = 0; k < 8; k++) {
                        asset(u.entity(), "studio_equipment", "Съёмочное оборудование " + (k + 1), null, "01.01", u.id(), date(g), null,
                                (3_000_000L + g.nextInt(9_000_000)) * 100, 60);
                    }
                }
                default -> {
                }
            }
        }
    }

    private LocalDate date(Rng g) {
        return g.chance(0.25) ? WINDOW.plusDays(10 + g.nextInt(680)) : WINDOW.minusDays(30 + g.nextInt(1500));
    }

    // ---------------------------------------------------------------- аренда

    private void leases(GenContext ctx) throws IOException {
        List<Integer> landlords = refs.invented("landlord");
        int ll = 0;
        for (Group.Entity e : Group.ENTITIES) {
            int ou = staff.dept(e.id(), "root");
            int area = Math.max(400, e.staff() * 7);
            lease(e.id(), landlords.get(ll++ % landlords.size()), "office", ou, e.cityId(), area, 2_600_00L, e.id() == Group.FENSALIR ? "26" : "26");
        }
        for (Staff.Unit u : staff.units) {
            switch (u.kind()) {
                case "contact_site" -> lease(u.entity(), landlords.get(ll++ % landlords.size()), "contact_center", u.id(), u.city(), 1_800, 1_600_00L, "20.01");
                case "branch" -> lease(u.entity(), landlords.get(ll++ % landlords.size()), "bank_branch", u.id(), u.city(), 350, 2_200_00L, "26");
                case "data_center" -> {
                    if (!u.code().endsWith("3") && !u.code().contains("LED")) {
                        lease(u.entity(), landlords.get(ll++ % landlords.size()), "data_center", u.id(), u.city(), 2_500, 3_500_00L, "20.01");
                    }
                }
                case "warehouse" -> {
                    if (u.code().startsWith("DC") || u.code().startsWith("HUB") || u.name().contains("РЦ")) {
                        lease(u.entity(), landlords.get(ll++ % landlords.size()), "warehouse", u.id(), u.city(), 12_000, 900_00L, "44.01");
                    }
                }
                case "studio" -> lease(u.entity(), landlords.get(ll++ % landlords.size()), "studio", u.id(), Group.MOSCOW, 4_000, 1_200_00L, "08.05");
                default -> {
                }
            }
        }
        // кассы стадионов: лига арендует у клубов помещения касс на пяти самых больших стадионах
        Map<Long, Object[]> stadiums = new TreeMap<>();
        Tsv.Reader s = HldInputs.open(ctx.config(), "spt_stadiums");
        int sid = s.col("id"), scap = s.col("capacity"), scity = s.col("city_id");
        s.each(r -> stadiums.put(r.getLong(sid), new Object[]{r.getInt(scap), r.getInt(scity)}));
        Map<Long, Long> owner = new TreeMap<>();
        Tsv.Reader c = HldInputs.open(ctx.config(), "spt_clubs");
        int cid = c.col("id"), cst = c.col("stadium_id");
        c.each(r -> {
            if (!r.isNull(cst)) owner.putIfAbsent(r.getLong(cst), r.getLong(cid));
        });
        List<Map.Entry<Long, Object[]>> big = new ArrayList<>(stadiums.entrySet());
        big.sort((a, b) -> Integer.compare((Integer) b.getValue()[0], (Integer) a.getValue()[0]) != 0
                ? Integer.compare((Integer) b.getValue()[0], (Integer) a.getValue()[0]) : Long.compare(a.getKey(), b.getKey()));
        int n = 0;
        for (Map.Entry<Long, Object[]> st : big) {
            Long club = owner.get(st.getKey());
            if (club == null || n == 5) continue;
            n++;
            lease(Group.NINE, refs.clubCp.get(club), "stadium_premises", staff.dept(Group.NINE, "tick"), (Integer) st.getValue()[1], 120, 1_500_00L, "44.01");
        }
    }

    private void lease(int entity, int cp, String object, int ou, int city, int area, long ratePerM2, String account) {
        Rng g = rs.at(9_000_000L + as.leases.size());
        Assets.Lease l = new Assets.Lease();
        l.id = as.leases.size() + 1;
        l.entity = entity;
        l.cp = cp;
        l.object = object;
        l.ou = ou;
        l.city = city == 0 ? Group.MOSCOW : city;
        l.area = area;
        boolean inWindow = g.chance(0.15);
        l.start = inWindow ? WINDOW.plusMonths(1 + g.nextInt(18)).withDayOfMonth(1) : WINDOW.minusMonths(6 + g.nextInt(60)).withDayOfMonth(1);
        l.end = l.start.plusYears(3 + g.nextInt(8)).minusDays(1);
        double regional = l.city == Group.MOSCOW ? 1.0 : 0.7;
        l.monthly = Math.round(area * ratePerM2 * regional * (0.9 + 0.2 * g.nextDouble()) / 100.0) * 100;
        l.rate = 16.0 + g.nextInt(5);
        l.account = account;
        l.item = Items.id("E12");
        l.contract = refs.newContract(entity, cp, "lease", l.start.minusDays(20), l.end, "RUB", 5, null, null);
        // график МСФО 16: платёж в начале месяца; обязательство — приведённые платежи с даты начала или перехода (01.10.2025)
        LocalDate from = l.start.isBefore(WINDOW) ? WINDOW : l.start;
        int months = (int) YearMonth.from(from).until(YearMonth.from(l.end), java.time.temporal.ChronoUnit.MONTHS) + 1;
        double r = l.rate / 100 / 12;
        double pv = 0;
        for (int k = 0; k < months; k++) pv += l.monthly / Math.pow(1 + r, k);
        l.liability = Math.round(pv);
        l.rou = l.liability;
        long liab = l.liability, rou = l.rou;
        long dep = Math.round((double) rou / months);
        for (int k = 0; k < months; k++) {
            LocalDate m = YearMonth.from(from).plusMonths(k).atDay(1);
            if (m.isAfter(LocalDate.of(2027, 10, 1))) break;
            long pay = l.monthly;
            long after = liab - pay;
            long interest = Math.round(after * r);
            if (k == months - 1) interest = 0;
            long principal = pay - interest;
            liab = liab - principal;
            if (k == months - 1) liab = 0;
            long d = k == months - 1 ? rou : Math.min(dep, rou);
            rou -= d;
            l.schedule.put(m, new long[]{pay, interest, principal, liab, d, rou});
        }
        as.leases.add(l);
    }

    // ---------------------------------------------------------------- вступительные остатки

    static final long[] CASH = {0, 2_500_000_000_00L, 3_000_000_000_00L, 100_000_000_00L, 0, 800_000_000_00L, 150_000_000_00L,
            300_000_000_00L, 400_000_000_00L, 150_000_000_00L, 600_000_000_00L, 500_000_000_00L, 150_000_000_00L};
    /** Займы управляющей компании на начало окна: «Продакшн» и «Игры». */
    public static final long LOAN_PROD = 1_200_000_000_00L, LOAN_VIGRID = 300_000_000_00L;

    private void opening(GenContext ctx) throws IOException {
        int c01 = Items.id("C01");
        for (Group.Entity e : Group.ENTITIES) {
            Doc d = j.doc(e.id(), "opening", Journal.DAY0, Journal.at(Journal.DAY0, 22, 0)).routine()
                    .posted(Journal.at(LocalDate.of(2025, 10, 3), 18, 0)).comment("Вступительные остатки на 30.09.2025");
            long assets = 0;
            if (e.id() == Group.DRAUPNIR) {
                d.dr("55.31", e.capital()).item(c01);
            } else {
                d.dr("51", CASH[e.id()]).item(c01);
            }
            assets += e.id() == Group.DRAUPNIR ? e.capital() : CASH[e.id()];
            long fa = 0, dep = 0, nma = 0, amort = 0, wip = 0;
            for (Assets.Asset a : as.all) {
                if (a.entity != e.id() || a.bought || a.placed == null || !a.placed.isBefore(WINDOW)) continue;
                if (a.kind.equals("film")) continue;
                fa += a.cost;
                long months = Math.min(a.life, YearMonth.from(a.placed).until(YearMonth.from(WINDOW), java.time.temporal.ChronoUnit.MONTHS) - 1);
                dep += Math.round(a.cost * (double) Math.max(0, months) / a.life);
            }
            if (e.id() == Group.PROD) {
                for (Assets.Film f : as.films.values()) {
                    Assets.Asset a = as.all.get(f.asset - 1);
                    if (f.premiere != null && f.premiere.isBefore(WINDOW)) {
                        a.cost = Math.round(f.budget * 0.95 / 100.0) * 100;
                        nma += a.cost;
                        long months = YearMonth.from(f.premiere).until(YearMonth.from(WINDOW), java.time.temporal.ChronoUnit.MONTHS) - 1;
                        amort += Math.round(a.cost * (double) Math.max(0, Math.min(24, months)) / 24);
                        d.dr("04.01", a.cost).asset(a.id).ou(a.ou);
                    } else if (f.shootFrom != null && f.shootFrom.isBefore(WINDOW)) {
                        long w = Math.round(f.budget * (f.shootTo != null && f.shootTo.isBefore(WINDOW) ? 0.8 : 0.4) / 100.0) * 100;
                        wip += w;
                        d.dr("08.05", w).asset(a.id).item(Items.id("E11"));
                    }
                }
            }
            if (fa > 0) d.dr("01.01", fa);
            long inv = 0;
            for (Group.Entity s : Group.ENTITIES) {
                if (s.parent() == e.id()) {
                    long cost = s.capital() / 100 * s.share();
                    d.dr("58.01", cost).cp(refs.groupCp[s.id()]).ic(s.id());
                    inv += cost;
                }
            }
            long loans = 0;
            if (e.id() == Group.BILSKIRNIR) {
                d.dr("58.03", LOAN_PROD).cp(refs.groupCp[Group.PROD]).ct(refs.contract(e.id(), refs.groupCp[Group.PROD], "ic_loan")).ic(Group.PROD);
                d.dr("58.03", LOAN_VIGRID).cp(refs.groupCp[Group.VIGRID]).ct(refs.contract(e.id(), refs.groupCp[Group.VIGRID], "ic_loan")).ic(Group.VIGRID);
                loans = LOAN_PROD + LOAN_VIGRID;
            }
            long debit = assets + fa + nma + wip + inv + loans;
            long credit = dep + amort + e.capital();
            if (dep > 0) d.cr("02.01", dep);
            if (amort > 0) d.cr("05", amort);
            var cap = d.cr("80", e.capital());
            if (e.parent() != 0) cap.cp(refs.groupCp[e.parent()]).ic(e.parent());
            if (e.id() == Group.PROD) {
                d.cr("67.03", LOAN_PROD).cp(refs.groupCp[Group.BILSKIRNIR]).ct(refs.contract(e.id(), refs.groupCp[Group.BILSKIRNIR], "ic_loan")).ic(Group.BILSKIRNIR);
                credit += LOAN_PROD;
            }
            if (e.id() == Group.VIGRID) {
                d.cr("67.03", LOAN_VIGRID).cp(refs.groupCp[Group.BILSKIRNIR]).ct(refs.contract(e.id(), refs.groupCp[Group.BILSKIRNIR], "ic_loan")).ic(Group.BILSKIRNIR);
                credit += LOAN_VIGRID;
            }
            long plug = debit - credit;
            if (plug >= 0) d.cr("84.01", plug);
            else d.dr("84.02", -plug);
            j.post(d.pairUp());
        }
    }

    /** Поставщик оборудования для покупок в окне; у юрлица без договора — объект куплен до окна. */
    private void vendors() {
        for (Assets.Asset a : as.all) {
            if (!a.bought || a.kind.equals("film")) continue;
            int cp = 0;
            for (int v : refs.invented("equipment")) if (refs.contractOr0(a.entity, v, "supply") != 0) cp = v;
            if (cp == 0) {
                a.bought = false;
                a.placed = WINDOW.minusDays(100 + a.id % 900);
            }
            a.supplierCp = cp;
        }
    }

    /** Покупки ОС в окне: счёт поставщика оборудования (08.04) и ввод в эксплуатацию (01.01). */
    private void purchases() throws IOException {
        int c18 = Items.id("C18");
        for (Assets.Asset a : as.all) {
            if (!a.bought || a.kind.equals("film")) continue;
            int cp = a.supplierCp;
            LocalDate d = a.placed.minusDays(5);
            Flows.ApInv inv = new Flows.ApInv();
            inv.entity = a.entity;
            inv.cp = cp;
            inv.contract = refs.contract(a.entity, cp, "supply");
            inv.kind = "assets";
            inv.date = d;
            inv.receivedAt = Journal.at(d, 12, 0);
            inv.number = "ОБ-" + a.inventory;
            inv.dueDays = 30;
            int rate = d.isBefore(LocalDate.of(2026, 1, 1)) ? 20 : 22;
            Flows.ApLine l = new Flows.ApLine();
            l.description = a.name;
            l.amount = a.cost;
            l.vatRate = rate;
            l.vat = a.cost * rate / 100;
            l.account = "08.04";
            l.item = c18;
            l.ou = a.ou;
            l.asset = a.id;
            inv.lines.add(l);
            flows.ap.add(inv);
            Doc doc = j.doc(a.entity, "asset_commissioning", a.placed, Journal.at(a.placed, 15, 0)).routine().amount(a.cost)
                    .comment("Ввод в эксплуатацию: " + a.name);
            doc.dr("01.01", a.cost).asset(a.id).ou(a.ou);
            doc.cr("08.04", a.cost).asset(a.id);
            j.post(doc);
        }
    }
}
