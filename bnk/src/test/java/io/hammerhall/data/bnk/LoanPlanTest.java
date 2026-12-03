package io.hammerhall.data.bnk;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoanPlanTest {
    @Test
    void annuityKeepsTheRegularPaymentAndReconcilesTheFinalKopeck() {
        var plan = LoanPlan.annuity(10_000_000, 2400, 12, LocalDate.of(2026, 1, 15));
        assertEquals(945_596, plan.regularPaymentKop());
        assertEquals(200_000, plan.installments().getFirst().interestKop());
        assertTrue(plan.installments().subList(0, 11).stream()
                .allMatch(row -> row.amountKop() == plan.regularPaymentKop()));
        assertEquals(10_000_000, plan.installments().stream().mapToLong(LoanPlan.Installment::principalKop).sum());
    }

    @Test
    void scheduleAnchorsToTheOriginalDayAcrossShortMonths() {
        var plan = LoanPlan.annuity(10_001, 0, 3, LocalDate.of(2024, 1, 31));
        assertEquals(List.of(LocalDate.of(2024, 2, 29), LocalDate.of(2024, 3, 31), LocalDate.of(2024, 4, 30)),
                plan.installments().stream().map(LoanPlan.Installment::dueDate).toList());
        assertEquals(List.of(3334L, 3334L, 3333L),
                plan.installments().stream().map(LoanPlan.Installment::principalKop).toList());
    }

    @Test
    void rejectsTermsThatCannotRepresentAnAnnuity() {
        LocalDate issued = LocalDate.of(2026, 1, 1);
        assertThrows(IllegalArgumentException.class, () -> LoanPlan.annuity(0, 2400, 12, issued));
        assertThrows(IllegalArgumentException.class, () -> LoanPlan.annuity(10_000, -100, 12, issued));
        assertThrows(IllegalArgumentException.class, () -> LoanPlan.annuity(10_000, 0, 0, issued));
        assertThrows(IllegalArgumentException.class, () -> LoanPlan.annuity(1, 0, 12, issued));
    }
}
