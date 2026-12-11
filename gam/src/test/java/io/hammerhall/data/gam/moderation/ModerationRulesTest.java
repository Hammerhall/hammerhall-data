package io.hammerhall.data.gam.moderation;

import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила модерации без входов: компактный JSON, смены и очередь, состав сотрудников. */
class ModerationRulesTest {
    @Test
    void compactJsonIsCanonical() {
        String s = new Js().reset().obj().str("text", "ну ты и [оскорбление]").num("seq", 5).bool("friends", false)
                .numOrNull("score", -1).arr("lines").obj().num("at", 1_760_000_000L).endObj().endArr().endObj().done();
        assertEquals("{\"text\":\"ну ты и [оскорбление]\",\"seq\":5,\"friends\":false,\"score\":null,\"lines\":[{\"at\":1760000000}]}", s);
        assertEquals(s, Json.canonical(s));
        assertThrows(IllegalArgumentException.class, () -> new Js().reset().obj().str("t", "a\"b"));
    }

    @Test
    void shiftsCoverTheDay() {
        long t0 = LocalDate.of(2026, 3, 4).atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond();
        for (int h = 0; h < 24; h++) {
            boolean any = false;
            for (int s = 0; s < 4; s++) any |= Staff.onShift(s, t0 + h * 3600L);
            assertTrue(any, "час " + h + " UTC без смены");
        }
        assertTrue(Staff.onShift(0, t0 + 3 * 3600L), "утро — 06:00 МСК = 03:00 UTC");
        assertTrue(Staff.onShift(3, t0 + 20 * 3600L), "ночь — 23:00 МСК");
    }

    @Test
    void staffAndQueue() {
        RandomStreams rs = new RandomStreams(1);
        LocalDate from = LocalDate.of(2025, 10, 1), now = LocalDate.of(2027, 9, 1);
        for (double scale : new double[]{0.01, 0.1, 1}) {
            int n = Staff.count(scale);
            Staff st = Staff.build(n, rs.stream("moderation.staff"), from, now, new long[0][]);
            assertEquals(n, st.n);
            // каждый час окна кто-то на смене и работает
            long a = from.atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond(), b = now.atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond();
            for (long t = a; t < b; t += 3 * 3600 + 1234) {
                boolean any = false;
                for (int i = 0; i < st.n; i++) any |= st.works(i, t) && Staff.onShift(st.shift[i], t);
                assertTrue(any, "никого на смене: " + t);
            }
        }
        Staff st = Staff.build(8, rs.stream("moderation.staff"), from, now, new long[0][]);
        Rng r = new Rng(3);
        long sat = LocalDate.of(2026, 3, 7).atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond() + 12 * 3600;
        long wed = sat - 3 * 86_400L;
        assertTrue(st.slow(sat) && !st.slow(wed));
        double ws = 0, wd = 0;
        for (int i = 0; i < 2000; i++) {
            ws += Math.log(st.delay(sat, r, 1));
            wd += Math.log(st.delay(wed, r, 1));
        }
        assertTrue(ws / 2000 - wd / 2000 > 0.5, "в выходные очередь дольше");
    }
}
