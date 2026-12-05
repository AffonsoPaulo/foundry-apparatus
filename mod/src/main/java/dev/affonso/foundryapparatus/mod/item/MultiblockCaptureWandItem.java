package dev.affonso.foundryapparatus.mod.item;

import dev.affonso.foundryapparatus.core.loader.DefensiveLimits;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The multiblock capture wand (contract §3): an operator marks two corners of a structure and, optionally, its
 * controller (or the block that opens a controllerless machine), then runs {@code /foundry capture export}. Left-click
 * a block sets corner A, right-click sets corner B, sneak + right-click marks the controller. The selection lives in the
 * stack's custom data; only operators (level 2) may use it, checked on the server.
 */
public final class MultiblockCaptureWandItem extends Item {

    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "multiblock_capture_wand");
    private static final String TAG = "foundry_capture";

    /** The selection on a wand: corners and the marked block, each optional. */
    public record Selection(Optional<BlockPos> a, Optional<BlockPos> b, Optional<BlockPos> mark) {
        public static final Selection EMPTY = new Selection(Optional.empty(), Optional.empty(), Optional.empty());

        public boolean complete() {
            return a.isPresent() && b.isPresent();
        }

        public BlockPos min() {
            return new BlockPos(Math.min(a.get().getX(), b.get().getX()), Math.min(a.get().getY(), b.get().getY()),
                    Math.min(a.get().getZ(), b.get().getZ()));
        }

        public BlockPos max() {
            return new BlockPos(Math.max(a.get().getX(), b.get().getX()), Math.max(a.get().getY(), b.get().getY()),
                    Math.max(a.get().getZ(), b.get().getZ()));
        }
    }

    public MultiblockCaptureWandItem() {
        super(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC));
    }

    public static Selection selection(ItemStack stack) {
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getCompound(TAG);
        return new Selection(pos(tag, "a"), pos(tag, "b"), pos(tag, "mark"));
    }

    private static Optional<BlockPos> pos(CompoundTag tag, String key) {
        return tag.contains(key) ? Optional.of(BlockPos.of(tag.getLong(key))) : Optional.empty();
    }

    public static void setSelection(ItemStack stack, Selection selection) {
        CompoundTag root = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        CompoundTag tag = new CompoundTag();
        selection.a().ifPresent(p -> tag.putLong("a", p.asLong()));
        selection.b().ifPresent(p -> tag.putLong("b", p.asLong()));
        selection.mark().ifPresent(p -> tag.putLong("mark", p.asLong()));
        if (tag.isEmpty()) {
            root.remove(TAG);
        } else {
            root.put(TAG, tag);
        }
        if (root.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_DATA);
        } else {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        }
    }

    /** Why a selection is too big for the multiblock limits; empty when it fits. */
    public static Optional<Component> tooBig(Selection selection, DefensiveLimits limits) {
        if (!selection.complete()) {
            return Optional.empty();
        }
        BlockPos min = selection.min();
        BlockPos max = selection.max();
        int dx = max.getX() - min.getX() + 1;
        int dy = max.getY() - min.getY() + 1;
        int dz = max.getZ() - min.getZ() + 1;
        int axis = limits.maxMultiblockAxisSize();
        if (dx > axis || dy > axis || dz > axis) {
            return Optional.of(Component.translatableWithFallback("message.foundry_apparatus.capture.axis",
                    "The selection is %sx%sx%s; a multiblock may be at most %s blocks along each side", dx, dy, dz, axis));
        }
        long volume = (long) dx * dy * dz;
        if (volume > limits.maxMultiblockVolume()) {
            return Optional.of(Component.translatableWithFallback("message.foundry_apparatus.capture.volume",
                    "The selection holds %s blocks; a multiblock may hold at most %s", volume, limits.maxMultiblockVolume()));
        }
        return Optional.empty();
    }

    private static boolean allowed(Player player) {
        if (player.hasPermissions(2)) {
            return true;
        }
        player.displayClientMessage(Component.translatableWithFallback("message.foundry_apparatus.capture.operators",
                "Only operators can use the capture wand").withStyle(ChatFormatting.RED), true);
        return false;
    }

    /** Left-click: corner A. Never breaks the block. */
    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        if (!level.isClientSide() && player instanceof ServerPlayer server && allowed(server)) {
            update(server, player.getMainHandItem(), s -> new Selection(Optional.of(pos.immutable()), s.b(), s.mark()), "A", pos);
        }
        return false;
    }

    /** Right-click: corner B; sneaking, the controller (or screen block). */
    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        if (!context.getLevel().isClientSide() && player instanceof ServerPlayer server && allowed(server)) {
            BlockPos pos = context.getClickedPos().immutable();
            if (player.isSecondaryUseActive()) {
                update(server, context.getItemInHand(), s -> new Selection(s.a(), s.b(), Optional.of(pos)), "controller", pos);
            } else {
                update(server, context.getItemInHand(), s -> new Selection(s.a(), Optional.of(pos), s.mark()), "B", pos);
            }
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }

    private static void update(ServerPlayer player, ItemStack stack, java.util.function.UnaryOperator<Selection> change, String what, BlockPos pos) {
        Selection next = change.apply(selection(stack));
        Optional<Component> problem = tooBig(next, DefensiveLimits.defaults());
        if (problem.isPresent()) {
            player.displayClientMessage(problem.get().copy().withStyle(ChatFormatting.RED), true);
            return;
        }
        setSelection(stack, next);
        String where = pos.getX() + " " + pos.getY() + " " + pos.getZ();
        Component message = next.complete()
                ? Component.translatableWithFallback("message.foundry_apparatus.capture.set_size", "%s set at %s (%sx%sx%s)", what, where,
                        next.max().getX() - next.min().getX() + 1, next.max().getY() - next.min().getY() + 1, next.max().getZ() - next.min().getZ() + 1)
                : Component.translatableWithFallback("message.foundry_apparatus.capture.set", "%s set at %s", what, where);
        player.displayClientMessage(message, true);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatableWithFallback("item.foundry_apparatus.multiblock_capture_wand.help1",
                "Left-click: corner A · Right-click: corner B").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatableWithFallback("item.foundry_apparatus.multiblock_capture_wand.help2",
                "Sneak + right-click: controller").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatableWithFallback("item.foundry_apparatus.multiblock_capture_wand.help3",
                "Then: /foundry capture export <machine id>").withStyle(ChatFormatting.DARK_GRAY));
    }
}
