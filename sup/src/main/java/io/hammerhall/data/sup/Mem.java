package io.hammerhall.data.sup;

import io.hammerhall.data.core.gen.GenContext;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.util.Locale;

/**
 * Память по шагам: живая куча после сборки мусора и пик по пулам кучи с прошлого замера — чтобы мерить на {@code small}
 * и {@code medium} и пересчитывать на {@code full} (мир — одинаков во всех профилях, остальное — пропорционально).
 * Включается {@code -Dsup.mem=1}.
 */
public final class Mem {
    private static final boolean ON = "1".equals(System.getProperty("sup.mem")) || Boolean.getBoolean("sup.mem");

    private Mem() {
    }

    public static void log(GenContext ctx, String step) {
        if (!ON) return;
        long peak = 0;
        for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
            if (p.getType() != MemoryType.HEAP) continue;
            peak += p.getPeakUsage().getUsed();
            p.resetPeakUsage();
        }
        System.gc();
        Runtime rt = Runtime.getRuntime();
        long live = rt.totalMemory() - rt.freeMemory();
        ctx.log(String.format(Locale.ROOT, "память: %s — живая %d МБ, пик по пулам %d МБ", step, live >> 20, peak >> 20));
    }
}
