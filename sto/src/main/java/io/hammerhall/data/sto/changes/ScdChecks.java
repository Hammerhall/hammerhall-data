package io.hammerhall.data.sto.changes;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.sto.StoSchema;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.TsvReader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Самопроверка {@code customer_versions} по тексту выпуска (спецификация Р3.4, §1.3, §6): у каждого клиента версии
 * 1 … n без разрывов и наложений, текущая — одна и последняя; версия 1 — с регистрации, город регистрации, сегмент
 * {@code new} (у зарегистрированных до начала данных — сегмент на начало данных); юрлицо — как в {@code customers};
 * сегмент на каждое 1-е число от начала данных до «сейчас» пересчитывается по {@code orders} ({@link Segments}) и
 * совпадает с версией; новая версия — только регистрация, смена сегмента на 1-е
 * число или переезд (смена города); заказ — не раньше регистрации, город версии на момент заказа и город адреса
 * доставки — почти всегда один (исключения печатаются).
 */
final class ScdChecks {
    private ScdChecks() {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        long cutoff = Facts.cutoff(ctx.period());
        Segments sg = Segments.load(dir);
        // версии — по клиенту и номеру
        int n = 0;
        int[] cust = new int[1 << 16], ver = new int[1 << 16], city = new int[1 << 16], from = new int[1 << 16],
                to = new int[1 << 16];
        byte[] seg = new byte[1 << 16], why = new byte[1 << 16];
        boolean[] cur = new boolean[1 << 16], b2b = new boolean[1 << 16];
        try (TsvReader r = TsvReader.open(dir.resolve("customer_versions.tsv.gz"))) {
            int cC = r.col("customer_id"), cV = r.col("version"), cCity = r.col("city_id"), cS = r.col("segment"),
                    cB = r.col("is_b2b"), cF = r.col("valid_from"), cT = r.col("valid_to"), cCur = r.col("is_current"),
                    cR = r.col("reason");
            List<String> segs = List.of(StoSchema.SEGMENTS), reasons = List.of(StoSchema.VERSION_REASONS);
            while (r.next()) {
                if (n == cust.length) {
                    int cap = n + (n >> 1);
                    cust = Arrays.copyOf(cust, cap);
                    ver = Arrays.copyOf(ver, cap);
                    city = Arrays.copyOf(city, cap);
                    from = Arrays.copyOf(from, cap);
                    to = Arrays.copyOf(to, cap);
                    seg = Arrays.copyOf(seg, cap);
                    why = Arrays.copyOf(why, cap);
                    cur = Arrays.copyOf(cur, cap);
                    b2b = Arrays.copyOf(b2b, cap);
                }
                cust[n] = r.getInt(cC);
                ver[n] = r.getInt(cV);
                city[n] = r.getInt(cCity);
                seg[n] = (byte) segs.indexOf(r.get(cS));
                b2b[n] = r.getBool(cB);
                from[n] = r.getInt(cF);
                to[n] = r.isNull(cT) ? -1 : r.getInt(cT);
                cur[n] = r.getBool(cCur);
                why[n] = (byte) reasons.indexOf(r.get(cR));
                n++;
            }
        }
        long[] key = new long[n];
        for (int i = 0; i < n; i++) key[i] = ((long) cust[i] << 32) | ((long) ver[i] << 24) | i;
        Arrays.sort(key);
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) idx[i] = (int) (key[i] & 0xffffff);
        if (n >= 1 << 24) throw new IllegalStateException("версий больше 2^24 — расширь ключ сортировки");
        // начало версий клиента в idx
        int[] start = new int[sg.n + 2];
        for (int i = 0; i < n; i++) start[cust[idx[i]] + 1]++;
        for (int c = 1; c <= sg.n + 1; c++) start[c] += start[c - 1];

