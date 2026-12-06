package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.SptInputs;
import io.hammerhall.data.spt.league.League.Club;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.league.League.Player;
import io.hammerhall.data.spt.league.League.Registration;
import io.hammerhall.data.spt.league.League.Season;
import io.hammerhall.data.spt.stadium.StadiumWorld;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Самопроверки лиги (спецификация, §6): справочник и мягкие ссылки, заявки и лимит иностранцев, переходы в окнах,
 * календарь, счёт = голы в событиях, минуты и замены, карточки и дисквалификации, таблица после каждого тура, поездки,
 * «после сейчас — только расписание», калибровка Σ xG ≈ голам, награды. Заложенное (техническое поражение) — ровно
 * одно и пропускается; прочих нарушений — ноль.
 */
final class LeagueChecks {
    private LeagueChecks() {
    }

    static String ex(Object... parts) {
        StringBuilder sb = new StringBuilder();
        for (Object p : parts) sb.append(p);
        return sb.toString();
    }

    // ================================================================ справочник

    static void reference(League L, SptInputs.Loaded in, CheckReport r) {
        List<String> bad = new ArrayList<>();
        for (League.Stadium s : L.stadiums) {
            int sum = 0;
            for (League.Sector x : s.sectors) sum += x.seats();
            if (sum != s.capacity) bad.add(s.nameRu + ": секторов " + sum + " ≠ " + s.capacity);
        }
        r.expectNone("стадионы: вместимость = сумма мест секторов", bad, L.stadiums.size() + " стадионов, " + L.sectors.size() + " секторов");
        bad = new ArrayList<>();
        for (League.Stadium s : L.stadiums) if (!in.cities.containsKey(s.city.id())) bad.add("стадион " + s.id);
        for (Club c : L.clubs) if (!in.cities.containsKey(c.city.world().id())) bad.add("клуб " + c.id);
        for (League.Referee x : L.referees) if (!in.cities.containsKey(x.cityId)) bad.add("судья " + x.id);
        for (League.Coach x : L.coaches) if (!in.countries.contains(x.country)) bad.add("тренер " + x.id);
        for (Player p : L.players) if (!in.countries.contains(p.country)) bad.add("игрок " + p.id);
        r.expectNone("мягкие ссылки: города и страны — во входах «Мира»", bad, "стадионы, клубы, судьи, тренеры, игроки");
        bad = new ArrayList<>();
        Map<Club, List<League.Spell>> byClub = new HashMap<>();
        Map<League.Coach, List<League.Spell>> byCoach = new HashMap<>();
        for (League.Spell s : L.spells) {
            byClub.computeIfAbsent(s.club, k -> new ArrayList<>()).add(s);
            byCoach.computeIfAbsent(s.coach, k -> new ArrayList<>()).add(s);
            if (s.to != null && s.to.isBefore(s.from)) bad.add("срок " + s.id + ": конец раньше начала");
        }
        for (List<League.Spell> l : byClub.values()) overlapSpells(l, bad, "клуб");
        for (List<League.Spell> l : byCoach.values()) overlapSpells(l, bad, "тренер");
        r.expectNone("тренеры: у клуба и у тренера сроки не пересекаются", bad, L.spells.size() + " сроков");
    }

    static void overlapSpells(List<League.Spell> l, List<String> bad, String what) {
        l.sort(Comparator.comparing((League.Spell s) -> s.from).thenComparingInt(s -> s.id));
        for (int i = 1; i < l.size(); i++) {
            League.Spell a = l.get(i - 1), b = l.get(i);
            if (a.to == null || !a.to.isBefore(b.from)) bad.add(what + ": сроки " + a.id + " и " + b.id);
        }
    }

    // ================================================================ игроки

    /** Конец заявки: снят — дата снятия; иначе — день заявки следующего сезона (или бесконечность). */
    static LocalDate regEnd(Registration g) {
        if (g.to != null) return g.to;
        return LocalDate.of(g.season.year + 1, 6, 15);
    }

    static boolean inWindow(League L, LocalDate d) {
        for (LocalDate[] w : L.windows) if (!d.isBefore(w[0]) && !d.isAfter(w[1])) return true;
        return false;
    }

