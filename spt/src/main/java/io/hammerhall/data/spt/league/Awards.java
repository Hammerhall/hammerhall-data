package io.hammerhall.data.spt.league;

import io.hammerhall.data.spt.league.League.Club;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.league.League.Player;
import io.hammerhall.data.spt.league.League.Round;
import io.hammerhall.data.spt.league.League.Season;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Награды и статистика дивизионов — по событиям и оценкам матчей лиги (кубок, Суперкубок и стыки не считаются):
 * <ul>
 *   <li>бомбардир сезона — больше всех голов по событиям (автоголы не в счёт); при равенстве — меньше пенальти,
 *       меньше минут, меньший id;</li>
 *   <li>лучший игрок сезона — лучшая средняя оценка, от 60 % матчей клуба; вратарь — больше всех «сухих» матчей
 *       (отыграл весь матч, команда не пропустила; от 50 % матчей; при равенстве — средняя оценка); молодой — до 21 года
 *       на старт сезона, от 40 % матчей, лучшая средняя оценка;</li>
 *   <li>игрок месяца — лучшая средняя оценка от трёх матчей месяца; тренер месяца — больше очков за матч (от трёх
 *       матчей; при равенстве — разница, забитые, id клуба), тренер — тот, кто вёл клуб в последнем матче месяца;</li>
 *   <li>гонка бомбардиров — первые 20 после каждого тура с таблицей; команда тура (4-3-3) — лучшие оценки тура на
 *       позициях матча; команда сезона — лучшие средние оценки (от 50 % матчей) по основной позиции.</li>
 * </ul>
 */
public final class Awards {
    private Awards() {
    }

    /** Строка игрока в матче лиги (для наград). */
    record App(Match match, Player player, Club club, Engine.Line line) {
    }

    static List<App> apps(League L, Season s) {
        List<App> out = new ArrayList<>();
        for (Match m : L.matches) {
            if (m.season() != s || m.play == null) continue;
            for (Engine.Line l : m.play.lines) {
                if (l.minutes <= 0) continue;
                out.add(new App(m, l.player, l.team == 0 ? m.home : m.away, l));
            }
        }
        return out;
    }

    static long at(LocalDate d, int hour) {
        return d.atTime(LocalTime.of(hour, 0)).atZone(Calendar.MOSCOW).toEpochSecond();
    }

    static void compute(League L, long now) {
        LocalDate nowDate = io.hammerhall.data.core.time.Period.localDate(now, Calendar.MOSCOW);
        for (Season s : L.seasons) {
            if (!s.league()) continue;
            List<App> apps = apps(L, s);
            boolean complete = s.endsOn != null && s.endsOn.isBefore(nowDate) && s.roundList.size() == s.rounds;
            for (Match m : L.matches) if (m.season() == s && m.status.equals("scheduled")) complete = false;
            if (complete) seasonAwards(L, s, apps);
            monthAwards(L, s, apps, nowDate);
            race(L, s, apps);
            elevens(L, s, apps, complete);
        }
        L.awards.sort(Comparator.comparingLong((League.Award a) -> a.announcedAt).thenComparingInt(a -> a.season.id)
                .thenComparing(a -> a.kind));
        for (int i = 0; i < L.awards.size(); i++) L.awards.get(i).id = i + 1;
        for (int i = 0; i < L.elevens.size(); i++) L.elevens.get(i).id = i + 1;
    }

    /** Голы игрока в лиге сезона по событиям: [голы, пенальти, передачи]. */
    static Map<Player, int[]> goals(List<App> apps) {
        Map<Player, int[]> out = new LinkedHashMap<>();
        for (App a : apps) {
            int[] g = out.computeIfAbsent(a.player(), k -> new int[5]);
            g[0] += a.line().goals;
            g[1] += a.line().pens;
            g[2] += a.line().assists;
            g[3]++;
            g[4] += a.line().minutes;
        }
        return out;
    }

    /** Порядок бомбардиров: голы ↓, пенальти ↑, минуты ↑, id ↑. */
    static final Comparator<Map.Entry<Player, int[]>> SCORERS = Comparator
            .comparingInt((Map.Entry<Player, int[]> e) -> -e.getValue()[0])
            .thenComparingInt(e -> e.getValue()[1])
            .thenComparingInt(e -> e.getValue()[4])
            .thenComparingInt(e -> e.getKey().id);