        long data0 = ScdModule.dataStart(ctx);
        long[] bounds = Segments.boundaries(data0 - 1, cutoff);
        List<String> shape = new ArrayList<>(), first = new ArrayList<>(), segBad = new ArrayList<>(), why2 = new ArrayList<>();
        long nShape = 0, nFirst = 0, nSeg = 0, nWhy = 0, checkedBounds = 0;
        for (int c = 1; c <= sg.n; c++) {
            int a = start[c], b = start[c + 1];
            if (a == b) {
                if (nShape++ < 5) shape.add("клиент " + c + ": нет версий");
                continue;
            }
            for (int j = a; j < b; j++) {
                int i = idx[j];
                boolean last = j == b - 1;
                int nextFrom = last ? -1 : from[idx[j + 1]];
                if (ver[i] != j - a + 1 || to[i] != nextFrom || cur[i] != last || (to[i] >= 0 && to[i] <= from[i])
                        || b2b[i] != sg.b2b[c]) {
                    if (nShape++ < 5) shape.add("клиент " + c + ", версия " + ver[i] + ": разрыв, наложение, текущая или юрлицо");
                }
                if (j == a) {
                    byte seg1 = sg.registered[c] < data0 ? sg.at(c, data0) : Segments.NEW;
                    if ((from[i] != sg.registered[c] || city[i] != sg.city[c] || seg[i] != seg1 || why[i] != ScdModule.REGISTRATION)
                            && nFirst++ < 5) {
                        first.add("клиент " + c + ": версия 1 ≠ регистрации (момент, город, сегмент new или на начало данных)");
                    }
                } else {
                    int p = idx[j - 1];
                    boolean ok = switch (why[i]) {
                        case ScdModule.SEGMENT -> city[i] == city[p] && seg[i] != seg[p] && Arrays.binarySearch(bounds, from[i]) >= 0;
                        case ScdModule.MOVE -> city[i] != city[p];
                        default -> false;
                    };
                    if ((!ok || from[i] >= cutoff) && nWhy++ < 5) {
                        why2.add("клиент " + c + ", версия " + ver[i] + ": причина " + StoSchema.VERSION_REASONS[why[i]]
                                + " не сходится с изменением");
                    }
                }
            }
            // сегмент на каждое 1-е число до «сейчас» — как у версии, что действует в этот момент
            int bi = Arrays.binarySearch(bounds, sg.registered[c]);
            bi = bi >= 0 ? bi + 1 : -bi - 1;
            int j = a;
            for (; bi < bounds.length; bi++) {
                long t = bounds[bi];
                while (j + 1 < b && from[idx[j + 1]] <= t) j++;
                checkedBounds++;
                byte want = sg.at(c, t);
                if (seg[idx[j]] != want && nSeg++ < 5) {
                    segBad.add("клиент " + c + " на " + java.time.LocalDate.ofEpochDay(Facts.mskDay(t)) + ": версия " + StoSchema.SEGMENTS[seg[idx[j]]]
                            + ", по заказам " + StoSchema.SEGMENTS[want]);
                }
            }
        }
        report.expectNone("scd: версии 1 … n без разрывов и наложений, текущая — последняя, юрлицо — как в customers",
                nShape, shape, "клиентов " + sg.n + ", версий " + n);
        report.expectNone("scd: версия 1 — регистрация (момент, город регистрации, new; до начала данных — сегмент на "
                + "начало данных)", nFirst, first, "");
        report.expectNone("scd: новая версия — смена сегмента на 1-е число или переезд, до «сейчас»", nWhy, why2, "");
        report.expectNone("scd: сегмент на каждое 1-е число = пересчёт по orders", nSeg, segBad, "границ проверено " + checkedBounds);

        // заказы × версия на их момент
        int[] addrCity = new int[1 << 16];
        int na = 0;
        try (TsvReader r = TsvReader.open(dir.resolve("addresses.tsv.gz"))) {
            int cId = r.col("id"), cCity = r.col("city_id");
            while (r.next()) {
                int id = r.getInt(cId);
                if (id >= addrCity.length) addrCity = Arrays.copyOf(addrCity, Math.max(id + 1, addrCity.length * 2));
                addrCity[id] = r.getInt(cCity);
                na = Math.max(na, id);
            }
        }
        long orders = 0, withAddr = 0, other = 0, before = 0;
        List<String> early = new ArrayList<>();
        try (TsvReader r = TsvReader.open(dir.resolve("orders.tsv.gz"))) {
            int cCust = r.col("customer_id"), cAt = r.col("created_at"), cAddr = r.col("address_id");
            while (r.next()) {
                orders++;
                int c = r.getInt(cCust);
                long at = r.getLong(cAt);
                int a = start[c], b = start[c + 1];
                if (a == b || at < from[idx[a]]) {
                    if (before++ < 5) early.add("заказ клиента " + c + " раньше регистрации");
                    continue;
                }
                int j = a;
                while (j + 1 < b && from[idx[j + 1]] <= at) j++;
                if (r.isNull(cAddr)) continue;
                withAddr++;
                int ad = r.getInt(cAddr);
                if (ad > na || addrCity[ad] != city[idx[j]]) other++;
            }
        }
        report.expectNone("scd: заказ — не раньше регистрации (версия на момент заказа есть)", before, early, "заказов " + orders);
        double share = withAddr == 0 ? 0 : other / (double) withAddr;
        report.expect("scd: город версии на момент заказа = город адреса доставки почти всегда",
                share <= 0.02, String.format(java.util.Locale.ROOT, "исключений %d из %d заказов с адресом (%.2f %%: запасной "
                        + "выбор адреса в другом городе, закупки для съёмок)", other, withAddr, share * 100));
    }
}
