package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила поведений, которые проверяются без сборки: деньги, маски карт, наличные купюрами, рельсы ЕС. */
class BehaveRulesTest {
    @Test
    void wholeUnitCurrenciesHaveNoCents() {
        assertEquals(0, Levels.money("JPY", 123_456.0) % 100);
        assertEquals(0, Levels.money("KRW", 9_999_949.0) % 100);
        assertEquals(12_346, Levels.money("RUB", 12_345.6));
        assertTrue(Levels.money("USD", 0.2) >= 1);
    }

    @Test
    void transfersAreRound() {
        assertEquals(0, Levels.round("RUB", 1_234_567.0) % 5_000); // 12 345,67 ₽ → кратно 50 ₽
        assertEquals(0, Levels.round("USD", 4_321.0) % 100);       // 43,21 $ → целые доллары
        assertTrue(Levels.round("EUR", 10.0) >= 100);
    }

    @Test
    void cashComesInBanknotes() {
        Rng r = new Rng(7);
        for (int i = 0; i < 200; i++) {
            long rub = Spending.cashAmount(null, "RUB", 90_000_00L, r);
            assertEquals(0, rub % 10_000, "кратно 100 ₽: " + rub);
            long jpy = Spending.cashAmount(null, "JPY", 300_000_00L, r);
            assertEquals(0, jpy % 100_000, "кратно 1 000 ¥: " + jpy);
        }
    }

    @Test
    void cardMasksKeepSchemeRanges() {
        Rng r = new Rng(11);
        for (int i = 0; i < 100; i++) {
            String mir = Cards.pan("mir", r);
            assertTrue(mir.matches("220[0-4] \\*{4} \\*{4} \\d{4}"), mir);
            assertTrue(Cards.pan("visa", r).startsWith("4"));
            assertTrue(Cards.pan("mastercard", r).matches("5[1-5]\\d\\d .*"));
            assertTrue(Cards.pan("unionpay", r).startsWith("62"));
        }
    }

    @Test
    void euroAreaIsFourBanks() {
        assertTrue(Habits.eu("DEU") && Habits.eu("FRA") && Habits.eu("ITA") && Habits.eu("ESP"));
        assertFalse(Habits.eu("GBR"));
        assertFalse(Habits.eu("RUS"));
    }

    @Test
    void namesAreMasked() {
        Rng r = new Rng(3);
        assertTrue(Names.person("RUS", r).matches("[А-ЯЁ][а-яё]+ [А-Я]\\."));
        assertEquals("Анна К.", Names.self("Анна", "Козлова"));
    }
}
