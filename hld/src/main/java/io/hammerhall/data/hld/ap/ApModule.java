package io.hammerhall.data.hld.ap;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.money.Tax;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.assets.Assets;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.Refs;
import io.hammerhall.data.hld.model.Fx;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Items;
import io.hammerhall.data.hld.people.Staff;

import java.io.IOException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Закупки и расчёты с поставщиками: заявки и согласования по матрице полномочий, накладные расходы (связь, программы,
 * коммунальные, реклама, аудит, аренда по договорам), поступления по счетам (проведение — с задержкой в первые дни
 * следующего месяца), оплата пакетами по пятницам к сроку (часть — с опозданием), ВГО — обе стороны платежа.
 */
public final class ApModule implements Module {
    @Override
    public String name() {
        return "ap";
    }

    @Override
    public List<String> requires() {
        return List.of("ic");
    }

    @Override
    public List<String> tables() {
        return List.of();
    }

    private static final long NOW = 1_819_756_800L;
    private GenContext ctx;
    private Journal j;
    private Flows flows;
    private Refs refs;
    private Staff staff;
    private Fx fx;
    private Ap ap;
    private RandomStreams.Stream rs;
    private final Map<String, Integer> batch = new HashMap<>();
    private int nextBatch = 1;

    @Override
    public void generate(GenContext ctx) throws IOException {
        this.ctx = ctx;
        j = ctx.get(Journal.KEY);
        flows = ctx.get(Flows.KEY);
        refs = ctx.get(Refs.KEY);
        staff = ctx.get(Staff.KEY);
        fx = ctx.get(Fx.KEY);
        ap = new Ap();
        rs = ctx.stream("ap.ap");
        overhead();
        rent();
        requests();
        duplicates();
        vendorEmployee();
        List<Flows.ApInv> all = new ArrayList<>(flows.ap);
        all.removeIf(i -> i.lines.isEmpty());
        all.sort(Comparator.comparingLong((Flows.ApInv i) -> i.receivedAt).thenComparingInt(i -> i.entity).thenComparing(i -> i.number));
        int id = 1;
        for (Flows.ApInv i : all) i.id = id++;
        flows.ap.clear();
        flows.ap.addAll(all);
        for (Flows.ApInv i : all) post(i);
        ctx.put(Ap.KEY, ap);
        ctx.log("счетов поставщиков " + all.size() + ", заявок " + ap.requests.size() + ", согласований " + ap.approvals.size());
    }

    // ---------------------------------------------------------------- накладные

    private Flows.ApInv inv(int entity, int cp, String kind, String ctKind, LocalDate d, String number, String what, long amount, boolean vat,
                            String account, int item, int ou) {
        Flows.ApInv inv = new Flows.ApInv();
        inv.entity = entity;
        inv.cp = cp;
        inv.contract = refs.contractOr0(entity, cp, ctKind);
        inv.kind = kind;
        inv.date = d;
        inv.receivedAt = Journal.at(d.plusDays(2), 11, 0);
        inv.number = number;
        inv.dueDays = refs.contractDays.getOrDefault(inv.contract, 15);
        Flows.ApLine l = new Flows.ApLine();
        l.description = what;
        l.amount = amount / 100 * 100;
        l.vatRate = vat ? Tax.vatRate(d) : 0;
        l.vat = l.amount * l.vatRate / 100;
        l.account = account;
        l.item = item;
        l.ou = ou;
        inv.lines.add(l);
        return inv;
    }

    private String costAccount(int entity) {
        return switch (entity) {
            case Group.KREMEN, Group.ODIN, Group.NINE, Group.DELIVERY -> "44.01";
            default -> "26";
        };
    }

    private int pick(String kind, int entity, String ctKind) {
        for (int cp : refs.invented(kind)) if (refs.contractOr0(entity, cp, ctKind) != 0) return cp;
        return 0;
    }