    static void players(League L, SptInputs.Loaded in, CheckReport r) {
        Map<Player, List<Registration>> byPlayer = new HashMap<>();
        for (Registration g : L.registrations) byPlayer.computeIfAbsent(g.player, k -> new ArrayList<>()).add(g);
        List<String> bad = new ArrayList<>();
        for (List<Registration> l : byPlayer.values()) {
            l.sort(Comparator.comparing((Registration g) -> g.from).thenComparingInt(g -> g.id));
            for (int i = 0; i < l.size(); i++) {
                Registration a = l.get(i);
                if (a.to != null && !a.to.isAfter(a.from)) bad.add("заявка " + a.id + ": пустой срок");
                if (i > 0 && regEnd(l.get(i - 1)).isAfter(a.from)) bad.add("игрок " + a.player.id + ": заявки " + l.get(i - 1).id + " и " + a.id);
            }
        }
        r.expectNone("заявки: игрок в каждый момент — в одной заявке", bad, L.registrations.size() + " записей заявок");
        // лимит иностранцев в заявке: в каждый день смены состава
        bad = new ArrayList<>();
        Map<String, List<Registration>> byClubSeason = new HashMap<>();
        for (Registration g : L.registrations) byClubSeason.computeIfAbsent(g.club.id + "|" + g.season.id, k -> new ArrayList<>()).add(g);
        for (List<Registration> l : byClubSeason.values()) {
            Season s = l.getFirst().season;
            Set<LocalDate> days = new HashSet<>();
            for (Registration g : l) days.add(g.from);
            for (LocalDate d : days) {
                int f = 0;
                for (Registration g : l) if (g.foreign && !g.from.isAfter(d) && regEnd(g).isAfter(d)) f++;
                if (f > s.foreignSquad) bad.add("клуб " + l.getFirst().club.id + ", " + d + ": иностранцев " + f + " > " + s.foreignSquad);
            }
        }
        r.expectNone("лимит иностранцев в заявке («13 + 8» до 2026/27, затем «12 + 7»)", bad, byClubSeason.size() + " заявок клубов");
        // переходы — в окне, кроме свободных агентов
        bad = new ArrayList<>();
        int lastDay = 0, total = 0;
        Map<LocalDate, Integer> perDay = new TreeMap<>();
        for (League.Transfer t : L.transfers) {
            LocalDate d = Period.localDate(t.at, Calendar.MOSCOW);
            if (!t.kind.equals("free_agent") && !inWindow(L, d)) bad.add("переход " + t.id + " (" + t.kind + ") " + d);
            perDay.merge(d, 1, Integer::sum);
        }
        for (LocalDate[] w : L.windows) {
            Integer n = perDay.get(w[1]);
            if (n != null) lastDay += n;
        }
        for (League.Transfer t : L.transfers) if (!t.kind.equals("free_agent") && !t.kind.equals("loan_return")) total++;
        r.expectNone("переходы — в окне регистрации, кроме свободных агентов", bad, String.format(Locale.ROOT,
                "%d переходов; в последний день окна — %d (%.0f %% переходов и аренд)", L.transfers.size(), lastDay,
                100.0 * lastDay / StrictMath.max(1, total)));
        // дисквалифицированный не в заявке на матч (кроме заложенного)
        bad = new ArrayList<>();
        int planted = 0;
        for (League.Suspension s : L.suspensions) {
            if (s.missed.size() > s.games) bad.add("дисквалификация " + s.id + ": пропущено больше назначенного");
            for (Match m : s.missed) {
                if (m.play == null) continue;
                if (m.play.line(s.player) != null) {
                    if (s.planted) planted++;
                    else bad.add("игрок " + s.player.id + " в заявке матча " + m.id + " при дисквалификации " + s.id);
                }
                if (m.date.isBefore(s.decided) || m.date.equals(s.decided)) bad.add("матч " + m.id + " до решения " + s.id);
            }
        }
        r.expectNone("дисквалифицированный не попадает в заявку на матч", bad, L.suspensions.size() + " дисквалификаций");
        r.expect("заложено: игрок сыграл во время дисквалификации — ровно один случай", planted == 1, "случаев " + planted);
        // в составе — только заявленные за клуб на дату матча
        bad = new ArrayList<>();
        Map<Player, List<Registration>> regs = byPlayer;
        for (Match m : L.matches) {
            if (m.play == null) continue;
            for (Engine.Line l : m.play.lines) {
                Club c = l.team == 0 ? m.home : m.away;
                boolean ok = false;
                for (Registration g : regs.getOrDefault(l.player, List.of())) {
                    if (g.club == c && !g.from.isAfter(m.date) && regEnd(g).isAfter(m.date)) ok = true;
                }
                if (!ok) bad.add("матч " + m.id + ": игрок " + l.player.id + " не в заявке клуба " + c.id);
            }
        }
        r.expectNone("состав на матч — из заявки клуба на дату матча", bad, "все составы");
        // травмы: возвращение не раньше начала
        bad = new ArrayList<>();
        for (League.Injury i : L.injuries) if (i.returned != null && !i.returned.isAfter(i.started)) bad.add("травма " + i.id);
        r.expectNone("травмы: вернулся позже, чем получил", bad, L.injuries.size() + " травм");
    }

