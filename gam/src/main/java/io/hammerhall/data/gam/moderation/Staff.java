package io.hammerhall.data.gam.moderation;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Модераторы и очередь: смены по Москве (утро 06–14, день 10–18, вечер 14–22, ночь 22–06 — сутки покрыты), часть
 * сотрудников уходит внутри окна — смену за неделю-три до ухода принимает новый. Первый просмотр дела — через
 * логнормальное ожидание (медиана 2 ч, p90 8 ч); в выходные и в неделю после «Йоля» — вдвое дольше. Модератор — на смене,
 * работает в этот день, язык — как у игрока, если есть такой на смене. Один сотрудник выносит вердикты вразрез с
 * остальными (согласие с правдой ≈ 0,6 против ≈ 0,9).
 */
final class Staff {
    static final String[] SIGNS = {"Страж", "Филин", "Скальд", "Сокол", "Ясень", "Секира", "Руна", "Щит", "Волк", "Вереск",
            "Рог", "Ладья"};
    static final long MSK = 3 * 3600L;
    static final double MEDIAN = 7200, SIGMA = 1.08;

    final int n;
    final String[] code, callSign;
    final boolean[] en;
    final int[] shift;
    final LocalDate[] hired, left;
    private final long[] hiredAt, leftAt;
    private final long[][] yule;

    private Staff(int n, long[][] yule) {
        this.n = n;
        this.yule = yule;
        code = new String[n];
        callSign = new String[n];
        en = new boolean[n];
        shift = new int[n];
        hired = new LocalDate[n];
        left = new LocalDate[n];
        hiredAt = new long[n];
        leftAt = new long[n];
    }

    /** Сотрудников по профилю: 8 · 16 · 48. */
    static int count(double scale) {
        return scale >= 1 ? 48 : scale >= 0.1 ? 16 : 8;
    }

    static Staff build(int count, RandomStreams.Stream s, LocalDate from, LocalDate now, long[][] yule) {
        int slots = (int) Math.round(count * 0.8), repl = count - slots;
        record M(int shift, boolean en, LocalDate hired, LocalDate left) {
        }
        List<M> ms = new ArrayList<>();
        int[] order = {1, 2, 3, 0};
        for (int i = 0; i < slots; i++) {
            Rng r = s.at(i + 1);
            int sh = order[i % 4];
            boolean en = i % 4 == 2 || (i >= 8 && r.chance(0.2));
            LocalDate h = from.minusDays(30 + r.nextInt(330));
            ms.add(new M(sh, en, h, null));
        }
        // уходящие — не первые три (у них сотрудник с вердиктами вразрез и ядро смен); замена — за 7–21 сутки до ухода
        long span = now.toEpochDay() - from.toEpochDay();
        for (int j = 0; j < repl; j++) {
            int i = 3 + (j * 5) % Math.max(1, slots - 3);
            while (ms.get(i).left() != null) i = 3 + (i - 2) % Math.max(1, slots - 3);
            Rng r = s.at(1000 + j);
            LocalDate l = from.plusDays(90 + r.nextInt((int) Math.max(1, span - 150)));
            M old = ms.get(i);
            ms.set(i, new M(old.shift(), old.en(), old.hired(), l));
            ms.add(new M(old.shift(), old.en(), l.minusDays(7 + r.nextInt(15)), null));
        }
        ms.sort((a, b) -> a.hired().compareTo(b.hired()));
        Staff st = new Staff(ms.size(), yule);
        java.util.Set<String> used = new java.util.HashSet<>();
        for (int i = 0; i < ms.size(); i++) {
            M m = ms.get(i);
            Rng r = s.at(5000 + i);
            st.code[i] = String.format(java.util.Locale.ROOT, "MOD-%03d", 101 + i);
            String sign;
            do {
                sign = SIGNS[r.nextInt(SIGNS.length)] + "-" + (2 + r.nextInt(98));
            } while (!used.add(sign));
            st.callSign[i] = sign;
            st.en[i] = m.en();
            st.shift[i] = m.shift();
            st.hired[i] = m.hired();
            st.left[i] = m.left();
            st.hiredAt[i] = m.hired().atStartOfDay(ZoneOffset.UTC).toEpochSecond();
            st.leftAt[i] = m.left() == null ? Long.MAX_VALUE : m.left().atStartOfDay(ZoneOffset.UTC).toEpochSecond();
        }
        return st;
    }

    /** Номер сотрудника с вердиктами вразрез — работающий всё окно, на русском, на дневной смене. */
    int discordant() {
        for (int i = 0; i < n; i++) if (!en[i] && left[i] == null && shift[i] == 1) return i;
        return 0;
    }

    static boolean onShift(int shift, long t) {
        int h = Math.floorMod((t + MSK) / 3600, 24);
        return switch (shift) {
            case 0 -> h >= 6 && h < 14;
            case 1 -> h >= 10 && h < 18;
            case 2 -> h >= 14 && h < 22;
            default -> h >= 22 || h < 6;
        };
    }

    boolean works(int i, long t) {
        return t >= hiredAt[i] && t < leftAt[i];
    }

    /** Модератор на смене в момент {@code t}; язык — английский у игрока не на русском, если есть такой. */
    int pick(long t, boolean wantEn, Rng r) {
        int[] c = new int[n];
        int m = 0;
        for (int pass = 0; pass < 3 && m == 0; pass++) {
            for (int i = 0; i < n; i++) {
                if (!works(i, t) && pass < 2) continue;
                if (!onShift(shift[i], t) && pass < 1) continue;
                c[m++] = i;
            }
        }
        int k = 0;
        for (int i = 0; i < m; i++) if (en[c[i]] == wantEn) c[k++] = c[i];
        if (k > 0) m = k;
        return c[r.nextInt(m)];
    }

    /** Ожидание первого просмотра (с), в выходные по Москве и неделю после «Йоля» — вдвое. */
    long delay(long ready, Rng r, double factor) {
        double d = r.logNormal(MEDIAN, SIGMA) * factor;
        if (slow(ready)) d *= 2;
        return Math.max(60, Math.min(14L * 86_400, (long) d));
    }

    boolean slow(long t) {
        DayOfWeek w = LocalDate.ofEpochDay(Math.floorDiv(t + MSK, 86_400)).getDayOfWeek();
        if (w == DayOfWeek.SATURDAY || w == DayOfWeek.SUNDAY) return true;
        for (long[] y : yule) if (t >= y[1] && t < y[1] + 7L * 86_400) return true;
        return false;
    }

    /** Вердикт сотрудника: правда с вероятностью согласия, иначе — один из двух других. */
    int verdict(int moderator, int truth, int options, Rng r) {
        double agree = moderator == discordant() ? 0.6 : 0.9;
        if (r.chance(agree)) return truth;
        int v = r.nextInt(options - 1);
        return v >= truth ? v + 1 : v;
    }
}
