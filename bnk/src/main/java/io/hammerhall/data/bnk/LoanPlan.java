package io.hammerhall.data.bnk;

import io.hammerhall.data.core.money.Money;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

record LoanPlan(long regularPaymentKop, List<Installment> installments) {
    private static final long MONTHLY_RATE_DENOMINATOR = 120_000L;

    record Installment(int number, LocalDate dueDate, long principalKop, long interestKop) {
        long amountKop() {
            return Math.addExact(principalKop, interestKop);
        }
    }

    static LoanPlan annuity(long principalKop, int annualRateBps, int months, LocalDate issued) {
        if (principalKop <= 0 || annualRateBps < 0 || months <= 0) {
            throw new IllegalArgumentException("Для графика нужны положительные сумма и срок, ставка не может быть отрицательной");
        }
        long regular = regularPayment(principalKop, annualRateBps, months);
        long remaining = principalKop;
        List<Installment> result = new ArrayList<>();
        for (int n = 1; n <= months; n++) {
            long interest = Money.mulDiv(remaining, annualRateBps, MONTHLY_RATE_DENOMINATOR);
            long principal = n == months ? remaining : regular - interest;
            if (principal <= 0 || (n < months && principal >= remaining)) {
                throw new IllegalArgumentException("График с таким округлением не амортизирует основной долг");
            }
            result.add(new Installment(n, issued.plusMonths(n), principal, interest));
            remaining -= principal;
        }
        return new LoanPlan(regular, List.copyOf(result));
    }

    private static long regularPayment(long principal, int rateBps, int months) {
        BigDecimal amount = BigDecimal.valueOf(principal);
        BigDecimal due;
        if (rateBps == 0) {
            due = amount.divide(BigDecimal.valueOf(months), 0, RoundingMode.HALF_UP);
        } else {
            var precision = MathContext.DECIMAL128;
            BigDecimal rate = BigDecimal.valueOf(rateBps).divide(BigDecimal.valueOf(MONTHLY_RATE_DENOMINATOR), precision);
            BigDecimal factor = BigDecimal.ONE.add(rate).pow(months, precision);
            due = amount.multiply(rate).multiply(factor).divide(factor.subtract(BigDecimal.ONE), 0, RoundingMode.HALF_UP);
        }
        return due.longValueExact();
    }
}
