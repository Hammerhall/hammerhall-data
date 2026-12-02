package io.hammerhall.data.bnk;

import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.gen.Cli;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Сценарии и проверки входных данных банка. */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0 || List.of("generate", "schema", "verify", "freeze", "check", "names").contains(args[0])) {
            System.exit(Cli.exec(new BankDataset(), args));
            return;
        }
        if (args.length == 2 && args[0].equals("check-air")) {
            checkAir(Path.of(args[1]));
        } else if (args.length == 3 && args[0].equals("pay-air")) {
            payAir(Path.of(args[1]), args[2]);
        } else if (args.length == 3 && args[0].equals("pay-store")) {
            System.out.println(Json.write(StorePayments.simulate(Path.of(args[1]), Long.parseLong(args[2]))));
        } else if (args.length == 3 && args[0].equals("pay-movie")) {
            System.out.println(Json.write(MoviePayments.simulate(Path.of(args[1]), Long.parseLong(args[2]))));
        } else if (args.length == 3 && args[0].equals("check-merchants")) {
            System.out.println(Json.write(MerchantAudit.check(Path.of(args[1]), Path.of(args[2]))));
        } else {
            throw new IllegalArgumentException("Запуск: ./build.sh bnk run check-air КАТАЛОГ_AIR"
                    + " или ./build.sh bnk run pay-air КАТАЛОГ_AIR НОМЕР_БРОНИ"
                    + " или ./build.sh bnk run pay-store КАТАЛОГ_STO ID_ЗАКАЗА"
                    + " или ./build.sh bnk run pay-movie КАТАЛОГ_MOV ID_ПЛАТЕЖА"
                    + " или ./build.sh bnk run check-merchants КАТАЛОГ_STO КАТАЛОГ_MOV");
        }
    }

    private static void payAir(Path dir, String reference) throws IOException {
        List<AirBookings.Booking> matches = new ArrayList<>(1);
        AirBookings.read(dir, booking -> {
            if (booking.reference().equals(reference)) {
                if (!matches.isEmpty()) throw new IllegalArgumentException("Повтор номера брони: " + reference);
                matches.add(booking);
            }
        });
        if (matches.isEmpty()) throw new IllegalArgumentException("Бронь не найдена: " + reference);
        System.out.println(Json.write(BookingPayment.simulate(matches.getFirst())));
    }

    private static void checkAir(Path dir) throws IOException {
        Map<String, Long> counts = new HashMap<>();
        long rows = AirBookings.read(dir, booking -> counts.merge(booking.payerCountry(), 1L, Long::sum));
        long eligible = 0;
        System.out.println("Брони по стране документа плательщика:");
        for (BankCatalog.Bank bank : BankCatalog.BANKS.stream()
                .sorted(Comparator.comparing(BankCatalog.Bank::country)).toList()) {
            String country = bank.country();
            long count = counts.getOrDefault(country, 0L);
            eligible += count;
            System.out.printf("%s\t%d%n", country, count);
        }
        System.out.printf("Страны банков\t%d%nОстальные страны\t%d%nВсего броней\t%d%n",
                eligible, rows - eligible, rows);
    }
}
