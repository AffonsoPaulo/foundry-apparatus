package dev.affonso.foundryapparatus.core.api;

import java.util.Collection;
import java.util.Collections;
import java.util.Optional;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/** Read-only view of the registered resource types. */
public final class ResourceTypeRegistry {

    private final SortedMap<Identifier, ResourceTypeDescriptor> types;
    private final java.util.Set<String> unavailableNamespaces;

    private ResourceTypeRegistry(SortedMap<Identifier, ResourceTypeDescriptor> types) {
        this(types, java.util.Set.of());
    }

    private ResourceTypeRegistry(SortedMap<Identifier, ResourceTypeDescriptor> types, java.util.Set<String> unavailableNamespaces) {
        this.types = Collections.unmodifiableSortedMap(types);
        this.unavailableNamespaces = java.util.Set.copyOf(unavailableNamespaces);
    }

    /**
     * This registry, noting the namespaces of installed mods whose extension failed to register (spec 004): their types
     * are unavailable, like those of a missing optional mod ({@code FA-COMPAT-001}), not unknown.
     */
    public ResourceTypeRegistry withUnavailableNamespaces(java.util.Set<String> namespaces) {
        return new ResourceTypeRegistry(new TreeMap<>(types), namespaces);
    }

    /** Namespaces whose mod is installed but whose extension failed to register. */
    public java.util.Set<String> unavailableNamespaces() {
        return unavailableNamespaces;
    }

    /** A registry containing the given descriptors; duplicate ids are rejected. */
    public static ResourceTypeRegistry of(Collection<ResourceTypeDescriptor> descriptors) {
        SortedMap<Identifier, ResourceTypeDescriptor> map = new TreeMap<>();
        for (ResourceTypeDescriptor d : descriptors) {
            if (map.put(d.id(), d) != null) {
                throw new IllegalArgumentException("Duplicate resource type: " + d.id());
            }
        }
        return new ResourceTypeRegistry(map);
    }

    /** A registry with only the base resource types. */
    public static ResourceTypeRegistry baseTypes() {
        return of(ResourceTypeDescriptor.baseTypes());
    }

    public Optional<ResourceTypeDescriptor> find(Identifier id) {
        return Optional.ofNullable(types.get(id));
    }

    public SortedSet<Identifier> ids() {
        return Collections.unmodifiableSortedSet(new TreeSet<>(types.keySet()));
    }
}
