package dev.affonso.foundryapparatus.testaddon;

import dev.affonso.foundryapparatus.api.v1.ApiVersion;
import dev.affonso.foundryapparatus.api.v1.ExtensionRegistrar;
import dev.affonso.foundryapparatus.api.v1.FoundryApiV1;
import dev.affonso.foundryapparatus.api.v1.FoundryExtension;

/**
 * The test addon's extension, found through {@code META-INF/services}. The spike (T001a) only checks that it is discovered
 * and attributed to its mod; what it registers comes with the discovery itself (T006).
 */
public final class TestAddonExtension implements FoundryExtension {

    @Override
    public ApiVersion requiredApiVersion() {
        return FoundryApiV1.API_VERSION;
    }

    @Override
    public void register(ExtensionRegistrar registrar) {
        // T006 fills this in (a resource type and a condition)
    }
}
