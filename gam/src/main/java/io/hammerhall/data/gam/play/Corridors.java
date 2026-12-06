package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.gam.people.People;
import io.hammerhall.data.gam.people.Plans;
import io.hammerhall.data.gam.world.World;

import java.time.LocalDate;
import java.time.Month;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Коридоры узоров (спецификация, §3 «Узоры»): ±2 п. п. у долей, ±10 % у средних; редкие доли (до 5 %) — ±половина цели;
 * у профилей меньше {@code full} — вдвое шире; узоры, зависящие от плотности игроков (ожидание подбора), у них — только
 * печать. Не уже трёх стандартных ошибок. Вне коридора — провал (кроме строк «только печать»).
 */
final class Corridors {
    private final Engine e;
    private final People p;
    private final World w;
    private final double widen;
    private final boolean partScale;
    private final long day0;
    private final int days;
    // активность
    private final int[] lastDay;
    private final long[] dau;
    private final long[] hourLogins = new long[24];
    private final long[] dayDaytime;
    private long dec31Evening, decEvening, jan1Daytime, decDaytime;
    private final byte[] ret;
    private final List<long[]> online = new ArrayList<>();
    // подбор
    private final long[] waitHist = new long[601];
    private long tickets, ticketsMatched, ticketsRankedLastWeek, ticketsLastWeek, ticketsRanked;
    private final long[] waitSmallNight = new long[601];
    // матчи
    private final long[][] heroDay;
    private final long[][] heroWin;
    private long partyWin, partyN, soloWin, soloN, hiPingWin, hiPingN, loPingWin, loPingN, botSlots, slots;
    private long newWeek1, allWeek1, newWeek24, allWeek24;
    // деньги
    private final Map<Integer, Long> revenue = new HashMap<>();
    private final long[] tierCount = new long[7], tierRevenue = new long[7];
    private long outcomesDecayed, outcomesBanned, wavesBanned;

    Corridors(Engine e) {
        this.e = e;
        this.p = e.p;
        this.w = e.w;
        this.widen = e.scale < 0.5 ? 2.0 : 1.0;
        this.partScale = e.scale < 1.0;
        this.day0 = Math.floorDiv(e.start, World.DAY);
        this.days = (int) (Math.floorDiv(e.now, World.DAY) - day0) + 1;
        lastDay = new int[e.n];
        Arrays.fill(lastDay, -1);
        dau = new long[days];
        dayDaytime = new long[days];
        ret = new byte[e.n];
        heroDay = new long[w.heroes][days];
        heroWin = new long[w.heroes][days];
    }

    // ---------------------------------------------------------------- сбор

    void login(int i, long t, byte kind) {
        int d = (int) (Math.floorDiv(t, World.DAY) - day0);
        if (d >= 0 && d < days && lastDay[i] != d) {
            lastDay[i] = d;
            dau[d]++;
        }
        if (kind != Engine.L_NORMAL && kind != Engine.L_FIRST) return;
        var lt = Period.localDateTime(t, p.zones.get(p.zone[i]));
        int h = lt.getHour();
        hourLogins[h]++;
        if (d >= 0 && d < days && h >= 10 && h <= 17) dayDaytime[d]++;
        LocalDate ld = lt.toLocalDate();
        if (ld.getMonth() == Month.DECEMBER && ld.getDayOfMonth() == 31 && h >= 18) dec31Evening++;
        if (ld.getMonth() == Month.DECEMBER && ld.getDayOfMonth() >= 20 && ld.getDayOfMonth() <= 30) {
            if (h >= 18) decEvening++;
            if (h >= 11 && h <= 18) decDaytime++;
        }
        if (ld.getMonth() == Month.JANUARY && ld.getDayOfMonth() <= 8 && h >= 11 && h <= 18) jan1Daytime++;
        // удержание: игрок, созданный в окне, — вход в местный день 1, 7, 30
        if (p.created[i] >= e.start) {
            long off = ld.toEpochDay() - p.day0[i];
            if (off == 1) ret[i] |= 1;
            if (off == 7) ret[i] |= 2;
            if (off == 30) ret[i] |= 4;
        }
    }

    void online(long t, int count) {
        online.add(new long[]{t, count});
    }

    void ticket(Matchmaker.Ticket x, long t, String outcome) {
        tickets++;
        if (x.mode == Engine.RANKED) ticketsRanked++;
        int s = w.seasonAt(x.queued);
        if (w.seasonEnd[s - 1] - x.queued < 7L * World.DAY) {
            ticketsLastWeek++;
            if (x.mode == Engine.RANKED) ticketsRankedLastWeek++;
        }
        if (!outcome.equals("matched")) return;
        ticketsMatched++;
        int wait = (int) Math.min(600, t - x.queued);
        waitHist[wait]++;
        int h = Period.localDateTime(t, p.zones.get(p.zone[x.leader])).getHour();
        if (w.regionSmall[x.region] || h < 7) waitSmallNight[wait]++;
    }

