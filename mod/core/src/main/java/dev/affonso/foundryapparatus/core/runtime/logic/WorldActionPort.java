package dev.affonso.foundryapparatus.core.runtime.logic;

import dev.affonso.foundryapparatus.core.api.Identifier;
import dev.affonso.foundryapparatus.core.json.JsonValue.JsonObject;
import java.util.Optional;
import java.util.UUID;

/**
 * What machine logic may do to the world, implemented by the game side. Every world change is checked as the machine's
 * owner (the envelope {@code owner_uuid}; for an item machine, its holder at action time): no owner, a protected or
 * indestructible block, an unloaded chunk or a position beyond the action radius is denied, and logic reports the
 * outcome ({@code FA-RT-051} / {@code FA-RT-054}). Actions on the machine itself (variables, its storages, its redstone
 * output and light) never need an owner and do not go through this port.
 */
public interface WorldActionPort {

    enum WorldActionOutcome { ALLOWED, DENIED_NO_OWNER, DENIED_PROTECTED, DENIED_UNLOADED, DENIED_INDESTRUCTIBLE, DENIED_RADIUS }

    /** A block change: {@code block} placed (with state properties in {@code params}), or broken when empty. */
    record BlockMutationSpec(Optional<Identifier> block, JsonObject params, boolean dropItems) {
    }

    /** An action on entities around the machine (effect, damage, push, spawn), with its params. */
    record EntityActionSpec(Identifier action, JsonObject params) {
    }

    /** A cosmetic effect (particles, sound, part animation event) sent to players tracking the machine. */
    record EffectEmissionSpec(Identifier action, JsonObject params) {
    }

    /** Where an item machine's holder is when a spatial step fires, or why it is not valid. */
    record HolderContext(boolean valid, long packedPos, String dimension) {
        public static final HolderContext INVALID = new HolderContext(false, 0, "");
    }

    WorldActionOutcome canModifyBlock(long packedPos, Optional<UUID> owner);

    WorldActionOutcome mutateBlock(long packedPos, BlockMutationSpec spec, Optional<UUID> owner);

    int countEntitiesInBox(long anchorPos, int radius);

    WorldActionOutcome applyEntityAction(long anchorPos, int radius, EntityActionSpec spec, Optional<UUID> owner);

    void emitCosmetic(long anchorPos, EffectEmissionSpec spec);

    HolderContext resolveHolder(UUID holder, String expectedDimension, UUID itemSessionToken);
}
