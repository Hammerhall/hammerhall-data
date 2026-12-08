package io.hammerhall.data.crp.world;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Locale;

/**
 * Проверки настоящих форматов — чтобы доказать, что адреса и хеши набора ими <b>не</b> являются (самопроверка сборки,
 * тесты): адрес биткоина — base58check (версии 0x00, 0x05, 0x6f, 0xc4; сумма — первые 4 байта SHA-256²) или
 * bech32 / bech32m (BIP-173, BIP-350; HRP {@code bc}, {@code tb}, {@code bcrt}); адрес эфира — {@code 0x} и 40 hex;
 * хеш транзакции или блока — 64 hex (с {@code 0x} или без).
 */
public final class RealFormats {
    private static final String B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
    private static final String B32 = "qpzry9x8gf2tvdw0s3jn54khce6mua7l";

    private RealFormats() {
    }

    /** Похоже ли на настоящий адрес или хеш хоть одного из форматов. */
    public static boolean anyReal(String s) {
        return isBitcoinBase58(s) || isBitcoinBech32(s) || isEthAddress(s) || isHex64(s);
    }

    public static boolean isEthAddress(String s) {
        return s.length() == 42 && s.startsWith("0x") && allHex(s, 2);
    }

    public static boolean isHex64(String s) {
        if (s.length() == 66 && s.startsWith("0x")) return allHex(s, 2);
        return s.length() == 64 && allHex(s, 0);
    }

    private static boolean allHex(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!ok) return false;
        }
        return true;
    }

    /** base58check: 25 байт (версия + 20 байт + 4 байта суммы), версия биткоина, сумма сходится. */
    public static boolean isBitcoinBase58(String s) {
        if (s.length() < 25 || s.length() > 35) return false;
        BigInteger v = BigInteger.ZERO;
        BigInteger b58 = BigInteger.valueOf(58);
        int zeros = 0;
        boolean lead = true;
        for (int i = 0; i < s.length(); i++) {
            int d = B58.indexOf(s.charAt(i));
            if (d < 0) return false;
            if (lead && d == 0) zeros++;
            else lead = false;
            v = v.multiply(b58).add(BigInteger.valueOf(d));
        }
        byte[] raw = v.toByteArray();
        int off = raw.length > 1 && raw[0] == 0 ? 1 : 0;
        byte[] bytes = new byte[zeros + raw.length - off];
        System.arraycopy(raw, off, bytes, zeros, raw.length - off);
        if (bytes.length != 25) return false;
        int ver = bytes[0] & 0xff;
        if (ver != 0x00 && ver != 0x05 && ver != 0x6f && ver != 0xc4) return false;
        byte[] h = sha256(sha256(Arrays.copyOfRange(bytes, 0, 21)));
        for (int i = 0; i < 4; i++) if (h[i] != bytes[21 + i]) return false;
        return true;
    }

    /** bech32 / bech32m с HRP биткоина и правильной суммой. */
    public static boolean isBitcoinBech32(String s) {
        if (s.length() < 8 || s.length() > 90) return false;
        String low = s.toLowerCase(Locale.ROOT);
        if (!low.equals(s) && !s.toUpperCase(Locale.ROOT).equals(s)) return false;
        int sep = low.lastIndexOf('1');
        if (sep < 1 || sep + 7 > low.length()) return false;
        String hrp = low.substring(0, sep);
        if (!hrp.equals("bc") && !hrp.equals("tb") && !hrp.equals("bcrt")) return false;
        int[] data = new int[low.length() - sep - 1];
        for (int i = 0; i < data.length; i++) {
            int d = B32.indexOf(low.charAt(sep + 1 + i));
            if (d < 0) return false;
            data[i] = d;
        }
        int chk = polymod(hrp, data);
        return chk == 1 || chk == 0x2bc830a3;
    }

    private static int polymod(String hrp, int[] data) {
        int[] gen = {0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3};
        int chk = 1;
        int[] all = new int[hrp.length() * 2 + 1 + data.length];
        int k = 0;
        for (int i = 0; i < hrp.length(); i++) all[k++] = hrp.charAt(i) >> 5;
        all[k++] = 0;
        for (int i = 0; i < hrp.length(); i++) all[k++] = hrp.charAt(i) & 31;
        for (int d : data) all[k++] = d;
        for (int v : all) {
            int top = chk >>> 25;
            chk = ((chk & 0x1ffffff) << 5) ^ v;
            for (int i = 0; i < 5; i++) if (((top >>> i) & 1) != 0) chk ^= gen[i];
        }
        return chk;
    }

    private static byte[] sha256(byte[] b) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(b);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
