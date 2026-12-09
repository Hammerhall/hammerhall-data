package io.hammerhall.data.sup;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.center.Kb;
import io.hammerhall.data.sup.desk.Biz;
import io.hammerhall.data.sup.flow.Staff;
import io.hammerhall.data.sup.mdm.MdmModule;
import io.hammerhall.data.sup.text.Grammar;
import io.hammerhall.data.sup.world.Persons;
import io.hammerhall.data.sup.world.Recs;
import io.hammerhall.data.sup.world.Truth;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила набора без входов: каталог, база знаний, рабочее время, Erlang C, сходство имён, швы, грамматика, записи. */
class RulesTest {
    @Test
    void catalog() {
        Catalog c = new Catalog();
        assertEquals(8, c.brands.size());
        assertEquals(4, c.sites.size());
        assertTrue(c.queues.size() >= 60, "очередей " + c.queues.size());
        assertTrue(c.categories.size() >= 270, "тем " + c.categories.size());
        for (Catalog.Category cat : c.categories) if (cat.parent() >= 0) assertTrue(cat.queue() > 0, cat.code());
        assertEquals(5, c.policy(1, "fraud", Catalog.URGENT, Catalog.FIRST_REPLY, LocalDate.of(2026, 5, 1)).targetMin());
        assertEquals(30 * 1440, c.policy(1, "dispute", Catalog.NORMAL, Catalog.RESOLUTION, LocalDate.of(2026, 5, 1)).targetMin());
        assertEquals(480 * 3 / 4, c.policy(0, "all", Catalog.NORMAL, Catalog.FIRST_REPLY, LocalDate.of(2027, 4, 1)).targetMin(),
                "после нового бота цель первого ответа короче");
    }

    @Test
    void knowledgeBase() {
        Kb kb = new Kb(new Catalog(), 1);
        assertTrue(kb.staleArticle > 0);
        long rules = kb.articles.stream().filter(a -> a.from().equals(Kb.RULES_1)).count();
        assertTrue(rules > 0, "версии статей биржи с 01.12.2026");
        assertTrue(kb.articles.stream().noneMatch(a -> a.id() == kb.staleArticle && a.version() > 1), "устаревшая статья — без новой версии");
        double avg = kb.articles.stream().filter(a -> a.language().equals("ru")).mapToInt(a -> a.body().length()).average().orElse(0);
        assertTrue(avg > 2000 && avg < 3200, "средняя длина " + avg);
        Kb again = new Kb(new Catalog(), 1);
        assertEquals(kb.articles.get(17).body(), again.articles.get(17).body(), "детерминированно");
    }

    @Test
    void businessTime() {
        // пятница 18:00 по Москве + 8 рабочих часов (08–22) = понедельник 12:00
        long fri = Period.epochOf(LocalDateTime.of(2026, 5, 15, 18, 0), Period.MOSCOW);
        long t = Biz.add(Catalog.CAL_L2, fri, 8 * 60);
        assertEquals(Period.epochOf(LocalDateTime.of(2026, 5, 18, 12, 0), Period.MOSCOW), t);
        assertEquals(8 * 3600, Biz.between(Catalog.CAL_L2, fri, t));
        assertEquals(fri + 600, Biz.add(null, fri, 10));
        // Новосибирск: 08:00 там — 04:00 по Москве
        long nsk = Biz.add(Catalog.CAL_NSK, Period.epochOf(LocalDateTime.of(2026, 5, 18, 3, 0), Period.MOSCOW), 0);
        assertEquals(Period.epochOf(LocalDateTime.of(2026, 5, 18, 4, 0), Period.MOSCOW), nsk);
    }

    @Test
    void erlang() {
        assertEquals(0, Staff.erlangAgents(0, 300));
        int n = Staff.erlangAgents(100, 300);
        assertTrue(n >= 35 && n <= 45, "100 звонков за 15 минут по 5 минут — " + n);
        assertTrue(Staff.serviceLevel(n, 100 * 300.0 / 900, 300, 20) >= 0.8);
        assertTrue(Staff.serviceLevel(n - 1, 100 * 300.0 / 900, 300, 20) < 0.8);
    }

