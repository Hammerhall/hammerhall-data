package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.MerchantLedger.Merchant;
import io.hammerhall.data.bnk.MerchantLedger.Method;
import io.hammerhall.data.bnk.MerchantLedger.Payment;
import io.hammerhall.data.bnk.MerchantLedger.Result;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class StorePayments {
    private static final String ORDERS = "id\tcustomer_id\taddress_id\tpickup_point_id\tsession_id\tchannel"
            + "\tdelivery_method\tcreated_at\tpaid_at\tassembled_at\tshipped_at\tdelivered_at\tcancelled_at\testimated_at"
            + "\tstatus\tpromo_code\titems_amount\tdiscount_amount\tdelivery_amount\tvat_amount\ttotal_amount";
    private static final String CUSTOMERS = "id\tfirst_name\tlast_name\tgender\tbirth_year\tregistered_at\tcity_id"
            + "\tacquired_via\tis_b2b\tcompany_name";
    private static final String PAYMENTS = "id\torder_id\tseq\tmethod\tinstallments\tamount\tstatus\tat";

    private StorePayments() {
    }

    static Map<String, Object> simulate(Path dir, long orderId) throws IOException {
        String[] order = BankInput.find(dir, "orders", ORDERS, orderId);
        String[] customer = BankInput.find(dir, "customers", CUSTOMERS, Long.parseLong(order[1]));
        if (!customer[8].equals("f")) throw new IllegalArgumentException("Требуется заказ физического лица");

        List<Payment> payments = new ArrayList<>();
        BankInput.read(dir, "payments", PAYMENTS, fields -> {
            if (Long.parseLong(fields[1]) == orderId) {
                Payment payment = parse(fields);
                if (payment != null) payments.add(payment);
            }
        });
        return MerchantLedger.simulate(customer[2] + " " + customer[1], payments);
    }

    private static Payment parse(String[] fields) {
        Method method = switch (fields[3]) {
            case "card" -> Method.CARD;
            case "sbp" -> Method.SBP;
            default -> null;
        };
        if (method == null) return null;
        Result result = switch (fields[6]) {
            case "succeeded" -> Result.SUCCEEDED;
            case "failed" -> Result.FAILED;
            case "refunded" -> Result.REFUNDED;
            case "authorized", "cancelled" -> null;
            default -> throw new IllegalArgumentException("Неизвестный статус: " + fields[6]);
        };
        if (result == null) return null;
        long amount = BankInput.kop(fields[5]);
        return new Payment(Merchant.STORE, method, result, Long.parseLong(fields[0]), fields[1],
                Long.parseLong(fields[7]), result == Result.REFUNDED ? Math.negateExact(amount) : amount);
    }
}
