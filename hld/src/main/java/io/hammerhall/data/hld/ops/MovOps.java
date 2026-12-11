package io.hammerhall.data.hld.ops;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.assets.Assets;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * «Свартальвхейм»: оплаты подписок и проката (аванс 62.02), признание подписки по месяцам, прокат — сразу, возвраты;
 * роялти лицензиарам по просмотрам. «Свартальвхейм Продакшн»: билеты группы, услуги производства по блокам съёмок и
 * монтажу — во вложения в НМА (08.05).
 */
final class MovOps extends Base {
    static final String DS = "mov-data-v1";
    private static final int S = Group.SVART, P = Group.PROD;
    /** Роялти за просмотр лицензионного фильма, коп. */
    static final long ROYALTY = 12_00;

    MovOps(GenContext ctx) {
        super(ctx);
    }

    @Override
    void run() throws IOException {
        Map<Integer, Integer> planMonths = new HashMap<>();
        Tsv.Reader pl = HldInputs.open(ctx.config(), "mov_plans");
        int pid = pl.col("id"), pm = pl.col("period_months");
        pl.each(r -> planMonths.put(r.getInt(pid), r.getInt(pm)));
        Map<Long, Integer> subPlan = new HashMap<>();
        Tsv.Reader sb = HldInputs.open(ctx.config(), "mov_subscriptions");
        int sid = sb.col("id"), sp = sb.col("plan_id");
        sb.each(r -> subPlan.put(r.getLong(sid), r.getInt(sp)));
        payments(planMonths, subPlan);
        royalties();
        production();
    }

    private final long[] recognize = new long[Journal.MONTHS];

    private void payments(Map<Integer, Integer> planMonths, Map<Long, Integer> subPlan) throws IOException {
        Tsv.Reader r = HldInputs.open(ctx.config(), "mov_payments");
        int id = r.col("id"), sub = r.col("subscription_id"), pur = r.col("purchase_id"), amt = r.col("amount_rub"), m = r.col("method"),
                st = r.col("status"), cr = r.col("created_at"), rf = r.col("refunded_at");
        int acq = refs.groupCp[Group.DRAUPNIR], cp = refs.retailCp, ou = staff.dept(S, "cont");
        r.each(x -> {
            String status = x.get(st);
            if (status.equals("failed")) return;
            long t = x.getLong(cr);
            if (t >= ctxNow()) return;
            long pidv = x.getLong(id), a = x.getMinor(amt);
            if (a == 0) return;
            LocalDate d = day(t);
            boolean purchase = !x.isNull(pur);
            boolean refunded = status.equals("refunded") && !x.isNull(rf) && x.getLong(rf) < ctxNow();
            int method = x.get(m).equals("sbp") ? Flows.SBP : Flows.CARD;
            Doc doc = j.doc(S, "payment_in", d, at(t)).cp(cp).amount(a).src(DS, "payments", String.valueOf(pidv));
            doc.dr("57.03", a).cp(acq).ic(Group.DRAUPNIR);
            doc.cr("62.02", a).cp(cp).src(DS, "payments", pidv);
            doc.next();
            if (purchase) {
                int rate = vat(d);
                long v = vatIn(a, rate);
                doc.dr("62.02", a).cp(cp).src(DS, "payments", pidv);
                doc.cr("90.01.2", a).item(I04).ou(ou);
                doc.next();
                doc.dr("90.03", v).item(I04);
                doc.cr("68.02", v).item(I04);
                doc.vat(v);
                flows.control("mov.recognized", d, a);
            } else if (!refunded) {
                int n = planMonths.getOrDefault(subPlan.getOrDefault(x.getLong(sub), 3), 1);
                long part = a / n;
                for (int k = 0; k < n; k++) {
                    LocalDate md = d.plusMonths(k);
                    if (md.isAfter(Journal.LAST.atEndOfMonth())) break;
                    long v = k == n - 1 ? a - part * (n - 1) : part;
                    if (Journal.at(YearMonth.from(md).atEndOfMonth(), 23, 0) >= ctxNow()) continue;
                    recognize[Journal.month(md)] += v;
                }
            }
            j.mass(doc, "payments", pidv);
            flows.acquiring(S, d, method, a);
            flows.control("mov.paid", d, a);
            if (refunded) {
                long rt = x.getLong(rf);
                LocalDate rd = day(rt);
                Doc rdoc = j.doc(S, "refund", rd, at(rt)).cp(cp).amount(a).src(DS, "payments", pidv);
                if (purchase) {
                    int rate = vat(d);
                    long v = vatIn(a, rate);
                    rdoc.dr("62.02", -a).cp(cp).src(DS, "payments", pidv);
                    rdoc.cr("90.01.2", -a).item(I04).ou(ou);
                    rdoc.next();
                    rdoc.dr("90.03", -v).item(I04);
                    rdoc.cr("68.02", -v).item(I04);
                    rdoc.next();
                    flows.control("mov.recognized", rd, -a);
                }
                rdoc.dr("62.02", a).cp(cp).src(DS, "payments", pidv);
                rdoc.cr("57.03", a).cp(acq).ic(Group.DRAUPNIR);
                j.mass(rdoc, "refunds", pidv);
                flows.acquiring(S, rd, method, -a);
                flows.control("mov.paid", rd, -a);
            }
        });
        j.flushSummaries();
        // признание подписок — помесячно, регламентной операцией
        for (int mi = 0; mi < Journal.MONTHS; mi++) {
            if (recognize[mi] == 0) continue;
            LocalDate end = Journal.ym(mi).atEndOfMonth();
            int rate = vat(end);
            long v = vatIn(recognize[mi], rate);
            Doc doc = j.doc(S, "revenue_recognition", end, Journal.at(end, 23, 30)).routine().posted(Journal.at(end.plusDays(1), 6, 0))
                    .amount(recognize[mi]).vat(v).comment("Признание выручки подписок за месяц");
            doc.dr("62.02", recognize[mi]).cp(cp);
            doc.cr("90.01.2", recognize[mi]).item(I04).ou(ou);
            doc.next();
            doc.dr("90.03", v).item(I04);
            doc.cr("68.02", v).item(I04);
            j.post(doc);
            flows.control("mov.recognized", end, recognize[mi]);
        }
    }

