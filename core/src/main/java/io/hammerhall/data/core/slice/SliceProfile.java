package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.world.WorldSlice;

import java.util.List;

/**
 * Размер среза мира: имя (оно же {@code profile} в манифестах среза) и доля людей {@code s}
 * ({@link WorldSlice}). Срез — вырезка из {@code full}, а не профиль-прогон ({@code core.gen.Profile}).
 */
public record SliceProfile(String name, double share) {
    public static final SliceProfile SMALL = new SliceProfile("world-small", WorldSlice.SMALL);
    public static final SliceProfile MEDIUM = new SliceProfile("world-medium", WorldSlice.MEDIUM);
    public static final List<SliceProfile> ALL = List.of(SMALL, MEDIUM);

    public SliceProfile {
        if (!name.matches("[a-z][a-z0-9-]*")) throw new IllegalArgumentException("имя среза: " + name);
        if (!(share > 0 && share <= 1)) throw new IllegalArgumentException("доля среза: " + share);
    }

    /** {@code world-small} | {@code world-medium} (или {@code имя=доля} — для опытов и тестов). */
    public static SliceProfile parse(String s) {
        for (SliceProfile p : ALL) if (p.name.equals(s)) return p;
        int eq = s.indexOf('=');
        if (eq > 0) return new SliceProfile(s.substring(0, eq), Double.parseDouble(s.substring(eq + 1)));
        throw new IllegalArgumentException("срез: world-small | world-medium | имя=доля, а не " + s);
    }
}
