package io.hammerhall.data.bnk.people;

import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Имена: транслитерация пассажиров туда и обратно, отчество, пол, швы. */
class NamesTest {
    static Names names() {
        TreeMap<String, Integer> m = new TreeMap<>(Map.of("Артём", 3, "Семён", 2, "Илья", 1));
        TreeMap<String, Integer> f = new TreeMap<>(Map.of("Дарья", 2, "Алёна", 1));
        TreeMap<String, Integer> lm = new TreeMap<>(Map.of("Соловьёв", 1, "Петров", 4));
        TreeMap<String, Integer> lf = new TreeMap<>(Map.of("Соловьёва", 1, "Петрова", 4));
        return new Names(Map.of("m", m, "f", f), Map.of("m", lm, "f", lf));
    }

    @Test
    void latinLikePassengers() {
        assertEquals("Semyon Naumov", Names.latin("Семён") + " " + Names.latin("Наумов"));
        assertEquals("Darya", Names.latin("Дарья"));
        assertEquals("Vasilyeva", Names.latin("Васильева"));
        assertEquals("Ilyin", Names.latin("Ильин"));
        assertEquals("Shchukin", Names.latin("Щукин"));
        assertEquals("Belykh", Names.latin("Белых"));
    }

    @Test
    void cyrillicBackFromPassengers() {
        Names n = names();
        assertEquals("Семён", n.ruFromLatin("Semyon", "m", false));
        assertEquals("Соловьёва", n.ruFromLatin("Solovyova", "f", true));
        assertEquals("Татьяна", Names.cyrillic("Tatyana", false));
        assertEquals("Ульянова", Names.cyrillic("Ulyanova", true));
        assertEquals("Ляшенко", Names.cyrillic("Lyashenko", true));
        assertEquals("Дмитрий", Names.cyrillic("Dmitriy", false));
        assertEquals("Сергей", Names.cyrillic("Sergey", false));
        assertEquals("Мария", Names.cyrillic("Mariya", false));
        assertEquals("Белая", Names.cyrillic("Belaya", true));
        assertEquals("Ерёмина", Names.cyrillic("Eryomina", true));
        for (String w : new String[]{"Tatyana", "Vasilyeva", "Grigoryev", "Lukyanov", "Ilyina", "Zhuravleva", "Shchukin"}) {
            assertEquals(w, Names.latin(Names.cyrillic(w, true)), w);
        }
    }

    @Test
    void patronymicAndSex() {
        Rng r = new Rng(7);
        String p = Names.patronymic("f", r);
        assertTrue(p.endsWith("на") || p.endsWith("ична"), p);
        Names n = names();
        assertEquals("f", n.sexOf("USA", "Jennifer", r));
        assertEquals("m", n.sexOf("JPN", "Haruto", r));
        assertEquals("f", n.sexOf("ITA", "Giulia", r));
        assertEquals("m", n.ruSexOfLatin("Oleg", "Leonov"));
        assertEquals("f", n.ruSexOfLatin("Alina", "Belykh"));
    }

    @Test
    void seams() {
        Rng r = new Rng(1);
        assertEquals("Семенов", Names.yo("Семёнов", r));
        assertNull(Names.yo("Иванов".replace('е', 'а'), r));
        String t = Names.typo("Кузнецова", new Rng(3));
        assertNotEquals("Кузнецова", t);
        assertEquals("Кузнецова".length(), t.length() - (t.length() > 9 ? 1 : 0));
        assertArrayEquals(new String[]{"Ali", "Al Mansouri"}, PeopleModule.splitName("Ali Al Mansouri"));
    }
}
