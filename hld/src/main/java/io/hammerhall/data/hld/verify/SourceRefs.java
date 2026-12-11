package io.hammerhall.data.hld.verify;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Src;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Источники строк набора — тройки (набор, таблица, ключ) во всех таблицах ({@code documents}, {@code gl_lines},
 * {@code counterparties}, {@code employees}, {@code org_units}, {@code fixed_assets}, {@code timesheets}): модули
 * сообщают каждую записанную тройку, проверка в конце сборки — форма (набор и таблица вместе, набор — выпуск, ключ — id
 * строки; пустой ключ — только где строка — итог многих строк источника) и что каждый ключ находит строку во входе:
 * вход читается заново, потоком, только столбец {@code id}. В памяти — битовая карта ключей на таблицу источника.
 */
public final class SourceRefs {
    public static final Key<SourceRefs> KEY = Key.of("hld.sources");

    /** Ключи одной таблицы источника и откуда на неё ссылаются. */
    private static final class Target {
        final String dataset, table;
        final BitSet ids = new BitSet();
        final Map<String, long[]> from = new TreeMap<>(); // таблица набора → ссылок

        Target(String dataset, String table) {
            this.dataset = dataset;
            this.table = table;
        }
    }

    private final Map<String, Target> targets = new TreeMap<>();
    private final Map<String, long[]> rows = new LinkedHashMap<>(); // таблица набора → строк с источником, без ключа
    private long bad;
    private final List<String> badExamples = new ArrayList<>();

    public static SourceRefs of(GenContext ctx) {
        if (!ctx.has(KEY)) ctx.put(KEY, new SourceRefs());
        return ctx.get(KEY);
    }

    private void bad(String table, String what) {
        bad++;
        if (badExamples.size() < 10) badExamples.add(table + ": " + what);
    }

    /** Источник строки таблицы {@code table}; ключ без источника и источник без ключа (кроме {@code keyless}) — нарушение. */
    public void add(String table, Src s, boolean keyless) {
        if (s == null) return;
        add(table, s.dataset(), s.table(), s.key(), keyless);
    }

    /** То же по полям; все три пусты — строка без источника. */
    public void add(String table, String dataset, String srcTable, String key, boolean keyless) {
        if (dataset == null && srcTable == null && key == null) return;
        String where = dataset + " " + srcTable + " " + key;
        if (dataset == null || srcTable == null) {
            bad(table, "набор и таблица — только вместе: " + where);
            return;
        }
        if (!dataset.matches("[a-z]+-data-v\\d+")) {
            bad(table, "набор — не выпуск: " + where);
            return;
        }
        long[] n = rows.computeIfAbsent(table, k -> new long[2]);
        if (key == null) {
            if (!keyless) bad(table, "источник без ключа: " + where);
            n[1]++;
            return;
        }
        n[0]++;
        int id = parseId(key);
        if (id < 0) {
            bad(table, "ключ — не id строки: " + where);
            return;
        }
        Target t = targets.computeIfAbsent(dataset + "|" + srcTable, k -> new Target(dataset, srcTable));
        t.ids.set(id);
        t.from.computeIfAbsent(table, k -> new long[1])[0]++;
    }

    /** Ключи таблицы источника, на которые сослались строки набора (копия; нет ссылок — пусто), и откуда. */
    public BitSet ids(String dataset, String srcTable) {
        Target t = targets.get(dataset + "|" + srcTable);
        return t == null ? new BitSet() : (BitSet) t.ids.clone();
    }

    public Set<String> from(String dataset, String srcTable) {
        Target t = targets.get(dataset + "|" + srcTable);
        return t == null ? Set.of() : Set.copyOf(t.from.keySet());
    }

    /** Ключи пачкой (ключи среза): каждый должен найти строку во входе. */
    public void addIds(String from, String dataset, String srcTable, BitSet ids) {
        Target t = targets.computeIfAbsent(dataset + "|" + srcTable, k -> new Target(dataset, srcTable));
        t.ids.or(ids);
        t.from.computeIfAbsent(from, k -> new long[1])[0] += ids.cardinality();
    }

