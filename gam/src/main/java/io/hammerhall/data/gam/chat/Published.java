package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.gen.Key;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Прежние таблицы прогона, прочитанные из папки выпуска ({@code ctx.config().out()}): игроки (язык), справочник мира
 * (герои, карты, сервера, патчи и правки, праздники, инциденты), жалобы, санкции, сигналы античита, кланы и члены,
 * друзья (только пары из жалоб). Только чтение; индекс массива — id − 1 у таблиц с id. Читают модули {@code chat} и
 * {@code moderation}; модели прежних модулей не трогаются.
 */
public final class Published {
    public static final Key<Published> KEY = Key.of("gam.chat.published");
    public static final long NONE = Long.MAX_VALUE;
    public static final int DAY = 86_400;

    public static final String[] MODES = {"ranked", "casual", "duel", "event", "custom"};
    public static final int RANKED = 0, CASUAL = 1, DUEL = 2, EVENT = 3, CUSTOM = 4;
    public static final String[] MATCH_RESULTS = {"team1", "team2", "draw", "aborted"};
    public static final String[] RESULTS = {"win", "loss", "draw", "aborted"};
    public static final int WIN = 0, LOSS = 1, DRAW = 2, ABORTED = 3;
    public static final String[] REASONS = {"cheating", "toxicity", "afk", "griefing", "smurf"};
    public static final int CHEATING = 0, TOXICITY = 1, AFK = 2, GRIEFING = 3, SMURF = 4;
    public static final String[] SANCTION_KINDS = {"warning", "chat_mute", "ranked_ban", "temp_ban", "perm_ban", "payment_lock"};
    public static final int WARNING = 0, CHAT_MUTE = 1, RANKED_BAN = 2, TEMP_BAN = 3, PERM_BAN = 4, PAYMENT_LOCK = 5;
    public static final String[] SANCTION_REASONS = {"cheating", "toxicity", "afk", "smurf", "botting", "fraud", "chargeback"};
    public static final int S_CHEATING = 0, S_TOXICITY = 1, S_AFK = 2, S_SMURF = 3, S_BOTTING = 4, S_FRAUD = 5, S_CHARGEBACK = 6;
    public static final String[] SIGNALS = {"aim_snap", "speed", "impossible_stat", "macro", "bot_pattern", "impossible_travel"};
    public static final int BOT_PATTERN = 4, IMPOSSIBLE_TRAVEL = 5;

    public long now, from;

    // игроки
    public int players;
    /** Язык клиента: номер в {@link #languages}; {@link #ru} — номер «ru». */
    public byte[] lang;
    public final List<String> languages = new ArrayList<>();
    public int ru = -1;
    public long[] created;
    /** Токсичный — на него есть жалоба toxicity (иначе выпуск не знает); ферма ботов — сигнал bot_pattern или блокировка botting. */
    public boolean[] toxic, botFarm;

    // мир
    public String[] heroName, mapName;
    public int[] serverRegion;
    public long[] patchReleased;
    public String[] patchKind, patchVersion;
    /** Герои с правкой баланса в патче (по номеру патча − 1). */
    public int[][] patchHeroes;
    /** Окна «Йоля»: [с, по). */
    public long[][] yule;
    public record Incident(int id, int region, String kind, long start, long end) {
    }

    public final List<Incident> incidents = new ArrayList<>();

    // жалобы (по id − 1)
    public int reports;
    public int[] repReporter, repTarget;
    public long[] repMatch, repAt;
    public byte[] repReason;
    /** Жалобы по матчу: номера жалоб, отсортированные по (матч, id). */
    public int[] repByMatch;

    // санкции (по id − 1)
    public int sanctions;
    public int[] sPlayer;
    public byte[] sKind, sReason;
    public short[] sWave;
    public long[] sIssued, sUntil, sAppealed, sRevoked;
    /** Немоты по игроку: CSR — начало, конец. */
    private int[] muteOff;
    private long[] muteFrom, muteTo;

