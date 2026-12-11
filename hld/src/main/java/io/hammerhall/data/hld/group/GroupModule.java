package io.hammerhall.data.hld.group;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.world.Productions;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Names;
import io.hammerhall.data.hld.model.Requisites;
import io.hammerhall.data.hld.model.Src;
import io.hammerhall.data.hld.verify.SourceRefs;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Группа: юрлица, доли, счета юрлиц, контрагенты (из «Кременъ» — поставщики, продавцы, перевозчики, пункты выдачи,
 * покупатели B2B; из лиги — клубы; прочие — выдуманы), договоры.
 */
public final class GroupModule implements Module {
    /** Восемь банков вне набора — те же названия, что у банка и биржи. */
    public static final String[] BANKS = {"Банк «Мунин»", "Банк «Рататоск»", "Банк «Видар»", "Банк «Хугин»", "Банк «Фенрир»",
            "Банк «Скади»", "Банк «Гери»", "Банк «Улль»"};
    public static final String SETTLEMENT_CENTER = "РКЦ «Гладсхейм»";

    @Override
    public String name() {
        return "group";
    }

    @Override
    public List<String> tables() {
        return List.of("entities", "ownership", "bank_accounts");
    }

    private Refs refs;
    private int nextCp = 1;
    private final Set<String> usedNames = new HashSet<>();
    private RandomStreams.Stream rs;

    @Override
    public void generate(GenContext ctx) throws IOException {
        refs = new Refs();
        rs = ctx.stream("group.parties");
        readCities(ctx);
        entities(ctx);
        parties(ctx);
        bankAccounts(ctx);
        ctx.put(Refs.KEY, refs);
        ctx.log("контрагентов " + (nextCp - 1) + ", договоров " + refs.contractCount());
    }

    // ---------------------------------------------------------------- города

    private void readCities(GenContext ctx) throws IOException {
        Tsv.Reader c = HldInputs.open(ctx.config(), "wld_cities");
        int id = c.col("id"), name = c.col("name"), ru = c.col("name_ru"), cc = c.col("country_code"), pop = c.col("population");
        c.each(r -> {
            int i = r.getInt(id);
            String n = r.isNull(ru) ? r.get(name) : r.get(ru);
            int p = r.getIntOr(pop, 0);
            if (r.get(cc).equals("RUS") || p >= 1_000_000) {
                Refs.City city = new Refs.City(i, n, r.get(cc), p);
                refs.cities.put(i, city);
                if (r.get(cc).equals("RUS") && p >= 100_000 && !r.isNull(ru)) refs.ruCities.add(city);
            }
        });
        refs.ruCities.sort((a, b) -> Integer.compare(a.id(), b.id()));
        Map<String, Integer> airportCity = new HashMap<>();
        Tsv.Reader a = HldInputs.open(ctx.config(), "air_airports");
        int code = a.col("airport_code"), city = a.col("city_id");
        a.each(r -> {
            if (!r.isNull(city)) airportCity.put(r.get(code), r.getInt(city));
        });
        Tsv.Reader s = HldInputs.open(ctx.config(), "sto_cities");
        int sid = s.col("id"), sair = s.col("airport_code");
        s.each(r -> {
            Integer w = airportCity.get(r.get(sair));
            if (w != null) refs.storeCity.put(r.getInt(sid), w);
        });
    }

    private int worldCity(int storeCity) {
        return refs.storeCity.getOrDefault(storeCity, Group.MOSCOW);
    }

    private String address(int city, Rng r) {
        return refs.cityName(city) + ", " + Names.street(r);
    }

    // ---------------------------------------------------------------- юрлица и доли

    private void entities(GenContext ctx) throws IOException {
        TableSink e = ctx.sink("entities");
        RandomStreams.Stream st = ctx.stream("group.entities");
        for (Group.Entity x : Group.ENTITIES) {
            Rng r = st.at(x.id());
            e.add((short) x.id(), x.code(), x.name(), x.form(), x.role(), x.dataset(), Requisites.inn10(1000 + x.id()),
                    Requisites.kpp(x.id()), Requisites.ogrn(x.registered().getYear(), 1000 + x.id()), x.it() ? "osn_it" : "osn",
                    x.cityId(), address(x.cityId(), r), x.registered(), x.capital(), x.prefix());
        }
        e.close();
        TableSink o = ctx.sink("ownership");
        short id = 1;
        for (Group.Entity x : Group.ENTITIES) {
            if (x.parent() == 0) continue;
            LocalDate from = x.registered();
            long cost = x.capital() / 100 * x.share();
            o.add(id++, (short) x.parent(), null, (short) x.id(), java.math.BigDecimal.valueOf(x.share()), from, null, cost);
        }
        Group.Entity v = Group.get(Group.VIGRID);
        o.add(id, null, MINORITY, (short) v.id(), java.math.BigDecimal.valueOf(Group.VIGRID_NCI), v.registered(), null,
                v.capital() / 100 * Group.VIGRID_NCI);
        o.close();
    }

