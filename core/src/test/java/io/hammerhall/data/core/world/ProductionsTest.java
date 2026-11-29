package io.hammerhall.data.core.world;

import io.hammerhall.data.core.time.RuCalendar;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** План своих проектов «Свартальвхейма»: состав, рабочие дни, порядок блоков, премьеры против окна. */
class ProductionsTest {
    static final LocalDate WINDOW = LocalDate.of(2025, 10, 1), NOW = LocalDate.of(2027, 9, 1);

    @Test
    @DisplayName("14 проектов: 10 сериалов по 8 серий и 4 фильма; 4 сняты до окна, 8 — в окне, 2 к «сейчас» не вышли")
    void composition() {
        List<Productions.Project> p = Productions.plan();
        assertSame(p, Productions.plan(), "план — один на прогон");
        assertEquals(14, p.size());
        assertEquals(10, p.stream().filter(x -> x.kind() == Productions.Kind.SERIES && x.episodes() == 8).count());
        assertEquals(4, p.stream().filter(x -> x.kind() == Productions.Kind.FILM && x.episodes() == 1).count());
        assertEquals(4, p.stream().filter(x -> x.shootTo().isBefore(WINDOW)).count(), "сняты до окна");
        for (Productions.Project x : p) {
            if (x.id() <= 4) assertFalse(x.premiere().isBefore(WINDOW), "премьера снятого до окна — в окне: " + x.id());
            else if (x.id() <= 12) assertTrue(x.premiere().isBefore(NOW), "премьера — до «сейчас»: " + x.id());
            else assertFalse(x.premiere().isBefore(NOW), "к «сейчас» не вышел: " + x.id());
            assertTrue(x.greenlit().isBefore(x.shootFrom()) && x.shootTo().isBefore(x.premiere()));
            assertEquals(x.blocks().getFirst().from(), x.shootFrom());
            assertEquals(x.blocks().getLast().to(), x.shootTo());
            assertTrue(x.budgetRub() >= 100_000_000L && x.budgetRub() <= 300_000_000L, "бюджет " + x.budgetRub());
            for (Productions.Project y : p) {
                if (y.id() < x.id()) assertTrue(Math.abs(y.premiere().toEpochDay() - x.premiere().toEpochDay()) >= 21,
                        "премьеры чаще трёх недель: " + y.id() + ", " + x.id());
            }
        }
    }

    @Test
    @DisplayName("Блоки: павильон — первый и последний, выезды между; только рабочие дни, не пересекаются, город — из списка")
    void blocks() {
        RuCalendar cal = new RuCalendar();
        Set<String> airports = new HashSet<>();
        for (Productions.City c : Productions.CITIES) assertTrue(airports.add(c.airport()), "аэропорт дважды: " + c.airport());
        for (Productions.Project x : Productions.plan()) {
            List<Productions.Block> b = x.blocks();
            assertTrue(b.getFirst().pavilion() && b.getLast().pavilion(), "проект " + x.id());
            assertTrue(b.size() >= 3 && b.stream().filter(k -> !k.pavilion()).count() >= 1);
            LocalDate prev = null;
            for (int i = 0; i < b.size(); i++) {
                Productions.Block k = b.get(i);
                assertEquals(i + 1, k.no());
                assertEquals(x.id(), k.project());
                assertTrue(cal.isWorking(k.from()) && cal.isWorking(k.to()), "блок в выходной: " + k);
                if (prev != null) assertTrue(k.from().isAfter(prev), "блоки пересекаются: " + k);
                int days = 0;
                for (LocalDate d = k.from(); !d.isAfter(k.to()); d = d.plusDays(1)) if (cal.isWorking(d)) days++;
                assertEquals(k.days(), days, "съёмочных дней: " + k);
                if (k.pavilion()) {
                    assertNull(k.city());
                    assertEquals(0, k.travellers());
                    assertEquals(Productions.MOSCOW, k.cityId());
                } else {
                    assertSame(k.city(), Productions.city(k.city().airport()));
                    assertTrue(k.days() >= 6 && k.days() <= 20 && k.travellers() >= 16 && k.travellers() <= x.crew());
                }
                prev = k.to();
            }
        }
        assertTrue(Productions.city("SVO") == null && Productions.city("IAR").byTrain() && !Productions.city("LED").byTrain());
    }
}
