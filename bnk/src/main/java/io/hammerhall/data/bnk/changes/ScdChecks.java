package io.hammerhall.data.bnk.changes;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Самопроверка {@code client_segments} по тексту выпуска (спецификация Р3.4, §1.3, §3, §6): у каждого клиента
 * версии 1 … n без разрывов и наложений, текущая — одна и последняя; версия 1 — с {@code joined_on}; валюта — банка
 * клиента; сегмент на каждое 1-е число от начала данных до «сейчас» пересчитывается по {@code account_entries} и
 * {@code fx_rates} ({@link Balances}, {@link Segments}) и совпадает с версией, что действует в эти сутки; версия
 * начинается только с пересчёта, сменившего сегмент, и несёт его средний остаток; ничего после «сейчас».
 */
final class ScdChecks {
    private ScdChecks() {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        Balances b = Balances.load(dir, ctx.period().from(), ScdModule.cutoff(ctx));
        // версии выпуска — по клиенту и номеру
        int n = 0;
        int[] client = new int[1 << 16], ver = new int[1 << 16], from = new int[1 << 16], to = new int[1 << 16];
        byte[] seg = new byte[1 << 16];
        long[] avg = new long[1 << 16], sk = new long[1 << 16];
        boolean[] cur = new boolean[1 << 16];
        List<String> currency = new ArrayList<>();
        long nCurrency = 0, prevSk = 0, nSk = 0;
        List<String> segs = List.of(ChangesTables.SEGMENTS);
        try (TsvReader r = TsvReader.open(dir.resolve("client_segments.tsv.gz"))) {
            int cSk = r.col("segment_sk"), cC = r.col("client_id"), cV = r.col("version"), cS = r.col("segment"),
                    cA = r.col("avg_balance"), cCur = r.col("currency"), cF = r.col("valid_from"), cT = r.col("valid_to"),
                    cI = r.col("is_current");
            while (r.next()) {
                if (n == client.length) {
                    int cap = n + (n >> 1);
                    client = Arrays.copyOf(client, cap);
                    ver = Arrays.copyOf(ver, cap);
                    from = Arrays.copyOf(from, cap);
                    to = Arrays.copyOf(to, cap);
                    seg = Arrays.copyOf(seg, cap);
                    avg = Arrays.copyOf(avg, cap);
                    sk = Arrays.copyOf(sk, cap);
                    cur = Arrays.copyOf(cur, cap);
                }
                sk[n] = r.getLong(cSk);
                if (sk[n] != prevSk + 1) nSk++;
                prevSk = sk[n];
                client[n] = r.getInt(cC);
                ver[n] = r.getInt(cV);
                seg[n] = (byte) segs.indexOf(r.get(cS));
                avg[n] = r.isNull(cA) ? -1 : r.getMinor(cA);
                from[n] = (int) LocalDate.parse(r.get(cF)).toEpochDay();
                to[n] = r.isNull(cT) ? Integer.MAX_VALUE : (int) LocalDate.parse(r.get(cT)).toEpochDay();
                cur[n] = r.getBool(cI);
                int c = client[n];
                if (c > b.maxClient || !b.present[c] || !r.get(cCur).equals(b.bankCurrency.get(b.bank[c]))) {
                    if (nCurrency++ < 5) currency.add("версия " + sk[n] + ": клиента нет или валюта не банка клиента");
                }
                n++;
            }
        }
        report.expectNone("scd: суррогатный ключ — 1 … n по порядку строк", nSk, List.of(), "версий " + n);
        report.expectNone("scd: валюта версии — валюта банка клиента", nCurrency, currency, "");
        // порядок ключа: по началу, затем клиенту
        long nOrder = 0;
        for (int i = 1; i < n; i++) {
            if (from[i] < from[i - 1] || (from[i] == from[i - 1] && client[i] <= client[i - 1])) nOrder++;
        }
        report.expectNone("scd: суррогатный ключ — по началу версии, затем по клиенту", nOrder, List.of(), "");

        long[] key = new long[n];
        for (int i = 0; i < n; i++) key[i] = ((long) client[i] << 40) | ((long) ver[i] << 24) | i;
        if (n >= 1 << 24) throw new IllegalStateException("версий больше 2^24 — расширь ключ сортировки");
        Arrays.sort(key);
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) idx[i] = (int) (key[i] & 0xffffff);

