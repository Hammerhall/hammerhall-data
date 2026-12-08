package io.hammerhall.data.net.traffic;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.net.Clock;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * Клиенты (строка {@code user_agent}): приложение или сайт, версия, платформа — без названий браузеров и прочих настоящих
 * продуктов. Новая версия приложения выходит раз в месяц-полтора и вытесняет старую S-кривой: человек обновляется с
 * задержкой (у каждого своя, логнормальная, медиана ≈ 9 суток).
 */
public final class Agents {
    private final Clock clock;
    private final RandomStreams.Stream delay;
    /** Выпуски приложений: момент выхода, номер версии по порядку. */
    private final long[] releases;
    private final Map<String, String> intern = new HashMap<>();

    public Agents(Clock clock, RandomStreams rs) {
        this.clock = clock;
        this.delay = rs.stream("traffic.agents.update");
        int n = 0;
        long[] r = new long[64];
        LocalDate d = LocalDate.of(2025, 6, 3);
        while (Clock.utc(d) < clock.end && n < r.length) {
            r[n++] = Clock.utc(d) + 11 * 3600;
            d = d.plusDays(35 + (n * 7) % 13);
        }
        releases = java.util.Arrays.copyOf(r, n);
    }

    /** Номер выпуска, который стоит у человека в момент {@code t}. */
    int release(long person, long t) {
        for (int i = releases.length - 1; i >= 0; i--) {
            if (releases[i] > t) continue;
            double days = delay.at(person, i).logNormal(9, 1.0);
            if (releases[i] + (long) (days * 86_400) <= t) return i;
        }
        return 0;
    }

    /** Версия «мажор.минор» выпуска {@code i} приложения с базой {@code major}. */
    static String version(int major, int i) {
        return (major + i / 12) + "." + (i % 12);
    }

    private String in(String s) {
        return intern.computeIfAbsent(s, k -> k);
    }

    /** «Кременъ»: приложение, сайт, колл-центр, бэк-офис. */
    public String store(String device, long person, long t) {
        int i = release(person, t);
        return switch (device) {
            case "app" -> in("kremen-app/" + version(3, i) + " (" + (Math.floorMod(person, 5) < 3 ? "android" : "ios") + ")");
            case "desktop" -> in("kremen-web/" + version(26, i) + " (desktop; " + (Math.floorMod(person, 7) < 5 ? "windows" : "macos") + ")");
            case "tablet" -> in("kremen-web/" + version(26, i) + " (tablet; " + (Math.floorMod(person, 3) < 2 ? "ipados" : "android") + ")");
            default -> in("kremen-web/" + version(26, i) + " (mobile; " + (Math.floorMod(person, 5) < 3 ? "android" : "ios") + ")");
        };
    }

    /** «Свартальвхейм»: плеер по виду устройства и ОС Movie. */
    public String movie(String kind, String os, long person, long t) {
        int i = release(person ^ 0x51L, t);
        String app = switch (kind) {
            case "tv" -> "svartalfheim-tv/" + version(5, i);
            case "set_top_box" -> "svartalfheim-box/" + version(2, i);
            case "browser" -> "svartalfheim-web/" + version(27, i);
            default -> "svartalfheim/" + version(4, i);
        };
        return in(app + " (" + os + ")");
    }

    /** «Драупнир»: приложение или интернет-банк. */
    public String bank(String platform, long person, long t) {
        int i = release(person ^ 0x77L, t);
        return platform.equals("web") ? in("draupnir-web/" + version(9, i) + " (web)")
                : in("draupnir-app/" + version(6, i) + " (" + platform + ")");
    }

    public static final String CALLCENTER = "kremen-callcenter/2.4 (desktop; windows)";
    public static final String BACKOFFICE = "kremen-backoffice/1.9 (desktop; windows)";
    public static final String CRAWLER = "findex-bot/2.1 (+https://findex.example/bot)";
    public static final String SCRAPER = "fetcher/0.9";
    public static final String BRUTE = "login-client/1.0";
    public static final String DDOS = "loadgen/3.2";
}
