package io.hammerhall.data.core.world;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Правила «кто из людей соседей — тот же человек» ({@link BankPeople}, {@link MovieCodes}, {@link ExchangeUsers}):
 * значения — те, с которыми выпущены {@code bnk-data-v1}, {@code mov-data-v1}, {@code crp-data-v1}; от seed прогона не
 * зависят; меньший профиль — часть большего.
 */
class WorldPeopleTest {
    private static String first(java.util.function.LongPredicate p) {
        StringBuilder sb = new StringBuilder();
        int k = 0;
        for (long id = 1; k < 8; id++) if (p.test(id)) sb.append(k++ == 0 ? "" : ",").append(id);
        return sb.toString();
    }

    @Test
    void bankSameRuleAsReleased() {
        assertEquals("1,26,41,46,62,77,80,98", first(id -> BankPeople.storeClient(id, 1.0)));
        assertEquals("8,9,13,18,22,29,54,74", first(id -> BankPeople.movieClient(id, 1.0)));
        assertEquals(0.0056048411324672864, BankPeople.airDraw("00044D"));
        assertEquals(0.8414438810891969, BankPeople.airDraw("0A1B2C"));
        assertEquals(14_000, BankPeople.airPassengers("RUS", 1.0));
        assertEquals(60, BankPeople.airPassengers("DEU", 0.01));
        assertEquals(1, BankPeople.airPassengers("DEU", 0.0001));
    }

    @Test
    void bankSharesAndProfiles() {
        int n = 400_000, store = 0, movie = 0;
        for (long id = 1; id <= n; id++) {
            if (BankPeople.storeClient(id, 1.0)) store++;
            if (BankPeople.movieClient(id, 1.0)) movie++;
            if (BankPeople.storeClient(id, 0.1)) assertTrue(BankPeople.storeClient(id, 1.0), "medium ⊂ full");
            if (BankPeople.movieClient(id, 0.01)) assertTrue(BankPeople.movieClient(id, 0.1), "small ⊂ medium");
        }
        assertEquals(0.065, store / (double) n, 0.002);
        assertEquals(0.08, movie / (double) n, 0.002);
    }

    @Test
    void movieCodesSameRuleAsReleased() {
        assertEquals(0.029777926209830663, MovieCodes.rng("ABCD-EFGH-JKLM-NPQR").nextDouble());
        assertEquals(0.2220528600670556, MovieCodes.rng("2345-6789-ABCD-EFGH").nextDouble());
        assertTrue(MovieCodes.buyerDraw("ABCD-EFGH-JKLM-NPQR", MovieCodes.GIFT_CARD));
        assertTrue(MovieCodes.buyerDraw("2345-6789-ABCD-EFGH", MovieCodes.GIFT_CARD), "0,222 < 0,25");
        assertFalse(MovieCodes.buyerDraw(MovieCodes.GIFT_CARD, 0.25));
        assertTrue(MovieCodes.buyerMay(false, 16) && MovieCodes.buyerMay(false, 75));
        assertFalse(MovieCodes.buyerMay(true, 30) || MovieCodes.buyerMay(false, 15) || MovieCodes.buyerMay(false, 76));
    }

    @Test
    void exchangeSameRuleAsReleased() {
        assertEquals(0.27286827177615214, ExchangeUsers.draw(1));
        assertEquals(0.08260722952398136, ExchangeUsers.draw(2));
        assertEquals(2.2 * 1.5, ExchangeUsers.weight("m", 1996, 1_200_000));
        assertEquals(0.7, ExchangeUsers.weight("f", 1990, 0));
        assertEquals(0, ExchangeUsers.weight("m", 2010, 2_000_000));
        assertTrue(ExchangeUsers.eligible(LocalDate.of(2020, 1, 1), null));
        assertFalse(ExchangeUsers.eligible(LocalDate.of(2020, 1, 1), LocalDate.of(2026, 3, 1)));
        assertFalse(ExchangeUsers.eligible(LocalDate.of(2027, 5, 1), null));
        // жребий 0,0826: при p = 0,1 — выбран в full, не выбран в medium
        assertTrue(ExchangeUsers.picked(2, 1, 250_000, false, 1.0));
        assertFalse(ExchangeUsers.picked(2, 1, 250_000, false, 0.1));
        assertTrue(ExchangeUsers.picked(2, 1, 1_000_000, true, 1.0), "«база ЦБ» — × 6");
    }
}
