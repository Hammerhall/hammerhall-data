package io.hammerhall.data.bnk.people;

import io.hammerhall.data.bnk.BankInputs;
import io.hammerhall.data.bnk.BankInputs.AirPick;
import io.hammerhall.data.bnk.BankInputs.City;
import io.hammerhall.data.bnk.BankInputs.MoviePerson;
import io.hammerhall.data.bnk.BankInputs.StorePerson;
import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.model.Linked;
import io.hammerhall.data.bnk.model.Organization;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Модуль {@code people}: клиенты-люди четырнадцати банков. «Драупнир» — люди «Кременъ» (доля по
 * хешу), зрители Movie (совпавший с покупателем кода — тот же человек), первые пассажиры броней с документом RUS и свои
 * (≈ четверть). Иностранные банки — первые пассажиры с документом своей страны и свои. Id клиентов — по дню прихода.
 * Платежи связанных наборов — у тех же людей: «Кременъ» и билеты «Девяти миров» — у человека магазина, подписки
 * Movie и покупки «Вигрида» — у зрителя (и у человека магазина, если зритель — он же). Швы сопоставления малой долей:
 * «ё/е», опечатка в фамилии, переезд.
 */
public final class PeopleModule implements Module {
    public static final String NAME = "people";
    /** Своих клиентов иностранного банка в full (плюс пассажиры авиа). */
    public static final int FOREIGN_OWN_FULL = 12_000;
    /** Своих у «Драупнира» — доля всех клиентов банка. */
    public static final double HOME_OWN_SHARE = 0.25;
    /** Швы у людей из других наборов: «ё/е», опечатка в фамилии, переезд. */
    public static final double SEAM_YO = 0.010;
    public static final double SEAM_TYPO = 0.010;
    public static final double SEAM_MOVED = 0.006;

    /** Зарплата «на руки» в месяц — медиана по стране, в единицах валюты. */
    static final Map<String, Double> SALARY = Map.ofEntries(Map.entry("RUS", 85_000.0), Map.entry("USA", 4_800.0),
            Map.entry("GBR", 2_600.0), Map.entry("DEU", 3_000.0), Map.entry("FRA", 2_500.0), Map.entry("ITA", 1_900.0),
            Map.entry("ESP", 1_800.0), Map.entry("BRA", 3_800.0), Map.entry("CHN", 9_500.0), Map.entry("IND", 45_000.0),
            Map.entry("JPN", 300_000.0), Map.entry("KOR", 3_200_000.0), Map.entry("TUR", 38_000.0),
            Map.entry("ARE", 14_000.0));

    static final LocalDate EARLIEST = LocalDate.of(2008, 1, 1);
    /**
     * Платёж игры или лиги раньше этого возраста клиента (по дате рождения в банке; с запасом на приход в банк за месяц до
     * первого платежа) — не его картой, а родителей: в банк не идёт (клиент банка — с 16 лет).
     */
    static final int OWN_CARD_AGE = 16;

    /** Итоги для проверок и манифеста. */
    public record Stats(Map<String, Long> byOrigin, Map<Integer, Long> byBank, Map<String, Long> linked, long seams,
                        long sameBuyerViewer, long gamePlayers, long gameClients, long sportRuleFans, long sportUnique,
                        long sportAmbiguous, long sportMissing, long sportConflicts, long sportClients,
                        List<String> sportCityProblems, long minorDropped) {
    }

    public static final io.hammerhall.data.core.gen.Key<Stats> STATS = io.hammerhall.data.core.gen.Key.of("bnk.people.stats");

    private record Draft(Client c, String key) {
    }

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
        return List.of("clients");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(World.KEY);
        BankInputs.Loaded in = BankInputs.load(ctx.config());
        Names names = new Names(in.storeFirstNames, in.storeLastNames);
        Map<String, double[]> cityCum = new HashMap<>();
        for (Map.Entry<String, List<City>> e : in.citiesByCountry.entrySet()) {
            double[] c = new double[e.getValue().size()];
            double s = 0;
            for (int i = 0; i < c.length; i++) {
                s += Math.pow(e.getValue().get(i).population(), 0.9);
                c[i] = s;
            }
            cityCum.put(e.getKey(), c);
        }
        Period period = ctx.period();
        LocalDate from = period.from();
        LocalDate now = Period.localDate(period.nowEpoch(), Period.MOSCOW);
        List<Draft> drafts = new ArrayList<>();
        Bank home = w.bank(1);
        long minorDropped = 0;

