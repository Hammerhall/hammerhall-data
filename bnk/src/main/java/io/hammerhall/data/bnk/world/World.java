package io.hammerhall.data.bnk.world;

import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.model.Merchant;
import io.hammerhall.data.bnk.model.Organization;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Справочный мир банка — модель модуля {@code world} для следующих модулей: банки, MCC, точки, работодатели, города,
 * курсы, ключевая ставка. Всё — только чтение; выбор точки, работодателя и города — по {@link Rng} вызывающего
 * (детерминированно: тот же поток — тот же выбор).
 */
public interface World {
    Key<World> KEY = Key.of("bnk.world");

    List<Bank> banks();

    Bank bank(int id);

    /** Банк страны (ISO3) или {@code null}. */
    Bank bankOf(String country);

    /** Валюта без дробной части (JPY, KRW): суммы — кратно 100 сотых. */
    static boolean wholeUnits(String currency) {
        return currency.equals("JPY") || currency.equals("KRW");
    }

    // ---------------------------------------------------------------- MCC

    /**
     * MCC с весами для повседневных покупок жителей страны (Парето: продукты и кафе — часто, ювелирка — редко); без
     * наличных (6011) и авиабилетов (4511, они — из набора авиа). Порядок — по коду.
     */
    Map<String, Double> mccWeights(String country);

    /** Все коды справочника по возрастанию. */
    List<String> mccCodes();

    /** Группа MCC для кешбэка и отчётов: groceries, cafe, transport, travel, … */
    String mccCategory(String mcc);

    /** Доля онлайн-покупок в категории (0 — только офлайн, 1 — только онлайн). */
    double onlineShare(String mcc);

    /**
     * Медианный чек покупки в категории — в сотых валюты страны (у JPY и KRW — кратно 100): ориентир для поведений
     * (рубли × уровень цен страны ÷ курс на начало окна).
     */
    long medianCheck(String country, String mcc);

    // ---------------------------------------------------------------- точки

    /**
     * Точка страны с MCC: с долей {@link #onlineShare} — онлайн; иначе чаще — в городе {@code cityId} (если там такая
     * есть), реже — в любом городе страны. Популярные точки выпадают чаще (Парето). O(1).
     */
    Merchant merchant(String country, String mcc, long cityId, Rng r);

    /** Онлайн-точка страны с MCC (если в категории нет онлайн — любая точка страны с этим MCC). */
    Merchant onlineMerchant(String country, String mcc, Rng r);

    Merchant merchant(long id);

    /** Связанные точки: магазин «Кременъ», кинотеатр «Свартальвхейм», авиакомпания набора авиа. */
    Merchant kremen();

    Merchant cinema();

    Merchant airline();

    /** Веб-магазин игры «Вигрид» (MCC 5816, онлайн). */
    Merchant game();

    /**
     * Точка клуба лиги «Девять миров» ({@code clubs.id} spt-data-v1; MCC 7941): сайт и приложение клуба (онлайн) или
     * касса стадиона (в городе клуба).
     */
    Merchant club(int clubId, boolean boxOffice);

    /** Точка «Вигрида» или клуба лиги — в ней платят только связанные платежи игры и лиги. */
    boolean gameOrClub(long merchantId);

    /** Банкомат своего банка (MCC 6011) — в городе клиента, если там есть, иначе любой банкомат банка. */
    Merchant atm(int bankId, long cityId, Rng r);

    // ---------------------------------------------------------------- организации

    /** Работодатель в стране — чаще в городе {@code cityId}; крупные встречаются чаще. */
    Organization employer(String country, long cityId, Rng r);

    Organization organization(long id);

    // ---------------------------------------------------------------- города «Мира»

    /** Город «Мира» страны (ISO3), чаще — крупный (по населению). */
    long city(String country, Rng r);

    /** Пояс города «Мира» (IANA) или {@code null}, если город не из стран банков. */
    String zone(long cityId);

    /** Страна города «Мира» (ISO3) или {@code null}. */
    String cityCountry(long cityId);

    // ---------------------------------------------------------------- деньги

    /** Рублей за единицу валюты на дату (RUB — 1); ровно то значение, что в {@code fx_rates} (6 знаков). */
    double rubPer(String currency, LocalDate day);

    /**
     * Пересчёт суммы в сотых между валютами по курсу дня: {@code round(minor × rubPer(from) ÷ rubPer(to))}, у JPY и KRW
     * — до целых. Та же формула в SQL: {@code round(amount * f.rub_per_unit / t.rub_per_unit, 2)}.
     */
    default long convert(long minor, String from, String to, LocalDate day) {
        if (from.equals(to)) return minor;
        double v = minor * rubPer(from, day) / rubPer(to, day);
        if (wholeUnits(to)) return Math.round(v / 100.0) * 100;
        return Math.round(v);
    }

    /** Ключевая ставка Банка России, действующая в этот день, в процентах. */
    double keyRate(LocalDate day);
}
