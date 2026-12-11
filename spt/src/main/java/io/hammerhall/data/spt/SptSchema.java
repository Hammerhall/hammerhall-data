package io.hammerhall.data.spt;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.spt.league.LeagueTables;
import io.hammerhall.data.spt.raw.RawTables;
import io.hammerhall.data.spt.stadium.StadiumTables;
import io.hammerhall.data.spt.tv.TvTables;

/** Схема выпуска {@code spt-data-v1}: таблицы модулей в порядке сборки. */
public final class SptSchema {
    public static final String VERSION = "spt-data-v1";

    private SptSchema() {
    }

    public static Schema build() {
        Schema s = new Schema("spt", VERSION);
        LeagueTables.define(s);
        StadiumTables.define(s);
        TvTables.define(s);
        RawTables.define(s);
        return s;
    }
}