    private void overhead() {
        long[] ads = {0, 0, 80_000_000_00L, 0, 25_000_000_00L, 30_000_000_00L, 0, 20_000_000_00L, 8_000_000_00L, 10_000_000_00L,
                2_000_000_00L, 15_000_000_00L, 0};
        int e17 = Items.id("E17"), e13 = Items.id("E13"), e16 = Items.id("E16"), e19 = Items.id("E19");
        for (int m = 1; m < Journal.MONTHS; m++) {
            LocalDate d = Journal.ym(m).atEndOfMonth();
            if (Journal.at(d.plusDays(2), 11, 0) >= NOW) continue;
            for (Group.Entity e : Group.ENTITIES) {
                int id = e.id(), ou = staff.dept(id, "root");
                int heads = 0;
                for (Staff.Emp x : staff.byEntity.getOrDefault(id, List.of())) if (!x.gph && x.activeOn(d)) heads++;
                Rng r = rs.at(id, m);
                String acc = costAccount(id);
                int tel = pick("telecom", id, "telecom"), soft = pick("software", id, "software"), util = pick("utilities", id, "utilities");
                flows.ap.add(inv(id, tel, "services", "telecom", d, "СВ-" + id + "-" + Journal.ym(m), "Связь и интернет",
                        (150_000_00L + heads * 1_500_00L) * (95 + r.nextInt(10)) / 100, true, acc, e17, ou));
                flows.ap.add(inv(id, soft, "services", "software", d, "ПО-" + id + "-" + Journal.ym(m), "Подписки на программы",
                        (200_000_00L + heads * 6_000_00L) * (95 + r.nextInt(10)) / 100, true, acc, e17, ou));
                flows.ap.add(inv(id, util, "services", "utilities", d, "КУ-" + id + "-" + Journal.ym(m), "Коммунальные услуги и эксплуатация",
                        (300_000_00L + heads * 2_000_00L) * (90 + r.nextInt(25)) / 100, true, acc, e13, ou));
                if (ads[id] > 0) {
                    double season = d.getMonthValue() >= 11 ? 1.6 : d.getMonthValue() == 1 ? 0.7 : 1.0;
                    int k = 0;
                    for (int cp : refs.invented("advertising")) {
                        if (refs.contractOr0(id, cp, "advertising") == 0) continue;
                        k++;
                        flows.ap.add(inv(id, cp, "services", "advertising", d, "РК-" + id + "-" + k + "-" + Journal.ym(m), "Размещение рекламы",
                                Math.round(ads[id] / 3.0 * season * (80 + r.nextInt(40)) / 100), true, "44.01", e16, ou));
                    }
                }
                // аудит годовой отчётности — три части: февраль, март, апрель
                if (d.getMonthValue() >= 2 && d.getMonthValue() <= 4) {
                    int aud = pick("audit", id, "audit");
                    flows.ap.add(inv(id, aud, "services", "audit", d, "АУД-" + id + "-" + Journal.ym(m), "Аудит годовой отчётности " + (d.getYear() - 1),
                            Math.max(1_500_000_00L, e.staff() * 8_000_00L) / 3, true, "26", e19, ou));
                }
            }
        }
    }

    /** Аренда: акт арендодателя на 1-е число, оплата авансом. */
    private void rent() {
        Assets as = ctx.get(Assets.KEY);
        for (Assets.Lease l : as.leases) {
            for (Map.Entry<LocalDate, long[]> e : l.schedule.entrySet()) {
                LocalDate d = e.getKey();
                if (Journal.at(d, 12, 0) >= NOW) continue;
                Flows.ApInv i = inv(l.entity, l.cp, "rent", "lease", d, "АР-" + l.id + "-" + YearMonth.from(d), "Аренда: " + l.object + ", " + l.area + " м²",
                        l.monthly, true, l.account, l.item, l.ou);
                i.contract = l.contract;
                i.receivedAt = Journal.at(d, 10, 0);
                i.prepaid = true;
                if (l.account.equals("08.05")) {
                    Assets.Film f = as.filmAt(d);
                    if (f != null) i.lines.getFirst().asset = f.asset;
                    else i.lines.getFirst().account = "20.01";
                }
                flows.ap.add(i);
            }
        }
    }

