package io.hammerhall.data.crp.people;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.crp.CrpInputs;
import io.hammerhall.data.crp.world.Defs;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Модуль {@code people}: пользователи биржи — клиенты «Драупнира» (тот же человек, свой номер; швы малой долей), свои
 * люди, P2P-мерчанты (их «Имя Ф.» и банки — как у сторон переводов банка), маркетмейкеры и алгоритмы; план проверок,
 * теста и квалификации; реквизиты; сделки P2P, связанные с переводами банка.
 */
public final class PeopleModule implements Module {
    public static final String NAME = "people";
    /** Своих людей в {@code full}. */
    public static final int OWN_FULL = 195_000;
    public static final int MAKERS = 18;
    public static final int ALGOS = 12;
    /** Доля своих людей со счётом в банке мира (доллары или евро) — P2P «для обзора». */
    static final double ABROAD_PERSON = 0.105;
    /** Доли мерчантов-персон с реквизитами в долларах и в евро. */
    static final double ABROAD_MERCHANT_USD = 0.12, ABROAD_MERCHANT_EUR = 0.16;
    static final long DAY = 86_400L;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("world");
    }

    @Override
    public List<String> tables() {
        return List.of("users", "kyc_checks", "bank_details");
    }

    /** Персона мерчанта: маска «Имя Ф.», полное имя, банки реквизитов. */
    record Persona(int idx, String mask, String first, String last, String sex, List<String> banks) {
    }

    private RandomStreams rs;
    private long open, now;
    private double[] regCum;
    private Names names;
    private CrpInputs.Loaded in;
    private List<String> banks;
    /** Банки мира из входа: доллары (США) и евро (еврозона). */
    private final List<CrpInputs.WorldBank> usdBanks = new ArrayList<>(), eurBanks = new ArrayList<>();

    @Override
    public void generate(GenContext ctx) throws IOException {
        rs = ctx.streams();
        in = CrpInputs.load(ctx.config());
        open = Defs.OPEN;
        now = ctx.period().nowEpoch();
        names = new Names(in.firstNames, in.lastNames);
        double scale = ctx.profile().scale();
        regCurve();
        // банки сторон вне набора: доля ≥ 1 % переводов «Драупнира» людям (рублёвые — не банки мира)
        long total = 0;
        for (int v : in.externalBanks.values()) total += v;
        java.util.Set<String> world = new java.util.HashSet<>();
        for (CrpInputs.WorldBank b : in.worldBanks) {
            world.add(b.name());
            if (b.currency().equals("USD")) usdBanks.add(b);
            if (b.currency().equals("EUR")) eurBanks.add(b);
        }
        banks = new ArrayList<>();
        for (Map.Entry<String, Integer> e : in.externalBanks.entrySet()) {
            if (e.getValue() * 100L >= total && !e.getKey().equals(in.homeBankName) && !world.contains(e.getKey())) banks.add(e.getKey());
        }
        if (usdBanks.isEmpty() || eurBanks.isEmpty()) throw new IllegalStateException("во входе bank_banks нет банков в долларах или евро");
        List<User> all = new ArrayList<>();
        People pp;

        // партнёры
        List<User> makers = new ArrayList<>(), algos = new ArrayList<>();
        for (int i = 0; i < MAKERS + ALGOS; i++) {
            boolean mm = i < MAKERS;
            User u = new User(mm ? User.Kind.MARKET_MAKER : User.Kind.ALGO);
            u.seg = mm ? User.Segment.MM : User.Segment.ALGO;
            u.partner = mm ? i : i - MAKERS;
            u.org = (mm ? "Партнёр ликвидности № " : "Алгоритмический партнёр № ") + String.format("%02d", u.partner + 1);
            u.key = 1_000_000_000L + i;
            u.registeredAt = open + 60L * (i + 1);
            u.l1At = u.registeredAt + 1_800;
            u.l2At = u.l1At + 1_800;
            u.qualifiedFrom = Defs.mskDate(u.registeredAt);
            u.testAt = u.l2At;
            Rng pr = rs.stream("people.partner").at(u.key);
            u.details.add(new User.Detail(u, banks.get(i % banks.size()), mask(pr), u.org, u.l2At + 60, 0));
            (mm ? makers : algos).add(u);
            all.add(u);
        }

        // персоны мерчантов — по маскам «Имя Ф.» переводов банка (одни во всех профилях)
        List<Persona> personas = personas();
        Map<String, List<Persona>> byMaskBank = new HashMap<>();
        for (Persona p : personas) for (String b : p.banks()) byMaskBank.computeIfAbsent(p.mask() + "|" + b, k -> new ArrayList<>()).add(p);

        // клиенты «Драупнира»
        Map<Long, CrpInputs.City> cityById = new HashMap<>();
        for (CrpInputs.City c : in.ruCities) cityById.put(c.id(), c);
        List<User> home = new ArrayList<>();
        for (CrpInputs.Client c : in.picked) home.add(homeUser(c));
        all.addAll(home);

        // свои люди
        int own = (int) Math.round(OWN_FULL * scale);
        for (int i = 0; i < own; i++) all.add(ownUser(2_000_000_000L + i, null));

        // заложенные люди — во всех профилях
        List<User> plantedUsers = new ArrayList<>();
        pp = new People(all, new ArrayList<>());
        plantGroups(pp, plantedUsers);
        all.addAll(plantedUsers);

        // связанные сделки: решение — по хешу перевода; мерчант — по маске и банку стороны
        List<People.Linked> linked = new ArrayList<>();
        Map<Integer, User> merchantUsers = new TreeMap<>();
        RandomStreams.Stream pick = rs.stream("people.linked");
        Map<Long, User.Detail> homeDetails = new HashMap<>();
        for (User u : home) {
            if (u.l1At == 0) continue;
            List<CrpInputs.Transfer> ts = in.transfers.getOrDefault(u.bankClientId, List.of());
            for (CrpInputs.Transfer t : ts) {
                long created = t.createdAt() - 600;
                if (created < u.l1At + 600 || t.createdAt() >= now - DAY) continue;
                if (u.blockedAt > 0 && created >= u.blockedAt) continue;
                People.LinkKind kind;
                if (t.outgoing() && t.completed()) {
                    if (u.seg == User.Segment.NONE || pick.unit(t.id()) >= 0.6) continue;
                    kind = People.LinkKind.BUY;
                } else if (t.outgoing()) {
                    kind = People.LinkKind.CB_BASE;
                } else {
                    if (u.seg == User.Segment.NONE || pick.unit(t.id()) >= 0.45) continue;
                    kind = People.LinkKind.SELL;
                }
                List<Persona> cands = byMaskBank.get(t.externalName() + "|" + t.externalBank());
                Persona p;
                if (cands == null) {
                    if (kind != People.LinkKind.CB_BASE) continue;
                    p = personas.get(Math.floorMod(RandomStreams.fnv64("cb" + t.id()), personas.size()));
                } else {
                    p = cands.get(Math.floorMod(rs.stream("people.linked.merchant").hash(t.id()), cands.size()));
                }
                User m = merchantUsers.computeIfAbsent(p.idx(), k -> merchantUser(p));
                if (m.registeredAt > created - DAY) m.registeredAt = Math.max(open + 3_600, created - DAY);
                CrpInputs.Account acc = null;
                for (CrpInputs.Account a : in.accounts.getOrDefault(u.bankClientId, List.of())) if (a.id() == t.accountId()) acc = a;
                if (acc == null) continue;
                CrpInputs.Account fa = acc;
                User.Detail own2 = homeDetails.computeIfAbsent(fa.id(), k -> {
                    User.Detail d = new User.Detail(u, in.homeBankName, fa.mask(), u.holder(), Math.max(u.l1At + 60, created - 3_600), fa.id());
                    u.details.add(d);
                    return d;
                });
                linked.add(new People.Linked(kind, t, u, m, null, own2));
            }
        }
        // мерчанты профиля: нужные связанным сделкам и выбранные по хешу
        RandomStreams.Stream mp = rs.stream("people.merchants.pick");
        for (Persona p : personas) {
            if (mp.unit(p.idx()) < scale) merchantUsers.computeIfAbsent(p.idx(), k -> merchantUser(p));
        }
        for (User m : merchantUsers.values()) {
            planMerchant(m, personas.get(m.persona));
            all.add(m);
        }
        // заложенное foreign_details: мерчант принимает рубли на реквизиты дроппера банка
        List<People.Linked> dropperDeals = dropperDeals(scale, all);
        // реквизиты мерчантов в связанных сделках
        List<People.Linked> fixed = new ArrayList<>();
        for (People.Linked l : linked) {
            User.Detail md = null;
            for (User.Detail d : l.merchant().details) {
                if (d.rub() && d.bank.equals(l.t().externalBank()) && d.holder.equals(l.t().externalName())) md = d;
            }
            if (md == null) md = l.merchant().details.getFirst();
            long created = l.t().createdAt() - 600;
            if (md.addedAt > created || l.merchant().l1At > created) continue;
            if (l.kind() == People.LinkKind.SELL) fixed.add(new People.Linked(l.kind(), l.t(), l.taker(), l.merchant(), md, l.sellerDetail()));
            else fixed.add(new People.Linked(l.kind(), l.t(), l.taker(), l.merchant(), l.sellerDetail(), md));
        }
        fixed.addAll(dropperDeals);
        fixed.sort(Comparator.comparingLong((People.Linked l) -> l.t().createdAt()).thenComparingLong(l -> l.t().id()));

        // id — по моменту регистрации
        all.sort(Comparator.comparingLong((User u) -> u.registeredAt).thenComparingLong(u -> u.key));
        for (int i = 0; i < all.size(); i++) {
            all.get(i).idx = i;
            all.get(i).id = i + 1;
        }
        People people = new People(all, fixed);
        people.makers.addAll(makers);
        people.algos.addAll(algos);
        for (User u : all) if (u.kind == User.Kind.MERCHANT) people.merchants.add(u);
        people.washRings.addAll(pp.washRings);
        people.pumpGroups.addAll(pp.pumpGroups);
        people.structuring.addAll(pp.structuring);
        people.fastInOut.addAll(pp.fastInOut);
        people.limitBreach.addAll(pp.limitBreach);
        people.reorgUser = pp.reorgUser;
        people.spoofer = algos.getLast();
        people.spoofer.planted.add("spoofing");
        ctx.put(People.KEY, people);
        write(ctx, people);
        ctx.log("люди: " + all.size() + " (клиентов «Драупнира» " + home.size() + ", своих " + own + ", мерчантов "
                + people.merchants.size() + "); связанных сделок-кандидатов " + fixed.size());
    }

    // ---------------------------------------------------------------- регистрации

    private void regCurve() {
        int days = (int) ((now - open) / DAY) - 3;
        regCum = new double[days];
        double s = 0;
        for (int d = 0; d < days; d++) {
            LocalDate day = Defs.mskDate(open + d * DAY);
            double w = 1 + 0.8 * d / days;
            if (d < 14) w *= 4;
            if (day.getYear() == 2026 && day.getMonthValue() == 12) w *= 2.5;
            if (day.getYear() == 2027 && day.getMonthValue() == 1) w *= 1.7;
            if (day.getMonthValue() >= 6 && day.getMonthValue() <= 8) w *= 0.85;
            s += w;
            regCum[d] = s;
        }
    }

    /** Момент регистрации в [lo, hi) по кривой регистраций. */
    private long regTime(Rng r, long lo, long hi) {
        int dlo = (int) Math.max(0, (lo - open) / DAY), dhi = (int) Math.min(regCum.length, (hi - open) / DAY);
        if (dhi <= dlo) return Math.max(lo, Math.min(hi - 1, lo));
        double a = dlo == 0 ? 0 : regCum[dlo - 1], b = regCum[dhi - 1];
        double x = a + r.nextDouble() * (b - a);
        int l = dlo, h = dhi - 1;
        while (l < h) {
            int mid = (l + h) >>> 1;
            if (regCum[mid] > x) h = mid;
            else l = mid + 1;
        }
        long t = open + l * DAY + hourOfDay(r);
        return Math.max(lo, Math.min(hi - 1, t));
    }

    /** Секунда суток (UTC) с пиками 10–13 и 19–23 по Москве. */
    static long hourOfDay(Rng r) {
        double[] w = {0.4, 0.25, 0.2, 0.2, 0.3, 0.5, 0.8, 1.0, 1.2, 1.4, 1.8, 1.9, 1.8, 1.5, 1.4, 1.4, 1.5, 1.6, 1.8, 2.0, 2.1, 2.0,
                1.6, 0.9};
        int hMsk = r.weighted(w);
        int hUtc = (hMsk + 21) % 24;
        return hUtc * 3_600L + r.nextInt(3_600);
    }

    // ---------------------------------------------------------------- люди

    private User homeUser(CrpInputs.Client c) {
        User u = new User(User.Kind.PERSON);
        u.key = c.id();
        u.bankClientId = c.id();
        Rng r = rs.stream("people.home").at(c.id());
        u.sex = c.sex();
        u.first = c.first();
        u.last = r.chance(0.06) ? Names.seam(c.last(), r) : c.last();
        u.middle = r.chance(0.1) ? null : c.middle();
        u.birth = c.birth();
        u.cityId = c.cityId();
        if (r.chance(0.04) && !in.ruCities.isEmpty()) u.cityId = in.ruCities.get(r.nextInt(Math.min(60, in.ruCities.size()))).id();
        long lo = Math.max(open + 3_600, Defs.mskMidnight(c.joined()));
        long hi = c.left() == null ? now - 7 * DAY : Math.min(now - 7 * DAY, Defs.mskMidnight(c.left()));
        if (hi <= lo) hi = lo + DAY;
        u.registeredAt = regTime(r, lo, hi);
        double x = r.nextDouble();
        u.seg = x < 0.05 ? User.Segment.NONE : x < 0.15 ? User.Segment.NONE : x < 0.45 ? User.Segment.HOLDER
                : x < 0.63 ? User.Segment.DCA : x < 0.78 ? User.Segment.TRADER : x < 0.97 ? User.Segment.P2P_ONLY : User.Segment.WHALE;
        planPerson(u, r, x < 0.05);
        return u;
    }

    User ownUser(long key, String forcedSeg) {
        User u = new User(User.Kind.PERSON);
        u.key = key;
        Rng r = rs.stream("people.own").at(key);
        u.sex = r.chance(0.74) ? "m" : "f";
        u.first = names.first(u.sex, r);
        u.last = names.last(u.sex, r);
        u.middle = r.chance(0.92) ? Names.middle(u.sex, r) : null;
        int age = r.chance(0.7) ? 20 + r.nextInt(21) : r.chance(0.6) ? 41 + r.nextInt(20) : 18 + r.nextInt(2);
        u.birth = LocalDate.of(2026 - age, 1, 1).plusDays(r.nextInt(365));
        u.cityId = city(r);
        u.registeredAt = regTime(r, open + 3_600, now - 3 * DAY);
        double x = r.nextDouble();
        boolean neverKyc = x < 0.12;
        u.seg = x < 0.40 ? User.Segment.NONE : x < 0.62 ? User.Segment.HOLDER : x < 0.74 ? User.Segment.DCA
                : x < 0.86 ? User.Segment.TRADER : x < 0.96 ? User.Segment.P2P_ONLY : User.Segment.WHALE;
        if (forcedSeg != null) {
            u.seg = User.Segment.valueOf(forcedSeg);
            neverKyc = false;
        }
        planPerson(u, r, neverKyc || (x >= 0.12 && x < 0.18 && forcedSeg == null));
        if (u.l1At > 0) {
            int n = r.chance(0.25) ? 2 : 1;
            for (int i = 0; i < n; i++) {
                String bank = banks.get(r.nextInt(banks.size()));
                long at = u.l1At + (long) r.exponential(2 * DAY) + 60;
                if (i == 0) at = Math.min(at, u.l1At + 3_600);
                u.details.add(new User.Detail(u, bank, mask(r), u.holder(), Math.min(at, now - 60), 0));
            }
            // счёт в банке мира — своим потоком (прочие решения человека не сдвигаются)
            Rng a = rs.stream("people.abroad").at(key);
            if (u.seg != User.Segment.NONE && a.chance(ABROAD_PERSON)) {
                abroad(u, a, a.chance(0.4) ? "USD" : "EUR", u.l1At + 600 + (long) a.exponential(10 * DAY));
            }
        }
        return u;
    }

    /** Реквизиты в банке мира: доллары — банк США, евро — банк еврозоны; держатель — «Имя Ф.», как в проверке. */
    private void abroad(User u, Rng r, String currency, long at) {
        List<CrpInputs.WorldBank> list = currency.equals("USD") ? usdBanks : eurBanks;
        CrpInputs.WorldBank b = list.get(r.nextInt(list.size()));
        u.details.add(new User.Detail(u, b.name(), currency, foreignMask(b, r), u.holder(), Math.min(at, now - 60), 0));
    }

    /** Маска счёта банка мира — как у счетов банка: IBAN еврозоны «DE** **** **** **** 1234», в США — «****1234». */
    static String foreignMask(CrpInputs.WorldBank b, Rng r) {
        String last = String.format("%04d", r.nextInt(10_000));
        return b.currency().equals("EUR") ? iso2(b.country()) + "** **** **** **** " + last : "****" + last;
    }

    static String iso2(String iso3) {
        for (String c : Locale.getISOCountries()) {
            if (new Locale.Builder().setRegion(c).build().getISO3Country().equals(iso3)) return c;
        }
        throw new IllegalStateException("нет страны ISO " + iso3);
    }

    long city(Rng r) {
        List<CrpInputs.City> cs = in.ruCities;
        double[] w = new double[Math.min(cs.size(), 400)];
        for (int i = 0; i < w.length; i++) {
            long pop = cs.get(i).population();
            w[i] = pop * (pop >= 1_000_000 ? 1.6 : 1.0);
        }
        return cs.get(r.weighted(w)).id();
    }

    static String mask(Rng r) {
        return "40817810************" + String.format("%04d", r.nextInt(10_000));
    }

    /** План личности: проверки, тест, квалификация, интенсивность. */
    private void planPerson(User u, Rng r, boolean failKyc) {
        long l1Submit = u.registeredAt + 60 + (long) Math.min(10 * DAY, r.exponential(3 * 3_600));
        boolean noSubmit = failKyc && r.chance(0.6);
        if (!noSubmit) {
            long decided = l1Submit + 120 + (long) r.exponential(4 * 3_600);
            boolean ok = !failKyc && r.chance(0.92);
            if (!ok && !failKyc && r.chance(0.7)) {
                decided = decided + DAY + (long) r.exponential(2 * DAY);
            }
            if (ok || (!failKyc)) u.l1At = decided;
        }
        if (u.l1At >= now) u.l1At = 0;
        double l2p = switch (u.seg) {
            case TRADER -> 0.5;
            case WHALE -> 1.0;
            case P2P_ONLY -> 0.15;
            default -> 0.06;
        };
        if (u.l1At > 0 && r.chance(l2p)) {
            long at = u.l1At + (long) r.exponential(20 * DAY) + 3_600;
            if (r.chance(0.88) && at < now) u.l2At = at;
        }
        u.activity = switch (u.seg) {
            case TRADER -> r.logNormal(1.0, 0.9);
            case WHALE -> r.logNormal(1.0, 0.6);
            default -> r.logNormal(1.0, 0.5);
        };
        LocalDate regDay = Defs.mskDate(u.registeredAt);
        long lic = Defs.mskMidnight(Defs.LICENSE), trans = Defs.mskMidnight(Defs.TRANSITION_END);
        if (u.l1At > 0 && u.seg != User.Segment.NONE) {
            double x = r.nextDouble();
            if (u.registeredAt < lic) {
                if (x < 0.8) u.testAt = lic + (long) Math.min(trans - lic - 3_600, r.exponential(45 * DAY));
                else if (x < 0.9) u.testAt = trans + (long) r.exponential(20 * DAY);
            } else {
                if (x < 0.75) u.testAt = u.l1At + (long) r.exponential(DAY);
                else if (x < 0.87) u.testAt = u.l1At + (long) r.exponential(20 * DAY);
            }
            if (u.testAt >= now) u.testAt = 0;
            double q = switch (u.seg) {
                case WHALE -> 0.9;
                case TRADER -> 0.25;
                default -> 0.03;
            };
            if (r.chance(q)) {
                LocalDate from = regDay.isAfter(Defs.LICENSE) ? regDay : Defs.LICENSE;
                LocalDate qd = from.plusDays((long) r.exponential(30));
                if (Defs.mskMidnight(qd) < now) u.qualifiedFrom = qd;
            }
        }
        if (u.l1At > 0 && r.chance(0.004)) {
            u.blockedAt = u.l1At + (long) r.exponential(200 * DAY);
            u.blockReason = "user_request";
            if (u.blockedAt >= now) {
                u.blockedAt = 0;
                u.blockReason = null;
            }
        }
    }

    // ---------------------------------------------------------------- мерчанты

    private List<Persona> personas() {
        List<Persona> out = new ArrayList<>();
        int idx = 0;
        for (Map.Entry<String, Integer> e : in.externalNames.entrySet()) {
            String mask = e.getKey();
            String[] p = mask.split(" ");
            if (p.length != 2 || p[1].length() != 2 || p[1].charAt(1) != '.' || e.getValue() < 2) continue;
            String first = p[0];
            String sex = in.sexOfFirst.getOrDefault(first, first.endsWith("а") || first.endsWith("я") ? "f" : "m");
            if (sex.equals("?")) sex = first.endsWith("а") || first.endsWith("я") ? "f" : "m";
            // одна персона на маску: реквизиты во всех банках сторон (так у неё есть любая пара «банк — имя» перевода)
            long h = RandomStreams.fnv64(mask);
            Rng r = rs.stream("people.persona").at(h, 0);
            out.add(new Persona(idx++, mask, first, names.lastStarting(sex, p[1].charAt(0), r), sex, List.copyOf(banks)));
        }
        return out;
    }

    private User merchantUser(Persona p) {
        User u = new User(User.Kind.MERCHANT);
        u.seg = User.Segment.MERCHANT;
        u.persona = p.idx();
        u.key = 3_000_000_000L + p.idx();
        Rng r = rs.stream("people.merchant").at(u.key);
        u.first = p.first();
        u.last = p.last();
        u.sex = p.sex();
        u.middle = Names.middle(u.sex, r);
        u.birth = LocalDate.of(1975 + r.nextInt(25), 1, 1).plusDays(r.nextInt(365));
        u.cityId = city(r);
        u.registeredAt = r.chance(0.6) ? regTime(r, open + 3_600, open + 75 * DAY) : regTime(r, open + 3_600, now - 30 * DAY);
        u.activity = r.logNormal(1.0, 0.7);
        return u;
    }

    private void planMerchant(User u, Persona p) {
        Rng r = rs.stream("people.merchant.plan").at(u.key);
        u.l1At = u.registeredAt + 600 + r.nextInt(1_800);
        u.l2At = u.l1At + 1_200 + r.nextInt(3_600);
        long lic = Defs.mskMidnight(Defs.LICENSE);
        u.qualifiedFrom = Defs.mskDate(Math.max(u.registeredAt, lic));
        u.testAt = Math.max(u.l2At, lic) + 3_600 + r.nextInt(86_400);
        for (String b : p.banks()) {
            u.details.add(new User.Detail(u, b, mask(r), p.mask(), u.l1At + 300 + r.nextInt(900), 0));
        }
        // реквизиты в долларах и евро — у части мерчантов, своим потоком
        Rng a = rs.stream("people.merchant.abroad").at(u.key);
        if (a.chance(ABROAD_MERCHANT_USD)) abroad(u, a, "USD", u.l1At + 900 + a.nextInt(30 * 86_400));
        if (a.chance(ABROAD_MERCHANT_EUR)) abroad(u, a, "EUR", u.l1At + 900 + a.nextInt(30 * 86_400));
    }

    // ---------------------------------------------------------------- заложенное

    private User planted(long key, String seg, String code) {
        User u = ownUser(key, seg);
        u.planted.add(code);
        u.registeredAt = Math.min(u.registeredAt, open + 30 * DAY);
        u.l1At = u.registeredAt + 3_600;
        if (u.l2At > 0) u.l2At = u.l1At + 2 * DAY;
        u.testAt = Math.max(u.l1At, Defs.mskMidnight(Defs.LICENSE)) + 3_600;
        u.blockedAt = 0;
        u.blockReason = null;
        u.details.clear();
        Rng r = rs.stream("people.planted").at(key);
        u.details.add(new User.Detail(u, banks.get(r.nextInt(banks.size())), mask(r), u.holder(), u.l1At + 600, 0));
        return u;
    }

    private void plantGroups(People pp, List<User> out) {
        long k = 4_000_000_000L;
        for (int g = 0; g < 2; g++) {
            List<User> ring = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                User u = planted(k++, "TRADER", "wash_ring");
                u.qualifiedFrom = Defs.LICENSE;
                ring.add(u);
            }
            pp.washRings.add(ring);
            out.addAll(ring);
        }
        for (int g = 0; g < 3; g++) {
            List<User> grp = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                User u = planted(k++, "TRADER", "pump_dump");
                u.qualifiedFrom = Defs.LICENSE;
                grp.add(u);
            }
            pp.pumpGroups.add(grp);
            out.addAll(grp);
        }
        for (int g = 0; g < 3; g++) {
            User base = planted(k++, "DCA", "limit_split");
            base.qualifiedFrom = null;
            base.testAt = Defs.mskMidnight(Defs.LICENSE) + 5 * DAY;
            out.add(base);
            int twins = 1 + g % 2;
            for (int i = 0; i < twins; i++) {
                User t = planted(k++, "DCA", "limit_split");
                t.first = base.first;
                t.last = i == 0 ? Names.seam(base.last, rs.stream("people.twin").at(t.key)) : base.last;
                t.middle = base.middle;
                t.sex = base.sex;
                t.birth = base.birth;
                t.qualifiedFrom = null;
                t.testAt = base.testAt + DAY * (i + 1);
                t.twinOf = 0;
                t.details.clear();
                Rng r = rs.stream("people.planted").at(t.key);
                t.details.add(new User.Detail(t, banks.get(r.nextInt(banks.size())), mask(r), t.holder(), t.l1At + 600, 0));
                out.add(t);
            }
        }
        for (int i = 0; i < 2; i++) {
            User u = planted(k++, "DCA", "limit_breach");
            u.qualifiedFrom = null;
            u.testAt = Defs.mskMidnight(Defs.LICENSE) + 2 * DAY;
            pp.limitBreach.add(u);
            out.add(u);
        }
        for (int i = 0; i < 4; i++) {
            User u = planted(k++, "WHALE", "structuring");
            u.l2At = u.l1At + 7 * DAY;
            u.qualifiedFrom = Defs.LICENSE;
            pp.structuring.add(u);
            out.add(u);
        }
        for (int i = 0; i < 3; i++) {
            User u = planted(k++, "P2P_ONLY", "fast_in_out");
            pp.fastInOut.add(u);
            out.add(u);
        }
        User w = planted(k, "WHALE", "reorg_double_credit");
        pp.reorgUser = w;
        out.add(w);
        for (User u : out) {
            u.blockedAt = 0;
            u.blockReason = null;
        }
        for (int i = 0; i < pp.fastInOut.size(); i++) {
            User u = pp.fastInOut.get(i);
            u.blockedAt = Defs.FAST_IN_OUT_AT[i] + 2 * DAY;
            u.blockReason = "aml";
        }
    }

    /** foreign_details: дропперы банка — их входящие от незнакомых = покупки P2P у мерчанта с их реквизитами. */
    private List<People.Linked> dropperDeals(double scale, List<User> all) {
        int n = scale >= 1 ? 12 : scale >= 0.1 ? 6 : 3;
        List<CrpInputs.Dropper> ds = new ArrayList<>();
        for (CrpInputs.Dropper d : in.droppers) {
            long c = d.incoming().stream().filter(t -> t.createdAt() > open + 5 * DAY && t.createdAt() < now - DAY).count();
            if (c >= 3 && !d.accounts().isEmpty()) ds.add(d);
        }
        RandomStreams.Stream st = rs.stream("people.droppers");
        ds.sort(Comparator.comparingLong((CrpInputs.Dropper d) -> st.hash(d.client().id())).thenComparingLong(d -> d.client().id()));
        List<People.Linked> out = new ArrayList<>();
        long key = 5_000_000_000L;
        for (CrpInputs.Dropper d : ds.subList(0, Math.min(n, ds.size()))) {
            long first = Long.MAX_VALUE;
            for (CrpInputs.Transfer t : d.incoming()) first = Math.min(first, t.createdAt());
            User m = new User(User.Kind.MERCHANT);
            m.seg = User.Segment.MERCHANT;
            m.key = key++;
            Rng r = rs.stream("people.dropper.merchant").at(m.key);
            m.sex = r.chance(0.8) ? "m" : "f";
            m.first = names.first(m.sex, r);
            m.last = names.last(m.sex, r);
            m.middle = Names.middle(m.sex, r);
            m.birth = LocalDate.of(1985 + r.nextInt(15), 1, 1).plusDays(r.nextInt(365));
            m.cityId = city(r);
            m.registeredAt = Math.max(open + 3_600, first - 20 * DAY);
            m.l1At = m.registeredAt + 900;
            m.l2At = m.l1At + 1_800;
            m.qualifiedFrom = Defs.mskDate(Math.max(m.registeredAt, Defs.mskMidnight(Defs.LICENSE)));
            m.testAt = Math.max(m.l2At, Defs.mskMidnight(Defs.LICENSE)) + 3_600;
            m.activity = 0.3;
            m.planted.add("foreign_details");
            m.details.add(new User.Detail(m, banks.get(r.nextInt(banks.size())), mask(r), m.holder(), m.l1At + 300, 0));
            CrpInputs.Client c = d.client();
            Map<String, User> buyers = new TreeMap<>();
            for (CrpInputs.Transfer t : d.incoming()) {
                if (t.createdAt() <= open + 5 * DAY || t.createdAt() >= now - DAY) continue;
                CrpInputs.Account acc = d.accounts().get(t.accountId());
                if (acc == null) continue;
                User.Detail dd = null;
                for (User.Detail x : m.details) if (x.bankAccountId == acc.id()) dd = x;
                if (dd == null) {
                    dd = new User.Detail(m, in.homeBankName, acc.mask(), c.first() + " " + c.last().charAt(0) + ".",
                            Math.min(t.createdAt() - 3 * DAY, m.l1At + 600), acc.id());
                    m.details.add(dd);
                }
                String nm = t.externalName();
                User b = buyers.get(nm);
                if (b == null) {
                    b = planted(key++, "P2P_ONLY", "foreign_details");
                    String[] p = nm.split(" ");
                    b.first = p[0];
                    b.sex = in.sexOfFirst.getOrDefault(p[0], p[0].endsWith("а") || p[0].endsWith("я") ? "f" : "m");
                    if (b.sex.equals("?")) b.sex = "m";
                    b.last = names.lastStarting(b.sex, p.length > 1 ? p[1].charAt(0) : 'К', rs.stream("people.buyer").at(b.key));
                    b.middle = Names.middle(b.sex, rs.stream("people.buyer").at(b.key));
                    b.registeredAt = Math.min(b.registeredAt, t.createdAt() - 5 * DAY);
                    b.l1At = b.registeredAt + 3_600;
                    b.testAt = Math.max(b.l1At, Defs.mskMidnight(Defs.LICENSE)) + 3_600;
                    b.details.clear();
                    Rng br = rs.stream("people.planted").at(b.key);
                    b.details.add(new User.Detail(b, banks.get(br.nextInt(banks.size())), mask(br), b.holder(), b.l1At + 600, 0));
                    buyers.put(nm, b);
                    all.add(b);
                }
                out.add(new People.Linked(People.LinkKind.DROPPER, t, b, m, b.details.getFirst(), dd));
            }
            all.add(m);
        }
        return out;
    }

    // ---------------------------------------------------------------- запись

    private void write(GenContext ctx, People p) throws IOException {
        TableSink users = ctx.sink("users");
        long now = this.now;
        for (User u : p.users) {
            String level = u.l2At > 0 && u.l2At < now ? "l2" : u.l1At > 0 && u.l1At < now ? "l1" : "none";
            users.add(u.id, u.kind.code, u.last, u.first, u.middle, u.org, u.sex, u.birth, u.cityId, u.registeredAt, level,
                    u.testAt == 0 ? null : u.testAt, u.qualifiedFrom, u.blockedAt == 0 ? null : u.blockedAt, u.blockReason);
        }
        ctx.close("users");
        // проверки: L1 (с повтором после отказа) и L2
        record Kyc(long at, long user, String level, Long decided, String result, String reason) {
        }
        List<Kyc> kyc = new ArrayList<>();
        String[] reasons1 = {"document_unreadable", "selfie_mismatch", "document_expired", "data_mismatch"};
        String[] reasons2 = {"address_unconfirmed", "source_of_funds"};
        for (User u : p.users) {
            Rng r = rs.stream("people.kyc").at(u.key);
            long sub = u.registeredAt + 60 + (long) Math.min(10 * DAY, r.exponential(3 * 3_600));
            if (u.l1At > 0) {
                if (u.l1At - sub > DAY + 600) {
                    long d1 = sub + 120 + r.nextInt(4 * 3_600);
                    kyc.add(new Kyc(sub, u.id, "l1", d1, "rejected", reasons1[r.nextInt(reasons1.length)]));
                    sub = Math.min(u.l1At - 60, d1 + 3_600 + r.nextInt((int) Math.max(1, u.l1At - d1 - 3_660)));
                }
                sub = Math.min(sub, u.l1At - 60);
                kyc.add(new Kyc(Math.max(u.registeredAt, sub), u.id, "l1", u.l1At, "approved", null));
            } else if (u.partner < 0 && r.chance(0.55)) {
                if (sub >= now) continue;
                long d1 = sub + 120 + r.nextInt(6 * 3_600);
                if (d1 >= now) kyc.add(new Kyc(sub, u.id, "l1", null, "pending", null));
                else kyc.add(new Kyc(sub, u.id, "l1", d1, "rejected", reasons1[r.nextInt(reasons1.length)]));
            }
            if (u.l2At > 0) {
                long s2 = u.l2At - 600 - r.nextInt(2 * 3_600);
                kyc.add(new Kyc(Math.max(u.l1At + 1, s2), u.id, "l2", u.l2At, "approved", null));
            } else if (u.l1At > 0 && u.seg == User.Segment.TRADER && r.chance(0.08)) {
                long s2 = u.l1At + (long) r.exponential(30 * DAY);
                if (s2 < now - DAY) kyc.add(new Kyc(s2, u.id, "l2", s2 + 3_600 + r.nextInt(2 * 86_400), "rejected",
                        reasons2[r.nextInt(2)]));
            }
        }
        kyc.sort(Comparator.comparingLong(Kyc::at).thenComparingLong(Kyc::user).thenComparing(Kyc::level));
        TableSink ks = ctx.sink("kyc_checks");
        long kid = 1;
        for (Kyc k : kyc) ks.add(kid++, k.user(), k.level(), k.at(), k.decided(), k.result(), k.reason());
        ctx.close("kyc_checks");
        // реквизиты: id — по моменту добавления
        List<User.Detail> ds = new ArrayList<>();
        for (User u : p.users) {
            for (User.Detail d : u.details) {
                Rng r = rs.stream("people.detail.remove").at(u.key, ds.size());
                if (u.kind == User.Kind.PERSON && u.bankClientId == 0 && !u.has("foreign_details") && r.chance(0.04)) {
                    long rem = d.addedAt + (long) r.exponential(200 * DAY);
                    if (rem < now) d.removedAt = rem;
                }
                ds.add(d);
            }
        }
        ds.sort(Comparator.comparingLong((User.Detail d) -> d.addedAt).thenComparingLong(d -> d.user.id)
                .thenComparing(d -> d.bank).thenComparing(d -> d.mask));
        TableSink bd = ctx.sink("bank_details");
        long did = 1;
        for (User.Detail d : ds) {
            d.id = did++;
            bd.add(d.id, d.user.id, d.bank, d.currency, d.mask, d.holder, d.addedAt, d.removedAt == 0 ? null : d.removedAt);
        }
        ctx.close("bank_details");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        PeopleChecks.run(ctx, ctx.get(People.KEY), report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("users", "kind", "person"), Aggregate.countEq("users", "kind", "merchant"),
                Aggregate.countEq("users", "kyc_level", "none"), Aggregate.countEq("kyc_checks", "result", "rejected"),
                Aggregate.distinct("bank_details", "bank_name"));
    }
}
