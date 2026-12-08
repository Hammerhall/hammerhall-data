package io.hammerhall.data.sto.ext;

import io.hammerhall.data.core.check.CheckReport;

import java.util.ArrayList;
import java.util.List;

/** Счёт нарушений одной проверки: число и первые примеры. */
public final class Violations {
    private final String name;
    private long count;
    private final List<String> examples = new ArrayList<>();

    public Violations(String name) {
        this.name = name;
    }

    public void add(String example) {
        count++;
        if (examples.size() < 5) examples.add(example);
    }

    public void check(boolean ok, String example) {
        if (!ok) add(example);
    }

    public long count() {
        return count;
    }

    public void report(CheckReport r, String okDetail) {
        r.expectNone(name, count, examples, okDetail);
    }
}
