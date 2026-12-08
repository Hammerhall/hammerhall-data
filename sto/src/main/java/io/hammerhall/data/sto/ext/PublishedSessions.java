package io.hammerhall.data.sto.ext;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Сессии сайта и приложения с их событиями — как их опубликовал модуль {@code orders} ({@code sessions.tsv.gz} и
 * {@code session_events.tsv.gz} из папки выпуска), потоком по id сессии (по времени начала). Только чтение.
 */
public final class PublishedSessions implements Closeable {
    public static final String[] DEVICES = {"desktop", "mobile_web", "tablet", "app"};
    public static final byte VIEW = 0, SEARCH = 1, ADD = 2, REMOVE = 3, CHECKOUT = 4, PAYMENT = 5;
    private static final String[] KINDS = {"view", "search", "add_to_cart", "remove_from_cart", "checkout", "payment"};

    /** Текущая сессия: поля и события (номер события = индекс + 1). */
    public int id, customer, events;
    public long start, end;
    public byte device;
    public long[] at = new long[16];
    public byte[] kind = new byte[16];
    public int[] product = new int[16];
    public String[] query = new String[16];

    private final TsvReader sessions, ev;
    private final int sId, sCust, sStart, sEnd, sDev;
    private final int eSess, eSeq, eAt, eKind, eProd, eQuery;
    private boolean evPending;

    private PublishedSessions(Path dir) throws IOException {
        sessions = TsvReader.open(dir.resolve("sessions.tsv.gz"));
        ev = TsvReader.open(dir.resolve("session_events.tsv.gz"));
        sId = sessions.col("id");
        sCust = sessions.col("customer_id");
        sStart = sessions.col("started_at");
        sEnd = sessions.col("ended_at");
        sDev = sessions.col("device");
        eSess = ev.col("session_id");
        eSeq = ev.col("seq");
        eAt = ev.col("at");
        eKind = ev.col("kind");
        eProd = ev.col("product_id");
        eQuery = ev.col("query");
        evPending = ev.next();
    }

    public static PublishedSessions open(Path dir) throws IOException {
        return new PublishedSessions(dir);
    }

    /** Следующая сессия; {@code false} — сессии кончились. */
    public boolean next() throws IOException {
        if (!sessions.next()) return false;
        id = sessions.getInt(sId);
        customer = sessions.getInt(sCust, 0);
        start = sessions.getLong(sStart);
        end = sessions.getLong(sEnd);
        device = -1;
        for (byte i = 0; i < DEVICES.length; i++) if (sessions.is(sDev, DEVICES[i])) device = i;
        events = 0;
        while (evPending) {
            int s = ev.getInt(eSess);
            if (s < id) throw new IllegalStateException("session_events: сессия " + s + " без строки в sessions");
            if (s > id) break;
            if (ev.getInt(eSeq) != events + 1) throw new IllegalStateException("session_events: номера сессии " + id);
            if (events == at.length) grow();
            at[events] = ev.getLong(eAt);
            byte k = -1;
            for (byte i = 0; i < KINDS.length; i++) if (ev.is(eKind, KINDS[i])) k = i;
            kind[events] = k;
            product[events] = ev.getInt(eProd, 0);
            query[events] = ev.isNull(eQuery) ? null : ev.get(eQuery);
            events++;
            evPending = ev.next();
        }
        return true;
    }

    private void grow() {
        int n = at.length * 2;
        at = Arrays.copyOf(at, n);
        kind = Arrays.copyOf(kind, n);
        product = Arrays.copyOf(product, n);
        query = Arrays.copyOf(query, n);
    }

    @Override
    public void close() throws IOException {
        try {
            sessions.close();
        } finally {
            ev.close();
        }
    }
}