        // «Драупнир»: люди «Кременъ» (с зрителями — тем же человеком)
        Map<Long, List<MoviePerson>> mergedViewers = new TreeMap<>();
        for (MoviePerson v : in.movie) if (v.customerId() != 0) mergedViewers.computeIfAbsent(v.customerId(), k -> new ArrayList<>()).add(v);
        for (StorePerson p : in.store) {
            String key = "sto:" + p.customerId();
            Rng r = rng(ctx, key);
            Client c = base(home, "store", p.sex(), r);
            c.firstName = p.firstName();
            c.lastName = p.lastName();
            c.middleName = Names.patronymic(c.sex, r);
            c.birthDate = birth(p.birthYear(), r);
            c.cityId = p.cityId() != 0 ? p.cityId() : city(in, cityCum, "RUS", r);
            c.stoCustomerId = p.customerId();
            c.linked.addAll(in.storeLinked.getOrDefault(p.customerId(), List.of()));
            c.linked.addAll(in.sportLinked.getOrDefault(p.customerId(), List.of()));
            for (MoviePerson v : mergedViewers.getOrDefault(p.customerId(), List.of())) {
                if (c.movUserId == 0) c.movUserId = v.userId();
                c.linked.addAll(in.movieLinked.getOrDefault(v.userId(), List.of()));
                c.linked.addAll(in.gameLinked.getOrDefault(v.userId(), List.of()));
            }
            c.linked.sort(BankInputs.LINKED_ORDER);
            minorDropped += dropMinor(c);
            joinedNear(c, Period.localDate(p.registeredAt(), Period.MOSCOW), from, now, r);
            drafts.add(new Draft(c, key));
        }
        // зрители Movie (не покупатели кодов)
        for (MoviePerson v : in.movie) {
            if (v.customerId() != 0) continue;
            String key = "mov:" + v.userId();
            Rng r = rng(ctx, key);
            Client c = base(home, "movie", v.sex(), r);
            String dn = v.displayName();
            String[] parts = dn.split(" ");
            if (parts.length == 2 && parts[1].length() == 2 && parts[1].endsWith(".") && Character.isUpperCase(parts[0].charAt(0))
                    && isCyrillic(parts[0])) {
                c.firstName = parts[0];
                c.lastName = names.ruLastStarting(c.sex, parts[1].charAt(0), r);
            } else {
                c.firstName = names.ruFirst(c.sex, r);
                c.lastName = names.ruLast(c.sex, r);
            }
            c.middleName = Names.patronymic(c.sex, r);
            c.birthDate = birth(v.birthYear(), r);
            c.cityId = v.cityId() != 0 && in.cities.containsKey(v.cityId()) ? v.cityId() : city(in, cityCum, "RUS", r);
            c.movUserId = v.userId();
            c.linked.addAll(in.movieLinked.getOrDefault(v.userId(), List.of()));
            c.linked.addAll(in.gameLinked.getOrDefault(v.userId(), List.of()));
            c.linked.sort(BankInputs.LINKED_ORDER);
            minorDropped += dropMinor(c);
            joinedNear(c, Period.localDate(v.registeredAt(), Period.MOSCOW), from, now, r);
            drafts.add(new Draft(c, key));
        }
        // пассажиры авиа — клиенты банка страны документа
        for (Bank b : w.banks()) {
            for (AirPick a : in.air.getOrDefault(b.country(), List.of())) {
                String key = "air:" + a.bookRef();
                Rng r = rng(ctx, key);
                String[] nm = splitName(a.name());
                String sex = b.home() ? names.ruSexOfLatin(nm[0], nm[1]) : names.sexOf(b.country(), nm[0], r);
                Client c = base(b, "air", sex, r);
                if (b.home()) {
                    c.firstName = names.ruFromLatin(nm[0], sex, false);
                    c.lastName = names.ruFromLatin(nm[1], sex, true);
                    c.middleName = Names.patronymic(sex, r);
                } else {
                    c.firstName = nm[0];
                    c.lastName = nm[1];
                }
                c.birthDate = birth(2026 - age(r), r);
                City city = in.cities.get(a.cityId());
                c.cityId = city != null && city.country().equals(b.country()) ? city.id() : city(in, cityCum, b.country(), r);
                c.airBookRef = a.bookRef();
                c.linked.add(new Linked("air", "pay", "card", true, a.at(), a.amount(), a.bookRef()));
                LocalDate booked = Period.localDate(a.at(), Period.MOSCOW);
                // плательщик брони — взрослый клиент банка на день брони (иначе приход «поднимется» к 18 годам и
                // окажется позже оплаты)
                if (c.birthDate.plusYears(18).isAfter(booked.minusDays(31))) {
                    c.birthDate = birth(booked.getYear() - 19 - r.nextInt(40), r);
                }
                c.joined = clampJoin(booked.minusDays(30 + r.nextInt(3000)), c);
                if (c.joined.isAfter(booked)) c.joined = booked.minusDays(1);
                drafts.add(new Draft(c, key));
            }
        }
        // свои: у «Драупнира» — четверть банка, у иностранных — по FOREIGN_OWN_FULL × масштаб
        long homeLinked = drafts.stream().filter(d -> d.c().bankId == 1).count();
        int homeOwn = (int) Math.round(homeLinked * HOME_OWN_SHARE / (1 - HOME_OWN_SHARE));
        for (Bank b : w.banks()) {
            int n = b.home() ? homeOwn : (int) Math.round(FOREIGN_OWN_FULL * ctx.profile().scale());
            for (int i = 0; i < n; i++) {
                String key = "own:" + b.id() + ":" + i;
                Rng r = rng(ctx, key);
                String sex = r.chance(0.52) ? "f" : "m";
                Client c = base(b, "own", sex, r);
                if (b.home()) {
                    c.firstName = names.ruFirst(sex, r);
                    c.lastName = names.ruLast(sex, r);
                    c.middleName = Names.patronymic(sex, r);
                } else {
                    c.firstName = names.foreignFirst(b.country(), sex, r);
                    c.lastName = names.foreignLast(b.country(), r);
                }
                c.birthDate = birth(2026 - age(r), r);
                c.cityId = city(in, cityCum, b.country(), r);
                if (r.chance(0.78)) c.joined = from.minusDays(1 + r.nextInt(3650));
                else c.joined = from.plusDays(r.nextInt((int) Math.max(1, ChronoUnit.DAYS.between(from, now) - 60)));
                c.joined = clampJoin(c.joined, c);
                drafts.add(new Draft(c, key));
            }
        }

