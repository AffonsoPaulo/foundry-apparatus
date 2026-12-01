package dev.affonso.foundryapparatus.core.model;

import java.util.Optional;

/** Physical properties of a block (machine, controller or auxiliary block). */
public record BlockPhysicalProperties(
        double hardness,
        double blastResistance,
        int lightLevel,
        Optional<String> miningTool,
        boolean requiresCorrectTool) {

    /** Defaults applied when {@code properties} is omitted. */
    public static final BlockPhysicalProperties DEFAULT = new BlockPhysicalProperties(3.5, 6.0, 0, Optional.empty(), false);
}
