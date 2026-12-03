package io.hammerhall.data.net;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.List;

final class NetworkModule implements Module {
    static final List<String> SERVICES = List.of("gateway", "catalog", "storage", "notifications");
    static final List<String> ZONES = List.of("north", "central", "south");
    private static final int CHECK_INTERVAL = 5 * 60;
    private static final int HEARTBEAT_INTERVAL = 4 * 60 * 60;
    private static final int SECONDS_PER_DAY = 24 * 60 * 60;
    static final int NODES_PER_REPLICA = SERVICES.size() * ZONES.size();
    private static final Key<Counts> COUNTS = Key.of("network.counts");

    @Override public String name() { return "network"; }
    @Override public List<String> tables() {
        return List.of("services", "nodes", "incidents", "checks", "logs", "probe_attempts", "node_metrics");
    }

    static int nodeCount(GenContext ctx) {
        return NODES_PER_REPLICA * (int) Math.round(100 * ctx.profile().scale());
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("checks", "status", "slow"),
                Aggregate.countEq("checks", "status", "timeout"),
                Aggregate.countEq("logs", "event", "recovered"),
                Aggregate.distinct("nodes", "zone"),
                Aggregate.countEq("probe_attempts", "status", "cancelled"),
                Aggregate.max("node_metrics", "queue_depth"));
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        long start = ctx.period().startEpoch();
        long end = ctx.period().endEpochExclusive();
        int nodeCount = nodeCount(ctx);

        TableSink services = ctx.sink("services");
        for (int i = 0; i < SERVICES.size(); i++) services.add(i + 1, SERVICES.get(i));
        ctx.close("services");

        TableSink nodes = ctx.sink("nodes");
        for (int i = 0; i < nodeCount; i++) {
            int service = i % SERVICES.size();
            String zone = ZONES.get(i / SERVICES.size() % ZONES.size());
            nodes.add(i + 1, service + 1, SERVICES.get(service) + "-" + zone + "-" + (i / NODES_PER_REPLICA + 1), zone);
        }
        ctx.close("nodes");

        TableSink incidents = ctx.sink("incidents");
        RandomStreams.Stream incidentRandom = ctx.stream("network.incident");
        Incident[] byNode = new Incident[nodeCount];
        long incidentCount = 0;
        for (int i = 0; i < nodeCount; i++) {
            int node = i + 1;
            Rng random = incidentRandom.at(node);
            long first = start + (i % 6) * (long) SECONDS_PER_DAY + random.between(24, 240) * CHECK_INTERVAL;
            long last = first + random.between(2, 12) * CHECK_INTERVAL;
            if (last >= end) continue;
            boolean restart = node % 3 == 0;
            byNode[i] = new Incident(node, first, last, restart);
            incidents.add(node, node, first, last, restart ? "process_restart" : "queue_saturation");
            incidentCount++;
        }
        ctx.close("incidents");

        TableSink checks = ctx.streamSink("checks");
        TableSink logs = ctx.streamSink("logs");
        TableSink probes = ctx.streamSink("probe_attempts");
        TableSink metrics = ctx.streamSink("node_metrics");
        RandomStreams.Stream latency = ctx.stream("network.latency");
        RandomStreams.Stream metricRandom = ctx.stream("network.metrics");
        long recoveries = 0;
        for (int i = 0; i < nodeCount; i++) {
            recoveries += writeChecks(checks, logs, probes, metrics, latency, metricRandom, i + 1, byNode[i], start, end);
        }
        ctx.put(COUNTS, new Counts(checks.rows(), nodeCount * ((end - start) / CHECK_INTERVAL), recoveries, incidentCount));
    }

    private static long writeChecks(TableSink checks, TableSink logs, TableSink probes, TableSink metrics,
                                    RandomStreams.Stream latency, RandomStreams.Stream metricRandom,
                                    int node, Incident incident, long start, long end) throws IOException {
        long recoveries = 0;
        for (long time = start; time < end; time += CHECK_INTERVAL) {
            Rng random = latency.at(node, time);
            boolean impaired = incident != null && incident.activeAt(time);
            boolean timeout = impaired && incident.restart();
            String status = timeout ? "timeout" : impaired ? "slow" : "ok";
            Integer latencyMs = timeout ? null : impaired ? random.between(600, 1800) : random.between(12, 180);
            Integer incidentId = impaired ? incident.id() : null;
            checks.add(node, time, status, latencyMs, incidentId);
            probes.add(node, time, 1, 0, timeout ? 2000 : latencyMs, status);
            if (timeout) {
                boolean recoveredOnRetry = (node + time / CHECK_INTERVAL) % 4 == 0;
                probes.add(node, time, 2, 2500, recoveredOnRetry ? random.between(80, 260) : 2000,
                        recoveredOnRetry ? "ok" : "timeout");
                if (!recoveredOnRetry) probes.add(node, time, 3, 5000, null, "cancelled");
            }
            if ((time - start) % (3 * CHECK_INTERVAL) == 0 && !timeout) {
                Rng sample = metricRandom.at(node, time);
                metrics.add(node, time, impaired ? sample.between(89, 99) : sample.between(12, 74),
                        impaired ? sample.between(400, 1800) : sample.between(0, 40),
                        sample.between(38, 83));
            }
            if (impaired) {
                logs.add(node, time, timeout ? "error" : "warn", timeout ? "probe_timeout" : "slow_response", incidentId);
            } else {
                if (incident != null && incident.resolvedAt() == time) {
                    logs.add(node, time, "info", "recovered", incident.id());
                    recoveries++;
                } else if ((time - start) % HEARTBEAT_INTERVAL == 0) {
                    logs.add(node, time, "info", "heartbeat", null);
                }
            }
        }
        return recoveries;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Counts counts = ctx.get(COUNTS);
        report.expect("сеть: полный ряд проверок", counts.checks() == counts.expectedChecks(),
                counts.checks() + " из " + counts.expectedChecks());
        report.expect("сеть: восстановление каждого инцидента", counts.recoveries() == counts.incidents(),
                counts.recoveries() + " из " + counts.incidents());
    }

    private record Incident(int id, long startedAt, long resolvedAt, boolean restart) {
        boolean activeAt(long time) {
            return time >= startedAt && time < resolvedAt;
        }
    }

    private record Counts(long checks, long expectedChecks, long recoveries, long incidents) {
    }
}
