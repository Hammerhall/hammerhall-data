package io.hammerhall.data.air.world;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Страны и города «Мира» одного прогона: читает их {@code Dataset.readInputs} (заодно сверяя суммы с паспортом), модуль
 * сети берёт готовое; прогон без {@code readInputs} — читает модуль.
 */
public final class WorldSource {
    private List<Path> paths;
    private World world;

    /** Прочитать (повторный вызов с теми же файлами — тот же итог). */
    public synchronized World load(Path cities, Path countries) throws IOException {
        List<Path> p = List.of(cities.toAbsolutePath().normalize(), countries.toAbsolutePath().normalize());
        if (world != null && p.equals(paths)) return world;
        long t0 = System.nanoTime();
        World w = World.read(p.get(0), p.get(1));
        System.out.printf(java.util.Locale.ROOT, "«Мир»: стран %d, городов %d, %.1f с%n", w.countries().size(),
                w.cityCount(), (System.nanoTime() - t0) / 1e9);
        paths = p;
        world = w;
        return w;
    }

    public synchronized World loaded() {
        return world;
    }
}
