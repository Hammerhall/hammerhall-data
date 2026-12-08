package io.hammerhall.data.bnk.life;

import io.hammerhall.data.core.time.Period;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Момент не раньше начала окна: сдвиг на целые часы, местный день — тот же (без сборки набора). */
class ClientLifeTest {
    static final long START = Period.common(Period.MOSCOW).startEpoch();

    static long local(String iso, String zone) {
        return LocalDateTime.parse(iso).atZone(ZoneId.of(zone)).toEpochSecond();
    }

    @Test
    void insideWindowUnchanged() {
        long moscow = local("2025-10-01T10:00:00", "Europe/Moscow");
        assertEquals(moscow, ClientLife.notBefore(moscow, START));
        assertEquals(START, ClientLife.notBefore(START, START));
    }

    @Test
    void farEastMorningMovesByWholeHours() {
        // Камчатка (UTC+12): 11:22 01.10.2025 — 23:22 UTC 30.09, до начала окна → 12:22 местного
        long drawn = local("2025-10-01T11:22:00", "Asia/Kamchatka");
        long at = ClientLife.notBefore(drawn, START);
        assertEquals(local("2025-10-01T12:22:00", "Asia/Kamchatka"), at);
        // Магадан (UTC+11): 10:05 → 11:05; Киритимати (UTC+14): 10:59:59 → 14:59:59 — всё тот же местный день
        assertEquals(local("2025-10-01T11:05:00", "Asia/Magadan"),
                ClientLife.notBefore(local("2025-10-01T10:05:00", "Asia/Magadan"), START));
        long kiritimati = ClientLife.notBefore(local("2025-10-01T10:59:59", "Pacific/Kiritimati"), START);
        assertEquals(local("2025-10-01T14:59:59", "Pacific/Kiritimati"), kiritimati);
        assertEquals(LocalDate.of(2025, 10, 1), Period.localDate(kiritimati, ZoneId.of("Pacific/Kiritimati")));
        // ровно на час до начала — ровно в начало
        assertEquals(START, ClientLife.notBefore(START - 3_600, START));
    }
}
