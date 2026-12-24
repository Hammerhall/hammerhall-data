package io.hammerhall.data.spt.slice;

import io.hammerhall.data.core.slice.SliceRule;

import java.util.Map;

/** Особые случаи среза мира набора {@code spt} ({@code spt/slice-roles.csv}); генератор их не зовёт. */
public final class SliceRules implements io.hammerhall.data.core.slice.SliceRules {
    @Override
    public Map<String, SliceRule> rules() {
        return Map.of(OrderUnit.NAME, new OrderUnit());
    }
}
