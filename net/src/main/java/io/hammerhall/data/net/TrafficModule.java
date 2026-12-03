package io.hammerhall.data.net;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.List;

final class TrafficModule implements Module {
    private static final int SERVICE_COUNT = NetworkModule.SERVICES.size();
    private static final int ZONE_COUNT = NetworkModule.ZONES.size();
    private static final int SECONDS_PER_DAY = 24 * 60 * 60;

    @Override public String name() { return "traffic"; }
    @Override public List<String> requires() { return List.of("network"); }

    @Override
    public List<String> tables() {
        return List.of("subnets", "node_addresses", "network_events");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("network_events", "transport", "udp"),
                Aggregate.countEq("network_events", "event", "reset"), Aggregate.distinct("node_addresses", "subnet_id"));
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        writeSubnets(ctx);
        int nodeCount = NetworkModule.nodeCount(ctx);
        TableSink addresses = ctx.streamSink("node_addresses");
        TableSink events = ctx.streamSink("network_events");
        long start = ctx.period().startEpoch();
        long end = ctx.period().endEpochExclusive();
        RandomStreams.Stream requests = ctx.stream("traffic.bytes");
        for (int node = 1; node <= nodeCount; node++) {
            int zone = zone(node) + 1;
            int service = (node - 1) % SERVICE_COUNT + 1;
            int host = (node - 1) / NetworkModule.NODES_PER_REPLICA + 10;
            long internal = nodeAddress(node);
            addresses.add(node, "10." + zone + "." + service + "." + host, internal, subnetId(zone, service));

            // Одна и та же пара узлов живёт в обоих профилях. TCP-сеансы с одинаковой пятёркой разделены паузой.
            int replicaFirst = (node - 1) / NetworkModule.NODES_PER_REPLICA * NetworkModule.NODES_PER_REPLICA + 1;
            int peer = replicaFirst + node % NetworkModule.NODES_PER_REPLICA;
            long peerIp = nodeAddress(peer);
            long client = clientAddress(node);
            int localPort = 41000 + node;
            Rows rows = new Rows(events, node);
            for (long day = start; day < end; day += SECONDS_PER_DAY) {
                long first = day + 3600 + node % 300L;
                rows.session(first, internal, localPort, peerIp, node % 3 == 0, requests.at(node, day, 1));
                rows.session(first + 3300, internal, localPort, peerIp, false, requests.at(node, day, 2));
                rows.dns(first + 4000, client, internal, localPort, "manifest.video.example");
                if (node % 4 == 0) {
                    for (int i = 0; i < 6; i++) {
                        rows.dns(first + 4600 + i * 600L, internal, peerIp, localPort, "status.video.example");
                    }
                    rows.dns(first + 8500, internal, peerIp, localPort, "a9p4z2k7m3c6x1v8.video.example");
                }
                if (node % 5 == 0 && (day - start) / SECONDS_PER_DAY % 3 == 0) {
                    for (int port = 8100; port < 8112; port++) {
                        rows.event(first + 9100 + port - 8100, 0, "tcp", client, localPort, internal, port, "syn", 60, null);
                    }
                }
            }
        }
    }

    private static void writeSubnets(GenContext ctx) throws IOException {
        TableSink subnets = ctx.sink("subnets");
        subnet(subnets, 1, null, "10.0.0.0/8", ip(10, 0, 0, 0), 8);
        for (int zone = 1; zone <= ZONE_COUNT; zone++) {
            subnet(subnets, 10 + zone, 1, "10." + zone + ".0.0/16", ip(10, zone, 0, 0), 16);
            for (int service = 1; service <= SERVICE_COUNT; service++) {
                subnet(subnets, subnetId(zone, service), 10 + zone, "10." + zone + "." + service + ".0/24",
                        ip(10, zone, service, 0), 24);
            }
        }
        subnet(subnets, 201, null, "192.0.2.0/24", ip(192, 0, 2, 0), 24);
        subnet(subnets, 202, null, "198.51.100.0/24", ip(198, 51, 100, 0), 24);
        subnet(subnets, 203, null, "203.0.113.0/24", ip(203, 0, 113, 0), 24);
        ctx.close("subnets");
    }

    private static void subnet(TableSink sink, int id, Integer parent, String cidr, long first, int prefix)
            throws IOException {
        sink.add(id, parent, cidr, prefix, first, first + (1L << (32 - prefix)) - 1);
    }

    static int zone(int node) {
        return (node - 1) / SERVICE_COUNT % ZONE_COUNT;
    }

    static long clientAddress(int key) {
        int host = Math.floorMod(key, 254) + 1;
        return switch (Math.floorMod(key / 254, 3)) {
            case 0 -> ip(192, 0, 2, host);
            case 1 -> ip(198, 51, 100, host);
            default -> ip(203, 0, 113, host);
        };
    }

    private static int subnetId(int zone, int service) {
        return 100 + zone * 10 + service;
    }

    private static long nodeAddress(int node) {
        return ip(10, zone(node) + 1, (node - 1) % SERVICE_COUNT + 1,
                (node - 1) / NetworkModule.NODES_PER_REPLICA + 10);
    }

    private static long ip(int a, int b, int c, int d) {
        return ((long) a << 24) | ((long) b << 16) | ((long) c << 8) | d;
    }

    private static final class Rows {
        private final TableSink sink;
        private final int node;
        private int id;

        Rows(TableSink sink, int node) {
            this.sink = sink;
            this.node = node;
        }

        void session(long time, long source, int port, long target, boolean reset, Rng random) throws IOException {
            event(time, 9, "tcp", source, port, target, 443, "syn", 60, null);
            event(time + 1, 0, "tcp", target, 443, source, port, "syn_ack", 60, null);
            event(time + 2, 1, "tcp", source, port, target, 443, "ack", 52, null);
            event(time + 3, 0, "tcp", source, port, target, 443, "data", random.between(96, 1300), null);
            event(time + 4, 1, "tcp", target, 443, source, port, "data", random.between(100, 1450), null);
            if (reset) {
                event(time + 5, 0, "tcp", target, 443, source, port, "reset", 52, null);
            } else {
                event(time + 5, 0, "tcp", target, 443, source, port, "fin", 52, null);
                event(time + 6, 1, "tcp", source, port, target, 443, "ack", 52, null);
                event(time + 7, 0, "tcp", source, port, target, 443, "fin", 52, null);
                event(time + 8, 1, "tcp", target, 443, source, port, "ack", 52, null);
            }
        }

        void dns(long time, long source, long target, int port, String name) throws IOException {
            event(time, 12, "udp", source, port, target, 53, "dns_query", 72, name);
            event(time + 1, 0, "udp", target, 53, source, port, "dns_reply", 104, name);
        }

        void event(long time, int delay, String transport, long src, int srcPort, long dst, int dstPort,
                   String event, int bytes, String name) throws IOException {
            sink.add(node, ++id, time, time + delay, transport, src, srcPort, dst, dstPort, event, bytes, name);
        }
    }
}
