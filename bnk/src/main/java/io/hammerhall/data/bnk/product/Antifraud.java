package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Exec;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

/**
 * Учебный антифрод по мотивам 161-ФЗ. Сценарии планируются заранее и одинаковы в обоих проходах;
 * решение — строка {@code fraud_checks} с id перевода, который движок уже исполнил (отклонил или зачислил).
 * <ul>
 *   <li>{@code cb_base} — получатель из базы Банка России: отказ всегда («Драупнир»);</li>
 *   <li>{@code new_recipient_after_self} — перевод новому получателю менее чем через сутки после самоперевода по СБП
 *       больше 200 тыс. ₽: приостановка на два дня, чаще всего клиент отменяет («Драупнир»);</li>
 *   <li>{@code dropper_pattern} — много входящих от незнакомых и сразу дальше: последнюю пересылку банк не пропускает;</li>
 *   <li>{@code unusual_amount} — крупный перевод вне привычек: приостановка на два дня, затем исполнен.</li>
 * </ul>
 */
public final class Antifraud implements Behavior {
    static final long DAY = 86_400L;
    static final long HOLD = 2 * DAY;
    static final double CB_BASE = 0.005;
    static final double SOCIAL = 0.004;
    static final double DROPPER = 0.0015;
    static final double UNUSUAL = 0.012;
    static final String[] FIRST_RU = {"Алексей", "Марина", "Денис", "Ольга", "Руслан", "Виктория", "Тимур", "Елена",
            "Артём", "Наталья", "Константин", "Юлия"};
    static final String[] LAST_RU = {"К.", "М.", "С.", "Д.", "Б.", "Л.", "Р.", "Т.", "Г.", "В."};
    static final String[] FIRST_EN = {"Alex", "Sam", "Chris", "Jordan", "Taylor", "Robin", "Kim", "Lee", "Max", "Dana"};
    static final String[] OTHER_RU_BANKS = {"другой банк", "банк получателя"};

    @Override
    public String name() {
        return "antifraud";
    }

