package io.hammerhall.data.bnk;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Одна синтетическая покупка авиабилетов со счёта в валюте банка плательщика. */
final class BookingPayment {
    private static final long OPENING_AMOUNT_KOP = 100_000_000L;
    private static final long SECONDS_PER_DAY = 86_400L;

    private BookingPayment() {
    }

    static Map<String, Object> simulate(AirBookings.Booking booking) {
        BankCatalog.Bank bank = BankCatalog.forCountry(booking.payerCountry());
        BankCurrency currency = bank.currency();
        long openedAt = Math.subtractExact(booking.bookedAt(), SECONDS_PER_DAY);
        LocalDate paymentDate = day(booking.bookedAt());
        BigDecimal rate = currency.rate(paymentDate);
        long opening = currency.fromRubKop(OPENING_AMOUNT_KOP, currency.rate(day(openedAt)));
        long amount = currency.fromRubKop(booking.amountKop(), rate);
        if (amount <= 0 || amount > opening) {
            throw new IllegalArgumentException("Требуется положительная сумма в пределах средств на счёте.");
        }

        long balance = opening - amount;
        boolean rubles = currency == BankCurrency.RUB;
        String amountField = rubles ? "amount_kop" : "amount_minor";
        String balanceField = rubles ? "balance_kop" : "balance_minor";
        Map<String, Object> operation = sorted(Map.of("id", 1, "card_id", 1, "reference", booking.reference(),
                "occurred_at", booking.bookedAt(), amountField, amount, "currency", currency.name(),
                "kind", "purchase", "status", "approved"));
        if (!rubles) {
            operation.put("amount_rub_kop", booking.amountKop());
            operation.put("fx_rub_per_unit", rate.toPlainString());
            operation.put("fx_date", paymentDate.toString());
            operation.put("currency_scale", currency.scale());
        }
        return sorted(Map.of(
                "banks", BankCatalog.BANKS.stream().map(b -> sorted(Map.of(
                        "id", b.id(), "country", b.country(), "name", b.name(), "currency", b.currency().name()))).toList(),
                "clients", List.of(sorted(Map.of("id", 1, "bank_id", bank.id(), "name", booking.payerName()))),
                "accounts", List.of(sorted(Map.of("id", 1, "client_id", 1, "currency", currency.name(),
                        "opened_at", openedAt, balanceField, balance))),
                "cards", List.of(sorted(Map.of("id", 1, "account_id", 1, "network", bank.cardNetwork(),
                        "issued_at", openedAt))),
                "card_operations", List.of(operation),
                "account_entries", List.of(
                        sorted(Map.of("id", 1, "account_id", 1, "occurred_at", openedAt, amountField, opening,
                                balanceField, opening)),
                        sorted(Map.of("id", 2, "account_id", 1, "card_operation_id", 1, "occurred_at", booking.bookedAt(),
                                amountField, -amount, balanceField, balance)))));
    }

    private static LocalDate day(long timestamp) {
        return LocalDate.ofEpochDay(Math.floorDiv(timestamp, SECONDS_PER_DAY));
    }

    private static Map<String, Object> sorted(Map<String, Object> fields) {
        return new TreeMap<>(fields);
    }
}
