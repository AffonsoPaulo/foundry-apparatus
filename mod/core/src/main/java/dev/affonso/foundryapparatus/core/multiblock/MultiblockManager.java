package dev.affonso.foundryapparatus.core.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent.Formed;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent.Paused;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent.Resumed;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent.Unformed;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Every multiblock of one dimension: forming, revalidating and unforming them, entirely driven by events (a block changed,
 * a chunk loaded or unloaded, a host loaded, a reload). Nothing here runs per tick and nothing scans the world: a block
 * change looks up its owner in the {@link BlockOwnershipIndex}, and only that structure is checked again.
 *
 * <ul>
 *   <li><b>Forming</b> tries every allowed orientation in a fixed order and keeps the first that matches; when none does,
 *       it reports the failure of the orientation that got furthest, so the player is told the most useful block.</li>
 *   <li><b>Revalidating</b> applies the orientation the structure formed with to the <em>current</em> pattern; a pattern
 *       changed by a reload, or an orientation no longer allowed, unforms the structure (blocks and contents kept).</li>
 *   <li><b>Chunks:</b> a structure with a block in an unloaded chunk is paused (still formed, not running) and checked
 *       again once every chunk is back. A host loading next to unloaded chunks waits the same way.</li>
 *   <li><b>Automatic forming:</b> unformed machines that need no assembly tool register as candidates; a block placed
 *       inside a candidate's reach (looked up by chunk) tries to form it.</li>
 * </ul>
 */
public final class MultiblockManager {

    private final WorldView world;
    private final Function<Identifier, Optional<MultiblockCarrier>> definitions;
    private final BlockOwnershipIndex index;

    /** Formed structures by anchor (sorted, so events come out in the same order everywhere). */
    private final Map<Long, MultiblockAssembly> formed = new TreeMap<>();
    /** Formed structures waiting for chunks, by anchor: the chunks still missing. */
    private final Map<Long, Set<Long>> paused = new TreeMap<>();
    /** Hosts loaded as formed whose structure could not be checked yet (chunks missing): machine and orientation. */
    private final Map<Long, Pending> pending = new TreeMap<>();
    /** Unformed machines that form by themselves, by anchor. */
    private final Map<Long, Identifier> candidates = new TreeMap<>();
    /** Chunk → anchors of formed, pending or candidate structures reaching into it. */
    private final Map<Long, Set<Long>> byChunk = new HashMap<>();
    /** Anchor → the chunks it is registered under in {@link #byChunk}. */
    private final Map<Long, Set<Long>> chunksOf = new HashMap<>();
    /** Candidate anchor → the union of its orientations' bounding boxes, absolute {minX, minY, minZ, maxX, maxY, maxZ}. */
    private final Map<Long, int[]> candidateReach = new HashMap<>();

    private record Pending(Identifier machineId, PatternTransform transform) {
    }

    /** Positions whose block is always one structure's alone (hatches): never shared, even between wall-sharing machines. */
    private java.util.function.LongPredicate exclusivePart = pos -> false;

    /** Which blocks are exclusive parts (the platform's hatches); anchors are always exclusive. */
    public void setExclusiveParts(java.util.function.LongPredicate predicate) {
        this.exclusivePart = predicate == null ? pos -> false : predicate;
    }

    /** How the structure at {@code anchor} holds {@code positions}: shared walls per its definition, anchor and hatches its own. */
    private BlockOwnershipIndex.OwnerRules rules(long anchor, MultiblockCarrier carrier, long[] positions) {
        long[] exclusive = java.util.stream.LongStream.concat(java.util.stream.LongStream.of(anchor),
                java.util.Arrays.stream(positions).filter(p -> p != anchor && exclusivePart.test(p))).toArray();
        return new BlockOwnershipIndex.OwnerRules(carrier.wallSharing(), exclusive);
    }

    /** Told the blocks of a structure whenever what it exposes changes: formed, unformed, paused or resumed. */
    private java.util.function.Consumer<long[]> exposureListener = positions -> {
    };

    public MultiblockManager(WorldView world, Function<Identifier, Optional<MultiblockCarrier>> definitions) {
        this(world, definitions, new BlockOwnershipIndex());
    }

