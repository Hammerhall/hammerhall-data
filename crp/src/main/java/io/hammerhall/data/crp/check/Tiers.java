package io.hammerhall.data.crp.check;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * История уровня комиссии ({@code fee_tier_history}, SCD2) против повтора — своим счётом по таблицам выпуска.
 * Строение: ключ — по порядку (valid_from, пользователь), у каждого пользователя версии подряд без разрывов и наложений,
 * первая — с суток регистрации, соседние — разного уровня, {@code is_current} ⇔ {@code valid_to} пусто, у последней —
 * пусто. Счёт: на каждые сутки окна уровень версии = уровень повтора (объём за 30 предыдущих суток и шкала дня; у
 * маркетмейкера — mm), объём версии = объём повтора в сутки её начала; на «сейчас» — последняя версия; комиссия каждой
 * сделки — по ставке уровня версии на её сутки.
 */
final class Tiers {
    final Violations v = new Violations();
    private final Ref ref;
    private final int users;
    /** Версии пользователя u — [first[u], first[u + 1]) в массивах ниже, по возрастанию начала. */
    private final int[] first;
    private final long[] from, vol;
    private final String[] tier;
    private final int[] pos;
    private final long[] regDay;
    final long rows;

    Tiers(Path dir, Ref ref) throws IOException {
        this.ref = ref;
        this.users = ref.users;
        record Row(int user, long from, long to, String tier, long vol) {
        }
        List<Row> rs = new ArrayList<>();
        try (Tsv t = new Tsv(dir, "fee_tier_history")) {
            int sk = t.col("fee_tier_sk"), u = t.col("user_id"), tr = t.col("tier"), vo = t.col("volume_30d_rub"),
                    vf = t.col("valid_from"), vt = t.col("valid_to"), cur = t.col("is_current");
            long prevFrom = Long.MIN_VALUE, prevUser = 0;
            while (t.next()) {
                String ex = "версия " + t.s(sk);
                if (t.l(sk) != rs.size() + 1) v.add("ключ версии не по порядку", ex);
                long f = LocalDate.parse(t.s(vf)).toEpochDay();
                long to = t.nul(vt) ? Long.MAX_VALUE : LocalDate.parse(t.s(vt)).toEpochDay();
                long user = t.l(u);
                if (f < prevFrom || (f == prevFrom && user <= prevUser)) v.add("порядок не (valid_from, пользователь)", ex);
                prevFrom = f;
                prevUser = user;
                if (t.s(cur).equals("t") != t.nul(vt)) v.add("is_current ≠ (valid_to пусто)", ex);
                if (to <= f) v.add("valid_to не позже valid_from", ex);
                if (user < 1 || user > users) {
                    v.add("версия чужого пользователя", ex);
                    continue;
                }
                rs.add(new Row((int) user - 1, f, to, t.s(tr).intern(), t.u(vo, 2, 0)));
            }
        }
        rows = rs.size();
        first = new int[users + 1];
        for (Row r : rs) first[r.user() + 1]++;
        for (int i = 0; i < users; i++) first[i + 1] += first[i];
        int n = rs.size();
        from = new long[n];
        vol = new long[n];
        tier = new String[n];
        long[] to = new long[n];
        int[] fill = first.clone();
        for (Row r : rs) {
            int i = fill[r.user()]++;
            from[i] = r.from();
            to[i] = r.to();
            tier[i] = r.tier();
            vol[i] = r.vol();
        }
        long day0 = Ref.mskDate(ref.start).toEpochDay();
        regDay = new long[users];
        pos = new int[users];
        for (int u = 0; u < users; u++) {
            regDay[u] = Math.max(day0, Ref.mskDate(ref.registered[u]).toEpochDay());
            pos[u] = -1;
            int a = first[u], b = first[u + 1];
            String ex = "пользователь " + (u + 1);
            if (a == b) {
                v.add("у пользователя нет версии", ex);
                continue;
            }
            if (from[a] != regDay[u]) v.add("первая версия — не с суток регистрации", ex);
            for (int i = a; i < b - 1; i++) {
                if (to[i] != from[i + 1]) v.add("разрыв или наложение версий", ex);
                if (tier[i].equals(tier[i + 1])) v.add("соседние версии одного уровня", ex);
            }
            if (to[b - 1] != Long.MAX_VALUE) v.add("последняя версия закрыта", ex);
        }
    }

    /** Сутки {@code d} начались, {@code rolling} — объём повтора за 30 предыдущих суток (копейки). */
    void day(LocalDate d, long[] rolling) {
        long day = d.toEpochDay();
        // шкала дня: уровень → объём от (без mm), последняя строка не позже d
        Map<String, Ref.Fee> on = new java.util.HashMap<>();
        for (Ref.Fee f : ref.fees) {
            if (f.from().isAfter(d)) continue;
            Ref.Fee have = on.get(f.tier());
            if (have == null || f.from().isAfter(have.from())) on.put(f.tier(), f);
        }
        List<Ref.Fee> scale = new ArrayList<>();
        for (Ref.Fee f : on.values()) if (!f.tier().equals("mm")) scale.add(f);
        scale.sort((a, b) -> Long.compare(a.minKop(), b.minKop()));
        for (int u = 0; u < users; u++) {
            int b = first[u + 1];
            int p = pos[u];
            for (int nx = p < 0 ? first[u] : p + 1; nx < b && from[nx] <= day; nx++) p = nx;
            pos[u] = p;
            if (day < regDay[u]) continue;
            if (p < 0) {
                v.add("нет версии на сутки", "пользователь " + (u + 1) + ", " + d);
                continue;
            }
            String want;
            if (ref.kind[u].equals("market_maker")) {
                want = "mm";
            } else {
                want = null;
                for (Ref.Fee f : scale) if (rolling[u] >= f.minKop()) want = f.tier();
            }
            if (!tier[p].equals(want)) v.add("уровень версии ≠ уровню по объёму за 30 суток (E6)", "пользователь " + (u + 1) + ", " + d);
            if (from[p] == day && vol[p] != rolling[u]) v.add("объём версии ≠ объёму за 30 суток", "пользователь " + (u + 1) + ", " + d);
        }
    }

    /** Уровень версии пользователя на текущие сутки повтора (null — версии нет). */
    String tier(int u) {
        return pos[u] < 0 ? null : tier[pos[u]];
    }

    /** На «сейчас»: у каждого пользователя — последняя версия. */
    void finish() {
        for (int u = 0; u < users; u++) {
            if (first[u] == first[u + 1]) continue;
            if (pos[u] != first[u + 1] - 1) v.add("версия на «сейчас» — не последняя (версии после конца окна)", "пользователь " + (u + 1));
        }
    }
}