    // ---------------------------------------------------------------- заявки и согласования

    static final long[] LIMITS = {300_000_00L, 1_000_000_00L, 5_000_000_00L};

    private void requests() {
        int[] items = {Items.id("E20"), Items.id("E19"), Items.id("E17"), Items.id("E16"), Items.id("E13")};
        String[] what = {"Материалы и хозяйственные товары", "Консультационные услуги", "Программное обеспечение", "Маркетинговые услуги",
                "Ремонт и обслуживание помещений"};
        String[] vendor = {"equipment", "audit", "software", "advertising", "utilities"};
        String[] ctk = {"supply", "audit", "software", "advertising", "utilities"};
        RandomStreams.Stream split = ctx.stream("planted.split_purchase");
        for (Staff.Unit u : staff.units) {
            if (!(u.kind().equals("department") || u.kind().equals("directorate") || u.kind().equals("warehouse"))) continue;
            Rng r = rs.at(9_000_000L + u.id());
            boolean splitter = split.unit(u.id()) < 0.02;
            for (int m = 1; m < Journal.MONTHS; m++) {
                int n = r.poisson(u.kind().equals("warehouse") ? 1.2 : 2.6);
                if (splitter && r.chance(0.3)) n += 3;
                for (int k = 0; k < n; k++) {
                    LocalDate d = Journal.ym(m).atDay(1 + r.nextInt(Journal.ym(m).lengthOfMonth()));
                    long created = Journal.at(d, 9 + r.nextInt(9), r.nextInt(60));
                    if (created >= NOW) continue;
                    int t = r.nextInt(items.length);
                    long amount = Math.round(r.logNormal(120_000, 1.1)) * 100;
                    boolean planted = false;
                    if (splitter && k >= n - 3 && n >= 3) {
                        amount = (LIMITS[1] - (5_000_00L + r.nextInt(60) * 1_000_00L));
                        planted = true;
                    }
                    Staff.Emp req = requester(u, d, r);
                    if (req == null) continue;
                    Ap.Request q = new Ap.Request();
                    q.id = ap.requests.size() + 1;
                    q.entity = u.entity();
                    q.ou = u.id();
                    q.requester = req.id;
                    q.item = items[t];
                    q.description = what[t];
                    q.amount = amount;
                    q.createdAt = created;
                    q.neededBy = d.plusDays(14 + r.nextInt(30));
                    ap.requests.add(q);
                    if (planted) ctx.planted().add("split_purchase", q.id);
                    boolean ok = approve("purchase_request", q.id, q.entity, u.id(), amount, created, r, false);
                    long done = created + 86_400L * 3;
                    q.status = done >= NOW ? "pending" : !ok ? "rejected" : r.chance(0.04) ? "cancelled" : "ordered";
                    if (!q.status.equals("ordered")) continue;
                    int cp = pick(vendor[t], q.entity, ctk[t]);
                    if (cp == 0) {
                        q.status = "approved";
                        continue;
                    }
                    LocalDate id = d.plusDays(7 + r.nextInt(20));
                    if (Journal.at(id.plusDays(2), 11, 0) >= NOW) {
                        q.status = "approved";
                        continue;
                    }
                    Flows.ApInv i = inv(q.entity, cp, "services", ctk[t], id, "ЗК-" + q.id, what[t], amount * 100 / 122 * 100 / 100, true,
                            costAccount(q.entity), items[t], u.id());
                    i.request = q.id;
                    flows.ap.add(i);
                }
            }
        }
    }

    private Staff.Emp requester(Staff.Unit u, LocalDate d, Rng r) {
        List<Staff.Emp> l = new ArrayList<>();
        for (Staff.Emp e : staff.byEntity.getOrDefault(u.entity(), List.of())) {
            if (e.gph || !e.activeOn(d)) continue;
            Staff.Hist h = e.histOn(d);
            if (h != null && h.unit == u.id()) l.add(e);
            if (l.size() > 30) break;
        }
        return l.isEmpty() ? null : l.get(r.nextInt(l.size()));
    }

