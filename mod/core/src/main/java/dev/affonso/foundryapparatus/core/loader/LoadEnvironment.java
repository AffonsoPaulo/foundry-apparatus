package dev.affonso.foundryapparatus.core.loader;

import dev.affonso.foundryapparatus.core.api.BuiltinVocabulary;
import dev.affonso.foundryapparatus.core.api.LoadCondition;
import dev.affonso.foundryapparatus.core.api.Platform;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import dev.affonso.foundryapparatus.core.api.SemanticVersion;
import dev.affonso.foundryapparatus.core.api.VocabularyRegistry;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Immutable context injected by the platform adapter, the CLI or a test harness.
 *
 * @param mcVersion running Minecraft version
 * @param platform running loader
 * @param loadedModIds ids of the loaded mods
 * @param activeFeatures active phase-gate keys; a gated field whose key is absent reports {@code FA-COMPAT-006}
 * @param resourceTypes registered resource types (read-only)
 * @param vocabulary registered open vocabulary (read-only)
 */
public record LoadEnvironment(
        SemanticVersion mcVersion,
        Platform platform,
        Set<String> loadedModIds,
        Set<String> activeFeatures,
        ResourceTypeRegistry resourceTypes,
        VocabularyRegistry vocabulary) implements LoadCondition.Context {

    public LoadEnvironment {
        Objects.requireNonNull(mcVersion, "mcVersion");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(resourceTypes, "resourceTypes");
        Objects.requireNonNull(vocabulary, "vocabulary");
        loadedModIds = Collections.unmodifiableSet(new TreeSet<>(loadedModIds));
        activeFeatures = Collections.unmodifiableSet(new TreeSet<>(activeFeatures));
    }

    /**
     * The defaults shared with {@code case-environment.schema.json}: Minecraft {@code 1.21.1}, NeoForge, no
     * loaded mods, no active features, base resource types and the built-in vocabulary.
     */
    /**
     * Phase-gate keys this build runs (see {@code FeatureGate.Construct}): constructs of other keys are accepted and
     * validated but reported as not active yet (FA-COMPAT-006). GUI panels, buttons and storage styles: spec 002 T045; widget and panel styles and themes: T046; variable bars and texts: T014; shared multiblock walls: spec 003 T014.
     */
    public static final Set<String> BUILD_FEATURES = Set.of("gui_panels", "widget_style", "variable_widgets", "recipe_variable_conditions",
            "button_toggle", "logic_runtime", "wall_sharing");

    public static LoadEnvironment defaults() {
        return new LoadEnvironment(SemanticVersion.parse("1.21.1"), Platform.NEOFORGE, Set.of(), BUILD_FEATURES,
                ResourceTypeRegistry.baseTypes(), BuiltinVocabulary.registry());
    }

    public LoadEnvironment withLoadedMods(Set<String> mods) {
        return new LoadEnvironment(mcVersion, platform, mods, activeFeatures, resourceTypes, vocabulary);
    }

    public LoadEnvironment withActiveFeatures(Set<String> features) {
        return new LoadEnvironment(mcVersion, platform, loadedModIds, features, resourceTypes, vocabulary);
    }

    public LoadEnvironment withMcVersion(SemanticVersion version) {
        return new LoadEnvironment(version, platform, loadedModIds, activeFeatures, resourceTypes, vocabulary);
    }

    public LoadEnvironment withPlatform(Platform newPlatform) {
        return new LoadEnvironment(mcVersion, newPlatform, loadedModIds, activeFeatures, resourceTypes, vocabulary);
    }
}
