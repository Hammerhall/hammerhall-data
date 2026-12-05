package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;

/**
 * Переводы: людям (нашим клиентам — того же банка и других наших банков; вне набора — банк и «Имя Ф.»), за рубеж
 * («Драупнир» — только с банками Китая, Индии, Турции и ОАЭ), себе — на накопительный и обратно, излишек — на свой
 * счёт в другом банке. Решение и сумма — по собственному остатку в момент перевода (динамические события).
 */
public final class Transfers implements Behavior {
    /** Банки, с которыми у «Драупнира» есть переводы: Китай, Индия, Турция, ОАЭ. */
    static final int[] HOME_PARTNERS = {9, 10, 13, 14};

    @Override
    public String name() {
        return "transfers";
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
        long m = Levels.monthlyIncome(c);
        Plan.Acc savings = null;
        for (Plan.Acc a : p.accounts()) if (a.kind().equals("savings")) savings = a;
        Rng traits = c.rng("behave.transfers.traits");
        boolean primary = "primary".equals(cl.role);
        double p2pPerMonth = (c.bank.home() ? (primary ? 1.2 : 0.4) : (primary ? 0.7 : 0.25)) * Math.sqrt(cl.activity);
        boolean abroad = traits.chance(c.bank.home() ? 0.015 : partner(c) ? 0.03 : 0.02);
        double abroadPerMonth = 0.6;

        for (LocalDate d = from; d.isBefore(to); d = d.plusDays(1)) {
            Rng r = c.rng("behave.p2p", d);
            if (r.chance(p2pPerMonth / 30.4)) {
                long at = c.at(d, 8 + r.nextInt(15), r.nextInt(60), r.nextInt(60));
                long amount = Levels.round(acc.currency(), m * r.logNormal(0.035, 0.9));
                double internal = c.bank.home() ? 0.35 : 0.3;
                if (r.chance(internal)) {
                    int peer = c.peer(r);
                    if (peer >= 0) {
                        p.dynamic(at, (v, plan) -> {
                            if (v.balance(acc) - amount >= 0) {
                                plan.transferToPeer(v.at(), acc, peer, amount, "p2p", "internal", null);
                            }
                        });
                        continue;
                    }
                }
                String bank = Names.externalBank(c.bank.country(), r);
                String name = Names.person(c.bank.country(), r);
                String rail = Habits.domesticRail(c);
                p.dynamic(at, (v, plan) -> {
                    if (v.balance(acc) - amount >= 0) plan.transferOut(v.at(), acc, bank, name, amount, "p2p", rail, null);
                });
            }
            if (abroad && r.chance(abroadPerMonth / 30.4)) {
                long at = c.at(d, 9 + r.nextInt(10), r.nextInt(60), r.nextInt(60));
                long amount = Levels.round(acc.currency(), m * r.logNormal(0.15, 0.7));
                int peer = abroadPeer(c, r);
                if (peer >= 0) {
                    String rail = Habits.rail(c, c.peerClient(peer).bankId);
                    p.dynamic(at, (v, plan) -> {
                        if (v.balance(acc) - amount >= 0) plan.transferToPeer(v.at(), acc, peer, amount, "p2p", rail, null);
                    });
                }
            }
        }

        // раз в месяц: излишек — на накопительный или на свой счёт в другом банке; нехватка — с накопительного
        for (LocalDate month = from.withDayOfMonth(1); month.isBefore(to); month = month.plusMonths(1)) {
            Rng r = c.rng("behave.sweep", month);
            LocalDate sweepDay = month.withDayOfMonth(7 + r.nextInt(5));
            if (!sweepDay.isBefore(from) && sweepDay.isBefore(to) && r.chance(0.6)) {
                long at = c.at(sweepDay, 19 + r.nextInt(4), r.nextInt(60), r.nextInt(60));
                Plan.Acc sav = savings;
                double share = 0.3 + 0.5 * r.nextDouble();
                String extBank = Names.externalBank(c.bank.country(), r);
                String rail = Habits.domesticRail(c);
                p.dynamic(at, (v, plan) -> {
                    long bal = v.balance(acc);
                    if (sav != null && sav.openOn(c.day(v.at())) && bal > m * 12 / 10) {
                        long amt = Levels.round(acc.currency(), (bal - m * 8 / 10) * share);
                        if (amt > 0 && amt <= bal) plan.self(v.at(), acc, sav, amt, "internal");
                    } else if (bal > 3 * m) {
                        long amt = Levels.round(acc.currency(), (bal - m) * share);
                        if (amt > 0 && amt <= bal) {
                            plan.transferOut(v.at(), acc, extBank, Names.self(cl.firstName, cl.lastName), amt, "self",
                                    rail, null);
                        }
                    }
                });
            }
            if (savings != null) {
                LocalDate backDay = month.withDayOfMonth(24 + r.nextInt(4));
                if (!backDay.isBefore(from) && backDay.isBefore(to)) {
                    long at = c.at(backDay, 10 + r.nextInt(10), r.nextInt(60), r.nextInt(60));
                    Plan.Acc sav = savings;
                    p.dynamic(at, (v, plan) -> {
                        long bal = v.balance(acc);
                        long s = v.balance(sav);
                        if (bal < m / 6 && s > 0 && sav.openOn(c.day(v.at()))) {
                            long amt = Math.min(s, Levels.round(acc.currency(), m * 0.3));
                            if (amt > 0) plan.self(v.at(), sav, acc, amt, "internal");
                        }
                    });
                }
            }
        }
    }

    /** Клиент банка-партнёра «Драупнира» (Китай, Индия, Турция, ОАЭ). */
    static boolean partner(ClientLife c) {
        for (int b : HOME_PARTNERS) if (b == c.bank.id()) return true;
        return false;
    }

    /**
     * Получатель за рубежом: у «Драупнира» — клиенты банков-партнёров; у партнёров — клиенты «Драупнира» или других
     * наших банков; у остальных — клиенты наших банков, кроме «Драупнира».
     */
    static int abroadPeer(ClientLife c, Rng r) {
        if (c.bank.home()) return c.peer(r, HOME_PARTNERS);
        int[] others = new int[12];
        int k = 0;
        for (int b = 2; b <= 14; b++) if (b != c.bank.id()) others[k++] = b;
        if (partner(c) && r.chance(0.35)) return c.peer(r, 1);
        return c.peer(r, java.util.Arrays.copyOf(others, k));
    }
}
