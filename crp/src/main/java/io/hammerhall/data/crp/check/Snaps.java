package io.hammerhall.data.crp.check;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Снимки стакана в начале часа = книга повтора до событий этого момента: десять уровней, не пересечён. */
final class Snaps implements Closeable {
    private final Replay r;
    private final Ref ref;
    private final Violations v;
    private final Tsv t;
    private final int cAt, cM, cSide, cLvl, cP, cQ, cN;
    private boolean has;
    long hours;

    Snaps(Replay r, Path dir) throws IOException {
        this.r = r;
        this.ref = r.ref();
        this.v = r.violations();
        t = new Tsv(dir, "book_snapshots");
        cAt = t.col("at");
        cM = t.col("market_id");
        cSide = t.col("side");
        cLvl = t.col("level");
        cP = t.col("price");
        cQ = t.col("qty");
        cN = t.col("orders");
        has = t.next();
    }

    void hour(long sec) throws IOException {
        hours++;
        Map<Integer, Ref.Market> ms = new TreeMap<>(ref.markets);
        for (Ref.Market m : ms.values()) {
            if (sec < m.openedAt() || sec >= m.closedAt()) continue;
            int qs = ref.scale[m.quote()], bs = ref.scale[m.base()];
            List<long[]> asks = r.levels(m.id(), false, 10), bids = r.levels(m.id(), true, 10);
            if (!asks.isEmpty() && !bids.isEmpty() && bids.getFirst()[0] >= asks.getFirst()[0]) {
                v.add("стакан пересечён (лучшая покупка ≥ лучшей продажи)", "пара " + m.id() + " час " + sec);
            }
            for (int side = 0; side < 2; side++) {
                List<long[]> lv = side == 0 ? asks : bids;
                String name = side == 0 ? "ask" : "bid";
                for (int i = 0; i < lv.size(); i++) {
                    long[] x = lv.get(i);
                    boolean ok = has && t.l(cAt) == sec && t.l(cM) == m.id() && t.s(cSide).equals(name) && t.l(cLvl) == i + 1
                            && t.u(cP, qs, -1) == x[0] && t.u(cQ, bs, -1) == x[1] && t.l(cN) == x[2];
                    if (!ok) {
                        v.add("снимок стакана ≠ книге повтора", "пара " + m.id() + " час " + sec + " " + name + " " + (i + 1));
                        // догнать: пропустить строки этого часа и пары
                        while (has && t.l(cAt) == sec && t.l(cM) == m.id()) has = t.next();
                        break;
                    }
                    has = t.next();
                }
            }
        }
        while (has && t.l(cAt) == sec) {
            v.add("снимок стакана: лишний уровень", "час " + sec);
            has = t.next();
        }
    }

    void finish() {
        if (has) v.add("снимки после «сейчас»", "");
    }

    @Override
    public void close() throws IOException {
        t.close();
    }
}
