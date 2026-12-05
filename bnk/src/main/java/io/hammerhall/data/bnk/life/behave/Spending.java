package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.model.Merchant;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Покупки и наличные. Сколько покупок в день — заранее (активность, день недели, сезон); какие и на сколько — в начале
 * дня динамическим событием по собственному остатку: человек не тратит больше, чем есть (изредка пробует — отказ
 * «недостаточно средств»). Часть покупок «Драупнира» — оплатой по QR (СБП); возвраты — у одежды и техники чаще.
 */
public final class Spending implements Behavior {
    /** Покупок в месяц у основного банка и у банка «для покупок» (до активности). */
    static final double PRIMARY_PER_MONTH = 11.0;
    static final double SECONDARY_PER_MONTH = 4.2;
    /** Попробовать купить, когда денег не хватает (будет отказ). */
    static final double TRY_ANYWAY = 0.35;

    @Override
    public String name() {
        return "spending";
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc acc = p.main();
        if (acc == null) return;
        Client cl = c.client;
        LocalDate from = c.from();
        LocalDate to = Levels.activeTo(c);
        LocalDate dormant = Habits.dormantFrom(c);
        if (dormant != null && dormant.isBefore(to)) to = dormant;
        if (!from.isBefore(to)) return;
        double perDay = ("primary".equals(cl.role) ? PRIMARY_PER_MONTH : SECONDARY_PER_MONTH) * cl.activity / 30.4;
        long m = Levels.monthlyIncome(c);
        Map<String, Double> weights = c.world.mccWeights(c.bank.country());
        List<String> codes = new ArrayList<>(weights.keySet());
        double[] w = new double[codes.size()];
        for (int i = 0; i < w.length; i++) w[i] = weights.get(codes.get(i));
        for (LocalDate d = from; d.isBefore(to); d = d.plusDays(1)) {
            Rng r = c.rng("behave.spend.count", d);
            int k = r.poisson(perDay * Habits.day(c, d));
            boolean cash = r.chance(Habits.cashPerMonth(c, d) * Math.sqrt(cl.activity) / 30.4);
            if (k == 0 && !cash) continue;
            final LocalDate day = d;
            final int n = k;
            p.dynamic(c.at(d, 0, 0, 5), (v, plan) -> day(c, plan, acc, day, n, cash, m, codes, w, v.balance(acc)));
        }
    }

    private void day(ClientLife c, Plan p, Plan.Acc acc, LocalDate d, int n, boolean cash, long m, List<String> codes,
                     double[] w, long balance) {
        Rng r = c.rng("behave.spend.day", d);
        String cur = acc.currency();
        long grocery = Levels.of(c.bank).grocery();
        long available = balance - m / 25;
        double sbp = Habits.sbpShare(c, d);
        String country = c.bank.country();
        for (int i = 0; i < n; i++) {
            String mcc = codes.get(r.weighted(w));
            Merchant mer = c.world.merchant(country, mcc, c.client.cityId, r);
            int hour = Levels.hour(r, d);
            long at = c.at(d, hour, r.nextInt(60), r.nextInt(60));
            double[] ck = Levels.CHECK.getOrDefault(mcc, Levels.UNKNOWN_CHECK);
            long amount = Levels.money(cur, grocery * ck[0] * r.logNormal(1.0, ck[1]));
            boolean qr = !mer.online() && r.chance(sbp);
            boolean afford = amount <= available;
            if (!afford && !r.chance(TRY_ANYWAY)) continue;
            if (qr) {
                p.c2b(at, acc, mer, amount, null);
            } else {
                Plan.Card card = p.cardAt(acc, at, d, mer.online());
                if (card == null) continue;
                int t = p.purchase(at, card, mer, amount, 0, null, null);
                if (afford) {
                    double ret = Levels.returnable(mcc) ? 0.05 : 0.004;
                    long when = at + 86_400L * (2 + r.nextInt(20)) + r.nextInt(36_000);
                    if (r.chance(ret) && c.day(when).isBefore(Levels.activeTo(c))) {
                        long back = r.chance(0.8) ? amount : Levels.money(cur, amount * (0.2 + 0.6 * r.nextDouble()));
                        p.refund(when, t, back, null);
                    }
                }
            }
            if (afford) available -= amount;
        }
        if (cash) {
            long amount = cashAmount(c, cur, m, r);
            if (amount <= available) {
                long at = c.at(d, 9 + r.nextInt(12), r.nextInt(60), r.nextInt(60));
                Plan.Card card = p.cardAt(acc, at, d, false);
                if (card != null) p.cash(at, card, c.world.atm(c.bank.id(), c.client.cityId, r), amount);
            }
        }
    }

    /** Наличные — купюрами банкомата: кратно 100 ₽ (500 ₽ от 5 000), у остальных — 10/20 единиц, у JPY и KRW — 1 000 / 10 000. */
    static long cashAmount(ClientLife c, String cur, long m, Rng r) {
        double v = m * r.logNormal(0.07, 0.6) / 100.0;
        long step = switch (cur) {
            case "RUB" -> v >= 5_000 ? 500 : 100;
            case "JPY" -> 1_000;
            case "KRW" -> 10_000;
            case "INR", "TRY" -> 100;
            case "CNY", "BRL", "AED" -> 50;
            default -> 20;
        };
        long units = Math.max(step, Math.round(v / step) * step);
        return units * 100;
    }
}
