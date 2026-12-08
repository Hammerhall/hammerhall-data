package io.hammerhall.data.crp.world;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * Справочники биржи — одни во всех профилях: активы, сети, пары, шкала комиссий, правила по датам. Суммы внутри
 * генератора — {@code long} в единицах шкалы актива (у монет — 10⁻⁸, у рубля — копейки); цена — в единицах
 * котируемого актива за одну целую монету базового.
 */
public final class Defs {
    private Defs() {
    }

    public static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    /** Дата по Москве момента (секунды Unix). */
    public static LocalDate mskDate(long t) {
        return LocalDateTime.ofEpochSecond(t, 0, MSK.getRules().getOffset(java.time.Instant.ofEpochSecond(t))).toLocalDate();
    }

    /** Полночь по Москве даты, секунды Unix. */
    public static long mskMidnight(LocalDate d) {
        return d.atStartOfDay(MSK).toEpochSecond();
    }

    public static long msk(int y, int m, int d) {
        return LocalDate.of(y, m, d).atStartOfDay(MSK).toEpochSecond();
    }

    public static long msk(int y, int m, int d, int hh, int mm) {
        return LocalDateTime.of(y, m, d, hh, mm).atZone(MSK).toEpochSecond();
    }

    /** Площадка открылась вместе с окном — 01.10.2025 00:00 UTC (03:00 по Москве). */
    public static final long OPEN = 1_759_276_800L;
    /** Закон в силе — 01.09.2026. */
    public static final LocalDate LAW = LocalDate.of(2026, 9, 1);
    /** Лицензия: рублёвые пары, прямые рубли, тест, лимит неквалифицированных — 01.12.2026. */
    public static final LocalDate LICENSE = LocalDate.of(2026, 12, 1);
    /** Конец переходного периода: тест — у всех — 01.07.2027. */
    public static final LocalDate TRANSITION_END = LocalDate.of(2027, 7, 1);

    // ---------------------------------------------------------------- активы

    public static final int RUB = 0, BTC = 1, ETH = 2, USDT = 3, LINK = 4, UNI = 5, SHIB = 6, AAVE = 7, MKR = 8;
    public static final int ASSETS = 9;

    /** Актив: индекс в массивах генератора, тикер, названия, вид, сеть, шкала, даты. */
    public record Asset(int idx, String code, String name, String nameRu, String kind, String chain, int scale,
                        long listedAt, Long delistAnnouncedAt, Long delistedAt, LocalDate liquidFrom,
                        double startUsd, double beta, double idioVol) {
        public long unit() {
            return Pow.TEN[scale];
        }

        public boolean listed(long t) {
            return t >= listedAt && (delistedAt == null || t < delistedAt);
        }
    }

    public static final long AAVE_LISTED = msk(2027, 3, 16, 12, 0);
    public static final long MKR_ANNOUNCED = msk(2026, 8, 1, 12, 0);
    public static final long MKR_DELISTED = msk(2026, 8, 31, 12, 0);

    public static final List<Asset> ASSET_LIST = List.of(
            new Asset(RUB, "RUB", "Russian ruble", "рубль", "fiat", null, 2, OPEN, null, null, null, 0, 0, 0),
            new Asset(BTC, "BTC", "Bitcoin", "биткоин", "coin", "bitcoin", 8, OPEN, null, null, LICENSE, 112_000, 1.0, 0),
            new Asset(ETH, "ETH", "Ether", "эфир", "coin", "ethereum", 8, OPEN, null, null, LICENSE, 4_100, 1.2, 0.35),
            new Asset(USDT, "USDT", "Tether USD", "тезер (доллар США)", "stablecoin", "ethereum", 8, OPEN, null, null, LICENSE,
                    1.0, 0, 0),
            new Asset(LINK, "LINK", "Chainlink", "Чейнлинк", "token", "ethereum", 8, OPEN, null, null, null, 21, 1.4, 0.45),
            new Asset(UNI, "UNI", "Uniswap", "Юнисвоп", "token", "ethereum", 8, OPEN, null, null, null, 8.5, 1.5, 0.5),
            new Asset(SHIB, "SHIB", "Shiba Inu", "Шиба-ину", "token", "ethereum", 2, OPEN, null, null, null, 0.0000125, 2.0, 0.6),
            new Asset(AAVE, "AAVE", "Aave", "Аave", "token", "ethereum", 8, AAVE_LISTED, null, null, null, 300, 1.5, 0.5),
            new Asset(MKR, "MKR", "Maker", "Мейкер", "token", "ethereum", 8, OPEN, MKR_ANNOUNCED, MKR_DELISTED, null, 1_650, 1.3,
                    0.45));