    /** Цепочка согласований по матрице: руководитель — всегда, финансы — от 300 тыс., финдиректор — от 1 млн, генеральный — от 5 млн. */
    private boolean approve(String kind, long object, int entity, int ou, long amount, long at, Rng r, boolean late) {
        String[] roles = {"head", "finance", "cfo", "ceo"};
        long t = at + 3600L * (1 + r.nextInt(20));
        boolean ok = true;
        for (int s = 0; s < roles.length; s++) {
            if (s > 0 && amount < LIMITS[s - 1]) break;
            Ap.Approval a = new Ap.Approval();
            a.objectKind = kind;
            a.objectId = object;
            a.step = s + 1;
            a.role = roles[s];
            LocalDate d = Journal.date(t);
            Staff.Emp who = switch (roles[s]) {
                case "head" -> head(ou, entity, d);
                case "finance" -> staff.who(entity, "economist", d, object);
                case "cfo" -> staff.who(entity, "cfo", d, object).id > 0 ? staff.who(entity, "cfo", d, object) : staff.who(Group.BILSKIRNIR, "cfo", d, object);
                default -> staff.who(entity, "ceo", d, object);
            };
            a.approver = who.id;
            a.limit = s < LIMITS.length ? LIMITS[s] : null;
            a.requestedAt = t;
            t += 3600L * (2 + r.nextInt(30)) + (late ? 86_400L * (20 + r.nextInt(40)) : 0);
            if (t >= NOW) {
                a.decision = "pending";
                ap.approvals.add(a);
                return ok;
            }
            a.decidedAt = t;
            a.decision = r.chance(0.07) ? "rejected" : r.chance(0.03) ? "returned" : "approved";
            ap.approvals.add(a);
            if (!a.decision.equals("approved")) {
                ok = false;
                break;
            }
        }
        return ok;
    }

    private Staff.Emp head(int ou, int entity, LocalDate d) {
        Integer h = staff.headOf.get(ou);
        if (h != null && h > 0) return staff.all.stream().filter(e -> e.id == h).findFirst().orElse(staff.who(entity, "head", d, ou));
        return staff.who(entity, "head", d, ou);
    }

    // ---------------------------------------------------------------- заложенное

    /** Счёт введён дважды: номер с пробелом, другая дата; часть оплачена дважды, вернули не всё. */
    private void duplicates() {
        RandomStreams.Stream st = ctx.stream("planted.dup_supplier_invoice");
        List<Flows.ApInv> add = new ArrayList<>();
        int k = 0;
        for (Flows.ApInv i : flows.ap) {
            k++;
            if (!i.kind.equals("services") || i.icSeller != 0 || !i.currency.equals("RUB") || st.unit(k) >= 0.004) continue;
            Flows.ApInv d = new Flows.ApInv();
            d.entity = i.entity;
            d.cp = i.cp;
            d.contract = i.contract;
            d.kind = i.kind;
            d.date = i.date.plusDays(3);
            d.receivedAt = i.receivedAt + 86_400L * 4;
            if (d.receivedAt >= NOW) continue;
            d.number = i.number.replaceFirst("-", "- ");
            d.dueDays = i.dueDays;
            d.lines.addAll(i.lines);
            d.planted = true;
            add.add(d);
            ctx.planted().add("dup_supplier_invoice", k);
        }
        flows.ap.addAll(add);
    }

    /** Поставщик-сотрудник: у двух пунктов выдачи адрес — адрес сотрудника, который согласует их акты. */
    private final Map<Integer, Staff.Emp> vendorApprover = new HashMap<>();