    // ================================================================ матчи

    static void matches(League L, SptInputs.Loaded in, StadiumWorld sw, Period p, CheckReport r) {
        long now = p.nowEpoch(), from = p.startEpoch();
        // каждая пара дивизиона — дома и в гостях
        List<String> bad = new ArrayList<>();
        for (Season s : L.seasons) {
            if (!s.league()) continue;
            Map<String, Integer> pairs = new HashMap<>();
            int n = 0;
            for (Match m : L.matches) {
                if (m.season() != s) continue;
                n++;
                if (pairs.merge(m.home.id + ">" + m.away.id, 1, Integer::sum) > 1) bad.add(s.label + " " + s.comp.code + ": пара " + m.home.id + ">" + m.away.id + " дважды");
            }
            boolean whole = n == s.teams * (s.teams - 1);
            if (whole) {
                for (Club a : s.clubs) for (Club b : s.clubs) {
                    if (a != b && !pairs.containsKey(a.id + ">" + b.id)) bad.add(s.label + ": нет матча " + a.id + ">" + b.id);
                }
            }
        }
        r.expectNone("календарь: каждая пара дивизиона играет дома и в гостях по разу", bad, "сезоны дивизионов");
        // не меньше двух суток между матчами клуба; один матч в день на стадионе; без матчей дивизионов в паузу
        bad = new ArrayList<>();
        Map<Club, List<Match>> byClub = new HashMap<>();
        Map<String, Match> stadiumDay = new HashMap<>();
        for (Match m : L.matches) {
            if (m.status.equals("postponed")) continue;
            byClub.computeIfAbsent(m.home, k -> new ArrayList<>()).add(m);
            byClub.computeIfAbsent(m.away, k -> new ArrayList<>()).add(m);
            Match o = stadiumDay.put(m.stadium.id + "|" + m.date, m);
            if (o != null) bad.add("стадион " + m.stadium.id + ", " + m.date + ": матчи " + o.id + " и " + m.id);
            if (m.season().league()) {
                for (LocalDate[] b : L.breaks) if (!m.date.isBefore(b[0]) && !m.date.isAfter(b[1])) bad.add("матч " + m.id + " в паузу " + m.date);
            }
        }
        for (List<Match> l : byClub.values()) {
            l.sort(Comparator.comparing((Match m) -> m.date).thenComparingInt(m -> m.id));
            for (int i = 1; i < l.size(); i++) {
                if (ChronoUnit.DAYS.between(l.get(i - 1).date, l.get(i).date) < 2) bad.add("матчи " + l.get(i - 1).id + " и " + l.get(i).id + " ближе двух суток");
            }
        }
        r.expectNone("календарь: между матчами клуба — не меньше двух суток, на стадионе — матч в день, в паузу и окна сборных "
                + "матчей дивизионов нет", bad, L.matches.size() + " матчей");
        // счёт = голы в событиях (с автоголами), кроме технического поражения; тайм, дополнительное время, пенальти
        bad = new ArrayList<>();
        int awarded = 0;
        for (Match m : L.matches) {
            Engine.Result e = m.play;
            if (e == null) {
                if (m.played()) bad.add("матч " + m.id + " сыгран без протокола");
                continue;
            }
            int[] g = new int[2], ht = new int[2], et = new int[2], pens = new int[2];
            for (int i = 0; i < e.n; i++) {
                int team = -1;
                if (e.kind[i] == Engine.GOAL) team = e.team[i];
                else if (e.kind[i] == Engine.OWN_GOAL) team = 1 - e.team[i];
                if (team >= 0) {
                    g[team]++;
                    if (e.period[i] == 1) ht[team]++;
                    if (e.period[i] >= 3) et[team]++;
                }
                if (e.period[i] == 5 && e.kind[i] == Engine.SHOT && e.outcome[i] == Engine.O_GOAL) pens[e.team[i]]++;
            }
            if (m.status.equals("awarded")) {
                awarded++;
                boolean ok3 = m.hg == 3 && m.ag == 0 || m.hg == 0 && m.ag == 3;
                boolean sanction = false;
                for (League.Sanction s : L.sanctions) if (s.match == m && s.kind.equals("technical_defeat")) sanction = true;
                if (!ok3 || !sanction || g[0] != m.evHg || g[1] != m.evAg) bad.add("техническое поражение " + m.id);
            } else if (g[0] != m.hg || g[1] != m.ag) {
                bad.add("матч " + m.id + ": счёт " + m.hg + ":" + m.ag + ", в событиях " + g[0] + ":" + g[1]);
            }
            if (ht[0] != m.hgHt || ht[1] != m.agHt) bad.add("матч " + m.id + ": первый тайм");
            if (e.extraTime ? et[0] != m.hgEt || et[1] != m.agEt : m.hgEt >= 0) bad.add("матч " + m.id + ": дополнительное время");
            if (m.hPens >= 0 ? pens[0] != m.hPens || pens[1] != m.aPens : pens[0] + pens[1] > 0) bad.add("матч " + m.id + ": пенальти");
        }
        r.expectNone("счёт = голы в событиях (с автоголами), кроме технического поражения; тайм, доп. время и серия — по "
                + "событиям", bad, "матчей с протоколом");
        r.expect("заложено: техническое поражение (по событиям 2:1, официально 0:3) — один матч", awarded == 1, "матчей " + awarded);
        minutes(L, r);
        cards(L, r);
        standings(L, r);
        trips(L, in, from, now, r);
        // после «сейчас» — только расписание
        bad = new ArrayList<>();
        for (Match m : L.matches) {
            long ko = m.startedAt > 0 ? m.startedAt : m.scheduledAt;
            if (m.played() && (m.startedAt <= 0 || m.startedAt >= now || m.endedAt >= now)) bad.add("сыгран после «сейчас»: " + m.id);
            if (!m.played() && m.play != null) bad.add("несыгранный с протоколом: " + m.id);
            if (m.status.equals("scheduled") && ko > 0 && ko < now) bad.add("впереди, но начало до «сейчас»: " + m.id);
        }
        for (League.Change c : L.changes) if (c.at >= now) bad.add("запись журнала после «сейчас»: " + c.id);
        for (League.Transfer t : L.transfers) if (t.at >= now) bad.add("переход после «сейчас»: " + t.id);
        for (League.Sanction s : L.sanctions) if (s.decidedAt >= now) bad.add("санкция после «сейчас»: " + s.id);
        r.expectNone("после «сейчас» — только расписание: ни сыгранных матчей, ни журнала, переходов и санкций", bad, "");
        // посещаемость не больше вместимости; без зрителей — ноль
        bad = new ArrayList<>();
        for (Match m : L.matches) {
            if (!m.played()) continue;
            int a = sw.attendance(m);
            if (a > m.stadium.capacity) bad.add("матч " + m.id + ": " + a + " > " + m.stadium.capacity);
            if (m.closedDoors && a != 0) bad.add("без зрителей, но " + a + ": " + m.id);
        }
        r.expectNone("посещаемость ≤ вместимости; матч без зрителей — ноль", bad, "сыгранные матчи");
        calibration(L, r);
    }

