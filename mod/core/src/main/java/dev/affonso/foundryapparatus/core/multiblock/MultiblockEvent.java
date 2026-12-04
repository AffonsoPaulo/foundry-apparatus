package dev.affonso.foundryapparatus.core.multiblock;

import dev.affonso.foundryapparatus.core.api.Identifier;

/** Something that happened to a multiblock, for the platform to apply to the world (block states, menus, messages). */
public sealed interface MultiblockEvent {

    long anchor();

    /** The structure formed (or was confirmed after loading). */
    record Formed(MultiblockAssembly assembly) implements MultiblockEvent {
        @Override
        public long anchor() {
            return assembly.anchor();
        }
    }

    /** The structure stopped being formed; its blocks and the machine's contents are kept. */
    record Unformed(long anchor, Identifier machineId, FormationFailure failure) implements MultiblockEvent {
    }

    /** Part of the structure is in a chunk that unloaded: the machine waits, still formed, until it loads again. */
    record Paused(long anchor) implements MultiblockEvent {
    }

    /** Every chunk of a paused structure is loaded again and the structure still matches. */
    record Resumed(long anchor) implements MultiblockEvent {
    }
}
