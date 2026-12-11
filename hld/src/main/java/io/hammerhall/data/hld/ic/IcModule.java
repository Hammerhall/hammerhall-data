package io.hammerhall.data.hld.ic;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.money.Tax;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.assets.Assets;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.Refs;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Items;
import io.hammerhall.data.hld.ops.OpsModule;
import io.hammerhall.data.hld.people.Staff;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Внутригрупповые операции — каждая сторона учитывает сама: продавец — акт и выручку, покупатель — счёт поставщика
 * (входящий номер — номер продавца) через закупки. Облако «Хвергельмира» (запросы, экземпляро-часы, трафик; скидки за
 * инциденты — корректировочными), центр обслуживания «Фенсалира» (затраты + 5 %), доставка «Кременъ Доставки», коды
 * подписки «Кременъ» → «Свартальвхейм» (признание по активации, невостребованные — по сроку), права на трансляции
 * лиги, лицензия «Продакшн» на своё кино, РКО «Драупнира», плата за управление «Бильскирнира» (1 % выручки).
 */
public final class IcModule implements Module {
    @Override
    public String name() {
        return "ic";
    }

    @Override
    public List<String> requires() {
        return List.of("ops");
    }

    @Override
    public List<String> tables() {
        return List.of();
    }

    private GenContext ctx;
    private Journal j;
    private Flows flows;
    private Refs refs;
    private Staff staff;
    private RandomStreams.Stream mis;
    private static final long NOW = 1_819_756_800L;

    @Override
    public void generate(GenContext ctx) throws IOException {
        this.ctx = ctx;
        j = ctx.get(Journal.KEY);
        flows = ctx.get(Flows.KEY);
        refs = ctx.get(Refs.KEY);
        staff = ctx.get(Staff.KEY);
        mis = ctx.stream("planted.ic_mismatch");
        cloud();
        delivery();
        codes();
        broadcasts();
        license();
        accountService();
        ssc();
        management();
        ctx.log("ВГО: документов покупателям " + flows.ar.size() + ", счетов к закупкам " + flows.ap.size());
    }

    /** Акт ВГО: сторона продавца — проводки и документ покупателю; сторона покупателя — счёт к закупкам. */
    private Flows.ArInv act(int seller, int buyer, LocalDate d, long net, String what, int income, String buyerAccount, int expense,
                            String kind, Integer corrects) throws IOException {
        if (net == 0) return null;
        int rate = Tax.vatRate(d);
        long vat = net * rate / 100, gross = net + vat;
        int cp = refs.groupCp[buyer], ct = refs.contractOr0(seller, cp, kind);
        if (ct == 0) ct = refs.contractOr0(seller, cp, "ic_services");
        long t = Journal.at(d, 18, 0);
        Doc doc = j.doc(seller, "ic_sale", d, t).user(staff.who(Group.FENSALIR, "accountant", d, seller * 100 + buyer).id).cp(cp).ct(ct)
                .amount(gross).vat(vat).posted(lag(d, seller * 1000L + buyer)).comment(what);
        doc.dr("62.01", gross).cp(cp).ct(ct).ic(buyer);
        doc.cr("90.01.2", gross).item(income).ou(staff.dept(seller, "root")).ic(buyer);
        doc.next();
        doc.dr("90.03", vat).item(income).ic(buyer);
        doc.cr("68.02", vat).item(income);
        long temp = j.post(doc);
        Flows.ArInv a = flows.ar(seller, cp, ct, corrects == null ? "ic_act" : "correction", d);
        a.number = Group.get(seller).prefix() + "-АКТ-" + String.format("%06d", a.id);
        a.amount = gross;
        a.vat = vat;
        a.due = d.plusDays(15);
        a.docTemp = temp;
        a.corrects = corrects;
        a.lines.add(new Object[]{what, null, 1000L, net, net, rate, vat});
        // сторона покупателя
        Flows.ApInv inv = new Flows.ApInv();
        inv.entity = buyer;
        inv.cp = refs.groupCp[seller];
        inv.contract = refs.contractOr0(buyer, inv.cp, kind);
        if (inv.contract == 0) inv.contract = refs.contractOr0(buyer, inv.cp, "ic_services");
        inv.kind = "intragroup";
        inv.icSeller = seller;
        inv.date = d;
        inv.receivedAt = Journal.at(d.plusDays(1), 10, 0); // ЭДО внутри группы — на следующий день
        inv.number = a.number;
        inv.dueDays = 15;
        inv.arInvoice = a.id;
        Flows.ApLine l = new Flows.ApLine();
        l.description = what;
        l.amount = net;
        l.vatRate = rate;
        l.vat = vat;
        l.account = buyerAccount;
        l.item = expense;
        l.ou = staff.dept(buyer, "root");
        inv.lines.add(l);
        mismatch(inv, seller, buyer, d);
        if (inv.lines.isEmpty()) return a;
        flows.ap.add(inv);
        return a;
    }

