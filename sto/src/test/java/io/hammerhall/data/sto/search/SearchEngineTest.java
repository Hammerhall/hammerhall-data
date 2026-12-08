package io.hammerhall.data.sto.search;

import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sto.StoDataset;
import io.hammerhall.data.sto.StoKeys;
import io.hammerhall.data.sto.catalog.Catalog;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Движок поиска на каталоге {@code small}: точная фраза, раскладка, транслит, опечатка, сбой исправителя, артикулы, цена. */
class SearchEngineTest {
    static Catalog cat;
    static SearchIndex idx;
    static final int DAY = (int) java.time.LocalDate.of(2026, 6, 1).toEpochDay();

    @BeforeAll
    static void build() throws IOException {
        cat = DatasetContract.small(new StoDataset()).result().context().get(StoKeys.CATALOG);
        idx = new SearchIndex(cat);
    }

    static String kind(String code) {
        return cat.ofKind(code).getFirst().kind.nameRu.toLowerCase(Locale.ROOT);
    }

    @Test
    void exactPhraseAndNormalization() {
        String q = kind("tv");
        SearchIndex.Match m = idx.match(q.toUpperCase(Locale.ROOT) + "  ", DAY, 0.9, 0.25);
        assertEquals(SearchIndex.NONE, m.correction());
        assertEquals(q, m.norm());
        assertNotNull(m.intent());
        SearchIndex.Match yo = idx.match("аккумуляторная дрель-шуруповерт", DAY, 0.9, 0.25);
        assertNotNull(yo.intent(), "«е» вместо «ё» — не ошибка");
        assertEquals(SearchIndex.NONE, yo.correction());
    }

    @Test
    void layoutTranslitTypo() {
        String q = kind("washer");
        SearchIndex.Match lay = idx.match(QueryText.layout(q), DAY, 0.9, 0.25);
        assertEquals(SearchIndex.LAYOUT, lay.correction(), QueryText.layout(q));
        assertEquals(SearchIndex.norm(q), lay.norm());
        SearchIndex.Match tr = idx.match(QueryText.translit(q), DAY, 0.9, 0.25);
        assertEquals(SearchIndex.TRANSLIT, tr.correction(), QueryText.translit(q));
        assertEquals(SearchIndex.norm(q), tr.norm());
        Rng r = new Rng(7);
        int fixed = 0, tries = 0;
        for (int i = 0; i < 200; i++) {
            String t = QueryText.typo(r, q);
            if (SearchIndex.norm(t).equals(SearchIndex.norm(q))) continue;
            tries++;
            assertTrue(SearchIndex.oneEdit(SearchIndex.norm(t), SearchIndex.norm(q)), t);
            SearchIndex.Match m = idx.match(t, DAY, 0.9, 0.25);
            if (m.correction() == SearchIndex.TYPO) fixed++;
            assertTrue(m.typoNeeded() || m.intent() != null, t);
        }
        assertTrue(tries > 100 && fixed > tries * 0.8, "исправлено " + fixed + " из " + tries);
    }

    @Test
    void brokenCorrectorGivesEmptyResults() {
        SearchIndex.Match ok = idx.match("фронтальная стиральная мшина", DAY, 0.5, 0.25);
        assertEquals(SearchIndex.TYPO, ok.correction());
        SearchIndex.Match broken = idx.match("фронтальная стиральная мшина", DAY, 0.5, 0.9);
        assertTrue(broken.failed() && broken.intent() == null && broken.typoNeeded());
    }

    @Test
    void skuEanPriceAndNotSold() {
        Catalog.Product p = cat.products().get(100);
        assertEquals(p.id, idx.match(p.sku, DAY, 0.9, 0.25).sku());
        assertEquals(p.id, idx.match(p.ean13, DAY, 0.9, 0.25).sku());
        SearchIndex.Match price = idx.match(kind("laptop") + " до 50000", DAY, 0.9, 0.25);
        assertEquals(50_000, price.priceMaxRub());
        assertNotNull(price.intent());
        SearchIndex.Match cheap = idx.match(kind("kettle") + " недорого", DAY, 0.9, 0.25);
        assertTrue(cheap.cheap() && cheap.intent() != null);
        for (String q : QueryText.NOT_SOLD) assertNull(idx.match(q, DAY, 0.9, 0.25).intent(), q);
    }

    @Test
    void foundCountsOnlyProductsOnSale() {
        SearchIndex.Intent in = idx.intent(SearchIndex.norm(kind("smartphone")));
        int day = DAY;
        int alive = 0;
        for (int p : in.products) if (idx.alive(p, day)) alive++;
        assertEquals(alive, SearchIndex.found(in, day));
        assertTrue(alive > 20 && alive < in.products.length, "в продаже " + alive + " из " + in.products.length);
    }
}
