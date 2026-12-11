package io.hammerhall.data.hld.ops;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.book.LongLongMap;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.people.Staff;
import io.hammerhall.data.hld.verify.SourceRefs;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * «Кременъ»: заказы, платежи, возвраты, себестоимость по партиям, поступления по заказам поставщикам, списания и
 * инвентаризация, доставка (свои курьеры «Кременъ Доставки» и перевозчики), пункты выдачи, выплаты продавцам.
 */
final class StoOps extends Base {
    static final String DS = "sto-data-v1";
    private static final int K = Group.KREMEN;

    StoOps(GenContext ctx) {
        super(ctx);
    }

    // себестоимость
    private final LongLongMap batchCost = new LongLongMap(1 << 20);
    // по id заказа и возврата (id плотные): себестоимость — массивы, не словари
    private final Grow.L orderCost = new Grow.L(), returnCost = new Grow.L();
    private long openingStock;
    private final Map<Long, long[]> writeoffs = new TreeMap<>(); // склад × день → [списание, излишек, движений]
    // заказы
    private final Grow.L deliveredAt = new Grow.L(), paidBefore = new Grow.L();
    // покупатели B2B — малая доля заказов: словарь, а не массив по всем заказам
    private final Map<Long, Integer> customerCp = new HashMap<>();
    // продавцы: (продавец, неделя) → движение 76.09 (кредит +)
    private final Map<Long, long[]> sellerWeek = new TreeMap<>();
    private final Map<Long, Long> pickupMonth = new TreeMap<>(); // пункт × месяц → заказов
    private final long[] codDay = new long[Journal.DAYS];
    private final Map<Long, Long> carrierMonth = new TreeMap<>(); // перевозчик × месяц → стоимость

    @Override
    void run() throws IOException {
        costs();
        orders1();
        payments();
        long[][] returns = returns();
        sales(returns);
        cod();
        sellers();
        pickupActs();
        ctx.log("«Кременъ»: заказы, платежи, возвраты проведены; продавцов-недель " + sellerWeek.size());
    }

    // ---------------------------------------------------------------- партии и движения

    private void costs() throws IOException {
        var cfg = ctx.config();
        Tsv.Reader b = HldInputs.open(cfg, "sto_batches");
        int bid = b.col("id"), bseller = b.col("seller_id"), bcost = b.col("unit_cost"), bpo = b.col("po_id"), bprod = b.col("product_id"),
                bqty = b.col("qty"), brec = b.col("received_at"), bwh = b.col("warehouse_id");
        Map<Long, List<long[]>> poBatches = new TreeMap<>();
        b.each(r -> {
            if (!r.isNull(bseller)) return;
            long id = r.getLong(bid), cost = r.getMinor(bcost);
            batchCost.put(id, cost);
            if (!r.isNull(bpo) && !r.isNull(brec)) {
                poBatches.computeIfAbsent(r.getLong(bpo), k -> new ArrayList<>()).add(new long[]{id, r.getLong(bprod), r.getLong(bqty), cost,
                        r.getLong(brec), r.getLong(bwh)});
            }
        });
        purchases(poBatches);
        long start = Journal.at(LocalDate.of(2025, 10, 1), 0, 0);
        Tsv.Reader m = HldInputs.open(cfg, "sto_stock_movements");
        int mat = m.col("at"), mwh = m.col("warehouse_id"), mb = m.col("batch_id"), mk = m.col("kind"), mq = m.col("qty"),
                mrt = m.col("ref_type"), mref = m.col("ref_id");
        m.each(r -> {
            if (r.isNull(mb)) return;
            long cost = batchCost.get(r.getLong(mb), -1);
            if (cost < 0) return;
            String kind = r.get(mk);
            long qty = r.getLong(mq), at = r.getLong(mat);
            boolean value = switch (kind) {
                case "receipt", "pick", "ship", "writeoff", "customer_return", "inventory" -> true;
                default -> false;
            };
            if (!value) return;
            if (at < start) {
                openingStock += qty * cost;
                return;
            }
            String rt = r.get(mrt);
            switch (kind) {
                case "pick", "ship" -> {
                    if (rt.equals("order")) orderCost.add(r.getLong(mref), -qty * cost);
                }
                case "customer_return" -> {
                    if (rt.equals("return")) returnCost.add(r.getLong(mref), qty * cost);
                }
                case "writeoff", "inventory" -> {
                    if (at >= ctxNow()) return;
                    long key = r.getLong(mwh) * 100_000 + Journal.dayIndex(day(at));
                    long[] v = writeoffs.computeIfAbsent(key, k -> new long[3]);
                    if (qty < 0) v[0] += -qty * cost;
                    else v[1] += qty * cost;
                    v[2]++;
                }
                default -> {
                }
            }
        });
        // вступительный остаток товаров и списания по складам за сутки
        Doc o = j.doc(K, "opening", Journal.DAY0, Journal.at(Journal.DAY0, 23, 0)).routine().comment("Вступительные остатки: товары на складах");
        o.pair("41.01", "84.01", Math.max(0, openingStock), 0);
        j.post(o);
        for (Map.Entry<Long, long[]> e : writeoffs.entrySet()) {
            long wh = e.getKey() / 100_000;
            LocalDate d = Journal.DAY0.plusDays(e.getKey() % 100_000);
            int ou = staff.warehouseUnit.getOrDefault(wh, 0);
            Doc w = j.doc(K, "writeoff", d, Journal.at(d, 20, 0)).user(staff.who(K, "head", d, wh).id)
                    .summaryOf(DS, "stock_movements", (int) e.getValue()[2]).comment("Списание и инвентаризация склада за сутки");
            long loss = e.getValue()[0], surplus = e.getValue()[1];
            if (loss > 0) {
                w.dr("94", loss).ou(ou);
                w.cr("41.01", loss).ou(ou);
                w.next();
                w.dr("91.02", loss).item(E27);
                w.cr("94", loss).ou(ou);
                w.next();
            }
            if (surplus > 0) {
                w.dr("41.01", surplus).ou(ou);
                w.cr("91.01", surplus).item(I16);
                w.next();
            }
            j.post(w);
        }
    }