    /** Минуты: от выхода до ухода; Σ минут команды = 11 × длительность − время после удалений; замены и окна. */
    static void minutes(League L, CheckReport r) {
        List<String> bad = new ArrayList<>();
        for (Match m : L.matches) {
            Engine.Result e = m.play;
            if (e == null) continue;
            int dur = e.extraTime ? 120 : 90;
            int[] sum = new int[2], lost = new int[2], starters = new int[2];
            for (Engine.Line l : e.lines) {
                if (l.onMin < 0) {
                    if (l.minutes != 0) bad.add("матч " + m.id + ": не выходил, а минут " + l.minutes);
                    continue;
                }
                int off = l.offMin < 0 ? dur : l.offMin;
                if (l.minutes != off - l.onMin) bad.add("матч " + m.id + ": игрок " + l.player.id + " минут " + l.minutes);
                sum[l.team] += l.minutes;
                if (l.red) lost[l.team] += dur - l.offMin;
                if (l.start) starters[l.team]++;
            }
            for (int t = 0; t < 2; t++) {
                if (starters[t] != 11) continue;
                if (sum[t] != 11 * dur - lost[t]) bad.add("матч " + m.id + ": Σ минут " + sum[t] + " ≠ " + (11 * dur - lost[t]));
            }
            // замены и окна
            int[] subs = new int[2];
            List<Set<Long>> windows = List.of(new HashSet<>(), new HashSet<>());
            for (int i = 0; i < e.n; i++) {
                if (e.kind[i] != Engine.SUB) continue;
                subs[e.team[i]]++;
                if (e.periodMs[i] > 0) windows.get(e.team[i]).add(((long) e.period[i] << 32) | e.periodMs[i]);
            }
            int maxSubs = e.extraTime ? 6 : 5, maxWin = e.extraTime ? 4 : 3;
            for (int t = 0; t < 2; t++) {
                if (subs[t] > maxSubs) bad.add("матч " + m.id + ": замен " + subs[t]);
                if (windows.get(t).size() > maxWin) bad.add("матч " + m.id + ": окон замен " + windows.get(t).size());
            }
        }
        r.expectNone("минуты: от выхода до ухода, Σ по команде = 11 × длительность − время после удалений; замен ≤ 5 в 3 "
                + "окна и перерывы (+1 в дополнительное время)", bad, "составы и замены");
    }