    public static final String MINORITY = "ООО «Нидавеллир Капитал»";

    // ---------------------------------------------------------------- контрагенты

    private String unique(String name) {
        String n = name;
        int k = 2;
        while (!usedNames.add(n)) n = name + " " + k++;
        return n;
    }

    /** Контрагент; реквизиты — по виду; счёт — у тех, кому платим. */
    private int party(String kind, String name, String form, String country, int city, Src source, Integer entity,
                      boolean account) throws IOException {
        int id = nextCp++;
        Rng r = rs.at(id);
        String inn = null, kpp = null, ogrn = null, bank = null, bik = null, acc = null, addr = null;
        if (country.equals("RUS") && !kind.equals("retail") && !kind.equals("unidentified")) {
            if (form.equals("ИП")) {
                inn = Requisites.inn12(id);
                ogrn = Requisites.ogrnip(2010 + id % 15, id);
            } else {
                inn = Requisites.inn10(id);
                kpp = Requisites.kpp(id);
                ogrn = Requisites.ogrn(2002 + id % 22, id);
            }
            addr = address(city == 0 ? Group.MOSCOW : city, r);
        }
        if (account && country.equals("RUS")) {
            int b = id % BANKS.length, branch = (id / BANKS.length) % 120;
            bank = BANKS[b];
            bik = Requisites.bik(10 + b, branch);
            String bal = form.equals("ИП") ? "40802" : (id / 9600) % 2 == 0 ? "40702" : "40701";
            acc = Requisites.account(bik, bal, "RUB", id / 960);
        }
        // название соседа — как есть (одноимённые юрлица бывают, различает ИНН); выдуманное (и ИП пунктов выдачи) — без повторов
        boolean asIs = source != null && !kind.equals("pickup_partner");
        String nm = asIs ? name : unique(name);
        if (asIs) usedNames.add(name);
        refs.cpRows.add(new Object[]{id, kind, nm, form, inn, kpp, ogrn, country, city == 0 ? null : city, addr, bank, bik, acc,
                source == null ? null : source.dataset(), source == null ? null : source.table(), source == null ? null : source.key(),
                entity == null ? null : entity.shortValue()});
        refs.cpName.put(id, nm);
        refs.cpKind.put(id, kind);
        if (addr != null) refs.cpAddress.put(id, addr);
        return id;
    }

    private int contract(int entity, int cp, String kind, LocalDate signed, LocalDate validTo, String currency, int days,
                         Double rate, Long limit) {
        return refs.newContract(entity, cp, kind, signed, validTo, currency, days, rate, limit);
    }

    static String kindCode(String kind) {
        return switch (kind) {
            case "supply" -> "ПОС";
            case "agency_seller", "agency_clubs" -> "АГ";
            case "carriage" -> "ПЕР";
            case "pickup" -> "ПВЗ";
            case "lease" -> "АР";
            case "license" -> "ЛИЦ";
            case "ic_services", "services" -> "УСЛ";
            case "ic_loan" -> "ЗМ";
            case "sale_b2b" -> "ПОК";
            case "platform" -> "ПЛ";
            case "acquiring" -> "ЭКВ";
            case "hosting" -> "ХОСТ";
            case "advertising" -> "РЕК";
            case "audit" -> "АУД";
            case "telecom" -> "СВЯЗЬ";
            case "software" -> "ПО";
            case "utilities" -> "КОМ";
            case "travel" -> "АВИА";
            default -> "ДОГ";
        };
    }

    private static final LocalDate SINCE = LocalDate.of(2024, 1, 15);

