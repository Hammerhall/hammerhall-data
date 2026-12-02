package io.hammerhall.data.bnk;

import java.util.List;

final class BankCatalog {
    record Bank(int id, String country, String name, String currency) {
    }

    static final Bank DRAUPNIR = new Bank(1, "RU", "Драупнир", "RUB");

    // Идентификаторы закреплены независимо от порядка отображения справочника.
    static final List<Bank> BANKS = List.of(
            DRAUPNIR,
            new Bank(2, "US", "Gungnir Bank", "USD"),
            new Bank(3, "GB", "Andvari Bank", "GBP"),
            new Bank(4, "DE", "Brisingamen Bank", "EUR"),
            new Bank(5, "FR", "Banque Skidbladnir", "EUR"),
            new Bank(6, "IT", "Banca Gjallar", "EUR"),
            new Bank(7, "ES", "Banco Hringhorni", "EUR"),
            new Bank(8, "BR", "Banco Megingjord", "BRL"),
            new Bank(9, "CN", "Gullinbursti Bank", "CNY"),
            new Bank(10, "IN", "Svalinn Bank", "INR"),
            new Bank(11, "JP", "Gleipnir Bank", "JPY"),
            new Bank(12, "KR", "Hofund Bank", "KRW"),
            new Bank(13, "TR", "Sessrumnir Bank", "TRY"),
            new Bank(14, "AE", "Valaskjalf Bank", "AED")
    );

    private BankCatalog() {
    }
}