    private void vendorEmployee() {
        int log = staff.dept(Group.KREMEN, "log");
        List<Staff.Emp> cands = new ArrayList<>();
        for (Staff.Emp e : staff.byEntity.getOrDefault(Group.KREMEN, List.of())) {
            Staff.Hist h = e.hist.getFirst();
            if (h.unit == log && e.left == null && !e.gph) cands.add(e);
        }
        if (cands.isEmpty()) return;
        List<Integer> points = new ArrayList<>(refs.pickupCp.values());
        points.sort(Integer::compare);
        RandomStreams.Stream st = ctx.stream("planted.vendor_employee");
        int n = 0;
        for (int cp : points) {
            if (st.unit(cp) >= 0.002 || n >= 3) continue;
            Staff.Emp e = cands.get(n % cands.size());
            n++;
            vendorApprover.put(cp, e);
            for (Object[] row : refs.cpRows) {
                if ((Integer) row[0] == cp) row[9] = e.address.substring(0, e.address.lastIndexOf(", кв."));
            }
            ctx.planted().add("vendor_employee", cp);
        }
    }

    // ---------------------------------------------------------------- проведение и оплата

    private long lag(LocalDate d, long received, long salt) {
        double u = ctx.stream("ap.lag").at(salt).nextDouble();
        if (u < 0.7) return Math.max(received, Journal.at(Journal.date(received), 17, 0));
        LocalDate x = YearMonth.from(d).plusMonths(1).atDay(1);
        if (Journal.date(received).isAfter(x)) x = Journal.date(received);
        int work = u < 0.95 ? 1 + (int) ((u - 0.7) / 0.05) : 6 + (int) ((u - 0.95) * 200);
        while (true) {
            if (ctx.calendar().isWorking(x)) work--;
            if (work <= 0) break;
            x = x.plusDays(1);
        }
        return Math.max(received, Journal.at(x, 12, 0));
    }

