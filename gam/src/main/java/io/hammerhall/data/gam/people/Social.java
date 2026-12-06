package io.hammerhall.data.gam.people;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.world.World;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Соцграф: друзья (чаще из одного города и клана, близкие по времени прихода; приглашённый дружит с пригласившим) и
 * кланы (размер — степенной закон 2–50, состав — земляки основателя). Пара друзей — меньший id первым. Доля земляков
 * среди друзей не зависит от плотности профиля: друг-земляк ищется только среди земляков (нет их — друга меньше).
 */
final class Social {
    /** Клан: id (по основанию), тег, глава, основан, распущен (0 — нет). */
    record Clan(int id, String tag, int leader, long founded, long disbanded) {
    }

    /** Член клана: клан, игрок, роль, вступил, вышел (0 — в клане). */
    record Member(int clan, int player, String role, long joined, long left) {
    }

    final List<Clan> clans = new ArrayList<>();
    final List<Member> members = new ArrayList<>();
    /** Пары друзей (меньший id << 32 | больший id), по возрастанию; с — по (0 — по срез). */
    long[] pairs;
    long[] since, until;

    private final People p;
    private final long now;
    private final RandomStreams rs;
    private final int[] byCity;
    private final int[] cityStart, cityLen;

    Social(People p, RandomStreams rs, long now) {
        this.p = p;
        this.rs = rs;
        this.now = now;
        // игроки по городу, внутри — по созданию (id)
        Integer[] o = new Integer[p.n];
        for (int i = 0; i < p.n; i++) o[i] = i;
        Arrays.sort(o, (a, b) -> p.cityIdx[a] != p.cityIdx[b] ? Integer.compare(p.cityIdx[a], p.cityIdx[b]) : Integer.compare(a, b));
        byCity = new int[p.n];
        cityStart = new int[p.n];
        cityLen = new int[p.n];
        for (int k = 0; k < p.n; k++) byCity[k] = o[k];
        int k = 0;
        while (k < p.n) {
            int j = k;
            while (j < p.n && p.cityIdx[byCity[j]] == p.cityIdx[byCity[k]]) j++;
            for (int m = k; m < j; m++) {
                cityStart[m] = k;
                cityLen[m] = j - k;
            }
            k = j;
        }
    }

    long lifeEnd(int i) {
        return Math.min(p.deleted[i], p.created[i] + (long) Math.ceil(Math.max(1, p.life[i])) * World.DAY);
    }

    /** Друзья и кланы; {@code inviter[i]} — пригласивший (индекс, −1 — нет). */
    void build(int[] inviter, Nicknames.Tags tags, double scale) {
        LongList raw = new LongList();
        RandomStreams.Stream st = rs.stream("people.friends");
        int[] pos = new int[p.n];
        for (int k = 0; k < p.n; k++) pos[byCity[k]] = k;
        for (int i = 0; i < p.n; i++) {
            if (inviter[i] >= 0) raw.add(pair(i, inviter[i]));
            if (p.planted[i] == People.BOT_FARM || p.planted[i] == People.GIFT_FRAUD) continue;
            Rng r = st.at(i + 1);
            int k;
            if (p.life[i] == 0) k = r.chance(0.15) ? 1 : 0;
            else k = (int) Math.min(60, Math.floor(r.exponential(1) * 5.0 * (0.4 + 1.2 * p.social[i])) + (Activity.core(p.life[i]) ? 3 : 0));
            for (int a = 0; a < (k + 1) / 2; a++) {
                int j;
                int at = pos[i];
                if (r.chance(0.78)) {
                    // земляк; один в своём городе — земляков нет, и друга меньше (а не друг из другого города)
                    int lo = cityStart[at], len = cityLen[at];
                    if (len < 2) continue;
                    int off = (r.chance(0.5) ? 1 : -1) * (1 + r.nextInt(Math.min(150, len - 1)));
                    int q = at + off;
                    if (q < lo) q += len;
                    if (q >= lo + len) q -= len;
                    j = byCity[q];
                } else {
                    j = i + (r.chance(0.5) ? 1 : -1) * (1 + r.nextInt(3000));
                    if (j < 0 || j >= p.n) continue;
                }
                if (j == i || p.planted[j] == People.BOT_FARM || p.planted[j] == People.GIFT_FRAUD) continue;
                raw.add(pair(i, j));
            }
        }
        clans(tags, scale, raw, pos);
        long[] all = raw.toArray();
        Arrays.sort(all);
        int u = 0;
        for (int k = 0; k < all.length; k++) if (k == 0 || all[k] != all[k - 1]) all[u++] = all[k];
        // с — по
        LongList keep = new LongList(), s = new LongList(), e = new LongList();
        RandomStreams.Stream ts = rs.stream("people.friends.time");
        for (int k = 0; k < u; k++) {
            int a = (int) (all[k] >>> 32) - 1, b = (int) all[k] - 1;
            Rng r = ts.at(all[k]);
            long from = Math.max(p.created[a], p.created[b]);
            boolean referral = inviter[a] == b || inviter[b] == a;
            long t = from + (referral ? 30 + r.nextInt(600) : (long) (r.exponential(2.0) * World.DAY));
            long end = Math.min(p.deleted[a], p.deleted[b]);
            if (t >= now || t >= end) continue;
            long until = 0;
            if (end < now) until = end;
            else if (r.chance(0.07)) {
                long x = t + (10 + r.nextInt(390)) * (long) World.DAY;
                if (x < now) until = x;
            }
            keep.add(all[k]);
            s.add(t);
            e.add(until);
        }
        pairs = keep.toArray();
        since = s.toArray();
        until = e.toArray();
        adjacency();
    }

