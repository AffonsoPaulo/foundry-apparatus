package dev.affonso.foundryapparatus.core.multiblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.AssemblyToolRequirement;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.RotationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.StructurePattern;
import dev.affonso.foundryapparatus.core.model.ComponentSpec;
import dev.affonso.foundryapparatus.core.runtime.port.EnvironmentSnapshot;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** T018: matching in every orientation, ownership, chunk pauses, event-driven invalidation and revalidation. */
class MultiblockOwnershipTest {

    private static final Identifier FURNACE = Identifier.parse("test:furnace");
    private static final Identifier ALTAR = Identifier.parse("test:altar");
    private static final Identifier CASING = Identifier.parse("test:casing");
    private static final Identifier GLASS = Identifier.parse("minecraft:glass");
    private static final Identifier STONE = Identifier.parse("minecraft:stone_bricks");
    private static final Identifier LODESTONE = Identifier.parse("minecraft:lodestone");
    private static final Identifier WRENCH = Identifier.parse("test:wrench");

    /** A tiny world: blocks by position, and which chunks are loaded (all of them unless unloaded). */
    static final class FakeWorld implements WorldView {
        final Map<Long, Identifier> blocks = new HashMap<>();
        final Set<Long> withData = new HashSet<>();
        final Set<Long> unloadedChunks = new HashSet<>();
        int reads;

        void set(int x, int y, int z, Identifier block) {
            blocks.put(BlockPosKey.pack(x, y, z), block);
        }

        void clear(int x, int y, int z) {
            blocks.remove(BlockPosKey.pack(x, y, z));
        }

        @Override
        public BlockMatchInfo getBlockAt(long pos) {
            if (unloadedChunks.contains(BlockPosKey.chunkOf(pos))) {
                throw new AssertionError("read a block in an unloaded chunk at " + BlockPosKey.toString(pos));
            }
            reads++;
            Identifier block = blocks.get(pos);
            return new BlockMatchInfo(block == null ? Identifier.parse("minecraft:air") : block,
                    block != null && block.equals(STONE) ? Set.of(Identifier.parse("test:altar_stones")) : Set.of(),
                    Map.of(), block == null, withData.contains(pos));
        }

        @Override
        public boolean isChunkLoaded(long pos) {
            return !unloadedChunks.contains(BlockPosKey.chunkOf(pos));
        }

        @Override
        public EnvironmentSnapshot getEnvironmentAt(long pos) {
            throw new UnsupportedOperationException();
        }
    }

    private static PatternKeyEntry block(Identifier id) {
        return new PatternKeyEntry(Optional.of(id), Optional.empty(), Map.of(), false, false, null);
    }

    /**
     * An L-shaped, asymmetric furnace: the controller K, a casing on its right (+x), glass two blocks forward (+z) and a
     * casing above. No two orientations look alike, so the formed orientation is unambiguous.
     */
    private static MultiblockCarrier furnace(Set<RotationMode> rotations, boolean mirror, Optional<AssemblyToolRequirement> tool) {
        StructurePattern pattern = new StructurePattern(List.of(
                List.of("KC", "  ", "G "),
                List.of("C ", "  ", "  ")),
                Map.of('K', new PatternKeyEntry(Optional.empty(), Optional.empty(), Map.of(), true, false, null),
                        'C', block(CASING), 'G', block(GLASS)));
        return new MultiblockCarrier(FormationMode.CONTROLLER, Optional.empty(), pattern, rotations, mirror, tool, false, true,
                MultiblockCarrier.computeVariants(pattern, rotations, mirror));
    }

    private static MultiblockCarrier altar() {
        StructurePattern pattern = new StructurePattern(List.of(List.of("SSS", "SAS", "SSS")),
                Map.of('S', new PatternKeyEntry(Optional.empty(), Optional.of(Identifier.parse("test:altar_stones")), Map.of(), false, false, null),
                        'A', new PatternKeyEntry(Optional.of(LODESTONE), Optional.empty(), Map.of(), false, false, null)));
        Set<RotationMode> rotations = EnumSet.of(RotationMode.HORIZONTAL);
        return new MultiblockCarrier(FormationMode.CONTROLLERLESS, Optional.empty(), pattern, rotations, false, Optional.empty(), false,
                true, MultiblockCarrier.computeVariants(pattern, rotations, false));
    }

