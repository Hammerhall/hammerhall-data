package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Exec;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Кешбэк ({@code cashback}): у «Драупнира» — 40 % клиентов, у банков США, Великобритании, Бразилии и Кореи — по
 * 25–30 %. Раз в месяц (1-го, ночью по местному времени) — покупки прошлого месяца по картам клиента (текущий,
 * карточный, кредитная карта) по группам MCC ({@code mcc.category}): базовая ставка 1 %, у «Драупнира» 1–3 выбранные
 * на месяц группы — 3, 5 или 7 %, у иностранных одна — 3 %; наличные — без кешбэка; возвраты не вычитаются. Лимит
 * в месяц: сначала группы с большей ставкой, при равной — по имени. Выплата — поступление вида {@code cashback} на
 * основной счёт; строки — по группам с начислением, {@code transfer_id} — эта выплата.
 */
public final class Cashback implements Behavior {
    static final String[] BOOSTABLE = {"cafe", "clothes", "electronics", "entertainment", "fuel", "groceries",
            "pharmacy", "transport", "travel"};
    static final double BASE_PCT = 1.0;

    @Override
    public String name() {
        return "cashback";
    }

    @Override
    public List<String> tables() {
        return List.of("cashback");
    }

    /** Доля участников программы по банку (0 — у банка программы нет). */
    static double share(int bankId) {
        return switch (bankId) {
            case 1 -> 0.40;
            case 2, 12 -> 0.30;
            case 3, 8 -> 0.25;
            default -> 0;
        };
    }

    /** Лимит выплаты в месяц, сотые валюты банка. */
    static long cap(String currency) {
        return switch (currency) {
            case "RUB" -> 5_000_00L;
            case "USD" -> 50_00L;
            case "GBP" -> 40_00L;
            case "BRL" -> 250_00L;
            case "KRW" -> 70_000_00L;
            default -> 50_00L;
        };
    }

    /** Ставки месяца по группам: выбранные повышенные; остальные — базовая. */
    static Map<String, Double> boosted(ClientLife c, YearMonth m) {
        Rng r = c.rng("cashback.choice", m.atDay(1));
        Map<String, Double> out = new TreeMap<>();
        int k = c.bank.home() ? 1 + r.nextInt(3) : 1;
        List<String> pool = new ArrayList<>(List.of(BOOSTABLE));
        for (int i = 0; i < k; i++) {
            String cat = pool.remove(r.nextInt(pool.size()));
            double pct = c.bank.home() ? (r.chance(0.15) ? 7.0 : r.chance(0.5) ? 5.0 : 3.0) : 3.0;
            out.put(cat, pct);
        }
        return out;
    }

    static double rate(Map<String, Double> boosted, String category) {
        if (category.equals("cash")) return 0;
        return boosted.getOrDefault(category, BASE_PCT);
    }

    /** Начисление по группе: ставка × траты до единиц валюты. */
    static long accrue(long spent, double pct, String currency) {
        return SavingsRates.units(spent * pct / 100.0, currency);
    }

    @Override
    public void check(io.hammerhall.data.core.gen.GenContext ctx, io.hammerhall.data.core.check.CheckReport report) {
        SavingsChecks.cashback(ctx, report);
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        double share = share(c.bank.id());
        if (share <= 0) return;
        Plan.Acc main = p.main();
        if (main == null) return;
        Rng r = c.rng("cashback.enroll");
        if (!r.chance(share)) return;
        LocalDate start = main.opened().isAfter(c.from()) ? main.opened() : c.from();
        LocalDate enrolled = start.plusDays(r.nextInt(180));
        LocalDate end = c.toExclusive();
        if (main.closed() != null && main.closed().isBefore(end)) end = main.closed();
        List<Plan.Acc> cards = new ArrayList<>();
        for (Plan.Acc a : p.accounts()) {
            if ((a.kind().equals("current") || a.kind().equals("card") || a.kind().equals("credit_card"))
                    && a.currency().equals(main.currency())) cards.add(a);
        }
        String cur = main.currency();
        long cap = cap(cur);
        long clientId = c.client.id;
        for (YearMonth m = YearMonth.from(enrolled).plusMonths(1); ; m = m.plusMonths(1)) {
            LocalDate payDay = m.plusMonths(1).atDay(1);
            if (!payDay.isBefore(end)) break;
            final YearMonth month = m;
            Map<String, Double> boosted = boosted(c, month);
            long from = c.at(month.atDay(1), 0, 0, 0);
            long to = c.at(payDay, 0, 0, 0);
            Rng mr = c.rng("cashback.pay", payDay);
            long payAt = c.at(payDay, 3, mr.nextInt(60), mr.nextInt(60));
            p.dynamic(payAt, (v, pl) -> {
                Map<String, Long> spent = new TreeMap<>();
                for (Plan.Acc a : cards) {
                    for (Exec.Purchase pu : v.purchases(a, from, to)) {
                        String cat = Categories.of(c.world, c.world.merchant(pu.merchantId()).mcc());
                        spent.merge(cat, pu.amount(), Long::sum);
                    }
                }
                List<String> order = new ArrayList<>(spent.keySet());
                order.sort((x, y) -> {
                    int byRate = Double.compare(rate(boosted, y), rate(boosted, x));
                    return byRate != 0 ? byRate : x.compareTo(y);
                });
                long left = cap;
                List<Object[]> rows = new ArrayList<>();
                long total = 0;
                for (String cat : order) {
                    double pct = rate(boosted, cat);
                    long a = Math.min(accrue(spent.get(cat), pct, cur), left);
                    if (a <= 0) continue;
                    left -= a;
                    total += a;
                    rows.add(new Object[]{cat, spent.get(cat), pct, a});
                }
                if (total <= 0) return;
                int token = pl.income(v.at(), main, 0, null, null, total, "cashback", "internal", null);
                pl.dynamic(v.at() + 1, (v2, p2) -> {
                    Long tid = v2.transferId(token);
                    for (Object[] row : rows) {
                        v2.row("cashback", v2.nextId("cashback"), clientId, main.id(), month.atDay(1), row[0], row[1],
                                SavingsRates.pct((Double) row[2]), row[3], tid);
                    }
                });
            });
        }
    }
}