    public static Asset asset(int idx) {
        return ASSET_LIST.get(idx);
    }

    public static int assetIdx(String code) {
        for (Asset a : ASSET_LIST) if (a.code().equals(code)) return a.idx();
        throw new IllegalArgumentException("нет актива " + code);
    }

    // ---------------------------------------------------------------- сети

    public record Chain(String code, String name, String consensus, int blockSeconds, int confirmations, long firstHeight,
                        long firstBlockAt, String addressFormat) {
    }

    public static final Chain BITCOIN = new Chain("bitcoin", "Bitcoin (сеть набора)", "pow", 600, 3, 917_000L, OPEN,
            "hh1 + 4 hex + hammerhall + 22 hex — не настоящий адрес биткоина");
    public static final Chain ETHEREUM = new Chain("ethereum", "Ethereum (сеть набора)", "pos", 12, 12, 23_480_000L, OPEN,
            "0x + 4 hex + hammerhall + 26 hex — не настоящий адрес эфира");

    public static Chain chainOf(int asset) {
        return asset == BTC ? BITCOIN : ETHEREUM;
    }

    // ---------------------------------------------------------------- пары

    /**
     * Пара. {@code tick} и {@code lot} — в единицах котируемого и базового актива; {@code k} = tick·lot / единица
     * котируемого (целое ≥ 1): сумма = (цена / tick) · (кол-во / lot) · k — точно, без переполнения.
     */
    public record Market(int id, int base, int quote, long tick, long lot, long minNotional, int bandPct, long openPrice,
                         long openedAt, Long closedAt, double spreadBps, double lotRub) {
        public String symbol() {
            return asset(base).code() + "/" + asset(quote).code();
        }

        public long k() {
            return Math.multiplyExact(tick, lot) / asset(base).unit();
        }

        public boolean open(long t) {
            return t >= openedAt && (closedAt == null || t < closedAt);
        }

        /** Сумма в котируемом активе: цена и кол-во — кратны шагу и лоту. */
        public long quote(long price, long qty) {
            return Math.multiplyExact(Math.multiplyExact(price / tick, qty / lot), k());
        }
    }

    public static final long RUB_PAIRS = msk(2026, 12, 1);

    /** Цена в единицах котируемого: {@code units(65432.1, 8)}. */
    static long px(double v, int scale) {
        return Math.round(v * Pow.TEN[scale]);
    }

    public static final List<Market> MARKETS = List.of(
            new Market(1, BTC, USDT, 1_000_000L, 1_000L, 5_00000000L, 5, 0, OPEN, null, 2.0, 0),
            new Market(2, ETH, USDT, 1_000_000L, 10_000L, 5_00000000L, 5, 0, OPEN, null, 3.0, 0),
            new Market(3, ETH, BTC, 1_000L, 100_000L, 10_000L, 5, 0, OPEN, null, 6.0, 0),
            new Market(4, LINK, USDT, 100_000L, 1_000_000L, 5_00000000L, 5, 0, OPEN, null, 8.0, 0),
            new Market(5, UNI, USDT, 100_000L, 1_000_000L, 5_00000000L, 5, 0, OPEN, null, 10.0, 0),
            new Market(6, SHIB, USDT, 1L, 100L, 5_00000000L, 5, 0, OPEN, null, 12.0, 0),
            new Market(7, MKR, USDT, 10_000_000L, 10_000L, 5_00000000L, 5, 0, OPEN, MKR_DELISTED, 12.0, 0),
            new Market(8, LINK, BTC, 10L, 10_000_000L, 10_000L, 5, 0, OPEN, null, 25.0, 0),
            new Market(9, BTC, RUB, 100_000L, 1_000L, 100_00L, 5, 0, RUB_PAIRS, null, 4.0, 0),
            new Market(10, ETH, RUB, 1_000L, 100_000L, 100_00L, 5, 0, RUB_PAIRS, null, 5.0, 0),
            new Market(11, USDT, RUB, 1L, 100_000_000L, 100_00L, 5, 0, RUB_PAIRS, null, 3.0, 0),
            new Market(12, AAVE, USDT, 1_000_000L, 100_000L, 5_00000000L, 5, 0, AAVE_LISTED, null, 12.0, 0));

