package io.hammerhall.data.bnk.life;

/**
 * Поведение клиента: без состояния между клиентами, случайность — только {@link ClientLife#rng}. Две фазы: {@link #open}
 * — счета и карты (их id выдаются в проходе 0, до событий), {@link #plan} — события всей жизни клиента в окне.
 */
public interface Behavior {
    String name();

    /**
     * Таблицы, которые пишет поведение (шаг 2: выписки, графики, проверки антифрода): описаны в схеме набора, строки —
     * через {@link Exec.View#row} в динамических событиях, id — {@link Exec.View#nextId}. Порядок выдачи — по id.
     */
    default java.util.List<String> tables() {
        return java.util.List.of();
    }

    default void open(ClientLife c, Plan p) {
    }

    /**
     * Самопроверки поведения после модуля: свои инварианты, накопленные в проходе 2, или по файлам выпуска (они уже
     * записаны — {@code ctx.config().out()}).
     */
    default void check(io.hammerhall.data.core.gen.GenContext ctx, io.hammerhall.data.core.check.CheckReport report) {
    }

    void plan(ClientLife c, Plan p);
}
