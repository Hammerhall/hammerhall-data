package io.hammerhall.data.bnk;

import io.hammerhall.data.core.money.Money;

import java.util.List;

final class CashbackRules {
    static final long MONTHLY_CAP_KOP = 150_000L;

    record Rule(int mcc, String category, int rateBps) {
    }

    static final List<Rule> RULES = List.of(
            new Rule(4121, "transport", 200),
            new Rule(4511, "air_travel", 200),
            new Rule(4899, "entertainment", 300),
            new Rule(5411, "groceries", 200),
            new Rule(5541, "fuel", 300),
            new Rule(5691, "clothing", 100),
            new Rule(5732, "electronics", 200),
            new Rule(5812, "dining", 400),
            new Rule(5912, "pharmacy", 200),
            new Rule(5942, "books", 400),
            new Rule(5999, "other", 100));

    private CashbackRules() {
    }

    static long award(long amountKop, int rateBps, long usedKop) {
        return Math.min(MONTHLY_CAP_KOP - usedKop, categoryAward(amountKop, rateBps));
    }

    static long categoryAward(long amountKop, int rateBps) {
        return Money.mulDiv(amountKop, rateBps, 10_000);
    }

    static long cumulativeReversal(long awardKop, long refundedKop, long purchaseKop) {
        return Money.mulDiv(awardKop, refundedKop, purchaseKop);
    }
}
