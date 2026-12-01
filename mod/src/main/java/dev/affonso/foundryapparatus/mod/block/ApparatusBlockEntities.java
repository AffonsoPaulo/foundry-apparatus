package dev.affonso.foundryapparatus.mod.block;

import java.util.Objects;
import net.minecraft.world.level.block.entity.BlockEntityType;

/** Block entity types created by the loader's registration flow. */
public final class ApparatusBlockEntities {

    private static volatile BlockEntityType<SingleApparatusBlockEntity> single;

    private ApparatusBlockEntities() {
    }

    /** {@code foundry_apparatus:single_block}, shared by every single-block apparatus. */
    public static BlockEntityType<SingleApparatusBlockEntity> single() {
        return Objects.requireNonNull(single, "foundry_apparatus:single_block is not registered yet");
    }

    public static void setSingle(BlockEntityType<SingleApparatusBlockEntity> type) {
        single = type;
    }
}
