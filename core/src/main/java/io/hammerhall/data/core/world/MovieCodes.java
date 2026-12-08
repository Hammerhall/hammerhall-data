package io.hammerhall.data.core.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

/**
 * Правило «код «Кременъ» активирует сам покупатель» — общий факт мира (как {@link StoreFans}): от seed прогона не
 * зависит, только от кода. Читают:
 * <ul>
 *   <li>Movie ({@code mov}) — заводит активатора кода: сам покупатель (его пол, год рождения и город) или получатель
 *       подарка; все решения плана активации — из {@link #rng};</li>
 *   <li>служба поддержки ({@code sup}) — знает по нему истину «зритель — тот же человек, что покупатель».</li>
 * </ul>
 * Активирует сам покупатель, если первый жребий кода меньше {@link #P_BUYER} вида кода и покупатель — человек
 * {@link #BUYER_AGE_MIN}–{@link #BUYER_AGE_MAX} лет на год регистрации зрителя; сам он активирует не больше одного
 * кода — первый по моменту регистрации зрителя (при равном — по коду), следующие дарит. Поток и seed — часть выпуска
 * {@code mov-data-v1}.
 */
public final class MovieCodes {
    /** Seed выпуска {@code mov-data-v1}. */
    public static final long SEED = 20261123L;
    /** Виды кодов — {@code activation_codes.kind} «Кременъ»: приставка, подарочная карта, код акции. */
    public static final int BOX = 0, GIFT_CARD = 1, PROMO_GIFT = 2;
    /** Активирует сам покупатель — по виду кода. */
    public static final double[] P_BUYER = {0.85, 0.25, 0.95};
    /** Возраст покупателя-активатора (лет на год регистрации зрителя). */
    public static final int BUYER_AGE_MIN = 16, BUYER_AGE_MAX = 75;

    private static final RandomStreams.Stream ACTIVATIONS = new RandomStreams(SEED).stream("site.activations");

    private MovieCodes() {
    }

    /** Генератор плана активации кода: первый жребий — «сам покупатель» ({@link #buyerDraw}). */
    public static Rng rng(String code) {
        return ACTIVATIONS.at(RandomStreams.fnv64(code));
    }

    /** Жребий «сам покупатель» по первому числу плана кода ({@code kind} — {@link #BOX}, …). */
    public static boolean buyerDraw(int kind, double first) {
        return first < P_BUYER[kind];
    }

    /** Жребий «сам покупатель» у кода. */
    public static boolean buyerDraw(String code, int kind) {
        return buyerDraw(kind, rng(code).nextDouble());
    }

    /** Покупатель может активировать сам: человек (не организация) нужного возраста. */
    public static boolean buyerMay(boolean b2b, int age) {
        return !b2b && age >= BUYER_AGE_MIN && age <= BUYER_AGE_MAX;
    }
}