    @Override
    public List<String> tables() {
        return List.of("fraud_checks");
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc acc = p.main();
        if (acc == null) return;
        LocalDate from = c.from();
        LocalDate to = c.toExclusive();
        long days = to.toEpochDay() - from.toEpochDay();
        if (days < 30) return;
        Rng r = c.rng("antifraud");
        boolean home = c.bank.home();
        String cur = acc.currency();
        if (home && r.chance(CB_BASE)) {
            int times = 1 + (r.chance(0.3) ? 1 : 0);
            for (int i = 0; i < times; i++) {
                LocalDate d = from.plusDays(r.nextInt((int) days - 3));
                long at = c.at(d, 10 + r.nextInt(11), r.nextInt(60), r.nextInt(60));
                long amount = money(r.logNormal(25_000, 0.7), cur);
                int t = p.transferOut(at, acc, OTHER_RU_BANKS[r.nextInt(OTHER_RU_BANKS.length)], stranger(r, true),
                        amount, "p2p", "sbp", null);
                p.refuse(t);
                check(c, p, t, at + 1, "cb_base", "refuse", at, "refused");
            }
        }
        if (home && r.chance(SOCIAL)) {
            LocalDate d = from.plusDays(r.nextInt((int) days - 5));
            long at1 = c.at(d, 11 + r.nextInt(6), r.nextInt(60), r.nextInt(60));
            long self = money(200_000 + r.nextInt(400_000), cur);
            p.income(at1, acc, 0, OTHER_RU_BANKS[0], c.client.firstName + " " + c.client.lastName.charAt(0) + ".", self,
                    "income", "sbp", null);
            long at2 = at1 + 3_600L * (1 + r.nextInt(10));
            boolean cancelled = r.chance(0.7);
            long amount = Math.round(self * (0.85 + 0.1 * r.nextDouble()) / 100.0) * 100;
            int t = p.transferOut(at2 + HOLD, acc, OTHER_RU_BANKS[1], stranger(r, true), amount, "p2p", "sbp", null);
            p.requestedAt(t, at2);
            if (cancelled) p.refuse(t);
            check(c, p, t, at2 + HOLD + 1, "new_recipient_after_self", "suspend", at2, cancelled ? "cancelled" : "released");
        }
        if (r.chance(DROPPER)) {
            LocalDate d = from.plusDays(r.nextInt((int) Math.max(1, days - 40)));
            int n = 6 + r.nextInt(15);
            long at = c.at(d, 9 + r.nextInt(4), r.nextInt(60), r.nextInt(60));
            String bank = home ? OTHER_RU_BANKS[1] : "other bank";
            String rail = home ? "sbp" : c.bank.domesticRail();
            for (int i = 0; i < n; i++) {
                at += 3_600L * (2 + r.nextInt(40));
                long in = local(c, r.logNormal(15_000, 0.6), cur, d);
                p.income(at, acc, 0, bank, stranger(r, home), in, "p2p", rail, null);
                long out = Math.round(in * 0.95 / 100.0) * 100;
                if (World.wholeUnits(cur)) out = Math.round(out / 100.0) * 100;
                long when = at + 600 + r.nextInt(3_000);
                int t = p.transferOut(when, acc, bank, stranger(r, home), out, "p2p", rail, null);
                if (i == n - 1) {
                    p.refuse(t);
                    check(c, p, t, when + 1, "dropper_pattern", "refuse", when, "refused");
                }
            }
        }
        if (r.chance(UNUSUAL)) {
            LocalDate d = from.plusDays(r.nextInt((int) days - 5));
            long at = c.at(d, 12 + r.nextInt(8), r.nextInt(60), r.nextInt(60));
            String rail = home ? "sbp" : c.bank.domesticRail();
            String name = stranger(r, home);
            p.dynamic(at + HOLD, (v, plan) -> {
                long bal = v.balance(acc);
                if (bal <= 0) return;
                long amount = money(bal * 0.6 / 100.0, cur);
                if (amount < local(c, 30_000, cur, d)) return;
                int t = plan.transferOut(v.at(), acc, home ? OTHER_RU_BANKS[1] : "other bank", name, amount, "p2p", rail, null);
                plan.requestedAt(t, at);
                check(c, plan, t, v.at() + 1, "unusual_amount", "suspend", at, "released");
            });
        }
    }

    /** Строка проверки — после исполнения перевода {@code token} (его id уже известен движку). */
    static void check(ClientLife c, Plan p, int token, long at, String rule, String decision, long decidedAt, String outcome) {
        p.dynamic(at, (v, plan) -> write(v, c, token, rule, decision, decidedAt, outcome));
    }

    static void write(Exec.View v, ClientLife c, int token, String rule, String decision, long decidedAt, String outcome)
            throws IOException {
        Long transfer = v.transferId(token);
        if (transfer == null) return;
        // «исполнен после проверки» — только если перевод действительно прошёл (иначе — нехватка денег)
        String out = outcome.equals("released") && !v.approved(token) ? "cancelled" : outcome;
        v.row("fraud_checks", v.nextId("fraud_checks"), transfer, c.client.id, rule, decision, decidedAt, out);
    }

    static String stranger(Rng r, boolean ru) {
        return ru ? FIRST_RU[r.nextInt(FIRST_RU.length)] + " " + LAST_RU[r.nextInt(LAST_RU.length)]
                : FIRST_EN[r.nextInt(FIRST_EN.length)] + " " + (char) ('A' + r.nextInt(26)) + ".";
    }

    /** Сумма в рублях → в валюте счёта по курсу дня (у JPY и KRW — до целых). */
    static long local(ClientLife c, double rub, String currency, LocalDate day) {
        long minor = Math.max(100, Math.round(rub) * 100);
        return Math.max(100, c.world.convert(minor, "RUB", currency, day));
    }

    static long money(double units, String currency) {
        long minor = Math.round(units) * 100;
        if (World.wholeUnits(currency)) minor = Math.round(units) * 100;
        return Math.max(100, minor);
    }
}
