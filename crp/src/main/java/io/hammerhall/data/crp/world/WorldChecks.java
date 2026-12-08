package io.hammerhall.data.crp.world;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Самопроверки справочников и индекса: у каждой пары шаг × лот — целое число единиц котируемого (сумма сделки точна);
 * шкала комиссий растёт по объёму и падает по ставке; заложенные эпизоды индекса — на месте: «застывший» индекс —
 * четыре точки подряд без движения у всех активов, отрыв USDT — ниже 0,97 не меньше двух часов.
 */
final class WorldChecks {
    private WorldChecks() {
    }

    static void run(GenContext ctx, World w, CheckReport report) {
        List<String> bad = new ArrayList<>();
        for (Defs.Market m : w.markets) {
            long prod = Math.multiplyExact(m.tick(), m.lot());
            if (prod % Defs.asset(m.base()).unit() != 0 || m.k() < 1) bad.add(m.symbol() + ": шаг × лот не кратен единице");
            if (m.openPrice() % m.tick() != 0) bad.add(m.symbol() + ": цена отсчёта не кратна шагу");
        }
        report.expectNone("пары: сумма сделки = цена × кол-во точно (шаг × лот)", bad, "все " + w.markets.size());
        List<String> fees = new ArrayList<>();
        for (java.time.LocalDate d : List.of(Defs.START, Defs.LICENSE)) {
            Defs.Fee[] f = Defs.feesOn(d);
            for (int i = 1; i < Defs.TIER_MM; i++) {
                if (f[i].minVolumeKop() <= f[i - 1].minVolumeKop() || f[i].takerPpm() > f[i - 1].takerPpm()) fees.add(d + " " + Defs.TIERS[i]);
            }
        }
        report.expectNone("комиссии: уровень выше — объём больше, ставка не выше", fees, "шкала монотонна");
        int k = (int) ((PriceModel.STALE_AT - w.start) / PriceModel.STEP);
        boolean stale = true;
        for (int a = 1; a < Defs.ASSETS; a++) {
            if (w.usd[a][k] == 0) continue;
            for (int i = 0; i < PriceModel.STALE_POINTS; i++) stale &= w.usd[a][k + i] == w.usd[a][k - 1];
        }
        report.expect("заложено: индекс «застыл» на 20 минут", stale, "эпизод " + PriceModel.STALE_AT);
        int d0 = (int) ((PriceModel.DEPEG_AT - w.start) / PriceModel.STEP);
        int below = 0;
        for (int i = 0; i < PriceModel.DEPEG_POINTS; i++) if (w.usd[Defs.USDT][d0 + i] < 97_000_000L) below++;
        report.expect("заложено: USDT ниже 0,97 не меньше двух часов", below >= 24, "точек ниже 0,97: " + below);
        if (ctx.planted().count("stale_index") == 0) report.fail("заложено: stale_index", "нет ключа");
    }
}
