package io.hammerhall.data.sto.feedback;

import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sto.StoDataset;
import io.hammerhall.data.sto.StoKeys;
import io.hammerhall.data.sto.catalog.Catalog;
import io.hammerhall.data.sto.catalog.Kinds;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Тексты отзывов, ответов и вопросов: аспекты по виду, длина, маски модерации, без внутренних имён и телефонов. */
class FeedbackTextsTest {
    static Catalog cat;
    static FeedbackTexts texts;
    static final Pattern PHONE = Pattern.compile("\\d[\\d\\s()-]{6,}\\d");

    @BeforeAll
    static void build() throws IOException {
        cat = DatasetContract.small(new StoDataset()).result().context().get(StoKeys.CATALOG);
        texts = new FeedbackTexts(cat);
    }

    static Kinds.Kind kind(String code) {
        return cat.kinds().kinds().get(code);
    }

    @Test
    void aspectsFollowTheKind() {
        List<FeedbackTexts.Aspect> tv = texts.aspects(kind("tv_oled"));
        assertTrue(tv.stream().anyMatch(a -> a.about().equals("пульт")), "у ТВ — пульт");
        assertFalse(texts.aspects(kind("tv_mount")).stream().anyMatch(a -> a.about().equals("пульт")), "кронштейн — не ТВ");
        assertTrue(texts.aspects(kind("washer_slim")).stream().anyMatch(a -> a.about().equals("отжим")));
        assertFalse(texts.aspects(kind("vacuum_sealer")).stream().anyMatch(a -> a.about().equals("тягу")));
        for (Kinds.Kind k : cat.kinds().kinds().values()) assertTrue(texts.aspects(k).size() >= 5, k.code);
    }

    static void clean(String t) {
        assertFalse(t.isBlank());
        assertFalse(t.contains("\t") || t.contains("\n") || t.contains("\\"), t);
        assertFalse(PublicNames.isInternal(t), t);
        assertFalse(PHONE.matcher(t).find(), "похоже на телефон: " + t);
    }

    @Test
    void textsAreCleanAndShaped() {
        Rng r = new Rng(11);
        long words = 0;
        int n = 0;
        for (Catalog.Product p : cat.products().subList(0, 3000)) {
            int score = 1 + r.nextInt(5);
            String rv = texts.review(r, p, score, true);
            clean(rv);
            words += rv.split(" ").length;
            n++;
            clean(texts.answer(r, p, score, 1234567, r.chance(0.5)));
            clean(texts.offTopic(r));
            clean(texts.priceBomb(r));
            String spam = texts.spam(r);
            assertTrue(spam.contains("[ссылка]") && spam.split(" ").length <= 6, spam);
            assertTrue(texts.personalData(r, p, score).contains("[телефон]"));
            clean(texts.profanity(r, p, score));
            assertTrue(texts.farm(r).split(" ").length <= 6);
        }
        double avg = (double) words / n;
        assertTrue(avg > 10 && avg < 22, "слов в отзыве в среднем " + avg);
        assertTrue(texts.answer(r, cat.products().getFirst(), 1, 42, false).contains("№ 42"), "у плохих — номер заказа");
    }

    @Test
    void specAnswersComeFromTheCard() {
        Rng r = new Rng(3);
        int wrong = 0, tried = 0;
        for (Catalog.Product p : cat.products().subList(0, 2000)) {
            for (Catalog.SpecValue v : p.specs) {
                Kinds.SpecKey k = cat.kinds().keys().get(v.key());
                if (k == null || v.key().equals("vendor_code")) continue;
                String value = FeedbackTexts.value(k, v);
                if (value.isEmpty()) continue;
                String a = texts.answerSpec(r, k, value, "shop");
                clean(a);
                assertTrue(a.contains(value), a);
                clean(texts.questionSpec(r, k));
                String w = FeedbackSim.wrongValue(r, p, v, k);
                tried++;
                if (w != null) {
                    wrong++;
                    assertFalse(w.equals(value), "неверное значение совпало с верным: " + value);
                }
            }
        }
        assertTrue(tried > 1000 && wrong > tried / 4, "подменено " + wrong + " из " + tried);
        assertEquals("55\"", FeedbackTexts.value(cat.kinds().keys().get("screen_diagonal"),
                new Catalog.SpecValue("screen_diagonal", null, null, 55.0)));
    }
}
