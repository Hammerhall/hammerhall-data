package io.hammerhall.data.net.world;

import java.math.BigInteger;
import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Разрешённые адреса набора — только те, которых нет в интернете: 10.0.0.0/8 (частные), 198.18.0.0/15 (испытания
 * оборудования), 192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24 (документация), 2001:db8::/32 (IPv6 документации).
 */
public final class Allowed {
    private Allowed() {
    }

    public static boolean v4(long a) {
        return (a >>> 24) == 10 || (a >>> 17) == (Ip.BENCH >>> 17) || (a >>> 8) == (Ip.parse4("192.0.2.0") >>> 8)
                || (a >>> 8) == (Ip.parse4("198.51.100.0") >>> 8) || (a >>> 8) == (Ip.parse4("203.0.113.0") >>> 8);
    }

    /** Адрес текстом — в разрешённых сетях (IPv4 или IPv6). */
    public static boolean text(String ip) {
        if (ip.indexOf(':') < 0) return v4(Ip.parse4(ip));
        return ip.startsWith("2001:db8:") || ip.equals("2001:db8::");
    }

    /** Префикс IPv6 {@code child} внутри {@code parent}. */
    public static boolean inside6(String child, String parent) {
        String[] c = child.split("/"), p = parent.split("/");
        int cl = Integer.parseInt(c[1]), pl = Integer.parseInt(p[1]);
        if (cl < pl) return false;
        BigInteger a = v6(c[0]), b = v6(p[0]);
        BigInteger mask = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE).shiftRight(pl).not()
                .and(BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE));
        return a.and(mask).equals(b.and(mask));
    }

    static BigInteger v6(String s) {
        try {
            return new BigInteger(1, InetAddress.getByName(s).getAddress());
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("не IPv6: " + s, e);
        }
    }
}