    public static Market market(int id) {
        return MARKETS.get(id - 1);
    }

    // ---------------------------------------------------------------- комиссии и правила

    public static final String[] TIERS = {"vip0", "vip1", "vip2", "vip3", "vip4", "vip5", "mm"};
    public static final int TIER_MM = 6;

    /** Строка шкалы: с даты, уровень, объём от (копейки), maker и taker — в миллионных долях (0,1 % = 1000). */
    public record Fee(LocalDate from, int tier, long minVolumeKop, int makerPpm, int takerPpm) {
    }

    public static final List<Fee> FEES = List.of(
            new Fee(LocalDate.of(2025, 10, 1), 0, 0, 1000, 1000),
            new Fee(LocalDate.of(2025, 10, 1), 1, 1_000_000_00L, 900, 1000),
            new Fee(LocalDate.of(2025, 10, 1), 2, 5_000_000_00L, 800, 900),
            new Fee(LocalDate.of(2025, 10, 1), 3, 20_000_000_00L, 600, 800),
            new Fee(LocalDate.of(2025, 10, 1), 4, 100_000_000_00L, 400, 600),
            new Fee(LocalDate.of(2025, 10, 1), 5, 500_000_000_00L, 200, 400),
            new Fee(LocalDate.of(2025, 10, 1), TIER_MM, 0, -50, 300),
            new Fee(LICENSE, 0, 0, 1000, 1200),
            new Fee(LICENSE, 1, 1_500_000_00L, 900, 1100),
            new Fee(LICENSE, 2, 7_500_000_00L, 800, 1000),
            new Fee(LICENSE, 3, 30_000_000_00L, 600, 800),
            new Fee(LICENSE, 4, 150_000_000_00L, 400, 600),
            new Fee(LICENSE, 5, 750_000_000_00L, 200, 400),
            new Fee(LICENSE, TIER_MM, 0, -50, 300));

    /** Шкала на день {@code d}: строки уровней 0..6 (последняя дата не позже d). */
    public static Fee[] feesOn(LocalDate d) {
        Fee[] out = new Fee[TIERS.length];
        for (Fee f : FEES) if (!f.from().isAfter(d)) out[f.tier()] = f;
        return out;
    }

    /** Правило: с даты, кому, что, значение (×10⁴ — четыре знака после точки). */
    public record Limit(LocalDate from, String audience, String kind, long value4) {
    }

    public static final long WITHDRAW_DAY_L1_KOP = 1_000_000_00L;
    public static final long WITHDRAW_DAY_L2_KOP = 10_000_000_00L;
    public static final long P2P_MAX_KOP = 1_000_000_00L;
    public static final long BUY_YEAR_KOP = 300_000_00L;
    public static final long FIAT_REVIEW_KOP = 600_000_00L;
    /** Комиссия вывода рублей: 0,5 %, не меньше 30 ₽ (с 01.12.2026). */
    public static final int FIAT_FEE_PPM = 5000;
    public static final long FIAT_MIN_FEE_KOP = 30_00L;
    public static final int GTC_DAYS = 30;
    public static final int NEW_ADDRESS_HOLD_HOURS = 24;
    public static final int P2P_PAY_MINUTES = 15;

    /** Валюты P2P (индекс — код): рубли — основная; доллары и евро — «для обзора», доля небольшая. */
    public static final byte F_RUB = 0, F_USD = 1, F_EUR = 2;
    public static final List<String> FIATS = List.of("RUB", "USD", "EUR");
    /** Монеты P2P: USDT — основная, BTC и ETH; пар монета/монета нет. */
    public static final int[] P2P_COINS = {USDT, BTC, ETH};

