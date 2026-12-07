package io.hammerhall.data.core.world;

import io.hammerhall.data.core.random.RandomStreams;

/**
 * Правило «клиент «Кременъ» — болельщик лиги «Девять миров»» — общий факт мира (как план {@link Productions}): от seed
 * прогона и профиля не зависит, только от номера клиента. Читают два набора:
 * <ul>
 *   <li>спорт ({@code spt}) — заводит такого клиента болельщиком: глава своей компании болельщиков, имя, пол и год
 *       рождения — как в магазине, любимый клуб — клуб его города; швы малой долей — «ё/е» и опечатка в фамилии,
 *       переезд в другой город;</li>
 *   <li>банк ({@code bnk}) — узнаёт среди болельщиков своих клиентов из «Кременъ», чтобы их заказы билетов и абонементов
 *       легли в банк по номеру заказа.</li>
 * </ul>
 * Болельщик — клиент-человек (не юрлицо) из города клуба, чей хеш номера меньше {@link #SHARE}: это ≈ 10 % болельщиков
 * спорта. Поток и доля — часть выпуска {@code spt-data-v1}: их правка меняет болельщиков спорта.
 */
public final class StoreFans {
    /** Доля клиентов-людей «Кременъ» из городов клубов, ставших болельщиками. */
    public static final double SHARE = 0.10;
    private static final RandomStreams.Stream RULE = new RandomStreams(0).stream("spt.fans.store");

    private StoreFans() {
    }

    /** Клиент «Кременъ» {@code customerId} (человек из города клуба) — болельщик лиги. */
    public static boolean isFan(long customerId) {
        return RULE.unit(customerId) < SHARE;
    }

    /**
     * Фамилия болельщика {@code fan} — фамилия клиента {@code store} как есть или со швом спорта: все «ё» — «е»; две
     * соседние буквы поменялись местами; одна буква удвоена.
     */
    public static boolean sameLastName(String store, String fan) {
        if (store.equals(fan)) return true;
        if ((store.indexOf('ё') >= 0 || store.indexOf('Ё') >= 0) && fan.equals(store.replace('ё', 'е').replace('Ё', 'Е'))) {
            return true;
        }
        int n = store.length();
        if (fan.length() == n) {
            int i = 0;
            while (i < n && store.charAt(i) == fan.charAt(i)) i++;
            return i + 1 < n && store.charAt(i) == fan.charAt(i + 1) && store.charAt(i + 1) == fan.charAt(i)
                    && store.regionMatches(i + 2, fan, i + 2, n - i - 2);
        }
        if (fan.length() == n + 1) {
            for (int i = 0; i < n; i++) {
                if (fan.charAt(i) != store.charAt(i)) return false;
                if (fan.charAt(i + 1) == store.charAt(i) && store.regionMatches(i + 1, fan, i + 2, n - i - 1)) return true;
            }
        }
        return false;
    }
}