        // общее: ушёл, роль, работодатель, зарплата, активность, канал, пояс
        for (Draft d : drafts) {
            Client c = d.c();
            Bank b = w.bank(c.bankId);
            Rng r = ctx.stream("bnk.people.life").at(RandomStreams.fnv64(d.key()));
            leave(c, from, now, r);
            double primary = b.home() ? (c.origin.equals("own") ? 0.68 : 0.55) : 0.75;
            c.role = r.chance(primary) ? "primary" : "secondary";
            if (c.role.equals("primary")) {
                Organization o = w.employer(b.country(), c.cityId, r);
                c.employerId = o.id();
                int a = 2026 - c.birthDate.getYear();
                double ageK = a < 25 ? 0.7 : a < 35 ? 0.95 : a < 55 ? 1.1 : a < 65 ? 0.9 : 0.75;
                double v = r.logNormal(SALARY.get(b.country()) * ageK, 0.45);
                long units = Math.round(v);
                if (World.wholeUnits(b.currency())) units = Math.round(v / 1000.0) * 1000;
                else if (units > 1000) units = Math.round(v / 10.0) * 10;
                c.salary = units * 100;
            }
            c.activity = r.chance(0.05) ? 0.05 : Math.max(0.1, Math.min(3.0, r.logNormal(1.0, 0.55)));
            c.channel = channel(c, r);
            City city = in.cities.get(c.cityId);
            c.zone = city != null && city.zone() != null && !city.zone().isEmpty() ? city.zone() : b.zone();
        }

