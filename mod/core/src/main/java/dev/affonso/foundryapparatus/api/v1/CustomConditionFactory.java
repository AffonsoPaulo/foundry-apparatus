package dev.affonso.foundryapparatus.api.v1;

import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ConditionDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;

/** A logic condition an addon adds. It runs under the same safety limits as built-in conditions. */
public interface CustomConditionFactory {

    /** @return the condition's id and parameters, checked when packs are validated */
    ConditionDescriptor descriptor();

    /**
     * Checks the condition. Must be quick and must not change anything.
     *
     * @param params the condition's {@code params}, already validated against the descriptor
     * @param machine the machine running the rule
     * @return the result
     */
    ConditionResult test(JsonObject params, MachineView machine);
}
