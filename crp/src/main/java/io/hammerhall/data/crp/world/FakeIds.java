package io.hammerhall.data.crp.world;

import io.hammerhall.data.core.random.Rng;

/**
 * Адреса и хеши набора — заведомо не настоящие (решение владельца): внутри, после нескольких знаков, — слово
 * {@code hammerhall}. Буквы {@code h}, {@code m}, {@code r}, {@code l} не бывают в hex, {@code l} и {@code 0} нет в
 * алфавите base58, приставки {@code hh1} нет ни у одного формата биткоина; поэтому ни один такой адрес не примет
 * кошелёк. Самопроверка — {@link RealFormats}.
 *
 * <pre>
 *   адрес bitcoin       hh1 + 4 hex + hammerhall + 22 hex             (39 знаков)
 *   адрес ethereum      0x + 4 hex + hammerhall + 26 hex              (42 знака)
 *   txid bitcoin        4 hex + hammerhall + 50 hex                   (64 знака)
 *   хеш tx ethereum     0x + 4 hex + hammerhall + 50 hex              (66 знаков)
 *   хеш блока bitcoin   0000 + hammerhall + 50 hex                    (64 знака)
 * </pre>
 */
public final class FakeIds {
    public static final String MARK = "hammerhall";
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private FakeIds() {
    }

    private static void hex(StringBuilder sb, Rng r, int n) {
        long bits = 0;
        int left = 0;
        for (int i = 0; i < n; i++) {
            if (left == 0) {
                bits = r.nextLong();
                left = 16;
            }
            sb.append(HEX[(int) (bits & 15)]);
            bits >>>= 4;
            left--;
        }
    }

    public static String address(String chain, Rng r) {
        StringBuilder sb = new StringBuilder(42);
        if (chain.equals("bitcoin")) {
            sb.append("hh1");
            hex(sb, r, 4);
            sb.append(MARK);
            hex(sb, r, 22);
        } else {
            sb.append("0x");
            hex(sb, r, 4);
            sb.append(MARK);
            hex(sb, r, 26);
        }
        return sb.toString();
    }

    public static String txid(String chain, Rng r) {
        StringBuilder sb = new StringBuilder(66);
        if (!chain.equals("bitcoin")) sb.append("0x");
        hex(sb, r, 4);
        sb.append(MARK);
        hex(sb, r, 50);
        return sb.toString();
    }

    public static String blockHash(Rng r) {
        StringBuilder sb = new StringBuilder(64);
        sb.append("0000").append(MARK);
        hex(sb, r, 50);
        return sb.toString();
    }
}