        ScdModule.Versions want = ScdModule.build(b);
        int last = b.monthStart[b.months];
        List<String> shape = new ArrayList<>(), rule = new ArrayList<>(), late = new ArrayList<>();
        long nShape = 0, nRule = 0, nLate = 0, clients = 0, checkedBounds = 0;
        int j = 0, w = 0;
        int[] ms = b.monthStart;
        for (int c = 1; c <= b.maxClient; c++) {
            if (!b.present[c]) continue;
            clients++;
            int a = j;
            while (j < n && client[idx[j]] == c) j++;
            int a2 = w;
            while (w < want.n && want.client[w] == c) w++;
            if (a == j) {
                if (nShape++ < 5) shape.add("клиент " + c + ": нет версий");
                continue;
            }
            for (int k = a; k < j; k++) {
                int i = idx[k];
                boolean isLast = k == j - 1;
                int nextFrom = isLast ? Integer.MAX_VALUE : from[idx[k + 1]];
                if (ver[i] != k - a + 1 || to[i] != nextFrom || cur[i] != isLast || to[i] <= from[i]
                        || (k == a && from[i] != b.joined[c]) || (k > a && seg[i] == seg[idx[k - 1]])) {
                    if (nShape++ < 5) shape.add("клиент " + c + ", версия " + ver[i] + ": разрыв, наложение, текущая, начало "
                            + "версии 1 или та же сегмент подряд");
                }
                if (from[i] > Math.max(last, b.joined[c]) && nLate++ < 5) late.add("клиент " + c + ", версия " + ver[i]);
            }
            // сегмент на каждое 1-е число — как у версии, что действует в эти сутки
            int k = a;
            for (int m = 1; m <= b.months; m++) {
                if (ms[m] <= b.joined[c]) continue;
                while (k + 1 < j && from[idx[k + 1]] <= ms[m]) k++;
                checkedBounds++;
                byte s = Segments.of(b.bankCurrency.get(b.bank[c]), b.average(c, m - 1));
                if (seg[idx[k]] != s && nRule++ < 5) {
                    rule.add("клиент " + c + " на " + LocalDate.ofEpochDay(ms[m]) + ": версия " + ChangesTables.SEGMENTS[seg[idx[k]]]
                            + ", по остаткам " + ChangesTables.SEGMENTS[s]);
                }
            }
            // и все поля — как по правилу (начало, сегмент, средний остаток)
            boolean same = w - a2 == j - a;
            for (int q = 0; same && q < j - a; q++) {
                int i = idx[a + q];
                same = from[i] == want.from[a2 + q] && seg[i] == want.seg[a2 + q] && avg[i] == want.avg[a2 + q];
            }
            if (!same && nRule++ < 5) rule.add("клиент " + c + ": версии не как по правилу (начало, сегмент, средний остаток)");
        }
        report.expectNone("scd: версии 1 … n без разрывов и наложений, текущая — последняя, версия 1 — с joined_on, "
                + "соседние — с разным сегментом", nShape, shape, "клиентов " + clients + ", версий " + n);
        report.expectNone("scd: сегмент на каждое 1-е число = пересчёт по account_entries и fx_rates (средний дневной "
                + "остаток прошлого месяца, пороги валюты банка)", nRule, rule, String.format(Locale.ROOT,
                "границ проверено %d, месяцев %d, счетов в другой валюте %d", checkedBounds, b.months, b.fxAccounts));
        report.expectNone("scd: версий после «сейчас» нет", nLate, late, "последний пересчёт " + LocalDate.ofEpochDay(last));
        report.expect("scd: клиентов в истории — все клиенты выпуска", clients == countDistinct(client, n),
                "клиентов " + clients);
    }

    private static long countDistinct(int[] a, int n) {
        int[] s = Arrays.copyOf(a, n);
        Arrays.sort(s);
        long d = 0;
        for (int i = 0; i < n; i++) if (i == 0 || s[i] != s[i - 1]) d++;
        return d;
    }
}
