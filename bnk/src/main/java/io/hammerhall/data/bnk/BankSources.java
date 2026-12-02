package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankPopulation.City;
import io.hammerhall.data.bnk.BankPopulation.Person;
import io.hammerhall.data.bnk.BankPopulation.Profile;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

final class BankSources {
    private static final BankCatalog.Bank RU = BankCatalog.DRAUPNIR;
    private static final String WORLD = "id\tname\tname_ru\tcountry_code\tdistrict\tpopulation"
            + "\tlatitude\tlongitude\ttimezone";
    private static final String AIRPORTS = "airport_code\tname_en\tname_ru\tcity_en\tcity_ru\tcountry_en\tcountry_ru"
            + "\tlongitude\tlatitude\ttimezone\tcountry_code\tmarket\tcity_id\tcity_km";
    private static final String STORE_CITIES = "id\tname_ru\tname_en\tregion_ru\tregion_en\tfederal_district\tlat\tlon"
            + "\ttimezone\tpopulation\tairport_code";
    private static final String CODES = "id\tcode\torder_id\tline_no\tcustomer_id\tkind\tplan_code\tmonths\tpromo_id"
            + "\tissued_at\tvalid_to\tcancelled_at";
    private static final String ACTIVATIONS = "id\tcode\tuser_id\tactivated_at\tmonths\tsubscription_id\tdevice_id";
    private static final String TICKETS = "ticket_no\tbook_ref\tpassenger_id\tpassenger_name\toutbound";
    private static final Comparator<City> CITY_ORDER = Comparator.comparingLong(City::population).reversed().thenComparingInt(City::id);

    private record Shopper(String first, String last, Profile profile) {
    }
    private record Gift(long customerId, long issued, long validTo, Long cancelledAt) {
    }
    private record Ticket(String number, String document, String name) {
    }
    private record Flyer(String key, String name, City city) {
    }

    private final GenContext ctx;
    private final BankPopulation population = new BankPopulation();
    private final Map<Integer, City> cities = new HashMap<>();
    private final Map<String, City> airportCities = new HashMap<>();
    private final Map<String, BankCatalog.Bank> countries = new HashMap<>();
    private final long until;

    BankSources(GenContext ctx, long until) {
        this.ctx = ctx;
        this.until = until;
        for (BankCatalog.Bank bank : BankCatalog.BANKS) countries.put(bank.country(), bank);
    }

    BankPopulation load() throws IOException {
        geography();
        commerce();
        aviation();
        return population;
    }

    private void geography() throws IOException {
        Map<String, BankCatalog.Bank> alpha3 = new HashMap<>();
        Map<BankCatalog.Bank, List<City>> byBank = new HashMap<>();
        for (BankCatalog.Bank bank : BankCatalog.BANKS) {
            alpha3.put(Locale.of("", bank.country()).getISO3Country(), bank);
            byBank.put(bank, new ArrayList<>());
        }
        BankInput.read(ctx.config().input("world"), WORLD, f -> {
            BankCatalog.Bank bank = alpha3.get(f[3]);
            if (bank == null || f[8].isEmpty()) return;
            long population = f[5].isEmpty() ? 0 : Long.parseLong(f[5]);
            City city = new City(Integer.parseInt(f[0]), bank.country(), population, ZoneId.of(f[8]));
            cities.put(city.id(), city);
            byBank.get(bank).add(city);
        });
        for (BankCatalog.Bank bank : BankCatalog.BANKS) {
            List<City> places = byBank.get(bank).stream().sorted(CITY_ORDER).limit(24).toList();
            if (places.isEmpty()) throw new IllegalArgumentException("World не содержит города: " + bank.country());
            population.citiesByBank.put(bank, places);
        }
        BankInput.read(ctx.config().input("airports"), AIRPORTS, f -> {
            if (!f[12].isEmpty()) {
                City city = cities.get(Integer.parseInt(f[12]));
                if (city != null) airportCities.put(f[0], city);
            }
        });
    }