    private static MultiblockManager manager(FakeWorld world, MultiblockCarrier furnace) {
        Map<Identifier, MultiblockCarrier> defs = new HashMap<>(Map.of(FURNACE, furnace, ALTAR, altar()));
        return new MultiblockManager(world, id -> Optional.ofNullable(defs.get(id)));
    }

    /** Builds the furnace at (x, y, z) rotated by {@code quarterTurns} around Y and optionally mirrored, by hand. */
    private static void buildFurnace(FakeWorld w, int x, int y, int z, int quarterTurns, boolean mirrored) {
        int[][] cells = {{0, 0, 0}, {1, 0, 0}, {0, 0, 2}, {0, 1, 0}};
        Identifier[] ids = {FURNACE, CASING, GLASS, CASING};
        for (int i = 0; i < cells.length; i++) {
            int dx = mirrored ? -cells[i][0] : cells[i][0];
            int dz = cells[i][2];
            for (int t = 0; t < quarterTurns; t++) { // ROT_Y: (x, z) -> (z, -x)
                int nx = dz;
                dz = -dx;
                dx = nx;
            }
            w.set(x + dx, y + cells[i][1], z + dz, ids[i]);
        }
    }

    private static final long ANCHOR = BlockPosKey.pack(100, 64, 100);

    @Test
    void blockPosKeyRoundTripsMinecraftsEncoding() {
        for (int[] p : new int[][] {{0, 0, 0}, {-1, -64, -1}, {33554431, 2047, -33554432}, {-30000000, 319, 30000000}, {12, -2048, -7}}) {
            long packed = BlockPosKey.pack(p[0], p[1], p[2]);
            assertEquals(p[0], BlockPosKey.x(packed));
            assertEquals(p[1], BlockPosKey.y(packed));
            assertEquals(p[2], BlockPosKey.z(packed));
        }
        // BlockPos.asLong(1, 2, 3) and ChunkPos.asLong(-1, 2), as computed by Minecraft
        assertEquals((1L << 38) | (3L << 12) | 2L, BlockPosKey.pack(1, 2, 3));
        assertEquals(0xFFFFFFFFL | (2L << 32), BlockPosKey.chunk(-1, 2));
        assertEquals(BlockPosKey.chunk(-1, 0), BlockPosKey.chunkOf(BlockPosKey.pack(-1, 70, 15)));
    }

