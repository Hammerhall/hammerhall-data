package io.hammerhall.data.gam.people;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.world.World;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;

/**
 * Активность игрока по дням — от {@code seed} и ключа игрока и дня, не от порядка прогона. Учётная запись создаётся
 * первым входом (день 0 — активен всегда); дальше игрок жив {@code life} дней (разовые — 0) и в каждый живой день
 * играет с вероятностью {@code p(n) × множитель дня}. Три типа (своё, под удержание D1 35 %, D7 15 %, D30 6 % и
 * ≈ 36 тыс. играющих в день в {@code full}):
 * <ul>
 *   <li>разовые (36 %) — только день создания;</li>
 *   <li>обычные — жизнь по Парето: P(жив на день n) = (1 + n / 5,8)^−1,263, p = 0,66 в первые два дня, затем 0,55;</li>
 *   <li>ядро (6 % неразовых) — живут 150–1 500 дней, p = 0,64.</li>
 * </ul>
 * Множитель дня (по местной дате игрока): выходные, первая неделя сезона ({@link #WEEKEND}, {@link #SEASON_START}), середина
 * сезона ×0,92, «Йоль» ×1,1, лето ×1,05.
 */
public final class Activity {
    public static final io.hammerhall.data.core.gen.Key<Activity> KEY = io.hammerhall.data.core.gen.Key.of("gam.activity");
    public static final double ONE_SHOT = 0.36, CORE = 0.06, TAU = 5.8, ALPHA = 1.263;
    /** Общий множитель вероятности дня (калибровка играющих в день). */
    public static final double GLOBAL = 0.87;

    /**
     * Множители вероятности дня: выходные и первая неделя сезона. Больше целевых (+30 % и +35 % играющих): вероятность
     * дня ограничена 0,95, а день создания — всегда активен, поэтому в играющих в день прирост меньше множителя.
     */
    static final double WEEKEND = 1.42, SEASON_START = 1.6;
    private final RandomStreams.Stream days;
    private final World world;
    private final double[] mult;
    private final long dayFrom;

    public Activity(RandomStreams rs, World world) {
        this.days = rs.stream("people.activity.day");
        this.world = world;
        this.dayFrom = LocalDate.of(2024, 11, 1).toEpochDay();
        LocalDate to = LocalDate.of(2027, 11, 30);
        mult = new double[(int) (to.toEpochDay() - dayFrom) + 1];
        for (int i = 0; i < mult.length; i++) mult[i] = computeMult(LocalDate.ofEpochDay(dayFrom + i));
    }

    /** Жизнь игрока в днях от дня создания: 0 — разовый; дробная часть — доля последнего дня. */
    public static float life(Rng r) {
        double u = r.nextDouble();
        if (u < ONE_SHOT) return 0f;
        if (r.chance(CORE)) return (float) r.uniform(150, 1500);
        double v = r.nextDouble();
        double t = TAU * (Math.pow(1 - v, -1 / ALPHA) - 1);
        return (float) Math.min(5000, Math.max(0.0001, t));
    }

    /** Ядро — жизнь не меньше 150 дней. */
    public static boolean core(float life) {
        return life >= 150f;
    }

    /** Личный множитель активности, 0,75–1,25. */
    public static float base(Rng r) {
        return (float) r.uniform(0.75, 1.25);
    }

    private double computeMult(LocalDate d) {
        double m = d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY ? WEEKEND : 1.0;
        long t = World.epoch(d) + 12 * 3600;
        int s = world.seasonAt(t);
        long start = world.seasonStart[s - 1], end = world.seasonEnd[s - 1];
        double since = (t - start) / 86400.0, before = (end - t) / 86400.0;
        if (since < 7) m *= SEASON_START;
        else if (since >= 30 && before > 14) m *= 0.92;
        if ((d.getMonth() == Month.DECEMBER && d.getDayOfMonth() >= 20) || (d.getMonth() == Month.JANUARY && d.getDayOfMonth() <= 10)) {
            m *= 1.1;
        }
        if ((d.getMonth() == Month.JUNE && d.getDayOfMonth() >= 15) || d.getMonth() == Month.JULY || d.getMonth() == Month.AUGUST) {
            m *= 1.05;
        }
        return m;
    }

    /** Множитель дня по местной дате. */
    public double dayMult(long epochDay) {
        int i = (int) (epochDay - dayFrom);
        return i < 0 || i >= mult.length ? 1.0 : mult[i];
    }

    /** Вероятность игры в день {@code n} жизни (n ≥ 1). */
    public double p(float life, float base, int n, long epochDay) {
        double q = n <= 2 ? 0.66 : core(life) ? 0.64 : 0.55;
        return Math.min(0.95, q * base * dayMult(epochDay) * GLOBAL);
    }

    /** Играет ли игрок в местный день {@code epochDay}; {@code day0} — местный день создания. */
    public boolean active(int player, long day0, float life, float base, long epochDay) {
        long n = epochDay - day0;
        if (n < 0) return false;
        if (n == 0) return true;
        if (n >= life) return false;
        return days.unit(Rng.mix64(player * 0x9e3779b97f4a7c15L) ^ epochDay) < p(life, base, (int) n, epochDay);
    }

    /** Следующий активный местный день после {@code afterDay} (не позже {@code maxDay}); −1 — нет. */
    public long nextActive(int player, long day0, float life, float base, long afterDay, long maxDay) {
        long last = Math.min(maxDay, day0 + (long) Math.ceil(life));
        for (long d = Math.max(afterDay + 1, day0); d <= last; d++) {
            if (active(player, day0, life, base, d)) return d;
        }
        return -1;
    }
}
