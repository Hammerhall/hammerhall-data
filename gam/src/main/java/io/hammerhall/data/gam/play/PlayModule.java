package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.gam.people.People;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Модуль {@code play}: прогон по времени ({@link Engine}) — сессии, группы, заявки, матчи, участия, сезонный рейтинг;
 * экономика в тех же сутках (покупки, журнал, инвентарь, «Сага», награды подписчикам); честная игра (жалобы, сигналы,
 * санкции); в конце — устройства (первый и последний вход). Проверки — {@link Checks}.
 */
public final class PlayModule implements Module {
    public static final String NAME = "play";
    static final Key<Engine> ENGINE = Key.of("gam.play.engine");
    static final Key<List<Object[]>> PLATFORMS = Key.of("gam.play.platforms");
    /** Итоги прогона для манифеста. */
    public static final Key<Map<String, Object>> SUMMARY = Key.of("gam.play.summary");

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("world", "people");
    }

    @Override
    public List<String> tables() {
        return List.of("platforms", "perk_claims", "sessions", "party_members", "tickets", "matches", "participants",
                "season_ratings", "purchases", "ledger", "inventory", "saga_progress", "reports", "detections", "sanctions");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Engine e = new Engine(ctx);
        e.run();
        // устройства: использованные в окне или до него (основное — с создания учётной записи)
        People p = e.p;
        TableSink sink = ctx.streamSink("platforms");
        List<Object[]> rows = new ArrayList<>();
        int id = 0;
        for (int i = 0; i < p.n; i++) {
            for (int d = p.devStart[i]; d < p.devStart[i + 1]; d++) {
                boolean pre = p.devFrom[d] < e.start;
                if (e.devFirst[d] == 0 && !pre) continue;
                long first = e.devFirst[d] == 0 ? p.devFrom[d] : pre ? Math.min(p.devFrom[d], e.devFirst[d]) : e.devFirst[d];
                long last = e.devLast[d] == 0 ? first : Math.max(first, e.devLast[d]);
                Object[] row = {++id, i + 1, Engine.PLATFORMS[p.devPlatform[d]], hex(p.devFingerprint[d]), first, last};
                sink.add(row);
                if (p.devPlatform[d] == 3) rows.add(row);
            }
        }
        ctx.close("platforms");
        ctx.put(ENGINE, e);
        ctx.put(PLATFORMS, rows);
        Map<String, Object> sum = new LinkedHashMap<>();
        sum.put("recorded_duels", (long) e.mt.recorded.size());
        ctx.put(SUMMARY, sum);
        ctx.log("play: матчей " + (e.mt.matchSeq - 1) + ", сессий " + (e.sessionSeq - 1) + ", заявок " + (e.mm.ticketSeq - 1)
                + ", групп " + (e.partySeq - 1) + ", строк журнала " + (e.eco.ledgerSeq - 1) + ", инвентаря " + (e.eco.invSeq - 1)
                + ", покупок «Саги» " + e.eco.sagaBuys + ", витрины " + e.eco.shopBuys + ", жалоб " + e.fair.reports
                + ", сигналов " + e.fair.detections + ", санкций " + e.fair.sanctions + ", ложных блокировок " + e.fair.falseBans
                + ", волн " + e.fair.waves + ", сбоев запуска " + e.mt.stuck + ", записей поединков " + e.mt.recorded.size());
    }

    static String hex(long v) {
        return HexFormat.of().toHexDigits(v);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Engine e = ctx.get(ENGINE);
        e.checks.report(report, ctx.get(PLATFORMS));
        Map<String, Long> planted = ctx.planted().counts();
        List<String> missing = new ArrayList<>();
        for (String code : List.of("aimbot", "false_ban", "smurf", "account_sharing", "win_trading", "bot_farm", "double_charge",
                "double_grant", "chargeback_after_spend", "gift_fraud", "clock_drift", "stuck_ticket")) {
            if (planted.getOrDefault(code, 0L) == 0) missing.add(code);
        }
        report.expect("play: заложенное есть — все 12 кодов спецификации", missing.isEmpty(),
                missing.isEmpty() ? "кодов 12" : "нет: " + missing);
    }
}
