package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.model.Merchant;
import io.hammerhall.data.bnk.model.Organization;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.bnk.world.WorldModule;
import io.hammerhall.data.core.random.Rng;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила сбережений: проценты, округление, ставки вкладов, кешбэк и группы MCC — без сборки набора. */
class SavingsRulesTest {
    /** Мир с ключевой ставкой 16 % — для ставок «Драупнира». */
    static final World WORLD = new World() {
        @Override
        public List<Bank> banks() {
            return WorldModule.BANKS;
        }

        @Override
        public Bank bank(int id) {
            return WorldModule.BANKS.get(id - 1);
        }

        @Override
        public Map<String, Double> mccWeights(String country) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant merchant(String country, String mcc, long cityId, Rng r) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant merchant(long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant kremen() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant cinema() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant airline() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant game() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant club(int clubId, boolean boxOffice) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean gameOrClub(long merchantId) {
            return false;
        }

        @Override
        public Bank bankOf(String country) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<String> mccCodes() {
            throw new UnsupportedOperationException();
        }

        /** Нет групп MCC — правило кешбэка берёт запасную разбивку. */
        @Override
        public String mccCategory(String mcc) {
            return null;
        }

        @Override
        public double onlineShare(String mcc) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long medianCheck(String country, String mcc) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant onlineMerchant(String country, String mcc, Rng r) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long city(String country, Rng r) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String zone(long cityId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String cityCountry(long cityId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Merchant atm(int bankId, long cityId, Rng r) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Organization employer(String country, long cityId, Rng r) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Organization organization(long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public double rubPer(String currency, LocalDate day) {
            return 1;
        }

        @Override
        public double keyRate(LocalDate day) {
            return 16.0;
        }
    };

    @Test
    void simpleInterestOnActualDays() {
        assertEquals(12_000_00L, SavingsRates.interest(100_000_00L, 12.0, 365, "RUB"));
        assertEquals(986_30L, SavingsRates.interest(100_000_00L, 12.0, 30, "RUB"));
        // иены — до целых: 1 000 000 ¥ × 0,3 % × 30 / 365 = 246,58 → 247 ¥
        assertEquals(247_00L, SavingsRates.interest(1_000_000_00L, 0.3, 30, "JPY"));
        assertEquals(0, SavingsRates.interest(-5, 12.0, 30, "RUB"));
    }

    @Test
    void depositRateFollowsKeyRateAndTerm() {
        Bank home = WORLD.bank(1);
        LocalDate d = LocalDate.of(2026, 1, 15);
        assertEquals(15.5, SavingsRates.depositPct(home, WORLD, d, 3));
        assertEquals(14.0, SavingsRates.depositPct(home, WORLD, d, 12));
        assertEquals(13.0, SavingsRates.depositPct(home, WORLD, d, 24));
        assertEquals(13.0, SavingsRates.savingsPct(home, WORLD, d));
        assertEquals(4.0, SavingsRates.depositPct(WORLD.bank(2), WORLD, d, 12));
    }

    @Test
    void depositAmountsAreRound() {
        assertEquals(153_000_00L, SavingsRates.nice(152_640_17L, "RUB"));
        assertEquals(1_000_00L, SavingsRates.nice(10_00L, "RUB"));
        assertEquals(1_230_000_00L, SavingsRates.nice(1_234_567_00L, "JPY"));
        assertEquals(4_500_00L, SavingsRates.nice(4_480_00L, "USD"));
    }

    @Test
    void cashbackRules() {
        Map<String, Double> boosted = Map.of("cafe", 5.0);
        assertEquals(5.0, Cashback.rate(boosted, "cafe"));
        assertEquals(1.0, Cashback.rate(boosted, "groceries"));
        assertEquals(0.0, Cashback.rate(boosted, "cash"));
        assertEquals(617_25L, Cashback.accrue(12_345_00L, 5.0, "RUB"));
        assertEquals(123_00L, Cashback.accrue(12_345_00L, 1.0, "KRW"));
        assertTrue(Cashback.cap("RUB") > Cashback.cap("USD"));
        assertEquals(0, Cashback.share(4));
    }

    @Test
    void mccFallbackGroups() {
        assertEquals("cash", Categories.fallback("6011"));
        assertEquals("groceries", Categories.fallback("5411"));
        assertEquals("cafe", Categories.fallback("5814"));
        assertEquals("travel", Categories.fallback("4511"));
        assertEquals("electronics", Categories.fallback("5732"));
        assertEquals("other", Categories.fallback("5999"));
        assertEquals("groceries", Categories.of(WORLD, "5411"));
    }
}