    private void commerce() throws IOException {
        Map<Integer, City> storeCities = new HashMap<>();
        BankInput.read(ctx.config().input("store_cities"), STORE_CITIES, f -> {
            City city = airportCities.get(f[10]);
            if (city != null && city.country().equals("RU")) storeCities.put(Integer.parseInt(f[0]), city);
        });
        Map<Long, Shopper> shoppers = new HashMap<>();
        Map<String, List<String>> surnames = new HashMap<>();
        Map<Long, Person> storeClients = new HashMap<>();
        RandomStreams.Stream storeSelection = ctx.stream("bank.store");
        BankInput.read(ctx.config().input("store_customers"), StorePayments.CUSTOMERS, f -> {
            if (!f[8].equals("f") || Long.parseLong(f[5]) >= until) return;
            long id = Long.parseLong(f[0]);
            City city = storeCities.getOrDefault(Integer.parseInt(f[6]), population.city(RU, storeSelection.at(id)));
            Profile profile = new Profile(f[1] + " " + f[2], f[3], Integer.parseInt(f[4]), city);
            shoppers.put(id, new Shopper(f[1], f[2], profile));
            surnames.computeIfAbsent(profile.gender() + normalized(f[2].substring(0, 1)), key -> new ArrayList<>())
                    .add(f[2]);
            if (storeSelection.unit(id) < 0.08) storeClients.put(id, population.add(RU, storeProfile(profile, id)));
        });

        Map<String, Gift> codes = new HashMap<>();
        BankInput.read(ctx.config().input("store_codes"), CODES, f -> codes.put(f[1], new Gift(Long.parseLong(f[4]),
                Long.parseLong(f[9]), Long.parseLong(f[10]), f[11].isEmpty() ? null : Long.parseLong(f[11]))));
        Map<Long, List<Long>> possibleBuyers = new HashMap<>();
        BankInput.read(ctx.config().input("movie_activations"), ACTIVATIONS, f -> {
            Gift gift = codes.get(f[1]);
            long at = Long.parseLong(f[3]);
            if (gift != null && at < until && at >= gift.issued() && at < gift.validTo()
                    && (gift.cancelledAt() == null || at < gift.cancelledAt())) {
                possibleBuyers.computeIfAbsent(Long.parseLong(f[2]), k -> new ArrayList<>()).add(gift.customerId());
            }
        });

        Map<Long, Person> viewers = new HashMap<>();
        long[] matched = {0};
        RandomStreams.Stream movieSelection = ctx.stream("bank.movie");
        BankInput.read(ctx.config().input("movie_users"), MoviePayments.USERS, f -> {
            if (Long.parseLong(f[6]) >= until) return;
            long id = Long.parseLong(f[0]);
            City city = cities.getOrDefault(Integer.parseInt(f[5]), population.city(RU, movieSelection.at(id)));
            Profile profile = new Profile(f[2], f[3].toLowerCase(Locale.ROOT), Integer.parseInt(f[4]), city);
            List<Long> matches = possibleBuyers.getOrDefault(id, List.of()).stream().distinct()
                    .filter(buyer -> agrees(shoppers.get(buyer), profile)).toList();
            if (matches.size() == 1) {
                long buyer = matches.getFirst();
                if (storeClients.containsKey(buyer) || movieSelection.unit(id) < 0.08) {
                    Person person = storeClients.computeIfAbsent(buyer, key -> population.add(RU, storeProfile(shoppers.get(key).profile(), key)));
                    viewers.put(id, person);
                    matched[0]++;
                }
            } else if (movieSelection.unit(id) < 0.08) {
                viewers.put(id, population.add(RU, completeViewer(profile, surnames, movieSelection.at(id))));
            }
        });
        population.coverage.put("store_clients", (long) storeClients.size());
        population.coverage.put("movie_clients", (long) viewers.size());
        population.coverage.put("same_buyer_and_viewer", matched[0]);

        Map<Long, Person> linkedOrders = new HashMap<>();
        BankInput.read(ctx.config().input("store_orders"), StorePayments.ORDERS, f -> {
            Person person = storeClients.get(Long.parseLong(f[1]));
            if (person != null) linkedOrders.put(Long.parseLong(f[0]), person);
        });
        BankInput.read(ctx.config().input("store_payments"), StorePayments.PAYMENTS, f -> {
            Person person = linkedOrders.get(Long.parseLong(f[1]));
            if (person != null) addPayment(person, StorePayments.parse(f));
        });
        BankInput.read(ctx.config().input("movie_payments"), MoviePayments.PAYMENTS, f -> {
            Person person = viewers.get(Long.parseLong(f[1]));
            if (person != null) MoviePayments.parse(f).forEach(payment -> addPayment(person, payment));
        });
    }

    private static boolean agrees(Shopper shopper, Profile viewer) {
        if (shopper == null) return false;
        String display = shopper.first() + " " + shopper.last().substring(0, 1) + ".";
        Profile profile = shopper.profile();
        return normalized(display).equals(normalized(viewer.name())) && profile.year() == viewer.year()
                && profile.gender().equals(viewer.gender()) && profile.city().id() == viewer.city().id();
    }

    private Profile storeProfile(Profile profile, long id) {
        Rng rng = ctx.stream("bank.identity_seams").at(id);
        String name = profile.name();
        City city = profile.city();
        if (rng.chance(0.012)) name = name.replace('ё', 'е').replace('Ё', 'Е');
        if (rng.chance(0.004)) {
            int afterFirst = name.indexOf(' ') + 2;
            if (afterFirst + 1 < name.length()) {
                name = name.substring(0, afterFirst) + name.charAt(afterFirst + 1) + name.charAt(afterFirst)
                        + name.substring(afterFirst + 2);
            }
        }
        if (rng.chance(0.006)) city = population.city(RU, rng);
        return new Profile(name, profile.gender(), profile.year(), city);
    }

