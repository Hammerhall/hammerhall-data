package io.hammerhall.data.gam.replay;

import io.hammerhall.data.core.random.RandomStreams;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Записи поединков: сумма состояния, правило ящика и пересчёт мира — на модельных поединках. */
class DuelTest {
    @Test
    void stateHashIsFnv1aOfInt32LittleEndian() {
        // значения посчитаны отдельно (Python, struct.pack('<i'))
        assertEquals(8979058792569988076L, Duel.hash(1, 1000, 2000, 100, 3000, 2000, 100));
        assertEquals(7248534581323299754L, Duel.hash(4500, -5, 2, 0, 3990, 3999, 75));
    }

    @Test
    void replaysRecomputeAndRepeat() throws Exception {
        RandomStreams rs = new RandomStreams(42);
        for (long m = 1; m <= 40; m++) {
            double s1 = 1200 + (m * 37) % 900, s2 = 1300 + (m * 53) % 800;
            int p1 = 20 + (int) (m * 7 % 140), p2 = 30 + (int) (m * 11 % 120);
            ReplayModule.Buffer b = new ReplayModule.Buffer();
            Duel.Result r = Duel.run(rs, m, s1, s2, p1, p2, b);
            assertNull(ReplayModule.verify(m, b), "запись " + m);
            assertTrue(r.rounds1() <= 2 && r.rounds2() <= 2 && r.rounds1() + r.rounds2() <= 3);
            Duel.Result again = Duel.simulate(rs, m, s1, s2, p1, p2);
            assertEquals(r.rounds1(), again.rounds1());
            assertEquals(r.durationSec(), again.durationSec());
            assertEquals(b.ticks.size(), b.hash.size());
        }
    }
}
