package dev.affonso.foundryapparatus.api.v1;

import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.ActionDescriptor;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;

/** A logic action an addon adds. It runs under the same safety limits and trace as built-in actions. */
public interface CustomActionFactory {

    /** @return the action's id and parameters, checked when packs are validated */
    ActionDescriptor descriptor();

    /**
     * Runs the action.
     *
     * @param params the action's {@code params}, already validated against the descriptor
     * @param machine the machine running the rule
     * @return whether the action did something (shown in the logic trace)
     */
    boolean execute(JsonObject params, MachineActions machine);
}
