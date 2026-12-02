package io.hammerhall.data.bnk;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Одна синтетическая покупка авиабилетов с рублёвого счёта. */
final class BookingPayment {
    private static final long OPENING_AMOUNT_KOP = 100_000_000L;
    private static final long SECONDS_PER_DAY = 86_400L;

    private BookingPayment() {
    }

    // Стабильный порядок полей JSON при повторных запусках.
    private static Map<String, Object> sorted(Map<String, Object> fields) {
        return new TreeMap<>(fields);
    }

    static Map<String, Object> simulate(AirBookings.Booking booking) {
        BankCatalog.Bank bank = BankCatalog.DRAUPNIR;
        if (!bank.country().equals(booking.payerCountry())) {
            throw new IllegalArgumentException("Для первой оплаты требуется бронь с плательщиком из RU.");
        }
        long amount = booking.amountKop();
        if (amount <= 0 || amount > OPENING_AMOUNT_KOP) {
            throw new IllegalArgumentException("Требуется положительная сумма в пределах средств на счёте.");
        }

        long openedAt = Math.subtractExact(booking.bookedAt(), SECONDS_PER_DAY);
        long closingBalance = Math.subtractExact(OPENING_AMOUNT_KOP, amount);
        return sorted(Map.of(
                "banks", BankCatalog.BANKS.stream().map(b -> sorted(Map.of(
                        "id", b.id(), "country", b.country(), "name", b.name(), "currency", b.currency()))).toList(),
                "clients", List.of(sorted(Map.of("id", 1, "bank_id", bank.id(), "name", booking.payerName()))),
                "accounts", List.of(sorted(Map.of("id", 1, "client_id", 1, "currency", bank.currency(),
                        "opened_at", openedAt, "balance_kop", closingBalance))),
                "cards", List.of(sorted(Map.of("id", 1, "account_id", 1, "network", "MIR", "issued_at", openedAt))),
                "card_operations", List.of(sorted(Map.of("id", 1, "card_id", 1, "reference", booking.reference(),
                        "occurred_at", booking.bookedAt(), "amount_kop", amount, "currency", bank.currency(),
                        "kind", "purchase", "status", "approved"))),
                "account_entries", List.of(
                        sorted(Map.of("id", 1, "account_id", 1, "occurred_at", openedAt, "amount_kop", OPENING_AMOUNT_KOP,
                                "balance_kop", OPENING_AMOUNT_KOP)),
                        sorted(Map.of("id", 2, "account_id", 1, "card_operation_id", 1, "occurred_at", booking.bookedAt(),
                                "amount_kop", -amount, "balance_kop", closingBalance)))));
    }
}