    void match(int mode, long start, int n, int[] pl, int[] tm, int[] hero, String[] res, int[] ping,
               List<Matchmaker.Ticket> tickets, boolean[] leaver, boolean aborted, int bots) {
        int d = (int) (Math.floorDiv(start, World.DAY) - day0);
        slots += n;
        botSlots += bots;
        if (aborted) return;
        boolean team = mode == Engine.RANKED || mode == Engine.CASUAL || mode == Engine.EVENT;
        // новый герой — доля выборов
        int newest = -1;
        for (int h = 40; h < w.heroes; h++) if (w.heroReleased[h] <= start) newest = h;
        double since = newest < 0 ? 1e9 : (start - w.heroReleased[newest]) / (double) World.DAY;
        for (int k = 0; k < n; k++) {
            if (pl[k] < 0) continue;
            if (since < 7) {
                allWeek1++;
                if (hero[k] - 1 == newest) newWeek1++;
            } else if (since < 28) {
                allWeek24++;
                if (hero[k] - 1 == newest) newWeek24++;
            }
            if (d >= 0 && d < days && team) {
                heroDay[hero[k] - 1][d]++;
                if (res[k].equals("win")) heroWin[hero[k] - 1][d]++;
            }
        }
        if (!team || bots > 0) return;
        // группа друзей и пинг
        Map<Integer, Integer> size = new HashMap<>();
        for (Matchmaker.Ticket x : tickets) for (int m : x.members) size.put(m, x.members.length);
        for (int k = 0; k < n; k++) {
            if (pl[k] < 0 || leaver[k] || res[k].equals("draw")) continue;
            boolean win = res[k].equals("win");
            if (size.getOrDefault(pl[k], 1) >= 2) {
                partyN++;
                if (win) partyWin++;
            } else {
                soloN++;
                if (win) soloWin++;
            }
            if (ping[k] > 100) {
                hiPingN++;
                if (win) hiPingWin++;
            } else {
                loPingN++;
                if (win) loPingWin++;
            }
        }
    }

    void ledger(int i, boolean runes, long amount, String reason) {
    }

    void purchase(Plans.Purchase x, String status) {
        if (status.equals("failed")) return;
        World.Offer o = w.offers.get(x.offer - 1);
        long rub = w.tierPrice("RUB", Math.max(1, o.tier()), LocalDate.ofEpochDay(Math.floorDiv(x.created, World.DAY)));
        revenue.merge(x.player, rub, Long::sum);
        if (o.kind().equals("runes")) {
            tierCount[o.tier()]++;
            tierRevenue[o.tier()] += rub;
        }
    }

    void season(String outcome) {
        if (outcome.equals("decayed")) outcomesDecayed++;
        if (outcome.equals("reset_banned")) outcomesBanned++;
    }

    void wave(int banned) {
        wavesBanned += banned;
    }

    // ---------------------------------------------------------------- отчёт

    private record Line(String name, double value, double target, double width, boolean printOnly, String note) {
        boolean inside() {
            return Double.isNaN(value) || Math.abs(value - target) <= width;
        }
    }

    private final List<Line> lines = new ArrayList<>();

    private void share(String name, long part, long all, double targetPct, boolean density) {
        double v = all == 0 ? Double.NaN : 100.0 * part / all;
        double se = all == 0 ? 0 : 100.0 * Math.sqrt(targetPct / 100 * (1 - targetPct / 100) / all);
        double wdt = targetPct < 5 ? 0.5 * targetPct * widen : 2.0 * widen;
        lines.add(new Line(name, v, targetPct, Math.max(wdt, 3 * se), density && partScale, "доля из " + all));
    }

    private void mean(String name, double v, long nn, double target, boolean density) {
        lines.add(new Line(name, nn == 0 ? Double.NaN : v, target, 0.1 * Math.abs(target) * widen, density && partScale, "по " + nn));
    }

    /** Разность долей (п. п.) двух групп размером n1 и n2: коридор не уже трёх стандартных ошибок. */
    private void diff(String name, double v, long n1, long n2, double target, double width, boolean density) {
        double se = n1 == 0 || n2 == 0 ? 0 : 100 * Math.sqrt(0.25 / n1 + 0.25 / n2);
        lines.add(new Line(name, n1 == 0 ? Double.NaN : v, target, Math.max(width * widen, 3 * se), density && partScale,
                "по " + n1 + " и " + n2));
    }

    private void print(String name, double v, String note) {
        lines.add(new Line(name, v, v, 0, true, note));
    }

