package io.hammerhall.data.spt;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.world.StoreFans;
import io.hammerhall.data.spt.people.Names;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Швы болельщиков-клиентов «Кременъ» («ё/е», опечатка в фамилии) узнаёт общее правило {@link StoreFans#sameLastName}:
 * по нему банк находит своих клиентов среди болельщиков.
 */
class StoreFansSeamsTest {
    @Test
    void bankRecognizesSportSeams() {
        RandomStreams.Stream s = new RandomStreams(1).stream("test.seams");
        List<String> names = List.of("Иванова", "Королёва", "Ёлкин", "Щербаков", "Ли", "Ким", "Оо", "Аннаева",
                "Соловьёва", "Петров-Водкин");
        for (String n : names) {
            String y = Names.yo(n);
            if (y != null) assertTrue(StoreFans.sameLastName(n, y), n + " → " + y);
            for (int k = 0; k < 500; k++) {
                Rng r = s.at(n.hashCode(), k);
                String t = Names.typo(n, r);
                assertTrue(StoreFans.sameLastName(n, t), n + " → " + t);
            }
        }
    }
}
