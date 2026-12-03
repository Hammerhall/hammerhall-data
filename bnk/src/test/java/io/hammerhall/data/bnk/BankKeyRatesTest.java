package io.hammerhall.data.bnk;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BankKeyRatesTest {
    @Test
    void publishedRateChangesOnTheEffectiveDate() {
        assertEquals(1700, BankKeyRates.at(LocalDate.of(2025, 10, 26)).basisPoints());
        assertEquals(1650, BankKeyRates.at(LocalDate.of(2025, 10, 27)).basisPoints());
        assertEquals("published", BankKeyRates.at(LocalDate.of(2026, 11, 30)).source());
        assertEquals("scenario", BankKeyRates.at(LocalDate.of(2026, 12, 1)).source());
    }

    @Test
    void accumulatesTheDailyBaseBeforeRoundingToKopecks() {
        long twoDays = 1_000_000L * 1500 + 500_000L * 1450;
        assertEquals(610L, BankKeyRates.roundedDailyInterest(twoDays));
        assertEquals(0, BankKeyRates.roundedDailyInterest(BankKeyRates.DAILY_DENOMINATOR / 2 - 1));
        assertEquals(1, BankKeyRates.roundedDailyInterest(BankKeyRates.DAILY_DENOMINATOR / 2));
    }
}