    private static double pct(long[] hist, double q) {
        long all = 0;
        for (long x : hist) all += x;
        if (all == 0) return Double.NaN;
        long need = (long) Math.ceil(q * all), c = 0;
        for (int k = 0; k < hist.length; k++) {
            c += hist[k];
            if (c >= need) return k;
        }
        return hist.length - 1;
    }

    void report(CheckReport r) {
        lines.clear();
        // сутки и неделя
        int peak = 0, low = 0;
        for (int h = 0; h < 24; h++) {
            if (hourLogins[h] > hourLogins[peak]) peak = h;
            if (hourLogins[h] < hourLogins[low]) low = h;
        }
        r.expect("узоры: пик входов — 20–23, минимум — 4–7 по местному времени", peak >= 20 && peak <= 23 && low >= 4 && low <= 7,
                "пик " + peak + " ч, минимум " + low + " ч");
        double we = 0, wd = 0;
        long nwe = 0, nwd = 0, all = 0;
        for (int d = 7; d < days - 1; d++) {
            LocalDate ld = LocalDate.ofEpochDay(day0 + d);
            all += dau[d];
            if (Checks.weekend(ld)) {
                we += dau[d];
                nwe++;
            } else {
                wd += dau[d];
                nwd++;
            }
        }
        mean("выходные к будням, играющих в день", (we / nwe) / (wd / nwd), nwe + nwd, 1.3, false);
        print("играющих в день — среднее", (double) all / Math.max(1, nwe + nwd), "по " + (nwe + nwd) + " дням");
        // онлайн
        double avg = 0, max = 0, min = Double.MAX_VALUE;
        for (long[] o : online) {
            avg += o[1];
            max = Math.max(max, o[1]);
        }
        avg /= Math.max(1, online.size());
        double[] sorted = online.stream().mapToDouble(o -> o[1]).sorted().toArray();
        for (long[] o : online) min = Math.min(min, o[1]);
        print("онлайн: среднее", avg, "по " + online.size() + " часам");
        print("онлайн: пик", max, "наибольший час");
        if (sorted.length > 0) {
            print("онлайн: 5-й перцентиль к среднему", sorted[(int) (sorted.length * 0.05)] / avg, "");
            print("онлайн: 95-й перцентиль к среднему", sorted[(int) (sorted.length * 0.95)] / avg, "");
        }
        // жизнь сезона: неделя после старта к неделе до
        double up = 0, base = 0;
        int seasons = 0;
        for (int s = 6; s <= w.seasons; s++) {
            int ds = (int) (Math.floorDiv(w.seasonStart[s - 1], World.DAY) - day0);
            if (ds - 7 < 0 || ds + 7 >= days - 1) continue;
            for (int k = 0; k < 7; k++) {
                up += dau[ds + 1 + k];
                base += dau[ds - 7 + k];
            }
            seasons++;
        }
        mean("неделя после старта сезона к неделе до, играющих", up / base, seasons * 7L, 1.35, false);
        print("последняя неделя сезона: доля ranked среди заявок, %", 100.0 * ticketsRankedLastWeek / Math.max(1, ticketsLastWeek),
                "в среднем " + String.format(Locale.ROOT, "%.1f", 100.0 * ticketsRanked / Math.max(1, tickets)));
        // новый герой
        share("новый герой — доля выборов в первую неделю", newWeek1, allWeek1, 25, false);
        share("новый герой — доля выборов в недели 2–4", newWeek24, allWeek24, 6, false);
        // правки баланса: доля побед героя за неделю до и после
        double sum = 0;
        int changes = 0;
        for (Object[] ch : balanceChanges()) {
            int h = (Integer) ch[0];
            int d = (int) (Math.floorDiv((Long) ch[1], World.DAY) - day0);
            if (d - 7 < 0 || d + 7 >= days) continue;
            long nb = 0, wb = 0, na = 0, wa = 0;
            for (int k = 1; k <= 7; k++) {
                nb += heroDay[h][d - k];
                wb += heroWin[h][d - k];
                na += heroDay[h][d + k - 1];
                wa += heroWin[h][d + k - 1];
            }
            if (nb < 200 || na < 200) continue;
            sum += Math.abs(100.0 * wa / na - 100.0 * wb / nb);
            changes++;
        }
        lines.add(new Line("правка баланса: сдвиг доли побед героя за неделю, п. п.", changes == 0 ? Double.NaN : sum / changes, 4,
                2 * widen, partScale, "правок " + changes));
        // праздники и лето
        print("31.12 вечером к вечерам 20–30.12, входов в час", decEvening == 0 ? Double.NaN : dec31Evening * 11.0 / decEvening, "");
        print("1–8.01 днём к дням 20–30.12, входов в час", decDaytime == 0 ? Double.NaN : jan1Daytime * 11.0 / 8 / decDaytime, "");
        double summer = 0, spring = 0, dSummer = 0, dSpring = 0;
        for (int d = 0; d < days; d++) {
            LocalDate ld = LocalDate.ofEpochDay(day0 + d);
            boolean s = (ld.getMonth() == Month.JUNE && ld.getDayOfMonth() >= 15) || ld.getMonth() == Month.JULY || ld.getMonth() == Month.AUGUST;
            boolean sp = ld.getMonth() == Month.MAY || (ld.getMonth() == Month.JUNE && ld.getDayOfMonth() < 15);
            if (s) {
                summer += dayDaytime[d];
                dSummer += dau[d];
            }
            if (sp) {
                spring += dayDaytime[d];
                dSpring += dau[d];
            }
        }
        mean("лето: входов днём (10–17) на играющего к маю", (summer / dSummer) / (spring / dSpring), (long) dSummer, 1.15, false);
        // удержание
        long cohort = 0, d1 = 0, d7 = 0, d30 = 0;
        for (int i = 0; i < e.n; i++) {
            if (p.created[i] < e.start || p.created[i] > e.now - 31L * World.DAY) continue;
            if (p.planted[i] == People.SMURF || p.planted[i] == People.BOT_FARM || p.planted[i] == People.GIFT_FRAUD) continue;
            cohort++;
            if ((ret[i] & 1) != 0) d1++;
            if ((ret[i] & 2) != 0) d7++;
            if ((ret[i] & 4) != 0) d30++;
        }
        share("удержание D1", d1, cohort, 35, false);
        share("удержание D7", d7, cohort, 15, false);
        share("удержание D30", d30, cohort, 6, false);
        // подбор
        mean("ожидание подбора — медиана, с", pct(waitHist, 0.5), ticketsMatched, 40, true);
        mean("ожидание подбора — p90, с", pct(waitHist, 0.9), ticketsMatched, 180, true);
        print("ожидание ночью и в малых регионах — медиана, с", pct(waitSmallNight, 0.5), "");
        print("доля мест ботов, %", 100.0 * botSlots / Math.max(1, slots), "");
        // навык: группа друзей и пинг
        diff("группа друзей: доля побед выше, п. п.", 100.0 * partyWin / Math.max(1, partyN) - 100.0 * soloWin / Math.max(1, soloN),
                partyN, soloN, 3, 2, false);
        diff("пинг > 100 мс: доля побед ниже, п. п.", 100.0 * hiPingWin / Math.max(1, hiPingN) - 100.0 * loPingWin / Math.max(1, loPingN),
                hiPingN, loPingN, -3, 2, false);
        // деньги
        long payers = revenue.size();
        share("платящие среди учётных записей", payers, e.n, 3, false);
        long[] rev = revenue.values().stream().mapToLong(Long::longValue).sorted().toArray();
        long total = 0, top = 0;
        for (long x : rev) total += x;
        for (int k = 0; k < rev.length / 10; k++) top += rev[rev.length - 1 - k];
        share("10 % платящих — доля выручки", top, total, 55, false);
        int mostCount = 1, mostRev = 1;
        for (int t = 1; t <= 6; t++) {
            if (tierCount[t] > tierCount[mostCount]) mostCount = t;
            if (tierRevenue[t] > tierRevenue[mostRev]) mostRev = t;
        }
        r.expect("узоры: дешёвый пакет — больше всего штук, самый большой — больше всего денег", mostCount == 1 && mostRev == 6,
                "больше всего штук — ступень " + mostCount + ", денег — ступень " + mostRev);
        print("сезонных итогов decayed / reset_banned", outcomesDecayed, "reset_banned " + outcomesBanned);
        print("заблокировано волнами", wavesBanned, "");
        StringBuilder sb = new StringBuilder();
        int bad = 0;
        for (Line l : lines) {
            if (!l.printOnly() && !l.inside()) bad++;
            sb.append(String.format(Locale.ROOT, "%n      %s %s: %.2f", l.printOnly() ? "печ" : l.inside() ? "ok " : "ВНЕ", l.name(), l.value()));
            if (l.width() > 0 || !l.printOnly()) sb.append(String.format(Locale.ROOT, " (цель %.2f ± %.2f; %s)", l.target(), l.width(), l.note()));
            else if (!l.note().isEmpty()) sb.append(" (").append(l.note()).append(')');
        }
        r.expect("play: коридоры узоров (сутки и неделя, сезон, герои и баланс, лето, удержание, подбор, группы и пинг, деньги)",
                bad == 0, "вне коридора " + bad + " из " + lines.size() + sb);
    }

    private List<Object[]> balanceChanges() {
        List<Object[]> out = new ArrayList<>();
        for (int h = 0; h < w.heroes; h++) {
            for (int k = 1; k < w.heroForceAt[h].length; k++) out.add(new Object[]{h, w.heroForceAt[h][k]});
        }
        return out;
    }
}
