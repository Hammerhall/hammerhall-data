package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.MerchantLedger.Merchant;
import io.hammerhall.data.bnk.MerchantLedger.Method;
import io.hammerhall.data.bnk.MerchantLedger.Payment;
import io.hammerhall.data.bnk.MerchantLedger.Result;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class MoviePayments {
    private static final String USERS = "id\tlogin\tdisplay_name\tgender\tbirth_year\tcity_id\tregistered_at"
            + "\tchannel\treferrer_id\tpromo_code_id\tdeleted_at";
    private static final String PAYMENTS = "id\tuser_id\tsubscription_id\tpurchase_id\tamount_rub\tmethod"
            + "\tstatus\tcreated_at\trefunded_at";

    private MoviePayments() {
    }

    static Map<String, Object> simulate(Path dir, long paymentId) throws IOException {
        String[] payment = BankInput.find(dir, "payments", PAYMENTS, paymentId);
        List<Payment> events = parse(payment);
        String[] user = BankInput.find(dir, "users", USERS, Long.parseLong(payment[1]));
        return MerchantLedger.simulate(user[2], events);
    }

    static Map<String, Object> audit(Path dir) throws IOException {
        Map<Long, Long> registeredAt = new HashMap<>();
        BankInput.read(dir, "users", USERS, fields -> {
            long id = Long.parseLong(fields[0]);
            if (registeredAt.putIfAbsent(id, Long.parseLong(fields[6])) != null) {
                throw new IllegalArgumentException("Повтор пользователя: " + id);
            }
        });
        MerchantAudit audit = new MerchantAudit();
        BankInput.read(dir, "payments", PAYMENTS, fields -> {
            audit.sourcePayment(Long.parseLong(fields[0]));
            List<Payment> events = parse(fields);
            if (events.isEmpty()) return;
            Long registered = registeredAt.get(Long.parseLong(fields[1]));
            if (registered == null || events.getFirst().at() < registered) {
                throw new IllegalArgumentException("Нет пользователя или оплата до регистрации: " + fields[1]);
            }
            events.forEach(audit::event);
        });
        return audit.report();
    }

    private static List<Payment> parse(String[] fields) {
        Method method = Method.fromSource(fields[5]);
        if (method == null) return List.of();

        String reference = fields[0];
        long id = Long.parseLong(reference);
        long amount = BankInput.kop(fields[4]);
        long at = Long.parseLong(fields[7]);
        return switch (fields[6]) {
            case "succeeded", "failed" -> {
                if (!fields[8].isEmpty()) throw new IllegalArgumentException("Лишний момент возврата");
                Result result = fields[6].equals("succeeded") ? Result.SUCCEEDED : Result.FAILED;
                yield List.of(new Payment(Merchant.MOVIE, method, result, id, reference, at, amount));
            }
            case "refunded" -> {
                long refundedAt = Long.parseLong(fields[8]);
                if (refundedAt <= at) throw new IllegalArgumentException("Возврат должен быть после покупки");
                yield List.of(
                        new Payment(Merchant.MOVIE, method, Result.SUCCEEDED, id, reference, at, amount),
                        new Payment(Merchant.MOVIE, method, Result.REFUNDED, id, reference, refundedAt, amount));
            }
            default -> throw new IllegalArgumentException("Неизвестный статус: " + fields[6]);
        };
    }
}
