package io.hammerhall.data.sto.search;

import java.util.Locale;

/** Счёт журнала поиска при записи: объёмы, пустые выдачи и опечатки (вне сбоя и в сбой исправителя) — для журнала и коридоров. */
final class SearchStats {
    long queries, tracked, refinements, orderChains, guestChains, bots, impressions, clicks, clickOrders;
    /** Люди вне окна сбоя: запросов, с пустой выдачей, с опечаткой (исправленной или нет). */
    long human, humanEmpty, humanTypo;
    /** Окно сбоя исправителя: запросов с опечаткой, из них с пустой выдачей; вне окна — то же. */
    long brokenTypo, brokenTypoEmpty, normalTypoEmpty;
    long layout, translit, adShown;

    void count(SearchSim.Row q, long brokenFrom, long brokenTo) {
        queries++;
        impressions += q.shown;
        if (q.ad != null) for (boolean a : q.ad) if (a) adShown++;
        if (q.bot) return;
        boolean broken = q.at >= brokenFrom && q.at < brokenTo;
        boolean typo = q.m.typoNeeded();
        if (q.m.correction() == SearchIndex.LAYOUT) layout++;
        if (q.m.correction() == SearchIndex.TRANSLIT) translit++;
        if (broken) {
            if (typo) {
                brokenTypo++;
                if (q.found == 0) brokenTypoEmpty++;
            }
            return;
        }
        human++;
        if (q.found == 0) humanEmpty++;
        if (typo) {
            humanTypo++;
            if (q.found == 0) normalTypoEmpty++;
        }
    }

    double emptyShare() {
        return human == 0 ? 0 : (double) humanEmpty / human;
    }

    double typoShare() {
        return human == 0 ? 0 : (double) humanTypo / human;
    }

    double typoEmptyNormal() {
        return humanTypo == 0 ? 0 : (double) normalTypoEmpty / humanTypo;
    }

    double typoEmptyBroken() {
        return brokenTypo == 0 ? 0 : (double) brokenTypoEmpty / brokenTypo;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "запросов %d (из журнала аналитики %d, уточнений %d, перед заказом без сессии %d, "
                        + "прочих несогласных %d, ботов %d), показов %d (реклама %d), кликов %d (с заказом %d); люди вне сбоя: "
                        + "пустых %.2f %%, с опечаткой %.2f %% (пустых среди них %.1f %%), раскладка %d, транслит %d; "
                        + "в сбой: опечаток %d, пустых среди них %.1f %%",
                queries, tracked, refinements, orderChains, guestChains, bots, impressions, adShown, clicks, clickOrders,
                100 * emptyShare(), 100 * typoShare(), 100 * typoEmptyNormal(), layout, translit, brokenTypo,
                100 * typoEmptyBroken());
    }
}
