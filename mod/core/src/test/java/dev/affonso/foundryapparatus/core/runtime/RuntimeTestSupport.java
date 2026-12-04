package dev.affonso.foundryapparatus.core.runtime;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.loader.FoundryPackLoader;
import dev.affonso.foundryapparatus.core.loader.LoadEnvironment;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.port.ItemBehavior;
import dev.affonso.foundryapparatus.core.runtime.port.ResourceResolver;
import dev.affonso.foundryapparatus.core.runtime.port.TagLookup;
import dev.affonso.foundryapparatus.core.runtime.recipe.MachineRecipeIndex;
import dev.affonso.foundryapparatus.core.runtime.recipe.RecipeExecutor;
import dev.affonso.foundryapparatus.core.runtime.recipe.SourcedMachineRecipe;
import dev.affonso.foundryapparatus.core.runtime.storage.StorageFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.DoubleSupplier;

/** Loads the official example pack once and builds engines for runtime tests. */
final class RuntimeTestSupport {

    static final LoadSnapshot EXAMPLES = new FoundryPackLoader().loadStartup(
            Path.of(System.getProperty("foundry.repoRoot", "../..")).resolve("schemas/v1/examples/foundry_apparatus"),
            LoadEnvironment.defaults(), DefensiveLimits.defaults());

    private RuntimeTestSupport() {
    }

    static ApparatusDefinition machine(String id) {
        return EXAMPLES.startupModels().machines().get(Identifier.parse(id));
    }

    static MachineRecipeIndex exampleIndex() {
        List<SourcedMachineRecipe> recipes = new ArrayList<>();
        EXAMPLES.reloadable().recipes().forEach((id, r) -> {
            if (r instanceof MachineRecipe mr) {
                recipes.add(new SourcedMachineRecipe(id, mr, RecipeSourceOrigin.PACK_FOLDER, Optional.empty()));
            }
        });
        return MachineRecipeIndex.build(recipes);
    }

    static ApparatusRuntimeEngine engine(DoubleSupplier random) {
        StorageFactory factory = new StorageFactory(TagLookup.NONE, dev.affonso.foundryapparatus.core.runtime.port.ComponentMatcher.TEXTUAL);
        return new ApparatusRuntimeEngine(factory, new RecipeExecutor(factory, ResourceResolver.SIMPLE, ItemBehavior.NONE, random),
                dev.affonso.foundryapparatus.core.runtime.recipe.UpgradeCatalog.of(EXAMPLES.startupModels().items().values()));
    }

    static ApparatusRuntimeEngine engine() {
        return engine(() -> 0.0);
    }
}
