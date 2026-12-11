package io.hammerhall.data.hld.model;

/**
 * Источник строки набора — строка соседнего выпуска: выпуск ({@code sto-data-v1}), таблица ({@code orders}) и ключ — id
 * строки текстом ({@code 42}). Одно соглашение во всех таблицах набора — три поля {@code dataset},
 * {@code source_table}, {@code source_key}, как у документов; ключ пуст только там, где строка — итог многих строк
 * источника: сводный документ ({@code documents.summary_count}) и день курьера в табеле (его отправления — в
 * {@code courier_deliveries}).
 */
public record Src(String dataset, String table, String key) {
    public Src {
        if (dataset == null || table == null) throw new IllegalArgumentException("источник без набора или таблицы: " + dataset + " " + table);
        if (!dataset.matches("[a-z]+-data-v\\d+")) throw new IllegalArgumentException("набор источника — выпуск: " + dataset);
    }

    public static Src of(String dataset, String table, long id) {
        return new Src(dataset, table, Long.toString(id));
    }

    /** Источник — таблица без ключа (итог многих строк). */
    public static Src table(String dataset, String table) {
        return new Src(dataset, table, null);
    }

    /** Код набора: {@code sto} у {@code sto-data-v1}. */
    public String code() {
        return code(dataset);
    }

    public static String code(String dataset) {
        return dataset.substring(0, dataset.indexOf('-'));
    }

    /** Имя входа набора ({@code sto_orders}) — см. {@code HldInputs}. */
    public String input() {
        return input(dataset, table);
    }

    public static String input(String dataset, String table) {
        return code(dataset) + "_" + table;
    }
}
