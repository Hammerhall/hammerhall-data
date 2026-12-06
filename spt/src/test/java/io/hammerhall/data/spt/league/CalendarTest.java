package io.hammerhall.data.spt.league;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Календарь: Бергер — каждая пара дома и в гостях; окна туров — вне пауз и окон сборных. */
class CalendarTest {
    @Test
    void bergerHomeAndAway() {
        for (int n : new int[]{16, 18}) {
            List<List<int[]>> fx = Calendar.berger(n);
            assertEquals(2 * (n - 1), fx.size());
            Set<String> pairs = new HashSet<>();
            for (List<int[]> round : fx) {
                Set<Integer> seen = new HashSet<>();
                for (int[] p : round) {
                    assertTrue(seen.add(p[0]) && seen.add(p[1]), "клуб дважды в туре");
                    assertTrue(pairs.add(p[0] + ">" + p[1]), "пара дважды");
                }
                assertEquals(n, seen.size());
            }
            assertEquals(n * (n - 1), pairs.size());
        }
    }

    @Test
    void windowsAvoidBreaks() {
        for (int y = 2025; y <= 2026; y++) {
            Calendar.Dates d = new Calendar.Dates(y);
            for (int[] spec : new int[][]{{30, 0}, {34, 1}}) {
                LocalDate first = spec[1] == 0 ? d.asgardFirst : d.midgardFirst;
                List<Calendar.Window> ws = Calendar.leagueWindows(d, spec[0], first);
                assertEquals(spec[0], ws.size());
                for (Calendar.Window w : ws) {
                    for (LocalDate x = w.from(); !x.isAfter(w.to()); x = x.plusDays(1)) assertFalse(d.blocked(x), x.toString());
                }
                for (int i = 1; i < ws.size(); i++) assertTrue(ws.get(i).from().isAfter(ws.get(i - 1).to()));
            }
        }
        Calendar.Dates d = new Calendar.Dates(2025);
        assertTrue(d.blocked(LocalDate.of(2025, 12, 8)) && d.blocked(LocalDate.of(2026, 2, 26)), "зимняя пауза 08.12–26.02");
        assertFalse(d.blocked(LocalDate.of(2026, 2, 28)));
    }
}
