package io.hammerhall.data.wld;

import io.hammerhall.data.wld.source.Gettext;
import io.hammerhall.data.wld.source.Tzif;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.wld.TinyNsi.T;
import static io.hammerhall.data.wld.TinyNsi.tzif;
import static io.hammerhall.data.wld.TinyNsi.utc;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Форматы снимка справочника: TZif (таблица переходов и правило POSIX TZ в конце файла) и каталог gettext. */
class SourceFormatsTest {
    static Tzif parse(byte[] b) throws IOException {
        return Tzif.parse(b, "test");
    }

    static List<String> moments(Tzif z, String from, String to) {
        return z.transitions(utc(from), utc(to)).stream()
                .map(t -> java.time.Instant.ofEpochSecond(t.at()) + " " + t.before().offset() / 60 + "→" + t.after().offset() / 60
                        + (t.after().dst() ? " dst " : " ") + t.after().abbreviation())
                .toList();
    }

    @Test
    @DisplayName("TZif: правило Mm.w.d — последнее воскресенье марта и октября, время перехода — местное")
    void northern() throws IOException {
        Tzif z = parse(tzif("CET-1CEST,M3.5.0,M10.5.0/3", new T(3600, false, "CET")));
        assertEquals(List.of("2026-03-29T01:00:00Z 60→120 dst CEST", "2026-10-25T01:00:00Z 120→60 CET"),
                moments(z, "2026-01-01T00:00:00", "2027-01-01T00:00:00"));
        assertEquals(3600, z.at(utc("2026-01-01T12:00:00")).offset());
        assertEquals(7200, z.at(utc("2026-07-01T12:00:00")).offset());
        assertTrue(z.at(utc("2026-07-01T12:00:00")).dst());
        assertEquals(3600, z.at(utc("2026-03-29T00:59:59")).offset(), "секунда до перехода");
        assertEquals(7200, z.at(utc("2026-03-29T01:00:00")).offset());
    }

    @Test
    @DisplayName("TZif: южное полушарие (лето — на стыке лет), M…5 — последняя неделя, правило J и n")
    void southernAndJulian() throws IOException {
        Tzif nz = parse(tzif("NZST-12NZDT,M9.5.0,M4.1.0/3", new T(43200, false, "NZST")));
        assertEquals(List.of("2026-04-04T14:00:00Z 780→720 NZST", "2026-09-26T14:00:00Z 720→780 dst NZDT"),
                moments(nz, "2026-01-01T00:00:00", "2027-01-01T00:00:00"));
        assertTrue(nz.at(utc("2026-01-15T00:00:00")).dst());
        Tzif j = parse(tzif("XST-1XDT,J60/0,J300/0", new T(3600, false, "XST")));
        // J60 — 1 марта и в високосный год (29 февраля не считается); n — с нуля и 29 февраля считается
        assertEquals("2028-02-29T23:00:00Z", java.time.Instant.ofEpochSecond(j.transitions(utc("2028-01-01T00:00:00"),
                utc("2028-06-01T00:00:00")).getFirst().at()).toString());
        Tzif n = parse(tzif("XST-1XDT,59/0,299/0", new T(3600, false, "XST")));
        assertEquals("2028-02-28T23:00:00Z", java.time.Instant.ofEpochSecond(n.transitions(utc("2028-01-01T00:00:00"),
                utc("2028-06-01T00:00:00")).getFirst().at()).toString());
    }

    @Test
    @DisplayName("TZif: летнее время круглый год (J365/25) — переходов нет; отрицательное летнее время; цифровое обозначение")
    void permanentAndNegative() throws IOException {
        Tzif p = parse(tzif("EST5EDT,0/0,J365/25", new T(-18000, false, "EST")));
        assertEquals(List.of(), moments(p, "2026-01-01T00:00:00", "2028-01-01T00:00:00"));
        assertEquals(-14400, p.at(utc("2026-12-31T23:30:00")).offset());
        assertTrue(p.at(utc("2027-01-01T05:00:00")).dst());
        Tzif ie = parse(tzif("IST-1GMT0,M10.5.0,M3.5.0/1", new T(3600, false, "IST")));
        assertEquals(List.of("2026-03-29T01:00:00Z 0→60 IST", "2026-10-25T01:00:00Z 60→0 dst GMT"),
                moments(ie, "2026-01-01T00:00:00", "2027-01-01T00:00:00"));
        Tzif troll = parse(tzif("<+00>0<+02>-2,M3.5.0/1,M10.5.0/3", new T(0, false, "+00")));
        assertEquals("+02", troll.at(utc("2026-07-01T00:00:00")).abbreviation());
        assertEquals(7200, troll.at(utc("2026-07-01T00:00:00")).offset());
    }

    @Test
    @DisplayName("TZif: переходы таблицы файла, после последнего — правило конца файла; до первого перехода — первый тип")
    void tableThenFooter() throws IOException {
        Tzif z = parse(tzif(new long[]{utc("2025-07-01T00:00:00")}, new int[]{1},
                List.of(new T(43200, false, "+12"), new T(46800, false, "+13")), "<+13>-13<+14>,M10.1.0,M4.1.0/3"));
        assertEquals(43200, z.at(utc("2025-01-01T00:00:00")).offset());
        assertEquals(46800, z.at(utc("2025-07-01T00:00:00")).offset(), "в момент последнего перехода — его тип");
        assertEquals(List.of("2025-07-01T00:00:00Z 720→780 +13", "2025-10-04T13:00:00Z 780→840 dst +14",
                        "2026-04-04T13:00:00Z 840→780 +13"),
                moments(z, "2025-01-01T00:00:00", "2026-06-01T00:00:00"), "летнее время — по правилу конца файла");
    }

    @Test
    @DisplayName("TZif: версия 1, не TZif, испорченный хвост — ошибка")
    void bad() {
        byte[] v2 = tzif("JST-9", new T(32400, false, "JST"));
        byte[] v1 = v2.clone();
        v1[4] = 0;
        assertThrows(IOException.class, () -> parse(v1));
        assertThrows(IOException.class, () -> parse("not a tzif file at all, really not at all......".getBytes()));
        assertThrows(IOException.class, () -> parse(tzif("JST-9JDT", new T(32400, false, "JST"))), "летнее время без правила");
        assertThrows(IOException.class, () -> parse(tzif("J", new T(32400, false, "JST"))), "обозначение короче трёх букв");
    }

    @Test
    @DisplayName("gettext: переводы по исходной строке, заголовок не берётся; большой и малый порядок байт; не .mo — ошибка")
    void mo() throws IOException {
        byte[] le = TinyNsi.mo(Map.of("Old Qumland", "Старая Кумландия", "Xland", "Xland"));
        Map<String, String> m = Gettext.read(le, "t.mo");
        assertEquals(Map.of("Old Qumland", "Старая Кумландия", "Xland", "Xland"), m);
        assertFalse(m.containsKey(""));
        byte[] be = le.clone();
        // заголовок в старшем порядке: числа заголовка и таблиц переворачиваются
        java.nio.ByteBuffer src = java.nio.ByteBuffer.wrap(le).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        java.nio.ByteBuffer dst = java.nio.ByteBuffer.wrap(be).order(java.nio.ByteOrder.BIG_ENDIAN);
        int n = src.getInt(8);
        for (int i = 0; i < 7 + 4 * n; i++) dst.putInt(i * 4, src.getInt(i * 4));
        assertEquals(m, Gettext.read(be, "be.mo"));
        assertThrows(IOException.class, () -> Gettext.read("not a catalog file, no magic here".getBytes(), "x.mo"));
    }
}
