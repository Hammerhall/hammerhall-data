package io.hammerhall.data.spt;

import io.hammerhall.data.core.random.RandomStreams;

/**
 * Правило «клиент «Кременъ» — болельщик лиги»: факт мира, а не прогона — от seed и профиля не зависит, только от номера
 * клиента (как план своих проектов кинотеатра {@code core.world.Productions}). Болельщик — клиент-человек из города
 * клуба, чей хеш номера меньше {@link #SHARE}; это ≈ 10 % болельщиков набора. Правило — кандидат в {@code core/}: при
 * перевыпуске банка со входом {@code spt} банк узнаёт по нему своих клиентов среди покупателей билетов (спецификация,
 * §1а, шаг 2).
 */
public final class StoreFans {
    /** Доля клиентов-людей из городов клубов, ставших болельщиками. */
    public static final double SHARE = 0.10;
    private static final RandomStreams.Stream RULE = new RandomStreams(0).stream("spt.fans.store");

    private StoreFans() {
    }

    /** Клиент «Кременъ» {@code customerId} (человек из города клуба) — болельщик лиги. */
    public static boolean isFan(long customerId) {
        return RULE.unit(customerId) < SHARE;
    }
}
