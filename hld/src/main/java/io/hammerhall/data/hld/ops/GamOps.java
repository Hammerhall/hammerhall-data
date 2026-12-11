package io.hammerhall.data.hld.ops;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * «Свартальвхейм Игры» («Вигрид»): покупки в веб-магазине (рубли — с НДС, валюта — без российского НДС, по курсу дня)
 * и на платформах (выручка в долларах платформы, комиссия 30 %), возвраты и оспаривания, выплаты платформ, хостинг
 * регионов.
 */
final class GamOps extends Base {
    static final String DS = "gam-data-v1";
    private static final int V = Group.VIGRID;

    GamOps(GenContext ctx) {
        super(ctx);
    }

    // платформа × месяц → валовая и комиссия в стомиллионных долях доллара
    private final Map<Long, long[]> platformMonth = new TreeMap<>();

    @Override
    void run() throws IOException {
        purchases();
        payouts();
        hosting();
    }

    private void purchases() throws IOException {
        Tsv.Reader r = HldInputs.open(ctx.config(), "gam_purchases");
        int id = r.col("id"), num = r.col("number"), pl = r.col("player_id"), ch = r.col("channel"), cur = r.col("currency"),
                amt = r.col("amount"), m = r.col("method"), st = r.col("status"), done = r.col("completed_at"), rf = r.col("refunded_at");
        List<Integer> platforms = refs.invented("platform");
        int acq = refs.groupCp[Group.DRAUPNIR], ou = staff.dept(V, "live");
        r.each(x -> {
            if (x.isNull(done)) return;
            long t = x.getLong(done);
            if (t >= ctxNow()) return;
            long pid = x.getLong(id);
            String c = x.get(cur);
            long nano = x.getMinor(amt) * 1_000_000L;
            boolean platform = x.get(ch).equals("platform");
            int pcp = platforms.get((int) Math.floorMod(x.getLong(pl), (long) platforms.size()));
            post(pid, x.get(num), t, c, nano, platform, pcp, acq, ou, 1, x.get(m));
            String status = x.get(st);
            if ((status.equals("refunded") || status.equals("chargeback")) && !x.isNull(rf) && x.getLong(rf) < ctxNow()) {
                post(pid, x.get(num), x.getLong(rf), c, nano, platform, pcp, acq, ou, -1, x.get(m));
            }
        });
        j.flushSummaries();
    }

    private void post(long pid, String number, long t, String c, long nano, boolean platform, int pcp, int acq, int ou, int sign,
                      String method) throws IOException {
        LocalDate d = day(t);
        long rub = fx.rub(c, nano, d);
        Doc doc = j.doc(V, "game_sale", d, at(t)).src(DS, "purchases", String.valueOf(pid)).amount(sign * rub)
                .comment(sign < 0 ? "Возврат покупки " + number : null);
        if (!c.equals("RUB")) doc.currency(c, sign * nano);
        if (platform) {
            long usdNano = Math.round(nano * fx.rate(c, d) / fx.rate("USD", d));
            long fee = Math.round(usdNano * 0.30), feeRub = Math.round(rub * 0.30);
            doc.cp(pcp).ct(refs.contract(V, pcp, "platform"));
            doc.dr("62.21", sign * rub).cp(pcp).cur("USD", sign * usdNano).src(DS, "purchases", pid);
            doc.cr("90.01.2", sign * rub).item(I05).ou(ou);
            doc.next();
            doc.dr("44.01", sign * feeRub).item(E08).ou(ou);
            doc.cr("60.21", sign * feeRub).cp(pcp).cur("USD", sign * fee);
            long[] pm = platformMonth.computeIfAbsent((long) pcp * 100 + Journal.month(d), k -> new long[2]);
            pm[0] += sign * usdNano;
            pm[1] += sign * fee;
        } else {
            doc.cp(refs.retailCp);
            if (c.equals("RUB")) {
                int rate = vat(d);
                long v = vatIn(rub, rate);
                doc.dr("57.03", sign * rub).cp(acq).ic(Group.DRAUPNIR);
                doc.cr("90.01.2", sign * rub).item(I05).ou(ou);
                doc.next();
                doc.dr("90.03", sign * v).item(I05);
                doc.cr("68.02", sign * v).item(I05);
                doc.vat(sign * v);
            } else {
                doc.dr("62.21", sign * rub).cp(refs.retailCp).cur(c, sign * nano).src(DS, "purchases", pid);
                doc.cr("90.01.2", sign * rub).item(I05).ou(ou);
                doc.next();
                doc.dr("57.03", sign * rub).cp(acq).ic(Group.DRAUPNIR);
                doc.cr("62.21", sign * rub).cp(refs.retailCp).cur(c, sign * nano).src(DS, "purchases", pid);
            }
            flows.acquiring(V, d, method.equals("sbp") ? Flows.SBP : Flows.CARD, sign * rub);
        }
        j.mass(doc, sign > 0 ? "purchases" : "purchases_refunded", pid);
        flows.control("gam.revenue", d, sign * (platform || !c.equals("RUB") ? rub : rub - vatIn(rub, vat(d))));
    }

