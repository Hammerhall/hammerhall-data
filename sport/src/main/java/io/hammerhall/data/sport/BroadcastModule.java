package io.hammerhall.data.sport;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class BroadcastModule implements Module {
    private static final int VIEWER_COUNT = 192;
    private static final int VIEWERS_PER_MATCH = 24;
    private static final List<String> DEVICES = List.of("tv", "mobile", "web");
    private final List<Subscriptions.Entitlement> eligible;

    BroadcastModule(List<Subscriptions.Entitlement> eligible) {
        this.eligible = eligible;
    }

    @Override public String name() { return "broadcast"; }
    @Override public List<String> requires() { return List.of("football"); }
    @Override public List<String> tables() { return List.of("viewers", "broadcasts", "viewing_sessions"); }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.distinct("viewing_sessions", "viewer_id"),
                Aggregate.countEq("viewing_sessions", "device", "tv"));
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        if (eligible.size() < VIEWER_COUNT) {
            throw new IOException("Недостаточно активных подписчиков для эфира: " + eligible.size() + " из " + VIEWER_COUNT);
        }
        List<Subscriptions.Entitlement> pool = new ArrayList<>(eligible);
        RandomStreams.Stream rank = ctx.stream("sport.viewerRank");
        pool.sort(Comparator.comparingLong((Subscriptions.Entitlement viewer) -> rank.hash(viewer.userId()))
                .thenComparingLong(Subscriptions.Entitlement::userId));
        TableSink viewers = ctx.streamSink("viewers");
        for (int i = 0; i < VIEWER_COUNT; i++) {
            Subscriptions.Entitlement viewer = pool.get(i);
            viewers.add(i + 1, viewer.userId(), viewer.subscriptionId(), viewer.startedAt(), viewer.endsAt());
        }
        ctx.close("viewers");

        TableSink broadcasts = ctx.streamSink("broadcasts");
        TableSink sessions = ctx.sink("viewing_sessions");
        RandomStreams.Stream audience = ctx.stream("sport.broadcast");
        for (FootballModule.Fixture fixture : ctx.get(FootballModule.FIXTURES)) {
            long start = fixture.kickoff() - 600;
            long end = fixture.kickoff() + 6600;
            broadcasts.add(fixture.id(), "svartalfheim-sport-" + ((fixture.id() - 1) % 6 + 1), start, end);
            for (int slot = 0; slot < VIEWERS_PER_MATCH; slot++) {
                int viewer = ((fixture.id() - 1) * VIEWERS_PER_MATCH + slot) % VIEWER_COUNT + 1;
                Rng random = audience.at(fixture.id(), viewer);
                long joined = fixture.kickoff() + random.between(-480, 5400);
                long left = Math.min(end, joined + random.between(240, 4500));
                sessions.add(fixture.id(), viewer, joined, left, DEVICES.get(random.nextInt(DEVICES.size())));
            }
        }
    }
}
