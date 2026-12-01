package dev.affonso.foundryapparatus.core.runtime.port;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.runtime.storage.FluidVariant;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemVariant;
import java.util.Optional;

/** Turns recipe output ids into concrete variants (the platform knows max stack sizes and default components). */
public interface ResourceResolver {

    Optional<ItemVariant> item(Identifier id);

    Optional<FluidVariant> fluid(Identifier id);

    /** Resolver that accepts any id with a max stack size of 64 (tests). */
    ResourceResolver SIMPLE = new ResourceResolver() {
        @Override
        public Optional<ItemVariant> item(Identifier id) {
            return Optional.of(new ItemVariant(id, "", 64, false));
        }

        @Override
        public Optional<FluidVariant> fluid(Identifier id) {
            return Optional.of(new FluidVariant(id, ""));
        }
    };
}
