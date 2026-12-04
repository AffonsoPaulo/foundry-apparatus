package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.ResourceTypeRegistry;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Resource types and vocabulary contributed by extensions (M1). Registration happens once, in a window opened before
 * validation pass 1 of the startup load; extensions run in id order, then the registry is frozen and only read-only views
 * remain ({@link ResourceTypeRegistry}, {@link VocabularyRegistry}). Pure {@code :core}, deterministic on every OS.
 */
public final class ExtensionRegistry {

    private final ResourceTypeRegistry resourceTypes;
    private final VocabularyRegistry vocabulary;
    private final Map<Identifier, Identifier> resourceTypeOwners;
    private final List<String> problems;

    private ExtensionRegistry(ResourceTypeRegistry resourceTypes, VocabularyRegistry vocabulary, Map<Identifier, Identifier> owners,
            List<String> problems) {
        this.resourceTypes = resourceTypes;
        this.vocabulary = vocabulary;
        this.resourceTypeOwners = Map.copyOf(owners);
        this.problems = List.copyOf(problems);
    }

    /** Opens the window, runs every extension in id order (built-in included by the caller) and freezes the result. */
    public static ExtensionRegistry freeze(List<? extends FoundryExtension> extensions) {
        ExtensionStagingArea area = new ExtensionStagingArea();
        List<FoundryExtension> ordered = new ArrayList<>(extensions);
        ordered.sort(Comparator.comparing(FoundryExtension::id));
        for (FoundryExtension extension : ordered) {
            area.owner(extension.id());
            try {
                extension.register(area);
            } catch (RuntimeException e) {
                area.problems().add("extension " + extension.id() + " failed while registering: " + e);
            }
        }
        List<ResourceTypeDescriptor> types = area.resourceTypes().values().stream().map(ExtensionStagingArea.Registered::value).toList();
        List<VocabularyDescriptor> words = area.vocabulary().values().stream().map(ExtensionStagingArea.Registered::value).toList();
        Map<Identifier, Identifier> owners = new java.util.TreeMap<>();
        area.resourceTypes().forEach((id, r) -> owners.put(id, r.owner()));
        return new ExtensionRegistry(ResourceTypeRegistry.of(types), VocabularyRegistry.of(words), owners, area.problems());
    }

    /** The built-in extension only (the base resource types and the built-in vocabulary). */
    public static ExtensionRegistry builtIn() {
        return freeze(List.of(new BuiltInFoundryExtension()));
    }

    public ResourceTypeRegistry resourceTypes() {
        return resourceTypes;
    }

    public VocabularyRegistry vocabulary() {
        return vocabulary;
    }

    /** The extension that registered a resource type. */
    public Optional<Identifier> owner(Identifier resourceType) {
        return Optional.ofNullable(resourceTypeOwners.get(resourceType));
    }

    /** Refused or failed registrations, in order. */
    public List<String> problems() {
        return problems;
    }
}
