package dev.affonso.foundryapparatus.mod.persistence;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;

/**
 * Converts between Minecraft stacks and {@code :core} variants (1.20.5+ data components).
 *
 * <ul>
 *   <li>A variant is the item id plus its component <em>patch</em> (differences from the item's defaults), serialized as
 *       {@link CanonicalNbt canonical SNBT} so equal stacks always get equal variants; an empty patch is {@code ""}.</li>
 *   <li>Saved data uses {@link ItemStack#SINGLE_ITEM_CODEC} (item and components, no count): the vanilla
 *       {@link ItemStack#CODEC} limits counts to 1..99, while machine storages count far beyond that, so counts are stored
 *       separately as {@code long}.</li>
 * </ul>
 */
public final class MinecraftVariants {

    private MinecraftVariants() {
    }

    public static Identifier id(ResourceLocation location) {
        return Identifier.of(location.getNamespace(), location.getPath());
    }

    public static ResourceLocation location(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    /** Variant of a (non-empty) stack; the stack count is ignored. */
    public static ItemVariant toVariant(ItemStack stack, HolderLookup.Provider registries) {
        DataComponentPatch patch = stack.getComponentsPatch();
        String components = patch.isEmpty() ? "" : CanonicalNbt.write(DataComponentPatch.CODEC
                .encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), patch).getOrThrow());
        return new ItemVariant(id(BuiltInRegistries.ITEM.getKey(stack.getItem())), components, stack.getMaxStackSize(),
                stack.has(dev.affonso.foundryapparatus.mod.block.ApparatusContentsHandler.STATE)); // a machine with contents
    }

    /** A stack of {@code count} items of the variant (counts above the stack size are fine in memory). */
    public static ItemStack toStack(ItemVariant variant, int count, HolderLookup.Provider registries) {
        Item item = BuiltInRegistries.ITEM.get(location(variant.id()));
        ItemStack stack = new ItemStack(item, count);
        if (!variant.components().isEmpty()) {
            try {
                Tag tag = TagParser.parseTag(variant.components());
                stack.applyComponents(DataComponentPatch.CODEC
                        .parse(registries.createSerializationContext(NbtOps.INSTANCE), tag).getOrThrow());
            } catch (CommandSyntaxException e) {
                throw new IllegalStateException("Corrupt item variant components: " + variant.components(), e);
            }
        }
        return stack;
    }

    /** Saved form of a variant: the stack without count ({@link ItemStack#SINGLE_ITEM_CODEC}). */
    public static Tag encodeItem(ItemVariant variant, HolderLookup.Provider registries) {
        return ItemStack.SINGLE_ITEM_CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE),
                toStack(variant, 1, registries)).getOrThrow();
    }

    /** Reads a saved variant; empty when the item no longer exists or the data is corrupt. */
    public static Optional<ItemVariant> decodeItem(Tag tag, HolderLookup.Provider registries) {
        return ItemStack.SINGLE_ITEM_CODEC.parse(registries.createSerializationContext(NbtOps.INSTANCE), tag).result()
                .filter(s -> !s.isEmpty()).map(s -> toVariant(s, registries));
    }

    public static FluidVariant toVariant(Fluid fluid) {
        return new FluidVariant(id(BuiltInRegistries.FLUID.getKey(fluid)), "");
    }

    public static Optional<Fluid> fluid(FluidVariant variant) {
        return BuiltInRegistries.FLUID.getOptional(location(variant.id()));
    }
}
