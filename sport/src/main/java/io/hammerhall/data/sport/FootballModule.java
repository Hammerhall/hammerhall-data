package io.hammerhall.data.sport;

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
import java.util.List;

final class FootballModule implements Module {
    static final Key<List<Fixture>> FIXTURES = Key.of("sport.fixtures");
    private static final List<String> TEAM_NAMES = List.of(
            "Северная Гавань", "Речной Ветер", "Каменный Берег", "Сосновый Склон",
            "Комета", "Рассвет", "Горный Переход", "Лесная Долина",
            "Остров Маяков", "Серебряный Луг", "Полярная Звезда", "Янтарный Мыс");
    private static final int ROSTER = 16;
    private static final int LINEUP = 11;
    private static final int HALF_SECONDS = 2700;
    private static final int HALF_BREAK_SECONDS = 900;

    record Fixture(int id, int round, int home, int away, long kickoff) {
    }

    private record Shot(int x, int y, int xg, String outcome) {
    }

    private record Event(int half, int clock, long time, long received, String kind, Integer team, Integer player,
                         Integer recipient, Boolean completed, Integer shotSeq, Shot shot) {
    }

    @Override public String name() { return "football"; }

    @Override
    public List<String> tables() {
        return List.of("competitions", "teams", "players", "matches", "lineups", "events", "shots");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("events", "kind", "goal"), Aggregate.sum("shots", "xg_permille"),
                Aggregate.countEq("events", "kind", "pass"), Aggregate.distinct("matches", "round_no"));
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        writeRoster(ctx);
        List<Fixture> fixtures = fixtures(ctx);
        TableSink matches = ctx.streamSink("matches");
        TableSink lineups = ctx.streamSink("lineups");
        TableSink events = ctx.streamSink("events");
        TableSink shots = ctx.streamSink("shots");
        RandomStreams.Stream play = ctx.stream("sport.events");
        RandomStreams.Stream reception = ctx.stream("sport.received");
        for (Fixture fixture : fixtures) {
            List<Event> timeline = timeline(fixture, play, reception);
            int homeGoals = 0;
            int awayGoals = 0;
            for (Event event : timeline) {
                if (event.kind().equals("goal")) {
                    if (event.team() == fixture.home()) homeGoals++;
                    else awayGoals++;
                }
            }
            matches.add(fixture.id(), 1, fixture.round(), fixture.home(), fixture.away(), fixture.kickoff(), homeGoals, awayGoals);
            writeLineup(lineups, fixture.id(), Math.min(fixture.home(), fixture.away()));
            writeLineup(lineups, fixture.id(), Math.max(fixture.home(), fixture.away()));
            for (int i = 0; i < timeline.size(); i++) {
                Event e = timeline.get(i);
                int seq = i + 1;
                events.add(fixture.id(), seq, e.half(), e.clock(), e.time(), e.received(), e.kind(),
                        e.team(), e.player(), e.recipient(), e.completed(), e.shotSeq());
                if (e.shot() != null) {
                    Shot s = e.shot();
                    shots.add(fixture.id(), seq, s.x(), s.y(), s.xg(), s.outcome());
                }
            }
        }
        ctx.put(FIXTURES, List.copyOf(fixtures));
    }

    private static void writeRoster(GenContext ctx) throws IOException {
        TableSink competitions = ctx.streamSink("competitions");
        competitions.add(1, "Лига Севера", 2027);
        ctx.close("competitions");

        TableSink teams = ctx.streamSink("teams");
        for (int i = 0; i < TEAM_NAMES.size(); i++) teams.add(i + 1, 1, TEAM_NAMES.get(i));
        ctx.close("teams");

        TableSink players = ctx.streamSink("players");
        for (int team = 1; team <= TEAM_NAMES.size(); team++) {
            for (int slot = 1; slot <= ROSTER; slot++) {
                String role = switch (slot) {
                    case 1, 12 -> "gk";
                    case 2, 3, 4, 5, 13 -> "def";
                    case 6, 7, 8, 9, 14, 15 -> "mid";
                    default -> "fwd";
                };
                players.add(player(team, slot), team, slot, role);
            }
        }
        ctx.close("players");
    }

    private static List<Fixture> fixtures(GenContext ctx) {
        int teamCount = TEAM_NAMES.size();
        int halfRounds = teamCount - 1;
        int rounds = switch (ctx.profile()) {
            case SMALL -> 2;
            case MEDIUM -> 6;
            case FULL -> 2 * halfRounds;
        };
        int[] rotation = new int[teamCount];
        for (int i = 0; i < teamCount; i++) rotation[i] = i + 1;
        List<Fixture> fixtures = new ArrayList<>();
        long start = ctx.period().startEpoch();
        long end = ctx.period().endEpochExclusive();
        for (int round = 0; round < rounds; round++) {
            for (int slot = 0; slot < teamCount / 2; slot++) {
                long time = start + round * 7 * 86400L + (12 + slot) * 3600L;
                if (time + 6600 >= end) return fixtures;
                boolean reversed = ((round % halfRounds + slot) % 2 == 1) != (round >= halfRounds);
                int a = rotation[slot];
                int b = rotation[teamCount - slot - 1];
                fixtures.add(new Fixture(fixtures.size() + 1, round + 1, reversed ? b : a, reversed ? a : b, time));
            }
            int last = rotation[teamCount - 1];
            System.arraycopy(rotation, 1, rotation, 2, teamCount - 2);
            rotation[1] = last;
        }
        return fixtures;
    }

    private static int player(int team, int slot) {
        return (team - 1) * ROSTER + slot;
    }

    private static void writeLineup(TableSink lineups, int match, int team) throws IOException {
        for (int slot = 1; slot <= LINEUP; slot++) lineups.add(match, player(team, slot));
    }

    private static List<Event> timeline(Fixture fixture, RandomStreams.Stream play, RandomStreams.Stream reception) {
        List<Event> result = new ArrayList<>();
        for (int half = 1; half <= 2; half++) {
            long start = fixture.kickoff() + (half - 1) * (HALF_SECONDS + HALF_BREAK_SECONDS);
            int team = half == 1 ? fixture.home() : fixture.away();
            add(result, fixture, reception, half, 0, start, "period_start", null, null, null, null, null, null);
            for (int clock = 30; clock < HALF_SECONDS; clock += 30) {
                Rng sample = play.at(fixture.id(), half, clock);
                if (sample.chance(0.13)) {
                    int actor = player(team, sample.between(2, LINEUP));
                    int x = sample.between(72, 99);
                    int y = sample.between(8, 60);
                    int xg = Math.clamp(35 + (x - 72) * 10 - Math.abs(y - 34) * 5 + sample.between(-15, 25), 10, 500);
                    boolean goal = sample.chance(xg / 1000.0);
                    String outcome = goal ? "goal" : sample.chance(0.38) ? "saved" : "off_target";
                    add(result, fixture, reception, half, clock, start, "shot", team, actor, null, null, null,
                            new Shot(x, y, xg, outcome));
                    if (goal) {
                        int shotSeq = result.size();
                        add(result, fixture, reception, half, clock + 1, start, "goal", team, actor, null, null, shotSeq, null);
                    }
                    team = otherTeam(fixture, team);
                } else {
                    int actorSlot = sample.between(1, LINEUP);
                    int recipientSlot = (actorSlot - 1 + sample.between(1, LINEUP - 1)) % LINEUP + 1;
                    boolean completed = sample.chance(0.80);
                    add(result, fixture, reception, half, clock, start, "pass", team, player(team, actorSlot),
                            player(team, recipientSlot), completed, null, null);
                    if (!completed) team = otherTeam(fixture, team);
                }
            }
            add(result, fixture, reception, half, HALF_SECONDS, start, "period_end", null, null, null, null, null, null);
        }
        return result;
    }

    private static int otherTeam(Fixture fixture, int team) {
        return team == fixture.home() ? fixture.away() : fixture.home();
    }

    private static void add(List<Event> target, Fixture fixture, RandomStreams.Stream reception, int half, int clock,
                            long start, String kind, Integer team, Integer player, Integer recipient,
                            Boolean completed, Integer shotSeq, Shot shot) {
        Rng random = reception.at(fixture.id(), target.size() + 1);
        long occurred = start + clock;
        int delay = random.chance(0.08) ? random.between(48, 96) : random.between(0, 7);
        target.add(new Event(half, clock, occurred, occurred + delay, kind, team, player, recipient, completed, shotSeq, shot));
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        int matches = ctx.get(FIXTURES).size();
        report.expect("футбол: матчи в календаре", matches > 0, "матчей: " + matches);
    }
}
