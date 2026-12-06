package io.hammerhall.data.spt.tv;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.SptInputs;
import io.hammerhall.data.spt.league.League;
import io.hammerhall.data.spt.league.League.Club;
import io.hammerhall.data.spt.league.League.Match;
import io.hammerhall.data.spt.league.LeagueModules;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Эфиры и просмотры — мир зрителей, один во всех профилях: футбол смотрит ≈ 20 % пользователей «Свартальвхейма»
 * (выбор по хешу id), просмотры считаются для всех, в выпуск идут зрители профиля (по другому хешу id). Эфир входит в
 * подписку (нужна действующая подписка на момент просмотра, устройство — своё, видевшееся в «Кино»), реклама — у всех
 * тарифов. Узоры: подключение к началу, провал в перерыв, рост в конце равного матча, всплеск после гола; на Дальнем
 * Востоке ночные матчи смотрят в повторе. Потоков одновременно — не больше тарифа вместе с просмотрами кино (кроме
 * заложенного «общего пароля»); просмотр на устройстве раньше его первого появления в «Кино» — заложенный шов.
 */
public final class TvWorld {
    public static final Key<TvWorld> KEY = Key.of("spt.tv");
    static final String[] QUALITY = {"SD", "HD", "FHD", "UHD"};

    /** Эфир. */
    public static final class Broadcast {
        public int id;
        public Match match;
        public long starts, ends, replayUntil;
    }

    /** Просмотр. */
    public static final class View {
        public long id;
        public Broadcast b;
        public int user, device;
        public long start, end;
        public boolean live;
        public byte quality, ads;
        public boolean overStreams, deviceSeam;
    }

    public final List<Broadcast> broadcasts = new ArrayList<>();
    public final List<View> views = new ArrayList<>();
    final SptInputs.Loaded in;
    final League L;
    final RandomStreams rs;
    final long from, now;
    final double scale;
    public final Map<Integer, Boolean> selected = new HashMap<>();
    public int planOverStreams, planDeviceSeam;

    TvWorld(League L, SptInputs.Loaded in, RandomStreams rs, Period p, double scale) {
        this.L = L;
        this.in = in;
        this.rs = rs;
        this.from = p.startEpoch();
        this.now = p.nowEpoch();
        this.scale = scale;
    }

    public static TvWorld get(GenContext ctx) {
        if (ctx.has(KEY)) return ctx.get(KEY);
        TvWorld w = new TvWorld(ctx.get(League.KEY), ctx.get(LeagueModules.INPUTS), ctx.streams(), ctx.period(), ctx.profile().scale());
        w.build();
        ctx.put(KEY, w);
        return w;
    }

    /** В эфире: «Асгард», «матч тура» «Мидгарда», кубок с 1/8, Суперкубок, стыки. */
    boolean onAir(Match m, Map<League.Round, Match> matchOfRound) {
        String c = m.season().comp.code;
        if (c.equals("asgard") || c.equals("supercup") || c.equals("playoff")) return true;
        if (c.equals("cup")) return List.of("r16", "qf", "sf", "final").contains(m.round.stage);
        return matchOfRound.get(m.round) == m;
    }

