package io.hammerhall.data.mov.site;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.world.Productions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Своё кино «Свартальвхейма»: проекты по плану, серии по четвергам, группа без имён настоящих людей, перелёты по рейсам. */
class OriginalsTest {
    static Originals build(Set<String> realNames) {
        return Originals.build(new RandomStreams(20261123L), SiteModule.defaultTexts(), StubInput.flights(), Set.of(), realNames);
    }

    @Test
    @DisplayName("14 проектов по плану: серий 10 × 8 + 4 фильма, группа — по числу плана, имена разные")
    void composition() {
        Originals o = build(Set.of());
        assertEquals(14, o.originals.size());
        assertEquals(84, o.episodes.size());
        Set<String> names = new HashSet<>();
        for (Productions.Project p : Productions.plan()) {
            assertEquals(p.crew(), o.crew.stream().filter(m -> m.original() == p.id()).count(), "группа " + p.id());
        }
        for (Originals.Person m : o.crew) assertTrue(names.add(m.name()), "имя дважды: " + m.name());
        // серии: первые две — в день премьеры, дальше раз в неделю
        Productions.Project first = Productions.plan().getFirst();
        assertEquals(Originals.releaseAt(first.premiere(), 1), Originals.releaseAt(first.premiere(), 2));
        assertEquals(7 * 86_400L, Originals.releaseAt(first.premiere(), 3) - Originals.releaseAt(first.premiere(), 2));
    }

    @Test
    @DisplayName("Имя человека группы не совпадает с именем настоящего человека снимка (с точностью до «ё» и регистра)")
    void noRealNames() {
        Set<String> real = new HashSet<>();
        for (Originals.Person m : build(Set.of()).crew) real.add(SiteInput.nameKey(m.name()));
        for (Originals.Person m : build(real).crew) assertFalse(real.contains(SiteInput.nameKey(m.name())), m.name());
        assertEquals("петр алексеев", SiteInput.nameKey("  Пётр   Алексеев "));
    }

    @Test
    @DisplayName("Название своего, совпавшее с фильмом снимка, — ошибка, а не тихий двойник")
    void titleClash() {
        assertThrows(IllegalStateException.class, () -> Originals.build(new RandomStreams(1), SiteModule.defaultTexts(),
                Flights.NONE, Set.of("кедровый лог"), Set.of()));
    }

    @Test
    @DisplayName("Перелёты: туда — из Москвы до блока, обратно — после; на павильон и поездом — без перелётов")
    void trips() {
        Originals o = build(Set.of());
        assertFalse(o.trips.isEmpty());
        for (Originals.Trip t : o.trips) {
            Productions.Block b = o.blocks.get(t.block() - 1).plan();
            assertFalse(b.pavilion() || b.city().byTrain(), "блок " + t.block());
            long from = SiteRules.mskMidnight(b.from()), to = SiteRules.mskMidnight(b.to().plusDays(1));
            if (t.back()) assertTrue(t.departure() >= to, "обратно до конца блока");
            else assertTrue(t.departure() < from, "туда после начала блока");
        }
        // без рейсов — без перелётов
        Originals none = Originals.build(new RandomStreams(20261123L), SiteModule.defaultTexts(), Flights.NONE, Set.of(), Set.of());
        assertTrue(none.trips.isEmpty());
    }

    @Test
    @DisplayName("Записи входа: id по проекту и серии, серия знает следующую, у фильма — без серии")
    void entries() {
        Originals o = build(Set.of());
        List<SiteInput.Movie> e = o.entries();
        assertEquals(84, e.size());
        SiteInput.Movie ep1 = e.getFirst();
        assertEquals(Originals.ID_BASE + 101, ep1.id());
        assertEquals(Originals.ID_BASE + 102, ep1.next()[0]);
        assertEquals(-1, ep1.seriesId());
        SiteInput.Movie film = e.stream().filter(m -> m.id() == Originals.ID_BASE + 301).findFirst().orElseThrow();
        assertNull(film.seriesNo());
        assertEquals(0, film.next().length);
        SiteInput in = new SiteInput(List.of(), 0).withOriginals(e);
        assertEquals(0, in.real());
        assertEquals(1, in.originalId(0));
        assertEquals(0, in.canonical(5));
        assertEquals(6, in.episodeNo(5));
    }
}
