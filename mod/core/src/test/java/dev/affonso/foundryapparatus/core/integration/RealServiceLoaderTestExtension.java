package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;

/** A real provider for {@link ExtensionDiscoveryTest}'s check against the JDK's own {@code ServiceLoader}. */
public final class RealServiceLoaderTestExtension implements FoundryExtension {

    @Override
    public ApiVersion requiredApiVersion() {
        return FoundryApiV1.API_VERSION;
    }

    @Override
    public void register(ExtensionRegistrar registrar) {
    }
}
