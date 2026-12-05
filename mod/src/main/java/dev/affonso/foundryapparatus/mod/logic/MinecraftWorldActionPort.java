package dev.affonso.foundryapparatus.mod.logic;

import dev.affonso.foundryapparatus.core.runtime.logic.WorldActionPort;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * Machine logic's access to the world (spec 003 T005). This first part reads only: entities around the machine are
 * counted (for the spawn cap and {@code entity_count}) without loading chunks. Block and entity changes and cosmetic
 * effects are refused until the protection-aware part lands; logic still runs everything on the machine itself.
 */
final class MinecraftWorldActionPort implements WorldActionPort {

    private final Supplier<Level> level;

    MinecraftWorldActionPort(Supplier<Level> level) {
        this.level = level;
    }

    @Override
    public WorldActionOutcome canModifyBlock(long packedPos, Optional<UUID> owner) {
        return WorldActionOutcome.DENIED_PROTECTED;
    }

    @Override
    public WorldActionOutcome mutateBlock(long packedPos, BlockMutationSpec spec, Optional<UUID> owner) {
        return WorldActionOutcome.DENIED_PROTECTED;
    }

    @Override
    public int countEntitiesInBox(long anchorPos, int radius) {
        Level l = level.get();
        if (l == null) {
            return 0;
        }
        BlockPos c = BlockPos.of(anchorPos);
        AABB box = new AABB(c).inflate(radius);
        return l.getEntitiesOfClass(Entity.class, box, e -> e.isAlive() && !e.isSpectator()).size();
    }

    @Override
    public WorldActionOutcome applyEntityAction(long anchorPos, int radius, EntityActionSpec spec, Optional<UUID> owner) {
        return WorldActionOutcome.DENIED_PROTECTED;
    }

    @Override
    public void emitCosmetic(long anchorPos, EffectEmissionSpec spec) {
    }

    @Override
    public HolderContext resolveHolder(UUID holder, String expectedDimension, UUID itemSessionToken) {
        return HolderContext.INVALID;
    }
}
