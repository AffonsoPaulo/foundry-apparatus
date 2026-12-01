package dev.affonso.foundryapparatus.core.runtime.recipe;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.RecipeSourceOrigin;
import dev.affonso.foundryapparatus.core.model.RecipeDefinition.MachineRecipe;
import java.util.Objects;
import java.util.Optional;

/**
 * A machine recipe as served by the game's recipe manager, with where it came from.
 *
 * @param id game recipe id (C16: the single recipe identity)
 * @param sourceDescription pack name or script file, when known
 */
public record SourcedMachineRecipe(Identifier id, MachineRecipe recipe, RecipeSourceOrigin origin, Optional<String> sourceDescription) {

    public SourcedMachineRecipe {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(recipe, "recipe");
        Objects.requireNonNull(origin, "origin");
    }
}
