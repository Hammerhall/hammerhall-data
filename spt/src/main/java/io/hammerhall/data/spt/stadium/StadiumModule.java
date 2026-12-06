package io.hammerhall.data.spt.stadium;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.spt.league.League;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.league.LeagueModules;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Болельщики, заказы, абонементы, цены, билеты, проходы — строки болельщиков, выбранных в профиль. */
public final class StadiumModule implements Module {
    @Override
    public String name() {
        return "stadium";
    }

    @Override
    public List<String> requires() {
        return List.of("matches");
    }

    @Override
    public List<String> tables() {
        return StadiumTables.TABLES;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        StadiumWorld w = StadiumWorld.get(ctx);
        League L = ctx.get(League.KEY);
        Map<Integer, Match> byId = new java.util.HashMap<>();
        for (Match m : L.matches) byId.put(m.id, m);
        // болельщики — по id
        int[] byFanId = new int[w.nFans + 1];
        for (int i = 0; i < w.nFans; i++) byFanId[w.fanId[i]] = i;
        TableSink t = ctx.streamSink("fans");
        long written = 0;
        for (int id = 1; id <= w.nFans; id++) {
            int f = byFanId[id];
            int co = w.fanCompany[f];
            if (!w.coSelected[co]) continue;
            int club = w.coClub[co];
            t.add(id, StadiumWorld.cardNo(id), w.fanFirst[f], w.fanLast[f], w.fanFemale[f] ? "f" : "m", (int) w.fanBirth[f],
                    w.fanCity[f], LocalDate.ofEpochDay(w.fanSince[f]), club < 0 ? null : club);
            written++;
        }
        ctx.close("fans");
        ctx.log("стадион: болельщиков в профиле " + written);
        StadiumWorld.Orders o = w.orders;
        t = ctx.streamSink("ticket_orders");
        for (int k = 0; k < o.n; k++) {
            int i = w.orderByRank[k];
            if (!w.coSelected[o.company[i]]) continue;
            long amount = o.amount[i] * 100L;
            boolean refunded = o.status[i] == 2;
            t.add(w.orderId[i], w.fanId[o.fan[i]], o.kind[i] == 0 ? "match" : "season", o.kind[i] == 0 ? o.match[i] : null, o.at[i],
                    StadiumWorld.CHANNEL[o.channel[i]], amount, o.fee[i] * 100L, StadiumWorld.METHOD[o.method[i]],
                    StadiumWorld.STATUS[o.status[i]], refunded ? o.refundedAt[i] : null, refunded ? amount : null);
        }
        ctx.close("ticket_orders");
        t = ctx.streamSink("season_tickets");
        for (StadiumWorld.SeasonTicket st : w.seasonTickets) {
            if (!w.coSelected[w.fanCompany[st.fan]]) continue;
            t.add(st.id, w.orderId[st.order], st.season.id, st.club.id, w.fanId[st.fan], st.sector.id, st.row, st.seat, st.price,
                    st.soldAt, StadiumWorld.CHANNEL[st.channel]);
        }
        ctx.close("season_tickets");
        t = ctx.sink("match_prices");
        for (Map.Entry<Match, long[]> e : w.prices.entrySet()) {
            for (int k = 0; k < 4; k++) t.add(e.getKey().id, StadiumWorld.KIND[k], e.getValue()[k]);
        }
        ctx.close("match_prices");
        StadiumWorld.Tickets tk = w.tickets;
        t = ctx.streamSink("tickets");
        String[] tStatus = {"valid", "refunded", "void"};
        for (int k = 0; k < o.n; k++) {
            int i = w.orderByRank[k];
            if (o.kind[i] != 0 || !w.coSelected[o.company[i]]) continue;
            for (int j = 0; j < o.count[i]; j++) {
                int x = o.firstTicket[i] + j;
                long id = w.ticketId[x];
                t.add(id, w.orderId[i], tk.match[x], w.fanId[tk.fan[x]], (int) tk.sector[x], (int) tk.row[x], (int) tk.seat[x],
                        tk.price[x] * 100L, StadiumWorld.barcode(id), tStatus[tk.status[x]]);
            }
        }
        ctx.close("tickets");
        TableSink et = ctx.streamSink("entries");
        Entries en = new Entries(w);
        en.run((id, e) -> {
            w.audit(e, byId.get(e.match));
            if (!w.coSelected[w.fanCompany[e.fan]]) return;
            if (e.result == Entries.OK) w.okWritten.merge(e.match, 1, Integer::sum);
            et.add(id, e.match, e.ticket >= 0 ? w.ticketId[e.ticket] : null, e.season >= 0 ? e.season : null, w.fanId[e.fan],
                    e.gate, e.at, Entries.RESULT[e.result]);
        });
        ctx.close("entries");
        for (Map.Entry<String, Integer> p : en.planted.entrySet()) {
            for (int i = 0; i < p.getValue(); i++) ctx.planted().add(p.getKey(), i);
        }
        for (Map.Entry<String, Integer> p : w.planted.entrySet()) {
            for (int i = 0; i < p.getValue(); i++) ctx.planted().add(p.getKey(), i);
        }
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        StadiumChecks.run(StadiumWorld.get(ctx), ctx.get(League.KEY), ctx.get(LeagueModules.INPUTS), ctx.profile().scale(),
                ctx.period(), report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("ticket_orders", "status", "refunded"), Aggregate.countEq("ticket_orders", "kind", "season"),
                Aggregate.countEq("tickets", "status", "valid"), Aggregate.sum("tickets", "price"),
                Aggregate.countEq("entries", "result", "ok"), Aggregate.distinct("fans", "club_id"));
    }
}
