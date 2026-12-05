package dev.affonso.foundryapparatus.core.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.StructurePattern;
import dev.affonso.foundryapparatus.core.multiblock.AutoBuildPlanner;
import dev.affonso.foundryapparatus.core.multiblock.BlockPosKey;
import dev.affonso.foundryapparatus.core.multiblock.FormationFailureReason;
import dev.affonso.foundryapparatus.core.multiblock.FormationResult;
import dev.affonso.foundryapparatus.core.multiblock.MismatchKind;
import dev.affonso.foundryapparatus.core.multiblock.MismatchReport;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockManager;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** T015: shared walls (FR-010), exclusive positions, idempotent unforming, mismatch reports and the auto-build plan. */
class WallSharingOwnershipTest {

    private static final Identifier SHARING = Identifier.parse("test:sharing_tank");
    private static final Identifier LONER = Identifier.parse("test:lone_tank");
    private static final Identifier LONG = Identifier.parse("test:long_tank");
    private static final Identifier CASING = Identifier.parse("test:casing");
    private static final Identifier LOG = Identifier.parse("minecraft:oak_log");

    /** Blocks by position; every chunk loaded. */
    static final class World implements WorldView {
        final Map<Long, Identifier> blocks = new HashMap<>();
        final Map<Long, Map<String, String>> properties = new HashMap<>();

        void set(int x, Identifier block) {
            blocks.put(BlockPosKey.pack(x, 64, 0), block);
        }

        void clear(int x) {
            blocks.remove(BlockPosKey.pack(x, 64, 0));
        }

        @Override
        public BlockMatchInfo getBlockAt(long pos) {
            Identifier block = blocks.get(pos);
            return new BlockMatchInfo(block == null ? Identifier.parse("minecraft:air") : block, Set.of(),
                    properties.getOrDefault(pos, Map.of()), block == null, false);
        }

        @Override
        public boolean isChunkLoaded(long pos) {
            return true;
        }

        @Override
        public EnvironmentSnapshot getEnvironmentAt(long pos) {
            throw new UnsupportedOperationException();
        }
    }

    private static long at(int x) {
        return BlockPosKey.pack(x, 64, 0);
    }

    /** "CKC" along X: a casing on each side of the controller. Two tanks two blocks apart share the casing between them. */
    private static MultiblockCarrier tank(boolean wallSharing) {
        StructurePattern pattern = new StructurePattern(List.of(List.of("CKC")),
                Map.of('K', new PatternKeyEntry(Optional.empty(), Optional.empty(), Map.of(), true, false, null),
                        'C', new PatternKeyEntry(Optional.of(CASING), Optional.empty(), Map.of(), false, false, null)));
        Set<RotationMode> none = EnumSet.of(RotationMode.NONE);
        return new MultiblockCarrier(FormationMode.CONTROLLER, Optional.empty(), pattern, none, false, Optional.empty(), wallSharing,
                true, MultiblockCarrier.computeVariants(pattern, none, false));
    }

    /** A controller and 99 casings along X, the 100th position a log standing on its Y axis. */
    private static MultiblockCarrier longTank() {
        StringBuilder row = new StringBuilder("K");
        row.append("C".repeat(98)).append('L');
        StructurePattern pattern = new StructurePattern(List.of(List.of(row.toString())),
                Map.of('K', new PatternKeyEntry(Optional.empty(), Optional.empty(), Map.of(), true, false, null),
                        'C', new PatternKeyEntry(Optional.of(CASING), Optional.empty(), Map.of(), false, false, null),
                        'L', new PatternKeyEntry(Optional.of(LOG), Optional.empty(), Map.of("axis", "y"), false, false, null)));
        Set<RotationMode> none = EnumSet.of(RotationMode.NONE);
        return new MultiblockCarrier(FormationMode.CONTROLLER, Optional.empty(), pattern, none, false, Optional.empty(), false, true,
                MultiblockCarrier.computeVariants(pattern, none, false));
    }

    private static MultiblockManager manager(World w) {
        Map<Identifier, MultiblockCarrier> defs = Map.of(SHARING, tank(true), LONER, tank(false), LONG, longTank());
        return new MultiblockManager(w, id -> Optional.ofNullable(defs.get(id)));
    }

    /** Places a tank's controller (machine id as block) at x with casings on both sides. */
    private static void tankAt(World w, int x, Identifier machine) {
        w.set(x - 1, CASING);
        w.set(x, machine);
        w.set(x + 1, CASING);
    }

    @Test
    void twoWallSharingTanksShareTheCasingBetweenThem() {
        World w = new World();
        tankAt(w, 1, SHARING);
        tankAt(w, 3, SHARING);
        MultiblockManager m = manager(w);
        assertTrue(m.tryForm(at(1), SHARING, true).success());
        assertTrue(m.tryForm(at(3), SHARING, true).success());
        assertEquals(Set.of(at(1), at(3)), m.index().ownersAt(at(2)));
        assertEquals(1, m.index().sharedPositions(at(1)).length);
    }