    @Test
    void names() {
        assertEquals(1.0, MdmModule.jaroWinkler("ivanov", "ivanov"));
        assertTrue(MdmModule.jaroWinkler("ivanov", "ivnaov") > 0.9);
        assertTrue(MdmModule.jaroWinkler("ivanov", "petrova") < 0.6);
        assertEquals("ivan petrov", Persons.translit("Иван") + " " + Persons.translit("Петров"));
        assertEquals("shchukina", Persons.translit("Щукина"));
        assertTrue(Truth.Seams.compat("Королёва", "Королева"));
        assertTrue(Truth.Seams.compat("Смирнов", "Смриnов".replace('n', 'н')));
        assertTrue(Truth.Seams.compat("Попов", "Поппов"));
        assertFalse(Truth.Seams.compat("Попов", "Попова"));
    }

    @Test
    void stewardError() {
        // чужих сливает тем чаще, чем они похожее; свою пару разводит зеркально — чем непохожее
        assertEquals(0.005, MdmModule.stewardError(-1, false));
        assertEquals(0.03, MdmModule.stewardError(3, false));
        assertEquals(0.08, MdmModule.stewardError(9, false));
        assertEquals(0.08, MdmModule.stewardError(-1, true));
        assertEquals(0.03, MdmModule.stewardError(3, true));
        assertEquals(0.005, MdmModule.stewardError(9, true));
    }

    @Test
    void recordRanges() {
        // источники разбираются не по номеру: диапазон одного не задевает другие
        Recs r = new Recs();
        int[][] order = {{Recs.AUC, 3}, {Recs.STO, 2}, {Recs.BNK, 4}};
        for (int[] o : order) {
            r.beginSource(o[0]);
            for (int k = 1; k <= o[1]; k++) r.add(o[0], k);
            r.endSource(o[0]);
        }
        assertEquals(0, r.start[Recs.AUC]);
        assertEquals(3, r.end[Recs.AUC]);
        assertEquals(3, r.start[Recs.STO]);
        assertEquals(5, r.end[Recs.STO]);
        assertEquals(5, r.start[Recs.BNK]);
        assertEquals(9, r.end[Recs.BNK]);
        assertEquals(5 * Recs.ID_BASE + 1, r.id(r.start[Recs.AUC]));
        assertEquals(Recs.ID_BASE + 2, r.id(r.end[Recs.STO] - 1));
    }

    @Test
    void mailboxTails() {
        // хвосты ящиков — перестановка: разные номера — разные хвосты, у соседних номеров нет общего узора
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (long x = 0; x < 200_000; x++) {
            String t = Persons.tail(x, 20261207L);
            // пять знаков; с внутренним именем платформы в буквах — шесть, с цифрой «0» третьим знаком
            assertTrue(t.length() == 5 || t.length() == 6 && t.charAt(2) == '0', t);
            assertFalse(io.hammerhall.data.core.check.PublicNames.isInternal(t), "внутреннее имя в хвосте ящика");
            assertTrue(seen.add(t), "повтор хвоста " + t);
        }
        assertEquals(Persons.tail(12_345, 1), Persons.tail(12_345, 1));
        assertFalse(Persons.tail(4 * 1000L, 20261207L).regionMatches(2, Persons.tail(4 * 1000L + 1, 20261207L), 2, 3));
    }

    @Test
    void grammar() {
        String t = "[Здравствуйте|Добрый день], {имя}! [a|b[c|d]]";
        String a = Grammar.expand(t, Map.of("имя", "Анна"), new Rng(5)), b = Grammar.expand(t, Map.of("имя", "Анна"), new Rng(5));
        assertEquals(a, b);
        assertTrue(a.contains("Анна") && !a.contains("[") && !a.contains("{"), a);
        assertEquals("1 290 ₽", Grammar.rub(129_000));
        assertEquals("15,50 ₽", Grammar.rub(1_550));
    }
}