    /** Роялти: просмотры лицензионных фильмов × ставка — акт лицензиара за месяц (лицензии без НДС). */
    private void royalties() throws IOException {
        Tsv.Reader r = HldInputs.open(ctx.config(), "mov_views");
        int mv = r.col("movie_id"), st = r.col("started_at");
        List<Integer> lic = refs.invented("licensor");
        Map<Long, long[]> acts = new TreeMap<>();
        r.each(x -> {
            if (x.isNull(mv)) return;
            long t = x.getLong(st);
            if (t >= ctxNow() || t < Journal.at(LocalDate.of(2025, 10, 1), 0, 0)) return;
            int l = lic.get((int) Math.floorMod(x.getLong(mv), (long) lic.size()));
            acts.computeIfAbsent((long) l * 100 + Journal.month(day(t)), k -> new long[1])[0]++;
        });
        for (Map.Entry<Long, long[]> e : acts.entrySet()) {
            int cp = (int) (e.getKey() / 100), m = (int) (e.getKey() % 100);
            LocalDate d = Journal.ym(m).atEndOfMonth();
            long rec = Journal.at(d.plusDays(5), 12, 0);
            if (rec >= ctxNow()) continue;
            Flows.ApInv inv = new Flows.ApInv();
            inv.entity = S;
            inv.cp = cp;
            inv.contract = refs.contract(S, cp, "license");
            inv.kind = "services";
            inv.date = d;
            inv.receivedAt = rec;
            inv.number = "РО-" + cp + "-" + Journal.ym(m);
            inv.dueDays = 30;
            Flows.ApLine l = new Flows.ApLine();
            l.description = "Роялти за просмотры";
            l.qtyMilli = e.getValue()[0] * 1000;
            l.amount = e.getValue()[0] * ROYALTY;
            l.account = "20.01";
            l.item = E07;
            l.ou = staff.dept(S, "cont");
            inv.lines.add(l);
            flows.ap.add(inv);
        }
    }

