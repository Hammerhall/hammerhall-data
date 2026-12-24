package io.hammerhall.data.core.slice;

import java.util.List;

/**
 * Ссылка «поля строки → цель»: {@code order_id>orders}, {@code user_id>mov.users.id},
 * {@code (a,b)>t.(x,y)}, {@code number>gam.purchases.number[strip:VG-]}. {@code rule} — разбор значения
 * одного поля ({@link KeyRule}); при правиле поле одно.
 */
public record Ref(List<String> columns, Target target, KeyRule rule) {
    public Ref {
        columns = List.copyOf(columns);
        if (columns.isEmpty()) throw new IllegalArgumentException("ссылка без полей");
        if (!rule.asIs() && columns.size() != 1) throw new IllegalArgumentException("правило разбора — у ссылки из одного поля");
    }

    @Override
    public String toString() {
        String c = columns.size() == 1 ? columns.getFirst() : "(" + String.join(",", columns) + ")";
        return c + ">" + target + (rule.asIs() ? "" : "[" + rule + "]");
    }
}
