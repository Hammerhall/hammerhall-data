package io.hammerhall.data.core.slice;

import java.util.Locale;

/**
 * Роль таблицы в срезе — когда строка {@code full} в срезе «своя» (живёт: её дети-«своё» тоже в срезе). Касание
 * (строка — родитель строки среза) — у всех ролей одинаково и не объявляется.
 */
public enum Role {
    /** Справочник — целиком. */
    REF,
    /** Ряд мира без людей — целиком. */
    WORLD,
    /** Ряд мира окном по моменту или дате (сначала — владелец, если объявлен). */
    WINDOW,
    /** Корень людей: строка — запись зерна в истине {@code sup}; ключ вне истины — по запасному правилу. */
    ROOT,
    /** Своё: владелец (первое непустое звено) — «свой». */
    OWN,
    /** Событие на двоих и больше: хоть одна сторона — «своя»; прочие стороны — касанием. */
    PAIR,
    /** Только касанием: «своей» строка не бывает. */
    TOUCHED,
    /** Набор строит генератор в режиме среза ({@code hld --slice}). */
    HLD,
    /** Решает код набора ({@link SliceRules}). */
    RULE,
    /**
     * Строка — только если её цель ({@code owner_path}, первое непустое звено) уже в срезе своей или касанием; решается
     * после замыкания касаний набора, цель не тянет (родители по прочим ссылкам — как у всех). Своей не бывает.
     */
    IF_KEPT;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Role parse(String s) {
        for (Role r : values()) if (r.code().equals(s)) return r;
        throw new IllegalArgumentException("роль: ref | world | window | root | own | pair | touched | hld | rule | if_kept, а не «" + s + "»");
    }

    /** Строки роли бывают «своими» (на таблицу можно сослаться как на владельца). */
    public boolean canOwn() {
        return this != TOUCHED && this != HLD && this != IF_KEPT;
    }
}
