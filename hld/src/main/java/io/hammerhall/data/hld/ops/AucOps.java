package io.hammerhall.data.hld.ops;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;

import java.io.IOException;
import java.time.LocalDate;

/**
 * «Дом Одина»: счета покупателям (молоток — комитенту транзитом, премия и сборы — выручка), оплаты, отчёты
 * комитентам (комиссия, страховка, каталог, снятие), выплаты, задатки.
 */
final class AucOps extends Base {
    static final String DS = "auc-data-v1";
    private static final int O = Group.ODIN;

    AucOps(GenContext ctx) {
        super(ctx);
    }

    @Override
    void run() throws IOException {
        invoices();
        payments();
        settlements();
    }

    private void invoices() throws IOException {
        Tsv.Reader r = HldInputs.open(ctx.config(), "auc_invoices");
        int id = r.col("id"), num = r.col("number"), iss = r.col("issued_at"), ham = r.col("hammer_total"), prem = r.col("premium_total"),
                plat = r.col("platform_fee_total"), vat = r.col("vat_total"), tot = r.col("total"), st = r.col("status"), canc = r.col("cancelled_at");
        int cp = refs.retailCp;
        int ou = staff.dept(O, "root");
        r.each(x -> {
            long t = x.getLong(iss);
            if (t >= ctxNow()) return;
            long inv = x.getLong(id), hammer = x.getMinor(ham), fee = x.getMinor(prem) + x.getMinor(plat), v = x.getMinor(vat),
                    total = x.getMinor(tot);
            long other = total - hammer - fee - v;
            post(inv, t, hammer, fee + other, v, total, cp, ou, x.get(num), 1);
            if (x.get(st).equals("cancelled") && !x.isNull(canc) && x.getLong(canc) < ctxNow()) {
                post(inv, x.getLong(canc), hammer, fee + other, v, total, cp, ou, x.get(num), -1);
            }
        });
        j.flushSummaries();
    }

    private void post(long inv, long t, long hammer, long fee, long v, long total, int cp, int ou, String number, int sign) throws IOException {
        LocalDate d = day(t);
        Doc doc = j.doc(O, "auction_invoice", d, at(t)).cp(cp).amount(sign * total).vat(sign * v)
                .src(DS, "invoices", String.valueOf(inv)).comment(sign < 0 ? "Аннулирование счёта " + number : null);
        doc.dr("62.01", sign * total).cp(cp).src(DS, "invoices", inv);
        doc.cr("76.09", sign * hammer).cp(cp).item(C02).src(DS, "invoices", inv);
        doc.cr("90.01.2", sign * (fee + v)).item(I06).ou(ou);
        doc.next();
        doc.dr("90.03", sign * v).item(I06);
        doc.cr("68.02", sign * v).item(I06);
        j.mass(doc, sign > 0 ? "invoices" : "invoices_cancelled", inv);
        flows.control("auc.revenue", d, sign * fee);
    }

