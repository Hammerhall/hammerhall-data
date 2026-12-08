package io.hammerhall.data.crp.people;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Пользователь биржи — план жизни на всё окно (регистрация, проверки, тест, квалификация, блокировка) и роль. */
public final class User {
    public enum Kind {
        PERSON("person"), MERCHANT("merchant"), MARKET_MAKER("market_maker"), ALGO("algo");

        public final String code;

        Kind(String code) {
            this.code = code;
        }
    }

    /** Скрытая модель поведения. */
    public enum Segment {NONE, HOLDER, DCA, TRADER, P2P_ONLY, WHALE, MERCHANT, MM, ALGO}

    public int idx;
    public long id;
    public final Kind kind;
    public Segment seg;
    public String last, first, middle, org, sex;
    public LocalDate birth;
    public Long cityId;
    public long registeredAt;
    /** Одобрены ступени L1 и L2 (момент) или {@code 0}. */
    public long l1At, l2At;
    public long testAt;
    public LocalDate qualifiedFrom;
    public long blockedAt;
    public String blockReason;
    /** Клиент «Драупнира» (id в банке) или 0. */
    public long bankClientId;
    /** Персона мерчанта (индекс) или −1. */
    public int persona = -1;
    /** Индекс маркетмейкера или алгоритма среди партнёров или −1. */
    public int partner = -1;
    /** Интенсивность: множитель числа действий. */
    public double activity = 1;
    /** Ключ сущности для случайности: стабилен между профилями. */
    public long key;
    /** Роли заложенного (коды Planted), если есть. */
    public final List<String> planted = new ArrayList<>(1);
    public final List<Detail> details = new ArrayList<>(2);
    /** Отправная точка своих людей: чей «двойник» (limit_split) — индекс основной учётки или −1. */
    public int twinOf = -1;

    public User(Kind kind) {
        this.kind = kind;
    }

    public boolean person() {
        return kind == Kind.PERSON;
    }

    public boolean partnerAccount() {
        return kind == Kind.MARKET_MAKER || kind == Kind.ALGO;
    }

    /** Может торговать и выводить в момент {@code t}: проверка L1 пройдена, не заблокирован. */
    public boolean active(long t) {
        return l1At > 0 && t >= l1At && (blockedAt == 0 || t < blockedAt);
    }

    public boolean qualified(LocalDate d) {
        return qualifiedFrom != null && !qualifiedFrom.isAfter(d);
    }

    public boolean has(String code) {
        return planted.contains(code);
    }

    /** «Имя Ф.» — держатель реквизитов. */
    public String holder() {
        return first + " " + last.charAt(0) + ".";
    }

    /**
     * Реквизиты: банк (название), валюта счёта (RUB — российские банки; USD и EUR — банки мира), маска счёта, держатель,
     * добавлены, удалены; у «Драупнира» — счёт банка.
     */
    public static final class Detail {
        public long id;
        public final User user;
        public final String bank;
        public final String currency;
        public final String mask;
        public final String holder;
        public final long addedAt;
        public long removedAt;
        public final long bankAccountId;

        public Detail(User user, String bank, String mask, String holder, long addedAt, long bankAccountId) {
            this(user, bank, "RUB", mask, holder, addedAt, bankAccountId);
        }

        public Detail(User user, String bank, String currency, String mask, String holder, long addedAt, long bankAccountId) {
            this.user = user;
            this.bank = bank;
            this.currency = currency;
            this.mask = mask;
            this.holder = holder;
            this.addedAt = addedAt;
            this.bankAccountId = bankAccountId;
        }

        public boolean rub() {
            return currency.equals("RUB");
        }

        public boolean live(long t) {
            return t >= addedAt && (removedAt == 0 || t < removedAt);
        }
    }
}
