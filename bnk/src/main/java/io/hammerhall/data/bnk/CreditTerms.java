package io.hammerhall.data.bnk;

import io.hammerhall.data.core.money.Money;

record CreditTerms(long limitKop, int annualRateBps, int minimumBps, long minimumFloorKop, int graceDays) {
    long minimum(long debtKop) {
        long fraction = Math.ceilDiv(Math.multiplyExact(debtKop, minimumBps), 10_000);
        return Math.min(debtKop, Math.max(minimumFloorKop, fraction));
    }

    long interest(long principalKop, long cycleDays) {
        return Money.mulDiv(principalKop, Math.multiplyExact(annualRateBps, cycleDays), 3_650_000);
    }

    record Debt(long principal, long interest) {
        long total() {
            return Math.addExact(principal, interest);
        }

        Debt purchase(long amount) {
            return new Debt(Math.addExact(principal, amount), interest);
        }

        Debt chargeInterest(long amount) {
            return new Debt(principal, Math.addExact(interest, amount));
        }

        Debt repay(long amount) {
            if (amount < 0 || amount > total()) {
                throw new IllegalArgumentException("Погашение выходит за пределы долга");
            }
            long interestPayment = Math.min(amount, interest);
            return new Debt(principal - (amount - interestPayment), interest - interestPayment);
        }
    }
}
