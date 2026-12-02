package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.MerchantLedger.Method;
import io.hammerhall.data.bnk.MerchantLedger.Payment;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class MerchantAudit {
    private final Set<Long> sourcePayments = new HashSet<>();
    private final Totals card = new Totals();
    private final Totals sbp = new Totals();

    static Map<String, Object> check(Path store, Path movie) throws IOException {
        return MerchantLedger.row(Map.of("sto", StorePayments.audit(store), "mov", MoviePayments.audit(movie)));
    }

    void sourcePayment(long id) {
        if (!sourcePayments.add(id)) throw new IllegalArgumentException("Повтор id платежа: " + id);
    }

    void event(Payment payment) {
        Totals totals = payment.method() == Method.CARD ? card : sbp;
        switch (payment.result()) {
            case SUCCEEDED -> {
                totals.purchases++;
                totals.debit = Math.addExact(totals.debit, payment.amountKop());
            }
            case FAILED -> totals.declined++;
            case REFUNDED -> {
                totals.refunds++;
                totals.credit = Math.addExact(totals.credit, payment.amountKop());
            }
        }
        totals.net = Math.addExact(totals.net, payment.movement());
    }

    Map<String, Object> report() {
        return MerchantLedger.row(Map.of("card", card.row(), "sbp", sbp.row()));
    }

    private static final class Totals {
        long purchases;
        long declined;
        long refunds;
        long debit;
        long credit;
        long net;

        Map<String, Object> row() {
            if (Math.subtractExact(credit, debit) != net) {
                throw new IllegalStateException("Дебет и кредит не сходятся с движением по счетам");
            }
            return MerchantLedger.row(Map.of("purchases", purchases, "declined", declined, "refunds", refunds,
                    "debit_kop", debit, "credit_kop", credit, "net_kop", net, "postings", purchases + refunds));
        }
    }
}