    public MultiblockManager(WorldView world, Function<Identifier, Optional<MultiblockCarrier>> definitions,
            BlockOwnershipIndex index) {
        this.world = world;
        this.definitions = definitions;
        this.index = index;
    }

    /**
     * Called with a structure's blocks whenever what they expose changes (formed, unformed, paused, resumed), never when a
     * check finds nothing new: hatches refresh their pipe connections there without feeding back into another check.
     */
    public void onFormed(java.util.function.LongConsumer listener) {
        this.formedListener = listener == null ? anchor -> {
        } : listener;
    }

    /** Told the anchor of every structure {@link #tryForm} forms (not a restore after loading). */
    private java.util.function.LongConsumer formedListener = anchor -> {
    };

    public void onExposureChanged(java.util.function.Consumer<long[]> listener) {
        this.exposureListener = listener == null ? positions -> {
        } : listener;
    }

    /** The blocks of every formed structure (paused ones included) that lie in this chunk, sorted. */
    public long[] formedPositionsIn(long chunk) {
        Set<Long> anchors = byChunk.get(chunk);
        if (anchors == null) {
            return new long[0];
        }
        java.util.TreeSet<Long> out = new java.util.TreeSet<>();
        for (long anchor : anchors) {
            MultiblockAssembly assembly = formed.get(anchor);
            if (assembly == null) {
                continue;
            }
            for (long p : assembly.occupied()) {
                if (BlockPosKey.chunkOf(p) == chunk) {
                    out.add(p);
                }
            }
        }
        return out.stream().mapToLong(Long::longValue).toArray();
    }

    /**
     * The blocks of formed structures in this chunk that take clicks away from the block (its own use and items other
     * than blocks used on it), sorted: every formed block except the controller and symbols marked
     * {@code "block_interaction": "kept"}. A block shared by two structures is locked when either locks it.
     */
    public long[] lockedPositionsIn(long chunk) {
        Set<Long> anchors = byChunk.get(chunk);
        if (anchors == null) {
            return new long[0];
        }
        java.util.TreeSet<Long> out = new java.util.TreeSet<>();
        for (long anchor : anchors) {
            MultiblockAssembly assembly = formed.get(anchor);
            if (assembly == null) {
                continue;
            }
            definitions.apply(assembly.machineId()).ifPresent(carrier -> carrier.variants().stream()
                    .filter(v -> v.rotation().equals(assembly.transform().matrix()) && v.mirrored() == assembly.transform().mirrored())
                    .findFirst().ifPresent(variant -> {
                        for (var o : variant.offsets()) {
                            var entry = carrier.pattern().key().get(o.symbol());
                            long p = BlockPosKey.offset(assembly.anchor(), o.dx(), o.dy(), o.dz());
                            if (entry != null && entry.locksInteraction() && BlockPosKey.chunkOf(p) == chunk) {
                                out.add(p);
                            }
                        }
                    }));
        }
        return out.stream().mapToLong(Long::longValue).toArray();
    }

    /** Whether clicks on this block are taken from it (see {@link #lockedPositionsIn}). */
    public boolean locksInteraction(long pos) {
        return java.util.Arrays.binarySearch(lockedPositionsIn(BlockPosKey.chunkOf(pos)), pos) >= 0;
    }

    /** The overlay cells (FR-049) of every formed structure that lie in this chunk, by position. */
    public List<StructureOverlays.Cell> overlayCellsIn(long chunk) {
        Set<Long> anchors = byChunk.get(chunk);
        if (anchors == null) {
            return List.of();
        }
        java.util.TreeMap<Long, StructureOverlays.Cell> out = new java.util.TreeMap<>();
        for (long anchor : anchors) {
            MultiblockAssembly assembly = formed.get(anchor);
            if (assembly == null) {
                continue;
            }
            definitions.apply(assembly.machineId()).filter(StructureOverlays::declares).ifPresent(carrier -> {
                for (StructureOverlays.Cell cell : StructureOverlays.cells(carrier, assembly.anchor(), assembly.transform())) {
                    if (BlockPosKey.chunkOf(cell.pos()) == chunk) {
                        out.putIfAbsent(cell.pos(), cell); // a shared wall: the first structure's overlay
                    }
                }
            });
        }
        return List.copyOf(out.values());
    }

    public BlockOwnershipIndex index() {
        return index;
    }