    /** Своё кино: билеты группы (рейсы авиа) и услуги производства по блокам — во вложения в НМА. */
    private void production() throws IOException {
        Assets as = ctx.get(Assets.KEY);
        Map<Long, long[]> blocks = new TreeMap<>(); // блок → оригинал, начало, конец, дни
        Tsv.Reader b = HldInputs.open(ctx.config(), "mov_shoot_blocks");
        int bid = b.col("id"), bo = b.col("original_id"), bs = b.col("starts_on"), be = b.col("ends_on"), bd = b.col("shoot_days");
        b.each(r -> blocks.put(r.getLong(bid), new long[]{r.getLong(bo), r.getDate(bs).toEpochDay(), r.getDate(be).toEpochDay(), r.getLong(bd)}));
        Map<Long, Long> days = new HashMap<>();
        for (long[] v : blocks.values()) days.merge(v[0], v[3], Long::sum);
        int vendors = refs.invented("equipment").size();
        int studio = staff.dept(P, "studio");
        long start = LocalDate.of(2025, 10, 1).toEpochDay();
        for (Map.Entry<Long, long[]> e : blocks.entrySet()) {
            long[] v = e.getValue();
            Assets.Film f = as.films.get((int) v[0]);
            if (f == null || v[1] < start) continue;
            LocalDate d = LocalDate.ofEpochDay(v[2]);
            long rec = Journal.at(d.plusDays(7), 11, 0);
            if (rec >= ctxNow()) continue;
            long amount = Math.round(f.budget * 0.55 * v[3] / (double) Math.max(1, days.get(v[0])) / 100.0) * 100;
            int cp = refs.invented("equipment").get((int) (e.getKey() % vendors));
            Flows.ApInv inv = inv(cp, d, rec, "ПР-" + e.getKey(), "Услуги производства: блок съёмок " + e.getKey(), amount, f.asset, studio);
            flows.ap.add(inv);
        }
        // монтаж и графика — помесячно от конца съёмок до премьеры
        for (Assets.Film f : as.films.values()) {
            if (f.shootTo == null) continue;
            LocalDate end = f.premiere != null ? f.premiere : f.shootTo.plusMonths(5);
            int months = (int) Math.max(1, YearMonth.from(f.shootTo).until(YearMonth.from(end), java.time.temporal.ChronoUnit.MONTHS));
            long part = Math.round(f.budget * 0.2 / months / 100.0) * 100;
            for (int k = 1; k <= months; k++) {
                LocalDate d = YearMonth.from(f.shootTo).plusMonths(k).atEndOfMonth();
                if (d.isBefore(LocalDate.of(2025, 10, 31))) continue;
                long rec = Journal.at(d.plusDays(5), 11, 0);
                if (rec >= ctxNow()) continue;
                int cp = refs.invented("equipment").get((f.original + k) % vendors);
                flows.ap.add(inv(cp, d, rec, "МН-" + f.original + "-" + k, "Монтаж и постпродакшн: " + f.title, part, f.asset, studio));
            }
        }
        // билеты группы: рейсы на съёмки — акт авиакомпании за месяц
        Map<Integer, long[]> trips = new TreeMap<>();
        Tsv.Reader t = HldInputs.open(ctx.config(), "mov_production_trips");
        int tb = t.col("block_id"), td = t.col("departs_at");
        t.each(r -> {
            long dep = r.getLong(td);
            if (dep >= ctxNow() || dep < Journal.at(LocalDate.of(2025, 10, 1), 0, 0)) return;
            long[] blk = blocks.get(r.getLong(tb));
            if (blk == null) return;
            int m = Journal.month(day(dep));
            long[] a = trips.computeIfAbsent(m * 1000 + (int) blk[0], k -> new long[2]);
            a[0]++;
            a[1] += 9_500_00 + (r.getLong(tb) % 7) * 1_100_00;
        });
        for (Map.Entry<Integer, long[]> e : trips.entrySet()) {
            int m = e.getKey() / 1000, orig = e.getKey() % 1000;
            Assets.Film f = as.films.get(orig);
            if (f == null) continue;
            LocalDate d = Journal.ym(m).atEndOfMonth();
            long rec = Journal.at(d.plusDays(3), 10, 0);
            if (rec >= ctxNow()) continue;
            Flows.ApInv inv = inv(refs.airlineCp, d, rec, "АВ-" + orig + "-" + Journal.ym(m), "Авиабилеты съёмочной группы", e.getValue()[1], f.asset, studio);
            inv.kind = "travel";
            inv.contract = refs.contract(P, refs.airlineCp, "travel");
            inv.lines.getFirst().qtyMilli = e.getValue()[0] * 1000;
            inv.lines.getFirst().item = E18;
            flows.ap.add(inv);
        }
    }

    private Flows.ApInv inv(int cp, LocalDate d, long rec, String number, String what, long amount, int asset, int ou) {
        Flows.ApInv inv = new Flows.ApInv();
        inv.entity = P;
        inv.cp = cp;
        inv.contract = refs.contractOr0(P, cp, "supply");
        if (inv.contract == 0) inv.contract = refs.contractOr0(P, cp, "travel");
        inv.kind = "services";
        inv.date = d;
        inv.receivedAt = rec;
        inv.number = number;
        inv.dueDays = 30;
        int rate = vat(d);
        Flows.ApLine l = new Flows.ApLine();
        l.description = what;
        l.amount = amount;
        l.vatRate = rate;
        l.vat = amount * rate / 100;
        l.account = "08.05";
        l.item = E11;
        l.ou = ou;
        l.asset = asset;
        inv.lines.add(l);
        return inv;
    }
}
