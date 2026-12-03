package io.hammerhall.data.game;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class GameModule implements Module {
    static final int TICK_MS = 50;
    static final int TICKS = 60;
    static final int SEATS = 4;
    private static final int MAX_INPUT_AGE_MS = 200;
    private static final int MATCH_GAP_SECONDS = 300;
    private static final int SNAPSHOT_INTERVAL = 5;
    private static final Key<Integer> MATCH_COUNT = Key.of("game.matchCount");
    private static final int[][] MOVES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private final List<Subscriptions.Entitlement> eligible;

    GameModule(List<Subscriptions.Entitlement> eligible) {
        this.eligible = eligible;
    }

    @Override public String name() { return "arena"; }

    @Override
    public List<String> tables() {
        return List.of("games", "players", "matches", "participants", "ticks", "tick_positions",
                "mailbox_messages", "replication_frames");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("mailbox_messages", "status", "expired"),
                Aggregate.countEq("replication_frames", "status", "lost"),
                Aggregate.distinct("matches", "shard_no"));
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        int wanted = (int) Math.round(1200 * ctx.profile().scale());
        long first = ctx.period().startEpoch() + 60;
        long last = ctx.period().endEpochExclusive() - 3;
        int matchesCount = (int) Math.min(wanted, 1 + (last - first) / MATCH_GAP_SECONDS);
        int playersCount = (SEATS - 1) * matchesCount + 1;
        if (eligible.size() < playersCount) {
            throw new IOException("Недостаточно активных подписчиков для профиля: " + eligible.size() + " из " + playersCount);
        }
        ctx.put(MATCH_COUNT, matchesCount);
        TableSink games = ctx.sink("games");
        games.add(1, "Орбита");
        games.add(2, "Переправа");
        ctx.close("games");

        List<Subscriptions.Entitlement> pool = new ArrayList<>(eligible);
        RandomStreams.Stream rank = ctx.stream("game.playerRank");
        pool.sort(Comparator.comparingLong((Subscriptions.Entitlement player) -> rank.hash(player.userId()))
                .thenComparingLong(Subscriptions.Entitlement::userId));
        TableSink players = ctx.streamSink("players");
        for (int i = 0; i < playersCount; i++) {
            Subscriptions.Entitlement player = pool.get(i);
            players.add(i + 1, player.userId(), player.subscriptionId(), player.startedAt(), player.endsAt());
        }
        ctx.close("players");

        TableSink matches = ctx.streamSink("matches");
        TableSink participants = ctx.streamSink("participants");
        TableSink ticks = ctx.streamSink("ticks");
        TableSink positions = ctx.streamSink("tick_positions");
        TableSink mailbox = ctx.streamSink("mailbox_messages");
        TableSink replicas = ctx.streamSink("replication_frames");
        RandomStreams.Stream matchRandom = ctx.stream("game.match");
        RandomStreams.Stream inputRandom = ctx.stream("game.command");
        RandomStreams.Stream replication = ctx.stream("game.replication");
        for (int match = 1; match <= matchesCount; match++) {
            long started = first + (match - 1) * (long) MATCH_GAP_SECONDS;
            matches.add(match, (match - 1) % 2 + 1, (match - 1) % 3 + 1, started, TICK_MS, TICKS);
            int[][] state = spawn(match, participants, matchRandom);
            List<Command> queue = writeMailbox(match, mailbox, inputRandom);
            play(match, state, queue, ticks, positions, replicas, replication);
        }
    }

    private static int[][] spawn(int match, TableSink participants, RandomStreams.Stream random) throws IOException {
        int[][] state = new int[SEATS][2];
        Rng spawn = random.at(match);
        for (int i = 0; i < SEATS; i++) {
            int x = (i % 2) * 24 + spawn.between(2, 5);
            int y = (i / 2) * 24 + spawn.between(2, 5);
            state[i][0] = x;
            state[i][1] = y;
            participants.add(match, i + 1, (match - 1) * (SEATS - 1) + i + 1, x, y);
        }
        return state;
    }

    private static List<Command> writeMailbox(int match, TableSink mailbox, RandomStreams.Stream random) throws IOException {
        List<Command> queue = new ArrayList<>();
        for (int seat = 1; seat <= SEATS; seat++) {
            int seq = 0;
            for (int tick = seat; tick < TICKS; tick += 4) {
                Rng sample = random.at(match, seat, ++seq);
                int delay = seq % 7 == 0 ? sample.between(230, 450) : sample.between(8, 195);
                int arrival = tick * TICK_MS + delay;
                int applied = Math.ceilDiv(arrival, TICK_MS);
                boolean expired = delay > MAX_INPUT_AGE_MS || applied >= TICKS;
                int[] move = MOVES[sample.nextInt(MOVES.length)];
                mailbox.add(match, seat, seq, tick, arrival, expired ? null : applied,
                        expired ? "expired" : "applied", move[0], move[1]);
                if (!expired) queue.add(new Command(seat, seq, arrival, applied, move[0], move[1]));
            }
        }
        queue.sort(Comparator.comparingInt(Command::appliedTick).thenComparingInt(Command::arrival)
                .thenComparingInt(Command::seat).thenComparingInt(Command::seq));
        return queue;
    }

    private static void play(int match, int[][] state, List<Command> queue, TableSink ticks, TableSink positions,
                             TableSink replicas, RandomStreams.Stream replication) throws IOException {
        int next = 0;
        for (int tick = 0; tick < TICKS; tick++) {
            while (next < queue.size() && queue.get(next).appliedTick() == tick) {
                Command message = queue.get(next++);
                int[] position = state[message.seat() - 1];
                position[0] = Math.clamp(position[0] + message.dx(), 0, 31);
                position[1] = Math.clamp(position[1] + message.dy(), 0, 31);
            }
            int time = tick * TICK_MS;
            long code = stateCode(state);
            ticks.add(match, tick, time, code);
            for (int i = 0; i < SEATS; i++) {
                int seat = i + 1;
                positions.add(match, tick, seat, state[i][0], state[i][1]);
                if (tick % SNAPSHOT_INTERVAL == 0) {
                    Rng sample = replication.at(match, tick, seat);
                    boolean lost = (match + seat + tick / SNAPSHOT_INTERVAL) % 17 == 0;
                    int delay = (tick / SNAPSHOT_INTERVAL) % 3 == 0 ? 330 : sample.between(15, 80);
                    replicas.add(match, tick, seat, lost ? null : time + delay, lost ? "lost" : "received", code);
                }
            }
        }
    }

    private static long stateCode(int[][] state) {
        long packed = 0;
        for (int i = 0; i < state.length; i++) {
            long position = state[i][0] | (state[i][1] << 5);
            packed |= position << (10 * i);
        }
        return packed;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        int matches = ctx.get(MATCH_COUNT);
        report.expect("игровой сервер: целые матчи", matches > 0, "матчей: " + matches);
    }

    private record Command(int seat, int seq, int arrival, int appliedTick, int dx, int dy) {
    }
}
