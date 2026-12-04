package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Set;
import java.util.EnumSet;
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
    /** Each storage's defaults: its own {@code default_sides} over the machine's, kept within its allowed modes. */
    private final Map<String, EnumMap<RelativeFace, SideMode>> storageDefaults = new LinkedHashMap<>();
    private final Map<String, Set<SideMode>> allowed = new LinkedHashMap<>();
    private final Map<String, EnumMap<RelativeFace, SideMode>> current = new LinkedHashMap<>();
    private final boolean editable;

    public SideConfigMatrix(Map<RelativeFace, SideMode> defaultSides, List<String> storageIds, boolean editable) {
        this(defaultSides, storageIds, editable, Map.of(), Map.of());
    }

    /**
     * @param storageSides per storage, its own defaults over {@code defaultSides}
     * @param storageModes per storage, the modes its faces may take (absent or empty: all four)
     */
    public SideConfigMatrix(Map<RelativeFace, SideMode> defaultSides, List<String> storageIds, boolean editable,
            Map<String, Map<RelativeFace, SideMode>> storageSides, Map<String, Set<SideMode>> storageModes) {
        for (RelativeFace face : RelativeFace.values()) {
            defaults.put(face, defaultSides.getOrDefault(face, SideMode.BOTH));
        }
        for (String id : storageIds) {
            Set<SideMode> modes = storageModes.getOrDefault(id, Set.of());
            modes = modes.isEmpty() ? EnumSet.allOf(SideMode.class) : EnumSet.copyOf(modes);
            allowed.put(id, Collections.unmodifiableSet(modes));
            EnumMap<RelativeFace, SideMode> own = new EnumMap<>(RelativeFace.class);
            Map<RelativeFace, SideMode> declared = storageSides.getOrDefault(id, Map.of());
            for (RelativeFace face : RelativeFace.values()) {
                own.put(face, within(declared.getOrDefault(face, defaults.get(face)), modes));
            }
            storageDefaults.put(id, own);
            current.put(id, new EnumMap<>(own));
        }
        this.editable = editable;
    }

    /**
     * The mode itself when allowed; otherwise the closest allowed one: {@code both} narrows to {@code in}, then {@code out};
     * anything else falls back to {@code none}, then to the first allowed mode.
     */
    private static SideMode within(SideMode mode, Set<SideMode> modes) {
        if (modes.contains(mode)) {
            return mode;
        }
        if (mode == SideMode.BOTH) {
            for (SideMode narrower : List.of(SideMode.IN, SideMode.OUT)) {
                if (modes.contains(narrower)) {
                    return narrower;
                }
            }
        }
        return modes.contains(SideMode.NONE) ? SideMode.NONE : modes.iterator().next();
    }

    /** The modes a face may take for this storage (all four for a storage the matrix does not know). */
    public Set<SideMode> allowedModes(String storageId) {
        return allowed.getOrDefault(storageId, EnumSet.allOf(SideMode.class));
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

    /** Applies a player edit; false when the definition does not allow it, the storage is unknown or the mode is not allowed. */
    public boolean set(String storageId, RelativeFace face, SideMode mode) {
        EnumMap<RelativeFace, SideMode> faces = current.get(storageId);
        if (!editable || faces == null || !allowed.get(storageId).contains(mode)) {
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
        current.replaceAll((id, faces) -> new EnumMap<>(storageDefaults.get(id)));
        return true;
    }

    /** Faces that differ from the defaults, per storage (storages without deviations are left out). */
    public Map<String, Map<RelativeFace, SideMode>> deviations() {
        Map<String, Map<RelativeFace, SideMode>> out = new LinkedHashMap<>();
        current.forEach((id, faces) -> {
            Map<RelativeFace, SideMode> changed = new EnumMap<>(RelativeFace.class);
            EnumMap<RelativeFace, SideMode> own = storageDefaults.get(id);
            faces.forEach((face, mode) -> {
                if (mode != own.get(face)) {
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
     * edits; deviations of storages the machine no longer has, and modes the storage no longer allows, are dropped).
     */
    public void restore(Map<String, Map<RelativeFace, SideMode>> deviations) {
        current.replaceAll((id, faces) -> new EnumMap<>(storageDefaults.get(id)));
        if (!editable) {
            return;
        }
        deviations.forEach((id, faces) -> {
            EnumMap<RelativeFace, SideMode> target = current.get(id);
            if (target != null) {
                Set<SideMode> modes = allowed.get(id);
                faces.forEach((face, mode) -> {
                    if (modes.contains(mode)) {
                        target.put(face, mode);
                    }
                });
            }
        });
    }
}
