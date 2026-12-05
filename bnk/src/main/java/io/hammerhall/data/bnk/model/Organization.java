package io.hammerhall.data.bnk.model;

/** Организация-контрагент: работодатель (зарплата) или плательщик прочих поступлений; бизнес-счетов нет. */
public record Organization(long id, String name, String country, long cityId, String industry) {
}
