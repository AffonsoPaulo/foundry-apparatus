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
}