    public Optional<MultiblockAssembly> assembly(long anchor) {
        return Optional.ofNullable(formed.get(anchor));
    }

    /** Whether the structure is formed and every chunk it covers is loaded (the machine may run). */
    public boolean isActive(long anchor) {
        return formed.containsKey(anchor) && !paused.containsKey(anchor);
    }

    public boolean isPaused(long anchor) {
        return paused.containsKey(anchor) || pending.containsKey(anchor);
    }

    // ------------------------------------------------------------------------------------------------- forming

    /**
     * Tries to form the machine whose controller (or, controllerless, anchor cell) is at {@code anchor}.
     *
     * @param toolSatisfied whether the player holds a valid assembly tool (ignored when the machine needs none)
     */
    public FormationResult tryForm(long anchor, Identifier machineId, boolean toolSatisfied) {
        MultiblockAssembly existing = formed.get(anchor);
        if (existing != null) {
            return FormationResult.formed(existing);
        }
        Optional<MultiblockCarrier> carrier = definitions.apply(machineId);
        if (carrier.isEmpty()) {
            return FormationResult.failed(new FormationFailure(FormationFailureReason.COMPONENT_DISABLED, anchor, machineId.toString(), ""));
        }
        MultiblockCarrier c = carrier.get();
        if (c.assemblyTool().isPresent() && !toolSatisfied) {
            var tool = c.assemblyTool().get();
            String expected = tool.item().map(Identifier::toString).orElse(tool.tag().map(t -> "#" + t).orElse(""));
            return FormationResult.failed(new FormationFailure(FormationFailureReason.MISSING_ASSEMBLY_TOOL, anchor, expected, ""));
        }
        MultiblockMatcher.Match best = null;
        FormationFailure overlap = null;
        for (TransformedPatternVariant variant : MultiblockCarrier.allTransforms(c.pattern(), c.allowedRotations(), c.allowMirror())) {
            MultiblockMatcher.Match m = MultiblockMatcher.match(machineId, c, variant, world, anchor, false);
            if (m.success()) {
                BlockOwnershipIndex.OwnerRules rules = rules(anchor, c, m.positions());
                Optional<BlockOwnershipIndex.Conflict> conflict = index.conflict(anchor, m.positions(), rules);
                if (conflict.isPresent()) {
                    if (overlap == null) {
                        overlap = overlapFailure(conflict.get());
                    }
                    continue;
                }
                MultiblockAssembly assembly = MultiblockAssembly.of(machineId, anchor, m.transform(), m.positions());
                install(assembly, rules);
                exposureListener.accept(assembly.occupied());
                formedListener.accept(anchor);
                return FormationResult.formed(assembly);
            }
            if (best == null || m.matched() > best.matched()) {
                best = m;
            }
        }
        if (overlap != null) {
            return FormationResult.failed(overlap);
        }
        return FormationResult.failed(best == null
                ? new FormationFailure(FormationFailureReason.PATTERN_MISMATCH, anchor, "", "")
                : best.failure());
    }

    /**
     * What keeps the structure at {@code anchor} from forming, without forming it: empty when it is formed or complete.
     * A complete structure that overlaps another reports the overlap.
     */
    public java.util.List<FormationFailure> check(long anchor, Identifier machineId, int limit) {
        return report(anchor, machineId, limit).shown();
    }

    /**
     * {@link #check} with how many problems there are in all (the orientation closest to complete). A complete structure
     * whose blocks another structure owns reports the conflict.
     */
    public MismatchReport report(long anchor, Identifier machineId, int limit) {
        if (formed.containsKey(anchor)) {
            return MismatchReport.NONE;
        }
        Optional<MultiblockCarrier> carrier = definitions.apply(machineId);
        if (carrier.isEmpty()) {
            return new MismatchReport(java.util.List.of(new FormationFailure(FormationFailureReason.COMPONENT_DISABLED, anchor,
                    machineId.toString(), "")), 1);
        }
        MismatchReport problems = MultiblockMatcher.report(machineId, carrier.get(), world, anchor, limit);
        if (!problems.isEmpty()) {
            return problems;
        }
        for (TransformedPatternVariant variant : MultiblockCarrier.allTransforms(carrier.get().pattern(), carrier.get().allowedRotations(),
                carrier.get().allowMirror())) {
            MultiblockMatcher.Match m = MultiblockMatcher.match(machineId, carrier.get(), variant, world, anchor, false);
            if (m.success()) {
                Optional<BlockOwnershipIndex.Conflict> conflict = index.conflict(anchor, m.positions(), rules(anchor, carrier.get(), m.positions()));
                if (conflict.isEmpty()) {
                    return MismatchReport.NONE;
                }
                problems = new MismatchReport(java.util.List.of(overlapFailure(conflict.get())), 1);
            }
        }
        return problems;
    }

