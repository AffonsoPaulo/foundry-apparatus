package dev.affonso.foundryapparatus.core.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView.BlockMatchInfo;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What the auto-builder has to place to complete a structure in one orientation (spec 003 US3): every position of the
 * pattern that does not hold the right block yet, bottom layer first, then by Z, then by X (Y→Z→X), so a builder working
 * through the list never places a block that floats over a gap it fills later. Pure: it reads the world and plans; the
 * platform places, checks protection and takes the items.
 */
public final class AutoBuildPlanner {

    private AutoBuildPlanner() {
    }

    /** Why a position is in the plan. */
    public enum StepKind {
        /** Nothing there: place the block. */
        PLACE,
        /** Another block is in the way: the builder never breaks it, it reports it. */
        OBSTRUCTED
    }

    /**
     * One position to fill.
     *
     * @param pos packed world position
     * @param entry the pattern key entry wanted there (block or tag, with properties already turned by the orientation
     *     when the builder places it)
     * @param expected readable form of what is wanted, for reports
     */
    public record PlacementStep(long pos, char symbol, PatternKeyEntry entry, String expected, StepKind kind) {
    }

    /**
     * The steps to complete the structure anchored at {@code anchor} in {@code variant}. The controller symbol is never in
     * the plan (the controller is where the builder starts); positions in unloaded chunks are left out.
     */
    public static List<PlacementStep> plan(Identifier machineId, MultiblockCarrier carrier, TransformedPatternVariant variant,
            WorldView world, long anchor) {
        PatternTransform transform = new PatternTransform(variant.rotation(), variant.mirrored());
        List<PlacementStep> steps = new ArrayList<>();
        for (PatternOffset o : variant.offsets()) {
            PatternKeyEntry entry = carrier.pattern().key().get(o.symbol());
            if (entry == null || entry.controller()) {
                continue;
            }
            long pos = BlockPosKey.offset(anchor, o.dx(), o.dy(), o.dz());
            if (!world.isChunkLoaded(pos)) {
                continue;
            }
            BlockMatchInfo found = world.getBlockAt(pos);
            if (MultiblockMatcher.matches(machineId, entry, found, transform, false)) {
                continue;
            }
            steps.add(new PlacementStep(pos, o.symbol(), entry, MultiblockMatcher.expected(machineId, entry),
                    found.air() ? StepKind.PLACE : StepKind.OBSTRUCTED));
        }
        steps.sort(Comparator.comparingInt((PlacementStep s) -> BlockPosKey.y(s.pos()))
                .thenComparingInt(s -> BlockPosKey.z(s.pos()))
                .thenComparingInt(s -> BlockPosKey.x(s.pos())));
        return List.copyOf(steps);
    }
}
