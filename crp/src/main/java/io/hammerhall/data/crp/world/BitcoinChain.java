package io.hammerhall.data.crp.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Цепь биткоина набора: блоки ≈ раз в 10 минут (экспоненциально), гонка узлов — ≈ 0,7 % высот с блоком-сиротой (ветка
 * в один блок, изредка — в два), один заложенный эпизод с веткой-сиротой в три блока ({@code reorg_double_credit});
 * четыре узла биржи видят блок с задержкой 0,2–8 с. Одна во всех профилях. Узел биржи — {@code msk}: по нему
 * депозит набирает подтверждения.
 */
public final class BitcoinChain {
    public static final String[] NODES = {"msk", "spb", "ekb", "nsk"};
    /** Глубокая реорганизация (заложено): ветка-сирота из трёх блоков начинается на первой высоте после этого момента. */
    public static final long DEEP_REORG_AFTER = Defs.msk(2026, 10, 7, 4, 0);

    /** Блок; {@code seenMs} — по узлам, миллисекунды Unix. */
    public record Block(int id, long height, String hash, int parent, long minedAt, int txCount, boolean main, long[] seenMs) {
    }

    private final List<Block> blocks;
    /** Основная цепь: индекс по высоте − первая высота → id блока. */
    private final int[] mainByHeight;
    private final long firstHeight;
    /** Блоки-сироты глубокой реорганизации (id). */
    public final int[] deepOrphans;
    /** Сироты по моменту (id), для депозитов, попавших в сироту. */
    private final int[] orphanIds;

    private BitcoinChain(List<Block> blocks, long firstHeight, int[] deepOrphans) {
        this.blocks = blocks;
        this.firstHeight = firstHeight;
        this.deepOrphans = deepOrphans;
        long maxH = 0;
        for (Block b : blocks) maxH = Math.max(maxH, b.height());
        mainByHeight = new int[(int) (maxH - firstHeight + 1)];
        Arrays.fill(mainByHeight, -1);
        List<Integer> orph = new ArrayList<>();
        for (Block b : blocks) {
            if (b.main()) mainByHeight[(int) (b.height() - firstHeight)] = b.id();
            else orph.add(b.id());
        }
        orphanIds = orph.stream().mapToInt(Integer::intValue).toArray();
    }

    public List<Block> blocks() {
        return blocks;
    }

    public Block block(int id) {
        return blocks.get(id - 1);
    }

    /** Основной блок на высоте или {@code null}. */
    public Block mainAt(long height) {
        long i = height - firstHeight;
        if (i < 0 || i >= mainByHeight.length || mainByHeight[(int) i] < 0) return null;
        return block(mainByHeight[(int) i]);
    }

    public long tipHeight() {
        return firstHeight + mainByHeight.length - 1;
    }

