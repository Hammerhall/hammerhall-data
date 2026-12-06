package io.hammerhall.data.gam.play;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Правила подбора и рангов. */
class RulesTest {
    @Test
    void relaxStepByWait() {
        assertEquals(0, Matchmaker.step(0));
        assertEquals(0, Matchmaker.step(14));
        assertEquals(1, Matchmaker.step(15));
        assertEquals(1, Matchmaker.step(29));
        assertEquals(2, Matchmaker.step(30));
        assertEquals(2, Matchmaker.step(59));
        assertEquals(3, Matchmaker.step(60));
        assertEquals(3, Matchmaker.step(600));
    }

    @Test
    void ranksByFiftyPointsFromThousand() {
        assertEquals("thrall_4", PlayTables.RANKS.get(Matches.div(900)));
        assertEquals("thrall_3", PlayTables.RANKS.get(Matches.div(1050)));
        assertEquals("huskarl_4", PlayTables.RANKS.get(Matches.div(1400)));
        assertEquals("konung_1", PlayTables.RANKS.get(Matches.div(2400)));
        assertEquals(25, PlayTables.RANKS.size());
    }
}