    private void post(Flows.ApInv i) throws IOException {
        Rng r = rs.at(50_000_000L + i.id);
        Group.Entity e = Group.get(i.entity);
        boolean cur = !i.currency.equals("RUB");
        io.hammerhall.data.hld.close.Periods per = ctx.get(io.hammerhall.data.hld.close.Periods.KEY);
        int pm = Journal.month(i.date);
        // получен после мягкого закрытия своего месяца — проводится датой получения (в открытом периоде)
        if (per.soft[i.entity][pm] != 0 && i.receivedAt >= per.soft[i.entity][pm] - 3600) i.date = Journal.date(i.receivedAt);
        long posted = per.cap(i.entity, i.date, lag(i.date, i.receivedAt, i.id));
        int lm = Journal.month(i.date);
        boolean late = false;
        if (per.hard[i.entity][lm] != 0 && i.date.getMonthValue() != 12 && ctx.stream("planted.late_posting").unit(i.id) < 0.003) {
            long t = per.hard[i.entity][lm] + 86_400L * (5 + r.nextInt(55));
            if (t < NOW - 86_400) {
                posted = t;
                late = true;
                ctx.planted().add("late_posting", i.id);
                if (per.reopen[i.entity][lm] == 0 && r.chance(0.4)) {
                    per.reopen[i.entity][lm] = t - 900;
                    per.reclose[i.entity][lm] = t + 1500;
                    ctx.planted().add("period_reopen", i.entity * 100L + lm);
                }
            }
        }
        if (posted < i.receivedAt) posted = i.receivedAt;
        if (posted >= NOW - 60) {
            i.status = "open";
            return; // получен, но к «сейчас» ещё не проведён
        }
        String kind = i.icSeller != 0 ? "ic_purchase" : i.kind.equals("goods") || i.kind.equals("assets") ? "goods_receipt" : "service_receipt";
        Staff.Emp author = staff.who(Group.FENSALIR, "accountant", i.date, i.entity * 31L + i.id % 7);
        Doc doc = j.doc(i.entity, kind, i.date, i.receivedAt).user(author.id).posted(posted).created(i.receivedAt + 600).cp(i.cp).ct(i.contract)
                .src(null, null, null).comment(i.number);
        long total = 0, vat = 0;
        String vatAcc = i.kind.equals("goods") ? "19.03" : i.kind.equals("assets") ? "19.01" : "19.04";
        long curTotal = 0;
        for (Flows.ApLine l : i.lines) {
            long rub = cur ? fx.rub(i.currency, l.amount * 1_000_000L, i.date) : l.amount;
            var x = doc.dr(l.account, rub).item(l.item).ou(l.ou).asset(l.asset).ic(i.icSeller);
            if (l.qtyMilli != 1000 || l.product != null) x.qty(l.qtyMilli);
            if (l.account.startsWith("60") || l.account.startsWith("62")) x.cp(i.cp);
            if (l.product != null) x.src("sto-data-v1", "products", l.product);
            total += rub;
            vat += cur ? 0 : l.vat;
            curTotal += l.amount + l.vat;
        }
        if (vat != 0) doc.dr(vatAcc, vat).cp(i.cp);
        long gross = total + vat;
        var c = doc.cr(cur ? "60.21" : "60.01", gross).cp(i.cp).ct(i.contract);
        if (cur) c.cur(i.currency, curTotal * 1_000_000L);
        if (i.icSeller != 0) c.ic(i.icSeller);
        doc.amount(gross);
        if (vat != 0) doc.vat(vat);
        if (cur) doc.currency(i.currency, curTotal * 1_000_000L);
        if (i.planted && i.icSeller == 0) doc.comment(i.number + " (повторный ввод?)");
        if (late) doc.flags(per.reopen[i.entity][lm] != 0 && posted >= per.reopen[i.entity][lm] && posted < per.reclose[i.entity][lm]
                ? Doc.PERIOD_REOPENED : 0);
        i.docTemp = j.post(doc);
        if (late) flows.late.add(i.docTemp);
        // согласование счёта
        if (!i.kind.equals("goods") && !i.kind.equals("rent")) {
            Staff.Emp v = vendorApprover.get(i.cp);
            boolean overrun = rs.at(60_000_000L + i.id).chance(0.01);
            if (overrun) ctx.planted().add("budget_overrun", i.id);
            if (v != null) {
                Ap.Approval a = new Ap.Approval();
                a.objectKind = "supplier_invoice";
                a.objectId = i.id;
                a.step = 1;
                a.role = "head";
                a.approver = v.id;
                a.limit = LIMITS[0];
                a.requestedAt = i.receivedAt + 1800;
                a.decidedAt = i.receivedAt + 5400;
                a.decision = "approved";
                ap.approvals.add(a);
            } else {
                approve("supplier_invoice", i.id, i.entity, i.lines.getFirst().ou, gross, i.receivedAt + 900, r, overrun);
            }
        }
        if (i.sourcePaid) {
            i.status = "paid";
            return;
        }
        pay(i, gross, cur ? curTotal : gross, r);
        if (i.fixDate != null) icFix(i, vatAcc);
    }

    /** Исправление расхождения ВГО по акту сверки: доначисление у покупателя и доплата продавцу. */
    private void icFix(Flows.ApInv i, String vatAcc) throws IOException {
        long t = Journal.at(i.fixDate, 16, 0), gross = i.fixNet + i.fixVat;
        if (t >= NOW - 86_400 || gross == 0) return;
        Flows.ApLine l = i.lines.getFirst();
        Doc d = j.doc(i.entity, "correction", i.fixDate, t).user(staff.who(Group.FENSALIR, "accountant", i.fixDate, i.id).id).posted(t)
                .created(t - 1800).cp(i.cp).ct(i.contract).amount(gross).vat(i.fixVat)
                .comment("Исправление по акту сверки с " + refs.cpName.get(i.cp) + ": документ " + i.number);
        if (i.fixNet != 0) d.dr(l.account, i.fixNet).item(l.item).ou(l.ou).ic(i.icSeller);
        if (i.fixVat != 0) d.dr(vatAcc, i.fixVat).cp(i.cp);
        d.cr("60.01", gross).cp(i.cp).ct(i.contract).ic(i.icSeller);
        j.post(d);
        LocalDate pay = i.fixDate.plusDays(3);
        while (!ctx.calendar().isWorking(pay)) pay = pay.plusDays(1);
        long tp = Journal.at(pay, 15, 20);
        if (tp < NOW) payment(i, pay, tp, gross, gross);
    }

