package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.people.People;
import io.hammerhall.data.gam.world.World;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Честная игра: сигналы античита (у читеров — сильные, у прочих — слабый шум), жалобы после матча (по поведению: прицел,
 * смурф, ушедший, токсичный, вредитель; ложные — на сильных игроков), санкции — точечно по жалобам за 7 дней
 * (предупреждение и немота за токсичность, запрет рейтинговых за уходы, временная блокировка за жалобы на читерство —
 * у невиновных её снимают по обжалованию) и волнами раз в 18 дней (пойманные сигналом читеры и фермы — навсегда, не
 * раньше 3 дней после сигнала); блокировка платежей — за оспоренный платёж после траты рун.
 */
final class Fair {
    static final String[] REASONS = {"cheating", "toxicity", "afk", "griefing", "smurf"};
    static final long WAVE_EVERY = 18L * World.DAY;
    private final Engine e;
    private final People p;
    final long[] banUntil, rankedUntil, flagged, permAt;
    private final byte[] warned;
    private final Map<Long, long[]> recent = new HashMap<>();
    private final RandomStreams.Stream sReport, sDetect, sSanction;
    int waves;
    long reports, detections, sanctions, falseBans;

    Fair(Engine e) {
        this.e = e;
        this.p = e.p;
        banUntil = new long[e.n];
        rankedUntil = new long[e.n];
        flagged = new long[e.n];
        permAt = new long[e.n];
        warned = new byte[e.n];
        sReport = e.rs.stream("play.fair.report");
        sDetect = e.rs.stream("play.fair.detect");
        sSanction = e.rs.stream("play.fair.sanction");
    }

    boolean banned(int i, long t) {
        return t < banUntil[i];
    }

    boolean rankedBanned(int i, long t) {
        return t < rankedUntil[i];
    }

    boolean permBanned(int i, long t) {
        return permAt[i] != 0 && permAt[i] <= t;
    }

    void scheduleWaves() {
        int n = 0;
        for (long t = e.start + 13L * World.DAY + 10 * 3600; t < e.now; t += WAVE_EVERY) e.q.push(t, Engine.WAVE, 1, ++n);
    }

    // ---------------------------------------------------------------- сигналы и жалобы

    /** Сигналы по матчу — в момент конца матча (запуск сигнала уже знает статистику). */
    void onMatch(long start, long end, Matches.Live lv, int[] kills, int[] acc, int[] heads) {
        lv.kills = kills;
    }

    void afterMatch(long t, Matches.Live lv) throws IOException {
        int n = lv.players.length;
        // сигналы
        for (int k = 0; k < n; k++) {
            int i = lv.players[k];
            if (i < 0) continue;
            Rng r = sDetect.at(lv.id, k);
            byte role = p.planted[i];
            if (role == People.AIMBOT_CAUGHT && r.chance(0.3)) {
                detect(t, i, lv.id, r.chance(0.6) ? "aim_snap" : "impossible_stat", 700 + r.nextInt(301));
            } else if (role == People.AIMBOT_FREE && r.chance(0.05)) {
                detect(t, i, lv.id, "aim_snap", 150 + r.nextInt(300));
            } else if (role == People.BOT_FARM && r.chance(0.25)) {
                detect(t, i, lv.id, "bot_pattern", 650 + r.nextInt(301));
            } else if (r.chance(0.003)) {
                String[] sig = {"aim_snap", "macro", "speed", "impossible_stat"};
                int strength = 50 + r.nextInt(451);
                detect(t, i, lv.id, sig[r.nextInt(sig.length)], strength);
                // самый сильный шум у честного игрока — точечная блокировка, снятая по обжалованию
                if (strength >= 498 && role == People.NONE && !banned(i, t)) falseBan(t, i, r);
            }
        }
        // жалобы
        int at = 0;
        for (int a = 0; a < n; a++) {
            int from = lv.players[a];
            if (from < 0 || lv.leaver[a]) continue;
            Rng r = sReport.at(lv.id, a);
            for (int b = 0; b < n; b++) {
                int to = lv.players[b];
                if (to < 0 || b == a) continue;
                boolean opp = lv.teams[a] != lv.teams[b];
                byte role = p.planted[to];
                String reason = null;
                if (opp && (role == People.AIMBOT_CAUGHT || role == People.AIMBOT_FREE) && r.chance(0.2)) reason = "cheating";
                else if (opp && role == People.SMURF && e.matchesPlayed[to] < 25 && r.chance(0.08)) reason = "smurf";
                else if (!opp && lv.leaver[b] && r.chance(0.3)) reason = "afk";
                else if (p.toxic[to] && r.chance(0.035)) reason = "toxicity";
                else if (!opp && r.chance(0.002)) reason = "griefing";
                else if (opp && lv.kills != null && lv.kills[b] >= (lv.mode == Engine.DUEL ? 2 : 15) && r.chance(0.01)) reason = "cheating";
                if (reason == null) continue;
                long when = t + 5 + (at++ % 120);
                if (when >= e.now) continue;
                long id = e.out.reportId++;
                e.out.reports.add(id, from + 1, to + 1, lv.id, reason, when);
                e.checks.after("reports", when);
                reports++;
                onReport(when, to, reason);
            }
        }
    }

    private void detect(long t, int i, long match, String signal, int strength) throws IOException {
        long id = e.out.detectionId++;
        e.out.detections.add(id, i + 1, match == 0 ? null : match, signal, (short) strength, t);
        detections++;
        if (strength >= 700 && flagged[i] == 0) flagged[i] = t;
    }