    /** Поступления товаров по заказам поставщикам — счета для модуля закупок (партия — строка). */
    private void purchases(Map<Long, List<long[]>> poBatches) throws IOException {
        Tsv.Reader p = HldInputs.open(ctx.config(), "sto_purchase_orders");
        int pid = p.col("id"), psup = p.col("supplier_id"), pwh = p.col("warehouse_id");
        Map<Long, long[]> po = new HashMap<>();
        p.each(r -> po.put(r.getLong(pid), new long[]{r.getLong(psup), r.getLong(pwh)}));
        long start = Journal.at(LocalDate.of(2025, 10, 1), 0, 0);
        for (Map.Entry<Long, List<long[]>> e : poBatches.entrySet()) {
            long[] h = po.get(e.getKey());
            if (h == null) continue;
            // счёт — на каждый день поступления по заказу
            Map<LocalDate, List<long[]>> byDay = new TreeMap<>();
            for (long[] b : e.getValue()) {
                if (b[4] < start || b[4] >= ctxNow()) continue;
                byDay.computeIfAbsent(Journal.date(b[4]), k -> new ArrayList<>()).add(b);
            }
            int cp = refs.supplierCp.get(h[0]);
            int k = 0;
            for (Map.Entry<LocalDate, List<long[]>> d : byDay.entrySet()) {
                Flows.ApInv inv = new Flows.ApInv();
                inv.entity = K;
                inv.cp = cp;
                inv.contract = refs.contract(K, cp, "supply");
                inv.kind = "goods";
                inv.date = d.getKey();
                inv.receivedAt = d.getValue().getFirst()[4];
                inv.purchaseOrder = String.valueOf(e.getKey());
                inv.number = "УПД-" + h[0] + "-" + e.getKey() + (k++ == 0 ? "" : "/" + k);
                inv.dueDays = refs.contractDays.get(inv.contract);
                int rate = vat(d.getKey());
                for (long[] b : d.getValue()) {
                    Flows.ApLine l = new Flows.ApLine();
                    l.product = (int) b[1];
                    l.batch = (int) b[0];
                    // описание строки — «Товар <id>» при записи (в памяти — только id)
                    l.qtyMilli = b[2] * 1000;
                    l.amount = b[2] * b[3];
                    l.vatRate = rate;
                    l.vat = l.amount * rate / 100;
                    l.account = "41.01";
                    l.item = E06;
                    l.ou = staff.warehouseUnit.getOrDefault(b[5], 0);
                    inv.lines.add(l);
                }
                flows.ap.add(inv);
            }
        }
    }

    // ---------------------------------------------------------------- заказы и платежи

    private void orders1() throws IOException {
        Tsv.Reader o = HldInputs.open(ctx.config(), "sto_orders");
        int oid = o.col("id"), ocust = o.col("customer_id"), odel = o.col("delivered_at");
        o.each(r -> {
            long id = r.getLong(oid);
            if (!r.isNull(odel)) deliveredAt.set(id, r.getLong(odel));
            Integer b2b = refs.b2bCp.get(r.getLong(ocust));
            if (b2b != null) customerCp.put(id, b2b);
        });
    }

    private static int method(String m) {
        return switch (m) {
            case "card" -> Flows.CARD;
            case "sbp" -> Flows.SBP;
            case "installment" -> Flows.INSTALLMENT;
            default -> -1;
        };
    }

    private static String account(String m) {
        return switch (m) {
            case "card", "sbp", "installment" -> "57.03";
            case "cash_on_delivery" -> "50.01";
            case "points" -> "44.01";
            default -> "76.09";
        };
    }

