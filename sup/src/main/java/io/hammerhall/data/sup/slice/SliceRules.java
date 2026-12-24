package io.hammerhall.data.sup.slice;

import io.hammerhall.data.core.slice.SliceRule;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Особые случаи «Фенсалира» в срезе мира (файл ролей {@code sup/slice-roles.csv}, роль {@code rule}). Генератор набора
 * этот класс не зовёт — файлы выпуска не меняются.
 *
 * <ul>
 *   <li>{@link SupTickets} — заявки: по записи автора; спам — жребием отбора профилей генератора; проблемы
 *       «Хвергельмира» — целиком;</li>
 *   <li>{@link InboundEvents} — события соседей: по заявке; без заявки — по строке соседа;</li>
 *   <li>{@link AgentStatesWindow} — состояния операторов: окном {@code small}, по смене.</li>
 * </ul>
 */
public final class SliceRules implements io.hammerhall.data.core.slice.SliceRules {
    @Override
    public Map<String, SliceRule> rules() {
        Map<String, SliceRule> m = new LinkedHashMap<>();
        m.put(SupTickets.NAME, new SupTickets());
        m.put(InboundEvents.NAME, new InboundEvents());
        m.put(AgentStatesWindow.NAME, new AgentStatesWindow());
        return m;
    }
}
