package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.schema.Table;

import java.time.Instant;
import java.util.Map;

/** Что правилу кода дают при подготовке ({@link SliceRule#bind}). */
public interface RuleContext {
    /** Набор (код). */
    String code();

    /** Таблица правила. */
    Table table();

    /** Номер поля таблицы по имени (нет поля — ошибка). */
    int col(String name);

    /**
     * «Свои» ключи цели — владельца строки: синтаксис цели файла ролей ({@code orders}, {@code mov.views.id},
     * {@code t.(x,y)}); чужой набор — только раньше по графу. Объявление делает цель владельцем таблицы правила.
     */
    OwnKeys own(String target);

    /** Жребий по своему ключу: поток, seed (обычно {@link io.hammerhall.data.core.world.WorldSlice#SEED}). */
    Draw draw(String stream, long seed);

    /** Малый справочник своего набора целиком: ключ → значение (оба — тексты TSV; для ролей ref/world). */
    Map<String, String> lookup(String table, String keyCol, String valueCol);

    /**
     * Просмотр таблицы своего набора из {@code full} целиком: значения полей {@code columns} каждой строки (текстом
     * TSV, NULL — {@code null}), в порядке файла. Для правила, которому при решении о строке нужны её дети (стороны
     * события в дочерних таблицах). Правило готовится ({@link SliceRule#bind}) перед своей таблицей — «свои» ключи
     * владельцев к этому времени собраны; при подготовке плана просмотр ничего не делает.
     */
    default void scan(String table, java.util.List<String> columns, java.util.function.Consumer<String[]> row) {
        throw new UnsupportedOperationException("просмотр таблиц — только в проходе среза");
    }

    /** Доля людей среза {@code s}. */
    double share();

    /** «Сейчас» набора ({@code manifest.json}, {@code period.now}). */
    Instant now();
}
