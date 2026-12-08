package io.hammerhall.data.net.traffic;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.NetInputs;

/**
 * Товары «Кременъ» для ссылок чтений: на дату — только продающиеся (с {@code launched_on}, до {@code discontinued_on});
 * популярность — степенной закон по постоянному «рейтингу» товара (хеш id), новинки — популярнее.
 */
final class Products {
    private final NetInputs.Loaded in;
    private final double[] rank;
    /** Списки продающихся по дням — последние несколько суток (посещения заходят и во вчера). */
    private final java.util.LinkedHashMap<Integer, int[]> cache = new java.util.LinkedHashMap<>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<Integer, int[]> e) {
            return size() > 4;
        }
    };

    Products(NetInputs.Loaded in, RandomStreams rs) {
        this.in = in;
        RandomStreams.Stream st = rs.stream("traffic.products.rank");
        rank = new double[in.products];
        for (int i = 0; i < in.products; i++) rank[i] = st.unit(in.prodId[i]);
    }

    int size() {
        return in.products;
    }

    /** Номер товара (индекс), продающегося в день {@code epochDay}. */
    int pick(int epochDay, Rng r) {
        int[] onSale = cache.get(epochDay);
        if (onSale == null) {
            onSale = rebuild(epochDay);
            cache.put(epochDay, onSale);
        }
        if (onSale.length == 0) return r.nextInt(in.products);
        double u = r.nextDouble();
        return onSale[(int) (onSale.length * u * u * u)];
    }

    private int[] rebuild(int d) {
        Integer[] idx = new Integer[in.products];
        int n = 0;
        for (int i = 0; i < in.products; i++) if (in.prodFrom[i] <= d && d < in.prodTo[i]) idx[n++] = i;
        Integer[] sel = java.util.Arrays.copyOf(idx, n);
        // популярнее — новее и с меньшим «рейтингом»
        java.util.Arrays.sort(sel, (a, b) -> Double.compare(score(a, d), score(b, d)));
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = sel[i];
        return out;
    }

    private double score(int i, int d) {
        double age = Math.max(0, d - in.prodFrom[i]) / 365.0;
        return rank[i] * (1 + 0.6 * age);
    }

    long id(int i) {
        return in.prodId[i];
    }

    long category(int i) {
        return in.prodCategory[i];
    }
}
