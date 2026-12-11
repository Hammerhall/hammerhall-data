package io.hammerhall.data.hld.ops;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;

import java.io.IOException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Биржа «Гротти» — сводно за сутки: комиссии сделок в монетах (своя цифровая валюта, 58.41) по индексу дня и в рублях
 * (из рублей клиентов, 76.41); скидки маркетмейкерам — сторно; комиссии вывода — доход, сетевые — расход; рубли
 * клиентов на спецсчёте (55.41).
 */
final class CrpOps extends Base {
    static final String DS = "crp-data-v1";
    private static final int G = Group.GROTTI;

    CrpOps(GenContext ctx) {
        super(ctx);
    }

    /** «0.00123456» → стомиллионные доли (8 знаков). */
    static long nano(String s) {
        boolean neg = s.startsWith("-");
        String a = neg ? s.substring(1) : s;
        int dot = a.indexOf('.');
        long whole = Long.parseLong(dot < 0 ? a : a.substring(0, dot));
        long frac = 0;
        if (dot >= 0) {
            String f = (a.substring(dot + 1) + "00000000").substring(0, 8);
            frac = Long.parseLong(f);
        }
        long v = whole * 100_000_000L + frac;
        return neg ? -v : v;
    }

    // день × актив → [комиссия сделок, комиссия вывода, сетевые расходы] в стомиллионных
    private final Map<String, long[]> fees = new TreeMap<>();

    private long[] at(LocalDate d, String asset) {
        return fees.computeIfAbsent(d + "|" + asset, k -> new long[3]);
    }

    // день → строк источника в документе дня: сделок, выводов, перемещений хранения
    private final Map<LocalDate, int[]> rows = new HashMap<>();

    private void count(LocalDate d, int what) {
        rows.computeIfAbsent(d, k -> new int[3])[what]++;
    }

    @Override
    void run() throws IOException {
        Map<Integer, String[]> markets = new HashMap<>();
        Tsv.Reader m = HldInputs.open(ctx.config(), "crp_markets");
        int mid = m.col("id"), mb = m.col("base"), mq = m.col("quote");
        m.each(r -> markets.put(r.getInt(mid), new String[]{r.get(mb), r.get(mq)}));
        Tsv.Reader t = HldInputs.open(ctx.config(), "crp_trades");
        int tm = t.col("market_id"), tat = t.col("at"), tbf = t.col("buyer_fee"), tsf = t.col("seller_fee");
        t.each(r -> {
            long when = r.getLong(tat);
            if (when >= ctxNow()) return;
            String[] mk = markets.get(r.getInt(tm));
            LocalDate d = day(when);
            at(d, mk[0])[0] += nano(r.get(tbf));
            at(d, mk[1])[0] += nano(r.get(tsf));
            count(d, 0);
        });
        Tsv.Reader w = HldInputs.open(ctx.config(), "crp_withdrawals");
        int wa = w.col("asset"), wf = w.col("fee"), wn = w.col("network_fee"), ws = w.col("status"), wsent = w.col("sent_at");
        w.each(r -> {
            if (!r.get(ws).equals("completed") || r.isNull(wsent)) return;
            long when = r.getLong(wsent);
            if (when >= ctxNow()) return;
            long[] v = at(day(when), r.get(wa));
            v[1] += nano(r.get(wf));
            if (!r.isNull(wn)) v[2] += nano(r.get(wn));
            count(day(when), 1);
        });
        Tsv.Reader c = HldInputs.open(ctx.config(), "crp_custody_moves");
        int ca = c.col("asset"), cn = c.col("network_fee"), cs = c.col("sent_at");
        c.each(r -> {
            if (r.isNull(cs) || r.isNull(cn)) return;
            long when = r.getLong(cs);
            if (when >= ctxNow()) return;
            at(day(when), r.get(ca))[2] += nano(r.get(cn));
            count(day(when), 2);
        });
        post();
        fiat();
    }

