package io.hammerhall.data.core.slice;

import java.util.Locale;

/**
 * Ключ корня людей: поле строки и что в нём — ключ записи бренда этой таблицы ({@code sup.mdm_records.source_key}
 * при {@code dataset} = версия набора и {@code source_table} = эта таблица), номер человека {@code sup.persons.id},
 * id записи {@code sup.mdm_records.id} или номер профиля поддержки ({@code source = support}).
 * В файле ролей: {@code поле}, {@code поле=person}, {@code поле=record}, {@code поле=support}.
 */
public record PersonKey(String column, Kind kind) {
    public enum Kind {BRAND, PERSON, RECORD, SUPPORT}

    public static PersonKey parse(String s) {
        int eq = s.indexOf('=');
        if (eq < 0) return new PersonKey(s.strip(), Kind.BRAND);
        String k = s.substring(eq + 1).strip();
        Kind kind = switch (k) {
            case "person" -> Kind.PERSON;
            case "record" -> Kind.RECORD;
            case "support" -> Kind.SUPPORT;
            default -> throw new IllegalArgumentException("ключ корня: поле, поле=person, поле=record, поле=support, а не «" + s + "»");
        };
        return new PersonKey(s.substring(0, eq).strip(), kind);
    }

    @Override
    public String toString() {
        return kind == Kind.BRAND ? column : column + "=" + kind.name().toLowerCase(Locale.ROOT);
    }
}
