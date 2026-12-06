package dev.affonso.foundryapparatus.core.integration.viewer;

import dev.affonso.foundryapparatus.core.api.Identifier;

/**
 * The translation keys viewers use for logic vocabulary ({@code foundry_apparatus.logic.<kind>.<path>} for built-in ids,
 * {@code <namespace>.logic.<kind>.<path>} for an addon's). A viewer falls back to the raw id when a key is missing.
 */
public final class LogicLabels {

    public enum Kind { TRIGGER, CONDITION, ACTION }

    private LogicLabels() {
    }

    public static String key(Kind kind, Identifier id) {
        return id.namespace() + ".logic." + kind.name().toLowerCase(java.util.Locale.ROOT) + "." + id.path().replace('/', '.');
    }
}