    private void payments() throws IOException {
        Tsv.Reader p = HldInputs.open(ctx.config(), "sto_payments");
        int pid = p.col("id"), pord = p.col("order_id"), pm = p.col("method"), pa = p.col("amount"), ps = p.col("status"), pat = p.col("at");
        int acq = refs.groupCp[Group.DRAUPNIR];
        p.each(r -> {
            String st = r.get(ps);
            if (!st.equals("succeeded") && !st.equals("refunded")) return;
            long t = r.getLong(pat);
            if (t >= ctxNow()) return;
            long id = r.getLong(pid), order = r.getLong(pord), amt = r.getMinor(pa);
            String m = r.get(pm);
            LocalDate d = day(t);
            long del = deliveredAt.get(order);
            boolean after = del > 0 && t > del;
            String ar = after ? "62.01" : "62.02";
            int cp = customerCp.getOrDefault(order, refs.retailCp);
            String acc = account(m);
            boolean ic = cp == refs.groupCp[Group.PROD];
            Doc doc = j.doc(K, amt >= 0 ? "payment_in" : "refund", d, at(t)).cp(cp).amount(Math.abs(amt))
                    .src(DS, "payments", String.valueOf(id));
            if (amt >= 0) {
                var l = doc.dr(acc, amt);
                if (acc.equals("57.03")) l.cp(acq).ic(Group.DRAUPNIR);
                else if (acc.equals("44.01")) l.item(E16).ou(staff.dept(K, "mkt"));
                else if (acc.equals("76.09")) l.cp(refs.retailCp);
                doc.cr(ar, amt).cp(cp).src(DS, "orders", order).ic(ic ? Group.PROD : 0);
            } else {
                long a = -amt;
                doc.dr(ar, a).cp(cp).src(DS, "orders", order).ic(ic ? Group.PROD : 0);
                var l = doc.cr(acc, a);
                if (acc.equals("57.03")) l.cp(acq).ic(Group.DRAUPNIR);
                else if (acc.equals("44.01")) l.item(E16).ou(staff.dept(K, "mkt"));
                else if (acc.equals("76.09")) l.cp(refs.retailCp);
            }
            j.mass(doc, "payments", id);
            if (ic) prodPayment(order, id, t, d, amt, m);
            if (!after) paidBefore.add(order, amt);
            int mt = method(m);
            if (mt >= 0) flows.acquiring(K, d, mt, amt);
            if (m.equals("cash_on_delivery")) codDay[Journal.dayIndex(d)] += amt;
            flows.control("sto.paid", d, amt);
        });
        j.flushSummaries();
    }

    /** Возвраты с деньгами: {id, строка, кол-во, момент, сумма, заказ}, по заказу и id (бинарный поиск по заказу). */
    private long[][] returns() throws IOException {
        Tsv.Reader r = HldInputs.open(ctx.config(), "sto_returns");
        int rid = r.col("id"), rord = r.col("order_id"), rline = r.col("line_no"), rq = r.col("qty"), rrec = r.col("received_at"),
                rdec = r.col("decision"), rref = r.col("refund");
        List<long[]> out = new ArrayList<>();
        r.each(x -> {
            if (!x.get(rdec).equals("refund") || x.isNull(rrec) || x.isNull(rref)) return;
            long t = x.getLong(rrec);
            if (t >= ctxNow()) return;
            out.add(new long[]{x.getLong(rid), x.getLong(rline), x.getLong(rq), t, x.getMinor(rref), x.getLong(rord)});
        });
        long[][] a = out.toArray(new long[0][]);
        java.util.Arrays.sort(a, (x, y) -> x[5] != y[5] ? Long.compare(x[5], y[5]) : Long.compare(x[0], y[0]));
        return a;
    }

