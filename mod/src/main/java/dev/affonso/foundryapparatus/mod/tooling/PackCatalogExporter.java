package dev.affonso.foundryapparatus.mod.tooling;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.tooling.PackCatalog;
import dev.affonso.foundryapparatus.core.tooling.PackCatalogJson;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.platform.PlatformServices;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Function;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

/**
 * Builds {@code PackCatalogExport} v1 from the running game: blocks, items and fluids with their names and tags, every tag
 * list, data component types, the mods present, the vocabulary the loader ran with and, when the game has a client,
 * every client asset. File name: {@code exports/pack-catalog-<target>.json}.
 */
public final class PackCatalogExporter {

    private PackCatalogExporter() {
    }

    /** The build target, for example {@code 1.21.1-neoforge}. */
    public static String target() {
        LoadEnvironment env = RuntimeSnapshotHolder.startupEnvironment().orElse(LoadEnvironment.defaults());
        return env.mcVersion() + "-" + PlatformServices.get().platformName();
    }

    public static String fileName() {
        return "exports/pack-catalog-" + target() + ".json";
    }

    /** {@code exports/<section>[-<namespace>]-<target>.json}. */
    public static String partialFileName(PackCatalog.Section section, Optional<String> namespace) {
        return "exports/" + section.id() + namespace.map(n -> "-" + n).orElse("") + "-" + target() + ".json";
    }

    /** A reference list of one section, marked partial so that validators refuse it. */
    public static String partialJson(PackCatalog catalog, PackCatalog.Section section, Optional<String> namespace) {
        return PackCatalogJson.writePartial(catalog, section, namespace,
                RuntimeSnapshotHolder.startupEnvironment().orElse(LoadEnvironment.defaults()));
    }

    public static PackCatalog build(Optional<PackCatalog.Assets> assets) {
        LoadEnvironment env = RuntimeSnapshotHolder.startupEnvironment().orElse(LoadEnvironment.defaults());
        return new PackCatalog(env.mcVersion().toString(), PlatformServices.get().platformName(), Optional.of(target()),
                Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                RuntimeSnapshotHolder.startup().map(LoadSnapshot::contentFingerprint), PlatformServices.get().loadedMods(),
                entries(BuiltInRegistries.BLOCK, b -> b.getName()),
                entries(BuiltInRegistries.ITEM, i -> i.getName(new ItemStack(i))),
                entries(BuiltInRegistries.FLUID, PackCatalogExporter::fluidName),
                tags(BuiltInRegistries.BLOCK), tags(BuiltInRegistries.ITEM), tags(BuiltInRegistries.FLUID),
                keys(BuiltInRegistries.DATA_COMPONENT_TYPE), assets);
    }

    /** The catalog as written to the file. */
    public static String json(PackCatalog catalog) {
        return PackCatalogJson.write(catalog, RuntimeSnapshotHolder.startupEnvironment().orElse(LoadEnvironment.defaults()));
    }

    /** Vanilla has no fluid names; the fluid's block carries it (Water, Lava), which also works for mod fluids. */
    private static Component fluidName(Fluid fluid) {
        return fluid.defaultFluidState().createLegacyBlock().getBlock().getName();
    }

    private static <T> List<PackCatalog.Entry> entries(Registry<T> registry, Function<T, Component> name) {
        List<PackCatalog.Entry> entries = new ArrayList<>();
        registry.holders().forEach(holder -> {
            SortedSet<Identifier> tags = new TreeSet<>();
            holder.tags().forEach(tag -> tags.add(id(tag.location())));
            String display;
            try {
                display = name.apply(holder.value()).getString();
            } catch (RuntimeException e) {
                display = "";
            }
            entries.add(new PackCatalog.Entry(id(key(holder)), display, tags));
        });
        return entries;
    }

    private static <T> ResourceLocation key(Holder.Reference<T> holder) {
        return holder.key().location();
    }

    private static SortedSet<Identifier> tags(Registry<?> registry) {
        SortedSet<Identifier> tags = new TreeSet<>();
        registry.getTagNames().forEach(tag -> tags.add(id(tag.location())));
        return tags;
    }

    private static SortedSet<Identifier> keys(Registry<?> registry) {
        SortedSet<Identifier> ids = new TreeSet<>();
        registry.keySet().forEach(location -> ids.add(id(location)));
        return ids;
    }

    private static Identifier id(ResourceLocation location) {
        return Identifier.of(location.getNamespace(), location.getPath());
    }
}