    /** Карточки: вторая жёлтая — после жёлтой; после удаления у игрока событий нет; лимит иностранцев на поле. */
    static void cards(League L, CheckReport r) {
        List<String> bad = new ArrayList<>();
        List<String> field = new ArrayList<>();
        Map<Integer, Player> players = new HashMap<>();
        for (Player p : L.players) players.put(p.id, p);
        for (Match m : L.matches) {
            Engine.Result e = m.play;
            if (e == null) continue;
            Map<Integer, Integer> yellow = new HashMap<>();
            Set<Integer> off = new HashSet<>();
            for (int i = 0; i < e.n; i++) {
                int pl = e.player[i];
                byte k = e.kind[i];
                if (pl != 0 && off.contains(pl) && k != Engine.SUB) bad.add("матч " + m.id + ": событие игрока " + pl + " после удаления");
                if (k == Engine.YELLOW) yellow.merge(pl, 1, Integer::sum);
                if (k == Engine.SECOND_YELLOW && yellow.getOrDefault(pl, 0) != 1) bad.add("матч " + m.id + ": вторая жёлтая без первой у " + pl);
                if (k == Engine.RED || k == Engine.SECOND_YELLOW) off.add(pl);
            }
            // иностранцы на поле: старт, замены, удаления — по порядку событий
            Season ls = null;
            for (Season s : L.seasons) if (s.year == m.season().year && s.league() && s.clubs.contains(m.home)) ls = s;
            int limit = ls == null ? 7 : ls.foreignField;
            for (int t = 0; t < 2; t++) {
                Set<Integer> on = new HashSet<>();
                for (Engine.Line l : e.lines) if (l.team == t && l.start) on.add(l.player.id);
                if (foreign(on, players) > limit) field.add("матч " + m.id + ": в старте иностранцев " + foreign(on, players));
                for (int i = 0; i < e.n; i++) {
                    if (e.team[i] != t) continue;
                    if (e.kind[i] == Engine.SUB) {
                        on.remove(e.player[i]);
                        on.add(e.player2[i]);
                        if (foreign(on, players) > limit) field.add("матч " + m.id + ": после замены иностранцев " + foreign(on, players));
                    } else if (e.kind[i] == Engine.RED || e.kind[i] == Engine.SECOND_YELLOW) {
                        on.remove(e.player[i]);
                    }
                }
            }
        }
        r.expectNone("карточки: вторая жёлтая — это удаление после жёлтой; после удаления у игрока событий нет", bad, "протоколы");
        r.expectNone("лимит иностранцев на поле — в каждый момент матча", field, "старт и замены");
    }

    static int foreign(Set<Integer> on, Map<Integer, Player> players) {
        int n = 0;
        for (int id : on) if (players.get(id).foreign()) n++;
        return n;
    }