    static void seasonAwards(League L, Season s, List<App> apps) {
        long when = at(s.endsOn.plusDays(3), 12);
        int clubGames = (s.teams - 1) * 2;
        Map<Player, int[]> g = goals(apps);
        List<Map.Entry<Player, int[]>> sc = new ArrayList<>(g.entrySet());
        sc.sort(SCORERS);
        if (!sc.isEmpty() && sc.getFirst().getValue()[0] > 0) {
            Player p = sc.getFirst().getKey();
            add(L, s, "season_top_scorer", null, p, null, lastClub(apps, p), sc.getFirst().getValue()[0], when);
        }
        Map<Player, double[]> rat = ratings(apps);
        Player best = bestRated(rat, (int) StrictMath.ceil(clubGames * 0.6), null, null);
        if (best != null) add(L, s, "season_player", null, best, null, lastClub(apps, best), round2(avg(rat.get(best))), when);
        // вратарь: «сухие» матчи
        Map<Player, int[]> cs = new HashMap<>();
        for (App a : apps) {
            if (!a.line().pos.equals("GK")) continue;
            int[] v = cs.computeIfAbsent(a.player(), k -> new int[2]);
            v[1]++;
            int dur = a.match().play.extraTime ? 120 : 90;
            int against = a.club() == a.match().home ? a.match().evAg : a.match().evHg;
            if (a.line().minutes == dur && against == 0) v[0]++;
        }
        Player gk = null;
        for (Map.Entry<Player, int[]> e : cs.entrySet()) {
            if (e.getValue()[1] < clubGames / 2) continue;
            if (gk == null) {
                gk = e.getKey();
                continue;
            }
            int[] a = e.getValue(), b = cs.get(gk);
            double ra = rat.containsKey(e.getKey()) ? avg(rat.get(e.getKey())) : 0, rb = rat.containsKey(gk) ? avg(rat.get(gk)) : 0;
            if (a[0] > b[0] || a[0] == b[0] && (ra > rb || ra == rb && e.getKey().id < gk.id)) gk = e.getKey();
        }
        if (gk != null) add(L, s, "season_goalkeeper", null, gk, null, lastClub(apps, gk), cs.get(gk)[0], when);
        LocalDate youngFrom = s.startsOn.minusYears(22);
        Player young = bestRated(rat, (int) StrictMath.ceil(clubGames * 0.4), youngFrom, null);
        if (young != null) add(L, s, "season_young", null, young, null, lastClub(apps, young), round2(avg(rat.get(young))), when);
    }

    /** Средние оценки: [сумма, матчей с оценкой]. */
    static Map<Player, double[]> ratings(List<App> apps) {
        Map<Player, double[]> out = new LinkedHashMap<>();
        for (App a : apps) {
            if (a.line().rating < 0) continue;
            double[] v = out.computeIfAbsent(a.player(), k -> new double[2]);
            v[0] += a.line().rating;
            v[1]++;
        }
        return out;
    }

    static double avg(double[] v) {
        return v[0] / v[1];
    }

    static double round2(double v) {
        return StrictMath.round(v * 100) / 100.0;
    }

    /** Лучшая средняя оценка (по округлённой до сотых; при равенстве — больше матчей, меньший id). */
    static Player bestRated(Map<Player, double[]> rat, int minGames, LocalDate bornFrom, String pos) {
        Player best = null;
        for (Map.Entry<Player, double[]> e : rat.entrySet()) {
            Player p = e.getKey();
            if (e.getValue()[1] < minGames) continue;
            if (bornFrom != null && p.birth.isBefore(bornFrom)) continue;
            if (pos != null && !p.pos.equals(pos)) continue;
            if (best == null) {
                best = p;
                continue;
            }
            double a = round2(avg(e.getValue())), b = round2(avg(rat.get(best)));
            if (a > b || a == b && (e.getValue()[1] > rat.get(best)[1] || e.getValue()[1] == rat.get(best)[1] && p.id < best.id)) best = p;
        }
        return best;
    }

    static Club lastClub(List<App> apps, Player p) {
        Club c = null;
        LocalDate last = null;
        for (App a : apps) {
            if (a.player() != p) continue;
            if (last == null || !a.match().date.isBefore(last)) {
                last = a.match().date;
                c = a.club();
            }
        }
        return c;
    }

