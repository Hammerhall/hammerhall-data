package io.hammerhall.data.bnk.model;

/**
 * Торговая точка: выдуманная или одна из трёх связанных («Кременъ», «Свартальвхейм», авиакомпания PG).
 *
 * @param cityId город «Мира» или 0 — онлайн
 */
public record Merchant(long id, String name, String mcc, String country, long cityId, boolean online) {
}
