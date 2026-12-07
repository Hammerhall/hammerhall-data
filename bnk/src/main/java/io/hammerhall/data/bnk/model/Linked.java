package io.hammerhall.data.bnk.model;

/**
 * Платёж другого набора, который должен оказаться в банке: оплата заказа «Кременъ», оплата подписки или проката
 * Movie, оплата брони авиа, покупка в веб-магазине игры «Вигрид», заказ билетов или абонементов лиги «Девять миров»;
 * возврат денег.
 *
 * @param source    {@code store}, {@code movie}, {@code air}, {@code game}, {@code sport}
 * @param kind      {@code pay} — оплата (картой — операция, по СБП — C2B-перевод), {@code refund} — возврат,
 *                  {@code reversal} — отмена удержания, {@code chargeback} — оспаривание плательщиком (в банке —
 *                  возврат на карту)
 * @param method    {@code card} / {@code sbp}
 * @param ok        оплата прошла (у неудачной — отклонённая операция)
 * @param at        момент источника, секунды UTC
 * @param amountRub сумма источника в копейках (все связанные платежи — в рублях)
 * @param reference ключ в источнике: номер заказа, id платежа, номер брони, номер покупки {@code VG-…}, номер заказа
 *                  билетов
 * @param club      клуб лиги ({@code clubs.id} spt-data-v1) — точка оплаты у {@code sport}; у остальных — 0
 * @param boxOffice у {@code sport}: оплата в кассе стадиона (иначе — сайт или приложение клуба)
 */
public record Linked(String source, String kind, String method, boolean ok, long at, long amountRub, String reference,
                     int club, boolean boxOffice) {
    /** Платёж источника с одной точкой в банке («Кременъ», Movie, авиа, «Вигрид»). */
    public Linked(String source, String kind, String method, boolean ok, long at, long amountRub, String reference) {
        this(source, kind, method, ok, at, amountRub, reference, 0, false);
    }
}
