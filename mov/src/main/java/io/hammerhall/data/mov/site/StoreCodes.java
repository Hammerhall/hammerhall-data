package io.hammerhall.data.mov.site;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Коды активации «Свартальвхейма», выданные магазином «Кременъ» (вход набора — выпуск {@code sto-data-v1}): код,
 * откуда он (приставка, подарочная карта, акция магазина), месяцев подписки, когда выдан, до какого момента его можно
 * активировать, погашен ли возвратом товара, — и покупатель: пол, год рождения, клиент-организация и город. Город
 * покупателя — город World цепочкой магазина: {@code sto.cities.airport_code} → {@code air.airports.city_id}; у посёлков,
 * которых нет в справочнике городов кинотеатра, — ближайший город справочника ({@link Code#cityByAirport} — {@code false}).
 * Читает вход {@code io.hammerhall.data.mov.source.StoreSource}; в тестах — выдуманные коды.
 */
public final class StoreCodes {
    public static final byte BOX = 0, GIFT_CARD = 1, PROMO_GIFT = 2;
    /** Значения {@code activation_codes.kind} «Кременъ» — по порядку {@link #BOX}, {@link #GIFT_CARD}, {@link #PROMO_GIFT}. */
    public static final String[] KINDS = {"box", "gift_card", "promo_gift"};

    /**
     * Код магазина.
     *
     * @param id            {@code activation_codes.id}
     * @param code          код {@code XXXX-XXXX-XXXX-XXXX}
     * @param kind          {@link #BOX}, {@link #GIFT_CARD} или {@link #PROMO_GIFT}
     * @param months        месяцев подписки «Стандарт»
     * @param issued        выдан (секунды Unix)
     * @param validTo       активировать до (исключая)
     * @param cancelled     погашен возвратом товара или {@code -1}
     * @param gender        пол покупателя: 1 — женский, 0 — мужской
     * @param birthYear     год рождения покупателя
     * @param b2b           покупатель — организация
     * @param city          город покупателя — id города World из справочника кинотеатра
     * @param cityByAirport город — ровно город аэропорта города магазина (иначе — ближайший город справочника)
     */
    public record Code(int id, String code, int order, int customer, byte kind, int months, long issued, long validTo,
                       long cancelled, byte gender, short birthYear, boolean b2b, int city, boolean cityByAirport) {
    }

    /** Без кодов (наборы без входа «Кременъ», тесты синтетики без кодов). */
    public static final StoreCodes NONE = new StoreCodes(List.of());

    private final List<Code> codes;
    private final Set<String> all;

    /** @param codes коды по возрастанию {@code id} */
    public StoreCodes(List<Code> codes) {
        this.codes = List.copyOf(codes);
        this.all = new HashSet<>();
        for (Code c : codes) all.add(c.code());
    }

    public List<Code> codes() {
        return codes;
    }

    /** Есть ли такой код у магазина (неудачная попытка «нет такого кода» — набран код, которого нет). */
    public boolean exists(String code) {
        return all.contains(code);
    }

    public static byte kindIndex(String kind) {
        for (byte i = 0; i < KINDS.length; i++) if (KINDS[i].equals(kind)) return i;
        throw new IllegalArgumentException("вид кода «" + kind + "»");
    }
}