    private void post() throws IOException {
        Map<LocalDate, Map<String, long[]>> byDay = new TreeMap<>();
        for (Map.Entry<String, long[]> e : fees.entrySet()) {
            String[] k = e.getKey().split("\\|");
            byDay.computeIfAbsent(LocalDate.parse(k[0]), x -> new TreeMap<>()).put(k[1], e.getValue());
        }
        int ou = staff.dept(G, "ops");
        for (Map.Entry<LocalDate, Map<String, long[]>> day : byDay.entrySet()) {
            LocalDate d = day.getKey();
            // источник — сделки дня (в том же документе — комиссии выводов и сетевые расходы); без сделок — выводы, перемещения
            int[] n = rows.get(d);
            int what = n[0] > 0 ? 0 : n[1] > 0 ? 1 : 2;
            Doc doc = j.doc(G, "exchange_day", d, Journal.at(d, 23, 55)).routine().posted(Journal.at(d.plusDays(1), 3, 0))
                    .summaryOf(DS, new String[]{"trades", "withdrawals", "custody_moves"}[what], n[what])
                    .comment("Комиссии биржи за сутки по индексу дня");
            long total = 0;
            for (Map.Entry<String, long[]> a : day.getValue().entrySet()) {
                String asset = a.getKey();
                long trade = a.getValue()[0], wfee = a.getValue()[1], net = a.getValue()[2];
                if (asset.equals("RUB")) {
                    long rub = Math.round((trade + wfee) / 1_000_000.0);
                    doc.dr("76.41", rub).item(C01);
                    doc.cr("90.01.4", rub).item(I11).ou(ou);
                    doc.next();
                    total += rub;
                    flows.control("crp.fees", d, rub);
                    continue;
                }
                long incNano = trade + wfee;
                long inc = fx.rub(asset, incNano, d);
                doc.dr("58.41", inc).cur(asset, incNano).item(C01);
                doc.cr("90.01.4", inc).item(I11).ou(ou);
                doc.next();
                long exp = fx.rub(asset, net, d);
                doc.dr("91.02", exp).item(E30);
                doc.cr("58.41", exp).cur(asset, net).item(C01);
                doc.next();
                total += Math.abs(inc);
                flows.control("crp.fees", d, inc);
            }
            doc.amount(total);
            j.post(doc);
        }
    }

    /** Рубли клиентов: пополнения и выводы через спецсчёт, комиссия вывода — доход. */
    private void fiat() throws IOException {
        Tsv.Reader f = HldInputs.open(ctx.config(), "crp_fiat_transfers");
        int fdir = f.col("direction"), fa = f.col("amount"), ff = f.col("fee"), fs = f.col("status"), fc = f.col("completed_at");
        Map<LocalDate, long[]> days = new TreeMap<>();
        f.each(r -> {
            if (!r.get(fs).equals("completed") || r.isNull(fc)) return;
            long when = r.getLong(fc);
            if (when >= ctxNow()) return;
            long[] v = days.computeIfAbsent(day(when), k -> new long[4]);
            v[3]++;
            if (r.get(fdir).equals("deposit")) v[0] += r.getMinor(fa);
            else v[1] += r.getMinor(fa);
            v[2] += r.getMinorOr(ff, 0);
        });
        for (Map.Entry<LocalDate, long[]> e : days.entrySet()) {
            LocalDate d = e.getKey();
            long[] v = e.getValue();
            long t = Journal.at(d, 23, 50);
            Doc doc = j.doc(G, "exchange_fiat", d, t).routine().posted(Journal.at(d.plusDays(1), 3, 10)).summaryOf(DS, "fiat_transfers", (int) v[3])
                    .amount(v[0] + v[1]).comment("Рубли клиентов: пополнения и выводы за сутки");
            doc.pair("55.41", "76.41", v[0], C01);
            doc.pair("76.41", "55.41", v[1], C12);
            doc.dr("76.41", v[2]).item(C01);
            doc.cr("90.01.4", v[2]).item(I11).ou(staff.dept(G, "ops"));
            long temp = j.post(doc);
            flows.control("crp.fees", d, v[2]);
            if (v[0] > 0) {
                var s = flows.stmt(G, d, t, true, v[0], 0, "Пополнения клиентов за сутки (реестр)", temp);
                s.special = true;
                s.payer = "Реестр пополнений клиентов биржи";
            }
            if (v[1] > 0) {
                var s = flows.stmt(G, d, t, false, v[1], 0, "Выводы клиентов за сутки (реестр)", temp);
                s.special = true;
                s.payer = "Реестр выводов клиентов биржи";
            }
        }
    }
}