    @Test
    void formsInEveryHorizontalRotationAndMirrorWithTheMatchingOrientation() {
        for (boolean mirrored : new boolean[] {false, true}) {
            for (int turns = 0; turns < 4; turns++) {
                FakeWorld w = new FakeWorld();
                buildFurnace(w, 100, 64, 100, turns, mirrored);
                MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
                FormationResult r = m.tryForm(ANCHOR, FURNACE, false);
                assertTrue(r.success(), "turns " + turns + " mirrored " + mirrored + ": " + r.failure());
                MultiblockAssembly a = r.assembly().orElseThrow();
                assertEquals(mirrored, a.transform().mirrored(), "the mirror is recorded");
                assertEquals(4, a.occupied().length);
                // the stored orientation, applied again, describes the same blocks
                var again = MultiblockCarrier.transform(furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()).pattern(),
                        a.transform().matrix(), a.transform().mirrored());
                assertEquals(4, again.offsets().size());
                for (var o : again.offsets()) {
                    assertTrue(a.occupies(BlockPosKey.offset(ANCHOR, o.dx(), o.dy(), o.dz())));
                }
            }
        }
    }

    @Test
    void aMirroredBuildDoesNotFormWhenMirroringIsNotAllowed() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 1, true);
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), false, Optional.empty()));
        FormationResult r = m.tryForm(ANCHOR, FURNACE, false);
        assertFalse(r.success());
        assertEquals(FormationFailureReason.PATTERN_MISMATCH, r.failure().orElseThrow().reason());
    }

    @Test
    void theFailureNamesTheBlockOfTheOrientationThatGotFurthest() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 0, false);
        w.set(100, 64, 102, CASING); // glass expected here
        FormationResult r = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty())).tryForm(ANCHOR, FURNACE, false);
        FormationFailure f = r.failure().orElseThrow();
        assertEquals(FormationFailureReason.PATTERN_MISMATCH, f.reason());
        assertEquals(BlockPosKey.pack(100, 64, 102), f.pos());
        assertEquals("minecraft:glass", f.expected());
        assertEquals("test:casing", f.found());
    }

    @Test
    void aCheckListsEveryWrongBlockOfTheClosestOrientationAndFormsNothing() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 0, false);
        w.set(100, 64, 102, CASING); // glass expected here
        w.clear(100, 65, 100); // casing expected here
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        List<FormationFailure> problems = m.check(ANCHOR, FURNACE, 10);
        assertEquals(Set.of(BlockPosKey.pack(100, 64, 102), BlockPosKey.pack(100, 65, 100)),
                Set.copyOf(problems.stream().map(FormationFailure::pos).toList()), "both wrong blocks, not just the first");
        assertEquals(2, problems.size());
        assertEquals(1, m.check(ANCHOR, FURNACE, 1).size(), "the limit caps the list");
        assertTrue(m.assembly(ANCHOR).isEmpty(), "checking forms nothing");
        w.set(100, 64, 102, GLASS);
        w.set(100, 65, 100, CASING);
        assertEquals(List.of(), m.check(ANCHOR, FURNACE, 10), "a complete structure has no problems");
        assertTrue(m.assembly(ANCHOR).isEmpty(), "still nothing formed");
    }

    @Test
    void anAssemblyToolIsRequiredWhenDeclared() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 0, false);
        var tool = Optional.of(new AssemblyToolRequirement(Optional.of(WRENCH), Optional.empty(), ComponentSpec.NONE, true, 1));
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, tool));
        FormationFailure f = m.tryForm(ANCHOR, FURNACE, false).failure().orElseThrow();
        assertEquals(FormationFailureReason.MISSING_ASSEMBLY_TOOL, f.reason());
        assertEquals("test:wrench", f.expected());
        assertTrue(m.tryForm(ANCHOR, FURNACE, true).success());
    }

    @Test
    void overlappingStructuresAreRefused() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 0, false);
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        assertTrue(m.tryForm(ANCHOR, FURNACE, false).success());
        // a second controller sharing the first one's casing (at 101,64,100): mirrored, so its casing is on its left
        long second = BlockPosKey.pack(102, 64, 100);
        w.set(102, 64, 100, FURNACE);
        w.set(102, 64, 102, GLASS);
        w.set(102, 65, 100, CASING);
        FormationResult r = m.tryForm(second, FURNACE, false);
        FormationFailure f = r.failure().orElseThrow();
        assertEquals(FormationFailureReason.OVERLAPPING_MULTIBLOCK, f.reason());
        assertEquals(BlockPosKey.pack(101, 64, 100), f.pos());
        assertEquals("test:furnace", f.found());
        assertEquals(Set.of(ANCHOR), m.index().ownersAt(BlockPosKey.pack(101, 64, 100)));
    }

    @Test
    void theOwnershipIndexKeepsOneOwnerAndReleasesEverything() {
        BlockOwnershipIndex index = new BlockOwnershipIndex();
        long a = 1;
        long b = 2;
        index.claim(a, new long[] {10, 11, 12});
        assertEquals(java.util.OptionalLong.of(12), index.conflict(b, new long[] {13, 12}));
        assertTrue(index.conflict(a, new long[] {10, 11, 12, 13}).isEmpty(), "an owner never conflicts with itself");
        assertThrows(IllegalStateException.class, () -> index.claim(b, new long[] {12}));
        index.release(a);
        assertEquals(0, index.size());
        index.claim(b, new long[] {12});
        assertEquals(Set.of(b), index.ownersAt(12));
        BlockOwnershipIndex shared = new BlockOwnershipIndex();
        BlockOwnershipIndex.OwnerRules walls = new BlockOwnershipIndex.OwnerRules(true, new long[0]);
        shared.claim(a, new long[] {5}, walls);
        shared.claim(b, new long[] {5}, walls);
        assertEquals(Set.of(a, b), shared.ownersAt(5), "two wall-sharing owners");
    }

    @Test
    void breakingAStructureBlockUnformsOnlyItsOwner() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 0, false);
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        m.tryForm(ANCHOR, FURNACE, false);
        int before = w.reads;
        assertTrue(m.onBlockMutated(BlockPosKey.pack(0, 64, 0)).isEmpty(), "a block nobody owns changes nothing");
        assertEquals(before, w.reads, "and reads no block");
        w.clear(100, 65, 100);
        List<MultiblockEvent> events = m.onBlockMutated(BlockPosKey.pack(100, 65, 100));
        assertEquals(1, events.size());
        MultiblockEvent.Unformed u = assertInstanceOf(MultiblockEvent.Unformed.class, events.get(0));
        assertEquals(ANCHOR, u.anchor());
        assertEquals(FormationFailureReason.PATTERN_MISMATCH, u.failure().reason());
        assertEquals(0, m.index().size(), "every position released");
        assertTrue(m.assembly(ANCHOR).isEmpty());
    }

    @Test
    void aChunkThatUnloadsPausesTheStructureAndItResumesWhenItLoads() {
        FakeWorld w = new FakeWorld();
        // controller at x=15 (chunk 0), its casing at x=16 (chunk 1)
        buildFurnace(w, 15, 64, 0, 0, false);
        long anchor = BlockPosKey.pack(15, 64, 0);
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        assertTrue(m.tryForm(anchor, FURNACE, false).success());
        long chunk1 = BlockPosKey.chunk(1, 0);
        w.unloadedChunks.add(chunk1);
        assertInstanceOf(MultiblockEvent.Paused.class, m.onChunkUnloaded(chunk1).get(0));
        assertFalse(m.isActive(anchor));
        assertTrue(m.onBlockMutated(BlockPosKey.pack(15, 65, 0)).isEmpty(), "a paused structure is checked when its chunks are back");
        w.unloadedChunks.remove(chunk1);
        assertInstanceOf(MultiblockEvent.Resumed.class, m.onChunkLoaded(chunk1).get(0));
        assertTrue(m.isActive(anchor));
    }

    @Test
    void aStructureChangedWhileItsChunkWasUnloadedUnformsWhenTheChunkLoads() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 15, 64, 0, 0, false);
        long anchor = BlockPosKey.pack(15, 64, 0);
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        m.tryForm(anchor, FURNACE, false);
        long chunk1 = BlockPosKey.chunk(1, 0);
        w.unloadedChunks.add(chunk1);
        m.onChunkUnloaded(chunk1);
        w.clear(16, 64, 0);
        w.unloadedChunks.remove(chunk1);
        assertInstanceOf(MultiblockEvent.Unformed.class, m.onChunkLoaded(chunk1).get(0));
    }

    @Test
    void formingNeverReadsAnUnloadedChunk() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 15, 64, 0, 0, false);
        w.unloadedChunks.add(BlockPosKey.chunk(1, 0));
        FormationResult r = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()))
                .tryForm(BlockPosKey.pack(15, 64, 0), FURNACE, false);
        assertFalse(r.success()); // FakeWorld throws if an unloaded block is read
    }

    @Test
    void aRestoredHostWaitsForItsChunksAndIsRevalidatedWithItsStoredOrientation() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 15, 64, 0, 0, false);
        long anchor = BlockPosKey.pack(15, 64, 0);
        MultiblockCarrier carrier = furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty());
        PatternTransform stored = manager(w, carrier).tryForm(anchor, FURNACE, false).assembly().orElseThrow().transform();
        MultiblockManager fresh = manager(w, carrier);
        long chunk1 = BlockPosKey.chunk(1, 0);
        w.unloadedChunks.add(chunk1);
        assertTrue(fresh.restore(anchor, FURNACE, stored).isEmpty(), "waits silently");
        assertTrue(fresh.isPaused(anchor));
        w.unloadedChunks.remove(chunk1);
        assertInstanceOf(MultiblockEvent.Formed.class, fresh.onChunkLoaded(chunk1).get(0));
        assertTrue(fresh.isActive(anchor));
    }

    /**
     * Clients learn a structure's blocks from the exposure listener: restoring after a restart, forming once the last chunk
     * loads and unloading the host all reach it, and the chunk's formed blocks follow.
     */
    @Test
    void restoringFormingLateAndUnloadingAllTellTheExposureListener() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 15, 64, 0, 0, false);
        long anchor = BlockPosKey.pack(15, 64, 0);
        MultiblockCarrier carrier = furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty());
        PatternTransform stored = manager(w, carrier).tryForm(anchor, FURNACE, false).assembly().orElseThrow().transform();

        MultiblockManager restored = manager(w, carrier);
        List<long[]> told = new java.util.ArrayList<>();
        restored.onExposureChanged(told::add);
        assertInstanceOf(MultiblockEvent.Formed.class, restored.restore(anchor, FURNACE, stored).orElseThrow());
        assertEquals(1, told.size(), "a restore tells the listener");
        assertTrue(java.util.Arrays.stream(restored.formedPositionsIn(BlockPosKey.chunkOf(anchor))).anyMatch(p -> p == anchor));

        MultiblockManager late = manager(w, carrier);
        List<long[]> lateTold = new java.util.ArrayList<>();
        late.onExposureChanged(lateTold::add);
        long chunk1 = BlockPosKey.chunk(1, 0);
        w.unloadedChunks.add(chunk1);
        late.restore(anchor, FURNACE, stored);
        assertTrue(lateTold.isEmpty(), "nothing formed yet");
        assertEquals(0, late.formedPositionsIn(BlockPosKey.chunkOf(anchor)).length);
        w.unloadedChunks.remove(chunk1);
        late.onChunkLoaded(chunk1);
        assertEquals(1, lateTold.size(), "forming once the last chunk loads tells the listener");

        late.unload(anchor);
        assertEquals(2, lateTold.size(), "unloading the host tells it too");
        assertEquals(0, late.formedPositionsIn(BlockPosKey.chunkOf(anchor)).length);
    }

    @Test
    void aPatternChangedByAReloadUnformsAndARemovedRotationToo() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 1, false);
        Map<Identifier, MultiblockCarrier> defs = new HashMap<>(Map.of(FURNACE, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty())));
        MultiblockManager m = new MultiblockManager(w, id -> Optional.ofNullable(defs.get(id)));
        assertTrue(m.tryForm(ANCHOR, FURNACE, false).success());
        assertTrue(m.revalidateMachines(FURNACE::equals).isEmpty(), "an unchanged pattern stays formed");
        // the author changes the glass into a casing
        StructurePattern changed = new StructurePattern(List.of(List.of("KC", "  ", "C "), List.of("C ", "  ", "  ")),
                defs.get(FURNACE).pattern().key());
        defs.put(FURNACE, new MultiblockCarrier(FormationMode.CONTROLLER, Optional.empty(), changed, EnumSet.of(RotationMode.HORIZONTAL),
                true, Optional.empty(), false, true, List.of()));
        MultiblockEvent.Unformed u = assertInstanceOf(MultiblockEvent.Unformed.class, m.revalidateMachines(FURNACE::equals).get(0));
        assertEquals(FormationFailureReason.PATTERN_MISMATCH, u.failure().reason());
        // rotations narrowed to none: a structure formed turned no longer matches its stored orientation
        defs.put(FURNACE, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        PatternTransform turned = m.tryForm(ANCHOR, FURNACE, false).assembly().orElseThrow().transform();
        defs.put(FURNACE, furnace(EnumSet.of(RotationMode.NONE), true, Optional.empty()));
        assertFalse(MultiblockCarrier.allows(EnumSet.of(RotationMode.NONE), true, turned.matrix(), turned.mirrored()));
        assertInstanceOf(MultiblockEvent.Unformed.class, m.revalidateMachines(FURNACE::equals).get(0));
        defs.remove(FURNACE);
        assertEquals(FormationFailureReason.COMPONENT_DISABLED, m.tryForm(ANCHOR, FURNACE, false).failure().orElseThrow().reason());
    }

    @Test
    void controllerlessStructuresCheckEveryCellTheAnchorIncluded() {
        FakeWorld w = new FakeWorld();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                w.set(x, 70, z, x == 0 && z == 0 ? LODESTONE : STONE);
            }
        }
        // the anchor is the cell closest to the pattern's center, not a special block
        long anchor = BlockPosKey.pack(0, 70, 0);
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        w.withData.add(BlockPosKey.pack(0, 70, 0)); // blocks with data (a barrel, a chest) take part like any other
        MultiblockAssembly a = m.tryForm(anchor, ALTAR, false).assembly().orElseThrow();
        assertEquals(9, a.occupied().length);
        // no host block sits on the anchor: replacing it unforms the structure
        w.set(0, 70, 0, Identifier.parse("minecraft:dirt"));
        assertInstanceOf(MultiblockEvent.Unformed.class, m.revalidate(anchor).orElseThrow());
    }

    @Test
    void aBlockPlacedInsideACandidatesReachFormsItAutomatically() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 0, false);
        w.clear(100, 65, 100);
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        assertFalse(m.tryForm(ANCHOR, FURNACE, false).success());
        m.registerCandidate(ANCHOR, FURNACE);
        assertTrue(m.onBlockMutated(BlockPosKey.pack(200, 64, 200)).isEmpty(), "a block far away is ignored");
        w.set(100, 65, 100, CASING);
        List<MultiblockEvent> events = m.onBlockMutated(BlockPosKey.pack(100, 65, 100));
        assertInstanceOf(MultiblockEvent.Formed.class, events.get(0));
        assertFalse(m.isCandidate(ANCHOR));
    }

    @Test
    void machinesThatNeedAToolNeverFormByThemselves() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 0, false);
        var tool = Optional.of(new AssemblyToolRequirement(Optional.of(WRENCH), Optional.empty(), ComponentSpec.NONE, true, 1));
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, tool));
        m.registerCandidate(ANCHOR, FURNACE);
        assertFalse(m.isCandidate(ANCHOR));
        assertTrue(m.onBlockMutated(BlockPosKey.pack(100, 65, 100)).isEmpty());
    }

    @Test
    void unloadingAndUnformingLeaveNothingBehind() {
        FakeWorld w = new FakeWorld();
        buildFurnace(w, 100, 64, 100, 0, false);
        MultiblockManager m = manager(w, furnace(EnumSet.of(RotationMode.HORIZONTAL), true, Optional.empty()));
        m.tryForm(ANCHOR, FURNACE, false);
        m.unload(ANCHOR);
        assertEquals(0, m.index().size());
        assertEquals(0, m.trackedAnchors());
        m.registerCandidate(ANCHOR, FURNACE);
        m.tryForm(ANCHOR, FURNACE, false);
        m.unform(ANCHOR);
        assertEquals(0, m.index().size());
        assertEquals(0, m.trackedAnchors());
    }

    @Test
    void allDirectionsCoversTwentyFourOrientations() {
        MultiblockCarrier all = furnace(EnumSet.of(RotationMode.ALL_DIRECTIONS), true, Optional.empty());
        var transforms = MultiblockCarrier.allTransforms(all.pattern(), all.allowedRotations(), true);
        assertEquals(48, transforms.size(), "24 rotations, each also mirrored");
        assertEquals(48, transforms.stream().map(t -> t.rotation()).distinct().count());
        for (var t : transforms) {
            assertTrue(PatternTransform.isOrientation(t.rotation()));
            assertTrue(MultiblockCarrier.allows(all.allowedRotations(), true, t.rotation(), t.mirrored()));
        }
    }
}
