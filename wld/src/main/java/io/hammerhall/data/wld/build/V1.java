package io.hammerhall.data.wld.build;

import io.hammerhall.data.core.gen.Profile;

import java.util.Map;

/**
 * Пять таблиц {@code wld-data-v1} выпуска {@code wld-gen 0.1.0} (снимок {@code wld-source-20261123}): строк и
 * {@code sha256_tsv} по профилям — из манифестов выпуска. Их читают другие наборы (по {@code sha256_tsv} в паспорте),
 * поэтому содержимое не меняется ни на байт: сборка из того же снимка с другой суммой — ошибка.
 */
public final class V1 {
    private V1() {
    }

    /** Строк и sha256 разжатого TSV таблицы. */
    public record Sum(long rows, String sha256Tsv) {
    }

    private static final Sum COUNTRIES = new Sum(244, "d1092f7e875d2cc9146b212529e36a242ed770a8bcbf72d7481832682419c1d1");
    private static final Sum LANGUAGES = new Sum(1607, "bc160975fb58dd26ec03c19755ce8162076be4901fa0dd2fc4e969f0b1846eee");
    private static final Sum BORDERS = new Sum(624, "fc72884c37656b86cf6db3a43293072408ba46f0f88ee2e317dbf942947762e4");
    private static final Sum YEARS = new Sum(14058, "ef2fd80450815ae7599ac7cf75848ef2f2446bfe23ad1e438291afcf67875b5e");

    /** Профиль → таблица → сумма. */
    public static final Map<Profile, Map<String, Sum>> SUMS = Map.of(
            Profile.SMALL, Map.of("countries", COUNTRIES, "cities", new Sum(5891,
                            "3c1c2e0a7a177c72a7ef51ba0f9cf3b3214a0f3f89f4c3a8d0761893ac001478"),
                    "country_languages", LANGUAGES, "country_borders", BORDERS, "country_years", YEARS),
            Profile.MEDIUM, Map.of("countries", COUNTRIES, "cities", new Sum(31623,
                            "cc3af5e1e4eae423e023352308049cc7d939dff0e4fe0f2cf7149bc0983ecd58"),
                    "country_languages", LANGUAGES, "country_borders", BORDERS, "country_years", YEARS),
            Profile.FULL, Map.of("countries", COUNTRIES, "cities", new Sum(138355,
                            "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f"),
                    "country_languages", LANGUAGES, "country_borders", BORDERS, "country_years", YEARS));
}