    /** Оплата: пакетом в пятницу не позже срока; 12 % — с опозданием; аванс по аренде и покупки картой — сразу. */
    private void pay(Flows.ApInv i, long gross, long curAmount, Rng r) throws IOException {
        if (i.planted && i.icSeller == 0 && r.chance(0.4)) {
            i.status = "open";
            return; // дубль замечен до оплаты
        }
        LocalDate due = i.date.plusDays(i.dueDays);
        LocalDate pay;
        if (i.prepaid) {
            pay = Journal.date(i.receivedAt);
        } else {
            pay = due;
            while (pay.getDayOfWeek() != DayOfWeek.FRIDAY) pay = pay.minusDays(1);
            LocalDate rec = Journal.date(i.receivedAt).plusDays(1);
            if (pay.isBefore(rec)) pay = rec;
            if (r.chance(0.12)) pay = due.plusDays(5 + r.nextInt(36));
        }
        while (!ctx.calendar().isWorking(pay)) pay = pay.plusDays(1);
        long t = Journal.at(pay, 15, r.nextInt(50));
        if (t >= NOW) {
            i.status = "open";
            return;
        }
        boolean split = !i.prepaid && r.chance(0.05);
        long first = split ? gross / 2 : gross;
        payment(i, pay, t, first, curAmount * first / Math.max(1, gross));
        if (split) {
            LocalDate p2 = pay.plusDays(14);
            long t2 = Journal.at(p2, 15, 10);
            if (t2 < NOW) {
                payment(i, p2, t2, gross - first, curAmount - curAmount * first / Math.max(1, gross));
                i.status = "paid";
            } else {
                i.status = "part_paid";
            }
        } else {
            i.status = i.planted && i.icSeller == 0 ? "overpaid" : "paid";
        }
        // дубль оплачен дважды — поставщик вернул часть
        if (i.planted && i.icSeller == 0) {
            LocalDate back = pay.plusDays(40 + r.nextInt(60));
            long tb = Journal.at(back, 12, 0);
            if (tb < NOW && r.chance(0.5)) {
                long part = gross * (30 + r.nextInt(50)) / 100;
                Doc d = j.doc(i.entity, "payment_in", back, tb).user(staff.who(Group.FENSALIR, "treasury", back, i.id).id).cp(i.cp).ct(i.contract)
                        .amount(part).comment("Возврат излишне перечисленного по счёту " + i.number);
                d.dr(Group.get(i.entity).cash(), part).item(Items.id("C01"));
                d.cr("60.01", part).cp(i.cp).ct(i.contract);
                long temp = j.post(d);
                flows.stmt(i.entity, back, tb, true, part, i.cp, "Возврат излишне перечисленного по счёту " + i.number, temp).payer = refs.cpName.get(i.cp);
            }
        }
    }

    /** Нет валюты на валютном счёте — покупка у «Драупнира» в день оплаты (кратно 1 000 единиц) по курсу дня. */
    private void buyCurrency(Flows.ApInv i, LocalDate pay, long t, long curAmount) throws IOException {
        long need = curAmount * 1_000_000L, have = j.currencyBalance(i.entity, "52", i.currency)[0];
        if (have >= need) return;
        long cents = ((need - have) / 1_000_000L + 99_999) / 100_000 * 100_000;
        long nano = cents * 1_000_000L, rub = fx.rub(i.currency, nano, pay);
        int bank = refs.groupCp[Group.DRAUPNIR], c19 = Items.id("C19");
        Doc b = j.doc(i.entity, "currency_purchase", pay, t).user(staff.who(Group.FENSALIR, "treasury", pay, i.entity).id).cp(bank)
                .amount(rub).currency(i.currency, nano).comment("Покупка " + i.currency + " для оплаты по счёту " + i.number);
        b.dr("52", rub).cur(i.currency, nano).item(c19);
        b.cr(Group.get(i.entity).cash(), rub).item(c19);
        long temp = j.post(b);
        flows.stmt(i.entity, pay, t, false, rub, bank, "Покупка " + i.currency + " по поручению", temp).payer = refs.cpName.get(bank);
        Flows.Stmt s = flows.stmt(i.entity, pay, t, true, cents, bank, "Зачисление купленной валюты", temp);
        s.currency = i.currency;
        s.payer = refs.cpName.get(bank);
    }

