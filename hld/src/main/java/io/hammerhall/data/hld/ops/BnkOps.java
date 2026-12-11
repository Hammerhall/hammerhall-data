package io.hammerhall.data.hld.ops;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Group;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Банк «Драупнир» — книга из АБС сводно за сутки: движения средств клиентов по видам (покупки, наличные, переводы,
 * поступления, проценты, кешбэк, комиссии, кредиты и карты), вступительные остатки; резервы по корзинам просрочки
 * помесячно.
 */
final class BnkOps extends Base {
    static final String DS = "bnk-data-v1";
    private static final int D = Group.DRAUPNIR;

    BnkOps(GenContext ctx) {
        super(ctx);
    }

    // счета «Драупнира»: вид (1 текущий, 2 накопительный, 3 вклад, 4 валютный, 5 кредитная карта, 6 кредит), валюта
    private byte[] accKind = new byte[1 << 16];
    private String[] accCur = new String[1 << 16];
    private byte[] internal = new byte[1 << 20];
    private static final String[] KINDS = {"", "current", "savings", "deposit", "fx", "credit_card", "loan"};

    @Override
    void run() throws IOException {
        int bank = draupnirId();
        Tsv.Reader a = HldInputs.open(ctx.config(), "bnk_accounts");
        int aid = a.col("id"), ab = a.col("bank_id"), ak = a.col("kind"), ac = a.col("currency");
        a.each(r -> {
            if (r.getInt(ab) != bank) return;
            int id = r.getInt(aid);
            if (id >= accKind.length) {
                accKind = Arrays.copyOf(accKind, Math.max(id + 1, accKind.length * 2));
                accCur = Arrays.copyOf(accCur, accKind.length);
            }
            accKind[id] = (byte) java.util.List.of(KINDS).indexOf(r.get(ak));
            accCur[id] = r.get(ac).intern();
        });
        Tsv.Reader t = HldInputs.open(ctx.config(), "bnk_transfers");
        int tid = t.col("id"), trail = t.col("rail");
        t.each(r -> {
            int id = r.getInt(tid);
            if (id >= internal.length) internal = Arrays.copyOf(internal, Math.max(id + 1, internal.length * 2));
            if (r.get(trail).equals("internal")) internal[id] = 1;
        });
        entries();
        reserves();
    }

    private int draupnirId() throws IOException {
        int[] id = {0};
        Tsv.Reader b = HldInputs.open(ctx.config(), "bnk_banks");
        int bi = b.col("id"), bc = b.col("code");
        b.each(r -> {
            if (r.get(bc).equals("draupnir")) id[0] = r.getInt(bi);
        });
        if (id[0] == 0) throw new IllegalStateException("нет банка draupnir");
        return id[0];
    }

    /** Категория движения: счёт клиента, контрсчёт, валюта. */
    private record Cat(String client, String counter, String currency, String what) {
    }

