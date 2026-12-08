package io.hammerhall.data.net.world;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Адреса: запись IPv6 по RFC 5952, разрешённые сети, поиск самого длинного префикса геобазы с учётом срока. */
class AddressRulesTest {
    static long hi(int a, int b, int c, int d) {
        return ((long) a << 48) | ((long) b << 32) | ((long) c << 16) | d;
    }

    @Test
    void ipv6TextIsCanonical() {
        assertEquals("2001:db8::1", Ip.v6(hi(0x2001, 0xdb8, 0, 0), 1));
        assertEquals("2001:db8:0:1::", Ip.v6(hi(0x2001, 0xdb8, 0, 1), 0));
        assertEquals("2001:db8:1a:2b00:3c4d:5e6f:7a8b:9c0d", Ip.v6(hi(0x2001, 0xdb8, 0x1a, 0x2b00), 0x3c4d5e6f7a8b9c0dL));
        // одна нулевая группа не сжимается, из двух серий — первая из самых длинных
        assertEquals("2001:db8:0:1:1:1:1:1", Ip.v6(hi(0x2001, 0xdb8, 0, 1), 0x0001000100010001L));
        assertEquals("2001:db8::1:0:0:1", Ip.v6(hi(0x2001, 0xdb8, 0, 0), 0x0001_0000_0000_0001L));
        assertEquals("2001:db8:1::", Ip.cidr6(hi(0x2001, 0xdb8, 1, 0), 48).replace("/48", ""));
    }

    @Test
    void onlyReservedNetworks() {
        assertTrue(Allowed.text("10.1.2.3"));
        assertTrue(Allowed.text("198.19.255.254"));
        assertTrue(Allowed.text("203.0.113.9"));
        assertTrue(Allowed.text("2001:db8:5::1"));
        assertFalse(Allowed.text("198.20.0.1"));
        assertFalse(Allowed.text("8.8.8.8"));
        assertFalse(Allowed.text("2001:db9::1"));
        assertTrue(Allowed.inside6("2001:db8:1200::/48", "2001:db8:1200::/40"));
        assertFalse(Allowed.inside6("2001:db8:1300::/48", "2001:db8:1200::/40"));
    }

    @Test
    void longestValidPrefixWins() {
        long block = Ip.parse4("198.18.0.0"), city = Ip.parse4("198.18.4.0");
        List<Addresses.Subnet> s = List.of(
                new Addresses.Subnet(1, "198.18.0.0/20", 4, block, block + 4095, null, 2, null, "RUS", 0, null),
                new Addresses.Subnet(2, "198.18.4.0/24", 4, city, city + 255, 1, 2, 524901L, "RUS", 0, 1000L),
                new Addresses.Subnet(3, "198.18.4.0/24", 4, city, city + 255, 1, 2, 498817L, "RUS", 1000, null),
                new Addresses.Subnet(4, "2001:db8:200::/40", 6, null, null, null, 2, null, "RUS", 0, null),
                new Addresses.Subnet(5, "2001:db8:201::/48", 6, null, null, 4, 2, 524901L, "RUS", 0, null));
        Geo g = new Geo(s);
        assertEquals(2, g.find("198.18.4.77", 500).id());
        assertEquals(3, g.find("198.18.4.77", 1500).id(), "после переезда — новая запись");
        assertEquals(1, g.find("198.18.9.1", 1500).id(), "без городского префикса — блок оператора");
        assertNull(g.find("198.18.16.1", 1500));
        assertEquals(5, g.find("2001:db8:201:aa::1", 10).id());
        assertEquals(4, g.find("2001:db8:2ff::1", 10).id());
    }
}