    private void payment(Flows.ApInv i, LocalDate pay, long t, long amount, long curAmount) throws IOException {
        boolean cur = !i.currency.equals("RUB");
        Group.Entity e = Group.get(i.entity);
        String b = i.entity + "|" + pay;
        int bno = batch.computeIfAbsent(b, k -> nextBatch++);
        int c11 = i.icSeller != 0 ? Items.id("C15") : Items.id("C11");
        Doc d = j.doc(i.entity, "payment_out", pay, t).user(staff.who(Group.FENSALIR, "treasury", pay, bno).id).cp(i.cp).ct(i.contract)
                .amount(amount).comment("Оплата по счёту " + i.number + ", реестр " + bno);
        long rub = cur ? fx.rub(i.currency, curAmount * 1_000_000L, pay) : amount;
        if (cur) buyCurrency(i, pay, t - 3600, curAmount);
        var dl = d.dr(cur ? "60.21" : "60.01", rub).cp(i.cp).ct(i.contract);
        if (cur) dl.cur(i.currency, curAmount * 1_000_000L);
        if (i.icSeller != 0) dl.ic(i.icSeller);
        var cl = d.cr(cur ? "52" : e.cash(), rub).item(c11);
        if (cur) cl.cur(i.currency, curAmount * 1_000_000L);
        if (cur) d.currency(i.currency, curAmount * 1_000_000L);
        i.paidTemp = j.post(d);
        Flows.Stmt s = flows.stmt(i.entity, pay, t, false, cur ? curAmount : amount, i.cp, "Оплата по счёту " + i.number, i.paidTemp);
        s.currency = i.currency;
        s.payer = refs.cpName.get(i.cp);
        Ap.Allocation a = new Ap.Allocation();
        a.stmtSeq = s.seq;
        a.supplierInvoice = i.id;
        a.amount = rub;
        ap.allocations.add(a);
        if (!batch.containsKey("approved|" + bno)) {
            batch.put("approved|" + bno, 1);
            Ap.Approval ap1 = new Ap.Approval();
            ap1.objectKind = "payment_batch";
            ap1.objectId = bno;
            ap1.step = 1;
            ap1.role = "treasury";
            ap1.approver = staff.who(Group.FENSALIR, "treasury", pay, bno).id;
            ap1.requestedAt = t - 7200;
            ap1.decidedAt = t - 3600;
            ap1.decision = "approved";
            ap.approvals.add(ap1);
        }
        // ВГО: у продавца — поступление
        if (i.icSeller != 0) {
            int s0 = i.icSeller;
            int cp = refs.groupCp[i.entity], ct = refs.contractOr0(s0, cp, "ic_services");
            if (ct == 0) ct = refs.contractOr0(s0, cp, "sale_b2b");
            if (ct == 0) ct = refs.contractOr0(s0, cp, "acquiring");
            Doc in = j.doc(s0, "payment_in", pay, t + 60).routine().cp(cp).ct(ct).amount(amount).comment("Поступление по документу " + i.number);
            in.dr(Group.get(s0).cash(), amount).item(Items.id("C03"));
            in.cr("62.01", amount).cp(cp).ct(ct).ic(i.entity);
            long temp = j.post(in);
            Flows.Stmt si = flows.stmt(s0, pay, t + 60, true, amount, cp, "Оплата по документу " + i.number, temp);
            si.payer = Group.get(i.entity).name();
            if (i.arInvoice > 0) {
                Ap.Allocation a2 = new Ap.Allocation();
                a2.stmtSeq = si.seq;
                a2.customerInvoice = i.arInvoice;
                a2.amount = amount;
                ap.allocations.add(a2);
            }
        }
    }
}
