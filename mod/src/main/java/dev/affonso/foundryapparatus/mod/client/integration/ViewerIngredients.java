package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec.ResourceRef;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;

/** Turns projection entries into what recipe viewers draw: item stacks, fluids and text lines. Shared by JEI and EMI. */
public final class ViewerIngredients {

    private ViewerIngredients() {
    }

    public static boolean isItem(ResourceDisplayEntry e) {
        return e.type().equals(ResourceTypeDescriptor.ITEM) && e.resource().isPresent();
    }

    public static boolean isFluid(ResourceDisplayEntry e) {
        return e.type().equals(ResourceTypeDescriptor.FLUID) && e.resource().isPresent();
    }

    /** The items an item entry accepts (every item of a tag), each with the entry's count. */
    public static List<ItemStack> items(ResourceDisplayEntry e) {
        List<ItemStack> out = new ArrayList<>();
        int count = (int) Math.max(1, Math.min(Integer.MAX_VALUE, e.amount()));
        for (Item item : itemsOf(e.resource().orElseThrow())) {
            out.add(new ItemStack(item, count));
        }
        return out;
    }

    public static List<Item> itemsOf(ResourceRef ref) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(ref.id().namespace(), ref.id().path());
        List<Item> out = new ArrayList<>();
        if (ref.tag()) {
            BuiltInRegistries.ITEM.getTag(TagKey.create(Registries.ITEM, id)).ifPresent(set -> set.forEach(h -> out.add(h.value())));
        } else {
            Item item = BuiltInRegistries.ITEM.get(id);
            if (item != Items.AIR) {
                out.add(item);
            }
        }
        return out;
    }

    /** The fluids a fluid entry accepts (every fluid of a tag, source fluids only). */
    public static List<Fluid> fluids(ResourceDisplayEntry e) {
        ResourceRef ref = e.resource().orElseThrow();
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(ref.id().namespace(), ref.id().path());
        List<Fluid> out = new ArrayList<>();
        if (ref.tag()) {
            BuiltInRegistries.FLUID.getTag(TagKey.create(Registries.FLUID, id))
                    .ifPresent(set -> set.stream().map(Holder::value).filter(f -> f.isSource(f.defaultFluidState())).forEach(out::add));
        } else {
            Fluid fluid = BuiltInRegistries.FLUID.get(id);
            if (fluid != Fluids.EMPTY) {
                out.add(fluid);
            }
        }
        return out;
    }

    /** One line for an entry viewers can't show as an ingredient (energy, experience, chemicals, Source). */
    public static Component line(ResourceDisplayEntry e) {
        String what = e.resource().map(r -> (r.tag() ? "#" : "") + r.id()).orElse("");
        Component amount = Component.literal(e.exactAmount() + (e.unit().isEmpty() ? "" : " " + e.unit()) + (what.isEmpty() ? "" : " " + what));
        return e.chance().isPresent()
                ? Component.translatable("foundry_apparatus.viewer.amount_with_chance", amount, percent(e.chance().getAsDouble()))
                : amount;
    }

    /** Tooltip lines for any entry: per-tick rate, chance, kept or damaged instead of consumed. */
    public static List<Component> tooltip(ResourceDisplayEntry e, int durationTicks) {
        List<Component> out = new ArrayList<>();
        if (e.consumption() == dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming.PER_TICK) {
            out.add(Component.translatable("foundry_apparatus.viewer.per_tick", e.amount() + (e.unit().isEmpty() ? "" : " " + e.unit()),
                    durationTicks));
        }
        e.chance().ifPresent(c -> out.add(Component.translatable("foundry_apparatus.viewer.chance", percent(c))));
        if (!e.consumed()) {
            out.add(e.damage().isPresent() ? Component.translatable("foundry_apparatus.viewer.damaged", e.damage().getAsInt())
                    : Component.translatable("foundry_apparatus.viewer.not_consumed"));
        }
        return out;
    }

    /** Chances are written in percent, (0, 100]. */
    private static String percent(double chance) {
        double p = chance;
        return (p == Math.floor(p) ? Long.toString((long) p) : String.format(java.util.Locale.ROOT, "%.1f", p)) + "%";
    }
}
