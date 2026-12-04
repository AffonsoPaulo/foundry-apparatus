package dev.affonso.foundryapparatus.core.integration;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.api.ResourceTypeDescriptor;
import dev.affonso.foundryapparatus.core.api.VocabularyDescriptors.VocabularyDescriptor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What one extension registers while the window is open. A second registration of the same id is refused and recorded as
 * a problem (never an exception escaping into the game's startup); the first registration wins.
 */
public final class ExtensionStagingArea {

    private final Map<Identifier, Registered<ResourceTypeDescriptor>> resourceTypes = new TreeMap<>();
    private final Map<String, Registered<VocabularyDescriptor>> vocabulary = new TreeMap<>();
    private final List<String> problems = new ArrayList<>();
    private Identifier owner;

    /** A registration and the extension that made it. */
    public record Registered<T>(Identifier owner, T value) {
    }

    ExtensionStagingArea() {
    }

    void owner(Identifier owner) {
        this.owner = owner;
    }

    public void resourceType(ResourceTypeDescriptor descriptor) {
        Registered<ResourceTypeDescriptor> previous = resourceTypes.putIfAbsent(descriptor.id(), new Registered<>(owner, descriptor));
        if (previous != null) {
            problems.add("resource type " + descriptor.id() + " registered by " + owner + " is already registered by " + previous.owner());
        }
    }

    public void vocabulary(VocabularyDescriptor descriptor) {
        String key = descriptor.kindName() + " " + descriptor.id();
        Registered<VocabularyDescriptor> previous = vocabulary.putIfAbsent(key, new Registered<>(owner, descriptor));
        if (previous != null) {
            problems.add(key + " registered by " + owner + " is already registered by " + previous.owner());
        }
    }

    Map<Identifier, Registered<ResourceTypeDescriptor>> resourceTypes() {
        return resourceTypes;
    }

    Map<String, Registered<VocabularyDescriptor>> vocabulary() {
        return vocabulary;
    }

    List<String> problems() {
        return problems;
    }
}
