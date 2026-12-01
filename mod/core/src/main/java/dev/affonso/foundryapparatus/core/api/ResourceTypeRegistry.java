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

    private ResourceTypeRegistry(SortedMap<Identifier, ResourceTypeDescriptor> types) {
        this.types = Collections.unmodifiableSortedMap(types);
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
