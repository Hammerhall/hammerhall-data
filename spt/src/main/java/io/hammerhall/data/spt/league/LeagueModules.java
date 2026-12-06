package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.spt.SptInputs;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.stadium.StadiumWorld;

import java.io.IOException;
import java.util.List;

/** Модули лиги: справочник, игроки, матчи, события, награды. Мир лиги строит первый ({@link Sim}). */
public final class LeagueModules {
    public static final Key<SptInputs.Loaded> INPUTS = Key.of("spt.inputs");

    private LeagueModules() {
    }

    static Integer nz(int v) {
        return v < 0 ? null : v;
    }

    static Long moment(long v) {
        return v <= 0 ? null : v;
    }

    /** Справочник лиги; строит мир лиги — симуляцию окна. */
    public static final class LeagueModule implements Module {
        @Override
        public String name() {
            return "league";
        }

        @Override
        public List<String> tables() {
            return LeagueTables.LEAGUE;
        }

        @Override
        public void generate(GenContext ctx) throws IOException {
            SptInputs.Loaded in = SptInputs.load(ctx.config());
            ctx.put(INPUTS, in);
            League L = Sim.run(in, ctx.streams(), ctx.period());
            ctx.put(League.KEY, L);
            ctx.log("лига: матчей " + L.matches.size() + ", игроков " + L.players.size() + ", переходов " + L.transfers.size());
            ctx.log("лига: " + Calibration.summary(L));
            TableSink t = ctx.sink("competitions");
            for (League.Competition c : L.competitions) t.add(c.id, c.code, c.nameRu, c.nameEn, c.kind, c.level);
            t = ctx.sink("seasons");
            for (League.Season s : L.seasons) {
                boolean league = s.league();
                boolean asg = s.comp.code.equals("asgard");
                String kind = s.comp.kind;
                t.add(s.id, s.comp.id, s.label, s.startsOn, s.endsOn, s.teams, s.rounds, league ? 3 : null, league ? 1 : null,
                        league ? "h2h_points,h2h_wins,h2h_goal_diff,h2h_goals,wins,goal_diff,goals" : null,
                        5, 3, kind.equals("cup") || kind.equals("playoff"), !league, s.foreignSquad, s.foreignField,
                        league ? (asg ? null : 2) : null, league ? 2 : null, league ? 2 : null);
            }
            t = ctx.sink("stadiums");
            for (League.Stadium s : L.stadiums) {
                t.add(s.id, s.nameRu, s.nameEn, s.city.id(), s.lat, s.lon, s.zone.getId(), s.capacity, s.turf, s.heated, s.opened);
            }
            t = ctx.sink("stadium_sectors");
            for (League.Sector s : L.sectors) t.add(s.id, s.stadium.id, s.code, s.stand, s.kind, s.gate, s.rows, s.seatsPerRow);
            t = ctx.sink("clubs");
            for (League.Club c : L.clubs) t.add(c.id, c.def.nameRu(), c.def.nameEn(), c.city.world().id(), c.def.founded(), c.stadium.id);
            t = ctx.sink("coaches");
            for (League.Coach c : L.coaches) {
                t.add(c.id, c.name.first(), c.name.last(), c.name.firstEn(), c.name.lastEn(), c.birth, c.country);
            }
            t = ctx.sink("coach_spells");
            for (League.Spell s : L.spells) t.add(s.id, s.coach.id, s.club.id, s.from, s.to, s.reason);
            t = ctx.sink("referees");
            for (League.Referee r : L.referees) t.add(r.id, r.first, r.last, r.birthYear, r.category, r.cityId);
        }

        @Override
        public void check(GenContext ctx, CheckReport report) {
            LeagueChecks.reference(ctx.get(League.KEY), ctx.get(INPUTS), report);
        }

        @Override
        public List<Aggregate> aggregates() {
            return List.of(Aggregate.sum("stadiums", "capacity"), Aggregate.distinct("coach_spells", "coach_id"),
                    Aggregate.countEq("coach_spells", "end_reason", "sacked"));
        }
    }

    /** Игроки, контракты, переходы, заявки, травмы, дисквалификации. */
    public static final class PlayersModule implements Module {
        @Override
        public String name() {
            return "players";
        }

        @Override
        public List<String> requires() {
            return List.of("league");
        }

        @Override
        public List<String> tables() {
            return LeagueTables.PLAYERS;
        }

