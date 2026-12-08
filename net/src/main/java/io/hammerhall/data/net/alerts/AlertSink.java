package io.hammerhall.data.net.alerts;

import io.hammerhall.data.core.gen.Key;

import java.util.ArrayList;
import java.util.List;

/** Срабатывания правил, собранные модулями, считающими ряды (сервисы, узлы, опрос); пишет их модуль {@code response}. */
public final class AlertSink {
    public static final Key<AlertSink> KEY = Key.of("net.alerts");

    /**
     * Тревога: правило и на чём (сервис, узел, точка опроса, сертификат), загорелась и погасла (NULL — горит на «сейчас»),
     * худшее значение. Тревоги узлов — у всех узлов в каждом профиле (профиль решает только, чьи ряды писать).
     */
    public record Alert(int rule, Integer service, Integer host, Integer site, Integer cert, long started, Long ended,
                        double peak) {
    }

    public final List<Alert> alerts = new ArrayList<>();

    public synchronized void add(Alert a) {
        alerts.add(a);
    }
}