    private static Profile completeViewer(Profile profile, Map<String, List<String>> surnames, Rng rng) {
        String display = profile.name();
        int lastSpace = display.lastIndexOf(' ');
        if (lastSpace < 0 || display.length() != lastSpace + 3 || !display.endsWith(".")) return profile;
        String initial = normalized(display.substring(lastSpace + 1, lastSpace + 2));
        List<String> candidates = surnames.get(profile.gender() + initial);
        if (candidates == null) return profile;
        return new Profile(display.substring(0, lastSpace + 1) + rng.pick(candidates), profile.gender(),
                profile.year(), profile.city());
    }

    private static String normalized(String name) {
        return name.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    private void addPayment(Person person, MerchantLedger.Payment payment) {
        if (payment != null && contains(payment.at())) person.merchantPayments.add(payment);
    }

    private boolean contains(long at) {
        return at >= ctx.period().startEpoch() && at < until;
    }

    private void aviation() throws IOException {
        Map<String, Ticket> first = new HashMap<>();
        BankInput.read(ctx.config().input("tickets"), TICKETS, f -> first.merge(f[1], new Ticket(f[0], f[2], f[3]),
                (a, b) -> a.number().compareTo(b.number()) <= 0 ? a : b));

        Map<BankCatalog.Bank, Map<String, Flyer>> flyers = new LinkedHashMap<>();
        for (BankCatalog.Bank bank : BankCatalog.BANKS) flyers.put(bank, new LinkedHashMap<>());
        List<AirBookings.Booking> eligible = new ArrayList<>();
        AirBookings.read(ctx.config().input("bookings"), ctx.config().input("airports"), booking -> {
            if (!contains(booking.bookedAt())) return;
            BankCatalog.Bank bank = countries.get(booking.payerCountry());
            if (bank == null) return;
            Ticket ticket = first.get(booking.reference());
            if (ticket == null || !booking.payerName().equals(ticket.name())) {
                throw new IllegalArgumentException("Первый билет не совпадает с бронью " + booking.reference());
            }
            City city = airportCities.get(booking.departureAirport());
            if (city != null && !city.country().equals(bank.country())) city = null;
            flyers.get(bank).putIfAbsent(ticket.document(), new Flyer(ticket.document(), ticket.name(), city));
            eligible.add(booking);
        });
        population.coverage.put("air_bookings_eligible", (long) eligible.size());

        Map<BankCatalog.Bank, Map<String, Person>> selected = new HashMap<>();
        RandomStreams.Stream selection = ctx.stream("bank.flyers");
        for (BankCatalog.Bank bank : BankCatalog.BANKS) {
            List<Flyer> ranked = new ArrayList<>(flyers.get(bank).values());
            ranked.sort(Comparator.comparingLong((Flyer f) -> selection.hash(RandomStreams.fnv64(bank.country() + f.key())))
                    .thenComparing(Flyer::key));
            int target = bank == RU ? BankPopulation.RUSSIAN_CLIENTS : BankPopulation.FOREIGN_CLIENTS;
            int own = target / 4;
            // Для России оставляем место пассажирам даже при высокой доле клиентов других источников.
            int residual = Math.max(bank == RU ? target / 10 : 0, target - own - population.count(bank));
            Map<String, Person> people = new HashMap<>();
            for (Flyer flyer : ranked.stream().limit(residual).toList()) {
                Rng rng = selection.at(bank.country() + flyer.key());
                City city = Objects.requireNonNullElseGet(flyer.city(), () -> population.city(bank, rng));
                people.put(flyer.key(), population.add(bank, profile(flyer.name(), city, rng)));
            }
            selected.put(bank, people);
            addLocalPeople(bank, ranked, Math.max(own, target - population.count(bank)));
        }
        long linked = 0;
        for (AirBookings.Booking booking : eligible) {
            Person person = selected.get(countries.get(booking.payerCountry())).get(first.get(booking.reference()).document());
            if (person != null) {
                person.bookings.add(booking);
                linked++;
            }
        }
        population.coverage.put("air_bookings_linked", linked);
    }

    private void addLocalPeople(BankCatalog.Bank bank, List<Flyer> names, int count) {
        if (names.isEmpty()) throw new IllegalArgumentException("Нет имён в малом профиле авиа: " + bank.country());
        RandomStreams.Stream namesStream = ctx.stream("bank.local_names");
        for (int i = 0; i < count; i++) {
            Rng rng = namesStream.at(bank.id(), i);
            String first = rng.pick(names).name().split("\\s+", 2)[0];
            String other = rng.pick(names).name();
            String last = other.substring(other.lastIndexOf(' ') + 1);
            population.add(bank, profile(first + " " + last, population.city(bank, rng), rng));
        }
    }

    private static Profile profile(String name, City city, Rng rng) {
        return new Profile(name, rng.chance(0.5) ? "f" : "m", rng.between(1950, 2006), city);
    }
}