    private FormationFailure overlapFailure(BlockOwnershipIndex.Conflict conflict) {
        MultiblockAssembly other = formed.get(conflict.otherOwner());
        return new FormationFailure(conflict.reason(), conflict.pos(), "", other == null ? "" : other.machineId().toString());
    }

    private void install(MultiblockAssembly assembly, BlockOwnershipIndex.OwnerRules rules) {
        long anchor = assembly.anchor();
        forgetCandidate(anchor);
        unregisterChunks(anchor);
        index.claim(anchor, assembly.occupied(), rules);
        formed.put(anchor, assembly);
        pending.remove(anchor);
        paused.remove(anchor);
        registerChunks(anchor, assembly.coveredChunks());
    }

    // ------------------------------------------------------------------------------------------------ restoring

    /**
     * A host that was saved as formed has loaded: check its structure with the orientation it formed with. If some of its
     * chunks are not loaded yet, it waits (no event) and is checked when they are.
     */
    public Optional<MultiblockEvent> restore(long anchor, Identifier machineId, PatternTransform transform) {
        pending.put(anchor, new Pending(machineId, transform));
        return check(anchor);
    }

    /** Checks a formed or pending structure again, with the orientation it formed with, against the current pattern. */
    public Optional<MultiblockEvent> revalidate(long anchor) {
        MultiblockAssembly assembly = formed.get(anchor);
        if (assembly != null) {
            pending.put(anchor, new Pending(assembly.machineId(), assembly.transform()));
        }
        return check(anchor);
    }

    private Optional<MultiblockEvent> check(long anchor) {
        Pending p = pending.get(anchor);
        if (p == null) {
            return Optional.empty();
        }
        boolean wasFormed = formed.containsKey(anchor);
        boolean wasPaused = paused.containsKey(anchor);
        Optional<MultiblockCarrier> carrier = definitions.apply(p.machineId());
        if (carrier.isEmpty()) {
            return Optional.of(unformInternal(anchor, p.machineId(),
                    new FormationFailure(FormationFailureReason.COMPONENT_DISABLED, anchor, p.machineId().toString(), "")));
        }
        MultiblockCarrier c = carrier.get();
        if (!MultiblockCarrier.allows(c.allowedRotations(), c.allowMirror(), p.transform().matrix(), p.transform().mirrored())) {
            return Optional.of(unformInternal(anchor, p.machineId(),
                    new FormationFailure(FormationFailureReason.PATTERN_MISMATCH, anchor, "", "")));
        }
        TransformedPatternVariant variant = MultiblockCarrier.transform(c.pattern(), p.transform().matrix(), p.transform().mirrored());
        boolean anchorIsHost = c.mode() == dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode.CONTROLLER;
        MultiblockMatcher.Match m = MultiblockMatcher.match(p.machineId(), c, variant, world, anchor, anchorIsHost);
        if (!m.success() && m.failure().reason() == FormationFailureReason.CHUNK_NOT_LOADED) {
            Set<Long> missing = missingChunks(m.positions());
            unregisterChunks(anchor);
            registerChunks(anchor, chunksOfPositions(m.positions()));
            if (wasFormed) {
                paused.put(anchor, missing);
                if (!wasPaused) {
                    exposureListener.accept(formed.get(anchor).occupied());
                }
                return wasPaused ? Optional.empty() : Optional.of(new Paused(anchor));
            }
            paused.remove(anchor);
            return Optional.empty(); // still pending: checked when the chunks load
        }
        if (!m.success()) {
            return Optional.of(unformInternal(anchor, p.machineId(), m.failure()));
        }
        BlockOwnershipIndex.OwnerRules rules = rules(anchor, c, m.positions());
        Optional<BlockOwnershipIndex.Conflict> conflict = index.conflict(anchor, m.positions(), rules);
        if (conflict.isPresent()) {
            return Optional.of(unformInternal(anchor, p.machineId(), overlapFailure(conflict.get())));
        }
        MultiblockAssembly assembly = MultiblockAssembly.of(p.machineId(), anchor, p.transform(), m.positions());
        install(assembly, rules);
        if (!wasFormed || wasPaused) {
            exposureListener.accept(assembly.occupied());
        }
        if (!wasFormed) {
            formedListener.accept(anchor);
            return Optional.of(new Formed(assembly));
        }
        return wasPaused ? Optional.of(new Resumed(anchor)) : Optional.empty();
    }

