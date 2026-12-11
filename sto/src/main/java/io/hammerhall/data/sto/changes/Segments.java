package io.hammerhall.data.sto.changes;

import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.TsvReader;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Сегмент клиента на 1-е число месяца (00:00 по Москве) — по выпущенным {@code customers} и оплаченным
 * {@code orders} (момент {@code paid_at}); правило одно у генератора версий и у самопроверки, и его повторяет запрос по
 * таблицам выпуска:
 * <ol>
 *   <li>{@code new} — зарегистрирован меньше 3 календарных месяцев назад;</li>
 *   <li>{@code loyal} — 4 и больше оплаченных заказа за 12 месяцев и оплата за последние 6;</li>
 *   <li>{@code active} — оплата за последние 6 месяцев;</li>
 *   <li>{@code sleeping} — оплата за 12 месяцев, но не за 6;</li>
 *   <li>{@code lost} — оплат за 12 месяцев нет (и не было никогда).</li>
 * </ol>
 * Месяцы — календарные: «за 12 месяцев до 01.09.2027» — {@code paid_at} в [01.09.2026, 01.09.2027) по Москве.
 */
public final class Segments {
    public static final byte NEW = 0, ACTIVE = 1, LOYAL = 2, SLEEPING = 3, LOST = 4;

    /** Наибольший id клиента; индексы массивов — id. */
    public final int n;
    public final int[] registered, city;
    public final boolean[] b2b;
    /** Оплаты клиента {@code c} — {@code paid[start[c] … start[c + 1])}, по возрастанию. */
    final int[] start, paid;

    private Segments(int n, int[] registered, int[] city, boolean[] b2b, int[] start, int[] paid) {
        this.n = n;
        this.registered = registered;
        this.city = city;
        this.b2b = b2b;
        this.start = start;
        this.paid = paid;
    }

    /** Клиенты и оплаты заказов из папки выпуска. */
    public static Segments load(Path dir) throws IOException {
        int cap = 1 << 16, n = 0;
        int[] reg = new int[cap], city = new int[cap];
        boolean[] b2b = new boolean[cap];
        try (TsvReader r = TsvReader.open(dir.resolve("customers.tsv.gz"))) {
            int cId = r.col("id"), cReg = r.col("registered_at"), cCity = r.col("city_id"), cB2b = r.col("is_b2b");
            while (r.next()) {
                int id = r.getInt(cId);
                if (id != n + 1) throw new IllegalStateException("customers: id " + id + " после " + n);
                if (id >= cap) {
                    cap *= 2;
                    reg = Arrays.copyOf(reg, cap);
                    city = Arrays.copyOf(city, cap);
                    b2b = Arrays.copyOf(b2b, cap);
                }
                reg[id] = r.getInt(cReg);
                city[id] = r.getInt(cCity);
                b2b[id] = r.getBool(cB2b);
                n = id;
            }
        }
        int[] cnt = new int[n + 2];
        int m = 0;
        int[] oc = new int[1 << 16], op = new int[1 << 16];
        try (TsvReader r = TsvReader.open(dir.resolve("orders.tsv.gz"))) {
            int cCust = r.col("customer_id"), cPaid = r.col("paid_at");
            while (r.next()) {
                if (r.isNull(cPaid)) continue;
                if (m == oc.length) {
                    oc = Arrays.copyOf(oc, m * 2);
                    op = Arrays.copyOf(op, m * 2);
                }
                oc[m] = r.getInt(cCust);
                op[m] = r.getInt(cPaid);
                cnt[oc[m] + 1]++;
                m++;
            }
        }
        int[] start = new int[n + 2];
        for (int c = 1; c <= n + 1; c++) start[c] = start[c - 1] + cnt[c];
        int[] fill = Arrays.copyOf(start, n + 2), paid = new int[m];
        for (int i = 0; i < m; i++) paid[fill[oc[i]]++] = op[i];
        for (int c = 1; c <= n; c++) Arrays.sort(paid, start[c], start[c + 1]);
        return new Segments(n, Arrays.copyOf(reg, n + 1), Arrays.copyOf(city, n + 1), Arrays.copyOf(b2b, n + 1), start, paid);
    }

    /** 00:00 по Москве 1-го числа месяца {@code d} (берётся год и месяц). */
    public static long monthStart(LocalDate d) {
        return Facts.msk(d.getYear(), d.getMonthValue(), 1, 0, 0);
    }

    /** Начала месяцев (00:00 по Москве 1-го числа) в {@code (from, to)}: границы пересчёта сегментов. */
    public static long[] boundaries(long from, long to) {
        List<Long> out = new ArrayList<>();
        LocalDate d = LocalDate.ofEpochDay(Math.floorDiv(from + Facts.MSK, Facts.DAY)).withDayOfMonth(1);
        for (; ; d = d.plusMonths(1)) {
            long b = monthStart(d);
            if (b >= to) break;
            if (b > from) out.add(b);
        }
        long[] a = new long[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }

    /** Сегмент клиента {@code c} на границу месяца {@code b} (00:00 по Москве 1-го числа). */
    public byte at(int c, long b) {
        LocalDate d = LocalDate.ofEpochDay(Math.floorDiv(b + Facts.MSK, Facts.DAY));
        return at(c, b, monthStart(d.minusMonths(3)), monthStart(d.minusMonths(6)), monthStart(d.minusMonths(12)));
    }

    /** То же с готовыми началами месяцев за 3, 6 и 12 месяцев до {@code b}. */
    public byte at(int c, long b, long m3, long m6, long m12) {
        if (registered[c] >= m3) return NEW;
        int from = start[c], to = start[c + 1];
        int last = -1;
        int n12 = 0;
        for (int i = from; i < to; i++) {
            int p = paid[i];
            if (p >= b) break;
            last = p;
            if (p >= m12) n12++;
        }
        if (last >= m6) return n12 >= 4 ? LOYAL : ACTIVE;
        if (last >= m12) return SLEEPING;
        return LOST;
    }

    public static String code(byte s) {
        return io.hammerhall.data.sto.StoSchema.SEGMENTS[s];
    }
}
