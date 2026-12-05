package dev.affonso.foundryapparatus.api.v1;

/**
 * An addon's entry point, discovered through {@code META-INF/services/dev.affonso.foundryapparatus.api.v1.FoundryExtension}.
 * Implementations need a public no-argument constructor.
 */
public interface FoundryExtension {

    /**
     * The API version this extension was compiled against. When it doesn't run on {@link FoundryApiV1#API_VERSION}, none of
     * its registrations are kept ({@code FA-API-001}).
     *
     * @return the required version, usually {@code FoundryApiV1.API_VERSION} at compile time
     */
    ApiVersion requiredApiVersion();

    /**
     * Registers the extension's content. Called once, while the registration window is open. If it throws, everything it
     * registered is discarded ({@code FA-API-006}).
     *
     * @param registrar where to register; keeping it for later is useless, since calls after the window are rejected
     */
    void register(ExtensionRegistrar registrar);
}
