package dev.affonso.foundryapparatus.mod.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.PatternKeyEntry;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.TransformedPatternVariant;
import dev.affonso.foundryapparatus.core.multiblock.AutoBuildPlanner;
import dev.affonso.foundryapparatus.core.multiblock.AutoBuildPlanner.PlacementStep;
import dev.affonso.foundryapparatus.core.multiblock.MultiblockMatcher;
import dev.affonso.foundryapparatus.core.multiblock.PatternTransform;
import dev.affonso.foundryapparatus.mod.block.MultiblockHostBlockEntity;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Builds the missing blocks of a controller multiblock for the player who asked (spec 003 FR-009). The client sends only
 * the controller and the orientation; the server plans every position itself ({@link AutoBuildPlanner}), checks reach,
 * cooldown and one task per player, then places a few blocks per tick through the game's own placement path (the item's
 * {@code useOn}, which fires the block place event, so protection mods can refuse). In survival each placed block takes one
 * matching item from the inventory; nothing is ever broken; blocks of two parts (doors, beds) are not placed. The task
 * stops when the player leaves, dies or changes level, and the player gets a report.
 */
public final class AutoBuilder {

    private record Task(ServerLevel level, long origin, Identifier machine, List<PlacementStep> steps, PatternTransform transform,
            int[] index, int[] placed, Map<String, Integer> missing, List<Long> obstructed) {
    }

    private static final Map<UUID, Task> TASKS = new LinkedHashMap<>();
    private static final Map<UUID, Long> LAST = new HashMap<>();

    /** Test hook: every listener is told every report sent, with its player. */
    public static final List<BiConsumer<ServerPlayer, AutoBuildPayloads.Report>> SENT = new java.util.concurrent.CopyOnWriteArrayList<>();

    private AutoBuilder() {
    }

    /** A player asked to build the structure of the controller at {@code origin} in orientation {@code variant}. */
    public static void request(ServerPlayer player, long origin, int variant) {
        ServerLevel level = player.serverLevel();
        BlockPos at = BlockPos.of(origin);
        int reach = setting("auto_build.max_reach", 8);
        if (!level.isLoaded(at) || player.position().distanceToSqr(Vec3.atCenterOf(at)) > (double) reach * reach
                || !(level.getBlockEntity(at) instanceof MultiblockHostBlockEntity host) || host.isFormed()) {
            return; // nothing to build there, or out of reach: ignored, like any out-of-reach use
        }
        Optional<MultiblockCarrier> carrier = RuntimeSnapshotHolder.active().flatMap(a -> a.machine(host.definitionId()))
                .flatMap(d -> d.carrier() instanceof MultiblockCarrier m ? Optional.of(m) : Optional.empty());
        if (carrier.isEmpty() || variant < 0 || variant >= carrier.get().variants().size()) {
            return;
        }
        long now = level.getGameTime();
        synchronized (TASKS) {
            Long before = LAST.get(player.getUUID());
            if (TASKS.containsKey(player.getUUID())
                    || (before != null && now - before < setting("auto_build.cooldown_ticks", 20) && now >= before)) {
                return;
            }
            LAST.put(player.getUUID(), now);
            TransformedPatternVariant v = carrier.get().variants().get(variant);
            List<PlacementStep> steps = AutoBuildPlanner.plan(host.definitionId(), carrier.get(), v, new LevelWorldView(level), origin);
            TASKS.put(player.getUUID(), new Task(level, origin, host.definitionId(), steps, new PatternTransform(v.rotation(), v.mirrored()),
                    new int[1], new int[1], new LinkedHashMap<>(), new ArrayList<>()));
        }
    }

    /** Whether the player has a task running (for tests). */
    public static boolean running(ServerPlayer player) {
        synchronized (TASKS) {
            return TASKS.containsKey(player.getUUID());
        }
    }

