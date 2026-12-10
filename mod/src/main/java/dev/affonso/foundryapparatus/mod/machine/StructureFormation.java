package dev.affonso.foundryapparatus.mod.machine;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.multiblock.FormationResult;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockManager;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockMatcher;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView.BlockMatchInfo;
import dev.affonso.foundryapparatus.mod.block.MultiblockControllerBlock;
import dev.affonso.foundryapparatus.mod.multiblock.LevelWorldView;
import dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * How structure machines (controllerless multiblocks) form and how players use them. Nothing here scans the world.
 * <ul>
 *   <li><b>Without an assembly tool:</b> a changed block that fits a symbol of the pattern can only complete a structure
 *       whose anchor cell sits at one of a few positions (that symbol's offsets to the anchor, in each orientation):
 *       each is tried once.</li>
 *   <li><b>With an assembly tool:</b> using any block of the structure with the tool forms it.</li>
 *   <li><b>Formed:</b> using a screen cell (any block, or the {@code interact} ones) opens the machine's screen.</li>
 * </ul>
 * Clicks are decided the same way on both sides (the client knows the screen cells and the startup definitions), so the
 * client never predicts something the server then undoes. Sneaking with an item in hand uses the item instead, as on a
 * chest.
 */
public final class StructureFormation {

    /**
     * A controllerless machine: for each symbol, the distinct offsets from that symbol's cells to the anchor cell in every
     * allowed orientation, and the block ids its symbols name (a block that is none of them, when no symbol uses a tag,
     * cannot belong to it).
     */
    record Machine(Identifier id, MultiblockCarrier carrier, Map<Character, List<int[]>> offsetsBySymbol, Set<Identifier> blockIds,
            boolean usesTags) {
        boolean needsTool() {
            return carrier.assemblyTool().isPresent();
        }

        boolean mayContain(Identifier block) {
            return usesTags || blockIds.contains(block);
        }
    }

    private static long builtFor = Long.MIN_VALUE;
    private static List<Machine> machines = List.of();
    private static Object clientBuiltFor;
    private static List<Machine> clientMachines = List.of();

    private StructureFormation() {
    }

    private static synchronized List<Machine> serverMachines() {
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        if (active.isEmpty()) {
            return List.of();
        }
        if (builtFor != active.get().generation()) {
            machines = build(active.get().snapshot().startupModels().machines().values().stream()
                    .filter(d -> active.get().machine(d.id()).isPresent()).toList());
            builtFor = active.get().generation();
        }
        return machines;
    }

    private static synchronized List<Machine> clientMachines() {
        Optional<LoadSnapshot> startup = RuntimeSnapshotHolder.startup();
        if (startup.isEmpty()) {
            return List.of();
        }
        if (clientBuiltFor != startup.get()) {
            clientMachines = build(startup.get().startupModels().machines().values());
            clientBuiltFor = startup.get();
        }
        return clientMachines;
    }

    static List<Machine> build(Collection<ApparatusDefinition> definitions) {
        List<Machine> out = new ArrayList<>();
        for (ApparatusDefinition d : definitions) {
            if (!(d.carrier() instanceof MultiblockCarrier c) || c.mode() != FormationMode.CONTROLLERLESS) {
                continue;
            }
            Map<Character, Map<Long, int[]>> offsets = new TreeMap<>();
            for (TransformedPatternVariant variant : MultiblockCarrier.computeVariants(c.pattern(), c.allowedRotations(), c.allowMirror())) {
                for (PatternOffset o : variant.offsets()) {
                    offsets.computeIfAbsent(o.symbol(), k -> new LinkedHashMap<>())
                            .putIfAbsent(BlockPos.asLong(-o.dx(), -o.dy(), -o.dz()), new int[] {-o.dx(), -o.dy(), -o.dz()});
                }
            }
            Map<Character, List<int[]>> bySymbol = new TreeMap<>();
            offsets.forEach((symbol, byPos) -> bySymbol.put(symbol, List.copyOf(byPos.values())));
            Set<Identifier> blocks = new HashSet<>();
            boolean tags = false;
            for (Map.Entry<Character, PatternKeyEntry> e : c.pattern().key().entrySet()) {
                if (bySymbol.containsKey(e.getKey())) {
                    e.getValue().block().ifPresent(blocks::add);
                    tags |= e.getValue().block().isEmpty();
                }
            }
            out.add(new Machine(d.id(), c, bySymbol, Set.copyOf(blocks), tags));
        }
        out.sort(Comparator.comparing(m -> m.id().toString()));
        return List.copyOf(out);
    }

    /** Anchor positions a block matching some symbol could complete (each symbol is matched once). */
    private static Set<Long> anchors(Machine machine, BlockMatchInfo found, BlockPos pos) {
        Set<Long> out = new LinkedHashSet<>();
        machine.offsetsBySymbol().forEach((symbol, offsets) -> {
            PatternKeyEntry entry = machine.carrier().pattern().key().get(symbol);
            // Any orientation: the full match afterwards checks directional properties against the structure's turn.
            if (entry != null && MultiblockMatcher.matches(machine.id(), entry, found,
                    dev.affonso.foundryapparatus.core.multiblock.PatternTransform.IDENTITY, true)) {
                for (int[] o : offsets) {
                    out.add(BlockPos.asLong(pos.getX() + o[0], pos.getY() + o[1], pos.getZ() + o[2]));
                }
            }
        });
        return out;
    }

    private static Identifier blockId(BlockState state) {
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return Identifier.of(key.getNamespace(), key.getPath());
    }

    // ------------------------------------------------------------------------------------------- automatic

    /** The player who placed a block this tick, so the structure it completes gets that player as its owner. */
    private static final java.util.Map<ServerLevel, Placer> LAST_PLACER = new java.util.WeakHashMap<>();

    private record Placer(long pos, long gameTime, java.util.UUID player) {
    }

    /**
     * A player placed a block. A structure it completed becomes theirs when it has no owner yet; the game may tell
     * neighbours before or after this event, so the placer is also kept for {@link #onBlockChanged} in the same tick.
     */
    public static void onPlacedBy(ServerLevel level, BlockPos pos, java.util.UUID player) {
        LAST_PLACER.put(level, new Placer(pos.asLong(), level.getGameTime(), player));
        StructureMachines machines = StructureMachines.of(level);
        machines.covering(pos.asLong()).flatMap(StructureMachine::instance)
                .filter(instance -> instance.ownerUuid().isEmpty())
                .ifPresent(instance -> {
                    instance.setOwnerUuid(Optional.of(player));
                    machines.setDirty();
                });
    }

    private static Optional<java.util.UUID> placerOf(ServerLevel level, BlockPos pos) {
        Placer placer = LAST_PLACER.get(level);
        return placer != null && placer.pos() == pos.asLong() && placer.gameTime() == level.getGameTime()
                ? Optional.of(placer.player()) : Optional.empty();
    }

    /** A block changed: a structure without an assembly tool that it completes forms now. */
    public static void onBlockChanged(ServerLevel level, BlockPos pos) {
        List<Machine> all = serverMachines();
        if (all.isEmpty() || !LevelWorldView.isFullyLoaded(level, pos)) {
            return;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return; // removing a block never completes a structure
        }
        Identifier id = blockId(state);
        BlockMatchInfo changed = null;
        for (Machine machine : all) {
            if (machine.needsTool() || !machine.mayContain(id)) {
                continue;
            }
            if (changed == null) {
                changed = LevelWorldView.info(level, pos);
            }
            for (long anchor : anchors(machine, changed, pos)) {
                if (tryForm(level, machine, anchor, false, placerOf(level, pos)).filter(FormationResult::success).isPresent()) {
                    return;
                }
            }
        }
    }

    /** Tries one anchor; empty when it cannot be tried (unloaded, already part of a formed structure). */
    private static Optional<FormationResult> tryForm(ServerLevel level, Machine machine, long anchor, boolean tool, Optional<java.util.UUID> owner) {
        if (!LevelWorldView.isFullyLoaded(level, BlockPos.of(anchor))) {
            return Optional.empty();
        }
        MultiblockManager manager = MultiblockWorlds.of(level);
        if (manager.isActive(anchor) || manager.isPaused(anchor) || manager.index().isOwned(anchor)) {
            return Optional.empty();
        }
        FormationResult result = manager.tryForm(anchor, machine.id(), tool);
        result.assembly().ifPresent(assembly -> StructureMachines.of(level).onFormed(assembly, owner));
        return Optional.of(result);
    }

    // ------------------------------------------------------------------------------------------- using

    /** Sneaking with an item in hand uses the item, not the block (as on a chest). */
    private static boolean bypass(Player player) {
        return player.isSecondaryUseActive() && (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty());
    }

    /**
     * A player uses a block. Returns true when the click is ours (the same answer on both sides): a screen cell of a
     * formed structure machine (its screen opens), or a block of a structure that needs an assembly tool, used with that
     * tool (it tries to form, and the player is told what happened).
     */
    public static boolean onUse(Level level, BlockPos pos, Player player, InteractionHand hand) {
        return use(level, pos, player, hand, true);
    }

    /**
     * Whether clicks on this block are taken from it: a block of a formed structure that is neither the controller nor
     * marked {@code "block_interaction": "kept"}. Decided from the same data on both sides.
     */
    public static boolean locksInteraction(Level level, BlockPos pos) {
        if (level instanceof ServerLevel server) {
            return dev.affonso.foundryapparatus.mod.multiblock.MultiblockWorlds.existingManager(server)
                    .map(m -> m.locksInteraction(pos.asLong())).orElse(false);
        }
        return dev.affonso.foundryapparatus.mod.multiblock.MultiblockCells.isClientLocked(pos);
    }

    /** Whether {@link #onUse} would take this click, without doing anything. */
    public static boolean claims(Level level, BlockPos pos, Player player, InteractionHand hand) {
        return use(level, pos, player, hand, false);
    }

    private static boolean use(Level level, BlockPos pos, Player player, InteractionHand hand, boolean act) {
        if (bypass(player)) {
            return false;
        }
        if (level instanceof ServerLevel server) {
            Optional<StructureMachine> machine = StructureMachines.of(server).atCell(pos.asLong());
            if (machine.isPresent() && machine.get().hasScreen()) {
                if (act && player instanceof ServerPlayer serverPlayer) {
                    StructureMachines.of(server).use(machine.get(), serverPlayer, pos);
                }
                return true;
            }
        } else if (StructureCells.isClientCell(pos)) {
            return true;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) {
            return false;
        }
        for (Machine machine : level.isClientSide() ? clientMachines() : serverMachines()) {
            if (!machine.needsTool() || !MultiblockControllerBlock.isTool(machine.carrier().assemblyTool().get(), stack, level)) {
                continue;
            }
            Set<Long> anchors = anchors(machine, LevelWorldView.info(level, pos), pos);
            if (anchors.isEmpty()) {
                continue;
            }
            if (act && level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer) {
                assemble(server, machine, anchors, pos, serverPlayer, hand, stack);
            }
            return true;
        }
        return false;
    }

    private static void assemble(ServerLevel level, Machine machine, Set<Long> anchors, BlockPos pos, ServerPlayer player,
            InteractionHand hand, ItemStack stack) {
        Optional<StructureMachine> already = StructureMachines.of(level).covering(pos.asLong());
        if (already.isPresent() && already.get().definitionId().equals(machine.id())) {
            MultiblockControllerBlock.tell(player, FormationResult.formed(MultiblockWorlds.of(level).assembly(already.get().anchor())
                    .orElseThrow()));
            return; // nothing to assemble: the tool is not worn
        }
        FormationResult first = null;
        long firstAnchor = 0;
        for (long anchor : anchors) {
            Optional<FormationResult> result = tryForm(level, machine, anchor, true, Optional.of(player.getUUID()));
            if (result.isEmpty()) {
                continue;
            }
            if (result.get().success()) {
                MultiblockControllerBlock.wear(machine.carrier().assemblyTool().get(), stack, player, hand);
                MultiblockControllerBlock.tell(player, result.get());
                return;
            }
            if (first == null) {
                first = result.get();
                firstAnchor = anchor;
            }
        }
        if (first != null) {
            MultiblockControllerBlock.tell(player, first);
            dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnostics.afterAttempt(player, level, firstAnchor, machine.id(), first);
        }
    }
}
