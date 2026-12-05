package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.StorageSlotSpec;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Public access to {@link RuntimeTestSupport} for tests in other packages. */
public final class RuntimeTestSupportAccess {

    private RuntimeTestSupportAccess() {
    }

    public static ApparatusDefinition machine(String id) {
        return RuntimeTestSupport.machine(id);
    }

    public static ApparatusInstance create(ApparatusDefinition def) {
        return RuntimeTestSupport.engine().createInstance(def, 1, CarrierHostCallbacks.NONE, Optional.empty());
    }

    public static ApparatusRuntimeEngine engine() {
        return RuntimeTestSupport.engine();
    }

    /** A recipe index of the given recipes only. */
    public static dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex index(
            java.util.Map<Identifier, dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe> recipes) {
        List<dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe> sourced = new ArrayList<>();
        recipes.forEach((id, r) -> sourced.add(new dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe(id, r,
                dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin.PACK_FOLDER, Optional.empty())));
        return dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex.build(sourced);
    }

    public static void tick(ApparatusRuntimeEngine engine, ApparatusInstance machine,
            dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex index) {
        engine.tick(machine, index, dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot.NONE, true);
    }

    /** An example machine with one more storage. */
    public static ApparatusDefinition withExtraStorage(String machineId, String storageId, Identifier type, long capacity) {
        return withExtraStorage(machine(machineId), storageId, type, capacity);
    }

    /** A machine with one more storage. */
    public static ApparatusDefinition withExtraStorage(ApparatusDefinition def, String storageId, Identifier type, long capacity) {
        List<StorageSlotSpec> storages = new ArrayList<>(def.storages());
        storages.add(StorageSlotSpec.of(storageId, type, capacity, StorageSlotSpec.Direction.BOTH, List.of(), def.storages().get(0).span()));
        return new ApparatusDefinition(def.header(), def.previousIds(), def.displayName(), def.carrier(), storages, def.onBreak(),
                def.variables(), def.guiRef(), def.inlineGui(), def.logic(), def.logicRefs(), def.visual(), def.upgrades(), def.startupFieldsDigest());
    }
}
