package io.hammerhall.data.spt.people;

import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Имена: транслитерация, иностранные пары по стране, швы сопоставления. */
class NamesTest {
    @Test
    void latin() {
        assertEquals("Semyon Shchukin", Names.latin("Семён") + " " + Names.latin("Щукин"));
        assertEquals("Darya", Names.latin("Дарья"));
        assertEquals("Ilyin", Names.latin("Ильин"));
    }

    @Test
    void foreignPairs() {
        Names n = new Names(Map.of("m", new TreeMap<>(Map.of("Иван", 1))), Map.of("m", new TreeMap<>(Map.of("Петров", 1))));
        Names.Name br = n.male("BRA", new Rng(1));
        assertTrue(br.first().matches("\\p{IsCyrillic}+") && br.firstEn().matches("[A-Za-z]+"), br.toString());
        Names.Name ru = n.male("RUS", new Rng(1));
        assertEquals("Ivan", ru.firstEn());
        for (String c : new String[]{"HRV", "PRT", "PRY", "SRB", "CIV", "UZB"}) assertTrue(n.hasCountry(c), c);
    }

    @Test
    void seams() {
        assertEquals("Семенов", Names.yo("Семёнов"));
        assertNull(Names.yo("Иванов"));
        assertNotEquals("Кузнецова", Names.typo("Кузнецова", new Rng(3)));
    }
}
