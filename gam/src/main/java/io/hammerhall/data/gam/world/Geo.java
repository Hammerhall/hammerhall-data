package io.hammerhall.data.gam.world;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * География игроков (умолчание спецификации, кодами, без объяснений): страны с долями, валюта цены и язык клиента.
 * Доли групп: 55 / 12 / 12 / 8 / 7 / 6.
 */
public final class Geo {
    private Geo() {
    }

    /** Страна игрока: доля (из 100), валюта, язык по умолчанию, доля говорящих по-русски. */
    public record Country(String code, double share, String currency, String language, double russian) {
    }

    public static final Map<String, Country> COUNTRIES = new LinkedHashMap<>();

    private static void c(String code, double share, String cur, String lang, double ru) {
        COUNTRIES.put(code, new Country(code, share, cur, lang, ru));
    }

    static {
        c("RUS", 55, "RUB", "ru", 1);
        c("KAZ", 4.2, "KZT", "ru", 0.8); c("BLR", 2.4, "BYN", "ru", 0.95); c("UZB", 2.0, "UZS", "uz", 0.5);
        c("ARM", 0.9, "AMD", "hy", 0.5); c("KGZ", 0.7, "USD", "ru", 0.8); c("AZE", 0.8, "USD", "az", 0.4);
        c("TJK", 0.4, "USD", "ru", 0.6); c("MDA", 0.3, "USD", "ro", 0.4); c("GEO", 0.3, "USD", "ka", 0.3);
        c("DEU", 2.6, "EUR", "de", 0.1); c("POL", 1.6, "EUR", "pl", 0.05); c("GBR", 1.4, "GBP", "en", 0.03);
        c("FRA", 1.1, "EUR", "fr", 0.03); c("SWE", 0.8, "SEK", "sv", 0.03); c("FIN", 0.6, "EUR", "fi", 0.05);
        c("NLD", 0.6, "EUR", "nl", 0.02); c("ITA", 0.7, "EUR", "it", 0.02); c("ESP", 0.7, "EUR", "es", 0.02);
        c("CZE", 0.5, "EUR", "cs", 0.05); c("LVA", 0.3, "EUR", "lv", 0.4); c("LTU", 0.3, "EUR", "lt", 0.2);
        c("EST", 0.2, "EUR", "et", 0.3); c("NOR", 0.3, "EUR", "no", 0.02); c("SRB", 0.3, "EUR", "sr", 0.05);
        c("USA", 3.8, "USD", "en", 0.03); c("CAN", 0.8, "USD", "en", 0.03); c("BRA", 2.0, "BRL", "pt", 0);
        c("MEX", 0.6, "USD", "es", 0); c("ARG", 0.5, "USD", "es", 0); c("CHL", 0.3, "USD", "es", 0);
        c("IND", 1.4, "USD", "en", 0); c("IDN", 1.0, "USD", "id", 0); c("PHL", 0.9, "USD", "en", 0);
        c("THA", 0.8, "USD", "th", 0); c("VNM", 0.8, "USD", "vi", 0); c("MYS", 0.6, "USD", "ms", 0);
        c("SGP", 0.4, "USD", "en", 0); c("KOR", 0.5, "USD", "ko", 0); c("JPN", 0.6, "USD", "ja", 0);
        c("TUR", 3.4, "TRY", "tr", 0.02); c("ARE", 0.8, "AED", "ar", 0.05); c("SAU", 0.8, "AED", "ar", 0);
        c("ISR", 0.4, "USD", "he", 0.15); c("QAT", 0.2, "AED", "ar", 0); c("KWT", 0.2, "AED", "ar", 0);
        c("JOR", 0.2, "AED", "ar", 0);
    }

    /** Валюта цены страны (вне списка — доллары). */
    public static String currency(String country) {
        Country c = COUNTRIES.get(country);
        return c == null ? "USD" : c.currency();
    }

    /** Порог населения города игрока (и справочника задержек). */
    public static final long CITY_MIN_POPULATION = 10_000;
}
