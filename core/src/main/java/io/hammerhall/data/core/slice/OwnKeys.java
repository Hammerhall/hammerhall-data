package io.hammerhall.data.core.slice;

/**
 * «Свои» ключи таблицы-владельца в срезе (строки, ставшие своими по роли; касание — не своё). Ключ — по полям цели:
 * одиночное целое — как есть, текст и составной — {@link #containsText} по текстам полей.
 */
public interface OwnKeys {
    boolean contains(long key);

    /** Ключ из текстов полей (как в TSV). */
    boolean containsText(String... fields);
}
