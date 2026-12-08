package io.hammerhall.data.net.alerts;

import io.hammerhall.data.net.Clock;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Календарь выкаток и окна скорости сгорания. */
class CalendarRulesTest {
    @Test
    void freezeWindows() {
        assertTrue(Clock.freeze(LocalDate.of(2026, 12, 24)));
        assertTrue(Clock.freeze(LocalDate.of(2027, 1, 10)));
        assertFalse(Clock.freeze(LocalDate.of(2027, 1, 11)));
        assertTrue(Clock.freeze(LocalDate.of(2026, 11, 11)));
        assertFalse(Clock.freeze(LocalDate.of(2026, 11, 15)));
        assertFalse(Clock.freeze(LocalDate.of(2026, 12, 23)));
    }

    @Test
    void burnRateWindowsAreKnown() {
        assertEquals(2, RuleEval.window(60));
        assertEquals(4, RuleEval.window(4320));
        assertThrows(IllegalArgumentException.class, () -> RuleEval.window(7));
    }
}