    // сигналы (по id − 1)
    public int detections;
    public int[] dPlayer;
    public long[] dMatch, dAt;
    public byte[] dSignal;
    public short[] dStrength;
    /** Входы второго человека общей учётной записи: игрок → моменты сигналов impossible_travel. */
    public final Map<Integer, long[]> shadowLogins = new HashMap<>();

    // кланы
    public long[] clanFounded, clanDisbanded;
    /** Членства по игроку: CSR — клан, вступил, вышел (NONE — в клане на срез). */
    private int[] memOff, memClan;
    private long[] memFrom, memTo;

    // друзья — только пары жалоб: ключ (меньший << 32 | больший), с, по
    private long[] friendKey, friendFrom, friendTo;

    public static Published read(Path dir, long from, long now) throws IOException {
        Published p = new Published();
        p.from = from;
        p.now = now;
        p.load(dir);
        return p;
    }

    private void load(Path dir) throws IOException {
        Tsv.Ints lg = new Tsv.Ints();
        Tsv.Longs cr = new Tsv.Longs();
        Map<String, Integer> langIdx = new HashMap<>();
        Tsv.read(dir, "players", List.of("id", "language", "created_at"), r -> {
            if (r.num(0) != lg.size() + 1) throw new IOException("players: id не по порядку");
            String l = r.str(1);
            Integer k = langIdx.get(l);
            if (k == null) {
                k = languages.size();
                languages.add(l);
                langIdx.put(l, k);
            }
            lg.add(k);
            cr.add(r.num(2));
        });
        players = lg.size();
        lang = new byte[players];
        if (languages.size() > 127) throw new IOException("players: языков больше 127");
        for (int i = 0; i < players; i++) lang[i] = (byte) lg.get(i);
        created = cr.toArray();
        ru = langIdx.getOrDefault("ru", -1);
        botFarm = new boolean[players];

        List<String[]> h = Tsv.all(dir, "heroes", List.of("id", "name_ru"));
        heroName = new String[h.size()];
        for (String[] x : h) heroName[Integer.parseInt(x[0]) - 1] = x[1];
        List<String[]> m = Tsv.all(dir, "maps", List.of("id", "name_ru"));
        mapName = new String[m.size()];
        for (String[] x : m) mapName[Integer.parseInt(x[0]) - 1] = x[1];
        List<String[]> s = Tsv.all(dir, "servers", List.of("id", "region_id"));
        serverRegion = new int[s.size()];
        for (String[] x : s) serverRegion[Integer.parseInt(x[0]) - 1] = Integer.parseInt(x[1]) - 1;
        List<String[]> pt = Tsv.all(dir, "patches", List.of("id", "released_at", "kind", "version"));
        patchReleased = new long[pt.size()];
        patchKind = new String[pt.size()];
        patchVersion = new String[pt.size()];
        for (String[] x : pt) {
            int k = Integer.parseInt(x[0]) - 1;
            patchReleased[k] = Long.parseLong(x[1]);
            patchKind[k] = x[2];
            patchVersion[k] = x[3];
        }
        List<List<Integer>> ph = new ArrayList<>();
        for (int k = 0; k < pt.size(); k++) ph.add(new ArrayList<>());
        for (String[] x : Tsv.all(dir, "balance_changes", List.of("patch_id", "hero_id"))) {
            List<Integer> l = ph.get(Integer.parseInt(x[0]) - 1);
            int hero = Integer.parseInt(x[1]);
            if (!l.contains(hero)) l.add(hero);
        }
        patchHeroes = new int[pt.size()][];
        for (int k = 0; k < pt.size(); k++) patchHeroes[k] = ph.get(k).stream().mapToInt(Integer::intValue).sorted().toArray();
        List<long[]> y = new ArrayList<>();
        for (String[] x : Tsv.all(dir, "events", List.of("kind", "name_en", "starts_at", "ends_at"))) {
            if (x[0].equals("holiday") && x[1].startsWith("Yule")) y.add(new long[]{Long.parseLong(x[2]), Long.parseLong(x[3])});
        }
        yule = y.toArray(new long[0][]);
        for (String[] x : Tsv.all(dir, "incidents", List.of("id", "region_id", "kind", "starts_at", "ends_at"))) {
            incidents.add(new Incident(Integer.parseInt(x[0]), Integer.parseInt(x[1]) - 1, x[2], Long.parseLong(x[3]),
                    Long.parseLong(x[4])));
        }

        loadReports(dir);
        loadSanctions(dir);
        loadDetections(dir);
        loadClans(dir);
        loadFriends(dir);
    }

