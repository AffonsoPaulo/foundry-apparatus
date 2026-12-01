package dev.affonso.foundryapparatus.mod.pack;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;

/**
 * The built-in packs generated from the pack folder. Both are required, fixed at the bottom of the pack order (any
 * datapack or resource pack overrides them) and rebuilt every time the game opens them, so a data reload serves the
 * current definitions.
 */
public final class VirtualPacks {

    public static final String PACK_ID = "foundry_apparatus:pack_folder";


    private VirtualPacks() {
    }

    /** The datapack, or empty when no definitions were loaded. */
    public static Optional<Pack> serverData() {
        return RuntimeSnapshotHolder.startup().map(snapshot -> pack(PackType.SERVER_DATA, "Foundry Apparatus pack folder",
                () -> VirtualServerDataPack.build(java.util.Objects.requireNonNullElse(RuntimeSnapshotHolder.datapackSnapshot(), snapshot),
                        VirtualPacks::itemExists, VirtualPacks::blockExists)));
    }

    /** The resource pack, or empty when no definitions were loaded. */
    public static Optional<Pack> clientResources() {
        return RuntimeSnapshotHolder.startup().map(snapshot -> pack(PackType.CLIENT_RESOURCES, "Foundry Apparatus pack folder assets",
                () -> VirtualClientResourcePack.build(snapshot, RuntimeSnapshotHolder.packRoot(),
                        VirtualPacks::blockExists, VirtualPacks::itemExists)));
    }

    private static Pack pack(PackType type, String title, Supplier<Map<String, byte[]>> files) {
        PackLocationInfo location = new PackLocationInfo(PACK_ID, Component.literal(title), PackSource.BUILT_IN, Optional.empty());
        Pack.ResourcesSupplier resources = new Pack.ResourcesSupplier() {
            @Override
            public PackResources openPrimary(PackLocationInfo info) {
                return new InMemoryPackResources(info, files.get());
            }

            @Override
            public PackResources openFull(PackLocationInfo info, Pack.Metadata metadata) {
                return openPrimary(info);
            }
        };
        return Pack.readMetaAndCreate(location, resources, type, new PackSelectionConfig(true, Pack.Position.BOTTOM, true));
    }

    private static boolean itemExists(Identifier id) {
        return BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path()));
    }

    private static boolean blockExists(Identifier id) {
        return BuiltInRegistries.BLOCK.containsKey(ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path()));
    }
}
