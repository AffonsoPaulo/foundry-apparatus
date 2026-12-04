package dev.affonso.foundryapparatus.core.model;

import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RelativeFace;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.SideMode;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

/**
 * How a storage meets automation and the player ({@code automation} of a storage).
 *
 * @param exposed {@code false} keeps the storage internal: no pipe, hopper, cable or hatch reaches it and it has no side
 *     configuration
 * @param manual whether the player may move resources by hand in the screen (slots, buckets on gauges, the experience bar)
 * @param maxInputPerTick most that automation may put in per game tick, all faces and hatches together; absent = unlimited
 * @param maxOutputPerTick most that automation may take out per game tick; absent = unlimited
 * @param defaultSides this storage's own default modes, over the machine's {@code default_sides}
 * @param sideModes modes a face may take for this storage (the player cycles through these only)
 */
public record AutomationSpec(boolean exposed, boolean manual, OptionalLong maxInputPerTick, OptionalLong maxOutputPerTick,
        Map<RelativeFace, SideMode> defaultSides, Set<SideMode> sideModes) {

    public static final AutomationSpec DEFAULT = new AutomationSpec(true, true, OptionalLong.empty(), OptionalLong.empty(),
            Map.of(), EnumSet.allOf(SideMode.class));

    public AutomationSpec {
        EnumMap<RelativeFace, SideMode> sides = new EnumMap<>(RelativeFace.class);
        sides.putAll(defaultSides);
        defaultSides = Collections.unmodifiableMap(sides);
        sideModes = sideModes.isEmpty() ? Collections.unmodifiableSet(EnumSet.allOf(SideMode.class))
                : Collections.unmodifiableSet(EnumSet.copyOf(sideModes));
    }

    /** Whether automation moves through this storage at a limited rate. */
    public boolean limited() {
        return maxInputPerTick.isPresent() || maxOutputPerTick.isPresent();
    }
}
