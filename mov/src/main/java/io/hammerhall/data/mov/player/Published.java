package io.hammerhall.data.mov.player;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Прежние таблицы прогона, прочитанные из папки выпуска: пользователи, устройства, просмотры, подписки, покупки, каталог,
 * фильмы (хронометраж, год), своё кино и серии. Только чтение; индекс массива — id − 1 (у таблиц с id). Доступ к
 * фильму в момент ({@link #access}) — по тем же таблицам: так неудачные сессии и самопроверка видят одно и то же.
 */
final class Published {
    static final long NEVER = Long.MAX_VALUE;
    static final String[] DEVICE_KINDS = {"tv", "phone", "tablet", "browser", "set_top_box"};
    static final String[] SOURCES = {"subscription", "rent", "buy", "free"};
    static final int TV = 0, PHONE = 1, TABLET = 2, BROWSER = 3, BOX = 4;

    // пользователи
    int nu;
    int[] uCity;
    long[] uReg, uDel;
    // устройства
    int nd;
    int[] dUser;
    byte[] dKind, dPlatform;
    long[] dFirst, dLast;
    // просмотры
    int nv;
    int[] vUser, vDev, vMovie, vOrig, vEp, vWatched;
    long[] vAt;
    boolean[] vDone;
    byte[] vQuality, vSource;
    // хронометраж (с) и год просмотра
    int[] vRuntime;
    short[] vYear;
    boolean[] vSeries;
    // подписки по пользователю: [от, до)
    private int[] subOff;
    private long[] subFrom, subTo;
    // покупки по пользователю
    private int[] purOff, purMovie;
    private long[] purFrom, purTo;
    // каталог по фильму: окна [от, до), доступ, с какого момента по подписке
    private final Map<Integer, long[]> windows = new HashMap<>();
    // своё: проект → вид (1 — сериал), премьера; серия → выход
    private final Map<Integer, Long> premiere = new HashMap<>();
    private final Map<Long, Long> episodeOut = new HashMap<>();

    static Published read(Path dir) throws IOException {
        Published p = new Published();
        p.load(dir);
        return p;
    }

    private void load(Path dir) throws IOException {
        List<long[]> users = new ArrayList<>();
        TsvIn.read(dir, "users", List.of("id", "city_id", "registered_at", "deleted_at"), f -> {
            if (Integer.parseInt(f[0]) != users.size() + 1) throw new IOException("users: id не по порядку");
            users.add(new long[]{Long.parseLong(f[1]), Long.parseLong(f[2]), f[3].isEmpty() ? NEVER : Long.parseLong(f[3])});
        });
        nu = users.size();
        uCity = new int[nu];
        uReg = new long[nu];
        uDel = new long[nu];
        for (int i = 0; i < nu; i++) {
            uCity[i] = (int) users.get(i)[0];
            uReg[i] = users.get(i)[1];
            uDel[i] = users.get(i)[2];
        }
        List<long[]> devs = new ArrayList<>();
        TsvIn.read(dir, "devices", List.of("id", "user_id", "kind", "os", "model", "first_seen_at", "last_seen_at"), f -> {
            if (Integer.parseInt(f[0]) != devs.size() + 1) throw new IOException("devices: id не по порядку");
            devs.add(new long[]{Long.parseLong(f[1]), TsvIn.index(DEVICE_KINDS, f[2]),
                    Versions.platform(f[2], f[3], !f[4].isEmpty()), Long.parseLong(f[5]), Long.parseLong(f[6])});
        });
        nd = devs.size();
        dUser = new int[nd];
        dKind = new byte[nd];
        dPlatform = new byte[nd];
        dFirst = new long[nd];
        dLast = new long[nd];
        for (int i = 0; i < nd; i++) {
            long[] x = devs.get(i);
            dUser[i] = (int) x[0];
            dKind[i] = (byte) x[1];
            dPlatform[i] = (byte) x[2];
            dFirst[i] = x[3];
            dLast[i] = x[4];
        }
        // фильмы: хронометраж и год
        Map<Integer, int[]> movies = new HashMap<>();
        TsvIn.read(dir, "movies", List.of("id", "year", "runtime"), f -> movies.put(Integer.parseInt(f[0]),
                new int[]{Integer.parseInt(f[1]), f[2].isEmpty() ? -1 : Integer.parseInt(f[2])}));
        Map<Integer, int[]> originals = new HashMap<>();
        TsvIn.read(dir, "originals", List.of("id", "kind", "runtime_min", "premiere_at"), f -> {
            int id = Integer.parseInt(f[0]);
            originals.put(id, new int[]{f[1].equals("series") ? 1 : 0, Integer.parseInt(f[2])});
            premiere.put(id, f[3].isEmpty() ? NEVER : Long.parseLong(f[3]));
        });
        Map<Long, Integer> episodes = new HashMap<>();
        TsvIn.read(dir, "original_episodes", List.of("original_id", "episode_no", "runtime_min", "released_at"), f -> {
            long k = Long.parseLong(f[0]) * 1000 + Long.parseLong(f[1]);
            episodes.put(k, Integer.parseInt(f[2]));
            episodeOut.put(k, Long.parseLong(f[3]));
        });
        // просмотры
        List<long[]> views = new ArrayList<>();
        TsvIn.read(dir, "views", List.of("id", "user_id", "device_id", "movie_id", "original_id", "episode_no", "started_at",
                "watched_min", "completed", "quality", "source"), f -> {
            if (Integer.parseInt(f[0]) != views.size() + 1) throw new IOException("views: id не по порядку");
            views.add(new long[]{Long.parseLong(f[1]), Long.parseLong(f[2]), f[3].isEmpty() ? 0 : Long.parseLong(f[3]),
                    f[4].isEmpty() ? 0 : Long.parseLong(f[4]), f[5].isEmpty() ? 0 : Long.parseLong(f[5]), Long.parseLong(f[6]),
                    Long.parseLong(f[7]), f[8].equals("t") ? 1 : 0, TsvIn.index(PlayerSchema.QUALITIES, f[9]),
                    TsvIn.index(SOURCES, f[10])});
        });
        nv = views.size();
        vUser = new int[nv];
        vDev = new int[nv];
        vMovie = new int[nv];
        vOrig = new int[nv];
        vEp = new int[nv];
        vWatched = new int[nv];
        vAt = new long[nv];
        vDone = new boolean[nv];
        vQuality = new byte[nv];
        vSource = new byte[nv];
        vRuntime = new int[nv];
        vYear = new short[nv];
        vSeries = new boolean[nv];
        for (int i = 0; i < nv; i++) {
            long[] x = views.get(i);
            views.set(i, null);
            vUser[i] = (int) x[0];
            vDev[i] = (int) x[1];
            vMovie[i] = (int) x[2];
            vOrig[i] = (int) x[3];
            vEp[i] = (int) x[4];
            vAt[i] = x[5];
            vWatched[i] = (int) x[6];
            vDone[i] = x[7] == 1;
            vQuality[i] = (byte) x[8];
            vSource[i] = (byte) x[9];
            if (vMovie[i] > 0) {
                int[] m = movies.get(vMovie[i]);
                if (m == null) throw new IOException("views " + (i + 1) + ": фильма " + vMovie[i] + " нет в movies");
                vRuntime[i] = 60 * (m[1] > 0 ? m[1] : 90);
                vYear[i] = (short) m[0];
            } else {
                int[] o = originals.get(vOrig[i]);
                if (o == null) throw new IOException("views " + (i + 1) + ": своего " + vOrig[i] + " нет в originals");
                Integer er = vEp[i] > 0 ? episodes.get(vOrig[i] * 1000L + vEp[i]) : null;
                vRuntime[i] = 60 * (er != null ? er : o[1]);
                vYear[i] = 2026;
                vSeries[i] = o[0] == 1;
            }
        }
        // подписки и покупки — по пользователю
        List<long[]> subs = new ArrayList<>();
        TsvIn.read(dir, "subscriptions", List.of("user_id", "started_at", "ends_at"), f -> subs.add(new long[]{Long.parseLong(f[0]),
                Long.parseLong(f[1]), Long.parseLong(f[2])}));
        subs.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        subOff = new int[nu + 1];
        subFrom = new long[subs.size()];
        subTo = new long[subs.size()];
        for (int i = 0; i < subs.size(); i++) {
            long[] s = subs.get(i);
            subOff[(int) s[0]]++;
            subFrom[i] = s[1];
            subTo[i] = s[2];
        }
        for (int u = 0; u < nu; u++) subOff[u + 1] += subOff[u];
        List<long[]> purs = new ArrayList<>();
        TsvIn.read(dir, "purchases", List.of("user_id", "movie_id", "kind", "created_at", "expires_at"), f -> purs.add(new long[]{
                Long.parseLong(f[0]), Long.parseLong(f[1]), Long.parseLong(f[3]), f[2].equals("buy") ? NEVER : Long.parseLong(f[4])}));
        purs.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[2], b[2]));
        purOff = new int[nu + 1];
        purMovie = new int[purs.size()];
        purFrom = new long[purs.size()];
        purTo = new long[purs.size()];
        for (int i = 0; i < purs.size(); i++) {
            long[] s = purs.get(i);
            purOff[(int) s[0]]++;
            purMovie[i] = (int) s[1];
            purFrom[i] = s[2];
            purTo[i] = s[3];
        }
        for (int u = 0; u < nu; u++) purOff[u + 1] += purOff[u];
        Map<Integer, List<long[]>> w = new HashMap<>();
        TsvIn.read(dir, "catalog", List.of("movie_id", "added_at", "removed_at", "access", "subscription_from"), f ->
                w.computeIfAbsent(Integer.parseInt(f[0]), k -> new ArrayList<>()).add(new long[]{Long.parseLong(f[1]),
                        f[2].isEmpty() ? NEVER : Long.parseLong(f[2]), TsvIn.index(new String[]{"subscription", "rent_buy", "free"}, f[3]),
                        f[4].isEmpty() ? NEVER : Long.parseLong(f[4])}));
        for (Map.Entry<Integer, List<long[]>> e : w.entrySet()) {
            long[] flat = new long[e.getValue().size() * 4];
            for (int i = 0; i < e.getValue().size(); i++) System.arraycopy(e.getValue().get(i), 0, flat, 4 * i, 4);
            windows.put(e.getKey(), flat);
        }
    }

    /** Подписка пользователя (индекс) идёт в момент {@code t} (секунды). */
    boolean subscribed(int u, long t) {
        for (int i = subOff[u]; i < subOff[u + 1]; i++) {
            if (subFrom[i] > t) break;
            if (t < subTo[i]) return true;
        }
        return false;
    }

    /**
     * Есть ли у пользователя (индекс) доступ к фильму или серии в момент {@code t} (секунды): своё — по подписке после
     * выхода серии (фильма); фильм — окно каталога с этим моментом и: бесплатно; по подписке (у {@code rent_buy} — с
     * {@code subscription_from}) при идущей подписке; идущий прокат или покупка этого фильма.
     */
    boolean access(int u, int movie, int orig, int ep, long t) {
        if (t < uReg[u] || t >= uDel[u]) return false;
        if (orig > 0) {
            Long out = ep > 0 ? episodeOut.get(orig * 1000L + ep) : premiere.get(orig);
            return out != null && out <= t && subscribed(u, t);
        }
        long[] w = windows.get(movie);
        if (w == null) return false;
        for (int i = 0; i < w.length; i += 4) {
            if (t < w[i] || t >= w[i + 1]) continue;
            int acc = (int) w[i + 2];
            if (acc == 2) return true;
            if (acc == 0 && subscribed(u, t)) return true;
            if (acc == 1) {
                if (w[i + 3] <= t && subscribed(u, t)) return true;
                for (int k = purOff[u]; k < purOff[u + 1]; k++) {
                    if (purMovie[k] == movie && purFrom[k] <= t && t < purTo[k]) return true;
                }
            }
        }
        return false;
    }

    /** Подписок у пользователя (индекс). */
    int subscriptions(int u) {
        return subOff[u + 1] - subOff[u];
    }

    /** Ключ того, что смотрят: фильм — его id, своё — −(проект × 1000 + серия). */
    long item(int v) {
        return vMovie[v] > 0 ? vMovie[v] : -(vOrig[v] * 1000L + vEp[v]);
    }

    /** Устройства пользователя (индексы), по id. */
    int[][] devicesByUser() {
        int[] cnt = new int[nu];
        for (int d = 0; d < nd; d++) cnt[dUser[d] - 1]++;
        int[][] out = new int[nu][];
        for (int u = 0; u < nu; u++) out[u] = new int[cnt[u]];
        Arrays.fill(cnt, 0);
        for (int d = 0; d < nd; d++) {
            int u = dUser[d] - 1;
            out[u][cnt[u]++] = d;
        }
        return out;
    }
}