    static void add(League L, Season s, String kind, LocalDate month, Player p, League.Coach co, Club c, double value, long when) {
        League.Award a = new League.Award();
        a.season = s;
        a.kind = kind;
        a.month = month;
        a.player = p;
        a.coach = co;
        a.club = c;
        a.value = value;
        a.announcedAt = when;
        L.awards.add(a);
    }

    static void monthAwards(League L, Season s, List<App> apps, LocalDate nowDate) {
        TreeMap<LocalDate, List<App>> byMonth = new TreeMap<>();
        for (App a : apps) byMonth.computeIfAbsent(a.match().date.withDayOfMonth(1), k -> new ArrayList<>()).add(a);
        for (Map.Entry<LocalDate, List<App>> e : byMonth.entrySet()) {
            LocalDate month = e.getKey();
            LocalDate next = month.plusMonths(1);
            if (!next.isBefore(nowDate)) continue;
            long when = at(next.plusDays(3), 13);
            Map<Player, double[]> rat = ratings(e.getValue());
            Player best = bestRated(rat, 3, null, null);
            if (best != null) add(L, s, "month_player", month, best, null, lastClub(e.getValue(), best), round2(avg(rat.get(best))), when);
            // тренер месяца: очки за матч
            Map<Club, int[]> pts = new HashMap<>();
            Map<Club, Match> lastMatch = new HashMap<>();
            for (Match m : L.matches) {
                if (m.season() != s || !m.played() || !m.date.withDayOfMonth(1).equals(month)) continue;
                int[] h = pts.computeIfAbsent(m.home, k -> new int[4]), a = pts.computeIfAbsent(m.away, k -> new int[4]);
                h[0] += m.hg > m.ag ? 3 : m.hg == m.ag ? 1 : 0;
                a[0] += m.ag > m.hg ? 3 : m.hg == m.ag ? 1 : 0;
                h[1]++;
                a[1]++;
                h[2] += m.hg - m.ag;
                a[2] += m.ag - m.hg;
                h[3] += m.hg;
                a[3] += m.ag;
                for (Club c : new Club[]{m.home, m.away}) {
                    Match lm = lastMatch.get(c);
                    if (lm == null || !m.date.isBefore(lm.date)) lastMatch.put(c, m);
                }
            }
            Club bc = null;
            for (Club c : pts.keySet()) {
                int[] v = pts.get(c);
                if (v[1] < 3) continue;
                if (bc == null) {
                    bc = c;
                    continue;
                }
                int[] b = pts.get(bc);
                long l1 = (long) v[0] * b[1], l2 = (long) b[0] * v[1];
                if (l1 > l2 || l1 == l2 && (v[2] > b[2] || v[2] == b[2] && (v[3] > b[3] || v[3] == b[3] && c.id < bc.id))) bc = c;
            }
            if (bc != null) {
                League.Coach co = coachOn(L, bc, lastMatch.get(bc).date);
                if (co != null) {
                    int[] v = pts.get(bc);
                    add(L, s, "month_coach", month, null, co, bc, round2((double) v[0] / v[1]), when);
                }
            }
        }
    }

    /** Тренер клуба в день {@code d} (срок, покрывающий день). */
    public static League.Coach coachOn(League L, Club c, LocalDate d) {
        for (League.Spell sp : L.spells) {
            if (sp.club != c || sp.from.isAfter(d)) continue;
            if (sp.to == null || !sp.to.isBefore(d)) return sp.coach;
        }
        return null;
    }

    static void race(League L, Season s, List<App> apps) {
        for (Round r : s.roundList) {
            boolean has = false;
            for (League.Standing st : L.standings) if (st.round == r) {
                has = true;
                break;
            }
            if (!has) continue;
            List<App> upTo = new ArrayList<>();
            for (App a : apps) if (!a.match().date.isAfter(r.to)) upTo.add(a);
            Map<Player, int[]> g = goals(upTo);
            List<Map.Entry<Player, int[]>> sc = new ArrayList<>(g.entrySet());
            sc.removeIf(e -> e.getValue()[0] == 0);
            sc.sort(SCORERS);
            for (int i = 0; i < StrictMath.min(20, sc.size()); i++) {
                Map.Entry<Player, int[]> e = sc.get(i);
                League.ScorerRow row = new League.ScorerRow();
                row.round = r;
                row.player = e.getKey();
                row.club = lastClub(upTo, e.getKey());
                row.place = i + 1;
                row.goals = e.getValue()[0];
                row.pens = e.getValue()[1];
                row.assists = e.getValue()[2];
                row.matches = e.getValue()[3];
                row.minutes = e.getValue()[4];
                L.scorers.add(row);
            }
        }
    }

