package io.hammerhall.data.hld.payroll;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** К выплате = начислено − НДФЛ − аванс; аванс не отрицателен — и в месяце, где есть только исправление переплаты. */
class PayoutsTest {
    private static final LocalDate JULY = LocalDate.of(2026, 7, 1), JUNE = LocalDate.of(2026, 6, 1);

    private static Object[] at(Object[] line, int employee, LocalDate month) {
        line[1] = employee;
        line[2] = month;
        return line;
    }

    @Test
    void advanceIsFortyPercentAndNeverNegative() {
        assertEquals(40_000_00L, Payouts.advance(90_000_00L, 10_000_00L, true));
        assertEquals(0, Payouts.advance(90_000_00L, 0, false));
        // месяц без часов: только исправление переплаты июня — база меньше нуля, аванса нет
        assertEquals(0, Payouts.advance(-769_60L, 0, true));
    }

    /** Месяц, где есть только отрицательное исправление: выплата — отрицательная, ровно начислено − НДФЛ. */
    @Test
    void monthWithOnlyNegativeCorrectionBalances() {
        long gross = -769_60L, ndfl = -100_05L;
        long advance = Payouts.advance(gross, 0, true);
        Payouts.Check c = new Payouts.Check();
        for (Object[] l : List.of(PayrollModule.line("hourly", 0L, 0, 0, null), PayrollModule.line("hourly", null, 0, gross, JUNE),
                PayrollModule.line("ndfl", 13, 0, ndfl, null, 0L), PayrollModule.line("contributions", 30, 0, -116_21L, null),
                PayrollModule.line("injury", 0.2, 0, -1_54L, null), PayrollModule.line("payout", null, 0, gross - ndfl - advance, null))) {
            c.add(at(l, 4638, JULY));
        }
        assertEquals(List.of(), c.violations());
        assertEquals(1, c.months());
    }

    /** Прежняя ошибка: аванс от отрицательной базы не записан строкой, но вычтен из выплаты — проверка её ловит. */
    @Test
    void checkCatchesPayoutWithHiddenAdvance() {
        Payouts.Check c = new Payouts.Check();
        c.add(at(PayrollModule.line("hourly", null, 0, -769_60L, JUNE), 4638, JULY));
        c.add(at(PayrollModule.line("ndfl", 13, 0, -100_05L, null), 4638, JULY));
        c.add(at(PayrollModule.line("payout", null, 0, -361_71L, null), 4638, JULY));
        // обычный месяц того же сотрудника — без нарушений
        c.add(at(PayrollModule.line("salary", 100_000_00L, 0, 100_000_00L, null), 4638, JUNE));
        c.add(at(PayrollModule.line("ndfl", 13, 0, 13_000_00L, null), 4638, JUNE));
        c.add(at(PayrollModule.line("advance", null, 0, 40_000_00L, null), 4638, JUNE));
        c.add(at(PayrollModule.line("payout", null, 0, 47_000_00L, null), 4638, JUNE));
        List<String> v = c.violations();
        assertEquals(1, v.size(), v.toString());
        assertTrue(v.getFirst().contains("4638 2026-07-01"), v.getFirst());
        // отрицательный аванс — тоже нарушение
        Payouts.Check n = new Payouts.Check();
        n.add(at(PayrollModule.line("advance", null, 0, -307_84L, null), 7, JULY));
        assertEquals(1, n.violations().size());
    }
}
