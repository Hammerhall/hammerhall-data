package io.hammerhall.data.core.slice;

import java.util.Map;

/**
 * Особые случаи набора кодом: класс {@code io.hammerhall.data.<код>.slice.SliceRules} в модуле набора, с открытым
 * конструктором без параметров. Генератор набора его не зовёт — файлы выпуска не меняются. Таблица с ролью
 * {@link Role#RULE} в файле ролей называет правило по имени ({@code rule}).
 */
public interface SliceRules {
    /** Имя класса правил набора {@code code}. */
    static String className(String code) {
        return "io.hammerhall.data." + code + ".slice.SliceRules";
    }

    /** Правила по имени. */
    Map<String, SliceRule> rules();
}