    void build() {
        Map<League.Round, Match> mor = new HashMap<>();
        for (Match m : L.matches) {
            if (!m.season().comp.code.equals("midgard") || !m.played()) continue;
            Match cur = mor.get(m.round);
            int sc = m.home.attendance + m.away.attendance;
            if (cur == null || sc > cur.home.attendance + cur.away.attendance
                    || sc == cur.home.attendance + cur.away.attendance && m.id < cur.id) mor.put(m.round, m);
        }
        for (Match m : L.matches) {
            if (!m.played() || m.startedAt < from + 1800 || m.endedAt + 900 >= now || !onAir(m, mor)) continue;
            Broadcast b = new Broadcast();
            b.match = m;
            b.starts = (m.startedAt - 900) / 60 * 60;
            b.ends = (m.endedAt + 900) / 60 * 60;
            b.replayUntil = b.ends + 30L * 86_400;
            broadcasts.add(b);
        }
        broadcasts.sort(Comparator.comparingLong((Broadcast b) -> b.starts).thenComparingInt(b -> b.match.id));
        for (int i = 0; i < broadcasts.size(); i++) broadcasts.get(i).id = i + 1;
        RandomStreams.Stream prof = rs.stream("spt.viewers.profile");
        List<SptInputs.Viewer> vs = new ArrayList<>(in.viewers);
        vs.sort(Comparator.comparingInt(SptInputs.Viewer::id));
        Map<Integer, List<Club>> clubsByCity = new HashMap<>();
        for (Club c : L.clubs) clubsByCity.computeIfAbsent(c.city.world().id(), k -> new ArrayList<>()).add(c);
        List<Club> popular = new ArrayList<>(L.clubs);
        popular.sort(Comparator.comparingInt(c -> c.id));
        double[] popW = new double[popular.size()];
        for (int i = 0; i < popW.length; i++) popW[i] = popular.get(i).attendance;
        for (SptInputs.Viewer v : vs) {
            selected.put(v.id(), scale >= 1.0 || prof.unit(v.id()) < scale);
            viewer(v, clubsByCity, popular, popW);
        }
        views.sort(Comparator.comparingLong((View x) -> x.start).thenComparingInt(x -> x.user).thenComparingInt(x -> x.b.id)
                .thenComparingLong(x -> x.end));
        for (int i = 0; i < views.size(); i++) views.get(i).id = i + 1;
    }

    /** Подписка пользователя на момент: [начало, конец), тариф не бесплатный. */
    SptInputs.Sub subAt(List<SptInputs.Sub> subs, long t) {
        if (subs == null) return null;
        for (SptInputs.Sub s : subs) if (s.startedAt() <= t && t < s.endsAt() && s.planId() != 1) return s;
        return null;
    }

    static int deviceMax(String kind) {
        return switch (kind) {
            case "tv", "set_top_box" -> 3;
            case "phone" -> 2;
            default -> 2;
        };
    }

