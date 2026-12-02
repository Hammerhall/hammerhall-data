package io.hammerhall.data.bnk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class MerchantLedger {
    enum Merchant {
        STORE(1, "sto", "Кременъ"),
        MOVIE(2, "mov", "Свартальвхейм");

        final int id;
        final String source;
        final String title;

        Merchant(int id, String source, String title) {
            this.id = id;
            this.source = source;
            this.title = title;
        }
    }

    enum Method {
        CARD, SBP;

        static Method fromSource(String method) {
            return switch (method) {
                case "card" -> CARD;
                case "sbp" -> SBP;
                default -> null;
            };
        }
    }

    enum Result { SUCCEEDED, FAILED, REFUNDED }

    record Payment(Merchant merchant, Method method, Result result, long sourceId,
                   String reference, long at, long amountKop) {
        Payment {
            if (sourceId <= 0 || amountKop <= 0) {
                throw new IllegalArgumentException("id платежа и сумма должны быть положительными");
            }
        }

        long movement() {
            return switch (result) {
                case SUCCEEDED -> -amountKop;
                case FAILED -> 0;
                case REFUNDED -> amountKop;
            };
        }
    }

    private static final long DEFAULT_OPENING_KOP = 100_000_000L;
    private static final long SECONDS_PER_DAY = 86_400L;
    private static final Comparator<Payment> CHRONOLOGICAL = Comparator.comparingLong(Payment::at)
            .thenComparingInt(payment -> payment.merchant().id)
            .thenComparingLong(Payment::sourceId);

    private MerchantLedger() {
    }

    static Map<String, Object> simulate(String name, List<Payment> payments) {
        if (payments.isEmpty()) throw new IllegalArgumentException("Нет операций по карте или СБП");
        List<Payment> ordered = payments.stream().sorted(CHRONOLOGICAL).toList();
        long opened = Math.subtractExact(ordered.getFirst().at(), SECONDS_PER_DAY);
        long balance = opening(ordered);
        List<Map<String, Object>> cards = new ArrayList<>();
        List<Map<String, Object>> operations = new ArrayList<>();
        List<Map<String, Object>> transfers = new ArrayList<>();
        List<Map<String, Object>> entries = new ArrayList<>();
        entries.add(row(Map.of("id", 1, "account_id", 1, "occurred_at", opened,
                "amount_kop", balance, "balance_kop", balance)));

        for (Payment payment : ordered) {
            boolean card = payment.method() == Method.CARD;
            var target = card ? operations : transfers;
            int id = target.size() + 1;
            var operation = row(Map.of("id", id, "merchant_id", payment.merchant().id,
                    "source_payment_id", payment.sourceId(), "reference", payment.reference(),
                    "occurred_at", payment.at(), "amount_kop", payment.amountKop(), "currency", "RUB",
                    "status", payment.result() == Result.FAILED ? "declined" : "approved"));
            boolean refund = payment.result() == Result.REFUNDED;
            if (card) {
                operation.put("kind", refund ? "refund" : "purchase");
                operation.put("card_id", 1);
            } else {
                operation.put("kind", refund ? "sbp_c2b_refund" : "sbp_c2b");
                operation.put("account_id", 1);
            }
            target.add(operation);

            long movement = payment.movement();
            if (movement != 0) {
                balance = Math.addExact(balance, movement);
                entries.add(row(Map.of("id", entries.size() + 1, "account_id", 1,
                        card ? "card_operation_id" : "transfer_id", id,
                        "occurred_at", payment.at(), "amount_kop", movement, "balance_kop", balance)));
            }
        }
        BankCatalog.Bank bank = BankCatalog.DRAUPNIR;
        if (!operations.isEmpty()) {
            cards.add(row(Map.of("id", 1, "account_id", 1, "network", bank.cardNetwork(), "issued_at", opened)));
        }
        var merchants = ordered.stream().map(Payment::merchant).distinct().sorted()
                .map(merchant -> row(Map.of("id", merchant.id, "source", merchant.source, "name", merchant.title))).toList();
        return row(Map.of("banks", BankCatalog.rows(),
                "clients", List.of(row(Map.of("id", 1, "bank_id", bank.id(), "name", name))),
                "accounts", List.of(row(Map.of("id", 1, "client_id", 1, "currency", "RUB",
                        "opened_at", opened, "balance_kop", balance))),
                "cards", cards, "merchants", merchants, "card_operations", operations,
                "transfers", transfers, "account_entries", entries));
    }

    private static long opening(List<Payment> ordered) {
        long net = 0;
        long minimum = 0;
        for (Payment payment : ordered) {
            net = Math.addExact(net, payment.movement());
            minimum = Math.min(minimum, net);
        }
        return Math.max(DEFAULT_OPENING_KOP, Math.negateExact(minimum));
    }

    static Map<String, Object> row(Map<String, Object> fields) {
        return new TreeMap<>(fields);
    }
}