    // ----------------------------------------------------------------------------------------------- unforming

    /** Unforms a structure on purpose (its host was broken, for example): no failure to report. */
    public Optional<MultiblockAssembly> unform(long anchor) {
        MultiblockAssembly assembly = formed.get(anchor);
        forget(anchor);
        return Optional.ofNullable(assembly);
    }

    /** The host's chunk unloaded: forget the structure without unforming it (it is restored when the host loads). */
    public void unload(long anchor) {
        forget(anchor);
        forgetCandidate(anchor);
    }

    private Unformed unformInternal(long anchor, Identifier machineId, FormationFailure failure) {
        forget(anchor);
        return new Unformed(anchor, machineId, failure);
    }

    private void forget(long anchor) {
        index.release(anchor);
        MultiblockAssembly was = formed.remove(anchor);
        paused.remove(anchor);
        pending.remove(anchor);
        if (!candidates.containsKey(anchor)) {
            unregisterChunks(anchor);
        }
        if (was != null) {
            exposureListener.accept(was.occupied());
        }
    }

    // -------------------------------------------------------------------------------------------------- events

    /**
     * A block changed (placed, broken, replaced, moved by a piston, exploded): the structure owning it is checked again,
     * and candidates whose reach includes it try to form.
     */
    public List<MultiblockEvent> onBlockMutated(long pos) {
        List<MultiblockEvent> events = new ArrayList<>();
        for (long owner : index.ownersAt(pos)) {
            if (paused.containsKey(owner)) {
                continue; // checked again when its chunks are back
            }
            revalidate(owner).ifPresent(events::add);
        }
        Set<Long> near = byChunk.get(BlockPosKey.chunkOf(pos));
        if (near != null) {
            int x = BlockPosKey.x(pos);
            int y = BlockPosKey.y(pos);
            int z = BlockPosKey.z(pos);
            for (long anchor : new TreeSet<>(near)) {
                int[] r = candidateReach.get(anchor);
                Identifier machineId = candidates.get(anchor);
                if (r == null || machineId == null || formed.containsKey(anchor)) {
                    continue;
                }
                if (x >= r[0] && y >= r[1] && z >= r[2] && x <= r[3] && y <= r[4] && z <= r[5]) {
                    FormationResult result = tryForm(anchor, machineId, true);
                    result.assembly().ifPresent(a -> events.add(new Formed(a)));
                }
            }
        }
        return events;
    }

    /** A chunk unloaded: formed structures reaching into it pause. */
    public List<MultiblockEvent> onChunkUnloaded(long chunk) {
        List<MultiblockEvent> events = new ArrayList<>();
        Set<Long> anchors = byChunk.get(chunk);
        if (anchors == null) {
            return events;
        }
        for (long anchor : new TreeSet<>(anchors)) {
            if (!formed.containsKey(anchor)) {
                continue;
            }
            boolean was = paused.containsKey(anchor);
            paused.computeIfAbsent(anchor, k -> new TreeSet<>()).add(chunk);
            if (!was) {
                events.add(new Paused(anchor));
            }
        }
        return events;
    }

    /** A chunk loaded: structures that were waiting only for it are checked again. */
    public List<MultiblockEvent> onChunkLoaded(long chunk) {
        List<MultiblockEvent> events = new ArrayList<>();
        Set<Long> anchors = byChunk.get(chunk);
        if (anchors == null) {
            return events;
        }
        for (long anchor : new TreeSet<>(anchors)) {
            Set<Long> missing = paused.get(anchor);
            if (missing != null) {
                missing.remove(chunk);
                if (missing.isEmpty()) {
                    revalidate(anchor).ifPresent(events::add);
                }
            } else if (pending.containsKey(anchor) && !formed.containsKey(anchor)) {
                check(anchor).ifPresent(events::add);
            }
        }
        return events;
    }

