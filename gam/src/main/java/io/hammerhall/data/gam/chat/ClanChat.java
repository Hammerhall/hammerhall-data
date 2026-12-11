package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.gam.chat.Evidence.BLOCKED;
import static io.hammerhall.data.gam.chat.Evidence.BLOCKED_MUTED;
import static io.hammerhall.data.gam.chat.Evidence.DELIVERED;
import static io.hammerhall.data.gam.chat.Evidence.FILTERED;
import static io.hammerhall.data.gam.chat.Evidence.K_LINK;
import static io.hammerhall.data.gam.chat.Evidence.K_NORMAL;
import static io.hammerhall.data.gam.chat.Evidence.K_PHONE;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX1;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX2;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX3;

/**
 * Чат кланов: поток сессий выпуска читается один раз; в части сессии, когда игрок — член клана и клан не распущен,
 * сообщения — по Пуассону от длины этой части. Вход второго человека общей учётной записи (сессия начата в момент сигнала
 * {@code impossible_travel}) пишет в клан на другом языке. Id — по моменту: сообщения собираются компактно, сортируются,
 * текст строится при записи из потока под (сессия, клан, номер). Потоки — {@code chat.clan.*}.
 */
final class ClanChat {
    /** Сообщений на час членства в сессии (до 40 минут — пропорционально). */
    static final double RATE = 0.46;

    private final Published p;
    private final Phrases ph;
    private final Evidence ev;
    private final ChatStats st;
    private final RandomStreams.Stream sCount, sText, sScore;
    private final Map<Integer, Tsv.Longs> sharerLines;
    private final Phrases.Slots slots = new Phrases.Slots();
    private final Tsv.Longs atMs = new Tsv.Longs();
    private final Tsv.Ints session = new Tsv.Ints(), clan = new Tsv.Ints(), player = new Tsv.Ints(), k = new Tsv.Ints();

    ClanChat(Published p, Phrases ph, Evidence ev, ChatStats st, RandomStreams streams, Map<Integer, Tsv.Longs> sharerLines) {
        this.p = p;
        this.ph = ph;
        this.ev = ev;
        this.st = st;
        this.sharerLines = sharerLines;
        sCount = streams.stream("chat.clan.count");
        sText = streams.stream("chat.clan.text");
        sScore = streams.stream("chat.clan.score");
    }