    /**
     * Заложенное: у покупателя — НДС 20 против 22 в январе 2026, другая сумма, другой месяц, нет совсем. Расхождение
     * находят на квартальной сверке: акт подписывают через 20 дней после квартала — тогда покупатель исправляет
     * (доначисляет и доплачивает) или проводит забытый документ; другой месяц сходится сам.
     */
    private void mismatch(Flows.ApInv inv, int seller, int buyer, LocalDate d) {
        long key = seller * 1_000_000L + buyer * 10_000L + Journal.month(d) * 10L + inv.lines.size();
        double u = mis.unit(key);
        Flows.ApLine l = inv.lines.getFirst();
        LocalDate fix = YearMonth.from(d).withMonth((d.getMonthValue() - 1) / 3 * 3 + 3).atEndOfMonth().plusDays(20);
        while (!ctx.calendar().isWorking(fix)) fix = fix.plusDays(1);
        if (d.getYear() == 2026 && d.getMonthValue() == 1 && u < 0.5) {
            long vat = l.amount * 20 / 100;
            inv.fixVat = l.vat - vat;
            inv.fixDate = fix;
            l.vatRate = 20;
            l.vat = vat;
        } else if (u < 0.02) {
            long net = l.amount - l.amount / 50, vat = net * l.vatRate / 100;
            inv.fixNet = l.amount - net;
            inv.fixVat = l.vat - vat;
            inv.fixDate = fix;
            l.amount = net;
            l.vat = vat;
        } else if (u < 0.04) {
            inv.date = d.plusMonths(1).withDayOfMonth(3);
            inv.receivedAt = Journal.at(inv.date, 10, 0);
        } else if (u < 0.05) {
            inv.date = fix;
            inv.receivedAt = Journal.at(fix, 10, 0);
        } else {
            return;
        }
        inv.planted = true;
        ctx.planted().add("ic_mismatch", key);
    }

    /** Проведение: 70 % — в день акта, 25 % — в первые рабочие дни следующего месяца, остальное — позже. */
    private long lag(LocalDate d, long salt) {
        double u = ctx.stream("ic.lag").at(salt, d.toEpochDay()).nextDouble();
        if (u < 0.7) return Journal.at(d, 19, 30);
        LocalDate x = d.plusDays(1);
        int work = u < 0.95 ? 1 + (int) ((u - 0.7) / 0.05) : 6 + (int) ((u - 0.95) * 100);
        while (work > 0) {
            if (ctx.calendar().isWorking(x)) work--;
            if (work > 0) x = x.plusDays(1);
        }
        long t = Journal.at(x, 11, 0);
        int ent = salt >= 1000 && salt / 1000 <= 12 ? (int) (salt / 1000) : Group.SVART;
        return Math.min(ctx.get(io.hammerhall.data.hld.close.Periods.KEY).cap(ent, d, t), NOW - 3600);
    }

    private static LocalDate end(int m) {
        return Journal.ym(m).atEndOfMonth();
    }

