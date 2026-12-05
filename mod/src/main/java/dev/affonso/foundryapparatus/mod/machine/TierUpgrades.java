package dev.affonso.foundryapparatus.mod.machine;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.AuxiliaryDefinitions.TierUpgradeSpec;
import dev.affonso.foundryapparatus.core.model.LoadSnapshot;
import dev.affonso.foundryapparatus.core.runtime.ApparatusInstance;
import dev.affonso.foundryapparatus.core.validation.TierChecks;
import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import dev.affonso.foundryapparatus.mod.block.SingleApparatusBlock;
import dev.affonso.foundryapparatus.mod.menu.RuntimeMenu;
import dev.affonso.foundryapparatus.mod.registry.RuntimeSnapshotHolder;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Tier upgrade items (FR-047), like Mekanism's Tier Installer: used on a machine, they turn it into the next tier and
 * keep what it had. The swap happens at once on the server thread: the old machine is saved, its block entity removed
 * before the block changes (so it spills nothing), the new tier placed with the same rotation and loaded from the save.
 * Storages are matched by id; what the new tier cannot hold is preserved, upgrades over its limits drop at the machine.
 */
public final class TierUpgrades {

    private TierUpgrades() {
    }

    /**
     * Runs before the block's own interaction, so the item works on a machine that would otherwise open its screen.
     * {@code PASS} lets the block handle the click (not a machine this item upgrades, or the item needs sneaking).
     */
    public static InteractionResult use(UseOnContext context, TierUpgradeSpec spec) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof SingleApparatusBlock from)) {
            return InteractionResult.PASS;
        }
        if (spec.requireSneak() && (player == null || !player.isShiftKeyDown())) {
            return InteractionResult.PASS;
        }
        Optional<LoadSnapshot> snapshot = level.isClientSide() ? RuntimeSnapshotHolder.startup()
                : RuntimeSnapshotHolder.active().map(RuntimeSnapshotHolder.Active::snapshot);
        if (snapshot.isEmpty()) {
            return InteractionResult.PASS;
        }
        Map<Identifier, ApparatusDefinition> machines = snapshot.get().startupModels().machines();
        Optional<Identifier> to = TierChecks.appliesTo(spec, from.definitionId(), machines);
        if (to.isEmpty()) {
            return InteractionResult.PASS;
        }
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        Optional<Component> refused = swap((ServerLevel) level, pos, player, context.getItemInHand(), spec, to.get(), context);
        if (refused.isPresent()) {
            if (player != null) {
                player.displayClientMessage(refused.get(), true);
            }
            return InteractionResult.FAIL;
        }
        return InteractionResult.CONSUME;
    }

    /**
     * Turns the machine at {@code pos} into {@code to}.
     *
     * @return why it was refused, or empty when it was upgraded
     */
    public static Optional<Component> swap(ServerLevel level, BlockPos pos, Player player, ItemStack stack, TierUpgradeSpec spec,
            Identifier to, UseOnContext context) {
        Block target = BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath(to.namespace(), to.path()));
        if (!(target instanceof SingleApparatusBlock) || RuntimeSnapshotHolder.active().flatMap(a -> a.machine(to)).isEmpty()) {
            return Optional.of(Component.translatable("foundry_apparatus.tier.unavailable", to.toString()));
        }
        if (!(level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity entity)) {
            return Optional.of(Component.translatable("foundry_apparatus.tier.unavailable", to.toString()));
        }
        Optional<ApparatusInstance> instance = entity.instance();
        if (instance.isEmpty() || instance.get().isReadOnlyProtected()) {
            return Optional.of(Component.translatable("foundry_apparatus.tier.protected"));
        }
        if (player != null && (!player.mayUseItemAt(pos, context.getClickedFace(), stack) || !level.mayInteract(player, pos))) {
            return Optional.of(Component.translatable("foundry_apparatus.tier.protected"));
        }
        if (spec.ownerOnly() && player != null && instance.get().ownerUuid().filter(o -> !o.equals(player.getUUID())).isPresent()) {
            return Optional.of(Component.translatable("foundry_apparatus.tier.owner_only"));
        }
        // anyone looking at the machine's screen sees it close: the slots belong to the old tier
        for (ServerPlayer viewer : level.players()) {
            if (viewer.containerMenu instanceof RuntimeMenu menu && menu.pos().equals(pos)) {
                viewer.closeContainer();
            }
        }
        CompoundTag saved = entity.saveWithoutMetadata(level.registryAccess());
        BlockState old = level.getBlockState(pos);
        BlockState next = copyRotation(old, target.defaultBlockState());
        level.removeBlockEntity(pos); // the old machine must not spill what moves to the new tier
        level.setBlock(pos, next, Block.UPDATE_ALL);
        if (!(level.getBlockEntity(pos) instanceof ApparatusHostBlockEntity created)) {
            return Optional.empty(); // cannot happen for a single-block machine; nothing was dropped either way
        }
        created.loadWithComponents(saved, level.registryAccess());
        created.setChanged();
        created.instance().ifPresent(upgraded -> RuntimeSnapshotHolder.active().ifPresent(active -> {
            // a recipe the new tier does not run is cancelled (its storages stay), as after a reload
            active.machine(to).ifPresent(definition -> active.engine().rebindSnapshot(upgraded, definition, active.generation(), active.index()));
            upgraded.setRedstoneBaseline(level.getBestNeighborSignal(pos));
        }));
        level.invalidateCapabilities(pos);
        level.updateNeighborsAt(pos, target);
        level.sendBlockUpdated(pos, old, next, Block.UPDATE_ALL);
        if (spec.consume() && (player == null || !player.getAbilities().instabuild)) {
            stack.shrink(1);
        }
        SoundEvent sound = spec.sound().map(s -> BuiltInRegistries.SOUND_EVENT.get(ResourceLocation.fromNamespaceAndPath(s.namespace(), s.path())))
                .orElse(SoundEvents.SMITHING_TABLE_USE);
        if (sound != null) {
            level.playSound(null, pos, sound, SoundSource.BLOCKS, 1.0f, 1.0f);
        }
        return Optional.empty();
    }

    /** The new tier faces the same way, when both rotate the same way. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState copyRotation(BlockState from, BlockState to) {
        BlockState result = to;
        for (Property property : from.getProperties()) {
            if (result.hasProperty(property) && !property.getName().equals("status")) {
                result = result.setValue(property, from.getValue(property));
            }
        }
        return result;
    }
}
