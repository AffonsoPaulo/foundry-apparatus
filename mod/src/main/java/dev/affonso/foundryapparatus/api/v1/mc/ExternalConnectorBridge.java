package dev.affonso.foundryapparatus.api.v1.mc;

import dev.affonso.foundryapparatus.api.v1.ExtensionStorage;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Direction;

/**
 * Connects the storages of an addon resource type to other mods' pipes, tanks and relays (for example as a Mekanism
 * chemical handler). Loader-neutral; {@code NeoForgeConnectorBindings} ties a bridge to a NeoForge capability.
 *
 * <p>Foundry's Mekanism integration binds one ({@code foundry_apparatus:chemical} to Mekanism's chemical handler), so machine
 * faces offer every bound connector. Provisional before 1.0: the method set may still change.
 */
public interface ExternalConnectorBridge {

    /** One storage of the bridge's type as one face of a machine reaches it. */
    interface Connection {

        /**
         * The storage as this face may use it: it already refuses what the face's side mode, the storage's direction, its
         * automation settings and its per-tick budget do not allow, and wraps every call.
         */
        ExtensionStorage storage();

        /** The face, or empty for access without a side. */
        Optional<Direction> side();

        /** Whether something may go in through this face at all. */
        boolean canInsert();

        /** Whether something may come out through this face at all. */
        boolean canExtract();
    }

    /**
     * Builds the object other mods talk to for one face. Foundry calls it again only when what the face reaches changes
     * (side configuration, a reload), and tells neighbours to look again; no polling per tick.
     *
     * @param connections the storages of this type the face reaches, in definition order; never empty
     * @return the handler other mods use (its type is what the capability expects)
     */
    Object connect(List<Connection> connections);
}
