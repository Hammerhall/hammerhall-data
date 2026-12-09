package io.hammerhall.data.sup;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sup.io.LongIntMap;
import io.hammerhall.data.sup.io.PairSort;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Помощники памяти: внешняя сортировка пар и словарь long → int. */
class IoTest {
    @Test
    void pairSortSpillsAndMerges() throws IOException {
        Rng r = new Rng(7);
        int n = 50_000;
        long[] want = new long[2 * n];
        long[][] rows = new long[n][];
        try (PairSort s = new PairSort(4_096)) {
            for (int i = 0; i < n; i++) {
                long a = r.nextInt(1_000), b = r.nextLong();
                rows[i] = new long[]{a, b};
                s.add(a, b);
            }
            Arrays.sort(rows, (x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));
            for (int i = 0; i < n; i++) {
                want[2 * i] = rows[i][0];
                want[2 * i + 1] = rows[i][1];
            }
            List<Long> got = new ArrayList<>();
            s.drain((a, b) -> {
                got.add(a);
                got.add(b);
            });
            assertArrayEquals(want, got.stream().mapToLong(Long::longValue).toArray());
        }
        // без отрезков на диске — то же
        try (PairSort s = new PairSort(1 << 20)) {
            s.add(3, 1);
            s.add(1, 2);
            s.add(1, 1);
            List<Long> got = new ArrayList<>();
            s.drain((a, b) -> got.add(a * 10 + b));
            assertEquals(List.of(11L, 12L, 31L), got);
        }
    }

    @Test
    void longIntMap() {
        LongIntMap m = new LongIntMap(4);
        for (long k = -5_000; k < 5_000; k++) m.put(k * 7919, (int) k);
        for (long k = -5_000; k < 5_000; k++) assertEquals((int) k, m.get(k * 7919, Integer.MIN_VALUE));
        assertEquals(-1, m.get(1, -1));
        m.put(0, 42);
        assertEquals(42, m.get(0, -1));
        assertEquals(10_000, m.size());
    }
}
