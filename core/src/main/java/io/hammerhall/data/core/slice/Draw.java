package io.hammerhall.data.core.slice;

/** Жребий по своему ключу с порогом — долей среза ({@link io.hammerhall.data.core.world.WorldSlice#pickOwn}). */
public interface Draw {
    boolean pick(long key);

    /** Текстовый ключ — по {@code fnv64} текста. */
    boolean pick(String key);
}
