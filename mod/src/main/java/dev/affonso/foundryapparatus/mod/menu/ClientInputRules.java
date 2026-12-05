package dev.affonso.foundryapparatus.mod.menu;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeInputGate;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemResourceStorage;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.recipe.FoundryRecipeTypes;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import dev.affonso.foundryapparatus.mod.world.MinecraftComponents;
import dev.affonso.foundryapparatus.mod.world.MinecraftTagLookup;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * The client's copy of the server's insertion rules for machine slots, so an item the machine refuses never visually
 * enters the slot (Mekanism does the same with its client recipe cache): the storage's direction, filter and
 * nested-apparatus rule from the definition, and for input storages the recipe gate built from the recipes the server
 * synchronized. The server stays authoritative.
 */
final class ClientInputRules {

    private record GateCache(Object recipes, RecipeInputGate gate) {
    }

    private static volatile GateCache cache;

    private ClientInputRules() {
    }

    static boolean accepts(Level level, Identifier machineId, String storageId, ItemStack stack, MenuLayout.UpgradeRules upgradeRules) {
        if (dev.affonso.foundryapparatus.core.runtime.ApparatusInstance.UPGRADES.equals(storageId)) {
            return acceptsUpgrade(stack, upgradeRules);
        }
        Optional<ApparatusDefinition> machine = RuntimeSnapshotHolder.startup().map(s -> s.startupModels().machines().get(machineId));
        Optional<StorageSlotSpec> spec = machine
                .flatMap((ApparatusDefinition d) -> d.storages().stream().filter(s -> s.id().equals(storageId)).findFirst());
        boolean itemMachine = machine.map(d -> d.carrier() instanceof dev.affonso.foundryapparatus.core.model.CarrierDefinition.ItemCarrier)
                .orElse(false);
        if (spec.isEmpty() || spec.get().direction() == StorageSlotSpec.Direction.OUT) {
            return false;
        }
        StorageFactory factory = new StorageFactory(MinecraftTagLookup.INSTANCE, new MinecraftComponents(level.registryAccess()));
        ItemVariant variant = MinecraftVariants.toVariant(stack, level.registryAccess());
        boolean allowed = factory.create(spec.get(), itemMachine).filter(ItemResourceStorage.class::isInstance)
                .map(s -> ((ItemResourceStorage) s).accepts(variant)).orElse(false);
        if (!allowed || spec.get().direction() != StorageSlotSpec.Direction.IN || spec.get().acceptAnyItem()) {
            return allowed;
        }
        return gate(level, factory).accepts(machineId, storageId, variant);
    }

    /**
     * Upgrade slots take the pack's upgrade items, the same rule as the server's upgrade storage. Which slots exist comes
     * from the synchronized layout (upgrade slots are reloadable), so only the item is checked here.
     */
    private static boolean acceptsUpgrade(ItemStack stack, MenuLayout.UpgradeRules rules) {
        Identifier item = MinecraftVariants.id(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()));
        boolean upgrade = RuntimeSnapshotHolder.startup()
                .map(s -> dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog.of(s.startupModels().items().values()).isUpgrade(item))
                .orElse(false);
        if (!upgrade || rules.limitOf(item.toString()) == 0) {
            return false;
        }
        return rules.accepts().isEmpty() || rules.accepts().stream().anyMatch(ref -> {
            if (!ref.startsWith("#")) {
                return ref.equals(item.toString());
            }
            ResourceLocation tag = ResourceLocation.tryParse(ref.substring(1));
            return tag != null && stack.is(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM, tag));
        });
    }

    /** One gate per set of synchronized recipes (the recipe manager replaces its collection on every sync). */
    private static RecipeInputGate gate(Level level, StorageFactory factory) {
        Object recipes = level.getRecipeManager().getRecipes();
        GateCache current = cache;
        if (current == null || current.recipes() != recipes) {
            List<SourcedMachineRecipe> sourced = new ArrayList<>();
            for (var holder : level.getRecipeManager().getAllRecipesFor(FoundryRecipeTypes.type())) {
                holder.value().model().ifPresent(model -> sourced.add(new SourcedMachineRecipe(
                        MinecraftVariants.id(holder.id()), model, RecipeSourceOrigin.DATAPACK, Optional.empty())));
            }
            current = new GateCache(recipes, new RecipeInputGate(MachineRecipeIndex.build(sourced), factory));
            cache = current;
        }
        return current.gate();
    }
}
