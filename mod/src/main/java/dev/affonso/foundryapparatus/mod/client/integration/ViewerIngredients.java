package dev.affonso.foundryapparatus.mod.client.integration;

import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.ResourceDisplayEntry;
import dev.affonso.foundryapparatus.core.integration.viewer.ViewerLayout;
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

    /**
     * One line for an entry viewers can't show as an ingredient (energy, experience, chemicals, Source): whether it is
     * used or produced, the total for the recipe, and the rate per tick when it is consumed every tick.
     */
    public static Component line(ViewerLayout.Line line) {
        ResourceDisplayEntry e = line.entry();
        String unit = e.unit().isEmpty() ? "" : " " + e.unit();
        Component name = name(e);
        Component total = Component.literal(e.exactAmount() + unit).append(name);
        Component amount = e.consumption() == dev.affonso.foundryapparatus.core.model.RecipeDefinition.ConsumptionTiming.PER_TICK
                ? Component.translatable("foundry_apparatus.viewer.rate_and_total", e.amount() + unit, total)
                : total;
        if (e.chance().isPresent()) {
            amount = Component.translatable("foundry_apparatus.viewer.amount_with_chance", amount, percent(e.chance().getAsDouble()));
        }
        return Component.translatable(line.output() ? "foundry_apparatus.viewer.produces" : "foundry_apparatus.viewer.uses", amount);
    }

    /**
     * What a text line names after the amount, with a leading space, or nothing: an item's or fluid's own name (a tag as
     * {@code #id}), the name an addon gives its type through a presentation binding, or the raw id of what is stored.
     */
    static Component name(ResourceDisplayEntry e) {
        var ref = e.resource();
        if (ref.isPresent() && !ref.get().tag()) {
            ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(ref.get().id().namespace(), ref.get().id().path());
            if (e.type().equals(ResourceTypeDescriptor.ITEM) && BuiltInRegistries.ITEM.containsKey(rl)) {
                return Component.literal(" ").append(BuiltInRegistries.ITEM.get(rl).getDescription());
            }
            if (e.type().equals(ResourceTypeDescriptor.FLUID) && BuiltInRegistries.FLUID.containsKey(rl)) {
                return Component.literal(" ").append(BuiltInRegistries.FLUID.get(rl).getFluidType().getDescription());
            }
        }
        var presentation = dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings() == null ? java.util.Optional
                .<dev.affonso.foundryapparatus.api.v1.mc.ResourcePresentationAdapter>empty()
                : dev.affonso.foundryapparatus.platform.neoforge.event.NeoForgeLifecycleHooks.bindings().presentation(e.type());
        if (presentation.isPresent()) {
            try {
                Component named = presentation.get().name(ref.filter(r -> !r.tag()).map(r -> r.id()));
                if (named != null) {
                    return Component.literal(" ").append(named);
                }
            } catch (RuntimeException ignored) {
                // an addon's adapter that throws falls back to the id, like a missing binding
            }
        }
        return Component.literal(ref.map(r -> " " + (r.tag() ? "#" : "") + r.id()).orElse(""));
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

    /**
     * Which input slots (indexes into {@link ViewerLayout#inputs()}) the player doesn't carry enough items for, for one
     * craft. A carried stack counts for one input only; fluids aren't moved by a transfer, so they are never missing.
     */
    public static List<Integer> missingInputs(dev.affonso.foundryapparatus.core.integration.viewer.RecipeViewerEntrySet.MachineRecipeView recipe,
            net.minecraft.world.entity.player.Player player, java.util.Set<dev.affonso.foundryapparatus.core.api.Identifier> slotTypes) {
        java.util.Map<Item, Integer> carried = new java.util.HashMap<>();
        for (ItemStack s : player.getInventory().items) {
            if (!s.isEmpty()) {
                carried.merge(s.getItem(), s.getCount(), Integer::sum);
            }
        }
        List<Integer> out = new ArrayList<>();
        List<ViewerLayout.Placed> slots = ViewerLayout.of(recipe, ClientRecipeViewerSource.rules(recipe.machineId()), slotTypes).inputs();
        for (int i = 0; i < slots.size(); i++) {
            ResourceDisplayEntry e = slots.get(i).entry();
            if (!isItem(e) || e.amount() <= 0) {
                continue;
            }
            long need = e.amount();
            for (Item item : itemsOf(e.resource().orElseThrow())) {
                int have = carried.getOrDefault(item, 0);
                int take = (int) Math.min(have, need);
                carried.put(item, have - take);
                need -= take;
                if (need == 0) {
                    break;
                }
            }
            if (need > 0) {
                out.add(i);
            }
        }
        return out;
    }

    /** Chances are written in percent, (0, 100]. */
    private static String percent(double chance) {
        double p = chance;
        return (p == Math.floor(p) ? Long.toString((long) p) : String.format(java.util.Locale.ROOT, "%.1f", p)) + "%";
    }
}
