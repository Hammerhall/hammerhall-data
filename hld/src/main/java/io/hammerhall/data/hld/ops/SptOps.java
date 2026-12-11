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
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Лига «Девять миров» — агент клубов по продаже билетов и абонементов: деньги клубу транзитом (76.09), сервисный сбор и
 * агентское вознаграждение 3 % — выручка; возвраты — за счёт клуба; отчёт агента и перечисление клубу — раз в неделю.
 */
final class SptOps extends Base {
    static final String DS = "spt-data-v1";
    private static final int N = Group.NINE;
    /** Агентское вознаграждение, сотые доли процента. */
    static final long AGENT_BP = 300;

    SptOps(GenContext ctx) {
        super(ctx);
    }

    private final Map<Long, long[]> clubWeek = new TreeMap<>(); // клуб × неделя → [к перечислению, вознаграждение]
    private final long[] cashDay = new long[Journal.DAYS];

    @Override
    void run() throws IOException {
        Map<Long, Long> matchClub = new HashMap<>();
        Tsv.Reader m = HldInputs.open(ctx.config(), "spt_matches");
        int mid = m.col("id"), mh = m.col("home_club_id");
        m.each(r -> matchClub.put(r.getLong(mid), r.getLong(mh)));
        Map<Long, Long> seasonClub = new HashMap<>();
        Tsv.Reader st = HldInputs.open(ctx.config(), "spt_season_tickets");
        int so = st.col("order_id"), sc = st.col("club_id");
        st.each(r -> seasonClub.putIfAbsent(r.getLong(so), r.getLong(sc)));
        orders(matchClub, seasonClub);
        reports();
        cash();
    }

    private void orders(Map<Long, Long> matchClub, Map<Long, Long> seasonClub) throws IOException {
        Tsv.Reader r = HldInputs.open(ctx.config(), "spt_ticket_orders");
        int id = r.col("id"), kind = r.col("kind"), match = r.col("match_id"), ord = r.col("ordered_at"), amt = r.col("amount"),
                fee = r.col("service_fee"), meth = r.col("method"), st = r.col("status"), rfa = r.col("refunded_at"), rfm = r.col("refund_amount");
        long start = Journal.at(LocalDate.of(2025, 10, 1), 0, 0);
        int acq = refs.groupCp[Group.DRAUPNIR], ou = staff.dept(N, "tick");
        r.each(x -> {
            String status = x.get(st);
            if (status.equals("declined")) return;
            long oid = x.getLong(id);
            Long club = x.get(kind).equals("season") ? seasonClub.get(oid) : x.isNull(match) ? null : matchClub.get(x.getLong(match));
            if (club == null) return;
            int ccp = refs.clubCp.get(club), cct = refs.contract(N, ccp, "agency_clubs");
            String method = x.get(meth);
            String money = method.equals("cash") ? "50.01" : "57.03";
            long t = x.getLong(ord);
            long a = x.getMinor(amt), f = x.getMinor(fee);
            if (t >= start && t < ctxNow()) {
                LocalDate d = day(t);
                int rate = vat(d);
                long comm = pct(a, AGENT_BP), v = vatIn(f + comm, rate);
                Doc doc = j.doc(N, "ticket_order", d, at(t)).cp(ccp).ct(cct).amount(a + f).vat(v).src(DS, "ticket_orders", String.valueOf(oid));
                var l = doc.dr(money, a + f);
                if (money.equals("57.03")) l.cp(acq).ic(Group.DRAUPNIR);
                else l.item(C02);
                doc.cr("76.09", a).cp(ccp).ct(cct).item(C02).src(DS, "ticket_orders", oid);
                doc.cr("90.01.2", f).item(I07).ou(ou);
                doc.next();
                doc.dr("76.09", comm).cp(ccp).ct(cct).item(C02);
                doc.cr("90.01.2", comm).item(I07).ou(ou);
                doc.next();
                doc.dr("90.03", v).item(I07);
                doc.cr("68.02", v).item(I07);
                j.mass(doc, "ticket_orders", oid);
                long[] w = clubWeek.computeIfAbsent(club * 10_000 + week(d), k -> new long[2]);
                w[0] += a - comm;
                w[1] += comm;
                if (money.equals("57.03")) flows.acquiring(N, d, method.equals("sbp") ? Flows.SBP : Flows.CARD, a + f);
                else cashDay[Journal.dayIndex(d)] += a + f;
                flows.control("spt.revenue", d, f + comm - v);
            }
            if (status.equals("refunded") && !x.isNull(rfa)) {
                long rt = x.getLong(rfa);
                if (rt < start || rt >= ctxNow()) return;
                long ra = x.getMinor(rfm);
                if (ra == 0) return;
                LocalDate d = day(rt);
                Doc doc = j.doc(N, "refund", d, at(rt)).cp(ccp).ct(cct).amount(ra).src(DS, "ticket_orders", oid);
                doc.dr("76.09", ra).cp(ccp).ct(cct).item(C02).src(DS, "ticket_orders", oid);
                var l = doc.cr(money, ra);
                if (money.equals("57.03")) l.cp(acq).ic(Group.DRAUPNIR);
                else l.item(C02);
                j.mass(doc, "ticket_refunds", oid);
                clubWeek.computeIfAbsent(club * 10_000 + week(d), k -> new long[2])[0] -= ra;
                if (money.equals("57.03")) flows.acquiring(N, d, method.equals("sbp") ? Flows.SBP : Flows.CARD, -ra);
                else cashDay[Journal.dayIndex(d)] -= ra;
            }
        });
        j.flushSummaries();
    }

