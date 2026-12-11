package io.hammerhall.data.hld;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Src;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Режим «срез» — книга для среза связанного мира (общая база наборов): входы — те же полные выпуски соседей, книга
 * (оборотка «юрлицо × счёт × месяц») — та же, что у профилей, кадры, закупки, ВГО, бюджеты — целиком; меняется только
 * детальность массовых потоков: документ источника — «по одному», если его строка есть в срезе, иначе он входит в
 * сводный документ дня; доставки курьеров — только у отправлений среза. Без среза профили не меняются.
 *
 * <p><b>Срез</b> — папка с таблицами среза соседей в раскладке выпуска: {@code <папка>/<код>/<таблица>.tsv.gz}
 * (распакованные архивы среза по наборам), из них читается только столбец {@code id} десяти таблиц ({@link #TABLES}).
 * Включается {@code generate … --slice ПАПКА} (или {@code -Dhld.slice=ПАПКА}, {@code HLD_SLICE}); в манифесте — поле
 * {@code slice}: таблицы среза, их строки и {@code sha256_tsv}.
 *
 * <p>Срез замкнут по владению (платёж, возврат, отгрузка — заказа среза; оплата аукциона — счёта или расчёта своего
 * клиента) и содержит целиком покупателя — юрлицо группы «Свартальвхейм Продакшн»: внутригрупповые документы обеих сторон
 * — по одному всегда; покупатели B2B вне группы — по строке среза. Самопроверка: каждый ключ набора на таблицу среза —
 * строка среза.
 */
public final class HldSlice {
    public static final Key<HldSlice> KEY = Key.of("hld.slice");
    public static final String PROPERTY = "hld.slice", ENV = "HLD_SLICE";

    /** Таблицы источников массовых потоков (документ «по одному» или сводный) и отправления курьеров. */
    public static final List<Src> TABLES = List.of(
            Src.table("sto-data-v1", "orders"), Src.table("sto-data-v1", "payments"), Src.table("sto-data-v1", "returns"),
            Src.table("sto-data-v1", "shipments"), Src.table("auc-data-v1", "invoices"), Src.table("auc-data-v1", "payments"),
            Src.table("auc-data-v1", "settlements"), Src.table("mov-data-v1", "payments"), Src.table("gam-data-v1", "purchases"),
            Src.table("spt-data-v1", "ticket_orders"));

    private final Map<String, BitSet> ids = new LinkedHashMap<>();
    private final List<Map<String, Object>> files = new ArrayList<>();

    private HldSlice() {
    }

    /** Папка среза из {@code -Dhld.slice} или {@code HLD_SLICE}; {@code null} — режима нет. */
    public static Path dir() {
        String v = System.getProperty(PROPERTY);
        if (v == null || v.isBlank()) v = System.getenv(ENV);
        return v == null || v.isBlank() ? null : Path.of(v);
    }

    /** Срез из {@link #dir()}; {@code null} — режима нет. */
    public static HldSlice current() throws IOException {
        Path d = dir();
        return d == null ? null : load(d);
    }

    /** Файл таблицы среза: {@code <папка>/<код>/<таблица>.tsv.gz}. */
    public static Path file(Path dir, Src table) {
        return dir.resolve(table.code()).resolve(table.table() + ".tsv.gz");
    }

    /** Прочитать срез: все десять таблиц обязательны (пустая таблица — файл с одним заголовком). */
    public static HldSlice load(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) throw new IOException("срез: нет папки " + dir);
        HldSlice s = new HldSlice();
        for (Src t : TABLES) {
            Path f = file(dir, t);
            if (!Files.isRegularFile(f)) throw new IOException("срез: нет таблицы " + t.dataset() + " " + t.table() + " (" + f + ")");
            Tsv.Reader r = Tsv.open(f, "id");
            BitSet b = new BitSet();
            long rows = r.eachLong(r.col("id"), v -> {
                if (v < 0 || v > Integer.MAX_VALUE) throw new IllegalArgumentException("срез: id вне int в " + f + ": " + v);
                b.set((int) v);
            });
            if (b.cardinality() != rows) throw new IOException("срез: в " + f + " строк " + rows + ", разных id " + b.cardinality());
            s.ids.put(key(t.dataset(), t.table()), b);
            Tsv.Digest d = Tsv.digest(f);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("dataset", t.dataset());
            m.put("table", t.table());
            m.put("rows", d.rows());
            m.put("sha256_tsv", d.sha256Tsv());
            s.files.add(m);
        }
        return s;
    }

    private static String key(String dataset, String table) {
        return dataset + "|" + table;
    }

    /** Есть ли строка источника в срезе; таблица не из {@link #TABLES} — ошибка (поток без среза). */
    public boolean contains(String dataset, String table, long id) {
        BitSet b = ids.get(key(dataset, table));
        if (b == null) throw new IllegalStateException("срез: таблицы " + dataset + " " + table + " нет среди таблиц среза " + TABLES);
        return id >= 0 && id <= Integer.MAX_VALUE && b.get((int) id);
    }

    /** Ключи среза таблицы (копия). */
    public BitSet ids(String dataset, String table) {
        BitSet b = ids.get(key(dataset, table));
        if (b == null) throw new IllegalStateException("срез: таблицы " + dataset + " " + table + " нет");
        return (BitSet) b.clone();
    }

    /** Для манифеста: таблицы среза — набор, таблица, строк, {@code sha256_tsv}. */
    public List<Map<String, Object>> manifest() {
        return List.copyOf(files);
    }

    /**
     * Аргументы командной строки без {@code --slice ПАПКА}: значение — в {@code -Dhld.slice} (ядро о срезе не знает).
     * Повтор {@code --slice} — ошибка.
     */
    public static String[] takeArg(String[] args) {
        List<String> out = new ArrayList<>(args.length);
        String dir = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--slice")) {
                if (i + 1 >= args.length) throw new IllegalArgumentException("нет значения у --slice");
                if (dir != null) throw new IllegalArgumentException("--slice — один раз");
                dir = args[++i];
            } else {
                out.add(args[i]);
            }
        }
        if (dir != null) System.setProperty(PROPERTY, dir);
        return out.toArray(new String[0]);
    }
}
