package io.hammerhall.data.core.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правило «клиент «Кременъ» — болельщик»: ≈ 10 %, от seed не зависит; фамилия болельщика — та же или со швом. */
class StoreFansTest {
    @Test
    void shareAndStability() {
        int n = 200_000, fans = 0;
        for (long id = 1; id <= n; id++) if (StoreFans.isFan(id)) fans++;
        double share = fans / (double) n;
        assertTrue(share > 0.095 && share < 0.105, "доля " + share);
        assertTrue(StoreFans.isFan(firstFan()) && StoreFans.isFan(firstFan()));
    }

    /** Правило — то же, что в выпуске spt-data-v1: первые болельщики среди номеров клиентов. */
    @Test
    void sameRuleAsReleased() {
        StringBuilder sb = new StringBuilder();
        int k = 0;
        for (long id = 1; k < 8; id++) {
            if (StoreFans.isFan(id)) {
                sb.append(k++ == 0 ? "" : ",").append(id);
            }
        }
        assertEquals(FIRST_FANS, sb.toString());
    }

    /** Первые болельщики под правилом, с которым выпущен spt-data-v1 (поток «spt.fans.store», seed 0, доля 0,10). */
    static final String FIRST_FANS = "17,20,37,45,61,64,66,67";

    @Test
    void lastNameSeams() {
        assertTrue(StoreFans.sameLastName("Иванова", "Иванова"));
        assertTrue(StoreFans.sameLastName("Королёва", "Королева"), "ё → е");
        assertTrue(StoreFans.sameLastName("Ёлкин", "Елкин"), "Ё → Е");
        assertTrue(StoreFans.sameLastName("Иванова", "Ивнаова"), "соседние буквы местами");
        assertTrue(StoreFans.sameLastName("Иванова", "Иваннова"), "буква удвоена");
        assertTrue(StoreFans.sameLastName("Ли", "Лии"), "короткая — последняя буква удвоена");
        assertFalse(StoreFans.sameLastName("Королева", "Королёва"), "шов только ё → е");
        assertFalse(StoreFans.sameLastName("Иванова", "Иванов"));
        assertFalse(StoreFans.sameLastName("Иванова", "Ивановаа" + "а"));
        assertFalse(StoreFans.sameLastName("Иванова", "Петрова"));
        assertFalse(StoreFans.sameLastName("Иванова", "Ианвова"), "буквы не соседние");
        assertFalse(StoreFans.sameLastName("Иванова", "Иванава"), "замена буквы — не шов");
    }

    static long firstFan() {
        for (long id = 1; ; id++) if (StoreFans.isFan(id)) return id;
    }
}
