package io.hammerhall.data.spt.league;

import io.hammerhall.data.spt.league.League.Club;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.league.League.Round;
import io.hammerhall.data.spt.league.League.Season;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Таблица дивизиона: 3 очка за победу, 1 за ничью, минус снятые очки. При равенстве очков — очки в личных встречах
 * равных, победы в них, разница и забитые в них, затем победы, разница и забитые во всех матчах; дальше — жребий (в
 * наборе — меньший id клуба). Таблица после тура — все официальные результаты сезона с датой матча не позже последнего
 * дня тура и снятия очков, решённые до конца этого дня (по Москве).
 */
public final class Standings {
    private Standings() {
    }

    /** Результат для таблицы: хозяева, гости, голы (официальные). */
    public record Result(int home, int away, int hg, int ag) {
    }

    /** Строка таблицы: клуб и показатели. */
    public static final class Row {
        public final int club;
        public int played, won, drawn, lost, gf, ga, deducted, points;

        Row(int club) {
            this.club = club;
        }
    }

    /**
     * Порядок мест по правилам (общий для генерации и самопроверки): {@code rows} — строки клубов, {@code results} —
     * результаты, вошедшие в таблицу.
     */
    public static List<Row> rank(List<Row> rows, List<Result> results) {
        Map<Integer, Row> byClub = new HashMap<>();
        for (Row r : rows) byClub.put(r.club, r);
        List<Row> out = new ArrayList<>(rows);
        out.sort(Comparator.comparingInt((Row r) -> -r.points).thenComparingInt(r -> r.club));
        List<Row> ranked = new ArrayList<>();
        int i = 0;
        while (i < out.size()) {
            int j = i;
            while (j < out.size() && out.get(j).points == out.get(i).points) j++;
            List<Row> group = new ArrayList<>(out.subList(i, j));
            if (group.size() > 1) {
                Set<Integer> ids = new HashSet<>();
                for (Row r : group) ids.add(r.club);
                Map<Integer, int[]> h2h = new HashMap<>();
                for (int id : ids) h2h.put(id, new int[4]);
                for (Result res : results) {
                    if (!ids.contains(res.home()) || !ids.contains(res.away())) continue;
                    int[] a = h2h.get(res.home()), b = h2h.get(res.away());
                    a[0] += res.hg() > res.ag() ? 3 : res.hg() == res.ag() ? 1 : 0;
                    b[0] += res.ag() > res.hg() ? 3 : res.hg() == res.ag() ? 1 : 0;
                    if (res.hg() > res.ag()) a[1]++;
                    if (res.ag() > res.hg()) b[1]++;
                    a[2] += res.hg() - res.ag();
                    b[2] += res.ag() - res.hg();
                    a[3] += res.hg();
                    b[3] += res.ag();
                }
                group.sort(Comparator.comparingInt((Row r) -> -h2h.get(r.club)[0])
                        .thenComparingInt(r -> -h2h.get(r.club)[1])
                        .thenComparingInt(r -> -h2h.get(r.club)[2])
                        .thenComparingInt(r -> -h2h.get(r.club)[3])
                        .thenComparingInt(r -> -r.won)
                        .thenComparingInt(r -> -(r.gf - r.ga))
                        .thenComparingInt(r -> -r.gf)
                        .thenComparingInt(r -> r.club));
            }
            ranked.addAll(group);
            i = j;
        }
        return ranked;
    }

    /** Строки по результатам и снятым очкам. */
    public static List<Row> rows(List<Integer> clubs, List<Result> results, Map<Integer, Integer> deducted) {
        Map<Integer, Row> m = new HashMap<>();
        List<Row> out = new ArrayList<>();
        for (int c : clubs) {
            Row r = new Row(c);
            m.put(c, r);
            out.add(r);
        }
        for (Result res : results) {
            Row a = m.get(res.home()), b = m.get(res.away());
            a.played++;
            b.played++;
            a.gf += res.hg();
            a.ga += res.ag();
            b.gf += res.ag();
            b.ga += res.hg();
            if (res.hg() > res.ag()) {
                a.won++;
                b.lost++;
            } else if (res.hg() < res.ag()) {
                b.won++;
                a.lost++;
            } else {
                a.drawn++;
                b.drawn++;
            }
        }
        for (Row r : out) {
            r.deducted = deducted.getOrDefault(r.club, 0);
            r.points = 3 * r.won + r.drawn - r.deducted;
        }
        return out;
    }

    /** Конец дня по Москве — граница таблицы тура. */
    static long endOfDay(LocalDate d) {
        return d.plusDays(1).atTime(LocalTime.MIDNIGHT).atZone(Calendar.MOSCOW).toEpochSecond();
    }

    /** Таблица сезона на дату {@code upTo} (включительно; {@code null} — весь сезон), упорядоченная по местам. */
    public static List<Row> table(League L, Season s, LocalDate upTo) {
        List<Result> results = new ArrayList<>();
        for (Match m : L.matches) {
            if (m.season() != s || !m.played()) continue;
            if (upTo != null && m.date.isAfter(upTo)) continue;
            results.add(new Result(m.home.id, m.away.id, m.hg, m.ag));
        }
        Map<Integer, Integer> ded = new HashMap<>();
        long limit = upTo == null ? Long.MAX_VALUE : endOfDay(upTo);
        for (League.Sanction sn : L.sanctions) {
            if (sn.season == s && sn.kind.equals("points_deduction") && sn.decidedAt < limit) ded.merge(sn.club.id, sn.points, Integer::sum);
        }
        List<Integer> clubs = new ArrayList<>();
        for (Club c : s.clubs) clubs.add(c.id);
        return rank(rows(clubs, results, ded), results);
    }

    /** Клубы в порядке мест итоговой (или на дату) таблицы. */
    public static List<Club> order(League L, Season s, LocalDate upTo) {
        Map<Integer, Club> byId = new HashMap<>();
        for (Club c : s.clubs) byId.put(c.id, c);
        List<Club> out = new ArrayList<>();
        for (Row r : table(L, s, upTo)) out.add(byId.get(r.club));
        return out;
    }

    /** Таблицы после каждого завершённого тура дивизионов. */
    static void computeAll(League L) {
        Map<Integer, Club> byId = new HashMap<>();
        for (Club c : L.clubs) byId.put(c.id, c);
        for (Season s : L.seasons) {
            if (!s.league()) continue;
            for (Round r : s.roundList) {
                boolean any = false, open = false;
                for (Match m : L.matches) {
                    if (m.round != r) continue;
                    if (m.played()) any = true;
                    else if (m.status.equals("scheduled") && !m.date.isAfter(r.to)) open = true;
                }
                if (!any || open) continue;
                int place = 0;
                for (Row row : table(L, s, r.to)) {
                    League.Standing st = new League.Standing();
                    st.round = r;
                    st.club = byId.get(row.club);
                    st.place = ++place;
                    st.played = row.played;
                    st.won = row.won;
                    st.drawn = row.drawn;
                    st.lost = row.lost;
                    st.gf = row.gf;
                    st.ga = row.ga;
                    st.deducted = row.deducted;
                    st.points = row.points;
                    L.standings.add(st);
                }
            }
        }
    }
}
