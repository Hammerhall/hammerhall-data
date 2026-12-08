package io.hammerhall.data.core.world;

import io.hammerhall.data.core.random.RandomStreams;

import java.util.Set;

/**
 * Правило «кто из людей соседей — клиент банка» — общий факт мира (как {@link StoreFans}): от seed прогона не зависит,
 * только от ключа человека. Читают:
 * <ul>
 *   <li>банк ({@code bnk}) — берёт этих людей в клиенты: клиентов «Кременъ» и зрителей «Свартальвхейма» — в «Драупнир»,
 *       первых пассажиров броней авиа — в банк страны документа; профиль берёт долю {@code × масштаб} (меньший профиль —
 *       часть большего);</li>
 *   <li>служба поддержки ({@code sup}) — знает по нему истину «кто есть кто» между банком и соседями.</li>
 * </ul>
 * Потоки, доли и seed — часть выпуска {@code bnk-data-v1}: их правка меняет клиентов банка.
 */
public final class BankPeople {
    /** Seed выпуска {@code bnk-data-v1}: потоки правила — от него, а не от seed прогона. */
    public static final long SEED = 20261205L;
    /** Доля клиентов-людей «Кременъ» (не юрлиц) — клиенты «Драупнира» ({@code full}). */
    public static final double STORE_SHARE = 0.065;
    /** Доля зрителей «Свартальвхейма» — клиенты «Драупнира» ({@code full}). */
    public static final double MOVIE_SHARE = 0.08;
    /** Первых пассажиров броней с документом RUS — клиентов «Драупнира» ({@code full}). */
    public static final int AIR_HOME_FULL = 14_000;
    /** Первых пассажиров броней с документом страны банка — клиентов каждого иностранного банка ({@code full}). */
    public static final int AIR_FOREIGN_FULL = 6_000;
    /** Страна «Драупнира» (alpha-3). */
    public static final String HOME_COUNTRY = "RUS";
    /** Страны банков (alpha-3): «Драупнир» и тринадцать иностранных. */
    public static final Set<String> BANK_COUNTRIES = Set.of("RUS", "USA", "GBR", "DEU", "FRA", "ITA", "ESP", "BRA",
            "CHN", "IND", "JPN", "KOR", "TUR", "ARE");

    private static final RandomStreams RULE = new RandomStreams(SEED);
    private static final RandomStreams.Stream STORE = RULE.stream("bnk.people.pick.store");
    private static final RandomStreams.Stream MOVIE = RULE.stream("bnk.people.pick.movie");
    private static final RandomStreams.Stream AIR = RULE.stream("bnk.people.pick.air");

    private BankPeople() {
    }

    /** Жребий клиента «Кременъ» {@code customerId}: клиент банка, если меньше {@link #STORE_SHARE} × масштаб. */
    public static double storeDraw(long customerId) {
        return STORE.unit(customerId);
    }

    /** Клиент-человек «Кременъ» — клиент «Драупнира» в профиле масштаба {@code scale} ({@code full} — 1). */
    public static boolean storeClient(long customerId, double scale) {
        return storeDraw(customerId) < STORE_SHARE * scale;
    }

    /** Жребий зрителя «Свартальвхейма» {@code userId}. */
    public static double movieDraw(long userId) {
        return MOVIE.unit(userId);
    }

    /**
     * Зритель — клиент «Драупнира» в профиле масштаба {@code scale}. Зритель-активатор кода, который сам покупатель
     * ({@link MovieCodes}), — часть клиента «Кременъ»: в банке он, только если выбран покупатель.
     */
    public static boolean movieClient(long userId, double scale) {
        return movieDraw(userId) < MOVIE_SHARE * scale;
    }

    /**
     * Жребий брони {@code bookRef}: в каждой стране банка клиентами становятся первые пассажиры броней окна с
     * наименьшими жребиями — {@link #airPassengers} броней.
     */
    public static double airDraw(String bookRef) {
        return AIR.unit(RandomStreams.fnv64(bookRef));
    }

    /** Сколько первых пассажиров броней с документом страны {@code country} — клиенты её банка в профиле. */
    public static int airPassengers(String country, double scale) {
        return Math.max(1, (int) Math.round((country.equals(HOME_COUNTRY) ? AIR_HOME_FULL : AIR_FOREIGN_FULL) * scale));
    }
}
