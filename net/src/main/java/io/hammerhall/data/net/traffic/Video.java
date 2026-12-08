package io.hammerhall.data.net.traffic;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.net.world.Addresses;

import java.util.List;

/** Сессии видео людей профиля, собранные краем по ходу потоков (их пишет модуль {@code video}). */
public final class Video {
    public static final Key<List<Session>> SESSIONS = Key.of("net.video.sessions");

    private Video() {
    }

    /**
     * Сессия на точке: начало, просмотр Movie (0 — нет), вид, точка, адрес и плеер, качество ({@code -1} — нет), секунд
     * показа, досмотрен ли, вид устройства, номер просмотра во входе ({@code -1} — нет), ошибка старта, ключ.
     */
    public record Session(long started, long viewId, String kind, int site, Addresses.Addr addr, String ua, int quality,
                          int seconds, boolean completed, byte deviceKind, int viewIndex, String error, long key, long city,
                          long title, int episode) {
    }
}