    /** Every server tick: each task places up to {@code auto_build.max_blocks_per_tick} blocks. */
    public static void tick(MinecraftServer server) {
        List<Map.Entry<UUID, Task>> tasks;
        synchronized (TASKS) {
            if (TASKS.isEmpty()) {
                return;
            }
            tasks = new ArrayList<>(TASKS.entrySet());
        }
        int perTick = setting("auto_build.max_blocks_per_tick", 16);
        for (Map.Entry<UUID, Task> e : tasks) {
            Task task = e.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (player == null || player.isRemoved() || !player.isAlive() || player.serverLevel() != task.level()) {
                finish(e.getKey(), player, task, false);
                continue;
            }
            BlockPos origin = BlockPos.of(task.origin());
            if (!task.level().isLoaded(origin) || !(task.level().getBlockEntity(origin) instanceof MultiblockHostBlockEntity host)
                    || !host.definitionId().equals(task.machine())) {
                finish(e.getKey(), player, task, false); // the controller is gone or became another machine
                continue;
            }
            if (host.isFormed()) {
                finish(e.getKey(), player, task, true); // done (the rest is already right)
                continue;
            }
            int done = 0;
            while (done < perTick && task.index()[0] < task.steps().size()) {
                PlacementStep step = task.steps().get(task.index()[0]++);
                place(player, task, step);
                done++;
            }
            if (task.index()[0] >= task.steps().size()) {
                finish(e.getKey(), player, task, true);
            }
        }
    }

    private static void place(ServerPlayer player, Task task, PlacementStep step) {
        ServerLevel level = task.level();
        BlockPos pos = BlockPos.of(step.pos());
        if (!level.isLoaded(pos)) {
            return;
        }
        if (MultiblockMatcher.matches(task.machine(), step.entry(), LevelWorldView.info(level, pos), task.transform(), false)) {
            return; // already right (placed by hand, or by another player's build): nothing to do, nothing to report
        }
        if (!level.getBlockState(pos).canBeReplaced() || !level.mayInteract(player, pos)) {
            task.obstructed().add(step.pos()); // never broken; spawn protection and the world border refuse, like a click
            return;
        }
        Optional<BlockState> wanted = wantedState(step.entry(), task.transform());
        if (wanted.isEmpty()) {
            task.obstructed().add(step.pos());
            return;
        }
        boolean creative = player.getAbilities().instabuild;
        int slot = creative ? -1 : findItem(player, step.entry());
        if (!creative && slot < 0) {
            task.missing().merge(wanted.get().getBlock().asItem() == net.minecraft.world.item.Items.AIR ? step.expected()
                    : BuiltInRegistries.ITEM.getKey(wanted.get().getBlock().asItem()).toString(), 1, Integer::sum);
            return;
        }
        ItemStack using = creative ? new ItemStack(wanted.get().getBlock().asItem()) : player.getInventory().getItem(slot).copyWithCount(1);
        if (using.isEmpty() || !(using.getItem() instanceof BlockItem blockItem) || multiPart(blockItem.getBlock().defaultBlockState())) {
            task.obstructed().add(step.pos()); // doors, beds, tall plants fill two positions: never placed
            return;
        }
        BlockPlaceContext context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, using,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
        if (!context.getClickedPos().equals(pos) || !context.canPlace()) {
            task.obstructed().add(step.pos()); // the block would land elsewhere (layered snow: one above)
            return;
        }
        ItemStack hand = player.getMainHandItem().copy();
        using.useOn(context); // the player's own placement: fires the place event, protection may refuse it
        player.setItemInHand(InteractionHand.MAIN_HAND, hand); // some items (powder snow bucket) rewrite the hand they think they are in
        if (!creative && using.isEmpty()) {
            player.getInventory().getItem(slot).shrink(1); // the copy was used: one item was spent, whatever ended up there
        }
        BlockState placed = level.getBlockState(pos);
        if (placed.getBlock() != blockItem.getBlock()) {
            task.obstructed().add(step.pos()); // refused (protection, no room) or a different block (wall torch)
            return;
        }
        BlockState turned = applyProperties(placed, step.entry(), task.transform());
        if (!turned.equals(placed)) {
            level.setBlock(pos, turned, Block.UPDATE_ALL); // turned like the structure; what the entry does not name stays
        }
        task.placed()[0]++;
    }

    private static void finish(UUID id, ServerPlayer player, Task task, boolean finished) {
        synchronized (TASKS) {
            TASKS.remove(id);
        }
        if (player == null) {
            return;
        }
        List<AutoBuildPayloads.Missing> missing = new ArrayList<>();
        task.missing().forEach((item, count) -> missing.add(new AutoBuildPayloads.Missing(item, count)));
        AutoBuildPayloads.Report report = new AutoBuildPayloads.Report(task.placed()[0], missing, task.obstructed(), finished);
        dev.affonso.foundryapparatus.platform.PlatformServices.get().sendToPlayer(player, report);
        SENT.forEach(listener -> listener.accept(player, report));
        player.displayClientMessage(summary(report), false);
    }

