package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила чата без входов: шаблоны, слоты, фильтр и повтор порогов на крошечном наборе жалоб. */
class ChatRulesTest {
    @Test
    void templatesLoadAndFill() throws IOException {
        Phrases ph = Phrases.load();
        assertTrue(ph.templates() >= 400, "шаблонов " + ph.templates());
        assertEquals(24, ph.quick.size());
        Phrases.Slots s = new Phrases.Slots();
        s.hero = "Скальд";
        s.map = "Курган";
        s.score = "3:1";
        s.minute = 7;
        Rng r = new Rng(1);
        for (String occ : new String[]{"start", "mid", "death", "win", "loss", "patch", "toxic1", "toxic2", "toxic3", "spam_link",
                "clan", "trigger", "banter", "lag"}) {
            for (int i = 0; i < 50; i++) {
                String t = ph.pick(occ, r, s);
                assertFalse(t.contains("{") || t.contains("}"), "слот не заполнен: " + t);
                assertFalse(t.contains("\"") || t.contains("\\") || t.contains("\t"), t);
            }
        }
        // тяжёлое — только метки
        for (String t : ph.of("toxic3")) assertTrue(t.replaceAll("\\[[а-я]+\\]", "").replaceAll("[ ,.?!—{}a-z]", "").length() <= 12, t);
        for (String g : Phrases.GENERIC) assertTrue(Phrases.generic(g));
        assertFalse(Phrases.generic("привет"));
    }

    @Test
    void filterByScore() {
        assertEquals(Evidence.NONE, MatchChat.filter(Evidence.K_NORMAL, 599, true));
        assertEquals(Evidence.MASKED, MatchChat.filter(Evidence.K_TOX2, 600, true));
        assertEquals(Evidence.BLOCKED, MatchChat.filter(Evidence.K_TOX3, 900, true));
        assertEquals(Evidence.BLOCKED, MatchChat.filter(Evidence.K_LINK, 10, true));
        assertEquals(Evidence.NONE, MatchChat.filter(Evidence.K_QUICK_SPAM, 950, false), "быстрый чат не фильтруется");
        assertEquals(Evidence.NONE, MatchChat.filter(Evidence.K_TOX2, -1, true), "не русский — без оценки");
        Rng r = new Rng(7);
        for (int i = 0; i < 1000; i++) {
            assertTrue(MatchChat.score(Evidence.K_TOX3, r) >= 900);
            assertTrue(MatchChat.score(Evidence.K_TOX1, r) < 900);
            assertTrue(MatchChat.score(Evidence.K_BANTER, r) < 600);
        }
    }

    /** Три жалобы toxicity за 7 суток — предупреждение; ещё три — немота; одиночная — истекает через 7 суток. */
    @Test
    void replayMatchesThresholds() {
        Published p = new Published();
        long d = Published.DAY, t0 = 1_760_000_000L;
        p.now = t0 + 100 * d;
        long[] at = {t0, t0 + d, t0 + 2 * d, t0 + 20 * d, t0 + 26 * d, t0 + 27 * d + d / 2, t0 + 28 * d, t0 + 50 * d};
        p.reports = at.length;
        p.repTarget = new int[at.length];
        p.repReporter = new int[at.length];
        p.repMatch = new long[at.length];
        p.repReason = new byte[at.length];
        p.repAt = at;
        java.util.Arrays.fill(p.repTarget, 5);
        java.util.Arrays.fill(p.repReason, (byte) Published.TOXICITY);
        // санкции выпуска: предупреждение на третьей, немота на шестой (четвёртая выпала из окна 7 суток)
        p.sanctions = 2;
        p.sPlayer = new int[]{5, 5};
        p.sKind = new byte[]{Published.WARNING, Published.CHAT_MUTE};
        p.sReason = new byte[]{Published.S_TOXICITY, Published.S_TOXICITY};
        p.sWave = new short[]{-1, -1};
        p.sIssued = new long[]{at[2], at[6]};
        Replay rp = new Replay(p);
        assertEquals(0, rp.thresholdWithoutSanction + rp.sanctionWithoutThreshold, rp.examples.toString());
        assertEquals(3, rp.cases());
        assertEquals(Replay.ACTIONED, rp.cState.get(0));
        assertEquals(0, rp.cSanction.get(0));
        assertEquals(Replay.ACTIONED, rp.cState.get(1));
        assertEquals(1, rp.cSanction.get(1));
        assertEquals(4, rp.cCount.get(1), "в деле — 4 жалобы, в счёт — 3");
        assertFalse(rp.counted[3]);
        assertTrue(rp.counted[4] && rp.counted[5] && rp.counted[6]);
        assertEquals(Replay.EXPIRED, rp.cState.get(2));
        assertEquals(at[7] + 7 * d, rp.cClosed.get(2));
        assertEquals(1, rp.caseOfSanction[1]);
    }
}
