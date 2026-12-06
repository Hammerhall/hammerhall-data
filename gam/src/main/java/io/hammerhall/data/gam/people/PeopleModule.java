package io.hammerhall.data.gam.people;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.geo.GeoMath;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.gam.GameInputs;
import io.hammerhall.data.gam.world.Geo;
import io.hammerhall.data.gam.world.World;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Модуль {@code people}: учётные записи (≈ 1,8 млн в {@code full}, ≈ 0,68 млн — до окна), их свойства, устройства,
 * привязки подписчиков «Свартальвхейма» (≈ 18 % пользователей Movie — тот же человек: город и год рождения), друзья,
 * кланы, заложенные роли, планы покупок и смен ника. Пишет игроков, смены ников, привязки, друзей и кланы.
 */
public final class PeopleModule implements Module {
    public static final String NAME = "people";
    public static final int FULL_PLAYERS = 1_800_000, FULL_PRE = 680_000;
    public static final double LINK_SHARE = 0.18;
    /** Начало окна — заложенные учётные записи создаются в нём. */
    static final long WINDOW = World.epoch(World.GRID0);

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("world");
    }

    @Override
    public List<String> tables() {
        return List.of("players", "nickname_changes", "account_links", "friendships", "clans", "clan_members");
    }

    /** Рождение учётной записи до выдачи id. */
    static final class Born {
        long at, key;
        byte kind; // 0 обычный, 1 новый по привязке, 2 давний по привязке, 3 смурф, 4 ферма, 5 мошенник
        int countryIdx, cityIdx;
        boolean cityNull;
        int birthYear;
        String language, channel;
        int movieUser = -1;
        long linkAt;
        long relatedKey;
        byte planted;
        float life, base, skill, growth, social;
        boolean toxic;
        int zone;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(World.KEY);
        GameInputs.Loaded in = GameInputs.load(ctx.config());
        RandomStreams rs = ctx.streams();
        double scale = ctx.profile().scale();
        long now = ctx.period().nowEpoch();
        long winStart = ctx.period().startEpoch();
        Activity act = new Activity(rs, w);
        Geography geo = new Geography(w, in);

        List<Born> born = new ArrayList<>();
        regular(born, geo, rs, scale, winStart, now, act);
        List<long[]> links = linked(born, geo, in, rs, scale, now);
        for (Born b : born) traits(b, rs);
        for (Born b : born) if (b.kind == 2) b.life = Math.max(b.life, (b.linkAt - b.at) / (float) World.DAY + 14);
        plantedAccounts(born, geo, rs, scale, now);
        born.sort((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Long.compare(a.key, b.key));

        People p = new People();
        p.n = born.size();
        fill(p, born, geo, in);
        Map<Long, Integer> byKey = new HashMap<>();
        for (int i = 0; i < p.n; i++) byKey.put(born.get(i).key, i);
        for (int i = 0; i < p.n; i++) {
            Born b = born.get(i);
            if (b.relatedKey != 0) p.plantedWith[i] = byKey.get(b.relatedKey);
        }
        for (long[] l : links) l[0] = byKey.get(l[0]);
        links.sort((a, b) -> a[2] != b[2] ? Long.compare(a[2], b[2]) : Long.compare(a[0], b[0]));
        int[] inviter = referrals(p, born, rs);
        deletions(p, born, rs, now);
        roles(p, born, geo, rs, now);
        devices(p, born, in, rs, now);
        payers(p, rs);

        Nicknames names = new Nicknames(rs);
        String[] nick = new String[p.n];
        for (int i = 0; i < p.n; i++) nick[i] = names.next(i + 1, 0);
        Plans.purchases(p, w, act, rs, now);
        Plans.renames(p, w, act, rs, now, names, nick);

        Social social = new Social(p, rs, now);
        social.build(inviter, new Nicknames.Tags(rs), scale);
        ctx.put(People.KEY, p);
        ctx.put(Activity.KEY, act);

        // запись
        TableSink players = ctx.streamSink("players");
        for (int i = 0; i < p.n; i++) {
            Born b = born.get(i);
            players.add(i + 1, nick[i], p.countries.get(p.country[i]), p.cityId[i] == 0 ? null : p.cityId[i], b.language,
                    (short) b.birthYear, p.created[i], b.channel, inviter[i] < 0 ? null : inviter[i] + 1,
                    p.deleted[i] == Long.MAX_VALUE ? null : p.deleted[i]);
        }
        ctx.close("players");
        TableSink nc = ctx.streamSink("nickname_changes");
        for (Plans.Rename r : p.renames) nc.add(r.id(), r.player(), r.oldNick(), r.newNick(), r.at(), r.paid());
        ctx.close("nickname_changes");
        TableSink al = ctx.sink("account_links");
        for (int k = 0; k < links.size(); k++) {
            long[] l = links.get(k);
            int i = (int) l[0];
            al.add(k + 1, i + 1, (int) l[1], l[2], p.unlinkedAt[i] < now ? p.unlinkedAt[i] : null);
        }
        ctx.close("account_links");
        TableSink fr = ctx.streamSink("friendships");
        for (int k = 0; k < social.pairs.length; k++) {
            fr.add((int) (social.pairs[k] >>> 32), (int) social.pairs[k], social.since[k], social.until[k] == 0 ? null : social.until[k]);
        }
        ctx.close("friendships");
        TableSink cl = ctx.streamSink("clans");
        for (Social.Clan c : social.clans) cl.add(c.id(), c.tag(), c.leader(), c.founded(), c.disbanded() == 0 ? null : c.disbanded());
        ctx.close("clans");
        TableSink cm = ctx.streamSink("clan_members");
        for (Social.Member m : social.members) cm.add(m.clan(), m.player(), m.role(), m.joined(), m.left() == 0 ? null : m.left());
        ctx.close("clan_members");
        long payers = 0;
        for (int i = 0; i < p.n; i++) if (p.payer[i] > 0) payers++;
        ctx.log("people: игроков " + p.n + ", привязок " + links.size() + ", друзей " + social.pairs.length + ", кланов "
                + social.clans.size() + ", плательщиков " + payers + ", плановых покупок " + p.purchases.size()
                + ", смен ника " + p.renames.size() + ", ников отброшено проверкой имён " + names.rejected());
        ctx.put(LINKS, links);
    }

    /** Привязки: индекс игрока, пользователь Movie, привязан, отвязан (0 — нет) — для проверок. */
    public static final io.hammerhall.data.core.gen.Key<List<long[]>> LINKS = io.hammerhall.data.core.gen.Key.of("gam.people.links");

    // ---------------------------------------------------------------- география

    /** Страны и города игроков: города страны по населению (справочник задержек), пояса. */
    static final class Geography {
        final List<String> countries = new ArrayList<>();
        final Map<String, Integer> countryIdx = new LinkedHashMap<>();
        final double[] share;
        final int[][] cities;
        final double[][] cum;
        final int[] capital;
        final List<ZoneId> zones = new ArrayList<>();
        final Map<String, Integer> zoneIdx = new HashMap<>();
        final int[] cityZone;
        final String[] cityCountry;
        final double[] cityLat, cityLon;
        final long[] cityPop;
        final World w;

        Geography(World w, GameInputs.Loaded in) {
            this.w = w;
            int nc = w.latCity.length;
            cityZone = new int[nc];
            cityCountry = new String[nc];
            cityLat = new double[nc];
            cityLon = new double[nc];
            cityPop = new long[nc];
            for (int i = 0; i < nc; i++) {
                GameInputs.City c = in.cityById.get(w.latCity[i]);
                cityZone[i] = zone(c.zone());
                cityCountry[i] = c.country();
                cityLat[i] = c.lat();
                cityLon[i] = c.lon();
                cityPop[i] = c.population();
                country(c.country());
            }
            for (String c : Geo.COUNTRIES.keySet()) country(c);
            share = new double[countries.size()];
            cities = new int[countries.size()][];
            cum = new double[countries.size()][];
            capital = new int[countries.size()];
            List<List<Integer>> by = new ArrayList<>();
            for (int k = 0; k < countries.size(); k++) by.add(new ArrayList<>());
            for (int i = 0; i < nc; i++) if (cityPop[i] >= Geo.CITY_MIN_POPULATION) by.get(countryIdx.get(cityCountry[i])).add(i);
            for (int k = 0; k < countries.size(); k++) {
                Geo.Country g = Geo.COUNTRIES.get(countries.get(k));
                share[k] = g == null ? 0 : g.share();
                cities[k] = by.get(k).stream().mapToInt(Integer::intValue).toArray();
                cum[k] = new double[cities[k].length];
                double s = 0;
                for (int j = 0; j < cities[k].length; j++) cum[k][j] = s += cityPop[cities[k][j]];
                GameInputs.Country cc = in.countries.get(countries.get(k));
                capital[k] = -1;
                if (cc != null && cc.capital() != 0 && java.util.Arrays.binarySearch(w.latCity, cc.capital()) >= 0) {
                    capital[k] = w.cityIndex(cc.capital());
                } else if (cities[k].length > 0) {
                    capital[k] = cities[k][cities[k].length - 1];
                }
            }
        }

        private int zone(String z) {
            return zoneIdx.computeIfAbsent(z, k -> {
                zones.add(ZoneId.of(k));
                return zones.size() - 1;
            });
        }

        private void country(String c) {
            if (!countryIdx.containsKey(c)) {
                countryIdx.put(c, countries.size());
                countries.add(c);
            }
        }

        int pickCountry(Rng r) {
            return r.weighted(share);
        }

        int pickCity(Rng r, int country) {
            double[] c = cum[country];
            double x = r.nextDouble() * c[c.length - 1];
            int i = java.util.Arrays.binarySearch(c, x);
            if (i < 0) i = -i - 1;
            return cities[country][Math.min(i, c.length - 1)];
        }

        double km(int a, int b) {
            return GeoMath.haversineKm(cityLat[a], cityLon[a], cityLat[b], cityLon[b]);
        }
    }

    // ---------------------------------------------------------------- рождения

    static final double[] HOUR_W = {2.5, 1.6, 1, 0.6, 0.4, 0.4, 0.5, 0.8, 1.2, 1.6, 2, 2.4, 2.7, 3, 3.2, 3.5, 3.9, 4.4,
            5, 5.6, 6, 6, 5.2, 3.8};

    private static void regular(List<Born> out, Geography geo, RandomStreams rs, double scale, long winStart, long now, Activity act) {
        long nPre = Math.round(FULL_PRE * scale), nIn = Math.round((FULL_PLAYERS - FULL_PRE) * scale);
        long launchDay = World.LAUNCH / World.DAY, startDay = winStart / World.DAY, nowDay = now / World.DAY;
        double[] wPre = new double[(int) (startDay - launchDay)];
        for (int d = 0; d < wPre.length; d++) wPre[d] = (1 + 8 * Math.exp(-d / 10.0)) * act.dayMult(launchDay + d);
        double[] wIn = new double[(int) (nowDay - startDay)];
        for (int d = 0; d < wIn.length; d++) wIn[d] = (1 - 0.2 * d / wIn.length) * act.dayMult(startDay + d);
        RandomStreams.Stream st = rs.stream("people.born");
        allocate(out, geo, st, wPre, launchDay, nPre, World.LAUNCH, winStart);
        allocate(out, geo, st, wIn, startDay, nIn, winStart, now);
    }

    private static void allocate(List<Born> out, Geography geo, RandomStreams.Stream st, double[] wt, long day0, long n,
                                 long notBefore, long before) {
        double total = 0;
        for (double x : wt) total += x;
        double cum = 0;
        long prev = 0;
        for (int d = 0; d < wt.length; d++) {
            cum += wt[d];
            long upTo = Math.round(n * cum / total);
            for (long k = prev; k < upTo; k++) {
                long day = day0 + d;
                Born b = new Born();
                b.key = day * 10_000_000L + (k - prev);
                Rng r = st.at(b.key);
                b.countryIdx = geo.pickCountry(r);
                b.cityIdx = geo.pickCity(r, b.countryIdx);
                b.cityNull = r.chance(0.03);
                if (b.cityNull) b.cityIdx = geo.capital[b.countryIdx];
                b.zone = geo.cityZone[b.cityIdx];
                int sec = r.weighted(HOUR_W) * 3600 + r.nextInt(3600);
                long t = Plans.localToEpoch(day, sec, geo.zones.get(b.zone));
                if (t < notBefore) t = notBefore + r.nextInt(3600);
                if (t >= before) t = before - 1 - r.nextInt(3600);
                b.at = t;
                int year = LocalDate.ofEpochDay(Math.floorDiv(t, World.DAY)).getYear();
                double[] ageW = {25, 35, 27, 11, 2};
                int[][] ages = {{12, 17}, {18, 24}, {25, 34}, {35, 49}, {50, 65}};
                int[] a = ages[r.weighted(ageW)];
                b.birthYear = year - (a[0] + r.nextInt(a[1] - a[0] + 1));
                b.language = language(r, geo.countries.get(b.countryIdx));
                double c = r.nextDouble();
                b.channel = c < 0.45 ? "organic" : c < 0.78 ? "ads" : "referral";
                out.add(b);
            }
            prev = upTo;
        }
    }

    static String language(Rng r, String country) {
        Geo.Country g = Geo.COUNTRIES.get(country);
        if (g == null) return "ru";
        if (r.chance(g.russian())) return "ru";
        if (!g.language().equals("en") && r.chance(0.12)) return "en";
        return g.language();
    }

    /** Подписчики «Свартальвхейма», привязавшие игру: половина — новые игроки, половина — играли раньше. */
    private static List<long[]> linked(List<Born> out, Geography geo, GameInputs.Loaded in, RandomStreams rs, double scale, long now) {
        RandomStreams.Stream pick = rs.stream("people.link.pick"), st = rs.stream("people.link");
        List<long[]> tmp = new ArrayList<>();
        for (int u = 0; u < in.movieUsers.size(); u++) {
            GameInputs.MovieUser m = in.movieUsers.get(u);
            if (pick.unit(m.id()) >= LINK_SHARE * scale) continue;
            Rng r = st.at(m.id());
            long lo = Math.max(m.registeredAt() + 3600, World.LAUNCH + World.DAY);
            long hi = now - World.DAY;
            if (m.deletedAt() != 0) hi = Math.min(hi, m.deletedAt() - 3600);
            if (hi <= lo) continue;
            long linkAt = lo + (long) (r.nextDouble() * (hi - lo));
            int ci = java.util.Arrays.binarySearch(geo.w.latCity, m.cityId());
            if (ci < 0) continue;
            Born b = new Born();
            b.key = -(m.id() + 1L);
            b.movieUser = u;
            b.linkAt = linkAt;
            b.cityIdx = ci;
            b.countryIdx = geo.countryIdx.get(geo.cityCountry[ci]);
            b.zone = geo.cityZone[ci];
            b.birthYear = m.birthYear();
            b.language = language(r, geo.countries.get(b.countryIdx));
            if (r.chance(0.5)) {
                b.kind = 1;
                b.at = linkAt - 60 - r.nextInt(540);
                b.channel = "svartalfheim";
            } else {
                b.kind = 2;
                long maxDays = Math.max(1, Math.min(300, (linkAt - World.LAUNCH) / World.DAY - 1));
                b.at = Math.max(World.LAUNCH + r.nextInt(3600), linkAt - (1 + r.nextInt((int) maxDays)) * (long) World.DAY - r.nextInt(World.DAY));
                if (b.at >= linkAt) b.at = linkAt - World.DAY;
                b.channel = r.chance(0.55) ? "organic" : "ads";
            }
            out.add(b);
            tmp.add(new long[]{b.key, m.id(), linkAt, m.deletedAt() != 0 && m.deletedAt() < now ? m.deletedAt() : 0});
        }
        return tmp;
    }

    private static void traits(Born b, RandomStreams rs) {
        Rng r = rs.stream("people.traits").at(b.key);
        b.life = Activity.life(r);
        b.base = Activity.base(r);
        b.skill = (float) r.gaussianClamped(1400, 170, 900, 2100);
        b.growth = (float) r.uniform(80, 380);
        b.social = (float) Math.pow(r.nextDouble(), 1.5);
        b.toxic = r.chance(0.04);
    }

    /** Заложенные учётные записи: смурфы (у сильного игрока), фермы ботов, мошенники с подарками. */
    private static void plantedAccounts(List<Born> born, Geography geo, RandomStreams rs, double scale, long now) {
        int n = born.size();
        RandomStreams.Stream st = rs.stream("people.planted.accounts");
        List<Born> add = new ArrayList<>();
        // смурфы: основной — сильный, долгоживущий; смурф создан на его устройстве
        int smurfs = Math.max(1, (int) Math.round(0.0008 * n));
        List<Born> mains = new ArrayList<>();
        for (Born b : born) if (b.kind == 0 && b.skill >= 1650 && b.life >= 90 && b.at < now - 120L * World.DAY) mains.add(b);
        for (int k = 0; k < smurfs && !mains.isEmpty(); k++) {
            Rng r = st.at(1, k);
            Born m = mains.get(r.nextInt(mains.size()));
            long maxDays = Math.min((long) m.life, (now - m.at) / World.DAY) - 14;
            if (maxDays < 31) continue;
            Born s = clone(m, 3, 1_000_000_000L + k);
            s.at = m.at + (30 + r.nextInt((int) (maxDays - 30))) * (long) World.DAY + r.nextInt(World.DAY);
            if (s.at < WINDOW) s.at = WINDOW + r.nextInt(400) * (long) World.DAY + r.nextInt(World.DAY);
            if (s.at >= now - 7L * World.DAY) continue;
            s.relatedKey = m.key;
            s.planted = People.SMURF;
            s.life = 25 + r.nextInt(60);
            s.channel = "organic";
            add.add(s);
        }
        // фермы ботов: 3–5 учётных записей в один день, получатель серебра — обычный игрок того же города
        int farms = Math.max(1, (int) Math.round(0.00005 * n));
        List<Born> buyers = new ArrayList<>();
        for (Born b : born) if (b.kind == 0 && b.life >= 200 && b.at < now - 200L * World.DAY && b.at > World.LAUNCH + 30L * World.DAY) buyers.add(b);
        for (int k = 0; k < farms && !buyers.isEmpty(); k++) {
            Rng r = st.at(2, k);
            Born buyer = buyers.get(r.nextInt(buyers.size()));
            long day = buyer.at + (10 + r.nextInt(60)) * (long) World.DAY;
            if (day < WINDOW) day = WINDOW + r.nextInt(500) * (long) World.DAY;
            if (day >= now - 90L * World.DAY) continue;
            int size = 3 + r.nextInt(3);
            for (int j = 0; j < size; j++) {
                Born f = clone(buyer, 4, 2_000_000_000L + k * 10L + j);
                f.at = day + j * 600L + r.nextInt(300);
                f.relatedKey = buyer.key;
                f.planted = People.BOT_FARM;
                f.life = 90 + r.nextInt(60);
                f.skill = 1150;
                f.growth = 50;
                f.channel = "organic";
                f.toxic = false;
                f.birthYear = 1995 + r.nextInt(10);
                add.add(f);
            }
        }
        // мошенники с подарками: 4–7 новых учётных записей за 3 дня, подарки — одним и тем же 1–2 игрокам
        int rings = Math.max(1, (int) Math.round(0.00001 * n));
        List<Born> targets = new ArrayList<>();
        for (Born b : born) if (b.kind == 0 && b.life >= 60 && b.at < now - 120L * World.DAY) targets.add(b);
        for (int k = 0; k < rings && !targets.isEmpty(); k++) {
            Rng r = st.at(3, k);
            Born target = targets.get(r.nextInt(targets.size()));
            Born second = r.chance(0.5) ? targets.get(r.nextInt(targets.size())) : target;
            long start = target.at + (20 + r.nextInt(60)) * (long) World.DAY;
            if (start < WINDOW) start = WINDOW + r.nextInt(600) * (long) World.DAY;
            if (start >= now - 30L * World.DAY) continue;
            int size = 4 + r.nextInt(4);
            for (int j = 0; j < size; j++) {
                Born f = clone(target, 5, 3_000_000_000L + k * 10L + j);
                f.at = start + r.nextInt(3 * World.DAY);
                f.relatedKey = (j % 2 == 0 ? target : second).key;
                f.planted = People.GIFT_FRAUD;
                f.life = 3 + r.nextInt(7);
                f.channel = "ads";
                f.birthYear = 1990 + r.nextInt(15);
                add.add(f);
            }
        }
        born.addAll(add);
    }

    private static Born clone(Born m, int kind, long key) {
        Born s = new Born();
        s.kind = (byte) kind;
        s.key = key;
        s.countryIdx = m.countryIdx;
        s.cityIdx = m.cityIdx;
        s.cityNull = m.cityNull;
        s.zone = m.zone;
        s.birthYear = m.birthYear;
        s.language = m.language;
        s.base = m.base;
        s.skill = m.skill;
        s.growth = m.growth;
        s.social = 0.1f;
        return s;
    }

    private static void fill(People p, List<Born> born, Geography geo, GameInputs.Loaded in) {
        int n = p.n;
        p.created = new long[n];
        p.deleted = new long[n];
        p.cityIdx = new int[n];
        p.cityId = new long[n];
        p.zone = new short[n];
        p.zones.addAll(geo.zones);
        p.country = new byte[n];
        p.countries.addAll(geo.countries);
        p.life = new float[n];
        p.base = new float[n];
        p.day0 = new long[n];
        p.skill = new float[n];
        p.growth = new float[n];
        p.social = new float[n];
        p.toxic = new boolean[n];
        p.payer = new byte[n];
        p.movieUser = new int[n];
        p.linkedAt = new long[n];
        p.unlinkedAt = new long[n];
        p.boxFrom = new long[n];
        p.planted = new byte[n];
        p.plantedWith = new int[n];
        p.sharerCity = new int[n];
        for (int i = 0; i < n; i++) {
            Born b = born.get(i);
            p.created[i] = b.at;
            p.deleted[i] = Long.MAX_VALUE;
            p.cityIdx[i] = b.cityIdx;
            p.cityId[i] = b.cityNull ? 0 : geo.w.latCity[b.cityIdx];
            p.zone[i] = (short) b.zone;
            p.country[i] = (byte) b.countryIdx;
            p.life[i] = b.life;
            p.base[i] = b.base;
            p.day0[i] = Period.localDate(b.at, geo.zones.get(b.zone)).toEpochDay();
            p.skill[i] = b.skill;
            p.growth[i] = b.growth;
            p.social[i] = b.social;
            p.toxic[i] = b.toxic;
            p.movieUser[i] = b.movieUser;
            p.linkedAt[i] = b.movieUser >= 0 ? b.linkAt : 0;
            p.planted[i] = b.planted;
            p.plantedWith[i] = -1;
            p.sharerCity[i] = -1;
            if (b.movieUser >= 0) {
                GameInputs.MovieUser m = in.movieUsers.get(b.movieUser);
                Long box = in.boxFirstSeen.get(m.id());
                p.boxFrom[i] = box == null ? 0 : box;
                p.unlinkedAt[i] = Long.MAX_VALUE;
            }
        }
    }

    /** Приглашённый: пригласивший — недавний игрок того же города (нет такого — той же страны), живой на момент приглашения. */
    private static int[] referrals(People p, List<Born> born, RandomStreams rs) {
        int[] inviter = new int[p.n];
        java.util.Arrays.fill(inviter, -1);
        RandomStreams.Stream st = rs.stream("people.referral");
        for (int i = 0; i < p.n; i++) {
            Born b = born.get(i);
            if (!"referral".equals(b.channel)) continue;
            Rng r = st.at(i + 1);
            int found = -1, country = -1;
            int start = i - 1 - r.nextInt(50);
            for (int j = start; j >= 0 && j > i - 2000; j--) {
                if (p.country[j] != p.country[i] || p.planted[j] != People.NONE) continue;
                long alive = p.created[j] + (long) Math.ceil(Math.max(1, p.life[j])) * World.DAY;
                if (alive > p.created[i] && p.created[j] < p.created[i] - 600) {
                    if (p.cityIdx[j] == p.cityIdx[i]) {
                        found = j;
                        break;
                    }
                    if (country < 0) country = j;
                }
            }
            if (found < 0) found = country;
            if (found < 0) b.channel = "organic";
            else inviter[i] = found;
        }
        return inviter;
    }

    /** Удаление учётной записи: 4 % — через 1–90 дней после ухода (не раньше дня после последнего входа). */
    private static void deletions(People p, List<Born> born, RandomStreams rs, long now) {
        RandomStreams.Stream st = rs.stream("people.deleted");
        for (int i = 0; i < p.n; i++) {
            if (p.planted[i] != People.NONE || born.get(i).kind == 2) continue;
            Rng r = st.at(i + 1);
            if (!r.chance(0.04)) continue;
            long end = World.epoch(LocalDate.ofEpochDay(p.day0[i])) + (long) Math.ceil(Math.max(1, p.life[i]) + 1) * World.DAY;
            long t = end + (1 + r.nextInt(90)) * (long) World.DAY + r.nextInt(World.DAY);
            if (t < now) p.deleted[i] = t;
        }
        // привязка: удаление в Movie (или в игре) — отвязка
        for (int i = 0; i < p.n; i++) {
            if (p.movieUser[i] < 0) continue;
            p.unlinkedAt[i] = Math.min(p.unlinkedAt[i], p.deleted[i]);
        }
    }

    /** Заложенные роли обычных игроков: читер с прицелом, общая учётная запись, торговля победами. */
    private static void roles(People p, List<Born> born, Geography geo, RandomStreams rs, long now) {
        RandomStreams.Stream st = rs.stream("people.planted.roles");
        int wantAim = Math.max(2, (int) Math.round(0.002 * p.n));
        int wantShare = Math.max(1, (int) Math.round(0.0004 * p.n));
        int wantTrades = Math.max(1, (int) Math.round(0.00002 * p.n));
        // кандидаты — по хешу ключа (без сдвига к старым учётным записям)
        List<long[]> aim = new ArrayList<>(), share = new ArrayList<>(), trade = new ArrayList<>();
        for (int i = 0; i < p.n; i++) {
            if (p.planted[i] != People.NONE || born.get(i).kind != 0 || p.deleted[i] != Long.MAX_VALUE) continue;
            if (p.life[i] >= 14 && p.created[i] < now - 30L * World.DAY) aim.add(new long[]{st.at(1, i + 1).nextLong(), i});
            if (p.life[i] >= 60 && p.created[i] < now - 30L * World.DAY) share.add(new long[]{st.at(2, i + 1).nextLong(), i});
            if (p.life[i] >= 150 && p.created[i] < now - 200L * World.DAY && p.created[i] > now - 500L * World.DAY) {
                trade.add(new long[]{st.at(3, i + 1).nextLong(), i});
            }
        }
        java.util.Comparator<long[]> byHash = (a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]);
        aim.sort(byHash);
        share.sort(byHash);
        trade.sort(byHash);
        // читеры: 60 % пойманы сигналом и забанены волной, остальные — нет
        int caught = (int) Math.ceil(wantAim * 0.6);
        for (int k = 0; k < Math.min(wantAim, aim.size()); k++) {
            p.planted[(int) aim.get(k)[1]] = k < caught ? People.AIMBOT_CAUGHT : People.AIMBOT_FREE;
        }
        // общая учётная запись: второй человек — в городе за 3 000+ км
        int done = 0;
        for (long[] c : share) {
            if (done >= wantShare) break;
            int i = (int) c[1];
            if (p.planted[i] != People.NONE) continue;
            Rng r = st.at(4, i + 1);
            int far = -1;
            for (int t = 0; t < 300 && far < 0; t++) {
                int x = geo.pickCity(r, geo.pickCountry(r));
                if (geo.km(x, p.cityIdx[i]) >= 3000 && geo.cityPop[x] >= 100_000) far = x;
            }
            if (far < 0) continue;
            p.planted[i] = People.SHARING;
            p.sharerCity[i] = far;
            done++;
        }
        // торговля победами: двое из одного города, долго играющие
        Map<Integer, List<Integer>> byCity = new HashMap<>();
        for (long[] c : trade) byCity.computeIfAbsent(p.cityIdx[(int) c[1]], k -> new ArrayList<>()).add((int) c[1]);
        done = 0;
        for (long[] c : trade) {
            if (done >= wantTrades) break;
            int i = (int) c[1];
            if (p.planted[i] != People.NONE) continue;
            int j = -1;
            for (int x : byCity.get(p.cityIdx[i])) if (x != i && p.planted[x] == People.NONE) {
                j = x;
                break;
            }
            if (j < 0) continue;
            p.planted[i] = People.WIN_TRADE;
            p.planted[j] = People.WIN_TRADE;
            p.plantedWith[i] = j;
            p.plantedWith[j] = i;
            p.life[i] = Math.max(p.life[i], 400);
            p.life[j] = Math.max(p.life[j], 400);
            done++;
        }
        // получатели фермы и подарков
        for (int i = 0; i < p.n; i++) {
            if (p.planted[i] == People.BOT_FARM && p.plantedWith[i] >= 0) p.planted[p.plantedWith[i]] = People.FARM_BUYER;
            if (p.planted[i] == People.GIFT_FRAUD && p.plantedWith[i] >= 0 && p.planted[p.plantedWith[i]] == People.NONE) {
                p.planted[p.plantedWith[i]] = People.FRAUD_RECIPIENT;
            }
        }
    }

    /**
     * Устройства: основное — при создании (pc 55 %, телефон 28 %, консоль 17 %), второе — у трети неразовых позже;
     * телевизор — у части привязавших игру владельцев приставки «Свартальвхейм Бокс», не раньше её первого появления;
     * смурф — на основном устройстве своего «хозяина»; у общей учётной записи — устройство второго человека.
     */
    private static void devices(People p, List<Born> born, GameInputs.Loaded in, RandomStreams rs, long now) {
        RandomStreams.Stream st = rs.stream("people.devices");
        p.devStart = new int[p.n + 1];
        Social.LongList fp = new Social.LongList(), from = new Social.LongList(), plat = new Social.LongList();
        for (int i = 0; i < p.n; i++) {
            p.devStart[i] = plat.n;
            Rng r = st.at(i + 1);
            int primary = r.weighted(new double[]{55, 17, 28});
            long fingerprint = r.nextLong();
            if (p.planted[i] == People.SMURF && p.plantedWith[i] >= 0) {
                int m = p.devStart[p.plantedWith[i]];
                primary = (int) plat.a[m];
                fingerprint = fp.a[m];
            }
            if (p.planted[i] == People.BOT_FARM) primary = 0;
            plat.add(primary);
            fp.add(fingerprint);
            from.add(p.created[i]);
            if (p.life[i] >= 2 && p.planted[i] == People.NONE && r.chance(0.33)) {
                long t = p.created[i] + (long) (r.nextDouble() * Math.min(p.life[i], 600) * World.DAY);
                if (t < now) {
                    plat.add(r.chance(0.3) ? primary : r.nextInt(3));
                    fp.add(r.nextLong());
                    from.add(t);
                }
            }
            if (p.planted[i] == People.SHARING) {
                plat.add(r.nextInt(3));
                fp.add(r.nextLong());
                from.add(p.created[i] + World.DAY);
            }
            if (p.movieUser[i] >= 0 && p.boxFrom[i] != 0 && r.chance(0.4)) {
                long t = Math.max(p.boxFrom[i], p.linkedAt[i]) + (long) (r.nextDouble() * 30 * World.DAY);
                if (t < now && t < p.unlinkedAt[i]) {
                    plat.add(3);
                    fp.add(r.nextLong());
                    from.add(t);
                }
            }
        }
        p.devStart[p.n] = plat.n;
        p.devPlatform = new byte[plat.n];
        for (int k = 0; k < plat.n; k++) p.devPlatform[k] = (byte) plat.a[k];
        p.devFingerprint = fp.toArray();
        p.devFrom = from.toArray();
    }

    /** Плательщики: ≈ 3 % учётных записей; чаще — ядро и долгоживущие; 10 % — «киты», 30 % — средние. */
    private static void payers(People p, RandomStreams rs) {
        double[] score = new double[p.n];
        double sum = 0;
        for (int i = 0; i < p.n; i++) {
            if (p.life[i] == 0 || (p.planted[i] != People.NONE && p.planted[i] != People.FARM_BUYER
                    && p.planted[i] != People.FRAUD_RECIPIENT && p.planted[i] != People.SHARING)) continue;
            score[i] = (Activity.core(p.life[i]) ? 3 : 1) * p.base[i] * Math.sqrt(Math.min(1, (p.life[i] + 3) / 40.0))
                    * (p.movieUser[i] >= 0 ? 1.3 : 1);
            sum += score[i];
        }
        double c = Plans.PAYER_SHARE * p.n / sum;
        RandomStreams.Stream st = rs.stream("people.payers");
        for (int i = 0; i < p.n; i++) {
            if (score[i] == 0) continue;
            Rng r = st.at(i + 1);
            if (!r.chance(Math.min(0.9, score[i] * c))) continue;
            double u = r.nextDouble();
            p.payer[i] = (byte) (u < 0.10 ? 3 : u < 0.40 ? 2 : 1);
        }
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        People p = ctx.get(People.KEY);
        GameInputs.Loaded in;
        try {
            in = GameInputs.load(ctx.config());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        List<String> bad = new ArrayList<>();
        for (long[] l : ctx.get(LINKS)) {
            int i = (int) l[0];
            GameInputs.MovieUser m = in.movieUsers.get(p.movieUser[i]);
            if (l[2] < m.registeredAt() || (m.deletedAt() != 0 && l[2] >= m.deletedAt())) {
                bad.add("привязка игрока " + (i + 1) + " вне [регистрация, удаление) пользователя " + m.id());
            }
            if (l[2] < p.created[i]) bad.add("привязка игрока " + (i + 1) + " раньше учётной записи");
        }
        report.expectNone("people: привязки — между регистрацией и удалением в Movie", bad,
                "привязок " + ctx.get(LINKS).size());
        // соцграф: кланы не больше 50 (с прошлыми членами), друзья чаще из одного города
        Map<Integer, Integer> size = new HashMap<>();
        int maxSize = 0;
        for (int i = 0; i < p.n; i++) if (p.clan[i] != 0) maxSize = Math.max(maxSize, size.merge(p.clan[i], 1, Integer::sum));
        long pairs = 0, sameCity = 0, sameClan = 0;
        for (int i = 0; i < p.n; i++) {
            for (int k = p.friendStart[i]; k < p.friendStart[i + 1]; k++) {
                int j = p.friendId[k];
                if (j < i) continue;
                pairs++;
                if (p.cityIdx[i] == p.cityIdx[j]) sameCity++;
                if (p.clan[i] != 0 && p.clan[i] == p.clan[j]) sameClan++;
            }
        }
        report.expect("people: кланы — не больше 50 членов; друзья чаще из одного города", maxSize <= 50 && 2 * sameCity > pairs,
                String.format(java.util.Locale.ROOT, "кланов %d, наибольший — %d; пар друзей %d, из одного города %.1f %%, из одного клана %.1f %%",
                        size.size(), maxSize, pairs, 100.0 * sameCity / Math.max(1, pairs), 100.0 * sameClan / Math.max(1, pairs)));
        Map<Byte, Integer> planted = new java.util.TreeMap<>();
        for (int i = 0; i < p.n; i++) if (p.planted[i] != People.NONE) planted.merge(p.planted[i], 1, Integer::sum);
        for (int i = 0; i < p.n; i++) {
            switch (p.planted[i]) {
                case People.AIMBOT_CAUGHT, People.AIMBOT_FREE -> ctx.planted().add("aimbot", i + 1);
                case People.SMURF -> ctx.planted().add("smurf", i + 1);
                case People.SHARING -> ctx.planted().add("account_sharing", i + 1);
                case People.WIN_TRADE -> ctx.planted().add("win_trading", i + 1);
                case People.BOT_FARM -> ctx.planted().add("bot_farm", i + 1);
                case People.GIFT_FRAUD -> ctx.planted().add("gift_fraud", i + 1);
                default -> {
                }
            }
        }
        boolean all = planted.containsKey(People.AIMBOT_CAUGHT) && planted.containsKey(People.AIMBOT_FREE)
                && planted.containsKey(People.SMURF) && planted.containsKey(People.SHARING) && planted.containsKey(People.WIN_TRADE)
                && planted.containsKey(People.BOT_FARM) && planted.containsKey(People.GIFT_FRAUD);
        report.expect("people: заложенные роли есть (читеры пойманные и нет, смурф, общая запись, торговля победами, ферма, "
                + "мошенники)", all, "ролей " + planted.size());
    }
}