    private void payments() throws IOException {
        Tsv.Reader r = HldInputs.open(ctx.config(), "auc_payments");
        int id = r.col("id"), kind = r.col("kind"), method = r.col("method"), amt = r.col("amount"), at = r.col("at"), st = r.col("status"),
                inv = r.col("invoice_id"), set = r.col("settlement_id");
        int cp = refs.retailCp, acq = refs.groupCp[Group.DRAUPNIR];
        r.each(x -> {
            if (!x.get(st).equals("succeeded")) return;
            long t = x.getLong(at);
            if (t >= ctxNow()) return;
            long pid = x.getLong(id), a = x.getMinor(amt);
            String k = x.get(kind), m = x.get(method);
            LocalDate d = day(t);
            String money = switch (m) {
                case "card", "sbp" -> "57.03";
                case "cash" -> "50.01";
                case "deposit" -> "76.09";
                default -> "51";
            };
            String refTable = !x.isNull(inv) ? "invoices" : !x.isNull(set) ? "settlements" : "payments";
            long refId = !x.isNull(inv) ? x.getLong(inv) : !x.isNull(set) ? x.getLong(set) : pid;
            Doc doc;
            boolean in;
            switch (k) {
                case "invoice" -> {
                    doc = j.doc(O, "payment_in", d, at(t)).cp(cp).amount(a).src(DS, "payments", String.valueOf(pid));
                    line(doc.dr(money, a), money, acq);
                    doc.cr("62.01", a).cp(cp).src(DS, refTable, refId);
                    in = true;
                }
                case "deposit" -> {
                    doc = j.doc(O, "payment_in", d, at(t)).cp(cp).amount(a).src(DS, "payments", String.valueOf(pid)).comment("Задаток");
                    line(doc.dr(money, a), money, acq);
                    doc.cr("76.09", a).cp(cp).item(C02).src(DS, refTable, refId);
                    in = true;
                }
                case "deposit_applied" -> {
                    doc = j.doc(O, "payment_in", d, at(t)).cp(cp).amount(a).src(DS, "payments", String.valueOf(pid)).comment("Зачёт задатка");
                    doc.dr("76.09", a).cp(cp).item(C02).src(DS, refTable, refId);
                    doc.cr("62.01", a).cp(cp).src(DS, refTable, refId);
                    in = true;
                    money = "-";
                }
                case "payout" -> {
                    doc = j.doc(O, "payment_out", d, at(t)).cp(cp).amount(a).src(DS, "payments", String.valueOf(pid))
                            .comment("Выплата комитенту");
                    doc.dr("76.09", a).cp(cp).item(C12).src(DS, refTable, refId);
                    line(doc.cr(money, a), money, acq);
                    in = false;
                }
                default -> { // deposit_refund, refund
                    doc = j.doc(O, "refund", d, at(t)).cp(cp).amount(a).src(DS, "payments", String.valueOf(pid));
                    doc.dr(k.equals("refund") ? "62.01" : "76.09", a).cp(cp).src(DS, refTable, refId);
                    line(doc.cr(money, a), money, acq);
                    in = false;
                }
            }
            long temp = j.mass(doc, "payments", pid);
            if (money.equals("57.03")) flows.acquiring(O, d, m.equals("sbp") ? Flows.SBP : Flows.CARD, in ? a : -a);
            if (money.equals("51") && temp != 0) {
                flows.stmt(O, d, t, in, a, cp, (in ? "Оплата по счёту " : "Выплата по отчёту комитенту ") + refId, temp)
                        .payer = in ? "Покупатель аукциона" : "Комитент аукциона";
            }
            if (money.equals("51") && temp == 0) bankDay(d, in ? a : -a);
        });
        j.flushSummaries();
    }

    private void line(io.hammerhall.data.hld.book.Line l, String money, int acq) {
        if (money.equals("57.03")) l.cp(acq).ic(Group.DRAUPNIR);
        else if (money.equals("76.09")) l.cp(refs.retailCp).item(C02);
        else l.item(C01);
    }

    /** Банковские платежи сводных документов — одной строкой выписки за день. */
    private final long[] bankIn = new long[io.hammerhall.data.hld.book.Journal.DAYS], bankOut = new long[io.hammerhall.data.hld.book.Journal.DAYS];

    private void bankDay(LocalDate d, long signed) {
        int i = io.hammerhall.data.hld.book.Journal.dayIndex(d);
        if (signed >= 0) bankIn[i] += signed;
        else bankOut[i] -= signed;
    }

    private void settlements() throws IOException {
        Tsv.Reader r = HldInputs.open(ctx.config(), "auc_settlements");
        int id = r.col("id"), cr = r.col("created_at"), com = r.col("commission_total"), fees = r.col("fees_total"), vat = r.col("vat_total");
        int cp = refs.retailCp, ou = staff.dept(O, "root");
        r.each(x -> {
            long t = x.getLong(cr);
            if (t >= ctxNow()) return;
            long sid = x.getLong(id), c = x.getMinor(com), f = x.getMinor(fees), v = x.getMinor(vat);
            LocalDate d = day(t);
            Doc doc = j.doc(O, "consignor_report", d, at(t)).cp(cp).amount(c + f + v).vat(v).src(DS, "settlements", String.valueOf(sid));
            doc.dr("76.09", c + f + v).cp(cp).item(C02).src(DS, "settlements", sid);
            doc.cr("90.01.2", c + f + v).item(I06).ou(ou);
            doc.next();
            doc.dr("90.03", v).item(I06);
            doc.cr("68.02", v).item(I06);
            j.mass(doc, "settlements", sid);
            flows.control("auc.revenue", d, c + f);
        });
        j.flushSummaries();
        // сводная строка выписки за день по банковским платежам, вошедшим в сводные документы
        for (int i = 0; i < bankIn.length; i++) {
            LocalDate d = io.hammerhall.data.hld.book.Journal.DAY0.plusDays(i);
            long t = io.hammerhall.data.hld.book.Journal.at(d, 23, 0);
            if (bankIn[i] > 0) flows.stmt(O, d, t, true, bankIn[i], 0, "Поступления покупателей аукциона за день (реестр)", 0).payer = "Реестр поступлений";
            if (bankOut[i] > 0) flows.stmt(O, d, t, false, bankOut[i], 0, "Выплаты комитентам за день (реестр)", 0).payer = "Реестр выплат";
        }
    }
}