    void viewer(SptInputs.Viewer v, Map<Integer, List<Club>> clubsByCity, List<Club> popular, double[] popW) {
        Rng r = rs.stream("spt.tv.viewer").at(v.id());
        List<Club> local = clubsByCity.get(v.cityId());
        Club fav = local != null && r.chance(0.6) ? local.get(r.nextInt(local.size())) : popular.get(r.weighted(popW));
        double eng = StrictMath.min(4, r.logNormal(0.9, 0.7));
        SptInputs.City city = in.cities.get(v.cityId());
        ZoneId zone = ZoneId.of(city == null ? "Europe/Moscow" : city.zone());
        List<SptInputs.Sub> subs = in.subs.get(v.id());
        List<SptInputs.Device> devs = in.devices.getOrDefault(v.id(), List.of());
        if (subs == null || devs.isEmpty()) return;
        boolean sharer = r.chance(0.02);
        // интервалы кино — для лимита потоков
        List<long[]> busy = new ArrayList<>();
        for (SptInputs.MovView mv : in.views.getOrDefault(v.id(), List.of())) busy.add(new long[]{mv.start(), mv.end()});
        List<View> mine = new ArrayList<>();
        RandomStreams.Stream st = rs.stream("spt.tv.watch");
        for (Broadcast b : broadcasts) {
            Match m = b.match;
            double p = 0.27 * eng;
            if (m.home == fav || m.away == fav) p = 0.9 * StrictMath.min(1.2, eng);
            String stage = m.round.stage;
            if (stage.equals("final") || stage.equals("supercup")) p *= 2.2;
            if (m.season().comp.code.equals("midgard") && m.home != fav && m.away != fav) p *= 0.55;
            if (derby(m)) p *= 1.8;
            double u = (st.hash(((long) v.id() << 20) ^ b.id) >>> 11) * 0x1.0p-53;
            if (u >= p) continue;
            if (v.registeredAt() > b.starts || v.deletedAt() > 0 && v.deletedAt() < b.ends) continue;
            Rng q = rs.stream("spt.tv.session").at(v.id(), b.id);
            int localHour = Period.localDateTime(m.startedAt, zone).getHour();
            boolean night = localHour < 7 || localHour >= 23;
            boolean replay = night ? q.chance(0.75) : q.chance(0.12);
            if (replay) {
                long s = b.ends + (night ? 6 * 3600 + q.nextInt(8 * 3600) : 600 + q.nextInt(2 * 86_400));
                long e = s + 1800 + q.nextInt(80 * 60);
                add(mine, v, b, s, e, false, (byte) (1 + (e - s > 3600 ? 1 : 0)), subs, devs, q, false);
                continue;
            }
            long ko = m.startedAt;
            long htStart = m.play.periods[0][1] / 1000, htEnd = m.play.periods[1][0] / 1000, end = m.endedAt;
            List<long[]> goals = new ArrayList<>();
            for (long[] g : m.play.goals) goals.add(new long[]{g[0] / 1000, g[1]});
            long join;
            double w = q.nextDouble();
            if (w < 0.68) join = b.starts + q.nextInt((int) (ko - b.starts + 360));
            else if (w < 0.88 && !goals.isEmpty()) join = goals.get(q.nextInt(goals.size()))[0] + 30 + q.nextInt(480);
            else join = ko + q.nextInt((int) StrictMath.max(60, end - ko));
            int margin = StrictMath.abs(m.evHg - m.evAg);
            long leave = margin <= 1 ? b.ends - q.nextInt(600) : q.chance(0.3) ? ko + (60 + q.nextInt(25)) * 60L + (htEnd - htStart) : b.ends - q.nextInt(900);
            if (leave <= join + 120) leave = StrictMath.min(b.ends, join + 600 + q.nextInt(1800));
            if (join < htStart && leave > htEnd && q.chance(0.32)) {
                // провал в перерыв: ушёл и вернулся (не все)
                long s2 = htStart + q.nextInt(180);
                add(mine, v, b, join, s2, true, (byte) (join < ko ? 1 : 0), subs, devs, q, false);
                if (q.chance(0.7)) add(mine, v, b, htEnd - 60 + q.nextInt(240), leave, true, (byte) 0, subs, devs, q, false);
            } else {
                byte ads = (byte) ((join < ko ? 1 : 0) + (join < htStart && leave > htEnd ? 1 : 0) + (q.chance(0.1) ? 1 : 0));
                add(mine, v, b, join, leave, true, ads, subs, devs, q, false);
            }
            // рост в конце равного матча: досматривают последние минуты
            if (margin == 0 && q.chance(0.25)) add(mine, v, b, end - (10 + q.nextInt(12)) * 60L, b.ends, true, (byte) 0, subs, devs, q, false);
        }
        // лимит потоков вместе с кино: просмотр, превышающий тариф, не случается (кроме заложенного)
        mine.sort(Comparator.comparingLong((View x) -> x.start).thenComparingInt(x -> x.b.id).thenComparingLong(x -> x.end));
        List<long[]> ours = new ArrayList<>();
        int planted = 0;
        for (View x : mine) {
            SptInputs.Sub s = subAt(subs, x.start);
            int limit = s == null ? 0 : in.plans.get(s.planId()).maxStreams();
            int overlap = 0;
            for (long[] b : busy) if (b[0] < x.end && x.start < b[1]) overlap++;
            for (long[] b : ours) if (b[0] < x.end && x.start < b[1]) overlap++;
            if (overlap + 1 > limit && !x.overStreams) continue;
            if (x.overStreams && overlap + 1 <= limit) x.overStreams = false;
            if (x.overStreams) planOverStreams++;
            if (x.deviceSeam) planDeviceSeam++;
            ours.add(new long[]{x.start, x.end});
            views.add(x);
            // заложено: «общий пароль» — у тарифа на один поток ещё один поток с другого устройства в тот же эфир
            if (sharer && x.live && !x.overStreams && planted < 2 && limit == 1) {
                Rng q = rs.stream("spt.tv.share").at(v.id(), x.b.id);
                List<View> extra = new ArrayList<>();
                add(extra, v, x.b, x.start + 60 + q.nextInt(600), x.end, true, (byte) 0, subs, devs, q, true);
                if (!extra.isEmpty() && extra.getFirst().device != x.device && extra.getFirst().start < x.end) {
                    View o = extra.getFirst();
                    planOverStreams++;
                    planted++;
                    ours.add(new long[]{o.start, o.end});
                    views.add(o);
                }
            }
        }
    }

