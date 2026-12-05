package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import java.util.Optional;

/**
 * One discovered extension and where it came from. The loader resolves the owner from the mod that holds the provider class;
 * when it can't tell, {@code ownerModId} is empty and the extension is rejected ({@code FA-API-005}).
 *
 * @param extension the extension instance
 * @param ownerModId the owner mod id, if it could be determined
 * @param providerClassName the extension's class name, for ordering and messages
 */
public record ExtensionProvider(FoundryExtension extension, Optional<String> ownerModId, String providerClassName) {

    public static ExtensionProvider of(FoundryExtension extension, String ownerModId) {
        return new ExtensionProvider(extension, Optional.of(ownerModId), extension.getClass().getName());
    }

    /**
     * A discovered provider as the registry runs it: an owner-less one is rejected before anything is called
     * ({@code FA-API-005}); one whose constructor threw fails for its owner with that error ({@code FA-API-006}).
     */
    public static ExtensionProvider from(ExtensionDiscovery.Found<FoundryExtension> found) {
        FoundryExtension extension = found.instance().orElseGet(() -> new Unavailable(found.failure().orElse(null)));
        return new ExtensionProvider(extension, found.owner(), found.className());
    }

    /** Stands in for an extension that could not be created; the registry reports the original error. */
    private record Unavailable(Throwable cause) implements FoundryExtension {

        @Override
        public dev.affonso.foundryapparatus.api.v1.ApiVersion requiredApiVersion() {
            if (cause instanceof RuntimeException r) {
                throw r;
            }
            if (cause instanceof LinkageError l) {
                throw l;
            }
            throw new IllegalStateException(cause == null ? "the extension could not be created" : ExtensionDiscovery.describe(cause), cause);
        }

        @Override
        public void register(dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar registrar) {
            throw new IllegalStateException("unreachable: requiredApiVersion already failed");
        }
    }
}
