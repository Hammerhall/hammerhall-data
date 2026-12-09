package io.hammerhall.data.sup.causes;

/**
 * Событие соседа, после которого человек обратится (решение «обратится» уже принято по доле вида и ключу): вид, запись
 * человека у соседа, момент события, ключ строки соседа, бренд и тема (по умолчанию — вида), сумма, момент развязки у
 * соседа (решение антифрода, итог спора, снятие санкции; 0 — нет), признак.
 */
public final class Ev {
    public final int kind;
    public final int rec;
    public final long at;
    public final String key;
    public int brand = -1;
    public String category;
    public String table;
    public String dataset;
    public long amount;
    public long until;
    /** Вид-зависимый признак: тяжесть инцидента, итог, «ложная претензия»… */
    public int flag;

    public Ev(int kind, int rec, long at, String key) {
        this.kind = kind;
        this.rec = rec;
        this.at = at;
        this.key = key;
    }

    public Kinds.Kind k() {
        return Kinds.get(kind);
    }

    public String category() {
        return category != null ? category : k().category();
    }

    public String table() {
        return table != null ? table : k().table();
    }

    public String dataset() {
        return dataset != null ? dataset : k().dataset();
    }
}
