package dev.affonso.foundryapparatus.api.v1.mc;

/**
 * The Minecraft-facing half of an addon's extension, discovered like {@code FoundryExtension} (a
 * {@code META-INF/services/dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension} entry). It runs right after every
 * {@code FoundryExtension} registered, so the resource types it binds already exist. A throw discards only this
 * extension's bindings.
 */
public interface FoundryMcExtension {

    /**
     * Binds presentation and connection to resource types this mod registered.
     *
     * @param registrar valid only during this call
     */
    void register(McExtensionRegistrar registrar);
}
