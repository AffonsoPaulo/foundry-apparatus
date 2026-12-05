package dev.affonso.foundryapparatus.api.v1;

/**
 * Where an extension registers its content. Every id must use the owner mod's namespace ({@code FA-API-002}); a second
 * registration of the same id and kind is rejected ({@code FA-API-003}); a call after the window closed is rejected
 * ({@code FA-API-004}). Nothing here throws.
 */
public interface ExtensionRegistrar {

    /**
     * Registers a resource type that machine storages and recipes can use.
     *
     * @param definition the resource type
     * @return whether it was kept
     */
    RegistrationResult registerResourceType(ResourceTypeDefinition definition);

    /**
     * Registers a logic condition.
     *
     * @param factory the condition
     * @return whether it was kept
     */
    RegistrationResult registerCondition(CustomConditionFactory factory);

    /**
     * Registers a logic trigger.
     *
     * @param factory the trigger
     * @return whether it was kept
     */
    RegistrationResult registerTrigger(CustomTriggerFactory factory);

    /**
     * Registers a logic action.
     *
     * @param factory the action
     * @return whether it was kept
     */
    RegistrationResult registerAction(CustomActionFactory factory);

    /**
     * Registers a GUI widget type.
     *
     * @param factory the widget
     * @return whether it was kept
     */
    RegistrationResult registerGuiWidget(CustomGuiWidgetFactory factory);

    /**
     * The mod that owns this extension, derived from the mod holding the extension class.
     *
     * @return the owner mod id, for logging
     */
    String ownerModId();
}
