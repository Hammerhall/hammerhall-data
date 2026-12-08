package io.hammerhall.data.net.change;

import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;
import io.hammerhall.data.net.world.Catalog;

/**
 * Нагрузка клиентов по часам — из полных входов (одна во всех профилях): «Кременъ» — заказы и начала сессий, кино —
 * одновременные просмотры, банк — входы. Нормирована на среднее за окно фактов (1.0 — средний час). От неё — экземпляры
 * сервисов (автомасштабирование), загрузка узлов, фон точек.
 */
public final class Load {
    public final double[] store, movie, bank, platform;
    public final int hours;

    Load(NetInputs.Loaded in, Clock clock) {
        hours = clock.hours + 1;
        store = new double[hours];
        movie = new double[hours];
        bank = new double[hours];
        platform = new double[hours];
        for (int i = 0; i < in.orders; i++) add(store, clock, in.ordAt[i], 6.0);
        for (int i = 0; i < in.sessions; i++) add(store, clock, in.sesStart[i], 1.0);
        for (int i = 0; i < in.logins; i++) add(bank, clock, in.loginAt[i], 1.0);
        // кино: просмотр занимает часы от начала до конца
        for (int i = 0; i < in.views; i++) {
            long s = in.viewStart[i], e = s + 60L * Math.max(1, in.viewMin[i]);
            for (long t = s; t < e; t += 3600) {
                int h = clock.hour(t);
                if (h < 0 || h >= hours) continue;
                double part = Math.min(3600, e - t) / 3600.0;
                movie[h] += part;
            }
        }
        norm(store);
        norm(movie);
        norm(bank);
        for (int h = 0; h < hours; h++) platform[h] = 0.45 * store[h] + 0.35 * movie[h] + 0.2 * bank[h];
        peaks = new double[]{max(platform), max(movie), max(store), max(bank)};
    }

    private final double[] peaks;

    private static double max(double[] a) {
        double m = 0;
        for (double x : a) m = Math.max(m, x);
        return m;
    }

    private static void add(double[] a, Clock clock, long t, double w) {
        int h = clock.hour(t);
        if (h >= 0 && h < a.length) a[h] += w;
    }

    private static void norm(double[] a) {
        double s = 0;
        int n = 0;
        for (int i = 0; i < a.length - 1; i++) {
            s += a[i];
            n++;
        }
        double m = s / Math.max(1, n);
        for (int i = 0; i < a.length; i++) a[i] = m > 0 ? a[i] / m : 1.0;
    }

    /** Нагрузка клиента в час (1.0 — средняя). */
    public double of(int tenant, int hour) {
        int h = Math.max(0, Math.min(hours - 1, hour));
        return switch (tenant) {
            case Catalog.KREMEN -> store[h];
            case Catalog.SVARTALFHEIM -> movie[h];
            case Catalog.DRAUPNIR -> bank[h];
            default -> platform[h];
        };
    }

    /** Пик нагрузки клиента за окно. */
    public double peak(int tenant) {
        return switch (tenant) {
            case Catalog.SVARTALFHEIM -> peaks[1];
            case Catalog.KREMEN -> peaks[2];
            case Catalog.DRAUPNIR -> peaks[3];
            default -> peaks[0];
        };
    }
}
