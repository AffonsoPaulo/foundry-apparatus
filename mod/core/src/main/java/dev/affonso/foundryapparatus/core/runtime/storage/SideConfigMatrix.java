package dev.affonso.foundryapparatus.core.runtime.storage;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-face bindings of a machine, initialized from the definition's {@code default_sides} (faces not listed default to
 * {@code BOTH} over all storages). Players may edit it only when the definition allows it. Only deviations from the
 * defaults are persisted (host payload {@code side_config}).
 */
public final class SideConfigMatrix {

    private final Map<RelativeFace, FaceBinding> defaults;
    private final Map<RelativeFace, FaceBinding> current;
    private final boolean editable;

    public SideConfigMatrix(Map<RelativeFace, SideMode> defaultSides, boolean editable) {
        this.defaults = new EnumMap<>(RelativeFace.class);
        for (RelativeFace face : RelativeFace.values()) {
            defaults.put(face, new FaceBinding(defaultSides.getOrDefault(face, SideMode.BOTH), List.of()));
        }
        this.current = new EnumMap<>(defaults);
        this.editable = editable;
    }

    public FaceBinding binding(RelativeFace face) {
        return current.get(face);
    }

    public boolean editable() {
        return editable;
    }

    /** Applies a player edit; returns {@code false} when the definition does not allow side configuration. */
    public boolean set(RelativeFace face, FaceBinding binding) {
        if (!editable) {
            return false;
        }
        current.put(face, binding);
        return true;
    }

    /** Deviations from the defaults, for the host payload. */
    public Map<RelativeFace, FaceBinding> deviations() {
        Map<RelativeFace, FaceBinding> out = new LinkedHashMap<>();
        for (RelativeFace face : RelativeFace.values()) {
            if (!current.get(face).equals(defaults.get(face))) {
                out.put(face, current.get(face));
            }
        }
        return Collections.unmodifiableMap(out);
    }

    /** Restores saved deviations (ignored when the definition no longer allows edits). */
    public void restore(Map<RelativeFace, FaceBinding> deviations) {
        if (editable) {
            current.putAll(deviations);
        }
    }
}
