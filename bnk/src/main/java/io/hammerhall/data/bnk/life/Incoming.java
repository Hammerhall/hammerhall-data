package io.hammerhall.data.bnk.life;

import java.util.Arrays;

/**
 * Входящие переводы нашим клиентам от наших же клиентов: копятся в проходе 1, в проходе 2 вливаются в журнал
 * получателя. Хранение — параллельные массивы примитивов; после прохода 1 — группировка по счёту получателя.
 */
final class Incoming {
    private long[] account = new long[1 << 16];
    private long[] at = new long[1 << 16];
    private long[] amount = new long[1 << 16];
    private long[] transfer = new long[1 << 16];
    private int size;
    private int[] start;
    private int[] order;
    private long maxAccount;

    void add(long accountId, long when, long amountMinor, long transferId) {
        if (size == account.length) {
            int n = account.length * 2;
            account = Arrays.copyOf(account, n);
            at = Arrays.copyOf(at, n);
            amount = Arrays.copyOf(amount, n);
            transfer = Arrays.copyOf(transfer, n);
        }
        account[size] = accountId;
        at[size] = when;
        amount[size] = amountMinor;
        transfer[size] = transferId;
        size++;
        if (accountId > maxAccount) maxAccount = accountId;
    }

    int size() {
        return size;
    }

    /** Группировка по счёту (устойчиво: внутри счёта — в порядке id перевода). */
    void seal(long maxAccountId) {
        long m = Math.max(maxAccountId, maxAccount);
        start = new int[(int) m + 2];
        for (int i = 0; i < size; i++) start[(int) account[i] + 1]++;
        for (int i = 1; i < start.length; i++) start[i] += start[i - 1];
        order = new int[size];
        int[] fill = Arrays.copyOf(start, start.length);
        for (int i = 0; i < size; i++) order[fill[(int) account[i]]++] = i;
    }

    /** Входящие на счета {@code [fromAccount, toAccountExclusive)}: номера записей, по времени, затем по id перевода. */
    int[] forAccounts(long fromAccount, long toAccountExclusive) {
        if (start == null || fromAccount >= start.length - 1) return new int[0];
        int lo = start[(int) fromAccount];
        int hi = start[(int) Math.min(toAccountExclusive, start.length - 1)];
        int[] out = Arrays.copyOfRange(order, lo, hi);
        // сортировка по (момент, id перевода): списки короткие
        Integer[] boxed = new Integer[out.length];
        for (int i = 0; i < out.length; i++) boxed[i] = out[i];
        Arrays.sort(boxed, (x, y) -> at[x] != at[y] ? Long.compare(at[x], at[y]) : Long.compare(transfer[x], transfer[y]));
        for (int i = 0; i < out.length; i++) out[i] = boxed[i];
        return out;
    }

    long account(int i) {
        return account[i];
    }

    long at(int i) {
        return at[i];
    }

    long amount(int i) {
        return amount[i];
    }

    long transfer(int i) {
        return transfer[i];
    }
}