    static final String[] SLOTS = {"GK", "DF", "DF", "DF", "DF", "MF", "MF", "MF", "FW", "FW", "FW"};

    static void elevens(League L, Season s, List<App> apps, boolean complete) {
        for (Round r : s.roundList) {
            boolean has = false;
            for (League.Standing st : L.standings) if (st.round == r) {
                has = true;
                break;
            }
            if (!has) continue;
            List<App> in = new ArrayList<>();
            for (App a : apps) if (a.match().round == r && a.line().rating >= 0) in.add(a);
            pick(L, s, r, in, null);
        }
        if (complete) {
            int clubGames = (s.teams - 1) * 2;
            Map<Player, double[]> rat = ratings(apps);
            List<App> synth = new ArrayList<>();
            Map<Player, Double> avgs = new HashMap<>();
            for (Map.Entry<Player, double[]> e : rat.entrySet()) {
                if (e.getValue()[1] < clubGames / 2.0) continue;
                avgs.put(e.getKey(), round2(avg(e.getValue())));
            }
            pick(L, s, null, synth, avgs);
            for (League.ElevenRow row : L.elevens) {
                if (row.season == s && row.round == null) row.club = lastClub(apps, row.player);
            }
        }
    }

    /** Основная позиция игрока за сезон: чаще всего в матчах (при равенстве — по алфавиту). */
    static String primary(Map<String, Integer> counts) {
        String best = null;
        for (Map.Entry<String, Integer> e : counts.entrySet()) if (best == null || e.getValue() > counts.get(best)) best = e.getKey();
        return best;
    }

    /** Команда тура (по оценкам строк) или сезона (по средним {@code avgs}): 4-3-3, лучшие на позициях. */
    static void pick(League L, Season s, Round r, List<App> in, Map<Player, Double> avgs) {
        Map<String, List<Object[]>> byPos = new HashMap<>();
        if (avgs == null) {
            for (App a : in) byPos.computeIfAbsent(a.line().pos, k -> new ArrayList<>())
                    .add(new Object[]{a.player(), a.line().rating, a.line().minutes, a.club()});
        } else {
            Map<Player, Map<String, Integer>> pc = new HashMap<>();
            for (Match m : L.matches) {
                if (m.season() != s || m.play == null) continue;
                for (Engine.Line l : m.play.lines) if (l.minutes > 0) pc.computeIfAbsent(l.player, k -> new TreeMap<>()).merge(l.pos, 1, Integer::sum);
            }
            for (Map.Entry<Player, Double> e : avgs.entrySet()) {
                String pos = primary(pc.get(e.getKey()));
                byPos.computeIfAbsent(pos, k -> new ArrayList<>()).add(new Object[]{e.getKey(), e.getValue(), 0, null});
            }
        }
        Comparator<Object[]> cmp = Comparator.comparingDouble((Object[] o) -> -(Double) o[1])
                .thenComparingInt(o -> -(Integer) o[2]).thenComparingInt(o -> ((Player) o[0]).id);
        for (List<Object[]> l : byPos.values()) l.sort(cmp);
        int[] needs = {1, 4, 3, 3};
        String[] pos = {"GK", "DF", "MF", "FW"};
        for (int i = 0; i < 4; i++) {
            List<Object[]> l = byPos.getOrDefault(pos[i], List.of());
            if (l.size() < needs[i]) return;
        }
        int slot = 1;
        for (int i = 0; i < 4; i++) {
            List<Object[]> l = byPos.get(pos[i]);
            for (int k = 0; k < needs[i]; k++) {
                Object[] o = l.get(k);
                League.ElevenRow row = new League.ElevenRow();
                row.season = s;
                row.round = r;
                row.slot = slot++;
                row.pos = pos[i];
                row.player = (Player) o[0];
                row.club = (Club) o[3];
                row.rating = (Double) o[1];
                L.elevens.add(row);
            }
        }
    }
}
