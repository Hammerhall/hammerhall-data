package io.hammerhall.data.bnk;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class BankPopulation {
    static final int RUSSIAN_CLIENTS = 2_000;
    static final int FOREIGN_CLIENTS = 180;

    record City(int id, String country, long population, ZoneId zone) {
    }

    record Profile(String name, String gender, int year, City city) {
    }

    static final class Person {
        final int id;
        final BankCatalog.Bank bank;
        final Profile profile;
        final List<MerchantLedger.Payment> merchantPayments = new ArrayList<>();
        final List<AirBookings.Booking> bookings = new ArrayList<>();

        Person(int id, BankCatalog.Bank bank, Profile profile) {
            this.id = id;
            this.bank = bank;
            this.profile = profile;
        }

        long lastSourceEvent() {
            long payment = merchantPayments.stream().mapToLong(MerchantLedger.Payment::at).max().orElse(0);
            long booking = bookings.stream().mapToLong(AirBookings.Booking::bookedAt).max().orElse(0);
            return Math.max(payment, booking);
        }

        LocalDate birth(GenContext ctx) {
            Rng rng = ctx.stream("bank.birth").at(id);
            return LocalDate.of(profile.year(), rng.between(1, 12), rng.between(1, 28));
        }
    }

    final List<Person> people = new ArrayList<>();
    final Map<BankCatalog.Bank, List<City>> citiesByBank = new LinkedHashMap<>();
    final Map<String, Long> coverage = new LinkedHashMap<>();

    Person add(BankCatalog.Bank bank, Profile profile) {
        Person person = new Person(people.size() + 1, bank, profile);
        people.add(person);
        return person;
    }

    int count(BankCatalog.Bank bank) {
        return (int) people.stream().filter(p -> p.bank == bank).count();
    }

    City city(BankCatalog.Bank bank, Rng rng) {
        return rng.pick(citiesByBank.get(bank));
    }
}
