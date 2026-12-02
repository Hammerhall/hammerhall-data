package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.CreditTerms.Debt;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CreditTermsTest {
    private static final CreditTerms TERMS = new CreditTerms(5_000_000, 2400, 500, 50_000, 20);

    @Test
    void minimumRoundsUpAndNeverExceedsOutstandingDebt() {
        assertEquals(0, TERMS.minimum(0));
        assertEquals(32_500, TERMS.minimum(32_500));
        assertEquals(50_000, TERMS.minimum(720_000));
        assertEquals(50_001, TERMS.minimum(1_000_001));
    }

    @Test
    void paymentCoversInterestBeforePrincipal() {
        Debt debt = new Debt(125_000, 4_000);
        assertEquals(new Debt(125_000, 3_900), debt.repay(100));
        assertEquals(new Debt(79_000, 0), debt.repay(50_000));
        assertEquals(new Debt(0, 0), debt.repay(129_000));
        assertThrows(IllegalArgumentException.class, () -> debt.repay(129_001));
    }

    @Test
    void interestAccruesOnUnpaidPrincipalForActualCycleLength() {
        assertEquals(0, TERMS.interest(0, 31));
        assertEquals(2_038, TERMS.interest(100_000, 31));
        assertEquals(1_841, TERMS.interest(100_000, 28));
    }
}
