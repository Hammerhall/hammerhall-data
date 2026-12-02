package io.hammerhall.data.bnk;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class BankCatalog {
    record Bank(int id, String country, String name, BankCurrency currency, String cardNetwork) {
    }

    static final Bank DRAUPNIR = new Bank(1, "RU", "Драупнир", BankCurrency.RUB, "MIR");

    // Идентификаторы закреплены независимо от порядка отображения справочника.
    static final List<Bank> BANKS = List.of(
            DRAUPNIR,
            new Bank(2, "US", "Gungnir Bank", BankCurrency.USD, "Visa"),
            new Bank(3, "GB", "Andvari Bank", BankCurrency.GBP, "Mastercard"),
            new Bank(4, "DE", "Brisingamen Bank", BankCurrency.EUR, "Mastercard"),
            new Bank(5, "FR", "Banque Skidbladnir", BankCurrency.EUR, "Mastercard"),
            new Bank(6, "IT", "Banca Gjallar", BankCurrency.EUR, "Mastercard"),
            new Bank(7, "ES", "Banco Hringhorni", BankCurrency.EUR, "Mastercard"),
            new Bank(8, "BR", "Banco Megingjord", BankCurrency.BRL, "Visa"),
            new Bank(9, "CN", "Gullinbursti Bank", BankCurrency.CNY, "UnionPay"),
            new Bank(10, "IN", "Svalinn Bank", BankCurrency.INR, "Visa"),
            new Bank(11, "JP", "Gleipnir Bank", BankCurrency.JPY, "Visa"),
            new Bank(12, "KR", "Hofund Bank", BankCurrency.KRW, "Mastercard"),
            new Bank(13, "TR", "Sessrumnir Bank", BankCurrency.TRY, "Visa"),
            new Bank(14, "AE", "Valaskjalf Bank", BankCurrency.AED, "Visa")
    );

    static List<Map<String, Object>> rows() {
        return BANKS.stream().<Map<String, Object>>map(bank -> new TreeMap<>(Map.of(
                "id", bank.id(), "country", bank.country(), "name", bank.name(), "currency", bank.currency().name()))).toList();
    }

    static Bank forCountry(String country) {
        return BANKS.stream().filter(bank -> bank.country().equals(country)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Для страны плательщика нет банка: " + country));
    }

    private BankCatalog() {
    }
}
