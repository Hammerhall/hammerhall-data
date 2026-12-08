package io.hammerhall.data.crp.world;

import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import java.security.MessageDigest;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Адреса и хеши набора не проходят проверку настоящих форматов, а сама проверка настоящие форматы узнаёт (векторы
 * BIP-173, BIP-350, EIP-55 и собранный здесь base58check) — иначе «не прошло» ничего бы не доказывало.
 */
class FakeIdsTest {
    @Test
    void validatorsRecogniseRealFormats() throws Exception {
        assertTrue(RealFormats.isBitcoinBech32("BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4"), "BIP-173");
        assertTrue(RealFormats.isBitcoinBech32("bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0"), "BIP-350");
        assertTrue(RealFormats.isEthAddress("0x52908400098527886E0F7030069857D2E4169EE7"), "EIP-55");
        assertTrue(RealFormats.isHex64("0x" + "ab".repeat(32)));
        assertTrue(RealFormats.isHex64("ab".repeat(32)));
        // base58check: версия 0x00 + 20 байт + 4 байта SHA-256²
        byte[] payload = new byte[21];
        for (int i = 1; i < 21; i++) payload[i] = (byte) (i * 7);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] h = md.digest(md.digest(payload));
        byte[] full = Arrays.copyOf(payload, 25);
        System.arraycopy(h, 0, full, 21, 4);
        String b58 = base58(full);
        assertTrue(RealFormats.isBitcoinBase58(b58), b58);
        full[24] ^= 1;
        assertFalse(RealFormats.isBitcoinBase58(base58(full)), "сумма испорчена — не адрес");
    }

    @Test
    void fakeIdsNeverPassAndCarryTheMark() {
        Rng r = new Rng(20261206L);
        for (int i = 0; i < 20_000; i++) {
            String[] all = {FakeIds.address("bitcoin", r), FakeIds.address("ethereum", r), FakeIds.txid("bitcoin", r),
                    FakeIds.txid("ethereum", r), FakeIds.blockHash(r)};
            for (String s : all) {
                assertTrue(s.contains(FakeIds.MARK), s);
                assertFalse(RealFormats.anyReal(s), s);
                assertFalse(PublicNames.isInternal(s), s);
            }
            assertEquals(42, all[1].length());
            assertEquals(64, all[2].length());
            assertEquals(64, all[4].length());
        }
    }

    private static String base58(byte[] b) {
        String alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
        java.math.BigInteger v = new java.math.BigInteger(1, b);
        StringBuilder sb = new StringBuilder();
        java.math.BigInteger f = java.math.BigInteger.valueOf(58);
        while (v.signum() > 0) {
            java.math.BigInteger[] qr = v.divideAndRemainder(f);
            sb.append(alphabet.charAt(qr[1].intValue()));
            v = qr[0];
        }
        for (byte x : b) {
            if (x != 0) break;
            sb.append('1');
        }
        return sb.reverse().toString();
    }
}
