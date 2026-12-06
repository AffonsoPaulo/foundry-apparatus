package dev.affonso.foundryapparatus.compat.jade;

import dev.affonso.foundryapparatus.mod.block.ApparatusHostBlockEntity;
import dev.affonso.foundryapparatus.mod.machine.HudInspections;
import dev.affonso.foundryapparatus.mod.machine.StructureCells;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IServerDataProvider;

/** Answers Jade's request with the machine's encoded snapshot; unrelated blocks get nothing. */
enum FoundryJadeServerProvider implements IServerDataProvider<BlockAccessor> {
    INSTANCE;

    static final ResourceLocation UID = ResourceLocation.fromNamespaceAndPath("foundry_apparatus", "machine");
    static final String KEY = "foundry_apparatus:hud";

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    /** Runs on the client: asks only for our own blocks and for blocks the server said are part of a formed structure. */
    @Override
    public boolean shouldRequestData(BlockAccessor accessor) {
        return accessor.getBlockEntity() instanceof ApparatusHostBlockEntity || StructureCells.isClientCell(accessor.getPosition())
                || dev.affonso.foundryapparatus.mod.multiblock.MultiblockCells.isClientCell(accessor.getPosition());
    }

    @Override
    public void appendServerData(CompoundTag data, BlockAccessor accessor) {
        if (accessor.getPlayer() instanceof ServerPlayer player) {
            HudInspections.inspect(player, accessor.getPosition()).data().ifPresent(bytes -> data.putByteArray(KEY, bytes));
        }
    }
}