    private void loadReports(Path dir) throws IOException {
        Tsv.Ints rep = new Tsv.Ints(), tgt = new Tsv.Ints(), rsn = new Tsv.Ints();
        Tsv.Longs mt = new Tsv.Longs(), at = new Tsv.Longs();
        Tsv.read(dir, "reports", List.of("id", "reporter_id", "target_id", "match_id", "reason", "reported_at"), r -> {
            if (r.num(0) != rep.size() + 1) throw new IOException("reports: id не по порядку");
            rep.add(r.i(1));
            tgt.add(r.i(2));
            mt.add(r.num(3));
            rsn.add(r.index(4, REASONS));
            at.add(r.num(5));
        });
        reports = rep.size();
        repReporter = rep.toArray();
        repTarget = tgt.toArray();
        repMatch = mt.toArray();
        repAt = at.toArray();
        repReason = new byte[reports];
        toxic = new boolean[players];
        for (int k = 0; k < reports; k++) {
            repReason[k] = (byte) rsn.get(k);
            if (repReason[k] == TOXICITY) toxic[repTarget[k] - 1] = true;
        }
        // по матчу: упаковка (матч << 24 | номер) и сортировка; матчей < 2^39, жалоб < 2^24
        if (reports >= (1 << 24) || maxOf(repMatch) >= (1L << 39)) throw new IOException("reports: не упаковать (матч, номер)");
        long[] packed = new long[reports];
        for (int k = 0; k < reports; k++) packed[k] = (repMatch[k] << 24) | k;
        Arrays.sort(packed);
        repByMatch = new int[reports];
        for (int k = 0; k < reports; k++) repByMatch[k] = (int) (packed[k] & 0xFFFFFF);
    }

    private static long maxOf(long[] a) {
        long m = 0;
        for (long x : a) m = Math.max(m, x);
        return m;
    }

    private void loadSanctions(Path dir) throws IOException {
        List<long[]> rows = new ArrayList<>();
        Tsv.read(dir, "sanctions", List.of("id", "player_id", "kind", "reason", "wave", "issued_at", "until", "appealed_at",
                "revoked_at"), r -> {
            if (r.num(0) != rows.size() + 1) throw new IOException("sanctions: id не по порядку");
            rows.add(new long[]{r.num(1), r.index(2, SANCTION_KINDS), r.index(3, SANCTION_REASONS), r.num(4, -1), r.num(5),
                    r.num(6, 0), r.num(7, 0), r.num(8, 0)});
        });
        sanctions = rows.size();
        sPlayer = new int[sanctions];
        sKind = new byte[sanctions];
        sReason = new byte[sanctions];
        sWave = new short[sanctions];
        sIssued = new long[sanctions];
        sUntil = new long[sanctions];
        sAppealed = new long[sanctions];
        sRevoked = new long[sanctions];
        int[] mutes = new int[players + 1];
        for (int k = 0; k < sanctions; k++) {
            long[] x = rows.get(k);
            sPlayer[k] = (int) x[0];
            sKind[k] = (byte) x[1];
            sReason[k] = (byte) x[2];
            sWave[k] = (short) x[3];
            sIssued[k] = x[4];
            sUntil[k] = x[5];
            sAppealed[k] = x[6];
            sRevoked[k] = x[7];
            if (sKind[k] == CHAT_MUTE) mutes[sPlayer[k]]++;
            if (sReason[k] == S_BOTTING) botFarm[sPlayer[k] - 1] = true;
        }
        muteOff = new int[players + 1];
        for (int i = 0; i < players; i++) muteOff[i + 1] = muteOff[i] + mutes[i + 1];
        muteFrom = new long[muteOff[players]];
        muteTo = new long[muteOff[players]];
        int[] fill = Arrays.copyOf(muteOff, players);
        for (int k = 0; k < sanctions; k++) {
            if (sKind[k] != CHAT_MUTE) continue;
            int i = sPlayer[k] - 1;
            muteFrom[fill[i]] = sIssued[k];
            muteTo[fill[i]++] = sUntil[k];
        }
    }

