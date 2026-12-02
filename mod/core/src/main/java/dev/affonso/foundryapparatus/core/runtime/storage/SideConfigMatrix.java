package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The side configuration of a machine, per storage: for every storage, the mode of each relative face (input, output,
 * both or blocked), like Industrial Foregoing's per-inventory faces. The definition's {@code default_sides} is the
 * default of every storage (faces it does not list are {@code both}); a player may change any storage's faces when the
 * definition allows it. Only deviations from the defaults are persisted.
 */
public final class SideConfigMatrix {

    private final EnumMap<RelativeFace, SideMode> defaults = new EnumMap<>(RelativeFace.class);
    private final Map<String, EnumMap<RelativeFace, SideMode>> current = new LinkedHashMap<>();
    private final boolean editable;

    public SideConfigMatrix(Map<RelativeFace, SideMode> defaultSides, List<String> storageIds, boolean editable) {
        for (RelativeFace face : RelativeFace.values()) {
            defaults.put(face, defaultSides.getOrDefault(face, SideMode.BOTH));
        }
        for (String id : storageIds) {
            current.put(id, new EnumMap<>(defaults));
        }
        this.editable = editable;
    }

    public boolean editable() {
        return editable;
    }

    public List<String> storageIds() {
        return List.copyOf(current.keySet());
    }

    /** The mode of a storage on a face (the default for a storage the matrix does not know). */
    public SideMode mode(String storageId, RelativeFace face) {
        EnumMap<RelativeFace, SideMode> faces = current.get(storageId);
        return faces == null ? defaults.get(face) : faces.get(face);
    }

    public static boolean allowsInsertion(SideMode mode) {
        return mode == SideMode.IN || mode == SideMode.BOTH;
    }

    public static boolean allowsExtraction(SideMode mode) {
        return mode == SideMode.OUT || mode == SideMode.BOTH;
    }

    /** Applies a player edit; false when the definition does not allow it or the storage is unknown. */
    public boolean set(String storageId, RelativeFace face, SideMode mode) {
        EnumMap<RelativeFace, SideMode> faces = current.get(storageId);
        if (!editable || faces == null) {
            return false;
        }
        faces.put(face, mode);
        return true;
    }

    /** Puts every storage back on the defaults; false when the definition does not allow edits. */
    public boolean reset() {
        if (!editable) {
            return false;
        }
        current.replaceAll((id, faces) -> new EnumMap<>(defaults));
        return true;
    }

    /** Faces that differ from the defaults, per storage (storages without deviations are left out). */
    public Map<String, Map<RelativeFace, SideMode>> deviations() {
        Map<String, Map<RelativeFace, SideMode>> out = new LinkedHashMap<>();
        current.forEach((id, faces) -> {
            Map<RelativeFace, SideMode> changed = new EnumMap<>(RelativeFace.class);
            faces.forEach((face, mode) -> {
                if (mode != defaults.get(face)) {
                    changed.put(face, mode);
                }
            });
            if (!changed.isEmpty()) {
                out.put(id, Collections.unmodifiableMap(changed));
            }
        });
        return Collections.unmodifiableMap(out);
    }

    /**
     * Replaces the configuration with the defaults plus saved deviations (ignored when the definition no longer allows
     * edits; deviations of storages the machine no longer has are dropped).
     */
    public void restore(Map<String, Map<RelativeFace, SideMode>> deviations) {
        current.replaceAll((id, faces) -> new EnumMap<>(defaults));
        if (!editable) {
            return;
        }
        deviations.forEach((id, faces) -> {
            EnumMap<RelativeFace, SideMode> target = current.get(id);
            if (target != null) {
                target.putAll(faces);
            }
        });
    }
}
