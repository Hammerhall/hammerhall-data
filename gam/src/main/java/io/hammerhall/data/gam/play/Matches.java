package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.people.People;
import io.hammerhall.data.gam.replay.Duel;
import io.hammerhall.data.gam.replay.ReplayModule;
import io.hammerhall.data.gam.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Матчи: запуск на сервере региона, состав, герои, исход (сила команд — навык, сила героев, группа друзей +30, пинг
 * больше 100 мс −21, ушедшие), счёт и длительность, статистика участий, рейтинг Glicko-2 (ranked, duel), награды
 * (задания дня, опыт «Саги»), записи поединков (исход — из записи), прерывание инцидентом; итоги сезона.
 */
final class Matches {
    private final Engine e;
    private final World w;
    private final People p;
    long matchSeq = 1;
    final double[][] rating, rd, vol;
    final int[][] ratedDay;
    final byte[][] ratedSeason;
    // итоги сезона по режимам
    final byte[][] statSeason, peakDiv, lastRegion;
    final short[][] placement;
    final int[][] statMatches;
    final long[][] statLast;
    // задания дня
    final int[] questDay, winDay;
    private final int[] serverLoad;
    private final Map<Long, Live> live = new HashMap<>();
    private final Map<Integer, Integer> tradeCount = new HashMap<>();
    private final RandomStreams.Stream sMatch, sHero;
    final List<ReplayModule.Spec> recorded = new ArrayList<>();
    private final long[] recordSlots;
    private int nextRecordSlot;
    private final long[] stuckAt;
    private int nextStuck;
    private final int[][] clanMembers;
    long stuck;

    /** Идущий матч: кто, до каких пор, награды. */
    static final class Live {
        long id;
        int server, mode, region;
        long end;
        boolean aborted, written;
        int[] players;
        int[] teams;
        boolean[] leaver;
        int[] silver, xp;
        String[] result;
        int eventId;
        int[] kills;
        List<Matchmaker.Ticket> tickets;
    }

    Matches(Engine e) {
        this.e = e;
        this.w = e.w;
        this.p = e.p;
        int n = e.n;
        rating = new double[2][n];
        rd = new double[2][n];
        vol = new double[2][n];
        ratedDay = new int[2][n];
        ratedSeason = new byte[2][n];
        statSeason = new byte[2][n];
        peakDiv = new byte[2][n];
        lastRegion = new byte[2][n];
        placement = new short[2][n];
        statMatches = new int[2][n];
        statLast = new long[2][n];
        for (int m = 0; m < 2; m++) {
            java.util.Arrays.fill(rating[m], Glicko.R0);
            java.util.Arrays.fill(rd[m], Glicko.RD0);
            java.util.Arrays.fill(vol[m], Glicko.VOL0);
            java.util.Arrays.fill(ratedDay[m], Integer.MIN_VALUE);
            java.util.Arrays.fill(peakDiv[m], (byte) -1);
        }
        questDay = new int[n];
        winDay = new int[n];
        serverLoad = new int[w.servers.size()];
        sMatch = e.rs.stream("play.match");
        sHero = e.rs.stream("play.hero");
        int records = e.scale >= 1 ? 1000 : e.scale >= 0.1 ? 100 : 20;
        recordSlots = new long[records + 1];
        for (int k = 0; k <= records; k++) recordSlots[k] = e.start + (e.now - e.start) * k / records;
        stuckAt = new long[7];
        for (int k = 0; k < 7; k++) stuckAt[k] = e.start + (e.now - e.start) * (k + 1) / 8;
        // члены кланов
        Map<Integer, List<Integer>> cm = new HashMap<>();
        int maxClan = 0;
        for (int i = 0; i < n; i++) {
            if (p.clan[i] != 0) {
                cm.computeIfAbsent(p.clan[i], k -> new ArrayList<>()).add(i);
                maxClan = Math.max(maxClan, p.clan[i]);
            }
        }
        clanMembers = new int[maxClan + 1][];
        for (Map.Entry<Integer, List<Integer>> x : cm.entrySet()) {
            clanMembers[x.getKey()] = x.getValue().stream().mapToInt(Integer::intValue).toArray();
        }
    }

    // ---------------------------------------------------------------- рейтинг

