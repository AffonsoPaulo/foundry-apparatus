package dev.affonso.foundryapparatus.api.v1.mc;

import dev.affonso.foundryapparatus.api.v1.RegistrationResult;
import dev.affonso.foundryapparatus.core.api.Identifier;

/**
 * Where a {@link FoundryMcExtension} binds its resource types. A binding is accepted only for a type the same mod
 * registered, once per type ({@code FA-API-010} / {@code FA-API-003} otherwise; the binding is then ignored).
 */
public interface McExtensionRegistrar {

    /** How the type looks: names, amounts, gauge fill. */
    RegistrationResult bindPresentation(Identifier resourceTypeId, ResourcePresentationAdapter adapter);

    /** How the type's storages reach other mods' pipes and tanks. */
    RegistrationResult bindConnector(Identifier resourceTypeId, ExternalConnectorBridge bridge);

    /**
     * Runs {@code clientOnlyRegistration} on the physical client only, during client setup (never on a dedicated server).
     * A throw inside it is reported ({@code FA-API-009}) and skips only that task.
     */
    void onClient(Runnable clientOnlyRegistration);
}