        @Override
        public void generate(GenContext ctx) throws IOException {
            League L = ctx.get(League.KEY);
            TableSink t = ctx.sink("players");
            for (League.Player p : L.players) {
                t.add(p.id, p.name.first(), p.name.last(), p.name.firstEn(), p.name.lastEn(), p.birth, p.country, p.pos, p.foot,
                        p.height);
            }
            t = ctx.sink("contracts");
            for (League.Contract k : L.contracts) t.add(k.id, k.player.id, k.club.id, k.kind, k.startsOn, k.endsOn, k.terminatedOn);
            t = ctx.sink("transfers");
            for (League.Transfer x : L.transfers) {
                t.add(x.id, x.player.id, x.from == null ? null : x.from.id, x.to == null ? null : x.to.id, x.at, x.kind,
                        x.fee > 0 ? x.fee : null);
            }
            t = ctx.sink("registrations");
            for (League.Registration r : L.registrations) {
                t.add(r.id, r.player.id, r.club.id, r.season.id, r.shirt, r.from, r.to, r.foreign);
            }
            t = ctx.sink("injuries");
            for (League.Injury i : L.injuries) {
                t.add(i.id, i.player.id, i.match == null ? null : i.match.id, i.started, i.kind, i.expectedDays, i.returned);
            }
            t = ctx.sink("suspensions");
            TableSink sm = ctx.sink("suspension_matches");
            for (League.Suspension s : L.suspensions) {
                t.add(s.id, s.player.id, s.reason, s.match == null || s.match.id == 0 ? null : s.match.id, s.decided, s.games);
                for (Match m : s.missed) if (m.id > 0) sm.add(s.id, m.id);
            }
        }

        @Override
        public void check(GenContext ctx, CheckReport report) {
            LeagueChecks.players(ctx.get(League.KEY), ctx.get(INPUTS), report);
        }

        @Override
        public List<Aggregate> aggregates() {
            return List.of(Aggregate.countEq("players", "position", "GK"), Aggregate.distinct("players", "country_code"),
                    Aggregate.countEq("transfers", "kind", "loan"), Aggregate.countEq("registrations", "foreign_player", "t"),
                    Aggregate.sum("injuries", "expected_days"), Aggregate.sum("suspensions", "matches"));
        }
    }

    /** Туры, матчи, журнал календаря, составы, таблица, санкции, выезды. */
    public static final class MatchesModule implements Module {
        @Override
        public String name() {
            return "matches";
        }

        @Override
        public List<String> requires() {
            return List.of("players");
        }

        @Override
        public List<String> tables() {
            return LeagueTables.MATCHES;
        }

        @Override
        public void generate(GenContext ctx) throws IOException {
            League L = ctx.get(League.KEY);
            StadiumWorld sw = StadiumWorld.get(ctx);
            TableSink t = ctx.sink("rounds");
            for (League.Round r : L.rounds) t.add(r.id, r.season.id, r.no, r.stage, r.from, r.to);
            t = ctx.sink("matches");
            for (Match m : L.matches) {
                boolean played = m.played();
                League.Weather w = m.weather;
                Integer att = played ? Integer.valueOf(sw.attendance(m)) : null;
                t.add(m.id, m.round.id, m.home.id, m.away.id, m.stadium.id, played ? m.referee.id : null, m.date,
                        moment(m.scheduledAt), played ? m.startedAt : null, m.status,
                        played ? m.hg : null, played ? m.ag : null, played ? m.hgHt : null, played ? m.agHt : null,
                        played ? nz(m.hgEt) : null, played ? nz(m.agEt) : null, played ? nz(m.hPens) : null, played ? nz(m.aPens) : null,
                        played ? m.added1 : null, played ? m.added2 : null, att, m.closedDoors, m.neutral,
                        w == null ? null : w.temp, w == null ? null : w.precip, w == null ? null : w.wind, w == null ? null : w.pitch);
            }
            t = ctx.sink("schedule_changes");
            for (League.Change c : L.changes) t.add(c.id, c.match.id, c.at, c.kind, moment(c.oldAt), moment(c.newAt));
            t = ctx.sink("squads");
            for (Match m : L.matches) {
                if (m.play == null) continue;
                for (Engine.Line l : m.play.lines) {
                    League.Club c = l.team == 0 ? m.home : m.away;
                    t.add(m.id, l.player.id, c.id, l.shirt, l.pos, l.start ? "start" : "bench", l.captain, nz(l.onMin),
                            l.onMin < 0 ? null : nz(l.offMin), l.minutes, l.rating < 0 ? null : l.rating);
                }
            }
            t = ctx.sink("standings");
            for (League.Standing s : L.standings) {
                t.add(s.round.id, s.club.id, s.place, s.played, s.won, s.drawn, s.lost, s.gf, s.ga, s.deducted, s.points);
            }
            t = ctx.sink("sanctions");
            for (League.Sanction s : L.sanctions) {
                t.add(s.id, s.club.id, s.season.id, s.match == null ? null : s.match.id, s.kind,
                        s.kind.equals("points_deduction") ? s.points : null, s.reason, s.decidedAt);
            }
            t = ctx.sink("team_trips");
            for (League.Trip x : L.trips) {
                t.add(x.id, x.match.id, x.club.id, x.direction, x.mode, x.flightId == 0 ? null : x.flightId, x.fromCity, x.toCity,
                        x.departs, x.arrives, x.people);
            }
        }