    /** Состояние на начало окна у игравших до окна: рейтинг по навыку, RD — по давности последней игры. */
    void initRating(int i, Rng r, long lastLocalDay, int days) {
        if (lastLocalDay < 0 || e.matchesPlayed[i] < 10) return;
        for (int m = 0; m < 2; m++) {
            if (m == 1 && !r.chance(0.6)) continue;
            double s = effSkill(i, World.epoch(LocalDate.ofEpochDay(lastLocalDay)));
            rating[m][i] = Glicko.round2(Math.max(900, Math.min(2300, 1500 + 0.9 * (s - 1450) + r.gaussian() * 40)));
            rd[m][i] = Glicko.round2(Math.min(350, 55 + 600.0 / Math.sqrt(Math.max(1, days))));
            ratedDay[m][i] = (int) lastLocalDay;
            ratedSeason[m][i] = 4;
        }
    }

    /** Рейтинг подбора: поединок — свой, прочие — рейтинг ranked. */
    double mmr(int i, int mode) {
        return rating[mode == Engine.DUEL ? 1 : 0][i];
    }

    /** Рейтинг, RD, волатильность до матча (рост RD за простой, сбросы сезонов); не меняет состояние. */
    double[] before(int m, int i, long t) {
        double r = rating[m][i], d = rd[m][i], v = vol[m][i];
        if (ratedDay[m][i] == Integer.MIN_VALUE) return new double[]{r, d, v};
        int day = (int) Math.floorDiv(t, World.DAY);
        long idle = day - ratedDay[m][i] - 1L;
        if (idle > 0) d = Glicko.idle(d, v, idle);
        int s = w.seasonAt(t);
        for (int k = ratedSeason[m][i] + 1; k <= s; k++) {
            r = Glicko.resetRating(r, w.seasonK[k - 1]);
            d = Glicko.resetRd(d);
        }
        return new double[]{r, d, v};
    }

    // ---------------------------------------------------------------- навык и сила

    /** Навык: база + рост с опытом − спад после перерыва; читер с прицелом +350. */
    double effSkill(int i, long t) {
        double s = p.skill[i] + p.growth[i] * (1 - Math.exp(-e.matchesPlayed[i] / 40.0));
        long off = e.lastMatchEnd[i] == 0 ? 0 : (t - e.lastMatchEnd[i]) / World.DAY;
        if (off > 0) s -= 100 * (1 - Math.exp(-off / 45.0));
        if (p.planted[i] == People.AIMBOT_CAUGHT || p.planted[i] == People.AIMBOT_FREE) s += 350;
        return s;
    }

    static final double BOT_SKILL = 1150;

    /** Можно ли запустить матч сейчас: нет инцидента (и он не начнётся за время загрузки), окно работ — не скоро. */
    boolean canStart(long t, int region, int mode) {
        if (w.incidentAt(region, t) != null || w.incidentStarting(region, t - 1, t + 5) != null) return false;
        return t + maxDuration(mode) + 60 < w.nextMaintenance(t);
    }

    static long maxDuration(int mode) {
        return switch (mode) {
            case Engine.DUEL -> 5 * 60;
            case Engine.EVENT -> 20 * 60;
            default -> 35 * 60;
        };
    }

