package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.gam.GameInputs;
import io.hammerhall.data.gam.people.People;
import io.hammerhall.data.gam.people.Plans;
import io.hammerhall.data.gam.world.World;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Самопроверки прогона — по тем же значениям, что пишутся в строки, своими счётчиками: сессии игрока не пересекаются;
 * участие — внутри сессии в регионе матча; состав по режиму и боты; правило подбора (шаг, окно, якорь); в окнах работ и
 * инцидентов матчей нет; пересчёт Glicko-2 и сбросов сезонов по журналу участий; кошелёк (остаток, неотрицательность,
 * покупка — строка журнала); инвентарь — по строке журнала или даром; награды подписчиков — по интервалам подписок
 * Movie; компенсация — ровно тем, у кого была сессия в окне инцидента. Плюс коридоры узоров ({@link #report}).
 */
final class Checks {
    private final Engine e;
    private final People p;
    private final World w;
    private final Map<String, Long> bad = new java.util.TreeMap<>();
    private final Map<String, List<String>> examples = new HashMap<>();

    // сессии
    private final long[] prevEnd, maxPartEnd;
    private final boolean[] regionBad;
    // Glicko по журналу: [режим][игрок] → рейтинг, RD, волатильность, день, сезон после последней строки
    private final double[][] gR, gD, gV;
    private final int[][] gDay;
    private final byte[][] gSeason;
    private final boolean[][] gSeen;
    // кошелёк
    private final long[] bSilver, bRunes;
    private final boolean[] negOk;
    private final long[] lastLedgerId, lastLedgerAt;
    private final boolean[] lastLedgerBuy;
    private final Map<Long, int[]> purchaseRows = new HashMap<>();
    private final byte[] purchaseStatus;
    // компенсации
    private final Map<Integer, TreeSet<Integer>> recomputed = new HashMap<>(), granted = new HashMap<>();
    // узоры
    final Corridors cor;
    long sessions, longSessions, matchesChecked, ticketsChecked, ledgerRows, invRows;

    Checks(Engine e) {
        this.e = e;
        this.p = e.p;
        this.w = e.w;
        int n = e.n;
        prevEnd = new long[n];
        maxPartEnd = new long[n];
        regionBad = new boolean[n];
        gR = new double[2][n];
        gD = new double[2][n];
        gV = new double[2][n];
        gDay = new int[2][n];
        gSeason = new byte[2][n];
        gSeen = new boolean[2][n];
        bSilver = new long[n];
        bRunes = new long[n];
        negOk = new boolean[n];
        lastLedgerId = new long[n];
        lastLedgerAt = new long[n];
        lastLedgerBuy = new boolean[n];
        purchaseStatus = new byte[p.purchases.size() + 1];
        cor = new Corridors(e);
    }

    void fail(String check, String example) {
        bad.merge(check, 1L, Long::sum);
        List<String> l = examples.computeIfAbsent(check, k -> new ArrayList<>());
        if (l.size() < 5) l.add(example);
    }

    // ---------------------------------------------------------------- сессии и участия

    void login(int i, int region, long t) {
        if (t < prevEnd[i]) fail("сессии игрока не пересекаются", "игрок " + (i + 1) + " вход " + t);
        maxPartEnd[i] = 0;
        regionBad[i] = false;
        cor.login(i, t, e.sessKind[i]);
    }

    void logout(int i, long t) {
        sessions++;
        if (maxPartEnd[i] > t) fail("участие — внутри сессии игрока", "игрок " + (i + 1) + " матч до " + maxPartEnd[i] + ", выход " + t);
        if (t != Long.MAX_VALUE) {
            prevEnd[i] = t;
            long dur = t - e.sessLogin[i];
            if (dur >= 7200 && e.sessKind[i] != Engine.L_FARM) longSessions++;
        } else {
            prevEnd[i] = Long.MAX_VALUE;
        }
        witnessCheck(i, e.sessRegion[i], e.sessLogin[i], t);
    }

    /** Сессия второго человека на общей записи: его сессии не пересекаются между собой (с сессиями владельца — могут). */
    void shadow(int i, long t, long end, int region) {
        Long prev = shadowPrevEnd.put(i, end == 0 ? Long.MAX_VALUE : end);
        if (prev != null && t < prev) fail("сессии игрока не пересекаются", "второй человек общей записи, игрок " + (i + 1) + " вход " + t);
        witnessCheck(i, region, t, end == 0 ? Long.MAX_VALUE : end);
    }

    private final Map<Integer, Long> shadowPrevEnd = new HashMap<>();

    /** Сессия в регионе: попадает ли в окно инцидента (вход раньше конца, выход не раньше начала). */
    private void witnessCheck(int i, int region, long login, long logout) {
        for (World.Incident x : w.incidentsByRegion.get(region)) {
            if (login < x.end() && logout >= x.start()) recomputed.computeIfAbsent(x.id(), k -> new TreeSet<>()).add(i);
        }
    }

    void participation(long match, int i, int region, long start, long end, int mode, long ticket, double[] bef, double[] aft) {
        boolean drift = e.ctx.planted().has("clock_drift", match);
        if (e.sess[i] == 0 || e.sessRegion[i] != region || (!drift && e.sessLogin[i] > start)) {
            fail("участие — внутри сессии игрока в регионе матча", "матч " + match + ", игрок " + (i + 1));
        }
        maxPartEnd[i] = Math.max(maxPartEnd[i], end);
    }

    // ---------------------------------------------------------------- матчи и подбор

    void match(long id, int mode, int region, long start, long end, boolean aborted, int n, int[] tm, int[] pl, int bots,
               List<Matchmaker.Ticket> tickets, long found) {
        matchesChecked++;
        int t1 = 0, t2 = 0, nb = 0;
        for (int k = 0; k < n; k++) {
            if (tm[k] == 1) t1++;
            else t2++;
            if (pl[k] < 0) nb++;
        }
        boolean ok = switch (mode) {
            case Engine.DUEL -> n == 2 && t1 == 1 && t2 == 1;
            case Engine.CUSTOM -> t1 == t2 && t1 >= 1 && t1 <= 5 && tickets.isEmpty();
            default -> t1 == 5 && t2 == 5;
        };
        if (!ok) fail("состав матча — по режиму", "матч " + id + " " + Engine.MODES[mode] + " " + t1 + "×" + t2);
        if (nb > 0) {
            Matchmaker.Ticket a = tickets.isEmpty() ? null : tickets.getFirst();
            for (Matchmaker.Ticket x : tickets) if (x.queued < a.queued || (x.queued == a.queued && x.id < a.id)) a = x;
            long wait = a == null ? 0 : found - a.queued;
            boolean rule = mode == Engine.CASUAL && a != null
                    && (wait >= Matchmaker.BOTS_AFTER || (e.mt.newbie(a.leader) && wait >= Matchmaker.BOTS_NEWBIE));
            if (!rule) fail("боты — только в casual: у новичков (минута) и после 4 минут", "матч " + id);
        }
        // правило подбора: якорь — самая старая заявка; каждая — в окне своего шага
        if (!tickets.isEmpty()) {
            Matchmaker.Ticket a = tickets.getFirst();
            for (Matchmaker.Ticket x : tickets) if (x.queued < a.queued || (x.queued == a.queued && x.id < a.id)) a = x;
            for (Matchmaker.Ticket x : tickets) {
                ticketsChecked++;
                int s = Matchmaker.step(found - x.queued);
                boolean inWindow = x.ping <= Matchmaker.P[s] && (s == 3 || Math.abs(x.rating - a.rating) <= Matchmaker.R[s] + 1e-9);
                if (!inWindow) fail("подбор: заявка в окне рейтинга и пинга своего шага", "заявка " + x.id + " матч " + id);
                if (x.region != region || x.mode != mode) fail("подбор: регион и режим заявки — как у матча", "заявка " + x.id);
            }
        }
        // окна работ и инцидентов
        for (int m = 0; m < w.maintFrom.length; m++) {
            if (start < w.maintTo[m] && end > w.maintFrom[m]) fail("в окне работ матчей нет", "матч " + id);
        }
        for (World.Incident x : w.incidentsByRegion.get(region)) {
            if (start < x.end() && end > x.start()) fail("в окне инцидента матчей нет", "матч " + id + ", инцидент " + x.id());
        }
        if (end > e.now) fail("ничего после «сейчас»: матч", "матч " + id);
    }

    /** Пересчёт Glicko-2 по журналу: «до» — из прошлого «после» по правилам простоя и сброса, «после» — по формуле. */
    void glicko(long id, int mode, long start, int n, int[] tm, int[] pl, String[] res, double[][] bef, double[][] aft) {
        int m = mode == Engine.DUEL ? 1 : 0;
        int day = (int) Math.floorDiv(start, World.DAY), season = w.seasonAt(start);
        for (int k = 0; k < n; k++) {
            int i = pl[k];
            if (gSeen[m][i]) {
                double r = gR[m][i], d = gD[m][i], v = gV[m][i];
                long idle = day - gDay[m][i] - 1L;
                if (idle > 0) d = Glicko.idle(d, v, idle);
                for (int s = gSeason[m][i] + 1; s <= season; s++) {
                    r = Glicko.resetRating(r, w.seasonK[s - 1]);
                    d = Glicko.resetRd(d);
                }
                if (Math.abs(r - bef[k][0]) > 0.01 || Math.abs(d - bef[k][1]) > 0.01 || Math.abs(v - bef[k][2]) > 1e-6) {
                    fail("Glicko-2: рейтинг до — из прошлого матча (простой, сброс сезона)", "матч " + id + ", игрок " + (i + 1));
                }
            } else if (p.created[i] >= e.start && (bef[k][0] != Glicko.R0 || bef[k][1] != Glicko.RD0)) {
                fail("Glicko-2: первый матч новичка — 1500 / 350", "матч " + id + ", игрок " + (i + 1));
            }
        }
        for (int team = 1; team <= 2; team++) {
            double sr = 0, sd = 0;
            int c = 0;
            for (int k = 0; k < n; k++) {
                if (tm[k] == team) continue;
                sr += bef[k][0];
                sd += bef[k][1];
                c++;
            }
            double oR = Glicko.round2(sr / c), oD = Glicko.round2(sd / c);
            for (int k = 0; k < n; k++) {
                if (tm[k] != team) continue;
                double s = res[k].equals("win") ? 1 : res[k].equals("draw") ? 0.5 : 0;
                Glicko.Result g = Glicko.update(bef[k][0], bef[k][1], bef[k][2], oR, oD, s);
                if (Math.abs(g.rating() - aft[k][0]) > 0.01 || Math.abs(g.rd() - aft[k][1]) > 0.01) {
                    fail("Glicko-2: рейтинг после — по формуле", "матч " + id + ", игрок " + (pl[k] + 1));
                }
            }
        }
        for (int k = 0; k < n; k++) {
            int i = pl[k];
            gSeen[m][i] = true;
            gR[m][i] = aft[k][0];
            gD[m][i] = aft[k][1];
            gV[m][i] = aft[k][2];
            gDay[m][i] = day;
            gSeason[m][i] = (byte) season;
        }
    }

    void ticket(Matchmaker.Ticket x, long t, String outcome, long matchId) {
        if (outcome.equals("matched") && matchId == 0 && !e.ctx.planted().has("stuck_ticket", x.id)) {
            fail("заявка matched — с матчем (кроме сбоя запуска)", "заявка " + x.id);
        }
        if (!outcome.equals("matched") && matchId != 0) fail("заявка без итога matched — без матча", "заявка " + x.id);
        cor.ticket(x, t, outcome);
    }

    void stats(int mode, long start, long end, int n, int[] pl, int[] tm, int[] hero, String[] res, int[] ping,
               List<Matchmaker.Ticket> tickets, List<int[]> slots, boolean[] leaver, boolean aborted, int bots) {
        cor.match(mode, start, n, pl, tm, hero, res, ping, tickets, leaver, aborted, bots);
    }

    void seasonRow(int s, int i, int m, String rank, String outcome) {
        cor.season(outcome);
    }

    // ---------------------------------------------------------------- кошелёк, покупки, инвентарь

    void ledger(long id, int i, boolean runes, long amount, String reason, long ref, long t, long after) {
        ledgerRows++;
        long prev = runes ? bRunes[i] : bSilver[i];
        if (prev + amount != after) fail("журнал: остаток после = прежний + сумма", "строка " + id);
        if (runes) bRunes[i] = after;
        else bSilver[i] = after;
        if (after < 0) {
            if (runes && reason.equals("chargeback")) negOk[i] = true;
            if (!negOk[i]) fail("журнал: серебро и руны не уходят в минус (кроме оспаривания после траты)", "строка " + id);
        }
        if (t >= e.now) fail("ничего после «сейчас»: журнал", "строка " + id);
        lastLedgerId[i] = id;
        lastLedgerAt[i] = t;
        lastLedgerBuy[i] = reason.equals("shop") || reason.equals("purchase");
        if (reason.equals("purchase") || reason.equals("refund") || reason.equals("chargeback")) {
            int[] c = purchaseRows.computeIfAbsent(ref, k -> new int[3]);
            c[reason.equals("purchase") ? 0 : reason.equals("refund") ? 1 : 2]++;
        }
        cor.ledger(i, runes, amount, reason);
    }

    void negativeAllowed(int i) {
        negOk[i] = true;
    }

    void inventory(long id, int i, String source, long ledgerId, long t) {
        invRows++;
        boolean paid = source.equals("shop") || source.equals("bundle");
        if (paid != (ledgerId != 0)) fail("инвентарь: покупка — со строкой журнала, прочее — даром", "строка " + id);
        if (paid && (lastLedgerId[i] != ledgerId || lastLedgerAt[i] != t || !lastLedgerBuy[i])) {
            fail("инвентарь: строка журнала — покупка того же игрока в тот же момент", "строка " + id);
        }
    }

    void purchase(Plans.Purchase x, String status) {
        purchaseStatus[x.id] = (byte) switch (status) {
            case "succeeded" -> 1;
            case "failed" -> 2;
            case "refunded" -> 3;
            default -> 4;
        };
        cor.purchase(x, status);
    }

    void perk(int i, long t, String result, Integer sub) {
        GameInputs.MovieUser u = e.in.movieUsers.get(p.movieUser[i]);
        List<GameInputs.MovieSub> subs = e.in.subsByUser.getOrDefault(u.id(), List.of());
        boolean inside = false;
        for (GameInputs.MovieSub s : subs) {
            if (t >= s.startedAt() && t < s.endsAt()) {
                inside = true;
                if (sub != null && s.id() == sub) sub = -1;
            }
        }
        if (result.equals("ok") && (sub == null || sub != -1)) fail("подписчик: ok — внутри интервала своей подписки", "игрок " + (i + 1));
        if (result.equals("no_subscription") && inside) fail("подписчик: no_subscription — вне всех подписок", "игрок " + (i + 1));
        if (t < p.linkedAt[i] || t >= p.unlinkedAt[i]) fail("подписчик: запрос — пока привязан", "игрок " + (i + 1));
    }

    void compensation(int incident, TreeSet<Integer> set) {
        granted.put(incident, new TreeSet<>(set));
    }

    void wave(int n, int banned) {
        cor.wave(banned);
    }

    void after(String table, long t) {
        if (t >= e.now) fail("ничего после «сейчас»: " + table, "момент " + t);
    }

    // ---------------------------------------------------------------- итог

    void report(CheckReport r, List<Object[]> platformRows) {
        // покупка — ровно одна строка журнала (кроме двойного начисления), возврат и оспаривание — обратная
        long pb = 0;
        List<String> ex = new ArrayList<>();
        for (Plans.Purchase x : p.purchases) {
            int st = purchaseStatus[x.id];
            int[] c = purchaseRows.getOrDefault((long) x.id, new int[3]);
            int wantP = st == 2 || st == 0 ? 0 : (x.doubleGrant ? 2 : 1);
            int wantR = st == 3 ? 1 : 0, wantC = st == 4 ? 1 : 0;
            if (c[0] != wantP || c[1] != wantR || c[2] != wantC) {
                pb++;
                if (ex.size() < 5) ex.add("покупка " + x.id + " статус " + st + " строк " + java.util.Arrays.toString(c));
            }
        }
        r.expectNone("play: покупка — строка журнала (двойное начисление — две), возврат и оспаривание — обратная", pb, ex,
                "покупок " + p.purchases.size());
        // компенсации
        List<String> cex = new ArrayList<>();
        for (World.Incident x : w.incidents) {
            TreeSet<Integer> a = recomputed.getOrDefault(x.id(), new TreeSet<>()), b = granted.getOrDefault(x.id(), new TreeSet<>());
            if (!a.equals(b)) cex.add("инцидент " + x.id() + ": сессий в окне " + a.size() + ", компенсировано " + b.size());
        }
        r.expectNone("play: компенсация — ровно тем, у кого была сессия в окне инцидента", cex, "инцидентов " + w.incidents.size());
        // устройства: телевизор — после первого появления приставки
        long tvBad = 0;
        for (Object[] row : platformRows) {
            if (!"tv".equals(row[2])) continue;
            int i = (Integer) row[1] - 1;
            if (p.boxFrom[i] == 0 || (Long) row[4] < p.boxFrom[i]) tvBad++;
        }
        r.expectNone("play: tv — у владельца приставки, не раньше её first_seen_at", tvBad, List.of(), "устройств " + platformRows.size());
        double share = sessions == 0 ? 1 : 1 - (double) longSessions / sessions;
        r.expect("play: > 99 % сессий короче 2 ч", share > 0.99, String.format(Locale.ROOT, "%.3f %% из %d", 100 * share, sessions));
        // счётчики нарушений инвариантов
        String[] all = {"сессии игрока не пересекаются", "участие — внутри сессии игрока", "участие — внутри сессии игрока в регионе матча",
                "состав матча — по режиму", "боты — только в casual: у новичков (минута) и после 4 минут",
                "подбор: заявка в окне рейтинга и пинга своего шага", "подбор: регион и режим заявки — как у матча",
                "в окне работ матчей нет", "в окне инцидента матчей нет", "ничего после «сейчас»: матч",
                "Glicko-2: рейтинг до — из прошлого матча (простой, сброс сезона)", "Glicko-2: первый матч новичка — 1500 / 350",
                "Glicko-2: рейтинг после — по формуле", "заявка matched — с матчем (кроме сбоя запуска)",
                "заявка без итога matched — без матча", "журнал: остаток после = прежний + сумма",
                "журнал: серебро и руны не уходят в минус (кроме оспаривания после траты)", "ничего после «сейчас»: журнал",
                "инвентарь: покупка — со строкой журнала, прочее — даром",
                "инвентарь: строка журнала — покупка того же игрока в тот же момент",
                "подписчик: ok — внутри интервала своей подписки", "подписчик: no_subscription — вне всех подписок",
                "подписчик: запрос — пока привязан", "ничего после «сейчас»: reports"};
        for (String c : all) {
            long cnt = bad.getOrDefault(c, 0L);
            r.expectNone("play: " + c, cnt, examples.getOrDefault(c, List.of()), "");
        }
        for (String c : bad.keySet()) {
            if (!java.util.Arrays.asList(all).contains(c)) r.expectNone("play: " + c, bad.get(c), examples.get(c), "");
        }
        r.ok("play: проверено", "сессий " + sessions + ", матчей " + matchesChecked + ", заявок в матчах " + ticketsChecked
                + ", строк журнала " + ledgerRows + ", инвентаря " + invRows);
        cor.report(r);
    }

    static boolean weekend(LocalDate d) {
        return d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    static ZoneId zone(People p, int i) {
        return p.zones.get(p.zone[i]);
    }
}
