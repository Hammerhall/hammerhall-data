package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.time.Period;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Версии приложения по платформам — функция постоянных (продление окна их не меняет). Поезд выпусков — раз в три недели
 * по понедельникам, номер поезда {@code n} → версия {@code (4 + n / 12).(n % 12).0}; последний поезд до «сейчас» — 7.4
 * (09.08.2027). Телефоны и сайт — каждый поезд; Android TV, tvOS, Tizen и webOS — каждый второй; прошивка
 * приставки — каждый третий, через неделю после поезда, ночью. Раскатка: Android и tvOS — 7 суток, iOS — 7 суток
 * (поэтапный выпуск), Android TV — 3 суток, прошивка — 14 суток, сайт и магазины телевизоров — сразу. Заплатки
 * {@code x.y.1} — у части поездов телефонов и сайта. Заложено: Android TV 7.4.0 (с 10 % в первый день до 100 % за трое
 * суток) — отозвана с выходом 7.4.1 13.08.2027; сайт 6.8.0 (22.02.2027) — сбой лицензий, через сутки — 6.8.1.
 */
final class Versions {
    private Versions() {
    }

    static final int ANDROID = 0, IOS = 1, ANDROID_TV = 2, BOX = 3, TVOS = 4, TIZEN = 5, WEBOS = 6, WEB = 7;
    static final LocalDate LAST_TRAIN = LocalDate.of(2027, 8, 9);
    static final int CADENCE_DAYS = 21, FIRST_D = 37, LAST_D = -3, TRAIN_AT_LAST = 40;
    static final long DAY = 86_400_000L, HOUR = 3_600_000L;
    /** Битая сборка Android TV и её заплатка. */
    static final int BAD_TV_TRAIN = 40;
    static final LocalDateTime BAD_TV_FIX = LocalDateTime.of(2027, 8, 13, 12, 0);
    /** Сбой лицензий сайта: поезд и длительность. */
    static final int BAD_WEB_TRAIN = 32;
    static final long BAD_WEB_HOURS = 24;
    /** Доля поездов телефонов и сайта с заплаткой. */
    static final double HOTFIX = 0.12;

    record V(int platform, int train, int patch, long released, long rollout, long withdrawn, double firstShare) {
        String version() {
            return (4 + train / 12) + "." + (train % 12) + "." + patch;
        }

        boolean withdrawnAt(long t) {
            return t >= withdrawn;
        }
    }

    static long msk(LocalDate d, LocalTime t) {
        return Period.epochOf(d.atTime(t), Period.MOSCOW) * 1000L;
    }

    static long msk(LocalDateTime t) {
        return Period.epochOf(t, Period.MOSCOW) * 1000L;
    }

    /** Все версии по выпуску (затем платформа, номер); id — индекс + 1. */
    static List<V> build(RandomStreams rs) {
        RandomStreams.Stream hot = rs.stream("player.versions.hotfix");
        List<V> out = new ArrayList<>();
        for (int d = FIRST_D; d >= LAST_D; d--) {
            LocalDate day = LAST_TRAIN.minusDays((long) CADENCE_DAYS * d);
            int n = TRAIN_AT_LAST - d;
            add(out, hot, ANDROID, n, day, LocalTime.of(11, 0), 7);
            add(out, hot, IOS, n, day.plusDays(2), LocalTime.of(10, 0), 7);
            add(out, hot, WEB, n, day, LocalTime.of(13, 0), 0);
            if (d % 2 == 0) {
                add(out, hot, ANDROID_TV, n, day, LocalTime.of(12, 0), 3);
                add(out, hot, TVOS, n, day.plusDays(2), LocalTime.of(15, 0), 7);
                add(out, hot, TIZEN, n, day.plusDays(4), LocalTime.of(12, 0), 0);
                add(out, hot, WEBOS, n, day.plusDays(5), LocalTime.of(12, 0), 0);
            }
            if (d % 3 == 0) add(out, hot, BOX, n, day.plusDays(7), LocalTime.of(3, 0), 14);
        }
        out.sort(Comparator.comparingLong(V::released).thenComparingInt(V::platform).thenComparingInt(V::train)
                .thenComparingInt(V::patch));
        return out;
    }

    private static void add(List<V> out, RandomStreams.Stream hot, int p, int n, LocalDate day, LocalTime at, int rolloutDays) {
        long rel = msk(day, at);
        long withdrawn = Long.MAX_VALUE;
        double first = 0;
        if (p == ANDROID_TV && n == BAD_TV_TRAIN) {
            withdrawn = msk(BAD_TV_FIX);
            first = 0.10;
            out.add(new V(p, n, 1, withdrawn, withdrawn + DAY, Long.MAX_VALUE, 0.5));
        } else if (p == WEB && n == BAD_WEB_TRAIN) {
            withdrawn = rel + BAD_WEB_HOURS * HOUR;
            out.add(new V(p, n, 1, withdrawn, withdrawn, Long.MAX_VALUE, 0));
        } else if ((p == ANDROID || p == IOS || p == WEB) && hot.at(p, n).chance(HOTFIX)) {
            long h = msk(day.plusDays(2 + hot.at(p, n, 1).nextInt(4)), LocalTime.of(11, 0));
            out.add(new V(p, n, 1, h, p == WEB ? h : h + 2 * DAY, Long.MAX_VALUE, 0));
        }
        out.add(new V(p, n, 0, rel, rel + rolloutDays * DAY, withdrawn, first));
    }

    /** Сбой лицензий сайта: [начало, конец) в мс. */
    static long[] webLicenseOutage() {
        LocalDate day = LAST_TRAIN.minusDays((long) CADENCE_DAYS * (TRAIN_AT_LAST - BAD_WEB_TRAIN));
        long rel = msk(day, LocalTime.of(13, 0));
        return new long[]{rel, rel + BAD_WEB_HOURS * HOUR};
    }

    /** Платформа устройства по виду, ОС и модели ({@code devices}). */
    static int platform(String kind, String os, boolean ownBox) {
        return switch (kind) {
            case "browser" -> WEB;
            case "phone", "tablet" -> switch (os) {
                case "android" -> ANDROID;
                case "ios", "ipados" -> IOS;
                default -> throw new IllegalArgumentException("ОС телефона " + os);
            };
            case "tv" -> switch (os) {
                case "tizen" -> TIZEN;
                case "webos" -> WEBOS;
                case "android_tv" -> ANDROID_TV;
                default -> throw new IllegalArgumentException("ОС телевизора " + os);
            };
            case "set_top_box" -> ownBox ? BOX : switch (os) {
                case "tvos" -> TVOS;
                case "android_tv" -> ANDROID_TV;
                default -> throw new IllegalArgumentException("ОС приставки " + os);
            };
            default -> throw new IllegalArgumentException("вид устройства " + kind);
        };
    }
}
