package io.hammerhall.data.air.dump;

import io.hammerhall.data.core.gen.Config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Выгрузка одного прогона: её части (имена входов — {@link #inputs}: {@code dump} у выгрузки одним файлом,
 * {@code dump1 … dumpN} у выгрузки частями), пути и итог первого прохода ({@link DumpScan}). Первый проход делает
 * {@code Dataset.readInputs} — заодно считает и сверяет sha256 частей (тот же проход, без лишнего чтения файлов);
 * модули берут готовое. Если прогон начат без {@code readInputs}, первый проход делает первый модуль.
 */
public final class DumpSource {
    private final List<String> inputs;
    private List<Path> paths;
    private DumpScan scan;

    /** @param inputs имена входов-частей по порядку */
    public DumpSource(List<String> inputs) {
        if (inputs.isEmpty()) throw new IllegalArgumentException("нет частей выгрузки");
        this.inputs = List.copyOf(inputs);
    }

    /** Имена входов-частей по порядку. */
    public List<String> inputs() {
        return inputs;
    }

    /** Пути к частям выгрузки прогона (по порядку). */
    public List<Path> parts(Config cfg) {
        List<Path> out = new ArrayList<>();
        for (String name : inputs) out.add(cfg.input(name).toAbsolutePath().normalize());
        return out;
    }

    /** Первый проход по выгрузке прогона ({@link #scan(List)}). */
    public DumpScan scan(Config cfg) throws IOException {
        return scan(parts(cfg));
    }

    /** Первый проход по выгрузке из частей {@code files} (повторный вызов с теми же частями — тот же итог). */
    public synchronized DumpScan scan(List<Path> files) throws IOException {
        List<Path> p = new ArrayList<>();
        for (Path f : files) p.add(f.toAbsolutePath().normalize());
        if (scan != null && p.equals(paths)) return scan;
        for (int i = 0; i < p.size(); i++) {
            if (!Files.isRegularFile(p.get(i))) {
                String in = i < inputs.size() ? inputs.get(i) : "dump";
                throw new IOException("нет выгрузки " + p.get(i) + " — путь: --" + in + " ПУТЬ, -Dair." + in + ", AIR_"
                        + in.toUpperCase(Locale.ROOT) + " или air/work/<файл>");
            }
        }
        long t0 = System.nanoTime();
        System.out.println("выгрузка " + (p.size() == 1 ? p.getFirst() : p.size() + " части: " + p)
                + ": первый проход (sha256, справочники, ключи билетов и перелётов)…");
        DumpScan s = DumpScan.pass1(p);
        System.out.printf(Locale.ROOT, "выгрузка: %.1f с, %d МБ, строк по таблицам %s, полей с экранированием %s%n",
                (System.nanoTime() - t0) / 1e9, s.result.bytes() >> 20, s.result.rows(), s.result.escaped());
        paths = List.copyOf(p);
        scan = s;
        return s;
    }

    /** Итог первого прохода, если он был. */
    public synchronized DumpScan scanned() {
        return scan;
    }

    /** Части выгрузки первого прохода (по порядку). */
    public synchronized List<Path> paths() {
        return paths;
    }
}