    /** Первый основной блок, найденный не раньше {@code t} (секунды), или {@code null}. */
    public Block firstMainAfter(long t) {
        int lo = 0, hi = mainByHeight.length - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (block(mainByHeight[mid]).minedAt() >= t) {
                ans = mid;
                hi = mid - 1;
            } else {
                lo = mid + 1;
            }
        }
        return ans < 0 ? null : block(mainByHeight[ans]);
    }

    /** Сирота, найденная в [t, t+window) — если есть (первая). */
    public Block orphanIn(long t, long window) {
        int lo = 0, hi = orphanIds.length - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (block(orphanIds[mid]).minedAt() >= t) {
                ans = mid;
                hi = mid - 1;
            } else {
                lo = mid + 1;
            }
        }
        if (ans < 0) return null;
        Block b = block(orphanIds[ans]);
        return b.minedAt() < t + window ? b : null;
    }

    /** Момент (секунды), когда узел биржи увидел блок. */
    public static long seenByExchange(Block b) {
        return Math.floorDiv(b.seenMs()[0], 1000);
    }

    public static BitcoinChain build(RandomStreams rs, long start, long end) {
        Rng r = rs.stream("world.blocks").at(0);
        Rng hr = rs.stream("world.blocks.hash").at(0);
        Rng sr = rs.stream("world.blocks.seen").at(0);
        record Raw(long height, long minedAt, int parentRaw, boolean main, int txCount) {
        }
        List<Raw> raw = new ArrayList<>();
        long t = start + (long) r.exponential(600);
        long h = Defs.BITCOIN.firstHeight();
        int parent = -1;
        boolean deepDone = false;
        List<Integer> deepRaw = new ArrayList<>();
        while (t < end) {
            int tx = 1500 + r.nextInt(2600);
            if (!deepDone && t >= DEEP_REORG_AFTER) {
                // ветка-сирота из трёх блоков: на каждой высоте сирота найдена раньше основного (узлы идут за ней),
                // основная ветка обгоняет четвёртым блоком — реорганизация глубиной 3
                deepDone = true;
                int po = parent, pm = parent;
                long tt = t;
                for (int i = 0; i < 3; i++) {
                    raw.add(new Raw(h + i, tt, po, false, 1500 + r.nextInt(2600)));
                    po = raw.size() - 1;
                    deepRaw.add(po);
                    raw.add(new Raw(h + i, tt + 15 + r.nextInt(45), pm, true, 1500 + r.nextInt(2600)));
                    pm = raw.size() - 1;
                    tt += 200 + r.nextInt(300);
                }
                raw.add(new Raw(h + 3, tt, pm, true, tx));
                parent = raw.size() - 1;
                h += 4;
                t = tt + Math.max(1, (long) r.exponential(600));
                continue;
            }
            double u = r.nextDouble();
            if (u < 0.007) {
                // гонка: два блока на одной высоте, сирота — в один (изредка в два) блок
                boolean two = r.chance(0.04);
                long to = t + r.nextInt(20);
                raw.add(new Raw(h, to, parent, false, 1500 + r.nextInt(2600)));
                int op = raw.size() - 1;
                raw.add(new Raw(h, t + r.nextInt(25), parent, true, tx));
                int mp = raw.size() - 1;
                long next = t + 60 + (long) r.exponential(600);
                if (two) {
                    raw.add(new Raw(h + 1, to + 200 + r.nextInt(200), op, false, 1500 + r.nextInt(2600)));
                    long tn = to + 250 + r.nextInt(300);
                    raw.add(new Raw(h + 1, tn, mp, true, 1500 + r.nextInt(2600)));
                    mp = raw.size() - 1;
                    raw.add(new Raw(h + 2, tn + 150 + r.nextInt(300), mp, true, 1500 + r.nextInt(2600)));
                    parent = raw.size() - 1;
                    h += 3;
                    t = raw.get(parent).minedAt() + (long) r.exponential(600);
                    continue;
                }
                parent = mp;
                h++;
                t = next;
                continue;
            }
            raw.add(new Raw(h, t, parent, true, tx));
            parent = raw.size() - 1;
            h++;
            t += Math.max(1, (long) r.exponential(600));
        }
        // id — по моменту (при равенстве — основной раньше, затем по порядку появления)
        Integer[] order = new Integer[raw.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> {
            int c = Long.compare(raw.get(a).minedAt(), raw.get(b).minedAt());
            if (c != 0) return c;
            return Integer.compare(a, b);
        });
        int[] idOf = new int[raw.size()];
        for (int i = 0; i < order.length; i++) idOf[order[i]] = i + 1;
        List<Block> out = new ArrayList<>(raw.size());
        List<Integer> deep = new ArrayList<>();
        for (int i = 0; i < order.length; i++) {
            Raw x = raw.get(order[i]);
            long[] seen = new long[NODES.length];
            for (int n = 0; n < NODES.length; n++) {
                double delay = StrictMath.min(8.0, StrictMath.max(0.2, sr.logNormal(1.1, 0.7)));
                seen[n] = x.minedAt() * 1000 + Math.round(delay * 1000);
            }
            int par = x.parentRaw() < 0 ? 0 : idOf[x.parentRaw()];
            out.add(new Block(i + 1, x.height(), FakeIds.blockHash(hr), par, x.minedAt(), x.txCount(), x.main(), seen));
        }
        for (int i : deepRaw) deep.add(idOf[i]);
        return new BitcoinChain(out, Defs.BITCOIN.firstHeight(), deep.stream().mapToInt(Integer::intValue).toArray());
    }
}