    /** The chat line the player reads: what was placed, what is missing, what was in the way. */
    static Component summary(AutoBuildPayloads.Report report) {
        if (!report.finished()) {
            return Component.translatableWithFallback("message.foundry_apparatus.auto_build.cancelled",
                    "Auto-build stopped after placing %s block(s)", report.placed());
        }
        int missing = report.missing().stream().mapToInt(AutoBuildPayloads.Missing::count).sum();
        return Component.translatableWithFallback("message.foundry_apparatus.auto_build.done",
                "Auto-build placed %s block(s); %s missing, %s in the way", report.placed(), missing, report.obstructed().size());
    }

    /** {@code /reload}: the plans were made from the old definitions, so every running build stops. */
    public static void reloaded(MinecraftServer server) {
        List<Map.Entry<UUID, Task>> tasks;
        synchronized (TASKS) {
            tasks = new ArrayList<>(TASKS.entrySet());
        }
        for (Map.Entry<UUID, Task> e : tasks) {
            finish(e.getKey(), server.getPlayerList().getPlayer(e.getKey()), e.getValue(), false);
        }
    }

    /** Forgets every task (server stopping). */
    public static void clear() {
        synchronized (TASKS) {
            TASKS.clear();
            LAST.clear();
        }
    }

    private static int findItem(ServerPlayer player, PatternKeyEntry entry) {
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty() && stack.getItem() instanceof BlockItem item && accepts(entry, item.getBlock())) {
                return i;
            }
        }
        return -1;
    }

    private static boolean accepts(PatternKeyEntry entry, Block block) {
        if (entry.block().isPresent()) {
            return BuiltInRegistries.BLOCK.getKey(block).equals(location(entry.block().get()));
        }
        return entry.tag().map(t -> block.defaultBlockState().is(TagKey.create(Registries.BLOCK, location(t)))).orElse(false);
    }

    /** The block to place: the named block (a tag: the first of its blocks), turned like the structure. */
    private static Optional<BlockState> wantedState(PatternKeyEntry entry, PatternTransform transform) {
        Block block = entry.block().flatMap(b -> BuiltInRegistries.BLOCK.getOptional(location(b)))
                .or(() -> entry.tag().flatMap(t -> BuiltInRegistries.BLOCK.getTag(TagKey.create(Registries.BLOCK, location(t)))
                        .flatMap(set -> set.stream().findFirst()).map(h -> h.value())))
                .orElse(null);
        if (block == null || block.defaultBlockState().isAir()) {
            return Optional.empty();
        }
        return Optional.of(applyProperties(block.defaultBlockState(), entry, transform));
    }

    /** The entry's state properties, turned with the structure, applied on top of {@code state}; the rest is kept. */
    private static BlockState applyProperties(BlockState state, PatternKeyEntry entry, PatternTransform transform) {
        for (Map.Entry<String, String> p : entry.properties().entrySet()) {
            boolean directionalKey = switch (p.getKey()) {
                case "north", "south", "east", "west", "up", "down" -> true;
                default -> false;
            };
            String name = directionalKey ? MultiblockMatcher.oriented("facing", p.getKey(), transform) : p.getKey();
            String value = MultiblockMatcher.oriented(p.getKey(), p.getValue(), transform);
            for (Property<?> property : state.getProperties()) {
                if (property.getName().equals(name)) {
                    state = with(state, property, value);
                }
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(v -> state.setValue(property, v)).orElse(state);
    }

    /** Doors, tall plants, beds: placing them fills two positions, which the builder never does. */
    private static boolean multiPart(BlockState state) {
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) || state.hasProperty(BlockStateProperties.BED_PART);
    }

    private static ResourceLocation location(Identifier id) {
        return ResourceLocation.fromNamespaceAndPath(id.namespace(), id.path());
    }

    private static int setting(String key, int fallback) {
        try {
            return dev.affonso.foundryapparatus.platform.PlatformServices.get().settings().logicLimit(key);
        } catch (RuntimeException unknown) {
            return fallback;
        }
    }
}