    static long pair(int a, int b) {
        int lo = Math.min(a, b) + 1, hi = Math.max(a, b) + 1;
        return ((long) lo << 32) | hi;
    }

    private void clans(Nicknames.Tags tags, double scale, LongList raw, int[] pos) {
        RandomStreams.Stream st = rs.stream("people.clans");
        int target = Math.max(2, (int) Math.round(38_000 * scale));
        int cand = 0;
        for (int i = 0; i < p.n; i++) if (founderOk(i)) cand++;
        double prob = Math.min(1, 1.55 * target / Math.max(1, cand));
        boolean[] taken = new boolean[p.n];
        record F(long at, int founder) {
        }
        List<F> founders = new ArrayList<>();
        for (int i = 0; i < p.n; i++) {
            if (!founderOk(i)) continue;
            Rng r = st.at(i + 1);
            if (!r.chance(prob * (Activity.core(p.life[i]) ? 1.6 : 0.85))) continue;
            long maxT = Math.min(now - World.DAY, lifeEnd(i) - World.DAY);
            long at = p.created[i] + (1 + r.nextInt(200)) * (long) World.DAY;
            if (at > maxT) at = p.created[i] + (long) (r.nextDouble() * (maxT - p.created[i]));
            if (at <= p.created[i] || at >= now) continue;
            founders.add(new F(at, i));
        }
        founders.sort((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Integer.compare(a.founder, b.founder));
        for (F f : founders) {
            int i = f.founder;
            if (taken[i]) continue;
            Rng r = st.at(i + 1, 2);
            int id = clans.size() + 1;
            long disband = r.chance(0.15) ? f.at + (60 + r.nextInt(440)) * (long) World.DAY : 0;
            if (disband >= now || (disband != 0 && disband > lifeEnd(i) + 60L * World.DAY)) disband = 0;
            long leaderLeft = disband;
            taken[i] = true;
            clans.add(new Clan(id, tags.next(id), i + 1, f.at, disband));
            List<Member> ms = new ArrayList<>();
            ms.add(new Member(id, i + 1, "leader", f.at, leaderLeft));
            int size = 2 + (int) Math.floor(48 * Math.pow(r.nextDouble(), 2.6));
            int at = pos[i], lo = cityStart[at], len = cityLen[at];
            for (int tries = 0; ms.size() < size && tries < size * 20; tries++) {
                int j;
                if (len >= 2 && r.chance(0.8)) {
                    int q = at + (r.chance(0.5) ? 1 : -1) * (1 + r.nextInt(Math.min(400, len - 1)));
                    if (q < lo) q += len;
                    if (q >= lo + len) q -= len;
                    j = byCity[q];
                } else {
                    j = i + (r.chance(0.5) ? 1 : -1) * (1 + r.nextInt(5000));
                    if (j < 0 || j >= p.n) continue;
                }
                if (taken[j] || p.planted[j] == People.BOT_FARM || p.planted[j] == People.GIFT_FRAUD || p.life[j] < 2) continue;
                long joined = Math.max(f.at, p.created[j]) + (long) (r.nextDouble() * Math.min(30, p.life[j] / 2) * World.DAY);
                long end = lifeEnd(j);
                if (joined >= now || joined >= end || (disband != 0 && joined >= disband)) continue;
                long left = 0;
                if (r.chance(0.7) && end + 20L * World.DAY < now) left = end + (long) (r.nextDouble() * 20 * World.DAY);
                else if (r.chance(0.2)) left = joined + (5 + r.nextInt(200)) * (long) World.DAY;
                if (disband != 0 && (left == 0 || left > disband)) left = disband;
                if (left >= now) left = 0;
                if (left != 0 && left <= joined) left = joined + 3600;
                taken[j] = true;
                ms.add(new Member(id, j + 1, ms.size() <= 2 ? "officer" : "member", joined, left));
            }
            ms.sort((a, b) -> Integer.compare(a.player(), b.player()));
            members.addAll(ms);
            // друзья по клану: у члена — один-два друга среди своих, чаще — земляки (до трёх попыток найти земляка)
            for (Member m : ms) {
                for (int k = 0; k < 1 + r.nextInt(2) && ms.size() > 1; k++) {
                    Member o = ms.get(r.nextInt(ms.size()));
                    for (int t = 0; t < 2 && p.cityIdx[o.player() - 1] != p.cityIdx[m.player() - 1]; t++) o = ms.get(r.nextInt(ms.size()));
                    if (o.player() != m.player()) raw.add(pair(m.player() - 1, o.player() - 1));
                }
            }
        }
        p.clan = new int[p.n];
        p.clanJoin = new int[p.n];
        p.clanLeave = new int[p.n];
        for (Member m : members) {
            int i = m.player() - 1;
            p.clan[i] = m.clan();
            p.clanJoin[i] = (int) (m.joined() - World.LAUNCH);
            p.clanLeave[i] = m.left() == 0 ? Integer.MAX_VALUE : (int) (m.left() - World.LAUNCH);
        }
    }

    private boolean founderOk(int i) {
        return p.planted[i] == People.NONE && p.life[i] >= 30 && p.created[i] < now - 7L * World.DAY;
    }

    private void adjacency() {
        int[] deg = new int[p.n + 1];
        for (long x : pairs) {
            deg[(int) (x >>> 32) - 1]++;
            deg[(int) x - 1]++;
        }
        p.friendStart = new int[p.n + 1];
        for (int i = 0; i < p.n; i++) p.friendStart[i + 1] = p.friendStart[i] + deg[i];
        int total = p.friendStart[p.n];
        p.friendId = new int[total];
        p.friendSince = new int[total];
        p.friendUntil = new int[total];
        int[] fill = Arrays.copyOf(p.friendStart, p.n);
        for (int k = 0; k < pairs.length; k++) {
            int a = (int) (pairs[k] >>> 32) - 1, b = (int) pairs[k] - 1;
            int s = (int) (since[k] - World.LAUNCH), e = until[k] == 0 ? Integer.MAX_VALUE : (int) (until[k] - World.LAUNCH);
            int x = fill[a]++;
            p.friendId[x] = b;
            p.friendSince[x] = s;
            p.friendUntil[x] = e;
            int y = fill[b]++;
            p.friendId[y] = a;
            p.friendSince[y] = s;
            p.friendUntil[y] = e;
        }
    }

    /** Растущий массив long. */
    static final class LongList {
        long[] a = new long[1024];
        int n;

        void add(long v) {
            if (n == a.length) a = Arrays.copyOf(a, n * 2);
            a[n++] = v;
        }

        long[] toArray() {
            return Arrays.copyOf(a, n);
        }
    }
}