    private void parties(GenContext ctx) throws IOException {
        // юрлица группы — первыми: id контрагента = id юрлица
        for (Group.Entity e : Group.ENTITIES) {
            refs.groupCp[e.id()] = party("group", e.name(), e.form(), "RUS", e.cityId(), null, e.id(), true);
        }
        refs.retailCp = party("retail", "Физические лица (розница)", "other", "RUS", 0, null, null, false);
        refs.unidentifiedCp = party("unidentified", "Невыясненный плательщик", "other", "RUS", 0, null, null, false);
        refs.taxCp = party("authority", "Налоговый орган (единый налоговый счёт)", "other", "RUS", Group.MOSCOW, null, null, false);
        refs.socialCp = party("authority", "Социальный фонд (взносы от несчастных случаев)", "other", "RUS", Group.MOSCOW, null, null, false);
        refs.minorityCp = party("minority", MINORITY, "ООО", "RUS", Group.MOSCOW, null, null, true);
        refs.airlineCp = party("airline", "PG Airlines", "foreign", "RUS", Group.MOSCOW, new Src("bnk-data-v1", "merchants", "3"), null, false);
        refs.acquirerCp = refs.groupCp[Group.DRAUPNIR];

        // группа ↔ группа: договоры ВГО
        int[][] ic = {
                {Group.HVERGELMIR, Group.KREMEN}, {Group.HVERGELMIR, Group.SVART}, {Group.HVERGELMIR, Group.DRAUPNIR},
                {Group.DELIVERY, Group.KREMEN}, {Group.KREMEN, Group.PROD}, {Group.KREMEN, Group.SVART},
                {Group.NINE, Group.SVART}, {Group.PROD, Group.SVART}};
        for (int[] p : ic) icPair(p[0], p[1], "ic_services");
        for (Group.Entity e : Group.ENTITIES) {
            if (e.id() != Group.FENSALIR) icPair(Group.FENSALIR, e.id(), "ic_services");
            if (e.id() != Group.BILSKIRNIR) icPair(Group.BILSKIRNIR, e.id(), "ic_services");
            if (e.id() != Group.DRAUPNIR) icPair(Group.DRAUPNIR, e.id(), "acquiring");
        }
        icPair(Group.BILSKIRNIR, Group.PROD, "ic_loan");
        icPair(Group.BILSKIRNIR, Group.VIGRID, "ic_loan");
        // участник вне группы — получатель дивидендов «Игр»
        contract(Group.VIGRID, refs.minorityCp, "services", Group.get(Group.VIGRID).registered(), null, "RUB", 30, null, null);

        // поставщики «Кременъ»
        Tsv.Reader s = HldInputs.open(ctx.config(), "sto_suppliers");
        int sid = s.col("id"), sname = s.col("name_ru"), scity = s.col("city_id");
        List<long[]> sup = new ArrayList<>();
        Map<Long, String> supName = new TreeMap<>();
        s.each(r -> {
            sup.add(new long[]{r.getLong(sid), worldCity(r.getInt(scity))});
            supName.put(r.getLong(sid), r.get(sname));
        });
        for (long[] x : sup) {
            String[] nm = Names.legal(supName.get(x[0]), "ООО");
            int cp = party("supplier", nm[0], nm[1], "RUS", (int) x[1], Src.of("sto-data-v1", "suppliers", x[0]), null, true);
            refs.supplierCp.put(x[0], cp);
            int[] days = {14, 30, 45, 60};
            contract(Group.KREMEN, cp, "supply", SINCE, null, "RUB", days[(int) (x[0] % 4)], null, null);
        }
        // перевозчики (1 — своя «Кременъ Доставка»)
        Tsv.Reader c = HldInputs.open(ctx.config(), "sto_carriers");
        int cid = c.col("id"), cname = c.col("name_ru");
        Map<Long, String> carriers = new TreeMap<>();
        c.each(r -> carriers.put(r.getLong(cid), r.get(cname)));
        for (Map.Entry<Long, String> x : carriers.entrySet()) {
            String[] nm = Names.legal(x.getValue(), "ООО");
            int cp = x.getKey() == 1 ? refs.groupCp[Group.DELIVERY]
                    : party("carrier", nm[0], nm[1], "RUS", Group.MOSCOW, Src.of("sto-data-v1", "carriers", x.getKey()), null, true);
            refs.carrierCp.put(x.getKey(), cp);
            if (x.getKey() != 1) contract(Group.KREMEN, cp, "carriage", SINCE, null, "RUB", 30, null, null);
        }
        // имена клиентов — словарь; B2B — контрагенты; пункты выдачи — партнёры-ИП
        Tsv.Reader cu = HldInputs.open(ctx.config(), "sto_customers");
        int uid = cu.col("id"), ufirst = cu.col("first_name"), ulast = cu.col("last_name"), usex = cu.col("gender"),
                ub2b = cu.col("is_b2b"), ucomp = cu.col("company_name"), ucity = cu.col("city_id"), ureg = cu.col("registered_at");
        List<Object[]> b2b = new ArrayList<>();
        cu.each(r -> {
            if (r.getBool(ub2b)) {
                String comp = r.isNull(ucomp) ? null : r.get(ucomp);
                b2b.add(new Object[]{r.getLong(uid), comp, worldCity(r.getInt(ucity)), r.getLong(ureg)});
            } else {
                refs.names.add(r.get(usex), r.get(ufirst), r.get(ulast));
            }
        });
        refs.names.freeze();
        // продавцы маркетплейса — агентский договор
        Tsv.Reader sl = HldInputs.open(ctx.config(), "sto_sellers");
        int lid = sl.col("id"), lname = sl.col("name"), lcity = sl.col("city_id"), ltax = sl.col("tax_regime"),
                ljoined = sl.col("joined_at"), lleft = sl.col("left_at");
        List<Object[]> sellers = new ArrayList<>();
        sl.each(r -> sellers.add(new Object[]{r.getLong(lid), r.get(lname), worldCity(r.getInt(lcity)), r.get(ltax),
                r.getLong(ljoined), r.isNull(lleft) ? null : r.getLong(lleft)}));
        for (Object[] x : sellers) {
            long id = (Long) x[0];
            String[] nm = Names.legal((String) x[1], "ООО");
            int cp = party("seller", nm[0], nm[1], "RUS", (Integer) x[2], Src.of("sto-data-v1", "sellers", id), null, true);
            refs.sellerCp.put(id, cp);
            LocalDate joined = io.hammerhall.data.hld.book.Journal.date((Long) x[4]);
            LocalDate left = x[5] == null ? null : io.hammerhall.data.hld.book.Journal.date((Long) x[5]);
            contract(Group.KREMEN, cp, "agency_seller", joined, left, "RUB", 7, 5.0 + (id % 11), null);
        }
        Tsv.Reader w = HldInputs.open(ctx.config(), "sto_warehouses");
        int wid = w.col("id"), wkind = w.col("kind"), wcity = w.col("city_id"), wopen = w.col("opened_on"), wclose = w.col("closed_on");
        List<Object[]> points = new ArrayList<>();
        w.each(r -> {
            if (r.get(wkind).equals("pickup_point")) {
                points.add(new Object[]{r.getLong(wid), worldCity(r.getInt(wcity)), r.getDate(wopen), r.getDate(wclose)});
            }
        });
        for (Object[] x : points) {
            long id = (Long) x[0];
            Rng r = rs.at(2_000_000 + id);
            String[] p = refs.names.person(r.chance(0.55), r);
            int cp = party("pickup_partner", "ИП " + p[1] + " " + p[0], "ИП", "RUS", (Integer) x[1], Src.of("sto-data-v1", "warehouses", id),
                    null, true);
            refs.pickupCp.put(id, cp);
            LocalDate from = x[2] == null ? SINCE : (LocalDate) x[2];
            contract(Group.KREMEN, cp, "pickup", from.isBefore(SINCE) ? SINCE : from, (LocalDate) x[3], "RUB", 14, null, null);
        }
        // клубы лиги — агентский договор (продажа билетов)
        Tsv.Reader cl = HldInputs.open(ctx.config(), "spt_clubs");
        int kid = cl.col("id"), kname = cl.col("name_ru"), kcity = cl.col("city_id");
        Map<Long, Object[]> clubs = new TreeMap<>();
        cl.each(r -> clubs.put(r.getLong(kid), new Object[]{r.get(kname), r.getInt(kcity)}));
        for (Map.Entry<Long, Object[]> x : clubs.entrySet()) {
            int cp = party("club", "ООО «Футбольный клуб «" + x.getValue()[0] + "»", "ООО", "RUS", (Integer) x.getValue()[1],
                    Src.of("spt-data-v1", "clubs", x.getKey()), null, true);
            refs.clubCp.put(x.getKey(), cp);
            contract(Group.NINE, cp, "agency_clubs", LocalDate.of(2025, 6, 1), null, "RUB", 7, 3.0, null);
        }
        // выдуманные: аренда, лицензии, платформы, хостинг, связь, реклама, аудит, коммунальные, программы, оборудование
        invented("landlord", 40, "RUS", "ООО", true);
        invented("licensor", 60, "RUS", "ООО", true);
        inventedNamed("platform", new String[]{"Vingolf Store", "Gjallarhorn Play", "Hlidskjalf Games"}, "USA");
        inventedNamed("hosting", new String[]{"Vanaheim Hosting", "Jotunheim Cloud", "Alfheim Compute", "Muspelheim Servers"}, "DEU");
        invented("telecom", 6, "RUS", "ПАО", true);
        invented("advertising", 20, "RUS", "ООО", true);
        invented("audit", 3, "RUS", "АО", true);
        invented("utilities", 10, "RUS", "АО", true);
        invented("software", 15, "RUS", "ООО", true);
        invented("equipment", 10, "RUS", "ООО", true);
        serviceContracts();
        // покупатели B2B (в том числе «Свартальвхейм Продакшн» — юрлицо группы)
        for (Object[] x : b2b) {
            long id = (Long) x[0];
            String comp = (String) x[1];
            int cp;
            if (Productions.COMPANY.equals(comp)) {
                cp = refs.groupCp[Group.PROD];
                if (refs.contractOr0(Group.KREMEN, cp, "sale_b2b") == 0) {
                    contract(Group.KREMEN, cp, "sale_b2b", SINCE, null, "RUB", 14, null, null);
                    contract(Group.PROD, refs.groupCp[Group.KREMEN], "sale_b2b", SINCE, null, "RUB", 14, null, null);
                }
            } else {
                String[] nm = Names.legal(comp == null ? "Покупатель " + id : comp, "ООО");
                cp = party("b2b_customer", nm[0], nm[1], "RUS", (Integer) x[2], Src.of("sto-data-v1", "customers", id), null, false);
                LocalDate reg = io.hammerhall.data.hld.book.Journal.date((Long) x[3]);
                contract(Group.KREMEN, cp, "sale_b2b", reg.isBefore(SINCE) ? SINCE : reg, null, "RUB", id % 3 == 0 ? 30 : 14, null, null);
            }
            refs.b2bCp.put(id, cp);
        }
    }

