package io.hammerhall.data.crp.sim;

/**
 * Покупки для лимита неквалифицированных (E7) по пользователю и году подачи (2026, 2027; по Москве), копейки:
 * исполненные (спот — сумма сделки по курсу индекса на момент подачи заявки, P2P — рубли сделки) и зарезервированные
 * открытыми заявками на покупку (полной оценкой) и незавершёнными сделками P2P.
 */
final class Purchases {
    private final long[][] realized, reserved;

    Purchases(int users) {
        realized = new long[2][users];
        reserved = new long[2][users];
    }

    long used(int u, int y) {
        return realized[y][u] + reserved[y][u];
    }

    long realized(int u, int y) {
        return realized[y][u];
    }

    void reserve(int u, int y, long kop) {
        reserved[y][u] += kop;
    }

    void unreserve(int u, int y, long kop) {
        reserved[y][u] -= kop;
        if (reserved[y][u] < 0) throw new IllegalStateException("резерв E7 ушёл в минус");
    }

    void realize(int u, int y, long kop) {
        realized[y][u] += kop;
    }
}
