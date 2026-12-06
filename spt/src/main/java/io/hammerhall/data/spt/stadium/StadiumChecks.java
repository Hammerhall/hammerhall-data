package io.hammerhall.data.spt.stadium;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.SptInputs;
import io.hammerhall.data.spt.league.League;
import io.hammerhall.data.spt.league.League.Match;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Самопроверки стадиона: место на матч продано один раз (кроме заложенного), проход ok — по действующему билету этого
 * матча (кроме заложенного), в {@code full} зрителей = Σ проходов ok ≤ вместимости, заказ = сумма билетов, цена билета =
 * цена матча по виду сектора, ничего после «сейчас», мягкие ссылки на города «Мира».
 */
final class StadiumChecks {
    private StadiumChecks() {
    }

    static void run(StadiumWorld w, League L, SptInputs.Loaded in, double scale, Period p, CheckReport r) {
        long now = p.nowEpoch(), from = p.startEpoch();
        Map<Integer, Match> byId = new HashMap<>();
        for (Match m : L.matches) byId.put(m.id, m);
        StadiumWorld.Tickets t = w.tickets;
        // одно место на матч — один действующий билет; места абонементов не продаются
        List<String> bad = new ArrayList<>();
        int planted = 0;
        for (Map.Entry<Match, int[]> e : w.matchTickets.entrySet()) {
            Match m = e.getKey();
            Set<Long> seats = new HashSet<>();
            if (m.season().league() && !m.neutral) {
                for (StadiumWorld.SeasonTicket st : w.seasonByClub.getOrDefault(StadiumWorld.key(m.home, m.season()), List.of())) {
                    seats.add(seat(st.sector.id, st.row, st.seat));
                }
            }
            for (int i = e.getValue()[0]; i < e.getValue()[1]; i++) {
                if (t.status[i] != 0) continue;
                if (!seats.add(seat(t.sector[i], t.row[i], t.seat[i]))) {
                    if (w.doubleSale.contains(i)) planted++;
                    else bad.add("матч " + m.id + ": место " + t.sector[i] + "/" + t.row[i] + "/" + t.seat[i]);
                }
            }
        }
        r.expectNone("билеты: одно место на матч продано один раз (и не занято абонементом)", bad, w.tickets.n + " билетов мира");
        r.expect("заложено: одно место продано дважды — малой долей", planted == w.planted.getOrDefault("double_sale", 0)
                && planted > 0, "случаев " + planted);
        // проходы
        r.expectNone("проходы: ok — по действующему билету этого матча его владельцем или по абонементу (кроме заложенного)",
                w.entryViolations, "все проходы мира");
        r.expect("заложено: штрихкод прошёл дважды, чужой именной билет, билет на другой матч — есть", w.entryPlanted.size() == 3,
                String.valueOf(w.entryPlanted));
        bad = new ArrayList<>();
        long sumAtt = 0, sumOk = 0, written = 0;
        for (Match m : L.matches) {
            if (!m.played() || m.closedDoors || m.startedAt < from) continue;
            int att = w.attendance(m), ok = w.okAll.getOrDefault(m.id, 0), wr = w.okWritten.getOrDefault(m.id, 0);
            sumAtt += att;
            sumOk += ok;
            written += wr;
            if (att != ok) bad.add("матч " + m.id + ": посещаемость " + att + ", проходов ok " + ok);
            if (scale >= 1.0 && wr != att) bad.add("матч " + m.id + ": записано проходов ok " + wr + " ≠ " + att);
            if (wr > att) bad.add("матч " + m.id + ": записано больше посещаемости");
            if (att > m.stadium.capacity) bad.add("матч " + m.id + ": больше вместимости");
        }
        r.expectNone("посещаемость (официальная, одна во всех профилях) = Σ проходов ok мира ≤ вместимости; в full — Σ "
                + "записанных проходов ok", bad, String.format(Locale.ROOT, "зрителей %d, проходов ok мира %d, записано %d", sumAtt,
                sumOk, written));
        r.expect("проходов после «сейчас» нет", w.entriesAfterNow == 0, "проходов после «сейчас»: " + w.entriesAfterNow);
        // заказы
        bad = new ArrayList<>();
        StadiumWorld.Orders o = w.orders;
        for (int i = 0; i < o.n; i++) {
            if (o.at[i] >= now) bad.add("заказ после «сейчас»");
            if (o.kind[i] != 0) continue;
            if (o.at[i] < from) bad.add("заказ билетов до начала окна");
            Match m = byId.get(o.match[i]);
            if (m == null || o.at[i] >= StadiumWorld.kickoff(m)) bad.add("заказ после начала матча " + o.match[i]);
            long sum = 0;
            long[] price = w.prices.get(m);
            for (int k = 0; k < o.count[i]; k++) {
                int x = o.firstTicket[i] + k;
                sum += t.price[x];
                byte want = o.status[i] == 0 ? (byte) 0 : o.status[i] == 2 ? (byte) 1 : (byte) 2;
                if (t.status[x] != want) bad.add("заказ " + i + ": статус билета");
                if (t.match[x] != o.match[i]) bad.add("заказ " + i + ": матч билета");
                String kind = null;
                for (League.Sector s : m.stadium.sectors) if (s.id == t.sector[x]) kind = s.kind;
                int ki = java.util.Arrays.asList(StadiumWorld.KIND).indexOf(kind);
                if (price == null || ki < 0 || price[ki] != t.price[x] * 100L) bad.add("билет " + x + ": цена не по виду сектора");
            }
            if (sum != o.amount[i]) bad.add("заказ " + i + ": сумма " + o.amount[i] + " ≠ " + sum);
            if (o.channel[i] == 2 && o.fee[i] != 0 || o.channel[i] != 2 && o.method[i] == 2) bad.add("заказ " + i + ": касса и сбор");
            if (o.status[i] == 2 && (o.refundedAt[i] <= o.at[i] || o.refundedAt[i] >= now)) bad.add("заказ " + i + ": возврат");
            if (bad.size() > 50) break;
        }
        r.expectNone("заказы: сумма = цены билетов, цена — по виду сектора матча, статус билетов — по заказу, касса без "
                + "сбора, возврат — после заказа и до «сейчас»", bad, o.n + " заказов мира");
        // абонементы: место клуба-сезона одно
        bad = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (StadiumWorld.SeasonTicket st : w.seasonTickets) {
            if (!seen.add(st.club.id + "|" + st.season.id + "|" + st.sector.id + "|" + st.row + "|" + st.seat)) bad.add("абонемент " + st.id);
            if (st.sector.stadium != st.club.stadium) bad.add("абонемент " + st.id + ": не свой стадион");
            if (st.soldAt >= now) bad.add("абонемент " + st.id + ": продан после «сейчас»");
        }
        r.expectNone("абонементы: место клуба-сезона — одно, на своём стадионе", bad, w.seasonTickets.size() + " абонементов");
        // мягкие ссылки и доля клиентов «Кременъ»
        bad = new ArrayList<>();
        for (int f = 0; f < w.nFans; f++) if (!in.cities.containsKey(w.fanCity[f])) bad.add("болельщик " + f);
        int store = 0;
        for (SptInputs.StorePerson ignored : in.storeFans) store++;
        r.expectNone("болельщики: города — во входе «Мира»", bad, String.format(Locale.ROOT,
                "болельщиков мира %d, из них клиентов «Кременъ» (главы компаний) %d — %.1f %%", w.nFans, store, 100.0 * store / w.nFans));
    }

    static long seat(int sector, int row, int seat) {
        return ((long) sector << 32) | ((long) row << 16) | seat;
    }
}
