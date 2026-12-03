package org.ihtsdo.buildcloud.core.entity;

import java.util.function.Function;

/**
 * Reports stored before and after the Jackson 3 upgrade use either an enum name
 * ({@code PASS}) or its display text ({@code Pass}).
 */
final class StoredCheckState {

    private StoredCheckState() {
    }

    static <E extends Enum<E>> E fromJson(String raw, E[] values, Function<E, String> displayText, String kind) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        for (E state : values) {
            if (state.name().equalsIgnoreCase(value) || displayText.apply(state).equalsIgnoreCase(value)) {
                return state;
            }
        }
        throw new IllegalArgumentException("Unknown " + kind + " state: " + raw);
    }
}