    /** Под немотой в момент {@code t} (секунды). */
    public boolean muted(int playerId, long t) {
        int i = playerId - 1;
        for (int k = muteOff[i]; k < muteOff[i + 1]; k++) if (t >= muteFrom[k] && t < muteTo[k]) return true;
        return false;
    }

    private void loadDetections(Path dir) throws IOException {
        Tsv.Ints pl = new Tsv.Ints(), sg = new Tsv.Ints(), st = new Tsv.Ints();
        Tsv.Longs mt = new Tsv.Longs(), at = new Tsv.Longs();
        Map<Integer, List<Long>> shadow = new HashMap<>();
        Tsv.read(dir, "detections", List.of("id", "player_id", "match_id", "signal", "strength", "detected_at"), r -> {
            if (r.num(0) != pl.size() + 1) throw new IOException("detections: id не по порядку");
            int p = r.i(1), sig = r.index(3, SIGNALS);
            pl.add(p);
            mt.add(r.num(2, 0));
            sg.add(sig);
            st.add(r.i(4));
            at.add(r.num(5));
            if (sig == BOT_PATTERN) botFarm[p - 1] = true;
            if (sig == IMPOSSIBLE_TRAVEL) shadow.computeIfAbsent(p, k -> new ArrayList<>()).add(r.num(5));
        });
        detections = pl.size();
        dPlayer = pl.toArray();
        dMatch = mt.toArray();
        dAt = at.toArray();
        dSignal = new byte[detections];
        dStrength = new short[detections];
        for (int k = 0; k < detections; k++) {
            dSignal[k] = (byte) sg.get(k);
            dStrength[k] = (short) st.get(k);
        }
        for (Map.Entry<Integer, List<Long>> e : shadow.entrySet()) {
            shadowLogins.put(e.getKey(), e.getValue().stream().mapToLong(Long::longValue).sorted().toArray());
        }
    }

    /** Вход второго человека общей учётной записи — сессия начата в момент сигнала impossible_travel. */
    public boolean shadowLogin(int playerId, long loginAt) {
        long[] a = shadowLogins.get(playerId);
        return a != null && Arrays.binarySearch(a, loginAt) >= 0;
    }

