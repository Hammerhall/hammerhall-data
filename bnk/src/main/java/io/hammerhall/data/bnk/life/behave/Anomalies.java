package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Merchant;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;

/**
 * Заложенные малой долей отклонения: проверка карты серией мелких отклонённых онлайн-
 * покупок перед блокировкой «скомпрометирована»; двойное списание с отменой второго; поздний возврат (через 2–4
 * месяца). Ключи — в {@code planted}: {@code card_testing} — карта, {@code double_charge} и {@code late_refund} — клиент.
 */
public final class Anomalies implements Behavior {
    static final String CARD_TESTING = "card_testing";
    static final String DOUBLE_CHARGE = "double_charge";
    static final String LATE_REFUND = "late_refund";
    static final String[] ONLINE_MCC = {"5815", "5816", "5817", "5999"};

    @Override
    public String name() {
        return "anomalies";
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc acc = p.main();
        if (acc == null) return;
        Rng r = c.rng("behave.anomalies");
        // проверка карты — перед каждой блокировкой «скомпрометирована» в окне
        for (Plan.Card card : p.cards()) {
            if (!"compromised".equals(card.blockReason()) || card.blockedAt() == null) continue;
            long end = card.blockedAt();
            if (end <= c.period().startEpoch() + 3_600 || end >= c.period().nowEpoch()) continue;
            int n = 3 + r.nextInt(5);
            long at = end - 60L * (5 + r.nextInt(40));
            World w = c.world;
            String country = w.banks().get(1 + r.nextInt(w.banks().size() - 1)).country();
            Merchant m = w.merchant(country, ONLINE_MCC[r.nextInt(ONLINE_MCC.length)], 0, r);
            for (int i = 0; i < n; i++) {
                long amt = Levels.money(acc.currency(), Levels.of(c.bank).grocery() * (0.002 + 0.01 * r.nextDouble()));
                String reason = i < n - 1 ? "invalid_cvv" : "suspected_fraud";
                p.declined(at + i * (20L + r.nextInt(90)), card, m, amt, reason, null);
            }
            c.ctx.planted().add(CARD_TESTING, card.id());
        }
        LocalDate from = c.from();
        LocalDate to = Levels.activeTo(c);
        long span = to.toEpochDay() - from.toEpochDay();
        if (span < 150) return;
        if (r.chance(0.006)) {
            LocalDate d = from.plusDays(r.nextInt((int) span - 10));
            if (!d.plusDays(5).isBefore(to)) return;
            long at = c.at(d, 11 + r.nextInt(10), r.nextInt(60), r.nextInt(60));
            String mcc = r.chance(0.5) ? "5411" : "5812";
            Merchant m = c.world.merchant(c.bank.country(), mcc, c.client.cityId, r);
            long amt = Levels.money(acc.currency(), Levels.of(c.bank).grocery() * r.logNormal(1.2, 0.5));
            int lag = 1 + r.nextInt(3);
            long dup = 3 + r.nextInt(40);
            p.dynamic(at, (v, plan) -> {
                if (v.balance(acc) < 3 * amt) return;
                Plan.Card card = plan.cardAt(acc, v.at(), d, false);
                if (card == null) return;
                plan.purchase(v.at(), card, m, amt, 0, null, null);
                int second = plan.purchase(v.at() + dup, card, m, amt, 0, null, null);
                plan.reversal(v.at() + 86_400L * lag + 3_600, second);
                c.ctx.planted().add(DOUBLE_CHARGE, c.client.id);
            });
        }
        if (r.chance(0.008)) {
            LocalDate d = from.plusDays(r.nextInt((int) span - 130));
            long at = c.at(d, 12 + r.nextInt(9), r.nextInt(60), r.nextInt(60));
            String mcc = r.chance(0.6) ? "5732" : "5651";
            Merchant m = c.world.merchant(c.bank.country(), mcc, c.client.cityId, r);
            long amt = Levels.money(acc.currency(), Levels.of(c.bank).grocery() * r.logNormal(5, 0.6));
            long lag = 86_400L * (60 + r.nextInt(60));
            p.dynamic(at, (v, plan) -> {
                if (v.balance(acc) < 2 * amt) return;
                Plan.Card card = plan.cardAt(acc, v.at(), d, m.online());
                if (card == null) return;
                int t = plan.purchase(v.at(), card, m, amt, 0, null, null);
                plan.refund(v.at() + lag, t, amt, null);
                c.ctx.planted().add(LATE_REFUND, c.client.id);
            });
        }
    }
}
