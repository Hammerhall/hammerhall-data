package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankCore.CashbackOperation;
import io.hammerhall.data.bnk.CashbackRules.Rule;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.hammerhall.data.bnk.CashbackRules.MONTHLY_CAP_KOP;

final class BankCashback implements Module {
    static final Key<Map<String, Long>> COVERAGE = Key.of("cashback.coverage");

    private record Month(int client, LocalDate start) {
    }

    private record MerchantPayment(int client, int mcc, String source, String reference) {
        static MerchantPayment from(CashbackOperation operation) {
            String source = operation.source();
            if (!"sto".equals(source) && !"mov".equals(source)) return null;
            return new MerchantPayment(operation.client(), operation.mcc(), source, operation.reference());
        }
    }

    private static final class Monthly {
        long earned;
        long reversed;

        long net() {
            return earned - reversed;
        }
    }

    private static final class Purchase {
        final CashbackOperation operation;
        final Month month;
        final long award;
        long refunded;
        long reversed;

        Purchase(CashbackOperation operation, Month month, long award) {
            this.operation = operation;
            this.month = month;
            this.award = award;
        }

        long refundable() {
            return operation.amountKop() - refunded;
        }
    }

    @Override public String name() { return "cashback"; }
    @Override public List<String> requires() { return List.of("ledger"); }
    @Override public List<String> tables() { return List.of("cashback_rules", "cashback_months", "cashback_events"); }

    @Override
    public void generate(GenContext ctx) throws IOException {
        var rules = ctx.streamSink("cashback_rules");
        for (Rule rule : CashbackRules.RULES) rules.add(rule.mcc(), rule.category(), rule.rateBps());
        ctx.close("cashback_rules");
        var months = ctx.sink("cashback_months");
        var events = ctx.streamSink("cashback_events");
        List<CashbackOperation> operations = ctx.get(BankCore.CASHBACK_OPERATIONS);
        var history = new History(ctx.period(), events, operations);
        for (CashbackOperation operation : operations) {
            if (operation.kind().equals("purchase")) history.earn(operation);
            else history.reverse(operation);
        }
        for (Map.Entry<Month, Monthly> row : history.months.entrySet()) {
            Month month = row.getKey();
            Monthly totals = row.getValue();
            months.add(month.client(), month.start(), MONTHLY_CAP_KOP, totals.earned, totals.reversed, totals.net());
        }
        ctx.close("cashback_months");
        ctx.close("cashback_events");
        ctx.put(COVERAGE, history.coverage);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("cashback_events", "kind", "earned"),
                Aggregate.countEq("cashback_events", "kind", "reversed"),
                Aggregate.sum("cashback_months", "net_kop"));
    }

    private static final class History {
        private final Period period;
        private final TableSink events;
        private final Map<Integer, Rule> rules = new HashMap<>();
        private final Set<Long> explicitlyRefunded = new HashSet<>();
        private final Map<Long, Purchase> availableById = new HashMap<>();
        private final Map<MerchantPayment, ArrayDeque<Purchase>> linked = new HashMap<>();
        final Map<Month, Monthly> months = new LinkedHashMap<>();
        final Map<String, Long> coverage = new LinkedHashMap<>();

        History(Period period, TableSink events, List<CashbackOperation> operations) {
            this.period = period;
            this.events = events;
            for (Rule rule : CashbackRules.RULES) rules.put(rule.mcc(), rule);
            for (CashbackOperation operation : operations) {
                if (operation.related() != null) explicitlyRefunded.add(operation.related());
            }
            for (String key : List.of("earned", "capped", "reversed", "unmatched_refunds", "unmatched_refund_kop")) {
                coverage.put(key, 0L);
            }
        }

        void earn(CashbackOperation operation) throws IOException {
            Rule rule = rules.get(operation.mcc());
            if (rule == null) return;
            var month = new Month(operation.client(), period.businessDate(operation.at()).withDayOfMonth(1));
            Monthly total = months.computeIfAbsent(month, unused -> new Monthly());
            long award = CashbackRules.award(operation.amountKop(), rule.rateBps(), total.net());
            total.earned = Math.addExact(total.earned, award);
            var purchase = new Purchase(operation, month, award);
            write(operation, purchase, "earned", operation.amountKop(), award);
            if (award < CashbackRules.categoryAward(operation.amountKop(), rule.rateBps())) {
                coverage.merge("capped", 1L, Long::sum);
            }

            if (explicitlyRefunded.contains(operation.id())) availableById.put(operation.id(), purchase);
            MerchantPayment merchantPayment = MerchantPayment.from(operation);
            if (merchantPayment != null) {
                linked.computeIfAbsent(merchantPayment, unused -> new ArrayDeque<>()).addLast(purchase);
            }
        }

        void reverse(CashbackOperation refund) throws IOException {
            long left = refund.amountKop();
            if (refund.related() != null) {
                Purchase purchase = availableById.get(refund.related());
                if (purchase != null && purchase.refundable() > 0) {
                    if (refund.client() != purchase.operation.client() || refund.mcc() != purchase.operation.mcc()) {
                        throw new IllegalStateException("Отмена относится к другой покупке: " + refund.id());
                    }
                    left -= apply(refund, purchase, left);
                }
            } else {
                MerchantPayment payment = MerchantPayment.from(refund);
                ArrayDeque<Purchase> purchases = payment == null ? null : linked.get(payment);
                while (left > 0 && purchases != null && !purchases.isEmpty()) {
                    Purchase purchase = purchases.getFirst();
                    if (purchase.refundable() > 0) left -= apply(refund, purchase, left);
                    if (purchase.refundable() == 0) purchases.removeFirst();
                }
            }
            if (left > 0) {
                coverage.merge("unmatched_refunds", 1L, Long::sum);
                coverage.merge("unmatched_refund_kop", left, Math::addExact);
            }
        }

        private long apply(CashbackOperation refund, Purchase purchase, long amount) throws IOException {
            long matching = Math.min(amount, purchase.refundable());
            purchase.refunded += matching;
            long cumulative = CashbackRules.cumulativeReversal(purchase.award, purchase.refunded, purchase.operation.amountKop());
            long delta = cumulative - purchase.reversed;
            purchase.reversed = cumulative;
            Monthly total = months.get(purchase.month);
            total.reversed = Math.addExact(total.reversed, delta);
            write(refund, purchase, "reversed", matching, -delta);
            return matching;
        }

        private void write(CashbackOperation event, Purchase purchase, String kind, long amount, long delta) throws IOException {
            events.add(events.rows() + 1, purchase.month.client(), purchase.month.start(), event.id(), purchase.operation.id(),
                    purchase.operation.mcc(), event.at(), kind, amount, delta);
            coverage.merge(kind, 1L, Long::sum);
        }
    }
}
