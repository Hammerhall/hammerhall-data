package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.changes.ChangesTables;
import io.hammerhall.data.bnk.life.LifeTables;
import io.hammerhall.data.bnk.people.PeopleTables;
import io.hammerhall.data.bnk.product.ProductTables;
import io.hammerhall.data.bnk.world.WorldTables;
import io.hammerhall.data.core.schema.Schema;

/** Схема выпуска {@code bnk-data-v1}: таблицы модулей в порядке сборки. */
public final class BankSchema {
    public static final String VERSION = "bnk-data-v1";

    private BankSchema() {
    }

    public static Schema build() {
        Schema s = new Schema("bnk", VERSION);
        WorldTables.define(s);
        PeopleTables.define(s);
        LifeTables.define(s);
        ProductTables.define(s);
        ChangesTables.define(s);
        return s;
    }
}
