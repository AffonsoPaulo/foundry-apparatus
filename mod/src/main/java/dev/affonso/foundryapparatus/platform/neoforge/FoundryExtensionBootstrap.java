package dev.affonso.foundryapparatus.platform.neoforge;

import dev.affonso.foundryapparatus.api.v1.FoundryExtension;
import dev.affonso.foundryapparatus.api.v1.mc.FoundryMcExtension;
import dev.affonso.foundryapparatus.core.integration.BuiltInFoundryExtension;
import dev.affonso.foundryapparatus.core.integration.ExtensionDiscovery;
import dev.affonso.foundryapparatus.core.integration.ExtensionProvider;
import dev.affonso.foundryapparatus.core.integration.ExtensionRegistry;
import dev.affonso.foundryapparatus.mod.compat.OptionalIntegrationBootstrap;
import dev.affonso.foundryapparatus.mod.registry.McExtensionBindings;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModInfo;

/**
 * Opens the extension window once (spec 004 T006, research §2): finds every addon's {@code FoundryExtension} and
 * {@code FoundryMcExtension} through {@code META-INF/services} in the module layer Foundry lives in, attributes each to the mod
 * whose file holds its class, runs Foundry's own extension and the optional integration modules first, then the addons in
 * a fixed order, freezes, and makes the Minecraft-facing bindings.
 */
public final class FoundryExtensionBootstrap {

    /** The outcome of the window. */
    public record Result(ExtensionRegistry registry, McExtensionBindings bindings) {
    }

    private FoundryExtensionBootstrap() {
    }

    public static Result open() {
        List<ExtensionProvider> providers = new ArrayList<>();
        providers.add(BuiltInFoundryExtension.provider());
        providers.addAll(OptionalIntegrationBootstrap.extensionWindowProviders());
        ExtensionDiscovery.walk(providers(FoundryExtension.class), FoundryExtensionBootstrap::owner, FoundryExtensionBootstrap::isFoundry)
                .forEach(f -> providers.add(ExtensionProvider.from(f)));
        ExtensionRegistry registry = ExtensionRegistry.freeze(providers);
        McExtensionBindings bindings = new McExtensionBindings(registry);
        bindings.runDiscovered(ExtensionDiscovery.walk(providers(FoundryMcExtension.class), FoundryExtensionBootstrap::owner,
                FoundryExtensionBootstrap::isFoundry), registry.failedOwners());
        OptionalIntegrationBootstrap.runBindings(bindings);
        bindings.close();
        return new Result(registry, bindings);
    }

    /** Providers of a service in Foundry's module layer (the game layer, holding every mod). */
    private static <T> Iterator<ServiceLoader.Provider<T>> providers(Class<T> service) {
        ModuleLayer layer = FoundryExtension.class.getModule().getLayer();
        ServiceLoader<T> loader = layer != null ? ServiceLoader.load(layer, service) : ServiceLoader.load(service, service.getClassLoader());
        return loader.stream().iterator();
    }

    /** Foundry's own classes: its extension runs explicitly, never through discovery. */
    private static boolean isFoundry(Class<?> type) {
        return type.getModule().equals(FoundryExtension.class.getModule());
    }

    /** The one mod whose file holds {@code type}; empty when no mod file or several mods match. */
    static Optional<String> owner(Class<?> type) {
        String module = type.getModule().getName();
        if (module == null) {
            return Optional.empty();
        }
        List<String> mods = ModList.get().getModFiles().stream().filter(f -> module.equals(f.getFile().getSecureJar().name()))
                .flatMap(f -> f.getMods().stream()).map(IModInfo::getModId).distinct().toList();
        return mods.size() == 1 ? Optional.of(mods.get(0)) : Optional.empty();
    }
}
