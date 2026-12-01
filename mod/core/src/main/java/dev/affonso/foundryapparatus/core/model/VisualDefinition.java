package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.SourceSpan;
import java.util.List;
import java.util.Optional;

/**
 * Visual declaration. Only the asset references matter to {@code :core} (asset index and startup digest);
 * rendering belongs to the runtime.
 *
 * @param assetReferences every model/texture identifier with its location, in source order
 * @param animated whether animated parts, skeletal animation, particles or sounds are declared (phase-gated)
 */
public record VisualDefinition(Optional<Identifier> model, List<AssetReference> assetReferences, boolean animated) {

    /** One referenced asset. */
    public record AssetReference(Identifier id, String kind, SourceSpan span) {
    }

    public static final VisualDefinition NONE = new VisualDefinition(Optional.empty(), List.of(), false);

    public VisualDefinition {
        assetReferences = List.copyOf(assetReferences);
    }
}
