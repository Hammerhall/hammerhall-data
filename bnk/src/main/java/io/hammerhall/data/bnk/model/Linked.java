package io.hammerhall.data.bnk.model;

/**
 * Платёж другого набора, который должен оказаться в банке: оплата заказа «Кременъ», оплата подписки или проката
 * Movie, оплата брони авиа; возврат денег.
 *
 * @param source    {@code store}, {@code movie}, {@code air}
 * @param kind      {@code pay} — оплата (картой — операция, по СБП — C2B-перевод), {@code refund} — возврат
 * @param method    {@code card} / {@code sbp}
 * @param ok        оплата прошла (у неудачной — отклонённая операция)
 * @param at        момент источника, секунды UTC
 * @param amountRub сумма источника в копейках (все три набора — в рублях)
 * @param reference ключ в источнике: номер заказа, id платежа, номер брони
 */
public record Linked(String source, String kind, String method, boolean ok, long at, long amountRub, String reference) {
}
