package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * История уровня комиссии (SCD2, {@code fee_tier_history}): уровень пользователя на сутки по Москве — тот же, по
 * которому движок берёт комиссию его сделок (E6: объём за 30 предыдущих суток по шкале дня; у маркетмейкера — mm).
 * Первая версия — с суток регистрации, новая — в сутки, когда уровень сменился (объём или шкала); интервалы
 * [valid_from, valid_to) без разрывов и наложений; последняя — на «сейчас» ({@code is_current}). Случайности нет —
 * только счёт движка, прочие таблицы не сдвигаются.
 */
final class TierHistory {
    /** Версия: пользователь (индекс), сутки начала (от первых суток окна), уровень, объём за 30 суток (копейки). */
    private record V(int user, int day, int tier, long volKop) {
    }

    private final List<User> users;
    private final LocalDate firstDay;
    private final List<V> versions = new ArrayList<>();
    private final int[] cur;
    private final int[] byReg;
    private final int[] regDay;
    private int regPos;
    private long[] lastThresholds;

    TierHistory(List<User> users, LocalDate firstDay) {
        this.users = users;
        this.firstDay = firstDay;
        int n = users.size();
        cur = new int[n];
        Arrays.fill(cur, -1);
        regDay = new int[n];
        Integer[] order = new Integer[n];
        for (int u = 0; u < n; u++) {
            regDay[u] = (int) Math.max(0, Defs.mskDate(users.get(u).registeredAt).toEpochDay() - firstDay.toEpochDay());
            order[u] = u;
        }
        Arrays.sort(order, Comparator.comparingInt((Integer u) -> regDay[u]).thenComparingInt(u -> u));
        byReg = new int[n];
        for (int i = 0; i < n; i++) byReg[i] = order[i];
    }

    /** Уровень по объёму за 30 суток и шкале дня; у маркетмейкера — mm. */
    static int tierOf(User u, long rolling, Defs.Fee[] fees) {
        if (u.kind == User.Kind.MARKET_MAKER) return Defs.TIER_MM;
        int t = 0;
        for (int i = 0; i < Defs.TIER_MM; i++) if (fees[i] != null && rolling >= fees[i].minVolumeKop()) t = i;
        return t;
    }

    /**
     * Сутки {@code day} начались, объём за 30 суток пересчитан: {@code changed} — у кого он изменился. Новые
     * пользователи суток — первая версия; у прочих — новая, если уровень сменился (при смене шкалы — проверяются все).
     */
    void day(int day, Collection<Integer> changed, long[] rolling, Defs.Fee[] fees) {
        long[] th = new long[Defs.TIER_MM];
        for (int i = 0; i < th.length; i++) th[i] = fees[i] == null ? Long.MAX_VALUE : fees[i].minVolumeKop();
        boolean scaleChanged = lastThresholds != null && !Arrays.equals(th, lastThresholds);
        lastThresholds = th;
        while (regPos < byReg.length && regDay[byReg[regPos]] <= day) {
            int u = byReg[regPos++];
            int t = tierOf(users.get(u), rolling[u], fees);
            cur[u] = t;
            versions.add(new V(u, Math.max(day, regDay[u]), t, rolling[u]));
        }
        if (scaleChanged) {
            for (int u = 0; u < cur.length; u++) check(u, day, rolling, fees);
        } else {
            for (int u : changed) check(u, day, rolling, fees);
        }
    }

    private void check(int u, int day, long[] rolling, Defs.Fee[] fees) {
        if (cur[u] < 0) return;
        int t = tierOf(users.get(u), rolling[u], fees);
        if (t == cur[u]) return;
        cur[u] = t;
        versions.add(new V(u, day, t, rolling[u]));
    }

    long size() {
        return versions.size();
    }

    /** Записать: valid_to — начало следующей версии пользователя; порядок и ключ — по (valid_from, пользователь). */
    void write(TableSink sink) throws IOException {
        int n = versions.size();
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        // следующая версия пользователя: версии одного пользователя добавлены по возрастанию суток
        int[] next = new int[n];
        int[] lastOf = new int[users.size()];
        Arrays.fill(lastOf, -1);
        Arrays.fill(next, -1);
        for (int i = 0; i < n; i++) {
            int u = versions.get(i).user();
            if (lastOf[u] >= 0) next[lastOf[u]] = i;
            lastOf[u] = i;
        }
        Arrays.sort(idx, Comparator.comparingInt((Integer i) -> versions.get(i).day()).thenComparingLong(i -> users.get(versions.get(i).user()).id));
        long sk = 1;
        for (int i : idx) {
            V v = versions.get(i);
            LocalDate from = firstDay.plusDays(v.day());
            LocalDate to = next[i] < 0 ? null : firstDay.plusDays(versions.get(next[i]).day());
            sink.add(sk++, users.get(v.user()).id, Defs.TIERS[v.tier()], BigDecimal.valueOf(v.volKop(), 2), from, to, to == null);
        }
        sink.close();
    }
}
