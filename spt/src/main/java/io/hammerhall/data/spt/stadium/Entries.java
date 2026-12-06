package io.hammerhall.data.spt.stadium;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.spt.league.League;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.league.League.Sector;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Проходы на стадион: держатели действующих билетов (≈ 95 % приходят) и абонементов (≈ 85 %) приходят к своим воротам
 * — пик за 30–15 минут до начала; ворота пропускают по очереди (турникеты: очередь — обратное давление). Отказы —
 * повторный вход (passback), недействительный или нечитаемый билет (invalid), билет на другой матч (wrong_match),
 * копия штрихкода (duplicate). Заложено малой долей (итог ok): штрихкод прошёл дважды, проход по чужому именному
 * билету, проход с билетом на другой матч. Проходы матчей одних суток (UTC) сортируются по моменту — id сквозной.
 * Детерминированы: один и тот же прогон дважды — подсчёт посещаемости и запись — даёт одно и то же.
 */
final class Entries {
    static final byte OK = 0, DUP = 1, WRONG = 2, INVALID = 3, PASSBACK = 4;
    static final String[] RESULT = {"ok", "duplicate", "wrong_match", "invalid", "passback"};

    /** Проход. */
    static final class E {
        long at;
        int match, ticket = -1, season = -1, fan, seq;
        String gate;
        byte result;
        boolean planted;
    }

    interface Sink {
        void entry(long id, E e) throws IOException;
    }

    final StadiumWorld w;
    long total, ok;
    final int[] lastTicket;
    final Map<String, Integer> planted = new HashMap<>();

    Entries(StadiumWorld w) {
        this.w = w;
        lastTicket = new int[w.nFans];
        Arrays.fill(lastTicket, -1);
    }

    void run(Sink out) throws IOException {
        long id = 1;
        for (List<Match> day : w.entryDays.values()) {
            List<Match> ms = new ArrayList<>(day);
            ms.sort(Comparator.comparingLong((Match m) -> m.startedAt).thenComparingInt(m -> m.id));
            List<E> buf = new ArrayList<>();
            for (Match m : ms) {
                int before = buf.size();
                gen(m, buf);
                int okCount = 0;
                for (int i = before; i < buf.size(); i++) if (buf.get(i).result == OK) okCount++;
                if (out == null) w.attendance.put(m, okCount);
            }
            buf.sort(Comparator.comparingLong((E e) -> e.at).thenComparingInt(e -> e.match).thenComparingInt(e -> e.seq));
            for (E e : buf) {
                total++;
                if (e.result == OK) ok++;
                if (out != null) out.entry(id, e);
                id++;
            }
        }
    }

