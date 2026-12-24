package io.hammerhall.data.core.slice;

/** Строка {@code full} для правил: поля по номеру ({@link RuleContext#col}), без разбора всех полей. */
public interface Row {
    /** Пустое поле (NULL). */
    boolean isNull(int col);

    /** Текст поля как в TSV; у NULL — {@code null}. */
    String text(int col);

    /** Целое поле; у NULL — ошибка. */
    long asLong(int col);

    /** Номер строки в файле {@code full} (с 0, без заголовка). */
    long ordinal();
}
