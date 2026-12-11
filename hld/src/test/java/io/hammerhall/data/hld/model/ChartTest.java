package io.hammerhall.data.hld.model;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** План счетов: коды уникальны, у субсчёта есть родитель, каждый балансовый счёт для проводок попадает в строки РСБУ и МСФО. */
class ChartTest {
    @Test
    void codesUniqueAndParentsExist() {
        Set<String> seen = new HashSet<>();
        for (Chart.Account a : Chart.all()) {
            assertTrue(seen.add(a.code()), "дважды: " + a.code());
            if (a.parent() != null) assertNotNull(Chart.get(a.parent()));
        }
    }

    @Test
    void everyPostableAccountMapsToReportLines() {
        for (Chart.Account a : Chart.all()) {
            if (!a.postable() || a.code().equals("90.09") || a.code().equals("91.09") || a.code().equals("99.01")) continue;
            for (boolean debit : new boolean[]{true, false}) {
                assertNotNull(Reports.ras(a.code(), debit), "РСБУ: " + a.code());
                assertNotNull(Reports.ifrs(a.code(), debit), "МСФО: " + a.code());
            }
        }
    }

    @Test
    void groupCodesAreUnique() {
        Set<String> codes = new HashSet<>();
        for (Group.Entity e : Group.ENTITIES) assertTrue(codes.add(e.code()));
        assertTrue(Group.ENTITIES.size() == 12);
    }
}
