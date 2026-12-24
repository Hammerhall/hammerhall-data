package io.hammerhall.data.core.world;

import io.hammerhall.data.core.random.RandomStreams;

/**
 * Правило людей среза мира — общий факт мира (как {@link BankPeople}): кто из истинных людей службы поддержки
 * ({@code sup.persons}) — зерно среза. Срез — вырезка из выпусков {@code full}: зерно и всё «своё» зерна — строками
 * {@code full}, чужие строки, задетые зерном, — касанием.
 *
 * <ul>
 *   <li><b>Жребий</b> человека — ровно отбор профилей {@code sup}: {@code unit(20261207, «sup.profile», наименьший id
 *       записи человека)}, id записи — (источник + 1)·10⁸ + ключ ({@code sup.mdm_records.id}). Наименьший — по
 *       <i>всем</i> записям мира, а клиенты «Кременъ», заведённые не раньше «сейчас» {@code sup}, в выпуск {@code sup}
 *       записями не попадают; но люди пронумерованы по наименьшему id, и клиенты «Кременъ» — самые малые id, поэтому
 *       человек {@code P ≤ N} ({@code N} — клиентов «Кременъ» в {@code full}) — клиент «Кременъ» {@code P}, и его ключ —
 *       {@code 10⁸ + P} ({@link #key}).</li>
 *   <li><b>Вес</b> — {@link #CROSS_WEIGHT} у человека с записями двух брендов и больше (сквозные люди), иначе 1;
 *       бренды — {@code mdm_records.source} без профиля поддержки, у человека {@code P ≤ N} — ещё «Кременъ».</li>
 *   <li><b>Зерно</b> — жребий меньше {@code s · w}; {@code s} — {@link #SMALL} у среза {@code world-small},
 *       {@link #MEDIUM} у {@code world-medium}. Порог монотонен, жребий общий: меньший срез — часть большего.</li>
 *   <li><b>Вне истины</b> (брони без оплаты банка, клиенты иностранных банков, анонимные посетители, фон сети) — тот же
 *       порог {@code s} без веса, жребием по своему ключу ({@link #drawOwn}).</li>
 * </ul>
 * Seed, поток и доли — часть среза мира: их правка меняет срез.
 */
public final class WorldSlice {
    /** Seed выпуска {@code sup-data-v1}: жребий людей — его отбор профилей. */
    public static final long SEED = 20261207L;
    /** Поток жребия людей — тот же, что режет {@code sup} на профили. */
    public static final String STREAM = "sup.profile";
    /** Доля людей среза {@code world-small}. */
    public static final double SMALL = 0.005;
    /** Доля людей среза {@code world-medium}. */
    public static final double MEDIUM = 0.02;
    /** Вес сквозного человека (записи двух брендов и больше). */
    public static final int CROSS_WEIGHT = 4;
    /** Основание id записи: id = (источник + 1) · {@code RECORD_BASE} + ключ. */
    public static final long RECORD_BASE = 100_000_000L;

    private static final RandomStreams.Stream PEOPLE = new RandomStreams(SEED).stream(STREAM);

    private WorldSlice() {
    }

    /** Жребий по ключу человека ({@link #key}). */
    public static double draw(long key) {
        return PEOPLE.unit(key);
    }

    /**
     * Ключ жребия человека {@code personId}: {@code 10⁸ + personId}, если он — клиент «Кременъ» ({@code personId ≤
     * storeCustomers}, строк {@code sto.customers} в {@code full}), иначе — наименьший id его записей в
     * {@code sup.person_records} ({@code minRecordId}; у человека без записей — ошибка).
     */
    public static long key(long personId, long minRecordId, long storeCustomers) {
        if (personId >= 1 && personId <= storeCustomers) return RECORD_BASE + personId;
        if (minRecordId == Long.MAX_VALUE) throw new IllegalArgumentException("человек " + personId + " без записей вне «Кременъ»");
        return minRecordId;
    }

    /** Человек {@code personId} — клиент «Кременъ» с тем же номером. */
    public static boolean storeCustomer(long personId, long storeCustomers) {
        return personId >= 1 && personId <= storeCustomers;
    }

    /** Вес человека с записями {@code brands} брендов (профиль поддержки — не бренд). */
    public static int weight(int brands) {
        return brands >= 2 ? CROSS_WEIGHT : 1;
    }

    /** Порог зерна человека: {@code s · w}. */
    public static double threshold(int brands, double share) {
        return share * weight(brands);
    }

    /** Человек с жребием {@code draw} и {@code brands} брендами — зерно среза доли {@code share}. */
    public static boolean seed(double draw, int brands, double share) {
        return draw < threshold(brands, share);
    }

    /** Жребий строки вне истины по своему ключу: {@code unit(seed, stream, key)}. */
    public static double drawOwn(String stream, long seed, long key) {
        return new RandomStreams(seed).stream(stream).unit(key);
    }

    /** То же для текстового ключа: ключ — {@link RandomStreams#fnv64} текста. */
    public static double drawOwn(String stream, long seed, String key) {
        return drawOwn(stream, seed, RandomStreams.fnv64(key));
    }

    /** Строка вне истины с ключом {@code key} — в срезе доли {@code share}. */
    public static boolean pickOwn(String stream, long seed, long key, double share) {
        return drawOwn(stream, seed, key) < share;
    }

    /** Источник записи по её id (0 — «Кременъ», …, 8 — профиль поддержки; как {@code sup}). */
    public static int recordSource(long recordId) {
        return (int) (recordId / RECORD_BASE) - 1;
    }

    /** Ключ записи у источника по её id (у броней авиа — порядковый номер брони, не {@code book_ref}). */
    public static long recordKey(long recordId) {
        return recordId % RECORD_BASE;
    }
}