    @Test
    void threeTanksInARowShareTwoCasings() {
        World w = new World();
        tankAt(w, 1, SHARING);
        tankAt(w, 3, SHARING);
        tankAt(w, 5, SHARING);
        MultiblockManager m = manager(w);
        for (int x : new int[] {1, 3, 5}) {
            assertTrue(m.tryForm(at(x), SHARING, true).success(), "tank at " + x);
        }
        assertEquals(Set.of(at(1), at(3)), m.index().ownersAt(at(2)));
        assertEquals(Set.of(at(3), at(5)), m.index().ownersAt(at(4)));
        assertEquals(2, m.index().sharedPositions(at(3)).length);
    }

    @Test
    void sharingNeedsBothSidesAndNeitherSideIsTheOldOverlap() {
        World w = new World();
        tankAt(w, 1, SHARING);
        tankAt(w, 3, LONER);
        MultiblockManager m = manager(w);
        assertTrue(m.tryForm(at(1), SHARING, true).success());
        FormationResult refused = m.tryForm(at(3), LONER, true);
        assertEquals(FormationFailureReason.WALL_SHARING_NOT_ALLOWED, refused.failure().orElseThrow().reason());
        assertEquals(at(2), refused.failure().orElseThrow().pos());
        assertEquals(SHARING.toString(), refused.failure().orElseThrow().found(), "names the machine already there");
        assertEquals(MismatchKind.OWNED_BY_OTHER_MULTIBLOCK, refused.failure().orElseThrow().kind());

        World w2 = new World();
        tankAt(w2, 1, LONER);
        tankAt(w2, 3, SHARING);
        MultiblockManager m2 = manager(w2);
        assertTrue(m2.tryForm(at(1), LONER, true).success());
        assertEquals(FormationFailureReason.WALL_SHARING_NOT_ALLOWED,
                m2.tryForm(at(3), SHARING, true).failure().orElseThrow().reason(), "asymmetric the other way too");

        World w3 = new World();
        tankAt(w3, 1, LONER);
        tankAt(w3, 3, LONER);
        MultiblockManager m3 = manager(w3);
        assertTrue(m3.tryForm(at(1), LONER, true).success());
        assertEquals(FormationFailureReason.OVERLAPPING_MULTIBLOCK, m3.tryForm(at(3), LONER, true).failure().orElseThrow().reason());
    }

    @Test
    void aHatchIsNeverShared() {
        World w = new World();
        tankAt(w, 1, SHARING);
        tankAt(w, 3, SHARING);
        MultiblockManager m = manager(w);
        m.setExclusiveParts(pos -> pos == at(2)); // the casing between them is a hatch
        assertTrue(m.tryForm(at(1), SHARING, true).success());
        FormationResult refused = m.tryForm(at(3), SHARING, true);
        assertEquals(FormationFailureReason.EXCLUSIVE_POSITION_OWNED, refused.failure().orElseThrow().reason());
        assertEquals(List.of(), m.check(at(1), SHARING, 8), "the first tank is formed");
        assertEquals(FormationFailureReason.EXCLUSIVE_POSITION_OWNED, m.check(at(3), SHARING, 8).get(0).reason(),
                "the check reports the same reason");
    }

    @Test
    void breakingASharedBlockUnformsEveryOwnerAndAnOwnBlockOnlyItsTank() {
        World w = new World();
        tankAt(w, 1, SHARING);
        tankAt(w, 3, SHARING);
        MultiblockManager m = manager(w);
        m.tryForm(at(1), SHARING, true);
        m.tryForm(at(3), SHARING, true);

        w.clear(0); // the first tank's own casing
        List<MultiblockEvent> own = m.onBlockMutated(at(0));
        assertEquals(1, own.size());
        assertTrue(m.assembly(at(3)).isPresent(), "the neighbour keeps running");
        assertEquals(Set.of(at(3)), m.index().ownersAt(at(2)), "and keeps the casing they shared");

        w.set(0, CASING);
        assertTrue(m.tryForm(at(1), SHARING, true).success(), "rebuilt, it shares again");
        w.clear(2);
        List<MultiblockEvent> shared = m.onBlockMutated(at(2));
        assertEquals(2, shared.stream().filter(e -> e instanceof MultiblockEvent.Unformed).count(), "both unform in the same call");
        assertFalse(m.index().isOwned(at(2)));
    }