        // id — по дню прихода (при равном — по хешу ключа человека)
        RandomStreams.Stream order = ctx.stream("bnk.people.order");
        drafts.sort(Comparator.comparing((Draft d) -> d.c().joined)
                .thenComparingLong(d -> order.hash(RandomStreams.fnv64(d.key())))
                .thenComparing(Draft::key));
        List<Client> out = new ArrayList<>(drafts.size());
        long id = 1;
        for (Draft d : drafts) {
            d.c().id = id++;
            out.add(d.c());
        }

        // швы сопоставления — только у людей из других наборов
        long seams = 0;
        for (Draft d : drafts) {
            Client c = d.c();
            if (c.origin.equals("own")) continue;
            Rng r = ctx.stream("bnk.people.seam").at(RandomStreams.fnv64(d.key()));
            double u = r.nextDouble();
            if (u < SEAM_YO) {
                String y = Names.yo(c.lastName, r);
                if (y != null) {
                    c.lastName = y;
                } else {
                    y = Names.yo(c.firstName, r);
                    if (y != null) c.firstName = y;
                }
                if (y != null) {
                    ctx.planted().add("bnk.seam.yo", c.id);
                    seams++;
                }
            } else if (u < SEAM_YO + SEAM_TYPO) {
                c.lastName = Names.typo(c.lastName, r);
                ctx.planted().add("bnk.seam.typo", c.id);
                seams++;
            } else if (u < SEAM_YO + SEAM_TYPO + SEAM_MOVED) {
                long old = c.cityId;
                String country = w.bank(c.bankId).country();
                for (int k = 0; k < 5 && c.cityId == old; k++) c.cityId = city(in, cityCum, country, r);
                if (c.cityId != old) {
                    City city = in.cities.get(c.cityId);
                    if (city != null && city.zone() != null && !city.zone().isEmpty()) c.zone = city.zone();
                    ctx.planted().add("bnk.seam.moved", c.id);
                    seams++;
                }
            }
        }

        TableSink sink = ctx.streamSink("clients");
        for (Client c : out) {
            sink.add(c.id, c.bankId, c.lastName, c.firstName, c.middleName, c.sex, c.birthDate, c.cityId, c.channel,
                    c.role, c.employerId == 0 ? null : c.employerId, c.joined, c.left);
        }
        ctx.close("clients");
        ctx.put(People.KEY, new People(out));

