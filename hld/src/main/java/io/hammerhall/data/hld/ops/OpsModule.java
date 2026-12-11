package io.hammerhall.data.hld.ops;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.Refs;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Items;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Проводки из операций соседей: «Кременъ», аукцион, кино и своё кино, игра, лига, банк, биржа; эквайринг «Драупнира»
 * по суткам с обеих сторон; доставки курьеров.
 */
public final class OpsModule implements Module {
    /** Курьер × день → доставок (для табеля и сдельной оплаты). */
    public static final Key<Map<Long, long[]>> COURIER_DAYS = Key.of("hld.courier_days");
    /** Месяц → [отправлений перевозчика 1, тариф] — основа актов «Кременъ Доставки». */
    public static final Key<long[][]> DELIVERY_MONTH = Key.of("hld.delivery_month");

    @Override
    public String name() {
        return "ops";
    }

    @Override
    public List<String> requires() {
        return List.of("group", "chart", "people", "assets");
    }

    @Override
    public List<String> tables() {
        return List.of("courier_deliveries");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Journal j = ctx.get(Journal.KEY);
        StoOps sto = new StoOps(ctx);
        sto.run();
        Map<Long, long[]> courierDays = new TreeMap<>();
        long[][] deliveryMonth = new long[Journal.MONTHS][2];
        TableSink cd = ctx.streamSink("courier_deliveries");
        sto.shipments(cd, courierDays, deliveryMonth);
        cd.close();
        ctx.put(COURIER_DAYS, courierDays);
        ctx.put(DELIVERY_MONTH, deliveryMonth);
        ctx.log("книга после «Кременъ»: документов " + j.documents() + ", строк " + j.lines());
        new AucOps(ctx).run();
        new MovOps(ctx).run();
        new GamOps(ctx).run();
        new SptOps(ctx).run();
        new BnkOps(ctx).run();
        new CrpOps(ctx).run();
        acquiring(ctx);
        ctx.log("книга после соседей: документов " + j.documents() + ", строк " + j.lines());
    }

    /**
     * Реестр эквайринга за сутки: у юрлица — на расчётный счёт нетто, комиссия — в расходы на продажу (с 2026 — с НДС,
     * у СБП — без); у «Драупнира» — комиссионный доход с юрлица (партнёр ВГО).
     */
    static void acquiring(GenContext ctx) throws IOException {
        Journal j = ctx.get(Journal.KEY);
        Flows f = ctx.get(Flows.KEY);
        Refs refs = ctx.get(Refs.KEY);
        int e15 = Items.id("E15"), i10 = Items.id("I10"), c01 = Items.id("C01");
        String[] names = {"карты", "СБП", "рассрочка"};
        for (Group.Entity e : Group.ENTITIES) {
            if (e.id() == Group.DRAUPNIR) continue;
            String[] src = paymentsOf(e.id());
            int cp = refs.groupCp[Group.DRAUPNIR], ct = refs.contractOr0(e.id(), cp, "acquiring");
            int dct = refs.contractOr0(Group.DRAUPNIR, refs.groupCp[e.id()], "acquiring");
            for (int d = 0; d < Journal.DAYS; d++) {
                LocalDate day = Journal.DAY0.plusDays(d), settle = day.plusDays(1);
                long t = Journal.at(settle, 9, 30);
                if (t >= Base.ctxNow()) continue;
                for (int m = 0; m < 3; m++) {
                    long net = f.acqNet[e.id()][d][m], gross = f.acqGross[e.id()][d][m];
                    if (net == 0 && gross == 0) continue;
                    long fee = Base.pct(gross, Flows.FEE_BP[m]);
                    boolean vat = m != Flows.SBP && !day.isBefore(LocalDate.of(2026, 1, 1));
                    long feeVat = vat ? fee * 22 / 122 : 0;
                    int rows = f.acqRows[e.id()][d][m];
                    Doc doc = j.doc(e.id(), "acquiring", settle, t).routine().cp(cp).ct(ct).amount(net)
                            .summaryOf(src[0], src[1], rows).comment("Реестр эквайринга: " + names[m] + " за " + day);
                    doc.dr("51", net - fee).item(c01);
                    doc.dr("44.01", fee - feeVat).item(e15).cp(cp).ic(Group.DRAUPNIR);
                    doc.dr("19.04", feeVat).cp(cp).ic(Group.DRAUPNIR);
                    doc.cr("57.03", net).cp(cp).ic(Group.DRAUPNIR);
                    if (feeVat != 0) doc.vat(feeVat);
                    long temp = j.post(doc);
                    f.stmt(e.id(), settle, t, net - fee >= 0, Math.abs(net - fee), cp, "Возмещение по операциям эквайринга (" + names[m] + ") за " + day,
                            temp).payer = refs.cpName.get(cp);
                    // у банка — комиссионный доход
                    Doc bd = j.doc(Group.DRAUPNIR, "acquiring", settle, t).routine().cp(refs.groupCp[e.id()]).ct(dct).amount(fee)
                            .summaryOf(src[0], src[1], rows).comment("Комиссия эквайринга: " + e.name());
                    bd.dr("55.31", fee).item(c01);
                    bd.cr("90.01.4", fee - feeVat).item(i10).cp(refs.groupCp[e.id()]).ic(e.id());
                    bd.cr("68.02", feeVat).item(i10);
                    if (feeVat != 0) bd.vat(feeVat);
                    j.post(bd);
                    f.control("acq.fee." + e.id(), settle, fee - feeVat);
                }
            }
        }
    }

    /** Откуда операции реестра эквайринга юрлица: набор и таблица оплат его бренда. */
    static String[] paymentsOf(int entity) {
        return switch (entity) {
            case Group.KREMEN -> new String[]{StoOps.DS, "payments"};
            case Group.ODIN -> new String[]{AucOps.DS, "payments"};
            case Group.SVART -> new String[]{MovOps.DS, "payments"};
            case Group.VIGRID -> new String[]{GamOps.DS, "purchases"};
            case Group.NINE -> new String[]{SptOps.DS, "ticket_orders"};
            default -> null; // эквайринга нет — реестров нет (проверяется при проведении)
        };
    }
}
