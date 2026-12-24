package io.hammerhall.data.net.slice;

import io.hammerhall.data.core.slice.RuleContext;

import java.util.List;
import java.util.function.Consumer;

/**
 * Чтение таблицы {@code full} своего набора в {@code bind} — {@link RuleContext#scan(String, List, Consumer)} ядра
 * (строки — тексты TSV, NULL — {@code null}). Контекст без просмотра ({@link UnsupportedOperationException}) — ничего
 * не читает и возвращает {@code false}: правило работает без якорей посещений.
 */
final class Scan {
    private Scan() {
    }

    static boolean run(RuleContext ctx, String table, List<String> columns, Consumer<String[]> row) {
        try {
            ctx.scan(table, columns, row);
            return true;
        } catch (UnsupportedOperationException e) {
            return false;
        }
    }

    /** Текст поля строки scan: пустое — {@code null}. */
    static String text(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
