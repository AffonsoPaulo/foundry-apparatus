package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.runtime.lifecycle.BreakPlanner;
import dev.affonso.foundryapparatus.core.runtime.persistence.EnvelopeCodec;
import dev.affonso.foundryapparatus.core.runtime.port.CarrierHostCallbacks;
import dev.affonso.foundryapparatus.core.runtime.storage.ItemStackValue;
import dev.affonso.foundryapparatus.mod.persistence.EnvelopeNbt;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.Map;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What happens to a machine's contents when it is broken (FR-026, FR-038): the storages its {@code on_break} rules keep
 * travel in the machine's item ({@code foundry_apparatus:apparatus_state}), the ones that drop spill on the ground, the
 * rest is lost.
 *
 * <p>The game breaks a block in different orders: a player's break removes the block first and builds the drops after,
 * {@code destroyBlock} and explosions build the drops first. Both sides use {@link BreakPlanner} with the same inputs, so
 * the split is the same in any order and nothing is duplicated.
 */
public final class ApparatusContentsHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger("Foundry Apparatus");

    /** Item stacks one storage may spill on the ground; a storage holding more stays in the item. */
    public static final int MAX_DROP_STACKS = 256;

    /** The contents a machine's item carries: its save envelope without what was dropped or lost. */
    public static final DataComponentType<CustomData> STATE = DataComponentType.<CustomData>builder()
            .persistent(CustomData.CODEC).networkSynchronized(CustomData.STREAM_CODEC).build();

    private ApparatusContentsHandler() {
    }

    private static int maxStateBytes() {
        return DefensiveLimits.defaults().runtimeDefaults().maxItemStateBytes();
    }

    private static int dataVersion() {
        return SharedConstants.getCurrentVersion().getDataVersion().getVersion();
    }

    /**
     * The state the machine's item keeps, computed on a copy (the machine itself does not change). Empty on the client,
     * when nothing is kept, or when the kept state cannot fit in an item.
     */
    public static Optional<CompoundTag> keptState(ApparatusHostBlockEntity entity) {
        Level level = entity.getLevel();
        if (level == null || level.isClientSide()) {
            return Optional.empty();
        }
        Optional<ApparatusInstance> running = entity.instance();
        if (running.isEmpty() || running.get().isReadOnlyProtected()) {
            // Not understood by this version (protected or not built): the saved state travels unchanged, nothing drops.
            return entity.savedEnvelope().filter(tag -> tag.sizeInBytes() <= maxStateBytes());
        }
        return plan(entity, running.get()).flatMap(Plan::kept);
    }

    /** Spills on the ground what the rules drop and empties what they discard, on the machine itself. */
    public static void spill(ApparatusHostBlockEntity entity) {
        if (!(entity.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Optional<ApparatusInstance> running = entity.instance();
        if (running.isEmpty() || running.get().isReadOnlyProtected()) {
            return; // its whole state goes into the item (see keptState)
        }
        Optional<Plan> plan = plan(entity, running.get());
        if (plan.isEmpty()) {
            return;
        }
        BreakPlanner.Result result = BreakPlanner.apply(running.get(), running.get().definition().onBreak(), MAX_DROP_STACKS,
                plan.get().spillKept());
        BlockPos pos = entity.getBlockPos();
        for (ItemStackValue stack : result.drops()) {
            long left = stack.count();
            while (left > 0) {
                int count = (int) Math.min(left, stack.variant().maxStackSize());
                Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(),
                        MinecraftVariants.toStack(stack.variant(), count, level.registryAccess()));
                left -= count;
            }
        }
        if (result.xp() > 0) {
            ExperienceOrb.award(level, Vec3.atCenterOf(pos), (int) Math.min(Integer.MAX_VALUE, result.xp()));
        }
    }

    /**
     * Spills everything that can drop (items, experience), as if every rule said {@code drop}: for a machine with no item
     * to keep anything in (a controllerless key block). Fluids and energy cannot exist on the ground and are lost.
     */
    public static void spillEverything(ApparatusHostBlockEntity entity) {
        if (!(entity.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Optional<ApparatusInstance> running = entity.instance();
        if (running.isEmpty() || running.get().isReadOnlyProtected()) {
            return;
        }
        // keep has nowhere to keep: it becomes drop (items, experience); discard still discards
        dev.affonso.foundryapparatus.core.model.BreakRules rules = running.get().definition().onBreak();
        java.util.function.UnaryOperator<java.util.Map<String, dev.affonso.foundryapparatus.core.model.BreakRules.Rule>> noKeep = m -> {
            java.util.Map<String, dev.affonso.foundryapparatus.core.model.BreakRules.Rule> out = new java.util.HashMap<>();
            m.forEach((k, v) -> out.put(k, v == dev.affonso.foundryapparatus.core.model.BreakRules.Rule.KEEP
                    ? dev.affonso.foundryapparatus.core.model.BreakRules.Rule.DROP : v));
            return out;
        };
        BreakPlanner.Result result = BreakPlanner.apply(running.get(),
                new dev.affonso.foundryapparatus.core.model.BreakRules(noKeep.apply(rules.byType()), noKeep.apply(rules.byStorage())),
                MAX_DROP_STACKS, true);
        BlockPos pos = entity.getBlockPos();
        for (ItemStackValue stack : result.drops()) {
            long left = stack.count();
            while (left > 0) {
                int count = (int) Math.min(left, stack.variant().maxStackSize());
                Containers.dropItemStack(level, pos.getX(), pos.getY(), pos.getZ(),
                        MinecraftVariants.toStack(stack.variant(), count, level.registryAccess()));
                left -= count;
            }
        }
        if (result.xp() > 0) {
            ExperienceOrb.award(level, Vec3.atCenterOf(pos), (int) Math.min(Integer.MAX_VALUE, result.xp()));
        }
    }

    /** How the break splits the contents: the kept state, and whether kept items must spill because it is too large. */
    private record Plan(Optional<CompoundTag> kept, boolean spillKept) {
    }

    private static Optional<Plan> plan(ApparatusHostBlockEntity entity, ApparatusInstance running) {
        Optional<RuntimeSnapshotHolder.Active> active = RuntimeSnapshotHolder.active();
        if (active.isEmpty()) {
            return Optional.empty();
        }
        Optional<CompoundTag> kept = keptOnCopy(entity, running, active.get(), false);
        if (kept.isPresent() && kept.get().sizeInBytes() > maxStateBytes()) {
            Optional<CompoundTag> smaller = keptOnCopy(entity, running, active.get(), true);
            if (smaller.isPresent() && smaller.get().sizeInBytes() > maxStateBytes()) {
                LOGGER.warn("Foundry Apparatus: the contents of {} at {} are too large for its item ({} bytes, limit {}); they are lost",
                        running.definition().id(), entity.getBlockPos(), smaller.get().sizeInBytes(), maxStateBytes());
                return Optional.of(new Plan(Optional.empty(), true));
            }
            return Optional.of(new Plan(smaller, true));
        }
        return Optional.of(new Plan(kept, false));
    }

    private static Optional<CompoundTag> keptOnCopy(ApparatusHostBlockEntity entity, ApparatusInstance running,
            RuntimeSnapshotHolder.Active active, boolean spillKept) {
        ApparatusDefinition definition = running.definition();
        ApparatusInstance copy = active.engine().createInstance(definition, active.generation(), CarrierHostCallbacks.NONE,
                Optional.empty());
        copy.loadTree(running.saveTree(dataVersion()));
        BreakPlanner.apply(copy, definition.onBreak(), MAX_DROP_STACKS, spillKept);
        active.engine().dropRecipeWithoutEndInputs(copy, active.index()); // its inputs spilled: placing it again starts over
        if (!BreakPlanner.keepsContents(copy, definition.onBreak(), spillKept)) {
            return Optional.empty();
        }
        Map<String, Object> tree = new java.util.LinkedHashMap<>(copy.saveTree(dataVersion()));
        tree.remove(EnvelopeCodec.OWNER_UUID); // whoever places the item owns the new machine
        return Optional.of(EnvelopeNbt.encode(tree, entity.getLevel().registryAccess()));
    }
}
