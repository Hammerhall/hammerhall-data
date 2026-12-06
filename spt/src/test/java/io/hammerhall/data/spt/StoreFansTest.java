package io.hammerhall.data.spt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правило «клиент «Кременъ» — болельщик»: ≈ 10 %, от seed не зависит. */
class StoreFansTest {
    @Test
    void shareAndStability() {
        int n = 200_000, fans = 0;
        for (long id = 1; id <= n; id++) if (StoreFans.isFan(id)) fans++;
        double share = fans / (double) n;
        assertTrue(share > 0.095 && share < 0.105, "доля " + share);
        assertTrue(StoreFans.isFan(firstFan()) && StoreFans.isFan(firstFan()));
    }

    static long firstFan() {
        for (long id = 1; ; id++) if (StoreFans.isFan(id)) return id;
    }
}
