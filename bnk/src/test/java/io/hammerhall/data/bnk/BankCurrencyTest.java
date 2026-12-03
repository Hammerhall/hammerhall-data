package io.hammerhall.data.bnk;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BankCurrencyTest {
    @Test
    void yuanConversionRoundsKopecksOnce() {
        var quote = new BigDecimal("12.505");
        assertEquals(1251, BankCurrency.CNY.toRubKop(100, quote));
        assertEquals(12505, BankCurrency.CNY.toRubKop(1000, quote));
        assertEquals(1000, BankCurrency.CNY.fromRubKop(12505, quote));
    }

    @Test
    void rubleConversionUsesTheSourceCurrencyScale() {
        assertEquals(180, BankCurrency.JPY.toRubKop(3, new BigDecimal("0.60")));
    }
}
