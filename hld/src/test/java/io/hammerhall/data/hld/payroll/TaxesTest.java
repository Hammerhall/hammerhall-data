package io.hammerhall.data.hld.payroll;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** НДФЛ по прогрессивной шкале нарастающим итогом и взносы по предельной базе года. */
class TaxesTest {
    @Test
    void ndflScaleByThresholds() {
        assertEquals(312_000_00L, Taxes.tax(2_400_000_00L));
        assertEquals(702_000_00L, Taxes.tax(5_000_000_00L));
        assertEquals(3_402_000_00L, Taxes.tax(20_000_000_00L));
        assertEquals(9_402_000_00L, Taxes.tax(50_000_000_00L));
        assertEquals(9_402_000_00L + 2_200_000_00L, Taxes.tax(60_000_000_00L));
    }

    @Test
    void ndflCumulativeCrossesThreshold() {
        // 100 тыс. до порога 2,4 млн — 13 %, 100 тыс. после — 15 %
        assertEquals(13_000_00L + 15_000_00L, Taxes.ndfl(2_300_000_00L, 200_000_00L));
        // не нарастающим итогом — всё по 13 %
        assertEquals(26_000_00L, Taxes.ndflNonCumulative(200_000_00L));
    }

    @Test
    void contributionsWithinAndAboveBase() {
        assertEquals(2_979_000_00L, Taxes.base(2026));
        assertEquals(3_311_000_00L, Taxes.base(2027));
        // общий тариф: 30 % в пределах базы, 15,1 % сверх
        assertEquals(Math.round(79_000_00L * 0.30 + 21_000_00L * 0.151), Taxes.contributions(false, 2026, 2_900_000_00L, 100_000_00L));
        // IT: 2025 — 7,6 % со всего, с 2026 — 15 % в пределах и 7,6 % сверх
        assertEquals(Math.round(100_000_00L * 0.076), Taxes.contributions(true, 2025, 3_000_000_00L, 100_000_00L));
        assertEquals(Math.round(79_000_00L * 0.15 + 21_000_00L * 0.076), Taxes.contributions(true, 2026, 2_900_000_00L, 100_000_00L));
    }
}
