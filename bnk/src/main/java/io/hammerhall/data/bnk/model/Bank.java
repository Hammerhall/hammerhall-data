package io.hammerhall.data.bnk.model;

import java.util.List;

/**
 * Банк набора: один из четырнадцати (свой — «Драупнир», и по одному на тринадцать стран).
 *
 * @param id           1…14, «Драупнир» — 1
 * @param country      страна — ISO 3166-1 alpha-3, как {@code countries.code} «Мира»
 * @param currency     валюта счетов — ISO 4217
 * @param schemes      платёжные системы карт банка, первая — основная
 * @param domesticRail перевод внутри страны: {@code sbp}, {@code faster_payments}, {@code sepa_instant}, {@code ach}, …
 */
public record Bank(int id, String code, String name, String country, String currency, List<String> schemes,
                   String domesticRail, String zone) {
    public boolean home() {
        return id == 1;
    }
}
