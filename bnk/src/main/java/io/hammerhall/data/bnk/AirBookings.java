package io.hammerhall.data.bnk;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Источник авиаброней для банковских операций. Объём памяти зависит от справочника аэропортов. */
final class AirBookings {
    private static final String HEADER = String.join("\t", "book_ref", "book_date", "total_amount",
            "passenger_count", "first_passenger_name", "first_passenger_country", "first_departure_airport");
    private static final Pattern ALPHA_2 = Pattern.compile("[A-Z]{2}");

    record Booking(String reference, long bookedAt, long amountKop, int passengerCount,
                   String payerName, String payerCountry, String departureAirport) {
    }

    private AirBookings() {
    }

    /** Читает брони по одной. При ошибке потребитель должен отбросить результат всего прогона. */
    static long read(Path dir, Consumer<Booking> consumer) throws IOException {
        return read(dir.resolve("bookings.tsv.gz"), dir.resolve("airports.tsv.gz"), consumer);
    }

    static long read(Path path, Path airportFile, Consumer<Booking> consumer) throws IOException {
        try (BufferedReader input = BankInput.open(path)) {
            if (!HEADER.equals(input.readLine())) {
                throw new IOException(path + ": нужны семь полей обновлённого air-data-v1 (air-gen 0.3.0)");
            }
            Set<String> airports = airports(airportFile);
            long rows = 0;
            for (String line; (line = input.readLine()) != null; rows++) {
                Booking booking;
                try {
                    booking = parse(line, airports);
                } catch (IllegalArgumentException | ArithmeticException e) {
                    throw new IOException(path + ": строка " + (rows + 2) + " — " + e.getMessage(), e);
                }
                consumer.accept(booking);
            }
            return rows;
        }
    }

    private static Booking parse(String line, Set<String> airports) {
        String[] f = line.split("\t", -1);
        if (f.length != 7 || f[0].isBlank() || f[4].isBlank() || !ALPHA_2.matcher(f[5]).matches()) {
            throw new IllegalArgumentException("неверный формат брони или данных плательщика");
        }
        long date = Long.parseLong(f[1]);
        long amount = BankInput.kop(f[2]);
        int passengers = Integer.parseInt(f[3]);
        if (amount < 0 || passengers <= 0) {
            throw new IllegalArgumentException("неверная сумма или число пассажиров");
        }
        if (!airports.contains(f[6])) {
            throw new IllegalArgumentException("аэропорта вылета нет в справочнике: " + f[6]);
        }
        return new Booking(f[0], date, amount, passengers, f[4], f[5], f[6]);
    }

    private static Set<String> airports(Path path) throws IOException {
        Set<String> result = new HashSet<>();
        try (BufferedReader input = BankInput.open(path)) {
            String header = input.readLine();
            if (header == null) throw new IOException(path + ": пустой справочник");
            String[] columns = header.split("\t", -1);
            int code = Arrays.asList(columns).indexOf("airport_code");
            if (code < 0) throw new IOException(path + ": нет airport_code");
            for (String line; (line = input.readLine()) != null; ) {
                String[] fields = line.split("\t", -1);
                if (fields.length != columns.length || fields[code].isBlank() || !result.add(fields[code])) {
                    throw new IOException(path + ": неверная строка или повтор кода аэропорта");
                }
            }
        }
        return result;
    }
}
