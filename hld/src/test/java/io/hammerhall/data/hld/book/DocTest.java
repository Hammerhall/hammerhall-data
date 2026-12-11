package io.hammerhall.data.hld.book;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Ввод остатков: строки с многими дебетами и кредитами делятся на простые проводки Дт — Кт. */
class DocTest {
    private static Doc opening() {
        Doc d = new Doc(1, "opening", LocalDate.of(2025, 9, 30), 0);
        d.dr("51", 700);
        d.dr("01.01", 500);
        d.dr("58.01", 300);
        d.cr("02.01", 200);
        d.cr("80", 1000);
        d.cr("84.01", 300);
        return d;
    }

    @Test
    void pairUpGivesOneDebitAndOneCreditPerEntry() {
        Doc d = opening().pairUp();
        Map<Integer, long[]> entries = new HashMap<>();
        for (Line l : d.lines()) {
            long[] v = entries.computeIfAbsent(l.entry(), k -> new long[4]);
            v[l.debit() ? 0 : 1] += l.amount();
            v[l.debit() ? 2 : 3]++;
        }
        for (long[] v : entries.values()) {
            assertEquals(v[0], v[1], "Дт = Кт в проводке");
            assertEquals(1, v[2]);
            assertEquals(1, v[3]);
        }
        assertEquals(4, entries.size());
    }

    @Test
    void pairUpKeepsAccountTotals() {
        Map<String, Long> before = totals(opening()), after = totals(opening().pairUp());
        assertEquals(before, after);
    }

    @Test
    void pairUpRejectsUnbalanced() {
        Doc d = new Doc(1, "opening", LocalDate.of(2025, 9, 30), 0);
        d.dr("51", 100);
        d.cr("80", 90);
        assertThrows(IllegalStateException.class, d::pairUp);
    }

    private static Map<String, Long> totals(Doc d) {
        Map<String, Long> m = new HashMap<>();
        for (Line l : d.lines()) m.merge((l.debit() ? "Дт " : "Кт ") + l.account(), l.amount(), Long::sum);
        return m;
    }
}