    private static boolean booked(LocalDate d) {
        return Journal.at(d.plusDays(2), 12, 0) < NOW;
    }

    // ---------------------------------------------------------------- облако «Хвергельмира»

    private void cloud() throws IOException {
        Map<Integer, Integer> serviceTenant = new HashMap<>();
        Tsv.Reader s = HldInputs.open(ctx.config(), "net_services");
        int sid = s.col("id"), st = s.col("tenant_id");
        s.each(r -> serviceTenant.put(r.getInt(sid), r.getInt(st)));
        long[][] req = new long[5][Journal.MONTHS], inst = new long[5][Journal.MONTHS];
        Tsv.Reader m = HldInputs.open(ctx.config(), "net_service_metrics");
        int ms = m.col("service_id"), mat = m.col("at"), mr = m.col("requests"), mi = m.col("instances_avg");
        m.each(r -> {
            long t = r.getLong(mat);
            if (t >= NOW || t < Journal.at(LocalDate.of(2025, 10, 1), 0, 0)) return;
            int tenant = serviceTenant.getOrDefault(r.getInt(ms), 1);
            int mo = Journal.month(Journal.date(t));
            req[tenant][mo] += r.getLong(mr);
            inst[tenant][mo] += Math.round(r.getDouble(mi));
        });
        long[] bytes = new long[Journal.MONTHS];
        Tsv.Reader p = HldInputs.open(ctx.config(), "net_playback_sessions");
        int pb = p.col("bytes"), pat = p.col("started_at");
        p.each(r -> {
            long t = r.getLong(pat);
            if (t >= NOW || t < Journal.at(LocalDate.of(2025, 10, 1), 0, 0) || r.isNull(pb)) return;
            bytes[Journal.month(Journal.date(t))] += r.getLong(pb);
        });
        int[][] sev = new int[5][Journal.MONTHS];
        Tsv.Reader in = HldInputs.open(ctx.config(), "net_incidents");
        int is = in.col("severity"), it = in.col("tenant_id"), iat = in.col("started_at");
        in.each(r -> {
            long t = r.getLong(iat);
            if (t >= NOW || t < Journal.at(LocalDate.of(2025, 10, 1), 0, 0) || r.isNull(it)) return;
            int sv = r.getInt(is);
            if (sv > 2) return;
            int mo = Journal.month(Journal.date(t)), tn = r.getInt(it);
            sev[tn][mo] = sev[tn][mo] == 0 ? sv : Math.min(sev[tn][mo], sv);
        });
        int[] buyer = {0, 0, Group.SVART, Group.KREMEN, Group.DRAUPNIR};
        String[] acc = {null, null, "20.01", "44.01", "26"};
        int i12 = Items.id("I12"), e24 = Items.id("E24");
        for (int mo = 1; mo < Journal.MONTHS; mo++) {
            LocalDate d = end(mo);
            if (!booked(d)) continue;
            for (int tn = 2; tn <= 4; tn++) {
                // экземпляро-часы — 18 ₽, миллион запросов — 120 ₽, терабайт видео — 2 500 ₽
                long fee = inst[tn][mo] * 18_00 + req[tn][mo] / 10_000 * 1_20;
                if (tn == 2) fee += bytes[mo] / 1_000_000_000L * 2_50;
                fee = Math.max(fee, 1_500_000_00L);
                Flows.ArInv a = act(Group.HVERGELMIR, buyer[tn], d, fee, "Облако и доставка контента за " + Journal.ym(mo), i12, acc[tn], e24,
                        "ic_services", null);
                if (a != null && sev[tn][mo] > 0) {
                    long credit = fee * (sev[tn][mo] == 1 ? 25 : 10) / 100;
                    LocalDate cd = d.plusDays(10);
                    if (booked(cd)) {
                        act(Group.HVERGELMIR, buyer[tn], cd, -credit, "Скидка за инцидент SEV" + sev[tn][mo] + " (" + Journal.ym(mo) + ")",
                                i12, acc[tn], e24, "ic_services", a.id);
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- доставка

    private void delivery() throws IOException {
        long[][] dm = ctx.get(OpsModule.DELIVERY_MONTH);
        int i03 = Items.id("I03"), e14 = Items.id("E14");
        for (int mo = 1; mo < Journal.MONTHS; mo++) {
            LocalDate d = end(mo);
            if (!booked(d) || dm[mo][0] == 0) continue;
            act(Group.DELIVERY, Group.KREMEN, d, dm[mo][1], "Доставка отправлений курьерами за " + Journal.ym(mo) + " (" + dm[mo][0] + " шт.)",
                    i03, "44.01", e14, "ic_services", null);
        }
    }

    // ---------------------------------------------------------------- коды подписки

    private void codes() throws IOException {
        // цена стандартного тарифа на дату
        TreeMap<LocalDate, Long> price = new TreeMap<>();
        Tsv.Reader pp = HldInputs.open(ctx.config(), "mov_plan_prices");
        int ppl = pp.col("plan_id"), pvf = pp.col("valid_from"), ppr = pp.col("price_rub");
        Map<Integer, String> planCode = new HashMap<>();
        Tsv.Reader pl = HldInputs.open(ctx.config(), "mov_plans");
        int pid = pl.col("id"), pc = pl.col("code");
        pl.each(r -> planCode.put(r.getInt(pid), r.get(pc)));
        pp.each(r -> {
            if ("standard".equals(planCode.get(r.getInt(ppl)))) price.put(r.getDate(pvf), r.getMinor(ppr));
        });
        Map<String, long[]> code = new HashMap<>(); // код → [цена 70 %, месяцев, выдан, действует до, аннулирован]
        long[] report = new long[Journal.MONTHS];
        long[] cancel = new long[Journal.MONTHS];
        Tsv.Reader c = HldInputs.open(ctx.config(), "sto_activation_codes");
        int cc = c.col("code"), cm = c.col("months"), ci = c.col("issued_at"), cv = c.col("valid_to"), cx = c.col("cancelled_at");
        c.each(r -> {
            long iss = r.getLong(ci);
            if (iss >= NOW) return;
            LocalDate d = Journal.date(iss);
            if (d.isBefore(Journal.DAY0)) d = Journal.DAY0;
            var e = price.floorEntry(d);
            long p = (e == null ? 449_00L : e.getValue()) * r.getLong(cm) * 70 / 100;
            long validTo = r.isNull(cv) ? 0 : (r.get(cv).indexOf('-') > 0 ? Journal.at(LocalDate.parse(r.get(cv)), 23, 59) : r.getLong(cv));
            long canc = r.isNull(cx) ? 0 : r.getLong(cx);
            code.put(r.get(cc), new long[]{p, r.getLong(cm), iss, validTo, canc});
            report[Journal.month(d)] += p;
            if (canc > 0 && canc < NOW) cancel[Journal.month(Journal.date(canc))] += p;
        });
        int i15 = Items.id("I15"), e06 = Items.id("E06");
        for (int mo = 0; mo < Journal.MONTHS; mo++) {
            LocalDate d = end(mo);
            if (!booked(d)) continue;
            long gross = report[mo] - cancel[mo];
            if (gross == 0) continue;
            // у «Свартальвхейма» — доход будущих периодов до активации (98.01), у «Кременъ» — себестоимость кодов
            codeAct(d, gross, i15, e06);
        }
        // признание: по месяцам с активации; невостребованные — по истечении срока
        long[] rec = new long[Journal.MONTHS];
        Tsv.Reader a = HldInputs.open(ctx.config(), "mov_activations");
        int ac = a.col("code"), aat = a.col("activated_at");
        java.util.Set<String> activated = new java.util.HashSet<>();
        a.each(r -> {
            long[] v = code.get(r.get(ac));
            if (v == null || v[4] > 0) return;
            activated.add(r.get(ac));
            LocalDate d = Journal.date(r.getLong(aat));
            if (d.isBefore(Journal.DAY0)) d = Journal.DAY0;
            long part = v[0] / v[1];
            for (int k = 0; k < v[1]; k++) {
                LocalDate md = d.plusMonths(k);
                if (Journal.at(YearMonth.from(md).atEndOfMonth(), 23, 0) >= NOW) break;
                rec[Journal.month(md)] += k == v[1] - 1 ? v[0] - part * (v[1] - 1) : part;
            }
        });
        long[] breakage = new long[Journal.MONTHS];
        for (Map.Entry<String, long[]> e : code.entrySet()) {
            long[] v = e.getValue();
            if (activated.contains(e.getKey()) || v[4] > 0 || v[3] == 0 || v[3] >= NOW) continue;
            breakage[Journal.month(Journal.date(v[3]))] += v[0];
        }
        int ou = staff.dept(Group.SVART, "cont"), i04 = Items.id("I04");
        for (int mo = 0; mo < Journal.MONTHS; mo++) {
            for (int kind = 0; kind < 2; kind++) {
                long amt = kind == 0 ? rec[mo] : breakage[mo];
                if (amt == 0) continue;
                LocalDate d = end(mo);
                int rate = Tax.vatRate(d);
                long vat = amt * rate / (100 + rate);
                Doc doc = j.doc(Group.SVART, "revenue_recognition", d, Journal.at(d, 23, 40)).routine().posted(Journal.at(d.plusDays(1), 6, 30))
                        .cp(refs.groupCp[Group.KREMEN]).amount(amt).vat(vat)
                        .comment(kind == 0 ? "Признание выручки по активированным кодам «Кременъ»" : "Невостребованные коды: истёк срок");
                doc.dr("98.01", amt).cp(refs.groupCp[Group.KREMEN]).ic(Group.KREMEN);
                doc.cr("90.01.2", amt).item(kind == 0 ? i04 : i15).ou(ou);
                doc.next();
                doc.dr("90.03", vat).item(i04);
                doc.cr("68.02", vat).item(i04);
                j.post(doc);
            }
        }
    }

    private void codeAct(LocalDate d, long gross, int income, int expense) {
        int rate = Tax.vatRate(d);
        long net = gross * 100 / (100 + rate), vat = gross - net;
        int buyer = Group.KREMEN, seller = Group.SVART;
        int cp = refs.groupCp[buyer], ct = refs.contractOr0(seller, cp, "ic_services");
        try {
            Doc doc = j.doc(seller, "code_report", d, Journal.at(d, 17, 0)).user(staff.who(Group.FENSALIR, "accountant", d, 77).id).cp(cp).ct(ct)
                    .amount(gross).posted(lag(d, 777)).comment("Отчёт «Кременъ» о проданных кодах подписки за " + YearMonth.from(d));
            doc.dr("62.01", gross).cp(cp).ct(ct).ic(buyer);
            doc.cr("98.01", gross).cp(cp).ic(buyer);
            long temp = j.post(doc);
            Flows.ArInv a = flows.ar(seller, cp, ct, "ic_act", d);
            a.number = Group.get(seller).prefix() + "-КОД-" + String.format("%06d", a.id);
            a.amount = gross;
            a.vat = vat;
            a.due = d.plusDays(15);
            a.docTemp = temp;
            a.lines.add(new Object[]{"Коды подписки (70 % тарифа)", null, 1000L, net, net, rate, vat});
            Flows.ApInv inv = new Flows.ApInv();
            inv.entity = buyer;
            inv.cp = refs.groupCp[seller];
            inv.contract = refs.contractOr0(buyer, inv.cp, "ic_services");
            inv.kind = "intragroup";
            inv.icSeller = seller;
            inv.date = d;
            inv.receivedAt = Journal.at(d.plusDays(1), 10, 0); // ЭДО внутри группы — на следующий день
            inv.number = a.number;
            inv.dueDays = 15;
            inv.arInvoice = a.id;
            Flows.ApLine l = new Flows.ApLine();
            l.description = "Коды подписки «Свартальвхейма»";
            l.amount = net;
            l.vatRate = rate;
            l.vat = vat;
            l.account = "90.02.1";
            l.item = expense;
            l.ou = staff.dept(buyer, "com");
            inv.lines.add(l);
            mismatch(inv, seller, buyer, d);
            if (!inv.lines.isEmpty()) flows.ap.add(inv);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    // ---------------------------------------------------------------- трансляции, лицензия, РКО, ОЦО, управление

    /** Права на трансляции: фикс за сезон «Асгарда» — 480 млн ₽, поквартально, в кварталы с эфирами. */
    private void broadcasts() throws IOException {
        Tsv.Reader b = HldInputs.open(ctx.config(), "spt_broadcasts");
        int bs = b.col("starts_at");
        Map<YearMonth, Integer> quarters = new TreeMap<>();
        b.each(r -> {
            LocalDate d = Journal.date(r.getLong(bs));
            YearMonth q = YearMonth.of(d.getYear(), ((d.getMonthValue() - 1) / 3) * 3 + 3);
            quarters.merge(q, 1, Integer::sum);
        });
        int i08 = Items.id("I08"), e07 = Items.id("E07");
        for (YearMonth q : quarters.keySet()) {
            LocalDate d = q.atEndOfMonth();
            if (d.isBefore(LocalDate.of(2025, 10, 1)) || !booked(d)) continue;
            Flows.ArInv a = act(Group.NINE, Group.SVART, d, 120_000_000_00L, "Права на трансляции матчей за " + q.getYear() + " кв. "
                    + (q.getMonthValue() / 3), i08, "20.01", e07, "ic_services", null);
            if (a != null) flows.control("ic.broadcast", d, a.amount);
        }
    }

    /** Лицензия «Продакшн» на своё кино: бюджет × 1,1 / 24 в месяц, 24 месяца с премьеры. */
    private void license() throws IOException {
        Assets as = ctx.get(Assets.KEY);
        int i16 = Items.id("I16"), e07 = Items.id("E07");
        for (int mo = 1; mo < Journal.MONTHS; mo++) {
            LocalDate d = end(mo);
            if (!booked(d)) continue;
            long fee = 0;
            for (Assets.Film f : as.films.values()) {
                if (f.premiere == null || f.premiere.isAfter(d) || f.premiere.plusMonths(24).isBefore(d)) continue;
                fee += f.budget * 11 / 10 / 24;
            }
            fee = fee / 100 * 100;
            act(Group.PROD, Group.SVART, d, fee, "Лицензия на собственные фильмы за " + Journal.ym(mo), i16, "20.01", e07, "ic_services", null);
        }
    }

    /** Расчётно-кассовое обслуживание «Драупнира»: 15 000 ₽ в месяц за счёт. */
    private void accountService() throws IOException {
        int i10 = Items.id("I10"), e17 = Items.id("E17");
        for (int mo = 1; mo < Journal.MONTHS; mo++) {
            LocalDate d = end(mo);
            if (!booked(d)) continue;
            for (Group.Entity e : Group.ENTITIES) {
                if (e.id() == Group.DRAUPNIR) continue;
                int n = refs.bankAccount.get(e.id()).size();
                act(Group.DRAUPNIR, e.id(), d, 15_000_00L * n, "Расчётно-кассовое обслуживание за " + Journal.ym(mo), i10, "26", e17, "acquiring", null);
            }
        }
    }

    /** ОЦО «Фенсалира»: затраты (фонд оплаты с взносами и накладные 15 %) + 5 %; поддержка — по заявкам бренда, бэк-офис — по штату. */
    private void ssc() throws IOException {
        long[] support = new long[Journal.MONTHS], back = new long[Journal.MONTHS];
        for (Staff.Emp e : staff.all) {
            if (e.entity != Group.FENSALIR || e.gph) continue;
            boolean sup = "agent".equals(e.role);
            for (int mo = 1; mo < Journal.MONTHS; mo++) {
                LocalDate mid = Journal.ym(mo).atDay(15);
                Staff.Hist h = e.activeOn(mid) ? e.histOn(mid) : null;
                if (h == null) continue;
                long monthly = h.salary > 0 ? h.salary : h.hourly * 165;
                long cost = monthly * 13020 / 10000 * 115 / 100;
                if (sup) support[mo] += cost;
                else back[mo] += cost;
            }
        }
        // доли брендов в заявках по месяцам
        Map<String, Integer> brandEntity = Map.of("kremen", Group.KREMEN, "draupnir", Group.DRAUPNIR, "grotti", Group.GROTTI,
                "vigrid", Group.VIGRID, "odin", Group.ODIN, "nine", Group.NINE, "svartalfheim", Group.SVART, "hvergelmir", Group.HVERGELMIR);
        long[][] tickets = new long[13][Journal.MONTHS];
        if (HldInputs.hasSup(ctx.config())) {
            Tsv.Reader t = HldInputs.open(ctx.config(), "sup_tickets");
            int tb = t.col("brand_code"), tc = t.col("created_at");
            t.each(r -> {
                Integer ent = brandEntity.get(r.get(tb));
                long at = r.getLong(tc);
                if (ent == null || at >= NOW || at < Journal.at(LocalDate.of(2025, 10, 1), 0, 0)) return;
                tickets[ent][Journal.month(Journal.date(at))]++;
            });
        } else {
            // режим разработки: доли брендов — как в каталоге центра поддержки
            double[] share = {0, 0, 0.31, 0, 0.18, 0.05, 0, 0.09, 0.09, 0.07, 0, 0.15, 0};
            for (int e = 1; e <= 12; e++) for (int mo = 0; mo < Journal.MONTHS; mo++) tickets[e][mo] = Math.round(share[e] * 10_000);
        }
        int[] heads = new int[13];
        for (Staff.Emp e : staff.all) if (!e.gph && e.activeOn(LocalDate.of(2026, 6, 15))) heads[e.entity]++;
        int i13 = Items.id("I13"), e22 = Items.id("E22");
        for (int mo = 1; mo < Journal.MONTHS; mo++) {
            LocalDate d = end(mo);
            if (!booked(d)) continue;
            long tot = 0, hc = 0;
            for (int e = 1; e <= 12; e++) tot += tickets[e][mo];
            for (int e = 1; e <= 12; e++) if (e != Group.FENSALIR) hc += heads[e];
            for (int e = 1; e <= 12; e++) {
                if (e == Group.FENSALIR) continue;
                long s = tot == 0 ? 0 : support[mo] * tickets[e][mo] / tot;
                long b = hc == 0 ? 0 : back[mo] * heads[e] / hc;
                long net = (s + b) * 105 / 100 / 100 * 100;
                act(Group.FENSALIR, e, d, net, "Услуги общего центра обслуживания за " + Journal.ym(mo), i13, e == Group.KREMEN ? "44.01" : "26", e22,
                        "ic_services", null);
            }
        }
    }

    /** Плата за управление: 1 % выручки юрлица за месяц (без НДС). */
    private void management() throws IOException {
        int i14 = Items.id("I14"), e23 = Items.id("E23");
        for (int mo = 1; mo < Journal.MONTHS; mo++) {
            LocalDate d = end(mo);
            if (!booked(d)) continue;
            for (Group.Entity e : Group.ENTITIES) {
                if (e.id() == Group.BILSKIRNIR) continue;
                long rev = -(j.turnover(e.id(), "90.01", mo) + j.turnover(e.id(), "90.03", mo));
                long net = Math.max(0, rev) / 100 / 100 * 100;
                if (net < 100_000_00L) continue;
                act(Group.BILSKIRNIR, e.id(), d, net, "Управление группой за " + Journal.ym(mo), i14, "26", e23, "ic_services", null);
            }
        }
    }
}