    private void entries() throws IOException {
        Tsv.Reader e = HldInputs.open(ctx.config(), "bnk_account_entries");
        int eacc = e.col("account_id"), eat = e.col("posted_at"), eamt = e.col("amount"), ek = e.col("kind"), etr = e.col("transfer_id");
        Map<Long, Map<Cat, long[]>> days = new TreeMap<>();
        Map<Long, int[]> rows = new HashMap<>(); // сутки → проводок АБС в документе
        e.each(r -> {
            int acc = r.getInt(eacc);
            if (acc >= accKind.length || accKind[acc] == 0) return;
            long t = r.getLong(eat);
            if (t >= ctxNow()) return;
            String kind = r.get(ek);
            LocalDate d = kind.equals("opening") ? Journal.DAY0 : day(t);
            long amt = r.getMinor(eamt);
            int k = accKind[acc];
            String cur = accCur[acc];
            boolean asset = k >= 5;
            String client = switch (k) {
                case 1 -> cur.equals("RUB") ? "47.01" : "47.04";
                case 2, 3 -> cur.equals("RUB") ? "47.02" : "47.04";
                case 4 -> "47.04";
                case 5 -> "58.32";
                default -> "58.31";
            };
            boolean intr = !r.isNull(etr) && r.getInt(etr) < internal.length && internal[r.getInt(etr)] == 1;
            String counter = switch (kind) {
                case "interest" -> asset ? "90.01.3" : "90.02.3";
                case "cashback" -> "44.31";
                case "fee" -> "90.01.4";
                case "cash" -> "50.31";
                case "loan", "repayment" -> "57.31";
                case "transfer_in", "transfer_out" -> intr ? "57.31" : "55.31";
                default -> "55.31";
            };
            Cat c = new Cat(client, counter, cur, kind);
            long[] v = days.computeIfAbsent(d.toEpochDay(), x -> new TreeMap<>(BnkOps::compare)).computeIfAbsent(c, x -> new long[2]);
            v[0] += amt;
            rows.computeIfAbsent(d.toEpochDay(), x -> new int[1])[0]++;
            if (cur.equals("RUB") && !asset) flows.control("bnk.clientFunds", d, amt);
            if (kind.equals("interest") && k == 6) flows.control("bnk.loanInterest", d, -amt);
        });
        for (Map.Entry<Long, Map<Cat, long[]>> day : days.entrySet()) {
            LocalDate d = LocalDate.ofEpochDay(day.getKey());
            boolean opening = d.equals(Journal.DAY0);
            Doc doc = j.doc(D, opening ? "opening" : "bank_day", d, Journal.at(d, 23, 50)).routine().posted(Journal.at(d.plusDays(1), 4, 0))
                    .summaryOf(DS, "account_entries", rows.get(day.getKey())[0]).comment(opening ? "Вступительные остатки средств клиентов" : "Обороты АБС за сутки");
            long cashOut = 0, total = 0;
            for (Map.Entry<Cat, long[]> e2 : day.getValue().entrySet()) {
                Cat c = e2.getKey();
                long amt = e2.getValue()[0];
                if (amt == 0) continue;
                long rub = c.currency().equals("RUB") ? amt : fx.rub(c.currency(), amt * 1_000_000L, d);
                boolean asset = c.client().startsWith("58");
                // средства клиентов (пассив): плюс — кредит; задолженность клиентов (актив): минус — дебет
                boolean clientDebit = asset ? rub < 0 : rub < 0;
                long abs = Math.abs(rub);
                var cl = clientDebit ? doc.dr(c.client(), abs) : doc.cr(c.client(), abs);
                cl.item(c.what().equals("cashback") ? E21 : C01);
                if (!c.currency().equals("RUB")) cl.cur(c.currency(), Math.abs(amt) * 1_000_000L);
                var co = clientDebit ? doc.cr(c.counter(), abs) : doc.dr(c.counter(), abs);
                co.item(switch (c.counter()) {
                    case "90.01.3" -> I09;
                    case "90.02.3" -> E10;
                    case "44.31" -> E21;
                    case "90.01.4" -> I10;
                    default -> C01;
                });
                doc.next();
                if (c.what().equals("cash")) cashOut += -rub;
                total += abs;
            }
            // банкоматы и кассы пополняются в тот же день на сумму выдачи
            if (cashOut != 0) doc.pair("50.31", "55.31", cashOut, C01);
            doc.amount(total);
            j.post(doc);
        }
    }

    private static int compare(Cat a, Cat b) {
        int c = a.client().compareTo(b.client());
        if (c != 0) return c;
        c = a.counter().compareTo(b.counter());
        if (c != 0) return c;
        c = a.currency().compareTo(b.currency());
        return c != 0 ? c : a.what().compareTo(b.what());
    }