    /** Таблица после каждого тура = Σ официальных результатов (3/1/0) − снятые очки; места — по правилам равенства. */
    static void standings(League L, CheckReport r) {
        List<String> bad = new ArrayList<>();
        Map<League.Round, List<League.Standing>> byRound = new HashMap<>();
        for (League.Standing s : L.standings) byRound.computeIfAbsent(s.round, k -> new ArrayList<>()).add(s);
        for (Map.Entry<League.Round, List<League.Standing>> e : byRound.entrySet()) {
            League.Round rd = e.getKey();
            Season s = rd.season;
            List<Standings.Result> res = new ArrayList<>();
            for (Match m : L.matches) {
                if (m.season() == s && m.played() && !m.date.isAfter(rd.to)) res.add(new Standings.Result(m.home.id, m.away.id, m.hg, m.ag));
            }
            Map<Integer, Integer> ded = new HashMap<>();
            long limit = Standings.endOfDay(rd.to);
            for (League.Sanction sn : L.sanctions) {
                if (sn.season == s && sn.kind.equals("points_deduction") && sn.decidedAt < limit) ded.merge(sn.club.id, sn.points, Integer::sum);
            }
            List<Integer> clubs = new ArrayList<>();
            for (Club c : s.clubs) clubs.add(c.id);
            List<Standings.Row> want = Standings.rank(Standings.rows(clubs, res, ded), res);
            Map<Integer, League.Standing> have = new HashMap<>();
            for (League.Standing st : e.getValue()) have.put(st.club.id, st);
            for (int i = 0; i < want.size(); i++) {
                Standings.Row w = want.get(i);
                League.Standing h = have.get(w.club);
                if (h == null || h.place != i + 1 || h.points != w.points || h.played != w.played || h.won != w.won
                        || h.drawn != w.drawn || h.lost != w.lost || h.gf != w.gf || h.ga != w.ga || h.deducted != w.deducted) {
                    bad.add("тур " + rd.id + ", клуб " + w.club);
                }
            }
            if (have.size() != want.size()) bad.add("тур " + rd.id + ": строк " + have.size());
        }
        r.expectNone("таблица после каждого тура = Σ официальных результатов − снятые очки; место — по правилам равенства",
                bad, byRound.size() + " туров");
    }

    /** Поездки: рейс — из аэропорта города клуба в аэропорт города матча (с пересадкой — цепочка), до начала; обратно — после. */
    static void trips(League L, SptInputs.Loaded in, long from, long now, CheckReport r) {
        Map<Integer, SptInputs.Flight> flights = new HashMap<>();
        for (SptInputs.Flight f : in.flights) flights.put(f.id(), f);
        List<String> bad = new ArrayList<>();
        Map<String, List<League.Trip>> legs = new TreeMap<>();
        for (League.Trip t : L.trips) {
            if (t.departs >= t.arrives) bad.add("поездка " + t.id + ": прибытие не позже отправления");
            if (t.departs < from || t.departs >= now) bad.add("поездка " + t.id + " вне окна");
            boolean out = t.direction.equals("out");
            if (out && t.arrives > t.match.startedAt) bad.add("поездка " + t.id + ": прибыли после начала");
            if (!out && t.departs < t.match.endedAt) bad.add("поездка " + t.id + ": уехали до конца матча");
            if (t.mode.equals("flight")) {
                SptInputs.Flight f = flights.get(t.flightId);
                if (f == null) {
                    bad.add("поездка " + t.id + ": рейса " + t.flightId + " нет во входе авиа");
                    continue;
                }
                if (in.airports.get(f.from()).cityId() != t.fromCity || in.airports.get(f.to()).cityId() != t.toCity
                        || f.departs() != t.departs || f.arrives() != t.arrives) bad.add("поездка " + t.id + ": не тот рейс");
                legs.computeIfAbsent(t.match.id + "|" + t.club.id + "|" + t.direction, k -> new ArrayList<>()).add(t);
            } else {
                int a = out ? t.club.city.world().id() : t.match.stadium.city.id(), b = out ? t.match.stadium.city.id() : t.club.city.world().id();
                if (t.fromCity != a || t.toCity != b) bad.add("поездка " + t.id + ": города");
            }
        }
        for (List<League.Trip> l : legs.values()) {
            l.sort(Comparator.comparingLong(t -> t.departs));
            League.Trip first = l.getFirst(), last = l.getLast();
            boolean out = first.direction.equals("out");
            int a = out ? first.club.city.world().id() : first.match.stadium.city.id();
            int b = out ? first.match.stadium.city.id() : first.club.city.world().id();
            if (first.fromCity != a || last.toCity != b) bad.add("перелёт клуба " + first.club.id + " на матч " + first.match.id + ": не из города в город");
            for (int i = 1; i < l.size(); i++) {
                if (l.get(i).fromCity != l.get(i - 1).toCity || l.get(i).departs < l.get(i - 1).arrives) bad.add("пересадка " + l.get(i).id);
            }
        }
        r.expectNone("поездки: рейс авиа — из аэропорта города клуба в аэропорт города матча до начала, обратно — после; "
                + "рейсы есть во входе авиа", bad, L.trips.size() + " поездок");
    }

