package io.hammerhall.data.bnk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CashbackRulesTest {
    @Test
    void roundsCategoryAwardOnceAndAppliesRemainingMonthlyLimit() {
        assertEquals(2, CashbackRules.categoryAward(150, 100));
        assertEquals(150_000, CashbackRules.award(8_000_000, 300, 0));
        assertEquals(250, CashbackRules.award(80_000, 150, 149_750));
        assertEquals(0, CashbackRules.award(80_000, 150, 150_000));
    }

    @Test
    void severalPartialRefundsNeverCancelMoreThanTheActualAward() {
        assertEquals(0, CashbackRules.cumulativeReversal(1, 333, 1000));
        assertEquals(1, CashbackRules.cumulativeReversal(1, 666, 1000));
        assertEquals(1, CashbackRules.cumulativeReversal(1, 1000, 1000));
        assertEquals(173, CashbackRules.cumulativeReversal(173, 100_000, 100_000));
    }
}