    /** Резерв на конец месяца: кредиты и карты по корзинам просрочки 0 / 1–30 / 31–90 / 90+ — 1 / 5 / 20 / 50 %. */
    private void reserves() throws IOException {
        long[] reserve = new long[Journal.MONTHS];
        Map<Long, long[]> loans = new TreeMap<>(); // id → principal
        Tsv.Reader l = HldInputs.open(ctx.config(), "bnk_loans");
        int lid = l.col("id"), lp = l.col("principal"), li = l.col("issued_on"), lacc = l.col("account_id");
        l.each(r -> {
            int acc = r.getInt(lacc);
            if (acc >= accKind.length || accKind[acc] == 0) return;
            loans.put(r.getLong(lid), new long[]{r.getMinor(lp), r.getDate(li).toEpochDay()});
        });
        Map<Long, java.util.List<long[]>> pays = new TreeMap<>();
        Tsv.Reader p = HldInputs.open(ctx.config(), "bnk_loan_payments");
        int pl = p.col("loan_id"), pd = p.col("due_on"), pp = p.col("principal"), pa = p.col("paid_at"), pi = p.col("interest");
        p.each(r -> {
            long loan = r.getLong(pl);
            if (!loans.containsKey(loan)) return;
            long paid = r.isNull(pa) ? Long.MAX_VALUE : r.getLong(pa);
            pays.computeIfAbsent(loan, k -> new java.util.ArrayList<>()).add(new long[]{r.getDate(pd).toEpochDay(), r.getMinor(pp), paid});
            if (paid < ctxNow()) flows.control("bnk.loanPaymentsInterest", day(paid), r.getMinor(pi));
        });
        for (int m = 1; m < Journal.MONTHS; m++) {
            LocalDate end = Journal.ym(m).atEndOfMonth();
            long endAt = Journal.at(end, 23, 59);
            if (endAt >= ctxNow()) break;
            long res = 0;
            for (Map.Entry<Long, long[]> e : loans.entrySet()) {
                if (e.getValue()[1] > end.toEpochDay()) continue;
                long out = e.getValue()[0];
                long overdue = 0;
                for (long[] x : pays.getOrDefault(e.getKey(), java.util.List.of())) {
                    if (x[2] <= endAt) out -= x[1];
                    if (x[0] <= end.toEpochDay() && x[2] > endAt) overdue = Math.max(overdue, end.toEpochDay() - x[0]);
                }
                res += pct(Math.max(0, out), bucket(overdue));
            }
            reserve[m] = res;
        }
        Tsv.Reader c = HldInputs.open(ctx.config(), "bnk_card_statements");
        int ca = c.col("account_id"), cto = c.col("period_to"), cdebt = c.col("debt"), cod = c.col("overdue_days");
        long[] cards = new long[Journal.MONTHS];
        c.each(r -> {
            int acc = r.getInt(ca);
            if (acc >= accKind.length || accKind[acc] == 0) return;
            LocalDate to = r.getDate(cto);
            if (to.isBefore(Journal.DAY0) || Journal.at(to, 23, 59) >= ctxNow()) return;
            cards[Journal.month(to)] += pct(r.getMinor(cdebt), bucket(r.getLong(cod)));
        });
        long prev = 0;
        for (int m = 1; m < Journal.MONTHS; m++) {
            LocalDate end = Journal.ym(m).atEndOfMonth();
            if (Journal.at(end, 23, 59) >= ctxNow()) break;
            long total = reserve[m] + cards[m];
            long delta = total - prev;
            prev = total;
            if (delta == 0) continue;
            Doc doc = j.doc(D, "bank_reserve", end, Journal.at(end, 23, 55)).routine().posted(Journal.at(end.plusDays(3), 10, 0))
                    .amount(Math.abs(delta)).comment("Резерв на возможные потери по ссудам: досоздание (восстановление)");
            if (delta > 0) {
                doc.dr("91.02", delta).item(E26);
                doc.cr("59.31", delta).item(C01);
            } else {
                doc.dr("59.31", -delta).item(C01);
                doc.cr("91.01", -delta).item(I16);
            }
            j.post(doc);
            flows.control("bnk.reserve", end, delta);
        }
    }

    private static long bucket(long overdueDays) {
        if (overdueDays <= 0) return 100;
        if (overdueDays <= 30) return 500;
        if (overdueDays <= 90) return 2000;
        return 5000;
    }
}
