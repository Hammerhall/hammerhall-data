package io.hammerhall.data.bnk.product;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Аннуитет, минимальный платёж и проценты — без сборки набора. */
class CreditMathTest {
    @Test
    void annuityRepaysPrincipalExactly() {
        for (String cur : List.of("RUB", "JPY", "KRW", "USD")) {
            for (int term : new int[]{12, 24, 60}) {
                long p = 350_000_00L;
                List<CreditMath.Installment> s = CreditMath.annuity(p, 21.5, term, LocalDate.of(2026, 1, 31), cur);
                assertEquals(term, s.size());
                assertEquals(p, s.stream().mapToLong(CreditMath.Installment::principal).sum(), cur + " " + term);
                for (CreditMath.Installment i : s) {
                    assertTrue(i.principal() >= 0 && i.interest() >= 0, cur + " №" + i.n());
                    assertEquals(i.principal() + i.interest(), i.total());
                    if (cur.equals("JPY") || cur.equals("KRW")) assertEquals(0, i.total() % 100, "без дробной части");
                }
                // проценты убывают, платёж почти постоянный (кроме последнего)
                assertTrue(s.getFirst().interest() > s.get(term - 2).interest());
                assertTrue(Math.abs(s.getFirst().total() - s.get(term - 2).total()) <= 100);
            }
        }
    }

    @Test
    void annuityMatchesTextbook() {
        // 100 000 ₽ на 12 мес. под 12 % годовых — платёж 8 884,88 ₽
        List<CreditMath.Installment> s = CreditMath.annuity(100_000_00L, 12.0, 12, LocalDate.of(2026, 3, 1), "RUB");
        assertEquals(8_884_88L, s.getFirst().total());
        assertEquals(1_000_00L, s.getFirst().interest());
        assertEquals(LocalDate.of(2026, 4, 1), s.getFirst().due());
    }

    @Test
    void minimalPaymentAndInterest() {
        assertEquals(1_200_00L, CreditMath.minPayment(40_000_00L, 3, 500_00L, "RUB"));
        assertEquals(500_00L, CreditMath.minPayment(5_000_00L, 3, 500_00L, "RUB"), "не меньше нижней границы");
        assertEquals(300_00L, CreditMath.minPayment(300_00L, 3, 500_00L, "RUB"), "не больше долга");
        assertEquals(0, CreditMath.minPayment(0, 3, 500_00L, "RUB"));
        // 36 500 ₽ под 36,5 % за 10 дней — 365 ₽
        assertEquals(365_00L, CreditMath.interest(36_500_00L, 36.5, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 10), "RUB"));
    }
}