        Map<String, Long> byOrigin = new TreeMap<>();
        Map<Integer, Long> byBank = new TreeMap<>();
        Map<String, Long> linked = new TreeMap<>();
        for (Client c : out) {
            byOrigin.merge(c.origin, 1L, Long::sum);
            byBank.merge(c.bankId, 1L, Long::sum);
            for (Linked l : c.linked) linked.merge(l.source() + "." + l.kind() + "." + l.method() + (l.ok() ? "" : ".failed"), 1L, Long::sum);
        }
        long gameClients = out.stream().filter(c -> c.linked.stream().anyMatch(x -> x.source().equals("game"))).count();
        long sportClients = out.stream().filter(c -> c.linked.stream().anyMatch(x -> x.source().equals("sport"))).count();
        ctx.put(STATS, new Stats(byOrigin, byBank, linked, seams, in.sameBuyerViewer, in.gamePlayers, gameClients,
                in.sportRuleFans, in.sportUnique, in.sportAmbiguous, in.sportMissing, in.sportConflicts, sportClients,
                List.copyOf(in.sportCityProblems), minorDropped));
        long both = out.stream().filter(c -> c.stoCustomerId != 0 && c.movUserId != 0).count();
        ctx.log("people: клиентов " + out.size() + " по происхождению " + byOrigin + ", по банкам " + byBank
                + ", покупатель кода = зритель " + both + ", связанных платежей " + linked + ", швов " + seams);
        ctx.log("people: «Вигрид» — учётных записей зрителей банка " + in.gamePlayers + ", клиентов с покупками "
                + gameClients + "; «Девять миров» — клиентов-болельщиков по правилу " + in.sportRuleFans
                + ", найдены однозначно " + in.sportUnique + ", тёзки " + in.sportAmbiguous + ", не найдены "
                + in.sportMissing + ", клиентов с заказами " + sportClients + "; платежей игры и лиги до "
                + OWN_CARD_AGE + " лет — не в банке " + minorDropped);
    }

    /**
     * Убирает платежи игры и лиги, оплаченные до {@link #OWN_CARD_AGE} лет клиента (с запасом 31 день), вместе с их
     * возвратами; возвращает, сколько убрано.
     */
    static int dropMinor(Client c) {
        LocalDate own = c.birthDate.plusYears(OWN_CARD_AGE).plusDays(31);
        java.util.Set<String> minor = new java.util.HashSet<>();
        for (Linked l : c.linked) {
            if ((l.source().equals("game") || l.source().equals("sport")) && l.kind().equals("pay")
                    && Period.localDate(l.at(), Period.MOSCOW).isBefore(own)) {
                minor.add(l.source() + "/" + l.reference());
            }
        }
        if (minor.isEmpty()) return 0;
        int before = c.linked.size();
        c.linked.removeIf(l -> minor.contains(l.source() + "/" + l.reference()));
        return before - c.linked.size();
    }

    private static Rng rng(GenContext ctx, String key) {
        return ctx.stream("bnk.people.attr").at(RandomStreams.fnv64(key));
    }

    private static Client base(Bank b, String origin, String sex, Rng r) {
        Client c = new Client();
        c.bankId = b.id();
        c.origin = origin;
        c.sex = sex;
        c.zone = b.zone();
        return c;
    }

    static boolean isCyrillic(String s) {
        for (int i = 0; i < s.length(); i++) {
            Character.UnicodeBlock ub = Character.UnicodeBlock.of(s.charAt(i));
            if (ub != Character.UnicodeBlock.CYRILLIC) return false;
        }
        return !s.isEmpty();
    }

    /** «Имя Фамилия» → [имя, фамилия]; фамилия из двух слов («De Luca», «Al Mansouri») — целиком. */
    static String[] splitName(String full) {
        int sp = full.indexOf(' ');
        if (sp < 0) return new String[]{full, full};
        return new String[]{full.substring(0, sp), full.substring(sp + 1)};
    }

    /** Возраст на 2026 год: 19–80, чаще 28–50. */
    static int age(Rng r) {
        double a = r.gaussianClamped(40, 13, 19, 80);
        return (int) Math.round(a);
    }

    static LocalDate birth(int year, Rng r) {
        return LocalDate.of(year, 1, 1).plusDays(r.nextInt(365));
    }

    /** Пришёл не раньше 18 лет и не раньше {@link #EARLIEST}. */
    static LocalDate clampJoin(LocalDate joined, Client c) {
        LocalDate adult = c.birthDate.plusYears(18);
        if (joined.isBefore(adult)) joined = adult;
        if (joined.isBefore(EARLIEST)) joined = EARLIEST;
        return joined;
    }

    /** Пришёл около регистрации в магазине или кинотеатре (обычно раньше), но не позже первого связанного платежа. */
    static void joinedNear(Client c, LocalDate registered, LocalDate from, LocalDate now, Rng r) {
        LocalDate j = r.chance(0.8) ? registered.minusDays(r.nextInt(2200)) : registered.plusDays(r.nextInt(400));
        j = clampJoin(j, c);
        if (!c.linked.isEmpty()) {
            LocalDate first = Period.localDate(c.linked.getFirst().at(), Period.MOSCOW).minusDays(1 + r.nextInt(30));
            if (j.isAfter(first)) j = first;
            if (j.isBefore(c.birthDate.plusYears(18))) {
                // человек моложе: банк — с первого платежа
                j = first;
            }
        }
        if (!j.isBefore(now)) j = now.minusDays(30 + r.nextInt(300));
        c.joined = j;
    }

    /** Ушёл (≈ 4 %): после последнего связанного платежа и не раньше года после прихода. */
    static void leave(Client c, LocalDate from, LocalDate now, Rng r) {
        if (!r.chance(0.04)) return;
        LocalDate earliest = c.joined.plusDays(365);
        if (earliest.isBefore(from.plusDays(60))) earliest = from.plusDays(60);
        if (!c.linked.isEmpty()) {
            LocalDate last = Period.localDate(c.linked.getLast().at(), Period.MOSCOW).plusDays(30);
            if (last.isAfter(earliest)) earliest = last;
        }
        LocalDate left = earliest.plusDays(r.nextInt(300));
        if (left.isBefore(now.minusDays(14))) c.left = left;
    }

    static String channel(Client c, Rng r) {
        if (c.role.equals("primary") && r.chance(0.25)) return "salary_project";
        int year = c.joined.getYear();
        double office = year < 2016 ? 0.6 : year < 2021 ? 0.35 : 0.2;
        double app = year < 2016 ? 0.1 : year < 2021 ? 0.3 : 0.45;
        double web = 0.2;
        double partner = c.origin.equals("store") || c.origin.equals("movie") ? 0.25 : 0.1;
        String[] k = {"office", "app", "web", "partner"};
        return k[r.weighted(new double[]{office, app, web, partner})];
    }

    /** Город страны по населению (вес — население^0.9). */
    static long city(BankInputs.Loaded in, Map<String, double[]> cum, String country, Rng r) {
        List<City> cs = in.citiesByCountry.get(country);
        double[] c = cum.get(country);
        if (cs == null || cs.isEmpty()) return 0;
        double x = r.nextDouble() * c[c.length - 1];
        int lo = 0;
        int hi = c.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (c[mid] > x) hi = mid;
            else lo = mid + 1;
        }
        return cs.get(lo).id();
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        List<Client> cs = ctx.get(People.KEY).clients();
        List<String> bad = new ArrayList<>();
        LocalDate now = Period.localDate(ctx.period().nowEpoch(), Period.MOSCOW);
        for (Client c : cs) {
            if (c.joined.isBefore(c.birthDate.plusYears(16))) bad.add(c.id + ": пришёл до 16 лет");
            if (c.left != null && !c.left.isAfter(c.joined)) bad.add(c.id + ": ушёл не позже прихода");
            if (!c.joined.isBefore(now)) bad.add(c.id + ": пришёл после «сейчас»");
            if (!c.linked.isEmpty()) {
                LocalDate first = Period.localDate(c.linked.getFirst().at(), Period.MOSCOW);
                if (c.joined.isAfter(first)) bad.add(c.id + ": связанный платёж раньше прихода");
                if (c.left != null && !Period.localDate(c.linked.getLast().at(), Period.MOSCOW).isBefore(c.left)) {
                    bad.add(c.id + ": связанный платёж после ухода");
                }
            }
            if ((c.bankId == 1) != (c.middleName != null)) bad.add(c.id + ": отчество не по банку");
            if (c.cityId == 0) bad.add(c.id + ": нет города");
            if (bad.size() > 20) break;
        }
        report.expectNone("people: даты прихода, ухода и связанных платежей, отчество, город", bad,
                "клиентов " + cs.size());
        Stats s = ctx.get(STATS);
        report.expect("people: зрители-активаторы, совпавшие с покупателем кода, — тем же клиентом",
                s.sameBuyerViewer() > 0, "совпадений во входах " + s.sameBuyerViewer());
        report.expect("people: «Вигрид» — покупки учётных записей, привязанных к зрителям банка, у тех же клиентов",
                s.gamePlayers() > 0,
                "учётных записей " + s.gamePlayers() + ", клиентов с покупками " + s.gameClients()
                        + "; платежей игры и лиги до " + OWN_CARD_AGE + " лет клиента (картой родителей) — не в банке "
                        + s.minorDropped());
        List<String> sport = new ArrayList<>(s.sportCityProblems());
        if (s.sportMissing() > 0) sport.add("болельщик по правилу не найден среди болельщиков: " + s.sportMissing());
        if (s.sportConflicts() > 0) sport.add("один болельщик найден двоим: " + s.sportConflicts());
        report.expectNone("people: «Девять миров» — клиент «Кременъ» в банке, болельщик по правилу, найден среди болельщиков; "
                        + "связан только однозначный", sport,
                "по правилу " + s.sportRuleFans() + ", однозначно " + s.sportUnique() + " (с заказами в окне "
                        + s.sportClients() + "), тёзки — не связаны " + s.sportAmbiguous());
    }
}
