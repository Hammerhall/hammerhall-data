package io.hammerhall.data.hld.book;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Валюты книги (у строк — номер в списке). */
public final class Currencies {
    private Currencies() {
    }

    public static final List<String> ALL = List.of("RUB", "USD", "EUR", "CNY", "GBP", "KZT", "AED", "BRL", "TRY", "BYN", "UZS",
            "AMD", "SEK", "BTC", "ETH", "USDT", "LINK", "UNI", "SHIB", "MKR", "AAVE");
    private static final Map<String, Integer> IDX = new HashMap<>();

    static {
        for (int i = 0; i < ALL.size(); i++) IDX.put(ALL.get(i), i);
    }

    public static int index(String code) {
        Integer i = IDX.get(code);
        if (i == null) throw new IllegalArgumentException("нет валюты " + code);
        return i;
    }

    public static String code(int i) {
        return ALL.get(i);
    }

    /** 1 единица в стомиллионных. */
    public static final long NANO = 100_000_000L;
}
