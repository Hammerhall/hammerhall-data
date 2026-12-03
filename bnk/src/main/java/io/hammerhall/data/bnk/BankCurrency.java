package io.hammerhall.data.bnk;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

enum BankCurrency {
    RUB(2, "1"),
    USD(2, "90"),
    GBP(2, "115"),
    EUR(2, "100"),
    BRL(2, "16"),
    CNY(2, "12.5"),
    INR(2, "1.05"),
    JPY(0, "0.60"),
    KRW(0, "0.066"),
    TRY(2, "2.50"),
    AED(2, "24.5");

    private final int scale;
    private final BigDecimal baseRate;

    BankCurrency(int scale, String baseRate) {
        this.scale = scale;
        this.baseRate = new BigDecimal(baseRate);
    }

    int scale() {
        return scale;
    }

    // Синтетический курс в рублях за единицу валюты, отклонение от базы до 1 %.
    BigDecimal rate(LocalDate day) {
        if (this == RUB) return baseRate;
        long dayIndex = Math.floorMod(day.toEpochDay(), 201);
        long basisPoints = 9_900 + Math.floorMod(17 * dayIndex + name().hashCode(), 201);
        return baseRate.multiply(BigDecimal.valueOf(basisPoints, 4));
    }

    long toRubKop(long minor, BigDecimal rate) {
        return BigDecimal.valueOf(minor, scale).multiply(rate).movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    long fromRubKop(long rubKop, BigDecimal rate) {
        return BigDecimal.valueOf(rubKop, 2).movePointRight(scale)
                .divide(rate, 0, RoundingMode.HALF_UP).longValueExact();
    }
}
