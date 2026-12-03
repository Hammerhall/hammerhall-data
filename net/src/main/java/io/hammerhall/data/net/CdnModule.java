package io.hammerhall.data.net;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Запросы сегментов видео на пограничных узлах и их привязка к городам World. */
final class CdnModule implements Module {
    static final List<Integer> CITY_IDS = List.of(658225, 524901, 745044);
    private static final int SAMPLE_INTERVAL = 5 * 60;
    private final Map<Integer, String> cities;

    CdnModule(Map<Integer, String> cities) {
        this.cities = cities;
    }

    @Override public String name() { return "cdn"; }
    @Override public List<String> requires() { return List.of("network"); }
    @Override public List<String> tables() { return List.of("cdn_edges", "cdn_requests"); }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.distinct("cdn_edges", "city_id"),
                Aggregate.countEq("cdn_requests", "cache", "hit"),
                Aggregate.countEq("cdn_requests", "http_status", "503"));
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        int nodes = NetworkModule.nodeCount(ctx);
        int stride = NetworkModule.SERVICES.size();
        TableSink edges = ctx.streamSink("cdn_edges");
        for (int node = 1; node <= nodes; node += stride) {
            int cityId = CITY_IDS.get(TrafficModule.zone(node));
            edges.add(node, cityId, cities.get(cityId));
        }
        ctx.close("cdn_edges");

        TableSink requests = ctx.streamSink("cdn_requests");
        RandomStreams.Stream samples = ctx.stream("cdn.requests");
        long end = ctx.period().endEpochExclusive();
        long start = ctx.period().startEpoch();
        for (int node = 1; node <= nodes; node += stride) {
            for (long time = start; time < end; time += SAMPLE_INTERVAL) {
                Rng random = samples.at(node, time);
                int zone = TrafficModule.zone(node);
                int hour = (int) (time / 3600 % 24);
                boolean evening = hour >= 16 && hour < 23;
                int video = random.chance(evening ? 0.70 : 0.35) ? random.between(1, 3) : random.between(4, 60);
                boolean hit = random.chance(video <= 3 ? 0.90 : 0.52);
                boolean unavailable = !hit && random.chance(evening ? 0.08 : 0.02);
                int delay = random.chance(0.06) ? random.between(360, 900) : random.between(0, 30);
                int bytes = unavailable ? 0 : random.between(160000, 960000);
                int latency = unavailable ? random.between(1800, 2800)
                        : hit ? random.between(15, 70) : random.between(130, 800);
                requests.add(node, time, time + delay, TrafficModule.clientAddress(zone * 254 + random.between(0, 253)),
                        video, random.between(0, 79), hit ? "hit" : "miss", unavailable ? 503 : 200, latency, bytes);
            }
        }
    }
}
