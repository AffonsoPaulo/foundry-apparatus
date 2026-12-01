package dev.affonso.foundryapparatus.mod.registry;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.loader.KnownIdCatalog;
import dev.affonso.foundryapparatus.core.loader.KnownIdCatalog.Kind;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

/** The ids the game knows after registries froze and tags loaded, for validation pass 2. */
public final class KnownIdCatalogBuilder {

    private KnownIdCatalogBuilder() {
    }

    public static KnownIdCatalog build() {
        Map<Kind, Set<Identifier>> ids = new EnumMap<>(Kind.class);
        ids.put(Kind.BLOCK, keys(BuiltInRegistries.BLOCK));
        ids.put(Kind.ITEM, keys(BuiltInRegistries.ITEM));
        ids.put(Kind.FLUID, keys(BuiltInRegistries.FLUID));
        ids.put(Kind.COMPONENT_TYPE, keys(BuiltInRegistries.DATA_COMPONENT_TYPE));
        ids.put(Kind.BLOCK_TAG, tags(BuiltInRegistries.BLOCK));
        ids.put(Kind.ITEM_TAG, tags(BuiltInRegistries.ITEM));
        ids.put(Kind.FLUID_TAG, tags(BuiltInRegistries.FLUID));
        return KnownIdCatalog.of(ids);
    }

    private static Set<Identifier> keys(Registry<?> registry) {
        Set<Identifier> result = new TreeSet<>();
        for (ResourceLocation location : registry.keySet()) {
            result.add(Identifier.of(location.getNamespace(), location.getPath()));
        }
        return result;
    }

    private static Set<Identifier> tags(Registry<?> registry) {
        Set<Identifier> result = new TreeSet<>();
        registry.getTagNames().forEach(tag -> result.add(Identifier.of(tag.location().getNamespace(), tag.location().getPath())));
        return result;
    }
}
