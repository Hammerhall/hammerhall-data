package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * Счета и карты клиента (фаза {@code open}): текущий счёт с дебетовой картой, у части — накопительный счёт и
 * виртуальная карта. Карта живёт свой срок, перевыпуск — за ≈ 20 дней до конца; блокировка (утеряна, украдена,
 * скомпрометирована, по просьбе) — новая карта через несколько дней. Старые карты, истёкшие задолго до окна, не пишутся.
 */
public final class Cards implements Behavior {
    /** Сколько лет действует карта: «Мир» — 5, остальные — 3–4. */
    static int years(String scheme, Rng r) {
        return scheme.equals("mir") ? 5 : 3 + r.nextInt(2);
    }

    @Override
    public String name() {
        return "cards";
    }

    @Override
    public void open(ClientLife c, Plan p) {
        Client cl = c.client;
        Rng r = c.rng("behave.cards");
        Plan.Acc current = p.account("current", c.bank.currency(), cl.joined, cl.left);
        double savingsShare = c.bank.home() ? 0.35 : 0.25;
        if ("primary".equals(cl.role)) savingsShare += 0.1;
        if (r.chance(savingsShare)) {
            LocalDate opened = cl.joined.plusDays(r.nextInt(400));
            if (cl.left == null || opened.isBefore(cl.left.minusDays(30))) {
                p.account("savings", c.bank.currency(), opened, cl.left);
            }
        }
        String scheme = scheme(c, r);
        LocalDate horizon = c.toExclusive();
        LocalDate oldest = c.period().from().minusYears(1);
        LocalDate issued = cl.joined;
        Plan.Card prev = null;
        int guard = 0;
        while (issued.isBefore(horizon) && guard++ < 20) {
            LocalDate expires = YearMonth.from(issued.plusYears(years(scheme, r))).atEndOfMonth();
            Long blockedAt = null;
            String reason = null;
            // блокировка — только в окне, ≈ 4 % карт в год
            LocalDate winFrom = issued.isAfter(c.period().from()) ? issued : c.period().from();
            LocalDate winTo = expires.isBefore(horizon) ? expires : horizon;
            if (winFrom.isBefore(winTo)) {
                double years = (winTo.toEpochDay() - winFrom.toEpochDay()) / 365.0;
                if (r.chance(0.04 * years)) {
                    LocalDate d = winFrom.plusDays(r.nextInt((int) Math.max(1, winTo.toEpochDay() - winFrom.toEpochDay())));
                    blockedAt = c.at(d, 8 + r.nextInt(14), r.nextInt(60), r.nextInt(60));
                    reason = pick(r, new String[]{"lost", "stolen", "compromised", "client_request"},
                            new double[]{40, 12, 33, 15});
                }
            }
            boolean write = !expires.isBefore(oldest);
            Plan.Card card = null;
            if (write) {
                card = p.card(current, scheme, pan(scheme, r), false, issued, expires, prev, blockedAt, reason);
            }
            if (blockedAt != null) {
                issued = c.day(blockedAt).plusDays(1 + r.nextInt(6));
            } else {
                issued = expires.minusDays(15 + r.nextInt(12));
            }
            if (card != null) prev = card;
        }
        // виртуальная карта для онлайна: у молодых — чаще
        int age = c.period().from().getYear() - cl.birthDate.getYear();
        double virtualShare = age < 35 ? 0.4 : age < 55 ? 0.25 : 0.1;
        if (r.chance(virtualShare)) {
            LocalDate from = cl.joined.isAfter(c.period().from().minusYears(2)) ? cl.joined : c.period().from().minusYears(2);
            LocalDate v = from.plusDays(r.nextInt(500));
            if (v.isBefore(horizon)) {
                LocalDate exp = YearMonth.from(v.plusYears(3)).atEndOfMonth();
                p.card(current, scheme, pan(scheme, r), true, v, exp, null, null, null);
            }
        }
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        // карты — только в фазе open
    }

    static String scheme(ClientLife c, Rng r) {
        List<String> s = c.bank.schemes();
        if (s.size() == 1) return s.getFirst();
        if (s.getFirst().equals("unionpay")) return pick(r, s.toArray(new String[0]), new double[]{60, 25, 15});
        double[] w = new double[s.size()];
        w[0] = 60;
        for (int i = 1; i < w.length; i++) w[i] = 40.0 / (w.length - 1);
        return pick(r, s.toArray(new String[0]), w);
    }

    /** Маска номера: первые четыре цифры — диапазон системы, последние четыре — случайные. */
    static String pan(String scheme, Rng r) {
        String bin = switch (scheme) {
            case "mir" -> "220" + r.nextInt(5);
            case "visa" -> "4" + (100 + r.nextInt(900));
            case "mastercard" -> "5" + (1 + r.nextInt(5)) + (10 + r.nextInt(90));
            case "unionpay" -> "62" + (10 + r.nextInt(90));
            default -> throw new IllegalArgumentException("система " + scheme);
        };
        return bin + " **** **** " + String.format("%04d", r.nextInt(10_000));
    }

    static String pick(Rng r, String[] v, double[] w) {
        return v[r.weighted(w)];
    }
}
