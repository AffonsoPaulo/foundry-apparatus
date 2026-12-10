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
 * @param autoEject whether the machine starts pushing this storage's contents out of its output faces into neighbours
 * @param autoPull whether the machine starts pulling into this storage from neighbours on its input faces
 * @param autoInterval ticks between retries while an automatic transfer is waiting (a full neighbour, an empty source)
 * @param activeWhile a boolean variable of the machine: automatic eject and pull (and an item machine's charging) run only
 *     while it is true; empty: always
 */
public record AutomationSpec(boolean exposed, boolean manual, OptionalLong maxInputPerTick, OptionalLong maxOutputPerTick,
        Map<RelativeFace, SideMode> defaultSides, Set<SideMode> sideModes, boolean autoEject, boolean autoPull, int autoInterval,
        java.util.Optional<String> activeWhile) {

    public AutomationSpec(boolean exposed, boolean manual, OptionalLong maxInputPerTick, OptionalLong maxOutputPerTick,
            Map<RelativeFace, SideMode> defaultSides, Set<SideMode> sideModes, boolean autoEject, boolean autoPull, int autoInterval) {
        this(exposed, manual, maxInputPerTick, maxOutputPerTick, defaultSides, sideModes, autoEject, autoPull, autoInterval,
                java.util.Optional.empty());
    }

    /** Retry interval when none is declared: once a second. */
    public static final int DEFAULT_AUTO_INTERVAL = 20;

    public static final AutomationSpec DEFAULT = new AutomationSpec(true, true, OptionalLong.empty(), OptionalLong.empty(),
            Map.of(), EnumSet.allOf(SideMode.class), false, false, DEFAULT_AUTO_INTERVAL);

    public AutomationSpec(boolean exposed, boolean manual, OptionalLong maxInputPerTick, OptionalLong maxOutputPerTick,
            Map<RelativeFace, SideMode> defaultSides, Set<SideMode> sideModes) {
        this(exposed, manual, maxInputPerTick, maxOutputPerTick, defaultSides, sideModes, false, false, DEFAULT_AUTO_INTERVAL);
    }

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
