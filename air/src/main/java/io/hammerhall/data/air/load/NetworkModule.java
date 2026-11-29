package io.hammerhall.data.air.load;

import io.hammerhall.data.air.dump.DumpScan;
import io.hammerhall.data.air.dump.DumpSource;
import io.hammerhall.data.air.dump.PgValues;
import io.hammerhall.data.air.select.Network;
import io.hammerhall.data.air.select.Selection;
import io.hammerhall.data.air.world.AirportCountries;
import io.hammerhall.data.air.world.Markets;
import io.hammerhall.data.air.world.World;
import io.hammerhall.data.air.world.WorldSource;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Сеть: рынки, аэропорты, самолёты, места, маршруты, рейсы — из выгрузки целиком (справочник аэропортов — без
 * {@link #EXCLUDED_AIRPORTS}; у аэропорта — ещё страна, рынок и город набора «Мир»); затем отбор броней
 * ({@link Selection}) — он нужен модулю продаж.
 */
public final class NetworkModule implements Module {
    /** Отбор броней — для модуля продаж и манифеста. */
    public static final Key<Selection> SELECTION = Key.of("air.selection");
    /** Счёт стран, рынков и городов аэропортов — для манифеста. */
    public static final Key<Places> PLACES = Key.of("air.places");

    /**
     * Справочник аэропортов — без аэропортов стран, регионов и городов, которых нет в наборе «Мир»; в сеть маршрутов
     * они не входят (рейсы и брони это не задевает).
     */
    public static final List<String> EXCLUDED_AIRPORTS = List.of("CMJ", "CYI", "EUN", "GIB", "GIL", "GNI", "GZA",
            "HCN", "HSZ", "HUN", "IXJ", "IXL", "KDU", "KHC", "KHH", "KNH", "KYD", "LZN", "MFG", "MFK", "MPN", "MZG", "PIF",
            "PRN", "PSY", "RAZ", "RMQ", "SIP", "SMW", "SUI", "SXR", "TNN", "TPE", "TSA", "TTT", "TXG", "UKS", "VIL",
            "WOT", "XJM");

    /**
     * Счёт по аэропортам справочника: всего, с кодом страны «Мира», с рынком; город — по названию, ближайший, нет;
     * в сети маршрутов — аэропортов, стран (по коду страны) и по рынкам, без рынка.
     */
    public record Places(long airports, long withCountry, long withMarket, long cityByName, long cityNearest,
                         long noCity, long network, long networkCountries, Map<String, Long> networkByMarket,
                         long networkWithoutMarket) {
    }

    private final DumpSource source;
    private final WorldSource world;
    private long flightsWithoutRoute = -1, flightsOutsidePeriod, routeOverlaps;
    private final List<String> examples = new ArrayList<>();
    private final List<String> noCountry = new ArrayList<>(), countryConflicts = new ArrayList<>();
    private long cityTooFar, withoutCountryCode;

    public NetworkModule(DumpSource source, WorldSource world) {
        this.source = source;
        this.world = world;
    }

    @Override
    public String name() {
        return "network";
    }

    @Override
    public List<String> tables() {
        return List.of("markets", "airports", "airplanes", "seats", "routes", "flights");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        DumpScan scan = source.scan(ctx.config());
        World w = world.load(ctx.config().input("cities"), ctx.config().input("countries"));
        Map<String, Network.Airport> airports = new LinkedHashMap<>();
        Map<String, String> iso3 = new HashMap<>(), markets = new HashMap<>();
        List<Network.Route> routes = new ArrayList<>();
        List<Network.Flight> flights = new ArrayList<>();

        TableSink s = ctx.sink("markets");
        for (Markets.Market m : Markets.ALL) s.add(m.code(), m.nameEn(), m.nameRu());
        ctx.close("markets");

        s = ctx.sink("airports");
        Set<String> excluded = new HashSet<>(EXCLUDED_AIRPORTS);
        Map<String, String> code2ByCountry = new HashMap<>(), countryByCode2 = new HashMap<>();
        long withCountry = 0, withMarket = 0, byName = 0, nearest = 0, none = 0;
        for (String[] r : scan.small.get("airports_data")) {
            if (excluded.contains(r[0])) continue;
            String cityEn = PgValues.jsonString(r[2], "en"), cityRu = PgValues.jsonString(r[2], "ru");
            String countryEn = PgValues.jsonString(r[3], "en");
            String lonText = PgValues.pointPart(r[4], 1), latText = PgValues.pointPart(r[4], 2);
            String code2 = AirportCountries.of(r[0]);
            if (code2 == null) {
                withoutCountryCode++;
                if (noCountry.size() < 20) noCountry.add(r[0] + " (" + countryEn + ")");
            } else {
                String c1 = code2ByCountry.putIfAbsent(countryEn, code2), c2 = countryByCode2.putIfAbsent(code2, countryEn);
                if ((c1 != null && !c1.equals(code2)) || (c2 != null && !c2.equals(countryEn))) {
                    countryConflicts.add(r[0] + ": " + countryEn + " — " + code2 + " (у страны уже " + c1 + ", у кода — " + c2 + ")");
                }
            }
            World.Country wc = w.country(code2);
            String market = Markets.of(wc);
            World.City city = wc == null ? null : w.city(wc.code(), Double.parseDouble(latText), Double.parseDouble(lonText),
                    cityEn, cityRu);
            BigDecimal km = city == null ? null : new BigDecimal(city.km()).setScale(1, RoundingMode.HALF_EVEN);
            if (city != null && city.km() > World.MAX_KM) cityTooFar++;
            if (wc != null) withCountry++;
            if (market != null) withMarket++;
            if (city == null) none++;
            else if (city.how() == World.How.NAME) byName++;
            else nearest++;
            s.add(r[0], PgValues.jsonString(r[1], "en"), PgValues.jsonString(r[1], "ru"), cityEn, cityRu,
                    countryEn, PgValues.jsonString(r[3], "ru"),
                    PgValues.decimalAsIs(lonText, 6), PgValues.decimalAsIs(latText, 6), r[5],
                    wc == null ? null : wc.code(), market, city == null ? null : city.id(), km);
            airports.put(r[0], new Network.Airport(r[0], countryEn, wc == null ? null : wc.code(),
                    wc == null ? null : wc.region(), r[5]));
            if (wc != null) iso3.put(r[0], wc.code());
            if (market != null) markets.put(r[0], market);
        }
        ctx.close("airports");

        s = ctx.sink("airplanes");
        for (String[] r : scan.small.get("airplanes_data")) {
            s.add(r[0], PgValues.jsonString(r[1], "en"), PgValues.jsonString(r[1], "ru"), PgValues.intAsIs(r[2]),
                    PgValues.intAsIs(r[3]));
        }
        ctx.close("airplanes");

        s = ctx.sink("seats");
        for (String[] r : scan.small.get("seats")) s.add(r[0], r[1], r[2]);
        ctx.close("seats");

        s = ctx.sink("routes");
        for (String[] r : scan.small.get("routes")) {
            long from = PgValues.rangeBound(r[1], 1), to = PgValues.rangeBound(r[1], 2);
            s.add(r[0], from, to, r[2], r[3], r[4], PgValues.trim(r[5], "{}"), r[6], PgValues.durationMinutes(r[7]));
            routes.add(new Network.Route(r[0], from, to, r[2]));
        }
        ctx.close("routes");

        s = ctx.sink("flights");
        for (String[] r : scan.small.get("flights")) {
            int id = Integer.parseInt(r[0]);
            long dep = PgValues.epoch(r[3]);
            s.add(id, r[1], r[2], dep, PgValues.epoch(r[4]), PgValues.epoch(r[5]), PgValues.epoch(r[6]));
            flights.add(new Network.Flight(id, r[1], dep));
            if (!ctx.period().contains(dep)) flightsOutsidePeriod++;
        }
        ctx.close("flights");
        overlaps(routes);

        // аэропорты сети — те, что есть в маршрутах (вылет или прилёт)
        Set<String> inRoutes = new TreeSet<>();
        for (String[] r : scan.small.get("routes")) {
            inRoutes.add(r[2]);
            inRoutes.add(r[3]);
        }
        Set<String> netCountries = new TreeSet<>();
        Map<String, Long> netByMarket = new TreeMap<>();
        long netNoMarket = 0;
        for (String code : inRoutes) {
            Network.Airport a = airports.get(code);
            if (a == null) continue;
            if (iso3.containsKey(code)) netCountries.add(iso3.get(code));
            String market = markets.get(code);
            if (market == null) netNoMarket++;
            else netByMarket.merge(market, 1L, Long::sum);
        }
        Map<String, Long> byMarketOrdered = new LinkedHashMap<>();
        for (Markets.Market m : Markets.ALL) byMarketOrdered.put(m.code(), netByMarket.getOrDefault(m.code(), 0L));
        Places places = new Places(airports.size(), withCountry, withMarket, byName, nearest, none, inRoutes.size(),
                netCountries.size(), byMarketOrdered, netNoMarket);
        ctx.put(PLACES, places);
        ctx.log("аэропорты: " + airports.size() + ", с кодом страны «Мира» " + withCountry + ", с рынком " + withMarket
                + "; город «Мира» — по названию " + byName + ", ближайший " + nearest + ", нет в " + (int) World.MAX_KM
                + " км " + none + "; в сети маршрутов " + inRoutes.size() + " аэропортов в " + netCountries.size()
                + " странах, по рынкам " + byMarketOrdered + ", без рынка " + netNoMarket);
        ctx.log("сеть: аэропортов " + airports.size() + ", маршрутов (версий) " + routes.size() + ", рейсов " + flights.size());
        Network net = new Network(airports, routes, flights);
        Selection sel = Selection.compute(net, scan.bookCodes, scan.ticketCode, scan.ticketBook, scan.segmentTicket,
                scan.segmentFlight, ctx.profile().scale(), ctx.stream("air.small"), ctx::log);
        scan.releaseKeys();
        flightsWithoutRoute = sel.stats().flightsWithoutRoute();
        ctx.put(SELECTION, sel);
    }

    /** Версии одного маршрута не пересекаются (в источнике — ограничение EXCLUDE). */
    private void overlaps(List<Network.Route> routes) {
        List<Network.Route> sorted = new ArrayList<>(routes);
        sorted.sort((a, b) -> a.routeNo().equals(b.routeNo()) ? Long.compare(a.validFrom(), b.validFrom())
                : a.routeNo().compareTo(b.routeNo()));
        for (int i = 1; i < sorted.size(); i++) {
            Network.Route p = sorted.get(i - 1), r = sorted.get(i);
            if (p.routeNo().equals(r.routeNo()) && r.validFrom() < p.validTo()) {
                routeOverlaps++;
                if (examples.size() < 5) examples.add(r.routeNo() + " с " + r.validFrom());
            }
        }
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        report.expectNone("аэропорты: у каждого — код страны справочника генератора", withoutCountryCode, noCountry,
                "у всех");
        report.expectNone("аэропорты: у страны выгрузки — один код страны, у кода — одна страна", countryConflicts.size(),
                countryConflicts, "без расхождений");
        report.expectNone("аэропорты: город «Мира» — не дальше " + (int) World.MAX_KM + " км", cityTooFar, List.of(),
                "все не дальше");
        report.expectNone("маршруты: версии одного маршрута не пересекаются", routeOverlaps, examples, "пересечений нет");
        report.expectNone("рейсы: у каждого рейса есть версия маршрута на плановый вылет", flightsWithoutRoute,
                List.of(), "у всех");
        report.expectNone("рейсы: плановый вылет — в окне " + ctx.period().from() + " … " + ctx.period().to(),
                flightsOutsidePeriod, List.of(), "все в окне");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(
                Aggregate.distinct("airports", "country_en"),
                Aggregate.distinct("airports", "country_code"),
                Aggregate.distinct("airports", "city_id"),
                Aggregate.countEq("airports", "market", "EUR"),
                Aggregate.sum("airports", "city_km"),
                Aggregate.distinct("airports", "timezone"),
                Aggregate.distinct("routes", "route_no"),
                Aggregate.distinct("routes", "departure_airport"),
                Aggregate.min("routes", "valid_from"), Aggregate.max("routes", "valid_to"),
                Aggregate.sum("routes", "duration_min"),
                Aggregate.countEq("seats", "fare_conditions", "Business"),
                Aggregate.min("flights", "scheduled_departure"), Aggregate.max("flights", "scheduled_departure"),
                Aggregate.countEq("flights", "status", "Arrived"),
                Aggregate.countEq("flights", "status", "Cancelled"),
                Aggregate.countEq("flights", "status", "Scheduled"),
                Aggregate.sum("flights", "actual_arrival"));
    }
}