    /** Сервер с наименьшим числом идущих матчей (есть места); поровну — по хешу матча и сервера. */
    private int allocate(int region, long t) {
        int best = -1;
        long bestHash = 0;
        long key = matchSeq;
        for (int k : w.serversByRegion[region]) {
            World.Server s = w.servers.get(k);
            if (s.open() > t || s.close() <= t || serverLoad[k] >= s.slots()) continue;
            long h = sMatch.at(key, k).nextLong();
            if (best < 0 || serverLoad[k] < serverLoad[best] || (serverLoad[k] == serverLoad[best] && h < bestHash)) {
                best = k;
                bestHash = h;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- запуск матча

    /** Матч по составу из подбора; {@code false} — запустить нельзя (нет сервера). */
    boolean form(long t, Matchmaker.Ticket anchor, List<Matchmaker.Ticket> chosen, List<Integer> teams, int bots) throws IOException {
        int mode = anchor.mode, region = anchor.region;
        // заложено: сбой запуска поединка — заявки matched без матча
        if (mode == Engine.DUEL && nextStuck < stuckAt.length && t >= stuckAt[nextStuck]) {
            nextStuck++;
            stuck++;
            for (Matchmaker.Ticket x : chosen) {
                e.ctx.planted().add("stuck_ticket", x.id);
                e.mm.resolve(t, x, "matched", 0, true);
            }
            return true;
        }
        int server = allocate(region, t);
        if (server < 0) return false;
        // состав: группы целиком; у одиночек без ботов — «змейкой» по рейтингу
        List<int[]> slots = new ArrayList<>(); // игрок (−1 — бот), команда, заявка-индекс, член
        boolean allSolo = bots == 0 && mode != Engine.DUEL;
        for (Matchmaker.Ticket x : chosen) allSolo &= x.members.length == 1;
        if (allSolo) {
            List<Integer> order = new ArrayList<>();
            for (int k = 0; k < chosen.size(); k++) order.add(k);
            order.sort((a, b) -> {
                int c = Double.compare(chosen.get(b).rating, chosen.get(a).rating);
                return c != 0 ? c : Long.compare(chosen.get(a).id, chosen.get(b).id);
            });
            int[] snake = {1, 2, 2, 1, 1, 2, 2, 1, 1, 2};
            for (int k = 0; k < order.size(); k++) teams.set(order.get(k), snake[k]);
        }
        for (int k = 0; k < chosen.size(); k++) {
            Matchmaker.Ticket x = chosen.get(k);
            for (int j = 0; j < x.members.length; j++) slots.add(new int[]{x.members[j], teams.get(k), k, j});
        }
        if (bots > 0) {
            int t1 = 0;
            for (int[] s : slots) if (s[1] == 1) t1++;
            for (int b = 0; b < bots; b++) {
                slots.add(new int[]{-1, t1 < 5 ? 1 : 2, -1, -1});
                if (t1 < 5) t1++;
            }
        }
        launch(t, mode, region, server, slots, chosen, bots);
        return true;
    }

    /** Своя комната клана: свободные соклановцы в том же регионе, команды поровну (по 2–5), без подбора и рейтинга. */
    boolean custom(long t, int host, Rng r) throws IOException {
        int c = e.p.clan[host];
        int[] ms = c < clanMembers.length ? clanMembers[c] : null;
        if (ms == null) return false;
        int rel = (int) (t - World.LAUNCH);
        List<Integer> free = new ArrayList<>();
        for (int m : ms) {
            if (m == host || e.state[m] != Engine.IDLE || e.party[m] != 0 || e.sessRegion[m] != e.sessRegion[host]) continue;
            if (p.clanJoin[m] > rel || p.clanLeave[m] <= rel || e.sessKind[m] == Engine.L_FARM) continue;
            free.add(m);
        }
        if (free.size() < 3) return false;
        int region = e.sessRegion[host];
        if (!canStart(t + 30, region, Engine.CUSTOM)) return false;
        int server = allocate(region, t + 30);
        if (server < 0) return false;
        r.shuffle(free);
        int total = Math.min(10, (free.size() + 1) / 2 * 2);
        List<int[]> slots = new ArrayList<>();
        slots.add(new int[]{host, 1, -1, -1});
        for (int k = 0; k < total - 1; k++) slots.add(new int[]{free.get(k), k % 2 == 0 ? 2 : 1, -1, -1});
        launch(t + 30, Engine.CUSTOM, region, server, slots, List.of(), 0);
        return true;
    }

    /** Новичок для правила ботов: учётная запись создана в окне и сыграла меньше 10 матчей. */
    boolean newbie(int i) {
        return p.created[i] >= e.start && e.matchesPlayed[i] < 10;
    }

    private void launch(long found, int mode, int region, int server, List<int[]> slots, List<Matchmaker.Ticket> tickets,
                        int bots) throws IOException {
        long id = matchSeq++;
        Rng r = sMatch.at(id);
        long start = found + 2 + r.nextInt(2);
        int season = w.seasonAt(start), patch = w.patchAt(start);
        int n = slots.size();
        // слоты по командам: 1, затем 2, внутри — по порядку заявок
        List<int[]> ord = new ArrayList<>();
        for (int team = 1; team <= 2; team++) for (int[] s : slots) if (s[1] == team) ord.add(s);
        int[] pl = new int[n], tm = new int[n], slot = new int[n], hero = new int[n], ping = new int[n];
        long[] tick = new long[n];
        int c1 = 0, c2 = 0;
        for (int k = 0; k < n; k++) {
            int[] s = ord.get(k);
            pl[k] = s[0];
            tm[k] = s[1];
            slot[k] = s[1] == 1 ? ++c1 : ++c2;
            tick[k] = s[2] >= 0 ? tickets.get(s[2]).id : 0;
            ping[k] = s[2] >= 0 ? tickets.get(s[2]).pings[s[3]] : pl[k] >= 0 ? e.mm.ping(pl[k], region, start) : 0;
        }
        // герои
        for (int k = 0; k < n; k++) hero[k] = pickHero(pl[k], start, id, k);
        // сила команд
        double[] eff = new double[n];
        for (int k = 0; k < n; k++) eff[k] = pl[k] < 0 ? BOT_SKILL : effSkill(pl[k], start);
        double[] force = new double[3];
        int[] cnt = new int[3];
        for (int k = 0; k < n; k++) {
            force[tm[k]] += eff[k];
            cnt[tm[k]]++;
        }
        for (int t = 1; t <= 2; t++) force[t] /= Math.max(1, cnt[t]);
        for (int k = 0; k < n; k++) {
            force[tm[k]] += w.heroForce(hero[k] - 1, start);
            if (pl[k] >= 0 && ping[k] > 100) force[tm[k]] -= 21;
        }
        for (int k = 0; k < tickets.size(); k++) {
            Matchmaker.Ticket x = tickets.get(k);
            if (x.members.length >= 2) {
                int team = 0;
                for (int[] s : slots) if (s[2] == k) team = s[1];
                force[team] += 30;
            }
        }
        // ушедшие
        boolean[] leaver = new boolean[n];
        double leaveP = switch (mode) {
            case Engine.RANKED -> 0.015;
            case Engine.CASUAL -> 0.03;
            case Engine.EVENT -> 0.02;
            case Engine.CUSTOM -> 0.005;
            default -> 0.0;
        };
        for (int k = 0; k < n; k++) {
            if (pl[k] >= 0 && r.chance(leaveP * (p.toxic[pl[k]] ? 2 : 1))) {
                leaver[k] = true;
                force[tm[k]] -= 60;
            }
        }
        // торговля победами: напарники в поединке побеждают по очереди
        boolean trade = mode == Engine.DUEL && pl[0] >= 0 && pl[1] >= 0 && p.planted[pl[0]] == People.WIN_TRADE
                && p.plantedWith[pl[0]] == pl[1];
        // запись поединка — первый поединок своего промежутка окна
        Duel.Result duel = null;
        if (mode == Engine.DUEL && !trade && nextRecordSlot < recordSlots.length - 1 && start >= recordSlots[nextRecordSlot]) {
            while (nextRecordSlot < recordSlots.length - 1 && start >= recordSlots[nextRecordSlot + 1]) nextRecordSlot++;
            nextRecordSlot++;
            duel = Duel.simulate(e.rs, id, eff[0] + w.heroForce(hero[0] - 1, start), eff[1] + w.heroForce(hero[1] - 1, start),
                    ping[0], ping[1]);
        }
        // исход
        int win = 1, need = mode == Engine.EVENT ? 5 : 7, s1 = 0, s2 = 0;
        long duration;
        boolean draw = false;
        double p1 = 1 / (1 + Math.pow(10, (force[2] - force[1]) / 400.0));
        int[] dKills = new int[2], dDamage = new int[2], dShots = new int[2], dHits = new int[2], dHeads = new int[2];
        if (duel != null) {
            s1 = duel.rounds1();
            s2 = duel.rounds2();
            draw = s1 == s2;
            win = s1 > s2 ? 1 : 2;
            duration = duel.durationSec();
            for (int k = 0; k < 2; k++) {
                dKills[k] = duel.kills()[k];
                dDamage[k] = duel.damage()[k];
                dShots[k] = duel.shots()[k];
                dHits[k] = duel.hits()[k];
                dHeads[k] = duel.heads()[k];
            }
        } else if (trade) {
            int pair = Math.min(pl[0], pl[1]);
            int c = tradeCount.merge(pair, 1, Integer::sum);
            boolean lowWins = c % 2 == 1;
            win = (pl[0] == pair) == lowWins ? 1 : 2;
            s1 = win == 1 ? 2 : r.nextInt(2);
            s2 = win == 2 ? 2 : r.nextInt(2);
            int rounds = s1 + s2;
            duration = rounds * (20L + r.nextInt(40)) + 3L * (rounds - 1);
            dKills[0] = s1;
            dKills[1] = s2;
        } else if (mode == Engine.DUEL) {
            long dur = 0;
            int rounds = 0;
            while (rounds < 3 && s1 < 2 && s2 < 2) {
                rounds++;
                if (r.chance(0.04)) {
                    dur += 90;
                } else if (r.nextDouble() < p1) {
                    s1++;
                    dur += 12 + r.nextInt(74);
                } else {
                    s2++;
                    dur += 12 + r.nextInt(74);
                }
            }
            draw = s1 == s2;
            win = s1 > s2 ? 1 : 2;
            duration = dur + 3L * (rounds - 1);
            dKills[0] = s1;
            dKills[1] = s2;
        } else {
            double q = Math.max(0.12, Math.min(0.5, 0.5 - Math.abs(p1 - 0.5) * 0.9));
            if (Math.abs(p1 - 0.5) < 0.12 && r.chance(0.04)) {
                draw = true;
                s1 = s2 = need - 1;
            } else {
                win = r.nextDouble() < p1 ? 1 : 2;
                int lose = 0, rounds = 0;
                while (rounds < 2 * need - 2 && lose < need - 1) {
                    if (r.chance(q)) lose++;
                    else if (r.chance(0.6)) break;
                    rounds++;
                }
                if (win == 1) {
                    s1 = need;
                    s2 = lose;
                } else {
                    s2 = need;
                    s1 = lose;
                }
            }
            int rounds = s1 + s2;
            long d = 90;
            for (int k = 0; k < rounds; k++) d += mode == Engine.EVENT ? 100 + r.nextInt(31) : 140 + r.nextInt(31);
            long lo = mode == Engine.EVENT ? 600 : 18 * 60, hi = mode == Engine.EVENT ? 1200 : 35 * 60;
            duration = Math.max(lo, Math.min(hi, d));
        }
        long end = start + duration;
        World.Incident inc = w.incidentStarting(region, start, end);
        boolean aborted = inc != null;
        if (aborted) end = inc.start();
        String[] res = new String[n];
        for (int k = 0; k < n; k++) {
            res[k] = aborted ? "aborted" : draw ? "draw" : tm[k] == win ? "win" : "loss";
            if (leaver[k] && !aborted) res[k] = "loss";
        }
        // ушедшие — на минуте
        long[] leaveAt = new long[n];
        Short[] leftMin = new Short[n];
        for (int k = 0; k < n; k++) {
            if (!leaver[k] || aborted || duration < 180) {
                leaver[k] = false;
                continue;
            }
            int minute = 1 + r.nextInt((int) Math.max(1, duration / 60 - 1));
            leftMin[k] = (short) minute;
            leaveAt[k] = start + minute * 60L;
        }
        // рейтинг
        boolean rated = (mode == Engine.RANKED || mode == Engine.DUEL) && !aborted;
        int rm = mode == Engine.DUEL ? 1 : 0;
        double[][] bef = new double[n][];
        double[][] aft = new double[n][];
        if (rated) {
            for (int k = 0; k < n; k++) bef[k] = before(rm, pl[k], start);
            double[] oppR = new double[3], oppD = new double[3];
            for (int team = 1; team <= 2; team++) {
                double sr = 0, sd = 0;
                int c = 0;
                for (int k = 0; k < n; k++) {
                    if (tm[k] == team) continue;
                    sr += bef[k][0];
                    sd += bef[k][1];
                    c++;
                }
                oppR[team] = Glicko.round2(sr / c);
                oppD[team] = Glicko.round2(sd / c);
            }
            for (int k = 0; k < n; k++) {
                double sc = res[k].equals("win") ? 1 : res[k].equals("draw") ? 0.5 : 0;
                Glicko.Result g = Glicko.update(bef[k][0], bef[k][1], bef[k][2], oppR[tm[k]], oppD[tm[k]], sc);
                aft[k] = new double[]{g.rating(), g.rd(), g.vol()};
            }
            if (trade) e.ctx.planted().add("win_trading", id);
        }
        // статистика, награды
        int[] kills = new int[n], deaths = new int[n], assists = new int[n], damage = new int[n], healing = new int[n];
        int[] acc = new int[n], heads = new int[n], silver = new int[n], xp = new int[n];
        if (mode == Engine.DUEL) {
            for (int k = 0; k < 2; k++) {
                kills[k] = dKills[k];
                deaths[k] = dKills[1 - k];
                if (duel != null) {
                    damage[k] = dDamage[k];
                    acc[k] = dShots[k] == 0 ? 0 : (int) Math.round(1000.0 * dHits[k] / dShots[k]);
                    heads[k] = dHits[k] == 0 ? 0 : (int) Math.round(1000.0 * dHeads[k] / dHits[k]);
                } else {
                    damage[k] = kills[k] * 100 + r.nextInt(80);
                    acc[k] = accuracy(pl[k], eff[k], r);
                    heads[k] = headshots(pl[k], eff[k], r);
                }
            }
        } else {
            Stats.team(r, n, tm, eff, hero, w, s1, s2, kills, deaths, assists, damage, healing);
            for (int k = 0; k < n; k++) {
                acc[k] = accuracy(pl[k], eff[k], r);
                heads[k] = headshots(pl[k], eff[k], r);
                if (leaver[k]) {
                    double f = (leaveAt[k] - start) / (double) duration;
                    kills[k] = (int) (kills[k] * f);
                    assists[k] = (int) (assists[k] * f);
                    damage[k] = (int) (damage[k] * f);
                    healing[k] = (int) (healing[k] * f);
                }
            }
        }
        World.Event holiday = w.eventAt("holiday", end);
        World.Event dxp = w.eventAt("double_xp", end);
        int endDay = (int) Math.floorDiv(end, World.DAY);
        for (int k = 0; k < n; k++) {
            int i = pl[k];
            if (i < 0 || aborted || leaver[k]) continue;
            if (mode != Engine.CUSTOM) {
                int sv = 0;
                if (questDay[i] != endDay) {
                    sv += 100;
                    questDay[i] = endDay;
                }
                if (res[k].equals("win") && winDay[i] != endDay) {
                    sv += 150;
                    winDay[i] = endDay;
                }
                silver[k] = (int) Math.round(sv * (holiday == null ? 1 : holiday.mult()));
            }
            int x = mode == Engine.CUSTOM ? 60 : 100 + (res[k].equals("win") ? 50 : res[k].equals("draw") ? 25 : 0);
            xp[k] = (int) Math.round(x * (dxp == null ? 1 : dxp.mult()));
        }
        // запись: матч на срез не пишется
        boolean write = end <= e.now;
        long shift = 0;
        if (server == w.driftServer && start >= w.driftFrom && start < w.driftTo) {
            shift = 4 + r.nextInt(6);
            if (write) e.ctx.planted().add("clock_drift", id);
        }
        if (write) {
            e.out.matches.add(id, Engine.MODES[mode], pickMap(mode, start, r), server + 1, patch, season, start - shift,
                    end - shift, aborted ? "aborted" : draw ? "draw" : win == 1 ? "team1" : "team2", (short) s1, (short) s2);
            for (int k = 0; k < n; k++) {
                int i = pl[k];
                Object rb = null, ra = null, db = null, da = null, vo = null;
                if (rated) {
                    rb = dec(bef[k][0], 2);
                    ra = dec(aft[k][0], 2);
                    db = dec(bef[k][1], 2);
                    da = dec(aft[k][1], 2);
                    vo = dec(aft[k][2], 6);
                }
                e.out.participants.add(id, (short) tm[k], (short) slot[k], i < 0 ? null : i + 1, tick[k] == 0 ? null : tick[k],
                        hero[k], (short) kills[k], (short) deaths[k], (short) assists[k], damage[k], healing[k], (short) acc[k],
                        (short) heads[k], leftMin[k], res[k], silver[k], xp[k], rb, ra, db, da, vo, i < 0 ? null : (short) ping[k]);
                if (i >= 0) e.checks.participation(id, i, region, start - shift, leaver[k] ? leaveAt[k] : end, mode, tick[k],
                        rated ? bef[k] : null, rated ? aft[k] : null);
            }
            e.checks.match(id, mode, region, start - shift, end - shift, aborted, n, tm, pl, bots, tickets, found);
            if (rated) e.checks.glicko(id, mode, start, n, tm, pl, res, bef, aft);
            if (duel != null) recorded.add(new ReplayModule.Spec(id, eff[0] + w.heroForce(hero[0] - 1, start), eff[1] + w.heroForce(hero[1] - 1, start),
                    ping[0], ping[1]));
            e.checks.stats(mode, start, end, n, pl, tm, hero, res, ping, tickets, slots, leaver, aborted, bots);
        }
        e.mm.matched(found, tickets, id, write);
        // состояние игроков
        if (rated) {
            int day = (int) Math.floorDiv(start, World.DAY);
            for (int k = 0; k < n; k++) {
                int i = pl[k];
                rating[rm][i] = aft[k][0];
                rd[rm][i] = aft[k][1];
                vol[rm][i] = aft[k][2];
                ratedDay[rm][i] = day;
                ratedSeason[rm][i] = (byte) season;
                seasonStat(rm, i, season, aft[k][0], start, region);
            }
        }
        Live lv = new Live();
        lv.id = id;
        lv.server = server;
        lv.mode = mode;
        lv.region = region;
        lv.end = end;
        lv.aborted = aborted;
        lv.written = write;
        lv.players = pl;
        lv.teams = tm;
        lv.leaver = leaver;
        lv.silver = silver;
        lv.xp = xp;
        lv.result = res;
        lv.eventId = mode == Engine.EVENT && holiday != null ? holiday.id() : 0;
        lv.tickets = tickets;
        live.put(id, lv);
        serverLoad[server]++;
        for (int k = 0; k < n; k++) {
            int i = pl[k];
            if (i < 0) continue;
            e.state[i] = Engine.IN_MATCH;
            e.matchesPlayed[i]++;
            e.busyUntil[i] = leaver[k] ? leaveAt[k] : end;
            if (leaver[k]) e.q.push(leaveAt[k], Engine.LEAVE, 0, i);
        }
        e.q.push(end, Engine.MATCH_END, 0, id);
        if (write) e.fair.onMatch(start, end, lv, kills, acc, heads);
    }

    static BigDecimal dec(double v, int scale) {
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }

    int accuracy(int i, double eff, Rng r) {
        if (i < 0) return (int) r.gaussianClamped(150, 20, 60, 250);
        if (p.planted[i] == People.AIMBOT_CAUGHT || p.planted[i] == People.AIMBOT_FREE) return 520 + r.nextInt(331);
        return (int) r.gaussianClamped(230 + (eff - 1450) / 8, 35, 80, 450);
    }

    int headshots(int i, double eff, Rng r) {
        if (i < 0) return (int) r.gaussianClamped(80, 15, 30, 150);
        if (p.planted[i] == People.AIMBOT_CAUGHT || p.planted[i] == People.AIMBOT_FREE) return 560 + r.nextInt(361);
        return (int) r.gaussianClamped(190 + (eff - 1450) / 10, 45, 30, 420);
    }

    private int pickMap(int mode, long t, Rng r) {
        String kind = mode == Engine.DUEL ? "duel" : "team";
        List<Integer> ok = new ArrayList<>();
        for (int m = 0; m < w.maps; m++) {
            if (w.mapKind[m].equals(kind) && w.mapReleased[m] <= t && w.mapRetired[m] > t) ok.add(m + 1);
        }
        return ok.get(r.nextInt(ok.size()));
    }

    /** Герой: новый герой — 25 % выборов в первую неделю, ≈ 6 % до четвёртой, дальше — как все; иначе любимые героя игрока. */
    int pickHero(int i, long t, long match, int k) {
        Rng r = sHero.at(match, k);
        int newest = -1;
        for (int h = 40; h < w.heroes; h++) if (w.heroReleased[h] <= t) newest = h;
        if (newest >= 0) {
            double days = (t - w.heroReleased[newest]) / (double) World.DAY;
            double share = days < 7 ? 0.25 : days < 28 ? 0.06 : days < 56 ? 0.06 - 0.035 * (days - 28) / 28 : 0;
            if (r.chance(share)) return newest + 1;
        }
        if (i >= 0 && r.chance(0.65)) {
            Rng f = sHero.at(i + 1L, -1);
            int fav = r.nextInt(3);
            int h = 0;
            for (int j = 0; j <= fav; j++) h = f.nextInt(40);
            return h + 1;
        }
        double[] wt = new double[w.heroes];
        for (int h = 0; h < w.heroes; h++) {
            if (w.heroReleased[h] > t || h == newest) continue;
            wt[h] = Math.exp(w.heroForce(h, t) / 40.0);
        }
        return r.weighted(wt) + 1;
    }

    private void seasonStat(int m, int i, int season, double r, long t, int region) {
        if (statSeason[m][i] != season) {
            statSeason[m][i] = (byte) season;
            placement[m][i] = 0;
            statMatches[m][i] = 0;
            peakDiv[m][i] = -1;
        }
        statMatches[m][i]++;
        if (placement[m][i] < 5) placement[m][i]++;
        statLast[m][i] = t;
        lastRegion[m][i] = (byte) region;
        if (placement[m][i] >= 5) peakDiv[m][i] = (byte) Math.max(peakDiv[m][i], div(r));
    }

    static int div(double r) {
        return (int) Math.max(0, Math.min(23, Math.floor((r - 1000) / 50)));
    }

    // ---------------------------------------------------------------- конец матча

    void end(long t, long id) throws IOException {
        Live lv = live.remove(id);
        serverLoad[lv.server]--;
        List<Integer> back = new ArrayList<>();
        for (int k = 0; k < lv.players.length; k++) {
            int i = lv.players[k];
            if (i < 0 || lv.leaver[k] || e.state[i] != Engine.IN_MATCH) continue;
            e.state[i] = Engine.IDLE;
            e.lastMatchEnd[i] = t;
            if (lv.written && !lv.aborted) {
                if (lv.silver[k] > 0) e.eco.quest(t, i, lv.silver[k], id);
                e.eco.sagaXp(t, i, lv.xp[k]);
                if (lv.eventId != 0) e.eco.eventItem(t, i, lv.eventId);
            }
            back.add(i);
        }
        if (lv.written) e.fair.afterMatch(t, lv);
        for (int i : back) {
            if (e.state[i] != Engine.IDLE) continue;
            Engine.Party pt = e.party[i] == 0 ? null : e.parties.get(e.party[i]);
            Rng r = e.sQueue.at(i + 1, t, 5);
            if (pt != null && pt.leader != i) {
                if (t >= e.intentEnd[i] - 180) {
                    e.leaveParty(t, i);
                    e.logout(t + 5 + r.nextInt(30), i, "logout");
                }
                continue;
            }
            e.q.push(t + 8 + r.nextInt(60), Engine.QUEUE, 1, i);
        }
    }

    /** Ушёл из матча: сессия кончается (обрыв или выход). */
    void leave(long t, long arg) throws IOException {
        int i = (int) arg;
        if (e.state[i] != Engine.IN_MATCH) return;
        e.lastMatchEnd[i] = t;
        Rng r = e.sQueue.at(i + 1, t, 9);
        e.state[i] = Engine.IDLE;
        e.endSession(t, i, r.chance(0.4) ? "disconnect" : "logout");
    }

    // ---------------------------------------------------------------- итоги сезона

    /** Строки сезона: игроки с матчами с рейтингом в сезоне (на срез — у идущего). */
    void seasonRows(int s, boolean cut) throws IOException {
        long endT = cut ? e.now : w.seasonEnd[s - 1];
        // «Эйнхерий»: 500 лучших «Конунгов» региона на конец
        boolean[][] einherjar = new boolean[2][];
        for (int m = 0; m < 2; m++) {
            einherjar[m] = new boolean[e.n];
            List<List<Integer>> byRegion = new ArrayList<>();
            for (int g = 0; g < World.REGIONS; g++) byRegion.add(new ArrayList<>());
            for (int i = 0; i < e.n; i++) {
                if (statSeason[m][i] != s || placement[m][i] < 5 || e.fair.permBanned(i, endT)) continue;
                if (div(rating[m][i]) >= 20 && endT - statLast[m][i] < 28L * World.DAY) byRegion.get(lastRegion[m][i]).add(i);
            }
            final int mm = m;
            for (List<Integer> l : byRegion) {
                l.sort((a, b) -> {
                    int c = Double.compare(rating[mm][b], rating[mm][a]);
                    return c != 0 ? c : Integer.compare(a, b);
                });
                for (int k = 0; k < Math.min(500, l.size()); k++) einherjar[m][l.get(k)] = true;
            }
        }
        for (int i = 0; i < e.n; i++) {
            for (int m : new int[]{1, 0}) { // duel < ranked — порядок строк по режиму
                if (statSeason[m][i] != s) continue;
                String outcome = "active";
                Integer d = placement[m][i] >= 5 ? div(rating[m][i]) : null;
                String rank = d == null ? null : einherjar[m][i] ? "einherjar" : PlayTables.RANKS.get(d);
                if (e.fair.permBanned(i, endT)) {
                    outcome = "reset_banned";
                    rank = null;
                } else if (d != null && endT - statLast[m][i] >= 28L * World.DAY) {
                    outcome = "decayed";
                    rank = PlayTables.RANKS.get(Math.max(0, d - 2));
                }
                String peak = peakDiv[m][i] < 0 ? null : PlayTables.RANKS.get(peakDiv[m][i]);
                e.out.seasons.add(s, i + 1, m == 0 ? "ranked" : "duel", placement[m][i], statMatches[m][i], dec(rating[m][i], 2),
                        rank, peak, outcome);
                e.checks.seasonRow(s, i, m, rank, outcome);
            }
        }
    }

    void finish() {
        e.ctx.put(ReplayModule.SPECS, recorded);
    }
}
