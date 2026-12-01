package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.api.Identifier;
import java.util.Objects;

/** Platform-neutral fluid identity: fluid id plus serialized components ({@code ""} for none). */
public record FluidVariant(Identifier id, String components) {

    public FluidVariant {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(components, "components");
    }

    public static FluidVariant of(String id) {
        return new FluidVariant(Identifier.parse(id), "");
    }
}