    void impossibleTravel(long t, int i) throws IOException {
        Rng r = sDetect.at(i + 1, t);
        detect(t, i, 0, "impossible_travel", 800 + r.nextInt(201));
    }

    /** Жалобы за 7 дней по причине (до 5 последних моментов). */
    private int count(int i, int reason, long t) {
        long[] a = recent.computeIfAbsent(((long) i << 3) | reason, k -> new long[5]);
        System.arraycopy(a, 0, a, 1, 4);
        a[0] = t;
        int c = 0;
        for (long x : a) if (x != 0 && t - x < 7L * World.DAY) c++;
        return c;
    }

    private void clear(int i, int reason) {
        recent.remove(((long) i << 3) | reason);
    }

    private void onReport(long t, int i, String reason) throws IOException {
        int code = java.util.Arrays.asList(REASONS).indexOf(reason);
        int c = count(i, code, t);
        Rng r = sSanction.at(i + 1, t);
        switch (reason) {
            case "toxicity" -> {
                if (c >= 3) {
                    clear(i, code);
                    if (warned[i] == 0) {
                        warned[i] = 1;
                        issue(t, i, "warning", "toxicity", null, 0, 0, 0);
                    } else {
                        issue(t, i, "chat_mute", "toxicity", null, t + (warned[i]++ == 1 ? 24 : 72) * 3600L, 0, 0);
                    }
                }
            }
            case "afk" -> {
                if (c >= 3) {
                    clear(i, code);
                    issue(t, i, "ranked_ban", "afk", null, t + 24 * 3600L, 0, 0);
                }
            }
            case "smurf" -> {
                if (c >= 4) {
                    clear(i, code);
                    issue(t, i, "warning", "smurf", null, 0, 0, 0);
                }
            }
            case "cheating" -> {
                if (c >= 5 && !permBanned(i, t) && !banned(i, t)) {
                    clear(i, code);
                    boolean cheater = p.planted[i] == People.AIMBOT_CAUGHT || p.planted[i] == People.AIMBOT_FREE;
                    long until = t + 7L * World.DAY, appealed = 0, revoked = 0;
                    if (!cheater) {
                        appealed = t + (1 + r.nextInt(3)) * (long) World.DAY + r.nextInt(World.DAY);
                        revoked = appealed + (1 + r.nextInt(5)) * (long) World.DAY + r.nextInt(World.DAY);
                        if (appealed >= e.now) appealed = 0;
                        if (revoked >= e.now || appealed == 0) revoked = 0;
                    }
                    long id = issue(t, i, "temp_ban", "cheating", null, until, appealed, revoked);
                    if (revoked != 0) {
                        e.ctx.planted().add("false_ban", id);
                        falseBans++;
                    }
                }
            }
            default -> {
            }
        }
    }

    private void falseBan(long t, int i, Rng r) throws IOException {
        long appealed = t + (1 + r.nextInt(3)) * (long) World.DAY + r.nextInt(World.DAY);
        long revoked = appealed + (1 + r.nextInt(5)) * (long) World.DAY + r.nextInt(World.DAY);
        if (revoked >= e.now) return;
        long id = issue(t, i, "temp_ban", "cheating", null, t + 7L * World.DAY, appealed, revoked);
        e.ctx.planted().add("false_ban", id);
        falseBans++;
    }

    /** Санкция: строка и действие (блокировка — конец сессии, в матче — после матча). */
    long issue(long t, int i, String kind, String reason, Integer wave, long until, long appealed, long revoked) throws IOException {
        long id = e.out.sanctionId++;
        e.out.sanctions.add(id, i + 1, kind, reason, wave == null ? null : (short) (int) wave, t, until == 0 ? null : until,
                appealed == 0 ? null : appealed, revoked == 0 ? null : revoked);
        sanctions++;
        switch (kind) {
            case "temp_ban" -> banUntil[i] = Math.max(banUntil[i], revoked != 0 ? revoked : until);
            case "perm_ban" -> {
                banUntil[i] = Long.MAX_VALUE;
                permAt[i] = t;
            }
            case "ranked_ban" -> rankedUntil[i] = Math.max(rankedUntil[i], until);
            default -> {
            }
        }
        if ((kind.equals("temp_ban") || kind.equals("perm_ban")) && e.state[i] != Engine.OFFLINE) {
            if (e.state[i] == Engine.IN_MATCH) e.logout(t, i, "ban");
            else e.endSession(t, i, "ban");
        }
        return id;
    }

    // ---------------------------------------------------------------- волны и прочее

    void wave(long t, int n) throws IOException {
        waves = n;
        List<Integer> ban = new ArrayList<>();
        for (int i = 0; i < e.n; i++) {
            if (flagged[i] > 0 && flagged[i] <= t - 3L * World.DAY && permAt[i] == 0) ban.add(i);
        }
        for (int i : ban) issue(t, i, "perm_ban", p.planted[i] == People.BOT_FARM ? "botting" : "cheating", n, 0, 0, 0);
        e.checks.wave(n, ban.size());
    }

    /** Мошенник подарил руны: точечная блокировка через 1–5 дней. */
    void fraudFlag(long t, int i) {
        if (flagged[i] != 0) return;
        flagged[i] = -1;
        e.q.push(t + (1 + sSanction.at(i + 1, 1).nextInt(5)) * (long) World.DAY, Engine.FRAUD_BAN, 1, i);
    }

    void fraudBan(long t, int i) throws IOException {
        if (permAt[i] == 0) issue(t, i, "perm_ban", "fraud", null, 0, 0, 0);
    }

    void paymentLock(long t, int i) throws IOException {
        issue(t, i, "payment_lock", "chargeback", null, 0, 0, 0);
    }
}