    /** Проходы матча — в {@code buf}; номер внутри матча — {@code seq}. */
    void gen(Match m, List<E> buf) {
        Rng r = w.rng("entries", m.key);
        long ko = m.startedAt;
        StadiumWorld.Tickets t = w.tickets;
        int[] range = w.matchTickets.getOrDefault(m, new int[]{0, 0});
        double frost = m.weather != null && m.weather.temp < -5 ? 0.06 : 0;
        // кто приходит: [время прихода, ворота, билет или абонемент, болельщик]
        List<E> people = new ArrayList<>();
        int seq = 0;
        Map<Integer, Sector> sectors = new HashMap<>();
        for (Sector s : m.stadium.sectors) sectors.put(s.id, s);
        for (int i = range[0]; i < range[1]; i++) {
            byte st = t.status[i];
            Sector sec = sectors.get((int) t.sector[i]);
            if (st != 0) {
                // недействительный билет: иногда всё же пытаются пройти
                if (r.chance(0.08)) {
                    E e = new E();
                    e.ticket = i;
                    e.fan = t.fan[i];
                    e.gate = sec.gate;
                    e.at = ko - arrival(r);
                    e.result = INVALID;
                    people.add(e);
                }
                continue;
            }
            if (!r.chance(0.95 - frost)) continue;
            E e = new E();
            e.ticket = i;
            e.fan = t.fan[i];
            e.gate = sec.gate;
            e.at = ko - arrival(r);
            people.add(e);
        }
        League.Season s = m.season();
        if (s.league() && !m.neutral) {
            for (StadiumWorld.SeasonTicket st : w.seasonByClub.getOrDefault(StadiumWorld.key(m.home, s), List.of())) {
                if (!r.chance(0.85 - frost)) continue;
                E e = new E();
                e.season = st.id;
                e.fan = st.fan;
                e.gate = st.sector.gate;
                e.at = ko - arrival(r);
                people.add(e);
            }
        }
        // очередь у ворот: турникеты пропускают по одному, ≈ 10 человек в минуту каждый
        Map<String, Integer> gateSeats = new HashMap<>();
        for (Sector x : m.stadium.sectors) gateSeats.merge(x.gate, x.seats(), Integer::sum);
        Map<String, List<E>> byGate = new HashMap<>();
        for (E e : people) byGate.computeIfAbsent(e.gate, k -> new ArrayList<>()).add(e);
        List<String> gates = new ArrayList<>(byGate.keySet());
        gates.sort(String::compareTo);
        for (String g : gates) {
            List<E> l = byGate.get(g);
            l.sort(Comparator.comparingLong((E e) -> e.at).thenComparingInt(e -> e.fan));
            int turnstiles = StrictMath.max(2, gateSeats.get(g) / 650);
            double perSec = turnstiles * 10 / 60.0;
            double free = 0;
            for (E e : l) {
                double at = StrictMath.max(e.at, free);
                if (e.result == OK) free = at + 1 / perSec;
                e.at = (long) at;
            }
        }
        // заложенное и отказы
        boolean plantDouble = r.chance(0.008), plantForeign = r.chance(0.02), plantWrong = r.chance(0.008);
        List<E> extra = new ArrayList<>();
        for (E e : people) {
            if (e.result != OK) continue;
            Rng q = w.rng("entry", m.key, e.ticket >= 0 ? e.ticket : 1_000_000_000L + e.season);
            int co = w.fanCompany[e.fan];
            int size = w.coSize[co], first = w.coFirst[co];
            if (q.chance(0.0005)) {
                // штрихкод не прочитался — со второй попытки
                E x = copy(e, INVALID);
                extra.add(x);
                e.at += 20 + q.nextInt(70);
            }
            if (e.ticket >= 0 && q.chance(0.0005) && lastTicket[e.fan] >= 0 && w.tickets.match[lastTicket[e.fan]] != m.id) {
                E x = copy(e, WRONG);
                x.ticket = lastTicket[e.fan];
                extra.add(x);
                e.at += 30 + q.nextInt(120);
            }
            if (q.chance(0.0025)) {
                E x = copy(e, PASSBACK);
                x.at = e.at + 300 + q.nextInt(3600);
                extra.add(x);
            }
            if (e.ticket >= 0 && q.chance(0.0003)) {
                E x = copy(e, DUP);
                x.fan = size > 1 ? first + q.nextInt(size) : e.fan;
                x.at = e.at + 120 + q.nextInt(1800);
                extra.add(x);
            }
            if (plantDouble && e.ticket >= 0) {
                plantDouble = false;
                E x = copy(e, OK);
                x.fan = size > 1 ? first + (e.fan - first + 1) % size : e.fan;
                x.at = e.at + 180 + q.nextInt(1200);
                x.planted = true;
                extra.add(x);
                planted.merge("double_pass", 1, Integer::sum);
            }
            if (plantForeign && e.ticket >= 0 && size > 1) {
                plantForeign = false;
                e.fan = first + (e.fan - first + 1) % size;
                e.planted = true;
                planted.merge("foreign_ticket", 1, Integer::sum);
            }
            if (plantWrong && e.ticket >= 0 && lastTicket[e.fan] >= 0 && w.tickets.match[lastTicket[e.fan]] != m.id) {
                plantWrong = false;
                e.ticket = lastTicket[e.fan];
                e.planted = true;
                planted.merge("wrong_match_ok", 1, Integer::sum);
            }
        }
        people.addAll(extra);
        people.sort(Comparator.comparingLong((E e) -> e.at).thenComparingInt(e -> e.fan).thenComparingInt(e -> e.result));
        for (E e : people) {
            e.match = m.id;
            e.seq = seq++;
            buf.add(e);
        }
        for (int i = range[0]; i < range[1]; i++) if (t.status[i] == 0) lastTicket[t.fan[i]] = i;
    }

    static E copy(E e, byte result) {
        E x = new E();
        x.at = e.at;
        x.ticket = e.ticket;
        x.season = e.season;
        x.fan = e.fan;
        x.gate = e.gate;
        x.result = result;
        return x;
    }

    /** За сколько секунд до начала пришёл: пик — за 30–15 минут, ранние — до трёх часов, опоздавшие — до 25 минут. */
    static long arrival(Rng r) {
        double u = r.nextDouble();
        double min;
        if (u < 0.74) min = StrictMath.max(2, StrictMath.min(75, 22 + 9 * r.gaussian()));
        else if (u < 0.95) min = r.uniform(35, 150);
        else min = -r.uniform(0, 25);
        return (long) (min * 60) + r.nextInt(60);
    }
}