    /** Возвраты заказа из отсортированного массива. */
    private static List<long[]> returnsOf(long[][] a, long order) {
        int lo = 0, hi = a.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (a[mid][5] < order) lo = mid + 1;
            else hi = mid;
        }
        if (lo == a.length || a[lo][5] != order) return List.of();
        List<long[]> out = new ArrayList<>(2);
        for (int k = lo; k < a.length && a[k][5] == order; k++) out.add(a[k]);
        return out;
    }

    /** Строка заказа. */
    private record Item(int line, long product, long seller, long qty, long gross, int vatRate, long vat, long warehouse) {
    }

    /**
     * Продажи: заказы и их строки — слиянием двух входов, отсортированных по заказу (в памяти — строки одного заказа).
     */
    private void sales(long[][] returns) throws IOException {
        Tsv.Reader o = HldInputs.open(ctx.config(), "sto_orders");
        int oid = o.col("id"), odel = o.col("delivered_at"), otot = o.col("total_amount"), odlv = o.col("delivery_amount"),
                ovat = o.col("vat_amount"), opaid = o.col("paid_at"), opick = o.col("pickup_point_id");
        Tsv.Reader it = HldInputs.open(ctx.config(), "sto_order_items");
        int iord = it.col("order_id"), iline = it.col("line_no"), iprod = it.col("product_id"), isel = it.col("seller_id"),
                iq = it.col("qty"), ip = it.col("unit_price"), idisc = it.col("discount"), ivr = it.col("vat_rate"),
                iva = it.col("vat_amount"), iwh = it.col("warehouse_id");
        try (Tsv.Cursor oc = o.cursor()) {
            OrderCursor orders = new OrderCursor(oc, oid, odel, otot, odlv, ovat, opaid, opick);
            List<Item> cur = new ArrayList<>(8);
            long[] curOrder = {-1};
            it.each(r -> {
                long order = r.getLong(iord);
                if (order != curOrder[0]) {
                    if (curOrder[0] >= 0) orders.drain(curOrder[0], cur, returns);
                    cur.clear();
                    curOrder[0] = order;
                }
                if (deliveredAt.get(order) == 0) return;
                long q = r.getLong(iq);
                long gross = q * r.getMinor(ip) - r.getMinor(idisc);
                cur.add(new Item(r.getInt(iline), r.getLong(iprod), r.isNull(isel) ? 0 : r.getLong(isel), q, gross, r.getInt(ivr),
                        r.getMinor(iva), r.isNull(iwh) ? 0 : r.getLong(iwh)));
            });
            if (curOrder[0] >= 0) orders.drain(curOrder[0], cur, returns);
            orders.drain(Long.MAX_VALUE, List.of(), returns);
        }
        j.flushSummaries();
    }

    /** Заказы по порядку id: шапка доставленного заказа — продажа со строками (если они есть). */
    private final class OrderCursor {
        private final Tsv.Cursor c;
        private final int oid, odel, otot, odlv, ovat, opaid, opick;
        private long nextId = -1;
        private final long[] h = new long[7];
        private boolean has;

        OrderCursor(Tsv.Cursor c, int oid, int odel, int otot, int odlv, int ovat, int opaid, int opick) {
            this.c = c;
            this.oid = oid;
            this.odel = odel;
            this.otot = otot;
            this.odlv = odlv;
            this.ovat = ovat;
            this.opaid = opaid;
            this.opick = opick;
        }

        /** Провести заказы с id ≤ upTo; у заказа upTo — эти строки, у прочих — без строк. */
        void drain(long upTo, List<Item> items, long[][] returns) throws IOException {
            while (true) {
                if (!has) {
                    if (!c.next()) return;
                    Tsv.Row r = c.row();
                    nextId = r.getLong(oid);
                    has = true;
                    if (r.isNull(odel)) {
                        h[1] = -1;
                    } else {
                        h[0] = nextId;
                        h[1] = r.getLong(odel);
                        h[2] = r.getMinor(otot);
                        h[3] = r.getMinor(odlv);
                        h[4] = r.getMinor(ovat);
                        h[5] = r.isNull(opaid) ? 0 : r.getLong(opaid);
                        h[6] = r.isNull(opick) ? 0 : r.getLong(opick);
                    }
                }
                if (nextId > upTo) return;
                has = false;
                if (h[1] < 0) continue;
                sale(h, nextId == upTo ? items : List.of(), returnsOf(returns, nextId));
            }
        }
    }

    private void sale(long[] h, List<Item> items, List<long[]> rets) throws IOException {
        long order = h[0], del = h[1], total = h[2], delivery = h[3], vatTotal = h[4], paidAt = h[5];
        if (del >= ctxNow()) return;
        LocalDate d = day(del);
        int b2b = customerCp.getOrDefault(order, 0);
        int cp = b2b != 0 ? b2b : refs.retailCp;
        boolean ic = b2b == refs.groupCp[Group.PROD];
        int rate = vat(d);
        long p1 = 0, v1 = 0, linesVat = 0;
        Map<Long, Long> p3 = new TreeMap<>();
        long wh = 0;
        for (Item i : items) {
            linesVat += i.vat();
            if (i.seller() == 0) {
                p1 += i.gross();
                v1 += i.vat();
                if (wh == 0) wh = i.warehouse();
            } else {
                p3.merge(i.seller(), i.gross(), Long::sum);
            }
        }
        long dVat = vatTotal - linesVat;
        // заложенное: выручка признана по оплате, а не по доставке (конец месяца)
        LocalDate docDate = d;
        boolean cutoff = false;
        if (paidAt > 0 && !ic && b2b == 0 && j.individualEverywhere("orders", order)) {
            LocalDate pd = day(paidAt);
            if (!YearMonth.from(pd).equals(YearMonth.from(d)) && d.getDayOfMonth() <= 3
                    && ctx.stream("planted.cutoff").unit(order) < 0.25) {
                docDate = pd;
                cutoff = true;
                ctx.planted().add("cutoff", order);
            }
        }
        String kind = b2b != 0 ? "sale_b2b" : "sale";
        int ct = b2b != 0 ? refs.contract(K, cp, "sale_b2b") : 0;
        Doc doc = j.doc(K, kind, docDate, at(cutoff ? paidAt : del)).cp(cp).ct(ct).amount(total).src(DS, "orders", String.valueOf(order));
        int ouCom = staff.dept(K, "com"), ouMp = staff.dept(K, "mp"), ouLog = staff.dept(K, "log");
        int ouWh = staff.warehouseUnit.getOrDefault(wh, ouLog);
        // 1. покупатель — выручка 1P и доставка, деньги продавцов 3P
        var l62 = doc.dr("62.01", total).cp(cp).ct(ct).src(DS, "orders", order);
        if (ic) l62.ic(Group.PROD);
        doc.cr("90.01.1", p1).item(I01).ou(ouCom).ic(ic ? Group.PROD : 0);
        doc.cr("90.01.2", delivery).item(I03).ou(ouLog).ic(ic ? Group.PROD : 0);
        long commTotal = 0, commVat = 0;
        Map<Long, long[]> sellerSums = new TreeMap<>();
        for (Map.Entry<Long, Long> s : p3.entrySet()) {
            int scp = refs.sellerCp.getOrDefault(s.getKey(), refs.retailCp);
            int sct = refs.contractOr0(K, scp, "agency_seller");
            doc.cr("76.09", s.getValue()).cp(scp).ct(sct).item(C02).src(DS, "sellers", s.getKey());
            long comm = pct(s.getValue(), 500 + 100L * (s.getKey() % 11));
            sellerSums.put(s.getKey(), new long[]{s.getValue(), comm, scp, sct});
        }
        doc.next();
        // 2. вознаграждение маркетплейса — по продавцу
        for (Map.Entry<Long, long[]> s : sellerSums.entrySet()) {
            long[] v = s.getValue();
            if (v[1] == 0) continue;
            doc.dr("76.09", v[1]).cp((int) v[2]).ct((int) v[3]).item(C02);
            doc.cr("90.01.4", v[1]).item(I02).ou(ouMp);
            doc.next();
            commTotal += v[1];
            commVat += vatIn(v[1], rate);
            sellerWeek.computeIfAbsent(s.getKey() * 100_000 + week(d), k -> new long[1])[0] += v[0] - v[1];
        }
        // 3. НДС
        long vatAll = v1 + dVat + commVat;
        doc.dr("90.03", vatAll).item(I01).ic(ic ? Group.PROD : 0);
        doc.cr("68.02", vatAll).item(I01);
        doc.next();
        // 4. себестоимость по партиям
        long cogs = orderCost.get(order);
        doc.dr("90.02.1", cogs).item(E06).ou(ouWh).ic(ic ? Group.PROD : 0);
        doc.cr("41.01", cogs).ou(ouWh);
        doc.next();
        // 5. зачёт аванса
        long offset = Math.max(0, Math.min(total, paidBefore.get(order)));
        doc.dr("62.02", offset).cp(cp).ct(ct).src(DS, "orders", order).ic(ic ? Group.PROD : 0);
        doc.cr("62.01", offset).cp(cp).ct(ct).src(DS, "orders", order).ic(ic ? Group.PROD : 0);
        doc.vat(vatAll);
        // покупатель B2B — по одному во всех профилях; в срезе — по строке среза, как прочие; ВГО — по одному всегда (обе стороны)
        boolean always = ic || (b2b != 0 && !j.sliceMode());
        long temp = always ? j.post(doc) : j.mass(doc, "orders", order);
        if (b2b != 0 && (ic || j.individual(DS, "orders", "orders", order))) {
            Flows.ArInv a = flows.ar(K, cp, ct, "upd_b2b", d);
            a.number = "УПД-" + order;
            a.amount = p1 + delivery; // свои товары и доставка; товары продавцов маркетплейса — в их документах
            a.vat = v1 + dVat;
            a.due = d.plusDays(refs.contractDays.getOrDefault(ct, 14));
            a.docTemp = temp;
            a.status = offset >= total ? "paid" : "open";
            int n = 0;
            for (Item i : items) {
                if (i.seller() != 0) continue;
                long net = i.gross() - i.vat();
                a.lines.add(new Object[]{"Товар " + i.product(), (int) i.product(), i.qty() * 1000, i.qty() == 0 ? net : net / i.qty(), net,
                        i.vatRate(), i.vat()});
                n++;
            }
            if (delivery > 0) a.lines.add(new Object[]{"Доставка", null, 1000L, delivery - dVat, delivery - dVat, rate, dVat});
            if (ic) icPurchase(a, d, del, items, delivery, dVat);
        }
        // контроль: выручка без НДС, вознаграждение, НДС
        flows.control("sto.revenue1p", docDate, p1 - v1);
        flows.control("sto.delivery", docDate, delivery - dVat);
        flows.control("sto.commission", docDate, commTotal - commVat);
        flows.control("sto.vat", docDate, vatAll);
        if (h[6] != 0) pickupMonth.merge(h[6] * 100 + Journal.month(d), 1L, Long::sum);
        // возвраты по заказу
        for (long[] r : rets) ret(order, r, items, cp, ct, rate);
    }

    private static int week(LocalDate d) {
        return (int) ((d.toEpochDay() - 4) / 7); // недели с понедельника
    }

    /** Покупка «Свартальвхейм Продакшн» у «Кременъ» — сторона покупателя: вложения в собственное кино (08.05). */
    private void icPurchase(Flows.ArInv a, LocalDate d, long del, List<Item> items, long delivery, long dVat) {
        Flows.ApInv inv = new Flows.ApInv();
        inv.entity = Group.PROD;
        inv.cp = refs.groupCp[K];
        inv.contract = refs.contract(Group.PROD, inv.cp, "sale_b2b");
        inv.kind = "intragroup";
        inv.icSeller = K;
        inv.date = d;
        inv.receivedAt = del + 3600;
        inv.number = a.number;
        inv.dueDays = 0;
        inv.prepaid = true;
        inv.sourcePaid = true;
        inv.arInvoice = a.id;
        // покупателю — весь заказ (товары продавцов маркетплейса — тоже: деньги идут через «Кременъ»)
        for (Item i : items) {
            Flows.ApLine l = new Flows.ApLine();
            // описание — «Товар <id>» при записи
            l.product = (int) i.product();
            l.qtyMilli = i.qty() * 1000;
            l.amount = i.gross() - i.vat();
            l.vatRate = i.vatRate();
            l.vat = i.vat();
            l.account = "08.05";
            l.item = E11;
            l.ou = staff.dept(Group.PROD, "studio");
            inv.lines.add(l);
        }
        if (delivery > 0) {
            Flows.ApLine l = new Flows.ApLine();
            l.description = "Доставка";
            l.amount = delivery - dVat;
            l.vatRate = vat(d);
            l.vat = dVat;
            l.account = "08.05";
            l.item = E11;
            l.ou = staff.dept(Group.PROD, "studio");
            inv.lines.add(l);
        }
        if (!inv.lines.isEmpty()) flows.ap.add(inv);
    }

    /** «Продакшн» платит заказ «Кременъ» корпоративной картой — сторона покупателя: тот же момент и сумма, что у оплаты. */
    private void prodPayment(long order, long id, long t, LocalDate d, long amt, String method) throws IOException {
        int kcp = refs.groupCp[K], ct = refs.contract(Group.PROD, kcp, "sale_b2b");
        Doc p = j.doc(Group.PROD, amt >= 0 ? "payment_out" : "payment_in", d, at(t)).user(staff.who(Group.FENSALIR, "treasury", d, order).id)
                .cp(kcp).ct(ct).amount(Math.abs(amt)).src(DS, "payments", String.valueOf(id))
                .comment((amt >= 0 ? "Оплата заказа " : "Возврат оплаты заказа ") + order + " корпоративной картой (" + method + ")");
        if (amt >= 0) {
            p.dr("60.01", amt).cp(kcp).ct(ct).ic(K).src(DS, "orders", order);
            p.cr("51", amt).item(C15);
        } else {
            p.dr("51", -amt).item(C15);
            p.cr("60.01", -amt).cp(kcp).ct(ct).ic(K).src(DS, "orders", order);
        }
        long temp = j.post(p);
        flows.stmt(Group.PROD, d, t, amt < 0, Math.abs(amt), kcp, "Операция по корпоративной карте: «Кременъ», заказ " + order, temp).payer =
                refs.cpName.get(kcp);
    }

    private void ret(long order, long[] r, List<Item> items, int cp, int ct, int saleRate) throws IOException {
        long id = r[0], line = r[1], t = r[3], refund = r[4];
        Item it = null;
        for (Item i : items) if (i.line() == line) it = i;
        if (it == null || refund <= 0) return;
        LocalDate d = day(t);
        Doc doc = j.doc(K, "customer_return", d, at(t)).cp(cp).ct(ct).amount(refund).src(DS, "returns", String.valueOf(id));
        int ouCom = staff.dept(K, "com"), ouMp = staff.dept(K, "mp");
        int ouWh = staff.warehouseUnit.getOrDefault(it.warehouse(), staff.dept(K, "log"));
        boolean ic = cp == refs.groupCp[Group.PROD];
        if (ic) prodReturn(order, id, d, t, refund, it.vatRate());
        if (it.seller() == 0) {
            long vat = vatIn(refund, it.vatRate());
            doc.dr("62.01", -refund).cp(cp).ct(ct).src(DS, "returns", id).ic(ic ? Group.PROD : 0);
            doc.cr("90.01.1", -refund).item(I01).ou(ouCom);
            doc.next();
            doc.dr("90.03", -vat).item(I01);
            doc.cr("68.02", -vat).item(I01);
            doc.next();
            long cost = returnCost.get(id);
            doc.dr("90.02.1", -cost).item(E06).ou(ouWh);
            doc.cr("41.01", -cost).ou(ouWh);
            flows.control("sto.revenue1p", d, -(refund - vat));
            flows.control("sto.vat", d, -vat);
            doc.vat(vat);
        } else {
            int scp = refs.sellerCp.getOrDefault(it.seller(), refs.retailCp);
            int sct = refs.contractOr0(K, scp, "agency_seller");
            long comm = pct(refund, 500 + 100L * (it.seller() % 11));
            long cvat = vatIn(comm, vat(d));
            doc.dr("62.01", -refund).cp(cp).ct(ct).src(DS, "returns", id).ic(ic ? Group.PROD : 0);
            doc.cr("76.09", -refund).cp(scp).ct(sct).item(C02);
            doc.next();
            doc.dr("76.09", -comm).cp(scp).ct(sct).item(C02);
            doc.cr("90.01.4", -comm).item(I02).ou(ouMp);
            doc.next();
            doc.dr("90.03", -cvat).item(I01);
            doc.cr("68.02", -cvat).item(I01);
            sellerWeek.computeIfAbsent(it.seller() * 100_000 + week(d), k -> new long[1])[0] += -(refund - comm);
            flows.control("sto.commission", d, -(comm - cvat));
            flows.control("sto.vat", d, -cvat);
            doc.vat(cvat);
        }
        j.mass(doc, "returns", id);
    }

    /** Возврат товара «Продакшн»: у покупателя — сторно вложений и НДС. */
    private void prodReturn(long order, long id, LocalDate d, long t, long refund, int rate) throws IOException {
        int kcp = refs.groupCp[K], ct = refs.contract(Group.PROD, kcp, "sale_b2b");
        long vat = vatIn(refund, rate);
        Doc x = j.doc(Group.PROD, "ic_purchase", d, at(t)).user(staff.who(Group.FENSALIR, "accountant", d, order).id).cp(kcp).ct(ct)
                .amount(-refund).vat(-vat).src(DS, "returns", String.valueOf(id)).comment("Возврат товара «Кременъ» по заказу " + order);
        x.dr("08.05", -(refund - vat)).item(E11).ou(staff.dept(Group.PROD, "studio")).ic(K);
        x.dr("19.03", -vat).cp(kcp);
        x.cr("60.01", -refund).cp(kcp).ct(ct).ic(K).src(DS, "returns", id);
        j.post(x);
    }

    // ---------------------------------------------------------------- наличные, продавцы, пункты выдачи

    /** Наличные курьеров и пунктов выдачи — на расчётный счёт на следующий день. */
    private void cod() throws IOException {
        for (int i = 0; i < Journal.DAYS; i++) {
            if (codDay[i] == 0) continue;
            LocalDate d = Journal.DAY0.plusDays(i + 1L);
            long t = Journal.at(d, 11, 0);
            if (t >= ctxNow()) continue;
            Doc doc = j.doc(K, "payment_in", d, t).routine().amount(Math.abs(codDay[i])).comment("Сдача наличной выручки на счёт");
            doc.dr("51", codDay[i]).item(C01);
            doc.cr("50.01", codDay[i]).item(C01);
            long temp = j.post(doc);
            flows.stmt(K, d, t, codDay[i] > 0, Math.abs(codDay[i]), 0, "Взнос наличных: выручка за " + d.minusDays(1), temp).payer =
                    GroupModuleNames.INCASSO;
        }
    }

    /** Выплаты продавцам по отчёту агента — раз в неделю за прошлую неделю. */
    private void sellers() throws IOException {
        Map<Long, Long> carry = new HashMap<>();
        for (Map.Entry<Long, long[]> e : sellerWeek.entrySet()) {
            long seller = e.getKey() / 100_000;
            int w = (int) (e.getKey() % 100_000);
            long due = e.getValue()[0] + carry.getOrDefault(seller, 0L);
            LocalDate pay = LocalDate.ofEpochDay(4 + 7L * (w + 1) + 2); // среда следующей недели
            long t = Journal.at(pay, 14, 0);
            if (due <= 0 || t >= ctxNow()) {
                carry.put(seller, due);
                continue;
            }
            carry.put(seller, 0L);
            int scp = refs.sellerCp.getOrDefault(seller, refs.retailCp);
            int sct = refs.contractOr0(K, scp, "agency_seller");
            Doc doc = j.doc(K, "payment_out", pay, t).user(staff.who(Group.FENSALIR, "treasury", pay, seller).id).cp(scp).ct(sct)
                    .amount(due).src(DS, "sellers", String.valueOf(seller)).comment("Выплата продавцу по отчёту агента за неделю");
            doc.dr("76.09", due).cp(scp).ct(sct).item(C12);
            doc.cr("51", due).item(C12);
            long temp = j.post(doc);
            flows.stmt(K, pay, t, false, due, scp, "Перечисление продавцу по отчёту агента за неделю " + LocalDate.ofEpochDay(4 + 7L * w), temp);
        }
    }

    /** Акты пунктов выдачи — помесячно: 60 ₽ за выданный заказ (партнёры-ИП без НДС). */
    private void pickupActs() {
        for (Map.Entry<Long, Long> e : pickupMonth.entrySet()) {
            long point = e.getKey() / 100;
            int m = (int) (e.getKey() % 100);
            Integer cp = refs.pickupCp.get(point);
            if (cp == null) continue;
            LocalDate d = Journal.ym(m).atEndOfMonth();
            long rec = Journal.at(d.plusDays(3), 10, 0);
            if (rec >= ctxNow()) continue;
            Flows.ApInv inv = new Flows.ApInv();
            inv.entity = K;
            inv.cp = cp;
            inv.contract = refs.contractOr0(K, cp, "pickup");
            if (inv.contract == 0) continue;
            inv.kind = "services";
            inv.date = d;
            inv.receivedAt = rec;
            inv.number = "А-" + point + "-" + Journal.ym(m);
            inv.dueDays = 14;
            Flows.ApLine l = new Flows.ApLine();
            l.description = "Выдача заказов в пункте";
            l.qtyMilli = e.getValue() * 1000;
            l.amount = e.getValue() * 6000;
            l.account = "44.01";
            l.item = E14;
            l.ou = staff.dept(K, "log");
            inv.lines.add(l);
            flows.ap.add(inv);
        }
    }

    // ---------------------------------------------------------------- доставка

    /** Отправления: курьер «Кременъ Доставки» на каждое отправление перевозчика 1; прочие — акты перевозчиков. */
    void shipments(TableSink cd, Map<Long, long[]> courierDays, long[][] deliveryMonth) throws IOException {
        Tsv.Reader s = HldInputs.open(ctx.config(), "sto_shipments");
        int sid = s.col("id"), sc = s.col("carrier_id"), sw = s.col("warehouse_id"), sz = s.col("zone_id"), ssh = s.col("shipped_at"),
                sd = s.col("delivered_at"), sst = s.col("status"), sg = s.col("weight_g");
        RandomStreams.Stream pick = ctx.stream("ops.courier");
        SourceRefs sources = SourceRefs.of(ctx);
        Map<Integer, List<Staff.Emp>> byCity = staff.couriersByCity;
        List<Staff.Emp> all = new ArrayList<>();
        for (List<Staff.Emp> l : byCity.values()) all.addAll(l);
        all.sort((a, b) -> Integer.compare(a.id, b.id));
        s.each(r -> {
            if (r.isNull(ssh)) return;
            long ship = r.getLong(ssh);
            if (ship >= ctxNow()) return;
            long id = r.getLong(sid);
            int carrier = r.getInt(sc);
            LocalDate d = day(r.isNull(sd) ? ship : r.getLong(sd));
            if (r.getLong(ssh) < Journal.at(LocalDate.of(2025, 10, 1), 0, 0)) return;
            long tariff = 15000 + r.getLongOr(sg, 1000) * 15 / 1000 * 100 + (r.getLongOr(sz, 0) % 5) * 2000;
            int m = Journal.month(d);
            if (carrier == 1) {
                deliveryMonth[m][0]++;
                deliveryMonth[m][1] += tariff;
                long wh = r.getLong(sw);
                int city = staff.warehouseCity.getOrDefault(wh, Group.MOSCOW);
                List<Staff.Emp> cs = byCity.getOrDefault(city, all);
                if (cs.isEmpty()) cs = all;
                if (cs.isEmpty()) return;
                Rng rng = pick.at(id);
                Staff.Emp courier = null;
                int n = cs.size(), start = rng.nextInt(n);
                for (int k = 0; k < n && courier == null; k++) {
                    Staff.Emp c = cs.get((start + k) % n);
                    if (c.activeOn(d) && (Journal.dayIndex(d) + c.shiftPhase) % 4 < 2 && c.absenceOn(d) == null) courier = c;
                }
                for (int k = 0; k < n && courier == null; k++) {
                    Staff.Emp c = cs.get((start + k) % n);
                    if (c.activeOn(d)) courier = c;
                }
                if (courier == null) courier = cs.get(start);
                boolean delivered = r.get(sst).equals("delivered");
                courierDays.computeIfAbsent((long) courier.id * 10_000 + Journal.dayIndex(d), k -> new long[1])[0]++;
                if (j.individual(DS, "shipments", "shipments", id)) {
                    sources.add("courier_deliveries.shipment_id", DS, "shipments", Long.toString(id), false);
                    cd.add(id, courier.id, d, "МЛ-" + courier.tabNo + "-" + d.toString().replace("-", ""),
                            (short) (delivered ? 1 : 1 + rng.nextInt(2)), delivered);
                }
            } else {
                Integer cp = refs.carrierCp.get((long) carrier);
                if (cp != null) carrierMonth.merge((long) carrier * 100 + m, tariff, Long::sum);
            }
        });
        for (Map.Entry<Long, Long> e : carrierMonth.entrySet()) {
            long carrier = e.getKey() / 100;
            int m = (int) (e.getKey() % 100);
            int cp = refs.carrierCp.get(carrier);
            LocalDate d = Journal.ym(m).atEndOfMonth();
            long rec = Journal.at(d.plusDays(4), 11, 0);
            if (rec >= ctxNow()) continue;
            Flows.ApInv inv = new Flows.ApInv();
            inv.entity = K;
            inv.cp = cp;
            inv.contract = refs.contract(K, cp, "carriage");
            inv.kind = "services";
            inv.date = d;
            inv.receivedAt = rec;
            inv.number = "ПЕР-" + carrier + "-" + Journal.ym(m);
            inv.dueDays = 30;
            int rate = vat(d);
            Flows.ApLine l = new Flows.ApLine();
            l.description = "Перевозка отправлений за месяц";
            l.amount = e.getValue();
            l.vatRate = rate;
            l.vat = e.getValue() * rate / 100;
            l.account = "44.01";
            l.item = E14;
            l.ou = staff.dept(K, "log");
            inv.lines.add(l);
            flows.ap.add(inv);
        }
    }

    /** Название в выписках. */
    static final class GroupModuleNames {
        static final String INCASSO = "Инкассация: наличная выручка";
    }
}
