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
 * @param animatedParts the {@code animated_parts}, in declaration order
 * @param effects particles and sounds by state and event
 * @param skeletal an animated model from another mod (GeckoLib), drawn only on a client that has it
 */
public record VisualDefinition(Optional<Identifier> model, Optional<Identifier> texture, Map<String, StateVisual> states,
        List<AssetReference> assetReferences, boolean animated, FormedProperties formedProperties, List<VariableUse> variableUses,
        List<AnimatedPartSpec> animatedParts, StateEffects effects, Optional<Skeletal> skeletal) {

    public VisualDefinition(Optional<Identifier> model, Optional<Identifier> texture, Map<String, StateVisual> states,
            List<AssetReference> assetReferences, boolean animated, FormedProperties formedProperties, List<VariableUse> variableUses,
            List<AnimatedPartSpec> animatedParts, StateEffects effects) {
        this(model, texture, states, assetReferences, animated, formedProperties, variableUses, animatedParts, effects, Optional.empty());
    }

    /**
     * {@code visual.skeletal}: a model and animations of a provider mod ({@code geckolib}). The client plays the animation
     * named for the machine's state ({@code states}) and the ones named for {@code play_animation} events ({@code events});
     * without the provider, {@code fallback} decides what is drawn: the block model alone ({@code static}) or the
     * {@code animated_parts}.
     */
    public record Skeletal(String provider, Identifier model, Identifier animations, Identifier texture, Map<String, String> states,
            Map<String, String> events, boolean fallbackToParts) {
    }

    public VisualDefinition(Optional<Identifier> model, Optional<Identifier> texture, Map<String, StateVisual> states,
            List<AssetReference> assetReferences, boolean animated, FormedProperties formedProperties, List<VariableUse> variableUses,
            List<AnimatedPartSpec> animatedParts) {
        this(model, texture, states, assetReferences, animated, formedProperties, variableUses, animatedParts, StateEffects.NONE);
    }

    public VisualDefinition(Optional<Identifier> model, Optional<Identifier> texture, Map<String, StateVisual> states,
            List<AssetReference> assetReferences, boolean animated, FormedProperties formedProperties, List<VariableUse> variableUses) {
        this(model, texture, states, assetReferences, animated, formedProperties, variableUses, List.of());
    }

    /** A machine variable an animation reads ({@code drive.variable}); checked against the machine's variables. */
    public record VariableUse(String name, SourceSpan span) {
    }

    public VisualDefinition(Optional<Identifier> model, Optional<Identifier> texture, Map<String, StateVisual> states,
            List<AssetReference> assetReferences, boolean animated, FormedProperties formedProperties) {
        this(model, texture, states, assetReferences, animated, formedProperties, List.of());
    }

    /**
     * Which block state properties a pack block or controller carries so its look can follow its structure (FR-048):
     * none, {@code formed}, or {@code formed} plus one boolean per face ({@code north}…{@code down}) telling whether the
     * neighbour on that side belongs to the same formed structure (for connected frames in the author's blockstate).
     */
    public enum FormedProperties { NONE, FORMED, FORMED_AND_CONNECTIONS }

    public VisualDefinition(Optional<Identifier> model, Optional<Identifier> texture, Map<String, StateVisual> states,
            List<AssetReference> assetReferences, boolean animated) {
        this(model, texture, states, assetReferences, animated,
                states.containsKey("formed") || states.containsKey("unformed") ? FormedProperties.FORMED : FormedProperties.NONE);
    }

    /** Whether the block's look follows its structure (it carries a {@code formed} property). */
    public boolean followsStructure() {
        return formedProperties != FormedProperties.NONE;
    }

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
        states = java.util.Collections.unmodifiableMap(new java.util.TreeMap<>(states));
        assetReferences = List.copyOf(assetReferences);
        variableUses = List.copyOf(variableUses);
        animatedParts = List.copyOf(animatedParts);
        effects = effects == null ? StateEffects.NONE : effects;
    }

    /** True when the block changes with its operational state (the block then carries a {@code status} property). */
    public boolean hasOperationalStates() {
        return OPERATIONAL_STATES.stream().anyMatch(states::containsKey);
    }

    /**
     * Whether the block carries the {@code status} property: it has per-state looks, animated parts, state particles or a
     * looping sound (all read it on the client). States without a look of their own show the base model.
     */
    public boolean showsStatus() {
        return hasOperationalStates() || !animatedParts.isEmpty() || effects.clientSide();
    }
}