    /** Платформы платят за месяц через 45 дней: на валютный счёт — нетто, комиссия — зачётом. */
    private void payouts() throws IOException {
        for (Map.Entry<Long, long[]> e : platformMonth.entrySet()) {
            int cp = (int) (e.getKey() / 100), m = (int) (e.getKey() % 100);
            LocalDate d = Journal.ym(m).atEndOfMonth().plusDays(45);
            long t = Journal.at(d, 15, 0);
            if (t >= ctxNow()) continue;
            long gross = e.getValue()[0], fee = e.getValue()[1], net = gross - fee;
            double rate = fx.rate("USD", d);
            long grossRub = Math.round(gross / 1e8 * rate * 100), feeRub = Math.round(fee / 1e8 * rate * 100), netRub = grossRub - feeRub;
            Doc doc = j.doc(V, "platform_report", d, t).user(staff.who(Group.FENSALIR, "accountant", d, cp).id).cp(cp)
                    .ct(refs.contract(V, cp, "platform")).amount(grossRub).currency("USD", gross)
                    .comment("Отчёт и выплата платформы за " + Journal.ym(m));
            doc.dr("52", netRub).cur("USD", net).item(C01);
            doc.dr("60.21", feeRub).cp(cp).cur("USD", fee);
            doc.cr("62.21", grossRub).cp(cp).cur("USD", gross);
            long temp = j.post(doc);
            Flows.Stmt s = flows.stmt(V, d, t, true, net / 1_000_000L, cp, "Выплата платформы за " + Journal.ym(m), temp);
            s.currency = "USD";
            s.payer = refs.cpName.get(cp);
        }
    }

    /** Хостинг регионов: серверы × 450 евро в месяц — счёт провайдера региона. */
    private void hosting() throws IOException {
        Map<Integer, long[]> region = new TreeMap<>();
        Tsv.Reader r = HldInputs.open(ctx.config(), "gam_servers");
        int rg = r.col("region_id"), op = r.col("opened_on"), cl = r.col("closed_on");
        r.each(x -> region.computeIfAbsent(x.getInt(rg), k -> new long[0]));
        List<Object[]> servers = new java.util.ArrayList<>();
        r.each(x -> servers.add(new Object[]{x.getInt(rg), x.getDate(op), x.getDate(cl)}));
        List<Integer> hosts = refs.invented("hosting");
        int ou = staff.dept(V, "dev");
        for (int m = 1; m < Journal.MONTHS; m++) {
            LocalDate end = Journal.ym(m).atEndOfMonth();
            long rec = Journal.at(end.plusDays(2), 10, 0);
            if (rec >= ctxNow()) break;
            for (int reg : region.keySet()) {
                long n = 0;
                for (Object[] s : servers) {
                    if ((Integer) s[0] != reg) continue;
                    LocalDate o = (LocalDate) s[1], c = (LocalDate) s[2];
                    if ((o == null || !o.isAfter(end)) && (c == null || c.isAfter(end))) n++;
                }
                if (n == 0) continue;
                int cp = hosts.get(reg % hosts.size());
                Flows.ApInv inv = new Flows.ApInv();
                inv.entity = V;
                inv.cp = cp;
                inv.contract = refs.contract(V, cp, "hosting");
                inv.kind = "services";
                inv.date = end;
                inv.receivedAt = rec;
                inv.currency = "EUR";
                inv.number = "HST-" + reg + "-" + Journal.ym(m);
                inv.dueDays = 30;
                Flows.ApLine l = new Flows.ApLine();
                l.description = "Хостинг серверов региона " + reg;
                l.qtyMilli = n * 1000;
                l.amount = n * 450_00; // в центах евро
                l.account = "20.01";
                l.item = E09;
                l.ou = ou;
                inv.lines.add(l);
                flows.ap.add(inv);
            }
        }
    }
}
