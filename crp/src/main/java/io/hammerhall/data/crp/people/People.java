package io.hammerhall.data.crp.people;

import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.crp.CrpInputs;

import java.util.ArrayList;
import java.util.List;

/** Люди биржи для следующих модулей: пользователи по id, связанные с банком сделки P2P, заложенные группы. */
public final class People {
    public static final Key<People> KEY = Key.of("crp.people");

    /** Связанная с банком сделка P2P: перевод банка → сделка биржи. */
    public enum LinkKind {BUY, SELL, CB_BASE, DROPPER}

    /**
     * Связанная сделка: {@code taker} — откликнувшийся (клиент «Драупнира» или заложенный покупатель), {@code merchant}
     * — мерчант; реквизиты покупателя и продавца монеты.
     */
    public record Linked(LinkKind kind, CrpInputs.Transfer t, User taker, User merchant, User.Detail buyerDetail,
                         User.Detail sellerDetail) {
    }

    public final List<User> users;
    public final List<Linked> linked;
    public final List<User> makers = new ArrayList<>();
    public final List<User> algos = new ArrayList<>();
    public final List<User> merchants = new ArrayList<>();
    /** Заложенные группы: кольца, «накачка», двойники, дробление пополнений, быстрый вывод. */
    public final List<List<User>> washRings = new ArrayList<>();
    public final List<List<User>> pumpGroups = new ArrayList<>();
    public final List<User> structuring = new ArrayList<>();
    public final List<User> fastInOut = new ArrayList<>();
    public final List<User> limitBreach = new ArrayList<>();
    public User reorgUser;
    public User spoofer;

    public People(List<User> users, List<Linked> linked) {
        this.users = users;
        this.linked = linked;
    }

    public User byId(long id) {
        return users.get((int) id - 1);
    }
}
