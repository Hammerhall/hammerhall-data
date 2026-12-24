package io.hammerhall.data.core.slice;

import java.util.List;

/**
 * Цель ссылки: таблица своего ({@code dataset} = {@code null}) или чужого набора (код) и её поля; пусто — первичный
 * ключ цели. В файле ролей: {@code таблица}, {@code таблица.поле}, {@code код.таблица}, {@code код.таблица.поле},
 * составное — {@code таблица.(x,y)}.
 */
public record Target(String dataset, String table, List<String> columns) {
    public Target {
        columns = List.copyOf(columns);
    }

    /** Код набора цели при своём наборе {@code self}. */
    public String datasetOr(String self) {
        return dataset == null ? self : dataset;
    }

    @Override
    public String toString() {
        String c = columns.isEmpty() ? "" : columns.size() == 1 ? "." + columns.getFirst() : ".(" + String.join(",", columns) + ")";
        return (dataset == null ? "" : dataset + ".") + table + c;
    }
}
