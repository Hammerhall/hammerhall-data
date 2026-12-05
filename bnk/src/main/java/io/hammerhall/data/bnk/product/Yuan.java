package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.Behavior;
import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.life.Plan;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * Юани у «Драупнира» (≈ 4 % клиентов): счёт {@code fx} в CNY. Покупка и продажа юаней — перевод вида {@code fx} между
 * своими счетами: движок пересчитывает сумму по курсу дня набора ({@code fx_rates}), спред банка
 * ({@link SavingsRates#FX_SPREAD_PCT}) — комиссией отправителя ({@code transfers.fee}). Малой долей — переводы в юанях
 * клиентам китайского банка набора по SWIFT. Перед закрытием счёта юани продаются.
 */
public final class Yuan implements Behavior {
    static final double SHARE = 0.04;
    static final int CHINA_BANK = 9;

    @Override
    public String name() {
        return "yuan";
    }

    static LocalDate opening(ClientLife c, Plan.Acc main) {
        if (!c.bank.home()) return null;
        Rng r = c.rng("yuan.open");
        if (!r.chance(SHARE)) return null;
        LocalDate to = c.toExclusive();
        if (main.closed() != null && main.closed().isBefore(to)) to = main.closed();
        long span = to.toEpochDay() - c.from().toEpochDay() - 45;
        if (span <= 1) return null;
        return c.from().plusDays(r.nextInt((int) span));
    }

    @Override
    public void open(ClientLife c, Plan p) {
        Plan.Acc main = p.main();
        if (main == null) return;
        LocalDate d = opening(c, main);
        if (d != null) p.account("fx", "CNY", d, main.closed());
    }

    static long fee(long amount, String currency) {
        return SavingsRates.units(amount * SavingsRates.FX_SPREAD_PCT / 100.0, currency);
    }

    @Override
    public void check(io.hammerhall.data.core.gen.GenContext ctx, io.hammerhall.data.core.check.CheckReport report) {
        SavingsChecks.yuan(ctx, report);
    }

    @Override
    public void plan(ClientLife c, Plan p) {
        Plan.Acc main = p.main();
        if (main == null) return;
        LocalDate d0 = opening(c, main);
        if (d0 == null) return;
        Plan.Acc fx = null;
        for (Plan.Acc a : p.accounts()) if (a.kind().equals("fx") && a.currency().equals("CNY") && a.opened().equals(d0)) fx = a;
        if (fx == null) return;
        final Plan.Acc cny = fx;
        LocalDate end = c.toExclusive();
        if (cny.closed() != null && cny.closed().isBefore(end)) end = cny.closed();
        long reserve = Math.max(c.client.salary / 2, 10_000_00L);
        Rng r = c.rng("yuan.habit");
        double buyChance = 0.25 + 0.3 * r.nextDouble();
        boolean sender = r.chance(0.3);
        // первая покупка — в день открытия
        LocalDate first = d0;
        for (YearMonth m = YearMonth.from(d0); !m.atDay(1).isAfter(end.minusDays(1)); m = m.plusMonths(1)) {
            Rng mr = c.rng("yuan.month", m.atDay(1));
            LocalDate day = m.equals(YearMonth.from(d0)) ? first
                    : m.atDay(1 + mr.nextInt(m.lengthOfMonth()));
            if (!day.isBefore(d0) && day.isBefore(end) && (day.equals(first) || mr.chance(buyChance))) {
                double share = 0.1 + 0.3 * mr.nextDouble();
                p.dynamic(c.at(day, 10 + mr.nextInt(10), mr.nextInt(60), mr.nextInt(60)), (v, pl) -> {
                    long surplus = v.balance(main) - reserve;
                    long amt = Math.min(300_000_00L, Math.round(surplus * share / 100_00.0) * 100_00L);
                    if (amt >= 5_000_00L) {
                        long f = fee(amt, "RUB");
                        pl.self(v.at(), main, cny, amt, "internal", "fx", f, null);
                    }
                });
            }
            LocalDate sd = m.atDay(1 + mr.nextInt(m.lengthOfMonth()));
            if (!sd.isBefore(d0.plusDays(7)) && sd.isBefore(end) && mr.chance(0.1)) {
                double part = 0.3 + 0.7 * mr.nextDouble();
                p.dynamic(c.at(sd, 11 + mr.nextInt(8), mr.nextInt(60), mr.nextInt(60)), (v, pl) -> {
                    long bal = v.balance(cny);
                    long amt = Math.round(bal * part / (1 + SavingsRates.FX_SPREAD_PCT / 100));
                    while (amt > 0 && amt + fee(amt, "CNY") > bal) amt--;
                    if (amt >= 100_00L) pl.self(v.at(), cny, main, amt, "internal", "fx", fee(amt, "CNY"), null);
                });
            }
            LocalDate td = m.atDay(1 + mr.nextInt(m.lengthOfMonth()));
            if (sender && !td.isBefore(d0.plusDays(3)) && td.isBefore(end) && mr.chance(0.15)) {
                double part = 0.2 + 0.5 * mr.nextDouble();
                p.dynamic(c.at(td, 9 + mr.nextInt(10), mr.nextInt(60), mr.nextInt(60)), (v, pl) -> {
                    long amt = Math.round(v.balance(cny) * part / 100.0) * 100;
                    if (amt < 500_00L) return;
                    int peer = c.peer(c.rng("yuan.peer", c.day(v.at())), CHINA_BANK);
                    if (peer >= 0) pl.transferToPeer(v.at(), cny, peer, amt, "p2p", "swift", null);
                });
            }
        }
        // закрытие — юани обратно в рубли
        if (cny.closed() != null && !cny.closed().isAfter(c.toExclusive()) && cny.closed().isAfter(d0.plusDays(1))) {
            p.dynamic(c.at(cny.closed().minusDays(1), 12, 30, 0), (v, pl) -> {
                long bal = v.balance(cny);
                long amt = Math.round(bal / (1 + SavingsRates.FX_SPREAD_PCT / 100));
                while (amt > 0 && amt + fee(amt, "CNY") > bal) amt--;
                if (amt > 0) pl.self(v.at(), cny, main, amt, "internal", "fx", fee(amt, "CNY"), null);
            });
        }
    }
}