    /** Σ xG сезона ≈ голам (коридор ±10 %); доли исходов — справочно. */
    static void calibration(League L, CheckReport r) {
        for (Season s : L.seasons) {
            if (!s.league()) continue;
            double xg = 0;
            int goals = 0, n = 0, h = 0, a = 0;
            for (Match m : L.matches) {
                if (m.season() != s || m.play == null) continue;
                n++;
                xg += m.play.xgHome + m.play.xgAway;
                goals += m.evHg + m.evAg;
                if (m.evHg > m.evAg) h++;
                if (m.evAg > m.evHg) a++;
            }
            if (n < 50) continue;
            double dev = StrictMath.abs(goals - xg) / StrictMath.max(1, goals);
            r.expect("калибровка: Σ xG ≈ голам — " + s.comp.code + " " + s.label, dev <= 0.10, String.format(Locale.ROOT,
                    "голов %d, Σ xG %.1f (%.1f %%); матчей %d, побед хозяев %.1f %%, гостей %.1f %%", goals, xg, 100 * dev, n,
                    100.0 * h / n, 100.0 * a / n));
        }
    }

    // ================================================================ события

    static void events(League L, Period p, CheckReport r) {
        long nowMs = p.nowEpoch() * 1000;
        List<String> bad = new ArrayList<>();
        long late = 0, outOfOrder = 0, total = 0;
        for (Match m : L.matches) {
            Engine.Result e = m.play;
            if (e == null) continue;
            long prevOcc = Long.MIN_VALUE, prevRec = Long.MIN_VALUE;
            int prevPeriod = 0, prevMs = -1;
            for (int i = 0; i < e.n; i++) {
                total++;
                if (e.period[i] < prevPeriod || e.period[i] == prevPeriod && e.periodMs[i] < prevMs) bad.add("матч " + m.id + ": порядок, событие " + (i + 1));
                if (e.occurred[i] < prevOcc) bad.add("матч " + m.id + ": момент назад, событие " + (i + 1));
                if (e.received[i] < e.occurred[i]) bad.add("матч " + m.id + ": получено раньше события " + (i + 1));
                if (e.received[i] - e.occurred[i] > 60_000) late++;
                if (e.received[i] < prevRec) outOfOrder++;
                if (e.occurred[i] >= nowMs) bad.add("матч " + m.id + ": событие после «сейчас»");
                if (e.occurred[i] != e.periods[e.period[i] - 1][0] + e.periodMs[i]) bad.add("матч " + m.id + ": момент ≠ начало периода + мс");
                prevOcc = e.occurred[i];
                prevRec = StrictMath.max(prevRec, e.received[i]);
                prevPeriod = e.period[i];
                prevMs = e.periodMs[i];
                byte k = e.kind[i];
                if (k == Engine.GOAL || k == Engine.OWN_GOAL) {
                    int rel = e.related[i] - 1;
                    byte want = k == Engine.GOAL ? Engine.O_GOAL : Engine.O_OWN;
                    if (rel < 0 || e.kind[rel] != Engine.SHOT || e.outcome[rel] != want) bad.add("матч " + m.id + ": гол без удара, событие " + (i + 1));
                }
            }
            for (int[] s : e.shots) {
                long want = StrictMath.round(Engine.xg(s[3] / 10.0, s[4] / 10.0, s[1], s[2]) * 1000);
                if (want != s[5]) bad.add("матч " + m.id + ": xG удара " + (s[0] + 1) + " " + s[5] + " ≠ " + want);
                if (s[2] == 3 && s[5] != 790) bad.add("матч " + m.id + ": xG пенальти " + s[5]);
                if (e.kind[s[0]] != Engine.SHOT || e.outcome[s[0]] != s[6]) bad.add("матч " + m.id + ": удар ≠ событию");
            }
        }
        r.expectNone("события: по порядку времени, момент = начало периода + мс, получено не раньше события; гол — к удару "
                + "с исходом goal (автогол — own_goal); xG — учебная модель, пенальти — 0,79", bad, String.format(Locale.ROOT,
                "%d событий; опоздали больше чем на минуту — %d, пришли не по порядку — %d", total, late, outOfOrder));
    }

