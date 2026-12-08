package io.hammerhall.data.crp.sim;

import java.io.IOException;
import java.util.PriorityQueue;

/** Очередь событий: одно время на всех, порядок — {@link Ev#compareTo}; события в прошлом — ошибка. */
final class Sim {
    private final PriorityQueue<Ev> q = new PriorityQueue<>(1 << 16);
    private long counter;
    long nowMs = Long.MIN_VALUE;
    long processed;
    final long endMs;

    Sim(long endMs) {
        this.endMs = endMs;
    }

    /** Поставить событие; после конца окна — не ставится (будущее остаётся незавершённым). */
    void at(Ev e) {
        if (e.ms < nowMs) throw new IllegalStateException("событие в прошлом: " + e.ms + " < " + nowMs);
        if (e.ms >= endMs) return;
        if (!e.keyed) e.k2 = counter++;
        q.add(e);
    }

    /** Обработать всё раньше {@code untilMs}. */
    void runUntil(long untilMs) throws IOException {
        while (!q.isEmpty() && q.peek().ms < untilMs) {
            Ev e = q.poll();
            nowMs = e.ms;
            e.run();
            processed++;
        }
        if (untilMs > nowMs) nowMs = untilMs;
    }

    int size() {
        return q.size();
    }
}
