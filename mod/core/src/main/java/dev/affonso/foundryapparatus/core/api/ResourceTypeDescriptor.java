package dev.affonso.foundryapparatus.core.api;

import java.util.List;
import java.util.Objects;

/**
 * Polymorphic resource type contract shared by base resources ({@code item}, {@code fluid}, {@code energy},
 * {@code xp}, {@code redstone}) and by optional modules or addons.
 *
 * @param id resource type id, for example {@code foundry_apparatus:fluid}
 * @param authoringUnit unit used in JSON ({@code items}, {@code mB}, {@code FE}, {@code xp}, {@code signal});
 *     runtime-internal units are a runtime concern (ADR 0010)
 * @param supportsTags whether entries may reference tags
 * @param supportsProbability whether outputs may declare a {@code chance}
 * @param parameterSchema extra parameters accepted by entries of this type
 * @param optionalExternal whether the type comes from an optional mod ({@code FA-COMPAT-001} when absent)
 * @param ownerModId mod that provides the type ({@code foundry_apparatus} for base types)
 */
public record ResourceTypeDescriptor(
        Identifier id,
        String authoringUnit,
        boolean supportsTags,
        boolean supportsProbability,
        List<ParameterDescriptor> parameterSchema,
        boolean optionalExternal,
        String ownerModId) {

    public ResourceTypeDescriptor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(authoringUnit, "authoringUnit");
        Objects.requireNonNull(ownerModId, "ownerModId");
        parameterSchema = List.copyOf(parameterSchema);
    }

    public static final Identifier ITEM = Identifier.of("foundry_apparatus", "item");
    public static final Identifier FLUID = Identifier.of("foundry_apparatus", "fluid");
    public static final Identifier ENERGY = Identifier.of("foundry_apparatus", "energy");
    public static final Identifier XP = Identifier.of("foundry_apparatus", "xp");
    public static final Identifier REDSTONE = Identifier.of("foundry_apparatus", "redstone");

    /**
     * Foundry's optional native resource types (spec 004) and the mod each needs: they exist only while that mod is
     * installed, so without it a definition using one is disabled with {@code FA-COMPAT-001} naming the mod, never
     * reported as an unknown type.
     */
    public static final java.util.Map<Identifier, String> OPTIONAL_NATIVE_TYPES = java.util.Map.of(
            Identifier.of("foundry_apparatus", "chemical"), "mekanism",
            Identifier.of("foundry_apparatus", "source"), "ars_nouveau");

    /** The five base resource types shipped by Foundry Apparatus. */
    public static List<ResourceTypeDescriptor> baseTypes() {
        return List.of(
                new ResourceTypeDescriptor(ITEM, "items", true, true, List.of(), false, "foundry_apparatus"),
                new ResourceTypeDescriptor(FLUID, "mB", true, true, List.of(), false, "foundry_apparatus"),
                new ResourceTypeDescriptor(ENERGY, "FE", false, false, List.of(), false, "foundry_apparatus"),
                new ResourceTypeDescriptor(XP, "xp", false, true, List.of(), false, "foundry_apparatus"),
                new ResourceTypeDescriptor(REDSTONE, "signal", false, false, List.of(), false, "foundry_apparatus"));
    }
}
