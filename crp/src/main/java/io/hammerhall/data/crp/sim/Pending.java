package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.io.TableSink;

import java.io.IOException;
import java.util.ArrayDeque;

/**
 * Запись таблицы, чьи строки дописываются позже создания (заявка, депозит, вывод — итог известен потом): строки
 * встают в очередь по id (по моменту создания) и пишутся, когда голова очереди завершена. Память — окно от самой
 * старой незавершённой строки до текущей.
 */
final class Pending<T extends Pending.Row> {
    interface Row {
        boolean done();

        Object[] row();
    }

    private final TableSink sink;
    private final ArrayDeque<T> q = new ArrayDeque<>();
    long peak;

    Pending(TableSink sink) {
        this.sink = sink;
    }

    void add(T r) {
        q.addLast(r);
        if (q.size() > peak) peak = q.size();
    }

    void flush() throws IOException {
        while (!q.isEmpty() && q.peekFirst().done()) sink.add(q.pollFirst().row());
    }

    /** Конец окна: незавершённые — как есть («на сейчас»). */
    void finish() throws IOException {
        while (!q.isEmpty()) sink.add(q.pollFirst().row());
    }

    int size() {
        return q.size();
    }
}
