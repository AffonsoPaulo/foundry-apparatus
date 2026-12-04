package dev.affonso.foundryapparatus.core.multiblock;

import java.util.Optional;

/** The outcome of an attempt to form a multiblock: the assembly, or why it did not form. */
public record FormationResult(Optional<MultiblockAssembly> assembly, Optional<FormationFailure> failure) {

    public static FormationResult formed(MultiblockAssembly assembly) {
        return new FormationResult(Optional.of(assembly), Optional.empty());
    }

    public static FormationResult failed(FormationFailure failure) {
        return new FormationResult(Optional.empty(), Optional.of(failure));
    }

    public boolean success() {
        return assembly.isPresent();
    }
}
