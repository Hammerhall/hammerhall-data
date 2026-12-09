package io.hammerhall.data.sup.world;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Записи брендов — столбцами (≈ 7 млн в {@code full}): источник, ключ у соседа, имя как в источнике, пол, рождение,
 * город, страна, заведена. Индекс записи — «глобальный» номер в порядке добавления (источник за источником, внутри — по
 * ключу); источники разбираются не в порядке номеров, поэтому записи источника — {@code [start[s], end[s])}.
 * {@code id} в выпуске — {@link #id}: (источник + 1) · 10⁸ + ключ (у броней — порядковый номер брони).
 */
public final class Recs {
    public static final int STO = 0, BNK = 1, CRP = 2, GAM = 3, AUC = 4, SPT = 5, MOV = 6, AIR = 7, SUP = 8;
    /** Источник записи в выпуске (mdm_records.source) по номеру источника. */
    public static final String[] SOURCE = {"kremen", "draupnir", "grotti", "vigrid", "odin", "nine", "svartalfheim",
            "draupnir", "support"};
    public static final String[] DATASET = {"sto-data-v1", "bnk-data-v1", "crp-data-v1", "gam-data-v1", "auc-data-v1",
            "spt-data-v1", "mov-data-v1", "air-data-v1", null};
    public static final String[] TABLE = {"customers", "clients", "users", "players", "clients", "fans", "users",
            "bookings", null};
    /** Бренд записи (номер в каталоге брендов). */
    public static final int[] BRAND = {0, 1, 2, 3, 4, 5, 6, 1, -1};
    public static final long ID_BASE = 100_000_000L;

    /** Словарь строк (имена повторяются). */
    public static final class Dict {
        private final Map<String, Integer> idx = new HashMap<>();
        private String[] all = new String[1024];
        private int n;

        public int id(String s) {
            if (s == null || s.isEmpty()) return -1;
            Integer i = idx.get(s);
            if (i != null) return i;
            if (n == all.length) all = Arrays.copyOf(all, n * 2);
            all[n] = s;
            idx.put(s, n);
            return n++;
        }

        public String get(int i) {
            return i < 0 ? null : all[i];
        }

        public int size() {
            return n;
        }
    }

    public final Dict names = new Dict();
    public int n;
    public byte[] src = new byte[0];
    public long[] key = new long[0];
    public int[] first = new int[0], last = new int[0], middle = new int[0];
    /** Как подписан: «Имя Ф.» Movie, ник игры, имя пассажира латиницей. */
    public String[] display = new String[0];
    /** Логин Movie, e-mail аукциона. */
    public String[] handle = new String[0];
    /** 0 — неизвестно, 1 — m, 2 — f. */
    public byte[] sex = new byte[0];
    public short[] year = new short[0];
    /** День рождения (epoch day) или {@link Integer#MIN_VALUE}. */
    public int[] bday = new int[0];
    public int[] city = new int[0];
    /** Страна alpha-3 (словарь {@link #names}) или −1. */
    public int[] country = new int[0];
    public long[] created = new long[0];
    /** Язык игрока: 1 — английский (прочие — русский). */
    public byte[] en = new byte[0];
    /** Вес активности у соседа (заказы, платежи, сделки…) — для фоновых обращений. */
    public int[] activity = new int[0];
    /** Вспомогательное поле источника: любимый клуб болельщика. */
    public int[] aux = new int[0];
    /** Записи источника — индексы [start, end) (источники добавляются не по номеру). */
    public final int[] start = new int[SUP + 2], end = new int[SUP + 2];

    private void grow() {
        int c = Math.max(1024, src.length * 3 / 2);
        src = Arrays.copyOf(src, c);
        key = Arrays.copyOf(key, c);
        first = Arrays.copyOf(first, c);
        last = Arrays.copyOf(last, c);
        middle = Arrays.copyOf(middle, c);
        display = Arrays.copyOf(display, c);
        handle = Arrays.copyOf(handle, c);
        sex = Arrays.copyOf(sex, c);
        year = Arrays.copyOf(year, c);
        bday = Arrays.copyOf(bday, c);
        city = Arrays.copyOf(city, c);
        country = Arrays.copyOf(country, c);
        created = Arrays.copyOf(created, c);
        en = Arrays.copyOf(en, c);
        activity = Arrays.copyOf(activity, c);
        aux = Arrays.copyOf(aux, c);
    }

    /** Обрезать столбцы по числу записей (после разбора: запас роста больше не нужен). */
    public void trim() {
        if (src.length == n) return;
        int c = n;
        src = Arrays.copyOf(src, c);
        key = Arrays.copyOf(key, c);
        first = Arrays.copyOf(first, c);
        last = Arrays.copyOf(last, c);
        middle = Arrays.copyOf(middle, c);
        display = Arrays.copyOf(display, c);
        handle = Arrays.copyOf(handle, c);
        sex = Arrays.copyOf(sex, c);
        year = Arrays.copyOf(year, c);
        bday = Arrays.copyOf(bday, c);
        city = Arrays.copyOf(city, c);
        country = Arrays.copyOf(country, c);
        created = Arrays.copyOf(created, c);
        en = Arrays.copyOf(en, c);
        activity = Arrays.copyOf(activity, c);
        aux = Arrays.copyOf(aux, c);
    }

    /** Подготовить место под {@code more} записей. */
    public void reserve(int more) {
        if (n + more <= src.length) return;
        int c = n + more;
        src = Arrays.copyOf(src, c);
        key = Arrays.copyOf(key, c);
        first = Arrays.copyOf(first, c);
        last = Arrays.copyOf(last, c);
        middle = Arrays.copyOf(middle, c);
        display = Arrays.copyOf(display, c);
        handle = Arrays.copyOf(handle, c);
        sex = Arrays.copyOf(sex, c);
        year = Arrays.copyOf(year, c);
        bday = Arrays.copyOf(bday, c);
        city = Arrays.copyOf(city, c);
        country = Arrays.copyOf(country, c);
        created = Arrays.copyOf(created, c);
        en = Arrays.copyOf(en, c);
        activity = Arrays.copyOf(activity, c);
        aux = Arrays.copyOf(aux, c);
    }

    /** Новая запись источника {@code s} с ключом {@code k}; поля — по умолчанию пустые. */
    public int add(int s, long k) {
        if (n == src.length) grow();
        int i = n++;
        src[i] = (byte) s;
        key[i] = k;
        first[i] = last[i] = middle[i] = -1;
        bday[i] = Integer.MIN_VALUE;
        country[i] = -1;
        return i;
    }

    public long id(int i) {
        return (src[i] + 1L) * ID_BASE + key[i];
    }

    public void key2(int i, int v) {
        aux[i] = v;
    }

    public static byte sexOf(String s) {
        if (s == null || s.isEmpty()) return 0;
        char c = Character.toLowerCase(s.charAt(0));
        return c == 'm' ? (byte) 1 : c == 'f' ? (byte) 2 : 0;
    }

    public String first(int i) {
        return names.get(first[i]);
    }

    public String last(int i) {
        return names.get(last[i]);
    }

    public String middle(int i) {
        return names.get(middle[i]);
    }

    public String country(int i) {
        return names.get(country[i]);
    }

    /** Отметить конец источника (после добавления всех его записей). */
    public void endSource(int s) {
        end[s] = n;
    }

    public void beginSource(int s) {
        start[s] = n;
    }
}
