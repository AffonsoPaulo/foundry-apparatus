package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Visual declaration: the base model or texture, and what changes per state ({@code idle}, {@code running},
 * {@code paused}, {@code errored} for every machine; {@code formed}, {@code unformed} for multiblocks).
 *
 * @param texture a texture drawn on every face when no model is declared
 * @param states per-state model, texture and light level, by state name
 * @param assetReferences every model/texture identifier with its location, in source order
 * @param animated whether animated parts, skeletal animation, particles or sounds are declared (phase-gated)
 */
public record VisualDefinition(Optional<Identifier> model, Optional<Identifier> texture, Map<String, StateVisual> states,
        List<AssetReference> assetReferences, boolean animated) {

    /** The operational states a block machine shows. */
    public static final List<String> OPERATIONAL_STATES = List.of("idle", "running", "paused", "errored");

    /** What one state shows: its own model, or a texture on every face, and the light the block gives off. */
    public record StateVisual(Optional<Identifier> model, Optional<Identifier> texture, OptionalInt lightLevel) {
    }

    /** One referenced asset. */
    public record AssetReference(Identifier id, String kind, SourceSpan span) {
    }

    public static final VisualDefinition NONE = new VisualDefinition(Optional.empty(), Optional.empty(), Map.of(), List.of(), false);

    public VisualDefinition(Optional<Identifier> model, List<AssetReference> assetReferences, boolean animated) {
        this(model, Optional.empty(), Map.of(), assetReferences, animated);
    }

    public VisualDefinition {
        states = Map.copyOf(states);
        assetReferences = List.copyOf(assetReferences);
    }

    /** True when the block changes with its operational state (the block then carries a {@code status} property). */
    public boolean hasOperationalStates() {
        return OPERATIONAL_STATES.stream().anyMatch(states::containsKey);
    }
}
