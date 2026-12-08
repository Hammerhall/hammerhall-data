package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.crp.world.Defs;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static io.hammerhall.data.crp.world.Defs.ASSETS;

/**
 * Остатки пользователей по активам: всего и заблокировано (заявки, эскроу P2P, выводы), доступно = всего −
 * заблокировано ≥ 0 всегда. Проводки: каждое движение вне торгов — сразу, сделки — итогом по пользователю и активу до
 * ближайшего другого движения или до конца суток (по Москве). Остаток после проводки — нарастающая сумма по id.
 */
final class Wallet {
    static final byte DEPOSIT = 0, CORRECTION = 1, WITHDRAWAL = 2, WITHDRAWAL_FEE = 3, TRADE = 4, P2P_BUY = 5, P2P_SELL = 6,
            FIAT_DEPOSIT = 7, FIAT_WITHDRAWAL = 8, FIAT_FEE = 9;
    static final byte REF_NONE = 0, REF_DEPOSIT = 1, REF_WITHDRAWAL = 2, REF_P2P = 3, REF_FIAT = 4;

    final int users;
    final long[] total, locked;
    private final long[] net, netLast;
    private final int[] netTrades;
    private final boolean[] netDirty;
    private final List<Integer> dirty = new ArrayList<>();
    private final long[] ledgerBal;

    private record Entry(int user, int asset, long at, long amount, byte kind, int trades, byte ref, long refId, long n) {
    }

    private final List<Entry> day = new ArrayList<>();
    private long counter;
    private long nextId = 1;
    long entries;
    private final long[] userIds;

    Wallet(int users, long[] userIds) {
        this.users = users;
        this.userIds = userIds;
        int n = users * ASSETS;
        total = new long[n];
        locked = new long[n];
        net = new long[n];
        netLast = new long[n];
        netTrades = new int[n];
        netDirty = new boolean[n];
        ledgerBal = new long[n];
    }

    long available(int u, int a) {
        int i = u * ASSETS + a;
        return total[i] - locked[i];
    }

    long total(int u, int a) {
        return total[u * ASSETS + a];
    }

    void lock(int u, int a, long x) {
        int i = u * ASSETS + a;
        if (x < 0 || total[i] - locked[i] < x) throw new IllegalStateException("блокировка больше доступного: u" + u + " a" + a);
        locked[i] += x;
    }

    void unlock(int u, int a, long x) {
        int i = u * ASSETS + a;
        if (x < 0 || locked[i] < x) throw new IllegalStateException("снятие блокировки больше заблокированного: u" + u + " a" + a);
        locked[i] -= x;
    }

    /** Приход вне торгов. */
    void credit(int u, int a, long amount, long at, byte kind, byte ref, long refId) {
        int i = u * ASSETS + a;
        flushNet(i);
        total[i] += amount;
        add(u, a, at, amount, kind, 0, ref, refId);
    }

    /** Расход вне торгов из заблокированного. */
    void debitLocked(int u, int a, long amount, long at, byte kind, byte ref, long refId) {
        int i = u * ASSETS + a;
        if (locked[i] < amount) throw new IllegalStateException("списание больше блокировки");
        flushNet(i);
        locked[i] -= amount;
        total[i] -= amount;
        add(u, a, at, -amount, kind, 0, ref, refId);
    }

    /** Расход вне торгов из доступного (поправка). */
    void debit(int u, int a, long amount, long at, byte kind, byte ref, long refId) {
        int i = u * ASSETS + a;
        flushNet(i);
        total[i] -= amount;
        add(u, a, at, -amount, kind, 0, ref, refId);
    }

    /** Движение по сделке: в итог (проводка — позже). */
    void trade(int u, int a, long delta, long sec) {
        int i = u * ASSETS + a;
        total[i] += delta;
        net[i] += delta;
        netTrades[i]++;
        netLast[i] = sec;
        if (!netDirty[i]) {
            netDirty[i] = true;
            dirty.add(i);
        }
    }

    private void flushNet(int i) {
        if (!netDirty[i]) return;
        add(i / ASSETS, i % ASSETS, netLast[i], net[i], TRADE, netTrades[i], REF_NONE, 0);
        net[i] = 0;
        netTrades[i] = 0;
        netDirty[i] = false;
    }

    private void add(int u, int a, long at, long amount, byte kind, int trades, byte ref, long refId) {
        day.add(new Entry(u, a, at, amount, kind, trades, ref, refId, counter++));
    }

    /** Конец суток: итоги сделок, сортировка по моменту и порядку, запись. */
    void dayEnd(TableSink sink) throws IOException {
        for (int i : dirty) flushNet(i);
        dirty.clear();
        day.sort(Comparator.comparingLong(Entry::at).thenComparingLong(Entry::n));
        for (Entry e : day) {
            int i = e.user() * ASSETS + e.asset();
            ledgerBal[i] += e.amount();
            if (ledgerBal[i] < 0) throw new IllegalStateException("проводки: остаток ушёл в минус у " + userIds[e.user()]);
            int s = Defs.asset(e.asset()).scale();
            sink.add(nextId++, userIds[e.user()], Defs.asset(e.asset()).code(), e.at(), BigDecimal.valueOf(e.amount(), s),
                    BigDecimal.valueOf(ledgerBal[i], s), KINDS[e.kind()], e.kind() == TRADE ? e.trades() : null,
                    e.ref() == REF_DEPOSIT ? e.refId() : null, e.ref() == REF_WITHDRAWAL ? e.refId() : null,
                    e.ref() == REF_P2P ? e.refId() : null, e.ref() == REF_FIAT ? e.refId() : null);
            entries++;
        }
        day.clear();
    }

    /** Остатки по проводкам совпали с остатками кошелька (конец суток). */
    boolean ledgerMatches() {
        return Arrays.equals(ledgerBal, total);
    }

    static final String[] KINDS = {"deposit", "correction", "withdrawal", "withdrawal_fee", "trade", "p2p_buy", "p2p_sell",
            "fiat_deposit", "fiat_withdrawal", "fiat_fee"};

    /** Σ остатков по активу (обязательства). */
    long liabilities(int a) {
        long s = 0;
        for (int u = 0; u < users; u++) s += total[u * ASSETS + a];
        return s;
    }
}
