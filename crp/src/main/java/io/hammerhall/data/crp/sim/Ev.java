package io.hammerhall.data.crp.sim;

import java.io.IOException;

/**
 * Событие симуляции. Порядок обработки — {@code (ms, cls, k1, k2)}, и его же восстанавливает самопроверка по данным
 * выпуска:
 * <ul>
 *   <li>{@code cls 0} — служебные (снимок стакана в начале часа, конец суток): до всех событий этой миллисекунды;</li>
 *   <li>{@code cls 1} — движения денег вне торгов, в целых секундах: {@code k1} — вид ({@link Rank}), {@code k2} — id
 *       сущности (у создания — порядок постановки; id выдаётся при обработке, поэтому растёт так же);</li>
 *   <li>{@code cls 2} — события движка: {@code k1} — пара, {@code k2} — порядок постановки (он же — seq пары).</li>
 * </ul>
 */
public abstract class Ev implements Comparable<Ev> {
    public static final int CONTROL = 0, MONEY = 1, MARKET = 2;

    final long ms;
    final int cls;
    final long k1;
    long k2;

    protected Ev(long ms, int cls, long k1) {
        this.ms = ms;
        this.cls = cls;
        this.k1 = k1;
    }

    public long ms() {
        return ms;
    }

    public long sec() {
        return Math.floorDiv(ms, 1000);
    }

    /** k2 задан явно (id сущности) — иначе Sim ставит порядок постановки. */
    boolean keyed;

    public Ev keyed(long id) {
        k2 = id;
        keyed = true;
        return this;
    }

    public abstract void run() throws IOException;

    @Override
    public int compareTo(Ev o) {
        int c = Long.compare(ms, o.ms);
        if (c != 0) return c;
        c = Integer.compare(cls, o.cls);
        if (c != 0) return c;
        c = Long.compare(k1, o.k1);
        if (c != 0) return c;
        return Long.compare(k2, o.k2);
    }

    /** Виды денежных событий в пределах секунды: сначала создания (блокировки), затем итоги. */
    public static final class Rank {
        public static final int P2P_CREATE = 0, WITHDRAW_REQUEST = 1, FIAT_WITHDRAW_REQUEST = 2, DEPOSIT_CREDIT = 3,
                FIAT_DEPOSIT_DONE = 4, P2P_SETTLE = 5, WITHDRAW_FINAL = 6, FIAT_WITHDRAW_FINAL = 7, CORRECTION = 8,
                FIAT_DEPOSIT_CREATE = 9, DEPOSIT_SEEN = 10, OTHER = 11;

        private Rank() {
        }
    }

    /** Событие на лямбде. */
    public interface Body {
        void run() throws IOException;
    }

    public static Ev of(long ms, int cls, long k1, Body body) {
        return new Ev(ms, cls, k1) {
            @Override
            public void run() throws IOException {
                body.run();
            }
        };
    }
}
