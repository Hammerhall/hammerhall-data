package io.hammerhall.data.net.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Поиск по геобазе так, как его сделал бы пользователь набора: по строкам {@code subnets}, самый длинный префикс,
 * действующий в момент. Для самопроверок адресов (независимо от того, как адрес выдан).
 */
public final class Geo {
    private final List<Addresses.Subnet> v4 = new ArrayList<>();
    private final Map<Long, List<Addresses.Subnet>> v6 = new HashMap<>();

    public Geo(List<Addresses.Subnet> subnets) {
        for (Addresses.Subnet s : subnets) {
            if (s.family() == 4) v4.add(s);
            else {
                String[] p = s.cidr().split("/");
                int len = Integer.parseInt(p[1]);
                long hi = hi(p[0]);
                v6.computeIfAbsent(len == 48 ? hi >>> 16 : (hi >>> 24) | (1L << 62), k -> new ArrayList<>()).add(s);
            }
        }
        v4.sort((a, b) -> Long.compare(a.start(), b.start()));
    }

    /** Старшие 64 бита IPv6 из текста. */
    public static long hi(String ip) {
        long[] g = new long[8];
        String[] halves = ip.split("::", -1);
        String[] left = halves[0].isEmpty() ? new String[0] : halves[0].split(":");
        String[] right = halves.length > 1 && !halves[1].isEmpty() ? halves[1].split(":") : new String[0];
        for (int i = 0; i < left.length; i++) g[i] = Long.parseLong(left[i], 16);
        for (int i = 0; i < right.length; i++) g[8 - right.length + i] = Long.parseLong(right[i], 16);
        return (g[0] << 48) | (g[1] << 32) | (g[2] << 16) | g[3];
    }

    /** Самый длинный действующий в момент префикс, содержащий адрес; {@code null} — нет. */
    public Addresses.Subnet find(String ip, long t) {
        if (ip.indexOf(':') >= 0) {
            long hi = hi(ip);
            Addresses.Subnet s = valid(v6.get(hi >>> 16), t);
            return s != null ? s : valid(v6.get((hi >>> 24) | (1L << 62)), t);
        }
        long a = Ip.parse4(ip);
        Addresses.Subnet best = null;
        int lo = 0, hiIdx = v4.size() - 1, last = -1;
        while (lo <= hiIdx) {
            int mid = (lo + hiIdx) >>> 1;
            if (v4.get(mid).start() <= a) {
                last = mid;
                lo = mid + 1;
            } else {
                hiIdx = mid - 1;
            }
        }
        for (int i = last; i >= 0; i--) {
            Addresses.Subnet s = v4.get(i);
            if (a - s.start() > (1L << 24)) break;
            if (a > s.end() || t < s.validFrom() || (s.validTo() != null && t >= s.validTo())) continue;
            if (best == null || s.end() - s.start() < best.end() - best.start()) best = s;
        }
        return best;
    }

    private static Addresses.Subnet valid(List<Addresses.Subnet> l, long t) {
        if (l == null) return null;
        for (Addresses.Subnet s : l) if (t >= s.validFrom() && (s.validTo() == null || t < s.validTo())) return s;
        return null;
    }
}