    private static Limit lim(LocalDate d, String who, String kind, double v) {
        return new Limit(d, who, kind, Math.round(v * 10_000));
    }

    public static final LocalDate START = LocalDate.of(2025, 10, 1);

    public static final List<Limit> LIMITS = List.of(
            lim(START, "all", "gtc_days", GTC_DAYS),
            lim(START, "all", "new_address_hold_hours", NEW_ADDRESS_HOLD_HOURS),
            lim(START, "all", "p2p_pay_minutes", P2P_PAY_MINUTES),
            lim(START, "all", "p2p_order_max_rub", P2P_MAX_KOP / 100.0),
            lim(START, "all", "fiat_rubles", 0),
            lim(START, "all", "rub_pairs", 0),
            lim(START, "l1", "withdraw_day_rub", WITHDRAW_DAY_L1_KOP / 100.0),
            lim(START, "l2", "withdraw_day_rub", WITHDRAW_DAY_L2_KOP / 100.0),
            lim(LICENSE, "all", "fiat_rubles", 1),
            lim(LICENSE, "all", "rub_pairs", 1),
            lim(LICENSE, "all", "fiat_review_rub", FIAT_REVIEW_KOP / 100.0),
            lim(LICENSE, "all", "fiat_withdraw_fee_pct", FIAT_FEE_PPM / 10_000.0),
            lim(LICENSE, "all", "fiat_withdraw_min_fee_rub", FIAT_MIN_FEE_KOP / 100.0),
            lim(LICENSE, "new_users", "test_required", 1),
            lim(LICENSE, "old_users", "test_required", 0),
            lim(LICENSE, "non_qualified", "liquid_only", 1),
            lim(LICENSE, "non_qualified", "buy_year_rub", BUY_YEAR_KOP / 100.0),
            lim(LICENSE, "qualified", "liquid_only", 0),
            lim(TRANSITION_END, "old_users", "test_required", 1));

    // ---------------------------------------------------------------- заложенные эпизоды (моменты — одни во всех профилях)

    /** fast_in_out: депозит с адреса с меткой риска и сразу — продажи P2P многим; учётка блокируется через двое суток. */
    public static final long[] FAST_IN_OUT_AT = {msk(2026, 4, 14, 15, 10), msk(2026, 9, 16, 13, 40), msk(2027, 2, 17, 16, 5)};
    /** pump_dump на SHIB/USDT: начало эпизода. */
    public static final long[] PUMP_AT = {msk(2026, 1, 21, 20, 0), msk(2026, 7, 8, 21, 0), msk(2027, 4, 22, 20, 30)};
    /** wash_ring: кольцо торгует внутри себя на LINK/BTC — с и до. */
    public static final long[][] WASH = {{msk(2026, 2, 2), msk(2026, 4, 1)}, {msk(2026, 10, 5), msk(2026, 12, 20)}};
    /** limit_breach: покупка сверх годового лимита на стыке года. */
    public static final long BREACH_AT = msk(2026, 12, 31, 23, 52);

    // ---------------------------------------------------------------- комиссии вывода (обычные)

    /** Обычная комиссия вывода по активу (в единицах актива) и минимальная сумма — кратно комиссии. */
    public static long baseWithdrawFee(int asset) {
        return switch (asset) {
            case BTC -> 20_000L;            // 0.0002
            case ETH -> 150_000L;           // 0.0015
            case USDT -> 3_00000000L;       // 3
            case LINK -> 30_000_000L;       // 0.3
            case UNI -> 60_000_000L;        // 0.6
            case SHIB -> 30_000_000L;          // 300 000 (шкала SHIB — 2 знака)
            case AAVE -> 2_000_000L;        // 0.02
            case MKR -> 200_000L;           // 0.002
            default -> 0;
        };
    }

    /** Степени десяти. */
    public static final class Pow {
        public static final long[] TEN = new long[19];

        static {
            TEN[0] = 1;
            for (int i = 1; i < TEN.length; i++) TEN[i] = TEN[i - 1] * 10;
        }

        private Pow() {
        }
    }
}
