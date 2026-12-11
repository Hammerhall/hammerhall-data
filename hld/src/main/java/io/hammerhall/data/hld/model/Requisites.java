package io.hammerhall.data.hld.model;

/**
 * Реквизиты — заведомо ненастоящие. ИНН, КПП, ОГРН — с кодом региона и инспекции {@code 00} и неверной контрольной
 * цифрой; БИК — {@code 00} вместо {@code 04}; счёт — 20 цифр с {@code 4266374255} внутри («HAMMERHALL» на телефонной
 * клавиатуре) и неверным ключом. Проверки настоящих контрольных сумм — здесь же: самопроверка выпуска требует, чтобы
 * ни одно значение их не прошло.
 */
public final class Requisites {
    private Requisites() {
    }

    public static final String MARKER = "4266374255";

    private static int digit(String s, int i) {
        return s.charAt(i) - '0';
    }

    // ---------------------------------------------------------------- настоящие проверки

    /** ИНН юрлица (10 цифр) проходит настоящую проверку контрольной цифры. */
    public static boolean innValid10(String s) {
        if (s == null || !s.matches("\\d{10}")) return false;
        int[] w = {2, 4, 10, 3, 5, 9, 4, 6, 8};
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += w[i] * digit(s, i);
        return (sum % 11) % 10 == digit(s, 9);
    }

    /** ИНН физлица или ИП (12 цифр). */
    public static boolean innValid12(String s) {
        if (s == null || !s.matches("\\d{12}")) return false;
        int[] w1 = {7, 2, 4, 10, 3, 5, 9, 4, 6, 8}, w2 = {3, 7, 2, 4, 10, 3, 5, 9, 4, 6, 8};
        int a = 0, b = 0;
        for (int i = 0; i < 10; i++) a += w1[i] * digit(s, i);
        for (int i = 0; i < 11; i++) b += w2[i] * digit(s, i);
        return (a % 11) % 10 == digit(s, 10) && (b % 11) % 10 == digit(s, 11);
    }

    /** Код региона ИНН, КПП, ОГРН — настоящий (01 … 99, без 00). */
    public static boolean regionReal(String code2) {
        return !code2.equals("00");
    }

    /** ОГРН (13) или ОГРНИП (15) проходит проверку контрольной цифры. */
    public static boolean ogrnValid(String s) {
        if (s == null) return false;
        if (s.matches("\\d{13}")) {
            long n = Long.parseLong(s.substring(0, 12));
            return (n % 11) % 10 == digit(s, 12);
        }
        if (s.matches("\\d{15}")) {
            long n = Long.parseLong(s.substring(0, 14));
            return (n % 13) % 10 == digit(s, 14);
        }
        return false;
    }

    /** БИК — российский (начинается с 04). */
    public static boolean bikReal(String bik) {
        return bik != null && bik.matches("04\\d{7}");
    }

    /** Ключ счёта проходит проверку с БИК (весовые 7, 1, 3 по 3 последним цифрам БИК и 20 цифрам счёта). */
    public static boolean accountValid(String bik, String account) {
        if (bik == null || account == null || !bik.matches("\\d{9}") || !account.matches("\\d{20}")) return false;
        String s = bik.substring(6) + account;
        int[] w = {7, 1, 3};
        int sum = 0;
        for (int i = 0; i < 23; i++) sum += (digit(s, i) * w[i % 3]) % 10;
        return sum % 10 == 0;
    }

    /** Ничего не проходит (для самопроверки): ИНН, ОГРН, КПП, БИК, счёт. */
    public static boolean anyReal(String inn, String kpp, String ogrn, String bik, String account) {
        if (inn != null && ((inn.length() == 10 && innValid10(inn)) || (inn.length() == 12 && innValid12(inn))
                || regionReal(inn.substring(0, 2)))) return true;
        if (kpp != null && regionReal(kpp.substring(0, 2))) return true;
        if (ogrn != null && (ogrnValid(ogrn) || regionReal(ogrn.substring(3, 5)))) return true;
        if (bik != null && bikReal(bik)) return true;
        return account != null && (accountValid(bik, account) || !account.contains(MARKER));
    }

    // ---------------------------------------------------------------- порождение

    /** ИНН юрлица: «00» + «00» + 5 цифр номера + неверная контрольная цифра. */
    public static String inn10(long n) {
        String base = "0000" + String.format("%05d", n % 100_000);
        int[] w = {2, 4, 10, 3, 5, 9, 4, 6, 8};
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += w[i] * digit(base, i);
        int good = (sum % 11) % 10;
        return base + ((good + 1 + (int) (n % 9)) % 10);
    }

    /** ИНН ИП: «0000» + 6 цифр + две контрольные, вторая неверна. */
    public static String inn12(long n) {
        String base = "0000" + String.format("%06d", n % 1_000_000);
        int[] w1 = {7, 2, 4, 10, 3, 5, 9, 4, 6, 8}, w2 = {3, 7, 2, 4, 10, 3, 5, 9, 4, 6, 8};
        int a = 0;
        for (int i = 0; i < 10; i++) a += w1[i] * digit(base, i);
        String b11 = base + ((a % 11) % 10);
        int b = 0;
        for (int i = 0; i < 11; i++) b += w2[i] * digit(b11, i);
        int good = (b % 11) % 10;
        return b11 + ((good + 3) % 10);
    }

    /** КПП: инспекция 0000, причина 01, номер. */
    public static String kpp(long n) {
        return "000001" + String.format("%03d", 1 + n % 999);
    }

    /** ОГРН: 1 + год (2 цифры) + регион 00 + 7 цифр + неверная контрольная. */
    public static String ogrn(int year, long n) {
        String base = "1" + String.format("%02d", year % 100) + "00" + String.format("%07d", n % 10_000_000);
        int good = (int) ((Long.parseLong(base) % 11) % 10);
        return base + ((good + 4) % 10);
    }

    /** ОГРНИП: 3 + год + регион 00 + 9 цифр + неверная контрольная. */
    public static String ogrnip(int year, long n) {
        String base = "3" + String.format("%02d", year % 100) + "00" + String.format("%09d", n % 1_000_000_000);
        int good = (int) ((Long.parseLong(base) % 13) % 10);
        return base + ((good + 5) % 10);
    }

    /** БИК: «00» + 2 цифры региона-отделения + 2 банка + 3 филиала. */
    public static String bik(int bank, int branch) {
        return "00" + String.format("%02d", 45 + branch % 50) + String.format("%02d", bank % 100) + String.format("%03d", 100 + branch % 900);
    }

    /**
     * Счёт: 5 цифр балансового счёта, 3 — валюты, ключ (неверный), затем {@code 4266374255} и одна цифра; если
     * номер с ключом случайно сошёлся — ключ сдвигается.
     */
    public static String account(String bik, String balance, String currency, int seq) {
        String cur = switch (currency) {
            case "RUB" -> "810";
            case "USD" -> "840";
            case "EUR" -> "978";
            case "CNY" -> "156";
            default -> throw new IllegalArgumentException(currency);
        };
        String tail = MARKER + (seq % 10);
        for (int k = 0; k < 10; k++) {
            String a = balance + cur + k + tail;
            if (!accountValid(bik, a)) return a;
        }
        throw new IllegalStateException("ключ счёта");
    }
}
