package io.hammerhall.data.net.world;

/**
 * Адрес IPv4 или IPv6 и его запись текстом: IPv4 — четыре числа, IPv6 — по RFC 5952 (строчные, без ведущих нулей,
 * самая длинная серия нулевых групп — «::»).
 */
public final class Ip {
    private Ip() {
    }

    /** 198.18.0.0 числом. */
    public static final long BENCH = (198L << 24) | (18L << 16);
    /** 2001:db8:: — старшие 32 бита. */
    public static final long DOC6 = 0x20010db8L;

    public static String v4(long a) {
        return ((a >>> 24) & 255) + "." + ((a >>> 16) & 255) + "." + ((a >>> 8) & 255) + "." + (a & 255);
    }

    public static void v4(StringBuilder sb, long a) {
        sb.append((a >>> 24) & 255).append('.').append((a >>> 16) & 255).append('.').append((a >>> 8) & 255).append('.')
                .append(a & 255);
    }

    public static long parse4(String s) {
        String[] p = s.split("\\.");
        if (p.length != 4) throw new IllegalArgumentException("не IPv4: " + s);
        long a = 0;
        for (String x : p) a = (a << 8) | Integer.parseInt(x);
        return a;
    }

    /** IPv6 из двух половин по 64 бита. */
    public static String v6(long hi, long lo) {
        StringBuilder sb = new StringBuilder(39);
        v6(sb, hi, lo);
        return sb.toString();
    }

    public static void v6(StringBuilder sb, long hi, long lo) {
        int[] g = new int[8];
        for (int i = 0; i < 4; i++) {
            g[i] = (int) ((hi >>> (48 - 16 * i)) & 0xffff);
            g[4 + i] = (int) ((lo >>> (48 - 16 * i)) & 0xffff);
        }
        int bestStart = -1, bestLen = 0;
        for (int i = 0; i < 8; ) {
            if (g[i] != 0) {
                i++;
                continue;
            }
            int j = i;
            while (j < 8 && g[j] == 0) j++;
            if (j - i > bestLen && j - i >= 2) {
                bestStart = i;
                bestLen = j - i;
            }
            i = j;
        }
        for (int i = 0; i < 8; i++) {
            if (i == bestStart) {
                sb.append(i == 0 ? "::" : ":");
                i += bestLen - 1;
                continue;
            }
            sb.append(Integer.toHexString(g[i]));
            if (i < 7) sb.append(':');
        }
    }

    /** Префикс IPv4 текстом. */
    public static String cidr4(long start, int len) {
        return v4(start) + "/" + len;
    }

    /** Префикс IPv6 текстом: старшие 64 бита и длина (≤ 64). */
    public static String cidr6(long hi, int len) {
        return v6(hi, 0) + "/" + len;
    }

    /** Длина префикса по размеру блока (степень двойки). */
    public static int len4(long size) {
        int bits = 63 - Long.numberOfLeadingZeros(size);
        if (1L << bits != size) throw new IllegalArgumentException("размер блока не степень двойки: " + size);
        return 32 - bits;
    }
}
