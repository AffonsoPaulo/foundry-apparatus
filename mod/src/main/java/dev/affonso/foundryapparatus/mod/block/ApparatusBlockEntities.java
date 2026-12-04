package dev.affonso.foundryapparatus.mod.block;

import java.util.Objects;
import net.minecraft.world.level.block.entity.BlockEntityType;

/** Block entity types created by the loader's registration flow. */
public final class ApparatusBlockEntities {

    private static volatile BlockEntityType<SingleApparatusBlockEntity> single;

    private static volatile BlockEntityType<MultiblockHostBlockEntity> multiblock;

    private ApparatusBlockEntities() {
    }

    /** {@code foundry_apparatus:single_block}, shared by every single-block apparatus. */
    public static BlockEntityType<SingleApparatusBlockEntity> single() {
        return Objects.requireNonNull(single, "foundry_apparatus:single_block is not registered yet");
    }

    /** {@code foundry_apparatus:multiblock_host}, shared by every multiblock controller. */
    public static BlockEntityType<MultiblockHostBlockEntity> multiblock() {
        return Objects.requireNonNull(multiblock, "foundry_apparatus:multiblock_host is not registered yet");
    }

    public static void setMultiblock(BlockEntityType<MultiblockHostBlockEntity> type) {
        multiblock = type;
    }

    public static void setSingle(BlockEntityType<SingleApparatusBlockEntity> type) {
        single = type;
    }
}