    private static int week(LocalDate d) {
        return (int) ((d.toEpochDay() - 4) / 7);
    }

    /** Отчёт агента и перечисление клубу — в среду следующей недели. */
    private void reports() throws IOException {
        Map<Long, Long> carry = new HashMap<>();
        for (Map.Entry<Long, long[]> e : clubWeek.entrySet()) {
            long club = e.getKey() / 10_000;
            int w = (int) (e.getKey() % 10_000);
            LocalDate from = LocalDate.ofEpochDay(4 + 7L * w), pay = from.plusDays(9);
            long t = Journal.at(pay, 13, 0);
            if (t >= ctxNow()) continue;
            int ccp = refs.clubCp.get(club), cct = refs.contract(N, ccp, "agency_clubs");
            long due = e.getValue()[0] + carry.getOrDefault(club, 0L);
            // документ клубу: отчёт агента с вознаграждением
            Flows.ArInv a = flows.ar(N, ccp, cct, "agent_report", pay.minusDays(2));
            a.number = "ОА-" + club + "-" + from;
            long comm = e.getValue()[1];
            int rate = vat(from);
            a.amount = comm;
            a.vat = vatIn(comm, rate);
            a.due = pay;
            a.status = "settled";
            a.lines.add(new Object[]{"Агентское вознаграждение за неделю с " + from, null, 1000L, comm - a.vat, comm - a.vat, rate, a.vat});
            if (due <= 0) {
                carry.put(club, due);
                continue;
            }
            carry.put(club, 0L);
            Doc doc = j.doc(N, "agent_report", pay, t).user(staff.who(Group.FENSALIR, "treasury", pay, club).id).cp(ccp).ct(cct).amount(due)
                    .src(DS, "clubs", String.valueOf(club)).comment("Перечисление клубу по отчёту агента за неделю с " + from);
            doc.dr("76.09", due).cp(ccp).ct(cct).item(C12);
            doc.cr("51", due).item(C12);
            long temp = j.post(doc);
            a.docTemp = temp;
            flows.stmt(N, pay, t, false, due, ccp, "Перечисление по отчёту агента " + a.number, temp).payer = refs.cpName.get(ccp);
        }
    }

    private void cash() throws IOException {
        for (int i = 0; i < Journal.DAYS; i++) {
            if (cashDay[i] == 0) continue;
            LocalDate d = Journal.DAY0.plusDays(i + 1L);
            long t = Journal.at(d, 12, 0);
            if (t >= ctxNow()) continue;
            Doc doc = j.doc(N, "payment_in", d, t).routine().amount(Math.abs(cashDay[i])).comment("Сдача наличных касс стадионов");
            doc.dr("51", cashDay[i]).item(C01);
            doc.cr("50.01", cashDay[i]).item(C02);
            long temp = j.post(doc);
            flows.stmt(N, d, t, cashDay[i] > 0, Math.abs(cashDay[i]), 0, "Взнос наличных касс за " + d.minusDays(1), temp).payer =
                    "Инкассация: кассы стадионов";
        }
    }
}
