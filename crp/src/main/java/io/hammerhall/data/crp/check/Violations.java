package io.hammerhall.data.crp.check;

import io.hammerhall.data.core.check.CheckReport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Нарушения по видам: число и первые примеры. */
final class Violations {
    private final Map<String, Long> count = new LinkedHashMap<>();
    private final Map<String, List<String>> examples = new LinkedHashMap<>();

    void add(String what, String example) {
        count.merge(what, 1L, Long::sum);
        List<String> l = examples.computeIfAbsent(what, k -> new ArrayList<>());
        if (l.size() < 5) l.add(example);
    }

    boolean any() {
        return !count.isEmpty();
    }

    void report(CheckReport r, String okName) {
        if (count.isEmpty()) {
            r.ok(okName, "нарушений нет");
            return;
        }
        for (Map.Entry<String, Long> e : count.entrySet()) {
            r.expectNone(okName + ": " + e.getKey(), e.getValue(), examples.get(e.getKey()), "");
        }
    }
}