        @Override
        public void check(GenContext ctx, CheckReport report) {
            LeagueChecks.matches(ctx.get(League.KEY), ctx.get(INPUTS), StadiumWorld.get(ctx), ctx.period(), report);
        }

        @Override
        public List<Aggregate> aggregates() {
            return List.of(Aggregate.sum("matches", "home_goals"), Aggregate.sum("matches", "away_goals"),
                    Aggregate.sum("matches", "attendance"), Aggregate.countEq("matches", "status", "played"),
                    Aggregate.sum("squads", "minutes"), Aggregate.sum("standings", "points"),
                    Aggregate.countEq("team_trips", "mode", "flight"));
        }
    }

    /** Протокол матча, удары, лента поставщиков. */
    public static final class EventsModule implements Module {
        @Override
        public String name() {
            return "events";
        }

        @Override
        public List<String> requires() {
            return List.of("matches");
        }

        @Override
        public List<String> tables() {
            return LeagueTables.EVENTS;
        }

        @Override
        public void generate(GenContext ctx) throws IOException {
            League L = ctx.get(League.KEY);
            TableSink ev = ctx.streamSink("match_events");
            TableSink sh = ctx.streamSink("shots");
            for (Match m : L.matches) {
                Engine.Result r = m.play;
                if (r == null) continue;
                for (int i = 0; i < r.n; i++) {
                    long occ = r.occurred[i], rec = r.received[i];
                    Integer club = r.team[i] < 0 ? null : (r.team[i] == 0 ? m.home.id : m.away.id);
                    ev.add(m.id, i + 1, (int) r.period[i], r.periodMs[i], Math.floorDiv(occ, 1000), Math.floorMod(occ, 1000),
                            Math.floorDiv(rec, 1000), Math.floorMod(rec, 1000), club,
                            r.player[i] == 0 ? null : r.player[i], Engine.KINDS[r.kind[i]], Engine.OUTCOMES[r.outcome[i]],
                            coord(r.x[i]), coord(r.y[i]), coord(r.ex[i]), coord(r.ey[i]),
                            r.player2[i] == 0 ? null : r.player2[i], r.related[i] < 0 ? null : r.related[i]);
                }
                for (int[] s : r.shots) {
                    sh.add(m.id, s[0] + 1, Engine.BODY[s[1]], Engine.SITUATION[s[2]], s[3] / 10.0, s[4] / 10.0, s[5] / 1000.0,
                            Engine.OUTCOMES[s[6]], s[7] == 0 ? null : s[7]);
                }
            }
            ctx.close("match_events");
            ctx.close("shots");
            Feed.write(ctx, L);
        }

        static Double coord(short v) {
            return v < 0 ? null : v / 10.0;
        }

        @Override
        public void check(GenContext ctx, CheckReport report) {
            LeagueChecks.events(ctx.get(League.KEY), ctx.period(), report);
        }

        @Override
        public List<Aggregate> aggregates() {
            return List.of(Aggregate.countEq("match_events", "kind", "goal"), Aggregate.countEq("match_events", "kind", "pass"),
                    Aggregate.sum("shots", "xg"), Aggregate.countEq("feed_messages", "action", "delete"));
        }
    }

    /** Награды, гонка бомбардиров, команды тура и сезона. */
    public static final class AwardsModule implements Module {
        @Override
        public String name() {
            return "awards";
        }

        @Override
        public List<String> requires() {
            return List.of("matches");
        }

        @Override
        public List<String> tables() {
            return LeagueTables.AWARDS;
        }

        @Override
        public void generate(GenContext ctx) throws IOException {
            League L = ctx.get(League.KEY);
            TableSink t = ctx.sink("awards");
            for (League.Award a : L.awards) {
                t.add(a.id, a.season.id, a.kind, a.month, a.player == null ? null : a.player.id, a.coach == null ? null : a.coach.id,
                        a.club.id, a.value, a.announcedAt);
            }
            t = ctx.sink("scorer_standings");
            for (League.ScorerRow r : L.scorers) {
                t.add(r.round.id, r.player.id, r.place, r.club.id, r.goals, r.pens, r.assists, r.matches, r.minutes);
            }
            t = ctx.sink("best_elevens");
            for (League.ElevenRow r : L.elevens) {
                t.add(r.id, r.season.id, r.round == null ? null : r.round.id, r.slot, r.pos, r.player.id, r.club.id, r.rating);
            }
        }

        @Override
        public void check(GenContext ctx, CheckReport report) {
            LeagueChecks.awards(ctx.get(League.KEY), report);
        }

        @Override
        public List<Aggregate> aggregates() {
            return List.of(Aggregate.countEq("awards", "kind", "season_top_scorer"), Aggregate.sum("scorer_standings", "goals"));
        }
    }
}