    void run(Path dir, TableSink sink) throws IOException {
        Tsv.read(dir, "sessions", List.of("id", "player_id", "login_at", "logout_at"), r -> {
            int pl = r.i(1);
            int a = p.memFirst(pl), b = p.memEnd(pl);
            if (a == b) return;
            long sid = r.num(0), login = r.num(2), logout = Math.min(r.num(3, p.now), p.now);
            for (int m = a; m < b; m++) {
                long lo = Math.max(login, p.memFrom(m)), hi = Math.min(logout, p.memTo(m));
                if (hi - lo < 60) continue;
                int c = p.memClan(m);
                Rng rng = sCount.at(sid, c);
                boolean shadow = p.shadowLogin(pl, login);
                double lambda = RATE * Math.min(1, (hi - lo) / 2400.0) * (p.toxic[pl - 1] ? 1.3 : 1) + (shadow ? 1.5 : 0);
                int cnt = rng.poisson(lambda);
                if (shadow && cnt == 0) cnt = 1;
                // общая учётная запись: свой человек пишет рядом (в пределах часа) со входом второго
                long[] near = shadow ? null : nearShadow(pl, lo, hi);
                if (near != null) cnt++;
                if (cnt == 0) continue;
                st.clanSessions++;
                long[] t = new long[cnt];
                for (int j = 0; j < cnt; j++) t[j] = lo * 1000 + (long) (rng.nextDouble() * (hi - lo) * 1000);
                if (near != null) t[cnt - 1] = near[0] * 1000 + (long) (rng.nextDouble() * (near[1] - near[0]) * 1000);
                Arrays.sort(t);
                for (int j = 1; j < cnt; j++) if (t[j] <= t[j - 1]) t[j] = t[j - 1] + 1;
                for (int j = 0; j < cnt; j++) {
                    long s = t[j] / 1000;
                    if (s >= hi || s < login || s >= logout || p.clanAt(pl, s) != c || s >= p.clanDisbanded[c - 1]) {
                        st.clanBad++;
                        st.example("клан: игрок " + pl + ", клан " + c + ", " + s);
                    }
                    atMs.add(t[j]);
                    session.add(Math.toIntExact(sid));
                    clan.add(c);
                    player.add(pl);
                    k.add(j | (shadow ? 1 << 16 : 0));
                }
            }
        });
        int n = atMs.size();
        if (n >= (1 << 27)) throw new IOException("сообщений кланов больше 2^27");
        long base = Long.MAX_VALUE;
        for (int i = 0; i < n; i++) base = Math.min(base, atMs.get(i));
        long[] key = new long[n];
        for (int i = 0; i < n; i++) {
            long rel = atMs.get(i) - base;
            if (rel >= (1L << 36)) throw new IOException("сообщения кланов: окно длиннее 2^36 мс");
            key[i] = (rel << 27) | i;
        }
        Arrays.sort(key);
        Map<Integer, Tsv.Longs> shadowMs = new HashMap<>();
        for (int q = 0; q < n; q++) {
            int i = (int) (key[q] & ((1 << 27) - 1));
            long id = q + 1L, ms = atMs.get(i);
            int pl = player.get(i), c = clan.get(i), sid = session.get(i), kk = k.get(i);
            boolean shadow = (kk >> 16) != 0;
            Rng r = sText.at(sid, c, kk & 0xFFFF);
            boolean ruText = shadow != p.isRu(pl);
            String lang = shadow ? (p.isRu(pl) ? "en" : "ru") : p.language(pl);
            int kind = K_NORMAL;
            String text;
            if (!ruText) {
                text = Phrases.GENERIC[r.nextInt(Phrases.GENERIC.length)];
            } else {
                double u = r.nextDouble();
                double pTox = p.toxic[pl - 1] ? 0.08 : 0.004;
                slots.clear();
                slots.hero = p.heroName[r.nextInt(p.heroName.length)];
                slots.map = p.mapName[r.nextInt(p.mapName.length)];
                if (u < pTox) {
                    double v = r.nextDouble();
                    kind = !p.toxic[pl - 1] || v < 0.5 ? K_TOX1 : v < 0.95 ? K_TOX2 : K_TOX3;
                    text = ph.pick(kind == K_TOX1 ? "toxic1" : kind == K_TOX2 ? "toxic2" : "toxic3", r, slots);
                } else if (u < pTox + 0.0004) {
                    kind = r.chance(0.5) ? K_LINK : K_PHONE;
                    text = ph.pick(kind == K_LINK ? "spam_link" : "spam_phone", r, slots);
                } else if (p.yuleAt(ms / 1000) != null && r.chance(0.3)) {
                    text = ph.pick("clan_yule", r, slots);
                    st.clanYule++;
                } else {
                    text = ph.pick("clan", r, slots);
                }
            }
            Rng rs = sScore.at(sid, c, kk & 0xFFFF);
            int score = ruText ? MatchChat.score(kind, rs) : -1;
            int filter = MatchChat.filter(kind, score, true);
            boolean muted = p.muted(pl, ms / 1000);
            int status = muted ? BLOCKED_MUTED : filter == BLOCKED ? FILTERED : DELIVERED;
            sink.add(id, c, pl, (long) sid, ms / 1000, (short) (ms % 1000), lang, text, Evidence.FILTERS[filter],
                    Evidence.STATUSES[status], score < 0 ? null : (short) score);
            st.clanLines++;
            if (filter == BLOCKED) {
                st.clanBlocked++;
                ev.blocked(pl, 0, -1, id, ms, -1, text, score, kind);
            }
            if (muted) st.clanMuted++;
            if (!ruText && !Phrases.generic(text)) st.nonRuBad++;
            if (shadow) {
                st.clanShadow++;
                shadowMs.computeIfAbsent(pl, x -> new Tsv.Longs()).add(ms);
            } else if (p.shadowLogins.containsKey(pl)) {
                sharerLines.computeIfAbsent(pl, x -> new Tsv.Longs()).add(ms);
            }
        }
        // след: строка второго человека и строка своего (чат матча или клана) в пределах часа
        for (Map.Entry<Integer, Tsv.Longs> e : shadowMs.entrySet()) {
            Tsv.Longs own = sharerLines.get(e.getKey());
            for (int i = 0; i < e.getValue().size(); i++) {
                long ms = e.getValue().get(i);
                boolean near = false;
                for (int j = 0; own != null && j < own.size() && !near; j++) near = Math.abs(own.get(j) - ms) <= 3_600_000L;
                if (near) st.clanShadowSwitch++;
            }
        }
    }

    /** Пересечение [lo, hi) с часом вокруг входа второго человека общей учётной записи; нет — {@code null}. */
    private long[] nearShadow(int pl, long lo, long hi) {
        long[] a = p.shadowLogins.get(pl);
        if (a == null) return null;
        for (long s : a) {
            long x = Math.max(lo, s - 3000), y = Math.min(hi, s + 3000);
            if (y - x >= 1) return new long[]{x, y};
        }
        return null;
    }
}
