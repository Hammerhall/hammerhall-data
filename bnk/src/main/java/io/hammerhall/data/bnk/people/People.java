package io.hammerhall.data.bnk.people;

import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.core.gen.Key;

import java.util.List;

/** Клиенты всех банков профиля по возрастанию id — модель модуля {@code people}. */
public record People(List<Client> clients) {
    public static final Key<People> KEY = Key.of("bnk.people");
}
