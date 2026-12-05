package dev.affonso.foundryapparatus.mod.block;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.model.ApparatusDefinition;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.AssemblyToolRequirement;
import dev.affonso.foundryapparatus.core.model.CarrierDefinition.MultiblockCarrier;
import dev.affonso.foundryapparatus.core.multiblock.FormationFailure;
import dev.affonso.foundryapparatus.core.multiblock.FormationResult;
import dev.affonso.foundryapparatus.mod.persistence.MinecraftVariants;
import dev.affonso.foundryapparatus.mod.world.MinecraftComponents;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * The controller of a {@code controller} multiblock. It behaves like a single-block machine (rotation, redstone,
 * comparator, contents when broken, GUI) but runs only while its structure is formed:
 * <ul>
 *   <li>Using it while unformed tries to form the structure and tells the player exactly what is missing.</li>
 *   <li>A structure with an {@code assembly_tool} forms only when used with that tool, which loses durability if the
 *       definition says so; a structure without one also forms by itself when its last block is placed.</li>
 *   <li>Using it while formed opens the GUI.</li>
 * </ul>
 */
public final class MultiblockControllerBlock extends SingleApparatusBlock {

    private final Optional<AssemblyToolRequirement> tool;

    public MultiblockControllerBlock(ApparatusDefinition definition) {
        super(definition);
        this.tool = definition.carrier() instanceof MultiblockCarrier m ? m.assemblyTool() : Optional.empty();
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
            InteractionHand hand, BlockHitResult hit) {
        if (tool.isEmpty() || !(level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host) || host.isFormed()
                || !isTool(stack, level)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (player instanceof ServerPlayer server) {
            FormationResult result = host.tryForm(Optional.of(server.getUUID()), true);
            if (result.success()) {
                wear(tool.get(), stack, server, hand);
            }
            tell(server, result);
            dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnostics.afterAttempt(server, server.serverLevel(), pos.asLong(),
                    host.definitionId(), result);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host && !host.isFormed()) {
            if (player.isSecondaryUseActive()) { // sneaking with empty hands: show or hide the build hologram
                if (player instanceof ServerPlayer server) {
                    dev.affonso.foundryapparatus.mod.multiblock.MultiblockHolograms.toggle(server, server.serverLevel(), pos.asLong(),
                            host.definitionId());
                }
                return InteractionResult.sidedSuccess(level.isClientSide());
            }
            if (player instanceof ServerPlayer server) {
                FormationResult attempt = host.tryForm(Optional.of(server.getUUID()), false);
                tell(server, attempt);
                dev.affonso.foundryapparatus.mod.multiblock.MultiblockDiagnostics.afterAttempt(server, server.serverLevel(), pos.asLong(),
                        host.definitionId(), attempt);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        if (level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host && !host.running()) {
            // formed, but part of it is in an unloaded area: the screen would close at once, so say why instead
            if (player instanceof ServerPlayer server) {
                server.displayClientMessage(Component.translatableWithFallback("message.foundry_apparatus.multiblock.paused",
                        "Part of the structure is in an unloaded area; it resumes when that area loads"), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide());
        }
        return super.useWithoutItem(state, level, pos, player, hit);
    }

    private boolean isTool(ItemStack stack, Level level) {
        return tool.isPresent() && isTool(tool.get(), stack, level);
    }

    /** Whether the stack satisfies an assembly tool requirement (item or tag, and components). */
    public static boolean isTool(AssemblyToolRequirement requirement, ItemStack stack, Level level) {
        if (stack.isEmpty()) {
            return false;
        }
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (requirement.item().isPresent() && !requirement.item().get().equals(Identifier.of(key.getNamespace(), key.getPath()))) {
            return false;
        }
        if (requirement.tag().isPresent() && !stack.is(TagKey.create(Registries.ITEM,
                ResourceLocation.fromNamespaceAndPath(requirement.tag().get().namespace(), requirement.tag().get().path())))) {
            return false;
        }
        return new MinecraftComponents(level.registryAccess())
                .matches(MinecraftVariants.toVariant(stack, level.registryAccess()), requirement.components());
    }

    /** A successful assembly costs the tool its durability (not in creative mode). */
    public static void wear(AssemblyToolRequirement requirement, ItemStack stack, ServerPlayer player, net.minecraft.world.InteractionHand hand) {
        if (requirement.consumeDurability() && stack.isDamageableItem() && !player.getAbilities().instabuild) {
            stack.hurtAndBreak(requirement.damageAmount(), player, LivingEntity.getSlotForHand(hand));
        }
    }

    /** What happened, on the action bar: formed, or what is missing and where. */
    public static void tell(ServerPlayer player, FormationResult result) {
        if (result.success()) {
            player.displayClientMessage(Component.translatableWithFallback("message.foundry_apparatus.multiblock.formed",
                    "Structure formed"), true);
            return;
        }
        FormationFailure f = result.failure().orElseThrow();
        String key = "message.foundry_apparatus.multiblock." + f.reason().name().toLowerCase(Locale.ROOT);
        BlockPos at = BlockPos.of(f.pos());
        Component where = Component.literal(at.getX() + ", " + at.getY() + ", " + at.getZ());
        Component message = switch (f.reason()) {
            case PATTERN_MISMATCH -> Component.translatableWithFallback(key, "Structure incomplete: %s expected at %s (found %s)",
                    name(f.expected()), where, name(f.found()));
            case OVERLAPPING_MULTIBLOCK -> Component.translatableWithFallback(key,
                    "The block at %s already belongs to another structure (%s)", where, name(f.found()));
            case WALL_SHARING_NOT_ALLOWED -> Component.translatableWithFallback(key,
                    "The block at %s belongs to %s, and only one of the two machines shares walls", where, name(f.found()));
            case EXCLUSIVE_POSITION_OWNED -> Component.translatableWithFallback(key,
                    "The block at %s is a controller or hatch of %s: it cannot be shared", where, name(f.found()));
            case MISSING_ASSEMBLY_TOOL -> Component.translatableWithFallback(key, "Use %s to assemble this structure", itemName(f.expected()));
            case CHUNK_NOT_LOADED -> Component.translatableWithFallback(key, "Part of the structure is in an unloaded area (%s)", where);
            case COMPONENT_DISABLED -> Component.translatableWithFallback(key, "This machine is disabled");
        };
        player.displayClientMessage(message, true);
    }

    /** A block id as the block's name; a tag or anything else as written. */
    private static Component name(String id) {
        if (id.isEmpty()) {
            return Component.literal("?");
        }
        if (!id.startsWith("#")) {
            ResourceLocation key = ResourceLocation.tryParse(id.contains("[") ? id.substring(0, id.indexOf('[')) : id);
            if (key != null && BuiltInRegistries.BLOCK.containsKey(key)) {
                return BuiltInRegistries.BLOCK.get(key).getName();
            }
        }
        return Component.literal(id);
    }

    private static Component itemName(String id) {
        ResourceLocation key = id.startsWith("#") ? null : ResourceLocation.tryParse(id);
        if (key != null && BuiltInRegistries.ITEM.containsKey(key)) {
            return BuiltInRegistries.ITEM.get(key).getDescription();
        }
        return Component.literal(id);
    }

    /** Breaking the controller unforms its structure on purpose, then spills its contents like any machine. */
    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof MultiblockHostBlockEntity host) {
            host.unformBecauseBroken();
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new MultiblockHostBlockEntity(pos, state);
    }

    @Override
    @Nullable
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide()) {
            return clientEffects ? createTickerHelper(type, ApparatusBlockEntities.multiblock(), ApparatusHostBlockEntity::clientTick) : null;
        }
        return createTickerHelper(type, ApparatusBlockEntities.multiblock(), ApparatusHostBlockEntity::serverTick);
    }

    @Override
    protected com.mojang.serialization.MapCodec<? extends BaseEntityBlock> codec() {
        return com.mojang.serialization.MapCodec.unit(this);
    }
}
