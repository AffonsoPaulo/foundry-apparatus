package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.FormationMode;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternOffset;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import dev.affonso.foundryapparatus.core.multiblock.FormationResult;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockAssembly;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockManager;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockMatcher;
import dev.affonso.foundryapparatus.core.runtime.port.WorldView.BlockMatchInfo;
import dev.affonso.foundryapparatus.mod.block.MultiblockControllerBlock;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.block.MultiblockProxyBlock;
import dev.affonso.foundryapparatus.mod.registry.DynamicContentRegistrar;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * How controllerless multiblocks form: there is no host until the structure forms, so formation starts from a block
 * change or from a player using the key block.
 * <ul>
 *   <li><b>Without an assembly tool:</b> a changed block that fits a symbol of the pattern can only complete a structure
 *       whose key block sits at one of a few positions (the symbol's offsets to the key cell, in each orientation): each
 *       is read once (chunk checked first) and tried. No volume is scanned.</li>
 *   <li><b>With an assembly tool:</b> using the key block with the tool forms it. The decision whether the click is ours
 *       is made the same way on both sides, so the client never predicts something the server then undoes.</li>
 * </ul>
 * On success the key block is replaced, without notifying neighbours, by the key-block proxy, which is filled before
 * anything else reads it.
 */
public final class ControllerlessFormation {

    /**
     * A controllerless machine: for each symbol, the distinct offsets from that symbol's cells to the key cell in every
     * allowed orientation, and the block ids its symbols name (a block that is none of them, when no symbol uses a tag,
     * cannot belong to it: it is skipped without reading anything else).
     */
    record Machine(Identifier id, MultiblockCarrier carrier, PatternKeyEntry keyEntry, Map<Character, List<int[]>> offsetsBySymbol,
            Set<Identifier> blockIds, boolean usesTags) {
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

    private ControllerlessFormation() {
    }

    /** The server's controllerless machines (rebuilt after each reload). */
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

    /** The client's view, from the definitions every client loads at startup. */
    private static synchronized List<Machine> clientMachines() {
        Optional<dev.affonso.foundryapparatus.core.model.LoadSnapshot> startup = RuntimeSnapshotHolder.startup();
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
            if (d.carrier() instanceof MultiblockCarrier c && c.mode() == FormationMode.CONTROLLERLESS) {
                Optional<PatternKeyEntry> key = c.pattern().key().values().stream().filter(PatternKeyEntry::keyBlock).findFirst();
                if (key.isEmpty()) {
                    continue;
                }
                Map<Character, Map<Long, int[]>> offsets = new java.util.TreeMap<>();
                for (TransformedPatternVariant variant : MultiblockCarrier.computeVariants(c.pattern(), c.allowedRotations(), c.allowMirror())) {
                    for (PatternOffset o : variant.offsets()) {
                        offsets.computeIfAbsent(o.symbol(), k -> new java.util.LinkedHashMap<>())
                                .putIfAbsent(BlockPos.asLong(-o.dx(), -o.dy(), -o.dz()), new int[] {-o.dx(), -o.dy(), -o.dz()});
                    }
                }
                Map<Character, List<int[]>> bySymbol = new java.util.TreeMap<>();
                offsets.forEach((symbol, byPos) -> bySymbol.put(symbol, List.copyOf(byPos.values())));
                Set<Identifier> blocks = new java.util.HashSet<>();
                boolean tags = false;
                for (Map.Entry<Character, PatternKeyEntry> e : c.pattern().key().entrySet()) {
                    if (!bySymbol.containsKey(e.getKey())) {
                        continue;
                    }
                    e.getValue().block().ifPresent(blocks::add);
                    tags |= e.getValue().tag().isPresent() || e.getValue().block().isEmpty();
                }
                out.add(new Machine(d.id(), c, key.get(), bySymbol, Set.copyOf(blocks), tags));
            }
        }
        out.sort(java.util.Comparator.comparing(m -> m.id().toString()));
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------------------------------- automatic

    /** A block changed: a structure without an assembly tool that it completes forms now. */
    public static void onBlockChanged(ServerLevel level, BlockPos pos) {
        List<Machine> all = serverMachines();
        if (all.isEmpty() || !LevelWorldView.isFullyLoaded(level, pos)) {
            return;
        }
        net.minecraft.world.level.block.state.BlockState state = level.getBlockState(pos);
        if (state.isAir()) {
            return; // removing a block never completes a structure
        }
        boolean proxy = state.is(DynamicContentRegistrar.proxyBlock());
        net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
        Identifier blockId = Identifier.of(key.getNamespace(), key.getPath());
        BlockMatchInfo changed = null;
        for (Machine machine : all) {
            if (machine.needsTool() || !proxy && !machine.mayContain(blockId)) {
                continue;
            }
            if (changed == null) {
                changed = LevelWorldView.info(level, pos);
            }
            for (long anchor : anchors(machine, changed, pos)) {
                BlockPos at = BlockPos.of(anchor);
                if (!LevelWorldView.isFullyLoaded(level, at)) {
                    continue;
                }
                MultiblockManager manager = MultiblockWorlds.of(level);
                if (manager.isActive(anchor) || manager.isPaused(anchor) || manager.index().isOwned(anchor)
                        || !isKeyBlock(level, at, machine)) {
                    continue;
                }
                FormationResult result = manager.tryForm(anchor, machine.id(), false);
                if (result.assembly().isPresent()) {
                    install(level, at, machine.id(), result.assembly().get(), Optional.empty());
                    return;
                }
            }
        }
    }

    /** Key-cell positions a block matching some symbol could complete (each symbol is matched once). */
    private static Set<Long> anchors(Machine machine, BlockMatchInfo found, BlockPos pos) {
        Set<Long> out = new LinkedHashSet<>();
        machine.offsetsBySymbol().forEach((symbol, offsets) -> {
            PatternKeyEntry entry = machine.carrier().pattern().key().get(symbol);
            if (entry != null && MultiblockMatcher.matches(machine.id(), entry, found)) {
                for (int[] o : offsets) {
                    out.add(BlockPos.asLong(pos.getX() + o[0], pos.getY() + o[1], pos.getZ() + o[2]));
                }
            }
        });
        return out;
    }

    /** The original key block of the machine is there, or an unformed proxy of this machine (it still holds contents). */
    private static boolean isKeyBlock(Level level, BlockPos at, Machine machine) {
        if (level.getBlockEntity(at) instanceof MultiblockHostBlockEntity host && host.isProxy()) {
            return !host.isFormed() && host.definitionId().equals(machine.id());
        }
        return MultiblockMatcher.matches(machine.id(), machine.keyEntry(), LevelWorldView.info(level, at));
    }

    // ------------------------------------------------------------------------------------------- the tool

    /**
     * A player uses a block with an item: if it is the key block of a controllerless machine that needs a tool, and the
     * item is that tool, the click is ours (the same answer on both sides) and, on the server, the structure tries to
     * form and the player is told what happened.
     */
    public static boolean onUse(Level level, BlockPos pos, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) {
            return false;
        }
        Optional<MultiblockHostBlockEntity> proxy = level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host && host.isProxy()
                ? Optional.of(host) : Optional.empty();
        if (proxy.isPresent() && proxy.get().isFormed()) {
            return false; // formed: the block's own use (its screen)
        }
        for (Machine machine : level.isClientSide() ? clientMachines() : serverMachines()) {
            if (!machine.needsTool() || !MultiblockControllerBlock.isTool(machine.carrier().assemblyTool().get(), stack, level)) {
                continue;
            }
            boolean ours = proxy.isPresent() ? proxy.get().definitionId().equals(machine.id())
                    : MultiblockMatcher.matches(machine.id(), machine.keyEntry(), LevelWorldView.info(level, pos));
            if (!ours) {
                continue;
            }
            if (level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer) {
                FormationResult result = MultiblockWorlds.of(server).tryForm(pos.asLong(), machine.id(), true);
                result.assembly().ifPresent(assembly -> {
                    install(server, pos, machine.id(), assembly, Optional.of(serverPlayer.getUUID()));
                    MultiblockControllerBlock.wear(machine.carrier().assemblyTool().get(), stack, serverPlayer, hand);
                });
                MultiblockControllerBlock.tell(serverPlayer, result);
            }
            return true;
        }
        return false;
    }

    /** Puts the formed machine in place: the key block becomes the proxy (or an unformed proxy simply forms again). */
    static void install(ServerLevel level, BlockPos at, Identifier machine, MultiblockAssembly assembly, Optional<UUID> owner) {
        if (level.getBlockEntity(at) instanceof MultiblockHostBlockEntity host && host.isProxy()) {
            host.apply(new dev.affonso.foundryapparatus.core.multiblock.MultiblockEvent.Formed(assembly));
            return;
        }
        BlockState original = level.getBlockState(at);
        MultiblockProxyBlock proxy = DynamicContentRegistrar.proxyBlock();
        // nobody is told yet: clients and neighbours learn about it once the proxy is filled (initProxy)
        level.setBlock(at, proxy.defaultBlockState(), 0);
        if (level.getBlockEntity(at) instanceof MultiblockHostBlockEntity host) {
            host.initProxy(machine, original, assembly, owner);
        } else {
            // cannot happen with the proxy block; never lose the original block
            level.setBlock(at, original, Block.UPDATE_CLIENTS);
            MultiblockWorlds.of(level).unform(at.asLong());
        }
    }
}
