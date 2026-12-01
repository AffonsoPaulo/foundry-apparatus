package dev.affonso.foundryapparatus.mod.world;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.port.TagLookup;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;

/**
 * Tag membership backed by the game registries ("ore dictionary" = item/fluid tags such as the common
 * {@code c:ingots/iron}), plus plain id resolution. Tags are only bound after the server loaded its data. Component-aware
 * output resolution lives in {@link MinecraftComponents}.
 */
public final class MinecraftTagLookup implements TagLookup {

    public static final MinecraftTagLookup INSTANCE = new MinecraftTagLookup();

    private MinecraftTagLookup() {
    }

    @Override
    public boolean itemHasTag(Identifier item, Identifier tag) {
        return BuiltInRegistries.ITEM.getOptional(MinecraftVariants.location(item))
                .map(i -> new ItemStack(i).is(TagKey.create(Registries.ITEM, MinecraftVariants.location(tag))))
                .orElse(false);
    }

    @Override
    public boolean fluidHasTag(Identifier fluid, Identifier tag) {
        return BuiltInRegistries.FLUID.getOptional(MinecraftVariants.location(fluid))
                .map(f -> f.is(TagKey.create(Registries.FLUID, MinecraftVariants.location(tag))))
                .orElse(false);
    }

    /** Output item without components. */
    public Optional<ItemVariant> item(Identifier id) {
        return BuiltInRegistries.ITEM.getOptional(MinecraftVariants.location(id)).filter(i -> i != Items.AIR)
                .map(i -> new ItemVariant(id, "", new ItemStack(i).getMaxStackSize(), false));
    }

    /** Output fluid without components. */
    public Optional<FluidVariant> fluid(Identifier id) {
        return BuiltInRegistries.FLUID.getOptional(MinecraftVariants.location(id)).filter(f -> f != Fluids.EMPTY)
                .map(f -> new FluidVariant(id, ""));
    }
}
