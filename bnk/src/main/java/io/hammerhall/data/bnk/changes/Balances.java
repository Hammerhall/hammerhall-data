package io.hammerhall.data.bnk.changes;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Средний дневной остаток клиента за месяц в валюте банка — по выпущенным {@code banks}, {@code clients},
 * {@code accounts}, {@code account_entries} и {@code fx_rates}; правило одно у генератора истории сегментов и у
 * самопроверки, его повторяет запрос по таблицам выпуска ({@code pg-check.sql}):
 * <ol>
 *   <li>сутки — по Москве (UTC+3); остаток счёта на конец суток — {@code balance_after} последней проводки счёта с
 *       моментом до конца суток (проводки счёта по {@code id} идут по времени), до первой проводки — 0;</li>
 *   <li>счета — текущие, карточные, накопительные, вклады и валютные ({@link #ASSET_KINDS}); кредитные карты и кредиты —
 *       нет;</li>
 *   <li>счёт в валюте, отличной от валюты банка (юани у «Драупнира»), — по курсу дня: остаток × курс валюты счёта /
 *       курс валюты банка ({@code fx_rates.rub_per_unit}, у рубля — 1), до сотых, половина — от нуля;</li>
 *   <li>средний — сумма остатков всех счетов клиента на конец каждых суток месяца / число суток месяца, до сотых,
 *       половина — от нуля.</li>
 * </ol>
 * Месяцы — от начала данных (1-е число месяца начала периода): проводок раньше в выпуске нет. Месяц входит, если
 * 1-е число следующего (00:00 по Москве) — не позже {@code cutoff}: остатки месяца полны.
 */
final class Balances {
    static final long DAY = 86_400L, MSK = 3 * 3_600L;
    static final List<String> ASSET_KINDS = List.of("current", "card", "savings", "deposit", "fx");
    static final long RATE_ONE = 1_000_000L;

    /** Банк → валюта. */
    final Map<Integer, String> bankCurrency = new HashMap<>();
    /** Банк → код (banks.code). */
    final Map<Integer, String> bankCode = new HashMap<>();
    /** Наибольший id клиента; массивы клиентов — по id. */
    final int maxClient;
    final boolean[] present;
    final int[] bank, joined;
    /** Начала месяцев (сутки от 1970, по Москве): {@code monthStart[0]} — начало данных, {@code [months]} — последняя граница. */
    final int[] monthStart;
    final int months;
    /** Сумма остатков на конец суток по клиенту и месяцу, сотые валюты банка: {@code sum[client * months + m]}. */
    private final long[] sum;
    /** Счетов и проводок прочитано; счетов в другой валюте. */
    long accounts, entries, fxAccounts;

    private Balances(int maxClient, int[] monthStart) {
        this.maxClient = maxClient;
        this.present = new boolean[maxClient + 1];
        this.bank = new int[maxClient + 1];
        this.joined = new int[maxClient + 1];
        this.monthStart = monthStart;
        this.months = monthStart.length - 1;
        this.sum = new long[Math.multiplyExact(maxClient + 1, Math.max(months, 1))];
    }

    /** Сутки (по Москве) момента. */
    static int day(long epochSecond) {
        return (int) Math.floorDiv(epochSecond + MSK, DAY);
    }

    /** 00:00 по Москве суток {@code day}. */
    static long midnight(int day) {
        return day * DAY - MSK;
    }

    /** Начала месяцев от {@code from} (1-е число) до последнего 1-го числа, полночь которого по Москве — не позже {@code cutoff}. */
    static int[] months(LocalDate from, long cutoff) {
        List<Integer> out = new ArrayList<>();
        for (LocalDate d = from.withDayOfMonth(1); midnight((int) d.toEpochDay()) <= cutoff; d = d.plusMonths(1)) {
            out.add((int) d.toEpochDay());
        }
        if (out.isEmpty()) out.add((int) from.withDayOfMonth(1).toEpochDay());
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Прочитать выпуск {@code dir}: банки, клиенты, счета, курсы и проводки. */
    static Balances load(Path dir, LocalDate from, long cutoff) throws IOException {
        int maxClient = 0;
        try (TsvReader r = TsvReader.open(dir.resolve("clients.tsv.gz"))) {
            int cId = r.col("id");
            while (r.next()) maxClient = Math.max(maxClient, r.getInt(cId));
        }
        Balances b = new Balances(maxClient, months(from, cutoff));
        try (TsvReader r = TsvReader.open(dir.resolve("banks.tsv.gz"))) {
            int cId = r.col("id"), cCur = r.col("currency"), cCode = r.col("code");
            while (r.next()) {
                b.bankCurrency.put(r.getInt(cId), r.get(cCur));
                b.bankCode.put(r.getInt(cId), r.get(cCode));
            }
        }
        try (TsvReader r = TsvReader.open(dir.resolve("clients.tsv.gz"))) {
            int cId = r.col("id"), cBank = r.col("bank_id"), cJoined = r.col("joined_on");
            while (r.next()) {
                int id = r.getInt(cId);
                b.present[id] = true;
                b.bank[id] = r.getInt(cBank);
                b.joined[id] = (int) LocalDate.parse(r.get(cJoined)).toEpochDay();
            }
        }
        b.readEntries(dir);
        return b;
    }

    /** Курсы {@code fx_rates}: валюта → курс по суткам от начала данных до последней границы (миллионные доли рубля). */
    private Map<String, long[]> rates(Path dir) throws IOException {
        int d0 = monthStart[0], n = monthStart[months] - d0;
        Map<String, long[]> out = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("fx_rates.tsv.gz"))) {
            int cDay = r.col("day"), cCur = r.col("currency"), cRate = r.col("rub_per_unit");
            while (r.next()) {
                int d = (int) LocalDate.parse(r.get(cDay)).toEpochDay() - d0;
                if (d < 0 || d >= n) continue;
                out.computeIfAbsent(r.get(cCur), k -> new long[n])[d] = r.getScaled(cRate, 6);
            }
        }
        return out;
    }

    private void readEntries(Path dir) throws IOException {
        int cap = 1 << 16;
        int[] client = new int[cap];
        byte[] mode = new byte[cap]; // 0 — не считается, 1 — в валюте банка, 2 — в другой валюте
        String[] cur = new String[cap];
        try (TsvReader r = TsvReader.open(dir.resolve("accounts.tsv.gz"))) {
            int cId = r.col("id"), cClient = r.col("client_id"), cKind = r.col("kind"), cCur = r.col("currency");
            while (r.next()) {
                int id = r.getInt(cId);
                if (id >= cap) {
                    cap = Math.max(cap * 2, id + 1);
                    client = Arrays.copyOf(client, cap);
                    mode = Arrays.copyOf(mode, cap);
                    cur = Arrays.copyOf(cur, cap);
                }
                int c = r.getInt(cClient);
                client[id] = c;
                String currency = r.get(cCur);
                boolean asset = ASSET_KINDS.contains(r.get(cKind));
                boolean same = currency.equals(bankCurrency.get(bank[c]));
                mode[id] = (byte) (!asset ? 0 : same ? 1 : 2);
                if (asset && !same) {
                    cur[id] = currency;
                    fxAccounts++;
                }
                accounts++;
            }
        }
        Map<String, long[]> rates = fxAccounts > 0 ? rates(dir) : Map.of();
        long[] bal = new long[cap];
        int[] last = new int[cap];
        Arrays.fill(last, Integer.MIN_VALUE);
        try (TsvReader r = TsvReader.open(dir.resolve("account_entries.tsv.gz"))) {
            int cAcc = r.col("account_id"), cAt = r.col("posted_at"), cBal = r.col("balance_after");
            while (r.next()) {
                entries++;
                int a = r.getInt(cAcc);
                if (mode[a] == 0) continue;
                int d = day(r.getLong(cAt));
                if (d < last[a]) throw new IllegalStateException("account_entries: проводки счёта " + a + " не по времени");
                if (last[a] != Integer.MIN_VALUE && d > last[a]) add(client[a], mode[a], cur[a], bal[a], last[a], d, rates);
                bal[a] = r.getMinor(cBal);
                last[a] = d;
            }
        }
        int end = monthStart[months];
        for (int a = 0; a < cap; a++) {
            if (mode[a] != 0 && last[a] != Integer.MIN_VALUE) add(client[a], mode[a], cur[a], bal[a], last[a], end, rates);
        }
    }

    /** Остаток {@code v} на конец суток {@code [from, to)} — в суммы клиента по месяцам. */
    private void add(int c, byte mode, String currency, long v, int from, int to, Map<String, long[]> rates) {
        if (v == 0 || months == 0) return;
        int d0 = monthStart[0];
        from = Math.max(from, d0);
        to = Math.min(to, monthStart[months]);
        if (from >= to) return;
        int m = Arrays.binarySearch(monthStart, from);
        m = m >= 0 ? m : -m - 2;
        if (mode == 1) {
            for (int d = from; d < to; ) {
                int e = Math.min(to, monthStart[m + 1]);
                sum[c * months + m] += Math.multiplyExact(v, (long) (e - d));
                d = e;
                m++;
            }
            return;
        }
        long[] ra = rates.get(currency), rb = "RUB".equals(bankCurrency.get(bank[c])) ? null : rates.get(bankCurrency.get(bank[c]));
        if (ra == null && !"RUB".equals(currency)) throw new IllegalStateException("fx_rates: нет курса " + currency);
        for (int d = from; d < to; d++) {
            while (d >= monthStart[m + 1]) m++;
            long a = ra == null ? RATE_ONE : ra[d - d0], b2 = rb == null ? RATE_ONE : rb[d - d0];
            if (a == 0 || b2 == 0) throw new IllegalStateException("fx_rates: нет курса на " + LocalDate.ofEpochDay(d));
            sum[c * months + m] += convert(v, a, b2);
        }
    }

    /** Остаток в сотых валюты счёта → сотые валюты банка: {@code v × a / b}, половина — от нуля. */
    static long convert(long v, long a, long b) {
        BigInteger[] qr = BigInteger.valueOf(v).multiply(BigInteger.valueOf(a)).divideAndRemainder(BigInteger.valueOf(b));
        return roundHalfAway(qr[0].longValueExact(), qr[1].abs().shiftLeft(1).compareTo(BigInteger.valueOf(b)) >= 0, v < 0);
    }

    private static long roundHalfAway(long q, boolean up, boolean negative) {
        return up ? (negative ? q - 1 : q + 1) : q;
    }

    /** Средний дневной остаток клиента за месяц {@code m} (сотые валюты банка). */
    long average(int c, int m) {
        long s = sum[c * months + m];
        long days = monthStart[m + 1] - monthStart[m];
        long q = s / days, rem = Math.abs(s % days);
        return roundHalfAway(q, rem * 2 >= days, s < 0);
    }

    /** Есть ли полные остатки хоть одного месяца. */
    boolean hasMonths() {
        return months > 0;
    }
}