    private void loadClans(Path dir) throws IOException {
        Tsv.Longs fo = new Tsv.Longs(), di = new Tsv.Longs();
        Tsv.read(dir, "clans", List.of("id", "founded_at", "disbanded_at"), r -> {
            if (r.num(0) != fo.size() + 1) throw new IOException("clans: id не по порядку");
            fo.add(r.num(1));
            di.add(r.num(2, NONE));
        });
        clanFounded = fo.toArray();
        clanDisbanded = di.toArray();
        Tsv.Ints cl = new Tsv.Ints(), pl = new Tsv.Ints();
        Tsv.Longs jo = new Tsv.Longs(), le = new Tsv.Longs();
        Tsv.read(dir, "clan_members", List.of("clan_id", "player_id", "joined_at", "left_at"), r -> {
            cl.add(r.i(0));
            pl.add(r.i(1));
            jo.add(r.num(2));
            le.add(r.num(3, NONE));
        });
        int n = cl.size();
        memOff = new int[players + 1];
        for (int k = 0; k < n; k++) memOff[pl.get(k)]++;
        for (int i = 0; i < players; i++) memOff[i + 1] += memOff[i];
        // memOff[i + 1] — конец; заполнение с конца
        memClan = new int[n];
        memFrom = new long[n];
        memTo = new long[n];
        int[] fill = Arrays.copyOf(memOff, players + 1);
        for (int k = n - 1; k >= 0; k--) {
            int i = pl.get(k) - 1;
            int at = --fill[i + 1];
            memClan[at] = cl.get(k);
            memFrom[at] = jo.get(k);
            memTo[at] = le.get(k);
        }
    }

    /** Членства игрока: [первое, последнее) в массивах {@link #memClan(int)} и т. п. */
    public int memFirst(int playerId) {
        return memOff[playerId - 1];
    }

    public int memEnd(int playerId) {
        return memOff[playerId];
    }

    public int memClan(int k) {
        return memClan[k];
    }

    public long memFrom(int k) {
        return memFrom[k];
    }

    /** Вышел или распущен клан (раньше из двух); NONE — в клане на срез. */
    public long memTo(int k) {
        return Math.min(memTo[k], clanDisbanded[memClan[k] - 1]);
    }

    /** Клан игрока в момент {@code t}; 0 — не в клане. */
    public int clanAt(int playerId, long t) {
        for (int k = memFirst(playerId); k < memEnd(playerId); k++) if (t >= memFrom(k) && t < memTo(k)) return memClan[k];
        return 0;
    }

    private void loadFriends(Path dir) throws IOException {
        long[] pairs = new long[reports];
        for (int k = 0; k < reports; k++) pairs[k] = pair(repReporter[k], repTarget[k]);
        Arrays.sort(pairs);
        int u = 0;
        for (int k = 0; k < pairs.length; k++) if (k == 0 || pairs[k] != pairs[k - 1]) pairs[u++] = pairs[k];
        long[] want = Arrays.copyOf(pairs, u);
        Tsv.Longs key = new Tsv.Longs(), fr = new Tsv.Longs(), to = new Tsv.Longs();
        Tsv.read(dir, "friendships", List.of("player_id", "friend_id", "since", "until"), r -> {
            long k = pair(r.i(0), r.i(1));
            if (Arrays.binarySearch(want, k) < 0) return;
            key.add(k);
            fr.add(r.num(2));
            to.add(r.num(3, NONE));
        });
        // в таблице — по (player_id, friend_id), то есть по ключу пары
        friendKey = key.toArray();
        friendFrom = fr.toArray();
        friendTo = to.toArray();
        for (int k = 1; k < friendKey.length; k++) {
            if (friendKey[k] <= friendKey[k - 1]) throw new IOException("friendships: пары не по порядку");
        }
    }

    static long pair(int a, int b) {
        return a < b ? ((long) a << 32) | b : ((long) b << 32) | a;
    }

    /** Друзья в момент {@code t} (только пары из жалоб). */
    public boolean friends(int a, int b, long t) {
        int k = Arrays.binarySearch(friendKey, pair(a, b));
        return k >= 0 && t >= friendFrom[k] && t < friendTo[k];
    }

    public boolean isRu(int playerId) {
        return lang[playerId - 1] == ru;
    }

    public String language(int playerId) {
        return languages.get(lang[playerId - 1]);
    }

    /** Окно «Йоля», в которое попадает {@code t}; нет — {@code null}. */
    public long[] yuleAt(long t) {
        for (long[] y : yule) if (t >= y[0] && t < y[1]) return y;
        return null;
    }
}