    boolean derby(Match m) {
        for (io.hammerhall.data.spt.league.Clubs.Derby d : io.hammerhall.data.spt.league.Clubs.DERBIES) {
            String a = m.home.name(), b = m.away.name();
            if (d.a().equals(a) && d.b().equals(b) || d.a().equals(b) && d.b().equals(a)) return true;
        }
        return false;
    }

    void add(List<View> out, SptInputs.Viewer v, Broadcast b, long start, long end, boolean live, byte ads,
             List<SptInputs.Sub> subs, List<SptInputs.Device> devs, Rng q, boolean over) {
        if (start >= now || start < from) return;
        end = StrictMath.min(end, now - 1);
        if (live) {
            start = StrictMath.max(start, b.starts);
            end = StrictMath.min(end, b.ends);
        } else {
            if (start > b.replayUntil) return;
            end = StrictMath.min(end, b.replayUntil);
        }
        SptInputs.Sub s = subAt(subs, start);
        if (s == null) return;
        // «общий пароль» — у тарифа на один поток
        if (over && in.plans.get(s.planId()).maxStreams() != 1) return;
        end = StrictMath.min(end, s.endsAt() - 1);
        if (end <= start + 60) return;
        // устройство: видевшееся до начала и после; в эфире — чаще телевизор
        List<SptInputs.Device> ok = new ArrayList<>();
        List<Double> w = new ArrayList<>();
        SptInputs.Device seam = null;
        for (SptInputs.Device d : devs) {
            if (d.firstSeen() <= start && start <= d.lastSeen()) {
                ok.add(d);
                w.add(live && (d.kind().equals("tv") || d.kind().equals("set_top_box")) ? 3.0 : 1.0);
            } else if (d.firstSeen() > start && d.firstSeen() < start + 60L * 86_400) {
                seam = d;
            }
        }
        boolean seamHere = seam != null && q.chance(0.003);
        SptInputs.Device d;
        if (seamHere) {
            d = seam;
        } else {
            if (ok.isEmpty()) return;
            double[] a = new double[w.size()];
            for (int i = 0; i < a.length; i++) a[i] = w.get(i);
            d = ok.get(q.weighted(a));
            if (over) {
                // другой — не тот, что в основном просмотре
                if (ok.size() < 2) return;
                d = ok.get((ok.indexOf(d) + 1) % ok.size());
            }
        }
        String planQ = in.plans.get(s.planId()).maxQuality();
        int qmax = StrictMath.min(Arrays.asList(QUALITY).indexOf(planQ), deviceMax(d.kind()));
        int qual = q.chance(0.82) ? qmax : StrictMath.max(0, qmax - 1);
        View x = new View();
        x.b = b;
        x.user = v.id();
        x.device = d.id();
        x.start = start;
        x.end = end;
        x.live = live;
        x.quality = (byte) qual;
        x.ads = ads;
        x.overStreams = over;
        x.deviceSeam = seamHere;
        out.add(x);
    }

    public boolean selected(int user) {
        return Boolean.TRUE.equals(selected.get(user));
    }

    /** Эфиры по матчу. */
    public Map<Integer, Broadcast> byMatch() {
        Map<Integer, Broadcast> m = new TreeMap<>();
        for (Broadcast b : broadcasts) m.put(b.match.id, b);
        return m;
    }
}