    /**
     * Источник документа: у документа «по одному» — ключ, у сводного — таблица без ключа и {@code summary_count};
     * без источника сводного нет.
     */
    public void addDocument(String dataset, String srcTable, String key, Integer summary) {
        if (summary != null && key != null) bad("documents", "сводный документ с ключом: " + dataset + " " + srcTable + " " + key);
        if (summary != null && dataset == null) bad("documents", "сводный документ без источника");
        add("documents", dataset, srcTable, key, summary != null);
    }

    /** Целое неотрицательное id в пределах int без знаков и нулей впереди; иначе −1. */
    static int parseId(String s) {
        int n = s.length();
        if (n == 0 || n > 10 || (n > 1 && s.charAt(0) == '0')) return -1;
        long v = 0;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return -1;
            v = v * 10 + (c - '0');
        }
        return v > Integer.MAX_VALUE ? -1 : (int) v;
    }

    /** Самопроверки: форма троек и разрешимость каждого ключа во входе. */
    public void check(Config cfg, CheckReport r) throws IOException {
        long with = 0, keyless = 0;
        StringBuilder per = new StringBuilder();
        for (Map.Entry<String, long[]> e : rows.entrySet()) {
            with += e.getValue()[0] + e.getValue()[1];
            keyless += e.getValue()[1];
            if (!per.isEmpty()) per.append(", ");
            per.append(e.getKey()).append(' ').append(e.getValue()[0] + e.getValue()[1]);
        }
        r.expectNone("источник строки — три поля (набор-выпуск, таблица, id строки); ключ пуст только у сводного документа и дня "
                + "курьера в табеле", bad, badExamples, "строк с источником " + with + " (без ключа — " + keyless + "): " + per);
        Set<String> inputs = new HashSet<>();
        for (HldInputs.In in : HldInputs.INPUTS) inputs.add(in.name());
        long missing = 0, refs = 0;
        List<String> examples = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        StringBuilder done = new StringBuilder();
        for (Target t : targets.values()) {
            String name = Src.input(t.dataset, t.table);
            long n = 0;
            for (long[] v : t.from.values()) n += v[0];
            refs += n;
            if (!inputs.contains(name)) {
                missing += n;
                if (examples.size() < 10) examples.add(t.dataset + " " + t.table + ": такой таблицы нет среди входов набора");
                continue;
            }
            Path p = cfg.input(name);
            if (!Files.isRegularFile(p)) {
                if (HldInputs.devWithoutSup()) {
                    skipped.add(name);
                    continue;
                }
                throw new IOException("нет входа " + name + ": " + p);
            }
            String keyCol = name.equals("air_flights") ? "flight_id" : "id";
            Tsv.Reader in = Tsv.open(p, keyCol);
            BitSet have = new BitSet(t.ids.length());
            in.eachLong(in.col(keyCol), v -> {
                if (v >= 0 && v <= Integer.MAX_VALUE) have.set((int) v);
            });
            BitSet lost = (BitSet) t.ids.clone();
            lost.andNot(have);
            if (!lost.isEmpty()) {
                missing += lost.cardinality();
                for (int i = lost.nextSetBit(0); i >= 0 && examples.size() < 10; i = lost.nextSetBit(i + 1)) {
                    examples.add(t.from.keySet() + " → " + t.dataset + " " + t.table + " " + i);
                }
            }
            if (!done.isEmpty()) done.append("; ");
            done.append(t.from.keySet().size() == 1 ? t.from.keySet().iterator().next() : t.from.keySet().toString())
                    .append(" → ").append(name).append(' ').append(t.ids.cardinality());
        }
        String ok = "ссылок " + refs + ", разных ключей по таблицам источника: " + done
                + (skipped.isEmpty() ? "" : "; не проверено (режим разработки, входа нет): " + skipped);
        r.expectNone("каждый источник (набор, таблица, ключ) находит строку во входе", missing, examples, ok);
    }
}