    /** After a reload: every formed structure of a machine whose definition changed is checked against its new pattern. */
    public List<MultiblockEvent> revalidateMachines(Predicate<Identifier> changed) {
        List<MultiblockEvent> events = new ArrayList<>();
        for (MultiblockAssembly assembly : List.copyOf(formed.values())) {
            if (changed.test(assembly.machineId()) && !paused.containsKey(assembly.anchor())) {
                revalidate(assembly.anchor()).ifPresent(events::add);
            }
        }
        return events;
    }

    // ------------------------------------------------------------------------------------------------ candidates

    /** An unformed machine that forms by itself (no assembly tool) waits for the block that completes its structure. */
    public void registerCandidate(long anchor, Identifier machineId) {
        if (formed.containsKey(anchor)) {
            return;
        }
        Optional<MultiblockCarrier> carrier = definitions.apply(machineId);
        if (carrier.isEmpty() || carrier.get().assemblyTool().isPresent()) {
            forgetCandidate(anchor);
            return;
        }
        MultiblockCarrier c = carrier.get();
        int[] reach = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (TransformedPatternVariant v : MultiblockCarrier.computeVariants(c.pattern(), c.allowedRotations(), c.allowMirror())) {
            for (int k = 0; k < 3; k++) {
                reach[k] = Math.min(reach[k], v.min().get(k));
                reach[k + 3] = Math.max(reach[k + 3], v.max().get(k));
            }
        }
        int ax = BlockPosKey.x(anchor);
        int ay = BlockPosKey.y(anchor);
        int az = BlockPosKey.z(anchor);
        int[] abs = {ax + reach[0], ay + reach[1], az + reach[2], ax + reach[3], ay + reach[4], az + reach[5]};
        candidates.put(anchor, machineId);
        candidateReach.put(anchor, abs);
        Set<Long> chunks = new TreeSet<>();
        for (int cx = abs[0] >> 4; cx <= abs[3] >> 4; cx++) {
            for (int cz = abs[2] >> 4; cz <= abs[5] >> 4; cz++) {
                chunks.add(BlockPosKey.chunk(cx, cz));
            }
        }
        unregisterChunks(anchor);
        registerChunks(anchor, chunks);
    }

    public void forgetCandidate(long anchor) {
        candidates.remove(anchor);
        candidateReach.remove(anchor);
        if (!formed.containsKey(anchor) && !pending.containsKey(anchor)) {
            unregisterChunks(anchor);
        }
    }

    public boolean isCandidate(long anchor) {
        return candidates.containsKey(anchor);
    }

    // ------------------------------------------------------------------------------------------------- helpers

    private void registerChunks(long anchor, Set<Long> chunks) {
        Set<Long> mine = chunksOf.computeIfAbsent(anchor, k -> new TreeSet<>());
        for (long chunk : chunks) {
            mine.add(chunk);
            byChunk.computeIfAbsent(chunk, k -> new TreeSet<>()).add(anchor);
        }
    }

    private void unregisterChunks(long anchor) {
        Set<Long> mine = chunksOf.remove(anchor);
        if (mine == null) {
            return;
        }
        for (long chunk : mine) {
            Set<Long> anchors = byChunk.get(chunk);
            if (anchors != null) {
                anchors.remove(anchor);
                if (anchors.isEmpty()) {
                    byChunk.remove(chunk);
                }
            }
        }
    }

    private static Set<Long> chunksOfPositions(long[] positions) {
        Set<Long> chunks = new TreeSet<>();
        for (long p : positions) {
            chunks.add(BlockPosKey.chunkOf(p));
        }
        return chunks;
    }

    private Set<Long> missingChunks(long[] positions) {
        Set<Long> missing = new TreeSet<>();
        for (long p : positions) {
            if (!world.isChunkLoaded(p)) {
                missing.add(BlockPosKey.chunkOf(p));
            }
        }
        return missing;
    }

    /** How many anchors the chunk lookup tracks (for leak tests). */
    public int trackedAnchors() {
        return chunksOf.size();
    }
}
