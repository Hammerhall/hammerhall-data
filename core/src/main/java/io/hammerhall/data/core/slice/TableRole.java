package io.hammerhall.data.core.slice;

import java.util.ArrayList;
import java.util.List;

/**
 * Роль таблицы из файла ролей набора ({@link RoleFile}).
 *
 * @param table    таблица
 * @param role     роль
 * @param root     ключ корня ({@link Role#ROOT}), иначе {@code null}
 * @param sides    стороны события ({@link Role#PAIR})
 * @param owners   владельцы — альтернативы по порядку ({@link Role#OWN}; у {@link Role#WINDOW} — необязательно)
 * @param window   окно ({@link Role#WINDOW}), иначе {@code null}
 * @param fallback запасное правило
 * @param touchAdd ещё родители касанием (поправка {@code +})
 * @param touchDrop поля, по связям описи из которых не тянуть (поправка {@code -})
 * @param rule     имя правила кода ({@link Role#RULE}), иначе {@code null}
 * @param also     «своя всегда» при условии (любое из списка; {@code поле=значение}) — при любой роли
 * @param ifKept   у {@link Role#RULE}: ссылка для строк, отложенных правилом ({@link SliceRule#deferred}), — берутся,
 *                 если цель уже в срезе; {@code null} — нет
 * @param anyWhen  у {@link Role#PAIR}: одной своей стороны довольно, только если поле строки — из значений
 *                 ({@code поле=v1|v2}); иначе своими должны быть все непустые стороны; {@code null} — одной довольно всегда
 * @param line     номер строки файла (для сообщений)
 */
public record TableRole(String table, Role role, PersonKey root, List<Ref> sides, List<Ref> owners, Window window,
                        Fallback fallback, List<Ref> touchAdd, List<String> touchDrop, String rule, List<Also> also,
                        Also anyWhen, Ref ifKept, int line) {
    /** Условие «своя всегда»: значение поля как в TSV. */
    public record Also(String column, String value) {
        @Override
        public String toString() {
            return column + "=" + value;
        }
    }

    public TableRole {
        sides = List.copyOf(sides);
        owners = List.copyOf(owners);
        touchAdd = List.copyOf(touchAdd);
        touchDrop = List.copyOf(touchDrop);
        also = also == null ? List.of() : List.copyOf(also);
        if (fallback == null) fallback = Fallback.NONE;
    }

    /** Роль без полей (для тестов и правил кода): справочник, ряд мира, только касанием. */
    public static TableRole of(String table, Role role) {
        return new TableRole(table, role, null, List.of(), List.of(), null, Fallback.NONE, List.of(), List.of(), null, List.of(), null, null, 0);
    }

    /** Все ссылки строки на владельцев (стороны события и звенья владения) — их цели должны быть пройдены раньше. */
    public List<Ref> ownerRefs() {
        List<Ref> out = new ArrayList<>(owners);
        out.addAll(sides);
        return out;
    }
}