    // ================================================================ награды

    static void awards(League L, CheckReport r) {
        List<String> bad = new ArrayList<>();
        for (League.Award a : L.awards) {
            List<Awards.App> apps = Awards.apps(L, a.season);
            if (a.kind.equals("season_top_scorer")) {
                Map<Player, int[]> g = Awards.goals(apps);
                int max = 0;
                for (int[] v : g.values()) max = StrictMath.max(max, v[0]);
                int[] mine = g.get(a.player);
                if (mine == null || mine[0] != max || (int) a.value != max) bad.add("бомбардир " + a.season.label + ": " + (mine == null ? 0 : mine[0]) + " ≠ " + max);
                // по событиям: голы игрока в протоколах дивизиона
                int ev = 0;
                for (Match m : L.matches) {
                    if (m.season() != a.season || m.play == null) continue;
                    for (int i = 0; i < m.play.n; i++) if (m.play.kind[i] == Engine.GOAL && m.play.player[i] == a.player.id) ev++;
                }
                if (ev != max) bad.add("бомбардир " + a.season.label + ": в событиях " + ev);
            }
            if (a.kind.equals("month_player")) {
                List<Awards.App> month = new ArrayList<>();
                for (Awards.App x : apps) if (x.match().date.withDayOfMonth(1).equals(a.month)) month.add(x);
                Map<Player, double[]> rat = Awards.ratings(month);
                Player best = Awards.bestRated(rat, 3, null, null);
                if (best != a.player) bad.add("игрок месяца " + a.month);
            }
        }
        // гонка бомбардиров: голы по событиям на конец тура
        Map<League.Round, List<League.ScorerRow>> byRound = new HashMap<>();
        for (League.ScorerRow s : L.scorers) byRound.computeIfAbsent(s.round, k -> new ArrayList<>()).add(s);
        for (Map.Entry<League.Round, List<League.ScorerRow>> e : byRound.entrySet()) {
            League.Round rd = e.getKey();
            Map<Integer, Integer> goals = new HashMap<>();
            for (Match m : L.matches) {
                if (m.season() != rd.season || m.play == null || m.date.isAfter(rd.to)) continue;
                for (int i = 0; i < m.play.n; i++) if (m.play.kind[i] == Engine.GOAL) goals.merge(m.play.player[i], 1, Integer::sum);
            }
            int prev = Integer.MAX_VALUE;
            for (League.ScorerRow s : e.getValue()) {
                if (goals.getOrDefault(s.player.id, 0) != s.goals) bad.add("гонка, тур " + rd.id + ": игрок " + s.player.id);
            }
            List<League.ScorerRow> l = new ArrayList<>(e.getValue());
            l.sort(Comparator.comparingInt(s -> s.place));
            for (League.ScorerRow s : l) {
                if (s.goals > prev) bad.add("гонка, тур " + rd.id + ": порядок");
                prev = s.goals;
            }
            int max = 0;
            for (int g : goals.values()) max = StrictMath.max(max, g);
            if (!l.isEmpty() && l.getFirst().goals != max) bad.add("гонка, тур " + rd.id + ": лидер " + l.getFirst().goals + " ≠ " + max);
        }
        // команда тура: на каждой позиции — лучшие оценки тура
        for (League.ElevenRow e : L.elevens) {
            if (e.round == null) continue;
            int better = 0;
            for (Match m : L.matches) {
                if (m.round != e.round || m.play == null) continue;
                for (Engine.Line l : m.play.lines) {
                    if (l.pos.equals(e.pos) && l.rating > e.rating) better++;
                }
            }
            int slotsAbove = switch (e.pos) {
                case "GK" -> 0;
                case "DF" -> e.slot - 2;
                case "MF" -> e.slot - 6;
                default -> e.slot - 9;
            };
            if (better > slotsAbove) bad.add("команда тура " + e.round.id + ", место " + e.slot);
        }
        r.expectNone("награды: бомбардир = максимум голов по событиям, игрок месяца — лучшая средняя оценка, гонка бомбардиров "
                + "= голы по событиям на конец тура, команда тура — лучшие оценки на позициях", bad,
                L.awards.size() + " наград, " + L.scorers.size() + " строк гонки, " + L.elevens.size() + " мест в командах");
    }
}
