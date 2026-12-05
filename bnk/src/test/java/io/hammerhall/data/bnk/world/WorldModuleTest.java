package io.hammerhall.data.bnk.world;

import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Справочники модуля world без входов: MCC, лексиконы названий, генераторы имён, отображение long → int. */
class WorldModuleTest {
    /** Известные сети и марки — не должны появиться в выдуманных названиях. */
    static final List<String> FAMOUS = List.of("пятёрочка", "магнит", "перекрёсток", "ашан", "дикси", "лента", "вкусвилл",
            "техносила", "эльдорадо", "м.видео", "евросеть", "связной", "walmart", "target", "costco", "tesco", "sainsbury",
            "aldi", "lidl", "carrefour", "esselunga", "mercadona", "starbucks", "mcdonald", "burger king", "kfc", "subway",
            "zara", "h&m", "ikea", "uniqlo", "7-eleven", "lawson", "familymart", "emart", "lotte", "migros", "bim",
            "reliance", "big bazaar", "pão de açúcar", "boots", "walgreens", "cvs", "shell", "lukoil", "лукойл", "газпром");

    @Test
    void mccTableIsComplete() throws IOException {
        List<WorldModule.Mcc> mccs = WorldModule.loadMcc();
        assertEquals(70, mccs.size());
        Set<String> codes = new HashSet<>();
        for (WorldModule.Mcc m : mccs) {
            assertTrue(m.code().matches("\\d{4}"), m.code());
            assertTrue(codes.add(m.code()), "повтор " + m.code());
            assertFalse(m.category().isBlank(), m.code());
            assertTrue(m.weight() >= 0 && m.online() >= 0 && m.online() <= 1 && m.medianRub() > 0, m.code());
            for (var e : m.kinds().entrySet()) {
                assertTrue(e.getValue().length > 0 && !e.getValue()[0].isBlank(), m.code() + " " + e.getKey());
            }
        }
        assertTrue(codes.containsAll(List.of("5411", "5812", "5912", "6011", "4511", "5732", "4899")));
    }

    @Test
    void everyBankCountryHasLexicon() throws IOException {
        Map<String, WorldModule.Lexicon> names = WorldModule.loadNames();
        for (Bank b : WorldModule.BANKS) {
            WorldModule.Lexicon lx = names.get(b.country());
            assertTrue(lx != null, b.country());
            assertEquals(15, lx.org().length, b.country());
            assertEquals(15, lx.ind().length, b.country());
            assertTrue(lx.legal().length > 0, b.country());
            assertTrue(lx.core().length > 0 || lx.a().length > 0, b.country());
        }
    }

    @Test
    void namesAreInventedAndInLocalScript() throws IOException {
        List<WorldModule.Mcc> mccs = WorldModule.loadMcc();
        Map<String, WorldModule.Lexicon> names = WorldModule.loadNames();
        Rng r = new Rng(7);
        for (Bank b : WorldModule.BANKS) {
            WorldModule.Lexicon lx = names.get(b.country());
            for (int i = 0; i < 2000; i++) {
                WorldModule.Mcc m = mccs.get(r.nextInt(mccs.size()));
                String n = WorldModule.Impl.merchantName(lx, m, r);
                String o = WorldModule.Impl.orgName(lx, r.nextInt(15), r);
                for (String s : List.of(n, o)) {
                    assertFalse(s.isBlank() || s.contains("  ") || s.contains("\t"), "«" + s + "»");
                    String low = s.toLowerCase(Locale.ROOT);
                    for (String f : FAMOUS) assertFalse(low.matches("(?U).*\\b" + java.util.regex.Pattern.quote(f) + "\\b.*"), s);
                }
                if (b.country().equals("RUS")) assertTrue(n.matches(".*[А-Яа-яЁё].*"), n);
            }
        }
    }

    @Test
    void longIntMapGrows() {
        WorldModule.LongIntMap m = new WorldModule.LongIntMap(4);
        for (long k = 1; k <= 100_000; k += 3) m.put(k * 7919, (int) k);
        for (long k = 1; k <= 100_000; k += 3) assertEquals((int) k, m.get(k * 7919));
        assertEquals(-1, m.get(2));
    }
}
