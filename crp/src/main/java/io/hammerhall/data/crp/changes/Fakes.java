package io.hammerhall.data.crp.changes;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.util.HashMap;
import java.util.Map;

/**
 * Заведомо не настоящие хеши блоков эфира и адреса контрактов токенов для тел ответов узла — по тем же правилам, что
 * адреса и хеши выпуска: внутри — {@code hammerhall} (буквы {@code h}, {@code m}, {@code r}, {@code l} не бывают в hex),
 * поэтому ни один кошелёк и обозреватель их не примет. Свой поток {@code raw.fakes}: хеш блока — по высоте, адрес
 * контракта — по коду актива; одинаковы во всех строках и профилях.
 */
final class Fakes {
    static final String MARK = "hammerhall";
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private final RandomStreams.Stream st;
    private final Map<String, String> contracts = new HashMap<>();

    Fakes(RandomStreams.Stream st) {
        this.st = st;
    }

    private static void hex(StringBuilder sb, Rng r, int n) {
        for (int i = 0; i < n; i++) sb.append(HEX[r.nextInt(16)]);
    }

    /** Хеш блока эфира высоты {@code h}: {@code 0x} + 4 hex + hammerhall + 50 hex (66 знаков). */
    String ethBlock(long h) {
        Rng r = st.at(1, h);
        StringBuilder sb = new StringBuilder(66).append("0x");
        hex(sb, r, 4);
        sb.append(MARK);
        hex(sb, r, 50);
        return sb.toString();
    }

    /** Адрес контракта токена: {@code 0x} + 4 hex + hammerhall + 26 hex (42 знака), как адреса эфира выпуска. */
    String contract(String asset) {
        return contracts.computeIfAbsent(asset, a -> {
            Rng r = st.at(2, RandomStreams.fnv64(a));
            StringBuilder sb = new StringBuilder(42).append("0x");
            hex(sb, r, 4);
            sb.append(MARK);
            hex(sb, r, 26);
            return sb.toString();
        });
    }
}
