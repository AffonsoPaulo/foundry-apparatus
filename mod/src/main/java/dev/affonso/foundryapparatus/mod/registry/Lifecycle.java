package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.PlaceholderPlan;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.PreviousIdResolver;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifest;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.RegistryManifestStore;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * World preservation at startup (ADR 0009): ids the last startup registered whose definition is now gone become
 * placeholders, renamed content keeps working through {@code previous_ids} registry aliases, and the registry manifest
 * ({@code foundry_apparatus/.registry-manifest.json}) is rewritten with the active ids plus the pending placeholders.
 */
public final class Lifecycle {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    private Lifecycle() {
    }

    static PlaceholderPlan plan(LoadSnapshot startup, PreviousIdResolver aliases) {
        Path root = RuntimeSnapshotHolder.packRoot();
        if (root == null) {
            return PlaceholderPlan.NONE;
        }
        RegistryManifest current = RegistryManifest.of(startup.startupModels());
        PlaceholderPlan plan;
        switch (RegistryManifestStore.read(root)) {
            case RegistryManifestStore.Present present -> plan = RegistryManifestStore.plan(present.manifest(), current, aliases, Set.of(), Set.of());
            case RegistryManifestStore.Absent absent -> plan = PlaceholderPlan.NONE;
            case RegistryManifestStore.Invalid invalid -> {
                // FA-RT-010: never overwritten automatically, so nothing that was registered before can be forgotten.
                LOGGER.error("Foundry Apparatus FA-RT-010: {} is invalid ({}); it is left untouched and no placeholders are registered "
                        + "this startup. Fix or delete the file.", root.resolve(RegistryManifestStore.FILE_NAME), invalid.reason());
                return PlaceholderPlan.NONE;
            }
        }
        try {
            RegistryManifestStore.write(root, current, plan);
        } catch (IOException e) {
            LOGGER.error("Foundry Apparatus could not write {}", root.resolve(RegistryManifestStore.FILE_NAME), e);
        }
        if (!plan.isEmpty()) {
            LOGGER.warn("Foundry Apparatus FA-RT-001: {} id(s) have no active definition and are kept as inert placeholders: {}",
                    plan.placeholders().size(), plan.ids());
        }
        return plan;
    }

    static void aliasBlocks(PreviousIdResolver aliases) {
        alias(BuiltInRegistries.BLOCK, aliases);
    }

    static void aliasItems(PreviousIdResolver aliases) {
        alias(BuiltInRegistries.ITEM, aliases);
    }

    /** Former ids resolve to the current ones (saved blocks, items and block entities written before a rename). */
    private static void alias(Registry<?> registry, PreviousIdResolver aliases) {
        for (Map.Entry<Identifier, Identifier> e : aliases.aliases().entrySet()) {
            ResourceLocation from = location(e.getKey());
            ResourceLocation to = location(e.getValue());
            if (registry.containsKey(to) && !registry.containsKey(from)) {
                registry.addAlias(from, to);
            }
        }
    }

    /**
     * {@code /foundry purge-missing confirm}: removes the placeholder ids from the manifest, so the next startup no longer
     * registers them and the game discards what they kept.
     *
     * @return the ids removed
     */
    public static Set<Identifier> purge() throws IOException {
        Path root = RuntimeSnapshotHolder.packRoot();
        Set<Identifier> ids = DynamicContentRegistrar.placeholders().ids();
        if (root == null || ids.isEmpty()) {
            return Set.of();
        }
        if (!(RegistryManifestStore.read(root) instanceof RegistryManifestStore.Present present)) {
            return Set.of();
        }
        RegistryManifestStore.writeManifest(root, RegistryManifestStore.purge(present.manifest(), ids));
        return ids;
    }

    private static ResourceLocation location(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }
}