    private void icPair(int seller, int buyer, String kind) throws IOException {
        LocalDate from = Group.get(seller).registered().isAfter(Group.get(buyer).registered()) ? Group.get(seller).registered()
                : Group.get(buyer).registered();
        if (from.isBefore(LocalDate.of(2024, 1, 1))) from = LocalDate.of(2024, 1, 1);
        // договор у каждой стороны — свой (номер в серии своего юрлица)
        contract(seller, refs.groupCp[buyer], kind, from, null, "RUB", 15, null, null);
        contract(buyer, refs.groupCp[seller], kind, from, null, "RUB", 15, null, null);
    }

    private void invented(String kind, int n, String country, String form, boolean account) throws IOException {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Rng r = rs.at(fnv(kind), i);
            String nm = form.equals("ИП") ? "ИП " + Names.company(r) : form + " «" + Names.company(r) + "»";
            int city = kind.equals("landlord") || kind.equals("utilities") ? landlordCity(i) : Group.MOSCOW;
            out.add(party(kind, nm, form.equals("ПАО") ? "АО" : form, country, city, null, null, account));
        }
        refs.invented.put(kind, out);
    }

    private int landlordCity(int i) {
        int[] c = {Group.MOSCOW, Group.MOSCOW, Group.MOSCOW, Group.SPB, Group.KAZAN, Group.NOVOSIBIRSK};
        return c[i % c.length];
    }

    private void inventedNamed(String kind, String[] names, String country) throws IOException {
        List<Integer> out = new ArrayList<>();
        for (String n : names) out.add(party(kind, n, "foreign", country, 0, null, null, false));
        refs.invented.put(kind, out);
    }

    private static long fnv(String s) {
        return RandomStreams.fnv64(s);
    }

    /** Договоры с выдуманными: кто с кем работает. */
    private void serviceContracts() throws IOException {
        List<Integer> lic = refs.invented("licensor");
        for (int cp : lic) contract(Group.SVART, cp, "license", LocalDate.of(2024, 3, 1), null, "RUB", 30, 18.0, null);
        for (int cp : refs.invented("platform")) contract(Group.VIGRID, cp, "platform", LocalDate.of(2024, 2, 1), null, "USD", 45, 30.0, null);
        for (int cp : refs.invented("hosting")) contract(Group.VIGRID, cp, "hosting", LocalDate.of(2024, 2, 1), null, "EUR", 30, null, null);
        for (Group.Entity e : Group.ENTITIES) {
            int i = e.id();
            contract(i, pick("telecom", i), "telecom", SINCE, null, "RUB", 15, null, null);
            contract(i, pick("software", i), "software", SINCE, null, "RUB", 15, null, null);
            contract(i, pick("software", i + 7), "software", SINCE, null, "RUB", 15, null, null);
            contract(i, pick("audit", 0), "audit", LocalDate.of(2025, 2, 1), null, "RUB", 30, null, null);
            contract(i, pick("utilities", i), "utilities", SINCE, null, "RUB", 15, null, null);
            contract(i, refs.airlineCp, "travel", SINCE, null, "RUB", 5, null, null);
            if (i != Group.BILSKIRNIR && i != Group.FENSALIR && i != Group.DELIVERY && i != Group.PROD) {
                for (int k = 0; k < 3; k++) contract(i, pick("advertising", i * 3 + k), "advertising", SINCE, null, "RUB", 30, null, null);
            }
            if (i == Group.KREMEN || i == Group.HVERGELMIR || i == Group.DRAUPNIR || i == Group.PROD || i == Group.FENSALIR
                    || i == Group.DELIVERY) {
                contract(i, pick("equipment", i), "supply", SINCE, null, "RUB", 30, null, null);
            }
            if (i == Group.PROD) {
                for (int cp : refs.invented("equipment")) {
                    if (refs.contractOr0(i, cp, "supply") == 0) contract(i, cp, "supply", SINCE, null, "RUB", 30, null, null);
                }
            }
        }
    }

    private int pick(String kind, int i) {
        List<Integer> l = refs.invented(kind);
        return l.get(Math.floorMod(i, l.size()));
    }

    // ---------------------------------------------------------------- счета юрлиц

    private void bankAccounts(GenContext ctx) throws IOException {
        // банк счетов — «Драупнир» из bnk-data-v1 (banks: id и название как есть); корсчёт банка — в расчётном центре
        short[] bankId = {0};
        String[] bankName = {null};
        Tsv.Reader banks = HldInputs.open(ctx.config(), "bnk_banks");
        int bid = banks.col("id"), bcode = banks.col("code"), bname = banks.col("name");
        banks.each(r -> {
            if (r.get(bcode).equals("draupnir")) {
                bankId[0] = (short) r.getInt(bid);
                bankName[0] = r.get(bname);
            }
        });
        if (bankName[0] == null) throw new IllegalStateException("bnk_banks: нет банка draupnir");
        Short dId = bankId[0];
        String dName = bankName[0];
        SourceRefs.of(ctx).add("bank_accounts", Src.of("bnk-data-v1", "banks", dId), false);
        TableSink b = ctx.sink("bank_accounts");
        String dbik = Requisites.bik(1, 7);
        String rkc = Requisites.bik(0, 1);
        short id = 1;
        for (Group.Entity e : Group.ENTITIES) {
            Map<String, Integer> m = new TreeMap<>();
            if (e.id() == Group.DRAUPNIR) {
                b.add(id, (short) e.id(), null, SETTLEMENT_CENTER, rkc, Requisites.account(rkc, "30102", "RUB", e.id()), "RUB",
                        "correspondent", "55.31", e.registered(), null);
                m.put("RUB", (int) id++);
            } else {
                b.add(id, (short) e.id(), dId, dName, dbik, Requisites.account(dbik, e.id() <= 10 ? "40702" : "40701", "RUB",
                        e.id() <= 10 ? e.id() - 1 : e.id() - 11), "RUB", "settlement", "51", e.registered(), null);
                m.put("RUB", (int) id++);
            }
            if (e.id() == Group.GROTTI) {
                b.add(id, (short) e.id(), dId, dName, dbik, Requisites.account(dbik, "40703", "RUB", 0), "RUB", "special", "55.41",
                        e.registered(), null);
                m.put("SPECIAL", (int) id++);
            }
            if (e.id() == Group.VIGRID || e.id() == Group.SVART) {
                b.add(id, (short) e.id(), dId, dName, dbik, Requisites.account(dbik, "40702", "USD", e.id()), "USD", "currency", "52",
                        e.registered(), null);
                m.put("USD", (int) id++);
            }
            if (e.id() == Group.VIGRID) {
                b.add(id, (short) e.id(), dId, dName, dbik, Requisites.account(dbik, "40702", "EUR", e.id()), "EUR", "currency", "52",
                        e.registered(), null);
                m.put("EUR", (int) id++);
            }
            refs.bankAccount.put(e.id(), m);
        }
        b.close();
    }
}
