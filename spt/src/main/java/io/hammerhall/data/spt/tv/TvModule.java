package io.hammerhall.data.spt.tv;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.spt.league.LeagueModules;

import java.io.IOException;
import java.util.List;

/** Эфиры (все) и просмотры зрителей профиля. */
public final class TvModule implements Module {
    @Override
    public String name() {
        return "tv";
    }

    @Override
    public List<String> requires() {
        return List.of("matches");
    }

    @Override
    public List<String> tables() {
        return TvTables.TABLES;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        TvWorld w = TvWorld.get(ctx);
        TableSink t = ctx.sink("broadcasts");
        for (TvWorld.Broadcast b : w.broadcasts) t.add(b.id, b.match.id, b.starts, b.ends, b.replayUntil);
        ctx.close("broadcasts");
        t = ctx.streamSink("broadcast_views");
        int over = 0, seam = 0;
        for (TvWorld.View v : w.views) {
            if (!w.selected(v.user)) continue;
            t.add(v.id, v.b.id, v.user, v.device, v.start, v.end, v.live ? "live" : "replay", TvWorld.QUALITY[v.quality], (int) v.ads);
            if (v.overStreams) ctx.planted().add("stream_overuse", over++);
            if (v.deviceSeam) ctx.planted().add("device_seam", seam++);
        }
        ctx.close("broadcast_views");
        ctx.log("эфиры: " + w.broadcasts.size() + ", просмотров во всём мире " + w.views.size());
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        TvChecks.run(TvWorld.get(ctx), ctx.get(LeagueModules.INPUTS), ctx.period(), report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("broadcast_views", "mode", "replay"), Aggregate.distinct("broadcast_views", "user_id"),
                Aggregate.sum("broadcast_views", "ad_breaks"));
    }
}
