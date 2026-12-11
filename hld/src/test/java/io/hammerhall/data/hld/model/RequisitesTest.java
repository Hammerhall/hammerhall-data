package io.hammerhall.data.hld.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Реквизиты заведомо ненастоящие: проверки настоящих контрольных сумм их отвергают, а правильно собранные — принимают. */
class RequisitesTest {
    @Test
    void generatedNeverPassRealChecks() {
        for (int n = 1; n < 20_000; n++) {
            String bik = Requisites.bik(n % 20, n % 900);
            String acc = Requisites.account(bik, n % 2 == 0 ? "40702" : "40802", "RUB", n);
            assertFalse(Requisites.innValid10(Requisites.inn10(n)), "ИНН " + n);
            assertFalse(Requisites.innValid12(Requisites.inn12(n)), "ИНН ИП " + n);
            assertFalse(Requisites.ogrnValid(Requisites.ogrn(2010 + n % 15, n)), "ОГРН " + n);
            assertFalse(Requisites.ogrnValid(Requisites.ogrnip(2010 + n % 15, n)), "ОГРНИП " + n);
            assertFalse(Requisites.bikReal(bik), "БИК " + bik);
            assertFalse(Requisites.accountValid(bik, acc), "счёт " + acc);
            assertTrue(acc.contains(Requisites.MARKER) && acc.length() == 20, acc);
            assertFalse(Requisites.anyReal(Requisites.inn10(n), Requisites.kpp(n), Requisites.ogrn(2012, n), bik, acc));
        }
    }

    @Test
    void validatorsAcceptCorrectlyBuiltNumbers() {
        // ИНН с верной контрольной цифрой (собран здесь, а не взят у настоящей организации)
        String base = "123456789";
        int[] w = {2, 4, 10, 3, 5, 9, 4, 6, 8};
        int s = 0;
        for (int i = 0; i < 9; i++) s += w[i] * (base.charAt(i) - '0');
        assertTrue(Requisites.innValid10(base + (s % 11) % 10));
        String o = "112345678901";
        assertTrue(Requisites.ogrnValid(o + (Long.parseLong(o) % 11) % 10));
        // ключ счёта: подобрать цифру, при которой сумма сходится
        String bik = "041234567";
        boolean found = false;
        for (int k = 0; k < 10; k++) found |= Requisites.accountValid(bik, "40702810" + k + "00000000001");
        assertTrue(found);
    }
}