    @Test
    void unformingTwiceInOneTickDoesNothingMore() {
        World w = new World();
        tankAt(w, 1, SHARING);
        tankAt(w, 3, SHARING);
        MultiblockManager m = manager(w);
        m.tryForm(at(1), SHARING, true);
        m.tryForm(at(3), SHARING, true);
        // an explosion removes three blocks of the same structures at once: each is reported, nothing unforms twice
        w.clear(0);
        w.clear(2);
        w.clear(4);
        int unformed = 0;
        for (int x : new int[] {0, 2, 4}) {
            unformed += (int) m.onBlockMutated(at(x)).stream().filter(e -> e instanceof MultiblockEvent.Unformed).count();
        }
        assertEquals(2, unformed, "one unforming per structure");
        assertTrue(m.unform(at(1)).isEmpty(), "and unforming again finds nothing");
        assertEquals(0, m.index().size());
    }

    @Test
    void aNinthOwnerIsRefused() {
        dev.affonso.foundryapparatus.core.multiblock.BlockOwnershipIndex index = new dev.affonso.foundryapparatus.core.multiblock.BlockOwnershipIndex();
        var walls = new dev.affonso.foundryapparatus.core.multiblock.BlockOwnershipIndex.OwnerRules(true, new long[0]);
        for (long owner = 1; owner <= 8; owner++) {
            index.claim(owner, new long[] {500}, walls);
        }
        assertEquals(FormationFailureReason.OVERLAPPING_MULTIBLOCK, index.conflict(9, new long[] {500}, walls).orElseThrow().reason());
    }

    /** A shared casing turned into a hatch while both are formed: exactly one structure keeps it. */
    @Test
    void aSharedBlockThatBecomesAHatchEndsWithOneOwner() {
        World w = new World();
        tankAt(w, 1, SHARING);
        tankAt(w, 3, SHARING);
        MultiblockManager m = manager(w);
        m.tryForm(at(1), SHARING, true);
        m.tryForm(at(3), SHARING, true);
        m.setExclusiveParts(pos -> pos == at(2));
        List<MultiblockEvent> events = m.onBlockMutated(at(2));
        assertEquals(1, events.stream().filter(e -> e instanceof MultiblockEvent.Unformed).count(), "one gives the hatch up");
        assertEquals(1, m.index().ownersAt(at(2)).size());
    }

    /** The second tank's chunk was unloaded while the shared block changed: loading it again finds the change. */
    @Test
    void reloadingAChunkFindsASharedBlockChangedMeanwhile() {
        World w = new World();
        tankAt(w, 1, SHARING);
        tankAt(w, 3, SHARING);
        MultiblockManager m = manager(w);
        m.tryForm(at(1), SHARING, true);
        m.tryForm(at(3), SHARING, true);
        var transform = m.assembly(at(3)).orElseThrow().transform();
        m.unload(at(3)); // its host's chunk unloaded
        w.set(2, LOG);
        assertEquals(1, m.onBlockMutated(at(2)).size(), "the loaded tank unforms");
        Optional<MultiblockEvent> back = m.restore(at(3), SHARING, transform);
        MultiblockEvent.Unformed u = (MultiblockEvent.Unformed) back.orElseThrow();
        assertEquals(FormationFailureReason.PATTERN_MISMATCH, u.failure().reason());
        assertEquals(at(2), u.failure().pos());
    }

    @Test
    void theReportListsAtMostTheLimitAndCountsEveryProblem() {
        World w = new World();
        w.set(0, LONG);
        for (int x = 1; x < 20; x++) {
            w.set(x, CASING);
        }
        w.set(20, LOG); // a wrong block where a casing goes
        w.set(99, LOG);
        w.properties.put(at(99), Map.of("axis", "x")); // the right block lying the wrong way
        MultiblockManager m = manager(w);
        MismatchReport report = m.report(at(0), LONG, MismatchReport.MAX_SHOWN);
        assertEquals(80, report.total(), "positions 20..99");
        assertEquals(MismatchReport.MAX_SHOWN, report.shown().size());
        assertEquals(MismatchKind.WRONG_BLOCK, report.shown().get(0).kind());
        assertEquals(MismatchKind.MISSING, report.shown().get(1).kind());
        MismatchReport all = m.report(at(0), LONG, 100);
        assertEquals(MismatchKind.WRONG_STATE, all.shown().get(79).kind());
    }

    @Test
    void theAutoBuildPlanSkipsWhatIsThereAndReportsWhatIsInTheWay() {
        World w = new World();
        w.set(0, LONG);
        w.set(1, CASING);
        w.set(2, LOG); // in the way
        MultiblockCarrier c = longTank();
        List<AutoBuildPlanner.PlacementStep> plan = AutoBuildPlanner.plan(LONG, c, c.variants().get(0), w, at(0));
        assertEquals(98, plan.size(), "98 to fill: the controller and the casing already there are skipped");
        assertEquals(at(2), plan.get(0).pos());
        assertEquals(AutoBuildPlanner.StepKind.OBSTRUCTED, plan.get(0).kind());
        assertEquals(AutoBuildPlanner.StepKind.PLACE, plan.get(1).kind());
        assertEquals(at(99), plan.get(97).pos(), "ordered along X on one row");
    }
}
