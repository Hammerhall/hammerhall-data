package io.hammerhall.data.mov.cdc;

import io.hammerhall.data.core.cdc.Cdc;
import io.hammerhall.data.core.schema.Schema;

import java.util.List;

/**
 * Журнал изменений (модуль {@code cdc}, {@code mov-gen 0.3.0}): одна таблица ядра {@code cdc_events} в своей группе
 * схемы — дописывается в конец, после плеера: прежние таблицы и их порядок не меняются.
 */
public final class CdcSchema {
    public static final List<String> TABLES = CdcModule.TABLES;

    private CdcSchema() {
    }

    public static void addTo(Schema s) {
        s.group("changes", "Журнал изменений: подписки, оценки и фильмы подборок в конверте Debezium");
        s.add(Cdc.table("changes", "Журнал изменений (CDC) подписок, оценок и фильмов подборок за всё окно в конверте "
                        + "Debezium: снимок шедших на 01.10.2025 подписок, поток, инкрементальный снимок после потери слота, "
                        + "удаления с надгробиями")
                .rows("≈ 2 млн"));
    }
}
