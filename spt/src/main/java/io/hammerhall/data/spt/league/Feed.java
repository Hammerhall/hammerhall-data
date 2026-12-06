package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.spt.league.League.Match;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Лента ключевых событий двух выдуманных поставщиков: «руна» (свой номер — R‹матч›-‹счётчик›) и «скальд» (свой номер —
 * шестнадцатеричный). Каждый шлёт периоды, голы, удары, угловые, фолы, штрафные, удары от ворот, офсайды, сейвы,
 * карточки, замены, VAR —
 * со своей задержкой. Заложено малой долей: дубли (то же сообщение получено ещё раз), опоздание больше минуты,
 * нарушенный порядок получения; поправки — гол, отменённый VAR (new → delete), автор гола у поставщика неверен и
 * исправлен позже (new → update).
 */
public final class Feed {
    /** Сообщение ленты. */
    record Msg(String provider, String eventId, int match, String action, String kind, int minute, Integer stoppage,
               Integer club, Integer player, long sentMs, long receivedMs, int order) {
    }

    private Feed() {
    }

    /** Минута по табло и добавленная: 1-я минута — «1», 45+2 — минута 45, добавлено 2. */
    static int[] clock(int period, int ms) {
        int base = switch (period) {
            case 1 -> 0;
            case 2 -> 45;
            case 3 -> 90;
            case 4 -> 105;
            default -> 120;
        };
        if (period == 5) return new int[]{120, -1};
        int len = period <= 2 ? 45 : 15;
        int m = ms / 60_000 + 1;
        if (m > len) return new int[]{base + len, m - len};
        return new int[]{base + m, -1};
    }

    static List<Msg> build(League L, RandomStreams rs) {
        Set<String> want = new HashSet<>(List.of("period_start", "period_end", "goal", "own_goal", "shot", "corner", "yellow",
                "second_yellow", "red", "substitution", "var", "foul", "offside", "save", "free_kick", "goal_kick"));
        List<Msg> out = new ArrayList<>();
        RandomStreams.Stream st = rs.stream("spt.feed");
        String[] providers = {"runa", "skald"};
        for (Match m : L.matches) {
            Engine.Result r = m.play;
            if (r == null) continue;
            for (int pi = 0; pi < 2; pi++) {
                String prov = providers[pi];
                Rng g = st.at(m.key, pi);
                int counter = 0;
                double median = pi == 0 ? 3500 : 6000;
                for (int i = 0; i < r.n; i++) {
                    String kind = Engine.KINDS[r.kind[i]];
                    if (!want.contains(kind)) continue;
                    // гол, отменённый VAR, в протоколе — удар с исходом cancelled: поставщик успевает прислать гол
                    boolean cancelled = r.kind[i] == Engine.SHOT && r.outcome[i] == Engine.O_CANCELLED;
                    if (kind.equals("shot") && r.period[i] == 5) continue;
                    counter++;
                    String id = pi == 0 ? String.format(Locale.ROOT, "R%d-%04d", m.id, counter)
                            : "sk-" + Long.toHexString(RandomStreams.fnv64(m.id + "/" + counter) & 0xffffffffffL);
                    int[] c = clock(r.period[i], r.periodMs[i]);
                    Integer club = r.team[i] < 0 ? null : (r.team[i] == 0 ? m.home.id : m.away.id);
                    Integer player = r.player[i] == 0 ? null : r.player[i];
                    long sent = r.occurred[i] + latency(g, median);
                    String sendKind = cancelled ? "goal" : kind;
                    Integer sendPlayer = player;
                    boolean wrong = (kind.equals("goal") || cancelled) && g.chance(pi == 0 ? 0.03 : 0.01);
                    if (wrong) sendPlayer = otherPlayer(r, r.team[i], r.player[i], g);
                    add(out, g, prov, id, m.id, "new", sendKind, c, club, sendPlayer, sent);
                    if (wrong && sendPlayer != null) {
                        long fix = sent + 60_000 + g.nextInt(300_000);
                        add(out, g, prov, id, m.id, "update", sendKind, c, club, player, fix);
                    }
                    if (cancelled) {
                        // VAR: удаление гола — когда в протоколе появилось решение
                        long var = r.occurred[i] + 70_000 + g.nextInt(60_000);
                        for (int k = i + 1; k < r.n; k++) {
                            if (r.kind[k] == Engine.VAR && r.related[k] == i + 1) {
                                var = r.occurred[k] + latency(g, median);
                                break;
                            }
                        }
                        add(out, g, prov, id, m.id, "delete", "goal", c, club, player, var);
                    }
                }
            }
        }
        return out;
    }

    static Integer otherPlayer(Engine.Result r, int team, int not, Rng g) {
        List<Integer> l = new ArrayList<>();
        for (Engine.Line x : r.lines) if (x.team == team && x.player.id != not && x.minutes > 0) l.add(x.player.id);
        if (l.isEmpty()) return null;
        l.sort(Integer::compare);
        return l.get(g.nextInt(l.size()));
    }

    static long latency(Rng g, double median) {
        if (g.chance(0.004)) return 60_000 + g.nextInt(240_000);
        return (long) StrictMath.min(55_000, g.logNormal(median, 0.45));
    }

    static void add(List<Msg> out, Rng g, String prov, String id, int match, String action, String kind, int[] c,
                    Integer club, Integer player, long sent) {
        long net = g.chance(0.02) ? 2_000 + g.nextInt(18_000) : 80 + g.nextInt(820);
        out.add(new Msg(prov, id, match, action, kind, c[0], c[1] < 0 ? null : c[1], club, player, sent, sent + net, out.size()));
        if (g.chance(0.012)) {
            long again = sent + net + 300 + g.nextInt(40_000);
            out.add(new Msg(prov, id, match, action, kind, c[0], c[1] < 0 ? null : c[1], club, player, sent, again, out.size()));
        }
    }

    static void write(GenContext ctx, League L) throws IOException {
        List<Msg> all = build(L, ctx.streams());
        all.sort(Comparator.comparingLong(Msg::receivedMs).thenComparing(Msg::provider).thenComparingInt(Msg::order));
        TableSink t = ctx.streamSink("feed_messages");
        long id = 1;
        for (Msg x : all) {
            t.add(id++, x.provider(), x.eventId(), x.match(), x.action(), x.kind(), x.minute(), x.stoppage(), x.club(), x.player(),
                    Math.floorDiv(x.sentMs(), 1000), Math.floorMod(x.sentMs(), 1000),
                    Math.floorDiv(x.receivedMs(), 1000), Math.floorMod(x.receivedMs(), 1000));
        }
        ctx.close("feed_messages");
    }
}
